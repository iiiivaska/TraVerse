package com.traverse.presentation.privacy

import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PrivacyZoneViewModelTest {
    @Test
    fun createsUpdatesAndDeletesZonesPreservingJitterAndEnforcingMinRadius() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val redactor = FakeRedactorPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(15)),
                redactor = redactor,
                scope = scope,
                random = Random(15),
            )

            vm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 47.3769,
                    centerLonDeg = 8.5417,
                    radiusMeters = 300.0,
                ),
            )
            advanceUntilIdle()
            assertEquals(0, storage.privacyZones.size)
            assertNotNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.errorMessage!!.contains("47.3769"))

            vm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 47.3769,
                    centerLonDeg = 8.5417,
                    radiusMeters = 500.0,
                ),
            )
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.zones.size)
            assertFalse(vm.uiState.value.canCreateMore)
            val created = vm.uiState.value.zones.single()
            assertEquals(PrivacyZoneEffect.ZoneSaved(created.id), vm.effects.first())

            val paywallEffect = async { vm.effects.first() }
            vm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Work",
                    kind = PrivacyZoneKind.CUSTOM,
                    centerLatDeg = 47.4000,
                    centerLonDeg = 8.5600,
                    radiusMeters = 300.0,
                ),
            )
            advanceUntilIdle()
            assertEquals(PrivacyZoneEffect.PaywallRequired, paywallEffect.await())
            assertEquals(1, storage.privacyZones.size)

            vm.onIntent(
                PrivacyZoneIntent.UpdateZone(
                    zoneId = created.id,
                    name = "Home Base",
                    radiusMeters = 1_000.0,
                    active = true,
                ),
            )
            advanceUntilIdle()
            val updated = vm.uiState.value.zones.single()
            assertEquals("Home Base", updated.name)
            assertEquals(1_000.0, updated.radiusMeters, 1e-6)
            assertEquals(created.jitterLatDeg, updated.jitterLatDeg, 1e-12)
            assertEquals(created.jitterLonDeg, updated.jitterLonDeg, 1e-12)

            vm.onIntent(PrivacyZoneIntent.DeleteZone(created.id))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.zones.isEmpty())
            assertTrue(vm.uiState.value.canCreateMore)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun storageFailureRedactsCoordinatesFromUiStateErrorMessageAndDiagnosticLog() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val logged = mutableListOf<String>()
        val storage = FakeStoragePort().apply {
            onSavePrivacyZone = {
                throw IllegalStateException("Disk full writing zone at 55.755826, 37.617300")
            }
        }
        val redactor = FakeRedactorPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(2)),
                redactor = redactor,
                scope = scope,
                random = Random(2),
                diagnosticSink = { logged += it },
            )

            vm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 55.755826,
                    centerLonDeg = 37.617300,
                    radiusMeters = 500.0,
                ),
            )
            advanceUntilIdle()

            val err = vm.uiState.value.errorMessage
            assertNotNull(err)
            assertFalse(err.contains("55.755826"))
            assertFalse(err.contains("37.617300"))
            assertTrue(err.contains("[REDACTED_COORD]"))
            assertEquals(1, logged.size)
            assertFalse(logged.single().contains("55.755826"))
            assertFalse(logged.single().contains("37.617300"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidDoubleTapSavePrivacyZoneOnlyPersistsOnce() = runTest {
        val saveGate = CompletableDeferred<Unit>()
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = clock.currentMs + 30L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = clock.currentMs,
                maxSeenWallClockMs = clock.currentMs,
                activeAccountId = "pro-1",
            )
            onSavePrivacyZone = { saveGate.await() }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(5)),
                redactor = FakeRedactorPort(),
                scope = scope,
                random = Random(5),
            )

            vm.onIntent(
                PrivacyZoneIntent.CreateZone("Home", PrivacyZoneKind.HOME, 47.3769, 8.5417, 500.0),
            )
            vm.onIntent(
                PrivacyZoneIntent.CreateZone("Home", PrivacyZoneKind.HOME, 47.3769, 8.5417, 500.0),
            )
            saveGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, storage.savePrivacyZoneCalls)
            assertEquals(1, storage.privacyZones.size)
            assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionPropagatesWithoutSettingErrorMessage() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            onGetAllPrivacyZones = { throw CancellationException("cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(8)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(PrivacyZoneIntent.Load)
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.isLoading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun updateZoneRejectsShrinkingRadiusBelowPersistedJitterSafeMargin() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(90)),
                redactor = FakeRedactorPort(),
                scope = scope,
                random = Random(90),
            )

            vm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home Wide",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 47.3769,
                    centerLonDeg = 8.5417,
                    radiusMeters = 1_500.0,
                ),
            )
            advanceUntilIdle()
            val created = vm.uiState.value.zones.single()

            vm.onIntent(
                PrivacyZoneIntent.UpdateZone(
                    zoneId = created.id,
                    name = "Home Narrow",
                    radiusMeters = 500.0,
                    active = true,
                ),
            )
            advanceUntilIdle()

            assertNotNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.errorMessage!!.contains("47.3769"))
            assertEquals(1_500.0, storage.privacyZones[created.id]?.radiusMeters ?: 0.0, 1e-6)

            vm.onIntent(
                PrivacyZoneIntent.UpdateZone(
                    zoneId = created.id,
                    name = "Home Safe",
                    radiusMeters = 1_200.0,
                    active = true,
                ),
            )
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertEquals(1_200.0, storage.privacyZones[created.id]?.radiusMeters ?: 0.0, 1e-6)
            assertEquals(created.jitterLatDeg, storage.privacyZones[created.id]?.jitterLatDeg ?: 0.0, 1e-12)
        } finally {
            scope.cancel()
        }
    }
}
