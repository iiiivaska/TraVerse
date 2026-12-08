import Foundation
import RevenueCat
import XCTest
import TraVerseAppCore
@testable import TraVerseAppUI

private final class LockedStringBuffer: @unchecked Sendable {
    private let lock = NSLock()
    private var items: [String] = []

    func append(_ value: String) {
        lock.withLock { items.append(value) }
    }

    func snapshot() -> [String] {
        lock.withLock { items }
    }
}

private final class MutableEpochClock: @unchecked Sendable {
    private let lock = NSLock()
    private var epochMs: Int64

    init(_ initialMs: Int64) {
        self.epochMs = initialMs
    }

    @Sendable
    func now() -> Int64 {
        lock.withLock { epochMs }
    }

    func advanceDays(_ days: Int64) {
        lock.withLock { epochMs += days * IosEntitlementGraceEvaluator.dayMs }
    }

    func rollbackDays(_ days: Int64) {
        lock.withLock { epochMs -= days * IosEntitlementGraceEvaluator.dayMs }
    }
}

private final class FakeRevenueCatSdkClient: RevenueCatSwiftSdkClient, @unchecked Sendable {
    private let lock = NSLock()
    private var configuredFlag = false
    private(set) var configureCalls = 0
    private(set) var lastApiKey: String?
    private(set) var lastAppUserId: String?
    private(set) var lastUseStoreKit2: Bool?

    var snapshotProvider: @Sendable () -> BillingRemoteSnapshot? = { nil }
    var storefrontProvider: @Sendable () -> BillingStorefrontSnapshot = { .offlineDefault }
    var purchaseHandler: @Sendable (BillingSkuId) -> BillingPurchaseResult = { _ in .cancelled }
    var restoreHandler: @Sendable () -> BillingPurchaseResult = { .cancelled }
    var logOutSnapshot: BillingRemoteSnapshot?

    var isConfigured: Bool {
        lock.withLock { configuredFlag }
    }

    func configure(apiKey: String, appUserId: String, useStoreKit2: Bool) {
        lock.withLock {
            configureCalls += 1
            lastApiKey = apiKey
            lastAppUserId = appUserId
            lastUseStoreKit2 = useStoreKit2
            configuredFlag = true
        }
    }

    func fetchCustomerSnapshot() async -> BillingRemoteSnapshot? {
        snapshotProvider()
    }

    func fetchStorefront() async -> BillingStorefrontSnapshot {
        storefrontProvider()
    }

    func purchase(sku: BillingSkuId) async -> BillingPurchaseResult {
        purchaseHandler(sku)
    }

    func restorePurchases() async -> BillingPurchaseResult {
        restoreHandler()
    }

    func logOut() async -> BillingRemoteSnapshot? {
        logOutSnapshot
    }
}

private struct FakeStoreKit2Verifier: StoreKit2LocalEntitlementVerifying {
    let productIds: Set<String>
    func verifiedOfflineProductIds() async -> Set<String> { productIds }
}

private struct PrivacyScrubbingRedactor: RedactorPort {
    func redactMessage(_ raw: String) -> String {
        raw
            .replacingOccurrences(of: "rider@example.invalid", with: "[REDACTED_EMAIL]")
            .replacingOccurrences(of: "55.753930", with: "[REDACTED_COORD]")
            .replacingOccurrences(of: "37.620795", with: "[REDACTED_COORD]")
            .replacingOccurrences(of: "hk.sqlite", with: "[REDACTED_HEALTHKIT_PHI]")
    }
}

final class RevenueCatBillingAndGraceTests: XCTestCase {

    // Verify RevenueCat SPM SDK is linked and StoreKitVersion.storeKit2 is available at compile/runtime.
    func testRevenueCatSpmModuleLinksStoreKit2Version() {
        XCTAssertEqual(RevenueCat.StoreKitVersion.storeKit2.rawValue, 2)
    }

