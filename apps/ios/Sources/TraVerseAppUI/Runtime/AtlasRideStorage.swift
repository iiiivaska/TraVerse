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
    public let bikeId: String?
    public let questId: String?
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
        bikeId: String? = nil,
        questId: String? = nil,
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
        self.bikeId = bikeId
        self.questId = questId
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
        if let bikeId, TraVerseUuidV7Generator.isValid(bikeId) {
            ride["bikeId"] = bikeId
        }
        if let questId, TraVerseUuidV7Generator.isValid(questId) {
            ride["questId"] = questId
        }
        if let title, !title.isEmpty {
            ride["title"] = title
        }
        let data = try JSONSerialization.data(withJSONObject: ride, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }
}

public enum BikeValhallaProfile: String, CaseIterable, Codable, Equatable, Hashable, Sendable, Identifiable {
    case city = "CITY"
    case lightGravel = "LIGHT_GRAVEL"
    case road = "ROAD"
    case mtb = "MTB"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .city: return "Город"
        case .lightGravel: return "Лёгкий гревел"
        case .road: return "Шоссе"
        case .mtb: return "MTB"
        }
    }

    public var upperTag: String {
        switch self {
        case .city: return "ГОРОД"
        case .lightGravel: return "ЛЁГКИЙ ГРЕВЕЛ"
        case .road: return "ШОССЕ"
        case .mtb: return "MTB"
        }
    }

    public var nativeRoutingProfile: NativeBicycleRoutingProfile {
        switch self {
        case .city: return .city
        case .lightGravel: return .gravel
        case .road: return .road
        case .mtb: return .mtb
        }
    }
}

public struct PersistedBike: Codable, Equatable, Hashable, Sendable, Identifiable {
    public let id: String
    public let name: String
    public let valhallaProfile: BikeValhallaProfile
    public let chainKmOffset: Double
    public let chainKmLimit: Double
    public let padsKmOffset: Double
    public let padsKmLimit: Double
    public let isDefault: Bool
    public let createdAtMs: Int64

    public init(
        id: String = TraVerseUuidV7Generator.generate(),
        name: String,
        valhallaProfile: BikeValhallaProfile = .city,
        chainKmOffset: Double = 0.0,
        chainKmLimit: Double = 300.0,
        padsKmOffset: Double = 0.0,
        padsKmLimit: Double = 1500.0,
        isDefault: Bool = true,
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) {
        self.id = id
        self.name = name
        self.valhallaProfile = valhallaProfile
        self.chainKmOffset = chainKmOffset.isFinite ? chainKmOffset : 0.0
        self.chainKmLimit = (chainKmLimit.isFinite && chainKmLimit > 0.0) ? chainKmLimit : 300.0
        self.padsKmOffset = padsKmOffset.isFinite ? padsKmOffset : 0.0
        self.padsKmLimit = (padsKmLimit.isFinite && padsKmLimit > 0.0) ? padsKmLimit : 1500.0
        self.isDefault = isDefault
        self.createdAtMs = max(0, createdAtMs)
    }
}

public struct PersistedBikeWithMileage: Equatable, Hashable, Sendable, Identifiable {
    public let bike: PersistedBike
    public let totalDistanceMeters: Double
    public let rideCount: Int

    public var id: String { bike.id }

    public var totalDistanceKm: Double {
        max(0.0, totalDistanceMeters) / 1000.0
    }

    public var chainKmCurrent: Int {
        max(0, Int((totalDistanceKm - bike.chainKmOffset).rounded()))
    }

    public var padsKmCurrent: Int {
        max(0, Int((totalDistanceKm - bike.padsKmOffset).rounded()))
    }

    public init(bike: PersistedBike, totalDistanceMeters: Double, rideCount: Int) {
        self.bike = bike
        self.totalDistanceMeters = totalDistanceMeters.isFinite ? max(0.0, totalDistanceMeters) : 0.0
        self.rideCount = max(0, rideCount)
    }
}

public struct PersistedMaintenanceSchedule: Codable, Equatable, Hashable, Sendable, Identifiable {
    public static let chainComponentName = "Смазка цепи"
    public static let padsComponentName = "Плановое ТО / Колодки"
    public static let defaultChainIntervalMeters: Double = 300_000.0
    public static let defaultPadsIntervalMeters: Double = 1_500_000.0

    public let id: String
    public let bikeId: String
    public let componentName: String
    public let intervalMeters: Double?
    public let intervalDays: Int?
    public let lastServicedAtMs: Int64?
    public let lastServicedOdometerMeters: Double

    public init(
        id: String = TraVerseUuidV7Generator.generate(),
        bikeId: String,
        componentName: String,
        intervalMeters: Double? = nil,
        intervalDays: Int? = nil,
        lastServicedAtMs: Int64? = nil,
        lastServicedOdometerMeters: Double = 0.0
    ) {
        self.id = id
        self.bikeId = bikeId
        self.componentName = componentName
        self.intervalMeters = intervalMeters.flatMap { ($0.isFinite && $0 > 0.0) ? $0 : nil }
        self.intervalDays = intervalDays.flatMap { $0 > 0 ? $0 : nil }
        self.lastServicedAtMs = lastServicedAtMs.map { max(0, $0) }
        self.lastServicedOdometerMeters = lastServicedOdometerMeters.isFinite ? lastServicedOdometerMeters : 0.0
    }
}

public struct AtlasDatabaseSummary: Equatable, Sendable {
    public let rideCount: Int
    public let unlockedHexCount: Int
    public let activePrivacyZoneCount: Int
    public let bikeCount: Int
    public let databaseSizeBytes: Int64

    public init(
        rideCount: Int = 0,
        unlockedHexCount: Int = 0,
        activePrivacyZoneCount: Int = 0,
        bikeCount: Int = 0,
        databaseSizeBytes: Int64 = 0
    ) {
        self.rideCount = max(0, rideCount)
        self.unlockedHexCount = max(0, unlockedHexCount)
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.bikeCount = max(0, bikeCount)
        self.databaseSizeBytes = max(0, databaseSizeBytes)
    }

    public static let empty = AtlasDatabaseSummary()
}

public enum PersistedSourceProvider: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case nativeGps = "NATIVE_GPS"
    case fileImportFit = "FILE_IMPORT_FIT"
    case fileImportGpx = "FILE_IMPORT_GPX"
    case fileImportTcx = "FILE_IMPORT_TCX"
    case appleHealthKit = "APPLE_HEALTHKIT"

    public var isHealthKit: Bool { self == .appleHealthKit }

    public var isFileImport: Bool {
        switch self {
        case .fileImportFit, .fileImportGpx, .fileImportTcx:
            return true
        case .nativeGps, .appleHealthKit:
            return false
        }
    }

    public var defaultSocialVisibilityEligible: Bool { !isHealthKit }
}

public struct PersistedRideProvenance: Codable, Equatable, Hashable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let sourceProvider: PersistedSourceProvider
    public let deviceManufacturer: String?
    public let deviceModel: String?
    public let externalSourceId: String?
    public let externalSourceBundleId: String?
    public let integrityFlag: NativeIntegrityFlag
    public let socialVisibilityEligible: Bool
    public let importedAtMs: Int64?

    public var description: String { "PersistedRideProvenance(<redacted>)" }
    public var debugDescription: String { "PersistedRideProvenance(<redacted>)" }

    public init(
        sourceProvider: PersistedSourceProvider,
        deviceManufacturer: String? = nil,
        deviceModel: String? = nil,
        externalSourceId: String? = nil,
        externalSourceBundleId: String? = nil,
        integrityFlag: NativeIntegrityFlag = .clean,
        socialVisibilityEligible: Bool? = nil,
        importedAtMs: Int64? = nil
    ) {
        self.sourceProvider = sourceProvider
        self.deviceManufacturer = deviceManufacturer
        self.deviceModel = deviceModel
        self.externalSourceId = externalSourceId
        self.externalSourceBundleId = externalSourceBundleId
        self.integrityFlag = integrityFlag
        // INVARIANT: Apple 5.1.3(i) — APPLE_HEALTHKIT rides are never social-visibility eligible.
        self.socialVisibilityEligible = sourceProvider.isHealthKit
            ? false
            : (socialVisibilityEligible ?? sourceProvider.defaultSocialVisibilityEligible)
        self.importedAtMs = importedAtMs
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawProvider = try container.decode(String.self, forKey: .sourceProvider)
        let provider = PersistedSourceProvider(rawValue: rawProvider) ?? .nativeGps
        self.sourceProvider = provider
        self.deviceManufacturer = try container.decodeIfPresent(String.self, forKey: .deviceManufacturer)
        self.deviceModel = try container.decodeIfPresent(String.self, forKey: .deviceModel)
        self.externalSourceId = try container.decodeIfPresent(String.self, forKey: .externalSourceId)
        self.externalSourceBundleId = try container.decodeIfPresent(String.self, forKey: .externalSourceBundleId)
        let rawFlag = try container.decodeIfPresent(String.self, forKey: .integrityFlag)
        self.integrityFlag = rawFlag.flatMap(NativeIntegrityFlag.init(rawValue:)) ?? .clean
        let decodedEligible = try container.decodeIfPresent(Bool.self, forKey: .socialVisibilityEligible)
            ?? provider.defaultSocialVisibilityEligible
        self.socialVisibilityEligible = provider.isHealthKit ? false : decodedEligible
        self.importedAtMs = try container.decodeIfPresent(Int64.self, forKey: .importedAtMs)
    }

    public func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(sourceProvider, forKey: .sourceProvider)
        try container.encodeIfPresent(deviceManufacturer, forKey: .deviceManufacturer)
        try container.encodeIfPresent(deviceModel, forKey: .deviceModel)
        try container.encodeIfPresent(externalSourceId, forKey: .externalSourceId)
        try container.encodeIfPresent(externalSourceBundleId, forKey: .externalSourceBundleId)
        try container.encode(integrityFlag.rawValue, forKey: .integrityFlag)
        try container.encode(socialVisibilityEligible, forKey: .socialVisibilityEligible)
        try container.encodeIfPresent(importedAtMs, forKey: .importedAtMs)
    }

    private enum CodingKeys: String, CodingKey {
        case sourceProvider
        case deviceManufacturer
        case deviceModel
        case externalSourceId
        case externalSourceBundleId
        case integrityFlag
        case socialVisibilityEligible
        case importedAtMs
    }
}

public struct NormalizedSilhouettePoint: Codable, Equatable, Hashable, Sendable {
    public let x: Double
    public let y: Double

    public init(x: Double, y: Double) {
        self.x = min(max(x.isFinite ? x : 0.5, 0.0), 1.0)
        self.y = min(max(y.isFinite ? y : 0.5, 0.0), 1.0)
    }
}

public struct PersistedRideSummary: Codable, Equatable, Hashable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let riderId: String
    public let bikeId: String?
    public let questId: String?
    public let title: String?
    public let startedAtMs: Int64
    public let endedAtMs: Int64
    public let distanceMeters: Double
    public let unlockedHexCount: Int
    public let provenance: PersistedRideProvenance

    public var durationMs: Int64 { max(0, endedAtMs - startedAtMs) }
    public var description: String { "PersistedRideSummary(<redacted>)" }
    public var debugDescription: String { "PersistedRideSummary(<redacted>)" }

    public init(
        id: String,
        riderId: String,
        bikeId: String? = nil,
        questId: String? = nil,
        title: String? = nil,
        startedAtMs: Int64,
        endedAtMs: Int64,
        distanceMeters: Double,
        unlockedHexCount: Int,
        provenance: PersistedRideProvenance
    ) {
        self.id = id
        self.riderId = riderId
        self.bikeId = bikeId
        self.questId = questId
        self.title = title
        self.startedAtMs = max(0, startedAtMs)
        self.endedAtMs = max(max(0, startedAtMs), endedAtMs)
        self.distanceMeters = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.unlockedHexCount = max(0, unlockedHexCount)
        self.provenance = provenance
    }
}

public struct PersistedRideDetail: Equatable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let riderId: String
    public let bikeId: String?
    public let questId: String?
    public let title: String?
    public let startedAtMs: Int64
    public let endedAtMs: Int64
    public let distanceMeters: Double
    public let unlockedHexIds: [UInt64]
    public let track: PersistedTrack?
    public let provenance: PersistedRideProvenance

    public var durationMs: Int64 { max(0, endedAtMs - startedAtMs) }
    public var isExternalShareAllowed: Bool {
        !provenance.sourceProvider.isHealthKit && provenance.socialVisibilityEligible
    }
    public var description: String { "PersistedRideDetail(<redacted>)" }
    public var debugDescription: String { "PersistedRideDetail(<redacted>)" }

    public init(
        id: String,
        riderId: String,
        bikeId: String? = nil,
        questId: String? = nil,
        title: String? = nil,
        startedAtMs: Int64,
        endedAtMs: Int64,
        distanceMeters: Double,
        unlockedHexIds: [UInt64],
        track: PersistedTrack?,
        provenance: PersistedRideProvenance
    ) {
        self.id = id
        self.riderId = riderId
        self.bikeId = bikeId
        self.questId = questId
        self.title = title
        self.startedAtMs = max(0, startedAtMs)
        self.endedAtMs = max(max(0, startedAtMs), endedAtMs)
        self.distanceMeters = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.unlockedHexIds = unlockedHexIds
        self.track = track
        self.provenance = provenance
    }

    internal struct KmpWireDTO: Decodable {
        let id: String
        let riderId: String
        let bikeId: String?
        let questId: String?
        let title: String?
        let startedAtMs: Int64
        let endedAtMs: Int64
        let distanceMeters: Double
        let unlockedHexIds: [Int64]
        let track: PersistedTrack?
        let provenance: PersistedRideProvenance

        func toDomain() -> PersistedRideDetail {
            PersistedRideDetail(
                id: id,
                riderId: riderId,
                bikeId: bikeId,
                questId: questId,
                title: title,
                startedAtMs: startedAtMs,
                endedAtMs: endedAtMs,
                distanceMeters: distanceMeters,
                unlockedHexIds: unlockedHexIds.map { UInt64(bitPattern: $0) },
                track: track,
                provenance: provenance
            )
        }
    }
}

public struct PersistedTimedHexUnlock: Codable, Equatable, Hashable, Comparable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let hexId: UInt64
    public let unlockedAtMs: Int64
    public let isSocialAndBackupEligible: Bool

    public var description: String { "PersistedTimedHexUnlock(<redacted>)" }
    public var debugDescription: String { "PersistedTimedHexUnlock(<redacted>)" }

    public init(hexId: UInt64, unlockedAtMs: Int64, isSocialAndBackupEligible: Bool = true) {
        self.hexId = hexId
        self.unlockedAtMs = max(0, unlockedAtMs)
        self.isSocialAndBackupEligible = isSocialAndBackupEligible
    }

    public static func < (lhs: PersistedTimedHexUnlock, rhs: PersistedTimedHexUnlock) -> Bool {
        if lhs.unlockedAtMs != rhs.unlockedAtMs {
            return lhs.unlockedAtMs < rhs.unlockedAtMs
        }
        return lhs.hexId < rhs.hexId
    }

    internal struct KmpWireDTO: Decodable {
        let hexId: Int64
        let unlockedAtMs: Int64
        let isSocialAndBackupEligible: Bool?

        func toDomain(isSocialAndBackupEligible defaultEligible: Bool = true) -> PersistedTimedHexUnlock {
            PersistedTimedHexUnlock(
                hexId: UInt64(bitPattern: hexId),
                unlockedAtMs: unlockedAtMs,
                isSocialAndBackupEligible: isSocialAndBackupEligible ?? defaultEligible
            )
        }
    }
}

public struct ConfirmedRideProgressSummary: Sendable, Equatable {
    public let observationVersion: Int64
    public let confirmedRideCount: Int
    public let longestStreakDays: Int
    public let ruleVersion: Int64
    public let repeatThresholds: [Int]
    public let streakThresholds: [Int]
    public var rideId: String? = nil
    public var rideRepeatLevel: Int? = nil
    public var confirmedNewHexCount: Int? = nil
    public var confirmedExportNewHexCount: Int? = nil
}

protocol CheckedWalMainRideWriting: Sendable {
    func insertCheckedWalMainRide(_ record: AtlasMainRideRecord) throws -> Bool
}

public protocol AtlasRidePersistencePort: Sendable {
    func hasPersistedRideSync(rideId: String) throws -> Bool
    func saveMainRideSync(record: AtlasMainRideRecord) throws
    func saveMainRideSync(record: AtlasMainRideRecord, measureOpeningDelta: Bool) throws
    func requestConfirmedRideProgressRefresh(riderId: String)
    func confirmedRideProgressSync(riderId: String) throws -> ConfirmedRideProgressSummary?
    func confirmedRideProgressSync(riderId: String, rideId: String?) throws -> ConfirmedRideProgressSummary?
    func observeConfirmedRideProgress(_ onChange: @escaping @Sendable () -> Void)
    @discardableResult
    func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String
    func allRideSummariesSync() throws -> [PersistedRideSummary]
    func rideByIdSync(rideId: String) throws -> PersistedRideDetail?
    @discardableResult
    func updateRideMetadataSync(rideId: String, title: String?, bikeId: String?) throws -> Bool
    @discardableResult
    func deleteRideSync(rideId: String) throws -> Bool
    func unlockedCellIDsSync() throws -> [UInt64]
    func shareableUnlockedCellIDsSync() throws -> [UInt64]
    func shareSafeHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock]
    func personalHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock]
    func completedQuestsCountSync() throws -> Int
    func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws
    func activePrivacyZonesSync() throws -> [PersistedPrivacyZone]
    func deletePrivacyZoneSync(zoneId: String) throws -> Bool
    func listBikesSync() throws -> [PersistedBike]
    func saveBikeSync(_ bike: PersistedBike) throws
    func saveBikeSync(_ bike: PersistedBike, initialChainKm: Double?, initialPadsKm: Double?) throws
    @discardableResult
    func deleteBikeSync(bikeId: String) throws -> Bool
    func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage]
    func listMaintenanceSchedulesSync(bikeId: String?) throws -> [PersistedMaintenanceSchedule]
    func saveMaintenanceScheduleSync(_ schedule: PersistedMaintenanceSchedule) throws
    @discardableResult
    func deleteMaintenanceScheduleSync(scheduleId: String) throws -> Bool
    func upsertMaintenanceScheduleMetaSync(_ meta: PersistedMaintenanceScheduleMeta) throws
    func listMaintenanceScheduleMetaSync(bikeId: String?) throws -> [PersistedMaintenanceScheduleMeta]
    func stampMaintenanceAlertCycleTokensSync(_ tokensByScheduleId: [String: String]) throws
    @discardableResult
    func recordMaintenanceServiceAndHistorySync(
        entry: PersistedMaintenanceHistoryEntry,
        newAlertCycleToken: String?
    ) throws -> PersistedMaintenanceHistoryEntry
    @discardableResult
    func undoMaintenanceServiceSync(_ undoState: MaintenanceServiceUndoState) throws -> Bool
    func listMaintenanceHistorySync(bikeId: String?) throws -> [PersistedMaintenanceHistoryEntry]
    @discardableResult
    func updateMaintenanceHistoryNoteSync(entryId: String, notes: String?) throws -> Bool
    @discardableResult
    func deleteMaintenanceHistoryEntrySync(entryId: String) throws -> Bool
    func saveSavedRouteSync(_ record: SavedRouteRecord, originSource: String) throws
    func listSavedRoutesSync(regionPackId: String?) throws -> [SavedRouteRecord]
    func getSavedRouteSync(id: String) throws -> SavedRouteRecord?
    @discardableResult
    func setSavedRouteFavoriteSync(id: String, isFavorite: Bool) throws -> Bool
    @discardableResult
    func touchSavedRouteUsedSync(id: String, usedAtMs: Int64) throws -> Bool
    @discardableResult
    func renameSavedRouteSync(id: String, title: String) throws -> Bool
    @discardableResult
    func deleteSavedRouteSync(id: String) throws -> Bool
    func loadRideSilhouettesSync() throws -> [String: [NormalizedSilhouettePoint]]
    func databaseSummarySync() throws -> AtlasDatabaseSummary
    func smartGarageHealthKitMileageInputsSync(bikeId: String) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary])
}

