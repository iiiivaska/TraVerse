import Foundation
import SQLite3
import TraVerseAppCore

public struct CyclingWorkout: Sendable {
    public let id: UUID
    public let startMs, endMs: Int64
    public let distance: Double
    public let points: [NativeTrackPoint]

    public init(id: UUID, startMs: Int64, endMs: Int64, distance: Double, points: [NativeTrackPoint]) {
        self.id = id
        self.startMs = startMs
        self.endMs = endMs
        self.distance = distance
        self.points = points
    }
}

public protocol CyclingWorkoutReading: Sendable {
    func authorizedCyclingWorkouts() async throws -> [CyclingWorkout]
}

public struct LiveHealthKitImportAdapter: TraVerseHealthKitImportPort {
    private let store: any CyclingWorkoutReading
    private let paths: TraVerseStoragePaths
    private let nativeCore: any NativeCoreBridging
    private let riderID: String

    public init(store: any CyclingWorkoutReading, paths: TraVerseStoragePaths, nativeCore: any NativeCoreBridging, riderID: String) {
        self.store = store
        self.paths = paths
        self.nativeCore = nativeCore
        self.riderID = riderID
    }

    public func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult {
        guard TraVerseUuidV7Generator.isValid(riderID) else { throw TraVerseHealthKitImportError.readFailed }
        let workouts = try await store.authorizedCyclingWorkouts()
        var directory = paths.healthKitDirectoryURL
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
        try FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: directory.path)
        let db = try AtlasSQLite(paths.healthKitSqliteURL)
        try db.execute("BEGIN IMMEDIATE")
        defer { try? db.execute("ROLLBACK") }
        try initializeHealthKitSchema(db)
        var rides = 0
        var opened = Set<UInt64>()
        for workout in workouts {
            let externalID = workout.id.uuidString
            guard let first = workout.points.first,
                  try db.integer("SELECT COUNT(*) FROM hk_rides WHERE external_source_id = '\(externalID)'") == 0 else { continue }
            let cells = try nativeCore.trackToCells(workout.points, resolution: 10)
            let start = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
            let id = TraVerseUuidV7Generator.generate(timestampMs: workout.startMs)
            let track = try trackJSON(workout.points, rideID: id)
            let sql = """
                INSERT INTO hk_rides(id,rider_id,started_at_ms,ended_at_ms,distance_meters,start_h3_res8,h3_library_version,
                hex_set_format_version,track_json,source_provider,external_source_id,integrity_flag,social_visibility_eligible)
                VALUES (?,?,?,?,?,?,4,1,?,'APPLE_HEALTHKIT',?,'CLEAN',0)
                """
            var statement: OpaquePointer?
            defer { sqlite3_finalize(statement) }
            guard sqlite3_prepare_v2(db.db, sql, -1, &statement, nil) == SQLITE_OK else { throw TraVerseHealthKitImportError.readFailed }
            let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
            sqlite3_bind_text(statement, 1, id, -1, transient)
            sqlite3_bind_text(statement, 2, riderID, -1, transient)
            sqlite3_bind_int64(statement, 3, workout.startMs)
            sqlite3_bind_int64(statement, 4, workout.endMs)
            sqlite3_bind_double(statement, 5, workout.distance)
            sqlite3_bind_int64(statement, 6, Int64(bitPattern: start))
            sqlite3_bind_text(statement, 7, track, -1, transient)
            sqlite3_bind_text(statement, 8, externalID, -1, transient)
            guard sqlite3_step(statement) == SQLITE_DONE else { throw TraVerseHealthKitImportError.readFailed }
            for cell in cells {
                try db.execute("INSERT INTO hk_hex_witness VALUES ('\(id)',\(cell),\(workout.startMs))")
                let parent = try nativeCore.cellToParent(cell, resolution: 7)
                try db.execute("INSERT OR IGNORE INTO hk_res7_index VALUES ('\(id)',\(parent))")
            }
            opened.formUnion(cells)
            rides += 1
        }
        try db.execute("COMMIT")
        return HealthKitImportResult(importedRideCount: rides, unlockedHexCount: opened.count)
    }

    private func trackJSON(_ points: [NativeTrackPoint], rideID: String) throws -> String {
        let segments = Dictionary(grouping: points, by: \.segment).sorted { $0.key < $1.key }.map { index, fixes -> [String: Any] in
            ["index": index, "points": fixes.map { ["latDeg": $0.lat, "lonDeg": $0.lon, "timestampMs": $0.timestampMs] as [String: Any] }]
        }
        let object: [String: Any] = ["id": TraVerseUuidV7Generator.generate(), "rideId": rideID, "segments": segments]
        return String(decoding: try JSONSerialization.data(withJSONObject: object), as: UTF8.self)
    }
}

