import Foundation

#if canImport(TraVersePresentationCore)
import TraVersePresentationCore
#endif

public protocol ClearableViewModelPort: AnyObject, Sendable {
    var screenIdentifier: String { get }
    var isCleared: Bool { get }
    func clear()
}

public protocol AtlasMapScreenPort: ClearableViewModelPort {
    var unlockedHexCount: Int { get }
    func refreshTerritory(mainHexes: Set<UInt64>, healthKitHexes: Set<UInt64>)
}

public protocol ActiveRideHudScreenPort: ClearableViewModelPort {
    var isRecording: Bool { get }
    func startRide(rideId: String) throws
    func finishRide() -> String?
}

public protocol PostRideSummaryScreenPort: ClearableViewModelPort {
    var loadedRideId: String? { get }
    var isSocialShareAllowed: Bool { get }
    func loadRide(rideId: String, isHealthKitOrigin: Bool)
}

public protocol BulkImportScreenPort: ClearableViewModelPort {
    var importedRideCount: Int { get }
    func recordImportedRide(rideId: String)
}

public protocol PrivacyZoneScreenPort: ClearableViewModelPort {
    var zoneCount: Int { get }
    func addPrivacyZone(name: String, radiusMeters: Double) -> Bool
}

public protocol BikeGarageScreenPort: ClearableViewModelPort {
    var bikeNames: [String] { get }
    func addBike(name: String)
}

public protocol PaywallScreenPort: ClearableViewModelPort {
    var currentAccessState: EntitlementAccessState { get }
    func refreshEntitlement(nowEpochMs: Int64, isRideActive: Bool) -> EntitlementAccessState
}

public final class InMemoryMainAtlasStore: @unchecked Sendable {
    private let lock = NSLock()
    private var mainRideHexes: [String: Set<UInt64>] = [:]

    public init() {}

    public var mainRideCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return mainRideHexes.count
    }

    public var unlockedMainHexes: Set<UInt64> {
        lock.lock()
        defer { lock.unlock() }
        return mainRideHexes.values.reduce(into: Set<UInt64>()) { $0.formUnion($1) }
    }

    public func saveMainRide(rideId: String, hexes: Set<UInt64>) {
        lock.lock()
        mainRideHexes[rideId] = hexes
        lock.unlock()
    }
}

public final class AtlasMapCoordinator: AtlasMapScreenPort, @unchecked Sendable {
    public let screenIdentifier = "AtlasMapViewModel"
    private let lock = NSLock()
    private var mergedHexes: Set<UInt64> = []
    private var cleared = false

    public init() {}

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var unlockedHexCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return mergedHexes.count
    }

    public func refreshTerritory(mainHexes: Set<UInt64>, healthKitHexes: Set<UInt64>) {
        lock.lock()
        defer { lock.unlock() }
        guard !cleared else { return }
        mergedHexes = mainHexes.union(healthKitHexes)
    }

    public func clear() {
        lock.lock()
        cleared = true
        mergedHexes.removeAll()
        lock.unlock()
    }
}

public final class ActiveRideHudCoordinator: ActiveRideHudScreenPort, @unchecked Sendable {
    public let screenIdentifier = "ActiveRideHudViewModel"
    private let locationSession: LocationSessionPort
    private let lock = NSLock()
    private var activeRideId: String?
    private var cleared = false

    public init(locationSession: LocationSessionPort) {
        self.locationSession = locationSession
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var isRecording: Bool {
        lock.lock()
        defer { lock.unlock() }
        return activeRideId != nil && !cleared
    }

    public func startRide(rideId: String) throws {
        lock.lock()
        let isAlreadyCleared = cleared
        lock.unlock()
        guard !isAlreadyCleared else { return }
        try locationSession.startBackgroundSession(rideId: rideId)
        lock.lock()
        activeRideId = rideId
        lock.unlock()
    }

    public func finishRide() -> String? {
        lock.lock()
        let finished = activeRideId
        activeRideId = nil
        lock.unlock()
        if finished != nil {
            locationSession.stopBackgroundSession()
        }
        return finished
    }

    public func clear() {
        lock.lock()
        cleared = true
        activeRideId = nil
        lock.unlock()
        locationSession.stopBackgroundSession()
    }
}

public final class PostRideSummaryCoordinator: PostRideSummaryScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PostRideSummaryViewModel"
    private let lock = NSLock()
    private var rideId: String?
    private var shareEligible = false
    private var cleared = false

