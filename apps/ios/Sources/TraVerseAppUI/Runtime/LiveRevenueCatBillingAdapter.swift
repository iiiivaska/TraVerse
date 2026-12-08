import Foundation
import RevenueCat
import TraVerseAppCore
#if canImport(StoreKit)
import StoreKit
#endif

public enum IosRevenueCatApiKeyPolicy {
    public static let infoPlistKey = "TRAVERSE_REVENUECAT_IOS_KEY"
    public static let envKey = "TRAVERSE_REVENUECAT_IOS_KEY"

    private static let forbiddenPlaceholders: [String] = [
        "YOUR_",
        "REPLACE_",
        "PLACEHOLDER",
        "CHANGEME",
        "DUMMY",
        "EXAMPLE",
        "TODO",
        "UNCONFIGURED",
        "<",
        ">",
    ]

    public static func sanitizeOrNull(_ rawKey: String?) -> String? {
        guard let rawKey else { return nil }
        let trimmed = rawKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 8 else { return nil }
        guard trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else { return nil }
        let upper = trimmed.uppercased()
        for token in forbiddenPlaceholders where upper.contains(token) {
            return nil
        }
        return trimmed
    }

    public static func isUsable(_ rawKey: String?) -> Bool {
        sanitizeOrNull(rawKey) != nil
    }

    public static func resolveApiKey(
        explicitKey: String? = nil,
        bundle: Bundle = .main,
        environment: [String: String] = ProcessInfo.processInfo.environment
    ) -> String? {
        if let sanitized = sanitizeOrNull(explicitKey) {
            return sanitized
        }
        if let plistValue = bundle.object(forInfoDictionaryKey: infoPlistKey) as? String,
           let sanitized = sanitizeOrNull(plistValue) {
            return sanitized
        }
        if let envValue = environment[envKey],
           let sanitized = sanitizeOrNull(envValue) {
            return sanitized
        }
        return nil
    }

    // INVARIANT: ADR-004 §4.2 & Apple 5.1.3(i) — RevenueCat appUserId MUST be anonymous (never email or HealthKit ID).
    public static func isValidAnonymousAppUserId(_ raw: String?) -> Bool {
        guard let raw else { return false }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 8 else { return false }
        guard trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else { return false }
        guard !trimmed.contains("@") else { return false }
        guard !trimmed.localizedCaseInsensitiveContains("healthkit") else { return false }
        return true
    }
}

public protocol BillingPersistedStateStore: Sendable {
    func loadEntitlementState() -> BillingPersistedEntitlementState
    func saveEntitlementState(_ state: BillingPersistedEntitlementState) throws
}

public final class KeychainBillingStateStore: BillingPersistedStateStore, @unchecked Sendable {
    public static let defaultAccount = "entitlement_state_v1"

    private let backing: KeychainBackingStore
    private let service: String
    private let account: String
    private let lock = NSLock()
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    public init(
        backing: KeychainBackingStore = SecurityKeychainBackingStore(),
        service: String = IosKeychainQuotaStore.defaultService,
        account: String = KeychainBillingStateStore.defaultAccount
    ) {
        self.backing = backing
        self.service = service
        self.account = account
    }

    public func loadEntitlementState() -> BillingPersistedEntitlementState {
        lock.withLock {
            guard let raw = backing.read(service: service, account: account),
                  let decoded = try? decoder.decode(BillingPersistedEntitlementState.self, from: raw) else {
                return BillingPersistedEntitlementState()
            }
            return decoded
        }
    }

    public func saveEntitlementState(_ state: BillingPersistedEntitlementState) throws {
        try lock.withLock {
            let encoded = try encoder.encode(state)
            try backing.write(encoded, service: service, account: account)
        }
    }
}

public protocol StoreKit2LocalEntitlementVerifying: Sendable {
    func verifiedOfflineProductIds() async -> Set<String>
}

public struct LiveStoreKit2LocalEntitlementVerifier: StoreKit2LocalEntitlementVerifying {
    public init() {}

    public func verifiedOfflineProductIds() async -> Set<String> {
        #if canImport(StoreKit)
        var verified = Set<String>()
        for await result in StoreKit.Transaction.currentEntitlements {
            if case .verified(let transaction) = result, transaction.revocationDate == nil {
                verified.insert(transaction.productID)
            }
        }
        return verified
        #else
        return []
        #endif
    }
}

public protocol RevenueCatSwiftSdkClient: Sendable {
    var isConfigured: Bool { get }
    func configure(apiKey: String, appUserId: String, useStoreKit2: Bool)
    func fetchCustomerSnapshot() async -> BillingRemoteSnapshot?
    func fetchStorefront() async -> BillingStorefrontSnapshot
    func purchase(sku: BillingSkuId) async -> BillingPurchaseResult
    func restorePurchases() async -> BillingPurchaseResult
    func logOut() async -> BillingRemoteSnapshot?
}

public struct MappedIosEntitlementRecord: Equatable, Sendable {
    public let productIdentifier: String
    public let isActive: Bool
    public let isTrialPeriod: Bool
    public let expirationEpochMs: Int64?

    public init(
        productIdentifier: String,
        isActive: Bool,
        isTrialPeriod: Bool = false,
        expirationEpochMs: Int64? = nil
    ) {
        self.productIdentifier = productIdentifier
        self.isActive = isActive
        self.isTrialPeriod = isTrialPeriod
        self.expirationEpochMs = expirationEpochMs
    }
}

