import Foundation
import TraVerseAppCore

public struct ManualSelectedRouteHex: Sendable, Equatable, Identifiable, CustomStringConvertible {
    public var id: UInt64 { hexId }
    public let hexId: UInt64
    public let center: RedactedGeoPoint
    public let isUnexplored: Bool

    public init(hexId: UInt64, center: RedactedGeoPoint, isUnexplored: Bool) {
        self.hexId = hexId
        self.center = center
        self.isUnexplored = isUnexplored
    }

    // INVARIANT: ADR-006 §5.2 — prevent accidental coordinate or H3 index leaks in logs/exceptions.
    public var description: String { "ManualSelectedRouteHex(<redacted>)" }
}

public enum ManualHexTapOutcome: Sendable, Equatable {
    case updated([ManualSelectedRouteHex])
    case limitReached(maxHexes: Int)
    case outsideRegionPack
    case unresolvableCoordinate
}

public struct ManualComputedRouteResult: Sendable, Equatable {
    public let routePoints: [RedactedGeoPoint]
    public let metrics: QuestRouteMetrics

    public init(routePoints: [RedactedGeoPoint], metrics: QuestRouteMetrics) {
        self.routePoints = routePoints
        self.metrics = metrics
    }
}

public enum ManualHexRoutePlanner {
    public static let minSelectedHexes: Int = 1
    public static let maxSelectedHexes: Int = 5
    public static let waypointDedupMeters: Double = 5.0
    private static let defaultRouteName: String = "TraVerse Route"
    private static let earthRadiusMeters: Double = 6_371_008.8

    public static func toggleHexAtCoordinate(
        tap: RedactedGeoPoint,
        current: [ManualSelectedRouteHex],
        unlockedHexIds: Set<UInt64>,
        activePackBBox: RegionPackCatalogBBox?,
        cellResolver: (RedactedGeoPoint) -> UInt64?,
        centerResolver: (UInt64) -> RedactedGeoPoint?
    ) -> ManualHexTapOutcome {
        guard tap.latDeg.isFinite, tap.lonDeg.isFinite,
              (-90.0...90.0).contains(tap.latDeg),
              (-180.0...180.0).contains(tap.lonDeg),
              let hexId = cellResolver(tap),
              hexId != 0 else {
            return .unresolvableCoordinate
        }
        if current.contains(where: { $0.hexId == hexId }) {
            return .updated(current.filter { $0.hexId != hexId })
        }
        if let bbox = activePackBBox, !contains(tap, in: bbox) {
            return .outsideRegionPack
        }
        guard let center = centerResolver(hexId),
              center.latDeg.isFinite, center.lonDeg.isFinite else {
            return .unresolvableCoordinate
        }
        if let bbox = activePackBBox, !contains(center, in: bbox) {
            return .outsideRegionPack
        }
        if current.count >= maxSelectedHexes {
            return .limitReached(maxHexes: maxSelectedHexes)
        }
        let added = ManualSelectedRouteHex(
            hexId: hexId,
            center: center,
            isUnexplored: !unlockedHexIds.contains(hexId)
        )
        return .updated(current + [added])
    }

    public static func buildValhallaWaypoints(
        selected: [ManualSelectedRouteHex],
        riderOrigin: RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox?,
        returnToOrigin: Bool = false
    ) -> [RedactedGeoPoint] {
        guard !selected.isEmpty else { return [] }

        let inPackRiderOrigin: RedactedGeoPoint? = {
            guard let riderOrigin,
                  riderOrigin.latDeg.isFinite, riderOrigin.lonDeg.isFinite else { return nil }
            if let bbox = activePackBBox, !contains(riderOrigin, in: bbox) {
                return nil
            }
            return riderOrigin
        }()

        let effectiveOrigin: RedactedGeoPoint?
        var rawWaypoints: [RedactedGeoPoint] = []
        rawWaypoints.reserveCapacity(selected.count + 2)

        if let origin = inPackRiderOrigin {
            effectiveOrigin = origin
            rawWaypoints.append(origin)
            for hex in selected {
                rawWaypoints.append(hex.center)
            }
        } else if selected.count == minSelectedHexes {
            if let bbox = activePackBBox {
                let packCenter = RedactedGeoPoint(
                    latDeg: (bbox.minLat + bbox.maxLat) * 0.5,
                    lonDeg: (bbox.minLon + bbox.maxLon) * 0.5
                )
                effectiveOrigin = packCenter
                rawWaypoints.append(packCenter)
            } else {
                effectiveOrigin = nil
            }
            rawWaypoints.append(selected[0].center)
        } else {
            effectiveOrigin = selected.first?.center
            for hex in selected {
                rawWaypoints.append(hex.center)
            }
        }

        var deduped: [RedactedGeoPoint] = []
        deduped.reserveCapacity(rawWaypoints.count + 1)
        for point in rawWaypoints {
            if let prev = deduped.last, haversineMeters(prev, point) < waypointDedupMeters {
                continue
            }
            deduped.append(point)
        }

        if returnToOrigin, let origin = effectiveOrigin, deduped.count >= 2 {
            if let tail = deduped.last, haversineMeters(tail, origin) >= waypointDedupMeters {
                deduped.append(origin)
            }
        }

        return deduped
    }

