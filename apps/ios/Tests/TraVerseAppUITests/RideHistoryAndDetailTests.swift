import Foundation
import SQLite3
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class RideHistoryAndDetailTests: XCTestCase {
    private func makeTempDirectory() throws -> URL {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-pr6b-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func executeSQL(_ dbURL: URL, _ sql: String) throws {
        var handle: OpaquePointer?
        guard sqlite3_open_v2(dbURL.path, &handle, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE, nil) == SQLITE_OK,
              let handle else {
            if let handle { sqlite3_close(handle) }
            throw CocoaError(.fileWriteUnknown)
        }
        defer { sqlite3_close(handle) }
        var errMsg: UnsafeMutablePointer<CChar>?
        let rc = sqlite3_exec(handle, sql, nil, nil, &errMsg)
        if let errMsg { sqlite3_free(errMsg) }
        XCTAssertEqual(rc, SQLITE_OK, "SQL failed: \(sql)")
    }

    private func queryDouble(_ dbURL: URL, _ sql: String) throws -> Double {
        var handle: OpaquePointer?
        guard sqlite3_open_v2(dbURL.path, &handle, SQLITE_OPEN_READONLY, nil) == SQLITE_OK,
              let handle else {
            if let handle { sqlite3_close(handle) }
            throw CocoaError(.fileReadUnknown)
        }
        defer { sqlite3_close(handle) }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(handle, sql, -1, &stmt, nil) == SQLITE_OK,
              sqlite3_step(stmt) == SQLITE_ROW else {
            throw CocoaError(.fileReadUnknown)
        }
        return sqlite3_column_double(stmt, 0)
    }

    private func createHealthKitSchema(at hkURL: URL) throws {
        try executeSQL(hkURL, """
            PRAGMA foreign_keys = ON;
            CREATE TABLE IF NOT EXISTS hk_rides (
                id TEXT NOT NULL PRIMARY KEY,
                rider_id TEXT NOT NULL,
                bike_id TEXT,
                quest_id TEXT,
                title TEXT,
                started_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER NOT NULL,
                distance_meters REAL NOT NULL,
                start_h3_res8 INTEGER NOT NULL,
                h3_library_version INTEGER NOT NULL,
                hex_set_format_version INTEGER NOT NULL,
                track_json TEXT,
                source_provider TEXT NOT NULL CHECK (source_provider = 'APPLE_HEALTHKIT'),
                device_manufacturer TEXT,
                device_model TEXT,
                external_source_id TEXT,
                external_source_bundle_id TEXT,
                integrity_flag TEXT NOT NULL,
                social_visibility_eligible INTEGER NOT NULL CHECK (social_visibility_eligible = 0),
                imported_at_ms INTEGER
            );
            CREATE TABLE IF NOT EXISTS hk_hex_witness (
                ride_id TEXT NOT NULL,
                h3_res10 INTEGER NOT NULL,
                unlocked_at_ms INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res10),
                FOREIGN KEY (ride_id) REFERENCES hk_rides(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS hk_res7_index (
                ride_id TEXT NOT NULL,
                h3_res7 INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res7),
                FOREIGN KEY (ride_id) REFERENCES hk_rides(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS hk_supersedes_main_ride (
                hk_ride_id TEXT NOT NULL,
                main_ride_id TEXT NOT NULL,
                PRIMARY KEY (hk_ride_id, main_ride_id),
                FOREIGN KEY (hk_ride_id) REFERENCES hk_rides(id) ON DELETE CASCADE
            );
            """)
    }

    func testFastSummaryQuerySkipsTrackJsonExcludesSupersededAndSortsDescending() throws {
        let dir = try makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }
        let mainURL = dir.appendingPathComponent("main.sqlite")
        let hkURL = dir.appendingPathComponent("hk.sqlite")
        try createHealthKitSchema(at: hkURL)

        let store = try SqliteAtlasMainStore(mainSqliteURL: mainURL, hkSqliteURL: hkURL)
        defer { store.close() }

        let riderId = TraVerseUuidV7Generator.generate()
        let bikeId = TraVerseUuidV7Generator.generate()
        try store.saveBikeSync(PersistedBike(id: bikeId, name: "Canyon Grizl", valhallaProfile: .lightGravel, isDefault: true))

        let olderMainId = TraVerseUuidV7Generator.generate(timestampMs: 1_700_000_000_000)
        let supersededMainId = TraVerseUuidV7Generator.generate(timestampMs: 1_700_010_000_000)
        let newerMainId = TraVerseUuidV7Generator.generate(timestampMs: 1_700_020_000_000)
        let hkRideId = TraVerseUuidV7Generator.generate(timestampMs: 1_700_015_000_000)

        for (rideId, startedMs, title, provider, hexes) in [
            (olderMainId, Int64(1_700_000_000_000), "Старый GPS", "NATIVE_GPS", [UInt64(0x8a1f1d481707fff), UInt64(0x8a1f1d48170ffff)]),
            (supersededMainId, Int64(1_700_010_000_000), "Скрытый GPX", "FILE_IMPORT_GPX", [UInt64(0x8a1f1d481717fff)]),
            (newerMainId, Int64(1_700_020_000_000), "Свежий FIT", "FILE_IMPORT_FIT", [UInt64(0x8a1f1d481727fff), UInt64(0x8a1f1d48172ffff), UInt64(0x8a1f1d481737fff)]),
        ] {
            try store.saveMainRideSync(record: AtlasMainRideRecord(
                rideId: rideId,
                riderId: riderId,
                bikeId: bikeId,
                title: title,
                startedAtMs: startedMs,
                endedAtMs: startedMs + 1_800_000,
                distanceMeters: 15_000.0,
                startH3Res8: 0x881f1d4817fffff,
                unlockedHexIds: hexes,
                res7FilterHexIds: [0x871f1d481ffffff],
                sourceProvider: provider,
                fixes: [NativeTrackPoint(timestampMs: startedMs, lat: 55.75, lon: 37.61)]
            ))
        }

        // Corrupt track_json on olderMainId to PROVE allRideSummariesSync NEVER reads or decodes track_json.
        try executeSQL(mainURL, "UPDATE rides SET track_json = '<<<NOT_VALID_JSON>>>' WHERE id = '\(olderMainId)';")

        try executeSQL(hkURL, """
            INSERT INTO hk_rides(
                id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                start_h3_res8, h3_library_version, hex_set_format_version, track_json, source_provider,
                integrity_flag, social_visibility_eligible
            ) VALUES (
                '\(hkRideId)', '\(riderId)', NULL, NULL, 'Apple Watch', 1700015000000, 1700016800000, 12000.0,
                0, 4, 1, '<<<CORRUPT_HK_TRACK>>>', 'APPLE_HEALTHKIT', 'CLEAN', 0
            );
            INSERT INTO hk_hex_witness(ride_id, h3_res10, unlocked_at_ms) VALUES ('\(hkRideId)', 1111, 1700016800000);
            INSERT INTO hk_supersedes_main_ride(hk_ride_id, main_ride_id) VALUES ('\(hkRideId)', '\(supersededMainId)');
            """)

        let summaries = try store.allRideSummariesSync()
        XCTAssertEqual(summaries.map(\.id), [newerMainId, hkRideId, olderMainId])
        XCTAssertFalse(summaries.contains(where: { $0.id == supersededMainId }))
        XCTAssertEqual(summaries[0].unlockedHexCount, 3)
        XCTAssertEqual(summaries[1].unlockedHexCount, 1)
        XCTAssertEqual(summaries[1].provenance.sourceProvider, .appleHealthKit)
        XCTAssertFalse(summaries[1].provenance.socialVisibilityEligible)
        XCTAssertEqual(summaries[2].unlockedHexCount, 2)

        // Gate 9: redacted descriptions must never leak IDs or coordinates
        XCTAssertEqual(summaries[0].description, "PersistedRideSummary(<redacted>)")
        XCTAssertEqual(summaries[0].provenance.description, "PersistedRideProvenance(<redacted>)")
    }

    func testUpdateRideMetadataAtomicOdometerDeltaAndApple513Isolation() throws {
        let dir = try makeTempDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }
        let mainURL = dir.appendingPathComponent("main.sqlite")
        let hkURL = dir.appendingPathComponent("hk.sqlite")
        try createHealthKitSchema(at: hkURL)

        let store = try SqliteAtlasMainStore(mainSqliteURL: mainURL, hkSqliteURL: hkURL)
        defer { store.close() }

        let riderId = TraVerseUuidV7Generator.generate()
        let bikeA = TraVerseUuidV7Generator.generate()
        let bikeB = TraVerseUuidV7Generator.generate()
        try store.saveBikeSync(PersistedBike(id: bikeA, name: "Gravel", valhallaProfile: .lightGravel, isDefault: true))
        try store.saveBikeSync(PersistedBike(id: bikeB, name: "Road", valhallaProfile: .road, isDefault: false))

        let rideId = TraVerseUuidV7Generator.generate()
        try store.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: rideId,
            riderId: riderId,
            bikeId: bikeA,
            title: "Original",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_003_600_000,
            distanceMeters: 25_000.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "NATIVE_GPS",
            fixes: [NativeTrackPoint(timestampMs: 1_700_000_000_000, lat: 55.75, lon: 37.61)]
        ))

        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeA)';"), 25_000.0, accuracy: 0.01)
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeB)';"), 0.0, accuracy: 0.01)

        // Unknown bikeId must be rejected atomically without mutating title or odometer
        let unknownBikeId = TraVerseUuidV7Generator.generate()
        XCTAssertFalse(try store.updateRideMetadataSync(rideId: rideId, title: "Should Fail", bikeId: unknownBikeId))
        XCTAssertEqual(try store.rideByIdSync(rideId: rideId)?.title, "Original")
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeA)';"), 25_000.0, accuracy: 0.01)

        // Reassign from bikeA -> bikeB atomically shifts 25,000 m
        XCTAssertTrue(try store.updateRideMetadataSync(rideId: rideId, title: "  Renamed Road Ride  ", bikeId: bikeB))
        let updatedDetail = try XCTUnwrap(store.rideByIdSync(rideId: rideId))
        XCTAssertEqual(updatedDetail.title, "Renamed Road Ride")
        XCTAssertEqual(updatedDetail.bikeId, bikeB)
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeA)';"), 0.0, accuracy: 0.01)
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeB)';"), 25_000.0, accuracy: 0.01)

        // Apple 5.1.3: editing a HealthKit ride in hk.sqlite NEVER touches main.sqlite bikes.cumulative_distance_meters
        let hkRideId = TraVerseUuidV7Generator.generate()
        try executeSQL(hkURL, """
            INSERT INTO hk_rides(
                id, rider_id, bike_id, title, started_at_ms, ended_at_ms, distance_meters,
                start_h3_res8, h3_library_version, hex_set_format_version, track_json, source_provider,
                integrity_flag, social_visibility_eligible
            ) VALUES (
                '\(hkRideId)', '\(riderId)', NULL, 'HK Ride', 1700010000000, 1700013600000, 18000.0,
                0, 4, 1, NULL, 'APPLE_HEALTHKIT', 'CLEAN', 0
            );
            INSERT INTO hk_hex_witness(ride_id, h3_res10, unlocked_at_ms) VALUES ('\(hkRideId)', 2222, 1700013600000);
            """)

        XCTAssertTrue(try store.updateRideMetadataSync(rideId: hkRideId, title: "HK Renamed", bikeId: bikeA))
        let updatedHk = try XCTUnwrap(store.rideByIdSync(rideId: hkRideId))
        XCTAssertEqual(updatedHk.title, "HK Renamed")
        XCTAssertEqual(updatedHk.bikeId, bikeA)
        XCTAssertFalse(updatedHk.isExternalShareAllowed)
        // Main bikes odometer MUST remain completely untouched!
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeA)';"), 0.0, accuracy: 0.01)
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeB)';"), 25_000.0, accuracy: 0.01)

        // Delete main ride -> subtracts bikeB odometer & removes unique hex witness
        XCTAssertTrue(try store.deleteRideSync(rideId: rideId))
        XCTAssertNil(try store.rideByIdSync(rideId: rideId))
        XCTAssertEqual(try queryDouble(mainURL, "SELECT cumulative_distance_meters FROM bikes WHERE id = '\(bikeB)';"), 0.0, accuracy: 0.01)
        XCTAssertFalse(try store.unlockedCellIDsSync().contains(0x8a1f1d481707fff))

        // Delete HK ride -> removes HK witness without touching main.sqlite
        XCTAssertTrue(try store.deleteRideSync(rideId: hkRideId))
        XCTAssertNil(try store.rideByIdSync(rideId: hkRideId))
        XCTAssertTrue(try store.unlockedCellIDsSync().isEmpty)
    }

    @MainActor
    func testStoreRideHistoryFiltersTotalsNavigationAndDeletedBikeSafeRename() async throws {
        let bikeA = PersistedBikeWithMileage(
            bike: PersistedBike(id: TraVerseUuidV7Generator.generate(), name: "Gravel A", valhallaProfile: .lightGravel, isDefault: true),
            totalDistanceMeters: 20_000.0,
            rideCount: 1
        )
        let deletedBikeId = TraVerseUuidV7Generator.generate()
        let gpsId = TraVerseUuidV7Generator.generate()
        let gpxId = TraVerseUuidV7Generator.generate()
        let hkId = TraVerseUuidV7Generator.generate()

        let summaries: [PersistedRideSummary] = [
            PersistedRideSummary(
                id: gpsId, riderId: "r", bikeId: bikeA.id, title: "Утренний GPS",
                startedAtMs: 3_000_000, endedAtMs: 6_600_000, distanceMeters: 20_000.0,
                unlockedHexCount: 15, provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            ),
            PersistedRideSummary(
                id: gpxId, riderId: "r", bikeId: deletedBikeId, title: "Старый GPX",
                startedAtMs: 2_000_000, endedAtMs: 3_800_000, distanceMeters: 10_000.0,
                unlockedHexCount: 8, provenance: PersistedRideProvenance(sourceProvider: .fileImportGpx)
            ),
            PersistedRideSummary(
                id: hkId, riderId: "r", bikeId: nil, title: "Apple Watch",
                startedAtMs: 1_000_000, endedAtMs: 2_200_000, distanceMeters: 5_000.0,
                unlockedHexCount: 4, provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
            ),
        ]

        var savedBikeIdArg: String? = "SENTINEL"
        var savedTitleArg: String? = nil

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.applyGarageBikes([bikeA])
        store.onLoadRideSummaries = { summaries }
        store.onLoadRideDetail = { id in
            guard id == gpxId else { return nil }
            return PersistedRideDetail(
                id: gpxId,
                riderId: "r",
                bikeId: deletedBikeId,
                title: "Старый GPX",
                startedAtMs: 2_000_000,
                endedAtMs: 3_800_000,
                distanceMeters: 10_000.0,
                unlockedHexIds: [1, 2, 3],
                track: nil,
                provenance: PersistedRideProvenance(sourceProvider: .fileImportGpx)
            )
        }
        store.onUpdateRideMetadata = { _, title, bikeId in
            savedTitleArg = title
            savedBikeIdArg = bikeId
            return true
        }

        store.refreshRideHistory()
        await store.waitForRideHistoryRefresh()

        XCTAssertEqual(store.rideHistory.totalRidesCount, 3)
        XCTAssertEqual(store.rideHistory.totalDistanceKm, 35.0, accuracy: 0.01)
        XCTAssertEqual(store.rideHistory.totalUnlockedHexes, 27)
        XCTAssertEqual(store.rideHistory.totalDurationMs, 6_600_000)

        store.setRideHistorySourceFilter(.appleHealthKit)
        XCTAssertEqual(store.rideHistory.filteredSummaries.map(\.id), [hkId])
        XCTAssertEqual(store.rideHistory.totalDistanceKm, 5.0, accuracy: 0.01)

        store.setRideHistorySourceFilter(.fileImport)
        XCTAssertEqual(store.rideHistory.filteredSummaries.map(\.id), [gpxId])

        store.setRideHistorySourceFilter(.all)
        store.setRideHistoryBikeFilter(bikeA.id)
        XCTAssertEqual(store.rideHistory.filteredSummaries.map(\.id), [gpsId])

        store.resetRideHistoryFilters()
        XCTAssertEqual(store.rideHistory.totalRidesCount, 3)

        // Push RideDetail -> hides bottom tab bar, shows back button to Журнал
        store.openRideDetail(rideId: gpxId)
        await store.waitForRideDetailLoad()
        XCTAssertEqual(store.currentRoute, .rideDetail(rideId: gpxId))
        XCTAssertFalse(store.showsBottomTabBar)
        XCTAssertTrue(store.showsBackButton)
        XCTAssertEqual(store.backParentTitle, "Журнал")
        XCTAssertEqual(store.activePrimaryTab, .data)

        // Deleted-bike display label & safe nil coercion on save
        XCTAssertEqual(
            RideHistoryUiFormatter.resolveRideBikeDisplayLabel(rideBikeId: deletedBikeId, availableBikes: store.bikeGarage.bikes),
            RideHistoryUiFormatter.deletedBikeLabelRu
        )
        let saved = await store.saveRideDetailMetadata(title: "Новое название", bikeId: deletedBikeId)
        XCTAssertTrue(saved)
        XCTAssertEqual(savedTitleArg, "Новое название")
        XCTAssertNil(savedBikeIdArg)
    }

    @MainActor
    func testApple513BlocksHealthKitPostcardAndGpxExportWhileGpsExportsMaskedArtifacts() async throws {
        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7520,
            centerLonDeg: 37.6150,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )

        // Track runs West -> right through Home Privacy Zone -> East
        let trackPoints: [PersistedTrackPoint] = [
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.5900, timestampMs: 1_700_000_000_000, altitudeMeters: 130.0),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6000, timestampMs: 1_700_000_060_000, altitudeMeters: 140.0),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6150, timestampMs: 1_700_000_120_000, altitudeMeters: 150.0), // inside zone
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6300, timestampMs: 1_700_000_180_000, altitudeMeters: 165.0),
            PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6400, timestampMs: 1_700_000_240_000, altitudeMeters: 155.0),
        ]

        let hkId = TraVerseUuidV7Generator.generate()
        let hkDetail = PersistedRideDetail(
            id: hkId,
            riderId: "r",
            title: "HealthKit Ride",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_000_240_000,
            distanceMeters: 4_000.0,
            unlockedHexIds: [1, 2],
            track: PersistedTrack(id: "t1", rideId: hkId, segments: [PersistedTrackSegment(index: 0, points: trackPoints)]),
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )

        let gpsId = TraVerseUuidV7Generator.generate()
        let gpsDetail = PersistedRideDetail(
            id: gpsId,
            riderId: "r",
            title: "GPS Ride",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_000_240_000,
            distanceMeters: 4_000.0,
            unlockedHexIds: [1, 2, 3],
            track: PersistedTrack(id: "t2", rideId: gpsId, segments: [PersistedTrackSegment(index: 0, points: trackPoints)]),
            provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
        )

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.onActivePrivacyZones = { [homeZone] }
        store.onLoadRideDetail = { id in
            if id == hkId { return hkDetail }
            if id == gpsId { return gpsDetail }
            return nil
        }

        // 1. HealthKit ride: external share & GPX strictly blocked
        store.openRideDetail(rideId: hkId)
        await store.waitForRideDetailLoad()
        XCTAssertFalse(store.rideDetail.isExternalShareAllowed)
        XCTAssertEqual(store.rideDetail.shareBlockedReason, RideDetailUiSnapshot.healthKitShareBlockedMessageRu)
        XCTAssertNil(store.prepareMaskedSegmentsForExternalRideExport())
        let blockedGpx = await store.exportRideDetailGpx()
        XCTAssertNil(blockedGpx)
        XCTAssertNil(RideDetailView.renderRideDetailPostcardPng(
            ride: hkDetail,
            displayTitle: "HealthKit Ride",
            maskedSegments: [],
            elevationProfile: store.rideDetail.elevationProfile,
            activePrivacyZoneCount: 1,
            theme: TvTheme.resolve(.atlasLight)
        ))

        // 2. GPS ride: preview masks Privacy Zone into 2 disjoint segments (0 cross-zone chords)
        store.openRideDetail(rideId: gpsId)
        await store.waitForRideDetailLoad()
        XCTAssertTrue(store.rideDetail.isExternalShareAllowed)
        XCTAssertTrue(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertEqual(store.rideDetail.displaySegments.count, 2)

        let geoJson = RideDetailTrackGeometry.buildGeoJsonFeatureCollection(displaySegments: store.rideDetail.displaySegments)
        let features = try XCTUnwrap(geoJson["features"] as? [[String: Any]])
        XCTAssertEqual(features.count, 2)

        // Toggle local preview OFF -> local display shows 1 full segment, while external export STILL masks Privacy Zone into 2 segments!
        store.toggleRideDetailPrivacyPreview()
        XCTAssertFalse(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertEqual(store.rideDetail.displaySegments.count, 1)

        let exportSegments = try XCTUnwrap(store.prepareMaskedSegmentsForExternalRideExport())
        XCTAssertEqual(exportSegments.count, 2)

        let exportedGpxURL = await store.exportRideDetailGpx()
        let gpxURL = try XCTUnwrap(exportedGpxURL)
        defer { try? FileManager.default.removeItem(at: gpxURL) }
        let gpxContent = try String(contentsOf: gpxURL, encoding: .utf8)
        XCTAssertTrue(gpxContent.contains("version=\"1.1\""))
        XCTAssertEqual(gpxContent.components(separatedBy: "<trkseg>").count - 1, 2)
        XCTAssertFalse(gpxContent.contains("37.6150000"), "Masked GPX must never leak point inside Privacy Zone")

        let pngURL = try XCTUnwrap(RideDetailView.renderRideDetailPostcardPng(
            ride: gpsDetail,
            displayTitle: "GPS Ride",
            maskedSegments: exportSegments,
            elevationProfile: store.rideDetail.elevationProfile,
            activePrivacyZoneCount: 1,
            theme: TvTheme.resolve(.atlasLight)
        ))
        defer { TraVerseShareTempStorage.cleanupExportedFile(at: pngURL) }
        XCTAssertTrue(pngURL.lastPathComponent.hasPrefix("traverse-ride-detail-9x16-"))
        XCTAssertTrue(pngURL.lastPathComponent.hasSuffix(".png"))
        let pngData = try Data(contentsOf: pngURL)
        XCTAssertGreaterThan(pngData.count, 1024)
        // PNG magic header
        XCTAssertEqual(Array(pngData.prefix(4)), [0x89, 0x50, 0x4E, 0x47])
    }

    func testChordIntersectionAcrossPrivacyZoneSplitsEvenWithoutInteriorPoint() {
        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7520,
            centerLonDeg: 37.6150,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )
        // Two outside points whose direct chord slices right through the 500m Privacy Zone center
        let track = PersistedTrack(
            id: "t-chord",
            rideId: "r-chord",
            segments: [
                PersistedTrackSegment(index: 0, points: [
                    PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.5950, timestampMs: 1_000),
                    PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6030, timestampMs: 2_000),
                    PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6270, timestampMs: 3_000),
                    PersistedTrackPoint(latDeg: 55.7520, lonDeg: 37.6350, timestampMs: 4_000),
                ]),
            ]
        )

        let segments = RideDetailTrackGeometry.computeDisplaySegments(
            track: track,
            activePrivacyZones: [homeZone],
            maskPrivacyZones: true
        )
        XCTAssertEqual(segments.count, 2)
        XCTAssertEqual(segments[0].points.count, 2)
        XCTAssertEqual(segments[1].points.count, 2)
    }

    func test48PointDemElevationProfileFallbackPreservesPeakAndGain() {
        var points: [PersistedTrackPoint] = []
        for idx in 0..<120 {
            let lat = 55.70 + Double(idx) * 0.0005
            let lon = 37.60
            // altitudeMeters deliberately nil to exercise RegionPackDemProvider fallback
            points.append(PersistedTrackPoint(
                latDeg: lat,
                lonDeg: lon,
                timestampMs: Int64(idx) * 10_000,
                altitudeMeters: nil
            ))
        }
        let track = PersistedTrack(
            id: "t-dem",
            rideId: "r-dem",
            segments: [PersistedTrackSegment(index: 0, points: points)]
        )

        let profile = RideElevationProfileSnapshot.compute(track: track) { lat, _ in
            // Sharp peak at idx == 61 (lat == 55.7305)
            let idx = Int(((lat - 55.70) / 0.0005).rounded())
            if idx == 61 { return 245.0 }
            return 100.0 + Double(min(idx, 119 - idx)) * 1.5
        }

        XCTAssertTrue(profile.hasElevationData)
        XCTAssertEqual(profile.elevationProfileMeters.count, 48)
        XCTAssertEqual(profile.peakElevationMeters ?? 0.0, 245.0, accuracy: 0.01)
        XCTAssertTrue(profile.elevationProfileMeters.contains(where: { abs($0 - 245.0) < 0.01 }))
        XCTAssertGreaterThan(profile.elevationGainMeters, 100.0)
        XCTAssertGreaterThan(profile.maxGradePercent, 0.0)
    }

    @MainActor
    func testDeleteCurrentRideDetailPopsToDataTabAndRefreshesHistoryAndTerritory() async {
        let rideId = TraVerseUuidV7Generator.generate()
        var summaries = [
            PersistedRideSummary(
                id: rideId, riderId: "r", title: "To Delete",
                startedAtMs: 1_000_000, endedAtMs: 2_000_000, distanceMeters: 8_000.0,
                unlockedHexCount: 5, provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            ),
        ]
        var deleteCalledForId: String?

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.onLoadRideSummaries = { summaries }
        store.onLoadRideDetail = { id in
            guard id == rideId else { return nil }
            return PersistedRideDetail(
                id: rideId, riderId: "r", title: "To Delete",
                startedAtMs: 1_000_000, endedAtMs: 2_000_000, distanceMeters: 8_000.0,
                unlockedHexIds: [101, 102], track: nil,
                provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            )
        }
        store.onDeleteRide = { id in
            deleteCalledForId = id
            summaries.removeAll { $0.id == id }
            return true
        }

        store.openRideDetail(rideId: rideId)
        await store.waitForRideDetailLoad()
        XCTAssertEqual(store.currentRoute, .rideDetail(rideId: rideId))

        let deleted = await store.deleteCurrentRideDetail()
        await store.waitForRideHistoryRefresh()
        XCTAssertTrue(deleted)
        XCTAssertEqual(deleteCalledForId, rideId)
        XCTAssertEqual(store.currentRoute, .dataHub)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertTrue(store.rideHistory.allSummaries.isEmpty)
    }

    @MainActor
    func testApplyGarageBikesResetsStaleRideHistoryBikeFilterAndPreservesExisting() async {
        let bikeA = PersistedBikeWithMileage(
            bike: PersistedBike(id: TraVerseUuidV7Generator.generate(), name: "Gravel A", valhallaProfile: .lightGravel, isDefault: true),
            totalDistanceMeters: 15_000.0,
            rideCount: 1
        )
        let bikeB = PersistedBikeWithMileage(
            bike: PersistedBike(id: TraVerseUuidV7Generator.generate(), name: "Road B", valhallaProfile: .road, isDefault: false),
            totalDistanceMeters: 10_000.0,
            rideCount: 1
        )
        let summaries: [PersistedRideSummary] = [
            PersistedRideSummary(
                id: TraVerseUuidV7Generator.generate(), riderId: "r", bikeId: bikeA.id, title: "Ride A",
                startedAtMs: 2_000_000, endedAtMs: 3_000_000, distanceMeters: 15_000.0,
                unlockedHexCount: 10, provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            ),
            PersistedRideSummary(
                id: TraVerseUuidV7Generator.generate(), riderId: "r", bikeId: bikeB.id, title: "Ride B",
                startedAtMs: 1_000_000, endedAtMs: 2_000_000, distanceMeters: 10_000.0,
                unlockedHexCount: 5, provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            ),
        ]

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.applyGarageBikes([bikeA, bikeB])
        store.onLoadRideSummaries = { summaries }
        store.refreshRideHistory()
        await store.waitForRideHistoryRefresh()

        store.setRideHistoryBikeFilter(bikeB.id)
        XCTAssertEqual(store.rideHistory.totalRidesCount, 1)

        // Updating bikes while bikeB still exists preserves bikeFilterId
        store.applyGarageBikes([bikeA, bikeB])
        XCTAssertEqual(store.rideHistory.bikeFilterId, bikeB.id)
        XCTAssertEqual(store.rideHistory.totalRidesCount, 1)

        // Deleting bikeB resets stale bikeFilterId to nil and recomputes filtered totals
        store.applyGarageBikes([bikeA])
        XCTAssertNil(store.rideHistory.bikeFilterId)
        XCTAssertEqual(store.rideHistory.totalRidesCount, 2)
        XCTAssertEqual(store.rideHistory.totalDistanceKm, 25.0, accuracy: 0.01)

        // Deleting the last bike also resets an active filter cleanly
        store.setRideHistoryBikeFilter(bikeA.id)
        XCTAssertEqual(store.rideHistory.totalRidesCount, 1)
        store.applyGarageBikes([])
        XCTAssertNil(store.rideHistory.bikeFilterId)
        XCTAssertEqual(store.rideHistory.totalRidesCount, 2)
    }
}
