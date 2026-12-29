package com.traverse.domain.timelapse

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimeLapseVideoExportPlannerTest {
    private val rng = Random(2202)
    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    private fun refMercatorX(lonDeg: Double): Double = (lonDeg + 180.0) / 360.0

    private fun refMercatorY(latDeg: Double): Double {
        val sinLat = sin(latDeg * PI / 180.0)
        return 0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)
    }

    @Test
    fun webMercatorProjectorMatchesReferenceFormulaWithinSubPixelTolerance() {
        val frame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat = 55.65,
            maxLat = 55.85,
            minLon = 37.45,
            maxLon = 37.75,
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
            safeTopPx = 120,
            safeBottomPx = 140,
            safeSidePx = 48,
        )

        val worldSize = 512.0 * 2.0.pow(frame.zoom)
        val centerX = refMercatorX(frame.centerLonDeg)
        val centerY = refMercatorY(frame.centerLatDeg)

        val testPoints = listOf(
            GeoCoordinate(55.7558, 37.6173),
            GeoCoordinate(55.65, 37.45),
            GeoCoordinate(55.85, 37.75),
            GeoCoordinate(55.71, 37.55),
            GeoCoordinate(55.82, 37.68),
        )

        for (pt in testPoints) {
            val projected = frame.project(pt)
            val expectedX = frame.widthPx * 0.5 + (refMercatorX(pt.lonDeg) - centerX) * worldSize
            val expectedY = frame.heightPx * 0.5 + (refMercatorY(pt.latDeg) - centerY) * worldSize
            assertTrue(abs(projected.x - expectedX) < 0.05, "X drift exceeded 0.05 px: ${projected.x} vs $expectedX")
            assertTrue(abs(projected.y - expectedY) < 0.05, "Y drift exceeded 0.05 px: ${projected.y} vs $expectedY")

            // Fitted points must stay inside safe margins.
            assertTrue(projected.x >= 47.95 && projected.x <= 1080.0 - 47.95)
            assertTrue(projected.y >= 119.95 && projected.y <= 1920.0 - 139.95)

            // Inverse unproject round-trips cleanly.
            val unprojected = frame.unproject(projected.x, projected.y)
            assertTrue(abs(unprojected.latDeg - pt.latDeg) < 1e-7)
            assertTrue(abs(unprojected.lonDeg - pt.lonDeg) < 1e-7)
        }
    }

    @Test
    fun webMercatorProjectorHandlesAntimeridianWrapAndMinimumSpanClamp() {
        assertEquals(0.2, WebMercatorFrameProjector.normalizeDeltaLonDeg(-359.8), 1e-9)
        assertEquals(-0.2, WebMercatorFrameProjector.normalizeDeltaLonDeg(359.8), 1e-9)

        // Antimeridian crossing bounds (179.7E to 179.7W -> 0.6 deg span centered on 180).
        val antiFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat = -16.8,
            maxLat = -16.5,
            minLon = 179.7,
            maxLon = -179.7,
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
        )
        assertTrue(antiFrame.crossesAntimeridian)
        val westPx = antiFrame.project(-16.65, 179.7)
        val eastPx = antiFrame.project(-16.65, -179.7)
        assertTrue(westPx.x < antiFrame.widthPx * 0.5, "179.7E must project left of antimeridian center")
        assertTrue(eastPx.x > antiFrame.widthPx * 0.5, "179.7W must project right of antimeridian center")
        assertTrue(abs((antiFrame.widthPx - eastPx.x) - westPx.x) < 0.05)

        // Single-neighborhood 100 m cluster MUST clamp to >= 2.5 km span so Home zone boundaries are never framed tightly.
        val tinyFrame = WebMercatorFrameProjector.fitToGeoBounds(
            minLat = 55.7500,
            maxLat = 55.7509,
            minLon = 37.6100,
            maxLon = 37.6115,
            viewportWidthPx = 1080,
            viewportHeightPx = 1920,
            minSpanMeters = 2_500.0,
        )
        val latSpanMeters = (tinyFrame.maxLat - tinyFrame.minLat) * WebMercatorFrameProjector.METERS_PER_DEG_LAT
        val lonSpanMeters = (tinyFrame.maxLon - tinyFrame.minLon) *
            WebMercatorFrameProjector.METERS_PER_DEG_LAT *
            cos(55.75 * PI / 180.0)
        assertTrue(latSpanMeters >= 2_500.0, "latSpanMeters=$latSpanMeters must be >= 2500 m")
        assertTrue(lonSpanMeters >= 2_500.0, "lonSpanMeters=$lonSpanMeters must be >= 2500 m")
    }

    @Test
    fun plannerRejectsEmptyAndHealthKitOnlyInputsUnderApple513() {
        val empty = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = emptyList(),
            rideSummaries = emptyList(),
            activePrivacyZones = emptyList(),
            hexCenterResolver = { null },
            privacyTrimSeed = 42L,
        )
        val emptyRejected = assertIs<TimeLapseVideoExportPlanResult.Rejected>(empty)
        assertEquals(TimeLapseVideoExportRejectionReason.NO_SHAREABLE_DATA, emptyRejected.reason)

        val hkHex = Hex(HexId(0x8a1f1d48a4b7fffL), 1_000L, Hex.PROVENANCE_APPLE_HEALTHKIT)
        val hkOnly = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = listOf(hkHex),
            rideSummaries = emptyList(),
            activePrivacyZones = emptyList(),
            hexCenterResolver = { GeoCoordinate(55.75, 37.61) },
            privacyTrimSeed = 42L,
        )
        val hkRejected = assertIs<TimeLapseVideoExportPlanResult.Rejected>(hkOnly)
        assertEquals(TimeLapseVideoExportRejectionReason.NO_SHAREABLE_DATA, hkRejected.reason)
        assertEquals(1, hkRejected.excludedHealthKitHexCount)
    }

    @Test
    fun plannerComputesCameraBboxStrictlyAfterPrivacyZoneMaskingUsingEffectiveCenter() {
        // Home raw center at (55.7500, 37.6000) with persisted jitter shifting effectiveCenter east by +0.0020 (~125 m).
        val homeZone = PrivacyZone(
            id = id(),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7500,
            centerLonDeg = 37.6000,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0020,
            createdAtMs = 1_000L,
            active = true,
        )

        val maskedNearHome = HexId(101L)
        val maskedByJitterAndTrim = HexId(102L)
        val farSurvivingA = HexId(201L)
        val farSurvivingB = HexId(202L)
        val hkExcluded = HexId(301L)

        // maskedByJitterAndTrim sits ~640 m east of raw center (outside raw 500 m) but ~515 m east of effectiveCenter (inside 500 m + trim[50..150 m]!).
        val coords = mapOf(
            maskedNearHome to GeoCoordinate(55.7500, 37.6000),
            maskedByJitterAndTrim to GeoCoordinate(55.7500, 37.6102),
            farSurvivingA to GeoCoordinate(55.9000, 37.8000),
            farSurvivingB to GeoCoordinate(55.9400, 37.8600),
            hkExcluded to GeoCoordinate(54.0000, 35.0000), // Far south-west; must NOT affect camera bbox!
        )

        val hexes = listOf(
            Hex(maskedNearHome, 10_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(maskedByJitterAndTrim, 15_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(farSurvivingA, 20_000L, Hex.PROVENANCE_NATIVE_GPS),
            Hex(farSurvivingB, 30_000L, Hex.PROVENANCE_FILE_IMPORT_FIT),
            Hex(hkExcluded, 25_000L, Hex.PROVENANCE_APPLE_HEALTHKIT),
        )
        val riderId = id()
        val rides = listOf(
            RideSummary(
                id = id(1_765_094_410_000L),
                riderId = riderId,
                startedAtMs = 19_000L,
                endedAtMs = 20_000L,
                distanceMeters = 12_500.0,
                unlockedHexCount = 1,
                provenance = RideProvenance(SourceProvider.NATIVE_GPS),
            ),
            RideSummary(
                id = id(1_765_094_420_000L),
                riderId = riderId,
                startedAtMs = 24_000L,
                endedAtMs = 25_000L,
                distanceMeters = 99_000.0,
                unlockedHexCount = 1,
                provenance = RideProvenance(SourceProvider.APPLE_HEALTHKIT),
            ),
            RideSummary(
                id = id(1_765_094_430_000L),
                riderId = riderId,
                startedAtMs = 29_000L,
                endedAtMs = 30_000L,
                distanceMeters = 18_500.0,
                unlockedHexCount = 1,
                provenance = RideProvenance(SourceProvider.FILE_IMPORT_FIT),
            ),
        )

        val result = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = hexes,
            rideSummaries = rides,
            activePrivacyZones = listOf(homeZone),
            hexCenterResolver = { coords[it] },
            privacyTrimSeed = 12345L,
            resolution = TimeLapseVideoResolution.HD_1080P,
            totalRideableHexCount = 100L,
            cityNameRu = "Москва",
            periodLabelRu = "Сентябрь 2026",
        )

        val plan = assertIs<TimeLapseVideoExportPlanResult.Ready>(result).plan
        assertEquals(2, plan.timeline.totalHexCount)
        assertEquals(setOf(farSurvivingA, farSurvivingB), plan.timeline.sortedHexes.map { it.hexId }.toSet())
        assertEquals(2, plan.timeline.totalRideCount)
        assertEquals(31.0, plan.timeline.totalDistanceKm, 1e-6)
        assertEquals(1, plan.timeline.excludedHealthKitRideCount)
        assertEquals(2, plan.timeline.maskedPrivacyZoneHexCount)

        // Camera center must sit tightly around surviving hexes (55.92, 37.83), NEVER pulled south-west toward Home (55.75, 37.60) or HK (54.0, 35.0)!
        assertTrue(abs(plan.cameraFrame.centerLatDeg - 55.92) < 0.01, "Camera lat leaked masked/HK data: ${plan.cameraFrame.centerLatDeg}")
        assertTrue(abs(plan.cameraFrame.centerLonDeg - 37.83) < 0.01, "Camera lon leaked masked/HK data: ${plan.cameraFrame.centerLonDeg}")
        assertTrue(plan.hasActivePrivacyZone)
        assertEquals("Дом скрыт · 500 м", plan.privacyBadgeTextRu)
        assertEquals(1, plan.appliedPrivacyCircles.size)
        assertEquals(homeZone.effectiveCenterLatDeg, plan.appliedPrivacyCircles.first().centerLatDeg)
        assertEquals(homeZone.effectiveCenterLonDeg, plan.appliedPrivacyCircles.first().centerLonDeg)
        assertTrue(plan.appliedPrivacyCircles.first().radiusMeters in 550.0..650.0)
    }

    @Test
    fun plannerGeneratesExact210FramesWithContourDirtyOptimizationAndHonestPrivacyFlag() {
        val hexIds = (1..6).map { HexId(1_000L + it) }
        val coords = hexIds.mapIndexed { idx, hexId ->
            hexId to GeoCoordinate(55.75 + idx * 0.01, 37.60 + idx * 0.01)
        }.toMap()
        val hexes = hexIds.mapIndexed { idx, hexId ->
            Hex(hexId, (idx + 1) * 100_000L, Hex.PROVENANCE_NATIVE_GPS)
        }
        val riderId = id()
        val rides = hexIds.mapIndexed { idx, _ ->
            RideSummary(
                id = id(1_765_094_400_000L + idx * 1_000L),
                riderId = riderId,
                startedAtMs = (idx + 1) * 100_000L - 10_000L,
                endedAtMs = (idx + 1) * 100_000L,
                distanceMeters = 5_000.0,
                unlockedHexCount = 1,
                provenance = RideProvenance(SourceProvider.NATIVE_GPS),
            )
        }
        val inactiveHome = PrivacyZone(
            id = id(),
            name = "Old Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.75,
            centerLonDeg = 37.60,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0,
            createdAtMs = 1_000L,
            active = false,
        )

        val plan = assertIs<TimeLapseVideoExportPlanResult.Ready>(
            TimeLapseVideoExportPlanner.buildPlan(
                shareSafeUnlockedHexes = hexes,
                rideSummaries = rides,
                activePrivacyZones = listOf(inactiveHome),
                hexCenterResolver = { coords[it] },
                privacyTrimSeed = 99L,
                resolution = TimeLapseVideoResolution.negotiate(supports1080p = false, isLowRamDevice = true),
                totalRideableHexCount = 1_000L,
                cityNameRu = "Москва",
            ),
        ).plan

        assertEquals(TimeLapseVideoResolution.HD_720P, plan.resolution)
        assertEquals(720, plan.cameraFrame.widthPx)
        assertEquals(1280, plan.cameraFrame.heightPx)
        assertEquals(210, plan.totalFrames)
        assertEquals(210, plan.frames.size)
        assertEquals(30, plan.fps)
        assertEquals(7.0, plan.durationSeconds)

        // Honest privacy badge: inactive zone must NOT show "Дом скрыт".
        assertFalse(plan.hasActivePrivacyZone)
        assertNull(plan.privacyBadgeTextRu)
        assertTrue(plan.appliedPrivacyCircles.isEmpty())

        // Opening hold frames 0..23
        for (i in 0..23) {
            val f = plan.frames[i]
            assertEquals(TimeLapseVideoPhase.OPENING_HOLD, f.phase)
            assertEquals(0, f.revealedHexCount)
            assertEquals(i == 0, f.contourDirty)
            assertEquals(1.0, f.openingPillAlpha)
            assertEquals(0.0, f.footerFadeAlpha)
            assertEquals(1.0, f.scaleFactor)
        }

        // Growth frames 24..173 are monotonic in revealedHexCount & presentationTimeNs.
        var prevPts = -1L
        var prevRevealed = 0
        for (f in plan.frames) {
            assertTrue(f.presentationTimeNs > prevPts)
            assertTrue(f.revealedHexCount >= prevRevealed)
            prevPts = f.presentationTimeNs
            prevRevealed = f.revealedHexCount
        }
        assertEquals(TimeLapseVideoPhase.GROWTH, plan.frames[24].phase)
        assertEquals(1, plan.frames[24].revealedHexCount)
        assertTrue(plan.frames[24].contourDirty)
        assertNotNull(plan.frames[24].activeRideHighlightCoord)
        assertEquals(TimeLapseVideoPhase.GROWTH, plan.frames[173].phase)
        assertEquals(6, plan.frames[173].revealedHexCount)
        assertEquals(6, plan.frames[173].cityPercentTenths) // 6 / 1000 * 1000 = 6 tenths (0.6%)

        // Final hold frames 174..209: gentle 4% zoom-out (1.0 -> 0.96), footer fade-in (0.0 -> 1.0), 0 contour rebuilds!
        assertEquals(TimeLapseVideoPhase.FINAL_HOLD, plan.frames[174].phase)
        assertEquals(1.0, plan.frames[174].scaleFactor, 1e-9)
        assertEquals(0.0, plan.frames[174].footerFadeAlpha, 1e-9)
        assertEquals(0.96, plan.frames[209].scaleFactor, 1e-9)
        assertEquals(1.0, plan.frames[209].footerFadeAlpha, 1e-9)
        for (i in 174..209) {
            assertFalse(plan.frames[i].contourDirty, "Final hold frame $i must not rebuild contour")
        }

        // Contour rebuilds ONLY on frame 0 + each of the 6 revealed-count transitions = 7 (not 210!).
        assertEquals(7, plan.contourRebuildFrameCount)
        assertEquals(TimeLapseVideoResolution.HD_1080P, TimeLapseVideoResolution.negotiate(supports1080p = true, isLowRamDevice = false))
        assertEquals(TimeLapseVideoResolution.HD_720P, TimeLapseVideoResolution.negotiate(supports1080p = true, isLowRamDevice = true))
    }

    @Test
    fun plannerAllowsOnDeviceHealthVisualExportOnlyWhenExplicitlyOptedInWithMandatoryPrivacyMask() {
        val homeZone = PrivacyZone(
            id = id(),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7500,
            centerLonDeg = 37.6000,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0,
            createdAtMs = 1_000L,
            active = true,
        )
        val homeHkHex = HexId(901L)
        val outerHkHexA = HexId(902L)
        val outerHkHexB = HexId(903L)
        val coords = mapOf(
            homeHkHex to GeoCoordinate(55.7500, 37.6000),
            outerHkHexA to GeoCoordinate(55.9000, 37.8000),
            outerHkHexB to GeoCoordinate(55.9400, 37.8600),
        )
        val hkHexes = listOf(
            Hex(homeHkHex, 10_000L, Hex.PROVENANCE_APPLE_HEALTHKIT),
            Hex(outerHkHexA, 20_000L, Hex.PROVENANCE_APPLE_HEALTHKIT),
            Hex(outerHkHexB, 30_000L, Hex.PROVENANCE_APPLE_HEALTHKIT),
        )
        val hkRide = RideSummary(
            id = id(1_765_094_410_000L),
            riderId = id(),
            startedAtMs = 10_000L,
            endedAtMs = 30_000L,
            distanceMeters = 14_500.0,
            unlockedHexCount = 3,
            provenance = RideProvenance(SourceProvider.APPLE_HEALTHKIT),
        )

        // Default (allowOnDeviceHealthVisualExport = false) MUST fail closed.
        val defaultRes = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = hkHexes,
            rideSummaries = listOf(hkRide),
            activePrivacyZones = listOf(homeZone),
            hexCenterResolver = { coords[it] },
            privacyTrimSeed = 77L,
        )
        assertIs<TimeLapseVideoExportPlanResult.Rejected>(defaultRes)

        // Explicit opt-in (allowOnDeviceHealthVisualExport = true) builds privacy-masked 210-frame plan.
        val optInRes = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes = hkHexes,
            rideSummaries = listOf(hkRide),
            activePrivacyZones = listOf(homeZone),
            hexCenterResolver = { coords[it] },
            privacyTrimSeed = 77L,
            cityNameRu = "Москва",
            allowOnDeviceHealthVisualExport = true,
        )
        val plan = assertIs<TimeLapseVideoExportPlanResult.Ready>(optInRes).plan
        assertEquals(210, plan.totalFrames)
        assertEquals(setOf(outerHkHexA, outerHkHexB), plan.timeline.sortedHexes.map { it.hexId }.toSet())
        assertEquals(1, plan.timeline.maskedPrivacyZoneHexCount)
        assertTrue(plan.hasActivePrivacyZone)
        assertEquals("Дом скрыт · 500 м", plan.privacyBadgeTextRu)
        assertTrue(abs(plan.cameraFrame.centerLatDeg - 55.92) < 0.01)
    }
}
