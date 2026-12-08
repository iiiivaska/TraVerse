import Foundation
import MapFogEngine
import SQLite3
import TraVerseAppCore
import XCTest
@testable import AtlasSimulator

final class AtlasStorageTests: XCTestCase {
    private struct Store: CyclingWorkoutReading {
        let workout: CyclingWorkout
        func authorizedCyclingWorkouts() async throws -> [CyclingWorkout] { [workout] }
    }

    func testIosRestoresArchiveWrittenByAndroidCodecWithoutSidecar() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let android = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "android", withExtension: "zip"))
        let adapter = LiveAtlasBackupAdapter(storage: LiveAtlasRideStorage(paths: paths))
        let result = try await adapter.restoreAtlasZip(archiveURL: android, mainSqliteURL: paths.mainSqliteURL)
        XCTAssertEqual(result.restoredRideCount, 2)
        XCTAssertFalse(result.sidecarVerified)
        let main = try AtlasSQLite(paths.mainSqliteURL)
        XCTAssertEqual(try main.integer("SELECT COUNT(*) FROM rides WHERE source_provider IN ('FILE_IMPORT_GPX','FILE_IMPORT_TCX')"), 2)
    }

    @MainActor
    func testRealHealthKitDeduplicationCacheAndSnapshotMerge() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let storage = LiveAtlasRideStorage(paths: paths)
        let core = try DlopenNativeCoreBridge(libraryPath: Bundle.main.privateFrameworksURL!.appendingPathComponent("libtraverse_native_core.dylib").path)
        let point = NativeTrackPoint(timestampMs: 1000, lat: 55.75, lon: 37.62)
        let rider = TraVerseUuidV7Generator.generate()
        let id = TraVerseUuidV7Generator.generate()
        let start = try core.latLngToCell(lat: point.lat, lon: point.lon, resolution: 8)
        let cell = try core.latLngToCell(lat: point.lat, lon: point.lon, resolution: 10)

        // Initialize the native drivers through their normal entry point.
        let distant = Store(workout: CyclingWorkout(id: UUID(), startMs: 9000000, endMs: 9010000, distance: 0,
            points: [NativeTrackPoint(timestampMs: 9000000, lat: 55.77, lon: 37.61)]))
        _ = try await LiveHealthKitImportAdapter(store: distant, storage: storage, nativeCore: core, riderID: rider).requestAuthorizationAndImportRides()
        let main = try AtlasSQLite(paths.mainSqliteURL)
        let insert = """
            INSERT INTO rides(id,rider_id,started_at_ms,ended_at_ms,distance_meters,start_h3_res8,h3_library_version,
                hex_set_format_version,source_provider,integrity_flag,social_visibility_eligible)
            VALUES ('\(id)','\(rider)',1000,2000,0,\(start),4,1,'FILE_IMPORT_GPX','CLEAN',1)
            """
        try main.execute(insert)
        try main.execute("INSERT INTO ride_hex_witness VALUES ('\(id)',\(cell),2,1000)")
        let adapter = LiveHealthKitImportAdapter(store: Store(workout: CyclingWorkout(id: UUID(), startMs: 1000,
            endMs: 2000, distance: 0, points: [point])), storage: storage, nativeCore: core, riderID: rider)
        let pack = paths.regionPacksDirectoryURL.appendingPathComponent("moscow")
        try FileManager.default.createDirectory(at: pack, withIntermediateDirectories: true)
        try Data().write(to: pack.appendingPathComponent("basemap.pmtiles"))
        let map = try LiveMapLibreViewportProvider(installedPack: pack, regionPacksRoot: paths.regionPacksDirectoryURL,
            route: [], cells: [], center: RedactedGeoPoint(latDeg: point.lat, lonDeg: point.lon))
        let viewport = try map.openViewport()
        let box = GeoBoundingBox(minLat: 55.74, maxLat: 55.76, minLon: 37.61, maxLon: 37.63)
        let generation = try viewport.submit(bounds: box, zoom: 15, pitch: 0)
        let ui = TraVerseUiStore(mapViewportProvider: map, refreshMapCells: {
            try await map.reloadExploredCells(nativeCore: core) { try await storage.unlockedCellIDs() }
        }, healthKitImportPort: adapter)
        await ui.requestHealthKitImport()
        XCTAssertEqual(ui.healthKitOnboarding.importedRideCount, 1)
        let geometry = try XCTUnwrap(viewport.controller.waitLatestGeometry(minGenerationId: generation + 1))
        XCTAssertEqual(geometry.culledCellCount, 1)
        let repeated = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(repeated.importedRideCount, 0)
        let hk = try AtlasSQLite(paths.healthKitSqliteURL)
        XCTAssertEqual(try hk.integer("SELECT COUNT(*) FROM hk_supersedes_main_ride WHERE main_ride_id='\(id)'"), 1)
        let cache = try AtlasSQLite(paths.unlockedHexCacheURL)
        XCTAssertEqual(try cache.integer("SELECT provenance_bitmask FROM unlocked_hexes WHERE h3_res10=\(cell)"), 2 | 16)
        for directory in [paths.healthKitDirectoryURL, paths.unlockedHexCacheURL.deletingLastPathComponent()] {
            XCTAssertTrue(try directory.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
        }

        let backup = LiveAtlasBackupAdapter(storage: storage)
        let archive = try await backup.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: base)
        let newer = TraVerseUuidV7Generator.generate()
        try main.execute(insert.replacingOccurrences(of: id, with: newer).replacingOccurrences(of: "1000,2000", with: "300000,400000"))
        try main.execute("DELETE FROM rides WHERE id='\(id)'")
        try main.execute("DELETE FROM ride_hex_witness WHERE ride_id='\(id)'")
        try hk.execute("DELETE FROM hk_supersedes_main_ride")
        _ = try await backup.restoreAtlasZip(archiveURL: archive.archiveURL, mainSqliteURL: paths.mainSqliteURL)
        XCTAssertEqual(try main.integer("SELECT COUNT(*) FROM rides WHERE id IN ('\(id)','\(newer)')"), 2)
        XCTAssertEqual(try main.integer("SELECT COUNT(*) FROM rides WHERE source_provider='APPLE_HEALTHKIT'"), 0)
    }
}
