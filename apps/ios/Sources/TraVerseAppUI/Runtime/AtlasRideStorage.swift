import Foundation
import SQLite3
import TraVerseAppCore

public protocol AtlasRideStorage: Sendable {
    func hasExternalWorkout(_ id: UUID) async throws -> Bool
    func ingestHealthKitRide(json: String) async throws -> Int?
    func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String]
    func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int
}

public struct PersistedPrivacyZone: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let homeMinRadiusMeters: Double = 500.0
    public static let customMinRadiusMeters: Double = 200.0
    private static let earthMetersPerDegreeLat: Double = 111_320.0
    private static let minJitterFraction: Double = 0.15
    private static let maxJitterFraction: Double = 0.35

    public let id: String
    public let name: String
    public let kind: String
    public let centerLatDeg: Double
    public let centerLonDeg: Double
    public let radiusMeters: Double
    public let jitterLatDeg: Double
    public let jitterLonDeg: Double
    public let createdAtMs: Int64
    public let active: Bool

    public var description: String { "PersistedPrivacyZone(<redacted>)" }
    public var debugDescription: String { "PersistedPrivacyZone(<redacted>)" }

    public var effectiveCenterLatDeg: Double {
        min(max(centerLatDeg + jitterLatDeg, -90.0), 90.0)
    }

    public var effectiveCenterLonDeg: Double {
        let shifted = (centerLonDeg + jitterLonDeg + 540.0).truncatingRemainder(dividingBy: 360.0)
        return (shifted >= 0 ? shifted : shifted + 360.0) - 180.0
    }

    public init(
        id: String,
        name: String,
        kind: String,
        centerLatDeg: Double,
        centerLonDeg: Double,
        radiusMeters: Double,
        jitterLatDeg: Double,
        jitterLonDeg: Double,
        createdAtMs: Int64,
        active: Bool = true
    ) {
        self.id = id
        self.name = name
        self.kind = kind
        self.centerLatDeg = centerLatDeg
        self.centerLonDeg = centerLonDeg
        self.radiusMeters = radiusMeters
        self.jitterLatDeg = jitterLatDeg
        self.jitterLonDeg = jitterLonDeg
        self.createdAtMs = createdAtMs
        self.active = active
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.id = try container.decode(String.self, forKey: .id)
        self.name = try container.decode(String.self, forKey: .name)
        self.kind = try container.decode(String.self, forKey: .kind)
        self.centerLatDeg = try container.decode(Double.self, forKey: .centerLatDeg)
        self.centerLonDeg = try container.decode(Double.self, forKey: .centerLonDeg)
        self.radiusMeters = try container.decode(Double.self, forKey: .radiusMeters)
        self.jitterLatDeg = try container.decode(Double.self, forKey: .jitterLatDeg)
        self.jitterLonDeg = try container.decode(Double.self, forKey: .jitterLonDeg)
        self.createdAtMs = try container.decode(Int64.self, forKey: .createdAtMs)
        self.active = try container.decodeIfPresent(Bool.self, forKey: .active) ?? true
    }

    public func toNativeCircle() -> NativeCircle {
        NativeCircle(lat: effectiveCenterLatDeg, lon: effectiveCenterLonDeg, radiusMeters: radiusMeters)
    }

    // INVARIANT: ADR-003 §2.5 — generate one-time 15%-35% persisted jitter and enforce >= 500m HOME radius.
    public static func createWithPersistedJitter(
        id: String = TraVerseUuidV7Generator.generate(),
        name: String,
        kind: String = "HOME",
        center: RedactedGeoPoint,
        radiusMeters: Double,
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0),
        jitterFraction: Double? = nil,
        bearingRad: Double? = nil
    ) throws -> PersistedPrivacyZone {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty,
              TraVerseUuidV7Generator.isValid(id),
              center.latDeg.isFinite, (-90.0...90.0).contains(center.latDeg),
              center.lonDeg.isFinite, (-180.0...180.0).contains(center.lonDeg),
              radiusMeters.isFinite else {
            throw CocoaError(.validationInvalidDate)
        }
        let minRadius = (kind == "HOME") ? homeMinRadiusMeters : customMinRadiusMeters
        guard radiusMeters >= minRadius else {
            throw CocoaError(.validationNumberTooSmall)
        }
        let fraction = jitterFraction ?? Double.random(in: minJitterFraction...maxJitterFraction)
        let bearing = bearingRad ?? Double.random(in: 0.0..<(2.0 * .pi))
        let jitterDistance = radiusMeters * fraction
        let deltaLatDeg = (jitterDistance * cos(bearing)) / earthMetersPerDegreeLat
        let cosLat = max(cos(center.latDeg * .pi / 180.0), 0.01)
        let deltaLonDeg = (jitterDistance * sin(bearing)) / (earthMetersPerDegreeLat * cosLat)

        return PersistedPrivacyZone(
            id: id,
            name: trimmedName,
            kind: kind,
            centerLatDeg: center.latDeg,
            centerLonDeg: center.lonDeg,
            radiusMeters: radiusMeters,
            jitterLatDeg: deltaLatDeg,
            jitterLonDeg: deltaLonDeg,
            createdAtMs: max(0, createdAtMs),
            active: true
        )
    }
}

