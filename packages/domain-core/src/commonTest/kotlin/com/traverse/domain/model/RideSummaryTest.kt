package com.traverse.domain.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class RideSummaryTest {
    private val rng = Random(101)
    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun fromRideMapsAllFieldsAndRedactsToString() {
        val rideId = id(1_765_000_000_000L)
        val riderId = id(1_765_000_000_100L)
        val bikeId = id(1_765_000_000_200L)
        val questId = id(1_765_000_000_300L)
        val ride = Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            questId = questId,
            title = "Morning Gravel Loop",
            startedAtMs = 1_765_000_010_000L,
            endedAtMs = 1_765_000_070_000L,
            distanceMeters = 18_750.5,
            startH3Res8 = HexId(0x881f1d4a89fffffL),
            unlockedHexIds = setOf(HexId(1L), HexId(2L), HexId(3L)),
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )

        val summary = RideSummary.fromRide(ride)
        assertEquals(rideId, summary.id)
        assertEquals(riderId, summary.riderId)
        assertEquals(bikeId, summary.bikeId)
        assertEquals(questId, summary.questId)
        assertEquals("Morning Gravel Loop", summary.title)
        assertEquals(60_000L, summary.durationMs)
        assertEquals(18_750.5, summary.distanceMeters)
        assertEquals(3, summary.unlockedHexCount)
        assertEquals(SourceProvider.NATIVE_GPS, summary.provenance.sourceProvider)

        val rendered = summary.toString()
        assertEquals("RideSummary(<redacted>)", rendered)
        listOf(
            rideId.value,
            riderId.value,
            bikeId.value,
            questId.value,
            "Morning Gravel Loop",
            "1765000010000",
            "1765000070000",
            "18750",
        ).forEach { forbidden ->
            assertFalse(rendered.contains(forbidden), "Expected redacted toString(), leaked '$forbidden'")
        }
    }

    @Test
    fun rejectsInvalidTimestampsDistanceOrHexCount() {
        val base = RideSummary(
            id = id(),
            riderId = id(),
            startedAtMs = 1_000L,
            endedAtMs = 2_000L,
            distanceMeters = 100.0,
            unlockedHexCount = 1,
            provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
        )

        assertFailsWith<IllegalArgumentException> { base.copy(startedAtMs = -1L) }
        assertFailsWith<IllegalArgumentException> { base.copy(endedAtMs = 999L) }
        assertFailsWith<IllegalArgumentException> { base.copy(distanceMeters = -0.1) }
        assertFailsWith<IllegalArgumentException> { base.copy(distanceMeters = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { base.copy(distanceMeters = Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { base.copy(unlockedHexCount = -1) }
    }
}
