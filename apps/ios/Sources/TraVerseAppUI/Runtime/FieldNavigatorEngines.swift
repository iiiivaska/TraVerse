import Foundation
import TraVerseAppCore

// MARK: - Polyline6 Codec (Valhalla / Saved Routes Storage v3)

public enum Polyline6Codec {
    private static let scale: Double = 1_000_000.0

    public static func encode(_ points: [RedactedGeoPoint]) -> String {
        guard !points.isEmpty else { return "" }
        var output = ""
        output.reserveCapacity(points.count * 6)
        var prevLat: Int64 = 0
        var prevLon: Int64 = 0

        for pt in points where pt.latDeg.isFinite && pt.lonDeg.isFinite {
            let latE6 = Int64((pt.latDeg * scale).rounded())
            let lonE6 = Int64((pt.lonDeg * scale).rounded())
            encodeSigned(latE6 - prevLat, into: &output)
            encodeSigned(lonE6 - prevLon, into: &output)
            prevLat = latE6
            prevLon = lonE6
        }
        return output
    }

    public static func decode(_ encoded: String) -> [RedactedGeoPoint] {
        let bytes = Array(encoded.utf8)
        guard !bytes.isEmpty else { return [] }
        var result: [RedactedGeoPoint] = []
        var index = 0
        var lat: Int64 = 0
        var lon: Int64 = 0

        while index < bytes.count {
            guard let dLat = decodeSigned(bytes, index: &index),
                  let dLon = decodeSigned(bytes, index: &index) else {
                break
            }
            lat += dLat
            lon += dLon
            let latDeg = Double(lat) / scale
            let lonDeg = Double(lon) / scale
            if (-90.0...90.0).contains(latDeg) && (-180.0...180.0).contains(lonDeg) {
                result.append(RedactedGeoPoint(latDeg: latDeg, lonDeg: lonDeg))
            }
        }
        return result
    }

    private static func encodeSigned(_ value: Int64, into out: inout String) {
        var v = value < 0 ? ~(value << 1) : (value << 1)
        while v >= 0x20 {
            let chunk = UInt32((0x20 | (v & 0x1F)) + 63)
            if let scalar = UnicodeScalar(chunk) {
                out.unicodeScalars.append(scalar)
            }
            v >>= 5
        }
        if let scalar = UnicodeScalar(UInt32(v + 63)) {
            out.unicodeScalars.append(scalar)
        }
    }

    private static func decodeSigned(_ bytes: [UInt8], index: inout Int) -> Int64? {
        var result: Int64 = 0
        var shift: Int64 = 0
        while index < bytes.count {
            let raw = Int64(bytes[index]) - 63
            index += 1
            guard raw >= 0 else { return nil }
            result |= (raw & 0x1F) << shift
            shift += 5
            if raw < 0x20 {
                return (result & 1) != 0 ? ~(result >> 1) : (result >> 1)
            }
            if shift > 60 { return nil }
        }
        return nil
    }
}

// MARK: - Saved Route Record (SQLite v3 saved_routes, strict Apple 5.1.3 isolation)

public struct SavedRouteRecord: Codable, Equatable, Hashable, Identifiable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let sourceUserPlanned = "USER_PLANNED"
    public static let sourceGpxImport = "GPX_IMPORT"
    public static let sourceRideRepeat = "RIDE_REPEAT"
    public static let sourceSmartLoop = "SMART_LOOP"
    public static let forbiddenHealthKitSource = "APPLE_HEALTHKIT"

    public let id: String
    public let title: String
    public let regionPackId: String
    public let encodedPolyline6: String
    public let waypointsJson: String
    public let distanceMeters: Double
    public let elevationGainMeters: Double
    public let estimatedMinutes: Int
    public let bikeProfile: String
    public let roadPreference: String
    public let routeOptimization: String
    public let isLoop: Bool
    public let isFavorite: Bool
    public let sourceKind: String
    public let createdAtMs: Int64
    public let lastUsedAtMs: Int64

    // INVARIANT: ADR-006 §5.2 — never leak route titles, polylines, or waypoints into logs/breadcrumbs.
    public var description: String { "SavedRouteRecord(<redacted>)" }
    public var debugDescription: String { "SavedRouteRecord(<redacted>)" }

    public var distanceKm: Double { max(0.0, distanceMeters) / 1_000.0 }

    public static func isForbiddenHealthKitSource(_ raw: String) -> Bool {
        let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        return normalized == forbiddenHealthKitSource
            || normalized == "HEALTHKIT"
            || normalized.contains("HEALTHKIT")
    }

    public init(
        id: String = TraVerseUuidV7Generator.generate(),
        title: String,
        regionPackId: String,
        encodedPolyline6: String,
        waypointsJson: String,
        distanceMeters: Double,
        elevationGainMeters: Double,
        estimatedMinutes: Int,
        bikeProfile: String,
        roadPreference: String,
        routeOptimization: String,
        isLoop: Bool = false,
        isFavorite: Bool = false,
        sourceKind: String = SavedRouteRecord.sourceUserPlanned,
        createdAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0),
        lastUsedAtMs: Int64? = nil
    ) throws {
        let trimmedId = id.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedPack = regionPackId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSource = sourceKind.trimmingCharacters(in: .whitespacesAndNewlines)
        // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT rides MUST NEVER be stored in main.sqlite saved_routes.
        guard !Self.isForbiddenHealthKitSource(trimmedSource) else {
            throw CocoaError(.fileWriteNoPermission)
        }
        guard !trimmedId.isEmpty,
              !trimmedTitle.isEmpty,
              !trimmedPack.isEmpty,
              !encodedPolyline6.isEmpty,
              !waypointsJson.isEmpty,
              distanceMeters.isFinite, distanceMeters >= 0.0,
              elevationGainMeters.isFinite, elevationGainMeters >= 0.0 else {
            throw CocoaError(.validationInvalidDate)
        }
        self.id = trimmedId
        self.title = trimmedTitle
        self.regionPackId = trimmedPack
        self.encodedPolyline6 = encodedPolyline6
        self.waypointsJson = waypointsJson
        self.distanceMeters = distanceMeters
        self.elevationGainMeters = elevationGainMeters
        self.estimatedMinutes = max(0, estimatedMinutes)
        self.bikeProfile = bikeProfile.isEmpty ? "CITY" : bikeProfile
        self.roadPreference = roadPreference.isEmpty ? "BIKE_PATHS_QUIET" : roadPreference
        self.routeOptimization = routeOptimization.isEmpty ? "FASTEST" : routeOptimization
        self.isLoop = isLoop
        self.isFavorite = isFavorite
        self.sourceKind = trimmedSource.isEmpty ? Self.sourceUserPlanned : trimmedSource
        self.createdAtMs = max(0, createdAtMs)
        self.lastUsedAtMs = max(0, lastUsedAtMs ?? createdAtMs)
    }

    public func decodedRoutePoints() -> [RedactedGeoPoint] {
        Polyline6Codec.decode(encodedPolyline6)
    }

    public func decodedWaypoints() -> [RedactedGeoPoint] {
        struct RawCoord: Decodable { let lat: Double; let lon: Double }
        guard let data = waypointsJson.data(using: .utf8),
              let parsed = try? JSONDecoder().decode([RawCoord].self, from: data) else {
            return []
        }
        return parsed.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
    }

    public static func encodeWaypointsJson(_ points: [RedactedGeoPoint]) -> String {
        struct RawCoord: Encodable { let lat: Double; let lon: Double }
        let items = points.map { RawCoord(lat: $0.latDeg, lon: $0.lonDeg) }
        guard let data = try? JSONEncoder().encode(items),
              let str = String(data: data, encoding: .utf8) else {
            return "[]"
        }
        return str
    }
}

// MARK: - 100% Offline PMTiles MVT Gazetteer (`gazetteer_v1.bin` TVGZ v1)

public enum GazetteerKind: UInt8, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case placeCity = 1
    case placeDistrict = 2
    case park = 3
    case water = 4
    case street = 5

    public var labelRu: String {
        switch self {
        case .placeCity: return "Город"
        case .placeDistrict: return "Район"
        case .park: return "Парк"
        case .water: return "Вода"
        case .street: return "Улица"
        }
    }
}

public struct GazetteerEntry: Equatable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let kind: GazetteerKind
    public let coordinate: RedactedGeoPoint
    public let nameRu: String
    public let nameAlt: String?
    public let regionLabel: String?
    public let packId: String?

    public init(
        kind: GazetteerKind,
        coordinate: RedactedGeoPoint,
        nameRu: String,
        nameAlt: String? = nil,
        regionLabel: String? = nil,
        packId: String? = nil
    ) {
        self.kind = kind
        self.coordinate = coordinate
        self.nameRu = nameRu
        self.nameAlt = nameAlt
        self.regionLabel = regionLabel
        self.packId = packId
        let latPart: String = coordinate.latDeg.isFinite
            ? String(Int((min(max(coordinate.latDeg, -90.0), 90.0) * 1_000_000.0).rounded()))
            : "invalid"
        let lonPart: String = coordinate.lonDeg.isFinite
            ? String(Int((min(max(coordinate.lonDeg, -180.0), 180.0) * 1_000_000.0).rounded()))
            : "invalid"
        self.id = "\(kind.rawValue)-\(latPart)-\(lonPart)-\(nameRu)"
    }

    // INVARIANT: ADR-006 §5.2 — never leak place names or coordinates into logs/breadcrumbs.
    public var description: String { "GazetteerEntry(<redacted>)" }
    public var debugDescription: String { "GazetteerEntry(<redacted>)" }
}

