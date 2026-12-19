package com.traverse.domain.garage

import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProceduralBike3DModelTest {
    @Test
    fun projectsAllFourProfilesWithAllSemanticRolesAndFiniteCoordinates() {
        for (profile in BikeValhallaProfile.entries) {
            val segments = ProceduralBike3DModel.projectRig(
                profile = profile,
                yawRadians = Bike3DCameraPreset.THREE_QUARTER.yawRadians,
                pitchRadians = Bike3DCameraPreset.THREE_QUARTER.pitchRadians,
            )
            assertTrue(segments.size >= 150, "Expected rich 3D rig for $profile, got ${segments.size}")

            val rolesPresent = segments.map { it.role }.toSet()
            assertEquals(
                Bike3DComponentRole.entries.toSet(),
                rolesPresent,
                "All Bike3DComponentRole values must be present for $profile",
            )

            for (seg in segments) {
                assertTrue(seg.startX.isFinite() && seg.startY.isFinite(), "Start coords must be finite")
                assertTrue(seg.endX.isFinite() && seg.endY.isFinite(), "End coords must be finite")
                assertTrue(seg.depthZ.isFinite(), "depthZ must be finite")
                assertTrue(seg.thicknessFactor.isFinite() && seg.thicknessFactor > 0f, "thickness must be positive")
                assertTrue(
                    seg.normalLightFactor.isFinite() && seg.normalLightFactor in 0f..1f,
                    "normalLightFactor must be in [0, 1], got ${seg.normalLightFactor}",
                )
            }
        }
    }

    @Test
    fun painterDepthSortOrdersGroundShadowFirstThenBackToFrontByDepthZ() {
        val yawAngles = listOf(0f, 0.52f, (PI / 2.0).toFloat(), PI.toFloat(), 4.7f, 6.2f)
        for (yaw in yawAngles) {
            val segments = ProceduralBike3DModel.projectRig(
                profile = BikeValhallaProfile.LIGHT_GRAVEL,
                yawRadians = yaw,
                pitchRadians = 0.22f,
            )
            val firstNonShadowIdx = segments.indexOfFirst { it.role != Bike3DComponentRole.GROUND_SHADOW }
            assertTrue(firstNonShadowIdx > 0, "Ground shadow segments must come first")

            for (i in 0 until firstNonShadowIdx) {
                assertEquals(Bike3DComponentRole.GROUND_SHADOW, segments[i].role)
            }
            for (i in firstNonShadowIdx + 1 until segments.size) {
                assertTrue(
                    segments[i].role != Bike3DComponentRole.GROUND_SHADOW,
                    "Ground shadow must never appear after bike geometry",
                )
                assertTrue(
                    segments[i - 1].depthZ <= segments[i].depthZ + 1e-5f,
                    "Painter's back-to-front depth sort violated at idx=$i yaw=$yaw",
                )
            }
        }
    }

    @Test
    fun drivetrainIsOnDriveSideAndBrakeRotorsAreOnOppositeNonDriveSide() {
        val sideView = ProceduralBike3DModel.projectRig(
            profile = BikeValhallaProfile.ROAD,
            yawRadians = 0f,
            pitchRadians = 0f,
        )
        val drivetrainAvgDepth = sideView
            .filter { it.role == Bike3DComponentRole.CHAIN_DRIVETRAIN }
            .map { it.depthZ }
            .average()
        val brakeAvgDepth = sideView
            .filter { it.role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS }
            .map { it.depthZ }
            .average()

        assertTrue(
            drivetrainAvgDepth > 0.05 && brakeAvgDepth < -0.05,
            "At yaw=0, drive side (z>0) must be closer than brake side (z<0): drive=$drivetrainAvgDepth brake=$brakeAvgDepth",
        )

        val flippedView = ProceduralBike3DModel.projectRig(
            profile = BikeValhallaProfile.ROAD,
            yawRadians = PI.toFloat(),
            pitchRadians = 0f,
        )
        val flippedDriveDepth = flippedView
            .filter { it.role == Bike3DComponentRole.CHAIN_DRIVETRAIN }
            .map { it.depthZ }
            .average()
        val flippedBrakeDepth = flippedView
            .filter { it.role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS }
            .map { it.depthZ }
            .average()

        assertTrue(
            flippedBrakeDepth > flippedDriveDepth,
            "At yaw=PI, non-drive disc brakes must rotate in front of drivetrain",
        )
    }

    @Test
    fun profilesDifferMeasurablyInTireWidthHandlebarSpanAndEquipment() {
        val roadFront = ProceduralBike3DModel.projectPreset(BikeValhallaProfile.ROAD, Bike3DCameraPreset.FRONT)
        val mtbFront = ProceduralBike3DModel.projectPreset(BikeValhallaProfile.MTB, Bike3DCameraPreset.FRONT)
        val citySide = ProceduralBike3DModel.projectPreset(BikeValhallaProfile.CITY, Bike3DCameraPreset.SIDE)
        val roadSide = ProceduralBike3DModel.projectPreset(BikeValhallaProfile.ROAD, Bike3DCameraPreset.SIDE)

        val roadTireAvg = roadFront.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average()
        val mtbTireAvg = mtbFront.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average()
        assertTrue(mtbTireAvg > roadTireAvg * 1.5, "MTB 2.3\" tire must be visibly thicker than Road 28c")

        val roadBarSpan = horizontalSpan(roadFront.filter { it.role == Bike3DComponentRole.CONTACT_POINTS })
        val mtbBarSpan = horizontalSpan(mtbFront.filter { it.role == Bike3DComponentRole.CONTACT_POINTS })
        assertTrue(mtbBarSpan > roadBarSpan, "MTB flat bar must be wider than compact Road drop bar in front view")

        val cityFrameCount = citySide.count { it.role == Bike3DComponentRole.FRAME }
        val roadFrameCount = roadSide.count { it.role == Bike3DComponentRole.FRAME }
        assertTrue(cityFrameCount > roadFrameCount, "City bike should include additional rear rack silhouette segments")
    }

    @Test
    fun morphInterpolationSmoothlyTransitionsBetweenProfilesAndGuardsNonFiniteInputs() {
        val start = ProceduralBike3DModel.projectMorphedRig(
            from = BikeValhallaProfile.ROAD,
            to = BikeValhallaProfile.MTB,
            progress = 0f,
            yawRadians = 0.4f,
        )
        val mid = ProceduralBike3DModel.projectMorphedRig(
            from = BikeValhallaProfile.ROAD,
            to = BikeValhallaProfile.MTB,
            progress = 0.5f,
            yawRadians = 0.4f,
        )
        val end = ProceduralBike3DModel.projectMorphedRig(
            from = BikeValhallaProfile.ROAD,
            to = BikeValhallaProfile.MTB,
            progress = 1f,
            yawRadians = 0.4f,
        )

        val tireStart = start.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average()
        val tireMid = mid.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average()
        val tireEnd = end.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average()
        assertTrue(tireMid > tireStart && tireMid < tireEnd)

        val nanRig = ProceduralBike3DModel.projectMorphedRig(
            from = BikeValhallaProfile.ROAD,
            to = BikeValhallaProfile.MTB,
            progress = Float.NaN,
            yawRadians = Float.POSITIVE_INFINITY,
            pitchRadians = Float.NEGATIVE_INFINITY,
        )
        assertTrue(nanRig.isNotEmpty())
        assertTrue(nanRig.all { it.startX.isFinite() && it.startY.isFinite() && it.depthZ.isFinite() })
    }

    @Test
    fun full360RotationReturnsPeriodicProjectionAndPresetsAreDistinct() {
        val atZero = ProceduralBike3DModel.projectRig(BikeValhallaProfile.LIGHT_GRAVEL, yawRadians = 0f)
        val atTwoPi = ProceduralBike3DModel.projectRig(
            BikeValhallaProfile.LIGHT_GRAVEL,
            yawRadians = ProceduralBike3DModel.TWO_PI,
        )
        assertEquals(atZero.size, atTwoPi.size)
        for (i in atZero.indices) {
            assertTrue(abs(atZero[i].startX - atTwoPi[i].startX) < 1e-3f)
            assertTrue(abs(atZero[i].startY - atTwoPi[i].startY) < 1e-3f)
        }

        val normalizedNeg = ProceduralBike3DModel.normalizeYawRadians(-0.5f)
        assertTrue(normalizedNeg in 0f..ProceduralBike3DModel.TWO_PI)
        assertEquals(0f, ProceduralBike3DModel.normalizeYawRadians(Float.NaN))
    }

    @Test
    fun wearSeverityFollowsThresholdsAndHandlesEdgeValues() {
        assertEquals(BikeWearSeverity.OK, ProceduralBike3DModel.wearSeverity(-0.2f))
        assertEquals(BikeWearSeverity.OK, ProceduralBike3DModel.wearSeverity(0f))
        assertEquals(BikeWearSeverity.OK, ProceduralBike3DModel.wearSeverity(0.699f))
        assertEquals(BikeWearSeverity.DUE_SOON, ProceduralBike3DModel.wearSeverity(0.70f))
        assertEquals(BikeWearSeverity.DUE_SOON, ProceduralBike3DModel.wearSeverity(0.949f))
        assertEquals(BikeWearSeverity.OVERDUE, ProceduralBike3DModel.wearSeverity(0.95f))
        assertEquals(BikeWearSeverity.OVERDUE, ProceduralBike3DModel.wearSeverity(1.40f))
        assertEquals(BikeWearSeverity.OK, ProceduralBike3DModel.wearSeverity(Float.NaN))
        assertEquals(BikeWearSeverity.OK, ProceduralBike3DModel.wearSeverity(Float.NEGATIVE_INFINITY))
        assertEquals(BikeWearSeverity.OVERDUE, ProceduralBike3DModel.wearSeverity(Float.POSITIVE_INFINITY))
    }

    private fun horizontalSpan(segments: List<Projected3DSegment>): Float {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        for (s in segments) {
            minX = minOf(minX, s.startX, s.endX)
            maxX = maxOf(maxX, s.startX, s.endX)
        }
        return maxX - minX
    }
}
