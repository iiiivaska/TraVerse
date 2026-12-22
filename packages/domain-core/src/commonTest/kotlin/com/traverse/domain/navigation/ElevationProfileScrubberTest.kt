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
        assertEquals(ElevationProfileScrubber.MAX_SAMPLES, scrubber.samples.size)
        val mid = scrubber.sampleAt(0.5)
        assertNotNull(mid)
        assertTrue(abs(mid.elevationMeters - 125.0) < 0.5)

        val noDem = ElevationProfileScrubber.build(points, listOf(null, null, null))
        assertTrue(noDem.isEmpty)
        assertNull(noDem.sampleAt(0.5))
    }

    @Test
    fun followsExact90DegreeCornerOn3PointLRouteAndPreservesSharpElevationPeakOnLongRoute() {
        // 3-vertex L-shaped route: (0,0) -> (0, 0.001) [~111.3 m East] -> (0.009, 0.001) [~1000.8 m North]
        val corner = GeoCoordinate(0.0, 0.001)
        val lRoute = listOf(
            GeoCoordinate(0.0, 0.0),
            corner,
            GeoCoordinate(0.009, 0.001),
        )
        val lElevations = listOf(100.0, 120.0, 220.0)

        val lScrubber = ElevationProfileScrubber.build(lRoute, lElevations)
        // Must NOT clamp sample count to validPoints.size (3); emits full 128 equidistant samples!
        assertEquals(ElevationProfileScrubber.MAX_SAMPLES, lScrubber.samples.size)

        // fraction = 0.1 corresponds to ~111.2 m (right at the 90-degree corner, NOT 126 m off on chord!)
        val atCorner = lScrubber.sampleAt(0.1)
        assertNotNull(atCorner)
        val distToCorner = RouteManeuverExtractor.haversineMeters(
            atCorner.coordinate.latDeg,
            atCorner.coordinate.lonDeg,
            corner.latDeg,
            corner.lonDeg,
        )
        assertTrue(distToCorner < 2.0, "Cursor must stay strictly on the 90° corner, was ${distToCorner}m away")
        assertTrue(abs(atCorner.elevationMeters - 120.0) < 0.5)

        // Midpoint along North leg (fraction = 0.55) must remain strictly on lon = 0.001
        val northLeg = lScrubber.sampleAt(0.55)
        assertNotNull(northLeg)
        assertTrue(abs(northLeg.coordinate.lonDeg - 0.001) < 1e-6, "Cursor cut corner off North leg: ${northLeg.coordinate.lonDeg}")

        // Long 10 km route (500 points) with a sharp peak at exact midpoint (5.0 km, +200 m summit)
        val longPoints = List(501) { idx -> offset(idx * 20.0) }
        val longElevations = List(501) { idx ->
            when {
                idx <= 245 -> 100.0
                idx <= 250 -> 100.0 + (idx - 245) * 40.0 // sharp +200 m spike over 100 m
                idx <= 255 -> 300.0 - (idx - 250) * 40.0 // sharp -200 m drop over 100 m
                else -> 100.0
            }
        }
        val peakScrubber = ElevationProfileScrubber.build(longPoints, longElevations)
        assertEquals(ElevationProfileScrubber.MAX_SAMPLES, peakScrubber.samples.size)
        val summit = peakScrubber.sampleAt(0.5)
        assertNotNull(summit)
        assertTrue(abs(summit.elevationMeters - 300.0) < 0.1, "Exact O(log N) polyline lookup must hit sharp summit, got ${summit.elevationMeters}")
        assertTrue(abs(summit.distanceKm - 5.0) < 0.02)
    }

    @Test
    fun interpolatesShortestArcAcrossAntimeridianWithoutJumpingToZeroLongitude() {
        val points = listOf(
            GeoCoordinate(66.0, 179.999),
            GeoCoordinate(66.0, -179.999),
        )
        val scrubber = ElevationProfileScrubber.build(points, listOf(50.0, 70.0))
        val mid = scrubber.sampleAt(0.5)
        assertNotNull(mid)
        assertTrue(abs(mid.coordinate.lonDeg) >= 179.999, "Antimeridian midpoint must stay near ±180°, got ${mid.coordinate.lonDeg}")
        assertTrue(abs(mid.coordinate.latDeg - 66.0) < 1e-6)
        assertTrue(abs(mid.elevationMeters - 60.0) < 0.1)

        val quarter = scrubber.sampleAt(0.25)
        assertNotNull(quarter)
        assertTrue(quarter.coordinate.lonDeg > 179.999, "Quarter point must lie on +179.9995°, got ${quarter.coordinate.lonDeg}")

        val threeQuarter = scrubber.sampleAt(0.75)
        assertNotNull(threeQuarter)
        assertTrue(threeQuarter.coordinate.lonDeg < -179.999, "Three-quarter point must lie on -179.9995°, got ${threeQuarter.coordinate.lonDeg}")
    }
}
