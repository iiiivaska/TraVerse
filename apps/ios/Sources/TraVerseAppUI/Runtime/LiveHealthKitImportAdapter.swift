import Foundation
import TraVerseAppCore

public struct CyclingWorkout: Sendable {
    public let id: UUID
    public let sourceBundleID: String?
    public let externalUUID: String?
    public let startMs, endMs: Int64
    public let distance: Double
    public let readRoute: @Sendable () async throws -> [NativeTrackPoint]

    public init(
        id: UUID,
        startMs: Int64,
        endMs: Int64,
        distance: Double,
        sourceBundleID: String? = nil,
        externalUUID: String? = nil,
        readRoute: @escaping @Sendable () async throws -> [NativeTrackPoint]
    ) {
        self.sourceBundleID = sourceBundleID
        self.externalUUID = externalUUID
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
    // INVARIANT: Mirror KMP MultiSourceDeduplicator.DEFAULT_SELF_BUNDLE_IDS & TRAVERSE_NATIVE_HEALTHKIT_EXTERNAL_UUID_PREFIX.
    public static let defaultKnownSelfBundleIDs: Set<String> = [
        "com.traverse.app",
        "com.iiiivaska.TraVerse",
        "com.iiiivaska.traverse.app",
        "com.traverse.simulatorhost",
    ]
    public static let nativeExternalUUIDPrefix = "traverse:native:"

    public static func defaultSelfBundleIDs(mainBundleIdentifier: String? = Bundle.main.bundleIdentifier) -> Set<String> {
        var ids = defaultKnownSelfBundleIDs
        if let mainBundleIdentifier {
            let trimmed = mainBundleIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                ids.insert(trimmed)
            }
        }
        return ids
    }

    public static func isSelfAuthoredExternalUUID(_ externalUUID: String?) -> Bool {
        guard let trimmed = externalUUID?.trimmingCharacters(in: .whitespacesAndNewlines),
              trimmed.count > nativeExternalUUIDPrefix.count else {
            return false
        }
        return trimmed.lowercased().hasPrefix(nativeExternalUUIDPrefix)
    }

    private let store: any CyclingWorkoutReading
    private let storage: any AtlasRideStorage
    private let nativeCore: any NativeCoreBridging
    private let riderID: String
    private let elevationProvider: NativeElevationProvider?
    private let normalizedSelfBundleIDs: Set<String>

    public init(
        store: any CyclingWorkoutReading,
        storage: any AtlasRideStorage,
        nativeCore: any NativeCoreBridging,
        riderID: String,
        elevationProvider: NativeElevationProvider? = nil,
        selfBundleIDs: Set<String> = LiveHealthKitImportAdapter.defaultSelfBundleIDs()
    ) {
        self.store = store
        self.storage = storage
        self.nativeCore = nativeCore
        self.riderID = riderID
        self.elevationProvider = elevationProvider
        self.normalizedSelfBundleIDs = Set(
            selfBundleIDs.compactMap { raw in
                let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                return trimmed.isEmpty ? nil : trimmed
            }
        )
    }

    internal func isSelfAuthoredWorkout(_ workout: CyclingWorkout) -> Bool {
        if let bundleID = workout.sourceBundleID?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           !bundleID.isEmpty,
           normalizedSelfBundleIDs.contains(bundleID) {
            return true
        }
        return Self.isSelfAuthoredExternalUUID(workout.externalUUID)
    }