    // Bug Hypothesis #3: empty / placeholder TRAVERSE_REVENUECAT_IOS_KEY MUST never invoke Purchases.configure.
    func testEmptyOrPlaceholderApiKeyGuardsBeforeSdkConfigureAndFailsOpen() async {
        let invalidKeys: [String?] = [nil, "", "   ", "YOUR_IOS_KEY", "REPLACE_KEY", "placeholder_12345", "<appl_key>", "short"]
        for badKey in invalidKeys {
            let backing = InMemoryKeychainBackingStore()
            let sdk = FakeRevenueCatSdkClient()
            let adapter = LiveRevenueCatBillingAdapter(
                apiKey: badKey,
                sdkClient: sdk,
                quotaStore: IosKeychainQuotaStore(backing: backing),
                stateStore: KeychainBillingStateStore(backing: backing),
                storeKit2Verifier: FakeStoreKit2Verifier(productIds: [])
            )
            XCTAssertFalse(adapter.isConfigured)
            XCTAssertEqual(sdk.configureCalls, 0)
            let remote = await adapter.fetchRemoteSnapshot()
            XCTAssertNil(remote)
            let storefront = await adapter.fetchStorefront()
            XCTAssertFalse(storefront.effectiveFoundingLifetimeOfferEnabled)
            let purchaseResult = await adapter.purchase(sku: .proAnnual)
            if case .failed = purchaseResult {
                // Expected safe failure without crashing SDK.
            } else {
                XCTFail("Expected safe .failed for unconfigured SDK, got \(purchaseResult)")
            }
        }
    }

