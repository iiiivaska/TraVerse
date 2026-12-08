package com.traverse.app.di

import com.revenuecat.purchases.PeriodType
import com.revenuecat.purchases.VerificationResult
import com.traverse.adapters.billing.RevenueCatCustomerSnapshot
import com.traverse.adapters.billing.RevenueCatEntitlementAdapter
import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.HomePackSwitchResult
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.entitlements.QuestAccessDecision
import com.traverse.domain.entitlements.QuestDenialReason
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.presentation.paywall.BillingActionResult
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RevenueCatBillingAndGraceE2ETest {

    private class MutableClock(var epochMs: Long) : Clock {
        override fun nowEpochMs(): Long = epochMs
        fun advanceDays(days: Long) {
            epochMs += days * EntitlementEngine.DAY_MS
        }
    }

    private class FakeAndroidRevenueCatBackend : AndroidRevenueCatBackend {
        override var isConfigured: Boolean = false
        var configureCalls: Int = 0
        var lastConfiguredApiKey: String? = null
        var lastConfiguredAppUserId: String? = null
        var customerSnapshotProvider: suspend () -> RevenueCatCustomerSnapshot? = { null }
        var storefrontProvider: suspend () -> BillingStorefrontCatalog = { BillingStorefrontCatalog.offlineDefault() }
        var purchaseHandler: suspend (ProductSku) -> AndroidRevenueCatPurchaseOutcome = {
            AndroidRevenueCatPurchaseOutcome.Cancelled
        }
        var restoreHandler: suspend () -> AndroidRevenueCatPurchaseOutcome = {
            AndroidRevenueCatPurchaseOutcome.Cancelled
        }
        var logOutSnapshot: RevenueCatCustomerSnapshot? = null

        override fun configure(apiKey: String, appUserId: String) {
            configureCalls++
            lastConfiguredApiKey = apiKey
            lastConfiguredAppUserId = appUserId
            isConfigured = true
        }

        override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot? = customerSnapshotProvider()

        override suspend fun fetchStorefrontCatalog(): BillingStorefrontCatalog = storefrontProvider()

        override suspend fun purchase(sku: ProductSku): AndroidRevenueCatPurchaseOutcome = purchaseHandler(sku)

        override suspend fun restorePurchases(): AndroidRevenueCatPurchaseOutcome = restoreHandler()

        override suspend fun logOut(): RevenueCatCustomerSnapshot? = logOutSnapshot
    }

    private class SpyTrialAlarmGateway : TrialReminderAlarmGateway {
        val scheduled = mutableListOf<ScheduledTrialReminder>()
        var cancelCalls: Int = 0
        var activeReminder: ScheduledTrialReminder? = null

        override fun schedule(reminder: ScheduledTrialReminder) {
            scheduled.add(reminder)
            activeReminder = reminder
        }

        override fun cancel() {
            cancelCalls++
            activeReminder = null
        }
    }

    // Bug Hypothesis #3: empty / placeholder RevenueCat API key MUST guard cleanly before Purchases.configure.
    @Test
    fun emptyOrPlaceholderApiKeyNeverConfiguresSdkAndFailsOpenToFree() = runTest {
        val clock = MutableClock(1_770_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(11))
        val invalidKeys = listOf(null, "", "   ", "YOUR_REVENUECAT_KEY", "REPLACE_ME_NOW", "placeholder_key", "<goog_key>", "short")

        for (badKey in invalidKeys) {
            val backend = FakeAndroidRevenueCatBackend()
            val client = AndroidRevenueCatClient(
                apiKey = badKey,
                identityStore = InMemoryBillingIdentityStore(idGen),
                backend = backend,
                redactor = TraVerseRedactor(),
            )
            assertFalse(client.isConfigured, "Key '$badKey' must not configure SDK")
            assertEquals(0, backend.configureCalls, "SDK configure must never be invoked for '$badKey'")
            assertNull(client.fetchCustomerSnapshot(), "Unconfigured SDK must return null snapshot (fail-open)")
            val catalog = client.fetchStorefrontCatalog()
            assertFalse(catalog.effectiveFoundingLifetimeOfferEnabled)
            val purchaseOutcome = client.purchase(ProductSku.PRO_ANNUAL)
            assertTrue(purchaseOutcome is BillingActionResult.Failure)
            val restoreOutcome = client.restorePurchases()
            assertTrue(restoreOutcome is BillingActionResult.Failure)
        }
    }

    // ADR-004 §4.2 & Gate 9: anonymous UUIDv7 appUserId, redacted keys & zero PII/coordinates in logs/toString.
    @Test
    fun enforcesAnonymousAppUserIdAndRedactsSecretsAndPiiFromErrors() = runTest {
        val clock = MutableClock(1_770_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(22))
        val backend = FakeAndroidRevenueCatBackend()
        val diagnostics = mutableListOf<String>()
        val fakeKey = "goog_" + "TestSecretBillingKey123456"
        backend.purchaseHandler = {
            throw IllegalStateException("Billing error key=$fakeKey email=rider@example.invalid coords=55.753930,37.620795")
        }

        val client = AndroidRevenueCatClient(
            apiKey = fakeKey,
            identityStore = InMemoryBillingIdentityStore(idGen, initialUserId = "rider@example.invalid"),
            backend = backend,
            redactor = TraVerseRedactor(),
            onDiagnostic = { diagnostics.add(it) },
        )

        assertTrue(client.isConfigured)
        assertEquals(1, backend.configureCalls)
        assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(backend.lastConfiguredAppUserId))
        assertFalse(backend.lastConfiguredAppUserId!!.contains("@"))
        assertFalse(backend.lastConfiguredAppUserId!!.contains("healthkit", ignoreCase = true))
        assertFalse(client.toString().contains("TestSecretBillingKey"))
        assertTrue(client.toString().contains(TraVerseRedactor.REDACTED_SECRET))

        val outcome = client.purchase(ProductSku.PRO_ANNUAL)
        assertTrue(outcome is BillingActionResult.Failure)
        assertFalse(outcome.message.contains("TestSecretBillingKey"))
        assertFalse(outcome.message.contains("rider@example.invalid"))
        assertFalse(outcome.message.contains("55.753930"))
        assertTrue(diagnostics.isNotEmpty())
        assertTrue(diagnostics.none { it.contains("TestSecretBillingKey") || it.contains("rider@example.invalid") || it.contains("55.753930") })
    }

    // Bug Hypothesis #4 + Localized offerings: Founding Lifetime is strictly default-closed offline,
    // localized prices project cleanly, and existing PRO_LIFETIME owners keep permanent access without timer.
    @Test
    fun foundingLifetimeIsDefaultClosedOfflineWhileExistingOwnersKeepPermanentAccess() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-rc-lifetime-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = MutableClock(1_770_000_000_000L)
            val idGen = UuidV7Generator(clock, Random(33))
            val backend = FakeAndroidRevenueCatBackend()
            val fakeKey = "goog_" + "LiveLifetimeTestKey998877"
            val client = AndroidRevenueCatClient(
                apiKey = fakeKey,
                identityStore = InMemoryBillingIdentityStore(idGen),
                backend = backend,
            )

            // 1. Online with metadata enabled -> localized prices + Founding Lifetime visible
            backend.storefrontProvider = {
                BillingStorefrontCatalog(
                    products = mapOf(
                        ProductSku.PRO_ANNUAL to BillingLocalizedProduct(ProductSku.PRO_ANNUAL, "2 490 ₽", "RUB", 2_490_000_000L, 14),
                        ProductSku.PRO_MONTHLY to BillingLocalizedProduct(ProductSku.PRO_MONTHLY, "449 ₽", "RUB", 449_000_000L, 0),
                        ProductSku.FOUNDING_LIFETIME to BillingLocalizedProduct(ProductSku.FOUNDING_LIFETIME, "6 990 ₽", "RUB", 6_990_000_000L, 0),
                    ),
                    isFromOnlineOfferings = true,
                    foundingLifetimeOfferEnabled = true,
                )
            }
            val onlineCatalog = client.fetchStorefrontCatalog()
            assertTrue(onlineCatalog.effectiveFoundingLifetimeOfferEnabled)

            // 2. Offline catalog -> strictly default-closed even if flag was mis-set with isFromOnlineOfferings = false
            val staleOfflineCatalog = BillingStorefrontCatalog(
                products = emptyMap(),
                isFromOnlineOfferings = false,
                foundingLifetimeOfferEnabled = true,
            )
            assertFalse(staleOfflineCatalog.effectiveFoundingLifetimeOfferEnabled)

            val graph = createGraph(tempRoot, clock, idGen, dispatcher, client, SpyTrialAlarmGateway())
            try {
                // Offline refresh -> Founding Lifetime hidden (default-closed)
                backend.customerSnapshotProvider = { null }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertFalse(graph.paywallViewModel.uiState.value.showFoundingLifetimeOffer)
                assertFalse(ProductSku.FOUNDING_LIFETIME in graph.paywallViewModel.uiState.value.availableSkus)

                val projectedOnline = TraVerseUiProjector.projectPaywall(
                    graph.paywallViewModel.uiState.value,
                    onlineCatalog,
                )
                assertEquals("2 490 ₽ / год", projectedOnline.annualPriceLabel)
                assertEquals("449 ₽ / мес", projectedOnline.monthlyPriceLabel)
                assertEquals("14 ДНЕЙ БЕСПЛАТНО · 2 490 ₽/ГОД", projectedOnline.primaryCtaLabel)

                // Online Offerings enables Founding Lifetime -> purchase -> verify permanent offline access after 400 days
                backend.customerSnapshotProvider = {
                    RevenueCatCustomerSnapshot(
                        appUserId = client.anonymousAppUserId,
                        isFromCache = false,
                        foundingLifetimeOfferEnabled = true,
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertTrue(graph.paywallViewModel.uiState.value.showFoundingLifetimeOffer)

                backend.purchaseHandler = { sku ->
                    assertEquals(ProductSku.FOUNDING_LIFETIME, sku)
                    AndroidRevenueCatPurchaseOutcome.Purchased(
                        RevenueCatCustomerSnapshot(
                            appUserId = client.anonymousAppUserId,
                            isFromCache = false,
                            purchasedNonConsumableIds = setOf(ProductSku.FOUNDING_LIFETIME.productId),
                            foundingLifetimeOfferEnabled = false,
                        ),
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.SelectSku(ProductSku.FOUNDING_LIFETIME))
                graph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku)
                advanceUntilIdle()
                assertEquals(AccessState.PRO_LIFETIME, graph.paywallViewModel.uiState.value.accessState)

                // 400 days completely offline with remote offer closed -> existing owner stays PRO_LIFETIME forever
                clock.advanceDays(400)
                backend.customerSnapshotProvider = { null }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_LIFETIME, graph.paywallViewModel.uiState.value.accessState)
                assertTrue(graph.paywallViewModel.uiState.value.accessState.hasProAccess)
                assertNull(graph.paywallViewModel.uiState.value.graceUntilEpochMs)
                assertFalse(graph.paywallViewModel.uiState.value.showOfflineRecheckBanner)
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // Full ADR-004 §3 E2E lifecycle:
    // PRO_TRIAL -> Day-11 reminder -> PRO_ACTIVE (cancel reminder) -> Offline Day 1–14 (anti-loop cached reads!)
    // -> Day 15 mid-Ride protection -> Ride ends -> FREE (Zero Data Lock-In: packs & 3 Privacy Zones preserved)
    // -> Clock Rollback (no grace resurrection, no quest quota refund, no home-pack cooldown reset)
    // -> PENDING never grants Pro -> Restore Purchases -> Refund -> Account Switch/Logout.
    @Test
    fun enforcesFullAdr004LifecycleAntiLoopClockRollbackMidRideAndZeroDataLockIn() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-rc-e2e-lifecycle-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val t0 = 1_770_000_000_000L
            val clock = MutableClock(t0)
            val idGen = UuidV7Generator(clock, Random(44))
            val backend = FakeAndroidRevenueCatBackend()
            val alarmGateway = SpyTrialAlarmGateway()
            val fakeKey = "goog_" + "FullLifecycleKey12345678"
            val client = AndroidRevenueCatClient(
                apiKey = fakeKey,
                identityStore = InMemoryBillingIdentityStore(idGen),
                backend = backend,
            )
            val graph = createGraph(tempRoot, clock, idGen, dispatcher, client, alarmGateway)
            try {
                // 1. Start 14-day Trial -> Day-11 reminder scheduled (trial_end - 3 days), zero PII/coords
                val trialEnd = t0 + 14L * EntitlementEngine.DAY_MS
                backend.purchaseHandler = {
                    AndroidRevenueCatPurchaseOutcome.Purchased(
                        RevenueCatCustomerSnapshot(
                            appUserId = client.anonymousAppUserId,
                            isFromCache = false,
                            activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                            paidThroughEpochMs = trialEnd,
                            isInTrialPeriod = true,
                            trialEndsAtEpochMs = trialEnd,
                        ),
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.SelectSku(ProductSku.PRO_ANNUAL))
                graph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku)
                advanceUntilIdle()

                assertEquals(AccessState.PRO_TRIAL, graph.paywallViewModel.uiState.value.accessState)
                val scheduledReminder = assertNotNull(alarmGateway.activeReminder)
                assertEquals(trialEnd - 3L * EntitlementEngine.DAY_MS, scheduledReminder.triggerAtEpochMs)
                assertFalse(scheduledReminder.body.contains("@"))
                assertFalse(scheduledReminder.body.contains("55.75"))
                assertFalse(scheduledReminder.title.contains("healthkit", ignoreCase = true))

                // During Pro, Rider downloads 2 Region Packs and creates 3 Privacy Zones
                val packHome = RegionPack(
                    packId = "pack-mow",
                    name = "Moscow",
                    packVersion = "1.0",
                    graphEpochId = "epoch-1",
                    hexDenominatorVersion = 1,
                    valhallaTileIds = listOf("0/003/196"),
                    totalRideableHexCount = 1_000L,
                    sizeBytes = 50_000_000L,
                    isDownloaded = true,
                    isHomePack = true,
                )
                val packAlps = RegionPack(
                    packId = "pack-alps",
                    name = "Alps",
                    packVersion = "1.0",
                    graphEpochId = "epoch-1",
                    hexDenominatorVersion = 1,
                    valhallaTileIds = listOf("0/003/197"),
                    totalRideableHexCount = 2_000L,
                    sizeBytes = 80_000_000L,
                    isDownloaded = true,
                    isHomePack = false,
                )
                graph.storage.saveRegionPack(packHome)
                graph.storage.saveRegionPack(packAlps)
                repeat(3) { idx ->
                    graph.privacyZoneViewModel.onIntent(
                        PrivacyZoneIntent.CreateZone(
                            name = "Zone $idx",
                            kind = if (idx == 0) PrivacyZoneKind.HOME else PrivacyZoneKind.CUSTOM,
                            centerLatDeg = 55.75 + idx * 0.01,
                            centerLonDeg = 37.62 + idx * 0.01,
                            radiusMeters = 500.0,
                        ),
                    )
                    advanceUntilIdle()
                }
                assertEquals(3, graph.storage.getAllPrivacyZones().size)

                // 1b. Going offline on Day 2 of trial preserves Day-11 reminder (PRO_OFFLINE_GRACE)
                clock.advanceDays(2)
                backend.customerSnapshotProvider = { null }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_OFFLINE_GRACE, graph.paywallViewModel.uiState.value.accessState)
                assertEquals(trialEnd - 3L * EntitlementEngine.DAY_MS, alarmGateway.activeReminder?.triggerAtEpochMs)

                // 2. Day 15: Trial converts to PRO_ACTIVE -> Day-11 reminder MUST be cancelled
                clock.advanceDays(13)
                val verifiedOnlineDay15 = clock.epochMs
                val paidThroughDay20 = verifiedOnlineDay15 + 5L * EntitlementEngine.DAY_MS
                backend.customerSnapshotProvider = {
                    RevenueCatCustomerSnapshot(
                        appUserId = client.anonymousAppUserId,
                        isFromCache = false,
                        activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                        paidThroughEpochMs = paidThroughDay20,
                        isInTrialPeriod = false,
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_ACTIVE, graph.paywallViewModel.uiState.value.accessState)
                assertNull(alarmGateway.activeReminder, "Converting trial to paid Pro must cancel Day-11 reminder")
                assertTrue(alarmGateway.cancelCalls >= 1)

                // 3. Bug Hypothesis #1 (Anti-Loop): Offline Day +4 and Day +10 with RevenueCat stale cache (isFromCache = true)
                // MUST keep Pro via 14-day grace (past RC's 3-day cache cutoff) and NEVER advance lastVerifiedOnlineEpochMs!
                clock.advanceDays(4) // Day 19 (4 days offline, past RC's 3-day cache limit)
                backend.customerSnapshotProvider = {
                    RevenueCatCustomerSnapshot(
                        appUserId = client.anonymousAppUserId,
                        isFromCache = true,
                        activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                        paidThroughEpochMs = paidThroughDay20,
                        foundingLifetimeOfferEnabled = true, // must be forced false because isFromCache = true!
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_OFFLINE_GRACE, graph.paywallViewModel.uiState.value.accessState)
                assertFalse(graph.paywallViewModel.uiState.value.showFoundingLifetimeOffer)
                assertEquals(verifiedOnlineDay15, graph.storage.getEntitlementState().lastVerifiedOnlineEpochMs)

                clock.advanceDays(6) // Day 25 (10 days offline, past paidThroughDay20, within 14d grace!)
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_OFFLINE_GRACE, graph.paywallViewModel.uiState.value.accessState)
                assertEquals(verifiedOnlineDay15, graph.storage.getEntitlementState().lastVerifiedOnlineEpochMs)

                // 4. Day +15 offline (grace expired) during active Ride -> mid-Ride protection holds Pro!
                clock.advanceDays(5) // Day 30 (15 days offline > 14d grace)
                backend.customerSnapshotProvider = { null }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = true))
                advanceUntilIdle()
                assertEquals(AccessState.PRO_OFFLINE_GRACE, graph.paywallViewModel.uiState.value.accessState)
                assertTrue(graph.paywallViewModel.uiState.value.activeRideDowngradeDeferred)
                assertFalse(graph.paywallViewModel.uiState.value.showOfflineRecheckBanner)

                // Ride finishes -> calm downgrade to FREE with Zero Data Lock-In
                graph.paywallViewModel.onIntent(PaywallIntent.SetActiveRideStatus(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.FREE, graph.paywallViewModel.uiState.value.accessState)
                assertTrue(graph.paywallViewModel.uiState.value.showOfflineRecheckBanner)
                assertTrue(graph.entitlementEngine.canViewDownloadedRegionPack(packHome))
                assertTrue(graph.entitlementEngine.canViewDownloadedRegionPack(packAlps))
                val existingZones = graph.storage.getAllPrivacyZones()
                assertEquals(3, existingZones.size)
                assertTrue(existingZones.all { graph.entitlementEngine.canEditOrDeletePrivacyZone(it) })
                assertFalse(graph.entitlementEngine.canCreatePrivacyZone(AccessState.FREE, existingZones.size))

                // 5. Bug Hypothesis #2 (Clock Rollback): use all 3 Free quests + switch Home pack, then roll clock back 10 days!
                var quota = QuotaState(homeRegionPackId = "pack-mow", maxSeenWallClockMs = clock.epochMs)
                // Onboarding first quest is free and excluded from monthly counter
                assertEquals(
                    QuestAccessDecision.Allowed(consumesMonthlyQuota = false),
                    graph.entitlementEngine.canGenerateQuest(AccessState.FREE, quota, "pack-mow", isOnboardingFirstQuest = true),
                )
                quota = graph.entitlementEngine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = true, succeeded = true)
                // Failed quest generation never decrements quota
                quota = graph.entitlementEngine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = false)
                assertEquals(3, graph.entitlementEngine.remainingFreeSmartQuests(quota))
                // 3 successful smart quests exhaust monthly quota
                repeat(3) {
                    quota = graph.entitlementEngine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = true)
                }
                assertEquals(0, graph.entitlementEngine.remainingFreeSmartQuests(quota))
                // Switch Home pack starts 30-day cooldown
                val firstSwitch = graph.entitlementEngine.switchHomeRegionPack(AccessState.FREE, quota, "pack-alps")
                assertTrue(firstSwitch is HomePackSwitchResult.Switched)
                quota = firstSwitch.updatedQuota
                graph.storage.saveQuotaState(quota)

                // Roll system wall clock backward by 12 days (back inside old grace window!)
                clock.epochMs -= 12L * EntitlementEngine.DAY_MS
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                // Expired grace MUST NOT be resurrected by clock rollback!
                assertEquals(AccessState.FREE, graph.paywallViewModel.uiState.value.accessState)
                // Monthly quest quota MUST NOT be refunded by clock rollback!
                assertEquals(
                    QuestAccessDecision.Denied(QuestDenialReason.MONTHLY_QUEST_QUOTA_EXCEEDED),
                    graph.entitlementEngine.canGenerateQuest(AccessState.FREE, quota, "pack-alps"),
                )
                // Home pack 30-day cooldown MUST NOT be bypassed by clock rollback!
                val secondSwitch = graph.entitlementEngine.switchHomeRegionPack(AccessState.FREE, quota, "pack-mow")
                assertTrue(secondSwitch is HomePackSwitchResult.CooldownActive)

                // 6. PENDING purchase NEVER grants Pro
                clock.advanceDays(15)
                backend.purchaseHandler = { AndroidRevenueCatPurchaseOutcome.Pending }
                graph.paywallViewModel.onIntent(PaywallIntent.SelectSku(ProductSku.PRO_ANNUAL))
                graph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku)
                advanceUntilIdle()
                assertEquals(AccessState.PENDING_UI, graph.paywallViewModel.uiState.value.accessState)
                assertFalse(graph.paywallViewModel.uiState.value.accessState.hasProAccess)
                assertTrue(graph.paywallViewModel.uiState.value.isPurchasePending)

                // 7. Restore Purchases restores active Pro cleanly
                val restoredPaidThrough = clock.epochMs + 365L * EntitlementEngine.DAY_MS
                backend.restoreHandler = {
                    AndroidRevenueCatPurchaseOutcome.Purchased(
                        RevenueCatCustomerSnapshot(
                            appUserId = client.anonymousAppUserId,
                            isFromCache = false,
                            activeProductIds = setOf(ProductSku.PRO_ANNUAL.productId),
                            paidThroughEpochMs = restoredPaidThrough,
                        ),
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.RestorePurchases)
                advanceUntilIdle()
                assertEquals(AccessState.PRO_ACTIVE, graph.paywallViewModel.uiState.value.accessState)
                assertEquals(clock.epochMs, graph.storage.getEntitlementState().lastVerifiedOnlineEpochMs)

                // 8. Refund revokes Pro on next online verification
                backend.customerSnapshotProvider = {
                    RevenueCatCustomerSnapshot(
                        appUserId = client.anonymousAppUserId,
                        isFromCache = false,
                        isRevokedOrRefunded = true,
                    )
                }
                graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
                advanceUntilIdle()
                assertEquals(AccessState.FREE, graph.paywallViewModel.uiState.value.accessState)

                // 9. Account logout rotates anonymous userId cleanly
                val previousAnonId = client.anonymousAppUserId
                client.logOut()
                assertNotEquals(previousAnonId, client.anonymousAppUserId)
                assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(client.anonymousAppUserId))
            } finally {
                graph.close()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // P1 #1 Regression: RevenueCat Offline Entitlements (VERIFIED_ON_DEVICE / FAILED) MUST NOT advance lastVerifiedOnlineEpochMs.
    @Test
    fun verifiedOnDeviceAndFailedVerificationTreatCustomerInfoAsOfflineAntiLoop() = runTest {
        val day0 = 1_770_000_000_000L
        val day5 = day0 + 5L * EntitlementEngine.DAY_MS
        val engine = EntitlementEngine(Clock { day5 })
        val persisted = com.traverse.domain.entitlements.PersistedEntitlementState(
            planType = PlanType.PRO_ANNUAL,
            paidThroughEpochMs = day0 + 3L * EntitlementEngine.DAY_MS,
            lastVerifiedOnlineEpochMs = day0,
            maxSeenWallClockMs = day0,
            activeAccountId = "anon-offline-entitlement-01",
        )

        for (offlineVerification in listOf(VerificationResult.VERIFIED_ON_DEVICE, VerificationResult.FAILED)) {
            val raw = LiveAndroidRevenueCatBackend.RawCustomerInfoInput(
                originalAppUserId = "anon-offline-entitlement-01",
                verification = offlineVerification,
                activeSubscriptions = setOf(ProductSku.PRO_ANNUAL.productId),
                nonSubscriptionProductIds = emptySet(),
                allEntitlements = listOf(
                    LiveAndroidRevenueCatBackend.MappedEntitlementRecord(
                        productIdentifier = ProductSku.PRO_ANNUAL.productId,
                        isActive = true,
                        periodType = PeriodType.NORMAL,
                        expirationEpochMs = day0 + 30L * EntitlementEngine.DAY_MS,
                    ),
                ),
            )
            val snapshot = LiveAndroidRevenueCatBackend.mapRawCustomerInfo(
                raw = raw,
                isFromCache = false,
                foundingLifetimeOfferEnabled = true,
            )
            assertTrue(snapshot.isFromCache, "Verification $offlineVerification must force isFromCache=true")
            assertEquals(false, snapshot.foundingLifetimeOfferEnabled, "Verification $offlineVerification must close Founding Lifetime")

            val adapter = RevenueCatEntitlementAdapter(
                client = object : com.traverse.adapters.billing.RevenueCatClient {
                    override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot = snapshot
                },
                redactor = TraVerseRedactor(),
            )
            val remote = assertNotNull(adapter.fetchRemoteSnapshot())
            assertFalse(remote.isOnlineVerification)
            assertFalse(remote.foundingLifetimeOfferEnabled)

            val eval = engine.reconcile(persisted = persisted, remote = remote, isRideActive = false)
            assertEquals(AccessState.PRO_OFFLINE_GRACE, eval.accessState)
            assertEquals(day0, eval.updatedState.lastVerifiedOnlineEpochMs, "Anti-loop: VERIFIED_ON_DEVICE/FAILED must NEVER shift lastVerifiedOnlineEpochMs")
        }
    }

    // P1 #2 Regression: cached awaitOfferings() without live online confirmation MUST keep Founding Lifetime default-closed.
    @Test
    fun offlineOfferingsNeverEnableFoundingLifetimeEvenWhenCachedMetadataIsTrue() {
        val products = mapOf(
            ProductSku.PRO_ANNUAL to BillingLocalizedProduct(ProductSku.PRO_ANNUAL, "2 490 ₽", "RUB", 2_490_000_000L, 14),
            ProductSku.FOUNDING_LIFETIME to BillingLocalizedProduct(ProductSku.FOUNDING_LIFETIME, "6 990 ₽", "RUB", 6_990_000_000L, 0),
        )
        val offlineCatalog = LiveAndroidRevenueCatBackend.resolveStorefrontCatalog(
            products = products,
            isConfirmedOnline = false,
            rawFoundingLifetimeEnabled = true,
        )
        assertFalse(offlineCatalog.isFromOnlineOfferings)
        assertFalse(offlineCatalog.effectiveFoundingLifetimeOfferEnabled)
        assertEquals("2 490 ₽", offlineCatalog.formattedPrice(ProductSku.PRO_ANNUAL, "$29.99"))

        val onlineCatalog = LiveAndroidRevenueCatBackend.resolveStorefrontCatalog(
            products = products,
            isConfirmedOnline = true,
            rawFoundingLifetimeEnabled = true,
        )
        assertTrue(onlineCatalog.isFromOnlineOfferings)
        assertTrue(onlineCatalog.effectiveFoundingLifetimeOfferEnabled)
    }

    // P1 #3 Regression: refunded Founding Lifetime MUST revoke PRO_LIFETIME even if historical nonSubscriptionTransactions still contains the SKU.
    @Test
    fun refundedFoundingLifetimeRevokesProLifetimeDespiteHistoricalNonSubscriptionTransaction() = runTest {
        val day0 = 1_770_000_000_000L
        val engine = EntitlementEngine(Clock { day0 + EntitlementEngine.DAY_MS })
        val persistedLifetime = com.traverse.domain.entitlements.PersistedEntitlementState(
            planType = PlanType.FOUNDING_LIFETIME,
            lastVerifiedOnlineEpochMs = day0,
            maxSeenWallClockMs = day0,
            activeAccountId = "anon-lifetime-refund-01",
        )

        val refundedRaw = LiveAndroidRevenueCatBackend.RawCustomerInfoInput(
            originalAppUserId = "anon-lifetime-refund-01",
            verification = VerificationResult.VERIFIED,
            activeSubscriptions = emptySet(),
            nonSubscriptionProductIds = setOf(ProductSku.FOUNDING_LIFETIME.productId),
            allEntitlements = listOf(
                LiveAndroidRevenueCatBackend.MappedEntitlementRecord(
                    productIdentifier = ProductSku.FOUNDING_LIFETIME.productId,
                    isActive = false,
                    periodType = PeriodType.NORMAL,
                    expirationEpochMs = null,
                ),
            ),
        )
        val refundedSnap = LiveAndroidRevenueCatBackend.mapRawCustomerInfo(
            raw = refundedRaw,
            isFromCache = false,
            foundingLifetimeOfferEnabled = false,
        )
        assertTrue(refundedSnap.purchasedNonConsumableIds.isEmpty())
        assertTrue(refundedSnap.isRevokedOrRefunded)

        val adapter = RevenueCatEntitlementAdapter(
            client = object : com.traverse.adapters.billing.RevenueCatClient {
                override suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot = refundedSnap
            },
            redactor = TraVerseRedactor(),
        )
        val mapped = assertNotNull(adapter.fetchRemoteSnapshot())
        assertEquals(PlanType.NONE, mapped.planType)
        assertTrue(mapped.isRevokedOrRefunded)

        val eval = engine.reconcile(persisted = persistedLifetime, remote = mapped, isRideActive = false)
        assertEquals(AccessState.FREE, eval.accessState)
        assertEquals(PlanType.NONE, eval.updatedState.planType)
    }

    // P1 #4 Regression: API 33+ POST_NOTIFICATIONS runtime permission gate in TrialReminderReceiver.
    @Test
    fun trialReminderReceiverGatesApi33PostNotificationsPermissionWithoutCrashing() {
        assertFalse(TrialReminderReceiver.canPostTrialNotification(sdkInt = 33, hasPostNotificationsPermission = false, areNotificationsEnabled = true))
        assertTrue(TrialReminderReceiver.canPostTrialNotification(sdkInt = 33, hasPostNotificationsPermission = true, areNotificationsEnabled = true))
        assertFalse(TrialReminderReceiver.canPostTrialNotification(sdkInt = 33, hasPostNotificationsPermission = true, areNotificationsEnabled = false))
        assertTrue(TrialReminderReceiver.canPostTrialNotification(sdkInt = 32, hasPostNotificationsPermission = false, areNotificationsEnabled = true))
    }

    private class InMemoryBackingStore(
        initial: Map<String, String> = emptyMap(),
    ) : BillingIdentityBackingStore {
        val values = initial.toMutableMap()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private class JvmAesKeyProvider : BillingIdentityKeyProvider {
        private var key: SecretKey = generateAes256Key()
        var recreateCalls: Int = 0

        override fun getOrCreateKey(): SecretKey = key

        override fun recreateKey(): SecretKey {
            recreateCalls++
            key = generateAes256Key()
            return key
        }

        private fun generateAes256Key(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    @Test
    fun aesGcmCipherUsesUnique12ByteIvPerWriteAndDetectsTampering() {
        val keyProvider = JvmAesKeyProvider()
        val cipher = AesGcmBillingIdentityCipher(keyProvider)
        val plaintext = "01945f2c-1234-7abc-8def-0123456789ab"

        val enc1 = cipher.encrypt(plaintext)
        val enc2 = cipher.encrypt(plaintext)

        assertTrue(enc1.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        assertTrue(enc2.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        assertNotEquals(enc1, enc2, "Each AES-GCM write must produce a fresh ciphertext")
        assertFalse(enc1.contains(plaintext))

        val raw1 = Base64.getDecoder().decode(enc1.removePrefix(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        val raw2 = Base64.getDecoder().decode(enc2.removePrefix(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        val iv1 = raw1.copyOfRange(0, AesGcmBillingIdentityCipher.GCM_IV_BYTES)
        val iv2 = raw2.copyOfRange(0, AesGcmBillingIdentityCipher.GCM_IV_BYTES)
        assertFalse(iv1.contentEquals(iv2), "Each AES-GCM write must generate a unique 12-byte IV")

        assertEquals(plaintext, cipher.decrypt(enc1))
        assertEquals(plaintext, cipher.decrypt(enc2))

        val tamperedBytes = raw1.copyOf()
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes[tamperedBytes.lastIndex].toInt() xor 0xFF).toByte()
        val tampered = AesGcmBillingIdentityCipher.FORMAT_PREFIX + Base64.getEncoder().encodeToString(tamperedBytes)
        assertFailsWith<AEADBadTagException> {
            cipher.decrypt(tampered)
        }
    }

    @Test
    fun keystoreBillingIdentityStoreEncryptsMigratesAndRecoversSafely() {
        val clock = MutableClock(1_770_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(55))
        val keyProvider = JvmAesKeyProvider()
        val cipher = AesGcmBillingIdentityCipher(keyProvider)

        // 1. Fresh creation persists encrypted v1 blob (never plaintext) and reloads identically
        val backing = InMemoryBackingStore()
        val store = KeystoreBillingIdentityStore(backing, idGen, cipher)
        val created = store.getOrCreateAnonymousUserId()
        assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(created))
        val rawStored = assertNotNull(backing.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID))
        assertTrue(rawStored.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        assertFalse(rawStored.contains(created))
        assertEquals(created, store.getOrCreateAnonymousUserId())

        // 2. Reset rotates anonymous ID and re-encrypts with a new blob
        val rotated = store.resetAnonymousUserId()
        assertNotEquals(created, rotated)
        val rawRotated = assertNotNull(backing.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID))
        assertTrue(rawRotated.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        assertNotEquals(rawStored, rawRotated)
        assertEquals(rotated, store.getOrCreateAnonymousUserId())

        // 3. Corrupted GCM ciphertext, bad Base64, and truncated payload recover cleanly without throwing
        val rawBytes = Base64.getDecoder().decode(rawRotated.removePrefix(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        rawBytes[rawBytes.lastIndex] = (rawBytes[rawBytes.lastIndex].toInt() xor 0x5A).toByte()
        val corruptBlobs = listOf(
            AesGcmBillingIdentityCipher.FORMAT_PREFIX + Base64.getEncoder().encodeToString(rawBytes),
            AesGcmBillingIdentityCipher.FORMAT_PREFIX + "!!!not-valid-base64!!!",
            AesGcmBillingIdentityCipher.FORMAT_PREFIX + Base64.getEncoder().encodeToString(ByteArray(8)),
        )
        for (corrupt in corruptBlobs) {
            backing.putString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID, corrupt)
            val recovered = store.getOrCreateAnonymousUserId()
            assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(recovered))
            val persisted = assertNotNull(backing.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID))
            assertTrue(persisted.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
            assertNotEquals(corrupt, persisted)
            assertEquals(recovered, store.getOrCreateAnonymousUserId())
        }

        // 4. Externally lost/replaced KeyStore key triggers AEADBadTagException internally and recovers cleanly
        val beforeKeyLoss = store.getOrCreateAnonymousUserId()
        keyProvider.recreateKey()
        val afterKeyLoss = store.getOrCreateAnonymousUserId()
        assertNotEquals(beforeKeyLoss, afterKeyLoss)
        assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(afterKeyLoss))
        assertEquals(afterKeyLoss, store.getOrCreateAnonymousUserId())

        // 5. Legacy plaintext anonymous_app_user_id migrates transparently to encrypted v1 storage
        val legacyId = "01945f2c-aaaa-7bbb-8ccc-0123456789ab"
        val legacyBacking = InMemoryBackingStore(mapOf(KeystoreBillingIdentityStore.KEY_ANON_USER_ID to legacyId))
        val legacyStore = KeystoreBillingIdentityStore(legacyBacking, idGen, cipher)
        assertEquals(legacyId, legacyStore.getOrCreateAnonymousUserId())
        val migratedRaw = assertNotNull(legacyBacking.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID))
        assertTrue(migratedRaw.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
        assertFalse(migratedRaw.contains(legacyId))
        assertEquals(legacyId, legacyStore.getOrCreateAnonymousUserId())

        // 6. Legacy invalid PII value is rejected and replaced with an encrypted anonymous UUIDv7
        val invalidBacking = InMemoryBackingStore(mapOf(KeystoreBillingIdentityStore.KEY_ANON_USER_ID to "rider@example.invalid"))
        val invalidStore = KeystoreBillingIdentityStore(invalidBacking, idGen, cipher)
        val sanitized = invalidStore.getOrCreateAnonymousUserId()
        assertNotEquals("rider@example.invalid", sanitized)
        assertTrue(RevenueCatApiKeyPolicy.isValidAnonymousAppUserId(sanitized))
        val sanitizedRaw = assertNotNull(invalidBacking.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID))
        assertTrue(sanitizedRaw.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))
    }

    @Test
    fun keystoreBillingIdentityStoreHandlesTransientAndPermanentCipherFailuresWithoutPlaintextLeak() {
        val clock = MutableClock(1_770_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(66))
        val realCipher = AesGcmBillingIdentityCipher(JvmAesKeyProvider())

        // Transient encrypt failure recovers via key rotation
        var failOnce = true
        val flakyCipher = object : BillingIdentityCipher {
            var rotateCount = 0
            override fun encrypt(plaintext: String): String {
                if (failOnce) {
                    failOnce = false
                    throw IllegalStateException("Simulated KeyPermanentlyInvalidatedException")
                }
                return realCipher.encrypt(plaintext)
            }
            override fun decrypt(encoded: String): String = realCipher.decrypt(encoded)
            override fun rotateKey() {
                rotateCount++
                realCipher.rotateKey()
            }
        }
        val retryBacking = InMemoryBackingStore()
        val retryStore = KeystoreBillingIdentityStore(retryBacking, idGen, flakyCipher)
        val retryId = retryStore.getOrCreateAnonymousUserId()
        assertEquals(1, flakyCipher.rotateCount)
        assertEquals(retryId, retryStore.getOrCreateAnonymousUserId())
        assertTrue(retryBacking.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID)!!.startsWith(AesGcmBillingIdentityCipher.FORMAT_PREFIX))

        // Permanent KeyStore failure never falls back to plaintext SharedPreferences and keeps stable session ID
        val brokenCipher = object : BillingIdentityCipher {
            override fun encrypt(plaintext: String): String = throw IllegalStateException("KeyStore unavailable")
            override fun decrypt(encoded: String): String = throw IllegalStateException("KeyStore unavailable")
            override fun rotateKey() = throw IllegalStateException("KeyStore unavailable")
        }
        val brokenBacking = InMemoryBackingStore(mapOf(KeystoreBillingIdentityStore.KEY_ANON_USER_ID to "01945f2c-1111-7222-8333-0123456789ab"))
        val brokenStore = KeystoreBillingIdentityStore(brokenBacking, idGen, brokenCipher)
        val sessionId = brokenStore.getOrCreateAnonymousUserId()
        assertEquals("01945f2c-1111-7222-8333-0123456789ab", sessionId)
        assertNull(brokenBacking.getString(KeystoreBillingIdentityStore.KEY_ANON_USER_ID), "Must never leave plaintext in SharedPreferences when KeyStore fails")
        assertEquals(sessionId, brokenStore.getOrCreateAnonymousUserId())
    }

    private fun createGraph(
        tempRoot: File,
        clock: Clock,
        idGen: UuidV7Generator,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        client: AndroidRevenueCatClient,
        alarmGateway: SpyTrialAlarmGateway,
    ): TraVerseAppGraph {
        val paths = TraVerseStoragePaths(
            mainDbFile = File(File(tempRoot, "storage"), "main.sqlite"),
            healthKitDbFile = File(File(tempRoot, "healthkit"), "hk.sqlite"),
            cacheDbFile = File(File(tempRoot, "cache"), "unlocked_hexes.sqlite"),
            walDirectory = File(tempRoot, "wal"),
        )
        paths.mainDbFile.parentFile?.mkdirs()
        paths.healthKitDbFile.parentFile?.mkdirs()
        paths.cacheDbFile.parentFile?.mkdirs()
        paths.walDirectory.mkdirs()

        val bundle = JvmStorageFactory.create(
            mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
            hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
            cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
        )
        val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
        return TraVerseAppGraph.create(
            riderId = idGen.next(),
            storageHandle = handle,
            nativeBridges = TraVerseNativeBridges(NoopRecordingBridge(), NoopRoutingBridge(), NoopFogPrepBridge()),
            revenueCatClient = client,
            billingActions = client,
            trialReminderScheduler = AndroidTrialReminderScheduler(alarmGateway, clock, TraVerseRedactor()),
            clock = clock,
            idGenerator = idGen,
            random = Random(7),
            parentScope = CoroutineScope(dispatcher),
            ownsScope = false,
        )
    }

    private class NoopRecordingBridge : NativeRecordingBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun openWal(path: String): Long = 1L
        override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus = TvRecStatus.OK
        override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery =
            NativeWalRecovery(status = TvRecStatus.OK, fixes = emptyList(), formatVersion = 1, segmentCount = 0)
        override fun closeWal(walHandle: Long): TvRecStatus = TvRecStatus.OK
        override fun clipCircles(
            points: List<NativeGpsFix>,
            circles: List<NativeClipCircle>,
            minTrimMeters: Double,
            maxTrimMeters: Double,
            seed: Long,
        ): NativeClipResult = NativeClipResult(status = TvRecStatus.OK, points = emptyList(), segmentCount = 0, appliedTrimMeters = 0.0)
        override fun latLngToCell(lat: Double, lon: Double, resolution: Int): Long = 0x8a1f1d488007fffL
        override fun cellToParent(cell: Long, resolution: Int): Long = 0x871f1d488ffffffL
        override fun cellToLatLng(cell: Long): GeoCoordinate = GeoCoordinate(55.75, 37.62)
        override fun gridDiskK1(cell: Long): LongArray = longArrayOf(cell)
        override fun decompressZstd(src: ByteArray, maxOutputBytes: Int): ByteArray = src
    }

    private class NoopRoutingBridge : NativeRoutingBridge {
        override fun abiVersion(): Int = 1
        override fun openActor(tilesTarPath: String): Long = 1L
        override fun workerStackSize(actorHandle: Long): Long = 16L * 1024L * 1024L
        override fun route(
            actorHandle: Long,
            waypoints: List<GeoCoordinate>,
            searchCutoffMeters: Double,
            stepsFactor: Double,
        ): NativeRouteResponse = NativeRouteResponse(
            status = TvRouteStatus.OK,
            distanceMeters = 1_000.0,
            durationSeconds = 200.0,
            maxSnapDistanceMeters = 3.0,
            tilesTraversed = 1,
            polyline6 = "synthetic_poly6",
        )
        override fun closeActor(actorHandle: Long) = Unit
    }

    private class NoopFogPrepBridge : NativeFogPrepBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun create(): Long = 1L
        override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus = TvFogStatus.OK
        override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus = TvFogStatus.OK
        override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus = TvFogStatus.OK
        override fun acquireLatest(handle: Long): NativeFogGeometry = NativeFogGeometry(status = TvFogStatus.ERR_NO_BUFFER_READY)
        override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry =
            NativeFogGeometry(status = TvFogStatus.ERR_NO_BUFFER_READY)
        override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry =
            NativeFogGeometry(status = TvFogStatus.OK, generationId = viewport.generationId)
        override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit
        override fun destroy(handle: Long) = Unit
    }
}