    public static func makeHexPolygonCoordinates(
        center: RedactedGeoPoint,
        radiusMeters: Double = 66.0
    ) -> [RedactedGeoPoint] {
        let metersPerDegLat = 111_320.0
        let cosLat = max(1e-6, cos(center.latDeg * .pi / 180.0))
        let metersPerDegLon = metersPerDegLat * cosLat
        var ring: [RedactedGeoPoint] = []
        ring.reserveCapacity(7)
        for vertex in 0..<6 {
            let angleRad = (60.0 * Double(vertex) + 30.0) * .pi / 180.0
            let lat = center.latDeg + (radiusMeters * sin(angleRad)) / metersPerDegLat
            let lon = center.lonDeg + (radiusMeters * cos(angleRad)) / metersPerDegLon
            ring.append(RedactedGeoPoint(latDeg: lat, lonDeg: lon))
        }
        if let first = ring.first {
            ring.append(first)
        }
        return ring
    }

    public static func sectorTitle(hexCount: Int, returnToOrigin: Bool) -> String {
        let prefix = returnToOrigin ? "Петля" : "Маршрут"
        guard hexCount > 0 else { return "Ручной \(prefix)" }
        let mod100 = hexCount % 100
        let mod10 = hexCount % 10
        let noun: String
        if (11...14).contains(mod100) {
            noun = "гексов"
        } else if mod10 == 1 {
            noun = "гекс"
        } else if (2...4).contains(mod10) {
            noun = "гекса"
        } else {
            noun = "гексов"
        }
        return "\(prefix) · \(hexCount) \(noun)"
    }

    public static func escapeXml(_ value: String) -> String {
        var out = ""
        out.reserveCapacity(value.count + 16)
        for scalar in value.unicodeScalars {
            let code = scalar.value
            if (code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) || (code >= 0xFFFE && code <= 0xFFFF) {
                continue
            }
            switch scalar {
            case "&": out.append("&amp;")
            case "<": out.append("&lt;")
            case ">": out.append("&gt;")
            case "\"": out.append("&quot;")
            case "'": out.append("&apos;")
            default: out.unicodeScalars.append(scalar)
            }
        }
        return out
    }

