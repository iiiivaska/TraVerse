import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore

@main
struct SimulatorApp: App {
    var body: some Scene { WindowGroup { SimulatorAtlas() } }
}

private struct SimulatorAtlas: View {
    @State private var store: TraVerseUiStore?
    @State private var failed = false

    var body: some View {
        Group {
            if let store { TraVerseRootView(store: store) }
            else if failed { Text("Не удалось открыть тестовый Region Pack Москвы") }
            else { ProgressView() }
        }
        .task {
            do {
                let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                let sources = ["Москва": documents.appendingPathComponent("ru-mow-moscow-center")]
                let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("region_packs")
                let installer = LiveRegionPackDownloadAdapter(root: root, sources: sources)
                _ = try await installer.resumeDownload(packName: "Москва")
                let installed = root.appendingPathComponent("ru-mow-moscow-center")
                let core = try DlopenNativeCoreBridge(libraryPath: Bundle.main.privateFrameworksURL!
                    .appendingPathComponent("libtraverse_native_core.dylib").path)
                let (points, cells) = try await Task.detached {
                    let points = try core.bicycleRoute(packDirectory: installed, waypoints: [
                        RedactedGeoPoint(latDeg: 55.7472, lonDeg: 37.6056), RedactedGeoPoint(latDeg: 55.7501, lonDeg: 37.6295)
                    ])
                    guard points.count > 2 else { throw NativeCoreBridgeError.unavailable }
                    let track = points.map { NativeTrackPoint(timestampMs: 0, lat: $0.latDeg, lon: $0.lonDeg) }
                    let cells = try core.trackToCells(track, resolution: 10).map { id in
                        let center = try core.cellToLatLng(id)
                        return FogCellInput(cellId: id, parentBucketId: try core.cellToParent(id, resolution: 7),
                            centerLat: center.lat, centerLon: center.lon)
                    }
                    return (points, cells)
                }.value
                let provider = try LiveMapLibreViewportProvider(installedPack: root.appendingPathComponent("ru-mow-moscow-center"),
                    regionPacksRoot: root, route: points, cells: cells, center: points[points.count / 2])
                let screen = ProcessInfo.processInfo.arguments.compactMap(TraVerseScreenRoute.init(rawValue:)).first ?? .mapHomeDefault
                let result = TraVerseUiStore(initialRoute: screen, mapViewportProvider: provider, regionPackDownloadPort: installer)
                result.atlasMap.activePackName = "Москва"
                result.atlasMap.locationTitle = "Москва"
                result.atlasMap.unlockedHexCount = cells.count
                struct Manifest: Decodable {
                    struct HexIndex: Decodable { let hex_count: Int }
                    struct Artifacts: Decodable { let hex_index_bin_zst: HexIndex }
                    let artifacts: Artifacts
                }
                let manifest = try JSONDecoder().decode(Manifest.self, from: Data(contentsOf: installed.appendingPathComponent("manifest.json")))
                result.atlasMap.unlockedPercent = Int((Double(cells.count) / Double(max(1, manifest.artifacts.hex_index_bin_zst.hex_count)) * 100).rounded())
                result.activeRide.newHexesFormatted = String(cells.count)
                result.navigate(to: screen)
                store = result
            } catch { failed = true }
        }
    }
}
