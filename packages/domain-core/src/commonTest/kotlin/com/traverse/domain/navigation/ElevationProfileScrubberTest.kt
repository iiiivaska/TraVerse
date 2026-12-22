package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ElevationProfileScrubberTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offset(northMeters: Double, eastMeters: Double = 0.0): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    @Test
    fun capsAt128EquidistantSamplesAndInterpolatesSmoothlyInO1() {
        // 300 points over 3 km climbing steadily at +5% grade (150 m gain)
        val points = List(301) { idx -> offset(idx * 10.0) }
        val elevations = List(301) { idx -> 100.0 + idx * 0.5 } // +0.5 m per 10 m = +5.0%

        val scrubber = ElevationProfileScrubber.build(points, elevations)
        assertFalse(scrubber.isEmpty)
        assertEquals(128, scrubber.samples.size)
        assertTrue(abs(scrubber.totalDistanceKm - 3.0) < 0.02)
        assertTrue(abs((scrubber.minElevationMeters ?: 0.0) - 100.0) < 0.1)
        assertTrue(abs((scrubber.maxElevationMeters ?: 0.0) - 250.0) < 0.1)
        assertTrue(abs(scrubber.elevationGainMeters - 150.0) < 0.1)

        // Interpolate midpoint at exact fraction 0.5 -> 1.5 km, 175.0 m, ~+5.0% grade
        val mid = scrubber.sampleAt(0.5)
        assertNotNull(mid)
        assertEquals(0.5, mid.fraction, 1e-6)
        assertTrue(abs(mid.distanceKm - 1.5) < 0.02)
        assertTrue(abs(mid.elevationMeters - 175.0) < 0.5)
        assertTrue(abs(mid.gradePercent - 5.0) < 0.2)
        assertTrue(abs(mid.coordinate.latDeg - offset(1_500.0).latDeg) < 1e-4)

        // Clamping out-of-range and NaN fractions safely
        assertEquals(0.0, scrubber.sampleAt(-0.5)!!.fraction, 1e-6)
        assertEquals(1.0, scrubber.sampleAt(2.0)!!.fraction, 1e-6)
        assertEquals(0.0, scrubber.sampleAt(Double.NaN)!!.fraction, 1e-6)

        // Redaction invariant
        assertEquals("ElevationScrubSample(<redacted>)", mid.toString())
        assertFalse(mid.toString().contains("55.7"))
    }

    @Test
    fun interpolatesMissingInteriorElevationsAndHandlesEmptyDemGracefully() {
        val points = listOf(offset(0.0), offset(500.0), offset(1_000.0))
        val sparseElevations = listOf(100.0, null, 150.0)

        val scrubber = ElevationProfileScrubber.build(points, sparseElevations)
        assertEquals(3, scrubber.samples.size)
        val mid = scrubber.sampleAt(0.5)
        assertNotNull(mid)
        assertTrue(abs(mid.elevationMeters - 125.0) < 0.5)

        val noDem = ElevationProfileScrubber.build(points, listOf(null, null, null))
        assertTrue(noDem.isEmpty)
        assertNull(noDem.sampleAt(0.5))
    }
}