    public func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult {
        guard TraVerseUuidV7Generator.isValid(riderID) else { throw TraVerseHealthKitImportError.readFailed }
        var rides = 0
        var opened = 0
        for workout in try await store.authorizedCyclingWorkouts() {
            try Task.checkCancellation()
            guard !isSelfAuthoredWorkout(workout) else { continue }
            guard try await !storage.hasExternalWorkout(workout.id) else { continue }
            let points = try await workout.readRoute()
            guard let first = points.first else { continue }
            let classification = try nativeCore.classifyTrack(points, elevationProvider: elevationProvider)
            let cells = try nativeCore.trackToCells(
                points,
                resolution: 10,
                confirmedDescent: false,
                elevationProvider: elevationProvider
            )
            let start = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
            let parents = try Set(cells.map { try nativeCore.cellToParent($0, resolution: 7) })
            let rideID = TraVerseUuidV7Generator.generate(timestampMs: workout.startMs)
            let segments = Self.buildTrackSegments(points: points, classification: classification)
            var provenance: [String: Any] = [
                "sourceProvider": "APPLE_HEALTHKIT",
                "externalSourceId": workout.id.uuidString,
                "integrityFlag": classification.integrityFlag.rawValue,
                "socialVisibilityEligible": false,
            ]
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

    // INVARIANT: CoreLocation reports negative verticalAccuracy when altitude is invalid (often 0.0m);
    // return .nan so buildTrackSegments omits altitudeMeters and RideDetail falls back to RegionPackDemProvider.
    public static func sanitizedAltitudeMeters(altitude: Double, verticalAccuracy: Double) -> Float {
        guard verticalAccuracy.isFinite, verticalAccuracy >= 0.0, altitude.isFinite else {
            return .nan
        }
        return Float(altitude)
    }

    private static func encodeTrackPoint(_ p: NativeTrackPoint) -> [String: Any] {
        var obj: [String: Any] = [
            "latDeg": p.lat,
            "lonDeg": p.lon,
            "timestampMs": p.timestampMs,
        ]
        if p.altitude.isFinite {
            obj["altitudeMeters"] = Double(p.altitude)
        }
        if p.accuracy.isFinite && p.accuracy > 0 {
            obj["horizontalAccuracyMeters"] = Double(p.accuracy)
        }
        if p.speed.isFinite && p.speed >= 0 {
            obj["speedMps"] = Double(p.speed)
        }
        return obj
    }

    private static func buildTrackSegments(
        points: [NativeTrackPoint],
        classification: NativeTrackClassification
    ) -> [[String: Any]] {
        guard !classification.segments.isEmpty else {
            return Dictionary(grouping: points, by: \.segment).sorted { $0.key < $1.key }.map { index, fixes -> [String: Any] in
                [
                    "index": index,
                    "suspectedMotorized": false,
                    "points": fixes.map(Self.encodeTrackPoint),
                ]
            }
        }
        var cleanMask = [Bool](repeating: false, count: points.count)
        var motorizedMask = [Bool](repeating: false, count: points.count)
        var breakBefore = [Bool](repeating: false, count: points.count)
        for seg in classification.segments {
            switch seg.classification {
            case .clean, .interpolatedGap, .unverifiedNoTimestamp:
                for i in max(0, seg.startIndex)..<min(points.count, seg.endIndex) { cleanMask[i] = true }
            case .breakTeleport:
                let target = seg.endIndex - 1
                if target >= 0 && target < points.count { breakBefore[target] = true }
            case .suspectedMotorized, .driftFiltered:
                break
            }
        }
        for seg in classification.segments where seg.classification == .suspectedMotorized {
            let start = max(0, seg.startIndex)
            let end = min(points.count, seg.endIndex)
            let from = (start < points.count && cleanMask[start] && start + 1 < end) ? start + 1 : start
            for i in from..<end { motorizedMask[i] = true }
        }
        var out = [[String: Any]]()
        var currentPoints = [[String: Any]]()
        var currentMotorized = false
        var prevSeg: UInt32?
        var outIdx = 0
        for (i, p) in points.enumerated() {
            let motorized = motorizedMask[i]
            let shouldSplit = !currentPoints.isEmpty && (breakBefore[i] || prevSeg != p.segment || motorized != currentMotorized)
            if shouldSplit {
                out.append(["index": outIdx, "suspectedMotorized": currentMotorized, "points": currentPoints])
                outIdx += 1
                currentPoints = []
            }
            if currentPoints.isEmpty { currentMotorized = motorized }
            currentPoints.append(Self.encodeTrackPoint(p))
            prevSeg = p.segment
        }
        if !currentPoints.isEmpty {
            out.append(["index": outIdx, "suspectedMotorized": currentMotorized, "points": currentPoints])
        }
        return out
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
            CyclingWorkout(
                id: workout.uuid,
                startMs: Int64(workout.startDate.timeIntervalSince1970 * 1000),
                endMs: Int64(workout.endDate.timeIntervalSince1970 * 1000),
                distance: workout.totalDistance?.doubleValue(for: .meter()) ?? 0,
                sourceBundleID: workout.sourceRevision.source.bundleIdentifier,
                externalUUID: workout.metadata?[HKMetadataKeyExternalUUID] as? String
            ) {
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
                fixes.append(NativeTrackPoint(
                    timestampMs: Int64(location.timestamp.timeIntervalSince1970 * 1000),
                    lat: location.coordinate.latitude,
                    lon: location.coordinate.longitude,
                    altitude: LiveHealthKitImportAdapter.sanitizedAltitudeMeters(
                        altitude: location.altitude,
                        verticalAccuracy: location.verticalAccuracy
                    ),
                    accuracy: Float(max(0, location.horizontalAccuracy)),
                    speed: location.speed >= 0 ? Float(location.speed) : .nan,
                    segment: UInt32(index)
                ))
            }
        }
        return fixes
    }
}
#endif