    // ADR-004 §4.2 & Gate 9: StoreKit 2 enabled, anonymous UUIDv7 appUserId, API key and PII scrubbed.
    func testConfiguresStoreKit2WithAnonymousUuidAndRedactsSecretsAndPii() async {
        let backing = InMemoryKeychainBackingStore()
        // Seed corrupted email into Keychain -> store MUST regenerate an anonymous UUIDv7.
        try? backing.write(
            Data("rider@example.invalid".utf8),
            service: IosKeychainQuotaStore.defaultService,
            account: IosKeychainQuotaStore.anonymousUserIdAccount
        )
        let sdk = FakeRevenueCatSdkClient()
        let fakeKey = "appl_" + "SecretIosBillingKey99887766"
        let diagnostics = LockedStringBuffer()

        sdk.purchaseHandler = { _ in
            .failed("Error key=\(fakeKey) email=rider@example.invalid pos=55.753930,37.620795 hk.sqlite")
        }

        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: fakeKey,
            sdkClient: sdk,
            quotaStore: IosKeychainQuotaStore(backing: backing),
            stateStore: KeychainBillingStateStore(backing: backing),
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: []),
            redactor: PrivacyScrubbingRedactor(),
            onDiagnostic: { msg in diagnostics.append(msg) }
        )

        XCTAssertTrue(adapter.isConfigured)
        XCTAssertEqual(sdk.configureCalls, 1)
        XCTAssertEqual(sdk.lastUseStoreKit2, true)
        XCTAssertTrue(IosRevenueCatApiKeyPolicy.isValidAnonymousAppUserId(sdk.lastAppUserId))
        XCTAssertTrue(TraVerseUuidV7Generator.isValid(adapter.anonymousAppUserId))
        XCTAssertFalse(adapter.description.contains("SecretIosBillingKey"))
        XCTAssertTrue(adapter.description.contains("[REDACTED_SECRET]"))

        let outcome = await adapter.purchase(sku: .proAnnual)
        guard case .failed(let message) = outcome else {
            return XCTFail("Expected redacted failure")
        }
        XCTAssertFalse(message.contains("SecretIosBillingKey"))
        XCTAssertFalse(message.contains("rider@example.invalid"))
        XCTAssertFalse(message.contains("55.753930"))
        XCTAssertFalse(message.contains("hk.sqlite"))
        let recorded = diagnostics.snapshot()
        XCTAssertFalse(recorded.isEmpty)
        XCTAssertTrue(recorded.allSatisfy { !$0.contains("SecretIosBillingKey") && !$0.contains("rider@example.invalid") })
    }

    // ADR-004 §2.3 & Bug Hypothesis #2: IosKeychainQuotaStore survives reinstall and blocks clock rollback!
    func testKeychainQuotaStoreSurvivesReinstallExcludesFirstQuestAndBlocksClockRollback() throws {
        let backing = InMemoryKeychainBackingStore()
        let clock = MutableEpochClock(1_770_000_000_000)

        do {
            let store = IosKeychainQuotaStore(backing: backing, clock: clock.now)
            // First Home pack assignment has no cooldown
            let homeOutcome = try store.switchHomeRegionPack(accessState: .free, newPackId: "pack-mow")
            guard case .switched(let homeState) = homeOutcome else { return XCTFail("Expected initial home pack set") }
            XCTAssertEqual(homeState.homeRegionPackId, "pack-mow")

            // Outside Home pack denied on Free
            XCTAssertEqual(
                store.canGenerateQuest(accessState: .free, targetRegionPackId: "pack-alps"),
                .deniedOutsideHomePack
            )

            // Onboarding First Quest permanently excluded from 3/month counter
            XCTAssertEqual(
                store.canGenerateQuest(accessState: .free, targetRegionPackId: "pack-mow", isOnboardingFirstQuest: true),
                .allowed(consumesMonthlyQuota: false)
            )
            _ = try store.recordQuestGenerationResult(isOnboardingFirstQuest: true, succeeded: true)
            XCTAssertEqual(store.remainingFreeSmartQuests(), 3)

            // Failed quest generation never decrements quota
            _ = try store.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: false)
            XCTAssertEqual(store.remainingFreeSmartQuests(), 3)

            // 3 successful smart quests consume monthly quota
            for _ in 0..<3 {
                XCTAssertEqual(
                    store.canGenerateQuest(accessState: .free, targetRegionPackId: "pack-mow"),
                    .allowed(consumesMonthlyQuota: true)
                )
                _ = try store.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: true)
            }
            XCTAssertEqual(store.remainingFreeSmartQuests(), 0)
            XCTAssertEqual(
                store.canGenerateQuest(accessState: .free, targetRegionPackId: "pack-mow"),
                .deniedMonthlyLimitExceeded
            )

            // Switch Home pack starts 30-day cooldown
            let switchOutcome = try store.switchHomeRegionPack(accessState: .free, newPackId: "pack-alps")
            guard case .switched = switchOutcome else { return XCTFail("Expected first switch to succeed") }
        }

        // Simulate app uninstall + reinstall (fresh IosKeychainQuotaStore over same Keychain backing)
        // PLUS backward system clock rollback by 20 days!
        clock.rollbackDays(20)
        let reinstalledStore = IosKeychainQuotaStore(backing: backing, clock: clock.now)
        XCTAssertEqual(reinstalledStore.remainingFreeSmartQuests(), 0)
        XCTAssertEqual(
            reinstalledStore.canGenerateQuest(accessState: .free, targetRegionPackId: "pack-alps"),
            .deniedMonthlyLimitExceeded
        )
        let rollbackSwitch = try reinstalledStore.switchHomeRegionPack(accessState: .free, newPackId: "pack-mow")
        guard case .cooldownActive(_, let remainingMs) = rollbackSwitch else {
            return XCTFail("Expected 30-day cooldown to survive reinstall and clock rollback")
        }
        XCTAssertEqual(remainingMs, IosKeychainQuotaStore.homePackSwitchCooldownMs)

        // Advance past 30-day rolling window -> quota and cooldown refresh cleanly
        clock.advanceDays(51) // -20 + 51 = +31 days from original timestamp
        XCTAssertEqual(reinstalledStore.remainingFreeSmartQuests(), 3)
        let afterWindowSwitch = try reinstalledStore.switchHomeRegionPack(accessState: .free, newPackId: "pack-mow")
        guard case .switched(let updated) = afterWindowSwitch else {
            return XCTFail("Expected Home pack switch to succeed after 30 days")
        }
        XCTAssertEqual(updated.homeRegionPackId, "pack-mow")
    }

    // Full ADR-004 §3 E2E lifecycle on iOS:
    // Trial Day 1 -> Day-11 reminder -> Paid conversion (cancels reminder) -> Offline Day 1–14 (anti-loop!)
    // -> Day 15 mid-Ride protection -> Ride ends -> FREE (Zero Data Lock-In) -> Clock Rollback
    // -> PENDING never grants Pro -> Restore Purchases -> Founding Lifetime default-closed offline & permanent for owner.
    func testFullAdr004EntitlementLifecycleDay11ReminderAntiLoopAndMidRideProtection() async {
        let backing = InMemoryKeychainBackingStore()
        let t0: Int64 = 1_770_000_000_000
        let clock = MutableEpochClock(t0)
        let notificationCenter = InMemoryUserNotificationCenterPort(authorizationGranted: true)
        let reminderScheduler = IosTrialReminderScheduler(
            center: notificationCenter,
            clock: clock.now,
            redactor: PrivacyScrubbingRedactor()
        )
        let evaluator = IosEntitlementGraceEvaluator(clock: clock.now)
        let sdk = FakeRevenueCatSdkClient()
        let fakeKey = "appl_" + "LiveLifecycleKey55443322"

        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: fakeKey,
            sdkClient: sdk,
            quotaStore: IosKeychainQuotaStore(backing: backing, clock: clock.now),
            stateStore: KeychainBillingStateStore(backing: backing),
            evaluator: evaluator,
            trialReminderScheduler: reminderScheduler,
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: []),
            redactor: PrivacyScrubbingRedactor()
        )

        // 1. Start 14-day Trial -> Day-11 reminder scheduled (trialEnd - 3 days) with zero PII/coords
        let trialEnd = t0 + 14 * IosEntitlementGraceEvaluator.dayMs
        sdk.purchaseHandler = { _ in
            .purchased(
                BillingRemoteSnapshot(
                    accountId: adapter.anonymousAppUserId,
                    isOnlineVerification: true,
                    planType: .proTrialAnnual,
                    paidThroughEpochMs: trialEnd,
                    trialEndsAtEpochMs: trialEnd
                )
            )
        }
        let trialPurchase = await adapter.purchase(sku: .proAnnual)
        guard case .purchased = trialPurchase else { return XCTFail("Expected trial purchase") }
        XCTAssertEqual(notificationCenter.scheduledNotifications.count, 1)
        let scheduled = notificationCenter.scheduledNotifications[0]
        XCTAssertEqual(scheduled.triggerAtEpochMs, trialEnd - 3 * IosEntitlementGraceEvaluator.dayMs)
        XCTAssertFalse(scheduled.body.contains("@"))
        XCTAssertFalse(scheduled.body.contains("55.75"))
        XCTAssertFalse(scheduled.title.lowercased().contains("healthkit"))

        // 1b. Going offline on Day 2 of trial preserves Day-11 reminder (.proOfflineGrace)
        clock.advanceDays(2)
        sdk.snapshotProvider = { nil }
        let offlineTrialEval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(offlineTrialEval.accessState, .proOfflineGrace)
        XCTAssertEqual(notificationCenter.scheduledNotifications.count, 1)
        XCTAssertEqual(notificationCenter.scheduledNotifications[0].triggerAtEpochMs, trialEnd - 3 * IosEntitlementGraceEvaluator.dayMs)

        // 2. Day 15: Trial converts to paid PRO_ACTIVE -> Day-11 reminder cancelled
        clock.advanceDays(13)
        let verifiedOnlineDay15 = clock.now()
        let paidThroughDay20 = verifiedOnlineDay15 + 5 * IosEntitlementGraceEvaluator.dayMs
        sdk.snapshotProvider = {
            BillingRemoteSnapshot(
                accountId: adapter.anonymousAppUserId,
                isOnlineVerification: true,
                planType: .proAnnual,
                paidThroughEpochMs: paidThroughDay20
            )
        }
        let paidEval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(paidEval.accessState, .proActive)
        XCTAssertTrue(notificationCenter.scheduledNotifications.isEmpty)
        XCTAssertTrue(notificationCenter.removedIdentifiers.contains(IosTrialReminderScheduler.reminderIdentifier))

        // 3. Bug Hypothesis #1 (Anti-Loop): Cached snapshot (isOnlineVerification = false) on Day +4 & Day +10 offline
        // MUST keep Pro (beyond RevenueCat's 3-day cache cutoff) and NEVER advance lastVerifiedOnlineEpochMs!
        clock.advanceDays(4)
        sdk.snapshotProvider = {
            BillingRemoteSnapshot(
                accountId: adapter.anonymousAppUserId,
                isOnlineVerification: false,
                planType: .proAnnual,
                paidThroughEpochMs: paidThroughDay20,
                foundingLifetimeOfferEnabled: true // must be forced closed because offline/cached!
            )
        }
        let day4Eval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(day4Eval.accessState, .proOfflineGrace)
        XCTAssertFalse(day4Eval.showFoundingLifetimeOffer)
        XCTAssertEqual(day4Eval.updatedState.lastVerifiedOnlineEpochMs, verifiedOnlineDay15)

        clock.advanceDays(6) // 10 days offline
        let day10Eval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(day10Eval.accessState, .proOfflineGrace)
        XCTAssertEqual(day10Eval.updatedState.lastVerifiedOnlineEpochMs, verifiedOnlineDay15)

        // 4. Day +15 offline while Ride is active -> mid-Ride protection prevents downgrade
        clock.advanceDays(5)
        sdk.snapshotProvider = { nil }
        let midRideEval = await adapter.refreshAndReconcile(isRideActive: true)
        XCTAssertEqual(midRideEval.accessState, .proOfflineGrace)
        XCTAssertTrue(midRideEval.activeRideDowngradeDeferred)
        XCTAssertFalse(midRideEval.showOfflineRecheckBanner)

        // Ride ends -> calm downgrade to FREE + Zero Data Lock-In
        let postRideEval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(postRideEval.accessState, .free)
        XCTAssertTrue(postRideEval.showOfflineRecheckBanner)
        XCTAssertTrue(evaluator.canViewPreviouslyDownloadedRegionPack(isDownloaded: true))
        XCTAssertTrue(evaluator.canEditOrDeleteExistingPrivacyZone())
        XCTAssertFalse(evaluator.canCreatePrivacyZone(accessState: .free, existingZoneCount: 3))

        // 5. Bug Hypothesis #2 (Clock Rollback): rolling clock backward 12 days MUST NOT resurrect expired grace
        clock.rollbackDays(12)
        let rollbackEval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(rollbackEval.accessState, .free)
        XCTAssertEqual(rollbackEval.effectiveNowEpochMs, postRideEval.effectiveNowEpochMs)

        // 6. PENDING (Ask-to-Buy) NEVER grants Pro
        clock.advanceDays(15)
        sdk.purchaseHandler = { _ in .pending }
        let pendingOutcome = await adapter.purchase(sku: .proAnnual)
        XCTAssertEqual(pendingOutcome, .pending)
        let afterPending = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(afterPending.accessState, .pendingUi)
        XCTAssertFalse(afterPending.accessState.hasProAccess)

        // 7. Restore Purchases restores Founding Lifetime -> permanent offline access without timer (even 400d offline)
        sdk.restoreHandler = {
            .purchased(
                BillingRemoteSnapshot(
                    accountId: adapter.anonymousAppUserId,
                    isOnlineVerification: true,
                    planType: .foundingLifetime,
                    foundingLifetimeOfferEnabled: false
                )
            )
        }
        let restoreOutcome = await adapter.restorePurchases()
        guard case .purchased = restoreOutcome else { return XCTFail("Expected restore success") }
        clock.advanceDays(400)
        sdk.snapshotProvider = { nil }
        let lifetimeOfflineEval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(lifetimeOfflineEval.accessState, .proLifetime)
        XCTAssertNil(lifetimeOfflineEval.graceUntilEpochMs)
        XCTAssertFalse(lifetimeOfflineEval.showFoundingLifetimeOffer)

        // 8. Logout clears cached entitlement and rotates anonymous ID
        let oldAnonId = adapter.anonymousAppUserId
        _ = await adapter.logOut()
        XCTAssertNotEqual(oldAnonId, adapter.anonymousAppUserId)
        let afterLogout = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(afterLogout.accessState, .free)
    }

    // Bug Hypothesis #4 + Localized Storefront in TraVerseUiStore:
    // Localized StoreKit 2 prices populate Paywall UI, and offline/unavailable metadata hides Founding Lifetime.
    @MainActor
    func testUiStoreLoadsLocalizedStorefrontAndDefaultClosesFoundingLifetimeOffline() async {
        let backing = InMemoryKeychainBackingStore()
        let sdk = FakeRevenueCatSdkClient()
        let fakeKey = "appl_" + "StorefrontTestKey11223344"

        sdk.storefrontProvider = {
            BillingStorefrontSnapshot(
                prices: [
                    .proAnnual: BillingLocalizedOfferingPrice(sku: .proAnnual, formattedPrice: "€29.99", currencyCode: "EUR", freeTrialDays: 14),
                    .proMonthly: BillingLocalizedOfferingPrice(sku: .proMonthly, formattedPrice: "€4.99", currencyCode: "EUR", freeTrialDays: 0),
                    .foundingLifetime: BillingLocalizedOfferingPrice(sku: .foundingLifetime, formattedPrice: "€79.99", currencyCode: "EUR", freeTrialDays: 0),
                ],
                isFromOnlineOfferings: true,
                foundingLifetimeOfferEnabled: true
            )
        }
        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: fakeKey,
            sdkClient: sdk,
            quotaStore: IosKeychainQuotaStore(backing: backing),
            stateStore: KeychainBillingStateStore(backing: backing),
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: [])
        )
        let store = TraVerseUiStore(billingPort: adapter)

        await store.refreshPaywallStorefront()
        XCTAssertEqual(store.paywall.annualPriceDisplay, "€29.99")
        XCTAssertEqual(store.paywall.monthlyPriceDisplay, "€4.99")
        XCTAssertEqual(store.paywall.lifetimePriceDisplay, "€79.99")
        XCTAssertTrue(store.paywall.showFoundingLifetimeOffer)
        XCTAssertEqual(store.paywall.primaryCtaTitle, "14 ДНЕЙ БЕСПЛАТНО · €29.99/ГОД")

        // Switch to offline storefront -> Founding Lifetime MUST close and selected SKU resets to proAnnual
        store.selectPaywallSku(.foundingLifetime)
        sdk.storefrontProvider = { .offlineDefault }
        await store.refreshPaywallStorefront()
        XCTAssertFalse(store.paywall.showFoundingLifetimeOffer)
        XCTAssertEqual(store.paywall.selectedSku, .proAnnual)
    }

    // StoreKit 2 on-device JWS local verification restores Founding Lifetime offline without forging online verification.
    func testStoreKit2LocalVerifierHonorsLifetimeOfflineWithoutMarkingOnline() async {
        let backing = InMemoryKeychainBackingStore()
        let clock = MutableEpochClock(1_770_000_000_000)
        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: nil, // unconfigured/offline
            sdkClient: FakeRevenueCatSdkClient(),
            quotaStore: IosKeychainQuotaStore(backing: backing, clock: clock.now),
            stateStore: KeychainBillingStateStore(backing: backing),
            evaluator: IosEntitlementGraceEvaluator(clock: clock.now),
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: [BillingSkuId.foundingLifetime.rawValue])
        )
        let eval = await adapter.refreshAndReconcile(isRideActive: false)
        XCTAssertEqual(eval.accessState, .proLifetime)
        XCTAssertNil(eval.updatedState.lastVerifiedOnlineEpochMs)
        XCTAssertFalse(eval.showFoundingLifetimeOffer)
    }

    // P1 #1 Regression: .verifiedOnDevice and .failed MUST be treated as offline/unverified and NEVER shift lastVerifiedOnlineEpochMs.
    func testVerifiedOnDeviceAndFailedVerificationTreatCustomerInfoAsOfflineAntiLoop() {
        let day0: Int64 = 1_770_000_000_000
        let day5: Int64 = day0 + 5 * IosEntitlementGraceEvaluator.dayMs
        let evaluator = IosEntitlementGraceEvaluator(clock: { day5 })
        let persisted = BillingPersistedEntitlementState(
            planType: .proAnnual,
            paidThroughEpochMs: day0 + 3 * IosEntitlementGraceEvaluator.dayMs,
            lastVerifiedOnlineEpochMs: day0,
            maxSeenWallClockMs: day0,
            activeAccountId: "anon-ios-offline-ent-01"
        )

        for verification in [RevenueCat.VerificationResult.verifiedOnDevice, .failed] {
            let raw = RawIosCustomerInfoInput(
                originalAppUserId: "anon-ios-offline-ent-01",
                verification: verification,
                activeSubscriptions: [BillingSkuId.proAnnual.rawValue],
                allEntitlements: [
                    MappedIosEntitlementRecord(
                        productIdentifier: BillingSkuId.proAnnual.rawValue,
                        isActive: true,
                        isTrialPeriod: false,
                        expirationEpochMs: day0 + 30 * IosEntitlementGraceEvaluator.dayMs
                    )
                ]
            )
            let snapshot = LiveRevenueCatSwiftSdkClient.mapRawCustomerInfo(
                raw,
                isFromCache: false,
                foundingLifetimeOfferEnabled: true
            )
            XCTAssertFalse(snapshot.isOnlineVerification, "Verification \(verification) must never claim online verification")
            XCTAssertFalse(snapshot.foundingLifetimeOfferEnabled, "Verification \(verification) must keep Founding Lifetime closed")

            let eval = evaluator.reconcile(persisted: persisted, remote: snapshot, isRideActive: false)
            XCTAssertEqual(eval.accessState, .proOfflineGrace)
            XCTAssertEqual(eval.updatedState.lastVerifiedOnlineEpochMs, day0)
        }
    }

    // P1 #2 Regression: cached offerings() without live online confirmation MUST keep Founding Lifetime closed,
    // and KMP-authoritative TraVerseUiStore never overwrites showFoundingLifetimeOffer=false to true from storefront.
    @MainActor
    func testCachedOfferingsDefaultCloseFoundingLifetimeAndRespectKmpAuthority() async {
        let offlineStorefront = LiveRevenueCatSwiftSdkClient.resolveStorefrontSnapshot(
            prices: [
                .proAnnual: BillingLocalizedOfferingPrice(sku: .proAnnual, formattedPrice: "€29.99", currencyCode: "EUR", freeTrialDays: 14),
                .foundingLifetime: BillingLocalizedOfferingPrice(sku: .foundingLifetime, formattedPrice: "€79.99", currencyCode: "EUR", freeTrialDays: 0),
            ],
            isConfirmedOnline: false,
            rawFoundingLifetimeEnabled: true
        )
        XCTAssertFalse(offlineStorefront.isFromOnlineOfferings)
        XCTAssertFalse(offlineStorefront.effectiveFoundingLifetimeOfferEnabled)
        XCTAssertEqual(offlineStorefront.formattedPrice(for: .proAnnual, fallback: "$29.99"), "€29.99")

        final class DummyForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
            func startRide(title: String?) -> Bool { false }
            func loadPostRideSummary(rideId: String) {}
            func loadCompletedRideSummaryIfAvailable() {}
            func prepareExportPreview(seed: Int64, forSocialShare: Bool) {}
            func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { false }
            func startActivityImport(fileURLs: [URL]) -> Bool { false }
            func overrideQuarantinedDescent() {}
            func selectPaywallSku(_ sku: TraVersePaywallSku) {}
            func purchaseSelectedSku() {}
            func continueFree() {}
        }

        let backing = InMemoryKeychainBackingStore()
        let sdk = FakeRevenueCatSdkClient()
        sdk.storefrontProvider = {
            BillingStorefrontSnapshot(
                prices: [.proAnnual: BillingLocalizedOfferingPrice(sku: .proAnnual, formattedPrice: "€29.99", currencyCode: "EUR", freeTrialDays: 14)],
                isFromOnlineOfferings: true,
                foundingLifetimeOfferEnabled: true
            )
        }
        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: "appl_" + "KmpAuthorityKey12345678",
            sdkClient: sdk,
            quotaStore: IosKeychainQuotaStore(backing: backing),
            stateStore: KeychainBillingStateStore(backing: backing),
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: [])
        )
        var initialPaywall = PaywallUiSnapshot.previewDefault
        initialPaywall.showFoundingLifetimeOffer = false
        let store = TraVerseUiStore(
            billingPort: adapter,
            intentForwarder: DummyForwarder(),
            paywall: initialPaywall
        )

        await store.refreshPaywallStorefront()
        XCTAssertEqual(store.paywall.annualPriceDisplay, "€29.99")
        XCTAssertFalse(store.paywall.showFoundingLifetimeOffer, "Storefront refresh must not override KMP-closed Founding Lifetime")
    }

    // P1 #3 Regression: refunded Founding Lifetime revokes PRO_LIFETIME even when historical nonSubscriptions retains the SKU.
    func testRefundedFoundingLifetimeRevokesProLifetimeDespiteHistoricalNonSubscription() {
        let day0: Int64 = 1_770_000_000_000
        let evaluator = IosEntitlementGraceEvaluator(clock: { day0 + IosEntitlementGraceEvaluator.dayMs })
        let persisted = BillingPersistedEntitlementState(
            planType: .foundingLifetime,
            lastVerifiedOnlineEpochMs: day0,
            maxSeenWallClockMs: day0,
            activeAccountId: "anon-ios-lifetime-refund-01"
        )

        let raw = RawIosCustomerInfoInput(
            originalAppUserId: "anon-ios-lifetime-refund-01",
            verification: .verified,
            activeSubscriptions: [],
            nonSubscriptionProductIds: [BillingSkuId.foundingLifetime.rawValue],
            allEntitlements: [
                MappedIosEntitlementRecord(
                    productIdentifier: BillingSkuId.foundingLifetime.rawValue,
                    isActive: false
                )
            ]
        )
        let snapshot = LiveRevenueCatSwiftSdkClient.mapRawCustomerInfo(
            raw,
            isFromCache: false,
            foundingLifetimeOfferEnabled: false
        )
        XCTAssertEqual(snapshot.planType, .none)
        XCTAssertTrue(snapshot.isRevokedOrRefunded)

        let eval = evaluator.reconcile(persisted: persisted, remote: snapshot, isRideActive: false)
        XCTAssertEqual(eval.accessState, .free)
        XCTAssertEqual(eval.updatedState.planType, .none)
    }

    // P1 #5 Regression: TraVerseUiStore routes live purchase, restore, and Day-11 reminder through LiveRevenueCatBillingAdapter asynchronously.
    @MainActor
    func testUiStoreRoutesPurchaseRestoreAndDay11ReminderThroughBillingPortAsynchronously() async {
        let backing = InMemoryKeychainBackingStore()
        let t0: Int64 = 1_770_000_000_000
        let clock = MutableEpochClock(t0)
        let notificationCenter = InMemoryUserNotificationCenterPort(authorizationGranted: true)
        let reminderScheduler = IosTrialReminderScheduler(
            center: notificationCenter,
            clock: clock.now,
            redactor: PrivacyScrubbingRedactor()
        )
        let sdk = FakeRevenueCatSdkClient()
        let purchaseCalls = LockedStringBuffer()
        let trialEnd = t0 + 14 * IosEntitlementGraceEvaluator.dayMs

        let adapter = LiveRevenueCatBillingAdapter(
            apiKey: "appl_" + "LiveUiStoreBillingKey1234",
            sdkClient: sdk,
            quotaStore: IosKeychainQuotaStore(backing: backing, clock: clock.now),
            stateStore: KeychainBillingStateStore(backing: backing),
            evaluator: IosEntitlementGraceEvaluator(clock: clock.now),
            trialReminderScheduler: reminderScheduler,
            storeKit2Verifier: FakeStoreKit2Verifier(productIds: [])
        )

        sdk.purchaseHandler = { sku in
            purchaseCalls.append(sku.rawValue)
            return .purchased(
                BillingRemoteSnapshot(
                    accountId: adapter.anonymousAppUserId,
                    isOnlineVerification: true,
                    planType: .proTrialAnnual,
                    paidThroughEpochMs: trialEnd,
                    trialEndsAtEpochMs: trialEnd
                )
            )
        }
        sdk.restoreHandler = {
            .purchased(
                BillingRemoteSnapshot(
                    accountId: adapter.anonymousAppUserId,
                    isOnlineVerification: true,
                    planType: .proAnnual,
                    paidThroughEpochMs: t0 + 365 * IosEntitlementGraceEvaluator.dayMs
                )
            )
        }

        let store = TraVerseUiStore(billingPort: adapter)
        store.selectPaywallSku(.proAnnual)
        let purchaseResult = await store.performSelectedPaywallPurchase()
        guard case .purchased = purchaseResult else {
            return XCTFail("Expected live purchase success through billingPort")
        }
        XCTAssertEqual(purchaseCalls.snapshot(), [BillingSkuId.proAnnual.rawValue])
        XCTAssertEqual(store.paywall.accessTier, .proTrial)
        XCTAssertFalse(store.paywall.isPurchaseInProgress)
        XCTAssertEqual(notificationCenter.scheduledNotifications.count, 1)
        XCTAssertEqual(notificationCenter.scheduledNotifications[0].triggerAtEpochMs, trialEnd - 3 * IosEntitlementGraceEvaluator.dayMs)

        // Restore Purchases converts to paid annual and cancels Day-11 trial reminder
        let restoreResult = await store.performRestorePaywallPurchases()
        guard case .purchased = restoreResult else {
            return XCTFail("Expected live restore success through billingPort")
        }
        XCTAssertEqual(store.paywall.accessTier, .proActive)
        XCTAssertFalse(store.paywall.isRestoreInProgress)
        XCTAssertTrue(notificationCenter.scheduledNotifications.isEmpty)
        XCTAssertTrue(notificationCenter.removedIdentifiers.contains(IosTrialReminderScheduler.reminderIdentifier))
    }
}