public extension AtlasRidePersistencePort {
    func saveMainRideSync(record: AtlasMainRideRecord, measureOpeningDelta: Bool) throws {
        try saveMainRideSync(record: record)
    }
    func requestConfirmedRideProgressRefresh(riderId: String) {}
    func confirmedRideProgressSync(riderId: String) throws -> ConfirmedRideProgressSummary? { nil }
    func confirmedRideProgressSync(riderId: String, rideId: String?) throws -> ConfirmedRideProgressSummary? {
        guard rideId == nil else { return nil }
        return try confirmedRideProgressSync(riderId: riderId)
    }
    func observeConfirmedRideProgress(_ onChange: @escaping @Sendable () -> Void) {}
    func allRideSummariesSync() throws -> [PersistedRideSummary] { [] }
    func rideByIdSync(rideId: String) throws -> PersistedRideDetail? { nil }
    @discardableResult
    func updateRideMetadataSync(rideId: String, title: String?, bikeId: String?) throws -> Bool { false }
    @discardableResult
    func deleteRideSync(rideId: String) throws -> Bool { false }
    func readAllRideSummaries() throws -> [PersistedRideSummary] { try allRideSummariesSync() }
    func readRideDetail(rideId: String) throws -> PersistedRideDetail? { try rideByIdSync(rideId: rideId) }
    @discardableResult
    func updateRideMetadata(rideId: String, title: String?, bikeId: String?) throws -> Bool {
        try updateRideMetadataSync(rideId: rideId, title: title, bikeId: bikeId)
    }
    @discardableResult
    func deleteRide(rideId: String) throws -> Bool { try deleteRideSync(rideId: rideId) }
    func shareableUnlockedCellIDsSync() throws -> [UInt64] { try unlockedCellIDsSync() }
    func shareSafeHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        try shareableUnlockedCellIDsSync().map { PersistedTimedHexUnlock(hexId: $0, unlockedAtMs: 0, isSocialAndBackupEligible: true) }
    }
    func personalHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        try shareSafeHexUnlockTimelineSync()
    }
    func completedQuestsCountSync() throws -> Int { 0 }
    func smartGarageHealthKitMileageInputsSync(bikeId: String) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) { ([], []) }
    func listBikesSync() throws -> [PersistedBike] { [] }
    func saveBikeSync(_ bike: PersistedBike) throws {}
    func saveBikeSync(_ bike: PersistedBike, initialChainKm: Double?, initialPadsKm: Double?) throws {
        try saveBikeSync(bike)
    }
    @discardableResult
    func deleteBikeSync(bikeId: String) throws -> Bool { false }
    func saveSavedRouteSync(_ record: SavedRouteRecord, originSource: String) throws {}
    func listSavedRoutesSync(regionPackId: String?) throws -> [SavedRouteRecord] { [] }
    func getSavedRouteSync(id: String) throws -> SavedRouteRecord? { nil }
    @discardableResult
    func setSavedRouteFavoriteSync(id: String, isFavorite: Bool) throws -> Bool { false }
    @discardableResult
    func touchSavedRouteUsedSync(id: String, usedAtMs: Int64) throws -> Bool { false }
    @discardableResult
    func renameSavedRouteSync(id: String, title: String) throws -> Bool { false }
    @discardableResult
    func deleteSavedRouteSync(id: String) throws -> Bool { false }
    func loadRideSilhouettesSync() throws -> [String: [NormalizedSilhouettePoint]] { [:] }
    func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage] { [] }
    func listMaintenanceSchedulesSync(bikeId: String?) throws -> [PersistedMaintenanceSchedule] { [] }
    func saveMaintenanceScheduleSync(_ schedule: PersistedMaintenanceSchedule) throws {}
    @discardableResult
    func deleteMaintenanceScheduleSync(scheduleId: String) throws -> Bool { false }
    func upsertMaintenanceScheduleMetaSync(_ meta: PersistedMaintenanceScheduleMeta) throws {}
    func listMaintenanceScheduleMetaSync(bikeId: String?) throws -> [PersistedMaintenanceScheduleMeta] { [] }
    func stampMaintenanceAlertCycleTokensSync(_ tokensByScheduleId: [String: String]) throws {}
    @discardableResult
    func recordMaintenanceServiceAndHistorySync(
        entry: PersistedMaintenanceHistoryEntry,
        newAlertCycleToken: String?
    ) throws -> PersistedMaintenanceHistoryEntry { entry }
    @discardableResult
    func undoMaintenanceServiceSync(_ undoState: MaintenanceServiceUndoState) throws -> Bool { false }
    func listMaintenanceHistorySync(bikeId: String?) throws -> [PersistedMaintenanceHistoryEntry] { [] }
    @discardableResult
    func updateMaintenanceHistoryNoteSync(entryId: String, notes: String?) throws -> Bool { false }
    @discardableResult
    func deleteMaintenanceHistoryEntrySync(entryId: String) throws -> Bool { false }
    func databaseSummarySync() throws -> AtlasDatabaseSummary { .empty }
}

public final class SqliteAtlasMainStore: AtlasRidePersistencePort, @unchecked Sendable {
    internal final class RideSilhouetteCache: @unchecked Sendable {
        private struct Entry {
            let signature: String
            let points: [NormalizedSilhouettePoint]
        }

        private let lock = NSLock()
        private var entries: [String: Entry] = [:]

        func cachedPoints(for rideId: String, signature: String) -> [NormalizedSilhouettePoint]? {
            lock.withLock {
                guard let entry = entries[rideId], entry.signature == signature else { return nil }
                return entry.points
            }
        }

        func store(_ points: [NormalizedSilhouettePoint], for rideId: String, signature: String) {
            lock.withLock {
                entries[rideId] = Entry(signature: signature, points: points)
            }
        }

        func prune(keeping validRideIds: Set<String>) {
            lock.withLock {
                entries = entries.filter { validRideIds.contains($0.key) }
            }
        }
    }

    private let databaseURL: URL
    private let hkDatabaseURL: URL?
    private let lock = NSLock()
    private let silhouetteCache = RideSilhouetteCache()
    private var db: OpaquePointer?

