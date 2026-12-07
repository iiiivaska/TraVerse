import Foundation
@testable import TraVerseAppCore

final class FakeNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    private let snapshot: NativeCoreABISnapshot
    private var closed = false

    init(
        snapshot: NativeCoreABISnapshot = NativeCoreABISnapshot(
            recAbiVersion: NativeCoreABISnapshot.expectedRecAbiVersion,
            recH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor,
            routeAbiVersion: NativeCoreABISnapshot.expectedRouteAbiVersion,
            fogAbiVersion: NativeCoreABISnapshot.expectedFogAbiVersion,
            fogH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor
        )
    ) {
        self.snapshot = snapshot
    }

    var isClosed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return closed
    }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        lock.lock()
        defer { lock.unlock() }
        if closed {
            throw NativeCoreBridgeError.bridgeClosed
        }
        return snapshot
    }

    func close() {
        lock.lock()
        closed = true
        lock.unlock()
    }
}

final class SpyLocationSessionPort: LocationSessionPort, @unchecked Sendable {
    private let lock = NSLock()
    let authorizationStatus: LocationAuthorizationStatus = .authorizedAlways
    private var activeRideId: String?
    private var stopCount = 0

    var stopCallCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return stopCount
    }

    func startBackgroundSession(rideId: String) throws {
        lock.lock()
        activeRideId = rideId
        lock.unlock()
    }

    func stopBackgroundSession() {
        lock.lock()
        activeRideId = nil
        stopCount += 1
        lock.unlock()
    }
}

final class SpyHealthKitPort: HealthKitPort, @unchecked Sendable {
    private let lock = NSLock()
    private var purged = false

    var didPurge: Bool {
        lock.lock()
        defer { lock.unlock() }
        return purged
    }

    func purgeAllHealthKitData() {
        lock.lock()
        purged = true
        lock.unlock()
    }
}

struct StubOfflineRevenueCatPort: RevenueCatEntitlementPort {
    func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
}

struct StubRedactorPort: RedactorPort {
    func redactMessage(_ raw: String) -> String {
        raw.replacingOccurrences(of: "hk.sqlite", with: "[REDACTED_HEALTHKIT_PHI]")
    }
}

final class SpyAtlasMapScreenPort: AtlasMapScreenPort, @unchecked Sendable {
    let screenIdentifier = "AtlasMapViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var loadCalls = 0
    private(set) var refreshCalls = 0
    private(set) var clearRouteCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func loadAtlas() { lock.lock(); loadCalls += 1; lock.unlock() }
    func refreshTerritory() { lock.lock(); refreshCalls += 1; lock.unlock() }
    func clearRoute() { lock.lock(); clearRouteCalls += 1; lock.unlock() }
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyActiveRideHudScreenPort: ActiveRideHudScreenPort, @unchecked Sendable {
    let screenIdentifier = "ActiveRideHudViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var finishCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func pauseRide() {}
    func resumeRide() {}
    func finishRide() { lock.lock(); finishCalls += 1; lock.unlock() }
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyPostRideSummaryScreenPort: PostRideSummaryScreenPort, @unchecked Sendable {
    let screenIdentifier = "PostRideSummaryViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var confirmCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func confirmExport() { lock.lock(); confirmCalls += 1; lock.unlock() }
    func clearExportPreview() {}
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyBulkImportScreenPort: BulkImportScreenPort, @unchecked Sendable {
    let screenIdentifier = "BulkImportViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var cancelCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func cancelImport() { lock.lock(); cancelCalls += 1; lock.unlock() }
    func reset() {}
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyPrivacyZoneScreenPort: PrivacyZoneScreenPort, @unchecked Sendable {
    let screenIdentifier = "PrivacyZoneViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var loadCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func loadZones() { lock.lock(); loadCalls += 1; lock.unlock() }
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyBikeGarageScreenPort: BikeGarageScreenPort, @unchecked Sendable {
    let screenIdentifier = "BikeGarageViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var loadCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func loadGarage() { lock.lock(); loadCalls += 1; lock.unlock() }
    func recalculateMileage() {}
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

final class SpyPaywallScreenPort: PaywallScreenPort, @unchecked Sendable {
    let screenIdentifier = "PaywallViewModel"
    private let lock = NSLock()
    private var cleared = false
    private(set) var refreshCalls = 0

    var isCleared: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cleared
    }

    func load(isRideActive: Bool) {}
    func refreshEntitlement(isRideActive: Bool) { lock.lock(); refreshCalls += 1; lock.unlock() }
    func restorePurchases() {}
    func clear() { lock.lock(); cleared = true; lock.unlock() }
}

func makeSpyScreenBundle() -> (
    bundle: PresentationScreenBundle,
    atlas: SpyAtlasMapScreenPort,
    ride: SpyActiveRideHudScreenPort,
    summary: SpyPostRideSummaryScreenPort,
    imports: SpyBulkImportScreenPort,
    privacy: SpyPrivacyZoneScreenPort,
    garage: SpyBikeGarageScreenPort,
    paywall: SpyPaywallScreenPort
) {
    let atlas = SpyAtlasMapScreenPort()
    let ride = SpyActiveRideHudScreenPort()
    let summary = SpyPostRideSummaryScreenPort()
    let imports = SpyBulkImportScreenPort()
    let privacy = SpyPrivacyZoneScreenPort()
    let garage = SpyBikeGarageScreenPort()
    let paywall = SpyPaywallScreenPort()
    let bundle = PresentationScreenBundle(
        atlasMap: atlas,
        activeRideHud: ride,
        postRideSummary: summary,
        bulkImport: imports,
        privacyZone: privacy,
        bikeGarage: garage,
        paywall: paywall
    )
    return (bundle, atlas, ride, summary, imports, privacy, garage, paywall)
}