public struct PersistedTrackPoint: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let latDeg: Double
    public let lonDeg: Double
    public let timestampMs: Int64
    public let altitudeMeters: Double?
    public let horizontalAccuracyMeters: Double?
    public let speedMps: Double?

    public var description: String { "PersistedTrackPoint(<redacted>)" }
    public var debugDescription: String { "PersistedTrackPoint(<redacted>)" }

    public init(
        latDeg: Double,
        lonDeg: Double,
        timestampMs: Int64,
        altitudeMeters: Double? = nil,
        horizontalAccuracyMeters: Double? = nil,
        speedMps: Double? = nil
    ) {
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.timestampMs = timestampMs
        self.altitudeMeters = altitudeMeters
        self.horizontalAccuracyMeters = horizontalAccuracyMeters
        self.speedMps = speedMps
    }
}

public struct PersistedTrackSegment: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let index: Int
    public let points: [PersistedTrackPoint]
    public let suspectedMotorized: Bool

    public var description: String { "PersistedTrackSegment(<redacted>)" }
    public var debugDescription: String { "PersistedTrackSegment(<redacted>)" }

    public init(index: Int, points: [PersistedTrackPoint], suspectedMotorized: Bool = false) {
        self.index = max(0, index)
        self.points = points
        self.suspectedMotorized = suspectedMotorized
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.index = try container.decode(Int.self, forKey: .index)
        self.points = try container.decode([PersistedTrackPoint].self, forKey: .points)
        self.suspectedMotorized = try container.decodeIfPresent(Bool.self, forKey: .suspectedMotorized) ?? false
    }
}

public struct PersistedTrack: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let rideId: String
    public let formatVersion: Int
    public let segments: [PersistedTrackSegment]

    public var description: String { "PersistedTrack(<redacted>)" }
    public var debugDescription: String { "PersistedTrack(<redacted>)" }

    public init(id: String, rideId: String, formatVersion: Int = 1, segments: [PersistedTrackSegment]) {
        self.id = id
        self.rideId = rideId
        self.formatVersion = max(1, formatVersion)
        self.segments = segments
    }
}

public struct PersistedMainRideSnapshot: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let rideId: String
    public let integrityFlag: NativeIntegrityFlag
    public let distanceMeters: Double
    public let unlockedHexIds: [UInt64]
    public let track: PersistedTrack?

    public var quarantinedSegmentCount: Int {
        track?.segments.filter(\.suspectedMotorized).count ?? 0
    }

    public var description: String { "PersistedMainRideSnapshot(<redacted>)" }
    public var debugDescription: String { "PersistedMainRideSnapshot(<redacted>)" }
}

// INVARIANT: Mirror packages/platform-adapters TrackClassificationMapper.buildSegments so KMP PostRideSummaryViewModel sees identical quarantine boundaries after restart.
public enum TrackClassificationMapper {
    public static func buildSegments(
        fixes: [NativeTrackPoint],
        classification: NativeTrackClassification?,
        dropDiscardedFixes: Bool = false,
        overrideMotorizedToFalse: Bool = false
    ) -> [PersistedTrackSegment] {
        guard !fixes.isEmpty else { return [] }
        guard let classification, !classification.segments.isEmpty else {
            return buildRawSegments(fixes)
        }

        var cleanMask = [Bool](repeating: false, count: fixes.count)
        var motorizedMask = [Bool](repeating: false, count: fixes.count)
        var breakBefore = [Bool](repeating: false, count: fixes.count)

        for seg in classification.segments {
            switch seg.classification {
            case .clean, .interpolatedGap, .unverifiedNoTimestamp:
                let start = max(0, seg.startIndex)
                let end = min(fixes.count, seg.endIndex)
                if start < end {
                    for i in start..<end {
                        cleanMask[i] = true
                    }
                }
            case .breakTeleport:
                let target = seg.endIndex - 1
                if target >= 0 && target < fixes.count {
                    breakBefore[target] = true
                }
            case .suspectedMotorized, .driftFiltered:
                break
            }
        }

        if !overrideMotorizedToFalse {
            for seg in classification.segments where seg.classification == .suspectedMotorized {
                let start = max(0, seg.startIndex)
                let end = min(fixes.count, seg.endIndex)
                guard start < end else { continue }
                let from = (start < fixes.count && cleanMask[start] && start + 1 < end) ? start + 1 : start
                for i in from..<end {
                    motorizedMask[i] = true
                }
            }
        }

        var result = [PersistedTrackSegment]()
        var currentPoints = [PersistedTrackPoint]()
        var currentMotorized = false
        var prevInputSegment: UInt32?
        var outIndex = 0

        for i in fixes.indices {
            let fix = fixes[i]
            guard isValidCoordinate(fix.lat, fix.lon), fix.timestampMs >= 0 else { continue }
            if dropDiscardedFixes && i < classification.pointDiscarded.count && classification.pointDiscarded[i] {
                continue
            }
            let point = makeTrackPoint(fix)
            let motorized = motorizedMask[i]
            let shouldSplit = !currentPoints.isEmpty && (
                breakBefore[i] ||
                prevInputSegment != fix.segment ||
                motorized != currentMotorized
            )
            if shouldSplit {
                result.append(PersistedTrackSegment(index: outIndex, points: currentPoints, suspectedMotorized: currentMotorized))
                outIndex += 1
                currentPoints = []
            }
            if currentPoints.isEmpty {
                currentMotorized = motorized
            }
            currentPoints.append(point)
            prevInputSegment = fix.segment
        }

        if !currentPoints.isEmpty {
            result.append(PersistedTrackSegment(index: outIndex, points: currentPoints, suspectedMotorized: currentMotorized))
        }
        return result
    }

