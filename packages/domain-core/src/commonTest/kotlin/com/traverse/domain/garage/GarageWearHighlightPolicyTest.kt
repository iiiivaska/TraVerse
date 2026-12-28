package com.traverse.domain.garage

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GarageWearHighlightPolicyTest {

    @Test
    fun exactThresholdsClassifyHealthyAmberCriticalAndOverdue() {
        assertEquals(0.60, GarageWearHighlightPolicy.WARNING_WEAR_RATIO, 1e-9)
        assertEquals(0.85, GarageWearHighlightPolicy.CRITICAL_WEAR_RATIO, 1e-9)
        assertEquals(1.00, GarageWearHighlightPolicy.OVERDUE_WEAR_RATIO, 1e-9)

        // Healthy (< 0.60, > 40% remaining): ZERO green paint on studio 3D bike!
        for (wear in listOf(Double.NaN, Double.NEGATIVE_INFINITY, -0.25, 0.0, 0.40, 0.599)) {
            assertEquals(GarageWearTier.HEALTHY, GarageWearHighlightPolicy.classifyTier(wear), "wear=$wear")
            assertEquals(PinVisibility.HIDDEN, GarageWearHighlightPolicy.pinVisibility(wear), "wear=$wear")
            assertEquals(MaintenanceResourceStatus.OK, GarageWearHighlightPolicy.toResourceStatus(wear), "wear=$wear")

            val unselected = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = false)
            assertEquals(PinVisibility.HIDDEN, unselected.visibility)
            assertFalse(unselected.showSoftHalo)
            assertFalse(unselected.showExpandedPill)
            assertFalse(unselected.isOverdue)

            val selected = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = true)
            assertEquals(PinVisibility.HIDDEN, selected.visibility)
            assertFalse(selected.showExpandedPill)
        }

        // Due soon (0.60 ..< 0.85, 15%..40% remaining): compact amber dot; pill ONLY when tapped/selected.
        for (wear in listOf(0.60, 0.70, 0.849)) {
            assertEquals(GarageWearTier.DUE_SOON, GarageWearHighlightPolicy.classifyTier(wear), "wear=$wear")
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, GarageWearHighlightPolicy.pinVisibility(wear), "wear=$wear")
            assertEquals(MaintenanceResourceStatus.DUE_SOON, GarageWearHighlightPolicy.toResourceStatus(wear), "wear=$wear")

            val compact = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = false)
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, compact.visibility)
            assertFalse(compact.showSoftHalo)
            assertFalse(compact.showExpandedPill)
            assertFalse(compact.isOverdue)

            val expanded = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = true)
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, expanded.visibility)
            assertFalse(expanded.showSoftHalo)
            assertTrue(expanded.showExpandedPill)
            assertFalse(expanded.isOverdue)
        }

        // Critical (0.85 ..< 1.0, <= 15% remaining): soft halo + terracotta dot; pill ONLY when selected.
        for (wear in listOf(0.85, 0.90, 0.999)) {
            assertEquals(GarageWearTier.CRITICAL, GarageWearHighlightPolicy.classifyTier(wear), "wear=$wear")
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, GarageWearHighlightPolicy.pinVisibility(wear), "wear=$wear")
            assertEquals(MaintenanceResourceStatus.OVERDUE, GarageWearHighlightPolicy.toResourceStatus(wear), "wear=$wear")

            val compact = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = false)
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, compact.visibility)
            assertTrue(compact.showSoftHalo)
            assertFalse(compact.showExpandedPill)
            assertFalse(compact.isOverdue)

            val expanded = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = true)
            assertTrue(expanded.showSoftHalo)
            assertTrue(expanded.showExpandedPill)
            assertFalse(expanded.isOverdue)
        }

        // Overdue (>= 1.0, 0% remaining): critical pin + isOverdue = true.
        for (wear in listOf(1.0, 1.35, Double.POSITIVE_INFINITY)) {
            assertEquals(GarageWearTier.OVERDUE, GarageWearHighlightPolicy.classifyTier(wear), "wear=$wear")
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, GarageWearHighlightPolicy.pinVisibility(wear), "wear=$wear")
            assertEquals(MaintenanceResourceStatus.OVERDUE, GarageWearHighlightPolicy.toResourceStatus(wear), "wear=$wear")

            val compact = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = false)
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, compact.visibility)
            assertTrue(compact.showSoftHalo)
            assertFalse(compact.showExpandedPill)
            assertTrue(compact.isOverdue)

            val expanded = GarageWearHighlightPolicy.evaluatePin(wear, isSelected = true)
            assertTrue(expanded.showExpandedPill)
            assertTrue(expanded.isOverdue)
        }
    }

    @Test
    fun remainingCalculatorUsesExactUnifiedWearBoundariesWithoutRoundingDrift() {
        val rng = Random(303)
        val schedule = MaintenanceSchedule(
            id = UuidV7.generate(1_765_100_000_000L, rng),
            bikeId = UuidV7.generate(1_765_100_000_001L, rng),
            componentName = "Цепь",
            intervalMeters = 1_000_000.0,
            lastServicedAtMs = 1_000_000L,
            lastServicedOdometerMeters = 0.0,
        )

        val at0599 = MaintenanceRemainingCalculator.evaluate(schedule, 599_000.0, 1_000_000L)
        assertEquals(MaintenanceResourceStatus.OK, at0599.status)
        assertFalse(at0599.isThresholdCrossed)

        val at0600 = MaintenanceRemainingCalculator.evaluate(schedule, 600_000.0, 1_000_000L)
        assertEquals(MaintenanceResourceStatus.DUE_SOON, at0600.status)

        val at0849 = MaintenanceRemainingCalculator.evaluate(schedule, 849_000.0, 1_000_000L)
        assertEquals(MaintenanceResourceStatus.DUE_SOON, at0849.status)

        val at0850 = MaintenanceRemainingCalculator.evaluate(schedule, 850_000.0, 1_000_000L)
        assertEquals(MaintenanceResourceStatus.OVERDUE, at0850.status)
        assertFalse(at0850.isThresholdCrossed)

        val at1000 = MaintenanceRemainingCalculator.evaluate(schedule, 1_000_000.0, 1_000_000L)
        assertEquals(MaintenanceResourceStatus.OVERDUE, at1000.status)
        assertTrue(at1000.isThresholdCrossed)
    }
}
