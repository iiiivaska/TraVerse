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
        let distant = Store(workout: CyclingWorkout(id: UUID(), startMs: 9000000, endMs: 9010000, distance: 0) {
            [NativeTrackPoint(timestampMs: 9000000, lat: 55.77, lon: 37.61)]
        })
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
            endMs: 2000, distance: 0) { [point] }), storage: storage, nativeCore: core, riderID: rider)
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

    func testLiveAtlasRideStorageIngestAndBackupRestorePreserveRoadProfileChainOffsetAndLimits() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("live-garage-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let storage = LiveAtlasRideStorage(paths: paths)

        let bikeId = TraVerseUuidV7Generator.generate()
        try storage.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Cervélo Soloist",
            valhallaProfile: .road,
            chainKmOffset: 42.5,
            chainKmLimit: 450.0,
            padsKmOffset: 120.0,
            padsKmLimit: 1800.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        ))

        let rideRecord = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "Imported GPX Road Ride",
            startedAtMs: 1_700_010_000_000,
            endedAtMs: 1_700_013_600_000,
            distanceMeters: 62_500.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "FILE_IMPORT_GPX",
            fixes: [NativeTrackPoint(timestampMs: 1_700_010_000_000, lat: 55.75, lon: 37.62)]
        )
        _ = try storage.ingestMainRideSync(record: rideRecord)

        let backup = LiveAtlasBackupAdapter(storage: storage)
        let exported = try await backup.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: base)
        _ = try await backup.restoreAtlasZip(archiveURL: exported.archiveURL, mainSqliteURL: paths.mainSqliteURL)

        let bikes = try storage.listBikesWithMileageSync()
        let soloist = try XCTUnwrap(bikes.first(where: { $0.id == bikeId }))
        XCTAssertEqual(soloist.bike.name, "Cervélo Soloist")
        XCTAssertEqual(soloist.bike.valhallaProfile, .road)
        XCTAssertEqual(soloist.bike.chainKmOffset, 42.5, accuracy: 0.001)
        XCTAssertEqual(soloist.bike.chainKmLimit, 450.0, accuracy: 0.001)
        XCTAssertEqual(soloist.bike.padsKmOffset, 120.0, accuracy: 0.001)
        XCTAssertEqual(soloist.bike.padsKmLimit, 1800.0, accuracy: 0.001)
        XCTAssertTrue(soloist.bike.isDefault)
        XCTAssertEqual(soloist.totalDistanceMeters, 62_500.0, accuracy: 0.001)
        XCTAssertEqual(soloist.rideCount, 1)
        XCTAssertEqual(soloist.chainKmCurrent, 20)
    }

    func testNegativeChainKmOffsetPersistsAcrossSqliteAndBackupRestore() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("neg-chain-offset-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let storage = LiveAtlasRideStorage(paths: paths)

        let bikeId = TraVerseUuidV7Generator.generate()
        // New bike with 0.1 km ridden in TraVerse, rider sets chain wear scrubber to 180 km -> offset = -179.9
        try storage.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Trek Checkpoint Pro",
            valhallaProfile: .road,
            chainKmOffset: -179.9,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        ))
        _ = try storage.ingestMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "First short spin",
            startedAtMs: 1_700_010_000_000,
            endedAtMs: 1_700_010_600_000,
            distanceMeters: 100.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "NATIVE_GPS",
            fixes: [NativeTrackPoint(timestampMs: 1_700_010_000_000, lat: 55.75, lon: 37.62)]
        ))

        let backup = LiveAtlasBackupAdapter(storage: storage)
        let exported = try await backup.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: base)
        _ = try await backup.restoreAtlasZip(archiveURL: exported.archiveURL, mainSqliteURL: paths.mainSqliteURL)

        let bikes = try storage.listBikesWithMileageSync()
        let restored = try XCTUnwrap(bikes.first(where: { $0.id == bikeId }))
        XCTAssertEqual(restored.bike.chainKmOffset, -179.9, accuracy: 0.001)
        XCTAssertEqual(restored.chainKmCurrent, 180)
    }

    func testMaintenanceSchedulesBackupV2RoundTripCascadeAndHealthKitExclusionInShareableHexes() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("pr6-maint-hk-\(UUID().uuidString)")
        let freshBase = FileManager.default.temporaryDirectory.appendingPathComponent("pr6-maint-restore-\(UUID().uuidString)")
        defer {
            try? FileManager.default.removeItem(at: base)
            try? FileManager.default.removeItem(at: freshBase)
        }

        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let storage = LiveAtlasRideStorage(paths: paths)
        let core = try DlopenNativeCoreBridge(
            libraryPath: Bundle.main.privateFrameworksURL!.appendingPathComponent("libtraverse_native_core.dylib").path
        )

        let bikeKeepId = TraVerseUuidV7Generator.generate()
        let bikeDeleteId = TraVerseUuidV7Generator.generate()
        try storage.saveBikeSync(PersistedBike(
            id: bikeKeepId,
            name: "Canyon Grizl CF 7",
            valhallaProfile: .lightGravel,
            chainKmOffset: -150.0,
            chainKmLimit: 300.0,
            padsKmOffset: -420.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_760_000_000_000
        ))
        try storage.saveBikeSync(PersistedBike(
            id: bikeDeleteId,
            name: "Temp Commuter",
            valhallaProfile: .city,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: false,
            createdAtMs: 1_760_000_000_001
        ))

        XCTAssertEqual(try storage.listMaintenanceSchedulesSync(bikeId: bikeKeepId).count, 2)
        XCTAssertEqual(try storage.listMaintenanceSchedulesSync(bikeId: bikeDeleteId).count, 2)

        // Delete secondary bike and verify ON DELETE CASCADE on maintenance_schedules
        XCTAssertTrue(try storage.deleteBikeSync(bikeId: bikeDeleteId))
        XCTAssertEqual(try storage.listMaintenanceSchedulesSync(bikeId: bikeDeleteId).count, 0)

        // Save 1 main GPS ride and 1 HealthKit-only ride in different locations
        let rider = TraVerseUuidV7Generator.generate()
        let mainCell = try core.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10)
        let mainRes7 = try core.cellToParent(mainCell, resolution: 7)
        let mainStartRes8 = try core.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 8)
        try storage.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: rider,
            bikeId: bikeKeepId,
            title: "Main GPS Ride",
            startedAtMs: 1_760_010_000_000,
            endedAtMs: 1_760_011_000_000,
            distanceMeters: 12_000.0,
            startH3Res8: mainStartRes8,
            unlockedHexIds: [mainCell],
            res7FilterHexIds: [mainRes7],
            sourceProvider: "NATIVE_GPS",
            fixes: [NativeTrackPoint(timestampMs: 1_760_010_000_000, lat: 55.7558, lon: 37.6173)]
        ))

        let hkPoint = NativeTrackPoint(timestampMs: 1_760_020_000_000, lat: 55.8000, lon: 37.7000)
        let hkCell = try core.latLngToCell(lat: hkPoint.lat, lon: hkPoint.lon, resolution: 10)
        let hkAdapter = LiveHealthKitImportAdapter(
            store: Store(workout: CyclingWorkout(id: UUID(), startMs: 1_760_020_000_000, endMs: 1_760_021_000_000, distance: 5_000.0) {
                [hkPoint]
            }),
            storage: storage,
            nativeCore: core,
            riderID: rider
        )
        let hkResult = try await hkAdapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(hkResult.importedRideCount, 1)

        // INVARIANT: Apple 5.1.3 — unlockedCellIDsSync merges HK for personal Fog of War, while shareableUnlockedCellIDsSync strictly excludes HK-only hexes!
        let allCells = Set(try storage.unlockedCellIDsSync())
        let shareableCells = Set(try storage.shareableUnlockedCellIDsSync())
        XCTAssertTrue(allCells.contains(mainCell))
        XCTAssertTrue(allCells.contains(hkCell))
        XCTAssertTrue(shareableCells.contains(mainCell))
        XCTAssertFalse(shareableCells.contains(hkCell))

        // Export .zip v2 backup and restore into fresh container -> preserves maintenance_schedules & excludes HK
        let backup = LiveAtlasBackupAdapter(storage: storage)
        let exported = try await backup.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: base)

        let freshPaths = try TraVerseStoragePaths.defaultContainer(baseDirectory: freshBase)
        let freshStorage = LiveAtlasRideStorage(paths: freshPaths)
        let freshBackup = LiveAtlasBackupAdapter(storage: freshStorage)
        _ = try await freshBackup.restoreAtlasZip(archiveURL: exported.archiveURL, mainSqliteURL: freshPaths.mainSqliteURL)

        let restoredSchedules = try freshStorage.listMaintenanceSchedulesSync(bikeId: bikeKeepId)
        XCTAssertEqual(restoredSchedules.count, 2)
        let restoredBikes = try freshStorage.listBikesWithMileageSync()
        let restoredBike = try XCTUnwrap(restoredBikes.first(where: { $0.id == bikeKeepId }))
        XCTAssertEqual(restoredBike.bike.chainKmOffset, -150.0, accuracy: 0.001)
        XCTAssertEqual(restoredBike.bike.padsKmOffset, -420.0, accuracy: 0.001)
        let restoredShareable = Set(try freshStorage.shareableUnlockedCellIDsSync())
        XCTAssertTrue(restoredShareable.contains(mainCell))
        XCTAssertFalse(restoredShareable.contains(hkCell))
    }

    func testRideHistorySummaryUpdateMetadataDeleteAndApple513Isolation() async throws {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent("pr6b-ride-history-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: base) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let storage = LiveAtlasRideStorage(paths: paths)
        let core = try DlopenNativeCoreBridge(
            libraryPath: Bundle.main.privateFrameworksURL!.appendingPathComponent("libtraverse_native_core.dylib").path
        )

        let riderId = TraVerseUuidV7Generator.generate()
        let bikeA = TraVerseUuidV7Generator.generate()
        let bikeB = TraVerseUuidV7Generator.generate()
        try storage.saveBikeSync(PersistedBike(
            id: bikeA,
            name: "Canyon Grizl CF 7",
            valhallaProfile: .lightGravel,
            isDefault: true,
            createdAtMs: 1_760_000_000_000
        ))
        try storage.saveBikeSync(PersistedBike(
            id: bikeB,
            name: "Cervélo Soloist",
            valhallaProfile: .road,
            isDefault: false,
            createdAtMs: 1_760_000_000_001
        ))

        let mainPoint = NativeTrackPoint(timestampMs: 1_760_010_000_000, lat: 55.7558, lon: 37.6173, altitude: 145.0)
        let mainCell = try core.latLngToCell(lat: mainPoint.lat, lon: mainPoint.lon, resolution: 10)
        let mainRes7 = try core.cellToParent(mainCell, resolution: 7)
        let mainStartRes8 = try core.latLngToCell(lat: mainPoint.lat, lon: mainPoint.lon, resolution: 8)
        let mainRideId = TraVerseUuidV7Generator.generate(timestampMs: 1_760_010_000_000)

        try storage.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: mainRideId,
            riderId: riderId,
            bikeId: bikeA,
            title: "Morning Gravel",
            startedAtMs: 1_760_010_000_000,
            endedAtMs: 1_760_013_600_000,
            distanceMeters: 24_000.0,
            startH3Res8: mainStartRes8,
            unlockedHexIds: [mainCell],
            res7FilterHexIds: [mainRes7],
            sourceProvider: "NATIVE_GPS",
            fixes: [
                mainPoint,
                NativeTrackPoint(timestampMs: 1_760_013_600_000, lat: 55.7620, lon: 37.6280, altitude: 162.0),
            ]
        ))

        let hkPoint = NativeTrackPoint(timestampMs: 1_760_020_000_000, lat: 55.8020, lon: 37.7020, altitude: 150.0)
        let hkCell = try core.latLngToCell(lat: hkPoint.lat, lon: hkPoint.lon, resolution: 10)
        let hkAdapter = LiveHealthKitImportAdapter(
            store: Store(workout: CyclingWorkout(id: UUID(), startMs: 1_760_020_000_000, endMs: 1_760_022_000_000, distance: 11_000.0) {
                [hkPoint]
            }),
            storage: storage,
            nativeCore: core,
            riderID: riderId
        )
        let hkImport = try await hkAdapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(hkImport.importedRideCount, 1)

        // 1. Fast summaries ordered started_at_ms DESC without track_json
        let summaries = try storage.allRideSummariesSync()
        XCTAssertEqual(summaries.count, 2)
        XCTAssertEqual(summaries[0].provenance.sourceProvider, .appleHealthKit)
        XCTAssertFalse(summaries[0].provenance.socialVisibilityEligible)
        XCTAssertEqual(summaries[1].id, mainRideId)
        XCTAssertEqual(summaries[1].unlockedHexCount, 1)
        let hkRideId = summaries[0].id

        // 2. Lazy full ride detail decodes track segments
        let loadedMain = try XCTUnwrap(storage.rideByIdSync(rideId: mainRideId))
        XCTAssertEqual(loadedMain.track?.segments.first?.points.count, 2)
        XCTAssertTrue(loadedMain.isExternalShareAllowed)
        let loadedHk = try XCTUnwrap(storage.rideByIdSync(rideId: hkRideId))
        XCTAssertFalse(loadedHk.isExternalShareAllowed)

        // 3. Reassign main ride from bikeA -> bikeB atomically shifts odometer in main.sqlite
        XCTAssertTrue(try storage.updateRideMetadataSync(rideId: mainRideId, title: "Updated Road", bikeId: bikeB))
        let bikesAfterShift = try storage.listBikesWithMileageSync()
        XCTAssertEqual(try XCTUnwrap(bikesAfterShift.first(where: { $0.id == bikeA })).totalDistanceMeters, 0.0, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(bikesAfterShift.first(where: { $0.id == bikeB })).totalDistanceMeters, 24_000.0, accuracy: 0.01)

        // 4. Apple 5.1.3 isolation: updating HK ride metadata NEVER modifies main.sqlite bikes.cumulative_distance_meters
        XCTAssertTrue(try storage.updateRideMetadataSync(rideId: hkRideId, title: "Apple Watch Park", bikeId: bikeA))
        let reloadedHk = try XCTUnwrap(storage.rideByIdSync(rideId: hkRideId))
        XCTAssertEqual(reloadedHk.title, "Apple Watch Park")
        let bikesAfterHkEdit = try storage.listBikesWithMileageSync()
        XCTAssertEqual(try XCTUnwrap(bikesAfterHkEdit.first(where: { $0.id == bikeA })).totalDistanceMeters, 0.0, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(bikesAfterHkEdit.first(where: { $0.id == bikeB })).totalDistanceMeters, 24_000.0, accuracy: 0.01)

        // 5. Deleting main ride updates odometer and recomputes unlocked_hexes.sqlite cache
        XCTAssertTrue(try storage.deleteRideSync(rideId: mainRideId))
        XCTAssertNil(try storage.rideByIdSync(rideId: mainRideId))
        let bikesAfterDelete = try storage.listBikesWithMileageSync()
        XCTAssertEqual(try XCTUnwrap(bikesAfterDelete.first(where: { $0.id == bikeB })).totalDistanceMeters, 0.0, accuracy: 0.01)
        let cellsAfterMainDelete = Set(try storage.unlockedCellIDsSync())
        XCTAssertFalse(cellsAfterMainDelete.contains(mainCell))
        XCTAssertTrue(cellsAfterMainDelete.contains(hkCell))

        // 6. Deleting HK ride recomputes unlocked_hexes.sqlite cleanly
        XCTAssertTrue(try storage.deleteRideSync(rideId: hkRideId))
        XCTAssertTrue(try storage.allRideSummariesSync().isEmpty)
        XCTAssertTrue(try storage.unlockedCellIDsSync().isEmpty)
    }
}