    private static func buildRawSegments(_ fixes: [NativeTrackPoint]) -> [PersistedTrackSegment] {
        var grouped: [UInt32: [PersistedTrackPoint]] = [:]
        var segmentOrder: [UInt32] = []
        for fix in fixes {
            guard isValidCoordinate(fix.lat, fix.lon), fix.timestampMs >= 0 else { continue }
            if grouped[fix.segment] == nil {
                segmentOrder.append(fix.segment)
            }
            grouped[fix.segment, default: []].append(makeTrackPoint(fix))
        }
        return segmentOrder.enumerated().compactMap { idx, segKey in
            guard let pts = grouped[segKey], !pts.isEmpty else { return nil }
            return PersistedTrackSegment(index: idx, points: pts, suspectedMotorized: false)
        }
    }

    private static func makeTrackPoint(_ fix: NativeTrackPoint) -> PersistedTrackPoint {
        PersistedTrackPoint(
            latDeg: fix.lat,
            lonDeg: fix.lon,
            timestampMs: fix.timestampMs,
            altitudeMeters: fix.altitude.isFinite ? Double(fix.altitude) : nil,
            horizontalAccuracyMeters: (fix.accuracy.isFinite && fix.accuracy >= 0) ? Double(fix.accuracy) : nil,
            speedMps: (fix.speed.isFinite && fix.speed >= 0) ? Double(fix.speed) : nil
        )
    }

    private static func isValidCoordinate(_ lat: Double, _ lon: Double) -> Bool {
        lat.isFinite && lon.isFinite && (-90.0...90.0).contains(lat) && (-180.0...180.0).contains(lon)
    }
}

public struct AtlasMainRideRecord: Sendable {
    public let rideId: String
    public let riderId: String
    public let title: String?
    public let startedAtMs: Int64
    public let endedAtMs: Int64
    public let distanceMeters: Double
    public let startH3Res8: UInt64
    public let unlockedHexIds: [UInt64]
    public let res7FilterHexIds: [UInt64]
    public let sourceProvider: String
    public let integrityFlag: NativeIntegrityFlag
    public let fixes: [NativeTrackPoint]
    public let classification: NativeTrackClassification?
    public let dropDiscardedFixes: Bool

    public init(
        rideId: String,
        riderId: String,
        title: String? = nil,
        startedAtMs: Int64,
        endedAtMs: Int64,
        distanceMeters: Double,
        startH3Res8: UInt64,
        unlockedHexIds: [UInt64],
        res7FilterHexIds: [UInt64],
        sourceProvider: String = "NATIVE_GPS",
        integrityFlag: NativeIntegrityFlag = .clean,
        fixes: [NativeTrackPoint],
        classification: NativeTrackClassification? = nil,
        dropDiscardedFixes: Bool = false
    ) {
        self.rideId = rideId
        self.riderId = riderId
        self.title = title
        self.startedAtMs = max(0, startedAtMs)
        self.endedAtMs = max(max(0, startedAtMs), endedAtMs)
        self.distanceMeters = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.startH3Res8 = startH3Res8
        self.unlockedHexIds = unlockedHexIds
        self.res7FilterHexIds = res7FilterHexIds
        self.sourceProvider = sourceProvider
        self.integrityFlag = integrityFlag
        self.fixes = fixes
        self.classification = classification
        self.dropDiscardedFixes = dropDiscardedFixes
    }

    public var provenanceBit: Int {
        switch sourceProvider {
        case "NATIVE_GPS": return 1 << 0
        case "FILE_IMPORT_FIT": return 1 << 1
        case "FILE_IMPORT_GPX": return 1 << 2
        case "FILE_IMPORT_TCX": return 1 << 3
        default: return 1 << 0
        }
    }

    public func buildTrack() -> PersistedTrack {
        let segments = TrackClassificationMapper.buildSegments(
            fixes: fixes,
            classification: classification,
            dropDiscardedFixes: dropDiscardedFixes,
            overrideMotorizedToFalse: integrityFlag == .userOverriddenDescent
        )
        return PersistedTrack(
            id: TraVerseUuidV7Generator.generate(),
            rideId: rideId,
            formatVersion: 1,
            segments: segments
        )
    }