public struct RawIosCustomerInfoInput: Equatable, Sendable {
    public let originalAppUserId: String
    public let verification: RevenueCat.VerificationResult
    public let activeSubscriptions: Set<String>
    public let nonSubscriptionProductIds: Set<String>
    public let allEntitlements: [MappedIosEntitlementRecord]
    public let annualExpirationEpochMs: Int64?
    public let monthlyExpirationEpochMs: Int64?

    public init(
        originalAppUserId: String,
        verification: RevenueCat.VerificationResult,
        activeSubscriptions: Set<String> = [],
        nonSubscriptionProductIds: Set<String> = [],
        allEntitlements: [MappedIosEntitlementRecord] = [],
        annualExpirationEpochMs: Int64? = nil,
        monthlyExpirationEpochMs: Int64? = nil
    ) {
        self.originalAppUserId = originalAppUserId
        self.verification = verification
        self.activeSubscriptions = activeSubscriptions
        self.nonSubscriptionProductIds = nonSubscriptionProductIds
        self.allEntitlements = allEntitlements
        self.annualExpirationEpochMs = annualExpirationEpochMs
        self.monthlyExpirationEpochMs = monthlyExpirationEpochMs
    }
}

public final class LiveRevenueCatSwiftSdkClient: RevenueCatSwiftSdkClient, @unchecked Sendable {
    public static let foundingLifetimeMetadataKey = "founding_lifetime_enabled"

    private let lock = NSLock()
    private var configuredLocally = false

    public init() {}

    public var isConfigured: Bool {
        lock.withLock {
            configuredLocally || RevenueCat.Purchases.isConfigured
        }
    }

    public func configure(apiKey: String, appUserId: String, useStoreKit2: Bool) {
        guard let validKey = IosRevenueCatApiKeyPolicy.sanitizeOrNull(apiKey) else { return }
        guard IosRevenueCatApiKeyPolicy.isValidAnonymousAppUserId(appUserId) else { return }
        lock.withLock {
            if configuredLocally || RevenueCat.Purchases.isConfigured {
                configuredLocally = true
                return
            }
            // INVARIANT: ADR-004 §2.1 & ADR-006 §5.2 — StoreKit 2 explicitly locked; suppress verbose debug logs.
            RevenueCat.Purchases.logLevel = .warn
            let builder = RevenueCat.Configuration.Builder(withAPIKey: validKey)
                .with(appUserID: appUserId)
                .with(storeKitVersion: useStoreKit2 ? .storeKit2 : .storeKit1)
            RevenueCat.Purchases.configure(with: builder.build())
            configuredLocally = true
        }
    }

    public func fetchCustomerSnapshot() async -> BillingRemoteSnapshot? {
        guard isConfigured else { return nil }
        do {
            let onlineInfo = try await RevenueCat.Purchases.shared.customerInfo(fetchPolicy: .fetchCurrent)
            // INVARIANT: ADR-004 §2.2 anti-loop — Offline Entitlements (.verifiedOnDevice / .failed) MUST be treated as offline/cached.
            let isConfirmedOnline = !Self.isOfflineOrUnverified(onlineInfo.entitlements.verification)
            let offerEnabled: Bool
            if isConfirmedOnline, let currentOffering = try? await RevenueCat.Purchases.shared.offerings().current {
                offerEnabled = Self.parseFoundingLifetimeEnabled(currentOffering)
            } else {
                offerEnabled = false
            }
            return Self.mapCustomerInfo(
                onlineInfo,
                isFromCache: !isConfirmedOnline,
                foundingLifetimeOfferEnabled: offerEnabled
            )
        } catch {
            // INVARIANT: ADR-004 §2.2 anti-loop — cached fallback MUST mark isOnlineVerification = false.
            guard let cachedInfo = try? await RevenueCat.Purchases.shared.customerInfo(fetchPolicy: .fromCacheOnly) else {
                return nil
            }
            return Self.mapCustomerInfo(
                cachedInfo,
                isFromCache: true,
                foundingLifetimeOfferEnabled: false
            )
        }
    }

    public func fetchStorefront() async -> BillingStorefrontSnapshot {
        guard isConfigured else { return .offlineDefault }
        guard let currentOffering = try? await RevenueCat.Purchases.shared.offerings().current else {
            return .offlineDefault
        }
        var prices: [BillingSkuId: BillingLocalizedOfferingPrice] = [:]
        for sku in BillingSkuId.allCases {
            guard let pkg = Self.findPackage(in: currentOffering, sku: sku) else { continue }
            let product = pkg.storeProduct
            prices[sku] = BillingLocalizedOfferingPrice(
                sku: sku,
                formattedPrice: product.localizedPriceString,
                currencyCode: product.currencyCode,
                freeTrialDays: sku == .proAnnual ? 14 : 0
            )
        }
        // INVARIANT: ADR-004 §2.1 — offerings() can return cached data offline; gate Founding Lifetime behind confirmed live .fetchCurrent.
        let isConfirmedOnline = await verifyLiveOnlineConnectivity()
        return Self.resolveStorefrontSnapshot(
            prices: prices,
            isConfirmedOnline: isConfirmedOnline,
            rawFoundingLifetimeEnabled: Self.parseFoundingLifetimeEnabled(currentOffering)
        )
    }

