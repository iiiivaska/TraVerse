import Foundation
import SQLite3
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
import ZIPFoundation
@testable import TraVerseAppUI

private final class Issue168MockNativeCore: NativeCoreBridging, @unchecked Sendable {
    var routedPoints: [RedactedGeoPoint] = []

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        let latBucket = UInt64(max(0, Int(((lat + 90.0) * 10_000.0).rounded())))
        let lonBucket = UInt64(max(0, Int(((lon + 180.0) * 10_000.0).rounded())))
        let resPrefix = UInt64(max(0, resolution)) << 56
        return resPrefix | ((latBucket & 0x0FFF_FFFF) << 28) | (lonBucket & 0x0FFF_FFFF)
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        (cell & 0x00FF_FFFF_FFF0_0000) | (UInt64(max(0, resolution)) << 56)
    }

    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
        NativeTrackClassification(
            integrityFlag: .clean,
            segments: [
                NativeClassifiedSegment(
                    startIndex: 0,
                    endIndex: points.count,
                    classification: .clean,
                    maxSpeedKmh: 20.0,
                    avgGradePct: 0.0,
                    distanceMeters: 1_000.0
                ),
            ],
            pointDiscarded: [Bool](repeating: false, count: points.count),
            suspectedMotorizedCount: 0,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
    }

    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] {
        routedPoints.isEmpty ? waypoints : routedPoints
    }

    func close() {}
}

private struct Issue168StubLocationSession: LocationSessionPort {
    var authorizationStatus: LocationAuthorizationStatus = .authorizedAlways
    func startBackgroundSession(rideId: String) throws {}
    func stopBackgroundSession() {}
}

private struct Issue168StubHk: HealthKitPort { func purgeAllHealthKitData() {} }
private struct Issue168StubRc: RevenueCatEntitlementPort { func fetchRemoteCustomerIdIfOnline() async -> String? { nil } }
private struct Issue168StubRedactor: RedactorPort { func redactMessage(_ raw: String) -> String { raw } }

private struct SqliteBackupStorageBridge: AtlasRideStorage {
    let store: SqliteAtlasMainStore
    let mainURL: URL

    func hasExternalWorkout(_ id: UUID) async throws -> Bool { false }
    func ingestHealthKitRide(json: String) async throws -> Int? { nil }

    func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String] {
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(mainDatabase)
        guard mainDatabase.standardizedFileURL == mainURL.standardizedFileURL else {
            throw CocoaError(.fileReadNoPermission)
        }
        return try store.exportBackupEntriesSync()
    }

    func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int {
        0
    }
}

@MainActor
final class Issue168LiveGarageQuestsTests: XCTestCase {
    private func waitUntil(
        timeoutSeconds: TimeInterval = 2.0,
        pollIntervalNs: UInt64 = 15_000_000,
        condition: @MainActor () -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while Date() < deadline {
            if condition() { return }
            try await Task.sleep(nanoseconds: pollIntervalNs)
        }
    }

    func testBikesCrudMileageRecalculationSafeMigrationAndRidePreservation() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("issue168-bikes-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let dbURL = dir.appendingPathComponent("main.sqlite")

        // Simulate an existing KMP MainDatabase.sq database (7-column bikes table without garage columns) + an existing ride.
        var rawDb: OpaquePointer?
        XCTAssertEqual(sqlite3_open_v2(dbURL.path, &rawDb, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE, nil), SQLITE_OK)
        let preMigrationSQL = """
            CREATE TABLE rides (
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
                source_provider TEXT NOT NULL CHECK (source_provider != 'APPLE_HEALTHKIT'),
                device_manufacturer TEXT,
                device_model TEXT,
                external_source_id TEXT,
                external_source_bundle_id TEXT,
                integrity_flag TEXT NOT NULL,
                social_visibility_eligible INTEGER NOT NULL,
                imported_at_ms INTEGER
            );
            CREATE TABLE ride_hex_witness (
                ride_id TEXT NOT NULL,
                h3_res10 INTEGER NOT NULL,
                provenance_bit INTEGER NOT NULL,
                unlocked_at_ms INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res10),
                FOREIGN KEY (ride_id) REFERENCES rides(id) ON DELETE CASCADE
            );
            CREATE TABLE ride_res7_index (
                ride_id TEXT NOT NULL,
                h3_res7 INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res7),
                FOREIGN KEY (ride_id) REFERENCES rides(id) ON DELETE CASCADE
            );
            CREATE TABLE privacy_zones (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                kind TEXT NOT NULL,
                center_lat_deg REAL NOT NULL,
                center_lon_deg REAL NOT NULL,
                radius_meters REAL NOT NULL CHECK (kind != 'HOME' OR radius_meters >= 500.0),
                jitter_lat_deg REAL NOT NULL,
                jitter_lon_deg REAL NOT NULL,
                created_at_ms INTEGER NOT NULL,
                active INTEGER NOT NULL
            );
            CREATE TABLE bikes (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                brand TEXT,
                model TEXT,
                is_primary INTEGER NOT NULL,
                cumulative_distance_meters REAL NOT NULL,
                created_at_ms INTEGER NOT NULL
            );
            """
        XCTAssertEqual(sqlite3_exec(rawDb, preMigrationSQL, nil, nil, nil), SQLITE_OK)
        sqlite3_close(rawDb)

        let store = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        XCTAssertTrue(try store.listBikesSync().isEmpty)
        XCTAssertEqual(try store.databaseSummarySync().bikeCount, 0)

        let riderId = TraVerseUuidV7Generator.generate()
        let unassignedRide = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: nil,
            title: "Импорт GPX до создания байка",
            startedAtMs: 1_700_010_000_000,
            endedAtMs: 1_700_012_000_000,
            distanceMeters: 7_600.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481727fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "FILE_IMPORT_GPX",
            fixes: [NativeTrackPoint(timestampMs: 1_700_010_000_000, lat: 55.76, lon: 37.63)]
        )
        try store.saveMainRideSync(record: unassignedRide)

