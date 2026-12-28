package com.traverse.presentation.garage

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.garage.GarageBikeAnchorKey
import com.traverse.domain.garage.GarageWearTier
import com.traverse.domain.garage.PinVisibility
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
class BikeGarageViewModelTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hex1 = HexId(0x8a2830828107fffL)

    @Test
    fun managesBikesCalculatesRideMileageAndEvaluatesMaintenanceSchedules() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 30L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
                activeAccountId = "pro-1",
            )
        }
        val idGen = UuidV7Generator(clock, Random(21))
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

            vm.onIntent(BikeGarageIntent.AddBike(name = "Gravel One", brand = "Canyon", model = "Grizl"))
            advanceUntilIdle()
            val bike1Id = vm.uiState.value.bikes.single().bike.id
            assertEquals(bike1Id, vm.uiState.value.activeBikeId)

            vm.onIntent(
                BikeGarageIntent.AddMaintenanceSchedule(
                    bikeId = bike1Id,
                    componentName = "Chain",
                    intervalMeters = 100_000.0,
                ),
            )
            advanceUntilIdle()

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bike1Id,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 3_600_000L,
                    distanceMeters = 70_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val itemAfterRide1 = vm.uiState.value.bikes.single()
            assertEquals(70_000.0, itemAfterRide1.computedDistanceMeters, 1e-6)
            assertEquals(70_000.0, storage.getBikeById(bike1Id)?.cumulativeDistanceMeters ?: 0.0, 1e-6)
            assertEquals(MaintenanceDueStatus.DUE_SOON, itemAfterRide1.maintenanceStatuses.single().dueStatus)
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, itemAfterRide1.maintenanceStatuses.single().pinVisibility)

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bike1Id,
                    startedAtMs = clock.currentMs + 43_200_000L,
                    endedAtMs = clock.currentMs + 46_800_000L,
                    distanceMeters = 15_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()

            val criticalItem = vm.uiState.value.bikes.single()
            assertEquals(85_000.0, criticalItem.computedDistanceMeters, 1e-6)
            assertEquals(MaintenanceDueStatus.OVERDUE, criticalItem.maintenanceStatuses.single().dueStatus)
            assertEquals(GarageWearTier.CRITICAL, criticalItem.maintenanceStatuses.single().wearTier)
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, criticalItem.maintenanceStatuses.single().pinVisibility)

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bike1Id,
                    startedAtMs = clock.currentMs + 86_400_000L,
                    endedAtMs = clock.currentMs + 90_000_000L,
                    distanceMeters = 25_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()

            val overdueItem = vm.uiState.value.bikes.single()
            assertEquals(110_000.0, overdueItem.computedDistanceMeters, 1e-6)
            val scheduleId = overdueItem.maintenanceStatuses.single().schedule.id
            assertEquals(MaintenanceDueStatus.OVERDUE, overdueItem.maintenanceStatuses.single().dueStatus)
            assertEquals(GarageWearTier.OVERDUE, overdueItem.maintenanceStatuses.single().wearTier)

            vm.onIntent(BikeGarageIntent.MarkMaintenanceServiced(scheduleId))
            advanceUntilIdle()
            assertEquals(MaintenanceDueStatus.OK, vm.uiState.value.bikes.single().maintenanceStatuses.single().dueStatus)

            vm.onIntent(BikeGarageIntent.AddBike(name = "Road Two", makePrimary = false))
            advanceUntilIdle()
            val bike2Id = vm.uiState.value.bikes.first { it.bike.name == "Road Two" }.bike.id
            vm.onIntent(BikeGarageIntent.SelectActiveBike(bike2Id))
            advanceUntilIdle()
            assertEquals(bike2Id, vm.uiState.value.activeBikeId)
            assertTrue(storage.getBikeById(bike2Id)?.isPrimary == true)
            assertFalse(storage.getBikeById(bike1Id)?.isPrimary == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun freeTierAllowsFirstBikeAndBlocksSecondaryBikeWithPaywallEffect() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = InMemoryMaintenanceScheduleStore(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(44)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(BikeGarageIntent.AddBike("Commuter"))
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.bikes.size)
            val firstBikeId = vm.uiState.value.bikes.single().bike.id
            assertEquals(BikeGarageEffect.BikeSaved(firstBikeId), vm.effects.first())

            val effect = async { vm.effects.first() }
            vm.onIntent(BikeGarageIntent.AddBike("Second Bike"))
            advanceUntilIdle()
            assertEquals(BikeGarageEffect.PaywallRequired, effect.await())
            assertEquals(1, vm.uiState.value.bikes.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionPropagatesWithoutSettingErrorMessage() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            onGetAllBikes = { throw CancellationException("cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = InMemoryMaintenanceScheduleStore(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(55)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.isLoading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recalculateMileageExcludesHealthKitDistanceFromPersistedMainStorage() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(66))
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

            vm.onIntent(BikeGarageIntent.AddBike("Endurance"))
            advanceUntilIdle()
            val bikeId = vm.uiState.value.bikes.single().bike.id

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 1_800_000L,
                    distanceMeters = 10_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs + 7_200_000L,
                    endedAtMs = clock.currentMs + 10_800_000L,
                    distanceMeters = 25_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )

            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val item = vm.uiState.value.bikes.single()
            assertEquals(35_000.0, item.computedDistanceMeters, 1e-6)
            assertEquals(10_000.0, item.bike.cumulativeDistanceMeters, 1e-6)
            assertEquals(10_000.0, storage.getBikeById(bikeId)?.cumulativeDistanceMeters ?: -1.0, 1e-6)

            storage.deleteAllHealthKitData()
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            assertEquals(10_000.0, vm.uiState.value.bikes.single().computedDistanceMeters, 1e-6)
            assertEquals(10_000.0, storage.getBikeById(bikeId)?.cumulativeDistanceMeters ?: -1.0, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recalculateMileagePreservesRestoredBikeBaseOdometerWithoutHealthKitLeak() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(77))
        val restoredBikeId = idGen.next()
        storage.saveBike(
            Bike(
                id = restoredBikeId,
                name = "Restored Touring",
                isPrimary = true,
                cumulativeDistanceMeters = 20_000.0,
                createdAtMs = clock.currentMs - 1_000_000L,
            ),
        )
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

            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            assertEquals(20_000.0, vm.uiState.value.bikes.single().computedDistanceMeters, 1e-6)

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = restoredBikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 1_800_000L,
                    distanceMeters = 5_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = restoredBikeId,
                    startedAtMs = clock.currentMs + 3_600_000L,
                    endedAtMs = clock.currentMs + 7_200_000L,
                    distanceMeters = 8_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )

            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val item = vm.uiState.value.bikes.single()
            assertEquals(33_000.0, item.computedDistanceMeters, 1e-6)
            assertEquals(25_000.0, item.bike.cumulativeDistanceMeters, 1e-6)
            assertEquals(25_000.0, storage.getBikeById(restoredBikeId)?.cumulativeDistanceMeters ?: -1.0, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun maintenanceScheduleUsesFullOdometerIncludingBaseAndSkipsSupersededHealthKitDuplicates() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(88))
        val bikeId = idGen.next()
        val gpxRide = Ride(
            id = idGen.next(),
            riderId = riderId,
            bikeId = bikeId,
            startedAtMs = clock.currentMs,
            endedAtMs = clock.currentMs + 1_800_000L,
            distanceMeters = 10_000.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1),
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
        )
        val hkSupersedingRide = Ride(
            id = idGen.next(),
            riderId = riderId,
            bikeId = bikeId,
            startedAtMs = clock.currentMs,
            endedAtMs = clock.currentMs + 1_800_000L,
            distanceMeters = 10_000.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1),
            provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
        )
        val storage = object : FakeStoragePort() {
            override suspend fun getAllRides(): List<Ride> = listOf(hkSupersedingRide)

            override suspend fun getMainRidesOnly(): List<Ride> = listOf(gpxRide)
        }.apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 30L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
                activeAccountId = "pro-1",
            )
            saveBike(
                Bike(
                    id = bikeId,
                    name = "Touring",
                    isPrimary = true,
                    cumulativeDistanceMeters = 30_000.0,
                    createdAtMs = clock.currentMs - 1_000_000L,
                ),
            )
        }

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

            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            assertEquals(30_000.0, vm.uiState.value.bikes.single().computedDistanceMeters, 1e-6)

            vm.onIntent(
                BikeGarageIntent.AddMaintenanceSchedule(
                    bikeId = bikeId,
                    componentName = "Brake Pads",
                    intervalMeters = 5_000.0,
                ),
            )
            advanceUntilIdle()

            val scheduleStatus = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(30_000.0, scheduleStatus.schedule.lastServicedOdometerMeters, 1e-6)
            assertEquals(0.0, scheduleStatus.distanceSinceServiceMeters, 1e-6)
            assertEquals(MaintenanceDueStatus.OK, scheduleStatus.dueStatus)

            vm.onIntent(BikeGarageIntent.MarkMaintenanceServiced(scheduleStatus.schedule.id))
            advanceUntilIdle()
            val afterService = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(30_000.0, afterService.schedule.lastServicedOdometerMeters, 1e-6)
            assertEquals(MaintenanceDueStatus.OK, afterService.dueStatus)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun backupRestoreRaisingBikeBaseOdometerAfterInitialLoadIsPreservedOnReloadAndRecalculate() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(91))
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

            vm.onIntent(BikeGarageIntent.AddBike("Touring"))
            advanceUntilIdle()
            val bike = vm.uiState.value.bikes.single().bike
            assertEquals(0.0, bike.cumulativeDistanceMeters, 1e-6)

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bike.id,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 1_800_000L,
                    distanceMeters = 5_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hex1),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            storage.saveBike(bike.copy(cumulativeDistanceMeters = 25_000.0))

            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            assertEquals(25_000.0, vm.uiState.value.bikes.single().computedDistanceMeters, 1e-6)

            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()
            assertEquals(25_000.0, storage.getBikeById(bike.id)?.cumulativeDistanceMeters ?: -1.0, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unifiedWearThresholdsAndTapToExpandPinStateFollowStudioContract() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 30L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
                activeAccountId = "pro-1",
            )
        }
        val idGen = UuidV7Generator(clock, Random(99))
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

            vm.onIntent(BikeGarageIntent.AddBike(name = "Studio Gravel"))
            advanceUntilIdle()
            val bikeId = vm.uiState.value.bikes.single().bike.id

            vm.onIntent(
                BikeGarageIntent.AddMaintenanceSchedule(
                    bikeId = bikeId,
                    componentName = "Цепь",
                    intervalMeters = 1_000_000.0,
                ),
            )
            advanceUntilIdle()

            suspend fun addRideMeters(meters: Double, offsetMs: Long) {
                storage.saveRide(
                    Ride(
                        id = idGen.next(),
                        riderId = riderId,
                        bikeId = bikeId,
                        startedAtMs = clock.currentMs + offsetMs,
                        endedAtMs = clock.currentMs + offsetMs + 1_800_000L,
                        distanceMeters = meters,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hex1),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                    ),
                )
            }

            // 0.599 wear -> OK / HIDDEN; tapping cannot expand a hidden healthy pin.
            addRideMeters(599_000.0, 1_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val at0599 = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(MaintenanceDueStatus.OK, at0599.dueStatus)
            assertEquals(PinVisibility.HIDDEN, at0599.pinVisibility)
            vm.onIntent(BikeGarageIntent.SelectWearPin(GarageBikeAnchorKey.CHAIN))
            assertNull(vm.uiState.value.selectedWearPinAnchor)
            assertFalse(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).showExpandedPill)

            // 0.600 wear -> DUE_SOON / COMPACT_DOT_AMBER; tap toggles expanded text pill.
            addRideMeters(1_000.0, 10_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val at0600 = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(MaintenanceDueStatus.DUE_SOON, at0600.dueStatus)
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, at0600.pinVisibility)
            assertFalse(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).showExpandedPill)

            vm.onIntent(BikeGarageIntent.SelectWearPin(GarageBikeAnchorKey.CHAIN))
            assertEquals(GarageBikeAnchorKey.CHAIN, vm.uiState.value.selectedWearPinAnchor)
            assertTrue(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).showExpandedPill)

            // Second tap toggles closed.
            vm.onIntent(BikeGarageIntent.SelectWearPin(GarageBikeAnchorKey.CHAIN))
            assertNull(vm.uiState.value.selectedWearPinAnchor)
            assertFalse(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).showExpandedPill)

            // 0.849 wear -> still DUE_SOON / COMPACT_DOT_AMBER.
            addRideMeters(249_000.0, 20_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val at0849 = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(MaintenanceDueStatus.DUE_SOON, at0849.dueStatus)
            assertEquals(PinVisibility.COMPACT_DOT_AMBER, at0849.pinVisibility)

            // 0.850 wear -> OVERDUE / CRITICAL / COMPACT_DOT_CRITICAL with soft halo.
            addRideMeters(1_000.0, 30_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val at0850 = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(MaintenanceDueStatus.OVERDUE, at0850.dueStatus)
            assertEquals(GarageWearTier.CRITICAL, at0850.wearTier)
            assertEquals(PinVisibility.COMPACT_DOT_CRITICAL, at0850.pinVisibility)
            val pin0850 = vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN)
            assertTrue(pin0850.showSoftHalo)
            assertFalse(pin0850.showExpandedPill)
            assertFalse(pin0850.isOverdue)

            vm.onIntent(BikeGarageIntent.SelectWearPin(GarageBikeAnchorKey.CHAIN))
            assertTrue(vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).showExpandedPill)

            // 1.000 wear -> OVERDUE with isOverdue = true; selected pin retained on same bike.
            addRideMeters(150_000.0, 40_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val pin1000 = vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN)
            assertEquals(GarageWearTier.OVERDUE, pin1000.tier)
            assertTrue(pin1000.isOverdue)
            assertTrue(pin1000.showExpandedPill)

            // Servicing resets wear to 0.0 (HIDDEN) and automatically clears selectedWearPinAnchor.
            vm.onIntent(BikeGarageIntent.MarkMaintenanceServiced(at0850.schedule.id))
            advanceUntilIdle()
            assertNull(vm.uiState.value.selectedWearPinAnchor)
            assertEquals(PinVisibility.HIDDEN, vm.uiState.value.pinPresentationFor(GarageBikeAnchorKey.CHAIN).visibility)
        } finally {
            scope.cancel()
        }
    }
}