    public func purchase(sku: BillingSkuId) async -> BillingPurchaseResult {
        guard isConfigured else {
            return .failed("Billing SDK not configured")
        }
        do {
            let offerings = try await RevenueCat.Purchases.shared.offerings()
            guard let currentOffering = offerings.current else {
                return .failed("No active store offering available")
            }
            let rawLifetimeEnabled = Self.parseFoundingLifetimeEnabled(currentOffering)
            if sku == .foundingLifetime {
                let isConfirmedOnline = await verifyLiveOnlineConnectivity()
                if !isConfirmedOnline || !rawLifetimeEnabled {
                    return .failed("Founding Lifetime offer is currently unavailable")
                }
            }
            guard let package = Self.findPackage(in: currentOffering, sku: sku) else {
                return .failed("Product \(sku.rawValue) is unavailable in current offering")
            }
            let result = try await RevenueCat.Purchases.shared.purchase(package: package)
            if result.userCancelled {
                return .cancelled
            }
            let isConfirmedOnline = !Self.isOfflineOrUnverified(result.customerInfo.entitlements.verification)
            let snapshot = Self.mapCustomerInfo(
                result.customerInfo,
                isFromCache: !isConfirmedOnline,
                foundingLifetimeOfferEnabled: isConfirmedOnline && rawLifetimeEnabled
            )
            return .purchased(snapshot)
        } catch {
            return Self.mapPurchaseError(error)
        }
    }

    public func restorePurchases() async -> BillingPurchaseResult {
        guard isConfigured else {
            return .failed("Billing SDK not configured")
        }
        do {
            let info = try await RevenueCat.Purchases.shared.restorePurchases()
            let isConfirmedOnline = !Self.isOfflineOrUnverified(info.entitlements.verification)
            let offerEnabled: Bool
            if isConfirmedOnline, let currentOffering = try? await RevenueCat.Purchases.shared.offerings().current {
                offerEnabled = Self.parseFoundingLifetimeEnabled(currentOffering)
            } else {
                offerEnabled = false
            }
            return .purchased(
                Self.mapCustomerInfo(
                    info,
                    isFromCache: !isConfirmedOnline,
                    foundingLifetimeOfferEnabled: offerEnabled
                )
            )
        } catch {
            return Self.mapPurchaseError(error)
        }
    }

    public func logOut() async -> BillingRemoteSnapshot? {
        guard isConfigured else { return nil }
        guard let info = try? await RevenueCat.Purchases.shared.logOut() else { return nil }
        return Self.mapCustomerInfo(info, isFromCache: false, foundingLifetimeOfferEnabled: false)
    }

    private func verifyLiveOnlineConnectivity() async -> Bool {
        guard let liveInfo = try? await RevenueCat.Purchases.shared.customerInfo(fetchPolicy: .fetchCurrent) else {
            return false
        }
        return !Self.isOfflineOrUnverified(liveInfo.entitlements.verification)
    }

    public static func isOfflineOrUnverified(_ verification: RevenueCat.VerificationResult) -> Bool {
        verification == .verifiedOnDevice || verification == .failed
    }

    public static func resolveStorefrontSnapshot(
        prices: [BillingSkuId: BillingLocalizedOfferingPrice],
        isConfirmedOnline: Bool,
        rawFoundingLifetimeEnabled: Bool
    ) -> BillingStorefrontSnapshot {
        BillingStorefrontSnapshot(
            prices: prices,
            isFromOnlineOfferings: isConfirmedOnline,
            foundingLifetimeOfferEnabled: isConfirmedOnline && rawFoundingLifetimeEnabled
        )
    }

    private static func parseFoundingLifetimeEnabled(_ offering: RevenueCat.Offering) -> Bool {
        if let boolVal = offering.metadata[foundingLifetimeMetadataKey] as? Bool {
            return boolVal
        }
        if let strVal = offering.metadata[foundingLifetimeMetadataKey] as? String {
            return strVal.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "true"
        }
        return false
    }

    private static func findPackage(in offering: RevenueCat.Offering, sku: BillingSkuId) -> RevenueCat.Package? {
        if let match = offering.availablePackages.first(where: { $0.storeProduct.productIdentifier == sku.rawValue }) {
            return match
        }
        switch sku {
        case .proAnnual: return offering.annual
        case .proMonthly: return offering.monthly
        case .foundingLifetime: return offering.lifetime
        }
    }

    private static func mapPurchaseError(_ error: Error) -> BillingPurchaseResult {
        if let rcError = error as? RevenueCat.ErrorCode {
            switch rcError {
            case .purchaseCancelledError:
                return .cancelled
            case .paymentPendingError:
                return .pending
            default:
                return .failed(rcError.localizedDescription)
            }
        }
        let nsError = error as NSError
        if nsError.domain == RevenueCat.ErrorCode.errorDomain {
            if nsError.code == RevenueCat.ErrorCode.purchaseCancelledError.rawValue {
                return .cancelled
            }
            if nsError.code == RevenueCat.ErrorCode.paymentPendingError.rawValue {
                return .pending
            }
        }
        return .failed(error.localizedDescription)
    }

    private static func mapCustomerInfo(
        _ info: RevenueCat.CustomerInfo,
        isFromCache: Bool,
        foundingLifetimeOfferEnabled: Bool
    ) -> BillingRemoteSnapshot {
        let allEntitlements = info.entitlements.all.values.map { ent in
            MappedIosEntitlementRecord(
                productIdentifier: ent.productIdentifier,
                isActive: ent.isActive,
                isTrialPeriod: ent.periodType == .trial,
                expirationEpochMs: ent.expirationDate.map { Int64(($0.timeIntervalSince1970 * 1000.0).rounded()) }
            )
        }
        let raw = RawIosCustomerInfoInput(
            originalAppUserId: info.originalAppUserId,
            verification: info.entitlements.verification,
            activeSubscriptions: info.activeSubscriptions,
            nonSubscriptionProductIds: Set(info.nonSubscriptions.map(\.productIdentifier)),
            allEntitlements: allEntitlements,
            annualExpirationEpochMs: info.expirationDate(forProductIdentifier: BillingSkuId.proAnnual.rawValue)
                .map { Int64(($0.timeIntervalSince1970 * 1000.0).rounded()) },
            monthlyExpirationEpochMs: info.expirationDate(forProductIdentifier: BillingSkuId.proMonthly.rawValue)
                .map { Int64(($0.timeIntervalSince1970 * 1000.0).rounded()) }
        )
        return mapRawCustomerInfo(
            raw,
            isFromCache: isFromCache,
            foundingLifetimeOfferEnabled: foundingLifetimeOfferEnabled
        )
    }

