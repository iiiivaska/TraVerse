package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RegionBBox
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapCameraTrackingEngineTest {
    private val origin = GeoCoordinate(55.7558, 37.6173)

    private fun offsetFrom(start: GeoCoordinate, bearingDeg: Double, meters: Double): GeoCoordinate {
        val rad = bearingDeg * PI / 180.0
        val dLat = (cos(rad) * meters) / 111_320.0
        val dLon = (sin(rad) * meters) / (111_320.0 * cos(start.latDeg * PI / 180.0))
        return GeoCoordinate(start.latDeg + dLat, start.lonDeg + dLon)
    }

    @Test
    fun circularShortestArcWrapsAcrossNorthWithout358DegreeSpinAndEnforces2DegDeadband() {
        assertEquals(2.0, MapCameraTrackingEngine.shortestAngularDeltaDeg(359.0, 1.0), 1e-6)
        assertEquals(-2.0, MapCameraTrackingEngine.shortestAngularDeltaDeg(1.0, 359.0), 1e-6)
        assertEquals(180.0, MapCameraTrackingEngine.shortestAngularDeltaDeg(0.0, 180.0), 1e-6)
        assertEquals(0.0, MapCameraTrackingEngine.shortestAngularDeltaDeg(360.0, 0.0), 1e-6)

        // Smoothing across 359° -> 1° with alpha=0.30 moves clockwise to 359.6°, NEVER back through 180°
        val acrossNorth = MapCameraTrackingEngine.smoothHeadingDeg(
            previousDeg = 359.0,
            rawDeg = 1.0,
            alpha = MapCameraTrackingEngine.ALPHA_MOVING_GPS,
        )
        assertEquals(359.6, acrossNorth, 1e-6)

        // Deadband < 2.0° holds exact previous angle
        val insideDeadband = MapCameraTrackingEngine.smoothHeadingDeg(
            previousDeg = 120.0,
            rawDeg = 121.9,
            alpha = MapCameraTrackingEngine.ALPHA_MOVING_GPS,
        )
        assertEquals(120.0, insideDeadband, 1e-6)

        // Exactly 2.0° exits deadband and smooths
        val atDeadband = MapCameraTrackingEngine.smoothHeadingDeg(
            previousDeg = 120.0,
            rawDeg = 122.0,
            alpha = MapCameraTrackingEngine.ALPHA_MOVING_GPS,
        )
        assertEquals(120.6, atDeadband, 1e-6)
    }

    @Test
    fun resolvesThreeTierHeadingPriorityIncludingSimulatorDisplacementAndCompassAccuracy() {
        val east10m = offsetFrom(origin, bearingDeg = 90.0, meters = 10.0)
        val east2m = offsetFrom(origin, bearingDeg = 90.0, meters = 2.0)

        // Tier 1: Moving GPS >= 1.5 m/s with valid course beats displacement & compass
        val tier1 = MapCameraTrackingEngine.resolveHeadingDegrees(
            speedMps = 4.2,
            gpsCourseDeg = 185.0,
            previousFix = origin,
            currentFix = east10m,
            compassHeadingDeg = 10.0,
            compassAccuracyDeg = 5.0,
            lastStableHeadingDeg = 45.0,
        )
        assertEquals(HeadingSource.GPS_COURSE, tier1.source)
        assertEquals(185.0, assertNotNull(tier1.headingDeg), 1e-6)

        // Tier 2: Missing/negative OS course (Simulator/Emulator) with >= 4 m displacement computes geodesic azimuth
        val tier2 = MapCameraTrackingEngine.resolveHeadingDegrees(
            speedMps = null,
            gpsCourseDeg = -1.0,
            previousFix = origin,
            currentFix = east10m,
            compassHeadingDeg = 10.0,
            compassAccuracyDeg = 5.0,
            lastStableHeadingDeg = 45.0,
        )
        assertEquals(HeadingSource.DISPLACEMENT_AZIMUTH, tier2.source)
        assertTrue(abs(assertNotNull(tier2.headingDeg) - 90.0) < 0.5, "Expected ~90° East, got ${tier2.headingDeg}")

        // Tier 3: Stationary (< 1.5 m/s, displacement < 4 m) with accurate compass (<= 35°)
        val tier3 = MapCameraTrackingEngine.resolveHeadingDegrees(
            speedMps = 0.4,
            gpsCourseDeg = -1.0,
            previousFix = origin,
            currentFix = east2m,
            compassHeadingDeg = 215.0,
            compassAccuracyDeg = 20.0,
            lastStableHeadingDeg = 45.0,
        )
        assertEquals(HeadingSource.COMPASS, tier3.source)
        assertEquals(215.0, assertNotNull(tier3.headingDeg), 1e-6)
        assertEquals(MapCameraTrackingEngine.ALPHA_COMPASS, tier3.smoothingAlpha)

        // Tier 4: Stationary with noisy compass (> 35°) holds last stable heading
        val tier4 = MapCameraTrackingEngine.resolveHeadingDegrees(
            speedMps = 0.2,
            gpsCourseDeg = null,
            previousFix = origin,
            currentFix = east2m,
            compassHeadingDeg = 310.0,
            compassAccuracyDeg = 55.0,
            lastStableHeadingDeg = 45.0,
        )
        assertEquals(HeadingSource.HELD_LAST_STABLE, tier4.source)
        assertEquals(45.0, assertNotNull(tier4.headingDeg), 1e-6)

        // Stateful engine accumulates 1 Hz simulator steps of 2.5 m until >= 4 m displacement triggers azimuth
        val engine = MapCameraTrackingEngine(initialMode = MapCameraTrackingMode.FOLLOW_HEADING_UP)
        val p0 = origin
        val p1 = offsetFrom(p0, bearingDeg = 45.0, meters = 2.5)
        val p2 = offsetFrom(p0, bearingDeg = 45.0, meters = 5.0)
        engine.onLocationUpdate(p0, speedMps = null, gpsCourseDeg = null, nowMs = 1_000L, isActiveRideRecording = true)
        val snap1 = engine.onLocationUpdate(p1, speedMps = null, gpsCourseDeg = null, nowMs = 2_000L, isActiveRideRecording = true)
        assertEquals(HeadingSource.NONE, snap1.headingSource)
        val snap2 = engine.onLocationUpdate(p2, speedMps = null, gpsCourseDeg = null, nowMs = 3_000L, isActiveRideRecording = true)
        assertEquals(HeadingSource.DISPLACEMENT_AZIMUTH, snap2.headingSource)
        assertTrue(abs(snap2.cameraBearingDeg - 45.0) < 0.5)
    }

    @Test
    fun gestureBreakAutoRecentersAfterEightSecondsInActiveHudAndRespectsReduceMotion() {
        val engine = MapCameraTrackingEngine(
            initialMode = MapCameraTrackingMode.FOLLOW_HEADING_UP,
            reduceMotion = false,
        )
        val headingSnap = engine.onLocationUpdate(
            fix = origin,
            speedMps = 6.0,
            gpsCourseDeg = 135.0,
            nowMs = 10_000L,
            isActiveRideRecording = true,
        )
        assertEquals(MapCameraTrackingMode.FOLLOW_HEADING_UP, headingSnap.mode)
        assertEquals(135.0, headingSnap.cameraBearingDeg, 1e-6)
        assertEquals(28.0, headingSnap.cameraPitchDeg, 1e-6)
        assertTrue(headingSnap.shouldShowCompassRose)
        assertTrue(headingSnap.animateCamera)

        // Human pan gesture enters FREE_PAN with 8s countdown
        val panned = engine.onUserPanOrRotateGesture(
            nowMs = 20_000L,
            currentCameraBearingDeg = 140.0,
            isActiveRideRecording = true,
        )
        assertEquals(MapCameraTrackingMode.FREE_PAN, panned.mode)
        assertEquals(8, panned.autoRecenterRemainingSeconds)
        assertEquals("↺ К КУРСУ · 8с", MapCameraTrackingEngine.formatAutoRecenterPillRu(panned.autoRecenterRemainingSeconds!!))
        assertEquals(0.0, panned.cameraPitchDeg)

        // At 7.999 s still FREE_PAN with 1 s remaining
        val tick7999 = engine.onTick(nowMs = 27_999L, isActiveRideRecording = true)
        assertEquals(MapCameraTrackingMode.FREE_PAN, tick7999.mode)
        assertEquals(1, tick7999.autoRecenterRemainingSeconds)

        // At 8.000 s auto-recenter restores FOLLOW_HEADING_UP
        val tick8000 = engine.onTick(nowMs = 28_000L, isActiveRideRecording = true)
        assertEquals(MapCameraTrackingMode.FOLLOW_HEADING_UP, tick8000.mode)
        assertNull(tick8000.autoRecenterRemainingSeconds)
        assertEquals(28.0, tick8000.cameraPitchDeg)

        // Reduce Motion zeroes pitch and disables camera animations
        val reduced = engine.setReduceMotion(enabled = true, nowMs = 29_000L, isActiveRideRecording = true)
        assertEquals(0.0, reduced.cameraPitchDeg)
        assertFalse(reduced.animateCamera)

        // Atlas browsing (isActiveRideRecording = false) does NOT auto-recenter
        engine.onUserPanOrRotateGesture(nowMs = 30_000L, currentCameraBearingDeg = 35.0, isActiveRideRecording = false)
        val atlasAfter20s = engine.onTick(nowMs = 50_000L, isActiveRideRecording = false)
        assertEquals(MapCameraTrackingMode.FREE_PAN, atlasAfter20s.mode)
        assertNull(atlasAfter20s.autoRecenterRemainingSeconds)

        // Compass rose tap resets FREE_PAN bearing to 0°
        val northReset = engine.onCompassRoseTapped(nowMs = 51_000L, isActiveRideRecording = false)
        assertEquals(MapCameraTrackingMode.FREE_PAN, northReset.mode)
        assertEquals(0.0, northReset.cameraBearingDeg)
        assertFalse(northReset.shouldShowCompassRose)

        // Tracking button cycle: FREE_PAN -> FOLLOW_NORTH_UP -> FOLLOW_HEADING_UP -> FOLLOW_NORTH_UP
        assertEquals(MapCameraTrackingMode.FOLLOW_NORTH_UP, engine.onCycleTrackingButtonTapped().mode)
        assertEquals(MapCameraTrackingMode.FOLLOW_HEADING_UP, engine.onCycleTrackingButtonTapped().mode)
        assertEquals(MapCameraTrackingMode.FOLLOW_NORTH_UP, engine.onCycleTrackingButtonTapped().mode)
    }

    @Test
    fun classifiesGpsSignalQualityAndOfflinePackCoverage() {
        assertEquals(GpsSignalQuality.EXCELLENT, MapCameraTrackingEngine.classifyGpsSignal(true, 5.2, 1_000L))
        assertEquals("GPS ±5 м", MapCameraTrackingEngine.formatGpsAccuracyPillRu(GpsSignalQuality.EXCELLENT, 5.2))
        assertEquals(GpsSignalQuality.GOOD, MapCameraTrackingEngine.classifyGpsSignal(true, 22.0, 2_000L))
        assertEquals(GpsSignalQuality.WEAK, MapCameraTrackingEngine.classifyGpsSignal(true, 38.0, 3_000L))
        assertEquals(GpsSignalQuality.POOR_FILTERED, MapCameraTrackingEngine.classifyGpsSignal(true, 48.0, 3_000L))
        assertEquals("GPS ±48 м · СЛАБЫЙ", MapCameraTrackingEngine.formatGpsAccuracyPillRu(GpsSignalQuality.POOR_FILTERED, 48.0))
        assertEquals(GpsSignalQuality.NO_SIGNAL, MapCameraTrackingEngine.classifyGpsSignal(false, 4.0, 0L))
        assertEquals(GpsSignalQuality.NO_SIGNAL, MapCameraTrackingEngine.classifyGpsSignal(true, 4.0, 12_001L))
        assertEquals(GpsSignalQuality.NO_SIGNAL, MapCameraTrackingEngine.classifyGpsSignal(true, 0.0, 0L))
        assertEquals("НЕТ GPS", MapCameraTrackingEngine.formatGpsAccuracyPillRu(GpsSignalQuality.NO_SIGNAL, null))

        val moscowPack = PackCoverageCandidate(
            packId = "ru-mow-moscow",
            name = "Москва",
            bbox = RegionBBox(55.50, 56.00, 37.30, 37.90),
            isDownloaded = true,
        )
        val spbPack = PackCoverageCandidate(
            packId = "ru-spe-spb",
            name = "Санкт-Петербург",
            bbox = RegionBBox(59.70, 60.20, 30.00, 30.70),
            isDownloaded = true,
        )
        val minskNotDownloaded = PackCoverageCandidate(
            packId = "by-hm-minsk",
            name = "Минск",
            bbox = RegionBBox(53.75, 54.05, 27.35, 27.80),
            isDownloaded = false,
        )

        val noPacks = MapCameraTrackingEngine.classifyOfflineCoverage(origin, null, listOf(minskNotDownloaded))
        assertEquals(OfflineCoverageStatus.NO_PACK_INSTALLED, noPacks.status)

        val inActive = MapCameraTrackingEngine.classifyOfflineCoverage(
            targetCoordinate = origin,
            activePackId = "ru-mow-moscow",
            packs = listOf(moscowPack, spbPack),
        )
        assertEquals(OfflineCoverageStatus.ACTIVE_PACK_COVERED, inActive.status)
        assertEquals("МОСКВА · ОФЛАЙН ✓", inActive.badgeTextRu)

        val inOtherDownloaded = MapCameraTrackingEngine.classifyOfflineCoverage(
            targetCoordinate = GeoCoordinate(59.9343, 30.3351),
            activePackId = "ru-mow-moscow",
            packs = listOf(moscowPack, spbPack),
        )
        assertEquals(OfflineCoverageStatus.OTHER_DOWNLOADED_PACK_AVAILABLE, inOtherDownloaded.status)
        assertEquals("ru-spe-spb", inOtherDownloaded.suggestedPackId)
        assertEquals("ДОСТУПЕН ПАК «САНКТ-ПЕТЕРБУРГ» · ПЕРЕКЛЮЧИТЬ", inOtherDownloaded.badgeTextRu)

        val worldOnly = MapCameraTrackingEngine.classifyOfflineCoverage(
            targetCoordinate = GeoCoordinate(53.9006, 27.5590),
            activePackId = "ru-mow-moscow",
            packs = listOf(moscowPack, spbPack, minskNotDownloaded),
        )
        assertEquals(OfflineCoverageStatus.WORLD_OVERVIEW_ONLY, worldOnly.status)
        assertEquals("ОБЗОР МИРА z0–z6 · СКАЧАТЬ КАРТУ ГОРОДА", worldOnly.badgeTextRu)
    }
}