    public init(mainSqliteURL: URL, hkSqliteURL: URL? = nil) throws {
        self.databaseURL = mainSqliteURL.standardizedFileURL
        self.hkDatabaseURL = hkSqliteURL?.standardizedFileURL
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
        sqlite3_busy_timeout(handle, 1_500)
        _ = try? execSQL(handle, "PRAGMA journal_mode = WAL;")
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
            CREATE TABLE IF NOT EXISTS bikes (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                brand TEXT,
                model TEXT,
                is_primary INTEGER NOT NULL DEFAULT 0,
                cumulative_distance_meters REAL NOT NULL DEFAULT 0.0,
                created_at_ms INTEGER NOT NULL,
                valhalla_profile TEXT NOT NULL DEFAULT '',
                chain_km_offset REAL NOT NULL DEFAULT 0.0,
                chain_km_limit REAL NOT NULL DEFAULT 300.0,
                pads_km_offset REAL NOT NULL DEFAULT 0.0,
                pads_km_limit REAL NOT NULL DEFAULT 1500.0,
                is_default INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS maintenance_schedules (
                id TEXT NOT NULL PRIMARY KEY,
                bike_id TEXT NOT NULL,
                component_name TEXT NOT NULL,
                interval_meters REAL,
                interval_days INTEGER,
                last_serviced_at_ms INTEGER,
                last_serviced_odometer_meters REAL NOT NULL DEFAULT 0.0,
                FOREIGN KEY (bike_id) REFERENCES bikes(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_maintenance_schedules_bike_id
            ON maintenance_schedules(bike_id);
            """)
        try Self.ensureBikesSchema(db: handle)
        try Self.ensureMaintenanceSchedulesSchema(db: handle)
        try Self.ensureSavedRoutesSchema(db: handle)
        try Self.ensureSmartGarageV4Schema(db: handle)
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
                try Self.syncCumulativeDistancesInCurrentTransaction(db: db)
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
                    try Self.syncCumulativeDistancesInCurrentTransaction(db: db)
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
                    try Self.syncCumulativeDistancesInCurrentTransaction(db: db)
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
                    try Self.syncCumulativeDistancesInCurrentTransaction(db: db)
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

    // INVARIANT: Never select or decode `track_json` here so Ride History stays instant on 1,000+ rides.
    public func allRideSummariesSync() throws -> [PersistedRideSummary] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            var supersededMainIds = Set<String>()
            var hkSummaries = [PersistedRideSummary]()
            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                try Self.withOptionalHealthKitDatabase(at: hkURL, readOnly: true) { hkDb in
                    if Self.tableExists(db: hkDb, name: "hk_supersedes_main_ride") {
                        var supStmt: OpaquePointer?
                        defer { sqlite3_finalize(supStmt) }
                        if sqlite3_prepare_v2(hkDb, "SELECT DISTINCT main_ride_id FROM hk_supersedes_main_ride;", -1, &supStmt, nil) == SQLITE_OK {
                            while sqlite3_step(supStmt) == SQLITE_ROW {
                                supersededMainIds.insert(Self.readTextStatic(supStmt, index: 0))
                            }
                        }
                    }
                    if Self.tableExists(db: hkDb, name: "hk_rides") {
                        hkSummaries = try Self.selectRideSummariesLocked(
                            db: hkDb,
                            ridesTable: "hk_rides",
                            witnessTable: "hk_hex_witness",
                            forceHealthKitPrivacy: true
                        )
                    }
                }
            }

            let mainSummaries = try Self.selectRideSummariesLocked(
                db: db,
                ridesTable: "rides",
                witnessTable: "ride_hex_witness",
                forceHealthKitPrivacy: false
            ).filter { !supersededMainIds.contains($0.id) }

            return (mainSummaries + hkSummaries).sorted { lhs, rhs in
                if lhs.startedAtMs != rhs.startedAtMs {
                    return lhs.startedAtMs > rhs.startedAtMs
                }
                return lhs.id > rhs.id
            }
        }
    }

    // INVARIANT: Apple 5.1.3 — strictly read-only, in-memory HealthKit + superseded-main ride inputs for Smart Garage 2.2
    // wear display & proactive alerts. Never mutates main.sqlite or backups.
    public func smartGarageHealthKitMileageInputsSync(
        bikeId: String
    ) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.selectSmartGarageHealthKitMileageInputsLocked(
                mainDb: db,
                hkDatabaseURL: hkDatabaseURL,
                bikeId: bikeId
            )
        }
    }

    internal static func readSmartGarageHealthKitMileageInputs(
        mainSqliteURL: URL,
        healthKitSqliteURL: URL,
        bikeId: String
    ) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        guard FileManager.default.fileExists(atPath: healthKitSqliteURL.path) else {
            return ([], [])
        }
        var mainDb: OpaquePointer?
        guard sqlite3_open_v2(mainSqliteURL.path, &mainDb, SQLITE_OPEN_READONLY, nil) == SQLITE_OK,
              let openedMain = mainDb else {
            sqlite3_close(mainDb)
            return ([], [])
        }
        defer { sqlite3_close(openedMain) }
        return try selectSmartGarageHealthKitMileageInputsLocked(
            mainDb: openedMain,
            hkDatabaseURL: healthKitSqliteURL,
            bikeId: bikeId
        )
    }

    private static func selectSmartGarageHealthKitMileageInputsLocked(
        mainDb: OpaquePointer,
        hkDatabaseURL: URL?,
        bikeId: String
    ) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        guard let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) else {
            return ([], [])
        }
        var supersededMainIds = Set<String>()
        var allHkSummaries = [PersistedRideSummary]()
        try withOptionalHealthKitDatabase(at: hkURL, readOnly: true) { hkDb in
            if tableExists(db: hkDb, name: "hk_supersedes_main_ride") {
                var supStmt: OpaquePointer?
                defer { sqlite3_finalize(supStmt) }
                if sqlite3_prepare_v2(hkDb, "SELECT DISTINCT main_ride_id FROM hk_supersedes_main_ride;", -1, &supStmt, nil) == SQLITE_OK {
                    while sqlite3_step(supStmt) == SQLITE_ROW {
                        supersededMainIds.insert(readTextStatic(supStmt, index: 0))
                    }
                }
            }
            if tableExists(db: hkDb, name: "hk_rides") {
                allHkSummaries = try selectRideSummariesLocked(
                    db: hkDb,
                    ridesTable: "hk_rides",
                    witnessTable: "hk_hex_witness",
                    forceHealthKitPrivacy: true
                )
            }
        }
        guard !allHkSummaries.isEmpty else { return ([], []) }

        let bikes = (try? listBikesRaw(from: mainDb)) ?? []
        let defaultBikeId = bikes.first(where: \.isDefault)?.id ?? bikes.first?.id
        let isTargetDefault = (defaultBikeId == bikeId)

        let bikeHkRides = allHkSummaries.filter { ride in
            if let assignedBikeId = ride.bikeId, !assignedBikeId.isEmpty {
                return assignedBikeId == bikeId
            }
            return isTargetDefault
        }
        guard !bikeHkRides.isEmpty else { return ([], []) }

        var supersededMainRides = [PersistedRideSummary]()
        if !supersededMainIds.isEmpty, tableExists(db: mainDb, name: "rides") {
            let mainSummaries = try selectRideSummariesLocked(
                db: mainDb,
                ridesTable: "rides",
                witnessTable: "ride_hex_witness",
                forceHealthKitPrivacy: false
            )
            supersededMainRides = mainSummaries.filter { ride in
                guard supersededMainIds.contains(ride.id) else { return false }
                if let assignedBikeId = ride.bikeId, !assignedBikeId.isEmpty {
                    return assignedBikeId == bikeId
                }
                return isTargetDefault
            }
        }
        return (bikeHkRides, supersededMainRides)
    }

    public func rideByIdSync(rideId: String) throws -> PersistedRideDetail? {
        if let fastDetail = try? Self.readRideDetailReadOnly(
            mainURL: databaseURL,
            hkURL: hkDatabaseURL,
            rideId: rideId
        ) {
            return fastDetail
        }
        return try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            if let mainDetail = try Self.selectRideDetailLocked(
                db: db,
                rideId: rideId,
                ridesTable: "rides",
                witnessTable: "ride_hex_witness",
                forceHealthKitPrivacy: false
            ) {
                return mainDetail
            }
            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                return try Self.withOptionalHealthKitDatabase(at: hkURL, readOnly: true) { hkDb in
                    guard Self.tableExists(db: hkDb, name: "hk_rides") else { return nil }
                    return try Self.selectRideDetailLocked(
                        db: hkDb,
                        rideId: rideId,
                        ridesTable: "hk_rides",
                        witnessTable: "hk_hex_witness",
                        forceHealthKitPrivacy: true
                    )
                }
            }
            return nil
        }
    }

    internal static func withReadOnlyDatabase<T>(
        at databaseURL: URL,
        _ body: (OpaquePointer) throws -> T
    ) throws -> T {
        var handle: OpaquePointer?
        guard sqlite3_open_v2(
            databaseURL.path,
            &handle,
            SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX,
            nil
        ) == SQLITE_OK, let handle else {
            if let handle { sqlite3_close_v2(handle) }
            throw CocoaError(.fileReadUnknown)
        }
        defer { sqlite3_close_v2(handle) }
        sqlite3_busy_timeout(handle, 1_500)
        return try body(handle)
    }

    internal static func readRideDetailReadOnly(
        mainURL: URL,
        hkURL: URL?,
        rideId: String
    ) throws -> PersistedRideDetail? {
        if FileManager.default.fileExists(atPath: mainURL.path) {
            let mainDetail: PersistedRideDetail? = try withReadOnlyDatabase(at: mainURL) { mainDb in
                guard tableExists(db: mainDb, name: "rides"),
                      tableExists(db: mainDb, name: "ride_hex_witness") else {
                    return nil
                }
                return try selectRideDetailLocked(
                    db: mainDb,
                    rideId: rideId,
                    ridesTable: "rides",
                    witnessTable: "ride_hex_witness",
                    forceHealthKitPrivacy: false
                )
            }
            if let mainDetail {
                return mainDetail
            }
        }
        if let hkURL, FileManager.default.fileExists(atPath: hkURL.path) {
            return try withReadOnlyDatabase(at: hkURL) { hkDb in
                guard tableExists(db: hkDb, name: "hk_rides"),
                      tableExists(db: hkDb, name: "hk_hex_witness") else {
                    return nil
                }
                return try selectRideDetailLocked(
                    db: hkDb,
                    rideId: rideId,
                    ridesTable: "hk_rides",
                    witnessTable: "hk_hex_witness",
                    forceHealthKitPrivacy: true
                )
            }
        }
        return nil
    }

    @discardableResult
    public func updateRideMetadataSync(rideId: String, title: String?, bikeId: String?) throws -> Bool {
        let normalizedTitle = title?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty
        return try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            let mainHandled: Bool? = try {
                try execSQL(db, "BEGIN IMMEDIATE TRANSACTION;")
                do {
                    var readStmt: OpaquePointer?
                    defer { sqlite3_finalize(readStmt) }
                    guard sqlite3_prepare_v2(
                        db,
                        "SELECT bike_id, distance_meters FROM rides WHERE id = ? LIMIT 1;",
                        -1, &readStmt, nil
                    ) == SQLITE_OK else {
                        throw CocoaError(.fileReadUnknown)
                    }
                    bindText(readStmt, index: 1, value: rideId)
                    guard sqlite3_step(readStmt) == SQLITE_ROW else {
                        try execSQL(db, "ROLLBACK;")
                        return nil
                    }
                    let oldBikeId = sqlite3_column_type(readStmt, 0) == SQLITE_NULL ? nil : readText(readStmt, index: 0)
                    let distanceMeters = max(0.0, sqlite3_column_double(readStmt, 1))

                    if let bikeId, !(try Self.bikeExists(db: db, id: bikeId)) {
                        try execSQL(db, "ROLLBACK;")
                        return false
                    }

                    var updateStmt: OpaquePointer?
                    defer { sqlite3_finalize(updateStmt) }
                    guard sqlite3_prepare_v2(
                        db,
                        "UPDATE rides SET title = ?, bike_id = ? WHERE id = ?;",
                        -1, &updateStmt, nil
                    ) == SQLITE_OK else {
                        throw CocoaError(.fileWriteUnknown)
                    }
                    if let normalizedTitle {
                        bindText(updateStmt, index: 1, value: normalizedTitle)
                    } else {
                        sqlite3_bind_null(updateStmt, 1)
                    }
                    if let bikeId {
                        bindText(updateStmt, index: 2, value: bikeId)
                    } else {
                        sqlite3_bind_null(updateStmt, 2)
                    }
                    bindText(updateStmt, index: 3, value: rideId)
                    guard sqlite3_step(updateStmt) == SQLITE_DONE else {
                        throw CocoaError(.fileWriteUnknown)
                    }

                    if oldBikeId != bikeId {
                        if let oldBikeId {
                            try Self.adjustBikeCumulativeDistanceInCurrentTransaction(
                                db: db,
                                bikeId: oldBikeId,
                                deltaMeters: -distanceMeters
                            )
                        }
                        if let newBikeId = bikeId {
                            try Self.adjustBikeCumulativeDistanceInCurrentTransaction(
                                db: db,
                                bikeId: newBikeId,
                                deltaMeters: distanceMeters
                            )
                        }
                    }

                    try execSQL(db, "COMMIT;")
                    return true
                } catch {
                    try? execSQL(db, "ROLLBACK;")
                    throw error
                }
            }()

            if let mainHandled {
                return mainHandled
            }

            // INVARIANT: Apple 5.1.3 / ADR-003 §2.1 — hk.sqlite metadata updates NEVER touch main.sqlite or bikes.cumulative_distance_meters.
            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                return try Self.withOptionalHealthKitDatabase(at: hkURL, readOnly: false) { hkDb in
                    guard Self.tableExists(db: hkDb, name: "hk_rides") else { return false }
                    try Self.execSQLStatic(hkDb, "BEGIN IMMEDIATE TRANSACTION;")
                    do {
                        var existsStmt: OpaquePointer?
                        defer { sqlite3_finalize(existsStmt) }
                        guard sqlite3_prepare_v2(hkDb, "SELECT 1 FROM hk_rides WHERE id = ? LIMIT 1;", -1, &existsStmt, nil) == SQLITE_OK else {
                            throw CocoaError(.fileReadUnknown)
                        }
                        Self.bindTextStatic(existsStmt, index: 1, value: rideId)
                        guard sqlite3_step(existsStmt) == SQLITE_ROW else {
                            try Self.execSQLStatic(hkDb, "ROLLBACK;")
                            return false
                        }

                        var updStmt: OpaquePointer?
                        defer { sqlite3_finalize(updStmt) }
                        guard sqlite3_prepare_v2(hkDb, "UPDATE hk_rides SET title = ?, bike_id = ? WHERE id = ?;", -1, &updStmt, nil) == SQLITE_OK else {
                            throw CocoaError(.fileWriteUnknown)
                        }
                        if let normalizedTitle {
                            Self.bindTextStatic(updStmt, index: 1, value: normalizedTitle)
                        } else {
                            sqlite3_bind_null(updStmt, 1)
                        }
                        if let bikeId {
                            Self.bindTextStatic(updStmt, index: 2, value: bikeId)
                        } else {
                            sqlite3_bind_null(updStmt, 2)
                        }
                        Self.bindTextStatic(updStmt, index: 3, value: rideId)
                        guard sqlite3_step(updStmt) == SQLITE_DONE else {
                            throw CocoaError(.fileWriteUnknown)
                        }
                        try Self.execSQLStatic(hkDb, "COMMIT;")
                        return true
                    } catch {
                        try? Self.execSQLStatic(hkDb, "ROLLBACK;")
                        throw error
                    }
                }
            }
            return false
        }
    }

    @discardableResult
    public func deleteRideSync(rideId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            var deletedAny = false

            try execSQL(db, "BEGIN IMMEDIATE TRANSACTION;")
            do {
                var readStmt: OpaquePointer?
                defer { sqlite3_finalize(readStmt) }
                guard sqlite3_prepare_v2(
                    db,
                    "SELECT bike_id, distance_meters FROM rides WHERE id = ? LIMIT 1;",
                    -1, &readStmt, nil
                ) == SQLITE_OK else {
                    throw CocoaError(.fileReadUnknown)
                }
                bindText(readStmt, index: 1, value: rideId)
                if sqlite3_step(readStmt) == SQLITE_ROW {
                    let oldBikeId = sqlite3_column_type(readStmt, 0) == SQLITE_NULL ? nil : readText(readStmt, index: 0)
                    let distanceMeters = max(0.0, sqlite3_column_double(readStmt, 1))
                    try deleteMainRideLocked(db: db, rideId: rideId)
                    if let oldBikeId {
                        try Self.adjustBikeCumulativeDistanceInCurrentTransaction(
                            db: db,
                            bikeId: oldBikeId,
                            deltaMeters: -distanceMeters
                        )
                    }
                    deletedAny = true
                }
                try execSQL(db, "COMMIT;")
            } catch {
                try? execSQL(db, "ROLLBACK;")
                throw error
            }

            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                let deletedFromHk = try Self.withOptionalHealthKitDatabase(at: hkURL, readOnly: false) { hkDb -> Bool in
                    try Self.execSQLStatic(hkDb, "BEGIN IMMEDIATE TRANSACTION;")
                    do {
                        if Self.tableExists(db: hkDb, name: "hk_supersedes_main_ride") {
                            for sql in [
                                "DELETE FROM hk_supersedes_main_ride WHERE main_ride_id = ?;",
                                "DELETE FROM hk_supersedes_main_ride WHERE hk_ride_id = ?;",
                            ] {
                                var supStmt: OpaquePointer?
                                defer { sqlite3_finalize(supStmt) }
                                if sqlite3_prepare_v2(hkDb, sql, -1, &supStmt, nil) == SQLITE_OK {
                                    Self.bindTextStatic(supStmt, index: 1, value: rideId)
                                    _ = sqlite3_step(supStmt)
                                }
                            }
                        }
                        var removedHkRide = false
                        if Self.tableExists(db: hkDb, name: "hk_rides") {
                            for sql in [
                                "DELETE FROM hk_hex_witness WHERE ride_id = ?;",
                                "DELETE FROM hk_res7_index WHERE ride_id = ?;",
                            ] {
                                var delStmt: OpaquePointer?
                                defer { sqlite3_finalize(delStmt) }
                                if sqlite3_prepare_v2(hkDb, sql, -1, &delStmt, nil) == SQLITE_OK {
                                    Self.bindTextStatic(delStmt, index: 1, value: rideId)
                                    _ = sqlite3_step(delStmt)
                                }
                            }
                            var delRideStmt: OpaquePointer?
                            defer { sqlite3_finalize(delRideStmt) }
                            if sqlite3_prepare_v2(hkDb, "DELETE FROM hk_rides WHERE id = ?;", -1, &delRideStmt, nil) == SQLITE_OK {
                                Self.bindTextStatic(delRideStmt, index: 1, value: rideId)
                                if sqlite3_step(delRideStmt) == SQLITE_DONE {
                                    removedHkRide = sqlite3_changes(hkDb) > 0
                                }
                            }
                        }
                        try Self.execSQLStatic(hkDb, "COMMIT;")
                        return removedHkRide
                    } catch {
                        try? Self.execSQLStatic(hkDb, "ROLLBACK;")
                        throw error
                    }
                }
                deletedAny = deletedAny || deletedFromHk
            }

            return deletedAny
        }
    }

    private static func withOptionalHealthKitDatabase<T>(
        at url: URL,
        readOnly: Bool,
        _ body: (OpaquePointer) throws -> T
    ) throws -> T {
        var handle: OpaquePointer?
        let flags: Int32 = readOnly
            ? (SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX)
            : (SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX)
        guard sqlite3_open_v2(url.path, &handle, flags, nil) == SQLITE_OK, let handle else {
            if let handle { sqlite3_close(handle) }
            throw CocoaError(.fileReadUnknown)
        }
        defer { sqlite3_close(handle) }
        sqlite3_busy_timeout(handle, 2_000)
        if !readOnly {
            try? execSQLStatic(handle, "PRAGMA foreign_keys = ON;")
        }
        return try body(handle)
    }

    private static func selectRideSummariesLocked(
        db: OpaquePointer,
        ridesTable: String,
        witnessTable: String,
        forceHealthKitPrivacy: Bool
    ) throws -> [PersistedRideSummary] {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            SELECT
                id,
                rider_id,
                bike_id,
                quest_id,
                title,
                started_at_ms,
                ended_at_ms,
                distance_meters,
                source_provider,
                device_manufacturer,
                device_model,
                external_source_id,
                external_source_bundle_id,
                integrity_flag,
                social_visibility_eligible,
                imported_at_ms,
                (SELECT COUNT(*) FROM \(witnessTable) w WHERE w.ride_id = \(ridesTable).id) AS unlocked_hex_count
            FROM \(ridesTable)
            ORDER BY started_at_ms DESC, id DESC;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        var results = [PersistedRideSummary]()
        while sqlite3_step(stmt) == SQLITE_ROW {
            let id = readTextStatic(stmt, index: 0)
            let riderId = readTextStatic(stmt, index: 1)
            let bikeId = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 2)
            let questId = sqlite3_column_type(stmt, 3) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 3)
            let title = sqlite3_column_type(stmt, 4) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 4)
            let startedAtMs = sqlite3_column_int64(stmt, 5)
            let endedAtMs = sqlite3_column_int64(stmt, 6)
            let distanceMeters = sqlite3_column_double(stmt, 7)
            let providerRaw = readTextStatic(stmt, index: 8)
            let provider = forceHealthKitPrivacy
                ? PersistedSourceProvider.appleHealthKit
                : (PersistedSourceProvider(rawValue: providerRaw) ?? .nativeGps)
            let deviceManufacturer = sqlite3_column_type(stmt, 9) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 9)
            let deviceModel = sqlite3_column_type(stmt, 10) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 10)
            let externalSourceId = sqlite3_column_type(stmt, 11) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 11)
            let externalSourceBundleId = sqlite3_column_type(stmt, 12) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 12)
            let integrityRaw = readTextStatic(stmt, index: 13)
            let integrity = NativeIntegrityFlag(rawValue: integrityRaw) ?? .clean
            let socialEligible = forceHealthKitPrivacy ? false : (sqlite3_column_int64(stmt, 14) != 0)
            let importedAtMs = sqlite3_column_type(stmt, 15) == SQLITE_NULL ? nil : sqlite3_column_int64(stmt, 15)
            let unlockedHexCount = Int(sqlite3_column_int64(stmt, 16))

            results.append(PersistedRideSummary(
                id: id,
                riderId: riderId,
                bikeId: bikeId,
                questId: questId,
                title: title,
                startedAtMs: startedAtMs,
                endedAtMs: endedAtMs,
                distanceMeters: distanceMeters,
                unlockedHexCount: unlockedHexCount,
                provenance: PersistedRideProvenance(
                    sourceProvider: provider,
                    deviceManufacturer: deviceManufacturer,
                    deviceModel: deviceModel,
                    externalSourceId: externalSourceId,
                    externalSourceBundleId: externalSourceBundleId,
                    integrityFlag: integrity,
                    socialVisibilityEligible: socialEligible,
                    importedAtMs: importedAtMs
                )
            ))
        }
        return results
    }

    private static func selectRideDetailLocked(
        db: OpaquePointer,
        rideId: String,
        ridesTable: String,
        witnessTable: String,
        forceHealthKitPrivacy: Bool
    ) throws -> PersistedRideDetail? {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            SELECT
                id,
                rider_id,
                bike_id,
                quest_id,
                title,
                started_at_ms,
                ended_at_ms,
                distance_meters,
                track_json,
                source_provider,
                device_manufacturer,
                device_model,
                external_source_id,
                external_source_bundle_id,
                integrity_flag,
                social_visibility_eligible,
                imported_at_ms
            FROM \(ridesTable)
            WHERE id = ?
            LIMIT 1;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        bindTextStatic(stmt, index: 1, value: rideId)
        guard sqlite3_step(stmt) == SQLITE_ROW else { return nil }

        let id = readTextStatic(stmt, index: 0)
        let riderId = readTextStatic(stmt, index: 1)
        let bikeId = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 2)
        let questId = sqlite3_column_type(stmt, 3) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 3)
        let title = sqlite3_column_type(stmt, 4) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 4)
        let startedAtMs = sqlite3_column_int64(stmt, 5)
        let endedAtMs = sqlite3_column_int64(stmt, 6)
        let distanceMeters = sqlite3_column_double(stmt, 7)
        let track: PersistedTrack?
        if sqlite3_column_type(stmt, 8) != SQLITE_NULL {
            let rawJson = readTextStatic(stmt, index: 8)
            track = try? JSONDecoder().decode(PersistedTrack.self, from: Data(rawJson.utf8))
        } else {
            track = nil
        }
        let providerRaw = readTextStatic(stmt, index: 9)
        let provider = forceHealthKitPrivacy
            ? PersistedSourceProvider.appleHealthKit
            : (PersistedSourceProvider(rawValue: providerRaw) ?? .nativeGps)
        let deviceManufacturer = sqlite3_column_type(stmt, 10) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 10)
        let deviceModel = sqlite3_column_type(stmt, 11) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 11)
        let externalSourceId = sqlite3_column_type(stmt, 12) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 12)
        let externalSourceBundleId = sqlite3_column_type(stmt, 13) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 13)
        let integrityRaw = readTextStatic(stmt, index: 14)
        let integrity = NativeIntegrityFlag(rawValue: integrityRaw) ?? .clean
        let socialEligible = forceHealthKitPrivacy ? false : (sqlite3_column_int64(stmt, 15) != 0)
        let importedAtMs = sqlite3_column_type(stmt, 16) == SQLITE_NULL ? nil : sqlite3_column_int64(stmt, 16)

        var hexStmt: OpaquePointer?
        defer { sqlite3_finalize(hexStmt) }
        guard sqlite3_prepare_v2(
            db,
            "SELECT h3_res10 FROM \(witnessTable) WHERE ride_id = ? ORDER BY h3_res10 ASC;",
            -1, &hexStmt, nil
        ) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        bindTextStatic(hexStmt, index: 1, value: rideId)
        var hexIds = [UInt64]()
        while sqlite3_step(hexStmt) == SQLITE_ROW {
            hexIds.append(UInt64(bitPattern: sqlite3_column_int64(hexStmt, 0)))
        }

        return PersistedRideDetail(
            id: id,
            riderId: riderId,
            bikeId: bikeId,
            questId: questId,
            title: title,
            startedAtMs: startedAtMs,
            endedAtMs: endedAtMs,
            distanceMeters: distanceMeters,
            unlockedHexIds: hexIds,
            track: track,
            provenance: PersistedRideProvenance(
                sourceProvider: provider,
                deviceManufacturer: deviceManufacturer,
                deviceModel: deviceModel,
                externalSourceId: externalSourceId,
                externalSourceBundleId: externalSourceBundleId,
                integrityFlag: integrity,
                socialVisibilityEligible: socialEligible,
                importedAtMs: importedAtMs
            )
        )
    }

    private static func adjustBikeCumulativeDistanceInCurrentTransaction(
        db: OpaquePointer,
        bikeId: String,
        deltaMeters: Double
    ) throws {
        guard deltaMeters.isFinite, tableExists(db: db, name: "bikes") else { return }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(
            db,
            "UPDATE bikes SET cumulative_distance_meters = MAX(0.0, cumulative_distance_meters + ?) WHERE id = ?;",
            -1, &stmt, nil
        ) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        sqlite3_bind_double(stmt, 1, deltaMeters)
        bindTextStatic(stmt, index: 2, value: bikeId)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw CocoaError(.fileWriteUnknown)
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
        let bikeCount = tableExists(db: db, name: "bikes")
            ? (try queryCount(db: db, sql: "SELECT COUNT(*) FROM bikes;"))
            : 0
        let databaseSizeBytes = sqliteFileSizeBytes(at: databaseURL)
        return AtlasDatabaseSummary(
            rideCount: rideCount,
            unlockedHexCount: unlockedHexCount,
            activePrivacyZoneCount: activePrivacyZoneCount,
            bikeCount: bikeCount,
            databaseSizeBytes: databaseSizeBytes
        )
    }

    private static func tableExists(db: OpaquePointer, name: String) -> Bool {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(
            db,
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1;",
            -1, &stmt, nil
        ) == SQLITE_OK else {
            return false
        }
        let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        sqlite3_bind_text(stmt, 1, name, -1, transient)
        return sqlite3_step(stmt) == SQLITE_ROW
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
                id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                start_h3_res8, h3_library_version, hex_set_format_version, track_json,
                source_provider, integrity_flag, social_visibility_eligible
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 4, 1, ?, ?, ?, 1);
            """
        guard sqlite3_prepare_v2(db, sql, -1, &upsert, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindText(upsert, index: 1, value: record.rideId)
        bindText(upsert, index: 2, value: record.riderId)
        if let bikeId = record.bikeId, !bikeId.isEmpty { bindText(upsert, index: 3, value: bikeId) } else { sqlite3_bind_null(upsert, 3) }
        if let questId = record.questId, !questId.isEmpty { bindText(upsert, index: 4, value: questId) } else { sqlite3_bind_null(upsert, 4) }
        if let title = record.title { bindText(upsert, index: 5, value: title) } else { sqlite3_bind_null(upsert, 5) }
        sqlite3_bind_int64(upsert, 6, record.startedAtMs)
        sqlite3_bind_int64(upsert, 7, record.endedAtMs)
        sqlite3_bind_double(upsert, 8, record.distanceMeters)
        sqlite3_bind_int64(upsert, 9, Int64(bitPattern: record.startH3Res8))
        bindText(upsert, index: 10, value: trackJSON)
        bindText(upsert, index: 11, value: record.sourceProvider)
        bindText(upsert, index: 12, value: record.integrityFlag.rawValue)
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
            var idSet = Set<UInt64>()
            while sqlite3_step(stmt) == SQLITE_ROW {
                idSet.insert(UInt64(bitPattern: sqlite3_column_int64(stmt, 0)))
            }
            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                try? Self.withOptionalHealthKitDatabase(at: hkURL, readOnly: true) { hkDb in
                    guard Self.tableExists(db: hkDb, name: "hk_hex_witness") else { return }
                    var hkStmt: OpaquePointer?
                    defer { sqlite3_finalize(hkStmt) }
                    if sqlite3_prepare_v2(hkDb, "SELECT DISTINCT h3_res10 FROM hk_hex_witness;", -1, &hkStmt, nil) == SQLITE_OK {
                        while sqlite3_step(hkStmt) == SQLITE_ROW {
                            idSet.insert(UInt64(bitPattern: sqlite3_column_int64(hkStmt, 0)))
                        }
                    }
                }
            }
            return idSet.sorted()
        }
    }

    // INVARIANT: Apple 5.1.3 — shareable hexes read strictly from main.sqlite rides excluding APPLE_HEALTHKIT.
    public func shareableUnlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.readShareableUnlockedCellIDs(from: db)
        }
    }

    internal static func readShareableUnlockedCellIDs(
        at databaseURL: URL,
        requireCompleteRead: Bool = false
    ) throws -> [UInt64] {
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
        return try readShareableUnlockedCellIDs(from: handle, requireCompleteRead: requireCompleteRead)
    }

    internal static func readShareableUnlockedCellIDs(
        from db: OpaquePointer,
        requireCompleteRead: Bool = false
    ) throws -> [UInt64] {
        if !requireCompleteRead {
            guard tableExists(db: db, name: "ride_hex_witness"), tableExists(db: db, name: "rides") else { return [] }
        }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            SELECT DISTINCT w.h3_res10
            FROM ride_hex_witness w
            INNER JOIN rides r ON r.id = w.ride_id
            WHERE r.source_provider != 'APPLE_HEALTHKIT'
              AND r.social_visibility_eligible != 0
            ORDER BY w.h3_res10 ASC;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        var ids = [UInt64]()
        var status = sqlite3_step(stmt)
        while status == SQLITE_ROW {
            ids.append(UInt64(bitPattern: sqlite3_column_int64(stmt, 0)))
            status = sqlite3_step(stmt)
        }
        if requireCompleteRead && status != SQLITE_DONE {
            throw CocoaError(.fileReadUnknown)
        }
        return ids
    }