public struct GazetteerSearchResult: Equatable, Sendable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public var id: String { entry.id }
    public let entry: GazetteerEntry
    public let score: Double
    public let distanceFromCameraMeters: Double?
    public let isExplored: Bool?

    public var packId: String? { entry.packId }
    public var regionLabel: String? { entry.regionLabel }

    public init(
        entry: GazetteerEntry,
        score: Double,
        distanceFromCameraMeters: Double?,
        isExplored: Bool? = nil
    ) {
        self.entry = entry
        self.score = score
        self.distanceFromCameraMeters = distanceFromCameraMeters
        self.isExplored = isExplored
    }

    public var description: String { "GazetteerSearchResult(<redacted>)" }
    public var debugDescription: String { "GazetteerSearchResult(<redacted>)" }
}

public enum GazetteerParseError: Error, Equatable, Sendable {
    case truncatedHeader
    case invalidMagic
    case unsupportedVersion
    case tooManyEntries
    case truncatedPayload
    case invalidKind
    case invalidCoordinate
}

public enum OfflineGazetteerParser {
    public static let headerSizeBytes = 12
    public static let minEntrySizeBytes = 14
    public static let formatVersion: UInt16 = 1
    public static let maxEntries: Int = 250_000

    public static func parse(
        _ data: Data,
        packId: String? = nil,
        regionLabel: String? = nil
    ) throws -> [GazetteerEntry] {
        guard data.count >= headerSizeBytes else { throw GazetteerParseError.truncatedHeader }
        return try data.withUnsafeBytes { raw -> [GazetteerEntry] in
            let bytes = raw.bindMemory(to: UInt8.self)
            guard bytes[0] == 0x54, bytes[1] == 0x56, bytes[2] == 0x47, bytes[3] == 0x5A else {
                throw GazetteerParseError.invalidMagic
            }
            let version = UInt16(bytes[4]) | (UInt16(bytes[5]) << 8)
            guard version == formatVersion else { throw GazetteerParseError.unsupportedVersion }
            let count = UInt32(bytes[8])
                | (UInt32(bytes[9]) << 8)
                | (UInt32(bytes[10]) << 16)
                | (UInt32(bytes[11]) << 24)
            guard Int(count) <= maxEntries else { throw GazetteerParseError.tooManyEntries }
            let remaining = data.count - headerSizeBytes
            guard Int(count) * minEntrySizeBytes <= remaining else {
                throw GazetteerParseError.truncatedPayload
            }

            var entries: [GazetteerEntry] = []
            entries.reserveCapacity(Int(count))
            var offset = headerSizeBytes

            for _ in 0..<Int(count) {
                guard offset + minEntrySizeBytes <= data.count else {
                    throw GazetteerParseError.truncatedPayload
                }
                guard let kind = GazetteerKind(rawValue: bytes[offset]) else {
                    throw GazetteerParseError.invalidKind
                }
                let latE6 = readInt32Le(bytes, offset: offset + 2)
                let lonE6 = readInt32Le(bytes, offset: offset + 6)
                let latDeg = Double(latE6) / 1_000_000.0
                let lonDeg = Double(lonE6) / 1_000_000.0
                guard (-90.0...90.0).contains(latDeg), (-180.0...180.0).contains(lonDeg) else {
                    throw GazetteerParseError.invalidCoordinate
                }
                let ruLen = Int(UInt16(bytes[offset + 10]) | (UInt16(bytes[offset + 11]) << 8))
                offset += 12
                guard offset + ruLen + 2 <= data.count else {
                    throw GazetteerParseError.truncatedPayload
                }
                let nameRu = ruLen > 0
                    ? String(decoding: UnsafeBufferPointer(start: bytes.baseAddress! + offset, count: ruLen), as: UTF8.self)
                    : ""
                offset += ruLen
                let altLen = Int(UInt16(bytes[offset]) | (UInt16(bytes[offset + 1]) << 8))
                offset += 2
                guard offset + altLen <= data.count else {
                    throw GazetteerParseError.truncatedPayload
                }
                let nameAlt: String? = altLen > 0
                    ? String(decoding: UnsafeBufferPointer(start: bytes.baseAddress! + offset, count: altLen), as: UTF8.self)
                    : nil
                offset += altLen

                entries.append(
                    GazetteerEntry(
                        kind: kind,
                        coordinate: RedactedGeoPoint(latDeg: latDeg, lonDeg: lonDeg),
                        nameRu: nameRu,
                        nameAlt: nameAlt,
                        regionLabel: regionLabel,
                        packId: packId
                    )
                )
            }
            return entries
        }
    }

    public static func encode(_ entries: [GazetteerEntry]) -> Data {
        let validEntries = entries.filter { $0.coordinate.latDeg.isFinite && $0.coordinate.lonDeg.isFinite }
        var out = Data()
        out.reserveCapacity(headerSizeBytes + validEntries.count * 32)
        out.append(contentsOf: [0x54, 0x56, 0x47, 0x5A]) // TVGZ
        appendUInt16Le(formatVersion, to: &out)
        appendUInt16Le(0, to: &out)
        appendUInt32Le(UInt32(validEntries.count), to: &out)

        for entry in validEntries {
            let ruBytes = Array(entry.nameRu.utf8)
            let altBytes = Array((entry.nameAlt ?? "").utf8)
            out.append(entry.kind.rawValue)
            out.append(0)
            let clampedLat = min(max(entry.coordinate.latDeg, -90.0), 90.0)
            let clampedLon = min(max(entry.coordinate.lonDeg, -180.0), 180.0)
            appendInt32Le(Int32((clampedLat * 1_000_000.0).rounded()), to: &out)
            appendInt32Le(Int32((clampedLon * 1_000_000.0).rounded()), to: &out)
            appendUInt16Le(UInt16(min(ruBytes.count, Int(UInt16.max))), to: &out)
            out.append(contentsOf: ruBytes.prefix(Int(UInt16.max)))
            appendUInt16Le(UInt16(min(altBytes.count, Int(UInt16.max))), to: &out)
            out.append(contentsOf: altBytes.prefix(Int(UInt16.max)))
        }
        return out
    }

    private static func readInt32Le(_ bytes: UnsafeBufferPointer<UInt8>, offset: Int) -> Int32 {
        let raw = UInt32(bytes[offset])
            | (UInt32(bytes[offset + 1]) << 8)
            | (UInt32(bytes[offset + 2]) << 16)
            | (UInt32(bytes[offset + 3]) << 24)
        return Int32(bitPattern: raw)
    }

    private static func appendUInt16Le(_ value: UInt16, to data: inout Data) {
        data.append(UInt8(value & 0xFF))
        data.append(UInt8((value >> 8) & 0xFF))
    }

    private static func appendUInt32Le(_ value: UInt32, to data: inout Data) {
        data.append(UInt8(value & 0xFF))
        data.append(UInt8((value >> 8) & 0xFF))
        data.append(UInt8((value >> 16) & 0xFF))
        data.append(UInt8((value >> 24) & 0xFF))
    }

    private static func appendInt32Le(_ value: Int32, to data: inout Data) {
        appendUInt32Le(UInt32(bitPattern: value), to: &data)
    }
}

public final class OfflineGazetteerSearchEngine: @unchecked Sendable {
    public static let defaultMaxResults = 20
    private static let shortQueryMaxLen = 4
    private static let scoreExactMatch = 1_000.0
    private static let scorePrefixMatch = 800.0
    private static let scoreWordPrefixMatch = 600.0
    private static let scoreSubstringMatch = 350.0
    private static let primaryRuTieBonus = 5.0
    private static let proximityMaxBonus = 50.0
    private static let proximityHalfDecayMeters = 2_000.0
    private static let metersPerDegLat = 111_320.0

    private let entries: [GazetteerEntry]
    private let normRu: [String]
    private let normAlt: [String]
    private let lats: [Double]
    private let lons: [Double]
    private let kinds: [UInt8]

    public var entryCount: Int { entries.count }

    public func macroPlaceEntries() -> [GazetteerEntry] {
        entries.filter { $0.kind == .placeCity || $0.kind == .placeDistrict }
    }

    public init(entries: [GazetteerEntry] = []) {
        self.entries = entries
        self.normRu = entries.map { Self.normalize($0.nameRu) }
        self.normAlt = entries.map { $0.nameAlt.map(Self.normalize) ?? "" }
        self.lats = entries.map { $0.coordinate.latDeg }
        self.lons = entries.map { $0.coordinate.lonDeg }
        self.kinds = entries.map { $0.kind.rawValue }
    }

    public convenience init(binaryData: Data) {
        let parsed = (try? OfflineGazetteerParser.parse(binaryData)) ?? []
        self.init(entries: parsed)
    }

