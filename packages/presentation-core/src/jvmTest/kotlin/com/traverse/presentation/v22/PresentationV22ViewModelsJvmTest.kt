package com.traverse.presentation.v22

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.timelapse.TimeLapseVideoExportPlan
import com.traverse.domain.timelapse.TimeLapseVideoResolution
import com.traverse.presentation.garage.BikeGarageEffect
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.garage.BikeGarageViewModel
import com.traverse.presentation.garage.InMemoryMaintenanceScheduleStore
import com.traverse.presentation.garage.InMemorySmartGaragePort
import com.traverse.presentation.garage.MaintenanceDueStatus
import com.traverse.presentation.garage.MaintenanceScheduleMeta
import com.traverse.presentation.garage.MaintenanceScheduleStore
import com.traverse.presentation.garage.UndoBannerState
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudViewModel
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryModel
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.presentation.testsupport.FakeCircleClipperPort
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import com.traverse.presentation.timelapse.AtlasTimeLapseIntent
import com.traverse.presentation.timelapse.AtlasTimeLapseViewModel
import com.traverse.presentation.timelapse.TimeLapseVideoExportState
import com.traverse.presentation.timelapse.TimeLapseVideoExporterPort
import com.traverse.storage.MaintenanceHistoryRecord
import com.traverse.storage.MaintenanceScheduleMetaRecord
import com.traverse.storage.SmartGarageStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PresentationV22ViewModelsJvmTest {
    private val riderId = UuidV7.generate(1_765_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hexBase = 0x8a11aa688007fffL
    private val dayMs = 86_400_000L

    private class BridgedSmartGarageStoragePort : FakeStoragePort(), SmartGarageStorage {
        val schedules = linkedMapOf<UuidV7, MaintenanceSchedule>()
        val metaByScheduleId = linkedMapOf<String, MaintenanceScheduleMetaRecord>()
        val historyById = linkedMapOf<String, MaintenanceHistoryRecord>()

        val scheduleStoreAdapter = object : MaintenanceScheduleStore {
            override suspend fun getAll(): List<MaintenanceSchedule> = schedules.values.toList()

            override suspend fun save(schedule: MaintenanceSchedule) {
                schedules[schedule.id] = schedule
            }

            override suspend fun delete(scheduleId: UuidV7): Boolean {
                val removed = schedules.remove(scheduleId) != null
                if (removed) {
                    metaByScheduleId.remove(scheduleId.value)
                    for ((id, entry) in historyById.entries.toList()) {
                        if (entry.scheduleId == scheduleId.value) {
                            historyById[id] = entry.copy(scheduleId = null)
                        }
                    }
                }
                return removed
            }

            override suspend fun deleteForBike(bikeId: UuidV7) {
                val ids = schedules.values.filter { it.bikeId == bikeId }.map { it.id }
                for (sid in ids) {
                    schedules.remove(sid)
                    metaByScheduleId.remove(sid.value)
                }
                val histIds = historyById.values.filter { it.bikeId == bikeId.value }.map { it.id }
                histIds.forEach { historyById.remove(it) }
            }
        }

        override suspend fun saveMaintenanceSchedule(schedule: MaintenanceSchedule) {
            schedules[schedule.id] = schedule
        }

        override suspend fun getAllMaintenanceSchedules(): List<MaintenanceSchedule> = schedules.values.toList()

        override suspend fun getMaintenanceSchedulesForBike(bikeId: UuidV7): List<MaintenanceSchedule> =
            schedules.values.filter { it.bikeId == bikeId }

        override suspend fun deleteMaintenanceSchedule(scheduleId: UuidV7): Boolean =
            scheduleStoreAdapter.delete(scheduleId)

        override suspend fun deleteMaintenanceSchedulesForBike(bikeId: UuidV7) {
            scheduleStoreAdapter.deleteForBike(bikeId)
        }

        override suspend fun upsertMaintenanceScheduleMeta(record: MaintenanceScheduleMetaRecord) {
            metaByScheduleId[record.scheduleId] = record
        }

        override suspend fun getMaintenanceScheduleMeta(scheduleId: String): MaintenanceScheduleMetaRecord? =
            metaByScheduleId[scheduleId]

        override suspend fun listAllMaintenanceScheduleMeta(): List<MaintenanceScheduleMetaRecord> =
            metaByScheduleId.values.toList()

        override suspend fun listMaintenanceScheduleMetaForBike(bikeId: String): List<MaintenanceScheduleMetaRecord> {
            val bikeScheduleIds = schedules.values.filter { it.bikeId.value == bikeId }.mapTo(HashSet()) { it.id.value }
            return metaByScheduleId.values.filter { it.scheduleId in bikeScheduleIds }
        }

        override suspend fun deleteMaintenanceScheduleMeta(scheduleId: String): Boolean =
            metaByScheduleId.remove(scheduleId) != null

        override suspend fun stampMaintenanceAlertCycleTokens(tokensByScheduleId: Map<String, String>) {
            for ((scheduleId, token) in tokensByScheduleId) {
                val existing = metaByScheduleId[scheduleId]
                metaByScheduleId[scheduleId] = if (existing != null) {
                    existing.copy(lastAlertedCycleToken = token)
                } else {
                    MaintenanceScheduleMetaRecord(scheduleId = scheduleId, lastAlertedCycleToken = token)
                }
            }
        }

        override suspend fun recordMaintenanceServiceAndHistory(
            historyEntryId: String,
            bikeId: String,
            scheduleId: String,
            componentName: String,
            presetKind: String,
            actionLabel: String,
            servicedAtMs: Long,
            backupEligibleOdometerMeters: Double,
            notes: String?,
            newAlertCycleToken: String?,
        ): MaintenanceHistoryRecord {
            val parsedScheduleId = UuidV7(scheduleId)
            val current = requireNotNull(schedules[parsedScheduleId]) { "Schedule missing: $scheduleId" }
            schedules[parsedScheduleId] = current.copy(
                lastServicedAtMs = servicedAtMs,
                lastServicedOdometerMeters = backupEligibleOdometerMeters,
            )
            val record = MaintenanceHistoryRecord(
                id = historyEntryId,
                bikeId = bikeId,
                scheduleId = scheduleId,
                componentName = componentName,
                presetKind = presetKind,
                actionLabel = actionLabel,
                servicedAtMs = servicedAtMs,
                odometerMeters = backupEligibleOdometerMeters,
                notes = notes,
            )
            historyById[historyEntryId] = record
            val existingMeta = metaByScheduleId[scheduleId]
            if (existingMeta != null) {
                metaByScheduleId[scheduleId] = existingMeta.copy(lastAlertedCycleToken = newAlertCycleToken)
            } else if (newAlertCycleToken != null) {
                metaByScheduleId[scheduleId] = MaintenanceScheduleMetaRecord(
                    scheduleId = scheduleId,
                    presetKind = presetKind,
                    lastAlertedCycleToken = newAlertCycleToken,
                    createdAtMs = servicedAtMs,
                )
            }
            return record
        }

        override suspend fun undoMaintenanceService(
            historyEntryId: String,
            scheduleId: String,
            previousServicedAtMs: Long?,
            previousServicedOdometerMeters: Double,
            previousAlertCycleToken: String?,
        ): Boolean {
            val hist = historyById[historyEntryId] ?: return false
            if (hist.scheduleId != scheduleId) return false
            val parsedScheduleId = UuidV7(scheduleId)
            val current = schedules[parsedScheduleId] ?: return false
            if (current.lastServicedAtMs != hist.servicedAtMs ||
                current.lastServicedOdometerMeters != hist.odometerMeters
            ) {
                return false
            }
            historyById.remove(historyEntryId)
            schedules[parsedScheduleId] = current.copy(
                lastServicedAtMs = previousServicedAtMs,
                lastServicedOdometerMeters = previousServicedOdometerMeters,
            )
            val existingMeta = metaByScheduleId[scheduleId]
            if (existingMeta != null) {
                metaByScheduleId[scheduleId] = existingMeta.copy(lastAlertedCycleToken = previousAlertCycleToken)
            } else if (previousAlertCycleToken != null) {
                metaByScheduleId[scheduleId] = MaintenanceScheduleMetaRecord(
                    scheduleId = scheduleId,
                    lastAlertedCycleToken = previousAlertCycleToken,
                )
            }
            return true
        }

        override suspend fun listMaintenanceHistoryForBike(bikeId: String): List<MaintenanceHistoryRecord> =
            historyById.values
                .filter { it.bikeId == bikeId }
                .sortedWith(compareByDescending<MaintenanceHistoryRecord> { it.servicedAtMs }.thenByDescending { it.id })

        override suspend fun listAllMaintenanceHistory(): List<MaintenanceHistoryRecord> =
            historyById.values
                .sortedWith(compareByDescending<MaintenanceHistoryRecord> { it.servicedAtMs }.thenByDescending { it.id })

        override suspend fun insertMaintenanceHistoryEntry(record: MaintenanceHistoryRecord) {
            historyById[record.id] = record
        }

        override suspend fun updateMaintenanceHistoryNotes(entryId: String, notes: String?): Boolean {
            val existing = historyById[entryId] ?: return false
            historyById[entryId] = existing.copy(notes = notes)
            return true
        }

        override suspend fun deleteMaintenanceHistoryEntry(entryId: String): Boolean =
            historyById.remove(entryId) != null
    }

    @Test
    fun smartGarage22EnforcesApple513SplitMileageRemainingClampHistoryCrudAnd5sUndo() = runTest {
        val clock = FakeClock(1_765_100_000_000L)
        val storage = BridgedSmartGarageStoragePort()
        val idGen = UuidV7Generator(clock, Random(101))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            // Constructed via exact 7-arg constructor so reflective SmartGarageStorageBridge.jvm.kt is exercised!
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = storage.scheduleStoreAdapter,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            assertEquals(7, vm.uiState.value.availablePresets.size)

            // Free tier rider creates 1st primary bike and adds custom components without hitting Paywall
            vm.onIntent(BikeGarageIntent.AddBike(name = "Canyon Grail", brand = "Canyon", model = "CF SLX"))
            advanceUntilIdle()
            val bikeId = vm.uiState.value.bikes.single().bike.id

            // Add CHAIN (500 km, alreadyUsedKm = 100 km -> 80% remaining) + TUBELESS_SEALANT (90 days, alreadyElapsedDays = 45 -> 50% remaining)
            vm.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bikeId,
                    preset = MaintenanceComponentPreset.CHAIN,
                    intervalKm = 500,
                    alreadyUsedKm = 100.0,
                    notes = "Парафиновая смазка Squirt",
                ),
            )
            advanceUntilIdle()

            vm.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bikeId,
                    preset = MaintenanceComponentPreset.TUBELESS_SEALANT,
                    intervalKm = null,
                    intervalDays = 90,
                    alreadyElapsedDays = 45,
                    notes = "Stan's 60 мл",
                ),
            )
            advanceUntilIdle()

            val statuses0 = vm.uiState.value.bikes.single().maintenanceStatuses
            assertEquals(2, statuses0.size)
            val chain0 = statuses0.first { it.preset == MaintenanceComponentPreset.CHAIN }
            val sealant0 = statuses0.first { it.preset == MaintenanceComponentPreset.TUBELESS_SEALANT }
            assertEquals(80, chain0.remainingPercent)
            assertEquals("Смазал", chain0.actionVerbRu)
            assertEquals("Парафиновая смазка Squirt", chain0.notes)
            assertEquals(50, sealant0.remainingPercent)
            assertEquals("Обновил", sealant0.actionVerbRu)

            // Save 150 km NATIVE_GPS ride + 200 km APPLE_HEALTHKIT ride AFTER component creation:
            // Chain effective wear = 100 (initial) + 150 (main) + 200 (HK in-memory) = 450 km / 500 km -> 10% remaining!
            clock.advanceBy(3_600_000L)
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 3_600_000L,
                    distanceMeters = 150_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase)),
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
                    distanceMeters = 200_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 1L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )
            clock.advanceBy(20_000_000L)
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val itemMixed = vm.uiState.value.bikes.single()
            assertEquals(350_000.0, itemMixed.computedDistanceMeters, 1e-6)
            // Persisted bike odometer strictly excludes HealthKit (150 km ONLY!)
            assertEquals(150_000.0, storage.getBikeById(bikeId)!!.cumulativeDistanceMeters, 1e-6)
            val chainMixed = itemMixed.maintenanceStatuses.first { it.preset == MaintenanceComponentPreset.CHAIN }
            assertEquals(450_000.0, chainMixed.distanceSinceServiceMeters, 1e-6)
            assertEquals(10, chainMixed.remainingPercent)

            // Push way overdue (+120 km NATIVE_GPS -> 570 / 500 km = 114% wear) -> remainingPercent strictly clamped to 0% (NEVER -14%!)
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 3_600_000L,
                    distanceMeters = 120_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 2L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            clock.advanceBy(7_200_000L)
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val chainOverdue = vm.uiState.value.bikes.single().maintenanceStatuses.first { it.preset == MaintenanceComponentPreset.CHAIN }
            assertEquals(0, chainOverdue.remainingPercent)
            assertEquals(MaintenanceDueStatus.OVERDUE, chainOverdue.dueStatus)

            // RecordComponentServiced: persists ONLY backupEligibleDistanceMeters (150 + 120 = 270 km, 0 HealthKit!) + 5s Undo banner
            val preServiceOdometer = chainOverdue.schedule.lastServicedOdometerMeters
            val preServiceAtMs = chainOverdue.schedule.lastServicedAtMs
            vm.onIntent(
                BikeGarageIntent.RecordComponentServiced(
                    scheduleId = chainOverdue.schedule.id,
                    notes = "Свежий парафин перед бреветом",
                ),
            )
            advanceUntilIdle()

            val banner = assertNotNull(vm.uiState.value.undoBanner)
            assertEquals(UndoBannerState.DEFAULT_MESSAGE_RU, banner.messageRu)
            val afterServiceBike = vm.uiState.value.bikes.single()
            val chainAfterService = afterServiceBike.maintenanceStatuses.first { it.preset == MaintenanceComponentPreset.CHAIN }
            assertEquals(100, chainAfterService.remainingPercent)
            assertEquals(270_000.0, chainAfterService.schedule.lastServicedOdometerMeters, 1e-6)
            assertEquals(1, afterServiceBike.maintenanceHistory.size)
            val histEntry = afterServiceBike.maintenanceHistory.single()
            assertEquals(270_000.0, histEntry.odometerMeters, 1e-6)
            assertEquals("Свежий парафин перед бреветом", histEntry.notes)

            // Undo within 5 seconds (t + 3_000 ms): rolls back history entry + restores schedule odometer & timestamp
            clock.advanceBy(3_000L)
            vm.onIntent(BikeGarageIntent.UndoLastMaintenanceService)
            advanceUntilIdle()
            assertNull(vm.uiState.value.undoBanner)
            assertTrue(vm.uiState.value.bikes.single().maintenanceHistory.isEmpty())
            val chainRolledBack = vm.uiState.value.bikes.single().maintenanceStatuses.first { it.preset == MaintenanceComponentPreset.CHAIN }
            assertEquals(preServiceOdometer, chainRolledBack.schedule.lastServicedOdometerMeters, 1e-6)
            assertEquals(preServiceAtMs, chainRolledBack.schedule.lastServicedAtMs)
            assertEquals(0, chainRolledBack.remainingPercent)

            // Service again, advance past 5-second undo window (+5_001 ms) -> Undo is rejected, history stays intact!
            vm.onIntent(BikeGarageIntent.RecordComponentServiced(scheduleId = chainRolledBack.schedule.id, notes = "Первичная заметка"))
            advanceUntilIdle()
            clock.advanceBy(5_001L)
            vm.onIntent(BikeGarageIntent.UndoLastMaintenanceService)
            advanceUntilIdle()
            assertNull(vm.uiState.value.undoBanner)
            val persistedHistory = vm.uiState.value.bikes.single().maintenanceHistory.single()
            assertEquals("Первичная заметка", persistedHistory.notes)

            // UpdateMaintenanceHistoryNote + DeleteMaintenanceComponent preserves history with scheduleId = null!
            vm.onIntent(BikeGarageIntent.UpdateMaintenanceHistoryNote(persistedHistory.id, "Обновлённая заметка 2.2"))
            advanceUntilIdle()
            assertEquals("Обновлённая заметка 2.2", vm.uiState.value.bikes.single().maintenanceHistory.single().notes)

            vm.onIntent(BikeGarageIntent.DeleteMaintenanceComponent(chainRolledBack.schedule.id))
            advanceUntilIdle()
            val afterDeleteSchedule = vm.uiState.value.bikes.single()
            assertEquals(1, afterDeleteSchedule.maintenanceStatuses.size)
            val survivingHistory = afterDeleteSchedule.maintenanceHistory.single()
            assertNull(survivingHistory.scheduleId)
            assertEquals("Цепь", survivingHistory.componentName)
            assertEquals("Обновлённая заметка 2.2", survivingHistory.notes)

            // DeleteMaintenanceHistoryEntry removes the entry cleanly
            vm.onIntent(BikeGarageIntent.DeleteMaintenanceHistoryEntry(survivingHistory.id))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.bikes.single().maintenanceHistory.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun proactiveMaintenanceAlertsSuppressDuringActiveRideCoalesceBulkImportAndDedupByCycleToken() = runTest {
        val clock = FakeClock(1_765_200_000_000L)
        val storage = BridgedSmartGarageStoragePort()
        val idGen = UuidV7Generator(clock, Random(202))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = storage.scheduleStoreAdapter,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(BikeGarageIntent.AddBike(name = "Specialized Diverge"))
            advanceUntilIdle()
            val bikeId = vm.uiState.value.bikes.single().bike.id

            for ((preset, km) in listOf(
                MaintenanceComponentPreset.CHAIN to 300,
                MaintenanceComponentPreset.BRAKE_PADS to 1_500,
                MaintenanceComponentPreset.TIRES to 3_000,
            )) {
                vm.onIntent(
                    BikeGarageIntent.AddCustomMaintenanceComponent(
                        bikeId = bikeId,
                        preset = preset,
                        intervalKm = km,
                    ),
                )
                advanceUntilIdle()
            }

            // Bulk ZIP import adds 3_500 km -> all 3 components cross 100% threshold simultaneously!
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 10_000L,
                    distanceMeters = 3_500_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
                ),
            )

            // 1. Strictly suppressed while an active ride is in progress (0 alerts, 0 stamped cycleTokens)
            vm.onIntent(BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = true))
            advanceUntilIdle()
            assertNull(vm.uiState.value.proactiveMaintenanceAlert)
            assertTrue(storage.metaByScheduleId.values.all { it.lastAlertedCycleToken == null })

            // 2. Evaluated outside active ride -> 1 single coalesced calm banner + all 3 cycleTokens stamped atomically
            vm.onIntent(BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = false))
            advanceUntilIdle()
            val alert1 = assertNotNull(vm.uiState.value.proactiveMaintenanceAlert)
            assertEquals(3, alert1.overdueScheduleIds.size)
            assertEquals("Specialized Diverge: пора обслужить Цепь и ещё 2 компонента", alert1.bannerMessageRu)
            assertTrue(storage.metaByScheduleId.values.all { !it.lastAlertedCycleToken.isNullOrBlank() })

            // 3. Dismiss + re-evaluate on same cycle -> ZERO duplicate spam!
            vm.onIntent(BikeGarageIntent.DismissProactiveMaintenanceAlert)
            vm.onIntent(BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = false))
            advanceUntilIdle()
            assertNull(vm.uiState.value.proactiveMaintenanceAlert)

            // 4. Service Chain (advancing its cycleToken) and ride another +400 km -> alerts ONLY for Chain!
            val chainId = vm.uiState.value.bikes.single().maintenanceStatuses
                .first { it.preset == MaintenanceComponentPreset.CHAIN }.schedule.id
            clock.advanceBy(60_000L)
            vm.onIntent(BikeGarageIntent.RecordComponentServiced(chainId))
            advanceUntilIdle()

            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs,
                    endedAtMs = clock.currentMs + 3_600_000L,
                    distanceMeters = 400_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 3L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = false))
            advanceUntilIdle()
            val alert2 = assertNotNull(vm.uiState.value.proactiveMaintenanceAlert)
            assertEquals(listOf(chainId), alert2.overdueScheduleIds)
            assertEquals("Specialized Diverge: пора обслужить Цепь", alert2.bannerMessageRu)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun atlasTimeLapse22VideoExportRuns210FramePlanCancelsWithGuaranteedTmpCleanupAndRejectsHealthKitOnly() = runTest {
        val clock = FakeClock(1_765_300_000_000L)
        val homeHex = HexId(hexBase + 10L)
        val publicHex1 = HexId(hexBase + 11L)
        val publicHex2 = HexId(hexBase + 12L)
        val hkOnlyHex = HexId(hexBase + 13L)

        val coords = mapOf(
            homeHex to GeoCoordinate(55.7500, 37.6000),
            publicHex1 to GeoCoordinate(55.7850, 37.6500),
            publicHex2 to GeoCoordinate(55.7920, 37.6650),
            hkOnlyHex to GeoCoordinate(55.8000, 37.6800),
        )

        // 1. HealthKit-only storage MUST fail closed before invoking the video encoder (Apple 5.1.3)
        var hkEncodeCalls = 0
        val hkOnlyStorage = FakeStoragePort().apply {
            saveRide(
                Ride(
                    id = UuidV7.generate(clock.currentMs),
                    riderId = riderId,
                    startedAtMs = clock.currentMs - 3_600_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 12_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(hkOnlyHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val hkVm = AtlasTimeLapseViewModel(
                storagePort = hkOnlyStorage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { coords[it] },
                privacyTrimSeed = 42L,
                clock = clock,
                videoExporter = object : TimeLapseVideoExporterPort {
                    override suspend fun encodeVideo(
                        plan: TimeLapseVideoExportPlan,
                        tempOutputPath: String,
                        onProgressPercent: (Int) -> Unit,
                    ): String {
                        hkEncodeCalls++
                        return "/exports/never.mp4"
                    }

                    override suspend fun cleanupTempFile(tempOutputPath: String) {}
                },
            )
            hkVm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            advanceUntilIdle()
            assertEquals(0, hkEncodeCalls)
            val errState = assertIs<TimeLapseVideoExportState.Error>(hkVm.uiState.value.videoExportState)
            assertTrue(errState.message.contains("Apple Health"))

            // 2. Mixed storage + active 500m Home PrivacyZone: cooperative cancel unlinks .mp4.tmp, then full export succeeds!
            val mixedStorage = FakeStoragePort().apply {
                saveRegionPack(
                    RegionPack(
                        packId = "ru-mow-moscow",
                        name = "Москва",
                        packVersion = "v1",
                        graphEpochId = "epoch-1",
                        hexDenominatorVersion = 1,
                        valhallaTileIds = listOf("2/000/820/133"),
                        sizeBytes = 64L * 1024L * 1024L,
                        isDownloaded = true,
                        isHomePack = true,
                        totalRideableHexCount = 1_000L,
                    ),
                )
                savePrivacyZone(
                    PrivacyZone(
                        id = UuidV7.generate(clock.currentMs - 10_000L),
                        name = "Дом",
                        kind = PrivacyZoneKind.HOME,
                        centerLatDeg = 55.7500,
                        centerLonDeg = 37.6000,
                        radiusMeters = 500.0,
                        jitterLatDeg = 0.0,
                        jitterLonDeg = 0.0,
                        createdAtMs = clock.currentMs - 10_000L,
                        active = true,
                    ),
                )
                saveRide(
                    Ride(
                        id = UuidV7.generate(clock.currentMs - 2 * dayMs),
                        riderId = riderId,
                        startedAtMs = clock.currentMs - 2 * dayMs,
                        endedAtMs = clock.currentMs - 2 * dayMs + 3_600_000L,
                        distanceMeters = 18_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(homeHex, publicHex1),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                    ),
                )
                saveRide(
                    Ride(
                        id = UuidV7.generate(clock.currentMs - dayMs),
                        riderId = riderId,
                        startedAtMs = clock.currentMs - dayMs,
                        endedAtMs = clock.currentMs - dayMs + 3_600_000L,
                        distanceMeters = 22_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(publicHex2),
                        provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                    ),
                )
                saveRide(
                    Ride(
                        id = UuidV7.generate(clock.currentMs),
                        riderId = riderId,
                        startedAtMs = clock.currentMs - 1_800_000L,
                        endedAtMs = clock.currentMs,
                        distanceMeters = 50_000.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = setOf(hkOnlyHex),
                        provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                    ),
                )
            }

            val cleanedTmpPaths = mutableListOf<String>()
            var blockMidEncode = true
            val encodeGate = CompletableDeferred<Unit>()
            var capturedPlan: TimeLapseVideoExportPlan? = null

            val exporter = object : TimeLapseVideoExporterPort {
                override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String =
                    "/cache/traverse-timelapse-test.mp4.tmp"

                override suspend fun encodeVideo(
                    plan: TimeLapseVideoExportPlan,
                    tempOutputPath: String,
                    onProgressPercent: (Int) -> Unit,
                ): String {
                    capturedPlan = plan
                    onProgressPercent(45)
                    if (blockMidEncode) {
                        encodeGate.await()
                    }
                    onProgressPercent(100)
                    return "/cache/traverse-timelapse-test.mp4"
                }

                override suspend fun cleanupTempFile(tempOutputPath: String) {
                    cleanedTmpPaths += tempOutputPath
                }
            }

            val vm = AtlasTimeLapseViewModel(
                storagePort = mixedStorage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { coords[it] },
                privacyTrimSeed = 77L,
                clock = clock,
                videoExporter = exporter,
            )

            // Start export -> pauses mid-encode at 45% -> CancelVideoExport -> resets to Idle & cleans up .mp4.tmp!
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            runCurrent()
            assertEquals(TimeLapseVideoExportState.Encoding(45), vm.uiState.value.videoExportState)

            vm.onIntent(AtlasTimeLapseIntent.CancelVideoExport)
            advanceUntilIdle()
            assertEquals(TimeLapseVideoExportState.Idle, vm.uiState.value.videoExportState)
            assertEquals(listOf("/cache/traverse-timelapse-test.mp4.tmp"), cleanedTmpPaths)

            // Second run completes cleanly -> Ready state (DEF-001: no VideoExportReady effect!), 0 extra cleanup calls
            blockMidEncode = false
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_720P))
            advanceUntilIdle()

            assertEquals(
                TimeLapseVideoExportState.Ready("/cache/traverse-timelapse-test.mp4"),
                vm.uiState.value.videoExportState,
            )
            assertEquals(1, cleanedTmpPaths.size)

            val plan = assertNotNull(capturedPlan)
            assertEquals(TimeLapseVideoResolution.HD_720P, plan.resolution)
            assertEquals(210, plan.totalFrames)
            assertEquals(30, plan.fps)
            assertTrue(plan.hasActivePrivacyZone)
            assertEquals("Дом скрыт · 500 м", plan.privacyBadgeTextRu)
            assertEquals("Москва", plan.cityNameRu)
            val exportedHexIds = plan.timeline.sortedHexes.map { it.hexId }.toSet()
            assertEquals(setOf(publicHex1, publicHex2), exportedHexIds)
            assertFalse(homeHex in exportedHexIds)
            assertFalse(hkOnlyHex in exportedHexIds)
            // Post-mask camera center must frame publicHex1/publicHex2 (~55.788), NOT homeHex (55.750)!
            assertTrue(plan.cameraFrame.centerLatDeg > 55.775)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummary22FormatsCalmMaintenanceAlertsAt15PercentThresholdWithZero104PercentStrings() = runTest {
        val clock = FakeClock(1_765_400_000_000L)
        val storage = BridgedSmartGarageStoragePort()
        val idGen = UuidV7Generator(clock, Random(303))
        val bikeId = idGen.next()
        storage.saveBike(
            Bike(
                id = bikeId,
                name = "Trek Checkpoint",
                isPrimary = true,
                cumulativeDistanceMeters = 440_000.0, // 440 km
                createdAtMs = clock.currentMs - 100 * dayMs,
            ),
        )

        // 1. At 400 / 500 km (20% remaining > 15%): NO alert!
        val okSchedule = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 500_000.0,
            lastServicedAtMs = clock.currentMs - 10 * dayMs,
            lastServicedOdometerMeters = 40_000.0,
        )
        assertNull(
            PostRideSummaryModel.findOverdueMaintenanceAlert(
                bikeOdometerMeters = 440_000.0,
                schedules = listOf(okSchedule),
                nowMs = clock.currentMs,
            ),
        )

        // 2. Single sealant component at 80 / 90 days (11% remaining <= 15%): "Пора обновить: Герметик"
        val sealantSchedule = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Герметик",
            intervalDays = 90,
            lastServicedAtMs = clock.currentMs - 80 * dayMs,
            lastServicedOdometerMeters = 0.0,
        )
        assertEquals(
            "Пора обновить: Герметик",
            PostRideSummaryModel.findOverdueMaintenanceAlert(
                bikeOdometerMeters = 440_000.0,
                schedules = listOf(sealantSchedule),
                nowMs = clock.currentMs,
            ),
        )

        // 3. Multiple components <= 15% remaining (Chain at 104% wear / 0% remaining + Sealant at 11% + Pads at 14%) via ViewModel
        val overdueChain = okSchedule.copy(lastServicedOdometerMeters = -80_000.0) // 520 / 500 km = 104% wear -> 0% remaining
        val duePads = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Колодки",
            intervalMeters = 1_000_000.0,
            lastServicedAtMs = clock.currentMs - 20 * dayMs,
            lastServicedOdometerMeters = -420_000.0, // 860 / 1000 km -> 14% remaining
        )
        storage.saveMaintenanceSchedule(overdueChain)
        storage.saveMaintenanceSchedule(sealantSchedule)
        storage.saveMaintenanceSchedule(duePads)

        val rideId = idGen.next()
        storage.saveRide(
            Ride(
                id = rideId,
                riderId = riderId,
                bikeId = bikeId,
                startedAtMs = clock.currentMs - 3_600_000L,
                endedAtMs = clock.currentMs,
                distanceMeters = 25_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(HexId(hexBase)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            val banner = assertNotNull(vm.uiState.value.maintenanceAlertBanner)
            assertEquals("Пора обслужить: Цепь и ещё 2", banner)
            assertFalse(banner.contains("104%"))
            assertFalse(banner.contains("-"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidDoubleStartVideoExportJoinsPreviousCleanupBeforeNewJobTouchesMp4Tmp() = runTest {
        val clock = FakeClock(1_765_350_000_000L)
        val publicHex = HexId(hexBase + 50L)
        val storage = FakeStoragePort().apply {
            saveRide(
                Ride(
                    id = UuidV7.generate(clock.currentMs),
                    riderId = riderId,
                    startedAtMs = clock.currentMs - 3_600_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 15_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(publicHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
        }

        val events = mutableListOf<String>()
        val liveTmpFiles = linkedSetOf<String>()
        var encodeAttempt = 0
        val firstEncodeBlock = CompletableDeferred<Unit>()

        val exporter = object : TimeLapseVideoExporterPort {
            override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String =
                "/cache/shared-timelapse.mp4.tmp"

            override suspend fun encodeVideo(
                plan: TimeLapseVideoExportPlan,
                tempOutputPath: String,
                onProgressPercent: (Int) -> Unit,
            ): String {
                val attempt = ++encodeAttempt
                events += "encode_start_$attempt"
                liveTmpFiles += tempOutputPath
                onProgressPercent(20)
                if (attempt == 1) {
                    firstEncodeBlock.await()
                } else {
                    yield()
                    assertTrue(
                        tempOutputPath in liveTmpFiles,
                        "Active job's .mp4.tmp must NEVER be deleted by superseded job cleanup!",
                    )
                }
                onProgressPercent(100)
                events += "encode_done_$attempt"
                return "/cache/final-$attempt.mp4"
            }

            override suspend fun cleanupTempFile(tempOutputPath: String) {
                yield()
                liveTmpFiles.remove(tempOutputPath)
                events += "cleanup_$tempOutputPath"
            }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { GeoCoordinate(55.78, 37.65) },
                clock = clock,
                videoExporter = exporter,
            )

            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            runCurrent()
            assertEquals(TimeLapseVideoExportState.Encoding(20), vm.uiState.value.videoExportState)

            // Fire a second StartVideoExport immediately WITHOUT CancelVideoExport while Job #1 is still active
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_720P))
            advanceUntilIdle()

            assertEquals(
                TimeLapseVideoExportState.Ready("/cache/final-2.mp4"),
                vm.uiState.value.videoExportState,
            )
            assertEquals(
                listOf(
                    "encode_start_1",
                    "cleanup_/cache/shared-timelapse.mp4.tmp",
                    "encode_start_2",
                    "encode_done_2",
                ),
                events,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelVideoExportFollowedByImmediateStartVideoExportAwaitsCleanupBeforeSecondEncodeStarts() = runTest {
        val clock = FakeClock(1_765_360_000_000L)
        val publicHex = HexId(hexBase + 55L)
        val storage = FakeStoragePort().apply {
            saveRide(
                Ride(
                    id = UuidV7.generate(clock.currentMs),
                    riderId = riderId,
                    startedAtMs = clock.currentMs - 3_600_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 15_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(publicHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
        }

        val events = mutableListOf<String>()
        val liveTmpFiles = linkedSetOf<String>()
        var encodeAttempt = 0
        val firstEncodeBlock = CompletableDeferred<Unit>()

        val exporter = object : TimeLapseVideoExporterPort {
            override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String =
                "/cache/shared-cancel-restart.mp4.tmp"

            override suspend fun encodeVideo(
                plan: TimeLapseVideoExportPlan,
                tempOutputPath: String,
                onProgressPercent: (Int) -> Unit,
            ): String {
                val attempt = ++encodeAttempt
                events += "encode_start_$attempt"
                liveTmpFiles += tempOutputPath
                onProgressPercent(25)
                if (attempt == 1) {
                    firstEncodeBlock.await()
                } else {
                    yield()
                    assertTrue(
                        tempOutputPath in liveTmpFiles,
                        "Job #2 .mp4.tmp must NEVER be deleted by cancelled Job #1 cleanup!",
                    )
                }
                onProgressPercent(100)
                events += "encode_done_$attempt"
                return "/cache/cancel-restart-$attempt.mp4"
            }

            override suspend fun cleanupTempFile(tempOutputPath: String) {
                yield()
                liveTmpFiles.remove(tempOutputPath)
                events += "cleanup_$tempOutputPath"
            }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { GeoCoordinate(55.78, 37.65) },
                clock = clock,
                videoExporter = exporter,
            )

            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            runCurrent()
            assertEquals(TimeLapseVideoExportState.Encoding(25), vm.uiState.value.videoExportState)

            // DEF-002-R2: CancelVideoExport -> IMMEDIATE StartVideoExport WITHOUT advanceUntilIdle() in between!
            vm.onIntent(AtlasTimeLapseIntent.CancelVideoExport)
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_720P))
            advanceUntilIdle()

            assertEquals(
                TimeLapseVideoExportState.Ready("/cache/cancel-restart-2.mp4"),
                vm.uiState.value.videoExportState,
            )
            assertEquals(
                listOf(
                    "encode_start_1",
                    "cleanup_/cache/shared-cancel-restart.mp4.tmp",
                    "encode_start_2",
                    "encode_done_2",
                ),
                events,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidTripleStartVideoExportChainSerializesTempFileLifecycleUntilFirstCleanupCompletes() = runTest {
        val clock = FakeClock(1_765_390_000_000L)
        val publicHex = HexId(hexBase + 56L)
        val storage = FakeStoragePort().apply {
            saveRide(
                Ride(
                    id = UuidV7.generate(clock.currentMs),
                    riderId = riderId,
                    startedAtMs = clock.currentMs - 3_600_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 18_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(publicHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
        }

        val events = mutableListOf<String>()
        val liveTmpFiles = linkedSetOf<String>()
        var allocateAttempt = 0
        var encodeAttempt = 0
        val encodeABlock = CompletableDeferred<Unit>()
        val cleanupAGate = CompletableDeferred<Unit>()

        val exporter = object : TimeLapseVideoExporterPort {
            override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String {
                val attempt = ++allocateAttempt
                events += "allocate_$attempt"
                return "/cache/shared-abc-chain.mp4.tmp"
            }

            override suspend fun encodeVideo(
                plan: TimeLapseVideoExportPlan,
                tempOutputPath: String,
                onProgressPercent: (Int) -> Unit,
            ): String {
                val attempt = ++encodeAttempt
                events += "encode_start_$attempt"
                liveTmpFiles += tempOutputPath
                onProgressPercent(30)
                if (attempt == 1) {
                    encodeABlock.await()
                } else {
                    yield()
                    assertTrue(
                        tempOutputPath in liveTmpFiles,
                        "Export C .mp4.tmp must NEVER be deleted by Export A cleanup!",
                    )
                }
                onProgressPercent(100)
                events += "encode_done_$attempt"
                return "/cache/abc-chain-$attempt.mp4"
            }

            override suspend fun cleanupTempFile(tempOutputPath: String) {
                events += "cleanup_start_1"
                cleanupAGate.await()
                liveTmpFiles.remove(tempOutputPath)
                events += "cleanup_done_1"
            }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { GeoCoordinate(55.78, 37.65) },
                clock = clock,
                videoExporter = exporter,
            )

            // Step 1: Start A -> enters encodeVideo and holds videoExportFileMutex
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            runCurrent()
            assertEquals(listOf("allocate_1", "encode_start_1"), events)

            // Step 2: Start B -> cancels A; A enters NonCancellable cleanupTempFile and suspends on cleanupAGate
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_720P))
            runCurrent()
            assertEquals(listOf("allocate_1", "encode_start_1", "cleanup_start_1"), events)

            // Step 3: Start C immediately while A is STILL suspended in NonCancellable cleanup!
            // B cancels cleanly, and C MUST block on videoExportFileMutex before touching allocateTempOutputPath or encodeVideo.
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_1080P))
            runCurrent()
            assertEquals(
                listOf("allocate_1", "encode_start_1", "cleanup_start_1"),
                events,
                "Export C must NOT allocate or start encoding before Export A finishes NonCancellable cleanup!",
            )

            // Release A's cleanup -> A finishes cleanup & unlocks mutex -> only then C allocates & encodes cleanly!
            cleanupAGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(
                TimeLapseVideoExportState.Ready("/cache/abc-chain-2.mp4"),
                vm.uiState.value.videoExportState,
            )
            assertTrue(
                "/cache/shared-abc-chain.mp4.tmp" in liveTmpFiles,
                "Export A cleanup must never delete Export C's active temp file!",
            )
            assertEquals(
                listOf(
                    "allocate_1",
                    "encode_start_1",
                    "cleanup_start_1",
                    "cleanup_done_1",
                    "allocate_2",
                    "encode_start_2",
                    "encode_done_2",
                ),
                events,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun postRideSummaryAndActiveRideDeduplicateSupersededMainHealthKitRidesAndAcceptInjectedSmartGaragePort() = runTest {
        val clock = FakeClock(1_765_420_000_000L)
        val idGen = UuidV7Generator(clock, Random(404))
        val bikeId = idGen.next()
        val serviceTimeMs = clock.currentMs - 5 * dayMs

        // Superseded storage: getMainRidesOnly() has a 20 km FIT ride (included in bike.cumulativeDistanceMeters = 20 km),
        // while getAllRides() replaced that FIT ride with a matching 20 km APPLE_HEALTHKIT ride within 5 minutes!
        val fitRide = Ride(
            id = idGen.next(),
            riderId = riderId,
            bikeId = bikeId,
            startedAtMs = clock.currentMs - 3_600_000L,
            endedAtMs = clock.currentMs,
            distanceMeters = 20_000.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(HexId(hexBase)),
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
        )
        val hkDuplicateRide = Ride(
            id = idGen.next(),
            riderId = riderId,
            bikeId = bikeId,
            startedAtMs = fitRide.startedAtMs + 30_000L,
            endedAtMs = fitRide.endedAtMs + 25_000L,
            distanceMeters = 20_000.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(HexId(hexBase)),
            provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
        )

        val dedupStorage = object : FakeStoragePort() {
            override suspend fun getAllRides(): List<Ride> = listOf(hkDuplicateRide)
            override suspend fun getMainRidesOnly(): List<Ride> = listOf(fitRide)
            override suspend fun getHealthKitRidesOnly(): List<Ride> = listOf(hkDuplicateRide)
        }
        dedupStorage.saveBike(
            Bike(
                id = bikeId,
                name = "Cervélo Áspero",
                isPrimary = true,
                cumulativeDistanceMeters = 20_000.0,
                createdAtMs = serviceTimeMs - 10 * dayMs,
            ),
        )

        // 30 km interval: 20 km deduplicated wear -> 33% remaining (> 15%) -> MUST NOT alert! (Without dedup, 20 + 20 = 40 km -> false alert!)
        val chain30km = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 30_000.0,
            lastServicedAtMs = serviceTimeMs,
            lastServicedOdometerMeters = 0.0,
        )
        dedupStorage.saveMaintenanceSchedule(chain30km)
        dedupStorage.saveRide(fitRide)

        val injectedSmartGarage = InMemorySmartGaragePort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val summaryVm = PostRideSummaryViewModel(
                storagePort = dedupStorage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                smartGaragePort = injectedSmartGarage,
            )
            summaryVm.onIntent(PostRideSummaryIntent.LoadRide(fitRide.id))
            advanceUntilIdle()
            assertNull(
                summaryVm.uiState.value.maintenanceAlertBanner,
                "Superseded 20 km FIT + 20 km HK duplicate must count as 20 km (33% remaining), never 40 km!",
            )

            // DEF-007: Inject custom preset metadata (TUBELESS_SEALANT on custom-named component) via smartGaragePort on plain StoragePort!
            val customSealant = MaintenanceSchedule(
                id = idGen.next(),
                bikeId = bikeId,
                componentName = "Orange Seal Endurance",
                intervalMeters = 22_000.0, // 20 / 22 km -> 9% remaining <= 15%
                lastServicedAtMs = serviceTimeMs,
                lastServicedOdometerMeters = 0.0,
            )
            dedupStorage.saveMaintenanceSchedule(customSealant)
            injectedSmartGarage.upsertScheduleMeta(
                MaintenanceScheduleMeta(
                    scheduleId = customSealant.id,
                    presetKind = MaintenanceComponentPreset.TUBELESS_SEALANT,
                    createdAtMs = serviceTimeMs,
                ),
            )

            summaryVm.onIntent(PostRideSummaryIntent.LoadRide(fitRide.id))
            advanceUntilIdle()
            assertEquals("Пора обновить: Orange Seal Endurance", summaryVm.uiState.value.maintenanceAlertBanner)

            // OBS-001: Finalize an active ride on ActiveRideHudViewModel with injected smartGaragePort and verify overdueMaintenanceAlert
            val hudVm = ActiveRideHudViewModel(
                recordingPort = FakeRecordingPort(),
                storagePort = dedupStorage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
                smartGaragePort = injectedSmartGarage,
            )
            hudVm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId))
            advanceUntilIdle()
            val fixTs = clock.currentMs
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(latDeg = 55.7500, lonDeg = 37.6100, timestampMs = fixTs, horizontalAccuracyMeters = 4.0),
                    discoveredHexId = HexId(hexBase + 70L),
                    startH3Res8 = startRes8,
                ),
            )
            clock.advanceBy(15_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(latDeg = 55.7545, lonDeg = 37.6150, timestampMs = clock.currentMs, horizontalAccuracyMeters = 4.0),
                    discoveredHexId = HexId(hexBase + 71L),
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()
            hudVm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(
                "Пора обновить: Orange Seal Endurance",
                hudVm.uiState.value.postRideSummary?.overdueMaintenanceAlert,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun addCustomComponentWithInitialKmAndElapsedDaysExcludesHistoricalHealthKitRidesBeforeCreationAndCountsNewOnesAfter() = runTest {
        val clock = FakeClock(1_765_550_000_000L)
        val storage = BridgedSmartGarageStoragePort()
        val idGen = UuidV7Generator(clock, Random(606))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = storage.scheduleStoreAdapter,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(BikeGarageIntent.AddBike(name = "Factor Ostro Gravel"))
            advanceUntilIdle()
            val bikeId = vm.uiState.value.bikes.single().bike.id

            // Historical rides BEFORE component creation: 40 km NATIVE_GPS (20 days ago) + 60 km APPLE_HEALTHKIT (10 days ago)
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 20 * dayMs,
                    endedAtMs = clock.currentMs - 20 * dayMs + 3_600_000L,
                    distanceMeters = 40_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 10 * dayMs,
                    endedAtMs = clock.currentMs - 10 * dayMs + 3_600_000L,
                    distanceMeters = 60_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 1L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )

            // DEF-008: Rider adds custom Chain with alreadyUsedKm = 100, alreadyElapsedDays = 30, intervalKm = 200, intervalDays = 120
            vm.onIntent(
                BikeGarageIntent.AddCustomMaintenanceComponent(
                    bikeId = bikeId,
                    preset = MaintenanceComponentPreset.CHAIN,
                    intervalKm = 200,
                    intervalDays = 120,
                    alreadyUsedKm = 100.0,
                    alreadyElapsedDays = 30,
                ),
            )
            advanceUntilIdle()

            // Initial wear MUST be strictly 100 km (50% remaining), NOT 160 km (historical 60 km HK ride 10d ago must NOT double-count!)
            val initialChain = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(100_000.0, initialChain.distanceSinceServiceMeters, 1e-6)
            assertEquals(50, initialChain.remainingPercent)
            // Apple 5.1.3: main.sqlite stores strictly backupEligible (40 km) - alreadyUsed (100 km) = -60 km (0 HealthKit!)
            assertEquals(-60_000.0, initialChain.schedule.lastServicedOdometerMeters, 1e-6)

            // New 25 km APPLE_HEALTHKIT ride AFTER component creation MUST count -> 125 km (38% remaining)
            clock.advanceBy(3_600_000L)
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 1_800_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 25_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 2L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val afterNewHk = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(125_000.0, afterNewHk.distanceSinceServiceMeters, 1e-6)
            assertEquals(38, afterNewHk.remainingPercent)

            // Servicing at T2 > meta.createdAtMs resets wear to 0 km, and a subsequent 30 km HK ride after T2 counts cleanly as 30 km!
            clock.advanceBy(3_600_000L)
            vm.onIntent(BikeGarageIntent.RecordComponentServiced(afterNewHk.schedule.id))
            advanceUntilIdle()
            assertEquals(0.0, vm.uiState.value.bikes.single().maintenanceStatuses.single().distanceSinceServiceMeters, 1e-6)

            clock.advanceBy(3_600_000L)
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 1_800_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 30_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 3L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
                ),
            )
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()
            assertEquals(30_000.0, vm.uiState.value.bikes.single().maintenanceStatuses.single().distanceSinceServiceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun legacyV21ScheduleWithPreServiceHealthKitMileageNeverFreezesWearOnV22Upgrade() = runTest {
        val clock = FakeClock(1_765_500_000_000L)
        val storage = BridgedSmartGarageStoragePort()
        val idGen = UuidV7Generator(clock, Random(505))
        val bikeId = idGen.next()

        val v21ServiceTimeMs = clock.currentMs - 10 * dayMs
        // Pre-service in v2.1: 100 km NATIVE_GPS + 100 km APPLE_HEALTHKIT
        storage.saveBike(
            Bike(
                id = bikeId,
                name = "BMC Kaius",
                isPrimary = true,
                cumulativeDistanceMeters = 100_000.0, // main.sqlite backup-eligible odometer = 100 km
                createdAtMs = v21ServiceTimeMs - 30 * dayMs,
            ),
        )
        storage.saveRide(
            Ride(
                id = idGen.next(),
                riderId = riderId,
                bikeId = bikeId,
                startedAtMs = v21ServiceTimeMs - 5 * dayMs,
                endedAtMs = v21ServiceTimeMs - 5 * dayMs + 3_600_000L,
                distanceMeters = 100_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(HexId(hexBase)),
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            ),
        )
        storage.saveRide(
            Ride(
                id = idGen.next(),
                riderId = riderId,
                bikeId = bikeId,
                startedAtMs = v21ServiceTimeMs - 3 * dayMs,
                endedAtMs = v21ServiceTimeMs - 3 * dayMs + 3_600_000L,
                distanceMeters = 100_000.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(HexId(hexBase + 1L)),
                provenance = RideProvenance(sourceProvider = SourceProvider.APPLE_HEALTHKIT),
            ),
        )

        // Legacy v2.1 schedule: no MaintenanceScheduleMeta row; lastServicedOdometerMeters recorded old displayedDistanceMeters = 200 km!
        val legacyChain = MaintenanceSchedule(
            id = idGen.next(),
            bikeId = bikeId,
            componentName = "Цепь",
            intervalMeters = 120_000.0,
            lastServicedAtMs = v21ServiceTimeMs,
            lastServicedOdometerMeters = 200_000.0,
        )
        storage.saveMaintenanceSchedule(legacyChain)

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = storage.scheduleStoreAdapter,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()

            // 1. Right after upgrade (0 rides since v2.1 service): 0 km wear -> 100% remaining
            val initialStatus = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(0.0, initialStatus.distanceSinceServiceMeters, 1e-6)
            assertEquals(100, initialStatus.remainingPercent)
            // Apple 5.1.3: main.sqlite rows were NOT mutated with HealthKit numbers
            assertEquals(100_000.0, storage.getBikeById(bikeId)!!.cumulativeDistanceMeters, 1e-6)

            // 2. Rider completes +100 km NATIVE_GPS ride after v2.1 service -> wear MUST be 100 km (17% remaining), NEVER frozen at 0 km!
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 7_200_000L,
                    endedAtMs = clock.currentMs - 3_600_000L,
                    distanceMeters = 100_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 2L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            val after100km = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(100_000.0, after100km.distanceSinceServiceMeters, 1e-6)
            assertEquals(17, after100km.remainingPercent)

            // 3. Rider completes +25 km NATIVE_GPS ride -> 125 / 120 km -> 0% remaining; stamping proactive alert token (createdAtMs = 0) preserves compensation!
            storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    bikeId = bikeId,
                    startedAtMs = clock.currentMs - 1_800_000L,
                    endedAtMs = clock.currentMs,
                    distanceMeters = 25_000.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(HexId(hexBase + 3L)),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            vm.onIntent(BikeGarageIntent.RecalculateMileage)
            vm.onIntent(BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = false))
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.proactiveMaintenanceAlert)

            vm.onIntent(BikeGarageIntent.Load)
            advanceUntilIdle()
            val afterStamp = vm.uiState.value.bikes.single().maintenanceStatuses.single()
            assertEquals(125_000.0, afterStamp.distanceSinceServiceMeters, 1e-6)
            assertEquals(0, afterStamp.remainingPercent)

            // 4. Servicing in v2.2 transitions schedule baseline to pure backup-eligible odometer (225 km) -> 100% remaining, and Undo within 5s restores legacy state!
            clock.advanceBy(60_000L)
            vm.onIntent(BikeGarageIntent.RecordComponentServiced(legacyChain.id))
            advanceUntilIdle()
            assertEquals(225_000.0, storage.schedules[legacyChain.id]!!.lastServicedOdometerMeters, 1e-6)
            assertEquals(100, vm.uiState.value.bikes.single().maintenanceStatuses.single().remainingPercent)

            vm.onIntent(BikeGarageIntent.UndoLastMaintenanceService)
            advanceUntilIdle()
            assertEquals(200_000.0, storage.schedules[legacyChain.id]!!.lastServicedOdometerMeters, 1e-6)
            assertEquals(0, vm.uiState.value.bikes.single().maintenanceStatuses.single().remainingPercent)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun bikeGarageIntentsRedactUserTitleAndNotesInToString() {
        val id = UuidV7.generate(1_765_600_000_000L)
        val addCustom = BikeGarageIntent.AddCustomMaintenanceComponent(
            bikeId = id,
            preset = MaintenanceComponentPreset.CUSTOM,
            title = "Secret PowerMeter Pedals",
            notes = "Private torque calibration note 42Nm",
        )
        val recordServiced = BikeGarageIntent.RecordComponentServiced(
            scheduleId = id,
            notes = "Serviced at secret home garage address",
        )
        val updateNote = BikeGarageIntent.UpdateMaintenanceHistoryNote(
            entryId = id,
            notes = "Updated secret workshop receipt #9876",
        )

        assertFalse(addCustom.toString().contains("Secret PowerMeter"))
        assertFalse(addCustom.toString().contains("42Nm"))
        assertFalse(recordServiced.toString().contains("secret home garage"))
        assertFalse(updateNote.toString().contains("receipt #9876"))
    }

    @Test
    fun presentationCorePacksSmartGarageV4R8KeepRulesInMetaInf() {
        val stream = assertNotNull(
            javaClass.classLoader.getResourceAsStream("META-INF/proguard/traverse-presentation-core.pro"),
        )
        val rules = stream.bufferedReader().use { it.readText() }
        assertTrue(rules.contains("-keep interface com.traverse.storage.SmartGarageStorage"))
        assertTrue(rules.contains("-keep class com.traverse.storage.MaintenanceScheduleMetaRecord"))
        assertTrue(rules.contains("-keep class com.traverse.storage.MaintenanceHistoryRecord"))
        assertTrue(rules.contains("recordMaintenanceServiceAndHistory"))
        assertTrue(rules.contains("undoMaintenanceService"))
    }
}
