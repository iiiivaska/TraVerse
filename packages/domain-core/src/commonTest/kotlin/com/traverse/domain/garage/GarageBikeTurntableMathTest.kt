package com.traverse.domain.garage

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarageBikeTurntableMathTest {

    @Test
    fun canonicalConstantsMatchStudioManifest() {
        assertEquals(48, GarageBikeTurntableMath.DEFAULT_FRAME_COUNT)
        assertEquals(44, GarageBikeTurntableMath.DEFAULT_HERO_FRAME)
        assertEquals(7.5, GarageBikeTurntableMath.DEGREES_PER_FRAME, 1e-9)
        assertEquals(330.0, GarageBikeTurntableMath.frameIndexToAngleDeg(44), 1e-9)
    }

    @Test
    fun normalizeFrameIndexWrapsNegativePositiveAndExtremeValues() {
        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(0))
        assertEquals(47, GarageBikeTurntableMath.normalizeFrameIndex(47))
        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(48))
        assertEquals(1, GarageBikeTurntableMath.normalizeFrameIndex(49))
        assertEquals(47, GarageBikeTurntableMath.normalizeFrameIndex(-1))
        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(-48))
        assertEquals(47, GarageBikeTurntableMath.normalizeFrameIndex(-49))
        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(-96))

        val minIntWrapped = GarageBikeTurntableMath.normalizeFrameIndex(Int.MIN_VALUE, 48)
        assertTrue(minIntWrapped in 0 until 48, "Expected Int.MIN_VALUE wrap in [0, 48), got $minIntWrapped")

        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(5, frameCount = 0))
        assertEquals(0, GarageBikeTurntableMath.normalizeFrameIndex(5, frameCount = -10))
    }

    @Test
    fun angleToFrameIndexMaintainsWrapContinuityAcrossZeroAnd47() {
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(0.0))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(360.0))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(-0.1))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(359.9))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(356.3))
        assertEquals(47, GarageBikeTurntableMath.angleToFrameIndex(356.2))
        assertEquals(47, GarageBikeTurntableMath.angleToFrameIndex(352.5))
        assertEquals(47, GarageBikeTurntableMath.angleToFrameIndex(-7.5))
        assertEquals(44, GarageBikeTurntableMath.angleToFrameIndex(330.0))
        assertEquals(44, GarageBikeTurntableMath.angleToFrameIndex(-30.0))

        for (frame in 0 until 48) {
            val angle = GarageBikeTurntableMath.frameIndexToAngleDeg(frame)
            assertEquals(frame, GarageBikeTurntableMath.angleToFrameIndex(angle))
        }

        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(Double.NaN))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(Double.POSITIVE_INFINITY))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(Double.NEGATIVE_INFINITY))
        assertEquals(0, GarageBikeTurntableMath.angleToFrameIndex(180.0, frameCount = 0))
    }

    @Test
    fun advanceAngleFromDragWrapsCleanlyAndGuardsInvalidInputs() {
        assertEquals(120.0, GarageBikeTurntableMath.advanceAngleFromDrag(0.0, 200.0, 400.0), 1e-6)
        assertEquals(240.0, GarageBikeTurntableMath.advanceAngleFromDrag(0.0, -200.0, 400.0), 1e-6)
        assertEquals(30.0, GarageBikeTurntableMath.advanceAngleFromDrag(330.0, 100.0, 400.0), 1e-6)
        assertEquals(330.0, GarageBikeTurntableMath.advanceAngleFromDrag(30.0, -100.0, 400.0), 1e-6)

        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, Double.NaN, 400.0), 1e-9)
        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, Double.POSITIVE_INFINITY, 400.0), 1e-9)
        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, 100.0, 0.0), 1e-9)
        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, 100.0, -200.0), 1e-9)
        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, 100.0, Double.NaN), 1e-9)
        assertEquals(45.0, GarageBikeTurntableMath.advanceAngleFromDrag(45.0, 100.0, 400.0, Double.NaN), 1e-9)
        assertEquals(0.0, GarageBikeTurntableMath.advanceAngleFromDrag(Double.NaN, 0.0, 400.0), 1e-9)
    }

    @Test
    fun inertiaVelocityAndDampingConvergeSmoothlyAndStopBelowThreshold() {
        val vel = GarageBikeTurntableMath.computeInertiaVelocity(flingVelocityPxPerSec = 800.0, viewportWidthPx = 400.0)
        assertEquals(480.0, vel, 1e-6)

        val clampedMax = GarageBikeTurntableMath.computeInertiaVelocity(50_000.0, 100.0)
        assertEquals(GarageBikeTurntableMath.MAX_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC, clampedMax, 1e-6)
        val clampedMin = GarageBikeTurntableMath.computeInertiaVelocity(-50_000.0, 100.0)
        assertEquals(-GarageBikeTurntableMath.MAX_INERTIA_ANGULAR_VELOCITY_DEG_PER_SEC, clampedMin, 1e-6)

        assertEquals(0.0, GarageBikeTurntableMath.computeInertiaVelocity(1.0, 400.0), 1e-9)
        assertEquals(0.0, GarageBikeTurntableMath.computeInertiaVelocity(Double.NaN, 400.0), 1e-9)
        assertEquals(0.0, GarageBikeTurntableMath.computeInertiaVelocity(500.0, 0.0), 1e-9)
        assertEquals(0.0, GarageBikeTurntableMath.computeInertiaVelocity(500.0, -300.0), 1e-9)

        var angle60 = 10.0
        var omega60 = 420.0
        var steps60 = 0
        while (omega60 != 0.0 && steps60 < 600) {
            val prevAbs = abs(omega60)
            val (nextAngle, nextOmega) = GarageBikeTurntableMath.stepInertia(angle60, omega60, dtSec = 1.0 / 60.0)
            assertTrue(nextAngle in 0.0..<360.0)
            assertTrue(abs(nextOmega) < prevAbs)
            angle60 = nextAngle
            omega60 = nextOmega
            steps60++
        }
        assertEquals(0.0, omega60, 1e-9)
        assertTrue(steps60 in 30..200, "Expected smooth damping settle within ~1-2s, took $steps60 frames")

        // Analytical exponential decay is framerate-independent (60Hz vs 120Hz land on the same angle).
        var angle120 = 10.0
        var omega120 = 420.0
        repeat(steps60 * 2) {
            val (nextAngle, nextOmega) = GarageBikeTurntableMath.stepInertia(angle120, omega120, dtSec = 1.0 / 120.0)
            angle120 = nextAngle
            omega120 = nextOmega
        }
        assertEquals(0.0, omega120, 1e-9)
        assertTrue(
            abs(GarageBikeTurntableMath.shortestAngularDeltaDeg(angle60, angle120)) < 0.2,
            "60Hz ($angle60) and 120Hz ($angle120) should settle to matching angles",
        )

        val (belowAngle, belowOmega) = GarageBikeTurntableMath.stepInertia(25.0, 3.9, 1.0 / 60.0)
        assertEquals(25.0, belowAngle, 1e-9)
        assertEquals(0.0, belowOmega, 1e-9)

        val (nanAngle, nanOmega) = GarageBikeTurntableMath.stepInertia(Double.NaN, Double.POSITIVE_INFINITY, 0.016)
        assertEquals(0.0, nanAngle, 1e-9)
        assertEquals(0.0, nanOmega, 1e-9)
    }

    @Test
    fun nearestHeroSnapTargetTakesShortestAngularPath() {
        // Hero frame 44 = 330°. From 10°, shortest path is -40° -> target -30°.
        val from10 = GarageBikeTurntableMath.nearestHeroSnapTarget(10.0)
        assertEquals(-30.0, from10, 1e-6)
        assertEquals(44, GarageBikeTurntableMath.angleToFrameIndex(from10))

        // From 350°, shortest path is -20° -> target 330°.
        val from350 = GarageBikeTurntableMath.nearestHeroSnapTarget(350.0)
        assertEquals(330.0, from350, 1e-6)

        // From 300°, shortest path is +30° -> target 330°.
        val from300 = GarageBikeTurntableMath.nearestHeroSnapTarget(300.0)
        assertEquals(330.0, from300, 1e-6)

        // Antipode check around 150°: 149° goes -179° (-30°), 151° goes +179° (330°).
        assertEquals(-30.0, GarageBikeTurntableMath.nearestHeroSnapTarget(149.0), 1e-6)
        assertEquals(330.0, GarageBikeTurntableMath.nearestHeroSnapTarget(151.0), 1e-6)

        // Multi-turn unwrapped angle preserves shortest arc.
        val fromMultiTurn = GarageBikeTurntableMath.nearestHeroSnapTarget(730.0)
        assertEquals(690.0, fromMultiTurn, 1e-6)
        assertEquals(44, GarageBikeTurntableMath.angleToFrameIndex(fromMultiTurn))

        // Non-finite current angle snaps cleanly to hero angle 330°.
        assertEquals(330.0, GarageBikeTurntableMath.nearestHeroSnapTarget(Double.NaN), 1e-6)
        assertEquals(330.0, GarageBikeTurntableMath.nearestHeroSnapTarget(Double.POSITIVE_INFINITY), 1e-6)
    }

    @Test
    fun projectAnchorToViewportMapsCoordinatesAndSuppressesOccludedOrInvalidPins() {
        val projected = assertNotNull(
            GarageBikeTurntableMath.projectAnchorToViewport(
                u = 0.384,
                v = 0.5589,
                r = 0.055,
                occluded = false,
                contentRectWidth = 800.0,
                contentRectHeight = 480.0,
                contentOffsetX = 16.0,
                contentOffsetY = 8.0,
            ),
        )
        assertEquals(16.0 + 0.384 * 800.0, projected.x, 1e-6)
        assertEquals(8.0 + 0.5589 * 480.0, projected.y, 1e-6)
        assertEquals(0.055 * 480.0, projected.radiusPx, 1e-6)
        assertTrue(projected.isVisible)

        // Occluded pins are suppressed cleanly.
        assertNull(
            GarageBikeTurntableMath.projectAnchorToViewport(
                u = 0.6673,
                v = 0.5478,
                r = 0.055,
                occluded = true,
                contentRectWidth = 800.0,
                contentRectHeight = 480.0,
            ),
        )

        // Invalid dimensions, NaN/Inf, and out-of-bounds UV/radius are rejected safely.
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(0.5, 0.5, 0.05, false, 0.0, 480.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(0.5, 0.5, 0.05, false, 800.0, -10.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(-0.01, 0.5, 0.05, false, 800.0, 480.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(0.5, 1.01, 0.05, false, 800.0, 480.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(0.5, 0.5, -0.01, false, 800.0, 480.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(Double.NaN, 0.5, 0.05, false, 800.0, 480.0))
        assertNull(GarageBikeTurntableMath.projectAnchorToViewport(0.5, 0.5, 0.05, false, 800.0, 480.0, Double.POSITIVE_INFINITY, 0.0))

        // Hit-test respects minHitRadiusPx (22pt -> 44pt diameter) and picks closest anchor.
        val chainAnchor = GarageBikeAnchor(u = 0.384, v = 0.5589, radius = 0.055, visible = true)
        val cassetteAnchor = GarageBikeAnchor(u = 0.3048, v = 0.5774, radius = 0.055, visible = true)
        val projectedMap = mapOf(
            GarageBikeAnchorKey.CHAIN to assertNotNull(
                GarageBikeTurntableMath.projectAnchorToViewport(chainAnchor, 360.0, 220.0),
            ),
            GarageBikeAnchorKey.CASSETTE to assertNotNull(
                GarageBikeTurntableMath.projectAnchorToViewport(cassetteAnchor, 360.0, 220.0),
            ),
        )
        val chainPt = projectedMap.getValue(GarageBikeAnchorKey.CHAIN)
        assertEquals(
            GarageBikeAnchorKey.CHAIN,
            GarageBikeTurntableMath.hitTestAnchors(chainPt.x + 15.0, chainPt.y, projectedMap, minHitRadiusPx = 22.0),
        )
        assertNull(GarageBikeTurntableMath.hitTestAnchors(0.0, 0.0, projectedMap, minHitRadiusPx = 22.0))
        assertNull(GarageBikeTurntableMath.hitTestAnchors(Double.NaN, 100.0, projectedMap))
    }
}
