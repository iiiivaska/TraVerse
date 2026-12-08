import Foundation
import TraVerseAppCore

#if canImport(HealthKit) && canImport(TraVerseStorage) && os(iOS)
@MainActor
public extension TraVerseUiStore {
    convenience init(
        liveGraph graph: TraVerseAppGraph,
        riderID: String,
        map: LiveMapLibreViewportProvider,
        regionPackSources: [String: URL] = [:],
        regionPackCatalogClient: RegionPackCatalogClient? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        persistImportedActivities: @escaping @Sendable ([ImportedActivity]) throws -> Void,
        plannedRoute: @escaping @Sendable () throws -> [NativeTrackPoint],
        activeZones: @escaping @Sendable () throws -> [NativeCircle]
    ) {
        let storage = LiveAtlasRideStorage(paths: graph.storagePaths)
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
        self.init(
            appGraph: graph,
            mapViewportProvider: map,
            refreshMapCells: {
                try await map.reloadExploredCells(nativeCore: graph.nativeCore) { try await storage.unlockedCellIDs() }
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
            regionPackDownloadPort: LiveRegionPackDownloadAdapter(
                root: graph.storagePaths.regionPacksDirectoryURL,
                sources: regionPackSources,
                catalogClient: resolvedCatalogClient
            )
        )
        refreshTerritory()
    }
}
#endif
