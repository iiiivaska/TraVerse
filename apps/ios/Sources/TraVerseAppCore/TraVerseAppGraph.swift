import Foundation

public final class TraVerseAppGraph: @unchecked Sendable {
    public let storagePaths: TraVerseStoragePaths
    public let nativeCore: NativeCoreBridging
    public let locationSession: LocationSessionPort
    public let healthKit: HealthKitPort
    public let entitlements: RevenueCatEntitlementPort
    public let redactor: RedactorPort
    public let screens: PresentationScreenBundle

    private let lock = NSLock()
    private var closed = false

    public init(
        storagePaths: TraVerseStoragePaths,
        nativeCore: NativeCoreBridging,
        locationSession: LocationSessionPort,
        healthKit: HealthKitPort,
        entitlements: RevenueCatEntitlementPort,
        redactor: RedactorPort,
        screens: PresentationScreenBundle
    ) throws {
        let abi = try nativeCore.abiSnapshot()
        guard abi.isCompatible else {
            throw NativeCoreBridgeError.incompatibleABI(abi)
        }
        self.storagePaths = storagePaths
        self.nativeCore = nativeCore
        self.locationSession = locationSession
        self.healthKit = healthKit
        self.entitlements = entitlements
        self.redactor = redactor
        self.screens = screens
    }

    public var atlasMap: AtlasMapScreenPort { screens.atlasMap }
    public var activeRideHud: ActiveRideHudScreenPort { screens.activeRideHud }
    public var postRideSummary: PostRideSummaryScreenPort { screens.postRideSummary }
    public var bulkImport: BulkImportScreenPort { screens.bulkImport }
    public var privacyZone: PrivacyZoneScreenPort { screens.privacyZone }
    public var bikeGarage: BikeGarageScreenPort { screens.bikeGarage }
    public var paywall: PaywallScreenPort { screens.paywall }

    public var allScreenPorts: [ClearableViewModelPort] {
        screens.allPorts
    }

    public var isClosed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return closed
    }

    public func close() {
        lock.lock()
        if closed {
            lock.unlock()
            return
        }
        closed = true
        lock.unlock()

        for port in allScreenPorts {
            port.clear()
        }
        locationSession.stopBackgroundSession()
        nativeCore.close()
    }
}
