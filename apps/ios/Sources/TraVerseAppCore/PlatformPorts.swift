import Foundation

public enum LocationAuthorizationStatus: Equatable, Sendable {
    case notDetermined
    case authorizedWhenInUse
    case authorizedAlways
    case denied
    case restricted
}

public protocol LocationSessionPort: Sendable {
    var authorizationStatus: LocationAuthorizationStatus { get }
    func startBackgroundSession(rideId: String) throws
    func stopBackgroundSession()
}

public protocol HealthKitPort: Sendable {
    func purgeAllHealthKitData()
}

public protocol RevenueCatEntitlementPort: Sendable {
    // INVARIANT: ADR-004 14d offline grace — offline/unconfigured checks must fail open by returning nil snapshot.
    func fetchRemoteCustomerIdIfOnline() async -> String?
}

public protocol RedactorPort: Sendable {
    func redactMessage(_ raw: String) -> String
}

public enum BillingSkuId: String, CaseIterable, Codable, Equatable, Hashable, Sendable {
    case proAnnual = "traverse_pro_annual"
    case proMonthly = "traverse_pro_monthly"
    case foundingLifetime = "traverse_founding_lifetime"
}

public enum BillingPlanKind: String, Codable, Equatable, Hashable, Sendable {
    case none
    case proMonthly
    case proAnnual
    case proTrialAnnual
    case foundingLifetime

    public var isRecurringOrTrial: Bool {
        switch self {
        case .proMonthly, .proAnnual, .proTrialAnnual:
            return true
        case .none, .foundingLifetime:
            return false
        }
    }
}

public enum BillingAccessState: String, Codable, Equatable, Hashable, Sendable {
    case free
    case proTrial
    case proActive
    case proOfflineGrace
    case proLifetime
    case pendingUi

    public var hasProAccess: Bool {
        switch self {
        case .proTrial, .proActive, .proOfflineGrace, .proLifetime:
            return true
        case .free, .pendingUi:
            return false
        }
    }
}

public struct BillingPersistedEntitlementState: Codable, Equatable, Sendable, CustomStringConvertible {
    public var planType: BillingPlanKind
    public var paidThroughEpochMs: Int64?
    public var lastVerifiedOnlineEpochMs: Int64?
    public var trialEndsAtEpochMs: Int64?
    public var isPendingPurchase: Bool
    public var deferredDowngradePending: Bool
    public var downgradeAppliedWhileIdle: Bool
    public var maxSeenWallClockMs: Int64
    public var activeAccountId: String?

    public init(
        planType: BillingPlanKind = .none,
        paidThroughEpochMs: Int64? = nil,
        lastVerifiedOnlineEpochMs: Int64? = nil,
        trialEndsAtEpochMs: Int64? = nil,
        isPendingPurchase: Bool = false,
        deferredDowngradePending: Bool = false,
        downgradeAppliedWhileIdle: Bool = false,
        maxSeenWallClockMs: Int64 = 0,
        activeAccountId: String? = nil
    ) {
        self.planType = planType
        self.paidThroughEpochMs = paidThroughEpochMs
        self.lastVerifiedOnlineEpochMs = lastVerifiedOnlineEpochMs
        self.trialEndsAtEpochMs = trialEndsAtEpochMs
        self.isPendingPurchase = isPendingPurchase
        self.deferredDowngradePending = deferredDowngradePending
        self.downgradeAppliedWhileIdle = downgradeAppliedWhileIdle
        self.maxSeenWallClockMs = max(0, maxSeenWallClockMs)
        self.activeAccountId = activeAccountId
    }

    public var description: String { "BillingPersistedEntitlementState(<redacted>)" }
}

public struct BillingRemoteSnapshot: Equatable, Sendable, CustomStringConvertible {
    public let accountId: String
    public let isOnlineVerification: Bool
    public let planType: BillingPlanKind
    public let paidThroughEpochMs: Int64?
    public let trialEndsAtEpochMs: Int64?
    public let isPending: Bool
    public let isRevokedOrRefunded: Bool
    public let foundingLifetimeOfferEnabled: Bool

    public init(
        accountId: String,
        isOnlineVerification: Bool,
        planType: BillingPlanKind,
        paidThroughEpochMs: Int64? = nil,
        trialEndsAtEpochMs: Int64? = nil,
        isPending: Bool = false,
        isRevokedOrRefunded: Bool = false,
        foundingLifetimeOfferEnabled: Bool = false
    ) {
        self.accountId = accountId
        self.isOnlineVerification = isOnlineVerification
        self.planType = planType
        self.paidThroughEpochMs = paidThroughEpochMs
        self.trialEndsAtEpochMs = trialEndsAtEpochMs
        self.isPending = isPending
        self.isRevokedOrRefunded = isRevokedOrRefunded
        self.foundingLifetimeOfferEnabled = foundingLifetimeOfferEnabled
    }

    public var description: String { "BillingRemoteSnapshot(<redacted>)" }
}

public struct BillingLocalizedOfferingPrice: Equatable, Sendable {
    public let sku: BillingSkuId
    public let formattedPrice: String
    public let currencyCode: String?
    public let freeTrialDays: Int

    public init(
        sku: BillingSkuId,
        formattedPrice: String,
        currencyCode: String? = nil,
        freeTrialDays: Int = 0
    ) {
        self.sku = sku
        self.formattedPrice = formattedPrice
        self.currencyCode = currencyCode
        self.freeTrialDays = max(0, freeTrialDays)
    }
}

