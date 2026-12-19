import Foundation
import TraVerseAppCore

#if canImport(HealthKit) && canImport(TraVerseStorage) && os(iOS)
@MainActor
public extension TraVerseUiStore {
    convenience init(
        liveGraph graph: TraVerseAppGraph,
        riderID: String,
        initialRoute: TraVerseScreenRoute = .onboardingWelcome,
        userDefaults: UserDefaults? = .standard,
        quotaStore: IosKeychainQuotaStore? = nil,
        map: LiveMapLibreViewportProvider,
        storage: LiveAtlasRideStorage? = nil,
        regionPackSources: [String: URL] = [:],
        regionPackCatalogClient: RegionPackCatalogClient? = nil,
        regionPackDownloadPort: (any TraVerseRegionPackDownloadPort)? = nil,
        onRegionPackInstalled: (@MainActor (String) async -> Void)? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        intentForwarder: (any TraVerseKmpIntentForwarding)? = nil,
        additionalUnlockedCellIDs: (@Sendable () -> [UInt64])? = nil,
        persistImportedActivities: @escaping @Sendable ([ImportedActivity]) throws -> Void,
        plannedRoute: @escaping @Sendable () throws -> [NativeTrackPoint],
        activeZones: @escaping @Sendable () throws -> [NativeCircle],
        atlasMap: AtlasMapUiSnapshot = .liveEmpty,
        activeRide: ActiveRideHudUiSnapshot = .liveEmpty,
        postRide: PostRideSummaryUiSnapshot = .liveEmpty,
        bulkImport: BulkImportUiSnapshot = .liveEmpty,
        privacyZone: PrivacyZoneUiSnapshot = .liveEmpty,
        bikeGarage: BikeGarageUiSnapshot = .liveEmpty,
        manualBackup: ManualBackupUiSnapshot = .liveEmpty,
        paywall: PaywallUiSnapshot = .liveEmpty,
        healthKitOnboarding: HealthKitOnboardingUiSnapshot = .liveEmpty
    ) {
        let storage = storage ?? LiveAtlasRideStorage(paths: graph.storagePaths)
        let demProvider = RegionPackDemProvider(
            regionPacksDirectory: graph.storagePaths.regionPacksDirectoryURL,
            nativeCore: graph.nativeCore
        )
        let resolvedElevationProvider: NativeElevationProvider = elevationProvider ?? { lat, lon in
            demProvider.elevationMeters(latitude: lat, longitude: lon)
        }
        let resolvedCatalogClient = regionPackCatalogClient ?? RegionPackCatalogClient(
            cacheFileURL: graph.storagePaths.regionPacksDirectoryURL.appendingPathComponent(".catalog-cache.json")
        )
        let resolvedDownloadPort = regionPackDownloadPort ?? LiveRegionPackDownloadAdapter(
            root: graph.storagePaths.regionPacksDirectoryURL,
            sources: regionPackSources,
            catalogClient: resolvedCatalogClient
        )
        self.init(
            appGraph: graph,
            initialRoute: initialRoute,
            userDefaults: userDefaults,
            quotaStore: quotaStore,
            mapViewportProvider: map,
            refreshMapCells: {
                try await map.reloadExploredCells(nativeCore: graph.nativeCore) {
                    var ids = Set(try await storage.unlockedCellIDs())
                    if let extra = additionalUnlockedCellIDs?() {
                        ids.formUnion(extra)
                    }
                    return Array(ids).sorted()
                }
            },
            backupPort: LiveAtlasBackupAdapter(storage: storage),
            activityImportPort: NativeActivityImportAdapter(
                nativeCore: graph.nativeCore,
                elevationProvider: resolvedElevationProvider,
                save: persistImportedActivities
            ),
            healthKitImportPort: LiveHealthKitImportAdapter(
                store: HealthKitCyclingStore(),
                storage: storage,
                nativeCore: graph.nativeCore,
                riderID: riderID,
                elevationProvider: resolvedElevationProvider
            ),
            routeGpxExportPort: LiveRouteGpxExportAdapter(nativeCore: graph.nativeCore, plannedRoute: plannedRoute, activeZones: activeZones),
            regionPackDownloadPort: resolvedDownloadPort,
            onRegionPackInstalled: onRegionPackInstalled,
            billingPort: (graph.entitlements as? any TraVerseBillingPort) ?? LiveRevenueCatBillingAdapter(
                trialReminderScheduler: IosTrialReminderScheduler(center: SystemUserNotificationCenterPort(), redactor: graph.redactor),
                redactor: graph.redactor
            ),
            intentForwarder: intentForwarder,
            atlasMap: atlasMap,
            activeRide: activeRide,
            postRide: postRide,
            bulkImport: bulkImport,
            privacyZone: privacyZone,
            bikeGarage: bikeGarage,
            manualBackup: manualBackup,
            paywall: paywall,
            healthKitOnboarding: healthKitOnboarding
        )
        reloadTerritoryCells()
    }
}
#endif