    public func search(
        query: String,
        cameraCenter: RedactedGeoPoint? = nil,
        limit: Int = defaultMaxResults,
        exploredResolver: ((RedactedGeoPoint) -> Bool?)? = nil
    ) -> [GazetteerSearchResult] {
        let normQuery = Self.normalize(query)
        guard !normQuery.isEmpty, !entries.isEmpty else { return [] }
        let maxResults = min(max(limit, 1), Self.defaultMaxResults)
        let isShort = normQuery.count <= Self.shortQueryMaxLen
        let validCamera: RedactedGeoPoint? = cameraCenter.flatMap {
            ($0.latDeg.isFinite && $0.lonDeg.isFinite) ? $0 : nil
        }
        let camLat = validCamera?.latDeg ?? 0.0
        let camLon = validCamera?.lonDeg ?? 0.0
        let metersPerDegLon = validCamera != nil
            ? Self.metersPerDegLat * max(1e-6, cos(camLat * .pi / 180.0))
            : 0.0

        var topIndices = [Int](repeating: 0, count: maxResults)
        var topScores = [Double](repeating: 0.0, count: maxResults)
        var topCount = 0

        for i in entries.indices {
            let ruScore = Self.matchTextScore(normalizedName: normRu[i], normalizedQuery: normQuery)
            let altName = normAlt[i]
            let altScore = altName.isEmpty ? 0.0 : Self.matchTextScore(normalizedName: altName, normalizedQuery: normQuery)
            let textScore: Double
            if ruScore >= altScore {
                textScore = ruScore > 0 ? ruScore + Self.primaryRuTieBonus : 0.0
            } else {
                textScore = altScore
            }
            if textScore <= 0 { continue }

            let boost = Self.categoryBoost(kindCode: kinds[i], isShortQuery: isShort)
            let proximity: Double
            if validCamera != nil && lats[i].isFinite && lons[i].isFinite {
                let dy = (lats[i] - camLat) * Self.metersPerDegLat
                var dLon = lons[i] - camLon
                if dLon > 180.0 { dLon -= 360.0 } else if dLon < -180.0 { dLon += 360.0 }
                let dx = dLon * metersPerDegLon
                let dist = sqrt(dx * dx + dy * dy)
                proximity = (dist.isFinite && dist >= 0.0)
                    ? Self.proximityMaxBonus / (1.0 + dist / Self.proximityHalfDecayMeters)
                    : 0.0
            } else {
                proximity = 0.0
            }

            let total = textScore + boost + proximity
            guard total.isFinite else { continue }
            if topCount < maxResults || total > topScores[topCount - 1] {
                var pos = topCount < maxResults ? topCount : (maxResults - 1)
                if topCount < maxResults { topCount += 1 }
                while pos > 0 && total > topScores[pos - 1] {
                    topScores[pos] = topScores[pos - 1]
                    topIndices[pos] = topIndices[pos - 1]
                    pos -= 1
                }
                topScores[pos] = total
                topIndices[pos] = i
            }
        }

        guard topCount > 0 else { return [] }
        var results: [GazetteerSearchResult] = []
        results.reserveCapacity(topCount)
        for k in 0..<topCount {
            let entry = entries[topIndices[k]]
            let exactDist: Double? = validCamera.flatMap { cam in
                guard entry.coordinate.latDeg.isFinite, entry.coordinate.lonDeg.isFinite else { return nil }
                let d = LiveLocationFixFilter.haversineMeters(
                    lat1: cam.latDeg, lon1: cam.lonDeg,
                    lat2: entry.coordinate.latDeg, lon2: entry.coordinate.lonDeg
                )
                return d.isFinite ? d : nil
            }
            results.append(
                GazetteerSearchResult(
                    entry: entry,
                    score: topScores[k],
                    distanceFromCameraMeters: exactDist,
                    isExplored: exploredResolver?(entry.coordinate)
                )
            )
        }
        return results
    }

    public static func normalize(_ raw: String) -> String {
        guard !raw.isEmpty else { return "" }
        var out = ""
        out.reserveCapacity(raw.count)
        var lastWasSpace = true
        for scalar in raw.unicodeScalars {
            if let mapped = normalizeScalar(scalar) {
                out.unicodeScalars.append(mapped)
                lastWasSpace = false
            } else if !lastWasSpace {
                out.append(" ")
                lastWasSpace = true
            }
        }
        if out.last == " " {
            out.removeLast()
        }
        return out
    }

    private static func normalizeScalar(_ scalar: UnicodeScalar) -> UnicodeScalar? {
        let v = scalar.value
        if (0x61...0x7A).contains(v) || (0x30...0x39).contains(v) { return scalar }
        if (0x41...0x5A).contains(v) { return UnicodeScalar(v + 32) }
        // Cyrillic ё (0x0451) / Ё (0x0401) -> е (0x0435)
        if v == 0x0451 || v == 0x0401 { return UnicodeScalar(0x0435) }
        if (0x0430...0x044F).contains(v) { return scalar }
        if (0x0410...0x042F).contains(v) { return UnicodeScalar(v + 32) }
        if CharacterSet.alphanumerics.contains(scalar) {
            return String(scalar).lowercased().unicodeScalars.first
        }
        return nil
    }

    private static func matchTextScore(normalizedName: String, normalizedQuery: String) -> Double {
        guard !normalizedName.isEmpty, let range = normalizedName.range(of: normalizedQuery) else {
            return 0.0
        }
        if range.lowerBound == normalizedName.startIndex {
            return range.upperBound == normalizedName.endIndex ? scoreExactMatch : scorePrefixMatch
        }
        let prevIdx = normalizedName.index(before: range.lowerBound)
        if normalizedName[prevIdx] == " " {
            return scoreWordPrefixMatch
        }
        return scoreSubstringMatch
    }

    private static func categoryBoost(kindCode: UInt8, isShortQuery: Bool) -> Double {
        if isShortQuery {
            switch kindCode {
            case 1: return 120.0
            case 2: return 100.0
            case 3: return 90.0
            case 4: return 40.0
            default: return 0.0
            }
        }
        switch kindCode {
        case 1: return 40.0
        case 2: return 35.0
        case 3: return 30.0
        case 4: return 15.0
        default: return 0.0
        }
    }
}

public struct PackGazetteerSource: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let packId: String
    public let regionLabel: String
    public let bbox: RegionPackCatalogBBox
    public let entries: [GazetteerEntry]

    public init(
        packId: String,
        regionLabel: String,
        bbox: RegionPackCatalogBBox,
        entries: [GazetteerEntry]
    ) {
        self.packId = packId
        self.regionLabel = regionLabel
        self.bbox = bbox
        self.entries = entries
    }

    // INVARIANT: ADR-006 §5.2 — never leak pack labels, bounding boxes, or street/place entries in logs.
    public var description: String { "PackGazetteerSource(<redacted>)" }
    public var debugDescription: String { "PackGazetteerSource(<redacted>)" }
}

public enum IosMultiPackGazetteer {
    public static let maxLocalPacks: Int = 4

    public static func isGlobalTierKind(_ kind: GazetteerKind) -> Bool {
        kind == .placeCity || kind == .placeDistrict
    }

    public static func dedupKey(for entry: GazetteerEntry) -> String {
        let normName = OfflineGazetteerSearchEngine.normalize(entry.nameRu)
        let latBucket: String = entry.coordinate.latDeg.isFinite
            ? String(Int((min(max(entry.coordinate.latDeg, -90.0), 90.0) * 10_000.0).rounded()))
            : "invalid"
        let lonBucket: String = entry.coordinate.lonDeg.isFinite
            ? String(Int((min(max(entry.coordinate.lonDeg, -180.0), 180.0) * 10_000.0).rounded()))
            : "invalid"
        return "\(entry.kind.rawValue)|\(normName)|\(latBucket)|\(lonBucket)"
    }

    private static func isFiniteBBox(_ bbox: RegionPackCatalogBBox) -> Bool {
        bbox.minLat.isFinite && bbox.maxLat.isFinite && bbox.minLon.isFinite && bbox.maxLon.isFinite
    }

    private static func safeBBoxArea(_ bbox: RegionPackCatalogBBox) -> Double {
        guard isFiniteBBox(bbox) else { return Double.greatestFiniteMagnitude }
        let area = RegionPackCatalogSelector.bboxArea(of: bbox)
        return area.isFinite ? area : Double.greatestFiniteMagnitude
    }

    public static func distanceToBBoxMeters(point: RedactedGeoPoint, bbox: RegionPackCatalogBBox) -> Double {
        guard point.latDeg.isFinite, point.lonDeg.isFinite, isFiniteBBox(bbox) else {
            return Double.greatestFiniteMagnitude
        }
        if RegionPackCatalogSelector.contains(point: point, bbox: bbox) {
            return 0.0
        }
        let clampedLat = min(max(point.latDeg, bbox.minLat), bbox.maxLat)
        let clampedLon = min(max(point.lonDeg, bbox.minLon), bbox.maxLon)
        let dist = LiveLocationFixFilter.haversineMeters(
            lat1: point.latDeg, lon1: point.lonDeg,
            lat2: clampedLat, lon2: clampedLon
        )
        return dist.isFinite ? dist : Double.greatestFiniteMagnitude
    }

