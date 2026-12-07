package com.traverse.domain.dedup

import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MultiSourceDeduplicatorTest {
    private val rng = Random(314)
    private val riderId = UuidV7.generate(1_765_000_000_000L, rng)
    private val startCell = HexId(0x881f1d4a89fffffL)
    private val deduplicator = MultiSourceDeduplicator()

    private fun hexRange(start: Long, count: Int): Set<HexId> =
        (0 until count).mapTo(LinkedHashSet()) { HexId(start + it) }

    private fun makeRide(
        provider: SourceProvider,
        startMs: Long,
        endMs: Long,
        distanceMeters: Double,
        hexes: Set<HexId>,
        startH3: HexId = startCell,
        bundleId: String? = null,
    ): Ride = Ride(
        id = UuidV7.generate(startMs, rng),
        riderId = riderId,
        startedAtMs = startMs,
        endedAtMs = endMs,
        distanceMeters = distanceMeters,
        startH3Res8 = startH3,
        unlockedHexIds = hexes,
        provenance = RideProvenance(
            sourceProvider = provider,
            externalSourceBundleId = bundleId,
        ),
    )

    @Test
    fun step1SelfWriteFilterSkipsHealthKitRideWrittenByTraVerse() {
        val selfWrittenHk = makeRide(
            provider = SourceProvider.APPLE_HEALTHKIT,
            startMs = 1_000_000L,
            endMs = 2_000_000L,
            distanceMeters = 10_000.0,
            hexes = hexRange(100L, 10),
            bundleId = "com.traverse.app",
        )
        val decision = deduplicator.evaluate(selfWrittenHk, emptyList())
        assertTrue(decision is DeduplicationDecision.SkipSelfWrite)
        assertEquals("com.traverse.app", decision.bundleId)
    }

    @Test
    fun step2And3MatchesSameStartCellWithin60sAnd3PercentDistanceWithAtLeast60PercentHexOverlap() {
        val existingGpx = makeRide(
            provider = SourceProvider.FILE_IMPORT_GPX,
            startMs = 1_000_000L,
            endMs = 4_600_000L,
            distanceMeters = 20_000.0,
            hexes = hexRange(1_000L, 10),
        )
        // Incoming FIT starts 45s later, distance within 2.5%, 7/10 = 70% Hex overlap -> FIT wins over GPX
        val incomingFit = makeRide(
            provider = SourceProvider.FILE_IMPORT_FIT,
            startMs = 1_045_000L,
            endMs = 4_645_000L,
            distanceMeters = 20_500.0,
            hexes = hexRange(1_003L, 10),
        )
        val decision = deduplicator.evaluate(incomingFit, listOf(existingGpx))
        assertTrue(decision is DeduplicationDecision.MergeDuplicate)
        assertEquals(incomingFit.id, decision.winner.id)
        assertEquals(existingGpx.id, decision.loser.id)
        assertTrue(decision.upgradedExistingRide)
        assertTrue(decision.hexOverlapRatio >= 0.60)
    }

    @Test
    fun step2MatchesPartialDeadBatteryRideViaOver50PercentTemporalOverlap() {
        // Full 60-minute Native GPS ride
        val fullNative = makeRide(
            provider = SourceProvider.NATIVE_GPS,
            startMs = 10_000_000L,
            endMs = 13_600_000L,
            distanceMeters = 25_000.0,
            hexes = hexRange(5_000L, 20),
        )
        // Staggered partial HealthKit ride (starts 10 min later, stops after 20 min -> 100% temporal overlap of shorter ride,
        // different startH3 and much shorter distance, yet 80% of its hexes overlap the native ride!)
        val partialHk = makeRide(
            provider = SourceProvider.APPLE_HEALTHKIT,
            startMs = 10_600_000L,
            endMs = 11_800_000L,
            distanceMeters = 8_000.0,
            hexes = hexRange(5_005L, 10),
            startH3 = HexId(0x881f1d4a8900001L),
            bundleId = "com.apple.health",
        )
        val decision = deduplicator.evaluate(partialHk, listOf(fullNative))
        assertTrue(decision is DeduplicationDecision.MergeDuplicate)
        // NATIVE_GPS beats APPLE_HEALTHKIT
        assertEquals(fullNative.id, decision.winner.id)
        assertEquals(partialHk.id, decision.loser.id)
        assertFalse(decision.upgradedExistingRide)
    }

    @Test
    fun step3KeepsDistinctWhenHexOverlapBelow60Percent() {
        val rideA = makeRide(
            provider = SourceProvider.NATIVE_GPS,
            startMs = 10_000_000L,
            endMs = 11_000_000L,
            distanceMeters = 10_000.0,
            hexes = hexRange(100L, 10),
        )
        // Overlapping time window, but only 5/10 = 50% hex overlap (< 60%) -> kept distinct!
        val rideB = makeRide(
            provider = SourceProvider.FILE_IMPORT_FIT,
            startMs = 10_010_000L,
            endMs = 11_010_000L,
            distanceMeters = 10_100.0,
            hexes = hexRange(105L, 10),
        )
        val decision = deduplicator.evaluate(rideB, listOf(rideA))
        assertTrue(decision is DeduplicationDecision.KeepAsDistinct)
    }

    @Test
    fun sourcePriorityLadderStrictlyFollowsAdr003() {
        val hexes = hexRange(9_000L, 10)
        val tStart = 20_000_000L
        val tEnd = 21_000_000L

        val gpx = makeRide(SourceProvider.FILE_IMPORT_GPX, tStart, tEnd, 15_000.0, hexes)
        val tcx = makeRide(SourceProvider.FILE_IMPORT_TCX, tStart, tEnd, 15_000.0, hexes)
        val hk = makeRide(SourceProvider.APPLE_HEALTHKIT, tStart, tEnd, 15_000.0, hexes, bundleId = "com.garmin.connect")
        val fit = makeRide(SourceProvider.FILE_IMPORT_FIT, tStart, tEnd, 15_000.0, hexes)
        val native = makeRide(SourceProvider.NATIVE_GPS, tStart, tEnd, 15_000.0, hexes)

        // HK beats GPX and TCX
        val hkVsGpx = deduplicator.evaluate(hk, listOf(gpx)) as DeduplicationDecision.MergeDuplicate
        assertEquals(hk.id, hkVsGpx.winner.id)

        val hkVsTcx = deduplicator.evaluate(hk, listOf(tcx)) as DeduplicationDecision.MergeDuplicate
        assertEquals(hk.id, hkVsTcx.winner.id)

        // FIT beats HK
        val fitVsHk = deduplicator.evaluate(fit, listOf(hk)) as DeduplicationDecision.MergeDuplicate
        assertEquals(fit.id, fitVsHk.winner.id)

        // NATIVE_GPS beats FIT
        val nativeVsFit = deduplicator.evaluate(native, listOf(fit)) as DeduplicationDecision.MergeDuplicate
        assertEquals(native.id, nativeVsFit.winner.id)
    }

    @Test
    fun reImportingSameRideIdReturnsIdempotentUpdate() {
        val ride = makeRide(
            provider = SourceProvider.FILE_IMPORT_FIT,
            startMs = 30_000_000L,
            endMs = 31_000_000L,
            distanceMeters = 12_000.0,
            hexes = hexRange(9_500L, 8),
        )
        val decision = deduplicator.evaluate(ride, listOf(ride))
        assertTrue(decision is DeduplicationDecision.IdempotentUpdate)
        assertEquals(ride.id, decision.existingRide.id)
        assertEquals(ride.id, decision.incomingRide.id)
    }
}