#if canImport(HealthKit) && os(iOS)
import CoreLocation
import HealthKit

public struct HealthKitCyclingStore: CyclingWorkoutReading {
    public init() {}

    public func authorizedCyclingWorkouts() async throws -> [CyclingWorkout] {
        let store = HKHealthStore()
        guard HKHealthStore.isHealthDataAvailable() else { throw TraVerseHealthKitImportError.importServiceUnavailable }
        try await store.requestAuthorization(toShare: [], read: [HKObjectType.workoutType(), HKSeriesType.workoutRoute()])
        let query = HKSampleQueryDescriptor(predicates: [.workout(HKQuery.predicateForWorkouts(with: .cycling))], sortDescriptors: [])
        var rides = [CyclingWorkout]()
        for workout in try await query.result(for: store) {
            let routes = HKSampleQueryDescriptor(predicates: [.workoutRoute(HKQuery.predicateForObjects(from: workout))],
                sortDescriptors: [SortDescriptor(\.startDate)])
            var fixes = [NativeTrackPoint]()
            for (index, route) in try await routes.result(for: store).enumerated() {
                for try await location in HKWorkoutRouteQueryDescriptor(route).results(for: store) {
                    fixes.append(NativeTrackPoint(timestampMs: Int64(location.timestamp.timeIntervalSince1970 * 1000),
                        lat: location.coordinate.latitude, lon: location.coordinate.longitude, altitude: Float(location.altitude),
                        accuracy: Float(max(0, location.horizontalAccuracy)), segment: UInt32(index)))
                }
            }
            rides.append(CyclingWorkout(id: workout.uuid, startMs: Int64(workout.startDate.timeIntervalSince1970 * 1000),
                endMs: Int64(workout.endDate.timeIntervalSince1970 * 1000),
                distance: workout.totalDistance?.doubleValue(for: .meter()) ?? 0, points: fixes))
        }
        return rides
    }
}
#endif

private func initializeHealthKitSchema(_ db: AtlasSQLite) throws {
    guard try db.integer("SELECT COUNT(*) FROM sqlite_schema WHERE type='table'") == 0 else { return }
    #if SWIFT_PACKAGE
    let bundle = Bundle.module
    #else
    let bundle = Bundle.main
    #endif
    guard let url = bundle.url(forResource: "HealthKitSchema", withExtension: "db") else { throw TraVerseHealthKitImportError.readFailed }
    let template = try AtlasSQLite(url, readOnly: true)
    var statement: OpaquePointer?
    defer { sqlite3_finalize(statement) }
    guard sqlite3_prepare_v2(template.db, "SELECT sql FROM sqlite_schema WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY rowid",
        -1, &statement, nil) == SQLITE_OK else { throw TraVerseHealthKitImportError.readFailed }
    var status = sqlite3_step(statement)
    while status == SQLITE_ROW {
        guard let sql = sqlite3_column_text(statement, 0) else { throw TraVerseHealthKitImportError.readFailed }
        try db.execute(String(cString: sql))
        status = sqlite3_step(statement)
    }
    guard status == SQLITE_DONE else { throw TraVerseHealthKitImportError.readFailed }
    try db.execute("PRAGMA user_version=1")
}