    public static func orderPacks(
        _ packs: [PackGazetteerSource],
        relativeTo cameraCenter: RedactedGeoPoint?
    ) -> [PackGazetteerSource] {
        let validCam: RedactedGeoPoint? = cameraCenter.flatMap {
            ($0.latDeg.isFinite && $0.lonDeg.isFinite) ? $0 : nil
        }
        guard let cam = validCam else {
            let keyed = packs.map { (pack: $0, area: safeBBoxArea($0.bbox)) }
            return keyed.sorted { lhs, rhs in
                if lhs.area != rhs.area { return lhs.area < rhs.area }
                return lhs.pack.packId < rhs.pack.packId
            }.map(\.pack)
        }
        let keyed = packs.map { pack -> (pack: PackGazetteerSource, dist: Double, area: Double, centerDist: Double) in
            let dist = distanceToBBoxMeters(point: cam, bbox: pack.bbox)
            let area = safeBBoxArea(pack.bbox)
            let centerDist: Double
            if isFiniteBBox(pack.bbox) {
                let rawCenter = LiveLocationFixFilter.haversineMeters(
                    lat1: cam.latDeg, lon1: cam.lonDeg,
                    lat2: (pack.bbox.minLat + pack.bbox.maxLat) * 0.5,
                    lon2: (pack.bbox.minLon + pack.bbox.maxLon) * 0.5
                )
                centerDist = rawCenter.isFinite ? rawCenter : Double.greatestFiniteMagnitude
            } else {
                centerDist = Double.greatestFiniteMagnitude
            }
            return (pack: pack, dist: dist, area: area, centerDist: centerDist)
        }
        return keyed.sorted { lhs, rhs in
            if lhs.dist != rhs.dist { return lhs.dist < rhs.dist }
            if lhs.area != rhs.area { return lhs.area < rhs.area }
            if lhs.centerDist != rhs.centerDist { return lhs.centerDist < rhs.centerDist }
            return lhs.pack.packId < rhs.pack.packId
        }.map(\.pack)
    }

    public static func selectNearestPackIds(
        _ packs: [PackGazetteerSource],
        cameraCenter: RedactedGeoPoint?,
        maxLocalPacks: Int = maxLocalPacks
    ) -> [String] {
        guard !packs.isEmpty, maxLocalPacks > 0 else { return [] }
        return orderPacks(packs, relativeTo: cameraCenter)
            .prefix(maxLocalPacks)
            .map(\.packId)
    }

    public static func mergeEntries(
        packs: [PackGazetteerSource],
        cameraCenter: RedactedGeoPoint? = nil,
        maxLocalPacks: Int = maxLocalPacks
    ) -> [GazetteerEntry] {
        guard !packs.isEmpty else { return [] }
        let ordered = orderPacks(packs, relativeTo: cameraCenter)
        let localPackIds = Set(ordered.prefix(max(0, maxLocalPacks)).map(\.packId))

        var merged: [GazetteerEntry] = []
        var seenKeys = Set<String>()

        for source in ordered {
            let includeLocalTier = localPackIds.contains(source.packId)
            for rawEntry in source.entries {
                let isGlobal = isGlobalTierKind(rawEntry.kind)
                if !isGlobal && !includeLocalTier { continue }

                let tagged: GazetteerEntry
                if rawEntry.packId != nil && rawEntry.regionLabel != nil {
                    tagged = rawEntry
                } else {
                    tagged = GazetteerEntry(
                        kind: rawEntry.kind,
                        coordinate: rawEntry.coordinate,
                        nameRu: rawEntry.nameRu,
                        nameAlt: rawEntry.nameAlt,
                        regionLabel: rawEntry.regionLabel ?? source.regionLabel,
                        packId: rawEntry.packId ?? source.packId
                    )
                }

                if seenKeys.insert(dedupKey(for: tagged)).inserted {
                    merged.append(tagged)
                }
            }
        }
        return merged
    }

    public static func macroPlaceEntries(packs: [PackGazetteerSource]) -> [GazetteerEntry] {
        mergeEntries(packs: packs, cameraCenter: nil, maxLocalPacks: 0)
    }

    public static func buildEngine(
        packs: [PackGazetteerSource],
        cameraCenter: RedactedGeoPoint? = nil,
        maxLocalPacks: Int = maxLocalPacks
    ) -> OfflineGazetteerSearchEngine {
        OfflineGazetteerSearchEngine(
            entries: mergeEntries(
                packs: packs,
                cameraCenter: cameraCenter,
                maxLocalPacks: maxLocalPacks
            )
        )
    }

    public static func search(
        query: String,
        packs: [PackGazetteerSource],
        cameraCenter: RedactedGeoPoint? = nil,
        limit: Int = OfflineGazetteerSearchEngine.defaultMaxResults,
        maxLocalPacks: Int = maxLocalPacks,
        exploredResolver: ((RedactedGeoPoint) -> Bool?)? = nil
    ) -> [GazetteerSearchResult] {
        guard !packs.isEmpty, !OfflineGazetteerSearchEngine.normalize(query).isEmpty else { return [] }
        return buildEngine(
            packs: packs,
            cameraCenter: cameraCenter,
            maxLocalPacks: maxLocalPacks
        ).search(
            query: query,
            cameraCenter: cameraCenter,
            limit: limit,
            exploredResolver: exploredResolver
        )
    }
}

// MARK: - Off-Route Auto-Reroute Engine (1:1 Parity with Wave 1 domain-core)

public enum OffRouteDecision: Equatable, Sendable, CustomStringConvertible {
    case stayOnRoute
    case pendingOffRoute(consecutiveCount: Int)
    case triggerReroute(remainingWaypoints: [RedactedGeoPoint], preferredOptimization: TraVerseRouteOptimization)
    case coolingDown(remainingMs: Int64, inFlight: Bool)

    public var description: String {
        switch self {
        case .stayOnRoute: return "OffRouteDecision.stayOnRoute"
        case .pendingOffRoute(let c): return "OffRouteDecision.pendingOffRoute(\(c))"
        case .triggerReroute(let wps, let opt): return "OffRouteDecision.triggerReroute(waypoints=\(wps.count), opt=\(opt.rawValue))"
        case .coolingDown(let rem, let inflight): return "OffRouteDecision.coolingDown(remainingMs=\(rem), inFlight=\(inflight))"
        }
    }
}

public final class OffRouteAutoRerouteEngine: @unchecked Sendable {
    public static let baseOffRouteMeters: Double = 35.0
    public static let accuracyMultiplier: Double = 1.5
    public static let returnHysteresisMeters: Double = 22.0
    public static let requiredConsecutiveFixes: Int = 3
    public static let minMovingSpeedMps: Double = 1.8
    public static let minFixDisplacementMeters: Double = 12.0
    public static let waypointVisitRadiusMeters: Double = 60.0
    public static let successCooldownMs: Int64 = 15_000
    public static let initialFailureBackoffMs: Int64 = 30_000
    public static let maxFailureBackoffMs: Int64 = 60_000
    private static let waypointDedupMeters: Double = 5.0
    private static let metersPerDegLat: Double = 111_320.0

    private var preferredOptimization: TraVerseRouteOptimization
    private var routeWaypoints: [RedactedGeoPoint] = []
    private var waypointAlongRouteMeters: [Double?] = []
    public private(set) var visitedWaypointIndex: Int = -1
    private var consecutiveOffRouteCount: Int = 0
    private var lastOffRouteAnchor: RedactedGeoPoint?
    public private(set) var inFlight: Bool = false
    private var cooldownUntilMs: Int64 = 0
    private var consecutiveFailures: Int = 0

    public init(preferredOptimization: TraVerseRouteOptimization = .fastest) {
        self.preferredOptimization = Self.resolveRerouteOptimization(preferredOptimization)
    }

    public static func resolveRerouteOptimization(_ optimization: TraVerseRouteOptimization) -> TraVerseRouteOptimization {
        optimization == .flattest ? .flattest : .fastest
    }

    public func setRoute(
        waypoints: [RedactedGeoPoint],
        routePoints: [RedactedGeoPoint] = [],
        preferredOptimization: TraVerseRouteOptimization? = nil
    ) {
        if let preferredOptimization {
            self.preferredOptimization = Self.resolveRerouteOptimization(preferredOptimization)
        }
        self.routeWaypoints = waypoints
        self.visitedWaypointIndex = waypoints.count >= 2 ? 0 : -1
        self.waypointAlongRouteMeters = computeMonotonicWaypointAlongMeters(waypoints: waypoints, routePoints: routePoints)
        self.inFlight = false
        self.consecutiveOffRouteCount = 0
        self.lastOffRouteAnchor = nil
    }

    public func cancelInFlight() {
        inFlight = false
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = nil
    }

    public func reset() {
        routeWaypoints = []
        waypointAlongRouteMeters = []
        visitedWaypointIndex = -1
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = nil
        inFlight = false
        cooldownUntilMs = 0
        consecutiveFailures = 0
    }

    public func markRerouteStarted() {
        inFlight = true
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = nil
    }

