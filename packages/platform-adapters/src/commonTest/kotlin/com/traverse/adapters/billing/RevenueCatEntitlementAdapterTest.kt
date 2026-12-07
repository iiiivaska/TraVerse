package com.traverse.adapters.billing

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.ports.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RevenueCatEntitlementAdapterTest {
    private val redactor = TraVerseRedactor()

    @Test
    fun mapsActiveAnnualTrialLifetimeAndPendingSnapshots() = runTest {
        val trialSnap = RevenueCatCustomerSnapshot(
            appUserId = "anon_user_001",
            isFromCache = false,
            activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
            isInTrialPeriod = true,
            trialEndsAtEpochMs = 2_000_000L,
            foundingLifetimeOfferEnabled = true,
        )
        val adapter = RevenueCatEntitlementAdapter(
            client = FakeRevenueCatClient(snapshot = trialSnap),
            redactor = redactor,
        )
        val mappedTrial = adapter.fetchRemoteSnapshot()
        assertNotNull(mappedTrial)
        assertEquals(PlanType.PRO_TRIAL_ANNUAL, mappedTrial.planType)
        assertTrue(mappedTrial.isOnlineVerification)
        assertEquals(2_000_000L, mappedTrial.trialEndsAtEpochMs)
        assertTrue(mappedTrial.foundingLifetimeOfferEnabled)

        val lifetimeAdapter = RevenueCatEntitlementAdapter(
            client = FakeRevenueCatClient(
                snapshot = RevenueCatCustomerSnapshot(
                    appUserId = "anon_user_001",
                    isFromCache = false,
                    purchasedNonConsumableIds = setOf(ProductSku.FOUNDING_LIFETIME.productId),
                    foundingLifetimeOfferEnabled = false,
                ),
            ),
            redactor = redactor,
        )
        val mappedLifetime = lifetimeAdapter.fetchRemoteSnapshot()
        assertNotNull(mappedLifetime)
        assertEquals(PlanType.FOUNDING_LIFETIME, mappedLifetime.planType)
        assertFalse(mappedLifetime.foundingLifetimeOfferEnabled)

        val pendingAdapter = RevenueCatEntitlementAdapter(
            client = FakeRevenueCatClient(
                snapshot = RevenueCatCustomerSnapshot(
                    appUserId = "anon_user_001",
                    isFromCache = false,
                    activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                    isPendingPurchase = true,
                ),
            ),
            redactor = redactor,
        )
        val mappedPending = pendingAdapter.fetchRemoteSnapshot()
        assertNotNull(mappedPending)
        assertTrue(mappedPending.isPending)
        assertEquals(PlanType.NONE, mappedPending.planType)
    }

    @Test
    fun cachedSnapshotNeverClaimsOnlineVerificationAndDefaultsOfferClosed() = runTest {
        val cached = RevenueCatCustomerSnapshot(
            appUserId = "anon_user_002",
            isFromCache = true,
            activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
            paidThroughEpochMs = 5_000_000L,
            foundingLifetimeOfferEnabled = true,
        )
        val adapter = RevenueCatEntitlementAdapter(
            client = FakeRevenueCatClient(snapshot = cached),
            redactor = redactor,
        )
        val mapped = adapter.fetchRemoteSnapshot()
        assertNotNull(mapped)
        assertFalse(mapped.isOnlineVerification)
        assertFalse(mapped.foundingLifetimeOfferEnabled)
    }

    @Test
    fun networkFailureReturnsNullRedactsKeyAndKeeps14DayOfflineGraceFailOpen() = runTest {
        val logs = ArrayList<String>()
        val fakeKey = "appl_" + "SecretBillingKey9988776655"
        val adapter = RevenueCatEntitlementAdapter(
            client = FakeRevenueCatClient(
                failure = IllegalStateException("Network error with key=$fakeKey for rider@example.invalid"),
            ),
            redactor = redactor,
            onDiagnostic = { logs.add(it) },
        )

        val snapshot = adapter.fetchRemoteSnapshot()
        assertNull(snapshot)
        assertTrue(logs.isNotEmpty())
        assertTrue(logs.none { it.contains("SecretBillingKey") })
        assertTrue(logs.none { it.contains("rider@example.invalid") })

        val day1 = 1_730_000_000_000L
        val day10 = day1 + 10L * EntitlementEngine.DAY_MS
        val engine = EntitlementEngine(Clock { day10 })
        val persisted = PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = day1 + 5L * EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = day1,
            activeAccountId = "anon_user_001",
        )
        val eval = engine.reconcile(persisted = persisted, remote = snapshot, isRideActive = true)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, eval.accessState)
        assertTrue(eval.accessState.hasProAccess)
        assertEquals(day1, eval.updatedState.lastVerifiedOnlineEpochMs)
    }

    @Test
    fun timeoutReturnsNullWithoutCrashingAndCancellationPropagates() = runTest {
        val slowAdapter = RevenueCatEntitlementAdapter(
            client = object : RevenueCatClient {
                override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
                    delay(10_000L)
                    return null
                }
            },
            redactor = redactor,
            timeoutMs = 50L,
        )
        assertNull(slowAdapter.fetchRemoteSnapshot())

        val cancellingAdapter = RevenueCatEntitlementAdapter(
            client = object : RevenueCatClient {
                override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
                    throw CancellationException("caller cancelled")
                }
            },
            redactor = redactor,
        )
        assertFailsWith<CancellationException> {
            cancellingAdapter.fetchRemoteSnapshot()
        }
    }

    @Test
    fun configMasksApiKeyInToStringAndRejectsEmailAppUserId() {
        val fakeKey = "rc_" + "AbCdEfGhIjKlMnOpQrStUvWx"
        val cfg = RevenueCatConfig(apiKey = fakeKey, appUserId = "anon_uuid_7788")
        assertFalse(cfg.toString().contains("AbCdEfGh"))
        assertTrue(cfg.toString().contains(TraVerseRedactor.REDACTED_SECRET))

        assertFailsWith<IllegalArgumentException> {
            RevenueCatConfig(apiKey = fakeKey, appUserId = "rider@example.invalid")
        }
    }

    private class FakeRevenueCatClient(
        private val snapshot: RevenueCatCustomerSnapshot? = null,
        private val failure: Throwable? = null,
    ) : RevenueCatClient {
        override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? {
            failure?.let { throw it }
            return snapshot
        }
    }
}