    public static func mapRawCustomerInfo(
        _ raw: RawIosCustomerInfoInput,
        isFromCache: Bool,
        foundingLifetimeOfferEnabled: Bool
    ) -> BillingRemoteSnapshot {
        // INVARIANT: ADR-004 §2.2 anti-loop — .verifiedOnDevice and .failed MUST NEVER claim online verification.
        let effectiveFromCache = isFromCache || isOfflineOrUnverified(raw.verification)
        let isOnline = !effectiveFromCache
        let activeEntitlements = raw.allEntitlements.filter(\.isActive)
        let lifetimeId = BillingSkuId.foundingLifetime.rawValue

        // INVARIANT: ADR-004 §3 (Refunded / Chargeback) — never trust historical nonSubscriptions alone; require active entitlement for Founding Lifetime.
        let lifetimeActive = activeEntitlements.contains { $0.productIdentifier == lifetimeId }
        let lifetimeRevokedInEntitlements = raw.allEntitlements.contains { $0.productIdentifier == lifetimeId && !$0.isActive }
        let lifetimeHistoricalTx = raw.nonSubscriptionProductIds.contains(lifetimeId)

        var activeProducts = raw.activeSubscriptions
        for ent in activeEntitlements {
            activeProducts.insert(ent.productIdentifier)
        }

        let isLifetimeRevoked = !lifetimeActive
            && activeProducts.isEmpty
            && (lifetimeRevokedInEntitlements || lifetimeHistoricalTx)

        let annualEntitlement = activeEntitlements.first { $0.productIdentifier == BillingSkuId.proAnnual.rawValue }
        let monthlyEntitlement = activeEntitlements.first { $0.productIdentifier == BillingSkuId.proMonthly.rawValue }
        let hasAnnual = activeProducts.contains(BillingSkuId.proAnnual.rawValue)
        let hasMonthly = activeProducts.contains(BillingSkuId.proMonthly.rawValue)
        let isTrial = annualEntitlement?.isTrialPeriod == true

        let planType: BillingPlanKind
        if lifetimeActive {
            planType = .foundingLifetime
        } else if hasAnnual && isTrial {
            planType = .proTrialAnnual
        } else if hasAnnual {
            planType = .proAnnual
        } else if hasMonthly {
            planType = .proMonthly
        } else {
            planType = .none
        }

        let paidThroughMs = annualEntitlement?.expirationEpochMs
            ?? monthlyEntitlement?.expirationEpochMs
            ?? activeEntitlements.compactMap(\.expirationEpochMs).max()
            ?? raw.annualExpirationEpochMs
            ?? raw.monthlyExpirationEpochMs

        return BillingRemoteSnapshot(
            accountId: raw.originalAppUserId,
            isOnlineVerification: isOnline,
            planType: planType,
            paidThroughEpochMs: planType == .foundingLifetime ? nil : paidThroughMs,
            trialEndsAtEpochMs: planType == .proTrialAnnual ? paidThroughMs : nil,
            isPending: false,
            isRevokedOrRefunded: isLifetimeRevoked,
            foundingLifetimeOfferEnabled: isOnline && foundingLifetimeOfferEnabled
        )
    }
}

// INVARIANT: Exact Swift mirror of packages/domain-core EntitlementEngine (ADR-004 §§2.2–3) for deterministic iOS offline fail-open evaluation.
public final class IosEntitlementGraceEvaluator: Sendable {
    public static let dayMs: Int64 = 24 * 60 * 60 * 1_000
    public static let offlineGraceDurationMs: Int64 = 14 * dayMs
    public static let trialReminderLeadMs: Int64 = 3 * dayMs
    public static let freeMaxPrivacyZones: Int = 1
    public static let proMaxPrivacyZones: Int = 3
    public static let freeMaxDownloadedPacks: Int = 1

    private let clock: @Sendable () -> Int64