        let bikeId = TraVerseUuidV7Generator.generate()
        let initialBike = PersistedBike(
            id: bikeId,
            name: "Shulz Wanderer",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        )
        try store.saveBikeSync(initialBike)

        let afterFirstBike = try store.listBikesWithMileageSync()
        XCTAssertEqual(afterFirstBike.count, 1)
        XCTAssertEqual(afterFirstBike[0].bike.name, "Shulz Wanderer")
        XCTAssertEqual(afterFirstBike[0].bike.valhallaProfile, .lightGravel)
        XCTAssertEqual(afterFirstBike[0].totalDistanceMeters, 7_600.0, accuracy: 0.001)
        XCTAssertEqual(afterFirstBike[0].rideCount, 1)

        let ride1 = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            title: "Утренний круг",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_001_000_000,
            distanceMeters: 12_400.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff, 0x8a1f1d481717fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: [NativeTrackPoint(timestampMs: 1_700_000_000_000, lat: 55.75, lon: 37.62)]
        )
        try store.saveMainRideSync(record: ride1)

        let afterRides = try store.listBikesWithMileageSync()
        XCTAssertEqual(afterRides.count, 1)
        XCTAssertEqual(afterRides[0].totalDistanceMeters, 20_000.0, accuracy: 0.001)
        XCTAssertEqual(afterRides[0].rideCount, 2)
        XCTAssertEqual(afterRides[0].chainKmCurrent, 20)

        // Rename bike & switch Valhalla profile: rides and mileage MUST stay intact across DB reopen.
        let renamedBike = PersistedBike(
            id: bikeId,
            name: "Shulz Boys Don't Cry",
            valhallaProfile: .mtb,
            chainKmOffset: 5.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        )
        try store.saveBikeSync(renamedBike)
        store.close()

        let reopened = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        defer { reopened.close() }
        let afterRestart = try reopened.listBikesWithMileageSync()
        XCTAssertEqual(afterRestart.count, 1)
        XCTAssertEqual(afterRestart[0].bike.name, "Shulz Boys Don't Cry")
        XCTAssertEqual(afterRestart[0].bike.valhallaProfile, .mtb)
        XCTAssertEqual(afterRestart[0].totalDistanceMeters, 20_000.0, accuracy: 0.001)
        XCTAssertEqual(afterRestart[0].rideCount, 2)
        XCTAssertEqual(afterRestart[0].chainKmCurrent, 15)
        XCTAssertEqual(try reopened.persistedRideCountSync(), 2)

        // Bug Hypothesis #2: Deleting a bike MUST NOT delete or corrupt existing rides or backup.
        XCTAssertTrue(try reopened.deleteBikeSync(bikeId: bikeId))
        XCTAssertTrue(try reopened.listBikesSync().isEmpty)
        XCTAssertEqual(try reopened.persistedRideCountSync(), 2)
        XCTAssertTrue(try reopened.hasPersistedRideSync(rideId: ride1.rideId))
        XCTAssertTrue(try reopened.hasPersistedRideSync(rideId: unassignedRide.rideId))
        let backupEntriesAfterDelete = try reopened.exportBackupEntriesSync()
        XCTAssertEqual(backupEntriesAfterDelete["bikes.json"], "[]")
        XCTAssertTrue(backupEntriesAfterDelete["rides.json"]?.contains(ride1.rideId) == true)
    }

    func testManualZipBackupIncludesBikesAndStrictlyExcludesHealthKit() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("issue168-zip-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: root)
        let db = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)
        defer { db.close() }

        // Create a dummy hk.sqlite sibling to verify physical exclusion.
        try FileManager.default.createDirectory(at: paths.healthKitSqliteURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data("healthkit-phi-secret".utf8).write(to: paths.healthKitSqliteURL)

        let bikeId = TraVerseUuidV7Generator.generate()
        try db.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Merida Silex 400",
            valhallaProfile: .road,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        ))
        try db.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "Набережная",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_000_600_000,
            distanceMeters: 8_500.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: [NativeTrackPoint(timestampMs: 1_700_000_000_000, lat: 55.75, lon: 37.62)]
        ))

        let backupAdapter = LiveAtlasBackupAdapter(storage: SqliteBackupStorageBridge(store: db, mainURL: paths.mainSqliteURL))
        let exportDir = root.appendingPathComponent("exports", isDirectory: true)
        let result = try await backupAdapter.exportAtlasZip(mainSqliteURL: paths.mainSqliteURL, destinationDirectoryURL: exportDir)

        let archive = try Archive(url: result.archiveURL, accessMode: .read)
        var entries: [String: String] = [:]
        for entry in archive {
            var data = Data()
            _ = try archive.extract(entry) { data.append($0) }
            entries[entry.path] = String(decoding: data, as: UTF8.self)
        }

        XCTAssertNotNil(entries["bikes.json"])
        XCTAssertTrue(entries["bikes.json"]?.contains("Merida Silex 400") == true)
        XCTAssertTrue(entries["bikes.json"]?.contains(bikeId) == true)
        XCTAssertTrue(entries["bikes.json"]?.contains("ROAD") == true)
        XCTAssertTrue(entries["manifest.json"]?.contains("\"bikeCount\":1") == true)
        XCTAssertTrue(entries["manifest.json"]?.contains("\"includesHealthKitData\":false") == true)

        for (name, content) in entries {
            XCTAssertFalse(name.lowercased().contains("hk.sqlite"))
            XCTAssertFalse(content.contains("APPLE_HEALTHKIT"))
            XCTAssertFalse(content.contains("healthkit-phi-secret"))
        }

        do {
            _ = try await backupAdapter.exportAtlasZip(mainSqliteURL: paths.healthKitSqliteURL, destinationDirectoryURL: exportDir)
            XCTFail("Expected healthKitPhiPathForbidden when targeting hk.sqlite")
        } catch let error as TraVerseAtlasBackupError {
            XCTAssertEqual(error, .healthKitPhiPathForbidden)
        }
    }

    func testValhallaAndDemQuestMetricsAndZeroDemSafety() {
        let core = Issue168MockNativeCore()
        // ~1.11 km north along longitude 37.618423 across 5 points (~278 m per step)
        let route: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6184),
            RedactedGeoPoint(latDeg: 55.7525, lonDeg: 37.6184),
            RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6184),
            RedactedGeoPoint(latDeg: 55.7575, lonDeg: 37.6184),
            RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6184),
        ]
        let alreadyUnlockedCell = try! core.latLngToCell(lat: route[0].latDeg, lon: route[0].lonDeg, resolution: 10)

        let syntheticDem: NativeElevationProvider = { lat, _ in
            switch lat {
            case ..<55.7510: return 120.0
            case ..<55.7535: return 134.0 // +14 m over ~278 m (~5.0%)
            case ..<55.7560: return 130.0 // -4 m
            case ..<55.7585: return 152.0 // +22 m over ~278 m (~7.9%)
            default: return 145.0
            }
        }

        let metrics = QuestRouteMetricsCalculator.compute(
            routePoints: route,
            alreadyUnlockedCells: [alreadyUnlockedCell],
            nativeCore: core,
            elevationProvider: syntheticDem,
            profile: .lightGravel,
            regionName: "Moscow Center"
        )

        XCTAssertEqual(metrics.distanceMeters, 1_111.9, accuracy: 25.0)
        XCTAssertEqual(metrics.estimatedMinutes, 4)
        XCTAssertGreaterThan(metrics.totalRouteHexCount, 1)
        XCTAssertEqual(metrics.newHexCount, metrics.totalRouteHexCount - 1)
        XCTAssertTrue(metrics.hasDemData)
        XCTAssertEqual(metrics.elevationGainMeters, 36.0, accuracy: 0.5)
        XCTAssertEqual(metrics.peakElevationMeters ?? 0, 152.0, accuracy: 0.1)
        XCTAssertEqual(metrics.maxGradePercent, 7.9, accuracy: 0.5)
        XCTAssertEqual(metrics.elevationProfileMeters.count, 5)
        XCTAssertTrue(metrics.questTitle.contains("Moscow Center"))

        // Bug Hypothesis #1: Missing DEM / empty route / single point / zero-length route MUST NEVER crash or divide by zero.
        let noDemMetrics = QuestRouteMetricsCalculator.compute(
            routePoints: route,
            alreadyUnlockedCells: [],
            nativeCore: core,
            elevationProvider: { _, _ in nil },
            profile: .city,
            regionName: "Moscow Center"
        )
        XCTAssertFalse(noDemMetrics.hasDemData)
        XCTAssertEqual(noDemMetrics.elevationGainMeters, 0.0)
        XCTAssertEqual(noDemMetrics.maxGradePercent, 0.0)
        XCTAssertNil(noDemMetrics.peakElevationMeters)
        XCTAssertTrue(noDemMetrics.elevationProfileMeters.isEmpty)
        XCTAssertFalse(noDemMetrics.maxGradePercent.isNaN)
        XCTAssertFalse(noDemMetrics.maxGradePercent.isInfinite)

        let emptyMetrics = QuestRouteMetricsCalculator.compute(routePoints: [], nativeCore: core, elevationProvider: syntheticDem)
        XCTAssertEqual(emptyMetrics.distanceMeters, 0.0)
        XCTAssertEqual(emptyMetrics.estimatedMinutes, 0)
        XCTAssertFalse(emptyMetrics.hasDemData)

        let singlePointMetrics = QuestRouteMetricsCalculator.compute(routePoints: [route[0]], nativeCore: core, elevationProvider: syntheticDem)
        XCTAssertEqual(singlePointMetrics.distanceMeters, 0.0)
        XCTAssertEqual(singlePointMetrics.estimatedMinutes, 0)

        let zeroLengthMetrics = QuestRouteMetricsCalculator.compute(routePoints: [route[0], route[0]], nativeCore: core, elevationProvider: syntheticDem)
        XCTAssertEqual(zeroLengthMetrics.distanceMeters, 0.0)
        XCTAssertEqual(zeroLengthMetrics.maxGradePercent, 0.0)
        XCTAssertFalse(zeroLengthMetrics.maxGradePercent.isNaN)

        // Chart normalization safety checks (empty, single, flat, NaN, normal)
        let emptyChart = TraVerseElevationProfileChart.normalizedChartPoints(samples: [])
        XCTAssertEqual(emptyChart.points.count, 2)
        XCTAssertNil(emptyChart.peakIndex)
        XCTAssertTrue(emptyChart.points.allSatisfy { $0.x.isFinite && $0.y.isFinite })

        let flatChart = TraVerseElevationProfileChart.normalizedChartPoints(samples: [140.0, 140.0, 140.0, .nan])
        XCTAssertEqual(flatChart.points.count, 3)
        XCTAssertTrue(flatChart.points.allSatisfy { $0.x.isFinite && $0.y.isFinite })

        let normalChart = TraVerseElevationProfileChart.normalizedChartPoints(samples: metrics.elevationProfileMeters)
        XCTAssertEqual(normalChart.points.count, 5)
        XCTAssertEqual(normalChart.peakIndex, 3)
        XCTAssertTrue(normalChart.points.allSatisfy { $0.x.isFinite && $0.y.isFinite })

        // Verify waypoint regeneration rotates directions cleanly.
        let center = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)
        let q0 = QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: nil, variantIndex: 0)
        let q1 = QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: nil, variantIndex: 1)
        XCTAssertNotEqual(q0.sectorTitle, q1.sectorTitle)
        XCTAssertNotEqual(q0.waypoints.last, q1.waypoints.last)

        // Apply both real DEM metrics and no-DEM metrics into store & render Relief view cleanly.
        let store = TraVerseUiStore(
            initialRoute: .mapReliefModeToggle,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            postRide: .liveEmpty,
            bulkImport: .liveEmpty,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            manualBackup: .liveEmpty,
            paywall: .liveEmpty,
            healthKitOnboarding: .liveEmpty
        )
        store.applyQuestMetrics(noDemMetrics)
        XCTAssertEqual(store.atlasMap.reliefPeakLabel, "НЕТ DEM")
        XCTAssertEqual(store.atlasMap.reliefElevationGainText, "0 М")
        XCTAssertTrue(store.atlasMap.reliefElevationSamplesMeters.isEmpty)
        assertRendersCleanly(store: store)

        store.applyQuestMetrics(metrics)
        XCTAssertEqual(store.atlasMap.reliefElevationGainText, "+36 М")
        XCTAssertEqual(store.atlasMap.reliefPeakLabel, "152 М · ПИК")
        XCTAssertEqual(store.atlasMap.reliefElevationSamplesMeters.count, 5)
        XCTAssertEqual(store.atlasMap.questEstimatedMinutes, 4)
        XCTAssertTrue(store.atlasMap.questPrimaryMetaLight.contains("1.1 КМ"))
        assertRendersCleanly(store: store)
    }

    func testProductionCleanStartHasZeroPreviewDefaultStringsAndLivePrivacyZoneAndGaragePersist() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("issue168-prod-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: root)
        let db = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)
        defer { db.close() }

        let core = Issue168MockNativeCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let riderId = TraVerseUuidV7Generator.generate()
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: db,
            riderID: riderId,
            nativeCore: core,
            walRecorder: wal
        )
        try bridge.loadPersistedState()

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: core,
            locationSession: Issue168StubLocationSession(),
            healthKit: Issue168StubHk(),
            entitlements: Issue168StubRc(),
            redactor: Issue168StubRedactor(),
            screens: bridge.makeScreenBundle()
        )
        defer { graph.close() }

        let store = TraVerseUiStore(
            appGraph: graph,
            initialRoute: .mapHomeDefault,
            intentForwarder: bridge,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            postRide: .liveEmpty,
            bulkImport: .liveEmpty,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            manualBackup: .liveEmpty,
            paywall: .liveEmpty,
            healthKitOnboarding: .liveEmpty
        )
        bridge.attach(store: store)
        store.onRefreshDatabaseSummary = { [weak store] in
            if let summary = try? db.databaseSummarySync() {
                store?.applyDatabaseSummary(summary)
            }
        }
        store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        store.applyDatabaseSummary(try db.databaseSummarySync())

        // Clean start MUST contain ZERO previewDefault strings across every snapshot.
        let allStrings = [
            store.atlasMap.locationTitle,
            store.atlasMap.activePackName,
            store.atlasMap.activePackSizeLabel,
            store.atlasMap.questEyebrowLight,
            store.atlasMap.questTitleLight,
            store.atlasMap.questSubtitleLight,
            store.atlasMap.questPrimaryMetaLight,
            store.atlasMap.questSecondaryMetaLight,
            store.atlasMap.reliefElevationGainText,
            store.atlasMap.reliefMaxGradeText,
            store.atlasMap.reliefPeakLabel,
            store.atlasMap.reliefSurfaceText,
            store.postRide.districtSummaryTitle,
            store.bulkImport.archiveName,
            store.bulkImport.matchedBikeName,
            store.bikeGarage.bikeName,
            store.bikeGarage.totalDistanceLabel,
            store.manualBackup.mainSqliteRidesSummary,
            store.manualBackup.unlockedHexSummary,
            store.manualBackup.garageAndPrivacySummary,
            store.manualBackup.lastSnapshotTimestamp,
        ].joined(separator: " | ")

        let forbidden = [
            "Амстердам",
            "export_strava_2026",
            "Canyon Grizl CF 7",
            "1 822 ГЕКСА",
            "Ботанический квартал",
            "6.8 КМ",
            "+142 М",
            "МАКС 5.4%",
            "1 428 КМ",
            "48 RIDE",
        ]
        for token in forbidden {
            XCTAssertFalse(allStrings.contains(token), "Forbidden previewDefault token '\(token)' leaked into production store")
        }
        XCTAssertTrue(store.manualBackup.mainSqliteRidesSummary.hasPrefix("0 RIDE ·"))
        XCTAssertEqual(store.manualBackup.unlockedHexSummary, "0 ГЕКСОВ")
        XCTAssertEqual(store.manualBackup.garageAndPrivacySummary, "0 BIKE · 0 ЗОН")

        // Save Privacy Zone -> MUST stay on .settingsPrivacyZoneEdit with green toast + updated counters.
        store.navigate(to: .settingsPrivacyZoneEdit)
        store.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423))
        store.updatePrivacyZoneRadius(normalizedValue: 0.25)
        store.savePrivacyZone()

        XCTAssertEqual(store.currentRoute, .settingsPrivacyZoneEdit)
        XCTAssertNotNil(store.privacyZone.statusMessage)
        XCTAssertNil(store.privacyZone.errorMessage)
        try await waitUntil {
            store.privacyZone.activeZoneCount == 1 &&
                store.atlasMap.privacyZoneMasked &&
                store.manualBackup.garageAndPrivacySummary.contains("1 ЗОНА")
        }
        XCTAssertEqual(store.privacyZone.activeZoneCount, 1)
        XCTAssertTrue(store.atlasMap.privacyZoneMasked)
        XCTAssertEqual(store.manualBackup.garageAndPrivacySummary, "0 BIKE · 1 ЗОНА")

        // Add bike in Garage -> record ride -> recalculate mileage -> verify backup summary reflects real DB.
        store.navigate(to: .garageBikeDetail)
        XCTAssertTrue(store.saveGarageBike(name: "Format 5222", profile: .lightGravel, isDefault: true))
        try await waitUntil {
            store.bikeGarage.bikeCount == 1 &&
                store.bikeGarage.bikeName == "Format 5222" &&
                store.manualBackup.garageAndPrivacySummary == "1 BIKE · 1 ЗОНА"
        }
        XCTAssertEqual(store.bikeGarage.totalDistanceLabel, "0 КМ")
        XCTAssertEqual(store.bikeGarage.valhallaProfileTag, "ЛЁГКИЙ ГРЕВЕЛ")

        let recoveredRide = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [
                NativeTrackPoint(timestampMs: 1_000, lat: 55.75, lon: 37.61),
                NativeTrackPoint(timestampMs: 120_000, lat: 55.78, lon: 37.61),
            ],
            unlockedCells: [0x8a1f1d481707fff, 0x8a1f1d481717fff, 0x8a1f1d481727fff],
            startH3Res8: 0x881f1d4817fffff,
            distanceMeters: 6_400.0,
            startedAtMs: 1_000,
            endedAtMs: 120_000,
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean
        )
        _ = try bridge.persistRecoveredRideSync(recoveredRide, title: "Тест Гаража")
        store.applyRecoveredWalRide(recoveredRide)
        store.recalculateGarageMileage()

        try await waitUntil {
            store.bikeGarage.rideCount == 1 &&
                store.bikeGarage.totalDistanceLabel == "6.4 КМ" &&
                store.manualBackup.mainSqliteRidesSummary.hasPrefix("1 RIDE ·") &&
                store.manualBackup.unlockedHexSummary == "3 ГЕКСА"
        }
        XCTAssertEqual(store.bikeGarage.rideCount, 1)
        XCTAssertEqual(store.bikeGarage.totalDistanceLabel, "6.4 КМ")
        XCTAssertEqual(store.manualBackup.unlockedHexSummary, "3 ГЕКСА")
        XCTAssertEqual(store.manualBackup.garageAndPrivacySummary, "1 BIKE · 1 ЗОНА")
    }

    func testPreExistingRidesBindToFirstBikeAndNeverJumpAcrossSecondBikeOrRename() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("issue168-p1-2-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let dbURL = dir.appendingPathComponent("main.sqlite")
        let db = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        defer { db.close() }

        let riderId = TraVerseUuidV7Generator.generate()
        for (idx, meters) in [5_000.0, 10_000.0].enumerated() {
            try db.saveMainRideSync(record: AtlasMainRideRecord(
                rideId: TraVerseUuidV7Generator.generate(),
                riderId: riderId,
                bikeId: nil,
                title: "Pre-bike ride \(idx + 1)",
                startedAtMs: 1_700_000_000_000 + Int64(idx) * 3_600_000,
                endedAtMs: 1_700_000_900_000 + Int64(idx) * 3_600_000,
                distanceMeters: meters,
                startH3Res8: 0x881f1d4817fffff,
                unlockedHexIds: [0x8a1f1d481707fff + UInt64(idx)],
                res7FilterHexIds: [0x871f1d481ffffff],
                fixes: [NativeTrackPoint(timestampMs: 1_700_000_000_000, lat: 55.75, lon: 37.62)]
            ))
        }

        // First bike explicitly adopts prior bike_id IS NULL rides.
        let bikeAId = TraVerseUuidV7Generator.generate()
        try db.saveBikeSync(PersistedBike(
            id: bikeAId,
            name: "Bike A",
            valhallaProfile: .road,
            isDefault: true,
            createdAtMs: 1_700_010_000_000
        ))
        var stats = try db.listBikesWithMileageSync()
        XCTAssertEqual(stats.count, 1)
        XCTAssertEqual(stats[0].id, bikeAId)
        XCTAssertEqual(stats[0].totalDistanceMeters, 15_000.0, accuracy: 0.001)
        XCTAssertEqual(stats[0].rideCount, 2)

        // Adding Bike B (non-default, or even making Bike B default) MUST NOT move Bike A's mileage onto Bike B.
        let bikeBId = TraVerseUuidV7Generator.generate()
        try db.saveBikeSync(PersistedBike(
            id: bikeBId,
            name: "Bike B",
            valhallaProfile: .mtb,
            isDefault: true,
            createdAtMs: 1_700_020_000_000
        ))
        stats = try db.listBikesWithMileageSync()
        let bikeA = try XCTUnwrap(stats.first(where: { $0.id == bikeAId }))
        let bikeB = try XCTUnwrap(stats.first(where: { $0.id == bikeBId }))
        XCTAssertEqual(bikeA.totalDistanceMeters, 15_000.0, accuracy: 0.001)
        XCTAssertEqual(bikeA.rideCount, 2)
        XCTAssertEqual(bikeB.totalDistanceMeters, 0.0, accuracy: 0.001)
        XCTAssertEqual(bikeB.rideCount, 0)

        // Renaming Bike A preserves Bike A's mileage and Bike B's default flag when isDefault=false is passed.
        try db.saveBikeSync(PersistedBike(
            id: bikeAId,
            name: "Bike A Renamed",
            valhallaProfile: .road,
            isDefault: false,
            createdAtMs: 1_700_010_000_000
        ))
        stats = try db.listBikesWithMileageSync()
        let renamedA = try XCTUnwrap(stats.first(where: { $0.id == bikeAId }))
        let unchangedB = try XCTUnwrap(stats.first(where: { $0.id == bikeBId }))
        XCTAssertEqual(renamedA.bike.name, "Bike A Renamed")
        XCTAssertFalse(renamedA.bike.isDefault)
        XCTAssertTrue(unchangedB.bike.isDefault)
        XCTAssertEqual(renamedA.totalDistanceMeters, 15_000.0, accuracy: 0.001)
        XCTAssertEqual(unchangedB.totalDistanceMeters, 0.0, accuracy: 0.001)

        // Deleting Bike A keeps historical rides intact without dumping them onto Bike B.
        XCTAssertTrue(try db.deleteBikeSync(bikeId: bikeAId))
        XCTAssertEqual(try db.persistedRideCountSync(), 2)
        stats = try db.listBikesWithMileageSync()
        XCTAssertEqual(stats.count, 1)
        XCTAssertEqual(stats[0].id, bikeBId)
        XCTAssertEqual(stats[0].totalDistanceMeters, 0.0, accuracy: 0.001)
        XCTAssertEqual(stats[0].rideCount, 0)
    }

    func testIngestRideAndKmpUpdatePreserveRoadProfileChainOffsetAndCustomLimits() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("issue168-p1-1-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let dbURL = dir.appendingPathComponent("main.sqlite")
        let db = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        defer { db.close() }

        let bikeId = TraVerseUuidV7Generator.generate()
        try db.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Specialized Tarmac",
            valhallaProfile: .road,
            chainKmOffset: 37.5,
            chainKmLimit: 450.0,
            padsKmOffset: 110.0,
            padsKmLimit: 1800.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        ))

        let ride = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "Imported Road Ride",
            startedAtMs: 1_700_010_000_000,
            endedAtMs: 1_700_013_600_000,
            distanceMeters: 52_500.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "FILE_IMPORT_GPX",
            fixes: [NativeTrackPoint(timestampMs: 1_700_010_000_000, lat: 55.75, lon: 37.62)]
        )
        _ = try db.ingestMainRideSync(record: ride)

        // Also simulate a fresh KMP restore where only the 7 KMP columns were inserted (brand = "ROAD", valhalla_profile = '').
        let restoredBikeId = TraVerseUuidV7Generator.generate()
        try SqliteAtlasMainStore.withReadWriteDatabase(at: dbURL) { handle in
            let insertSql = """
                INSERT INTO bikes(id, name, brand, model, is_primary, cumulative_distance_meters, created_at_ms)
                VALUES ('\(restoredBikeId)', 'Restored Gravel', 'LIGHT_GRAVEL', NULL, 0, 0.0, 1700020000000);
                """
            XCTAssertEqual(sqlite3_exec(handle, insertSql, nil, nil, nil), SQLITE_OK)
            try SqliteAtlasMainStore.reconcileRestoredBikeGarageColumns(in: handle)
        }

        let bikes = try db.listBikesWithMileageSync()
        let tarmac = try XCTUnwrap(bikes.first(where: { $0.id == bikeId }))
        XCTAssertEqual(tarmac.bike.valhallaProfile, .road)
        XCTAssertEqual(tarmac.bike.chainKmOffset, 37.5, accuracy: 0.001)
        XCTAssertEqual(tarmac.bike.chainKmLimit, 450.0, accuracy: 0.001)
        XCTAssertEqual(tarmac.bike.padsKmOffset, 110.0, accuracy: 0.001)
        XCTAssertEqual(tarmac.bike.padsKmLimit, 1800.0, accuracy: 0.001)
        XCTAssertTrue(tarmac.bike.isDefault)
        XCTAssertEqual(tarmac.totalDistanceMeters, 52_500.0, accuracy: 0.001)
        XCTAssertEqual(tarmac.chainKmCurrent, 15)

        let restored = try XCTUnwrap(bikes.first(where: { $0.id == restoredBikeId }))
        XCTAssertEqual(restored.bike.valhallaProfile, .lightGravel)
    }

    func testChainWearScrubberUpdatesMemoryOnlyDuringDragAndCommitsOnceOffMainThreadOnEnd() async {
        final class SpyBikeSaveForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
            private let lock = NSLock()
            private var _calls: [(id: String?, offset: Double?, isDefault: Bool, onMainThread: Bool)] = []

            var calls: [(id: String?, offset: Double?, isDefault: Bool, onMainThread: Bool)] {
                lock.withLock { _calls }
            }

            func startRide(title: String?) -> Bool { true }
            func loadPostRideSummary(rideId: String) {}
            func loadCompletedRideSummaryIfAvailable() {}
            func prepareExportPreview(seed: Int64, forSocialShare: Bool) {}
            func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { true }
            func startActivityImport(fileURLs: [URL]) -> Bool { false }
            func overrideQuarantinedDescent() {}
            func selectPaywallSku(_ sku: TraVersePaywallSku) {}
            func purchaseSelectedSku() {}
            func continueFree() {}

            func saveBike(id: String?, name: String, profile: BikeValhallaProfile, chainKmOffset: Double?, isDefault: Bool) -> Bool {
                let onMain = Thread.isMainThread
                lock.withLock {
                    _calls.append((id, chainKmOffset, isDefault, onMain))
                }
                return true
            }
        }

        let spy = SpyBikeSaveForwarder()
        let bikeId = TraVerseUuidV7Generator.generate()
        let persistedBike = PersistedBike(
            id: bikeId,
            name: "Gravel One",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            isDefault: false,
            createdAtMs: 1_700_000_000_000
        )
        let store = TraVerseUiStore(
            initialRoute: .garageBikeDetail,
            intentForwarder: spy,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            postRide: .liveEmpty,
            bulkImport: .liveEmpty,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            manualBackup: .liveEmpty,
            paywall: .liveEmpty,
            healthKitOnboarding: .liveEmpty
        )
        store.applyGarageBikes([
            PersistedBikeWithMileage(bike: persistedBike, totalDistanceMeters: 200_000.0, rideCount: 5),
        ])

        // Simulate 25 rapid DragGesture.onChanged ticks -> ZERO SQLite/forwarder writes during drag.
        for step in 1...25 {
            store.updateChainWearScrubber(Double(step) / 25.0)
        }
        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 300)
        XCTAssertEqual(spy.calls.count, 0, "DragGesture.onChanged must never write to SQLite on every tick")

        // Commit once on DragGesture.onEnded -> executes off MainActor exactly once.
        store.commitChainWearScrubber(0.5)
        await store.waitForPendingChainWearCommit()

        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 150)
        XCTAssertEqual(spy.calls.count, 1)
        XCTAssertEqual(spy.calls.first?.id, bikeId)
        XCTAssertEqual(spy.calls.first?.offset ?? -1.0, 50.0, accuracy: 0.001)
        XCTAssertEqual(spy.calls.first?.isDefault, false)
        XCTAssertEqual(spy.calls.first?.onMainThread, false, "Chain wear commit must run off the MainActor")
    }

    private func assertRendersCleanly(store: TraVerseUiStore, file: StaticString = #filePath, line: UInt = #line) {
        let root = TraVerseRootView(store: store)
        XCTAssertNotNil(root.body, file: file, line: line)
        #if os(macOS)
        let renderer = ImageRenderer(content: root.environment(\.tvSnapshotDisableScroll, true))
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage, "Failed to render route \(store.currentRoute.rawValue)", file: file, line: line)
        #endif
    }
}