    public init() {}

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var loadedRideId: String? {
        lock.lock()
        defer { lock.unlock() }
        return rideId
    }

    public var isSocialShareAllowed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return shareEligible
    }

    public func loadRide(rideId: String, isHealthKitOrigin: Bool) {
        lock.lock()
        defer { lock.unlock() }
        guard !cleared else { return }
        self.rideId = rideId
        // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT Rides are never socially shareable.
        self.shareEligible = !isHealthKitOrigin
    }

    public func clear() {
        lock.lock()
        cleared = true
        rideId = nil
        shareEligible = false
        lock.unlock()
    }
}

public final class BulkImportCoordinator: BulkImportScreenPort, @unchecked Sendable {
    public let screenIdentifier = "BulkImportViewModel"
    private let lock = NSLock()
    private var importedIds: Set<String> = []
    private var cleared = false

    public init() {}

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var importedRideCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return importedIds.count
    }

    public func recordImportedRide(rideId: String) {
        lock.lock()
        defer { lock.unlock() }
        guard !cleared, !rideId.isEmpty else { return }
        importedIds.insert(rideId)
    }

    public func clear() {
        lock.lock()
        cleared = true
        importedIds.removeAll()
        lock.unlock()
    }
}

public final class PrivacyZoneCoordinator: PrivacyZoneScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PrivacyZoneViewModel"
    private let lock = NSLock()
    private var zones: [(String, Double)] = []
    private var cleared = false

    public init() {}

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var zoneCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return zones.count
    }

    public func addPrivacyZone(name: String, radiusMeters: Double) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard !cleared, !name.trimmingCharacters(in: .whitespaces).isEmpty, radiusMeters >= 500.0 else {
            return false
        }
        zones.append((name, radiusMeters))
        return true
    }

    public func clear() {
        lock.lock()
        cleared = true
        zones.removeAll()
        lock.unlock()
    }
}

public final class BikeGarageCoordinator: BikeGarageScreenPort, @unchecked Sendable {
    public let screenIdentifier = "BikeGarageViewModel"
    private let lock = NSLock()
    private var names: [String] = []
    private var cleared = false

    public init() {}

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var bikeNames: [String] {
        lock.lock()
        defer { lock.unlock() }
        return names
    }

    public func addBike(name: String) {
        lock.lock()
        defer { lock.unlock() }
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard !cleared, !trimmed.isEmpty else { return }
        names.append(trimmed)
    }

    public func clear() {
        lock.lock()
        cleared = true
        names.removeAll()
        lock.unlock()
    }
}

public final class PaywallCoordinator: PaywallScreenPort, @unchecked Sendable {
    public let screenIdentifier = "PaywallViewModel"
    private let entitlements: RevenueCatEntitlementPort
    private let lock = NSLock()
    private var accessState: EntitlementAccessState = .free
    private var cleared = false

    public init(entitlements: RevenueCatEntitlementPort) {
        self.entitlements = entitlements
    }

    public var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    public var currentAccessState: EntitlementAccessState {
        lock.lock()
        defer { lock.unlock() }
        return accessState
    }

    public func refreshEntitlement(nowEpochMs: Int64, isRideActive: Bool) -> EntitlementAccessState {
        let evaluated = entitlements.evaluateOfflineSafe(nowEpochMs: nowEpochMs, isRideActive: isRideActive)
        lock.lock()
        defer { lock.unlock() }
        guard !cleared else { return accessState }
        accessState = evaluated.accessState
        return accessState
    }

    public func clear() {
        lock.lock()
        cleared = true
        lock.unlock()
    }
}