    public func markRerouteSucceeded(
        nowMs: Int64,
        newWaypoints: [RedactedGeoPoint]? = nil,
        newRoutePoints: [RedactedGeoPoint] = []
    ) {
        inFlight = false
        consecutiveFailures = 0
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = nil
        cooldownUntilMs = nowMs + Self.successCooldownMs
        if let newWaypoints {
            setRoute(waypoints: newWaypoints, routePoints: newRoutePoints)
        }
    }

    public func markRerouteFailed(nowMs: Int64) {
        inFlight = false
        consecutiveFailures += 1
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = nil
        let backoff = consecutiveFailures <= 1 ? Self.initialFailureBackoffMs : Self.maxFailureBackoffMs
        cooldownUntilMs = nowMs + backoff
    }

    public func evaluate(
        riderCoordinate: RedactedGeoPoint,
        crossTrackMeters: Double,
        alongRouteMeters: Double? = nil,
        horizontalAccuracyMeters: Double? = nil,
        speedMps: Double? = nil,
        nowMs: Int64
    ) -> OffRouteDecision {
        guard crossTrackMeters.isFinite, crossTrackMeters >= 0.0 else {
            return .stayOnRoute
        }
        let safeAccuracy = (horizontalAccuracyMeters.flatMap { $0.isFinite && $0 >= 0 ? $0 : nil }) ?? 0.0
        let threshold = max(Self.baseOffRouteMeters, Self.accuracyMultiplier * safeAccuracy)

        updateVisitedWaypoints(
            riderCoordinate: riderCoordinate,
            alongRouteMeters: alongRouteMeters,
            isOnRoute: crossTrackMeters <= threshold
        )

        if crossTrackMeters <= Self.returnHysteresisMeters {
            consecutiveOffRouteCount = 0
            lastOffRouteAnchor = nil
            return .stayOnRoute
        }
        if inFlight {
            return .coolingDown(remainingMs: 0, inFlight: true)
        }
        if crossTrackMeters <= threshold {
            return consecutiveOffRouteCount > 0 ? .pendingOffRoute(consecutiveCount: consecutiveOffRouteCount) : .stayOnRoute
        }
        if nowMs < cooldownUntilMs {
            return .coolingDown(remainingMs: cooldownUntilMs - nowMs, inFlight: false)
        }

        let isMoving = speedMps.map { $0.isFinite && $0 >= Self.minMovingSpeedMps } ?? false
        if !isMoving {
            return consecutiveOffRouteCount > 0 ? .pendingOffRoute(consecutiveCount: consecutiveOffRouteCount) : .stayOnRoute
        }

        if consecutiveOffRouteCount == 0 {
            consecutiveOffRouteCount = 1
            lastOffRouteAnchor = riderCoordinate
        } else if let anchor = lastOffRouteAnchor {
            let displacement = LiveLocationFixFilter.haversineMeters(
                lat1: anchor.latDeg, lon1: anchor.lonDeg,
                lat2: riderCoordinate.latDeg, lon2: riderCoordinate.lonDeg
            )
            if displacement >= Self.minFixDisplacementMeters {
                consecutiveOffRouteCount += 1
                lastOffRouteAnchor = riderCoordinate
            }
        } else {
            consecutiveOffRouteCount += 1
            lastOffRouteAnchor = riderCoordinate
        }

        if consecutiveOffRouteCount < Self.requiredConsecutiveFixes {
            return .pendingOffRoute(consecutiveCount: consecutiveOffRouteCount)
        }

        let remaining = buildRemainingWaypoints(riderCoordinate: riderCoordinate)
        guard remaining.count >= 2 else { return .stayOnRoute }
        return .triggerReroute(remainingWaypoints: remaining, preferredOptimization: preferredOptimization)
    }

    public func buildRemainingWaypoints(riderCoordinate: RedactedGeoPoint) -> [RedactedGeoPoint] {
        guard !routeWaypoints.isEmpty else { return [] }
        let firstUnvisited = min(visitedWaypointIndex + 1, routeWaypoints.count - 1)
        var result: [RedactedGeoPoint] = [riderCoordinate]
        for idx in firstUnvisited..<routeWaypoints.count {
            let wp = routeWaypoints[idx]
            let prev = result[result.count - 1]
            let dist = LiveLocationFixFilter.haversineMeters(
                lat1: prev.latDeg, lon1: prev.lonDeg,
                lat2: wp.latDeg, lon2: wp.lonDeg
            )
            if dist >= Self.waypointDedupMeters || idx == routeWaypoints.count - 1 {
                result.append(wp)
            }
        }
        return result
    }

    private func updateVisitedWaypoints(
        riderCoordinate: RedactedGeoPoint,
        alongRouteMeters: Double?,
        isOnRoute: Bool
    ) {
        guard routeWaypoints.count >= 2 else { return }
        let lastIntermediate = routeWaypoints.count - 2
        guard visitedWaypointIndex < lastIntermediate else { return }

        for idx in (visitedWaypointIndex + 1)...lastIntermediate {
            let wp = routeWaypoints[idx]
            let dist = LiveLocationFixFilter.haversineMeters(
                lat1: riderCoordinate.latDeg, lon1: riderCoordinate.lonDeg,
                lat2: wp.latDeg, lon2: wp.lonDeg
            )
            let wpAlong = idx < waypointAlongRouteMeters.count ? waypointAlongRouteMeters[idx] : nil
            let hasAlong = alongRouteMeters?.isFinite == true && wpAlong != nil
            let passedByAlong = isOnRoute && hasAlong && (alongRouteMeters! >= wpAlong!)
            let alongConsistent = !hasAlong || (alongRouteMeters! >= (wpAlong! - Self.waypointVisitRadiusMeters))
            let visitedByProximity = dist <= Self.waypointVisitRadiusMeters && alongConsistent
            if visitedByProximity || passedByAlong {
                visitedWaypointIndex = idx
            } else {
                break
            }
        }
    }

    private func computeMonotonicWaypointAlongMeters(
        waypoints: [RedactedGeoPoint],
        routePoints: [RedactedGeoPoint]
    ) -> [Double?] {
        guard !waypoints.isEmpty, routePoints.count >= 2 else {
            return Array(repeating: nil, count: waypoints.count)
        }
        var cumDist = [Double](repeating: 0.0, count: routePoints.count)
        var acc = 0.0
        for i in 1..<routePoints.count {
            let seg = LiveLocationFixFilter.haversineMeters(
                lat1: routePoints[i - 1].latDeg, lon1: routePoints[i - 1].lonDeg,
                lat2: routePoints[i].latDeg, lon2: routePoints[i].lonDeg
            )
            if seg.isFinite && seg > 0 { acc += seg }
            cumDist[i] = acc
        }
        var result: [Double?] = []
        result.reserveCapacity(waypoints.count)
        var minAlong = 0.0
        for (idx, wp) in waypoints.enumerated() {
            if idx == 0 { result.append(0.0); continue }
            if idx == waypoints.count - 1 { result.append(cumDist.last); continue }
            let proj = projectMonotonicAlong(target: wp, routePoints: routePoints, cumDist: cumDist, minAlongMeters: minAlong)
            if let proj { minAlong = proj }
            result.append(proj)
        }
        return result
    }

    private func projectMonotonicAlong(
        target: RedactedGeoPoint,
        routePoints: [RedactedGeoPoint],
        cumDist: [Double],
        minAlongMeters: Double
    ) -> Double? {
        let cosLat = max(1e-6, cos(target.latDeg * .pi / 180.0))
        let mPerLon = Self.metersPerDegLat * cosLat
        var bestCross = Double.infinity
        var bestAlong = -1.0
        for i in 0..<(routePoints.count - 1) {
            let segStart = cumDist[i]
            let segEnd = cumDist[i + 1]
            if segEnd < minAlongMeters { continue }
            let segLen = segEnd - segStart
            let a = routePoints[i]
            let b = routePoints[i + 1]
            let ax = (a.lonDeg - target.lonDeg) * mPerLon
            let ay = (a.latDeg - target.latDeg) * Self.metersPerDegLat
            let bx = (b.lonDeg - target.lonDeg) * mPerLon
            let by = (b.latDeg - target.latDeg) * Self.metersPerDegLat
            let dx = bx - ax
            let dy = by - ay
            let lenSq = dx * dx + dy * dy
            let rawT = lenSq > 1e-9 ? min(max(((-ax) * dx + (-ay) * dy) / lenSq, 0.0), 1.0) : 0.0
            let tMin = segLen > 1e-9 ? min(max((minAlongMeters - segStart) / segLen, 0.0), 1.0) : 0.0
            let t = min(max(rawT, tMin), 1.0)
            let pLat = a.latDeg + (b.latDeg - a.latDeg) * t
            let pLon = a.lonDeg + (b.lonDeg - a.lonDeg) * t
            let cross = LiveLocationFixFilter.haversineMeters(lat1: target.latDeg, lon1: target.lonDeg, lat2: pLat, lon2: pLon)
            if cross < bestCross {
                bestCross = cross
                bestAlong = segStart + segLen * t
            }
        }
        return bestAlong >= 0 ? bestAlong : nil
    }
}

// MARK: - Ride Auto-Pause Detector (1:1 Parity with Wave 1 domain-core)

public enum AutoPauseState: String, Equatable, Sendable {
    case moving = "MOVING"
    case autoPaused = "AUTO_PAUSED"
}

