package com.traverse.presentation.paywall

import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeEntitlementProvider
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PaywallViewModelTest {
    private class FakeBillingActionPort : BillingActionPort {
        var purchaseHandler: suspend (ProductSku) -> BillingActionResult = { BillingActionResult.Cancelled }
        var restoreHandler: suspend () -> BillingActionResult = { BillingActionResult.Cancelled }

        override suspend fun purchase(sku: ProductSku): BillingActionResult = purchaseHandler(sku)

        override suspend fun restorePurchases(): BillingActionResult = restoreHandler()
    }

    @Test
    fun reflectsFreeOfflineGraceExpiredAndMidRideProtectionStates() = runTest {
        val t0 = 1_700_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val provider = FakeEntitlementProvider()
        val billing = FakeBillingActionPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = provider,
                billingActions = billing,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(PaywallIntent.Load(isRideActive = false))
            advanceUntilIdle()
            assertEquals(AccessState.FREE, vm.uiState.value.accessState)
            assertTrue(vm.uiState.value.zeroDataLockInGuaranteed)
            assertFalse(vm.uiState.value.showFoundingLifetimeOffer)
            assertEquals(listOf(ProductSku.PRO_ANNUAL, ProductSku.PRO_MONTHLY), vm.uiState.value.availableSkus)

            storage.saveEntitlementState(
                PersistedEntitlementState(
                    planType = PlanType.PRO_ANNUAL,
                    paidThroughEpochMs = t0 + 5L * EntitlementEngine.DAY_MS,
                    lastVerifiedOnlineEpochMs = t0,
                    maxSeenWallClockMs = t0,
                    activeAccountId = "acct-1",
                ),
            )
            clock.advanceBy(10L * EntitlementEngine.DAY_MS)
            vm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
            advanceUntilIdle()
            assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)
            assertFalse(vm.uiState.value.isOfflineGraceExpired)
            assertEquals(t0, storage.entitlementState.lastVerifiedOnlineEpochMs)

            clock.advanceBy(5L * EntitlementEngine.DAY_MS)
            vm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = true))
            advanceUntilIdle()
            assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)
            assertTrue(vm.uiState.value.activeRideDowngradeDeferred)
            assertFalse(vm.uiState.value.isOfflineGraceExpired)

            vm.onIntent(PaywallIntent.SetActiveRideStatus(isRideActive = false))
            advanceUntilIdle()
            assertEquals(AccessState.FREE, vm.uiState.value.accessState)
            assertFalse(vm.uiState.value.activeRideDowngradeDeferred)
            assertTrue(vm.uiState.value.isOfflineGraceExpired)
            assertTrue(vm.uiState.value.showOfflineRecheckBanner)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun purchaseTrialPendingAndRestorePurchasesUpdateStateAndEmitEffects() = runTest {
        val t0 = 1_700_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val provider = FakeEntitlementProvider()
        val billing = FakeBillingActionPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = provider,
                billingActions = billing,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            billing.purchaseHandler = { BillingActionResult.Pending }
            val pendingEffect = async { vm.effects.first() }
            vm.onIntent(PaywallIntent.PurchaseSelectedSku)
            advanceUntilIdle()
            assertEquals(AccessState.PENDING_UI, vm.uiState.value.accessState)
            assertFalse(vm.uiState.value.accessState.hasProAccess)
            assertEquals(PaywallEffect.PurchasePending, pendingEffect.await())

            billing.restoreHandler = {
                BillingActionResult.Success(
                    RemoteEntitlementSnapshot(
                        accountId = "acct-restore",
                        isOnlineVerification = true,
                        planType = PlanType.FOUNDING_LIFETIME,
                    ),
                )
            }
            val restoreEffect = async { vm.effects.first() }
            vm.onIntent(PaywallIntent.RestorePurchases)
            advanceUntilIdle()
            assertEquals(AccessState.PRO_LIFETIME, vm.uiState.value.accessState)
            assertEquals(
                PaywallEffect.RestoreCompleted(AccessState.PRO_LIFETIME, restoredPro = true),
                restoreEffect.await(),
            )

            val dismissed = async { vm.effects.first() }
            vm.onIntent(PaywallIntent.ContinueFree)
            advanceUntilIdle()
            assertEquals(PaywallEffect.Dismissed, dismissed.await())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionPropagatesWithoutSettingErrorMessage() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            onGetEntitlementState = { throw CancellationException("cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = FakeEntitlementProvider(),
                billingActions = FakeBillingActionPort(),
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(PaywallIntent.Load())
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.isLoading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inFlightRefreshDoesNotOverwriteConcurrentSuccessfulPurchase() = runTest {
        val t0 = 1_700_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort()
        val refreshGate = CompletableDeferred<RemoteEntitlementSnapshot?>()
        val provider = FakeEntitlementProvider().apply {
            handler = { refreshGate.await() }
        }
        val billing = FakeBillingActionPort().apply {
            purchaseHandler = {
                BillingActionResult.Success(
                    RemoteEntitlementSnapshot(
                        accountId = "acct-pro",
                        isOnlineVerification = true,
                        planType = PlanType.PRO_ANNUAL,
                        paidThroughEpochMs = t0 + 365L * EntitlementEngine.DAY_MS,
                    ),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = provider,
                billingActions = billing,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.onIntent(PaywallIntent.PurchaseSelectedSku)
            advanceUntilIdle()
            assertEquals(AccessState.PRO_ACTIVE, vm.uiState.value.accessState)

            refreshGate.complete(null)
            advanceUntilIdle()

            assertEquals(AccessState.PRO_ACTIVE, vm.uiState.value.accessState)
            assertEquals(PlanType.PRO_ANNUAL, storage.entitlementState.planType)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restorePurchasesUsesLiveRideStatusWhenRideStartsDuringBilling() = runTest {
        val t0 = 1_700_000_000_000L
        val clock = FakeClock(t0)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = t0 + 10L * EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = t0,
                maxSeenWallClockMs = t0,
                activeAccountId = "acct-1",
            )
        }
        val restoreGate = CompletableDeferred<BillingActionResult>()
        val billing = FakeBillingActionPort().apply {
            restoreHandler = { restoreGate.await() }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = FakeEntitlementProvider(),
                billingActions = billing,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(PaywallIntent.Load(isRideActive = false))
            advanceUntilIdle()

            vm.onIntent(PaywallIntent.RestorePurchases)
            testScheduler.runCurrent()

            vm.onIntent(PaywallIntent.SetActiveRideStatus(isRideActive = true))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isRideActive)

            restoreGate.complete(
                BillingActionResult.Success(
                    RemoteEntitlementSnapshot(
                        accountId = "acct-1",
                        isOnlineVerification = true,
                        planType = PlanType.NONE,
                        isRevokedOrRefunded = true,
                    ),
                ),
            )
            advanceUntilIdle()

            assertTrue(vm.uiState.value.isRideActive)
            assertTrue(vm.uiState.value.activeRideDowngradeDeferred)
            assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)
            assertTrue(storage.entitlementState.deferredDowngradePending)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pendingUpgradePurchaseDoesNotRevokeExistingActiveProEntitlement() = runTest {
        val t0 = 1_700_000_000_000L
        val clock = FakeClock(t0)
        val paidThrough = t0 + 30L * EntitlementEngine.DAY_MS
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = paidThrough,
                lastVerifiedOnlineEpochMs = t0,
                maxSeenWallClockMs = t0,
                activeAccountId = "acct-pro",
            )
        }
        val billing = FakeBillingActionPort().apply {
            purchaseHandler = { BillingActionResult.Pending }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PaywallViewModel(
                storagePort = storage,
                entitlementProvider = FakeEntitlementProvider(),
                billingActions = billing,
                entitlementEngine = EntitlementEngine(clock),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(PaywallIntent.Load(isRideActive = true))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.accessState.hasProAccess)

            val pendingEffect = async { vm.effects.first() }
            vm.onIntent(PaywallIntent.PurchaseSelectedSku)
            advanceUntilIdle()

            assertEquals(PaywallEffect.PurchasePending, pendingEffect.await())
            assertTrue(vm.uiState.value.isPurchasePending)
            assertTrue(vm.uiState.value.accessState.hasProAccess)
            assertEquals(PlanType.PRO_MONTHLY, storage.entitlementState.planType)
            assertEquals(paidThrough, storage.entitlementState.paidThroughEpochMs)
            assertFalse(storage.entitlementState.isPendingPurchase)
        } finally {
            scope.cancel()
        }
    }
}