public struct BillingStorefrontSnapshot: Equatable, Sendable {
    public let prices: [BillingSkuId: BillingLocalizedOfferingPrice]
    public let isFromOnlineOfferings: Bool
    public let foundingLifetimeOfferEnabled: Bool

    public init(
        prices: [BillingSkuId: BillingLocalizedOfferingPrice] = [:],
        isFromOnlineOfferings: Bool = false,
        foundingLifetimeOfferEnabled: Bool = false
    ) {
        self.prices = prices
        self.isFromOnlineOfferings = isFromOnlineOfferings
        self.foundingLifetimeOfferEnabled = foundingLifetimeOfferEnabled
    }

    // INVARIANT: ADR-004 §2.1 — Founding Lifetime is strictly remote-gated and default-closed offline.
    public var effectiveFoundingLifetimeOfferEnabled: Bool {
        isFromOnlineOfferings && foundingLifetimeOfferEnabled
    }

    public func formattedPrice(for sku: BillingSkuId, fallback: String) -> String {
        guard let value = prices[sku]?.formattedPrice, !value.isEmpty else {
            return fallback
        }
        return value
    }

    public static let offlineDefault = BillingStorefrontSnapshot()
}

public enum BillingPurchaseResult: Equatable, Sendable {
    case purchased(BillingRemoteSnapshot)
    case pending
    case cancelled
    case failed(String)
}

public struct BillingEntitlementReconciliation: Equatable, Sendable {
    public let accessState: BillingAccessState
    public let updatedState: BillingPersistedEntitlementState
    public let effectiveNowEpochMs: Int64
    public let graceUntilEpochMs: Int64?
    public let trialReminderAtEpochMs: Int64?
    public let activeRideDowngradeDeferred: Bool
    public let showOfflineRecheckBanner: Bool
    public let showFoundingLifetimeOffer: Bool

    public init(
        accessState: BillingAccessState,
        updatedState: BillingPersistedEntitlementState,
        effectiveNowEpochMs: Int64,
        graceUntilEpochMs: Int64?,
        trialReminderAtEpochMs: Int64?,
        activeRideDowngradeDeferred: Bool,
        showOfflineRecheckBanner: Bool,
        showFoundingLifetimeOffer: Bool
    ) {
        self.accessState = accessState
        self.updatedState = updatedState
        self.effectiveNowEpochMs = effectiveNowEpochMs
        self.graceUntilEpochMs = graceUntilEpochMs
        self.trialReminderAtEpochMs = trialReminderAtEpochMs
        self.activeRideDowngradeDeferred = activeRideDowngradeDeferred
        self.showOfflineRecheckBanner = showOfflineRecheckBanner
        self.showFoundingLifetimeOffer = showFoundingLifetimeOffer
    }
}

public struct KeychainQuotaState: Codable, Equatable, Sendable, CustomStringConvertible {
    public var onboardingFirstQuestUsed: Bool
    public var smartQuestUsageEpochMs: [Int64]
    public var homeRegionPackId: String?
    public var lastHomePackSwitchEpochMs: Int64?
    public var maxSeenWallClockMs: Int64

    public init(
        onboardingFirstQuestUsed: Bool = false,
        smartQuestUsageEpochMs: [Int64] = [],
        homeRegionPackId: String? = nil,
        lastHomePackSwitchEpochMs: Int64? = nil,
        maxSeenWallClockMs: Int64 = 0
    ) {
        self.onboardingFirstQuestUsed = onboardingFirstQuestUsed
        self.smartQuestUsageEpochMs = smartQuestUsageEpochMs
        self.homeRegionPackId = homeRegionPackId
        self.lastHomePackSwitchEpochMs = lastHomePackSwitchEpochMs
        self.maxSeenWallClockMs = max(0, maxSeenWallClockMs)
    }

    public var description: String { "KeychainQuotaState(<redacted>)" }
}

public enum QuotaQuestDecision: Equatable, Sendable {
    case allowed(consumesMonthlyQuota: Bool)
    case deniedOutsideHomePack
    case deniedMonthlyLimitExceeded
}

public enum QuotaHomePackSwitchOutcome: Equatable, Sendable {
    case switched(KeychainQuotaState)
    case cooldownActive(state: KeychainQuotaState, remainingMs: Int64)
}

public protocol TrialReminderSchedulingPort: Sendable {
    @discardableResult
    func scheduleDay11Reminder(triggerAtEpochMs: Int64, annualPriceDisplay: String?) async -> Bool
    func cancelTrialReminder() async
}

public protocol TraVerseBillingPort: RevenueCatEntitlementPort {
    var isConfigured: Bool { get }
    var anonymousAppUserId: String { get }
    func fetchRemoteSnapshot() async -> BillingRemoteSnapshot?
    func fetchStorefront() async -> BillingStorefrontSnapshot
    func purchase(sku: BillingSkuId) async -> BillingPurchaseResult
    func restorePurchases() async -> BillingPurchaseResult
    func logOut() async -> BillingRemoteSnapshot?
    func refreshAndReconcile(
        isRideActive: Bool,
        annualPriceDisplay: String?
    ) async -> BillingEntitlementReconciliation
    func syncTrialReminder(
        accessState: BillingAccessState,
        trialReminderAtEpochMs: Int64?,
        annualPriceDisplay: String?
    ) async
}
