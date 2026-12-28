import Compression
import Foundation
import MapFogEngine
import SQLite3
import TraVerseAppCore
@testable import TraVerseAppUI
import TraVerseDesignSystem
import XCTest

final class RideDetailPerfAndHkTimeLapseTests: XCTestCase {

    // MARK: - Helpers

    private struct FakeHealthKitStore: CyclingWorkoutReading {
        let workouts: [CyclingWorkout]
        func authorizedCyclingWorkouts() async throws -> [CyclingWorkout] { workouts }
    }

    private final class CapturingAtlasRideStorage: AtlasRideStorage, @unchecked Sendable {
        private let lock = NSLock()
        private var _ingestedPayloads: [String] = []
        var ingestedPayloads: [String] { lock.withLock { _ingestedPayloads } }

        func hasExternalWorkout(_ id: UUID) async throws -> Bool { false }
        func ingestHealthKitRide(json: String) async throws -> Int? {
            lock.withLock { _ingestedPayloads.append(json) }
            return 1
        }
        func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String] { [:] }
        func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int { 0 }
    }

    private struct H3StubNativeCore: NativeCoreBridging {
        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
        }

        func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
            NativeTrackClassification(
                integrityFlag: .clean,
                segments: [
                    NativeClassifiedSegment(
                        startIndex: 0,
                        endIndex: points.count,
                        classification: .clean,
                        maxSpeedKmh: 25.0,
                        avgGradePct: 1.0,
                        distanceMeters: 1_000.0
                    ),
                ],
                pointDiscarded: [Bool](repeating: false, count: points.count),
                suspectedMotorizedCount: 0,
                teleportBreakCount: 0,
                unverifiedNoTimestampCount: 0
            )
        }

        func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] {
            var cells = Set<UInt64>()
            for pt in points {
                if let cell = H3CellGeometry.latLngToCell(lat: pt.lat, lon: pt.lon, resolution: resolution) {
                    cells.insert(cell)
                }
            }
            return cells.sorted()
        }

        func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
            H3CellGeometry.latLngToCell(lat: lat, lon: lon, resolution: resolution) ?? 0
        }

        func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
            guard let pt = H3CellGeometry.cellToLatLng(cell) else { return (0.0, 0.0) }
            return (pt.latDeg, pt.lonDeg)
        }

        func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
            guard let pt = H3CellGeometry.cellToLatLng(cell) else { return cell }
            return H3CellGeometry.latLngToCell(lat: pt.latDeg, lon: pt.lonDeg, resolution: resolution) ?? cell
        }

        func gridDiskK1(_ cell: UInt64) throws -> [UInt64] {
            H3CellGeometry.gridDiskK1(cell)
        }

        func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data { data }
        func close() {}
    }

    private func buildTvhxData(_ cells: [UInt64: Int16]) -> Data {
        let sorted = cells.keys.sorted()
        var body = Data(capacity: sorted.count * 12)
        for h3 in sorted {
            var leH3 = h3.littleEndian
            withUnsafeBytes(of: &leH3) { body.append(contentsOf: $0) }
            var leElev = UInt16(bitPattern: cells[h3]!).littleEndian
            withUnsafeBytes(of: &leElev) { body.append(contentsOf: $0) }
            body.append(contentsOf: [0, 0])
        }
        let crc = crc32IEEE(body)
        var out = Data(capacity: 24 + body.count)
        out.append(contentsOf: [0x54, 0x56, 0x48, 0x58])
        var version = UInt16(1).littleEndian
        withUnsafeBytes(of: &version) { out.append(contentsOf: $0) }
        out.append(10)
        out.append(0)
        var count = UInt32(sorted.count).littleEndian
        withUnsafeBytes(of: &count) { out.append(contentsOf: $0) }
        out.append(contentsOf: [UInt8](repeating: 0, count: 8))
        var leCrc = crc.littleEndian
        withUnsafeBytes(of: &leCrc) { out.append(contentsOf: $0) }
        out.append(body)
        return out
    }

    private func crc32IEEE(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in data {
            crc ^= UInt32(byte)
            for _ in 0..<8 {
                let mask = UInt32(bitPattern: -Int32(crc & 1))
                crc = (crc >> 1) ^ (0xEDB8_8320 & mask)
            }
        }
        return ~crc
    }

    private func createHealthKitDatabaseWithCanonicalSchema(
        at url: URL,
        rides: [(id: String, riderId: String, title: String?, startedAtMs: Int64, endedAtMs: Int64, distanceMeters: Double, trackJson: String?, hexIds: [UInt64])]
    ) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        var db: OpaquePointer?
        guard sqlite3_open_v2(url.path, &db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil) == SQLITE_OK,
              let handle = db else {
            if let db { sqlite3_close(db) }
            throw CocoaError(.fileWriteUnknown)
        }
        defer { sqlite3_close(handle) }

        let ddl = """
            PRAGMA journal_mode = WAL;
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
            """
        guard sqlite3_exec(handle, ddl, nil, nil, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }

        let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        for r in rides {
            var rideStmt: OpaquePointer?
            defer { sqlite3_finalize(rideStmt) }
            let insertRide = """
                INSERT INTO hk_rides (
                    id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms,
                    distance_meters, start_h3_res8, h3_library_version, hex_set_format_version,
                    track_json, source_provider, external_source_id, external_source_bundle_id,
                    integrity_flag, social_visibility_eligible, imported_at_ms
                ) VALUES (?, ?, NULL, NULL, ?, ?, ?, ?, 613036919424548863, 4, 1, ?, 'APPLE_HEALTHKIT', ?, 'com.apple.workout', 'CLEAN', 0, ?);
                """
            guard sqlite3_prepare_v2(handle, insertRide, -1, &rideStmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            sqlite3_bind_text(rideStmt, 1, r.id, -1, transient)
            sqlite3_bind_text(rideStmt, 2, r.riderId, -1, transient)
            if let title = r.title {
                sqlite3_bind_text(rideStmt, 3, title, -1, transient)
            } else {
                sqlite3_bind_null(rideStmt, 3)
            }
            sqlite3_bind_int64(rideStmt, 4, r.startedAtMs)
            sqlite3_bind_int64(rideStmt, 5, r.endedAtMs)
            sqlite3_bind_double(rideStmt, 6, r.distanceMeters)
            if let trackJson = r.trackJson {
                sqlite3_bind_text(rideStmt, 7, trackJson, -1, transient)
            } else {
                sqlite3_bind_null(rideStmt, 7)
            }
            sqlite3_bind_text(rideStmt, 8, "ext-\(r.id)", -1, transient)
            sqlite3_bind_int64(rideStmt, 9, r.endedAtMs)
            guard sqlite3_step(rideStmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }

            var hexStmt: OpaquePointer?
            defer { sqlite3_finalize(hexStmt) }
            guard sqlite3_prepare_v2(handle, "INSERT INTO hk_hex_witness (ride_id, h3_res10, unlocked_at_ms) VALUES (?, ?, ?);", -1, &hexStmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            for cell in r.hexIds {
                sqlite3_reset(hexStmt)
                sqlite3_clear_bindings(hexStmt)
                sqlite3_bind_text(hexStmt, 1, r.id, -1, transient)
                sqlite3_bind_int64(hexStmt, 2, Int64(bitPattern: cell))
                sqlite3_bind_int64(hexStmt, 3, r.startedAtMs)
                guard sqlite3_step(hexStmt) == SQLITE_DONE else {
                    throw CocoaError(.fileWriteUnknown)
                }
            }
        }
    }

    // MARK: - Part 1 Perf Regression Tests

    @MainActor
    func testRideDetail7200PointHkTrackPrepUnder150msWithSingleDemScanAndZeroScrubZoneQueries() async throws {
        let core = H3StubNativeCore()
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("dem-perf-\(UUID().uuidString)")
        let packDir = root.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
        try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        // Build a 7,200-point 2-hour 1Hz Apple Health track with altitudeMeters == nil
        let pointCount = 7_200
        let startMs: Int64 = 1_750_000_000_000
        var points: [PersistedTrackPoint] = []
        points.reserveCapacity(pointCount)
        var demCells: [UInt64: Int16] = [:]
        for i in 0..<pointCount {
            let lat = 55.7000 + Double(i) * 0.000015
            let lon = 37.6000 + Double(i) * 0.000010
            points.append(PersistedTrackPoint(
                latDeg: lat,
                lonDeg: lon,
                timestampMs: startMs + Int64(i) * 1_000,
                altitudeMeters: nil
            ))
            if i % 40 == 0 || i == pointCount - 1 {
                let cell = try core.latLngToCell(lat: lat, lon: lon, resolution: 10)
                let elev = Int16(130 + Int(sin(Double(i) / 400.0) * 40.0))
                for ringCell in try core.gridDiskK1(cell) {
                    demCells[ringCell] = elev
                }
            }
        }
        // Fill exact cells for every anchor so DEM lookup hits real values
        for i in stride(from: 0, to: pointCount, by: 10) {
            let cell = try core.latLngToCell(lat: points[i].latDeg, lon: points[i].lonDeg, resolution: 10)
            if demCells[cell] == nil {
                let elev = Int16(130 + Int(sin(Double(i) / 400.0) * 40.0))
                demCells[cell] = elev
            }
        }
        let target = packDir.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
        try buildTvhxData(demCells).write(to: target)

        let demProvider = RegionPackDemProvider(regionPacksDirectory: root, nativeCore: core)

        // Direct batched API check over all 7,200 points: <= 1 directory scan
        let batchPoints = points.map { (lat: $0.latDeg, lng: $0.lonDeg) }
        let batchResult = demProvider.elevationMetersBatch(points: batchPoints)
        XCTAssertEqual(batchResult.count, pointCount)
        XCTAssertGreaterThan(batchResult.compactMap { $0 }.count, pointCount / 2)
        XCTAssertEqual(demProvider.directoryScanCount, 1, "Batch lookup must perform at most 1 filesystem scan")
        XCTAssertEqual(demProvider.reloadCount, 1)

        // Fresh provider for end-to-end RideDetail load benchmark
        let detailDemProvider = RegionPackDemProvider(regionPacksDirectory: root, nativeCore: core)
        let rideId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let summary = PersistedRideSummary(
            id: rideId,
            riderId: riderId,
            title: "Утренний заезд Apple Health",
            startedAtMs: startMs,
            endedAtMs: startMs + Int64(pointCount) * 1_000,
            distanceMeters: 42_500.0,
            unlockedHexCount: 88,
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                externalSourceId: "hk-7200",
                externalSourceBundleId: "com.apple.workout",
                integrityFlag: .clean,
                socialVisibilityEligible: false
            )
        )
        let fullRide = PersistedRideDetail(
            id: rideId,
            riderId: riderId,
            title: summary.title,
            startedAtMs: summary.startedAtMs,
            endedAtMs: summary.endedAtMs,
            distanceMeters: summary.distanceMeters,
            unlockedHexIds: Array(demCells.keys.prefix(88)),
            track: PersistedTrack(
                id: TraVerseUuidV7Generator.generate(),
                rideId: rideId,
                segments: [PersistedTrackSegment(index: 0, points: points)]
            ),
            provenance: summary.provenance
        )

        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7000,
            centerLonDeg: 37.6000,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: startMs - 10_000,
            active: true
        )

        let zoneQueryLock = NSLock()
        var activeZoneQueries = 0

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.rideHistory.allSummaries = [summary]
        store.onActivePrivacyZones = {
            zoneQueryLock.withLock { activeZoneQueries += 1 }
            return [homeZone]
        }
        store.onResolveElevationMeters = detailDemProvider.elevationProvider
        store.onResolveElevationMetersBatch = { pts in
            detailDemProvider.elevationMetersBatch(points: pts)
        }
        store.onLoadRideDetail = { id in
            id == rideId ? fullRide : nil
        }

        let t0 = CFAbsoluteTimeGetCurrent()
        store.loadRideDetail(rideId: rideId)

        // Frame 1 instant hydration check (< 16 ms): header summary available synchronously before background prep finishes
        XCTAssertEqual(store.rideDetail.ride?.id, rideId)
        XCTAssertEqual(store.rideDetail.ride?.title, "Утренний заезд Apple Health")
        XCTAssertEqual(store.rideDetail.displayedUnlockedHexCount, 88)
        XCTAssertTrue(store.rideDetail.isLoading)

        await store.waitForRideDetailLoad()
        let elapsedMs = (CFAbsoluteTimeGetCurrent() - t0) * 1_000.0

        XCTAssertFalse(store.rideDetail.isLoading)
        XCTAssertLessThan(elapsedMs, 150.0, "7,200-point RideDetail background prep must finish in < 150 ms (was \(elapsedMs) ms)")
        XCTAssertLessThanOrEqual(detailDemProvider.directoryScanCount, 1, "DEM directory scans must be <= 1 across 7,200 points")
        XCTAssertTrue(store.rideDetail.elevationProfile.hasElevationData)
        XCTAssertEqual(store.rideDetail.elevationProfile.elevationProfileMeters.count, 48)
        XCTAssertEqual(store.rideDetail.ride?.track?.segments.first?.points.count, pointCount, "Raw track preserved intact")
        let mapVertices = store.rideDetail.mapDisplaySegments.reduce(0) { $0 + $1.points.count }
        XCTAssertLessThanOrEqual(mapVertices, 1_500, "MapLibre display segments must be simplified to <= 1,500 vertices")
        XCTAssertGreaterThanOrEqual(mapVertices, 2)

        // 60 Hz chart scrubbing MUST perform 0 calls to onActivePrivacyZones
        let queriesBeforeScrub = zoneQueryLock.withLock { activeZoneQueries }
        for step in 0..<60 {
            let frac = Double(step) / 59.0
            _ = store.rideDetailScrubCoordinate(for: frac)
        }
        let queriesAfterScrub = zoneQueryLock.withLock { activeZoneQueries }
        XCTAssertEqual(queriesAfterScrub - queriesBeforeScrub, 0, "rideDetailScrubCoordinate MUST perform 0 onActivePrivacyZones queries during 60Hz scrubbing")

        // Verify invalidateSnapshot() forces immediate reload on next lookup
        detailDemProvider.invalidateSnapshot()
        _ = detailDemProvider.elevationMeters(latitude: points[0].latDeg, longitude: points[0].lonDeg)
        XCTAssertEqual(detailDemProvider.directoryScanCount, 2)
    }

    @MainActor
    func testRideDetailRapidSwitchDiscardsStaleRideResult() async {
        let rideA = TraVerseUuidV7Generator.generate(timestampMs: 1_750_000_100_000)
        let rideB = TraVerseUuidV7Generator.generate(timestampMs: 1_750_000_200_000)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: 1_750_000_000_000)

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.onLoadRideDetail = { id in
            if id == rideA {
                try? await Task.sleep(nanoseconds: 80_000_000)
                return PersistedRideDetail(
                    id: rideA, riderId: riderId, title: "Ride A",
                    startedAtMs: 1_750_000_100_000, endedAtMs: 1_750_000_200_000,
                    distanceMeters: 5_000, unlockedHexIds: [], track: nil,
                    provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
                )
            }
            return PersistedRideDetail(
                id: rideB, riderId: riderId, title: "Ride B",
                startedAtMs: 1_750_000_200_000, endedAtMs: 1_750_000_300_000,
                distanceMeters: 12_000, unlockedHexIds: [], track: nil,
                provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            )
        }

        store.loadRideDetail(rideId: rideA)
        store.loadRideDetail(rideId: rideB)
        await store.waitForRideDetailLoad()
        try? await Task.sleep(nanoseconds: 100_000_000)

        XCTAssertEqual(store.rideDetail.ride?.id, rideB)
        XCTAssertEqual(store.rideDetail.ride?.title, "Ride B")
    }

    func testLiveHealthKitImportAdapterPreservesAltitudeAccuracyAndSpeed() async throws {
        let storage = CapturingAtlasRideStorage()
        let riderId = TraVerseUuidV7Generator.generate()
        let workout = CyclingWorkout(
            id: UUID(),
            startMs: 1_750_000_000_000,
            endMs: 1_750_003_600_000,
            distance: 18_400.0,
            sourceBundleID: "com.apple.workout"
        ) {
            [
                NativeTrackPoint(timestampMs: 1_750_000_000_000, lat: 55.7558, lon: 37.6173, altitude: 156.5, accuracy: 4.5, speed: 6.2, segment: 0),
                NativeTrackPoint(timestampMs: 1_750_000_005_000, lat: 55.7565, lon: 37.6180, altitude: 162.0, accuracy: 3.8, speed: 7.1, segment: 0),
                NativeTrackPoint(timestampMs: 1_750_000_010_000, lat: 55.7572, lon: 37.6188, altitude: .nan, accuracy: 5.0, speed: .nan, segment: 0),
            ]
        }

        let adapter = LiveHealthKitImportAdapter(
            store: FakeHealthKitStore(workouts: [workout]),
            storage: storage,
            nativeCore: H3StubNativeCore(),
            riderID: riderId
        )
        let result = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(result.importedRideCount, 1)
        XCTAssertEqual(storage.ingestedPayloads.count, 1)

        let rawData = Data(storage.ingestedPayloads[0].utf8)
        let jsonObj = try XCTUnwrap(JSONSerialization.jsonObject(with: rawData) as? [String: Any])
        let provenance = try XCTUnwrap(jsonObj["provenance"] as? [String: Any])
        XCTAssertEqual(provenance["sourceProvider"] as? String, "APPLE_HEALTHKIT")
        XCTAssertEqual(provenance["socialVisibilityEligible"] as? Bool, false)

        let track = try XCTUnwrap(jsonObj["track"] as? [String: Any])
        let segments = try XCTUnwrap(track["segments"] as? [[String: Any]])
        let points = try XCTUnwrap(segments.first?["points"] as? [[String: Any]])
        XCTAssertEqual(points.count, 3)
        XCTAssertEqual(try XCTUnwrap(points[0]["altitudeMeters"] as? Double), 156.5, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(points[0]["horizontalAccuracyMeters"] as? Double), 4.5, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(points[0]["speedMps"] as? Double), 6.2, accuracy: 0.01)
        XCTAssertEqual(try XCTUnwrap(points[1]["altitudeMeters"] as? Double), 162.0, accuracy: 0.01)
        XCTAssertNil(points[2]["altitudeMeters"], "Non-finite altitude must be omitted cleanly")
    }

    func testLoadRideSilhouettesDoesNotBlockConcurrentRideByIdSyncAndCachesResults() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("sil-lock-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let mainURL = dir.appendingPathComponent("main.sqlite")
        let hkURL = dir.appendingPathComponent("hk.sqlite")
        let riderId = TraVerseUuidV7Generator.generate()
        let hkRideId = TraVerseUuidV7Generator.generate()

        let trackPts = (0..<400).map { i in
            PersistedTrackPoint(
                latDeg: 55.75 + Double(i) * 0.0001,
                lonDeg: 37.61 + Double(i) * 0.0001,
                timestampMs: 1_750_000_000_000 + Int64(i) * 1_000,
                altitudeMeters: 150.0 + Double(i) * 0.05
            )
        }
        let track = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: hkRideId,
            segments: [PersistedTrackSegment(index: 0, points: trackPts)]
        )
        let trackJson = String(decoding: try JSONEncoder().encode(track), as: UTF8.self)
        let hex1 = H3CellGeometry.latLngToCell(lat: 55.75, lon: 37.61, resolution: 10) ?? 0x8a11aa6306cffff
        try createHealthKitDatabaseWithCanonicalSchema(
            at: hkURL,
            rides: [(
                id: hkRideId,
                riderId: riderId,
                title: "HK Concurrent Ride",
                startedAtMs: 1_750_000_000_000,
                endedAtMs: 1_750_000_400_000,
                distanceMeters: 11_200.0,
                trackJson: trackJson,
                hexIds: [hex1]
            )]
        )

        let store = try SqliteAtlasMainStore(mainSqliteURL: mainURL, hkSqliteURL: hkURL)
        defer { store.close() }

        let group = DispatchGroup()
        let resultLock = NSLock()
        var errors: [String] = []
        var fetchedDetails: [PersistedRideDetail] = []
        var fetchedSilhouettes: [[String: [NormalizedSilhouettePoint]]] = []

        for _ in 0..<4 {
            group.enter()
            DispatchQueue.global(qos: .userInitiated).async {
                defer { group.leave() }
                do {
                    let s = try store.loadRideSilhouettesSync()
                    resultLock.withLock { fetchedSilhouettes.append(s) }
                } catch {
                    resultLock.withLock { errors.append("silhouettes: \(error)") }
                }
            }
            group.enter()
            DispatchQueue.global(qos: .userInitiated).async {
                defer { group.leave() }
                do {
                    if let d = try store.rideByIdSync(rideId: hkRideId) {
                        resultLock.withLock { fetchedDetails.append(d) }
                    }
                } catch {
                    resultLock.withLock { errors.append("rideById: \(error)") }
                }
            }
        }

        XCTAssertEqual(group.wait(timeout: .now() + 10), .success)
        XCTAssertTrue(errors.isEmpty, "Concurrent silhouettes + rideById must never error: \(errors)")
        XCTAssertEqual(fetchedDetails.count, 4)
        XCTAssertTrue(fetchedDetails.allSatisfy { $0.provenance.sourceProvider == .appleHealthKit && $0.track?.segments.first?.points.count == 400 })
        XCTAssertEqual(fetchedSilhouettes.count, 4)
        XCTAssertTrue(fetchedSilhouettes.allSatisfy { ($0[hkRideId]?.count ?? 0) >= 2 })
    }

    // MARK: - Part 2 Apple Health Personal Time-Lapse Regression Tests

    @MainActor
    func testAppleHealthCanonicalHkHexWitnessUnblocksMultiRideAndSingleRideTimeLapseWhilePreserving513Guards() async throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("hk-tl-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let mainURL = dir.appendingPathComponent("main.sqlite")
        let hkURL = dir.appendingPathComponent("hk.sqlite")
        let riderId = TraVerseUuidV7Generator.generate()

        // 0 rides in main.sqlite; 2 real Apple Health rides in hk.sqlite with canonical `hk_hex_witness` table
        let ride1Id = TraVerseUuidV7Generator.generate(timestampMs: 1_750_000_000_000)
        let ride2Id = TraVerseUuidV7Generator.generate(timestampMs: 1_750_500_000_000)

        let ride1Hexes: [UInt64] = (0..<8).compactMap { i in
            H3CellGeometry.latLngToCell(lat: 55.750 + Double(i) * 0.002, lon: 37.610, resolution: 10)
        }
        let ride2Hexes: [UInt64] = (0..<6).compactMap { i in
            H3CellGeometry.latLngToCell(lat: 55.770 + Double(i) * 0.002, lon: 37.620, resolution: 10)
        }
        let ride1Points = (0..<40).map { i in
            PersistedTrackPoint(
                latDeg: 55.750 + Double(i) * 0.0004,
                lonDeg: 37.610,
                timestampMs: 1_750_000_000_000 + Int64(i) * 15_000,
                altitudeMeters: 145.0 + Double(i) * 0.2
            )
        }
        let ride1Track = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: ride1Id,
            segments: [PersistedTrackSegment(index: 0, points: ride1Points)]
        )
        let ride1TrackJson = String(decoding: try JSONEncoder().encode(ride1Track), as: UTF8.self)

        try createHealthKitDatabaseWithCanonicalSchema(
            at: hkURL,
            rides: [
                (
                    id: ride1Id,
                    riderId: riderId,
                    title: "HK Поездка 1",
                    startedAtMs: 1_750_000_000_000,
                    endedAtMs: 1_750_001_800_000,
                    distanceMeters: 14_500.0,
                    trackJson: ride1TrackJson,
                    hexIds: ride1Hexes
                ),
                (
                    id: ride2Id,
                    riderId: riderId,
                    title: "HK Поездка 2",
                    startedAtMs: 1_750_500_000_000,
                    endedAtMs: 1_750_502_400_000,
                    distanceMeters: 19_200.0,
                    trackJson: nil,
                    hexIds: ride2Hexes
                ),
            ]
        )

        let dbStore = try SqliteAtlasMainStore(mainSqliteURL: mainURL, hkSqliteURL: hkURL)
        defer { dbStore.close() }

        // 1. Storage-level verification: real `hk_hex_witness` yields all HK hexes; share-safe stays empty (Apple 5.1.3)
        let shareSafe = try dbStore.shareSafeHexUnlockTimelineSync()
        let personal = try dbStore.personalHexUnlockTimelineSync()
        XCTAssertTrue(shareSafe.isEmpty, "Share-safe timeline must exclude all Apple Health hexes")
        XCTAssertEqual(Set(personal.map(\.hexId)), Set(ride1Hexes + ride2Hexes))
        XCTAssertTrue(personal.allSatisfy { !$0.isSocialAndBackupEligible })

        // 2. Default AtlasTimeLapseUiSnapshot scope is .personalAllSources
        XCTAssertEqual(AtlasTimeLapseUiSnapshot().scope, .personalAllSources)

        // 3. Multi-ride HK Time-Lapse opened from Atlas (with empty rideHistory.allSummaries -> auto-loads summaries!)
        let uiStore = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        uiStore.voiceClockEpochMs = { 1_750_600_000_000 }
        uiStore.onLoadShareSafeHexUnlockTimeline = { try dbStore.shareSafeHexUnlockTimelineSync() }
        uiStore.onLoadPersonalHexUnlockTimeline = { try dbStore.personalHexUnlockTimelineSync() }
        uiStore.onLoadRideSummaries = { try dbStore.allRideSummariesSync() }
        uiStore.onLoadRideDetail = { id in try dbStore.rideByIdSync(rideId: id) }
        uiStore.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }

        XCTAssertTrue(uiStore.rideHistory.allSummaries.isEmpty)
        uiStore.openAtlasTimeLapse()
        uiStore.loadAtlasTimeLapse(reduceMotion: true)
        await uiStore.waitForTimeLapseLoad()

        XCTAssertEqual(uiStore.timeLapse.scope, .personalAllSources)
        XCTAssertTrue(uiStore.timeLapse.hasHealthKitData)
        XCTAssertFalse(uiStore.rideHistory.allSummaries.isEmpty, "loadAtlasTimeLapse must hydrate summaries when rideHistory is empty")
        XCTAssertEqual(uiStore.timeLapse.timeline.totalHexCount, Set(ride1Hexes + ride2Hexes).count)
        XCTAssertEqual(uiStore.timeLapse.timeline.totalRideCount, 2)
        XCTAssertGreaterThan(uiStore.timeLapse.timeline.keyframes.count, 1)

        // Pre-resolved FogCellInput must use real H3 cell IDs (not synthetic 1, 2, 3...)
        let allFogCells = uiStore.timeLapse.timeline.fogCellsAtKeyframe(uiStore.timeLapse.timeline.keyframes.count - 1)
        XCTAssertEqual(Set(allFogCells.map(\.cellId)), Set(ride1Hexes + ride2Hexes))

        // Scrubbing, Restart, Speed, Play/Pause on multi-ride HK timeline
        uiStore.scrubTimeLapse(progress: 0.0)
        XCTAssertEqual(uiStore.timeLapse.progressFraction, 0.0, accuracy: 0.001)
        uiStore.scrubTimeLapse(progress: 1.0)
        XCTAssertEqual(uiStore.timeLapse.progressFraction, 1.0, accuracy: 0.001)

        XCTAssertEqual(uiStore.timeLapse.speed, .normal1x)
        uiStore.cycleTimeLapseSpeed()
        XCTAssertEqual(uiStore.timeLapse.speed, .fast2x)
        uiStore.cycleTimeLapseSpeed()
        XCTAssertEqual(uiStore.timeLapse.speed, .normal1x)

        uiStore.restartTimeLapse(reduceMotion: false)
        XCTAssertTrue(uiStore.timeLapse.isPlaying)
        XCTAssertEqual(uiStore.timeLapse.currentKeyframeIndex, 0)
        uiStore.toggleTimeLapsePlayback(reduceMotion: false)
        XCTAssertFalse(uiStore.timeLapse.isPlaying)

        // Apple 5.1.3 external share guards remain 100% locked on HK-only data!
        XCTAssertNil(uiStore.buildShareSafeTimeLapseTimelineForExport())
        uiStore.startTimeLapseVideoExport(theme: .alabaster)
        if case .error(let msg) = uiStore.timeLapse.videoExportState {
            XCTAssertTrue(msg.contains("Apple Health"))
        } else {
            XCTFail("Expected Apple 5.1.3 video export rejection on HK-only data")
        }

        // 4. Single-ride HK focusRideId Time-Lapse opened from RideDetailView
        uiStore.loadRideDetail(rideId: ride1Id)
        await uiStore.waitForRideDetailLoad()
        XCTAssertFalse(uiStore.rideDetail.isExternalShareAllowed)
        XCTAssertNil(uiStore.prepareMaskedSegmentsForExternalRideExport())

        uiStore.openAtlasTimeLapse(focusRideId: ride1Id)
        uiStore.loadAtlasTimeLapse(reduceMotion: false)
        await uiStore.waitForTimeLapseLoad()

        XCTAssertEqual(uiStore.timeLapse.scope, .personalAllSources)
        XCTAssertGreaterThanOrEqual(uiStore.timeLapse.timeline.keyframes.count, 12, "Single HK ride with focus track must synthesize >= 12 progressive frames")
        XCTAssertTrue(uiStore.timeLapse.isPlaying, "Single HK ride Time-Lapse must auto-play when reduceMotion is false")

        // Slider scrubbing advances progressFraction smoothly across single HK ride
        uiStore.scrubTimeLapse(progress: 0.0)
        XCTAssertEqual(uiStore.timeLapse.progressFraction, 0.0, accuracy: 0.001)
        let firstHexCount = uiStore.timeLapse.currentKeyframe?.cumulativeHexCount ?? 0
        uiStore.scrubTimeLapse(progress: 0.5)
        XCTAssertGreaterThan(uiStore.timeLapse.progressFraction, 0.35)
        XCTAssertLessThan(uiStore.timeLapse.progressFraction, 0.65)
        uiStore.scrubTimeLapse(progress: 1.0)
        XCTAssertEqual(uiStore.timeLapse.progressFraction, 1.0, accuracy: 0.001)
        XCTAssertEqual(uiStore.timeLapse.currentKeyframe?.cumulativeHexCount, ride1Hexes.count)
        XCTAssertLessThanOrEqual(firstHexCount, ride1Hexes.count)

        // Play -> advances automatically -> Pause
        uiStore.scrubTimeLapse(progress: 0.0)
        uiStore.cycleTimeLapseSpeed() // 2x for fast frame delay
        uiStore.toggleTimeLapsePlayback(reduceMotion: false)
        XCTAssertTrue(uiStore.timeLapse.isPlaying)
        try await Task.sleep(nanoseconds: 650_000_000)
        XCTAssertGreaterThan(uiStore.timeLapse.currentKeyframeIndex, 0, "Play must advance keyframe index on single HK ride")
        XCTAssertGreaterThan(uiStore.timeLapse.progressFraction, 0.0)
        uiStore.toggleTimeLapsePlayback(reduceMotion: false)
        XCTAssertFalse(uiStore.timeLapse.isPlaying)
        uiStore.stopTimeLapsePlayback()
    }

    func testCalendarSeasonAndYearPeriodFilterMatchesKmpSemantics() {
        // 2026-04-15T12:00:00Z -> Spring season starts 2026-03-01T00:00:00Z, Year starts 2026-01-01T00:00:00Z
        var comps = DateComponents(timeZone: TimeZone(secondsFromGMT: 0), year: 2026, month: 4, day: 15, hour: 12)
        let calendar = Calendar(identifier: .gregorian)
        let nowMs = Int64(calendar.date(from: comps)!.timeIntervalSince1970 * 1_000.0)

        comps.month = 3; comps.day = 1; comps.hour = 0
        let expectedSpringStartMs = Int64(calendar.date(from: comps)!.timeIntervalSince1970 * 1_000.0)
        comps.month = 1; comps.day = 1; comps.hour = 0
        let expectedYearStartMs = Int64(calendar.date(from: comps)!.timeIntervalSince1970 * 1_000.0)

        XCTAssertEqual(TimeLapsePeriodFilter.season.cutoffEpochMs(nowEpochMs: nowMs), expectedSpringStartMs)
        XCTAssertEqual(TimeLapsePeriodFilter.year.cutoffEpochMs(nowEpochMs: nowMs), expectedYearStartMs)
        XCTAssertNil(TimeLapsePeriodFilter.allTime.cutoffEpochMs(nowEpochMs: nowMs))
    }

    // MARK: - Round 1 QA & Codex Regression Tests (DEF-1 .. DEF-5)

    func testHealthKitNegativeVerticalAccuracyOmitsZeroAltitudeInTrackSegments() async throws {
        // DEF-1: CoreLocation verticalAccuracy < 0 with altitude 0.0 MUST map to .nan and be omitted from JSON.
        XCTAssertTrue(LiveHealthKitImportAdapter.sanitizedAltitudeMeters(altitude: 0.0, verticalAccuracy: -1.0).isNaN)
        XCTAssertTrue(LiveHealthKitImportAdapter.sanitizedAltitudeMeters(altitude: .nan, verticalAccuracy: 3.0).isNaN)
        XCTAssertEqual(LiveHealthKitImportAdapter.sanitizedAltitudeMeters(altitude: 158.5, verticalAccuracy: 4.0), 158.5, accuracy: 0.01)

        let storage = CapturingAtlasRideStorage()
        let riderId = TraVerseUuidV7Generator.generate()
        let invalidAlt = LiveHealthKitImportAdapter.sanitizedAltitudeMeters(altitude: 0.0, verticalAccuracy: -1.0)
        let validAlt = LiveHealthKitImportAdapter.sanitizedAltitudeMeters(altitude: 142.25, verticalAccuracy: 5.0)
        let workout = CyclingWorkout(
            id: UUID(),
            startMs: 1_750_100_000_000,
            endMs: 1_750_101_800_000,
            distance: 9_200.0,
            sourceBundleID: "com.apple.workout"
        ) {
            [
                NativeTrackPoint(timestampMs: 1_750_100_000_000, lat: 55.7558, lon: 37.6173, altitude: invalidAlt, accuracy: 4.0, speed: 6.0, segment: 0),
                NativeTrackPoint(timestampMs: 1_750_100_005_000, lat: 55.7564, lon: 37.6181, altitude: validAlt, accuracy: 4.0, speed: 6.5, segment: 0),
            ]
        }

        let adapter = LiveHealthKitImportAdapter(
            store: FakeHealthKitStore(workouts: [workout]),
            storage: storage,
            nativeCore: H3StubNativeCore(),
            riderID: riderId
        )
        let result = try await adapter.requestAuthorizationAndImportRides()
        XCTAssertEqual(result.importedRideCount, 1)

        let rawData = Data(try XCTUnwrap(storage.ingestedPayloads.first).utf8)
        let jsonObj = try XCTUnwrap(JSONSerialization.jsonObject(with: rawData) as? [String: Any])
        let track = try XCTUnwrap(jsonObj["track"] as? [String: Any])
        let segments = try XCTUnwrap(track["segments"] as? [[String: Any]])
        let points = try XCTUnwrap(segments.first?["points"] as? [[String: Any]])
        XCTAssertEqual(points.count, 2)
        XCTAssertNil(points[0]["altitudeMeters"], "Invalid verticalAccuracy < 0 MUST omit altitudeMeters instead of writing 0.0")
        XCTAssertEqual(try XCTUnwrap(points[1]["altitudeMeters"] as? Double), 142.25, accuracy: 0.01)
    }

    @MainActor
    func testOpenAtlasTimeLapseDuringRideDetailPreviewStubInvokesDetailLoaderAndBuildsTimeline() async throws {
        // DEF-2 (Codex discussion_r5070864859): Preview stub (isLoading == true, track == nil) must NEVER bypass detailLoader.
        let startMs: Int64 = 1_750_000_000_000
        let rideId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let hexes: [UInt64] = (0..<6).compactMap { i in
            H3CellGeometry.latLngToCell(lat: 55.750 + Double(i) * 0.002, lon: 37.610, resolution: 10)
        }
        let points = (0..<30).map { i in
            PersistedTrackPoint(
                latDeg: 55.750 + Double(i) * 0.0004,
                lonDeg: 37.610,
                timestampMs: startMs + Int64(i) * 10_000,
                altitudeMeters: 150.0
            )
        }
        let summary = PersistedRideSummary(
            id: rideId,
            riderId: riderId,
            title: "HK Preview Race",
            startedAtMs: startMs,
            endedAtMs: startMs + 300_000,
            distanceMeters: 8_400.0,
            unlockedHexCount: hexes.count,
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                externalSourceId: "hk-preview-race",
                integrityFlag: .clean,
                socialVisibilityEligible: false
            )
        )
        let hydratedRide = PersistedRideDetail(
            id: rideId,
            riderId: riderId,
            title: summary.title,
            startedAtMs: summary.startedAtMs,
            endedAtMs: summary.endedAtMs,
            distanceMeters: summary.distanceMeters,
            unlockedHexIds: hexes,
            track: PersistedTrack(
                id: TraVerseUuidV7Generator.generate(),
                rideId: rideId,
                segments: [PersistedTrackSegment(index: 0, points: points)]
            ),
            provenance: summary.provenance
        )

        let callCounterLock = NSLock()
        var detailLoaderCalls = 0

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.voiceClockEpochMs = { startMs + 600_000 }
        store.rideHistory.allSummaries = [summary]
        store.onLoadShareSafeHexUnlockTimeline = { [] }
        store.onLoadPersonalHexUnlockTimeline = {
            hexes.map { PersistedTimedHexUnlock(hexId: $0, unlockedAtMs: startMs, isSocialAndBackupEligible: false) }
        }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }
        store.onLoadRideDetail = { id in
            guard id == rideId else { return nil }
            let callNum = callCounterLock.withLock { () -> Int in
                detailLoaderCalls += 1
                return detailLoaderCalls
            }
            if callNum == 1 {
                // Slow initial RideDetail load so preview stub stays active while user opens Time-Lapse
                try? await Task.sleep(nanoseconds: 120_000_000)
            }
            return hydratedRide
        }

        // Start RideDetail load -> synchronously hydrates Frame-1 preview stub (isLoading == true, track == nil)
        store.loadRideDetail(rideId: rideId)
        XCTAssertTrue(store.rideDetail.isLoading)
        XCTAssertEqual(store.rideDetail.ride?.id, rideId)
        XCTAssertNil(store.rideDetail.ride?.track)

        // Immediately open Time-Lapse while RideDetail is still loading
        store.openAtlasTimeLapse(focusRideId: rideId)
        store.loadAtlasTimeLapse(reduceMotion: true)
        await store.waitForTimeLapseLoad()

        let finalDetailCalls = callCounterLock.withLock { detailLoaderCalls }
        XCTAssertGreaterThanOrEqual(finalDetailCalls, 2, "loadAtlasTimeLapse MUST invoke detailLoader instead of reusing Frame-1 preview stub")
        XCTAssertFalse(store.timeLapse.timeline.isEmpty)
        XCTAssertEqual(store.timeLapse.timeline.totalHexCount, hexes.count)
        XCTAssertGreaterThanOrEqual(store.timeLapse.timeline.keyframes.count, 12)
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)
    }

    func testSimplifyForMapDisplayNeverCreatesChordCrossingPrivacyZone() {
        // DEF-3 (Codex discussion_r5070864865): 1,501+ point track curving around a circular Privacy Zone.
        let centerLat = 55.7500
        let centerLon = 37.6100
        let metersPerDegLat = 111_320.0
        let cosLat = cos(centerLat * .pi / 180.0)
        func pointOffset(dxMeters: Double, dyMeters: Double, ts: Int64) -> PersistedTrackPoint {
            PersistedTrackPoint(
                latDeg: centerLat + dyMeters / metersPerDegLat,
                lonDeg: centerLon + dxMeters / (metersPerDegLat * cosLat),
                timestampMs: ts
            )
        }

        let zone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: centerLat,
            centerLonDeg: centerLon,
            radiusMeters: 200.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_750_000_000_000,
            active: true
        )

        // Construct 1,501 points:
        // - 0..<750 approach along y = 0 from x = -4000m to x = -350m (outside 200m radius)
        // - index 750 is the single detour apex at (0, +350m): legs (-350,0)->(0,350) and (0,350)->(350,0) have
        //   closest distance 350/sqrt(2) ≈ 247.5m > 200m (strictly outside circle!), whereas dropping index 750
        //   creates chord (-350,0)->(+350,0) cutting directly through center (0,0)!
        var points: [PersistedTrackPoint] = []
        points.reserveCapacity(1_501)
        for i in 0..<750 {
            let t = Double(i) / 749.0
            let x = -4_000.0 + t * 3_650.0 // -4000m .. -350m
            points.append(pointOffset(dxMeters: x, dyMeters: 0.0, ts: Int64(i) * 1_000))
        }
        points.append(pointOffset(dxMeters: 0.0, dyMeters: 350.0, ts: 750_000))
        for i in 0..<750 {
            let t = Double(i) / 749.0
            let x = 350.0 + t * 3_650.0 // +350m .. +4000m
            points.append(pointOffset(dxMeters: x, dyMeters: 0.0, ts: Int64(751 + i) * 1_000))
        }

        let track = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: TraVerseUuidV7Generator.generate(),
            segments: [PersistedTrackSegment(index: 0, points: points)]
        )
        let masked = RideDetailTrackGeometry.computeDisplaySegments(
            track: track,
            activePrivacyZones: [zone],
            maskPrivacyZones: true
        )
        XCTAssertEqual(masked.count, 1, "Detour stays strictly outside the 200m circle")

        let simplified = RideDetailTrackGeometry.simplifyForMapDisplay(
            masked,
            maxVertices: 1_500,
            activePrivacyZones: [zone],
            maskPrivacyZones: true
        )
        XCTAssertFalse(simplified.isEmpty)

        // Verify ZERO simplified chords intersect the 200m Privacy Zone circle
        for seg in simplified {
            guard seg.points.count >= 2 else { continue }
            for i in 1..<seg.points.count {
                let a = seg.points[i - 1]
                let b = seg.points[i]
                let ax = (a.lonDeg - centerLon) * metersPerDegLat * cosLat
                let ay = (a.latDeg - centerLat) * metersPerDegLat
                let bx = (b.lonDeg - centerLon) * metersPerDegLat * cosLat
                let by = (b.latDeg - centerLat) * metersPerDegLat
                let dx = bx - ax
                let dy = by - ay
                let lenSq = dx * dx + dy * dy
                let t = lenSq > 1e-9 ? min(max(-(ax * dx + ay * dy) / lenSq, 0.0), 1.0) : 0.0
                let cx = ax + t * dx
                let cy = ay + t * dy
                let dist = hypot(cx, cy)
                XCTAssertGreaterThan(dist, zone.radiusMeters, "Simplified chord \(i - 1)->\(i) crossed Privacy Zone (dist=\(dist)m <= \(zone.radiusMeters)m)")
            }
        }
    }

    @MainActor
    func testTimeLapseInFlightUserFilterAndScopeTogglesAreNotClobberedByLoadCompletion() async throws {
        // DEF-4: Toggling periodFilter and scope while loadAtlasTimeLapse is in flight must be honored.
        let nowMs: Int64 = 1_750_000_000_000
        let dayMs: Int64 = 86_400_000
        let recentMainHex = H3CellGeometry.latLngToCell(lat: 55.751, lon: 37.611, resolution: 10) ?? 0x8a11aa6306cffff
        let oldMainHex = H3CellGeometry.latLngToCell(lat: 55.761, lon: 37.621, resolution: 10) ?? 0x8a11aa6306dffff
        let recentHkHex = H3CellGeometry.latLngToCell(lat: 55.771, lon: 37.631, resolution: 10) ?? 0x8a11aa6306effff

        let shareSafeHexes = [
            PersistedTimedHexUnlock(hexId: oldMainHex, unlockedAtMs: nowMs - 60 * dayMs, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: recentMainHex, unlockedAtMs: nowMs - 5 * dayMs, isSocialAndBackupEligible: true),
        ]
        let personalHexes = shareSafeHexes + [
            PersistedTimedHexUnlock(hexId: recentHkHex, unlockedAtMs: nowMs - 2 * dayMs, isSocialAndBackupEligible: false),
        ]

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.voiceClockEpochMs = { nowMs }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }
        store.onLoadShareSafeHexUnlockTimeline = {
            try? await Task.sleep(nanoseconds: 70_000_000)
            return shareSafeHexes
        }
        store.onLoadPersonalHexUnlockTimeline = {
            try? await Task.sleep(nanoseconds: 70_000_000)
            return personalHexes
        }

        store.openAtlasTimeLapse()
        store.loadAtlasTimeLapse(reduceMotion: true)
        XCTAssertTrue(store.timeLapse.isLoading)

        // User toggles periodFilter and scope while async loaders are in flight
        store.setTimeLapsePeriodFilter(.last30Days, reduceMotion: true)
        store.setTimeLapseScope(.shareSafeNonHealthKit, reduceMotion: true)

        await store.waitForTimeLapseLoad()

        XCTAssertEqual(store.timeLapse.periodFilter, .last30Days, "In-flight periodFilter selection must not be overwritten")
        XCTAssertEqual(store.timeLapse.scope, .shareSafeNonHealthKit, "In-flight scope selection must not be clobbered back to .personalAllSources")
        XCTAssertTrue(store.timeLapse.hasHealthKitData)
        XCTAssertEqual(store.timeLapse.timeline.scope, .shareSafeNonHealthKit)
        XCTAssertEqual(store.timeLapse.timeline.sortedHexes.map(\.hexId), [recentMainHex], "Timeline must reflect user's in-flight .last30Days + .shareSafeNonHealthKit choices")
    }

    @MainActor
    func testFocusedRideOlderThan30DaysProducesEmptyTimelineUnderLast30DaysFilter() async {
        // DEF-5: A 60-day-old focused ride MUST produce an empty timeline under .last30Days (never synthesize 12 frames).
        let nowMs: Int64 = 1_750_000_000_000
        let dayMs: Int64 = 86_400_000
        let oldStartMs = nowMs - 60 * dayMs
        let oldEndMs = oldStartMs + 1_800_000
        let rideId = TraVerseUuidV7Generator.generate(timestampMs: oldStartMs)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: oldStartMs)
        let hexes: [UInt64] = (0..<6).compactMap { i in
            H3CellGeometry.latLngToCell(lat: 55.750 + Double(i) * 0.002, lon: 37.610, resolution: 10)
        }
        let points = (0..<25).map { i in
            PersistedTrackPoint(
                latDeg: 55.750 + Double(i) * 0.0005,
                lonDeg: 37.610,
                timestampMs: oldStartMs + Int64(i) * 10_000,
                altitudeMeters: 140.0
            )
        }
        let oldRide = PersistedRideDetail(
            id: rideId,
            riderId: riderId,
            title: "Старая поездка 60 дн назад",
            startedAtMs: oldStartMs,
            endedAtMs: oldEndMs,
            distanceMeters: 15_000.0,
            unlockedHexIds: hexes,
            track: PersistedTrack(
                id: TraVerseUuidV7Generator.generate(),
                rideId: rideId,
                segments: [PersistedTrackSegment(index: 0, points: points)]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                externalSourceId: "hk-old-60d",
                integrityFlag: .clean,
                socialVisibilityEligible: false
            )
        )
        let unlocks = hexes.map { PersistedTimedHexUnlock(hexId: $0, unlockedAtMs: oldStartMs, isSocialAndBackupEligible: false) }

        let timeline30d = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: unlocks,
            rideSummaries: [],
            scope: .personalAllSources,
            periodFilter: .last30Days,
            nowEpochMs: nowMs,
            maskPrivacyZones: false,
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            forExternalShare: false,
            focusRide: oldRide,
            hasFocusTrackVertices: true
        )
        XCTAssertTrue(timeline30d.isEmpty, "60-day-old focused ride MUST yield empty timeline under .last30Days")
        XCTAssertTrue(timeline30d.keyframes.isEmpty)
        XCTAssertTrue(timeline30d.sortedHexes.isEmpty)

        // End-to-end store check: switching period from .allTime -> .last30Days clears focusTrackSegments and timeline,
        // and switching back to .allTime restores full 12+ frame focused playback.
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.voiceClockEpochMs = { nowMs }
        store.onLoadShareSafeHexUnlockTimeline = { [] }
        store.onLoadPersonalHexUnlockTimeline = { unlocks }
        store.onLoadRideDetail = { id in id == rideId ? oldRide : nil }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }

        store.openAtlasTimeLapse(focusRideId: rideId)
        store.loadAtlasTimeLapse(reduceMotion: true)
        await store.waitForTimeLapseLoad()
        XCTAssertGreaterThanOrEqual(store.timeLapse.timeline.keyframes.count, 12)
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)

        store.setTimeLapsePeriodFilter(.last30Days, reduceMotion: true)
        XCTAssertTrue(store.timeLapse.timeline.isEmpty)
        XCTAssertTrue(store.timeLapse.focusTrackSegments.isEmpty)

        store.setTimeLapsePeriodFilter(.allTime, reduceMotion: true)
        XCTAssertGreaterThanOrEqual(store.timeLapse.timeline.keyframes.count, 12)
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)
    }

    // MARK: - Round 2 QA & Codex Regression Tests (DEF-R2-1 .. DEF-R2-4)

    func testElevationMetersBatchMatchesSinglePointTangentPlaneWithin1e9InsideSameH3Cell() throws {
        // DEF-R2-1 (Codex discussion_r5071000054): Multiple distinct points inside the SAME H3 Res 10 cell on a slope
        // MUST evaluate the exact tangent plane at each (lat, lon) and match elevationMeters within 1e-9 m.
        let core = H3StubNativeCore()
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("dem-r2-slope-\(UUID().uuidString)")
        let packDir = root.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
        try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let baseLat = 55.7539
        let baseLon = 37.6208
        let originCell = try core.latLngToCell(lat: baseLat, lon: baseLon, resolution: 10)
        let center = try core.cellToLatLng(originCell)
        let ringCells = try core.gridDiskK1(originCell)

        // Build a clearly sloped DEM across the 1-ring neighborhood (steep east-west + north-south gradient)
        var demCells: [UInt64: Int16] = [:]
        for cell in ringCells {
            let c = try core.cellToLatLng(cell)
            let elev = 180.0 + (c.lat - center.lat) * 40_000.0 + (c.lon - center.lon) * 25_000.0
            demCells[cell] = Int16(elev.rounded())
        }
        try buildTvhxData(demCells).write(to: packDir.appendingPathComponent(RegionPackDemProvider.hexIndexFilename))

        // Pick 5 distinct points strictly inside the SAME H3 Res 10 cell
        let offsets: [(Double, Double)] = [
            (-0.00025, -0.00025),
            (-0.00012, -0.00010),
            (0.0, 0.0),
            (0.00012, 0.00010),
            (0.00025, 0.00025),
        ]
        let samplePoints: [(lat: Double, lng: Double)] = offsets.map { (center.lat + $0.0, center.lon + $0.1) }
        for pt in samplePoints {
            XCTAssertEqual(
                try core.latLngToCell(lat: pt.lat, lon: pt.lng, resolution: 10),
                originCell,
                "All test points must lie inside the same H3 Res 10 cell"
            )
        }

        let provider = RegionPackDemProvider(regionPacksDirectory: root, nativeCore: core)
        let batchElevations = provider.elevationMetersBatch(points: samplePoints)
        XCTAssertEqual(batchElevations.count, samplePoints.count)
        XCTAssertEqual(provider.directoryScanCount, 1)

        var resolvedValues: [Double] = []
        for (idx, pt) in samplePoints.enumerated() {
            let single = try XCTUnwrap(provider.elevationMeters(latitude: pt.lat, longitude: pt.lng))
            let batched = try XCTUnwrap(batchElevations[idx])
            XCTAssertEqual(batched, single, accuracy: 1e-9, "Batch elevation must match single-point tangent plane within 1e-9 m")
            resolvedValues.append(batched)
        }
        let spread = (resolvedValues.max() ?? 0.0) - (resolvedValues.min() ?? 0.0)
        XCTAssertGreaterThan(spread, 1.0, "Sloped H3 cell must produce continuous varying elevations, not a flat stair-step")
    }

    @MainActor
    func testTimeLapseEmptyStateKeepsFilterControlsVisibleAndGlobalOpenResetsStalePeriodFilter() {
        // DEF-R2-2: Filter/scope controls stay accessible on filtered-empty states; opening global Time-Lapse resets periodFilter to .allTime.
        let filteredByPeriod = AtlasTimeLapseUiSnapshot(
            scope: .personalAllSources,
            periodFilter: .last30Days,
            hasHealthKitData: false,
            hasAnyPersonalData: true,
            timeline: .empty
        )
        XCTAssertTrue(filteredByPeriod.showsFilterControlsWhenEmpty)

        let filteredByScope = AtlasTimeLapseUiSnapshot(
            scope: .shareSafeNonHealthKit,
            periodFilter: .allTime,
            hasHealthKitData: true,
            hasAnyPersonalData: true,
            timeline: .empty
        )
        XCTAssertTrue(filteredByScope.showsFilterControlsWhenEmpty)

        let trulyEmpty = AtlasTimeLapseUiSnapshot(
            scope: .personalAllSources,
            periodFilter: .allTime,
            hasHealthKitData: false,
            hasAnyPersonalData: false,
            timeline: .empty
        )
        XCTAssertFalse(trulyEmpty.showsFilterControlsWhenEmpty)

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.setTimeLapsePeriodFilter(.last30Days, reduceMotion: true)
        store.setTimeLapseScope(.shareSafeNonHealthKit, reduceMotion: true)
        XCTAssertEqual(store.timeLapse.periodFilter, .last30Days)
        XCTAssertEqual(store.timeLapse.scope, .shareSafeNonHealthKit)

        store.openAtlasTimeLapse(focusRideId: nil)
        XCTAssertEqual(store.timeLapse.periodFilter, .allTime, "Global openAtlasTimeLapse(focusRideId: nil) must reset stale periodFilter to .allTime")
        XCTAssertEqual(store.timeLapse.scope, .personalAllSources)
    }

    @MainActor
    func testOpenAtlasTimeLapseRecomputesFocusSegmentsWhenPrivacyMaskDiffersFromRideDetail() async {
        // DEF-R2-3: When RideDetail has privacy preview OFF (unmasked) and Time-Lapse has mask ON,
        // openAtlasTimeLapse must NOT leak unmasked rideDetail.mapDisplaySegments into Time-Lapse.
        let startMs: Int64 = 1_750_000_000_000
        let rideId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7500,
            centerLonDeg: 37.6100,
            radiusMeters: 600.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: startMs - 10_000,
            active: true
        )
        // Points start inside the 600m home zone (55.7500, 37.6100) and ride 2km north outside it
        let points = (0..<30).map { i in
            PersistedTrackPoint(
                latDeg: 55.7500 + Double(i) * 0.0008,
                lonDeg: 37.6100,
                timestampMs: startMs + Int64(i) * 10_000,
                altitudeMeters: 150.0
            )
        }
        let hexes: [UInt64] = points.compactMap { H3CellGeometry.latLngToCell(lat: $0.latDeg, lon: $0.lonDeg, resolution: 10) }
        let ride = PersistedRideDetail(
            id: rideId,
            riderId: riderId,
            title: "От дома на север",
            startedAtMs: startMs,
            endedAtMs: startMs + 300_000,
            distanceMeters: 2_600.0,
            unlockedHexIds: Array(Set(hexes)),
            track: PersistedTrack(
                id: TraVerseUuidV7Generator.generate(),
                rideId: rideId,
                segments: [PersistedTrackSegment(index: 0, points: points)]
            ),
            provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
        )

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.voiceClockEpochMs = { startMs + 600_000 }
        store.onActivePrivacyZones = { [homeZone] }
        store.onLoadRideDetail = { id in id == rideId ? ride : nil }
        store.onLoadShareSafeHexUnlockTimeline = {
            ride.unlockedHexIds.map { PersistedTimedHexUnlock(hexId: $0, unlockedAtMs: startMs, isSocialAndBackupEligible: true) }
        }
        store.onLoadPersonalHexUnlockTimeline = store.onLoadShareSafeHexUnlockTimeline
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }

        store.loadRideDetail(rideId: rideId)
        await store.waitForRideDetailLoad()
        // Toggle RideDetail preview to unmasked ("Полный трек") while Time-Lapse keeps isMaskPrivacyZonesEnabled == true
        store.toggleRideDetailPrivacyPreview()
        XCTAssertFalse(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertTrue(store.timeLapse.isMaskPrivacyZonesEnabled)
        XCTAssertEqual(store.rideDetail.mapDisplaySegments.first?.points.count, 30)

        store.openAtlasTimeLapse(focusRideId: rideId)
        XCTAssertTrue(store.timeLapse.focusTrackSegments.isEmpty, "Must not reuse unmasked rideDetail segments when Time-Lapse privacy mask is ON")

        store.loadAtlasTimeLapse(reduceMotion: true)
        await store.waitForTimeLapseLoad()
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)
        for pt in store.timeLapse.focusTrackSegments.flatMap(\.points) {
            let d = LiveLocationFixFilter.haversineMeters(
                lat1: pt.latDeg, lon1: pt.lonDeg,
                lat2: homeZone.centerLatDeg, lon2: homeZone.centerLonDeg
            )
            XCTAssertGreaterThan(d, homeZone.radiusMeters, "Time-Lapse focusTrackSegments must mask Privacy Zone when mask toggle is ON")
        }
    }

    @MainActor
    func testTimeLapseShareSafeScopeClearsHealthKitFocusTrackSegments() async {
        // DEF-R2-4: Switching to .shareSafeNonHealthKit when focusRide is APPLE_HEALTHKIT MUST clear focusTrackSegments
        // even when other non-HK share-safe hexes make the timeline non-empty.
        let nowMs: Int64 = 1_750_000_000_000
        let hkRideId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 10_000)
        let riderId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 20_000)
        let hkHex = H3CellGeometry.latLngToCell(lat: 55.751, lon: 37.611, resolution: 10) ?? 0x8a11aa6306cffff
        let mainHex = H3CellGeometry.latLngToCell(lat: 55.771, lon: 37.631, resolution: 10) ?? 0x8a11aa6306effff
        let hkPoints = (0..<20).map { i in
            PersistedTrackPoint(
                latDeg: 55.751 + Double(i) * 0.0003,
                lonDeg: 37.611,
                timestampMs: nowMs - 10_000 + Int64(i) * 1_000,
                altitudeMeters: 145.0
            )
        }
        let hkRide = PersistedRideDetail(
            id: hkRideId,
            riderId: riderId,
            title: "HK Ride",
            startedAtMs: nowMs - 10_000,
            endedAtMs: nowMs - 5_000,
            distanceMeters: 6_000.0,
            unlockedHexIds: [hkHex],
            track: PersistedTrack(
                id: TraVerseUuidV7Generator.generate(),
                rideId: hkRideId,
                segments: [PersistedTrackSegment(index: 0, points: hkPoints)]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                externalSourceId: "hk-scope-clear",
                integrityFlag: .clean,
                socialVisibilityEligible: false
            )
        )

        let store = TraVerseUiStore(initialRoute: .dataHub)
        store.voiceClockEpochMs = { nowMs }
        store.onLoadRideDetail = { id in id == hkRideId ? hkRide : nil }
        store.onLoadShareSafeHexUnlockTimeline = {
            [PersistedTimedHexUnlock(hexId: mainHex, unlockedAtMs: nowMs - 50_000, isSocialAndBackupEligible: true)]
        }
        store.onLoadPersonalHexUnlockTimeline = {
            [
                PersistedTimedHexUnlock(hexId: mainHex, unlockedAtMs: nowMs - 50_000, isSocialAndBackupEligible: true),
                PersistedTimedHexUnlock(hexId: hkHex, unlockedAtMs: nowMs - 10_000, isSocialAndBackupEligible: false),
            ]
        }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }

        store.loadRideDetail(rideId: hkRideId)
        await store.waitForRideDetailLoad()
        store.openAtlasTimeLapse(focusRideId: hkRideId)
        store.loadAtlasTimeLapse(reduceMotion: true)
        await store.waitForTimeLapseLoad()
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)

        // Switching to share-safe preview MUST clear the HK focus track even though mainHex keeps the timeline non-empty
        store.setTimeLapseScope(.shareSafeNonHealthKit, reduceMotion: true)
        XCTAssertFalse(store.timeLapse.timeline.isEmpty)
        XCTAssertTrue(store.timeLapse.focusTrackSegments.isEmpty, "APPLE_HEALTHKIT focus track MUST be cleared under .shareSafeNonHealthKit")

        // Switching back to .personalAllSources restores the HK focus track cleanly
        store.setTimeLapseScope(.personalAllSources, reduceMotion: true)
        XCTAssertFalse(store.timeLapse.focusTrackSegments.isEmpty)
    }

    // MARK: - Round 3 QA & Codex Regression Tests (DEF-R3-1 & DEF-R3-2)

    func testAnchorDemEnrichmentInterpolatesByCumulativeDistanceAndStaysFlatAtStationaryCluster() throws {
        // DEF-R3-1 (Codex discussion_r5071104211): > 128-point track with a 200-point stationary red-light cluster
        // at (55.7000, 37.6000) followed by a uniform 5% linear climb north for 1,000 m (+50 m elevation).
        let startLat = 55.7000
        let lon = 37.6000
        let metersPerDegLat = 111_320.0
        let climbMeters = 1_000.0
        let gradeRatio = 0.05 // 5% constant hill

        var points: [PersistedTrackPoint] = []
        points.reserveCapacity(400)
        // 200 stationary points at exact same coordinate (red light / stop)
        for i in 0..<200 {
            points.append(
                PersistedTrackPoint(
                    latDeg: startLat,
                    lonDeg: lon,
                    timestampMs: 1_750_000_000_000 + Int64(i) * 1_000,
                    altitudeMeters: nil
                )
            )
        }
        // 200 moving points climbing uniformly 1,000 m north
        for i in 1...200 {
            let dist = climbMeters * Double(i) / 200.0
            let lat = startLat + dist / metersPerDegLat
            points.append(
                PersistedTrackPoint(
                    latDeg: lat,
                    lonDeg: lon,
                    timestampMs: 1_750_000_200_000 + Int64(i) * 1_000,
                    altitudeMeters: nil
                )
            )
        }

        let track = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: TraVerseUuidV7Generator.generate(),
            segments: [PersistedTrackSegment(index: 0, points: points)]
        )

        // Linear terrain DEM: 100 m at startLat, rising at exact 5% grade northwards
        let terrainDem: @Sendable (Double, Double) -> Double? = { lat, _ in
            let dist = max(0.0, (lat - startLat) * metersPerDegLat)
            return 100.0 + dist * gradeRatio
        }

        let enriched = try XCTUnwrap(
            RideElevationProfileSnapshot.enrichTrackWithAnchorDemElevations(
                track: track,
                elevationResolver: terrainDem,
                maxDemAnchors: 128
            )
        )
        let enrichedPoints = try XCTUnwrap(enriched.segments.first?.points)
        XCTAssertEqual(enrichedPoints.count, 400)

        // All 200 stationary points at the stop MUST hold flat 100.0 m (zero drift / fake climb during stop)
        for i in 0..<200 {
            let elev = try XCTUnwrap(enrichedPoints[i].altitudeMeters)
            XCTAssertEqual(elev, 100.0, accuracy: 1e-6, "Stationary point \(i) must hold flat elevation during stop")
        }
        // Moving points must track the 5% linear slope smoothly without an index-based grade spike
        let midElev = try XCTUnwrap(enrichedPoints[300].altitudeMeters) // 500 m along hill -> 125 m
        XCTAssertEqual(midElev, 125.0, accuracy: 0.5)
        let endElev = try XCTUnwrap(enrichedPoints[399].altitudeMeters) // 1,000 m along hill -> 150 m
        XCTAssertEqual(endElev, 150.0, accuracy: 0.2)

        let profile = RideElevationProfileSnapshot.computeFromPreResolvedTrack(enriched)
        XCTAssertEqual(profile.elevationGainMeters, 50.0, accuracy: 0.5)
        XCTAssertEqual(profile.maxGradePercent, 5.0, accuracy: 0.25, "Distance-based interpolation must preserve true 5% grade without artificial spike after stop")
    }

    func testAnchorDemEnrichmentGuaranteesBoundaryAnchorsOnMultiSegmentPausedTrack() throws {
        // DEF-R3-2 (Codex discussion_r5071104215): 200 short 2-point segments climbing a hill (400 total points > 128).
        // Every single segment MUST receive both start & end elevations in a single batch call so gain & max grade are accurate.
        let startLat = 55.7000
        let lon = 37.6000
        let metersPerDegLat = 111_320.0
        let segmentStepMeters = 60.0 // > 50m grade window so each segment yields a real grade reading
        let gradeRatio = 0.06 // 6% hill

        var segments: [PersistedTrackSegment] = []
        segments.reserveCapacity(200)
        for segIdx in 0..<200 {
            let d0 = Double(segIdx) * 80.0
            let d1 = d0 + segmentStepMeters
            let p0 = PersistedTrackPoint(
                latDeg: startLat + d0 / metersPerDegLat,
                lonDeg: lon,
                timestampMs: 1_750_000_000_000 + Int64(segIdx) * 20_000,
                altitudeMeters: nil
            )
            let p1 = PersistedTrackPoint(
                latDeg: startLat + d1 / metersPerDegLat,
                lonDeg: lon,
                timestampMs: 1_750_000_000_000 + Int64(segIdx) * 20_000 + 10_000,
                altitudeMeters: nil
            )
            segments.append(PersistedTrackSegment(index: segIdx, points: [p0, p1]))
        }

        let track = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: TraVerseUuidV7Generator.generate(),
            segments: segments
        )

        let batchCallCountLock = NSLock()
        var batchCallCount = 0
        let batchDem: @Sendable ([(lat: Double, lng: Double)]) -> [Double?] = { pts in
            batchCallCountLock.withLock { batchCallCount += 1 }
            return pts.map { pt in
                let dist = max(0.0, (pt.lat - startLat) * metersPerDegLat)
                return 100.0 + dist * gradeRatio
            }
        }

        let enriched = try XCTUnwrap(
            RideElevationProfileSnapshot.enrichTrackWithAnchorDemElevations(
                track: track,
                elevationResolver: nil,
                batchElevationResolver: batchDem,
                maxDemAnchors: 128
            )
        )

        XCTAssertEqual(batchCallCountLock.withLock { batchCallCount }, 1, "All segment boundary anchors must resolve in a single batch call")
        XCTAssertEqual(enriched.segments.count, 200)
        for seg in enriched.segments {
            XCTAssertEqual(seg.points.count, 2)
            XCTAssertNotNil(seg.points[0].altitudeMeters, "Segment \(seg.index) start must have valid DEM elevation")
            XCTAssertNotNil(seg.points[1].altitudeMeters, "Segment \(seg.index) end must have valid DEM elevation")
        }

        let profile = RideElevationProfileSnapshot.computeFromPreResolvedTrack(enriched)
        // 200 segments × 60 m × 6% = 720 m total elevation gain, 6.0% max grade
        XCTAssertEqual(profile.elevationGainMeters, 720.0, accuracy: 2.0)
        XCTAssertEqual(profile.maxGradePercent, 6.0, accuracy: 0.2)
    }

    // MARK: - Round 4 QA & Codex Regression Test (DEF-R4-1)

    func testMixedGpsAndNilSegmentUsesGpsAnchorsWithZeroSawtoothAndExactElevationGain() throws {
        // DEF-R4-1 (Codex discussion_r5072731465):
        // Case A: 4,001-point track over smooth hills (25 full sine cycles, 25 m amplitude -> 50 m gain per cycle = 1,250 m total)
        // with alternating valid GPS elevation and nil every other point (2,000 nil points > 128).
        // Must interpolate between adjacent GPS altitudes with ZERO sawtooth and ZERO wasted DEM calls.
        let startLat = 55.7000
        let lon = 37.6000
        let metersPerDegLat = 111_320.0
        let stepMeters = 10.0 // 40,000 m total, 1,600 m per hill cycle
        let cycles = 25.0
        let amplitude = 25.0

        func hillAltitude(index: Int) -> Double {
            let phase = (Double(index) / 4_000.0) * cycles * 2.0 * .pi
            return 150.0 + amplitude * (1.0 - cos(phase)) // 150m -> 200m -> 150m per cycle (+50m gain × 25 = 1,250m)
        }

        var alternatingPoints: [PersistedTrackPoint] = []
        alternatingPoints.reserveCapacity(4_001)
        for i in 0...4_000 {
            let dist = Double(i) * stepMeters
            let alt: Double? = (i % 2 == 0) ? hillAltitude(index: i) : nil
            alternatingPoints.append(
                PersistedTrackPoint(
                    latDeg: startLat + dist / metersPerDegLat,
                    lonDeg: lon,
                    timestampMs: 1_750_000_000_000 + Int64(i) * 1_000,
                    altitudeMeters: alt
                )
            )
        }
        let altTrack = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: TraVerseUuidV7Generator.generate(),
            segments: [PersistedTrackSegment(index: 0, points: alternatingPoints)]
        )

        let demCallsA = NSLock()
        var demQueryCountA = 0
        let enrichedA = try XCTUnwrap(
            RideElevationProfileSnapshot.enrichTrackWithAnchorDemElevations(
                track: altTrack,
                elevationResolver: nil,
                batchElevationResolver: { pts in
                    demCallsA.withLock { demQueryCountA += pts.count }
                    return pts.map { _ in 999.0 } // Deliberately huge offset to catch any spurious DEM injection!
                },
                maxDemAnchors: 128
            )
        )
        XCTAssertEqual(demCallsA.withLock { demQueryCountA }, 0, "Short <=150m bracketed GPS dropouts must not issue DEM queries")
        let profileA = RideElevationProfileSnapshot.computeFromPreResolvedTrack(enrichedA)
        XCTAssertEqual(profileA.elevationGainMeters, 1_250.0, accuracy: 5.0, "Alternating GPS/nil hills must preserve exact 1,250m gain with zero sawtooth")

        // Case B: 7,200-point hill track with 10% intermittent nil dropouts (720 nil points) where DEM has a +25 m datum offset from GPS.
        var dropoutPoints: [PersistedTrackPoint] = []
        dropoutPoints.reserveCapacity(7_200)
        for i in 0..<7_200 {
            let dist = Double(i) * 5.0 // 36 km total
            let phase = (Double(i) / 7_199.0) * 10.0 * 2.0 * .pi // 10 hills × 40m gain = 400m total gain
            let gpsElev = 120.0 + 20.0 * (1.0 - cos(phase))
            // 10% intermittent dropouts (indices ending in 5) — each bracketed by GPS 10 m apart (<= 150 m)
            let alt: Double? = (i > 0 && i < 7_199 && i % 10 == 5) ? nil : gpsElev
            dropoutPoints.append(
                PersistedTrackPoint(
                    latDeg: startLat + dist / metersPerDegLat,
                    lonDeg: lon,
                    timestampMs: 1_750_000_000_000 + Int64(i) * 1_000,
                    altitudeMeters: alt
                )
            )
        }
        let dropoutTrack = PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: TraVerseUuidV7Generator.generate(),
            segments: [PersistedTrackSegment(index: 0, points: dropoutPoints)]
        )
        let enrichedB = try XCTUnwrap(
            RideElevationProfileSnapshot.enrichTrackWithAnchorDemElevations(
                track: dropoutTrack,
                elevationResolver: nil,
                batchElevationResolver: { pts in
                    pts.map { pt in
                        let dist = max(0.0, (pt.lat - startLat) * metersPerDegLat)
                        let phase = (dist / (7_199.0 * 5.0)) * 10.0 * 2.0 * .pi
                        return 120.0 + 20.0 * (1.0 - cos(phase)) + 25.0 // +25 m constant DEM-vs-GPS offset
                    }
                },
                maxDemAnchors: 128
            )
        )
        let profileB = RideElevationProfileSnapshot.computeFromPreResolvedTrack(enrichedB)
        XCTAssertEqual(profileB.elevationGainMeters, 400.0, accuracy: 3.0, "10% intermittent dropouts with +25m DEM offset must have zero sawtooth inflation")
    }
}
