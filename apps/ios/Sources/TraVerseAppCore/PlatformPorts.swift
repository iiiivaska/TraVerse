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
    var storedHealthKitRideCount: Int { get }
    func importCyclingWorkout(externalId: String, unlockedHexes: Set<UInt64>)
    func purgeAllHealthKitData()
}

public enum EntitlementAccessState: Equatable, Sendable {
    case free
    case proActive
    case proOfflineGrace
    case proLifetime
}

public struct EntitlementSnapshot: Equatable, Sendable {
    public let accessState: EntitlementAccessState
    public let lastVerifiedOnlineEpochMs: Int64?
    public let paidThroughEpochMs: Int64?

    public init(
        accessState: EntitlementAccessState,
        lastVerifiedOnlineEpochMs: Int64?,
        paidThroughEpochMs: Int64?
    ) {
        self.accessState = accessState
        self.lastVerifiedOnlineEpochMs = lastVerifiedOnlineEpochMs
        self.paidThroughEpochMs = paidThroughEpochMs
    }
}

public protocol RevenueCatEntitlementPort: Sendable {
    // INVARIANT: ADR-004 14d offline grace — offline/unconfigured checks must fail open inside grace window.
    func evaluateOfflineSafe(nowEpochMs: Int64, isRideActive: Bool) -> EntitlementSnapshot
}

public protocol RedactorPort: Sendable {
    func redactMessage(_ raw: String) -> String
}

public final class DefaultLocationSessionPort: LocationSessionPort, @unchecked Sendable {
    private let lock = NSLock()
    private var status: LocationAuthorizationStatus
    private var activeRideId: String?

    public init(authorizationStatus: LocationAuthorizationStatus = .authorizedAlways) {
        self.status = authorizationStatus
    }

    public var authorizationStatus: LocationAuthorizationStatus {
        lock.lock()
        defer { lock.unlock() }
        return status
    }

    public var currentActiveRideId: String? {
        lock.lock()
        defer { lock.unlock() }
        return activeRideId
    }

    public func startBackgroundSession(rideId: String) throws {
        lock.lock()
        defer { lock.unlock() }
        activeRideId = rideId
    }

    public func stopBackgroundSession() {
        lock.lock()
        activeRideId = nil
        lock.unlock()
    }
}

public final class IsolatedHealthKitPort: HealthKitPort, @unchecked Sendable {
    private let lock = NSLock()
    private var workoutsById: [String: Set<UInt64>] = [:]

    public init() {}

    public var storedHealthKitRideCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return workoutsById.count
    }

    public var unlockedHealthKitHexes: Set<UInt64> {
        lock.lock()
        defer { lock.unlock() }
        return workoutsById.values.reduce(into: Set<UInt64>()) { $0.formUnion($1) }
    }

    public func importCyclingWorkout(externalId: String, unlockedHexes: Set<UInt64>) {
        guard !externalId.isEmpty else { return }
        lock.lock()
        workoutsById[externalId] = unlockedHexes
        lock.unlock()
    }

    public func purgeAllHealthKitData() {
        lock.lock()
        workoutsById.removeAll()
        lock.unlock()
    }
}

public final class FailOpenRevenueCatPort: RevenueCatEntitlementPort, @unchecked Sendable {
    public static let offlineGraceDurationMs: Int64 = 14 * 24 * 60 * 60 * 1_000

    private let lock = NSLock()
    private var lastVerifiedOnlineEpochMs: Int64?
    private var paidThroughEpochMs: Int64?
    private var isLifetime: Bool

    public init(
        lastVerifiedOnlineEpochMs: Int64? = nil,
        paidThroughEpochMs: Int64? = nil,
        isLifetime: Bool = false
    ) {
        self.lastVerifiedOnlineEpochMs = lastVerifiedOnlineEpochMs
        self.paidThroughEpochMs = paidThroughEpochMs
        self.isLifetime = isLifetime
    }

    public func evaluateOfflineSafe(nowEpochMs: Int64, isRideActive: Bool) -> EntitlementSnapshot {
        lock.lock()
        let verified = lastVerifiedOnlineEpochMs
        let paidThrough = paidThroughEpochMs
        let lifetime = isLifetime
        lock.unlock()

        if lifetime {
            return EntitlementSnapshot(
                accessState: .proLifetime,
                lastVerifiedOnlineEpochMs: verified,
                paidThroughEpochMs: nil
            )
        }
        let graceCandidate = verified.map { $0 + Self.offlineGraceDurationMs }
        let graceUntil: Int64? = switch (paidThrough, graceCandidate) {
        case let (.some(a), .some(b)): max(a, b)
        case let (.some(a), .none): a
        case let (.none, .some(b)): b
        case (.none, .none): nil
        }
        if let until = graceUntil, nowEpochMs <= until || isRideActive {
            return EntitlementSnapshot(
                accessState: .proOfflineGrace,
                lastVerifiedOnlineEpochMs: verified,
                paidThroughEpochMs: paidThrough
            )
        }
        return EntitlementSnapshot(
            accessState: .free,
            lastVerifiedOnlineEpochMs: verified,
            paidThroughEpochMs: paidThrough
        )
    }
}

public struct DefaultRedactorPort: RedactorPort {
    public init() {}

    public func redactMessage(_ raw: String) -> String {
        var out = raw
        for sensitive in ["hk.sqlite", "healthkit", "HealthKit"] {
            out = out.replacingOccurrences(of: sensitive, with: "[REDACTED_HEALTHKIT_PHI]")
        }
        return out
    }
}
