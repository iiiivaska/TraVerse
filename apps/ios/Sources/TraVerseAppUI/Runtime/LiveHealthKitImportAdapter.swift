import Foundation
import TraVerseAppCore

public struct CyclingWorkout: Sendable {
    public let id: UUID
    public let sourceBundleID: String?
    public let startMs, endMs: Int64
    public let distance: Double
    public let readRoute: @Sendable () async throws -> [NativeTrackPoint]

    public init(id: UUID, startMs: Int64, endMs: Int64, distance: Double, sourceBundleID: String? = nil,
                readRoute: @escaping @Sendable () async throws -> [NativeTrackPoint]) {
        self.sourceBundleID = sourceBundleID
        self.id = id
        self.startMs = startMs
        self.endMs = endMs
        self.distance = distance
        self.readRoute = readRoute
    }
}

public protocol CyclingWorkoutReading: Sendable {
    func authorizedCyclingWorkouts() async throws -> [CyclingWorkout]
}

public struct LiveHealthKitImportAdapter: TraVerseHealthKitImportPort {
    private let store: any CyclingWorkoutReading
    private let storage: any AtlasRideStorage
    private let nativeCore: any NativeCoreBridging
    private let riderID: String

    public init(store: any CyclingWorkoutReading, storage: any AtlasRideStorage, nativeCore: any NativeCoreBridging, riderID: String) {
        self.store = store
        self.storage = storage
        self.nativeCore = nativeCore
        self.riderID = riderID
    }

    public func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult {
        guard TraVerseUuidV7Generator.isValid(riderID) else { throw TraVerseHealthKitImportError.readFailed }
        var rides = 0
        var opened = 0
        for workout in try await store.authorizedCyclingWorkouts() {
            try Task.checkCancellation()
            guard try await !storage.hasExternalWorkout(workout.id) else { continue }
            let points = try await workout.readRoute()
            guard let first = points.first else { continue }
            let cells = try nativeCore.trackToCells(points, resolution: 10)
            let start = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
            let parents = try Set(cells.map { try nativeCore.cellToParent($0, resolution: 7) })
            let rideID = TraVerseUuidV7Generator.generate(timestampMs: workout.startMs)
            let segments = Dictionary(grouping: points, by: \.segment).sorted { $0.key < $1.key }.map { index, fixes -> [String: Any] in
                ["index": index, "points": fixes.map { ["latDeg": $0.lat, "lonDeg": $0.lon, "timestampMs": $0.timestampMs] as [String: Any] }]
            }
            var provenance: [String: Any] = ["sourceProvider": "APPLE_HEALTHKIT", "externalSourceId": workout.id.uuidString,
                "socialVisibilityEligible": false]
            provenance["externalSourceBundleId"] = workout.sourceBundleID
            let ride: [String: Any] = [
                "id": rideID, "riderId": riderID, "startedAtMs": workout.startMs, "endedAtMs": workout.endMs,
                "distanceMeters": workout.distance, "startH3Res8": start, "unlockedHexIds": cells,
                "res7FilterHexIds": parents.sorted(), "provenance": provenance,
                "track": ["id": TraVerseUuidV7Generator.generate(), "rideId": rideID, "segments": segments] as [String: Any]
            ]
            let json = String(decoding: try JSONSerialization.data(withJSONObject: ride), as: UTF8.self)
            if let count = try await storage.ingestHealthKitRide(json: json) {
                opened += count
                rides += 1
            }
        }
        return HealthKitImportResult(importedRideCount: rides, unlockedHexCount: opened)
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
        return try await query.result(for: store).map { workout in
            CyclingWorkout(id: workout.uuid, startMs: Int64(workout.startDate.timeIntervalSince1970 * 1000),
                endMs: Int64(workout.endDate.timeIntervalSince1970 * 1000), distance: workout.totalDistance?.doubleValue(for: .meter()) ?? 0,
                sourceBundleID: workout.sourceRevision.source.bundleIdentifier) {
                    try await Self.readRoute(for: workout, from: store)
                }
        }
    }

    private static func readRoute(for workout: HKWorkout, from store: HKHealthStore) async throws -> [NativeTrackPoint] {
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
        return fixes
    }
}
#endif