    // INVARIANT: Apple 5.1.3 — share-safe unlock timeline reads strictly from main.sqlite (non-HealthKit witnesses), never hk.sqlite.
    public func shareSafeHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        try lock.withLock {
            guard let db else { return [] }
            return try Self.readShareSafeHexUnlockTimeline(from: db)
        }
    }

    public func personalHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        try lock.withLock {
            guard let db else { return [] }
            var byHex: [UInt64: PersistedTimedHexUnlock] = [:]
            for item in try Self.readShareSafeHexUnlockTimeline(from: db) {
                byHex[item.hexId] = item
            }
            if let hkURL = hkDatabaseURL, FileManager.default.fileExists(atPath: hkURL.path) {
                for hkItem in (try? Self.readHealthKitHexUnlockTimeline(at: hkURL)) ?? [] {
                    if let existing = byHex[hkItem.hexId] {
                        if hkItem.unlockedAtMs < existing.unlockedAtMs {
                            byHex[hkItem.hexId] = PersistedTimedHexUnlock(
                                hexId: hkItem.hexId,
                                unlockedAtMs: hkItem.unlockedAtMs,
                                isSocialAndBackupEligible: existing.isSocialAndBackupEligible
                            )
                        }
                    } else {
                        byHex[hkItem.hexId] = hkItem
                    }
                }
            }
            return byHex.values.sorted()
        }
    }

    internal static func readShareSafeHexUnlockTimeline(at databaseURL: URL) throws -> [PersistedTimedHexUnlock] {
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
        return try readShareSafeHexUnlockTimeline(from: handle)
    }

    internal static func readShareSafeHexUnlockTimeline(from db: OpaquePointer) throws -> [PersistedTimedHexUnlock] {
        guard tableExists(db: db, name: "ride_hex_witness"),
              tableExists(db: db, name: "rides") else {
            return []
        }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            SELECT w.h3_res10, MIN(w.unlocked_at_ms) AS first_unlocked_at_ms
            FROM ride_hex_witness w
            INNER JOIN rides r ON r.id = w.ride_id
            WHERE r.source_provider != 'APPLE_HEALTHKIT'
              AND r.social_visibility_eligible != 0
            GROUP BY w.h3_res10
            ORDER BY first_unlocked_at_ms ASC, w.h3_res10 ASC;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        var items = [PersistedTimedHexUnlock]()
        while sqlite3_step(stmt) == SQLITE_ROW {
            let cell = UInt64(bitPattern: sqlite3_column_int64(stmt, 0))
            let ts = sqlite3_column_int64(stmt, 1)
            items.append(PersistedTimedHexUnlock(hexId: cell, unlockedAtMs: ts, isSocialAndBackupEligible: true))
        }
        return items.sorted()
    }

    internal static func readHealthKitHexUnlockTimeline(at databaseURL: URL) throws -> [PersistedTimedHexUnlock] {
        var handle: OpaquePointer?
        guard sqlite3_open_v2(
            databaseURL.path,
            &handle,
            SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX,
            nil
        ) == SQLITE_OK, let handle else {
            if let handle { sqlite3_close_v2(handle) }
            return []
        }
        defer { sqlite3_close_v2(handle) }
        sqlite3_busy_timeout(handle, 1_000)
        // INVARIANT: Canonical HealthKitDatabase.sq table is `hk_hex_witness`; keep `hk_ride_hex_witness` strictly as legacy fallback.
        let witnessTable: String?
        if tableExists(db: handle, name: "hk_hex_witness") {
            witnessTable = "hk_hex_witness"
        } else if tableExists(db: handle, name: "hk_ride_hex_witness") {
            witnessTable = "hk_ride_hex_witness"
        } else {
            witnessTable = nil
        }
        if let witnessTable {
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = """
                SELECT h3_res10, MIN(unlocked_at_ms) AS first_unlocked_at_ms
                FROM \(witnessTable)
                GROUP BY h3_res10
                ORDER BY first_unlocked_at_ms ASC, h3_res10 ASC;
                """
            if sqlite3_prepare_v2(handle, sql, -1, &stmt, nil) == SQLITE_OK {
                var items = [PersistedTimedHexUnlock]()
                while sqlite3_step(stmt) == SQLITE_ROW {
                    let cell = UInt64(bitPattern: sqlite3_column_int64(stmt, 0))
                    let ts = sqlite3_column_int64(stmt, 1)
                    items.append(PersistedTimedHexUnlock(hexId: cell, unlockedAtMs: ts, isSocialAndBackupEligible: false))
                }
                return items.sorted()
            }
        }
        return []
    }

    public func completedQuestsCountSync() throws -> Int {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.readCompletedQuestsCount(from: db)
        }
    }

    internal static func readCompletedQuestsCount(at databaseURL: URL) throws -> Int {
        guard FileManager.default.fileExists(atPath: databaseURL.path) else {
            return 0
        }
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
        return try readCompletedQuestsCount(from: handle)
    }

    // INVARIANT: Apple 5.1.3 — count strictly completed non-HealthKit rides with a non-empty quest_id.
    internal static func readCompletedQuestsCount(from db: OpaquePointer) throws -> Int {
        guard tableExists(db: db, name: "rides") else {
            return 0
        }
        let sql = """
            SELECT COUNT(*)
            FROM rides
            WHERE source_provider != 'APPLE_HEALTHKIT'
              AND social_visibility_eligible != 0
              AND quest_id IS NOT NULL
              AND TRIM(quest_id) != '';
            """
        return try queryCount(db: db, sql: sql)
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

    public func listBikesSync() throws -> [PersistedBike] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listBikes(from: db)
        }
    }

    public func saveBikeSync(_ bike: PersistedBike) throws {
        try saveBikeSync(bike, initialChainKm: nil, initialPadsKm: nil)
    }

    public func saveBikeSync(_ bike: PersistedBike, initialChainKm: Double?, initialPadsKm: Double?) throws {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.saveBike(
                bike,
                into: db,
                initialChainKm: initialChainKm,
                initialPadsKm: initialPadsKm
            )
        }
    }

    @discardableResult
    public func deleteBikeSync(bikeId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.deleteBike(bikeId: bikeId, from: db)
        }
    }

    public func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listBikesWithMileage(from: db)
        }
    }

    public func listMaintenanceSchedulesSync(bikeId: String? = nil) throws -> [PersistedMaintenanceSchedule] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listMaintenanceSchedules(from: db, bikeId: bikeId)
        }
    }

    public func saveMaintenanceScheduleSync(_ schedule: PersistedMaintenanceSchedule) throws {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.saveMaintenanceSchedule(schedule, into: db)
        }
    }

    @discardableResult
    public func deleteMaintenanceScheduleSync(scheduleId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.deleteMaintenanceSchedule(scheduleId: scheduleId, from: db)
        }
    }

    public func upsertMaintenanceScheduleMetaSync(_ meta: PersistedMaintenanceScheduleMeta) throws {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.upsertMaintenanceScheduleMeta(meta, into: db)
        }
    }

    public func listMaintenanceScheduleMetaSync(bikeId: String? = nil) throws -> [PersistedMaintenanceScheduleMeta] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listMaintenanceScheduleMeta(from: db, bikeId: bikeId)
        }
    }

    public func stampMaintenanceAlertCycleTokensSync(_ tokensByScheduleId: [String: String]) throws {
        guard !tokensByScheduleId.isEmpty else { return }
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.stampMaintenanceAlertCycleTokens(tokensByScheduleId, in: db)
        }
    }

    @discardableResult
    public func recordMaintenanceServiceAndHistorySync(
        entry: PersistedMaintenanceHistoryEntry,
        newAlertCycleToken: String?
    ) throws -> PersistedMaintenanceHistoryEntry {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.recordMaintenanceServiceAndHistory(entry: entry, newAlertCycleToken: newAlertCycleToken, in: db)
        }
    }

    @discardableResult
    public func undoMaintenanceServiceSync(_ undoState: MaintenanceServiceUndoState) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.undoMaintenanceService(undoState, in: db)
        }
    }

    public func listMaintenanceHistorySync(bikeId: String? = nil) throws -> [PersistedMaintenanceHistoryEntry] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listMaintenanceHistory(from: db, bikeId: bikeId)
        }
    }

    @discardableResult
    public func updateMaintenanceHistoryNoteSync(entryId: String, notes: String?) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.updateMaintenanceHistoryNote(entryId: entryId, notes: notes, in: db)
        }
    }

    @discardableResult
    public func deleteMaintenanceHistoryEntrySync(entryId: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.deleteMaintenanceHistoryEntry(entryId: entryId, from: db)
        }
    }

    public func exportBackupEntriesSync(exportedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)) throws -> [String: String] {
        try AtlasBackupPreconditionValidator.assertNotHealthKitPath(databaseURL)
        return try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            try Self.ensureSavedRoutesSchema(db: db)
            try Self.ensureSmartGarageV4Schema(db: db)
            let bikesWithMileage = try Self.listBikesWithMileage(from: db)
            let exportedBikeIds = Set(bikesWithMileage.map(\.id))
            let maintenanceSchedules = try Self.listMaintenanceSchedules(from: db, bikeId: nil)
                .filter { exportedBikeIds.contains($0.bikeId) }
            let exportedScheduleIds = Set(maintenanceSchedules.map(\.id))
            let scheduleMeta = try Self.listMaintenanceScheduleMeta(from: db, bikeId: nil)
                .filter { exportedScheduleIds.contains($0.scheduleId) }
            if scheduleMeta.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.presetKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
            let historyEntries = try Self.listMaintenanceHistory(from: db, bikeId: nil)
                .filter { exportedBikeIds.contains($0.bikeId) }
            if historyEntries.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.presetKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
            let savedRoutes = try Self.listSavedRoutes(from: db, regionPackId: nil)
            if savedRoutes.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.sourceKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
            let zones = try activePrivacyZonesLocked(db: db)

            var rideRows: [[String: Any]] = []
            var rideStmt: OpaquePointer?
            defer { sqlite3_finalize(rideStmt) }
            let rideSql = """
                SELECT id, rider_id, bike_id, quest_id, title, started_at_ms, ended_at_ms, distance_meters,
                       start_h3_res8, source_provider, integrity_flag
                FROM rides
                ORDER BY started_at_ms ASC, id ASC;
                """
            guard sqlite3_prepare_v2(db, rideSql, -1, &rideStmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileReadUnknown)
            }
            while sqlite3_step(rideStmt) == SQLITE_ROW {
                let provider = readText(rideStmt, index: 9)
                guard provider != "APPLE_HEALTHKIT" else {
                    throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
                }
                var obj: [String: Any] = [
                    "id": readText(rideStmt, index: 0),
                    "riderId": readText(rideStmt, index: 1),
                    "startedAtMs": sqlite3_column_int64(rideStmt, 5),
                    "endedAtMs": sqlite3_column_int64(rideStmt, 6),
                    "distanceMeters": sqlite3_column_double(rideStmt, 7),
                    "startH3Res8": sqlite3_column_int64(rideStmt, 8),
                    "sourceProvider": provider,
                    "integrityFlag": readText(rideStmt, index: 10),
                ]
                if sqlite3_column_type(rideStmt, 2) != SQLITE_NULL {
                    obj["bikeId"] = readText(rideStmt, index: 2)
                }
                if sqlite3_column_type(rideStmt, 3) != SQLITE_NULL {
                    obj["questId"] = readText(rideStmt, index: 3)
                }
                if sqlite3_column_type(rideStmt, 4) != SQLITE_NULL {
                    obj["title"] = readText(rideStmt, index: 4)
                }
                rideRows.append(obj)
            }

            let bikeRows: [[String: Any]] = bikesWithMileage.map { item in
                [
                    "id": item.bike.id,
                    "name": item.bike.name,
                    "brand": item.bike.valhallaProfile.rawValue,
                    "valhallaProfile": item.bike.valhallaProfile.rawValue,
                    "chainKmOffset": item.bike.chainKmOffset,
                    "chainKmLimit": item.bike.chainKmLimit,
                    "padsKmOffset": item.bike.padsKmOffset,
                    "padsKmLimit": item.bike.padsKmLimit,
                    "isPrimary": item.bike.isDefault,
                    "cumulativeDistanceMeters": item.totalDistanceMeters,
                    "createdAtMs": item.bike.createdAtMs,
                ]
            }

            let manifest: [String: Any] = [
                "formatVersion": 4,
                "exportedAtMs": max(0, exportedAtMs),
                "includesHealthKitData": false,
                "rideCount": rideRows.count,
                "rideChunkCount": 1,
                "bikeCount": bikeRows.count,
                "privacyZoneCount": zones.count,
                "regionPackCount": 0,
                "maintenanceScheduleCount": maintenanceSchedules.count,
                "savedRouteCount": savedRoutes.count,
                "maintenanceScheduleMetaCount": scheduleMeta.count,
                "maintenanceHistoryCount": historyEntries.count,
            ]

            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            let manifestJson = String(decoding: try JSONSerialization.data(withJSONObject: manifest, options: [.sortedKeys]), as: UTF8.self)
            let ridesJson = String(decoding: try JSONSerialization.data(withJSONObject: rideRows, options: [.sortedKeys]), as: UTF8.self)
            let bikesJson = String(decoding: try JSONSerialization.data(withJSONObject: bikeRows, options: [.sortedKeys]), as: UTF8.self)
            let schedulesJson = String(decoding: try encoder.encode(maintenanceSchedules), as: UTF8.self)
            let scheduleMetaJson = String(decoding: try encoder.encode(scheduleMeta), as: UTF8.self)
            let historyJson = String(decoding: try encoder.encode(historyEntries), as: UTF8.self)
            let savedRoutesJson = String(decoding: try encoder.encode(savedRoutes), as: UTF8.self)
            let zonesJson = String(decoding: try encoder.encode(zones), as: UTF8.self)

            return [
                "manifest.json": manifestJson,
                "rides.json": ridesJson,
                "bikes.json": bikesJson,
                "maintenance_schedules.json": schedulesJson,
                "maintenance_schedule_meta.json": scheduleMetaJson,
                "maintenance_history.json": historyJson,
                "saved_routes.json": savedRoutesJson,
                "privacy_zones.json": zonesJson,
            ]
        }
    }

    // INVARIANT: N-1/N-2/N-3 backup restore — supports formatVersion 1..4 (v1 baseline, v2 schedules, v3 saved_routes, v4 Smart Garage meta + history) with zero HealthKit PHI.
    @discardableResult
    public func restoreBackupEntriesSync(_ entries: [String: String]) throws -> Int {
        guard let manifestStr = entries["manifest.json"],
              let manifestObj = try JSONSerialization.jsonObject(with: Data(manifestStr.utf8)) as? [String: Any],
              let formatVersion = manifestObj["formatVersion"] as? Int,
              (1...4).contains(formatVersion) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        if (manifestObj["includesHealthKitData"] as? Bool) == true {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }

        let bikesArray: [[String: Any]]
        if let bikesRaw = entries["bikes.json"] {
            guard let parsed = try JSONSerialization.jsonObject(with: Data(bikesRaw.utf8)) as? [[String: Any]] else {
                throw CocoaError(.fileReadCorruptFile)
            }
            bikesArray = parsed
        } else {
            bikesArray = []
        }
        if let expectedBikes = manifestObj["bikeCount"] as? Int, expectedBikes != bikesArray.count {
            throw CocoaError(.fileReadCorruptFile)
        }

        let zones: [PersistedPrivacyZone]
        if let zonesRaw = entries["privacy_zones.json"] {
            zones = try JSONDecoder().decode([PersistedPrivacyZone].self, from: Data(zonesRaw.utf8))
        } else {
            zones = []
        }
        if let expectedZones = manifestObj["privacyZoneCount"] as? Int, expectedZones != zones.count {
            throw CocoaError(.fileReadCorruptFile)
        }

        let schedules: [PersistedMaintenanceSchedule]
        if formatVersion >= 2 {
            let expectedCount = manifestObj["maintenanceScheduleCount"] as? Int
            if let raw = entries["maintenance_schedules.json"] {
                schedules = try JSONDecoder().decode([PersistedMaintenanceSchedule].self, from: Data(raw.utf8))
            } else if (expectedCount ?? 0) > 0 {
                throw CocoaError(.fileReadCorruptFile)
            } else {
                schedules = []
            }
            if let expectedCount, schedules.count != expectedCount {
                throw CocoaError(.fileReadCorruptFile)
            }
        } else if let raw = entries["maintenance_schedules.json"] {
            schedules = try JSONDecoder().decode([PersistedMaintenanceSchedule].self, from: Data(raw.utf8))
        } else {
            schedules = []
        }

        let savedRoutes: [SavedRouteRecord]
        if formatVersion >= 3 {
            let expected = manifestObj["savedRouteCount"] as? Int
            if let rawRoutes = entries["saved_routes.json"] {
                savedRoutes = try JSONDecoder().decode([SavedRouteRecord].self, from: Data(rawRoutes.utf8))
            } else if (expected ?? 0) > 0 {
                throw CocoaError(.fileReadCorruptFile)
            } else {
                savedRoutes = []
            }
            if let expected, expected != savedRoutes.count {
                throw CocoaError(.fileReadCorruptFile)
            }
            if savedRoutes.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.sourceKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
        } else {
            savedRoutes = []
        }

        let scheduleMeta: [PersistedMaintenanceScheduleMeta]
        let historyEntries: [PersistedMaintenanceHistoryEntry]
        if formatVersion >= 4 {
            let expectedMeta = manifestObj["maintenanceScheduleMetaCount"] as? Int
            if let rawMeta = entries["maintenance_schedule_meta.json"] {
                scheduleMeta = try JSONDecoder().decode([PersistedMaintenanceScheduleMeta].self, from: Data(rawMeta.utf8))
            } else if (expectedMeta ?? 0) > 0 {
                throw CocoaError(.fileReadCorruptFile)
            } else {
                scheduleMeta = []
            }
            if let expectedMeta, expectedMeta != scheduleMeta.count {
                throw CocoaError(.fileReadCorruptFile)
            }
            if scheduleMeta.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.presetKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }

            let expectedHistory = manifestObj["maintenanceHistoryCount"] as? Int
            if let rawHistory = entries["maintenance_history.json"] {
                historyEntries = try JSONDecoder().decode([PersistedMaintenanceHistoryEntry].self, from: Data(rawHistory.utf8))
            } else if (expectedHistory ?? 0) > 0 {
                throw CocoaError(.fileReadCorruptFile)
            } else {
                historyEntries = []
            }
            if let expectedHistory, expectedHistory != historyEntries.count {
                throw CocoaError(.fileReadCorruptFile)
            }
            if historyEntries.contains(where: { SavedRouteRecord.isForbiddenHealthKitSource($0.presetKind) }) {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
        } else {
            scheduleMeta = []
            historyEntries = []
        }

        let ridesArray: [[String: Any]]
        if let ridesRaw = entries["rides.json"] {
            guard let parsed = try JSONSerialization.jsonObject(with: Data(ridesRaw.utf8)) as? [[String: Any]] else {
                throw CocoaError(.fileReadCorruptFile)
            }
            ridesArray = parsed
        } else {
            ridesArray = []
        }
        if let expectedRides = manifestObj["rideCount"] as? Int, expectedRides != ridesArray.count {
            throw CocoaError(.fileReadCorruptFile)
        }

        // Pre-validate every ride's Apple 5.1.3 provenance and encode payloads BEFORE mutating any table.
        var preparedRides: [(record: AtlasMainRideRecord, trackJson: String)] = []
        preparedRides.reserveCapacity(ridesArray.count)
        for obj in ridesArray {
            let provider = (obj["sourceProvider"] as? String) ?? "NATIVE_GPS"
            guard provider != "APPLE_HEALTHKIT" else {
                throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
            }
            guard let id = obj["id"] as? String,
                  let riderId = obj["riderId"] as? String else { continue }
            let record = AtlasMainRideRecord(
                rideId: id,
                riderId: riderId,
                bikeId: obj["bikeId"] as? String,
                questId: obj["questId"] as? String,
                title: obj["title"] as? String,
                startedAtMs: (obj["startedAtMs"] as? NSNumber)?.int64Value ?? 0,
                endedAtMs: (obj["endedAtMs"] as? NSNumber)?.int64Value ?? 0,
                distanceMeters: (obj["distanceMeters"] as? Double) ?? 0.0,
                startH3Res8: UInt64(bitPattern: (obj["startH3Res8"] as? NSNumber)?.int64Value ?? 0),
                unlockedHexIds: [],
                res7FilterHexIds: [],
                sourceProvider: provider,
                integrityFlag: NativeIntegrityFlag(rawValue: (obj["integrityFlag"] as? String) ?? "CLEAN") ?? .clean,
                fixes: []
            )
            let trackJson = try record.encodeTrackJSON()
            preparedRides.append((record: record, trackJson: trackJson))
        }

        return try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.ensureBikesSchema(db: db)
            try Self.ensureMaintenanceSchedulesSchema(db: db)
            try Self.ensureSavedRoutesSchema(db: db)
            try Self.ensureSmartGarageV4Schema(db: db)

            try Self.execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
            do {
                var restoredBikeIds = Set<String>()
                for obj in bikesArray {
                    guard let id = obj["id"] as? String,
                          let name = obj["name"] as? String else { continue }
                    let profileRaw = (obj["valhallaProfile"] as? String) ?? (obj["brand"] as? String) ?? "CITY"
                    let profile = BikeValhallaProfile(rawValue: profileRaw) ?? .city
                    let bike = PersistedBike(
                        id: id,
                        name: name,
                        valhallaProfile: profile,
                        chainKmOffset: (obj["chainKmOffset"] as? Double) ?? 0.0,
                        chainKmLimit: (obj["chainKmLimit"] as? Double) ?? 300.0,
                        padsKmOffset: (obj["padsKmOffset"] as? Double) ?? 0.0,
                        padsKmLimit: (obj["padsKmLimit"] as? Double) ?? 1500.0,
                        isDefault: (obj["isPrimary"] as? Bool) ?? false,
                        createdAtMs: (obj["createdAtMs"] as? NSNumber)?.int64Value ?? 0
                    )
                    try Self.saveBike(bike, into: db, syncMaintenanceSchedules: formatVersion < 2 || schedules.isEmpty)
                    restoredBikeIds.insert(id)
                }

                let allBikeIds = Set((try Self.listBikesRaw(from: db)).map(\.id)).union(restoredBikeIds)
                var validScheduleIds = Set<String>()
                for schedule in schedules where allBikeIds.contains(schedule.bikeId) {
                    try Self.saveMaintenanceSchedule(schedule, into: db)
                    validScheduleIds.insert(schedule.id)
                }
                for meta in scheduleMeta where validScheduleIds.contains(meta.scheduleId) {
                    try Self.upsertMaintenanceScheduleMeta(meta, into: db)
                }
                for entry in historyEntries where allBikeIds.contains(entry.bikeId) {
                    let sanitizedEntry = PersistedMaintenanceHistoryEntry(
                        id: entry.id,
                        bikeId: entry.bikeId,
                        scheduleId: entry.scheduleId.flatMap { validScheduleIds.contains($0) ? $0 : nil },
                        componentName: entry.componentName,
                        presetKind: entry.presetKind,
                        actionLabel: entry.actionLabel,
                        servicedAtMs: entry.servicedAtMs,
                        odometerMeters: entry.odometerMeters,
                        notes: entry.notes
                    )
                    try Self.insertMaintenanceHistoryEntry(sanitizedEntry, into: db)
                }
                for route in savedRoutes {
                    try Self.saveSavedRoute(route, originSource: route.sourceKind, into: db)
                }
                try Self.reconcileRestoredBikeGarageColumns(in: db)

                for zone in zones {
                    try savePrivacyZoneLocked(zone, db: db)
                }

                var restoredRideCount = 0
                for item in preparedRides {
                    try writeMainRideLocked(db: db, record: item.record, trackJSON: item.trackJson)
                    restoredRideCount += 1
                }

                _ = try Self.recalculateAndPersistBikeMileage(in: db)
                try Self.execSQLStatic(db, "COMMIT;")
                return restoredRideCount
            } catch {
                try? Self.execSQLStatic(db, "ROLLBACK;")
                throw error
            }
        }
    }

    private func savePrivacyZoneLocked(_ zone: PersistedPrivacyZone, db: OpaquePointer) throws {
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

    private func activePrivacyZonesLocked(db: OpaquePointer) throws -> [PersistedPrivacyZone] {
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

    // INVARIANT: Keep positional compatibility with KMP MainDatabase.sq (id, name, brand, model, is_primary, cumulative_distance_meters, created_at_ms)
    // while safely migrating existing main.sqlite databases with garage columns via ALTER TABLE.
    internal static func ensureBikesSchema(db: OpaquePointer) throws {
        try execSQLStatic(db, """
            CREATE TABLE IF NOT EXISTS bikes (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                brand TEXT,
                model TEXT,
                is_primary INTEGER NOT NULL DEFAULT 0,
                cumulative_distance_meters REAL NOT NULL DEFAULT 0.0,
                created_at_ms INTEGER NOT NULL,
                valhalla_profile TEXT NOT NULL DEFAULT '',
                chain_km_offset REAL NOT NULL DEFAULT 0.0,
                chain_km_limit REAL NOT NULL DEFAULT 300.0,
                pads_km_offset REAL NOT NULL DEFAULT 0.0,
                pads_km_limit REAL NOT NULL DEFAULT 1500.0,
                is_default INTEGER NOT NULL DEFAULT 0
            );
            """)

        var existingColumns = Set<String>()
        var infoStmt: OpaquePointer?
        defer { sqlite3_finalize(infoStmt) }
        guard sqlite3_prepare_v2(db, "PRAGMA table_info(bikes);", -1, &infoStmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        while sqlite3_step(infoStmt) == SQLITE_ROW {
            if let ptr = sqlite3_column_text(infoStmt, 1) {
                existingColumns.insert(String(cString: ptr).lowercased())
            }
        }

        let requiredColumns: [(String, String)] = [
            ("brand", "TEXT"),
            ("model", "TEXT"),
            ("is_primary", "INTEGER NOT NULL DEFAULT 0"),
            ("cumulative_distance_meters", "REAL NOT NULL DEFAULT 0.0"),
            ("valhalla_profile", "TEXT NOT NULL DEFAULT ''"),
            ("chain_km_offset", "REAL NOT NULL DEFAULT 0.0"),
            ("chain_km_limit", "REAL NOT NULL DEFAULT 300.0"),
            ("pads_km_offset", "REAL NOT NULL DEFAULT 0.0"),
            ("pads_km_limit", "REAL NOT NULL DEFAULT 1500.0"),
            ("is_default", "INTEGER NOT NULL DEFAULT 0"),
        ]
        for (column, spec) in requiredColumns where !existingColumns.contains(column) {
            try execSQLStatic(db, "ALTER TABLE bikes ADD COLUMN \(column) \(spec);")
        }
        try ensureMaintenanceSchedulesSchema(db: db)
    }

    // INVARIANT: 1:1 mirror of packages/storage/src/commonMain/sqldelight/main/.../1.sqm & 3.sqm (100% idempotent CREATE TABLE IF NOT EXISTS for dual-driver safety with TraVerseStorage.IosAtlasStorage).
    internal static func ensureMaintenanceSchedulesSchema(db: OpaquePointer) throws {
        try execSQLStatic(db, """
            PRAGMA foreign_keys = ON;
            CREATE TABLE IF NOT EXISTS maintenance_schedules (
                id TEXT NOT NULL PRIMARY KEY,
                bike_id TEXT NOT NULL,
                component_name TEXT NOT NULL,
                interval_meters REAL,
                interval_days INTEGER,
                last_serviced_at_ms INTEGER,
                last_serviced_odometer_meters REAL NOT NULL DEFAULT 0.0,
                FOREIGN KEY (bike_id) REFERENCES bikes(id) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_maintenance_schedules_bike_id
            ON maintenance_schedules(bike_id);
            """)
        try ensureSmartGarageV4Schema(db: db)
    }

    // INVARIANT: 1:1 idempotent mirror of packages/storage/src/commonMain/sqldelight/main/.../3.sqm (ZERO ALTER TABLE so SQLDelight & raw SQLite3 open main.sqlite in any order with 0 crash risk).
    internal static func ensureSmartGarageV4Schema(db: OpaquePointer) throws {
        try execSQLStatic(db, """
            PRAGMA foreign_keys = ON;
            CREATE TABLE IF NOT EXISTS maintenance_schedule_meta (
                schedule_id TEXT NOT NULL PRIMARY KEY,
                preset_kind TEXT NOT NULL DEFAULT 'CUSTOM',
                notes TEXT,
                last_alerted_cycle_token TEXT,
                created_at_ms INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY (schedule_id) REFERENCES maintenance_schedules(id) ON DELETE CASCADE
            );
            CREATE TABLE IF NOT EXISTS maintenance_history (
                id TEXT NOT NULL PRIMARY KEY,
                bike_id TEXT NOT NULL,
                schedule_id TEXT,
                component_name TEXT NOT NULL,
                preset_kind TEXT NOT NULL DEFAULT 'CUSTOM',
                action_label TEXT NOT NULL,
                serviced_at_ms INTEGER NOT NULL,
                odometer_meters REAL NOT NULL,
                notes TEXT,
                FOREIGN KEY (bike_id) REFERENCES bikes(id) ON DELETE CASCADE,
                FOREIGN KEY (schedule_id) REFERENCES maintenance_schedules(id) ON DELETE SET NULL
            );
            CREATE INDEX IF NOT EXISTS idx_maintenance_history_bike_serviced
            ON maintenance_history(bike_id, serviced_at_ms DESC, id DESC);
            CREATE INDEX IF NOT EXISTS idx_maintenance_history_schedule
            ON maintenance_history(schedule_id, serviced_at_ms DESC);
            """)
    }

    internal static func upsertMaintenanceScheduleMeta(_ meta: PersistedMaintenanceScheduleMeta, into db: OpaquePointer) throws {
        guard !SavedRouteRecord.isForbiddenHealthKitSource(meta.presetKind) else {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            INSERT INTO maintenance_schedule_meta(schedule_id, preset_kind, notes, last_alerted_cycle_token, created_at_ms)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(schedule_id) DO UPDATE SET
                preset_kind = excluded.preset_kind,
                notes = excluded.notes,
                last_alerted_cycle_token = excluded.last_alerted_cycle_token,
                created_at_ms = CASE WHEN maintenance_schedule_meta.created_at_ms > 0 THEN maintenance_schedule_meta.created_at_ms ELSE excluded.created_at_ms END;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
        bindTextStatic(stmt, index: 1, value: meta.scheduleId)
        bindTextStatic(stmt, index: 2, value: meta.presetKind)
        if let notes = meta.notes { bindTextStatic(stmt, index: 3, value: notes) } else { sqlite3_bind_null(stmt, 3) }
        if let token = meta.lastAlertedCycleToken { bindTextStatic(stmt, index: 4, value: token) } else { sqlite3_bind_null(stmt, 4) }
        sqlite3_bind_int64(stmt, 5, meta.createdAtMs)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
    }

    internal static func listMaintenanceScheduleMeta(from db: OpaquePointer, bikeId: String?) throws -> [PersistedMaintenanceScheduleMeta] {
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql: String
        if bikeId != nil {
            sql = """
                SELECT m.schedule_id, m.preset_kind, m.notes, m.last_alerted_cycle_token, m.created_at_ms
                FROM maintenance_schedule_meta m
                INNER JOIN maintenance_schedules s ON s.id = m.schedule_id
                WHERE s.bike_id = ?
                ORDER BY m.created_at_ms ASC, m.schedule_id ASC;
                """
        } else {
            sql = """
                SELECT schedule_id, preset_kind, notes, last_alerted_cycle_token, created_at_ms
                FROM maintenance_schedule_meta
                ORDER BY created_at_ms ASC, schedule_id ASC;
                """
        }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { throw CocoaError(.fileReadUnknown) }
        if let bikeId { bindTextStatic(stmt, index: 1, value: bikeId) }
        var rows: [PersistedMaintenanceScheduleMeta] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            let notes = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 2)
            let token = sqlite3_column_type(stmt, 3) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 3)
            rows.append(PersistedMaintenanceScheduleMeta(
                scheduleId: readTextStatic(stmt, index: 0),
                presetKind: readTextStatic(stmt, index: 1),
                notes: notes,
                lastAlertedCycleToken: token,
                createdAtMs: sqlite3_column_int64(stmt, 4)
            ))
        }
        return rows
    }

    internal static func stampMaintenanceAlertCycleTokens(_ tokensByScheduleId: [String: String], in db: OpaquePointer) throws {
        try ensureSmartGarageV4Schema(db: db)
        try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        do {
            let existing = Dictionary(uniqueKeysWithValues: try listMaintenanceScheduleMeta(from: db, bikeId: nil).map { ($0.scheduleId, $0) })
            for (scheduleId, token) in tokensByScheduleId {
                let current = existing[scheduleId]
                try upsertMaintenanceScheduleMeta(
                    PersistedMaintenanceScheduleMeta(
                        scheduleId: scheduleId,
                        presetKind: current?.presetKind ?? MaintenanceComponentPreset.custom.rawValue,
                        notes: current?.notes,
                        lastAlertedCycleToken: token,
                        createdAtMs: current?.createdAtMs ?? 0
                    ),
                    into: db
                )
            }
            try execSQLStatic(db, "COMMIT;")
        } catch {
            try? execSQLStatic(db, "ROLLBACK;")
            throw error
        }
    }

    internal static func insertMaintenanceHistoryEntry(_ entry: PersistedMaintenanceHistoryEntry, into db: OpaquePointer) throws {
        guard !SavedRouteRecord.isForbiddenHealthKitSource(entry.presetKind) else {
            throw TraVerseAtlasBackupError.healthKitPhiPathForbidden
        }
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            INSERT INTO maintenance_history(
                id, bike_id, schedule_id, component_name, preset_kind, action_label,
                serviced_at_ms, odometer_meters, notes
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                schedule_id = excluded.schedule_id,
                component_name = excluded.component_name,
                preset_kind = excluded.preset_kind,
                action_label = excluded.action_label,
                serviced_at_ms = excluded.serviced_at_ms,
                odometer_meters = excluded.odometer_meters,
                notes = excluded.notes;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
        bindTextStatic(stmt, index: 1, value: entry.id)
        bindTextStatic(stmt, index: 2, value: entry.bikeId)
        if let sid = entry.scheduleId { bindTextStatic(stmt, index: 3, value: sid) } else { sqlite3_bind_null(stmt, 3) }
        bindTextStatic(stmt, index: 4, value: entry.componentName)
        bindTextStatic(stmt, index: 5, value: entry.presetKind)
        bindTextStatic(stmt, index: 6, value: entry.actionLabel)
        sqlite3_bind_int64(stmt, 7, entry.servicedAtMs)
        sqlite3_bind_double(stmt, 8, entry.odometerMeters)
        if let notes = entry.notes { bindTextStatic(stmt, index: 9, value: notes) } else { sqlite3_bind_null(stmt, 9) }
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
    }

    internal static func recordMaintenanceServiceAndHistory(
        entry: PersistedMaintenanceHistoryEntry,
        newAlertCycleToken: String?,
        in db: OpaquePointer
    ) throws -> PersistedMaintenanceHistoryEntry {
        guard let scheduleId = entry.scheduleId else {
            throw CocoaError(.validationInvalidDate)
        }
        try ensureSmartGarageV4Schema(db: db)
        try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        do {
            var updStmt: OpaquePointer?
            defer { sqlite3_finalize(updStmt) }
            let updSql = """
                UPDATE maintenance_schedules
                SET last_serviced_at_ms = ?, last_serviced_odometer_meters = ?
                WHERE id = ? AND bike_id = ?;
                """
            guard sqlite3_prepare_v2(db, updSql, -1, &updStmt, nil) == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
            sqlite3_bind_int64(updStmt, 1, entry.servicedAtMs)
            sqlite3_bind_double(updStmt, 2, entry.odometerMeters)
            bindTextStatic(updStmt, index: 3, value: scheduleId)
            bindTextStatic(updStmt, index: 4, value: entry.bikeId)
            guard sqlite3_step(updStmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }

            try insertMaintenanceHistoryEntry(entry, into: db)
            let existingMeta = (try listMaintenanceScheduleMeta(from: db, bikeId: entry.bikeId))
                .first(where: { $0.scheduleId == scheduleId })
            try upsertMaintenanceScheduleMeta(
                PersistedMaintenanceScheduleMeta(
                    scheduleId: scheduleId,
                    presetKind: existingMeta?.presetKind ?? entry.presetKind,
                    notes: existingMeta?.notes,
                    lastAlertedCycleToken: newAlertCycleToken,
                    createdAtMs: existingMeta?.createdAtMs ?? entry.servicedAtMs
                ),
                into: db
            )
            try reconcileRestoredBikeGarageColumns(in: db)
            try execSQLStatic(db, "COMMIT;")
            return entry
        } catch {
            try? execSQLStatic(db, "ROLLBACK;")
            throw error
        }
    }

    internal static func undoMaintenanceService(_ undoState: MaintenanceServiceUndoState, in db: OpaquePointer) throws -> Bool {
        try ensureSmartGarageV4Schema(db: db)
        try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        do {
            var delStmt: OpaquePointer?
            defer { sqlite3_finalize(delStmt) }
            guard sqlite3_prepare_v2(db, "DELETE FROM maintenance_history WHERE id = ?;", -1, &delStmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindTextStatic(delStmt, index: 1, value: undoState.historyEntryId)
            guard sqlite3_step(delStmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
            let removed = sqlite3_changes(db) > 0
            guard removed else {
                try execSQLStatic(db, "COMMIT;")
                return false
            }

            var updStmt: OpaquePointer?
            defer { sqlite3_finalize(updStmt) }
            let updSql = """
                UPDATE maintenance_schedules
                SET last_serviced_at_ms = ?, last_serviced_odometer_meters = ?
                WHERE id = ?;
                """
            guard sqlite3_prepare_v2(db, updSql, -1, &updStmt, nil) == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
            if let prevAt = undoState.previousServicedAtMs {
                sqlite3_bind_int64(updStmt, 1, prevAt)
            } else {
                sqlite3_bind_null(updStmt, 1)
            }
            sqlite3_bind_double(updStmt, 2, undoState.previousServicedOdometerMeters)
            bindTextStatic(updStmt, index: 3, value: undoState.scheduleId)
            guard sqlite3_step(updStmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }

            let existingMeta = (try listMaintenanceScheduleMeta(from: db, bikeId: undoState.bikeId))
                .first(where: { $0.scheduleId == undoState.scheduleId })
            if let existingMeta {
                try upsertMaintenanceScheduleMeta(
                    PersistedMaintenanceScheduleMeta(
                        scheduleId: undoState.scheduleId,
                        presetKind: existingMeta.presetKind,
                        notes: existingMeta.notes,
                        lastAlertedCycleToken: undoState.previousAlertCycleToken,
                        createdAtMs: existingMeta.createdAtMs
                    ),
                    into: db
                )
            }
            try reconcileRestoredBikeGarageColumns(in: db)
            try execSQLStatic(db, "COMMIT;")
            return true
        } catch {
            try? execSQLStatic(db, "ROLLBACK;")
            throw error
        }
    }

    internal static func listMaintenanceHistory(from db: OpaquePointer, bikeId: String?) throws -> [PersistedMaintenanceHistoryEntry] {
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql: String
        if bikeId != nil {
            sql = """
                SELECT id, bike_id, schedule_id, component_name, preset_kind, action_label,
                       serviced_at_ms, odometer_meters, notes
                FROM maintenance_history
                WHERE bike_id = ?
                ORDER BY serviced_at_ms DESC, id DESC;
                """
        } else {
            sql = """
                SELECT id, bike_id, schedule_id, component_name, preset_kind, action_label,
                       serviced_at_ms, odometer_meters, notes
                FROM maintenance_history
                ORDER BY serviced_at_ms DESC, id DESC;
                """
        }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { throw CocoaError(.fileReadUnknown) }
        if let bikeId { bindTextStatic(stmt, index: 1, value: bikeId) }
        var rows: [PersistedMaintenanceHistoryEntry] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            let sid = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 2)
            let notes = sqlite3_column_type(stmt, 8) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 8)
            rows.append(PersistedMaintenanceHistoryEntry(
                id: readTextStatic(stmt, index: 0),
                bikeId: readTextStatic(stmt, index: 1),
                scheduleId: sid,
                componentName: readTextStatic(stmt, index: 3),
                presetKind: readTextStatic(stmt, index: 4),
                actionLabel: readTextStatic(stmt, index: 5),
                servicedAtMs: sqlite3_column_int64(stmt, 6),
                odometerMeters: sqlite3_column_double(stmt, 7),
                notes: notes
            ))
        }
        return rows
    }

    internal static func updateMaintenanceHistoryNote(entryId: String, notes: String?, in db: OpaquePointer) throws -> Bool {
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "UPDATE maintenance_history SET notes = ? WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        let cleaned = notes?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let cleaned, !cleaned.isEmpty {
            bindTextStatic(stmt, index: 1, value: cleaned)
        } else {
            sqlite3_bind_null(stmt, 1)
        }
        bindTextStatic(stmt, index: 2, value: entryId)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    internal static func deleteMaintenanceHistoryEntry(entryId: String, from db: OpaquePointer) throws -> Bool {
        try ensureSmartGarageV4Schema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "DELETE FROM maintenance_history WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: entryId)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    // INVARIANT: 1:1 mirror of packages/storage/src/commonMain/sqldelight/main/.../2.sqm (SQLite v3 saved_routes, strict Apple 5.1.3 isolation).
    internal static func ensureSavedRoutesSchema(db: OpaquePointer) throws {
        try execSQLStatic(db, """
            CREATE TABLE IF NOT EXISTS saved_routes (
                id TEXT NOT NULL PRIMARY KEY,
                title TEXT NOT NULL,
                region_pack_id TEXT NOT NULL,
                encoded_polyline6 TEXT NOT NULL,
                waypoints_json TEXT NOT NULL,
                distance_meters REAL NOT NULL,
                elevation_gain_meters REAL NOT NULL,
                estimated_minutes INTEGER NOT NULL,
                bike_profile TEXT NOT NULL,
                road_preference TEXT NOT NULL,
                route_optimization TEXT NOT NULL,
                is_loop INTEGER NOT NULL DEFAULT 0,
                is_favorite INTEGER NOT NULL DEFAULT 0,
                source_kind TEXT NOT NULL CHECK (source_kind != 'APPLE_HEALTHKIT'),
                created_at_ms INTEGER NOT NULL,
                last_used_at_ms INTEGER NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_saved_routes_pack_used
            ON saved_routes(region_pack_id, is_favorite DESC, last_used_at_ms DESC);
            """)
    }

    public func saveSavedRouteSync(_ record: SavedRouteRecord, originSource: String = "NATIVE_GPS") throws {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            try Self.saveSavedRoute(record, originSource: originSource, into: db)
        }
    }

    public func listSavedRoutesSync(regionPackId: String? = nil) throws -> [SavedRouteRecord] {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.listSavedRoutes(from: db, regionPackId: regionPackId)
        }
    }

    public func getSavedRouteSync(id: String) throws -> SavedRouteRecord? {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileReadUnknown) }
            return try Self.getSavedRoute(id: id, from: db)
        }
    }

    @discardableResult
    public func setSavedRouteFavoriteSync(id: String, isFavorite: Bool) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.setSavedRouteFavorite(id: id, isFavorite: isFavorite, in: db)
        }
    }

    @discardableResult
    public func touchSavedRouteUsedSync(id: String, usedAtMs: Int64) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.touchSavedRouteUsed(id: id, usedAtMs: usedAtMs, in: db)
        }
    }

    @discardableResult
    public func renameSavedRouteSync(id: String, title: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.renameSavedRoute(id: id, title: title, in: db)
        }
    }

    @discardableResult
    public func deleteSavedRouteSync(id: String) throws -> Bool {
        try lock.withLock {
            guard let db else { throw CocoaError(.fileWriteUnknown) }
            return try Self.deleteSavedRoute(id: id, from: db)
        }
    }

    public func loadRideSilhouettesSync() throws -> [String: [NormalizedSilhouettePoint]] {
        // INVARIANT: Dedicated SQLITE_OPEN_READONLY reader runs outside `lock` so Ride History silhouettes never stall concurrent `rideByIdSync`.
        return Self.loadRideSilhouettesReadOnly(
            mainURL: databaseURL,
            hkURL: hkDatabaseURL,
            cache: silhouetteCache
        )
    }

    internal static func saveSavedRoute(
        _ record: SavedRouteRecord,
        originSource: String,
        into db: OpaquePointer
    ) throws {
        // INVARIANT: Apple 5.1.3 — strictly reject APPLE_HEALTHKIT origin or sourceKind before writing main.sqlite.
        guard !SavedRouteRecord.isForbiddenHealthKitSource(originSource),
              !SavedRouteRecord.isForbiddenHealthKitSource(record.sourceKind) else {
            throw CocoaError(.fileWriteNoPermission)
        }
        try ensureSavedRoutesSchema(db: db)
        let sql = """
            INSERT OR REPLACE INTO saved_routes (
                id, title, region_pack_id, encoded_polyline6, waypoints_json,
                distance_meters, elevation_gain_meters, estimated_minutes,
                bike_profile, road_preference, route_optimization,
                is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
            """
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: record.id)
        bindTextStatic(stmt, index: 2, value: record.title)
        bindTextStatic(stmt, index: 3, value: record.regionPackId)
        bindTextStatic(stmt, index: 4, value: record.encodedPolyline6)
        bindTextStatic(stmt, index: 5, value: record.waypointsJson)
        sqlite3_bind_double(stmt, 6, record.distanceMeters)
        sqlite3_bind_double(stmt, 7, record.elevationGainMeters)
        sqlite3_bind_int64(stmt, 8, Int64(record.estimatedMinutes))
        bindTextStatic(stmt, index: 9, value: record.bikeProfile)
        bindTextStatic(stmt, index: 10, value: record.roadPreference)
        bindTextStatic(stmt, index: 11, value: record.routeOptimization)
        sqlite3_bind_int64(stmt, 12, record.isLoop ? 1 : 0)
        sqlite3_bind_int64(stmt, 13, record.isFavorite ? 1 : 0)
        bindTextStatic(stmt, index: 14, value: record.sourceKind)
        sqlite3_bind_int64(stmt, 15, record.createdAtMs)
        sqlite3_bind_int64(stmt, 16, record.lastUsedAtMs)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw CocoaError(.fileWriteUnknown)
        }
    }

    internal static func listSavedRoutes(
        from db: OpaquePointer,
        regionPackId: String? = nil
    ) throws -> [SavedRouteRecord] {
        try ensureSavedRoutesSchema(db: db)
        let sql: String
        if regionPackId != nil {
            sql = """
                SELECT id, title, region_pack_id, encoded_polyline6, waypoints_json,
                       distance_meters, elevation_gain_meters, estimated_minutes,
                       bike_profile, road_preference, route_optimization,
                       is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
                FROM saved_routes
                WHERE region_pack_id = ?
                ORDER BY is_favorite DESC, last_used_at_ms DESC, created_at_ms DESC;
                """
        } else {
            sql = """
                SELECT id, title, region_pack_id, encoded_polyline6, waypoints_json,
                       distance_meters, elevation_gain_meters, estimated_minutes,
                       bike_profile, road_preference, route_optimization,
                       is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
                FROM saved_routes
                ORDER BY is_favorite DESC, last_used_at_ms DESC, created_at_ms DESC;
                """
        }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        if let regionPackId {
            bindTextStatic(stmt, index: 1, value: regionPackId)
        }
        var rows: [SavedRouteRecord] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            if let rec = decodeSavedRouteRow(stmt) {
                rows.append(rec)
            }
        }
        return rows
    }

    internal static func getSavedRoute(id: String, from db: OpaquePointer) throws -> SavedRouteRecord? {
        try ensureSavedRoutesSchema(db: db)
        let sql = """
            SELECT id, title, region_pack_id, encoded_polyline6, waypoints_json,
                   distance_meters, elevation_gain_meters, estimated_minutes,
                   bike_profile, road_preference, route_optimization,
                   is_loop, is_favorite, source_kind, created_at_ms, last_used_at_ms
            FROM saved_routes WHERE id = ? LIMIT 1;
            """
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        bindTextStatic(stmt, index: 1, value: id)
        guard sqlite3_step(stmt) == SQLITE_ROW else { return nil }
        return decodeSavedRouteRow(stmt)
    }

    internal static func setSavedRouteFavorite(id: String, isFavorite: Bool, in db: OpaquePointer) throws -> Bool {
        try ensureSavedRoutesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "UPDATE saved_routes SET is_favorite = ? WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        sqlite3_bind_int64(stmt, 1, isFavorite ? 1 : 0)
        bindTextStatic(stmt, index: 2, value: id)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    internal static func touchSavedRouteUsed(id: String, usedAtMs: Int64, in db: OpaquePointer) throws -> Bool {
        try ensureSavedRoutesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "UPDATE saved_routes SET last_used_at_ms = ? WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        sqlite3_bind_int64(stmt, 1, max(0, usedAtMs))
        bindTextStatic(stmt, index: 2, value: id)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    internal static func renameSavedRoute(id: String, title: String, in db: OpaquePointer) throws -> Bool {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        try ensureSavedRoutesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "UPDATE saved_routes SET title = ? WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: trimmed)
        bindTextStatic(stmt, index: 2, value: id)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    internal static func deleteSavedRoute(id: String, from db: OpaquePointer) throws -> Bool {
        try ensureSavedRoutesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "DELETE FROM saved_routes WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: id)
        guard sqlite3_step(stmt) == SQLITE_DONE else { throw CocoaError(.fileWriteUnknown) }
        return sqlite3_changes(db) > 0
    }

    private static func decodeSavedRouteRow(_ stmt: OpaquePointer?) -> SavedRouteRecord? {
        try? SavedRouteRecord(
            id: readTextStatic(stmt, index: 0),
            title: readTextStatic(stmt, index: 1),
            regionPackId: readTextStatic(stmt, index: 2),
            encodedPolyline6: readTextStatic(stmt, index: 3),
            waypointsJson: readTextStatic(stmt, index: 4),
            distanceMeters: sqlite3_column_double(stmt, 5),
            elevationGainMeters: sqlite3_column_double(stmt, 6),
            estimatedMinutes: Int(sqlite3_column_int64(stmt, 7)),
            bikeProfile: readTextStatic(stmt, index: 8),
            roadPreference: readTextStatic(stmt, index: 9),
            routeOptimization: readTextStatic(stmt, index: 10),
            isLoop: sqlite3_column_int64(stmt, 11) != 0,
            isFavorite: sqlite3_column_int64(stmt, 12) != 0,
            sourceKind: readTextStatic(stmt, index: 13),
            createdAtMs: sqlite3_column_int64(stmt, 14),
            lastUsedAtMs: sqlite3_column_int64(stmt, 15)
        )
    }

    internal static func loadRideSilhouettesReadOnly(
        mainURL: URL,
        hkURL: URL?,
        cache: RideSilhouetteCache? = nil
    ) -> [String: [NormalizedSilhouettePoint]] {
        var result: [String: [NormalizedSilhouettePoint]] = [:]
        var seenIds = Set<String>()
        if FileManager.default.fileExists(atPath: mainURL.path) {
            _ = try? withReadOnlyDatabase(at: mainURL) { mainDb in
                if tableExists(db: mainDb, name: "rides") {
                    collectSilhouettes(db: mainDb, table: "rides", cache: cache, seenIds: &seenIds, into: &result)
                }
            }
        }
        if let hkURL, FileManager.default.fileExists(atPath: hkURL.path) {
            _ = try? withReadOnlyDatabase(at: hkURL) { hkDb in
                if tableExists(db: hkDb, name: "hk_rides") {
                    collectSilhouettes(db: hkDb, table: "hk_rides", cache: cache, seenIds: &seenIds, into: &result)
                }
            }
        }
        cache?.prune(keeping: seenIds)
        return result
    }

    internal static func loadRideSilhouettes(
        from db: OpaquePointer,
        hkURL: URL?
    ) -> [String: [NormalizedSilhouettePoint]] {
        var result: [String: [NormalizedSilhouettePoint]] = [:]
        var seenIds = Set<String>()
        collectSilhouettes(db: db, table: "rides", cache: nil, seenIds: &seenIds, into: &result)
        if let hkURL, FileManager.default.fileExists(atPath: hkURL.path) {
            _ = try? withOptionalHealthKitDatabase(at: hkURL, readOnly: true) { hkDb in
                if tableExists(db: hkDb, name: "hk_rides") {
                    collectSilhouettes(db: hkDb, table: "hk_rides", cache: nil, seenIds: &seenIds, into: &result)
                }
            }
        }
        return result
    }

    private static func collectSilhouettes(
        db: OpaquePointer,
        table: String,
        cache: RideSilhouetteCache?,
        seenIds: inout Set<String>,
        into out: inout [String: [NormalizedSilhouettePoint]]
    ) {
        if let cache {
            var metaStmt: OpaquePointer?
            defer { sqlite3_finalize(metaStmt) }
            let metaSql = "SELECT id, ended_at_ms, distance_meters FROM \(table) WHERE track_json IS NOT NULL;"
            if sqlite3_prepare_v2(db, metaSql, -1, &metaStmt, nil) == SQLITE_OK {
                var uncached: [(id: String, signature: String)] = []
                while sqlite3_step(metaStmt) == SQLITE_ROW {
                    let rideId = readTextStatic(metaStmt, index: 0)
                    guard !rideId.isEmpty else { continue }
                    seenIds.insert(rideId)
                    let endedAtMs = sqlite3_column_int64(metaStmt, 1)
                    let distanceMeters = sqlite3_column_double(metaStmt, 2)
                    let sig = "\(table):\(endedAtMs):\(distanceMeters.bitPattern)"
                    if let cached = cache.cachedPoints(for: rideId, signature: sig) {
                        if cached.count >= 2 {
                            out[rideId] = cached
                        }
                    } else {
                        uncached.append((rideId, sig))
                    }
                }
                guard !uncached.isEmpty else { return }

                var trackStmt: OpaquePointer?
                defer { sqlite3_finalize(trackStmt) }
                guard sqlite3_prepare_v2(db, "SELECT track_json FROM \(table) WHERE id = ? LIMIT 1;", -1, &trackStmt, nil) == SQLITE_OK else {
                    return
                }
                let decoder = JSONDecoder()
                for item in uncached {
                    sqlite3_reset(trackStmt)
                    sqlite3_clear_bindings(trackStmt)
                    bindTextStatic(trackStmt, index: 1, value: item.id)
                    guard sqlite3_step(trackStmt) == SQLITE_ROW,
                          sqlite3_column_type(trackStmt, 0) != SQLITE_NULL else {
                        continue
                    }
                    let rawJson = readTextStatic(trackStmt, index: 0)
                    guard !rawJson.isEmpty,
                          let track = try? decoder.decode(PersistedTrack.self, from: Data(rawJson.utf8)) else {
                        continue
                    }
                    let points = track.segments.flatMap(\.points).filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
                    let silhouette = buildNormalizedSilhouette(from: points, maxPoints: 24)
                    cache.store(silhouette, for: item.id, signature: item.signature)
                    if silhouette.count >= 2 {
                        out[item.id] = silhouette
                    }
                }
                return
            }
        }

        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "SELECT id, track_json FROM \(table) WHERE track_json IS NOT NULL;", -1, &stmt, nil) == SQLITE_OK else {
            return
        }
        let decoder = JSONDecoder()
        while sqlite3_step(stmt) == SQLITE_ROW {
            let rideId = readTextStatic(stmt, index: 0)
            let rawJson = readTextStatic(stmt, index: 1)
            guard !rideId.isEmpty, !rawJson.isEmpty,
                  let track = try? decoder.decode(PersistedTrack.self, from: Data(rawJson.utf8)) else {
                continue
            }
            seenIds.insert(rideId)
            let points = track.segments.flatMap(\.points).filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
            let silhouette = buildNormalizedSilhouette(from: points, maxPoints: 24)
            if silhouette.count >= 2 {
                out[rideId] = silhouette
            }
        }
    }

    public static func buildNormalizedSilhouette(
        from points: [PersistedTrackPoint],
        maxPoints: Int = 24
    ) -> [NormalizedSilhouettePoint] {
        guard points.count >= 2 else { return [] }
        let step = max(1, points.count / max(2, maxPoints))
        var sampled: [PersistedTrackPoint] = []
        sampled.reserveCapacity(min(points.count, maxPoints + 2))
        var idx = 0
        while idx < points.count {
            sampled.append(points[idx])
            idx += step
        }
        if let last = points.last, let prev = sampled.last,
           (last.latDeg != prev.latDeg || last.lonDeg != prev.lonDeg) {
            sampled.append(last)
        }
        guard sampled.count >= 2 else { return [] }

        var minLat = sampled[0].latDeg
        var maxLat = sampled[0].latDeg
        var minLon = sampled[0].lonDeg
        var maxLon = sampled[0].lonDeg
        for p in sampled {
            if p.latDeg < minLat { minLat = p.latDeg }
            if p.latDeg > maxLat { maxLat = p.latDeg }
            if p.lonDeg < minLon { minLon = p.lonDeg }
            if p.lonDeg > maxLon { maxLon = p.lonDeg }
        }
        let midLat = (minLat + maxLat) * 0.5
        let cosLat = max(0.15, cos(midLat * .pi / 180.0))
        let spanY = max(1e-6, maxLat - minLat)
        let spanX = max(1e-6, (maxLon - minLon) * cosLat)
        let scale = max(spanX, spanY)
        let padX = (scale - spanX) * 0.5
        let padY = (scale - spanY) * 0.5

        return sampled.map { p in
            let nx = ((p.lonDeg - minLon) * cosLat + padX) / scale
            // Flip Y so North is up in SwiftUI Canvas coordinates.
            let ny = 1.0 - (((p.latDeg - minLat) + padY) / scale)
            return NormalizedSilhouettePoint(x: nx, y: ny)
        }
    }

    internal static func withReadWriteDatabase<T>(at databaseURL: URL, _ body: (OpaquePointer) throws -> T) throws -> T {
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
        defer { sqlite3_close(handle) }
        sqlite3_busy_timeout(handle, 2_000)
        try execSQLStatic(handle, "PRAGMA foreign_keys = ON;")
        try ensureBikesSchema(db: handle)
        return try body(handle)
    }

    internal static func listMaintenanceSchedules(from db: OpaquePointer, bikeId: String? = nil) throws -> [PersistedMaintenanceSchedule] {
        try ensureMaintenanceSchedulesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql: String
        if bikeId != nil {
            sql = """
                SELECT id, bike_id, component_name, interval_meters, interval_days,
                       last_serviced_at_ms, last_serviced_odometer_meters
                FROM maintenance_schedules
                WHERE bike_id = ?
                ORDER BY component_name ASC, id ASC;
                """
        } else {
            sql = """
                SELECT id, bike_id, component_name, interval_meters, interval_days,
                       last_serviced_at_ms, last_serviced_odometer_meters
                FROM maintenance_schedules
                ORDER BY bike_id ASC, component_name ASC, id ASC;
                """
        }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        if let bikeId {
            bindTextStatic(stmt, index: 1, value: bikeId)
        }
        var schedules = [PersistedMaintenanceSchedule]()
        while sqlite3_step(stmt) == SQLITE_ROW {
            let intervalMeters: Double? = (sqlite3_column_type(stmt, 3) == SQLITE_NULL) ? nil : sqlite3_column_double(stmt, 3)
            let intervalDays: Int? = (sqlite3_column_type(stmt, 4) == SQLITE_NULL) ? nil : Int(sqlite3_column_int64(stmt, 4))
            let lastServicedAtMs: Int64? = (sqlite3_column_type(stmt, 5) == SQLITE_NULL) ? nil : sqlite3_column_int64(stmt, 5)
            schedules.append(PersistedMaintenanceSchedule(
                id: readTextStatic(stmt, index: 0),
                bikeId: readTextStatic(stmt, index: 1),
                componentName: readTextStatic(stmt, index: 2),
                intervalMeters: intervalMeters,
                intervalDays: intervalDays,
                lastServicedAtMs: lastServicedAtMs,
                lastServicedOdometerMeters: sqlite3_column_double(stmt, 6)
            ))
        }
        return schedules
    }

    internal static func saveMaintenanceSchedule(_ schedule: PersistedMaintenanceSchedule, into db: OpaquePointer) throws {
        try ensureMaintenanceSchedulesSchema(db: db)
        let trimmedName = schedule.componentName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty,
              TraVerseUuidV7Generator.isValid(schedule.id),
              TraVerseUuidV7Generator.isValid(schedule.bikeId) else {
            throw CocoaError(.validationInvalidDate)
        }
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        // INVARIANT: Never use INSERT OR REPLACE on maintenance_schedules — preserves v4 FK child
        // maintenance_schedule_meta (ON DELETE CASCADE) and maintenance_history.schedule_id (ON DELETE SET NULL).
        let sql = """
            INSERT INTO maintenance_schedules(
                id, bike_id, component_name, interval_meters, interval_days,
                last_serviced_at_ms, last_serviced_odometer_meters
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                bike_id = excluded.bike_id,
                component_name = excluded.component_name,
                interval_meters = excluded.interval_meters,
                interval_days = excluded.interval_days,
                last_serviced_at_ms = excluded.last_serviced_at_ms,
                last_serviced_odometer_meters = excluded.last_serviced_odometer_meters;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: schedule.id)
        bindTextStatic(stmt, index: 2, value: schedule.bikeId)
        bindTextStatic(stmt, index: 3, value: trimmedName)
        if let intervalMeters = schedule.intervalMeters {
            sqlite3_bind_double(stmt, 4, intervalMeters)
        } else {
            sqlite3_bind_null(stmt, 4)
        }
        if let intervalDays = schedule.intervalDays {
            sqlite3_bind_int64(stmt, 5, Int64(intervalDays))
        } else {
            sqlite3_bind_null(stmt, 5)
        }
        if let lastServicedAtMs = schedule.lastServicedAtMs {
            sqlite3_bind_int64(stmt, 6, lastServicedAtMs)
        } else {
            sqlite3_bind_null(stmt, 6)
        }
        sqlite3_bind_double(stmt, 7, schedule.lastServicedOdometerMeters)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw CocoaError(.fileWriteUnknown)
        }
    }

    internal static func deleteMaintenanceSchedule(scheduleId: String, from db: OpaquePointer) throws -> Bool {
        try ensureMaintenanceSchedulesSchema(db: db)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "DELETE FROM maintenance_schedules WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        bindTextStatic(stmt, index: 1, value: scheduleId)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw CocoaError(.fileWriteUnknown)
        }
        return sqlite3_changes(db) > 0
    }

    private static func findChainSchedule(in schedules: [PersistedMaintenanceSchedule]) -> PersistedMaintenanceSchedule? {
        schedules.first { $0.componentName.caseInsensitiveCompare(PersistedMaintenanceSchedule.chainComponentName) == .orderedSame }
            ?? schedules.first {
                let lower = $0.componentName.lowercased()
                return lower.contains("цеп") || lower.contains("chain")
            }
    }

    private static func findPadsSchedule(in schedules: [PersistedMaintenanceSchedule]) -> PersistedMaintenanceSchedule? {
        schedules.first { $0.componentName.caseInsensitiveCompare(PersistedMaintenanceSchedule.padsComponentName) == .orderedSame }
            ?? schedules.first {
                let lower = $0.componentName.lowercased()
                return lower.contains("колод") || lower.contains("pad") || lower.contains("плановое то") || lower.contains("brake")
            }
    }

    private static func upsertWearSchedulesInCurrentTransaction(
        for bike: PersistedBike,
        into db: OpaquePointer,
        preserveExistingChainOdometer: Bool = false,
        preserveExistingPadsOdometer: Bool = false
    ) throws {
        let existing = try listMaintenanceSchedules(from: db, bikeId: bike.id)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let existingChain = findChainSchedule(in: existing)
        let chainOdometerMeters = (preserveExistingChainOdometer && existingChain != nil)
            ? existingChain!.lastServicedOdometerMeters
            : bike.chainKmOffset * 1000.0
        let chainRow = PersistedMaintenanceSchedule(
            id: existingChain?.id ?? TraVerseUuidV7Generator.generate(),
            bikeId: bike.id,
            componentName: existingChain?.componentName ?? PersistedMaintenanceSchedule.chainComponentName,
            intervalMeters: bike.chainKmLimit * 1000.0,
            intervalDays: existingChain?.intervalDays,
            lastServicedAtMs: existingChain?.lastServicedAtMs ?? nowMs,
            lastServicedOdometerMeters: chainOdometerMeters
        )
        try saveMaintenanceSchedule(chainRow, into: db)

        let existingPads = findPadsSchedule(in: existing)
        let padsOdometerMeters = (preserveExistingPadsOdometer && existingPads != nil)
            ? existingPads!.lastServicedOdometerMeters
            : bike.padsKmOffset * 1000.0
        let padsRow = PersistedMaintenanceSchedule(
            id: existingPads?.id ?? TraVerseUuidV7Generator.generate(),
            bikeId: bike.id,
            componentName: existingPads?.componentName ?? PersistedMaintenanceSchedule.padsComponentName,
            intervalMeters: bike.padsKmLimit * 1000.0,
            intervalDays: existingPads?.intervalDays,
            lastServicedAtMs: existingPads?.lastServicedAtMs ?? nowMs,
            lastServicedOdometerMeters: padsOdometerMeters
        )
        try saveMaintenanceSchedule(padsRow, into: db)
    }

    private static func listBikesRaw(from db: OpaquePointer) throws -> [PersistedBike] {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        let sql = """
            SELECT id, name, brand, valhalla_profile, chain_km_offset, chain_km_limit,
                   pads_km_offset, pads_km_limit, is_default, is_primary, created_at_ms
            FROM bikes
            ORDER BY CASE WHEN is_default != 0 OR is_primary != 0 THEN 0 ELSE 1 END ASC,
                     created_at_ms ASC, id ASC;
            """
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        var bikes = [PersistedBike]()
        while sqlite3_step(stmt) == SQLITE_ROW {
            let id = readTextStatic(stmt, index: 0)
            let name = readTextStatic(stmt, index: 1)
            let brandRaw = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : readTextStatic(stmt, index: 2)
            let profileRaw = readTextStatic(stmt, index: 3)
            let profile = BikeValhallaProfile(rawValue: profileRaw)
                ?? brandRaw.flatMap(BikeValhallaProfile.init(rawValue:))
                ?? .city
            let isDefault = (sqlite3_column_int64(stmt, 8) != 0) || (sqlite3_column_int64(stmt, 9) != 0)
            bikes.append(PersistedBike(
                id: id,
                name: name,
                valhallaProfile: profile,
                chainKmOffset: sqlite3_column_double(stmt, 4),
                chainKmLimit: sqlite3_column_double(stmt, 5),
                padsKmOffset: sqlite3_column_double(stmt, 6),
                padsKmLimit: sqlite3_column_double(stmt, 7),
                isDefault: isDefault,
                createdAtMs: sqlite3_column_int64(stmt, 10)
            ))
        }
        return bikes
    }

    internal static func listBikes(from db: OpaquePointer) throws -> [PersistedBike] {
        try ensureBikesSchema(db: db)
        let rawBikes = try listBikesRaw(from: db)
        guard !rawBikes.isEmpty else { return [] }

        let allSchedules = try listMaintenanceSchedules(from: db, bikeId: nil)
        var schedulesByBike = Dictionary(grouping: allSchedules, by: \.bikeId)

        var resolved = [PersistedBike]()
        resolved.reserveCapacity(rawBikes.count)
        for bike in rawBikes {
            let bikeSchedules = schedulesByBike[bike.id] ?? []
            if bikeSchedules.isEmpty {
                // One-time automatic migration of legacy bikes wear columns into maintenance_schedules without losing wear.
                try? upsertWearSchedulesInCurrentTransaction(for: bike, into: db)
                schedulesByBike[bike.id] = (try? listMaintenanceSchedules(from: db, bikeId: bike.id)) ?? []
                resolved.append(bike)
            } else {
                let chain = findChainSchedule(in: bikeSchedules)
                let pads = findPadsSchedule(in: bikeSchedules)
                resolved.append(PersistedBike(
                    id: bike.id,
                    name: bike.name,
                    valhallaProfile: bike.valhallaProfile,
                    chainKmOffset: chain.map { $0.lastServicedOdometerMeters / 1000.0 } ?? bike.chainKmOffset,
                    chainKmLimit: chain?.intervalMeters.map { $0 / 1000.0 } ?? bike.chainKmLimit,
                    padsKmOffset: pads.map { $0.lastServicedOdometerMeters / 1000.0 } ?? bike.padsKmOffset,
                    padsKmLimit: pads?.intervalMeters.map { $0 / 1000.0 } ?? bike.padsKmLimit,
                    isDefault: bike.isDefault,
                    createdAtMs: bike.createdAtMs
                ))
            }
        }
        return resolved
    }

    internal static func saveBike(
        _ bike: PersistedBike,
        into db: OpaquePointer,
        syncMaintenanceSchedules: Bool = true,
        initialChainKm: Double? = nil,
        initialPadsKm: Double? = nil
    ) throws {
        let trimmedName = bike.name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty, TraVerseUuidV7Generator.isValid(bike.id) else {
            throw CocoaError(.validationInvalidDate)
        }
        try ensureBikesSchema(db: db)
        let ownsTransaction = sqlite3_get_autocommit(db) != 0
        if ownsTransaction {
            try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        }
        do {
            let existingCount = try queryCount(db: db, sql: "SELECT COUNT(*) FROM bikes;")
            let existingBikeRow = (try? listBikesRaw(from: db))?.first(where: { $0.id == bike.id })
            let bikeAlreadyExists = existingBikeRow != nil
            let effectiveDefault = bike.isDefault || existingCount == 0 || (existingCount == 1 && bikeAlreadyExists)
            if effectiveDefault {
                var clearStmt: OpaquePointer?
                defer { sqlite3_finalize(clearStmt) }
                guard sqlite3_prepare_v2(db, "UPDATE bikes SET is_default = 0, is_primary = 0 WHERE id != ?;", -1, &clearStmt, nil) == SQLITE_OK else {
                    throw CocoaError(.fileWriteUnknown)
                }
                bindTextStatic(clearStmt, index: 1, value: bike.id)
                guard sqlite3_step(clearStmt) == SQLITE_DONE else {
                    throw CocoaError(.fileWriteUnknown)
                }
            }

            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = """
                INSERT INTO bikes(
                    id, name, brand, model, is_primary, cumulative_distance_meters, created_at_ms,
                    valhalla_profile, chain_km_offset, chain_km_limit, pads_km_offset, pads_km_limit, is_default
                ) VALUES (?, ?, ?, NULL, ?, 0.0, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    brand = excluded.brand,
                    is_primary = excluded.is_primary,
                    valhalla_profile = excluded.valhalla_profile,
                    chain_km_offset = excluded.chain_km_offset,
                    chain_km_limit = excluded.chain_km_limit,
                    pads_km_offset = excluded.pads_km_offset,
                    pads_km_limit = excluded.pads_km_limit,
                    is_default = excluded.is_default;
                """
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindTextStatic(stmt, index: 1, value: bike.id)
            bindTextStatic(stmt, index: 2, value: trimmedName)
            bindTextStatic(stmt, index: 3, value: bike.valhallaProfile.rawValue)
            sqlite3_bind_int64(stmt, 4, effectiveDefault ? 1 : 0)
            sqlite3_bind_int64(stmt, 5, bike.createdAtMs)
            bindTextStatic(stmt, index: 6, value: bike.valhallaProfile.rawValue)
            sqlite3_bind_double(stmt, 7, bike.chainKmOffset)
            sqlite3_bind_double(stmt, 8, bike.chainKmLimit)
            sqlite3_bind_double(stmt, 9, bike.padsKmOffset)
            sqlite3_bind_double(stmt, 10, bike.padsKmLimit)
            sqlite3_bind_int64(stmt, 11, effectiveDefault ? 1 : 0)
            guard sqlite3_step(stmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }

            // INVARIANT: Bind previously unowned rides (bike_id IS NULL) explicitly when creating the first bike
            // so mileage never jumps between bikes on subsequent bike additions or edits.
            if existingCount == 0 && tableExists(db: db, name: "rides") {
                var assignStmt: OpaquePointer?
                defer { sqlite3_finalize(assignStmt) }
                guard sqlite3_prepare_v2(db, "UPDATE rides SET bike_id = ? WHERE bike_id IS NULL;", -1, &assignStmt, nil) == SQLITE_OK else {
                    throw CocoaError(.fileWriteUnknown)
                }
                bindTextStatic(assignStmt, index: 1, value: bike.id)
                guard sqlite3_step(assignStmt) == SQLITE_DONE else {
                    throw CocoaError(.fileWriteUnknown)
                }
            }

            // INVARIANT: P1-3 — Apply initialChainKm / initialPadsKm offsets AFTER assigning unowned rides to the 1st bike
            // so desired current wear km is preserved accurately regardless of historical unowned ride mileage.
            var effectiveBike = bike
            if initialChainKm != nil || initialPadsKm != nil {
                var assignedMeters = 0.0
                if tableExists(db: db, name: "rides") {
                    var sumStmt: OpaquePointer?
                    defer { sqlite3_finalize(sumStmt) }
                    if sqlite3_prepare_v2(db, "SELECT COALESCE(SUM(distance_meters), 0.0) FROM rides WHERE bike_id = ?;", -1, &sumStmt, nil) == SQLITE_OK {
                        bindTextStatic(sumStmt, index: 1, value: bike.id)
                        if sqlite3_step(sumStmt) == SQLITE_ROW {
                            assignedMeters = max(0.0, sqlite3_column_double(sumStmt, 0))
                        }
                    }
                }
                let assignedKm = assignedMeters / 1000.0
                let resolvedChainOffset = initialChainKm.map { assignedKm - max(0.0, $0) } ?? bike.chainKmOffset
                let resolvedPadsOffset = initialPadsKm.map { assignedKm - max(0.0, $0) } ?? bike.padsKmOffset
                effectiveBike = PersistedBike(
                    id: bike.id,
                    name: trimmedName,
                    valhallaProfile: bike.valhallaProfile,
                    chainKmOffset: resolvedChainOffset,
                    chainKmLimit: bike.chainKmLimit,
                    padsKmOffset: resolvedPadsOffset,
                    padsKmLimit: bike.padsKmLimit,
                    isDefault: effectiveDefault,
                    createdAtMs: bike.createdAtMs
                )
                var offsetStmt: OpaquePointer?
                defer { sqlite3_finalize(offsetStmt) }
                if sqlite3_prepare_v2(db, "UPDATE bikes SET chain_km_offset = ?, pads_km_offset = ? WHERE id = ?;", -1, &offsetStmt, nil) == SQLITE_OK {
                    sqlite3_bind_double(offsetStmt, 1, effectiveBike.chainKmOffset)
                    sqlite3_bind_double(offsetStmt, 2, effectiveBike.padsKmOffset)
                    bindTextStatic(offsetStmt, index: 3, value: bike.id)
                    guard sqlite3_step(offsetStmt) == SQLITE_DONE else {
                        throw CocoaError(.fileWriteUnknown)
                    }
                }
            }

            if syncMaintenanceSchedules {
                let preserveChainOdo = bikeAlreadyExists && initialChainKm == nil && existingBikeRow.map { abs(bike.chainKmOffset - $0.chainKmOffset) < 1e-6 } == true
                let preservePadsOdo = bikeAlreadyExists && initialPadsKm == nil && existingBikeRow.map { abs(bike.padsKmOffset - $0.padsKmOffset) < 1e-6 } == true
                try upsertWearSchedulesInCurrentTransaction(
                    for: effectiveBike,
                    into: db,
                    preserveExistingChainOdometer: preserveChainOdo,
                    preserveExistingPadsOdometer: preservePadsOdo
                )
            }
            try syncCumulativeDistancesInCurrentTransaction(db: db)
            if ownsTransaction {
                try execSQLStatic(db, "COMMIT;")
            }
        } catch {
            if ownsTransaction {
                try? execSQLStatic(db, "ROLLBACK;")
            }
            throw error
        }
    }

    internal static func deleteBike(bikeId: String, from db: OpaquePointer) throws -> Bool {
        try ensureBikesSchema(db: db)
        try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        do {
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "DELETE FROM bikes WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
                throw CocoaError(.fileWriteUnknown)
            }
            bindTextStatic(stmt, index: 1, value: bikeId)
            guard sqlite3_step(stmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }
            let deleted = sqlite3_changes(db) > 0
            if deleted {
                let defaultCount = try queryCount(db: db, sql: "SELECT COUNT(*) FROM bikes WHERE is_default != 0 OR is_primary != 0;")
                if defaultCount == 0 {
                    try execSQLStatic(db, """
                        UPDATE bikes
                        SET is_default = 1, is_primary = 1
                        WHERE id = (SELECT id FROM bikes ORDER BY created_at_ms ASC, id ASC LIMIT 1);
                        """)
                }
                try syncCumulativeDistancesInCurrentTransaction(db: db)
            }
            try execSQLStatic(db, "COMMIT;")
            return deleted
        } catch {
            try? execSQLStatic(db, "ROLLBACK;")
            throw error
        }
    }

    internal static func listBikesWithMileage(from db: OpaquePointer) throws -> [PersistedBikeWithMileage] {
        let bikes = try listBikes(from: db)
        guard !bikes.isEmpty else { return [] }
        let stats = try computeRideMileageByBike(db: db, bikes: bikes)
        return bikes.map { bike in
            let entry = stats[bike.id] ?? (0.0, 0)
            return PersistedBikeWithMileage(
                bike: bike,
                totalDistanceMeters: entry.distanceMeters,
                rideCount: entry.rideCount
            )
        }
    }

    internal static func recalculateAndPersistBikeMileage(in db: OpaquePointer) throws -> [PersistedBikeWithMileage] {
        try ensureBikesSchema(db: db)
        let ownsTransaction = sqlite3_get_autocommit(db) != 0
        if ownsTransaction {
            try execSQLStatic(db, "BEGIN IMMEDIATE TRANSACTION;")
        }
        do {
            try syncCumulativeDistancesInCurrentTransaction(db: db)
            let updated = try listBikesWithMileage(from: db)
            if ownsTransaction {
                try execSQLStatic(db, "COMMIT;")
            }
            return updated
        } catch {
            if ownsTransaction {
                try? execSQLStatic(db, "ROLLBACK;")
            }
            throw error
        }
    }

    private static func bikeExists(db: OpaquePointer, id: String) throws -> Bool {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "SELECT 1 FROM bikes WHERE id = ? LIMIT 1;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        bindTextStatic(stmt, index: 1, value: id)
        return sqlite3_step(stmt) == SQLITE_ROW
    }

    internal static func reconcileRestoredBikeGarageColumns(in db: OpaquePointer) throws {
        try ensureBikesSchema(db: db)
        try execSQLStatic(db, """
            UPDATE bikes
            SET valhalla_profile = CASE
                    WHEN valhalla_profile = '' AND brand IN ('CITY', 'LIGHT_GRAVEL', 'ROAD', 'MTB') THEN brand
                    WHEN valhalla_profile = '' THEN 'CITY'
                    ELSE valhalla_profile
                END,
                is_default = CASE
                    WHEN is_default = 0 AND is_primary != 0 THEN 1
                    ELSE is_default
                END;
            """)
        // Sync restored v2 maintenance_schedules into bikes columns, or migrate restored v1 bikes columns into maintenance_schedules.
        let rawBikes = try listBikesRaw(from: db)
        let schedulesByBike = Dictionary(grouping: try listMaintenanceSchedules(from: db, bikeId: nil), by: \.bikeId)
        for bike in rawBikes {
            let bikeSchedules = schedulesByBike[bike.id] ?? []
            if bikeSchedules.isEmpty {
                try upsertWearSchedulesInCurrentTransaction(for: bike, into: db)
            } else {
                let chain = findChainSchedule(in: bikeSchedules)
                let pads = findPadsSchedule(in: bikeSchedules)
                let chainOffset = chain.map { $0.lastServicedOdometerMeters / 1000.0 } ?? bike.chainKmOffset
                let chainLimit = chain?.intervalMeters.map { $0 / 1000.0 } ?? bike.chainKmLimit
                let padsOffset = pads.map { $0.lastServicedOdometerMeters / 1000.0 } ?? bike.padsKmOffset
                let padsLimit = pads?.intervalMeters.map { $0 / 1000.0 } ?? bike.padsKmLimit
                var stmt: OpaquePointer?
                defer { sqlite3_finalize(stmt) }
                let sql = """
                    UPDATE bikes
                    SET chain_km_offset = ?, chain_km_limit = ?, pads_km_offset = ?, pads_km_limit = ?
                    WHERE id = ?;
                    """
                if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
                    sqlite3_bind_double(stmt, 1, chainOffset)
                    sqlite3_bind_double(stmt, 2, chainLimit)
                    sqlite3_bind_double(stmt, 3, padsOffset)
                    sqlite3_bind_double(stmt, 4, padsLimit)
                    bindTextStatic(stmt, index: 5, value: bike.id)
                    _ = sqlite3_step(stmt)
                }
            }
        }
    }

    private static func computeRideMileageByBike(
        db: OpaquePointer,
        bikes: [PersistedBike]
    ) throws -> [String: (distanceMeters: Double, rideCount: Int)] {
        guard tableExists(db: db, name: "rides"), !bikes.isEmpty else {
            return [:]
        }
        let knownBikeIds = Set(bikes.map(\.id))
        var totals: [String: (distanceMeters: Double, rideCount: Int)] = [:]

        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "SELECT bike_id, distance_meters FROM rides WHERE bike_id IS NOT NULL;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileReadUnknown)
        }
        while sqlite3_step(stmt) == SQLITE_ROW {
            let rawBikeId = readTextStatic(stmt, index: 0)
            guard knownBikeIds.contains(rawBikeId) else { continue }
            let distance = sqlite3_column_double(stmt, 1)
            let safeDistance = distance.isFinite ? max(0.0, distance) : 0.0
            let current = totals[rawBikeId] ?? (0.0, 0)
            totals[rawBikeId] = (current.distanceMeters + safeDistance, current.rideCount + 1)
        }
        return totals
    }

    private static func syncCumulativeDistancesInCurrentTransaction(db: OpaquePointer) throws {
        let bikes = try listBikesRaw(from: db)
        guard !bikes.isEmpty else { return }
        let totals = try computeRideMileageByBike(db: db, bikes: bikes)
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, "UPDATE bikes SET cumulative_distance_meters = ? WHERE id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw CocoaError(.fileWriteUnknown)
        }
        for bike in bikes {
            sqlite3_reset(stmt)
            let distance = totals[bike.id]?.distanceMeters ?? 0.0
            sqlite3_bind_double(stmt, 1, distance)
            bindTextStatic(stmt, index: 2, value: bike.id)
            guard sqlite3_step(stmt) == SQLITE_DONE else {
                throw CocoaError(.fileWriteUnknown)
            }
        }
    }

    private static func execSQLStatic(_ db: OpaquePointer, _ sql: String) throws {
        var errMsg: UnsafeMutablePointer<CChar>?
        let rc = sqlite3_exec(db, sql, nil, nil, &errMsg)
        if let errMsg { sqlite3_free(errMsg) }
        guard rc == SQLITE_OK else { throw CocoaError(.fileWriteUnknown) }
    }

    private static func bindTextStatic(_ stmt: OpaquePointer?, index: Int32, value: String) {
        let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
        sqlite3_bind_text(stmt, index, value, -1, transient)
    }

    private static func readTextStatic(_ stmt: OpaquePointer?, index: Int32) -> String {
        guard let ptr = sqlite3_column_text(stmt, index) else { return "" }
        return String(cString: ptr)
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

private final class ConfirmedRideProgressObserver: NSObject, IosConfirmedRideProgressObserver {
    private let onChange: @Sendable () -> Void

    init(onChange: @escaping @Sendable () -> Void) {
        self.onChange = onChange
        super.init()
    }

    func progressDidChange() { onChange() }
}

public final class LiveAtlasRideStorage: AtlasRideStorage, AtlasRidePersistencePort, CheckedWalMainRideWriting, @unchecked Sendable {
    private let paths: TraVerseStoragePaths
    private let lock = NSLock()
    private let silhouetteCache = SqliteAtlasMainStore.RideSilhouetteCache()
    private var storage: IosAtlasStorage?
    private var confirmedProgressObserver: ConfirmedRideProgressObserver?
    private var confirmedProgressRiderId: String?
    private var hasOpenedOnce = false

    public init(paths: TraVerseStoragePaths) { self.paths = paths }

    public func requestConfirmedRideProgressRefresh(riderId: String) {
        lock.withLock {
            confirmedProgressRiderId = riderId
            _ = try? storage?.refreshConfirmedRideProgress(riderId: riderId)
        }
    }

    public func confirmedRideProgressSync(riderId: String) throws -> ConfirmedRideProgressSummary? {
        try confirmedRideProgressSync(riderId: riderId, rideId: nil)
    }

    public func confirmedRideProgressSync(riderId: String, rideId: String?) throws -> ConfirmedRideProgressSummary? {
        try lock.withLock {
            guard let progress = try storage?.confirmedRideProgressForRide(riderId: riderId, rideId: rideId) else { return nil }
            return ConfirmedRideProgressSummary(
                observationVersion: progress.observationVersion,
                confirmedRideCount: Int(progress.confirmedRideCount),
                longestStreakDays: Int(progress.longestStreakDays),
                ruleVersion: progress.ruleVersion,
                repeatThresholds: progress.repeatThresholds.map { Int($0.int32Value) },
                streakThresholds: progress.streakThresholds.map { Int($0.int32Value) },
                rideId: progress.rideId,
                rideRepeatLevel: progress.rideRepeatLevel.map { Int($0.int32Value) },
                confirmedNewHexCount: progress.confirmedNewHexCount.map { Int($0.int32Value) },
                confirmedExportNewHexCount: progress.confirmedExportNewHexCount.map { Int($0.int32Value) }
            )
        }
    }

    public func observeConfirmedRideProgress(_ onChange: @escaping @Sendable () -> Void) {
        lock.withLock {
            let observer = ConfirmedRideProgressObserver(onChange: onChange)
            confirmedProgressObserver = observer
            storage?.observeConfirmedRideProgress(observer: observer)
        }
    }

    private func ensureOpenedIfNeeded() throws {
        let alreadyOpen = lock.withLock { hasOpenedOnce }
        if alreadyOpen { return }
        try lock.withLock {
            _ = try openLocked()
            hasOpenedOnce = true
        }
    }

    public func unlockedCellIDs() async throws -> [UInt64] {
        try unlockedCellIDsSync()
    }

    public func unlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            try openLocked().unlockedCellIds().map(\.uint64Value)
        }
    }

    // INVARIANT: Apple 5.1.3 — shareable hexes read strictly from main.sqlite, never from unlocked_hexes.sqlite or hk.sqlite.
    public func shareableUnlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.readShareableUnlockedCellIDs(at: paths.mainSqliteURL)
        }
    }

    public func verifiedPostcardUnlockedCellIDsSync() throws -> [UInt64] {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.readShareableUnlockedCellIDs(
                at: paths.mainSqliteURL, requireCompleteRead: true
            )
        }
    }

    // INVARIANT: Apple 5.1.3 — share-safe unlock timeline reads IosAtlasStorage.shareSafeUnlockedHexTimelineJson() strictly from main.sqlite.
    public func shareSafeHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        let raw = try lock.withLock {
            try openLocked().shareSafeUnlockedHexTimelineJson()
        }
        return try JSONDecoder()
            .decode([PersistedTimedHexUnlock.KmpWireDTO].self, from: Data(raw.utf8))
            .map { $0.toDomain(isSocialAndBackupEligible: true) }
            .sorted()
    }

    public func personalHexUnlockTimelineSync() throws -> [PersistedTimedHexUnlock] {
        let raw = try lock.withLock {
            try openLocked().personalUnlockedHexTimelineJson()
        }
        return try JSONDecoder()
            .decode([PersistedTimedHexUnlock.KmpWireDTO].self, from: Data(raw.utf8))
            .map { $0.toDomain(isSocialAndBackupEligible: false) }
            .sorted()
    }

    public func completedQuestsCountSync() throws -> Int {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.readCompletedQuestsCount(at: paths.mainSqliteURL)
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

    public func allRideSummariesSync() throws -> [PersistedRideSummary] {
        let raw = try lock.withLock {
            try openLocked().allRideSummariesJson()
        }
        return try JSONDecoder().decode([PersistedRideSummary].self, from: Data(raw.utf8))
    }

    public func smartGarageHealthKitMileageInputsSync(
        bikeId: String
    ) throws -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.readSmartGarageHealthKitMileageInputs(
                mainSqliteURL: paths.mainSqliteURL,
                healthKitSqliteURL: paths.healthKitSqliteURL,
                bikeId: bikeId
            )
        }
    }

    public func rideByIdSync(rideId: String) throws -> PersistedRideDetail? {
        try ensureOpenedIfNeeded()
        // Fast path: direct WAL read-only SQLite read eliminates KMP triple JSON round-trip and global write-lock contention.
        if let direct = try? SqliteAtlasMainStore.readRideDetailReadOnly(
            mainURL: paths.mainSqliteURL,
            hkURL: paths.healthKitSqliteURL,
            rideId: rideId
        ) {
            return direct
        }
        let raw = try lock.withLock {
            try openLocked().rideByIdJson(rideId: rideId)
        }
        guard let raw else { return nil }
        return try JSONDecoder().decode(PersistedRideDetail.KmpWireDTO.self, from: Data(raw.utf8)).toDomain()
    }

    @discardableResult
    public func updateRideMetadataSync(rideId: String, title: String?, bikeId: String?) throws -> Bool {
        let normalizedTitle = title?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty
        return try lock.withLock {
            try openLocked().updateRideMetadata(rideId: rideId, title: normalizedTitle, bikeId: bikeId)
        }
    }

    @discardableResult
    public func deleteRideSync(rideId: String) throws -> Bool {
        try lock.withLock {
            try openLocked().deleteRide(rideId: rideId)
        }
    }

    public func saveMainRideSync(record: AtlasMainRideRecord) throws {
        try saveMainRideSync(record: record, measureOpeningDelta: true)
    }

    public func saveMainRideSync(record: AtlasMainRideRecord, measureOpeningDelta: Bool) throws {
        let json = try record.encodeRideJSON()
        try lock.withLock {
            try openLocked().saveMainRide(json: json, measureOpeningDelta: measureOpeningDelta)
            _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.recalculateAndPersistBikeMileage(in: db)
            }
        }
    }

    func insertCheckedWalMainRide(_ record: AtlasMainRideRecord) throws -> Bool {
        let json = try record.encodeRideJSON()
        return try lock.withLock {
            try openLocked().insertCheckedWalMainRide(json: json)
        }
    }

    @discardableResult
    public func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String {
        let json = try record.encodeRideJSON()
        return try lock.withLock {
            let result = try openLocked().ingestMainRide(json: json)
            _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.recalculateAndPersistBikeMileage(in: db)
            }
            return result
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

    public func listBikesSync() throws -> [PersistedBike] {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.listBikes(from: db)
            }
        }
    }

    public func saveBikeSync(_ bike: PersistedBike) throws {
        try saveBikeSync(bike, initialChainKm: nil, initialPadsKm: nil)
    }

    public func saveBikeSync(_ bike: PersistedBike, initialChainKm: Double?, initialPadsKm: Double?) throws {
        try lock.withLock {
            _ = try openLocked()
            try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.saveBike(
                    bike,
                    into: db,
                    initialChainKm: initialChainKm,
                    initialPadsKm: initialPadsKm
                )
            }
        }
    }

    @discardableResult
    public func deleteBikeSync(bikeId: String) throws -> Bool {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.deleteBike(bikeId: bikeId, from: db)
            }
        }
    }

    public func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage] {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.listBikesWithMileage(from: db)
            }
        }
    }

    public func listMaintenanceSchedulesSync(bikeId: String? = nil) throws -> [PersistedMaintenanceSchedule] {
        try lock.withLock {
            let handle = try openLocked()
            let raw: String
            if let bikeId {
                raw = try handle.maintenanceSchedulesForBikeJson(bikeId: bikeId)
            } else {
                raw = try handle.maintenanceSchedulesJson()
            }
            return try JSONDecoder().decode([PersistedMaintenanceSchedule].self, from: Data(raw.utf8))
        }
    }

    public func saveMaintenanceScheduleSync(_ schedule: PersistedMaintenanceSchedule) throws {
        let data = try JSONEncoder().encode(schedule)
        let json = String(decoding: data, as: UTF8.self)
        try lock.withLock {
            try openLocked().saveMaintenanceSchedule(json: json)
        }
    }

    @discardableResult
    public func deleteMaintenanceScheduleSync(scheduleId: String) throws -> Bool {
        try lock.withLock {
            try openLocked().deleteMaintenanceSchedule(scheduleId: scheduleId)
        }
    }

    public func upsertMaintenanceScheduleMetaSync(_ meta: PersistedMaintenanceScheduleMeta) throws {
        let data = try JSONEncoder().encode(meta)
        let json = String(decoding: data, as: UTF8.self)
        try lock.withLock {
            try openLocked().upsertMaintenanceScheduleMetaJson(json: json)
        }
    }

    public func listMaintenanceScheduleMetaSync(bikeId: String? = nil) throws -> [PersistedMaintenanceScheduleMeta] {
        try lock.withLock {
            let handle = try openLocked()
            if let bikeId {
                let raw = try handle.maintenanceScheduleMetaForBikeJson(bikeId: bikeId)
                return try JSONDecoder().decode([PersistedMaintenanceScheduleMeta].self, from: Data(raw.utf8))
            }
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.listMaintenanceScheduleMeta(from: db, bikeId: nil)
            }
        }
    }

    public func stampMaintenanceAlertCycleTokensSync(_ tokensByScheduleId: [String: String]) throws {
        guard !tokensByScheduleId.isEmpty else { return }
        try lock.withLock {
            try openLocked().stampMaintenanceAlertCycleTokens(tokensByScheduleId: tokensByScheduleId)
        }
    }

    @discardableResult
    public func recordMaintenanceServiceAndHistorySync(
        entry: PersistedMaintenanceHistoryEntry,
        newAlertCycleToken: String?
    ) throws -> PersistedMaintenanceHistoryEntry {
        guard let scheduleId = entry.scheduleId else {
            throw CocoaError(.validationInvalidDate)
        }
        return try lock.withLock {
            let saved = try openLocked().recordMaintenanceServiceAndHistory(
                historyEntryId: entry.id,
                bikeId: entry.bikeId,
                scheduleId: scheduleId,
                componentName: entry.componentName,
                presetKind: entry.presetKind,
                actionLabel: entry.actionLabel,
                servicedAtMs: entry.servicedAtMs,
                backupEligibleOdometerMeters: entry.odometerMeters,
                notes: entry.notes,
                newAlertCycleToken: newAlertCycleToken
            )
            _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.reconcileRestoredBikeGarageColumns(in: db)
            }
            return PersistedMaintenanceHistoryEntry(
                id: saved.id,
                bikeId: saved.bikeId,
                scheduleId: saved.scheduleId,
                componentName: saved.componentName,
                presetKind: saved.presetKind,
                actionLabel: saved.actionLabel,
                servicedAtMs: saved.servicedAtMs,
                odometerMeters: saved.odometerMeters,
                notes: saved.notes
            )
        }
    }

    @discardableResult
    public func undoMaintenanceServiceSync(_ undoState: MaintenanceServiceUndoState) throws -> Bool {
        try lock.withLock {
            let restored = try openLocked().undoMaintenanceService(
                historyEntryId: undoState.historyEntryId,
                scheduleId: undoState.scheduleId,
                previousServicedAtMs: undoState.previousServicedAtMs.map(KotlinLong.init(value:)),
                previousServicedOdometerMeters: undoState.previousServicedOdometerMeters,
                previousAlertCycleToken: undoState.previousAlertCycleToken
            )
            if restored {
                _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                    try SqliteAtlasMainStore.reconcileRestoredBikeGarageColumns(in: db)
                }
            }
            return restored
        }
    }

    public func listMaintenanceHistorySync(bikeId: String? = nil) throws -> [PersistedMaintenanceHistoryEntry] {
        try lock.withLock {
            let handle = try openLocked()
            if let bikeId {
                let raw = try handle.maintenanceHistoryForBikeJson(bikeId: bikeId)
                return try JSONDecoder().decode([PersistedMaintenanceHistoryEntry].self, from: Data(raw.utf8))
            }
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.listMaintenanceHistory(from: db, bikeId: nil)
            }
        }
    }

    @discardableResult
    public func updateMaintenanceHistoryNoteSync(entryId: String, notes: String?) throws -> Bool {
        try lock.withLock {
            try openLocked().updateMaintenanceHistoryNotes(entryId: entryId, notes: notes)
        }
    }

    @discardableResult
    public func deleteMaintenanceHistoryEntrySync(entryId: String) throws -> Bool {
        try lock.withLock {
            try openLocked().deleteMaintenanceHistoryEntry(entryId: entryId)
        }
    }

    public func saveSavedRouteSync(_ record: SavedRouteRecord, originSource: String = "NATIVE_GPS") throws {
        try lock.withLock {
            _ = try openLocked()
            try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.saveSavedRoute(record, originSource: originSource, into: db)
            }
        }
    }

    public func listSavedRoutesSync(regionPackId: String? = nil) throws -> [SavedRouteRecord] {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.listSavedRoutes(from: db, regionPackId: regionPackId)
            }
        }
    }

    public func getSavedRouteSync(id: String) throws -> SavedRouteRecord? {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.getSavedRoute(id: id, from: db)
            }
        }
    }

    @discardableResult
    public func setSavedRouteFavoriteSync(id: String, isFavorite: Bool) throws -> Bool {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.setSavedRouteFavorite(id: id, isFavorite: isFavorite, in: db)
            }
        }
    }

    @discardableResult
    public func touchSavedRouteUsedSync(id: String, usedAtMs: Int64) throws -> Bool {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.touchSavedRouteUsed(id: id, usedAtMs: usedAtMs, in: db)
            }
        }
    }

    @discardableResult
    public func renameSavedRouteSync(id: String, title: String) throws -> Bool {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.renameSavedRoute(id: id, title: title, in: db)
            }
        }
    }

    @discardableResult
    public func deleteSavedRouteSync(id: String) throws -> Bool {
        try lock.withLock {
            _ = try openLocked()
            return try SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.deleteSavedRoute(id: id, from: db)
            }
        }
    }

    public func loadRideSilhouettesSync() throws -> [String: [NormalizedSilhouettePoint]] {
        try ensureOpenedIfNeeded()
        // INVARIANT: Dedicated SQLITE_OPEN_READONLY connection outside `lock` so silhouette decoding never blocks `rideByIdSync`.
        return SqliteAtlasMainStore.loadRideSilhouettesReadOnly(
            mainURL: paths.mainSqliteURL,
            hkURL: paths.healthKitSqliteURL,
            cache: silhouetteCache
        )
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
            let handle = try openLocked()
            _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                _ = try SqliteAtlasMainStore.listBikes(from: db)
                try SqliteAtlasMainStore.recalculateAndPersistBikeMileage(in: db)
            }
            return try handle.exportAtlasEntries(exportedAtMs: Int64(Date().timeIntervalSince1970 * 1000))
        }
    }

    public func restoreAtlasEntries(_ entries: [String: String], into mainDatabase: URL) async throws -> Int {
        guard mainDatabase.standardizedFileURL == paths.mainSqliteURL else { throw CocoaError(.fileWriteNoPermission) }
        return try lock.withLock {
            let restored = Int(try openLocked().restoreAtlasEntries(entries: entries))
            _ = try? SqliteAtlasMainStore.withReadWriteDatabase(at: paths.mainSqliteURL) { db in
                try SqliteAtlasMainStore.reconcileRestoredBikeGarageColumns(in: db)
                _ = try SqliteAtlasMainStore.recalculateAndPersistBikeMileage(in: db)
            }
            return restored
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
        value.observeConfirmedRideProgress(observer: confirmedProgressObserver)
        if let confirmedProgressRiderId {
            try? value.refreshConfirmedRideProgress(riderId: confirmedProgressRiderId)
        }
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

private extension String {
    var nilIfEmpty: String? {
        isEmpty ? nil : self
    }
}
