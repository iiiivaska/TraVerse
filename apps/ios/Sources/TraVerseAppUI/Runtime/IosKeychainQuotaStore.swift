import Foundation
import Security
import TraVerseAppCore

public protocol KeychainBackingStore: Sendable {
    func read(service: String, account: String) -> Data?
    func write(_ data: Data, service: String, account: String) throws
    func delete(service: String, account: String) throws
}

public enum KeychainBackingError: Error, Equatable, Sendable {
    case unhandledStatus(Int32)
}

// INVARIANT: ADR-004 §2.3 — Persist Free quota high-water clock and counters in device-only iOS Keychain so they survive app reinstall without syncing to iCloud.
public final class SecurityKeychainBackingStore: KeychainBackingStore, Sendable {
    public init() {}

    public func read(service: String, account: String) -> Data? {
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
            kSecReturnData: true,
            kSecMatchLimit: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess else { return nil }
        return result as? Data
    }

    public func write(_ data: Data, service: String, account: String) throws {
        let baseQuery: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
        ]
        let attributes: [CFString: Any] = [
            kSecValueData: data,
            kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let updateStatus = SecItemUpdate(baseQuery as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return
        }
        if updateStatus != errSecItemNotFound {
            throw KeychainBackingError.unhandledStatus(updateStatus)
        }
        var addQuery = baseQuery
        addQuery[kSecValueData] = data
        addQuery[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
        guard addStatus == errSecSuccess else {
            throw KeychainBackingError.unhandledStatus(addStatus)
        }
    }

    public func delete(service: String, account: String) throws {
        let query: [CFString: Any] = [
            kSecClass: kSecClassGenericPassword,
            kSecAttrService: service,
            kSecAttrAccount: account,
        ]
        let status = SecItemDelete(query as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw KeychainBackingError.unhandledStatus(status)
        }
    }
}

public final class InMemoryKeychainBackingStore: KeychainBackingStore, @unchecked Sendable {
    private let lock = NSLock()
    private var entries: [String: Data] = [:]

    public init() {}

    public func read(service: String, account: String) -> Data? {
        lock.withLock { entries["\(service)::\(account)"] }
    }

    public func write(_ data: Data, service: String, account: String) throws {
        lock.withLock { entries["\(service)::\(account)"] = data }
    }

    public func delete(service: String, account: String) throws {
        lock.withLock { _ = entries.removeValue(forKey: "\(service)::\(account)") }
    }
}

public final class IosKeychainQuotaStore: @unchecked Sendable {
    public static let defaultService = "com.traverse.app.quotas"
    public static let quotaAccount = "free_quota_state_v1"
    public static let anonymousUserIdAccount = "anonymous_billing_user_id_v1"

    public static let dayMs: Int64 = 24 * 60 * 60 * 1_000
    public static let questQuotaWindowMs: Int64 = 30 * dayMs
    public static let homePackSwitchCooldownMs: Int64 = 30 * dayMs
    public static let freeSmartQuestsPerMonth: Int = 3