    public func encodeTrackJSON() throws -> String {
        guard sourceProvider != "APPLE_HEALTHKIT" else {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(buildTrack())
        return String(decoding: data, as: UTF8.self)
    }

    public func encodeRideJSON() throws -> String {
        guard sourceProvider != "APPLE_HEALTHKIT" else {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
        let track = buildTrack()
        let segments: [[String: Any]] = track.segments.map { seg in
            let points: [[String: Any]] = seg.points.map { pt in
                var obj: [String: Any] = [
                    "latDeg": pt.latDeg,
                    "lonDeg": pt.lonDeg,
                    "timestampMs": pt.timestampMs,
                ]
                if let altitude = pt.altitudeMeters {
                    obj["altitudeMeters"] = altitude
                }
                if let accuracy = pt.horizontalAccuracyMeters {
                    obj["horizontalAccuracyMeters"] = accuracy
                }
                if let speed = pt.speedMps {
                    obj["speedMps"] = speed
                }
                return obj
            }
            return [
                "index": seg.index,
                "suspectedMotorized": seg.suspectedMotorized,
                "points": points,
            ]
        }
        let provenance: [String: Any] = [
            "sourceProvider": sourceProvider,
            "integrityFlag": integrityFlag.rawValue,
            "socialVisibilityEligible": true,
        ]
        var ride: [String: Any] = [
            "id": rideId,
            "riderId": riderId,
            "startedAtMs": startedAtMs,
            "endedAtMs": endedAtMs,
            "distanceMeters": distanceMeters,
            "startH3Res8": Int64(bitPattern: startH3Res8),
            "unlockedHexIds": unlockedHexIds.map { Int64(bitPattern: $0) },
            "res7FilterHexIds": res7FilterHexIds.map { Int64(bitPattern: $0) },
            "h3LibraryVersion": 4,
            "hexSetFormatVersion": 1,
            "provenance": provenance,
            "track": [
                "id": track.id,
                "rideId": track.rideId,
                "formatVersion": track.formatVersion,
                "segments": segments,
            ] as [String: Any],
        ]
        if let title, !title.isEmpty {
            ride["title"] = title
        }
        let data = try JSONSerialization.data(withJSONObject: ride, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }
}

public struct AtlasDatabaseSummary: Equatable, Sendable {
    public let rideCount: Int
    public let unlockedHexCount: Int
    public let activePrivacyZoneCount: Int
    public let databaseSizeBytes: Int64

    public init(
        rideCount: Int = 0,
        unlockedHexCount: Int = 0,
        activePrivacyZoneCount: Int = 0,
        databaseSizeBytes: Int64 = 0
    ) {
        self.rideCount = max(0, rideCount)
        self.unlockedHexCount = max(0, unlockedHexCount)
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.databaseSizeBytes = max(0, databaseSizeBytes)
    }

    public static let empty = AtlasDatabaseSummary()
}

public protocol AtlasRidePersistencePort: Sendable {
    func hasPersistedRideSync(rideId: String) throws -> Bool
    func saveMainRideSync(record: AtlasMainRideRecord) throws
    @discardableResult
    func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String
    func unlockedCellIDsSync() throws -> [UInt64]
    func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws
    func activePrivacyZonesSync() throws -> [PersistedPrivacyZone]
    func deletePrivacyZoneSync(zoneId: String) throws -> Bool
}

public final class SqliteAtlasMainStore: AtlasRidePersistencePort, @unchecked Sendable {
    private let databaseURL: URL
    private let lock = NSLock()
    private var db: OpaquePointer?

    public init(mainSqliteURL: URL) throws {
        self.databaseURL = mainSqliteURL.standardizedFileURL
        try openAndInitialize()
    }

    deinit {
        close()
    }

    public func close() {
        lock.withLock {
            if let db {
                sqlite3_close(db)
                self.db = nil
            }
        }
    }

    private func openAndInitialize() throws {
        try FileManager.default.createDirectory(
            at: databaseURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        var handle: OpaquePointer?
        guard sqlite3_open_v2(
            databaseURL.path,
            &handle,
            SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX,
            nil
        ) == SQLITE_OK, let handle else {
            if let handle { sqlite3_close(handle) }
            throw CocoaError(.fileWriteUnknown)
        }
        self.db = handle
        try executeDDL("""
            PRAGMA foreign_keys = ON;
            CREATE TABLE IF NOT EXISTS rides (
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
            CREATE TABLE IF NOT EXISTS ride_hex_witness (
                ride_id TEXT NOT NULL,
                h3_res10 INTEGER NOT NULL,
                provenance_bit INTEGER NOT NULL,
                unlocked_at_ms INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res10),
                FOREIGN KEY (ride_id) REFERENCES rides(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS ride_res7_index (
                ride_id TEXT NOT NULL,
                h3_res7 INTEGER NOT NULL,
                PRIMARY KEY (ride_id, h3_res7),
                FOREIGN KEY (ride_id) REFERENCES rides(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS privacy_zones (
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
            """)
    }

    public func hasPersistedRideSync(rideId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "SELECT 1 FROM rides WHERE id = ? LIMIT 1;", -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            bindText(stmt, index: 1, value: rideId)
            return sqlite3_step(stmt) == SQLITE_ROW
        }
    }

    public func saveMainRideSync(record: AtlasMainRideRecord) throws {
        let trackJSON = try record.encodeTrackJSON()
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try execSQL(db, "BEGIN IMMEDIATE TRANSACTION;")
            do {
                try writeMainRideLocked(db: db, record: record, trackJSON: trackJSON)
                try execSQL(db, "COMMIT;")
            } catch {
                try? execSQL(db, "ROLLBACK;")
                throw error
            }
        }
    }

    // INVARIANT: ADR-003 §2.4 — mirror MultiSourceDeduplicator policy in main.sqlite transaction.
    @discardableResult
    public func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String {
        let trackJSON = try record.encodeTrackJSON()
        return try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try execSQL(db, "BEGIN IMMEDIATE TRANSACTION;")
            do {
                if try rideExistsLocked(db: db, rideId: record.rideId) {
                    try writeMainRideLocked(db: db, record: record, trackJSON: trackJSON)
                    try execSQL(db, "COMMIT;")
                    return record.rideId
                }

                let existingCandidates = try loadRideDeduplicationCandidatesLocked(db: db)
                let incomingHexes = Set(record.unlockedHexIds)
                var bestCandidate: StoredRideCandidate?
                var bestOverlap = 0.0

                for candidate in existingCandidates {
                    guard Self.isDeduplicationCandidate(incoming: record, existing: candidate) else { continue }
                    let overlap = Self.hexOverlapRatio(incomingHexes, candidate.hexIds)
                    if overlap >= 0.60 && overlap > bestOverlap {
                        bestOverlap = overlap
                        bestCandidate = candidate
                    }
                }

                guard let match = bestCandidate else {
                    try writeMainRideLocked(db: db, record: record, trackJSON: trackJSON)
                    try execSQL(db, "COMMIT;")
                    return record.rideId
                }

                let incomingRank = Self.sourcePriorityRank(record.sourceProvider)
                let existingRank = Self.sourcePriorityRank(match.sourceProvider)
                let incomingWins = (incomingRank != existingRank)
                    ? (incomingRank > existingRank)
                    : (incomingHexes.count > match.hexIds.count)

                if incomingWins {
                    try deleteMainRideLocked(db: db, rideId: match.id)
                    try writeMainRideLocked(db: db, record: record, trackJSON: trackJSON)
                    try execSQL(db, "COMMIT;")
                    return record.rideId
                } else {
                    try execSQL(db, "COMMIT;")
                    return match.id
                }
            } catch {
                try? execSQL(db, "ROLLBACK;")
                throw error
            }
        }
    }

    public func persistedRideCountSync() throws -> Int {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM rides;", -1, &stmt, nil) == SQLITE_OK,
                  sqlite3_step(stmt) == SQLITE_ROW else {
                throw CocoaError(.fileReadUnknown)
            }
            return Int(sqlite3_column_int64(stmt, 0))
        }
    }

