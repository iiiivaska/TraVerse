import Foundation

public final class TraVerseAppGraph: @unchecked Sendable {
    public let storagePaths: TraVerseStoragePaths
    public let nativeCore: NativeCoreBridging
    public let mainStore: InMemoryMainAtlasStore
    public let locationSession: LocationSessionPort
    public let healthKit: HealthKitPort
    public let entitlements: RevenueCatEntitlementPort
    public let redactor: RedactorPort

    public let atlasMap: AtlasMapScreenPort
    public let activeRideHud: ActiveRideHudScreenPort
    public let postRideSummary: PostRideSummaryScreenPort
    public let bulkImport: BulkImportScreenPort
    public let privacyZone: PrivacyZoneScreenPort
    public let bikeGarage: BikeGarageScreenPort
    public let paywall: PaywallScreenPort

    private let lock = NSLock()
    private var closed = false

    public init(
        storagePaths: TraVerseStoragePaths,
        nativeCore: NativeCoreBridging = InMemoryNativeCoreBridge(),
        mainStore: InMemoryMainAtlasStore = InMemoryMainAtlasStore(),
        locationSession: LocationSessionPort = DefaultLocationSessionPort(),
        healthKit: HealthKitPort = IsolatedHealthKitPort(),
        entitlements: RevenueCatEntitlementPort = FailOpenRevenueCatPort(),
        redactor: RedactorPort = DefaultRedactorPort(),
        atlasMap: AtlasMapScreenPort? = nil,
        activeRideHud: ActiveRideHudScreenPort? = nil,
        postRideSummary: PostRideSummaryScreenPort? = nil,
        bulkImport: BulkImportScreenPort? = nil,
        privacyZone: PrivacyZoneScreenPort? = nil,
        bikeGarage: BikeGarageScreenPort? = nil,
        paywall: PaywallScreenPort? = nil
    ) throws {
        let abi = try nativeCore.abiSnapshot()
        guard abi.isCompatible else {
            throw NativeCoreBridgeError.incompatibleABI(abi)
        }
        self.storagePaths = storagePaths
        self.nativeCore = nativeCore
        self.mainStore = mainStore
        self.locationSession = locationSession
        self.healthKit = healthKit
        self.entitlements = entitlements
        self.redactor = redactor

        self.atlasMap = atlasMap ?? AtlasMapCoordinator()
        self.activeRideHud = activeRideHud ?? ActiveRideHudCoordinator(locationSession: locationSession)
        self.postRideSummary = postRideSummary ?? PostRideSummaryCoordinator()
        self.bulkImport = bulkImport ?? BulkImportCoordinator()
        self.privacyZone = privacyZone ?? PrivacyZoneCoordinator()
        self.bikeGarage = bikeGarage ?? BikeGarageCoordinator()
        self.paywall = paywall ?? PaywallCoordinator(entitlements: entitlements)
    }

    public var allScreenPorts: [ClearableViewModelPort] {
        [
            atlasMap,
            activeRideHud,
            postRideSummary,
            bulkImport,
            privacyZone,
            bikeGarage,
            paywall,
        ]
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
