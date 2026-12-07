import Foundation

public protocol ClearableViewModelPort: AnyObject, Sendable {
    var screenIdentifier: String { get }
    var isCleared: Bool { get }
    func clear()
}

public protocol AtlasMapScreenPort: ClearableViewModelPort {
    func loadAtlas()
    func refreshTerritory()
    func clearRoute()
}

public protocol ActiveRideHudScreenPort: ClearableViewModelPort {
    func pauseRide()
    func resumeRide()
    func finishRide()
}

public protocol PostRideSummaryScreenPort: ClearableViewModelPort {
    func confirmExport()
    func clearExportPreview()
}

public protocol BulkImportScreenPort: ClearableViewModelPort {
    func cancelImport()
    func reset()
}

public protocol PrivacyZoneScreenPort: ClearableViewModelPort {
    func loadZones()
}

public protocol BikeGarageScreenPort: ClearableViewModelPort {
    func loadGarage()
    func recalculateMileage()
}

public protocol PaywallScreenPort: ClearableViewModelPort {
    func load(isRideActive: Bool)
    func refreshEntitlement(isRideActive: Bool)
    func restorePurchases()
}

public struct PresentationScreenBundle: Sendable {
    public let atlasMap: AtlasMapScreenPort
    public let activeRideHud: ActiveRideHudScreenPort
    public let postRideSummary: PostRideSummaryScreenPort
    public let bulkImport: BulkImportScreenPort
    public let privacyZone: PrivacyZoneScreenPort
    public let bikeGarage: BikeGarageScreenPort
    public let paywall: PaywallScreenPort

    public init(
        atlasMap: AtlasMapScreenPort,
        activeRideHud: ActiveRideHudScreenPort,
        postRideSummary: PostRideSummaryScreenPort,
        bulkImport: BulkImportScreenPort,
        privacyZone: PrivacyZoneScreenPort,
        bikeGarage: BikeGarageScreenPort,
        paywall: PaywallScreenPort
    ) {
        self.atlasMap = atlasMap
        self.activeRideHud = activeRideHud
        self.postRideSummary = postRideSummary
        self.bulkImport = bulkImport
        self.privacyZone = privacyZone
        self.bikeGarage = bikeGarage
        self.paywall = paywall
    }

    public var allPorts: [ClearableViewModelPort] {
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
}