    private let backing: KeychainBackingStore
    private let service: String
    private let clock: @Sendable () -> Int64
    private let lock = NSLock()
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    public init(
        backing: KeychainBackingStore = SecurityKeychainBackingStore(),
        service: String = IosKeychainQuotaStore.defaultService,
        clock: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000.0) }
    ) {
        self.backing = backing
        self.service = service
        self.clock = clock
    }

    public func loadQuotaState() -> KeychainQuotaState {
        lock.withLock { loadLocked() }
    }

    public func saveQuotaState(_ state: KeychainQuotaState) throws {
        try lock.withLock { try saveLocked(state) }
    }

    // INVARIANT: ADR-004 §2.3 — High-water-mark wall clock ratchets monotonically so clock rollback never refunds quotas.
    public func effectiveNow(maxSeenWallClockMs: Int64? = nil) -> Int64 {
        let rawNow = max(0, clock())
        let floorClock = maxSeenWallClockMs ?? loadQuotaState().maxSeenWallClockMs
        return max(rawNow, floorClock)
    }

    public func remainingFreeSmartQuests() -> Int {
        lock.withLock {
            let state = loadLocked()
            let now = max(max(0, clock()), state.maxSeenWallClockMs)
            let used = countActiveQuestUsages(state.smartQuestUsageEpochMs, now: now)
            return max(0, Self.freeSmartQuestsPerMonth - used)
        }
    }

    public func canGenerateQuest(
        accessState: BillingAccessState,
        targetRegionPackId: String,
        isOnboardingFirstQuest: Bool = false
    ) -> QuotaQuestDecision {
        lock.withLock {
            let state = loadLocked()
            if accessState.hasProAccess {
                return .allowed(consumesMonthlyQuota: false)
            }
            if isOnboardingFirstQuest && !state.onboardingFirstQuestUsed {
                return .allowed(consumesMonthlyQuota: false)
            }
            if let homePack = state.homeRegionPackId, homePack != targetRegionPackId {
                return .deniedOutsideHomePack
            }
            let now = max(max(0, clock()), state.maxSeenWallClockMs)
            let used = countActiveQuestUsages(state.smartQuestUsageEpochMs, now: now)
            return used < Self.freeSmartQuestsPerMonth
                ? .allowed(consumesMonthlyQuota: true)
                : .deniedMonthlyLimitExceeded
        }
    }

    // INVARIANT: ADR-004 §2.3 — First onboarding Quest is excluded from monthly limit and failed generations never decrement quota.
    @discardableResult
    public func recordQuestGenerationResult(
        isOnboardingFirstQuest: Bool,
        succeeded: Bool
    ) throws -> KeychainQuotaState {
        try lock.withLock {
            var state = loadLocked()
            let now = max(max(0, clock()), state.maxSeenWallClockMs)
            state.maxSeenWallClockMs = now

            if succeeded {
                if isOnboardingFirstQuest && !state.onboardingFirstQuestUsed {
                    state.onboardingFirstQuestUsed = true
                } else {
                    let active = pruneExpiredQuestUsages(state.smartQuestUsageEpochMs, now: now)
                    state.smartQuestUsageEpochMs = active + [now]
                }
            }
            try saveLocked(state)
            return state
        }
    }

    @discardableResult
    public func switchHomeRegionPack(
        accessState: BillingAccessState,
        newPackId: String
    ) throws -> QuotaHomePackSwitchOutcome {
        let trimmed = newPackId.trimmingCharacters(in: .whitespacesAndNewlines)
        precondition(!trimmed.isEmpty, "newPackId must not be blank")

        return try lock.withLock {
            var state = loadLocked()
            let now = max(max(0, clock()), state.maxSeenWallClockMs)
            state.maxSeenWallClockMs = now

            if state.homeRegionPackId == trimmed {
                try saveLocked(state)
                return .switched(state)
            }
            if state.homeRegionPackId == nil || accessState.hasProAccess {
                let hadPreviousHome = state.homeRegionPackId != nil
                state.homeRegionPackId = trimmed
                if hadPreviousHome {
                    state.lastHomePackSwitchEpochMs = now
                }
                try saveLocked(state)
                return .switched(state)
            }

            if let lastSwitch = state.lastHomePackSwitchEpochMs {
                let elapsed = now - lastSwitch
                if elapsed < Self.homePackSwitchCooldownMs {
                    try saveLocked(state)
                    return .cooldownActive(state: state, remainingMs: Self.homePackSwitchCooldownMs - elapsed)
                }
            }

            state.homeRegionPackId = trimmed
            state.lastHomePackSwitchEpochMs = now
            try saveLocked(state)
            return .switched(state)
        }
    }

    public func getOrCreateAnonymousBillingUserId() -> String {
        lock.withLock {
            if let raw = backing.read(service: service, account: Self.anonymousUserIdAccount),
               let decoded = String(data: raw, encoding: .utf8),
               IosRevenueCatApiKeyPolicy.isValidAnonymousAppUserId(decoded) {
                return decoded
            }
            let generated = TraVerseUuidV7Generator.generate(timestampMs: max(0, clock()))
            try? backing.write(Data(generated.utf8), service: service, account: Self.anonymousUserIdAccount)
            return generated
        }
    }

    @discardableResult
    public func resetAnonymousBillingUserId() -> String {
        lock.withLock {
            let generated = TraVerseUuidV7Generator.generate(timestampMs: max(0, clock()))
            try? backing.write(Data(generated.utf8), service: service, account: Self.anonymousUserIdAccount)
            return generated
        }
    }

    private func loadLocked() -> KeychainQuotaState {
        guard let raw = backing.read(service: service, account: Self.quotaAccount),
              let decoded = try? decoder.decode(KeychainQuotaState.self, from: raw) else {
            return KeychainQuotaState()
        }
        return decoded
    }

    private func saveLocked(_ state: KeychainQuotaState) throws {
        var ratcheted = state
        ratcheted.maxSeenWallClockMs = max(ratcheted.maxSeenWallClockMs, loadLocked().maxSeenWallClockMs)
        let data = try encoder.encode(ratcheted)
        try backing.write(data, service: service, account: Self.quotaAccount)
    }

    private func countActiveQuestUsages(_ usages: [Int64], now: Int64) -> Int {
        let windowStart = now - Self.questQuotaWindowMs
        return usages.filter { $0 > windowStart && $0 <= now }.count
    }

    private func pruneExpiredQuestUsages(_ usages: [Int64], now: Int64) -> [Int64] {
        let windowStart = now - Self.questQuotaWindowMs
        return usages.filter { $0 > windowStart && $0 <= now }
    }
}