public struct AutoPauseTickResult: Equatable, Sendable {
    public let state: AutoPauseState
    public let transitioned: Bool
    public let activeDurationDeltaMs: Int64
    public let totalActiveDurationMs: Int64
    public let totalPausedDurationMs: Int64
}

public final class RideAutoPauseDetector: @unchecked Sendable {
    public static let pauseWindowMs: Int64 = 5_000
    public static let stopSpeedThresholdMps: Double = 1.0
    public static let stopMaxDisplacementMeters: Double = 5.0
    public static let resumeSpeedThresholdMps: Double = 1.8
    public static let resumeDisplacementMeters: Double = 10.0

    public private(set) var enabled: Bool
    public private(set) var state: AutoPauseState = .moving
    public private(set) var totalActiveDurationMs: Int64 = 0
    public private(set) var totalPausedDurationMs: Int64 = 0

    private var lastTimestampMs: Int64?
    private var stopWindowStartMs: Int64?
    private var stopWindowAnchor: RedactedGeoPoint?
    private var pauseAnchor: RedactedGeoPoint?
    private var pendingResumeFromDisable: Bool = false

    public init(enabled: Bool = true) {
        self.enabled = enabled
    }

    public func setEnabled(_ enabled: Bool) {
        guard self.enabled != enabled else { return }
        self.enabled = enabled
        if !enabled {
            if state == .autoPaused {
                pendingResumeFromDisable = true
            }
            state = .moving
            stopWindowStartMs = nil
            stopWindowAnchor = nil
            pauseAnchor = nil
        }
    }

    public func reset() {
        state = .moving
        totalActiveDurationMs = 0
        totalPausedDurationMs = 0
        lastTimestampMs = nil
        stopWindowStartMs = nil
        stopWindowAnchor = nil
        pauseAnchor = nil
        pendingResumeFromDisable = false
    }

