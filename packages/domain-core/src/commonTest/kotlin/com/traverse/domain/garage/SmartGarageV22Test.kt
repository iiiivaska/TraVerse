package com.traverse.domain.garage

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartGarageV22Test {
    private val rng = Random(2201)
    private fun id(ts: Long = 1_765_094_400_000L): UuidV7 = UuidV7.generate(ts, rng)

    @Test
    fun allSevenPresetsMatchSpecDefaultsAndQuickOptions() {
        assertEquals(7, MaintenanceComponentPreset.entries.size)

        assertEquals("Цепь", MaintenanceComponentPreset.CHAIN.defaultTitleRu)
        assertEquals("Смазал", MaintenanceComponentPreset.CHAIN.actionVerbRu)
        assertEquals(500, MaintenanceComponentPreset.CHAIN.defaultIntervalKm)
        assertEquals(500_000.0, MaintenanceComponentPreset.CHAIN.defaultIntervalMeters)
        assertNull(MaintenanceComponentPreset.CHAIN.defaultIntervalDays)
        assertEquals(listOf(300, 500, 800), MaintenanceComponentPreset.CHAIN.quickKmOptions)
        assertTrue(MaintenanceComponentPreset.CHAIN.quickDayOptions.isEmpty())

        assertEquals("Колодки", MaintenanceComponentPreset.BRAKE_PADS.defaultTitleRu)
        assertEquals("Заменил", MaintenanceComponentPreset.BRAKE_PADS.actionVerbRu)
        assertEquals(1500, MaintenanceComponentPreset.BRAKE_PADS.defaultIntervalKm)
        assertEquals(listOf(1000, 1500, 2500), MaintenanceComponentPreset.BRAKE_PADS.quickKmOptions)

        assertEquals("Покрышки", MaintenanceComponentPreset.TIRES.defaultTitleRu)
        assertEquals(4000, MaintenanceComponentPreset.TIRES.defaultIntervalKm)
        assertEquals(listOf(2500, 3500, 4000, 5000), MaintenanceComponentPreset.TIRES.quickKmOptions)

        assertEquals("Кассета", MaintenanceComponentPreset.CASSETTE.defaultTitleRu)
        assertEquals(5000, MaintenanceComponentPreset.CASSETTE.defaultIntervalKm)
        assertEquals(listOf(4000, 5000, 6000, 8000), MaintenanceComponentPreset.CASSETTE.quickKmOptions)

        assertEquals("Герметик", MaintenanceComponentPreset.TUBELESS_SEALANT.defaultTitleRu)
        assertEquals("Обновил", MaintenanceComponentPreset.TUBELESS_SEALANT.actionVerbRu)
        assertNull(MaintenanceComponentPreset.TUBELESS_SEALANT.defaultIntervalKm)
        assertEquals(90, MaintenanceComponentPreset.TUBELESS_SEALANT.defaultIntervalDays)
        assertEquals(listOf(60, 90, 180), MaintenanceComponentPreset.TUBELESS_SEALANT.quickDayOptions)

        assertEquals("ТО вилки", MaintenanceComponentPreset.FORK_SERVICE.defaultTitleRu)
        assertEquals("Обслужил", MaintenanceComponentPreset.FORK_SERVICE.actionVerbRu)
        assertEquals(1000, MaintenanceComponentPreset.FORK_SERVICE.defaultIntervalKm)
        assertEquals(180, MaintenanceComponentPreset.FORK_SERVICE.defaultIntervalDays)
        assertEquals(listOf(1000, 2000), MaintenanceComponentPreset.FORK_SERVICE.quickKmOptions)
        assertEquals(listOf(180, 365), MaintenanceComponentPreset.FORK_SERVICE.quickDayOptions)

        assertEquals("Свой компонент", MaintenanceComponentPreset.CUSTOM.defaultTitleRu)
        assertEquals(1000, MaintenanceComponentPreset.CUSTOM.defaultIntervalKm)
        assertEquals(listOf(500, 1000, 3000), MaintenanceComponentPreset.CUSTOM.quickKmOptions)
        assertEquals(listOf(30, 90, 180), MaintenanceComponentPreset.CUSTOM.quickDayOptions)
    }

    @Test
    fun inferFromComponentNameHandlesRussianAndEnglishVariants() {
        assertEquals(MaintenanceComponentPreset.CHAIN, MaintenanceComponentPreset.inferFromComponentName("Цепь"))
        assertEquals(MaintenanceComponentPreset.CHAIN, MaintenanceComponentPreset.inferFromComponentName("  СМАЗКА ЦЕПИ  "))
        assertEquals(MaintenanceComponentPreset.CHAIN, MaintenanceComponentPreset.inferFromComponentName("Waxed Chain 12s"))

        assertEquals(MaintenanceComponentPreset.BRAKE_PADS, MaintenanceComponentPreset.inferFromComponentName("Тормозные колодки"))
        assertEquals(MaintenanceComponentPreset.BRAKE_PADS, MaintenanceComponentPreset.inferFromComponentName("Rear Brake Pads"))

        assertEquals(MaintenanceComponentPreset.TIRES, MaintenanceComponentPreset.inferFromComponentName("Покрышки гравийные"))
        assertEquals(MaintenanceComponentPreset.TIRES, MaintenanceComponentPreset.inferFromComponentName("Зимняя шина"))
        assertEquals(MaintenanceComponentPreset.TIRES, MaintenanceComponentPreset.inferFromComponentName("Front Tire"))
        assertEquals(MaintenanceComponentPreset.TIRES, MaintenanceComponentPreset.inferFromComponentName("Rear Tyre"))

        assertEquals(MaintenanceComponentPreset.CASSETTE, MaintenanceComponentPreset.inferFromComponentName("Кассета Shimano"))
        assertEquals(MaintenanceComponentPreset.CASSETTE, MaintenanceComponentPreset.inferFromComponentName("SRAM Cassette"))

        assertEquals(MaintenanceComponentPreset.TUBELESS_SEALANT, MaintenanceComponentPreset.inferFromComponentName("Герметик Stan's"))
        assertEquals(MaintenanceComponentPreset.TUBELESS_SEALANT, MaintenanceComponentPreset.inferFromComponentName("Tubeless Sealant"))

        assertEquals(MaintenanceComponentPreset.FORK_SERVICE, MaintenanceComponentPreset.inferFromComponentName("ТО вилки 50ч"))
        assertEquals(MaintenanceComponentPreset.FORK_SERVICE, MaintenanceComponentPreset.inferFromComponentName("RockShox Fork lowers"))

        assertEquals(MaintenanceComponentPreset.CUSTOM, MaintenanceComponentPreset.inferFromComponentName("Каретка"))
        assertEquals(MaintenanceComponentPreset.CUSTOM, MaintenanceComponentPreset.inferFromComponentName("   "))
        assertEquals(MaintenanceComponentPreset.TIRES, MaintenanceComponentPreset.fromStorageCodeOrDefault("tires"))
        assertEquals(MaintenanceComponentPreset.CUSTOM, MaintenanceComponentPreset.fromStorageCodeOrDefault("unknown_v99"))
    }

    @Test
    fun remainingCalculatorClampsStrictlyToZeroThroughHundredAndMapsStatuses() {
        val bikeId = id()
        val schedule = MaintenanceSchedule(
            id = id(),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = 1_000_000L,
            lastServicedOdometerMeters = 0.0,
        )

        val fresh = MaintenanceRemainingCalculator.evaluate(schedule, 0.0, 1_000_000L)
        assertEquals(100, fresh.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OK, fresh.status)
        assertEquals(MaintenanceWearAxis.DISTANCE, fresh.bindingAxis)
        assertEquals(500.0, fresh.remainingKm)
        assertNull(fresh.overdueByKm)
        assertFalse(fresh.isThresholdCrossed)

        val okBoundary = MaintenanceRemainingCalculator.evaluate(schedule, 295_000.0, 1_000_000L)
        assertEquals(41, okBoundary.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OK, okBoundary.status)

        val dueSoonHigh = MaintenanceRemainingCalculator.evaluate(schedule, 300_000.0, 1_000_000L)
        assertEquals(40, dueSoonHigh.remainingPercent)
        assertEquals(MaintenanceResourceStatus.DUE_SOON, dueSoonHigh.status)

        val dueSoonLow = MaintenanceRemainingCalculator.evaluate(schedule, 420_000.0, 1_000_000L)
        assertEquals(16, dueSoonLow.remainingPercent)
        assertEquals(MaintenanceResourceStatus.DUE_SOON, dueSoonLow.status)

        val overdueWarning = MaintenanceRemainingCalculator.evaluate(schedule, 425_000.0, 1_000_000L)
        assertEquals(15, overdueWarning.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OVERDUE, overdueWarning.status)
        assertFalse(overdueWarning.isThresholdCrossed)

        val heavilyOverdue = MaintenanceRemainingCalculator.evaluate(schedule, 640_000.0, 1_000_000L)
        assertEquals(0, heavilyOverdue.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OVERDUE, heavilyOverdue.status)
        assertTrue(heavilyOverdue.isThresholdCrossed)
        assertEquals(0.0, heavilyOverdue.remainingKm)
        assertTrue(abs((heavilyOverdue.overdueByKm ?: 0.0) - 140.0) < 1e-6)
    }

    @Test
    fun remainingCalculatorSelectsBindingAxisForDualDistanceAndTimeSchedules() {
        val bikeId = id()
        val dayMs = MaintenanceRemainingCalculator.MILLIS_PER_DAY
        val startMs = 100L * dayMs
        val fork = MaintenanceSchedule(
            id = id(),
            bikeId = bikeId,
            componentName = "ТО вилки",
            intervalMeters = 1_000_000.0,
            intervalDays = 180,
            lastServicedAtMs = startMs,
            lastServicedOdometerMeters = 0.0,
        )

        // Distance wear 70% > time wear 50% (90/180 days) -> DISTANCE binds.
        val distanceBound = MaintenanceRemainingCalculator.evaluate(
            schedule = fork,
            effectiveDistanceSinceServiceMeters = 700_000.0,
            nowEpochMs = startMs + 90L * dayMs,
        )
        assertEquals(MaintenanceWearAxis.DISTANCE, distanceBound.bindingAxis)
        assertEquals(30, distanceBound.remainingPercent)
        assertEquals(MaintenanceResourceStatus.DUE_SOON, distanceBound.status)
        assertEquals(300.0, distanceBound.remainingKm)
        assertEquals(90, distanceBound.remainingDays)
        assertNull(distanceBound.overdueByKm)
        assertNull(distanceBound.overdueByDays)

        // Time wear 105% (189/180 days) > distance wear 20% -> TIME binds, clamped to 0% with 9 overdue days.
        val timeBound = MaintenanceRemainingCalculator.evaluate(
            schedule = fork,
            effectiveDistanceSinceServiceMeters = 200_000.0,
            nowEpochMs = startMs + 189L * dayMs,
        )
        assertEquals(MaintenanceWearAxis.TIME, timeBound.bindingAxis)
        assertEquals(0, timeBound.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OVERDUE, timeBound.status)
        assertTrue(timeBound.isThresholdCrossed)
        assertEquals(0, timeBound.remainingDays)
        assertEquals(9, timeBound.overdueByDays)
        assertNull(timeBound.overdueByKm)
    }

    @Test
    fun apple513SplitMileageFormulaIsolatesBackupOdometerAndAddsLocalHealthKitMileage() {
        val bikeId = id()
        val schedule = MaintenanceSchedule(
            id = id(),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = 10_000L,
            lastServicedOdometerMeters = 1_000_000.0,
        )

        val effective = MaintenanceRemainingCalculator.computeEffectiveDistanceSinceService(
            backupEligibleBikeOdometerMeters = 1_300_000.0,
            lastServicedBackupEligibleOdometerMeters = 1_000_000.0,
            localHealthKitDistanceAfterLastServiceMeters = 150_000.0,
        )
        assertEquals(450_000.0, effective)

        val status = MaintenanceRemainingCalculator.evaluate(
            schedule = schedule,
            backupEligibleBikeOdometerMeters = 1_300_000.0,
            localHealthKitDistanceAfterLastServiceMeters = 150_000.0,
            nowEpochMs = 20_000L,
        )
        assertEquals(10, status.remainingPercent)
        assertEquals(MaintenanceResourceStatus.OVERDUE, status.status)

        // Post-restore edge case: restored bike odometer < lastServiced never yields negative wear.
        val postRestore = MaintenanceRemainingCalculator.computeEffectiveDistanceSinceService(
            backupEligibleBikeOdometerMeters = 500_000.0,
            lastServicedBackupEligibleOdometerMeters = 1_000_000.0,
            localHealthKitDistanceAfterLastServiceMeters = 25_000.0,
        )
        assertEquals(25_000.0, postRestore)

        // #173 P1-3: negative lastServicedOdometerMeters allows initial wear on a 0 km bike.
        val initialWear = MaintenanceRemainingCalculator.computeEffectiveDistanceSinceService(
            backupEligibleBikeOdometerMeters = 0.0,
            lastServicedBackupEligibleOdometerMeters = -200_000.0,
            localHealthKitDistanceAfterLastServiceMeters = 0.0,
        )
        assertEquals(200_000.0, initialWear)
    }

    @Test
    fun alertEvaluatorSuppressesActiveRideDedupsByCycleTokenCoalescesBulkImportAndReenablesAfterReset() {
        val bikeId = id()
        val otherBikeId = id()
        val dayMs = MaintenanceRemainingCalculator.MILLIS_PER_DAY
        val t0 = 1_000L * dayMs

        val chain = MaintenanceSchedule(
            id = id(1_765_094_401_000L),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = t0,
            lastServicedOdometerMeters = 100_000.0,
        )
        val pads = MaintenanceSchedule(
            id = id(1_765_094_402_000L),
            bikeId = bikeId,
            componentName = "Колодки",
            intervalMeters = 1_500_000.0,
            lastServicedAtMs = t0,
            lastServicedOdometerMeters = 0.0,
        )
        val sealant = MaintenanceSchedule(
            id = id(1_765_094_403_000L),
            bikeId = bikeId,
            componentName = "Герметик",
            intervalDays = 90,
            lastServicedAtMs = t0,
            lastServicedOdometerMeters = 0.0,
        )
        val almostDueTires = MaintenanceSchedule(
            id = id(1_765_094_404_000L),
            bikeId = bikeId,
            componentName = "Покрышки",
            intervalMeters = 4_000_000.0,
            lastServicedAtMs = t0,
            lastServicedOdometerMeters = 0.0,
        )
        val otherBikeChain = MaintenanceSchedule(
            id = id(1_765_094_405_000L),
            bikeId = otherBikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = t0,
            lastServicedOdometerMeters = 0.0,
        )

        val candidates = listOf(
            MaintenanceAlertCandidate(chain, MaintenanceComponentPreset.CHAIN, null, 620_000.0), // 1.24 wear
            MaintenanceAlertCandidate(pads, MaintenanceComponentPreset.BRAKE_PADS, null, 1_550_000.0), // 1.033 wear
            MaintenanceAlertCandidate(sealant, MaintenanceComponentPreset.TUBELESS_SEALANT, null, 0.0), // 1.111 wear at +100d
            MaintenanceAlertCandidate(almostDueTires, MaintenanceComponentPreset.TIRES, null, 3_800_000.0), // 0.95 wear (<1.0, must not fire)
            MaintenanceAlertCandidate(otherBikeChain, MaintenanceComponentPreset.CHAIN, null, 900_000.0), // different bike
        )

        // 1. Active ride -> strictly suppressed.
        val activeRideBatch = MaintenanceAlertEvaluator.evaluateBike(
            bikeId = bikeId,
            candidates = candidates,
            nowEpochMs = t0 + 100L * dayMs,
            isActiveRideInProgress = true,
        )
        assertFalse(activeRideBatch.hasAlerts)
        assertTrue(activeRideBatch.cycleTokensToStamp.isEmpty())

        // 2. Bulk import / post-ride evaluation coalesces all 3 overdue components into 1 batch sorted by wear descending.
        val batch = MaintenanceAlertEvaluator.evaluateBike(
            bikeId = bikeId,
            candidates = candidates,
            nowEpochMs = t0 + 100L * dayMs,
            isActiveRideInProgress = false,
        )
        assertTrue(batch.hasAlerts)
        assertEquals(3, batch.newlyOverdueSchedules.size)
        assertEquals(listOf(chain.id, sealant.id, pads.id), batch.newlyOverdueSchedules.map { it.schedule.id })
        assertEquals(3, batch.cycleTokensToStamp.size)
        assertEquals(
            "Canyon Grail: пора обслужить Цепь и ещё 2 компонента",
            MaintenanceAlertEvaluator.formatCoalescedBannerRu("Canyon Grail", batch.newlyOverdueSchedules),
        )

        // 3. Re-evaluating with stamped cycleTokens produces 0 spam alerts.
        val stampedCandidates = candidates.map { candidate ->
            val stamped = batch.cycleTokensToStamp[candidate.schedule.id] ?: candidate.lastAlertedCycleToken
            candidate.copy(lastAlertedCycleToken = stamped)
        }
        val secondBatch = MaintenanceAlertEvaluator.evaluateBike(
            bikeId = bikeId,
            candidates = stampedCandidates,
            nowEpochMs = t0 + 105L * dayMs,
            isActiveRideInProgress = false,
        )
        assertFalse(secondBatch.hasAlerts)

        // 4. Servicing chain advances cycleToken; next time chain crosses 100%, alert fires again.
        val oldToken = MaintenanceAlertEvaluator.cycleToken(chain)
        val resetChain = chain.copy(
            lastServicedAtMs = t0 + 105L * dayMs,
            lastServicedOdometerMeters = 720_000.0,
        )
        val newToken = MaintenanceAlertEvaluator.cycleToken(resetChain)
        assertNotEquals(oldToken, newToken)

        val afterResetBatch = MaintenanceAlertEvaluator.evaluateBike(
            bikeId = bikeId,
            candidates = listOf(
                MaintenanceAlertCandidate(
                    schedule = resetChain,
                    preset = MaintenanceComponentPreset.CHAIN,
                    lastAlertedCycleToken = oldToken,
                    effectiveDistanceSinceServiceMeters = 510_000.0,
                ),
            ),
            nowEpochMs = t0 + 115L * dayMs,
            isActiveRideInProgress = false,
        )
        assertEquals(1, afterResetBatch.newlyOverdueSchedules.size)
        assertEquals(newToken, afterResetBatch.cycleTokensToStamp[resetChain.id])
        assertEquals(
            "Пора обслужить: Цепь",
            MaintenanceAlertEvaluator.formatCoalescedBannerRu(null, afterResetBatch.newlyOverdueSchedules),
        )
    }

    @Test
    fun undoSnapshotEnforcesWindowAndRestoresScheduleState() {
        val bikeId = id()
        val scheduleId = id()
        val historyId = id()
        val current = MaintenanceSchedule(
            id = scheduleId,
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = 20_000L,
            lastServicedOdometerMeters = 1_500_000.0,
        )
        val undo = MaintenanceServiceUndoSnapshot(
            historyEntryId = historyId,
            scheduleId = scheduleId,
            previousLastServicedAtMs = 10_000L,
            previousLastServicedOdometerMeters = 980_000.0,
            previousLastAlertedCycleToken = "10000:9800000",
            createdAtMs = 20_000L,
        )

        assertTrue(undo.isUndoAvailable(20_000L))
        assertTrue(undo.isUndoAvailable(25_000L))
        assertFalse(undo.isUndoAvailable(25_001L))
        assertFalse(undo.isUndoAvailable(19_999L))

        val restored = undo.restoreSchedule(current)
        assertEquals(10_000L, restored.lastServicedAtMs)
        assertEquals(980_000.0, restored.lastServicedOdometerMeters)

        assertFailsWith<IllegalArgumentException> {
            undo.restoreSchedule(current.copy(id = id()))
        }
    }
}
