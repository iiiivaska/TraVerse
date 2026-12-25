package com.traverse.domain.fog

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FogZoomLodPolicyTest {
    @Test
    fun initialTierSelectionUsesNominalThresholds() {
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(zoom = 7.0, currentTier = null))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(zoom = 8.49, currentTier = null))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(zoom = 8.5, currentTier = null))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(zoom = 10.99, currentTier = null))
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(zoom = 11.0, currentTier = null))
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(zoom = 15.5, currentTier = null))
    }

    @Test
    fun hysteresisPreventsChatterAcrossAllFourBoundaries() {
        // MACRO_RES7 stays sticky until >= 8.65.
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(8.35, FogZoomLodTier.MACRO_RES7))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(8.50, FogZoomLodTier.MACRO_RES7))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(8.64, FogZoomLodTier.MACRO_RES7))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(8.65, FogZoomLodTier.MACRO_RES7))

        // CITY_RES8 stays sticky across [8.35, 11.15).
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(8.35, FogZoomLodTier.CITY_RES8))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(8.34, FogZoomLodTier.CITY_RES8))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(11.00, FogZoomLodTier.CITY_RES8))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(11.14, FogZoomLodTier.CITY_RES8))
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(11.15, FogZoomLodTier.CITY_RES8))

        // STREET_RES10 stays sticky until < 10.85.
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(11.00, FogZoomLodTier.STREET_RES10))
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(10.85, FogZoomLodTier.STREET_RES10))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(10.84, FogZoomLodTier.STREET_RES10))

        // Direct multi-tier jumps work in one step.
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(13.0, FogZoomLodTier.MACRO_RES7))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(6.5, FogZoomLodTier.STREET_RES10))

        // Non-finite inputs degrade safely.
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(Double.NaN, FogZoomLodTier.STREET_RES10))
        assertEquals(FogZoomLodTier.CITY_RES8, FogZoomLodSelector.selectTier(Double.NaN, null))
        assertEquals(FogZoomLodTier.STREET_RES10, FogZoomLodSelector.selectTier(Double.POSITIVE_INFINITY, FogZoomLodTier.MACRO_RES7))
        assertEquals(FogZoomLodTier.MACRO_RES7, FogZoomLodSelector.selectTier(Double.NEGATIVE_INFINITY, FogZoomLodTier.STREET_RES10))
    }

    @Test
    fun overscannedQueryBoundsAddAtLeast450MetersGuardAndHandleAntimeridianAndPoles() {
        val moscowVisible = FogViewportBounds(
            minLat = 55.74,
            maxLat = 55.76,
            minLon = 37.60,
            maxLon = 37.63,
        )
        val expanded = FogZoomLodSelector.computeOverscannedQueryBounds(
            viewportBounds = moscowVisible,
            lodTier = FogZoomLodTier.STREET_RES10,
            extraGuardMeters = 450.0,
        )
        assertTrue(expanded.contains(moscowVisible))

        val latPadMeters = (moscowVisible.minLat - expanded.minLat) * 111_320.0
        val expectedLatPadMeters = moscowVisible.latSpanDeg * 0.5 * 111_320.0 + 450.0
        assertTrue(latPadMeters >= expectedLatPadMeters - 1.0, "latPadMeters=$latPadMeters < $expectedLatPadMeters")

        val lonPadMeters = (moscowVisible.minLon - expanded.minLon) * 111_320.0 * cos(55.75 * PI / 180.0)
        val expectedLonPadMeters = moscowVisible.lonSpanDeg * 0.5 * 111_320.0 * cos(55.75 * PI / 180.0) + 450.0
        assertTrue(lonPadMeters >= expectedLonPadMeters - 5.0, "lonPadMeters=$lonPadMeters < $expectedLonPadMeters")

        // Antimeridian crossing expansion preserves continuous east-west wrap.
        val pacificVisible = FogViewportBounds(
            minLat = -16.8,
            maxLat = -16.7,
            minLon = 179.85,
            maxLon = 179.95,
        )
        val pacificExpanded = FogZoomLodSelector.computeOverscannedQueryBounds(
            viewportBounds = pacificVisible,
            lodTier = FogZoomLodTier.CITY_RES8,
            extraGuardMeters = 450.0,
        )
        assertTrue(pacificExpanded.crossesAntimeridian, "Expanded Pacific bounds should wrap across antimeridian")
        assertTrue(pacificExpanded.contains(pacificVisible))
        assertNull(pacificExpanded.toRegionBBoxOrNull())

        // Pole clamping stays inside Web Mercator latitude limits.
        val arcticVisible = FogViewportBounds(
            minLat = 84.5,
            maxLat = 85.0,
            minLon = 10.0,
            maxLon = 20.0,
        )
        val arcticExpanded = FogZoomLodSelector.computeOverscannedQueryBounds(
            viewportBounds = arcticVisible,
            lodTier = FogZoomLodTier.MACRO_RES7,
            extraGuardMeters = 450.0,
        )
        assertTrue(arcticExpanded.maxLat <= 85.05112877980659)
        assertTrue(arcticExpanded.minLat >= -85.05112877980659)

        // S1 wraparound containment check: [-170..170] must NOT falsely contain antimeridian arc [165..-165].
        val wideNonCrossing = FogViewportBounds(-10.0, 10.0, -170.0, 170.0)
        val crossingArc = FogViewportBounds(-5.0, 5.0, 165.0, -165.0)
        assertFalse(wideNonCrossing.contains(crossingArc))
    }

    @Test
    fun gestureRefreshPolicyTriggersOnLodChangeZoomDeltaAndPanOutsideOverscan() {
        val visible = FogViewportBounds(55.74, 55.76, 37.60, 37.63)
        val covered = FogZoomLodSelector.computeOverscannedQueryBounds(visible, FogZoomLodTier.STREET_RES10)

        assertFalse(
            FogZoomLodSelector.shouldRefreshForGesture(
                visibleBounds = visible,
                zoom = 13.0,
                coveredBounds = covered,
                lastZoom = 12.5,
                currentTier = FogZoomLodTier.STREET_RES10,
            ),
        )
        assertTrue(
            FogZoomLodSelector.shouldRefreshForGesture(
                visibleBounds = visible,
                zoom = 10.5,
                coveredBounds = covered,
                lastZoom = 11.2,
                currentTier = FogZoomLodTier.STREET_RES10,
            ),
        )
        assertTrue(
            FogZoomLodSelector.shouldRefreshForGesture(
                visibleBounds = visible,
                zoom = 14.5,
                coveredBounds = covered,
                lastZoom = 13.0,
                currentTier = FogZoomLodTier.STREET_RES10,
            ),
        )
        val pannedFar = FogViewportBounds(55.85, 55.87, 37.60, 37.63)
        assertTrue(
            FogZoomLodSelector.shouldRefreshForGesture(
                visibleBounds = pannedFar,
                zoom = 13.0,
                coveredBounds = covered,
                lastZoom = 13.0,
                currentTier = FogZoomLodTier.STREET_RES10,
            ),
        )
    }
}
