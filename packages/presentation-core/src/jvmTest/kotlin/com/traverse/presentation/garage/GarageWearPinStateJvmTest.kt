package com.traverse.presentation.garage

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.garage.GarageBikeAnchorKey
import com.traverse.domain.garage.GarageWearTier
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.PinVisibility
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GarageWearPinStateJvmTest {

    @Test
    fun switchingActiveBikeClearsExpandedWearPinAndMultipleSchedulesPerAnchorUseWorstWear() = runTest {
        val clock = FakeClock(1_765_300_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 30L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
                activeAccountId = "pro-jvm",
            )
        }
        val idGen = UuidV7Generator(clock, Random(313))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = InMemoryMaintenanceScheduleStore(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(BikeGarageIntent.AddBike(name = "Gravel Primary", brand = "LIGHT_GRAVEL"))
            advanceUntilIdle()
            val bike1Id = vm.uiState.value.bikes.single().bike.id

            // Two brake pad schedules: front healthy (0.20), rear critical (0.90) -> anchor uses worst wear (0.90).
            vm.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bike1Id,
                    preset = MaintenanceComponentPreset.BRAKE_PADS,
                    title = "Передние колодки",
                    intervalKm = 1_000,
                    alreadyUsedKm = 200.0,
                ),
            )
            advanceUntilIdle()
            vm.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bike1Id,
                    preset = MaintenanceComponentPreset.BRAKE_PADS,
                    title = "Задние колодки",
                    intervalKm = 1_000,
                    alreadyUsedKm = 900.0,
                ),
            )
            advanceUntilIdle()

            val padsPin = vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.BRAKE_PADS)
            assertEquals(GarageWearTier.CRITICAL, padsPin.tier)
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, padsPin.visibility)
            assertTrue(padsPin.showSoftHalo)
            assertFalse(padsPin.showExpandedPill)

            vm.onIntent(BikeGarageIntent.SelectWearPin(GarageBikeAnchorKey.BRAKE_PADS))
            assertEquals(GarageBikeAnchorKey.BRAKE_PADS, vm.uiState.value.selectedWearPinAnchor)
            assertTrue(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.BRAKE_PADS).showExpandedPill)

            // Add secondary bike and switch active bike -> expanded pin resets cleanly.
            vm.onIntent(BikeGarageIntent.AddBike(name = "Road Secondary", brand = "ROAD", makePrimary = false))
            advanceUntilIdle()
            val bike2Id = vm.uiState.value.bikes.first { it.bike.name == "Road Secondary" }.bike.id
            vm.onIntent(BikeGarageIntent.SelectActiveBike(bike2Id))
            advanceUntilIdle()

            assertEquals(bike2Id, vm.uiState.value.activeBikeId)
            assertNull(vm.uiState.value.selectedWearPinAnchor)
            assertEquals(PinVisibility.HIDDEN, vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.BRAKE_PADS).visibility)
        } finally {
            scope.cancel()
        }
    }
}
