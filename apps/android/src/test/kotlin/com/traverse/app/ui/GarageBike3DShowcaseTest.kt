package com.traverse.app.ui

import com.traverse.app.ui.components.Bike3DShowcaseState
import com.traverse.app.ui.components.bike3DResolveInertiaDeltaYaw
import com.traverse.app.ui.components.bike3DRoleBaseColor
import com.traverse.app.ui.components.bike3DShortestAngularDelta
import com.traverse.app.ui.components.bike3DShouldAnimateTransition
import com.traverse.app.ui.components.bike3DShowcaseApplyHorizontalDrag
import com.traverse.app.ui.components.bike3DShowcaseCyclePreset
import com.traverse.app.ui.components.bikeWearColorForFraction
import com.traverse.app.ui.components.bikeWearSeverityColor
import com.traverse.app.ui.components.bikeWearStatusLabelRu
import com.traverse.app.ui.components.shortLabelRu
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.garage.Bike3DCameraPreset
import com.traverse.domain.garage.Bike3DComponentRole
import com.traverse.domain.garage.BikeWearSeverity
import com.traverse.domain.garage.ProceduralBike3DModel
import com.traverse.domain.garage.Projected3DSegment
import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GarageBike3DShowcaseTest {

    @Test
    fun allFourValhallaProfilesProduceDistinctSilhouettesAndBounds() {
        val signatures = mutableMapOf<BikeValhallaProfile, ProfileBounds>()

        for (profile in BikeValhallaProfile.entries) {
            val side = ProceduralBike3DModel.projectPreset(profile, Bike3DCameraPreset.SIDE)
            val front = ProceduralBike3DModel.projectPreset(profile, Bike3DCameraPreset.FRONT)

            val bounds = ProfileBounds(
                sideWidth = horizontalSpan(side),
                frontBarWidth = horizontalSpan(front.filter { it.role == Bike3DComponentRole.CONTACT_POINTS }),
                tireThickness = side.filter { it.role == Bike3DComponentRole.TIRE }.map { it.thicknessFactor }.average(),
                frameSegmentCount = side.count { it.role == Bike3DComponentRole.FRAME },
            )
            signatures[profile] = bounds
        }

        val road = signatures.getValue(BikeValhallaProfile.ROAD)
        val gravel = signatures.getValue(BikeValhallaProfile.LIGHT_GRAVEL)
        val city = signatures.getValue(BikeValhallaProfile.CITY)
        val mtb = signatures.getValue(BikeValhallaProfile.MTB)

        assertTrue(mtb.tireThickness > gravel.tireThickness, "MTB tires must be thicker than Gravel")
        assertTrue(gravel.tireThickness > road.tireThickness, "Gravel tires must be thicker than Road")
        assertTrue(mtb.frontBarWidth > road.frontBarWidth, "MTB flat bar must be wider than Road drop bar")
        assertTrue(mtb.sideWidth > road.sideWidth, "MTB wheelbase silhouette must be wider than Road")
        assertTrue(city.frameSegmentCount > road.frameSegmentCount, "City rear rack adds extra frame segments")
        assertEquals(4, signatures.values.toSet().size, "All 4 Valhalla profiles must have distinct projected bounds")
    }

    @Test
    fun full360YawRotationKeepsFiniteCoordsAndSwapsDriveVsNonDriveDepth() {
        val steps = 36
        for (i in 0..steps) {
            val yaw = (ProceduralBike3DModel.TWO_PI * i) / steps
            val segments = ProceduralBike3DModel.projectRig(
                profile = BikeValhallaProfile.LIGHT_GRAVEL,
                yawRadians = yaw,
                pitchRadians = 0.16f,
            )
            assertTrue(segments.size >= 150)
            for (seg in segments) {
                assertTrue(!seg.startX.isNaN() && !seg.startX.isInfinite(), "startX finite at yaw=$yaw")
                assertTrue(!seg.startY.isNaN() && !seg.startY.isInfinite(), "startY finite at yaw=$yaw")
                assertTrue(!seg.endX.isNaN() && !seg.endX.isInfinite(), "endX finite at yaw=$yaw")
                assertTrue(!seg.endY.isNaN() && !seg.endY.isInfinite(), "endY finite at yaw=$yaw")
                assertTrue(!seg.depthZ.isNaN() && !seg.depthZ.isInfinite(), "depthZ finite at yaw=$yaw")
            }
        }

        val driveSideView = ProceduralBike3DModel.projectRig(
            profile = BikeValhallaProfile.ROAD,
            yawRadians = 0f,
            pitchRadians = 0f,
        )
        val oppositeSideView = ProceduralBike3DModel.projectRig(
            profile = BikeValhallaProfile.ROAD,
            yawRadians = PI.toFloat(),
            pitchRadians = 0f,
        )

        val driveDepth0 = driveSideView.filter { it.role == Bike3DComponentRole.CHAIN_DRIVETRAIN }.map { it.depthZ }.average()
        val brakeDepth0 = driveSideView.filter { it.role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS }.map { it.depthZ }.average()
        assertTrue(driveDepth0 > brakeDepth0, "Drive-side chain must be nearer than non-drive rotors at yaw=0")

        val driveDepthPi = oppositeSideView.filter { it.role == Bike3DComponentRole.CHAIN_DRIVETRAIN }.map { it.depthZ }.average()
        val brakeDepthPi = oppositeSideView.filter { it.role == Bike3DComponentRole.BRAKE_CALIPERS_ROTORS }.map { it.depthZ }.average()
        assertTrue(brakeDepthPi > driveDepthPi, "Non-drive brake rotors must rotate nearer than chain at yaw=PI")
    }

    @Test
    fun wearColorTokensMapIndependentlyForChainAndPadsAcrossLightAndDarkThemes() {
        val themes = listOf(TvTheme.AtlasLight, TvTheme.AtlasDark)
        for (theme in themes) {
            val colors = theme.colors

            assertEquals(colors.accentRecordGreen, bikeWearColorForFraction(0.0f, colors))
            assertEquals(colors.accentRecordGreen, bikeWearColorForFraction(0.69f, colors))
            assertEquals(colors.accentAmber, bikeWearColorForFraction(0.70f, colors))
            assertEquals(colors.accentAmber, bikeWearColorForFraction(0.94f, colors))
            assertEquals(colors.hudTimerRed, bikeWearColorForFraction(0.95f, colors))
            assertEquals(colors.hudTimerRed, bikeWearColorForFraction(1.25f, colors))

            assertEquals(colors.accentRecordGreen, bikeWearSeverityColor(BikeWearSeverity.OK, colors))
            assertEquals(colors.accentAmber, bikeWearSeverityColor(BikeWearSeverity.DUE_SOON, colors))
            assertEquals(colors.hudTimerRed, bikeWearSeverityColor(BikeWearSeverity.OVERDUE, colors))

            // Chain overdue (red) while pads healthy (green) must map strictly independently.
            val chainColor = bike3DRoleBaseColor(
                role = Bike3DComponentRole.CHAIN_DRIVETRAIN,
                colors = colors,
                chainWearFraction = 0.98f,
                padsWearFraction = 0.20f,
            )
            val padsColor = bike3DRoleBaseColor(
                role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
                colors = colors,
                chainWearFraction = 0.98f,
                padsWearFraction = 0.20f,
            )
            assertEquals(colors.hudTimerRed, chainColor)
            assertEquals(colors.accentRecordGreen, padsColor)
            assertNotEquals(chainColor, padsColor)

            // Reversed: chain healthy (green) while pads due soon (amber).
            val chainOk = bike3DRoleBaseColor(
                role = Bike3DComponentRole.CHAIN_DRIVETRAIN,
                colors = colors,
                chainWearFraction = 0.35f,
                padsWearFraction = 0.82f,
            )
            val padsAmber = bike3DRoleBaseColor(
                role = Bike3DComponentRole.BRAKE_CALIPERS_ROTORS,
                colors = colors,
                chainWearFraction = 0.35f,
                padsWearFraction = 0.82f,
            )
            assertEquals(colors.accentRecordGreen, chainOk)
            assertEquals(colors.accentAmber, padsAmber)
        }

        assertEquals("норма", bikeWearStatusLabelRu(BikeWearSeverity.OK))
        assertEquals("скоро ТО", bikeWearStatusLabelRu(BikeWearSeverity.DUE_SOON))
        assertEquals("требуется замена", bikeWearStatusLabelRu(BikeWearSeverity.OVERDUE))
    }

    @Test
    fun anglePresetsCycleDeterministicallyAndReduceMotionDisablesInertiaAndAnimation() {
        var state = Bike3DShowcaseState()
        assertEquals(Bike3DCameraPreset.THREE_QUARTER, state.preset)
        assertEquals("3D · 360°", state.pillLabel)
        assertEquals("3/4", state.preset.shortLabelRu)

        state = bike3DShowcaseCyclePreset(state)
        assertEquals(Bike3DCameraPreset.SIDE, state.preset)
        assertEquals("3D · Бок", state.pillLabel)

        state = bike3DShowcaseCyclePreset(state)
        assertEquals(Bike3DCameraPreset.FRONT, state.preset)
        assertEquals("3D · Спереди", state.pillLabel)

        state = bike3DShowcaseCyclePreset(state)
        assertEquals(Bike3DCameraPreset.DRIVE_SIDE, state.preset)
        assertEquals("3D · Трансмиссия", state.pillLabel)

        state = bike3DShowcaseCyclePreset(state)
        assertEquals(Bike3DCameraPreset.THREE_QUARTER, state.preset)
        assertEquals("3D · 3/4", state.pillLabel)

        // Horizontal drag across full slot width advances yaw by full 2π (wraps cleanly) and resets pill to 3D · 360°.
        val dragged = bike3DShowcaseApplyHorizontalDrag(state, dragDeltaPx = 163f, slotWidthPx = 326f)
        assertEquals("3D · 360°", dragged.pillLabel)
        assertTrue(dragged.yawRadians in 0f..ProceduralBike3DModel.TWO_PI)

        // Shortest angular delta never takes the long way around the circle.
        val shortDelta = bike3DShortestAngularDelta(fromRadians = 6.1f, toRadians = 0.1f)
        assertTrue(abs(shortDelta) < 0.35f, "Expected short arc across 2π boundary, got $shortDelta")

        // Reduce Motion disables animated transitions and drag spin inertia deterministically.
        assertFalse(bike3DShouldAnimateTransition(reduceMotion = true))
        assertTrue(bike3DShouldAnimateTransition(reduceMotion = false))
        assertEquals(0f, bike3DResolveInertiaDeltaYaw(velocityRadPerSec = 3.5f, reduceMotion = true))
        assertTrue(bike3DResolveInertiaDeltaYaw(velocityRadPerSec = 3.5f, reduceMotion = false) > 0f)
        assertEquals(0f, bike3DResolveInertiaDeltaYaw(velocityRadPerSec = Float.NaN, reduceMotion = false))
    }

    private data class ProfileBounds(
        val sideWidth: Float,
        val frontBarWidth: Float,
        val tireThickness: Double,
        val frameSegmentCount: Int,
    )

    private fun horizontalSpan(segments: List<Projected3DSegment>): Float {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        for (seg in segments) {
            minX = minOf(minX, seg.startX, seg.endX)
            maxX = maxOf(maxX, seg.startX, seg.endX)
        }
        return maxX - minX
    }
}