    public func databaseSummarySync() throws -> AtlasDatabaseSummary {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.readDatabaseSummary(from: db, databaseURL: databaseURL)
        }
    }

    internal static func readDatabaseSummary(at databaseURL: URL) throws -> AtlasDatabaseSummary {
        var handle: OpaquePointer?
        guard sqlite3_open_v2(
            databaseURL.path,
            &handle,
            SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX,
            nil
        ) == SQLITE_OK, let handle else {
            if let handle { sqlite3_close(handle) }
            throw CocoaError(.fileReadUnknown)
        }
        defer { sqlite3_close(handle) }
        sqlite3_busy_timeout(handle, 1_000)
        return try readDatabaseSummary(from: handle, databaseURL: databaseURL)
    }

    internal static func readDatabaseSummary(from db: OpaquePointer, databaseURL: URL) throws -> AtlasDatabaseSummary {
        let rideCount = try queryCount(db: db, sql: "SELECT COUNT(*) FROM rides;")
        let unlockedHexCount = try queryCount(db: db, sql: "SELECT COUNT(DISTINCT h3_res10) FROM ride_hex_witness;")
        let activePrivacyZoneCount = try queryCount(db: db, sql: "SELECT COUNT(*) FROM privacy_zones WHERE active != 0;")
        let databaseSizeBytes = sqliteFileSizeBytes(at: databaseURL)
        return AtlasDatabaseSummary(
            rideCount: rideCount,
            unlockedHexCount: unlockedHexCount,
            activePrivacyZoneCount: activePrivacyZoneCount,
            databaseSizeBytes: databaseSizeBytes
        )
    }

    internal static func sqliteFileSizeBytes(at databaseURL: URL) -> Int64 {
        let fm = FileManager.default
        var total: Int64 = 0
        for suffix in ["", "-wal"] {
            let path = databaseURL.path + suffix
            if let attrs = try? fm.attributesOfItem(atPath: path),
               let size = (attrs[.size] as? NSNumber)?.int64Value,
               size > 0 {
                total += size
            }
        }
        return total
    }

    private static func queryCount(db: OpaquePointer, sql: String) throws -> Int {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK,
              sqlite3_step(stmt) == SQLITE_ROW else {
            throw CocoaError(.fileReadUnknown)
        }
        return max(0, Int(sqlite3_column_int64(stmt, 0)))
    }

    public func loadMainRideSync(rideId: String) throws -> PersistedMainRideSnapshot? {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = "SELECT integrity_flag, distance_meters, track_json FROM rides WHERE id = ? LIMIT 1;"
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            bindText(stmt, index: 1, value: rideId)
            guard sqlite3_step(stmt) == SQLITE_ROW else { return nil }
            let flagRaw = readText(stmt, index: 0)
            let integrityFlag = NativeIntegrityFlag(rawValue: flagRaw) ?? .clean
            let distanceMeters = sqlite3_column_double(stmt, 1)
            let track: PersistedTrack?
            if sqlite3_column_type(stmt, 2) != SQLITE_NULL {
                let rawJson = readText(stmt, index: 2)
                track = try JSONDecoder().decode(PersistedTrack.self, from: Data(rawJson.utf8))
            } else {
                track = nil
            }

            var hexStmt: OpaquePointer?
            defer { sqlite3_finalize(hexStmt) }
            guard sqlite3_prepare_v2(
                db,
                "SELECT h3_res10 FROM ride_hex_witness WHERE ride_id = ? ORDER BY h3_res10 ASC;",
                -1, &hexStmt, nil
            ) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            bindText(hexStmt, index: 1, value: rideId)
            var hexIds = [UInt64]()
            while sqlite3_step(hexStmt) == SQLITE_ROW {
                hexIds.append(UInt64(bitPattern: sqlite3_column_int64(hexStmt, 0)))
            }
            return PersistedMainRideSnapshot(
                rideId: rideId,
                integrityFlag: integrityFlag,
                distanceMeters: distanceMeters,
                unlockedHexIds: hexIds,
                track: track
            )
        }
    }

    private struct StoredRideCandidate {
        let id: String
        let startedAtMs: Int64
        let endedAtMs: Int64
        let distanceMeters: Double
        let startH3Res8: UInt64
        let sourceProvider: String
        let hexIds: Set<UInt64>
    }

    private func rideExistsLocked(db: OpaquePointer, rideId: String) throws -> Bool {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "SELECT 1 FROM rides WHERE id = ? LIMIT 1;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        bindText(stmt, index: 1, value: rideId)
        return sqlite3_step(stmt) == SQLITE_ROW
    }

    private func loadRideDeduplicationCandidatesLocked(db: OpaquePointer) throws -> [StoredRideCandidate] {
        var hexByRide: [String: Set<UInt64>] = [:]
        var witnessStmt: OpaquePointer?
        defer { sqlite3_finalize(witnessStmt) }
        guard sqlite3_prepare_v2(db, "SELECT ride_id, h3_res10 FROM ride_hex_witness;", -1, &witnessStmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        while sqlite3_step(witnessStmt) == SQLITE_ROW {
            let rideId = readText(witnessStmt, index: 0)
            let cell = UInt64(bitPattern: sqlite3_column_int64(witnessStmt, 1))
            hexByRide[rideId, default: []].insert(cell)
        }

        var rideStmt: OpaquePointer?
        defer { sqlite3_finalize(rideStmt) }
        let sql = """
            SELECT id, started_at_ms, ended_at_ms, distance_meters, start_h3_res8, source_provider
            FROM rides
            ORDER BY started_at_ms ASC, id ASC;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &rideStmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        var candidates: [StoredRideCandidate] = []
        while sqlite3_step(rideStmt) == SQLITE_ROW {
            let id = readText(rideStmt, index: 0)
            candidates.append(StoredRideCandidate(
                id: id,
                startedAtMs: sqlite3_column_int64(rideStmt, 1),
                endedAtMs: sqlite3_column_int64(rideStmt, 2),
                distanceMeters: sqlite3_column_double(rideStmt, 3),
                startH3Res8: UInt64(bitPattern: sqlite3_column_int64(rideStmt, 4)),
                sourceProvider: readText(rideStmt, index: 5),
                hexIds: hexByRide[id] ?? []
            ))
        }
        return candidates
    }

    private func deleteMainRideLocked(db: OpaquePointer, rideId: String) throws {
        for sql in [
            "DELETE FROM ride_hex_witness WHERE ride_id = ?;",
            "DELETE FROM ride_res7_index WHERE ride_id = ?;",
            "DELETE FROM rides WHERE id = ?;",
        ] {
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindText(stmt, index: 1, value: rideId)
            guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        }
    }

    private func writeMainRideLocked(db: OpaquePointer, record: AtlasMainRideRecord, trackJSON: String) throws {
        var delWitness: OpaquePointer?
        defer { sqlite3_finalize(delWitness) }
        guard sqlite3_prepare_v2(db, "DELETE FROM ride_hex_witness WHERE ride_id = ?;", -1, &delWitness, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindText(delWitness, index: 1, value: record.rideId)
        guard sqlite3_step(delWitness) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }

        var delRes7: OpaquePointer?
        defer { sqlite3_finalize(delRes7) }
        guard sqlite3_prepare_v2(db, "DELETE FROM ride_res7_index WHERE ride_id = ?;", -1, &delRes7, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindText(delRes7, index: 1, value: record.rideId)
        guard sqlite3_step(delRes7) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }

        var upsert: OpaquePointer?
        defer { sqlite3_finalize(upsert) }
        let sql = """
            INSERT OR REPLACE INTO rides(
                id, rider_id, title, started_at_ms, ended_at_ms, distance_meters,
                start_h3_res8, h3_library_version, hex_set_format_version, track_json,
                source_provider, integrity_flag, social_visibility_eligible
            ) VALUES (?, ?, ?, ?, ?, ?, ?, 4, 1, ?, ?, ?, 1);
            """
        guard sqlite3_prepare_v2(db, sql, -1, &upsert, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindText(upsert, index: 1, value: record.rideId)
        bindText(upsert, index: 2, value: record.riderId)
        if let title = record.title { bindText(upsert, index: 3, value: title) } else { sqlite3_bind_null(upsert, 3) }
        sqlite3_bind_int64(upsert, 4, record.startedAtMs)
        sqlite3_bind_int64(upsert, 5, record.endedAtMs)
        sqlite3_bind_double(upsert, 6, record.distanceMeters)
        sqlite3_bind_int64(upsert, 7, Int64(bitPattern: record.startH3Res8))
        bindText(upsert, index: 8, value: trackJSON)
        bindText(upsert, index: 9, value: record.sourceProvider)
        bindText(upsert, index: 10, value: record.integrityFlag.rawValue)
        guard sqlite3_step(upsert) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }

        var insWitness: OpaquePointer?
        defer { sqlite3_finalize(insWitness) }
        guard sqlite3_prepare_v2(
            db,
            "INSERT OR REPLACE INTO ride_hex_witness(ride_id, h3_res10, provenance_bit, unlocked_at_ms) VALUES (?, ?, ?, ?);",
            -1, &insWitness, nil
        ) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        for hex in record.unlockedHexIds {
            sqlite3_reset(insWitness)
            bindText(insWitness, index: 1, value: record.rideId)
            sqlite3_bind_int64(insWitness, 2, Int64(bitPattern: hex))
            sqlite3_bind_int(insWitness, 3, Int32(record.provenanceBit))
            sqlite3_bind_int64(insWitness, 4, record.endedAtMs)
            guard sqlite3_step(insWitness) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        }

        var insRes7: OpaquePointer?
        defer { sqlite3_finalize(insRes7) }
        guard sqlite3_prepare_v2(
            db,
            "INSERT OR REPLACE INTO ride_res7_index(ride_id, h3_res7) VALUES (?, ?);",
            -1, &insRes7, nil
        ) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        for parent in record.res7FilterHexIds {
            sqlite3_reset(insRes7)
            bindText(insRes7, index: 1, value: record.rideId)
            sqlite3_bind_int64(insRes7, 2, Int64(bitPattern: parent))
            guard sqlite3_step(insRes7) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        }
    }

    private static func isDeduplicationCandidate(incoming: AtlasMainRideRecord, existing: StoredRideCandidate) -> Bool {
        let startTimeMatch = abs(incoming.startedAtMs - existing.startedAtMs) <= 60_000
        let startCellMatch = incoming.startH3Res8 == existing.startH3Res8
        let maxDist = max(incoming.distanceMeters, existing.distanceMeters)
        let distanceMatch = (maxDist == 0.0) || (abs(incoming.distanceMeters - existing.distanceMeters) / maxDist <= 0.03)
        if startTimeMatch && startCellMatch && distanceMatch {
            return true
        }
        let durA = max(0, incoming.endedAtMs - incoming.startedAtMs)
        let durB = max(0, existing.endedAtMs - existing.startedAtMs)
        let minDur = min(durA, durB)
        guard minDur > 0 else { return false }
        let overlapMs = max(0, min(incoming.endedAtMs, existing.endedAtMs) - max(incoming.startedAtMs, existing.startedAtMs))
        return Double(overlapMs) / Double(minDur) > 0.50
    }

    private static func hexOverlapRatio(_ a: Set<UInt64>, _ b: Set<UInt64>) -> Double {
        let minSize = min(a.count, b.count)
        guard minSize > 0 else { return 0.0 }
        return Double(a.intersection(b).count) / Double(minSize)
    }

    private static func sourcePriorityRank(_ provider: String) -> Int {
        switch provider {
        case "NATIVE_GPS": return 4
        case "FILE_IMPORT_FIT": return 3
        case "APPLE_HEALTHKIT": return 2
        case "FILE_IMPORT_GPX", "FILE_IMPORT_TCX": return 1
        default: return 0
        }
    }

    public func unlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "SELECT DISTINCT h3_res10 FROM ride_hex_witness ORDER BY h3_res10 ASC;", -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            var ids = [UInt64]()
            while sqlite3_step(stmt) == SQLITE_ROW {
                ids.append(UInt64(bitPattern: sqlite3_column_int64(stmt, 0)))
            }
            return ids
        }
    }

    public func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = """
                INSERT OR REPLACE INTO privacy_zones(
                    id, name, kind, center_lat_deg, center_lon_deg, radius_meters,
                    jitter_lat_deg, jitter_lon_deg, created_at_ms, active
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindText(stmt, index: 1, value: zone.id)
            bindText(stmt, index: 2, value: zone.name)
            bindText(stmt, index: 3, value: zone.kind)
            sqlite3_bind_double(stmt, 4, zone.centerLatDeg)
            sqlite3_bind_double(stmt, 5, zone.centerLonDeg)
            sqlite3_bind_double(stmt, 6, zone.radiusMeters)
            sqlite3_bind_double(stmt, 7, zone.jitterLatDeg)
            sqlite3_bind_double(stmt, 8, zone.jitterLonDeg)
            sqlite3_bind_int64(stmt, 9, zone.createdAtMs)
            sqlite3_bind_int64(stmt, 10, zone.active ? 1 : 0)
            guard sqlite3_step(stmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }
        }
    }

    public func activePrivacyZonesSync() throws -> [PersistedPrivacyZone] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = """
                SELECT id, name, kind, center_lat_deg, center_lon_deg, radius_meters,
                       jitter_lat_deg, jitter_lon_deg, created_at_ms, active
                FROM privacy_zones
                WHERE active != 0
                ORDER BY created_at_ms ASC, id ASC;
                """
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            var zones = [PersistedPrivacyZone]()
            while sqlite3_step(stmt) == SQLITE_ROW {
                zones.append(PersistedPrivacyZone(
                    id: readText(stmt, index: 0),
                    name: readText(stmt, index: 1),
                    kind: readText(stmt, index: 2),
                    centerLatDeg: sqlite3_column_double(stmt, 3),
                    centerLonDeg: sqlite3_column_double(stmt, 4),
                    radiusMeters: sqlite3_column_double(stmt, 5),
                    jitterLatDeg: sqlite3_column_double(stmt, 6),
                    jitterLonDeg: sqlite3_column_double(stmt, 7),
                    createdAtMs: sqlite3_column_int64(stmt, 8),
                    active: sqlite3_column_int64(stmt, 9) != 0
                ))
            }
            return zones
        }
    }

    public func deletePrivacyZoneSync(zoneId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "DELETE FROM privacy_zones WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindText(stmt, index: 1, value: zoneId)
            guard sqlite3_step(stmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }
            return sqlite3_changes(db) > 0
        }
    }

    private func executeDDL(_ sql: String) throws {
        guard let db else { throw CocoaError(.fileWriteUnknown) }
        try execSQL(db, sql)
    }

    private func execSQL(_ db: OpaquePointer, _ sql: String) throws {
        var errMsg: UnsafeMutablePointer<CChar>?
        let rc = sqlite3_exec(db, sql, nil, nil, &errMsg)
        if let errMsg { sqlite3_free(errMsg) }
        guard rc == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
    }

    private func bindText(_ stmt: OpaquePointer?, index: Int32, value: String) {
        let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        sqlite3_bind_text(stmt, index, value, -1, transient)
    }

    private func readText(_ stmt: OpaquePointer?, index: Int32) -> String {
        guard let ptr = sqlite3_column_text(stmt, index) else { return "" }
        return String(cString: ptr)
    }
}