    // WHY: 02-features-and-mvp-scope.md §6.3 — personal bike-computer routes preserve unclipped start/end points.
    public static func serializePlannedRouteGpx(
        routeName: String,
        routePoints: [RedactedGeoPoint],
        selectedHexes: [ManualSelectedRouteHex] = [],
        waypointNames: [String] = [],
        metadataDescription: String? = nil,
        elevationProvider: NativeElevationProvider? = nil
    ) throws -> String {
        guard routePoints.count >= 2 else {
            throw CocoaError(.fileWriteInvalidFileName)
        }
        for pt in routePoints {
            guard pt.latDeg.isFinite, pt.lonDeg.isFinite,
                  (-90.0...90.0).contains(pt.latDeg),
                  (-180.0...180.0).contains(pt.lonDeg) else {
                throw CocoaError(.fileReadCorruptFile)
            }
        }

        let trimmedEscapedName = escapeXml(routeName).trimmingCharacters(in: .whitespacesAndNewlines)
        let safeName = trimmedEscapedName.isEmpty ? defaultRouteName : trimmedEscapedName
        let safeDesc: String? = {
            guard let metadataDescription else { return nil }
            let cleaned = escapeXml(metadataDescription).trimmingCharacters(in: .whitespacesAndNewlines)
            return cleaned.isEmpty ? nil : cleaned
        }()

        let locale = Locale(identifier: "en_US_POSIX")
        func fmtCoord(_ v: Double) -> String { String(format: "%.6f", locale: locale, v) }
        func fmtEle(_ v: Double) -> String { String(format: "%.1f", locale: locale, v) }
        func resolveEle(_ pt: RedactedGeoPoint) -> Double? {
            guard let elev = elevationProvider?(pt.latDeg, pt.lonDeg), elev.isFinite else { return nil }
            return elev
        }

        var xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        xml += "<gpx version=\"1.1\" creator=\"TraVerse\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n"
        xml += "  <metadata>\n"
        xml += "    <name>\(safeName)</name>\n"
        if let safeDesc {
            xml += "    <desc>\(safeDesc)</desc>\n"
        }
        xml += "  </metadata>\n"

        for (index, hex) in selectedHexes.enumerated() {
            let rawWpt = index < waypointNames.count ? escapeXml(waypointNames[index]).trimmingCharacters(in: .whitespacesAndNewlines) : ""
            let wptName = rawWpt.isEmpty ? "Hex \(index + 1)" : rawWpt
            xml += "  <wpt lat=\"\(fmtCoord(hex.center.latDeg))\" lon=\"\(fmtCoord(hex.center.lonDeg))\">\n"
            if let ele = resolveEle(hex.center) {
                xml += "    <ele>\(fmtEle(ele))</ele>\n"
            }
            xml += "    <name>\(wptName)</name>\n"
            xml += "  </wpt>\n"
        }

        xml += "  <rte>\n"
        xml += "    <name>\(safeName)</name>\n"
        for pt in routePoints {
            if let ele = resolveEle(pt) {
                xml += "    <rtept lat=\"\(fmtCoord(pt.latDeg))\" lon=\"\(fmtCoord(pt.lonDeg))\">\n"
                xml += "      <ele>\(fmtEle(ele))</ele>\n"
                xml += "    </rtept>\n"
            } else {
                xml += "    <rtept lat=\"\(fmtCoord(pt.latDeg))\" lon=\"\(fmtCoord(pt.lonDeg))\" />\n"
            }
        }
        xml += "  </rte>\n"

        xml += "  <trk>\n"
        xml += "    <name>\(safeName)</name>\n"
        xml += "    <trkseg>\n"
        for pt in routePoints {
            if let ele = resolveEle(pt) {
                xml += "      <trkpt lat=\"\(fmtCoord(pt.latDeg))\" lon=\"\(fmtCoord(pt.lonDeg))\">\n"
                xml += "        <ele>\(fmtEle(ele))</ele>\n"
                xml += "      </trkpt>\n"
            } else {
                xml += "      <trkpt lat=\"\(fmtCoord(pt.latDeg))\" lon=\"\(fmtCoord(pt.lonDeg))\" />\n"
            }
        }
        xml += "    </trkseg>\n"
        xml += "  </trk>\n"
        xml += "</gpx>\n"
        return xml
    }

    public static func shouldApplyAutoQuestResult(
        updatePackMount: Bool,
        startedGeneration: UInt64,
        currentGeneration: UInt64,
        isManualRouteBuilderActive: Bool,
        hasManualSelectedHexes: Bool
    ) -> Bool {
        guard startedGeneration == currentGeneration else { return false }
        if updatePackMount {
            return true
        }
        return !isManualRouteBuilderActive && !hasManualSelectedHexes
    }

    private static func contains(_ point: RedactedGeoPoint, in bbox: RegionPackCatalogBBox) -> Bool {
        point.latDeg >= bbox.minLat && point.latDeg <= bbox.maxLat
            && point.lonDeg >= bbox.minLon && point.lonDeg <= bbox.maxLon
    }

    public static func haversineMeters(_ a: RedactedGeoPoint, _ b: RedactedGeoPoint) -> Double {
        let dLat = (b.latDeg - a.latDeg) * .pi / 180.0
        let dLon = (b.lonDeg - a.lonDeg) * .pi / 180.0
        let lat1 = a.latDeg * .pi / 180.0
        let lat2 = b.latDeg * .pi / 180.0
        let sinLat = sin(dLat / 2.0)
        let sinLon = sin(dLon / 2.0)
        let h = min(1.0, max(0.0, sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon))
        return 2.0 * earthRadiusMeters * asin(sqrt(h))
    }
}