    public init(clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000.0) }) {
        self.clock = clock
    }

    public func effectiveNow(maxSeenWallClockMs: Int64) -> Int64 {
        max(max(0, clock()), max(0, maxSeenWallClockMs))
    }

    public func computeGraceUntil(paidThroughEpochMs: Int64?, lastVerifiedOnlineEpochMs: Int64?) -> Int64? {
        let fourteenDaysAfterVerify = lastVerifiedOnlineEpochMs.map { $0 + Self.offlineGraceDurationMs }
        switch (paidThroughEpochMs, fourteenDaysAfterVerify) {
        case let (paid?, grace?):
            return max(paid, grace)
        case let (paid?, nil):
            return paid
        case let (nil, grace?):
            return grace
        case (nil, nil):
            return nil
        }
    }

    public func reconcile(
        persisted: BillingPersistedEntitlementState,
        remote: BillingRemoteSnapshot?,
        isRideActive: Bool = false
    ) -> BillingEntitlementReconciliation {
        let now = effectiveNow(maxSeenWallClockMs: persisted.maxSeenWallClockMs)

        let baseState: BillingPersistedEntitlementState
        if let remote, let existingAccount = persisted.activeAccountId, remote.accountId != existingAccount {
            baseState = BillingPersistedEntitlementState(
                maxSeenWallClockMs: now,
                activeAccountId: remote.accountId
            )
        } else {
            var copy = persisted
            copy.maxSeenWallClockMs = now
            copy.activeAccountId = persisted.activeAccountId ?? remote?.accountId
            baseState = copy
        }

        let previouslyHadPro = hasPersistedProEntitlement(baseState, now: now)
        let showLifetimeOffer = (remote?.isOnlineVerification == true) && (remote?.foundingLifetimeOfferEnabled == true)

        if let remote, remote.isOnlineVerification {
            return reconcileOnline(
                baseState: baseState,
                remote: remote,
                now: now,
                isRideActive: isRideActive,
                previouslyHadPro: previouslyHadPro,
                showLifetimeOffer: showLifetimeOffer
            )
        }
        return reconcileOffline(
            baseState: baseState,
            remote: remote,
            now: now,
            isRideActive: isRideActive,
            showLifetimeOffer: showLifetimeOffer
        )
    }

    public func onAccountLogout(persisted: BillingPersistedEntitlementState) -> BillingPersistedEntitlementState {
        let now = effectiveNow(maxSeenWallClockMs: persisted.maxSeenWallClockMs)
        return BillingPersistedEntitlementState(maxSeenWallClockMs: now)
    }

    public func canCreatePrivacyZone(accessState: BillingAccessState, existingZoneCount: Int) -> Bool {
        let limit = accessState.hasProAccess ? Self.proMaxPrivacyZones : Self.freeMaxPrivacyZones
        return max(0, existingZoneCount) < limit
    }

    public func canEditOrDeleteExistingPrivacyZone() -> Bool { true }

    public func canViewPreviouslyDownloadedRegionPack(isDownloaded: Bool) -> Bool { isDownloaded }

    private func reconcileOnline(
        baseState: BillingPersistedEntitlementState,
        remote: BillingRemoteSnapshot,
        now: Int64,
        isRideActive: Bool,
        previouslyHadPro: Bool,
        showLifetimeOffer: Bool
    ) -> BillingEntitlementReconciliation {
        if remote.isRevokedOrRefunded {
            let deferDowngrade = isRideActive && previouslyHadPro
            let cleared = BillingPersistedEntitlementState(
                planType: .none,
                paidThroughEpochMs: nil,
                lastVerifiedOnlineEpochMs: nil,
                trialEndsAtEpochMs: nil,
                isPendingPurchase: false,
                deferredDowngradePending: deferDowngrade,
                downgradeAppliedWhileIdle: !deferDowngrade,
                maxSeenWallClockMs: now,
                activeAccountId: remote.accountId
            )
            return BillingEntitlementReconciliation(
                accessState: deferDowngrade ? .proOfflineGrace : .free,
                updatedState: cleared,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: nil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: deferDowngrade,
                showOfflineRecheckBanner: false,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        if remote.isPending {
            let pending = BillingPersistedEntitlementState(
                planType: .none,
                paidThroughEpochMs: nil,
                lastVerifiedOnlineEpochMs: nil,
                trialEndsAtEpochMs: nil,
                isPendingPurchase: true,
                deferredDowngradePending: false,
                downgradeAppliedWhileIdle: false,
                maxSeenWallClockMs: now,
                activeAccountId: remote.accountId
            )
            return BillingEntitlementReconciliation(
                accessState: .pendingUi,
                updatedState: pending,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: nil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: false,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        switch remote.planType {
        case .foundingLifetime:
            let updated = BillingPersistedEntitlementState(
                planType: .foundingLifetime,
                paidThroughEpochMs: nil,
                lastVerifiedOnlineEpochMs: now,
                trialEndsAtEpochMs: nil,
                isPendingPurchase: false,
                deferredDowngradePending: false,
                downgradeAppliedWhileIdle: false,
                maxSeenWallClockMs: now,
                activeAccountId: remote.accountId
            )
            return BillingEntitlementReconciliation(
                accessState: .proLifetime,
                updatedState: updated,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: nil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: false,
                showFoundingLifetimeOffer: showLifetimeOffer
            )

        case .proTrialAnnual:
            let trialEnd = remote.trialEndsAtEpochMs ?? remote.paidThroughEpochMs
            let trialActive = trialEnd == nil || now <= trialEnd!
            if trialActive {
                let updated = BillingPersistedEntitlementState(
                    planType: .proTrialAnnual,
                    paidThroughEpochMs: trialEnd,
                    lastVerifiedOnlineEpochMs: now,
                    trialEndsAtEpochMs: trialEnd,
                    isPendingPurchase: false,
                    deferredDowngradePending: false,
                    downgradeAppliedWhileIdle: false,
                    maxSeenWallClockMs: now,
                    activeAccountId: remote.accountId
                )
                let reminderAt = trialEnd.map { max(0, $0 - Self.trialReminderLeadMs) }
                return BillingEntitlementReconciliation(
                    accessState: .proTrial,
                    updatedState: updated,
                    effectiveNowEpochMs: now,
                    graceUntilEpochMs: computeGraceUntil(paidThroughEpochMs: trialEnd, lastVerifiedOnlineEpochMs: now),
                    trialReminderAtEpochMs: reminderAt,
                    activeRideDowngradeDeferred: false,
                    showOfflineRecheckBanner: false,
                    showFoundingLifetimeOffer: showLifetimeOffer
                )
            }
            return downgradeOrDeferMidRide(
                accountId: remote.accountId,
                now: now,
                isRideActive: isRideActive,
                previouslyHadPro: previouslyHadPro,
                showLifetimeOffer: showLifetimeOffer
            )

        case .proAnnual, .proMonthly:
            let paidThrough = remote.paidThroughEpochMs
            let subActive = paidThrough == nil || now <= paidThrough!
            if subActive {
                let updated = BillingPersistedEntitlementState(
                    planType: remote.planType,
                    paidThroughEpochMs: paidThrough,
                    lastVerifiedOnlineEpochMs: now,
                    trialEndsAtEpochMs: nil,
                    isPendingPurchase: false,
                    deferredDowngradePending: false,
                    downgradeAppliedWhileIdle: false,
                    maxSeenWallClockMs: now,
                    activeAccountId: remote.accountId
                )
                return BillingEntitlementReconciliation(
                    accessState: .proActive,
                    updatedState: updated,
                    effectiveNowEpochMs: now,
                    graceUntilEpochMs: computeGraceUntil(paidThroughEpochMs: paidThrough, lastVerifiedOnlineEpochMs: now),
                    trialReminderAtEpochMs: nil,
                    activeRideDowngradeDeferred: false,
                    showOfflineRecheckBanner: false,
                    showFoundingLifetimeOffer: showLifetimeOffer
                )
            }
            return downgradeOrDeferMidRide(
                accountId: remote.accountId,
                now: now,
                isRideActive: isRideActive,
                previouslyHadPro: previouslyHadPro,
                showLifetimeOffer: showLifetimeOffer
            )

        case .none:
            return downgradeOrDeferMidRide(
                accountId: remote.accountId,
                now: now,
                isRideActive: isRideActive,
                previouslyHadPro: previouslyHadPro,
                showLifetimeOffer: showLifetimeOffer
            )
        }
    }

    private func reconcileOffline(
        baseState: BillingPersistedEntitlementState,
        remote: BillingRemoteSnapshot?,
        now: Int64,
        isRideActive: Bool,
        showLifetimeOffer: Bool
    ) -> BillingEntitlementReconciliation {
        if baseState.deferredDowngradePending {
            let grace = computeGraceUntil(
                paidThroughEpochMs: baseState.paidThroughEpochMs,
                lastVerifiedOnlineEpochMs: baseState.lastVerifiedOnlineEpochMs
            )
            if isRideActive {
                var updated = baseState
                updated.maxSeenWallClockMs = now
                return BillingEntitlementReconciliation(
                    accessState: .proOfflineGrace,
                    updatedState: updated,
                    effectiveNowEpochMs: now,
                    graceUntilEpochMs: grace,
                    trialReminderAtEpochMs: nil,
                    activeRideDowngradeDeferred: true,
                    showOfflineRecheckBanner: false,
                    showFoundingLifetimeOffer: showLifetimeOffer
                )
            }
            var finalized = baseState
            finalized.deferredDowngradePending = false
            finalized.downgradeAppliedWhileIdle = true
            finalized.maxSeenWallClockMs = now
            return BillingEntitlementReconciliation(
                accessState: .free,
                updatedState: finalized,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: grace,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: baseState.planType.isRecurringOrTrial,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        if baseState.isPendingPurchase || (remote?.isPending == true && baseState.planType == .none) {
            var updated = baseState
            updated.isPendingPurchase = true
            updated.maxSeenWallClockMs = now
            return BillingEntitlementReconciliation(
                accessState: .pendingUi,
                updatedState: updated,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: nil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: false,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        if baseState.planType == .foundingLifetime {
            var updated = baseState
            updated.maxSeenWallClockMs = now
            return BillingEntitlementReconciliation(
                accessState: .proLifetime,
                updatedState: updated,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: nil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: false,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        if baseState.planType.isRecurringOrTrial {
            let graceUntil = computeGraceUntil(
                paidThroughEpochMs: baseState.paidThroughEpochMs,
                lastVerifiedOnlineEpochMs: baseState.lastVerifiedOnlineEpochMs
            )
            if let graceUntil, now <= graceUntil {
                let reminderAt = baseState.planType == .proTrialAnnual
                    ? baseState.trialEndsAtEpochMs.map { max(0, $0 - Self.trialReminderLeadMs) }
                    : nil
                var updated = baseState
                // INVARIANT: ADR-004 §2.2 anti-loop — offline/cached read NEVER modifies lastVerifiedOnlineEpochMs.
                updated.maxSeenWallClockMs = now
                return BillingEntitlementReconciliation(
                    accessState: .proOfflineGrace,
                    updatedState: updated,
                    effectiveNowEpochMs: now,
                    graceUntilEpochMs: graceUntil,
                    trialReminderAtEpochMs: reminderAt,
                    activeRideDowngradeDeferred: false,
                    showOfflineRecheckBanner: false,
                    showFoundingLifetimeOffer: showLifetimeOffer
                )
            }

            if isRideActive && !baseState.downgradeAppliedWhileIdle {
                var updated = baseState
                updated.deferredDowngradePending = true
                updated.maxSeenWallClockMs = now
                return BillingEntitlementReconciliation(
                    accessState: .proOfflineGrace,
                    updatedState: updated,
                    effectiveNowEpochMs: now,
                    graceUntilEpochMs: graceUntil,
                    trialReminderAtEpochMs: nil,
                    activeRideDowngradeDeferred: true,
                    showOfflineRecheckBanner: false,
                    showFoundingLifetimeOffer: showLifetimeOffer
                )
            }

            var updated = baseState
            updated.deferredDowngradePending = false
            updated.downgradeAppliedWhileIdle = true
            updated.maxSeenWallClockMs = now
            return BillingEntitlementReconciliation(
                accessState: .free,
                updatedState: updated,
                effectiveNowEpochMs: now,
                graceUntilEpochMs: graceUntil,
                trialReminderAtEpochMs: nil,
                activeRideDowngradeDeferred: false,
                showOfflineRecheckBanner: true,
                showFoundingLifetimeOffer: showLifetimeOffer
            )
        }

        var updated = baseState
        updated.maxSeenWallClockMs = now
        return BillingEntitlementReconciliation(
            accessState: .free,
            updatedState: updated,
            effectiveNowEpochMs: now,
            graceUntilEpochMs: nil,
            trialReminderAtEpochMs: nil,
            activeRideDowngradeDeferred: false,
            showOfflineRecheckBanner: false,
            showFoundingLifetimeOffer: showLifetimeOffer
        )
    }

    private func downgradeOrDeferMidRide(
        accountId: String,
        now: Int64,
        isRideActive: Bool,
        previouslyHadPro: Bool,
        showLifetimeOffer: Bool
    ) -> BillingEntitlementReconciliation {
        let deferDowngrade = isRideActive && previouslyHadPro
        let cleared = BillingPersistedEntitlementState(
            planType: .none,
            paidThroughEpochMs: nil,
            lastVerifiedOnlineEpochMs: nil,
            trialEndsAtEpochMs: nil,
            isPendingPurchase: false,
            deferredDowngradePending: deferDowngrade,
            downgradeAppliedWhileIdle: !deferDowngrade,
            maxSeenWallClockMs: now,
            activeAccountId: accountId
        )
        return BillingEntitlementReconciliation(
            accessState: deferDowngrade ? .proOfflineGrace : .free,
            updatedState: cleared,
            effectiveNowEpochMs: now,
            graceUntilEpochMs: nil,
            trialReminderAtEpochMs: nil,
            activeRideDowngradeDeferred: deferDowngrade,
            showOfflineRecheckBanner: false,
            showFoundingLifetimeOffer: showLifetimeOffer
        )
    }

    private func hasPersistedProEntitlement(_ state: BillingPersistedEntitlementState, now: Int64) -> Bool {
        if state.deferredDowngradePending { return true }
        if state.planType == .foundingLifetime { return true }
        guard state.planType.isRecurringOrTrial else { return false }
        guard let graceUntil = computeGraceUntil(
            paidThroughEpochMs: state.paidThroughEpochMs,
            lastVerifiedOnlineEpochMs: state.lastVerifiedOnlineEpochMs
        ) else { return false }
        return now <= graceUntil || !state.downgradeAppliedWhileIdle
    }
}

public final class LiveRevenueCatBillingAdapter: TraVerseBillingPort, CustomStringConvertible, @unchecked Sendable {
    private let sanitizedApiKey: String?
    private let sdkClient: RevenueCatSwiftSdkClient
    private let quotaStore: IosKeychainQuotaStore
    private let stateStore: BillingPersistedStateStore
    private let evaluator: IosEntitlementGraceEvaluator
    private let trialReminderScheduler: IosTrialReminderScheduler?
    private let storeKit2Verifier: StoreKit2LocalEntitlementVerifying?
    private let redactor: RedactorPort?
    private let onDiagnostic: (@Sendable (String) -> Void)?
    private let lock = NSLock()
    private var configured = false

    public init(
        apiKey: String? = IosRevenueCatApiKeyPolicy.resolveApiKey(),
        sdkClient: RevenueCatSwiftSdkClient = LiveRevenueCatSwiftSdkClient(),
        quotaStore: IosKeychainQuotaStore = IosKeychainQuotaStore(),
        stateStore: BillingPersistedStateStore = KeychainBillingStateStore(),
        evaluator: IosEntitlementGraceEvaluator = IosEntitlementGraceEvaluator(),
        trialReminderScheduler: IosTrialReminderScheduler? = nil,
        storeKit2Verifier: StoreKit2LocalEntitlementVerifying? = LiveStoreKit2LocalEntitlementVerifier(),
        redactor: RedactorPort? = nil,
        onDiagnostic: (@Sendable (String) -> Void)? = nil
    ) {
        self.sanitizedApiKey = IosRevenueCatApiKeyPolicy.sanitizeOrNull(apiKey)
        self.sdkClient = sdkClient
        self.quotaStore = quotaStore
        self.stateStore = stateStore
        self.evaluator = evaluator
        self.trialReminderScheduler = trialReminderScheduler
        self.storeKit2Verifier = storeKit2Verifier
        self.redactor = redactor
        self.onDiagnostic = onDiagnostic
        _ = configureIfKeyAvailable()
    }

    public var isConfigured: Bool {
        lock.withLock { configured }
    }

    public var anonymousAppUserId: String {
        quotaStore.getOrCreateAnonymousBillingUserId()
    }

    public var description: String {
        "LiveRevenueCatBillingAdapter(configured=\(isConfigured), apiKey=[REDACTED_SECRET])"
    }

    // INVARIANT: Never invoke Purchases.configure with an empty or placeholder API key (safe dev/CI Free fail-open).
    @discardableResult
    public func configureIfKeyAvailable() -> Bool {
        guard let key = sanitizedApiKey else { return false }
        return lock.withLock {
            if configured { return true }
            let appUserId = quotaStore.getOrCreateAnonymousBillingUserId()
            sdkClient.configure(apiKey: key, appUserId: appUserId, useStoreKit2: true)
            configured = sdkClient.isConfigured
            return configured
        }
    }

    public func fetchRemoteCustomerIdIfOnline() async -> String? {
        guard let snapshot = await fetchRemoteSnapshot(), snapshot.isOnlineVerification else {
            return nil
        }
        return snapshot.accountId
    }

    public func fetchRemoteSnapshot() async -> BillingRemoteSnapshot? {
        guard isConfigured else { return nil }
        return await sdkClient.fetchCustomerSnapshot()
    }

    public func fetchStorefront() async -> BillingStorefrontSnapshot {
        guard isConfigured else { return .offlineDefault }
        return await sdkClient.fetchStorefront()
    }

    public func purchase(sku: BillingSkuId) async -> BillingPurchaseResult {
        guard isConfigured else {
            return .failed("Billing SDK not configured")
        }
        let outcome = await sdkClient.purchase(sku: sku)
        switch outcome {
        case .purchased(let snapshot):
            _ = await reconcileAndPersist(remote: snapshot, isRideActive: false)
            return .purchased(snapshot)
        case .pending:
            let persisted = stateStore.loadEntitlementState()
            let existing = evaluator.reconcile(persisted: persisted, remote: nil, isRideActive: false)
            if !existing.accessState.hasProAccess {
                let pendingSnap = BillingRemoteSnapshot(
                    accountId: persisted.activeAccountId ?? anonymousAppUserId,
                    isOnlineVerification: true,
                    planType: .none,
                    isPending: true
                )
                _ = await reconcileAndPersist(remote: pendingSnap, isRideActive: false)
            }
            return .pending
        case .cancelled:
            return .cancelled
        case .failed(let message):
            let scrubbed = scrub(message)
            emitDiagnostic("RevenueCat iOS purchase failed: \(scrubbed)")
            return .failed(scrubbed)
        }
    }

    public func restorePurchases() async -> BillingPurchaseResult {
        guard isConfigured else {
            return .failed("Billing SDK not configured")
        }
        let outcome = await sdkClient.restorePurchases()
        switch outcome {
        case .purchased(let snapshot):
            _ = await reconcileAndPersist(remote: snapshot, isRideActive: false)
            return .purchased(snapshot)
        case .pending:
            return .pending
        case .cancelled:
            return .cancelled
        case .failed(let message):
            let scrubbed = scrub(message)
            emitDiagnostic("RevenueCat iOS restore failed: \(scrubbed)")
            return .failed(scrubbed)
        }
    }

    public func logOut() async -> BillingRemoteSnapshot? {
        let persisted = stateStore.loadEntitlementState()
        let cleared = evaluator.onAccountLogout(persisted: persisted)
        try? stateStore.saveEntitlementState(cleared)
        quotaStore.resetAnonymousBillingUserId()
        await trialReminderScheduler?.cancelTrialReminder()
        guard isConfigured else { return nil }
        return await sdkClient.logOut()
    }

    public func refreshAndReconcile(
        isRideActive: Bool = false,
        annualPriceDisplay: String? = nil
    ) async -> BillingEntitlementReconciliation {
        var remote = await fetchRemoteSnapshot()
        // If offline and persisted state is empty, inspect StoreKit 2 JWS local entitlements (never marks online verification).
        if remote == nil, let verifier = storeKit2Verifier {
            let localVerifiedIds = await verifier.verifiedOfflineProductIds()
            if localVerifiedIds.contains(BillingSkuId.foundingLifetime.rawValue) {
                var persisted = stateStore.loadEntitlementState()
                if persisted.planType == .none {
                    persisted.planType = .foundingLifetime
                    persisted.activeAccountId = persisted.activeAccountId ?? anonymousAppUserId
                    try? stateStore.saveEntitlementState(persisted)
                }
            }
            remote = nil
        }
        return await reconcileAndPersist(
            remote: remote,
            isRideActive: isRideActive,
            annualPriceDisplay: annualPriceDisplay
        )
    }

    public func reconcileAndPersist(
        remote: BillingRemoteSnapshot?,
        isRideActive: Bool,
        annualPriceDisplay: String? = nil
    ) async -> BillingEntitlementReconciliation {
        let persisted = stateStore.loadEntitlementState()
        let evaluation = evaluator.reconcile(
            persisted: persisted,
            remote: remote,
            isRideActive: isRideActive
        )
        try? stateStore.saveEntitlementState(evaluation.updatedState)
        await trialReminderScheduler?.syncWithEntitlement(
            accessState: evaluation.accessState,
            trialReminderAtEpochMs: evaluation.trialReminderAtEpochMs,
            annualPriceDisplay: annualPriceDisplay
        )
        return evaluation
    }

    public func syncTrialReminder(
        accessState: BillingAccessState,
        trialReminderAtEpochMs: Int64?,
        annualPriceDisplay: String? = nil
    ) async {
        await trialReminderScheduler?.syncWithEntitlement(
            accessState: accessState,
            trialReminderAtEpochMs: trialReminderAtEpochMs,
            annualPriceDisplay: annualPriceDisplay
        )
    }

    public func loadPersistedState() -> BillingPersistedEntitlementState {
        stateStore.loadEntitlementState()
    }

    public func savePersistedState(_ state: BillingPersistedEntitlementState) throws {
        try stateStore.saveEntitlementState(state)
    }

    private func scrub(_ raw: String) -> String {
        let base = redactor?.redactMessage(raw) ?? raw
        if let key = sanitizedApiKey, !key.isEmpty {
            return base.replacingOccurrences(of: key, with: "[REDACTED_SECRET]")
        }
        return base
    }

    private func emitDiagnostic(_ message: String) {
        onDiagnostic?(scrub(message))
    }
}