    public func onFix(
        coordinate: RedactedGeoPoint,
        speedMps: Double?,
        nowMs: Int64
    ) -> AutoPauseTickResult {
        let prevTs = lastTimestampMs
        let dtMs: Int64 = (prevTs != nil && nowMs > prevTs!) ? (nowMs - prevTs!) : 0
        if prevTs == nil || nowMs >= prevTs! {
            lastTimestampMs = nowMs
        }
        let safeSpeed = (speedMps.flatMap { $0.isFinite && $0 >= 0 ? $0 : nil }) ?? 0.0

        if !enabled {
            let wasPaused = (state == .autoPaused) || pendingResumeFromDisable
            pendingResumeFromDisable = false
            state = .moving
            stopWindowStartMs = nil
            stopWindowAnchor = nil
            pauseAnchor = nil
            if wasPaused {
                totalPausedDurationMs += dtMs
                return AutoPauseTickResult(
                    state: state,
                    transitioned: true,
                    activeDurationDeltaMs: 0,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state: state,
                transitioned: false,
                activeDurationDeltaMs: dtMs,
                totalActiveDurationMs: totalActiveDurationMs,
                totalPausedDurationMs: totalPausedDurationMs
            )
        }

        if pendingResumeFromDisable {
            pendingResumeFromDisable = false
            totalPausedDurationMs += dtMs
            return AutoPauseTickResult(
                state: .moving,
                transitioned: true,
                activeDurationDeltaMs: 0,
                totalActiveDurationMs: totalActiveDurationMs,
                totalPausedDurationMs: totalPausedDurationMs
            )
        }

        switch state {
        case .moving:
            if safeSpeed >= Self.stopSpeedThresholdMps {
                stopWindowStartMs = nil
                stopWindowAnchor = nil
                totalActiveDurationMs += dtMs
                return AutoPauseTickResult(
                    state: .moving,
                    transitioned: false,
                    activeDurationDeltaMs: dtMs,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            guard let anchor = stopWindowAnchor, let windowStart = stopWindowStartMs else {
                stopWindowStartMs = nowMs
                stopWindowAnchor = coordinate
                totalActiveDurationMs += dtMs
                return AutoPauseTickResult(
                    state: .moving,
                    transitioned: false,
                    activeDurationDeltaMs: dtMs,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            let displacement = LiveLocationFixFilter.haversineMeters(
                lat1: anchor.latDeg, lon1: anchor.lonDeg,
                lat2: coordinate.latDeg, lon2: coordinate.lonDeg
            )
            if displacement >= Self.stopMaxDisplacementMeters {
                stopWindowStartMs = nowMs
                stopWindowAnchor = coordinate
                totalActiveDurationMs += dtMs
                return AutoPauseTickResult(
                    state: .moving,
                    transitioned: false,
                    activeDurationDeltaMs: dtMs,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            if nowMs - windowStart >= Self.pauseWindowMs {
                state = .autoPaused
                pauseAnchor = anchor
                stopWindowStartMs = nil
                stopWindowAnchor = nil
                let boundaryMs = windowStart + Self.pauseWindowMs
                let pausedPart = min(max(nowMs - boundaryMs, 0), dtMs)
                let activePart = dtMs - pausedPart
                totalActiveDurationMs += activePart
                totalPausedDurationMs += pausedPart
                return AutoPauseTickResult(
                    state: .autoPaused,
                    transitioned: true,
                    activeDurationDeltaMs: activePart,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state: .moving,
                transitioned: false,
                activeDurationDeltaMs: dtMs,
                totalActiveDurationMs: totalActiveDurationMs,
                totalPausedDurationMs: totalPausedDurationMs
            )

        case .autoPaused:
            let displacement = pauseAnchor.map { anchor in
                LiveLocationFixFilter.haversineMeters(
                    lat1: anchor.latDeg, lon1: anchor.lonDeg,
                    lat2: coordinate.latDeg, lon2: coordinate.lonDeg
                )
            } ?? 0.0
            if safeSpeed >= Self.resumeSpeedThresholdMps || displacement >= Self.resumeDisplacementMeters {
                state = .moving
                pauseAnchor = nil
                stopWindowStartMs = nil
                stopWindowAnchor = nil
                totalPausedDurationMs += dtMs
                return AutoPauseTickResult(
                    state: .moving,
                    transitioned: true,
                    activeDurationDeltaMs: 0,
                    totalActiveDurationMs: totalActiveDurationMs,
                    totalPausedDurationMs: totalPausedDurationMs
                )
            }
            totalPausedDurationMs += dtMs
            return AutoPauseTickResult(
                state: .autoPaused,
                transitioned: false,
                activeDurationDeltaMs: 0,
                totalActiveDurationMs: totalActiveDurationMs,
                totalPausedDurationMs: totalPausedDurationMs
            )
        }
    }
}

// MARK: - 60 FPS Elevation Profile Scrubber (O(log N) binary search along real polyline)

public struct ElevationScrubSample: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let fraction: Double
    public let distanceKm: Double
    public let elevationMeters: Double
    public let gradePercent: Double
    public let coordinate: RedactedGeoPoint

    public var description: String { "ElevationScrubSample(<redacted>)" }
    public var debugDescription: String { "ElevationScrubSample(<redacted>)" }
}

public final class ElevationProfileScrubber: Sendable, CustomStringConvertible {
    public static let maxSamples = 128
    public static let maxPlausibleGradePct = 45.0
    private static let gradeFallbackHalfWindowMeters = 10.0

    public let samples: [ElevationScrubSample]
    public let totalDistanceKm: Double
    public let minElevationMeters: Double?
    public let maxElevationMeters: Double?
    public let elevationGainMeters: Double

    private let cumDistMeters: [Double]
    private let latDeg: [Double]
    private let lonDeg: [Double]
    private let elevationsMeters: [Double]
    private let totalDistanceMeters: Double

    public var isEmpty: Bool { samples.isEmpty }
    public var description: String { "ElevationProfileScrubber(samples=\(samples.count))" }

    public static let empty = ElevationProfileScrubber(
        samples: [],
        totalDistanceKm: 0,
        minElevationMeters: nil,
        maxElevationMeters: nil,
        elevationGainMeters: 0,
        cumDistMeters: [],
        latDeg: [],
        lonDeg: [],
        elevationsMeters: [],
        totalDistanceMeters: 0
    )

    private init(
        samples: [ElevationScrubSample],
        totalDistanceKm: Double,
        minElevationMeters: Double?,
        maxElevationMeters: Double?,
        elevationGainMeters: Double,
        cumDistMeters: [Double],
        latDeg: [Double],
        lonDeg: [Double],
        elevationsMeters: [Double],
        totalDistanceMeters: Double
    ) {
        self.samples = samples
        self.totalDistanceKm = totalDistanceKm
        self.minElevationMeters = minElevationMeters
        self.maxElevationMeters = maxElevationMeters
        self.elevationGainMeters = elevationGainMeters
        self.cumDistMeters = cumDistMeters
        self.latDeg = latDeg
        self.lonDeg = lonDeg
        self.elevationsMeters = elevationsMeters
        self.totalDistanceMeters = totalDistanceMeters
    }

    public func sampleAt(fraction: Double) -> ElevationScrubSample? {
        guard !samples.isEmpty, !cumDistMeters.isEmpty else { return nil }
        let clamped = fraction.isFinite ? min(max(fraction, 0.0), 1.0) : 0.0
        if cumDistMeters.count == 1 || totalDistanceMeters <= 1e-9 {
            let first = samples[0]
            return ElevationScrubSample(
                fraction: clamped,
                distanceKm: first.distanceKm,
                elevationMeters: first.elevationMeters,
                gradePercent: first.gradePercent,
                coordinate: first.coordinate
            )
        }
        return Self.samplePolyline(
            cumDistMeters: cumDistMeters,
            latDeg: latDeg,
            lonDeg: lonDeg,
            elevationsMeters: elevationsMeters,
            totalDistanceMeters: totalDistanceMeters,
            fraction: clamped
        )
    }

    public static func build(
        routePoints: [RedactedGeoPoint],
        elevationResolver: (Double, Double) -> Double?,
        maxSamples: Int = maxSamples
    ) -> ElevationProfileScrubber {
        let elevations = routePoints.map { elevationResolver($0.latDeg, $0.lonDeg) }
        return build(routePoints: routePoints, elevationSamplesMeters: elevations, maxSamples: maxSamples)
    }

    public static func build(
        routePoints: [RedactedGeoPoint],
        elevationSamplesMeters: [Double?],
        maxSamples: Int = maxSamples
    ) -> ElevationProfileScrubber {
        guard routePoints.count >= 2, !elevationSamplesMeters.isEmpty else { return .empty }
        let count = min(routePoints.count, elevationSamplesMeters.count)
        var validPts: [RedactedGeoPoint] = []
        var rawElev: [Double?] = []
        validPts.reserveCapacity(count)
        rawElev.reserveCapacity(count)
        var finiteCount = 0

        for i in 0..<count {
            let pt = routePoints[i]
            guard pt.latDeg.isFinite, pt.lonDeg.isFinite,
                  (-90.0...90.0).contains(pt.latDeg),
                  (-180.0...180.0).contains(pt.lonDeg) else { continue }
            let ele = elevationSamplesMeters[i].flatMap { $0.isFinite ? $0 : nil }
            if ele != nil { finiteCount += 1 }
            validPts.append(pt)
            rawElev.append(ele)
        }
        guard validPts.count >= 2, finiteCount > 0 else { return .empty }

        let n = validPts.count
        var cumDist = [Double](repeating: 0.0, count: n)
        var lats = [Double](repeating: 0.0, count: n)
        var lons = [Double](repeating: 0.0, count: n)
        lats[0] = validPts[0].latDeg
        lons[0] = validPts[0].lonDeg
        var acc = 0.0
        for i in 1..<n {
            lats[i] = validPts[i].latDeg
            lons[i] = validPts[i].lonDeg
            let seg = LiveLocationFixFilter.haversineMeters(
                lat1: lats[i - 1], lon1: lons[i - 1],
                lat2: lats[i], lon2: lons[i]
            )
            if seg.isFinite && seg > 0 { acc += seg }
            cumDist[i] = acc
        }
        let totalDist = cumDist[n - 1]
        let filled = fillMissingElevations(rawElev, cumDist: cumDist)

        var gain = 0.0
        var minEle = filled[0]
        var maxEle = filled[0]
        for i in 1..<filled.count {
            let cur = filled[i]
            let prev = filled[i - 1]
            if cur > prev { gain += (cur - prev) }
            if cur < minEle { minEle = cur }
            if cur > maxEle { maxEle = cur }
        }

        let capped = min(max(maxSamples, 2), Self.maxSamples)
        let targetCount = totalDist > 1e-9 ? capped : min(capped, n)
        var samples: [ElevationScrubSample] = []
        samples.reserveCapacity(targetCount)
        for s in 0..<targetCount {
            let frac = Double(s) / Double(max(1, targetCount - 1))
            samples.append(
                samplePolyline(
                    cumDistMeters: cumDist,
                    latDeg: lats,
                    lonDeg: lons,
                    elevationsMeters: filled,
                    totalDistanceMeters: totalDist,
                    fraction: frac
                )
            )
        }

        return ElevationProfileScrubber(
            samples: samples,
            totalDistanceKm: totalDist / 1_000.0,
            minElevationMeters: minEle,
            maxElevationMeters: maxEle,
            elevationGainMeters: gain,
            cumDistMeters: cumDist,
            latDeg: lats,
            lonDeg: lons,
            elevationsMeters: filled,
            totalDistanceMeters: totalDist
        )
    }

    private static func samplePolyline(
        cumDistMeters: [Double],
        latDeg: [Double],
        lonDeg: [Double],
        elevationsMeters: [Double],
        totalDistanceMeters: Double,
        fraction: Double
    ) -> ElevationScrubSample {
        let targetDist = fraction * totalDistanceMeters
        let segLo = locateSegmentIndex(cumDistMeters: cumDistMeters, targetDist: targetDist)
        let segHi = min(segLo + 1, cumDistMeters.count - 1)
        let segLen = cumDistMeters[segHi] - cumDistMeters[segLo]
        let t: Double = segLen > 1e-9
            ? min(max((targetDist - cumDistMeters[segLo]) / segLen, 0.0), 1.0)
            : (fraction >= 1.0 ? 1.0 : 0.0)

        let lat = min(max(latDeg[segLo] + (latDeg[segHi] - latDeg[segLo]) * t, -90.0), 90.0)
        var dLon = lonDeg[segHi] - lonDeg[segLo]
        if dLon > 180.0 { dLon -= 360.0 } else if dLon < -180.0 { dLon += 360.0 }
        var lon = lonDeg[segLo] + dLon * t
        if lon > 180.0 { lon -= 360.0 } else if lon < -180.0 { lon += 360.0 }
        let ele = elevationsMeters[segLo] + (elevationsMeters[segHi] - elevationsMeters[segLo]) * t

        let rawGrade: Double
        if segLen >= 1.0 {
            rawGrade = ((elevationsMeters[segHi] - elevationsMeters[segLo]) / segLen) * 100.0
        } else if totalDistanceMeters >= 1.0 {
            let dLo = max(0.0, targetDist - gradeFallbackHalfWindowMeters)
            let dHi = min(totalDistanceMeters, targetDist + gradeFallbackHalfWindowMeters)
            let span = dHi - dLo
            if span >= 1.0 {
                let eLo = interpolateElevation(cumDist: cumDistMeters, elev: elevationsMeters, targetDist: dLo)
                let eHi = interpolateElevation(cumDist: cumDistMeters, elev: elevationsMeters, targetDist: dHi)
                rawGrade = ((eHi - eLo) / span) * 100.0
            } else {
                rawGrade = 0.0
            }
        } else {
            rawGrade = 0.0
        }
        let grade = rawGrade.isFinite ? min(max(rawGrade, -maxPlausibleGradePct), maxPlausibleGradePct) : 0.0
        return ElevationScrubSample(
            fraction: fraction,
            distanceKm: targetDist / 1_000.0,
            elevationMeters: ele,
            gradePercent: grade,
            coordinate: RedactedGeoPoint(latDeg: lat, lonDeg: lon)
        )
    }

    private static func locateSegmentIndex(cumDistMeters: [Double], targetDist: Double) -> Int {
        let lastIdx = cumDistMeters.count - 1
        if lastIdx <= 1 { return 0 }
        if targetDist <= cumDistMeters[0] { return 0 }
        if targetDist >= cumDistMeters[lastIdx] {
            var idx = lastIdx - 1
            while idx > 0 && cumDistMeters[idx + 1] - cumDistMeters[idx] <= 1e-9 {
                idx -= 1
            }
            return idx
        }
        var lo = 0
        var hi = lastIdx
        while lo + 1 < hi {
            let mid = (lo + hi) >> 1
            if cumDistMeters[mid] <= targetDist { lo = mid } else { hi = mid }
        }
        return lo
    }

    private static func interpolateElevation(cumDist: [Double], elev: [Double], targetDist: Double) -> Double {
        let lo = locateSegmentIndex(cumDistMeters: cumDist, targetDist: targetDist)
        let hi = min(lo + 1, cumDist.count - 1)
        let segLen = cumDist[hi] - cumDist[lo]
        let t = segLen > 1e-9 ? min(max((targetDist - cumDist[lo]) / segLen, 0.0), 1.0) : 0.0
        return elev[lo] + (elev[hi] - elev[lo]) * t
    }

    private static func fillMissingElevations(_ raw: [Double?], cumDist: [Double]) -> [Double] {
        var out = [Double](repeating: 0.0, count: raw.count)
        guard let firstKnown = raw.firstIndex(where: { $0 != nil }) else { return out }
        let firstVal = raw[firstKnown]!
        for i in 0...firstKnown { out[i] = firstVal }
        var prevKnown = firstKnown
        for i in (firstKnown + 1)..<raw.count {
            guard let cur = raw[i] else { continue }
            out[i] = cur
            let prevVal = raw[prevKnown]!
            let span = cumDist[i] - cumDist[prevKnown]
            if prevKnown + 1 < i {
                for k in (prevKnown + 1)..<i {
                    let t = span > 1e-9
                        ? min(max((cumDist[k] - cumDist[prevKnown]) / span, 0.0), 1.0)
                        : Double(k - prevKnown) / Double(i - prevKnown)
                    out[k] = prevVal + (cur - prevVal) * t
                }
            }
            prevKnown = i
        }
        let lastVal = raw[prevKnown]!
        if prevKnown + 1 < raw.count {
            for i in (prevKnown + 1)..<raw.count { out[i] = lastVal }
        }
        return out
    }
}

// MARK: - Universal GPX-to-Navigate Route Importer (Zero Logbook / Fog Pollution)

public enum GpxGeometrySource: String, Equatable, Sendable {
    case route = "ROUTE"
    case track = "TRACK"
    case waypoints = "WAYPOINTS"
}

public enum GpxImportError: Error, Equatable, Sendable {
    case emptyInput
    case fileTooLarge
    case malformedXml
    case tooManyPoints
    case insufficientPoints
    case invalidCoordinate
}

public struct ImportedGpxRouteDraft: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let title: String
    public let points: [RedactedGeoPoint]
    public let elevationsMeters: [Double?]
    public let encodedPolyline6: String
    public let waypoints: [RedactedGeoPoint]
    public let distanceMeters: Double
    public let elevationGainMeters: Double
    public let estimatedMinutes: Int
    public let isLoop: Bool
    public let sourceTag: GpxGeometrySource

    public var description: String { "ImportedGpxRouteDraft(<redacted>)" }
    public var debugDescription: String { "ImportedGpxRouteDraft(<redacted>)" }
}

public enum GpxRouteImporter {
    public static let maxFileSizeBytes = 10 * 1024 * 1024
    public static let maxPoints = 50_000
    public static let maxRepresentativeWaypoints = 8
    public static let loopClosureThresholdMeters = 150.0
    public static let minLoopDistanceMeters = 300.0
    private static let defaultTitleRu = "Импортированный маршрут"

    private final class ParserDelegate: NSObject, XMLParserDelegate {
        struct RawPt {
            let coord: RedactedGeoPoint
            var ele: Double?
        }
        var sawGpxRoot = false
        var metadataName: String?
        var routeName: String?
        var trackName: String?
        var routePoints: [RawPt] = []
        var trackPoints: [RawPt] = []
        var standaloneWaypoints: [RawPt] = []
        var totalPoints = 0
        var parseError: GpxImportError?

        private var inMetadata = false
        private var inRoute = false
        private var inTrack = false
        private var activePointKind: GpxGeometrySource?
        private var activePoint: RawPt?
        private var currentText = ""
        private var capturingName = false
        private var capturingEle = false

        func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
            let tag = elementName.components(separatedBy: ":").last?.lowercased() ?? elementName.lowercased()
            currentText = ""
            switch tag {
            case "gpx":
                sawGpxRoot = true
            case "metadata":
                inMetadata = true
            case "rte":
                inRoute = true
            case "trk":
                inTrack = true
            case "rtept", "trkpt", "wpt":
                totalPoints += 1
                if totalPoints > GpxRouteImporter.maxPoints {
                    parseError = .tooManyPoints
                    parser.abortParsing()
                    return
                }
                guard let latStr = attributeDict["lat"], let lonStr = attributeDict["lon"],
                      let lat = Double(latStr), let lon = Double(lonStr),
                      lat.isFinite, lon.isFinite,
                      (-90.0...90.0).contains(lat), (-180.0...180.0).contains(lon) else {
                    parseError = .invalidCoordinate
                    parser.abortParsing()
                    return
                }
                activePoint = RawPt(coord: RedactedGeoPoint(latDeg: lat, lonDeg: lon), ele: nil)
                if tag == "rtept" { activePointKind = .route }
                else if tag == "trkpt" { activePointKind = .track }
                else { activePointKind = .waypoints }
            case "name":
                if activePoint == nil { capturingName = true }
            case "ele":
                if activePoint != nil { capturingEle = true }
            default:
                break
            }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            if capturingName || capturingEle {
                currentText.append(string)
            }
        }

        func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
            let tag = elementName.components(separatedBy: ":").last?.lowercased() ?? elementName.lowercased()
            switch tag {
            case "metadata":
                inMetadata = false
            case "rte":
                inRoute = false
            case "trk":
                inTrack = false
            case "name":
                if capturingName {
                    let trimmed = currentText.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !trimmed.isEmpty {
                        if inRoute && routeName == nil { routeName = trimmed }
                        else if inTrack && trackName == nil { trackName = trimmed }
                        else if inMetadata && metadataName == nil { metadataName = trimmed }
                    }
                    capturingName = false
                }
            case "ele":
                if capturingEle {
                    let trimmed = currentText.trimmingCharacters(in: .whitespacesAndNewlines)
                    if let val = Double(trimmed), val.isFinite {
                        activePoint?.ele = val
                    }
                    capturingEle = false
                }
            case "rtept", "trkpt", "wpt":
                if let pt = activePoint, let kind = activePointKind {
                    switch kind {
                    case .route: routePoints.append(pt)
                    case .track: trackPoints.append(pt)
                    case .waypoints: standaloneWaypoints.append(pt)
                    }
                }
                activePoint = nil
                activePointKind = nil
            default:
                break
            }
            currentText = ""
        }
    }

    public static func parse(data: Data) throws -> ImportedGpxRouteDraft {
        guard !data.isEmpty else { throw GpxImportError.emptyInput }
        guard data.count <= maxFileSizeBytes else { throw GpxImportError.fileTooLarge }

        let delegate = ParserDelegate()
        let parser = XMLParser(data: data)
        parser.shouldProcessNamespaces = false
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate
        let ok = parser.parse()

        if let explicitError = delegate.parseError {
            throw explicitError
        }
        guard ok, delegate.sawGpxRoot else {
            throw GpxImportError.malformedXml
        }

        let selected: (source: GpxGeometrySource, raw: [ParserDelegate.RawPt], preferredTitle: String?)
        if delegate.routePoints.count >= 2 {
            selected = (.route, delegate.routePoints, delegate.routeName ?? delegate.metadataName)
        } else if delegate.trackPoints.count >= 2 {
            selected = (.track, delegate.trackPoints, delegate.trackName ?? delegate.metadataName)
        } else if delegate.standaloneWaypoints.count >= 2 {
            selected = (.waypoints, delegate.standaloneWaypoints, delegate.metadataName)
        } else {
            throw GpxImportError.insufficientPoints
        }

        let points = selected.raw.map(\.coord)
        let elevations = selected.raw.map(\.ele)
        var distanceMeters = 0.0
        var gainMeters = 0.0
        var prevEle: Double?
        for i in points.indices {
            if i > 0 {
                let seg = LiveLocationFixFilter.haversineMeters(
                    lat1: points[i - 1].latDeg, lon1: points[i - 1].lonDeg,
                    lat2: points[i].latDeg, lon2: points[i].lonDeg
                )
                if seg.isFinite && seg > 0 { distanceMeters += seg }
            }
            if let curEle = elevations[i], curEle.isFinite {
                if let prev = prevEle, curEle > prev {
                    gainMeters += (curEle - prev)
                }
                prevEle = curEle
            }
        }

        let startToEnd = LiveLocationFixFilter.haversineMeters(
            lat1: points[0].latDeg, lon1: points[0].lonDeg,
            lat2: points[points.count - 1].latDeg, lon2: points[points.count - 1].lonDeg
        )
        let isLoop = distanceMeters >= minLoopDistanceMeters && startToEnd <= loopClosureThresholdMeters
        let estimatedMinutes = max(1, Int(((distanceMeters / 1_000.0) / 18.0 * 60.0).rounded()))
        let representativeWaypoints = extractRepresentativeWaypoints(from: points, maxCount: maxRepresentativeWaypoints)
        let title = (selected.preferredTitle?.isEmpty == false) ? selected.preferredTitle! : defaultTitleRu

        return ImportedGpxRouteDraft(
            title: title,
            points: points,
            elevationsMeters: elevations,
            encodedPolyline6: Polyline6Codec.encode(points),
            waypoints: representativeWaypoints,
            distanceMeters: distanceMeters,
            elevationGainMeters: gainMeters,
            estimatedMinutes: estimatedMinutes,
            isLoop: isLoop,
            sourceTag: selected.source
        )
    }

    public static func parse(xml: String) throws -> ImportedGpxRouteDraft {
        try parse(data: Data(xml.utf8))
    }

    private static func extractRepresentativeWaypoints(
        from points: [RedactedGeoPoint],
        maxCount: Int
    ) -> [RedactedGeoPoint] {
        guard points.count > maxCount, maxCount >= 2 else { return points }
        var result: [RedactedGeoPoint] = []
        result.reserveCapacity(maxCount)
        for i in 0..<maxCount {
            let idx = Int((Double(i) / Double(maxCount - 1) * Double(points.count - 1)).rounded())
            let pt = points[min(max(idx, 0), points.count - 1)]
            if let last = result.last,
               LiveLocationFixFilter.haversineMeters(lat1: last.latDeg, lon1: last.lonDeg, lat2: pt.latDeg, lon2: pt.lonDeg) < 5.0,
               i < maxCount - 1 {
                continue
            }
            result.append(pt)
        }
        return result
    }
}
