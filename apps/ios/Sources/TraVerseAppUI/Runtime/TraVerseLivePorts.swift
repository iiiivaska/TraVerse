import Foundation
import TraVerseAppCore

#if canImport(HealthKit) && os(iOS)
@MainActor
public extension TraVerseUiStore {
    convenience init(
        liveGraph graph: TraVerseAppGraph,
        riderID: String,
        map: LiveMapLibreViewportProvider,
        regionPackSources: [String: URL],
        persistImportedActivities: @escaping @Sendable ([ImportedActivity]) throws -> Void,
        plannedRouteAndActiveZones: @escaping @Sendable () throws -> ([NativeTrackPoint], [NativeCircle])
    ) {
        self.init(
            appGraph: graph,
            mapViewportProvider: map,
            backupPort: LiveAtlasBackupAdapter(),
            activityImportPort: NativeActivityImportAdapter(nativeCore: graph.nativeCore, save: persistImportedActivities),
            healthKitImportPort: LiveHealthKitImportAdapter(store: HealthKitCyclingStore(), paths: graph.storagePaths,
                nativeCore: graph.nativeCore, riderID: riderID),
            routeGpxExportPort: LiveRouteGpxExportAdapter(nativeCore: graph.nativeCore, routeAndActiveZones: plannedRouteAndActiveZones),
            regionPackDownloadPort: LiveRegionPackDownloadAdapter(root: graph.storagePaths.regionPacksDirectoryURL, sources: regionPackSources)
        )
    }
}
#endif