#if canImport(TraVerseStorage)
import TraVerseStorage

public final class LiveAtlasRideStorage: AtlasRideStorage, AtlasRidePersistencePort, @unchecked Sendable {
    private let paths: TraVerseStoragePaths
    private let lock = NSLock()
    private var storage: IosAtlasStorage?

    public init(paths: TraVerseStoragePaths) { self.paths = paths }

    public func unlockedCellIDs() async throws -> [UInt64] {
        try unlockedCellIDsSync()
    }

    public func unlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            try openLocked().unlockedCellIds().map(\.uint64Value)
        }
    }

    public func databaseSummarySync() throws -> AtlasDatabaseSummary {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.readDatabaseSummary(at: paths.mainSqliteURL)
        }
    }

    public func databaseSummary() async throws -> AtlasDatabaseSummary {
        try databaseSummarySync()
    }

    public func hasPersistedRideSync(rideId: String) throws -> Bool {
        try lock.withLock {
            try openLocked().hasRide(rideId: rideId)
        }
    }

    public func saveMainRideSync(record: AtlasMainRideRecord) throws {
        let json = try record.encodeRideJSON()
        try lock.withLock {
            try openLocked().saveMainRide(json: json)
        }
    }

    @discardableResult
    public func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String {
        let json = try record.encodeRideJSON()
        return try lock.withLock {
            try openLocked().ingestMainRide(json: json)
        }
    }

    public func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws {
        let data = try JSONEncoder().encode(zone)
        let json = String(decoding: data, as: UTF8.self)
        try lock.withLock {
            try openLocked().savePrivacyZone(json: json)
        }
    }

    public func activePrivacyZonesSync() throws -> [PersistedPrivacyZone] {
        let raw = try lock.withLock {
            try openLocked().activePrivacyZonesJson()
        }
        return try JSONDecoder().decode([PersistedPrivacyZone].self, from: Data(raw.utf8))
    }

    public func deletePrivacyZoneSync(zoneId: String) throws -> Bool {
        try lock.withLock {
            try openLocked().deletePrivacyZone(zoneId: zoneId)
        }
    }

    public func hasExternalWorkout(_ id: UUID) async throws -> Bool {
        try lock.withLock {
            try openLocked().hasExternalWorkout(externalId: id.uuidString)
        }
    }

    public func ingestHealthKitRide(json: String) async throws -> Int? {
        try lock.withLock {
            let count = try openLocked().importHealthKitRide(json: json)
            return count >= 0 ? Int(count) : nil
        }
    }

    public func exportAtlasEntries(from mainDatabase: URL) async throws -> [String: String] {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileReadNoPermission) }
        return try lock.withLock {
            try openLocked().exportAtlasEntries(exportedAtMs: Int64(Date().timeIntervalSince1970 * 1000))
        }
    }

    public func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileWriteNoPermission) }
        return try lock.withLock {
            Int(try openLocked().restoreAtlasEntries(entries: entries))
        }
    }

    public func purgeHealthKitDatabase() async throws {
        try lock.withLock {
            storage?.close()
            storage = nil
            let fm = FileManager.default
            let basePath = paths.healthKitSqliteURL.path
            for suffix in ["", "-wal", "-shm", "-journal"] {
                let candidate = basePath + suffix
                if fm.fileExists(atPath: candidate) {
                    try fm.removeItem(atPath: candidate)
                }
            }
            _ = try openLocked()
        }
    }

    private func openLocked() throws -> IosAtlasStorage {
        if let storage { return storage }
        let main = paths.mainSqliteURL
        let hk = paths.healthKitSqliteURL
        let cache = paths.unlockedHexCacheURL
        let directories = [main, hk, cache].map { $0.deletingLastPathComponent().resolvingSymlinksInPath().standardizedFileURL }
        guard Set(directories).count == 3 else { throw CocoaError(.fileWriteNoPermission) }
        for (index, var url) in directories.enumerated() {
            try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            if index != 0 {
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try url.setResourceValues(values)
            }
            try FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: url.path)
        }
        let value = try IosAtlasStorage(mainPath: main.path, hkPath: hk.path, cachePath: cache.path)
        storage = value
        return value
    }

    deinit { storage?.close() }
}
#endif

public final class LiveHealthKitStoragePort: HealthKitPort, @unchecked Sendable {
    private let paths: TraVerseStoragePaths
    private let onPurge: (@Sendable () -> Void)?

    public init(paths: TraVerseStoragePaths, onPurge: (@Sendable () -> Void)? = nil) {
        self.paths = paths
        self.onPurge = onPurge
    }

    // INVARIANT: Apple 5.1.3(i) — remove isolated hk.sqlite and SQLite sidecars on user-requested purge.
    public func purgeAllHealthKitData() {
        if let onPurge {
            onPurge()
            return
        }
        let fm = FileManager.default
        let basePath = paths.healthKitSqliteURL.path
        for suffix in ["", "-wal", "-shm", "-journal"] {
            let candidate = basePath + suffix
            if fm.fileExists(atPath: candidate) {
                try? fm.removeItem(atPath: candidate)
            }
        }
    }
}
