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
        hasManualSelectedHexes: Bool,
        hasExactWaypoints: Bool = false,
        hasSmartFogLoop: Bool = false
    ) -> Bool {
        guard startedGeneration == currentGeneration else { return false }
        if updatePackMount {
            return true
        }
        return !isManualRouteBuilderActive
            && !hasManualSelectedHexes
            && !hasExactWaypoints
            && !hasSmartFogLoop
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

// MARK: - TraVerse 2.0 Exact-Coordinate Waypoint Route Builder (1..8 Pins, Undo <= 16, FLATTEST, MORE_FOG)

public struct PlannedWaypoint: Sendable, Equatable, Hashable, Identifiable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: String
    public let coordinate: RedactedGeoPoint
    public let label: String?

    public init(id: String = TraVerseUuidV7Generator.generate(), coordinate: RedactedGeoPoint, label: String? = nil) {
        self.id = id
        self.coordinate = coordinate
        self.label = label?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == true ? nil : label?.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // INVARIANT: ADR-006 §5.2 — zero raw coordinates in logs or crash breadcrumbs.
    public var description: String { "PlannedWaypoint(<redacted>)" }
    public var debugDescription: String { description }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(id)
        hasher.combine(coordinate.latDeg)
        hasher.combine(coordinate.lonDeg)
        hasher.combine(label)
    }
}

public enum TraVerseRoadPreference: String, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {
    case bikePathsQuiet = "BIKE_PATHS_QUIET"
    case roadsFast = "ROADS_FAST"
    case mixedTrails = "MIXED_TRAILS"

    public var id: String { rawValue }

    public var labelRu: String {
        switch self {
        case .bikePathsQuiet: return "Велодорожки"
        case .roadsFast: return "Дороги"
        case .mixedTrails: return "Смешанный"
        }
    }

    public var nativePreference: NativeRoadPreference {
        switch self {
        case .bikePathsQuiet: return .bikePathsQuiet
        case .roadsFast: return .fastRoads
        case .mixedTrails: return .mixedTrails
        }
    }
}

public enum TraVerseRouteOptimization: String, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {
    case fastest = "FASTEST"
    case flattest = "FLATTEST"
    case moreFog = "MORE_FOG"

    public var id: String { rawValue }

    public var labelRu: String {
        switch self {
        case .fastest: return "Быстрее"
        case .flattest: return "Плоский"
        case .moreFog: return "В туман"
        }
    }

    public var nativeOptimization: NativeRouteOptimization {
        switch self {
        case .fastest: return .fastest
        case .flattest: return .flattest
        case .moreFog: return .moreFog
        }
    }
}

public struct TraVerseRoutingPreferences: Codable, Sendable, Equatable, Hashable {
    public static let `default` = TraVerseRoutingPreferences()

    public var roadPreference: TraVerseRoadPreference
    public var optimization: TraVerseRouteOptimization

    public init(
        roadPreference: TraVerseRoadPreference = .bikePathsQuiet,
        optimization: TraVerseRouteOptimization = .fastest
    ) {
        self.roadPreference = roadPreference
        self.optimization = optimization
    }

    public func toNative(profile: BikeValhallaProfile, maxAlternates: Int = 0) -> NativeRoutingPreferences {
        NativeRoutingPreferences(
            profile: profile.nativeRoutingProfile,
            roadPreference: roadPreference.nativePreference,
            optimization: optimization.nativeOptimization,
            maxAlternates: maxAlternates
        )
    }
}

public enum ExactWaypointEditOutcome: Sendable, Equatable, CustomStringConvertible {
    case updated([PlannedWaypoint])
    case limitReached(maxWaypoints: Int)
    case outsideRegionPack
    case invalidCoordinate

    public var description: String {
        switch self {
        case .updated(let pins): return "ExactWaypointEditOutcome.updated(count=\(pins.count))"
        case .limitReached(let max): return "ExactWaypointEditOutcome.limitReached(\(max))"
        case .outsideRegionPack: return "ExactWaypointEditOutcome.outsideRegionPack"
        case .invalidCoordinate: return "ExactWaypointEditOutcome.invalidCoordinate"
        }
    }
}

public struct ExactWaypointUndoStack: Sendable, Equatable, CustomStringConvertible {
    public private(set) var snapshots: [[PlannedWaypoint]]

    public var canUndo: Bool { !snapshots.isEmpty }
    public var count: Int { snapshots.count }
    public var description: String { "ExactWaypointUndoStack(depth=\(snapshots.count))" }

    public init(snapshots: [[PlannedWaypoint]] = []) {
        self.snapshots = Array(snapshots.suffix(ExactWaypointRouteBuilder.maxUndoSnapshots))
    }

    public mutating func push(_ snapshot: [PlannedWaypoint]) {
        if snapshots.count >= ExactWaypointRouteBuilder.maxUndoSnapshots {
            snapshots.removeFirst(snapshots.count - ExactWaypointRouteBuilder.maxUndoSnapshots + 1)
        }
        snapshots.append(snapshot)
    }

    public mutating func pop() -> [PlannedWaypoint]? {
        snapshots.popLast()
    }

    public mutating func clear() {
        snapshots.removeAll()
    }
}

public struct FogCorridorViaDetour: Sendable, Equatable, CustomStringConvertible {
    public let insertAfterWaypointIndex: Int
    public let viaCoordinate: RedactedGeoPoint
    public let viaHexId: UInt64
    public let clusterUnexploredCount: Int

    public var description: String { "FogCorridorViaDetour(<redacted>)" }
}

public struct ExactWaypointComputedRoute: Sendable, Equatable, CustomStringConvertible {
    public let routePoints: [RedactedGeoPoint]
    public let metrics: QuestRouteMetrics
    public let preferences: TraVerseRoutingPreferences
    public let usedFogDetourVia: Bool

    public init(
        routePoints: [RedactedGeoPoint],
        metrics: QuestRouteMetrics,
        preferences: TraVerseRoutingPreferences = .default,
        usedFogDetourVia: Bool = false
    ) {
        self.routePoints = routePoints
        self.metrics = metrics
        self.preferences = preferences
        self.usedFogDetourVia = usedFogDetourVia
    }

    public var description: String { "ExactWaypointComputedRoute(<redacted>)" }
}

public enum ExactWaypointRouteBuilder {
    public static let minWaypoints: Int = 1
    public static let maxWaypoints: Int = 8
    public static let maxUndoSnapshots: Int = 16
    public static let waypointDedupMeters: Double = 5.0
    public static let minHitRadiusMeters: Double = 12.0
    public static let maxHitRadiusMeters: Double = 90.0
    public static let defaultHitRadiusMeters: Double = 36.0
    public static let flattestElevationWeightKmPerMeter: Double = 0.05
    public static let moreFogMaxDetourRatio: Double = 1.30
    public static let moreFogMinLegMeters: Double = 1_200.0
    public static let moreFogCorridorWidthRatio: Double = 0.28
    public static let maxTvhxCorridorSamples: Int = 4_096

    private static let mapLibre512EquatorMetersPerPt: Double = 78_271.51696
    private static let metersPerDegLat: Double = 111_320.0
    private static let moreFogSemiMajorRatio: Double = 0.45
    private static let moreFogEndpointExclusionMeters: Double = 200.0
    private static let corridorLonBins: Int = 5
    private static let corridorLatBins: Int = 4

    public static func hitRadiusMetersForZoom(
        zoomLevel: Double,
        latitudeDeg: Double,
        touchRadiusPoints: Double = 24.0
    ) -> Double {
        guard zoomLevel.isFinite, latitudeDeg.isFinite, touchRadiusPoints.isFinite, touchRadiusPoints > 0 else {
            return defaultHitRadiusMeters
        }
        let clampedZoom = min(max(zoomLevel, 0.0), 22.0)
        let cosLat = max(0.05, cos(min(max(latitudeDeg, -85.0), 85.0) * .pi / 180.0))
        let metersPerPt = (mapLibre512EquatorMetersPerPt * cosLat) / pow(2.0, clampedZoom)
        return min(max(metersPerPt * touchRadiusPoints, minHitRadiusMeters), maxHitRadiusMeters)
    }

    public static func tapMap(
        tap: RedactedGeoPoint,
        current: [PlannedWaypoint],
        activePackBBox: RegionPackCatalogBBox?,
        hitRadiusMeters: Double = defaultHitRadiusMeters,
        label: String? = nil,
        nextId: () -> String = { TraVerseUuidV7Generator.generate() }
    ) -> ExactWaypointEditOutcome {
        guard isValidWgs84(tap) else { return .invalidCoordinate }
        if let bbox = activePackBBox, !contains(tap, in: bbox) {
            return .outsideRegionPack
        }
        let effectiveHitRadius = hitRadiusMeters.isFinite
            ? min(max(hitRadiusMeters, minHitRadiusMeters), maxHitRadiusMeters)
            : defaultHitRadiusMeters

        var nearestIdx: Int?
        var nearestDist = Double.infinity
        for (idx, pin) in current.enumerated() {
            let d = ManualHexRoutePlanner.haversineMeters(tap, pin.coordinate)
            if d <= effectiveHitRadius && d < nearestDist {
                nearestDist = d
                nearestIdx = idx
            }
        }
        if let hitIdx = nearestIdx {
            let hitId = current[hitIdx].id
            return .updated(current.filter { $0.id != hitId })
        }
        if current.count >= maxWaypoints {
            return .limitReached(maxWaypoints: maxWaypoints)
        }
        let added = PlannedWaypoint(id: nextId(), coordinate: tap, label: label)
        return .updated(current + [added])
    }

    public static func moveWaypoint(
        id: String,
        to newCoordinate: RedactedGeoPoint,
        current: [PlannedWaypoint],
        activePackBBox: RegionPackCatalogBBox?
    ) -> ExactWaypointEditOutcome {
        guard isValidWgs84(newCoordinate) else { return .invalidCoordinate }
        if let bbox = activePackBBox, !contains(newCoordinate, in: bbox) {
            return .outsideRegionPack
        }
        let updated = current.map { pin -> PlannedWaypoint in
            pin.id == id ? PlannedWaypoint(id: pin.id, coordinate: newCoordinate, label: pin.label) : pin
        }
        return .updated(updated)
    }

    public static func removeWaypoint(id: String, current: [PlannedWaypoint]) -> [PlannedWaypoint] {
        current.filter { $0.id != id }
    }

    public static func buildValhallaWaypoints(
        waypoints: [PlannedWaypoint],
        riderOrigin: RedactedGeoPoint? = nil,
        activePackBBox: RegionPackCatalogBBox? = nil,
        returnToOrigin: Bool = false,
        viewportOrigin: RedactedGeoPoint? = nil
    ) -> [RedactedGeoPoint] {
        guard !waypoints.isEmpty else { return [] }

        let inPackRiderOrigin: RedactedGeoPoint? = {
            guard let riderOrigin, isValidWgs84(riderOrigin) else { return nil }
            if let bbox = activePackBBox, !contains(riderOrigin, in: bbox) { return nil }
            return riderOrigin
        }()
        let inPackViewportOrigin: RedactedGeoPoint? = {
            guard let viewportOrigin, isValidWgs84(viewportOrigin) else { return nil }
            if let bbox = activePackBBox, !contains(viewportOrigin, in: bbox) { return nil }
            return viewportOrigin
        }()

        let effectiveOrigin: RedactedGeoPoint
        var rawWaypoints: [RedactedGeoPoint] = []
        rawWaypoints.reserveCapacity(waypoints.count + 2)

        if let origin = inPackRiderOrigin {
            effectiveOrigin = origin
            rawWaypoints.append(origin)
            for pin in waypoints { rawWaypoints.append(pin.coordinate) }
        } else if waypoints.count >= 2 {
            // INVARIANT: Pin 1 is Start when riderOrigin is absent/out-of-pack; never force activePackBBox center.
            effectiveOrigin = waypoints[0].coordinate
            for pin in waypoints { rawWaypoints.append(pin.coordinate) }
        } else if let origin = inPackViewportOrigin {
            effectiveOrigin = origin
            rawWaypoints.append(origin)
            rawWaypoints.append(waypoints[0].coordinate)
        } else {
            return []
        }

        var deduped: [RedactedGeoPoint] = []
        deduped.reserveCapacity(rawWaypoints.count + 1)
        for pt in rawWaypoints {
            if let prev = deduped.last, ManualHexRoutePlanner.haversineMeters(prev, pt) < waypointDedupMeters {
                continue
            }
            deduped.append(pt)
        }
        guard deduped.count >= 2 else { return [] }

        if returnToOrigin,
           let tail = deduped.last,
           ManualHexRoutePlanner.haversineMeters(tail, effectiveOrigin) >= waypointDedupMeters {
            deduped.append(effectiveOrigin)
        }
        return deduped
    }

    public static func flattestScore(distanceKm: Double, elevationGainMeters: Double) -> Double {
        let safeDist = distanceKm.isFinite ? max(0.0, distanceKm) : 0.0
        let safeGain = elevationGainMeters.isFinite ? max(0.0, elevationGainMeters) : 0.0
        return safeDist + flattestElevationWeightKmPerMeter * safeGain
    }

    public static func findMoreFogViaWaypoint(
        valhallaWaypoints: [RedactedGeoPoint],
        rideableSnapshot: RideableHexSnapshot,
        alreadyUnlockedHexIds: Set<UInt64>,
        hexCenterResolver: (UInt64) -> RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox? = nil
    ) -> FogCorridorViaDetour? {
        guard valhallaWaypoints.count >= 2, !rideableSnapshot.isEmpty else { return nil }

        var longestIdx = -1
        var longestMeters = 0.0
        for i in 0..<(valhallaWaypoints.count - 1) {
            let d = ManualHexRoutePlanner.haversineMeters(valhallaWaypoints[i], valhallaWaypoints[i + 1])
            if d > longestMeters {
                longestMeters = d
                longestIdx = i
            }
        }
        guard longestIdx >= 0, longestMeters >= moreFogMinLegMeters else { return nil }

        let legStart = valhallaWaypoints[longestIdx]
        let legEnd = valhallaWaypoints[longestIdx + 1]
        let midLat = (legStart.latDeg + legEnd.latDeg) * 0.5
        let dLonLeg = normalizeDeltaLon(legEnd.lonDeg - legStart.lonDeg)
        let midLon = normalizeLon(legStart.lonDeg + dLonLeg * 0.5)
        let cosMidLat = max(1e-4, cos(midLat * .pi / 180.0))

        let ax = normalizeDeltaLon(legStart.lonDeg - midLon) * cosMidLat * metersPerDegLat
        let ay = (legStart.latDeg - midLat) * metersPerDegLat
        let bx = normalizeDeltaLon(legEnd.lonDeg - midLon) * cosMidLat * metersPerDegLat
        let by = (legEnd.latDeg - midLat) * metersPerDegLat
        let vx = bx - ax
        let vy = by - ay
        let planarLen = hypot(vx, vy)
        guard planarLen.isFinite, planarLen >= moreFogMinLegMeters * 0.5 else { return nil }

        let ux = vx / planarLen
        let uy = vy / planarLen
        let px = -uy
        let py = ux

        let semiMajor = longestMeters * moreFogSemiMajorRatio
        let semiMinor = longestMeters * moreFogCorridorWidthRatio
        let totalBins = corridorLonBins * corridorLatBins
        var binCounts = [Int](repeating: 0, count: totalBins)
        var binSumS = [Double](repeating: 0.0, count: totalBins)
        var binSumT = [Double](repeating: 0.0, count: totalBins)

        struct CorridorCell {
            let hexId: UInt64
            let center: RedactedGeoPoint
            let s: Double
            let t: Double
            let binIndex: Int
        }
        var corridorCells: [CorridorCell] = []
        let count = rideableSnapshot.count
        let strideStep = max(1, (count + maxTvhxCorridorSamples - 1) / maxTvhxCorridorSamples)

        var idx = 0
        while idx < count {
            let raw = rideableSnapshot.sortedH3Ids[idx]
            if raw != 0 && !alreadyUnlockedHexIds.contains(raw),
               let center = hexCenterResolver(raw),
               activePackBBox == nil || contains(center, in: activePackBBox!) {
                let cx = normalizeDeltaLon(center.lonDeg - midLon) * cosMidLat * metersPerDegLat
                let cy = (center.latDeg - midLat) * metersPerDegLat
                let s = cx * ux + cy * uy
                let t = cx * px + cy * py
                let ellipseVal = (s / semiMajor) * (s / semiMajor) + (t / semiMinor) * (t / semiMinor)
                if ellipseVal <= 1.0 &&
                    ManualHexRoutePlanner.haversineMeters(center, legStart) >= moreFogEndpointExclusionMeters &&
                    ManualHexRoutePlanner.haversineMeters(center, legEnd) >= moreFogEndpointExclusionMeters {
                    let lonBin = min(max(Int(((s + semiMajor) / (2.0 * semiMajor)) * Double(corridorLonBins)), 0), corridorLonBins - 1)
                    let latBin = min(max(Int(((t + semiMinor) / (2.0 * semiMinor)) * Double(corridorLatBins)), 0), corridorLatBins - 1)
                    let binIdx = lonBin * corridorLatBins + latBin
                    binCounts[binIdx] += 1
                    binSumS[binIdx] += s
                    binSumT[binIdx] += t
                    corridorCells.append(CorridorCell(hexId: raw, center: center, s: s, t: t, binIndex: binIdx))
                }
            }
            idx += strideStep
        }

        guard !corridorCells.isEmpty else { return nil }
        var bestBin = -1
        var bestCount = 0
        var bestAbsT = -1.0
        for bin in 0..<totalBins where binCounts[bin] > 0 {
            let c = binCounts[bin]
            let meanAbsT = abs(binSumT[bin] / Double(c))
            if c > bestCount || (c == bestCount && meanAbsT > bestAbsT) {
                bestCount = c
                bestAbsT = meanAbsT
                bestBin = bin
            }
        }
        guard bestBin >= 0 else { return nil }

        let targetS = binSumS[bestBin] / Double(bestCount)
        let targetT = binSumT[bestBin] / Double(bestCount)
        var winner: CorridorCell?
        var bestDistSq = Double.infinity
        for cell in corridorCells where cell.binIndex == bestBin {
            let ds = cell.s - targetS
            let dt = cell.t - targetT
            let dSq = ds * ds + dt * dt
            if dSq < bestDistSq {
                bestDistSq = dSq
                winner = cell
            }
        }
        guard let chosen = winner else { return nil }
        return FogCorridorViaDetour(
            insertAfterWaypointIndex: longestIdx,
            viaCoordinate: chosen.center,
            viaHexId: chosen.hexId,
            clusterUnexploredCount: bestCount
        )
    }

    public static func selectBestCandidate(
        candidates: [[RedactedGeoPoint]],
        preferences: TraVerseRoutingPreferences,
        detourCandidate: [RedactedGeoPoint]? = nil,
        alreadyUnlockedHexIds: Set<UInt64> = [],
        nativeCore: (any NativeCoreBridging)? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        profile: BikeValhallaProfile = .city,
        regionName: String = "Атлас",
        waypointCount: Int = 0,
        returnToOrigin: Bool = false
    ) -> ExactWaypointComputedRoute? {
        guard let primaryPoints = candidates.first, primaryPoints.count >= 2 else { return nil }
        let title = sectorTitle(waypointCount: waypointCount, returnToOrigin: returnToOrigin)

        func evaluate(_ pts: [RedactedGeoPoint], usedDetour: Bool) -> ExactWaypointComputedRoute {
            let metrics = QuestRouteMetricsCalculator.compute(
                routePoints: pts,
                alreadyUnlockedCells: alreadyUnlockedHexIds,
                nativeCore: nativeCore,
                elevationProvider: elevationProvider,
                profile: profile,
                regionName: regionName,
                sectorTitle: title
            )
            return ExactWaypointComputedRoute(
                routePoints: pts,
                metrics: metrics,
                preferences: preferences,
                usedFogDetourVia: usedDetour
            )
        }

        let primaryEval = evaluate(primaryPoints, usedDetour: false)

        switch preferences.optimization {
        case .fastest:
            return primaryEval

        case .flattest:
            var best = primaryEval
            var bestScore = flattestScore(
                distanceKm: primaryEval.metrics.distanceKm,
                elevationGainMeters: primaryEval.metrics.elevationGainMeters
            )
            for alt in candidates.dropFirst() where alt.count >= 2 {
                let eval = evaluate(alt, usedDetour: false)
                guard eval.metrics.distanceMeters > 0 else { continue }
                let score = flattestScore(
                    distanceKm: eval.metrics.distanceKm,
                    elevationGainMeters: eval.metrics.elevationGainMeters
                )
                if score < bestScore {
                    bestScore = score
                    best = eval
                }
            }
            return best

        case .moreFog:
            let primaryDist = primaryEval.metrics.distanceMeters
            let maxAllowed = primaryDist > 0 ? primaryDist * moreFogMaxDetourRatio : Double.infinity
            var pool: [ExactWaypointComputedRoute] = [primaryEval]
            for alt in candidates.dropFirst() where alt.count >= 2 {
                pool.append(evaluate(alt, usedDetour: false))
            }
            if let detourCandidate, detourCandidate.count >= 2 {
                pool.append(evaluate(detourCandidate, usedDetour: true))
            }
            var best = primaryEval
            for eval in pool.dropFirst() {
                let dist = eval.metrics.distanceMeters
                if (primaryDist > 0 && dist <= 0) || dist > maxAllowed { continue }
                if eval.metrics.newHexCount > best.metrics.newHexCount ||
                    (eval.metrics.newHexCount == best.metrics.newHexCount && dist < best.metrics.distanceMeters) {
                    best = eval
                }
            }
            return best
        }
    }

    public static func sectorTitle(waypointCount: Int, returnToOrigin: Bool) -> String {
        let prefix = returnToOrigin ? "Петля" : "Маршрут"
        guard waypointCount > 0 else { return "Свой \(prefix)" }
        let mod100 = waypointCount % 100
        let mod10 = waypointCount % 10
        let noun: String
        if (11...14).contains(mod100) { noun = "точек" }
        else if mod10 == 1 { noun = "точка" }
        else if (2...4).contains(mod10) { noun = "точки" }
        else { noun = "точек" }
        return "\(prefix) · \(waypointCount) \(noun)"
    }

    public static func serializePlannedRouteGpx(
        routeName: String,
        routePoints: [RedactedGeoPoint],
        waypoints: [PlannedWaypoint],
        metadataDescription: String? = nil,
        elevationProvider: NativeElevationProvider? = nil
    ) throws -> String {
        let pseudoHexes = waypoints.enumerated().map { idx, pin in
            ManualSelectedRouteHex(hexId: UInt64(idx + 1), center: pin.coordinate, isUnexplored: true)
        }
        let names = waypoints.enumerated().map { idx, pin in
            pin.label ?? "Точка \(idx + 1)"
        }
        return try ManualHexRoutePlanner.serializePlannedRouteGpx(
            routeName: routeName,
            routePoints: routePoints,
            selectedHexes: pseudoHexes,
            waypointNames: names,
            metadataDescription: metadataDescription,
            elevationProvider: elevationProvider
        )
    }

    private static func isValidWgs84(_ pt: RedactedGeoPoint) -> Bool {
        pt.latDeg.isFinite && pt.lonDeg.isFinite
            && (-90.0...90.0).contains(pt.latDeg)
            && (-180.0...180.0).contains(pt.lonDeg)
    }

    private static func contains(_ pt: RedactedGeoPoint, in bbox: RegionPackCatalogBBox) -> Bool {
        pt.latDeg >= bbox.minLat && pt.latDeg <= bbox.maxLat
            && pt.lonDeg >= bbox.minLon && pt.lonDeg <= bbox.maxLon
    }

    private static func normalizeDeltaLon(_ delta: Double) -> Double {
        var d = delta
        while d > 180.0 { d -= 360.0 }
        while d < -180.0 { d += 360.0 }
        return d
    }

    private static func normalizeLon(_ lon: Double) -> Double {
        ((lon + 540.0).truncatingRemainder(dividingBy: 360.0)) - 180.0
    }
}

// MARK: - v1.3-H Smart Fog-Seeking Loop Generator (15 / 30 / 50 km)

public enum LoopDistancePreset: Int, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {
    case short15Km = 15
    case medium30Km = 30
    case long50Km = 50

    public var id: Int { rawValue }
    public var targetKm: Int { rawValue }
    public var targetMeters: Double { Double(rawValue) * 1_000.0 }
    public var labelRu: String { "\(rawValue) км" }
}

public enum FogLoopStrategy: String, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {
    case maxNewHexes = "MAX_NEW_HEXES"
    case fastRecon = "FAST_RECON"

    public var id: String { rawValue }
    public var labelRu: String {
        switch self {
        case .maxNewHexes: return "Максимум тумана"
        case .fastRecon: return "Быстрая разведка"
        }
    }
}

public struct SmartFogLoopCandidate: Sendable, Equatable, CustomStringConvertible {
    public let waypoints: [RedactedGeoPoint]
    public let anchorHexIds: [UInt64]
    public let sectorIndex: Int
    public let sectorTitleRu: String
    public let preset: LoopDistancePreset
    public let strategy: FogLoopStrategy

    public var description: String { "SmartFogLoopCandidate(<redacted>)" }
}

public struct SmartFogLoopResult: Sendable, Equatable, CustomStringConvertible {
    public let routePoints: [RedactedGeoPoint]
    public let metrics: QuestRouteMetrics
    public let candidate: SmartFogLoopCandidate
    public let distanceErrorRatio: Double

    public var description: String { "SmartFogLoopResult(<redacted>)" }
}

public struct SectorFogScore: Sendable, Equatable {
    public let sectorIndex: Int
    public let centerBearingDeg: Double
    public let sectorTitleRu: String
    public let score: Double
    public let unexploredSampleCount: Int
    public let frontierSampleCount: Int
}

public enum SmartFogLoopGenerator {
    public static let sectorCount: Int = 12
    public static let maxScoringSamples: Int = 4_096
    public static let frontierExpansionBonus: Double = 0.75
    public static let frontierProximityMeters: Double = 1_200.0
    public static let fastReconSlopePenaltyPerMeter: Double = 0.015
    public static let primarySnapRadiusMeters: Double = 900.0
    public static let fallbackSnapRadiusMeters: Double = 1_200.0
    public static let waypointDedupMeters: Double = 250.0
    public static let calibrationErrorThreshold: Double = 0.18
    public static let calibrationMinScale: Double = 0.55
    public static let calibrationMaxScale: Double = 1.65

    private static let circuityMaxNewHexes: Double = 1.36
    private static let circuityFastRecon: Double = 1.28
    private static let petal3PerimeterUnit: Double = 3.15
    private static let teardrop2PerimeterUnit: Double = 2.84
    private static let clover4PerimeterUnit: Double = 4.60
    private static let bboxSafetyMarginFraction: Double = 0.08
    private static let maxBboxSafetyMarginMeters: Double = 400.0
    private static let metersPerDegLat: Double = 111_320.0
    private static let earthRadiusMeters: Double = 6_371_008.8

    private static let sectorTitlesRu: [String] = [
        "Северная петля",
        "Северо-восточная петля",
        "Восточная петля",
        "Восточный круг",
        "Юго-восточная петля",
        "Юго-восточный круг",
        "Южная петля",
        "Юго-западная петля",
        "Западный круг",
        "Западная петля",
        "Северо-западная петля",
        "Северо-западный круг",
    ]

    private struct SampledCell {
        let h3: UInt64
        let center: RedactedGeoPoint
        let elevationMeters: Int?
        let isUnlocked: Bool
    }

    private struct SafeBounds {
        let minLat: Double
        let maxLat: Double
        let minLon: Double
        let maxLon: Double

        func clamp(_ pt: RedactedGeoPoint) -> RedactedGeoPoint {
            RedactedGeoPoint(
                latDeg: min(max(pt.latDeg, minLat), maxLat),
                lonDeg: min(max(pt.lonDeg, minLon), maxLon)
            )
        }
    }

    public static func resolveOrigin(
        riderOrigin: RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox?
    ) -> RedactedGeoPoint? {
        guard let riderOrigin else {
            guard let bbox = activePackBBox else { return nil }
            return RedactedGeoPoint(latDeg: (bbox.minLat + bbox.maxLat) * 0.5, lonDeg: (bbox.minLon + bbox.maxLon) * 0.5)
        }
        guard let bbox = activePackBBox else { return riderOrigin }
        if riderOrigin.latDeg >= bbox.minLat && riderOrigin.latDeg <= bbox.maxLat &&
            riderOrigin.lonDeg >= bbox.minLon && riderOrigin.lonDeg <= bbox.maxLon {
            return riderOrigin
        }
        return safeBoundsFor(bbox).clamp(riderOrigin)
    }

    public static func planCandidate(
        riderOrigin: RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy = .maxNewHexes,
        rideableSnapshot: RideableHexSnapshot = .empty,
        unlockedHexIds: Set<UInt64> = [],
        hexCenterResolver: (UInt64) -> RedactedGeoPoint?,
        cellResolver: ((RedactedGeoPoint) -> UInt64?)? = nil,
        variantIndex: Int = 0,
        radiusScale: Double = 1.0,
        rankedSectorOffset: Int = 0
    ) -> SmartFogLoopCandidate? {
        guard let origin = resolveOrigin(riderOrigin: riderOrigin, activePackBBox: activePackBBox) else { return nil }
        let sampled = sampleRideableCells(snapshot: rideableSnapshot, unlocked: unlockedHexIds, centerResolver: hexCenterResolver)
        let ranked = scoreSectors(
            origin: origin,
            bbox: activePackBBox,
            preset: preset,
            strategy: strategy,
            snapshot: rideableSnapshot,
            sampled: sampled,
            unlocked: unlockedHexIds,
            centerResolver: hexCenterResolver,
            cellResolver: cellResolver
        )
        let chosenIdx = positiveMod(variantIndex + rankedSectorOffset, ranked.count)
        return buildCandidate(
            origin: origin,
            bbox: activePackBBox,
            preset: preset,
            strategy: strategy,
            sector: ranked[chosenIdx],
            sampled: sampled,
            unlocked: unlockedHexIds,
            radiusScale: radiusScale
        )
    }

    public static func generateLoop(
        riderOrigin: RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy = .maxNewHexes,
        bikeProfile: BikeValhallaProfile,
        regionName: String,
        rideableSnapshot: RideableHexSnapshot,
        unlockedHexIds: Set<UInt64>,
        hexCenterResolver: (UInt64) -> RedactedGeoPoint?,
        cellResolver: ((RedactedGeoPoint) -> UInt64?)? = nil,
        nativeCore: (any NativeCoreBridging)? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        variantIndex: Int = 0,
        routeBuilder: ([RedactedGeoPoint]) -> [RedactedGeoPoint]?
    ) -> SmartFogLoopResult? {
        guard let origin = resolveOrigin(riderOrigin: riderOrigin, activePackBBox: activePackBBox) else { return nil }
        let sampled = sampleRideableCells(snapshot: rideableSnapshot, unlocked: unlockedHexIds, centerResolver: hexCenterResolver)
        let ranked = scoreSectors(
            origin: origin,
            bbox: activePackBBox,
            preset: preset,
            strategy: strategy,
            snapshot: rideableSnapshot,
            sampled: sampled,
            unlocked: unlockedHexIds,
            centerResolver: hexCenterResolver,
            cellResolver: cellResolver
        )

        var activeSector = ranked[positiveMod(variantIndex, ranked.count)]
        var cand1 = buildCandidate(
            origin: origin,
            bbox: activePackBBox,
            preset: preset,
            strategy: strategy,
            sector: activeSector,
            sampled: sampled,
            unlocked: unlockedHexIds,
            radiusScale: 1.0
        )
        var route1 = routeBuilder(cand1.waypoints)
        if route1 == nil || (route1?.count ?? 0) < 2 {
            activeSector = ranked[positiveMod(variantIndex + 1, ranked.count)]
            cand1 = buildCandidate(
                origin: origin,
                bbox: activePackBBox,
                preset: preset,
                strategy: strategy,
                sector: activeSector,
                sampled: sampled,
                unlocked: unlockedHexIds,
                radiusScale: 1.0
            )
            route1 = routeBuilder(cand1.waypoints)
        }
        guard let validRoute1 = route1, validRoute1.count >= 2 else { return nil }

        func evaluate(_ pts: [RedactedGeoPoint], candidate: SmartFogLoopCandidate) -> SmartFogLoopResult {
            let metrics = QuestRouteMetricsCalculator.compute(
                routePoints: pts,
                alreadyUnlockedCells: unlockedHexIds,
                nativeCore: nativeCore,
                elevationProvider: elevationProvider,
                profile: bikeProfile,
                regionName: regionName,
                sectorTitle: candidate.sectorTitleRu
            )
            let errorRatio = abs(metrics.distanceMeters - preset.targetMeters) / max(1.0, preset.targetMeters)
            return SmartFogLoopResult(routePoints: pts, metrics: metrics, candidate: candidate, distanceErrorRatio: errorRatio)
        }

        let res1 = evaluate(validRoute1, candidate: cand1)
        if res1.distanceErrorRatio <= calibrationErrorThreshold || res1.metrics.distanceMeters <= 0 {
            return res1
        }

        let scale = min(max(preset.targetMeters / res1.metrics.distanceMeters, calibrationMinScale), calibrationMaxScale)
        let cand2 = buildCandidate(
            origin: origin,
            bbox: activePackBBox,
            preset: preset,
            strategy: strategy,
            sector: activeSector,
            sampled: sampled,
            unlocked: unlockedHexIds,
            radiusScale: scale
        )
        guard let validRoute2 = routeBuilder(cand2.waypoints), validRoute2.count >= 2 else {
            return res1
        }
        let res2 = evaluate(validRoute2, candidate: cand2)
        let u1 = computeLoopUtility(res1)
        let u2 = computeLoopUtility(res2)
        return (u2 > u1 || (u2 == u1 && res2.distanceErrorRatio < res1.distanceErrorRatio)) ? res2 : res1
    }

    public static func computeLoopUtility(_ result: SmartFogLoopResult) -> Double {
        let km = max(1.0, result.metrics.distanceKm)
        return 2.0 * (Double(result.metrics.newHexCount) / km) - 3.5 * result.distanceErrorRatio
    }

    private static func sampleRideableCells(
        snapshot: RideableHexSnapshot,
        unlocked: Set<UInt64>,
        centerResolver: (UInt64) -> RedactedGeoPoint?
    ) -> [SampledCell] {
        guard !snapshot.isEmpty else { return [] }
        let strideStep = max(1, (snapshot.count + maxScoringSamples - 1) / maxScoringSamples)
        var out: [SampledCell] = []
        out.reserveCapacity((snapshot.count + strideStep - 1) / strideStep)
        var i = 0
        while i < snapshot.count {
            let raw = snapshot.sortedH3Ids[i]
            if raw != 0, let center = centerResolver(raw) {
                let rawElev = snapshot.elevationsMeters[i]
                let elev = RideableHexSnapshot.isValidElevationMeters(rawElev) ? Int(rawElev) : nil
                out.append(SampledCell(h3: raw, center: center, elevationMeters: elev, isUnlocked: unlocked.contains(raw)))
            }
            i += strideStep
        }
        return out
    }

    private static func scoreSectors(
        origin: RedactedGeoPoint,
        bbox: RegionPackCatalogBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        snapshot: RideableHexSnapshot,
        sampled: [SampledCell],
        unlocked: Set<UInt64>,
        centerResolver: (UInt64) -> RedactedGeoPoint?,
        cellResolver: ((RedactedGeoPoint) -> UInt64?)?
    ) -> [SectorFogScore] {
        let baseRadius = baseIdealRadiusMeters(preset: preset, strategy: strategy)
        let effectiveRadius: Double = {
            guard let bbox else { return baseRadius }
            let safe = safeBoundsFor(bbox)
            let clamped = safe.clamp(origin)
            var maxClear = 0.0
            for s in 0..<sectorCount {
                maxClear = max(maxClear, directionalClearanceMeters(from: clamped, bearingDeg: Double(s) * 30.0, bounds: safe))
            }
            return maxClear > 0 ? min(baseRadius, maxClear) : baseRadius
        }()
        let minBand = effectiveRadius * 0.35
        let maxBand = effectiveRadius * 1.30

        var scores = [Double](repeating: 0.0, count: sectorCount)
        var unexploredCounts = [Int](repeating: 0, count: sectorCount)
        var frontierCounts = [Int](repeating: 0, count: sectorCount)

        if !sampled.isEmpty {
            let originElev = cellResolver?(origin).flatMap { snapshot.elevationOrNull($0) }
            let unlockedCenters: [RedactedGeoPoint] = {
                guard !unlocked.isEmpty else { return [] }
                let step = max(1, (unlocked.count + 255) / 256)
                var list: [RedactedGeoPoint] = []
                for (idx, h) in unlocked.enumerated() where idx % step == 0 {
                    if let c = centerResolver(h) { list.append(c) }
                }
                return list
            }()
            for cell in sampled where !cell.isUnlocked {
                let d = ManualHexRoutePlanner.haversineMeters(origin, cell.center)
                if d < minBand || d > maxBand { continue }
                let bearing = forwardAzimuthDeg(from: origin, to: cell.center)
                let sectorIdx = sectorIndexForBearing(bearing)
                var w = 1.0
                if unlockedCenters.contains(where: { ManualHexRoutePlanner.haversineMeters(cell.center, $0) <= frontierProximityMeters }) {
                    w += frontierExpansionBonus
                    frontierCounts[sectorIdx] += 1
                }
                if strategy == .fastRecon, let originElev, let cellElev = cell.elevationMeters {
                    w = max(0.05, w - fastReconSlopePenaltyPerMeter * Double(abs(cellElev - originElev)))
                }
                scores[sectorIdx] += w
                unexploredCounts[sectorIdx] += 1
            }
        }

        return (0..<sectorCount).map { idx in
            SectorFogScore(
                sectorIndex: idx,
                centerBearingDeg: Double(idx) * 30.0,
                sectorTitleRu: sectorTitlesRu[idx],
                score: scores[idx],
                unexploredSampleCount: unexploredCounts[idx],
                frontierSampleCount: frontierCounts[idx]
            )
        }.sorted { lhs, rhs in
            if abs(lhs.score - rhs.score) > 1e-9 { return lhs.score > rhs.score }
            return lhs.sectorIndex < rhs.sectorIndex
        }
    }

    private static func buildCandidate(
        origin: RedactedGeoPoint,
        bbox: RegionPackCatalogBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        sector: SectorFogScore,
        sampled: [SampledCell],
        unlocked: Set<UInt64>,
        radiusScale: Double
    ) -> SmartFogLoopCandidate {
        let safeScale = (radiusScale.isFinite && radiusScale > 0) ? radiusScale : 1.0
        let safeBounds = bbox.map(safeBoundsFor)
        let anchorOrigin = safeBounds?.clamp(origin) ?? origin
        let baseRadius = baseIdealRadiusMeters(preset: preset, strategy: strategy) * safeScale
        let circuity = strategy == .maxNewHexes ? circuityMaxNewHexes : circuityFastRecon

        var angles: [Double]
        var radii: [Double]

        let centerClearance = safeBounds.map { directionalClearanceMeters(from: anchorOrigin, bearingDeg: sector.centerBearingDeg, bounds: $0) } ?? Double.infinity
        if let safeBounds, baseRadius > centerClearance {
            let cloverRadius = (preset.targetMeters / (circuity * clover4PerimeterUnit)) * safeScale
            let rawAngles = [-75.0, -25.0, 25.0, 75.0].map { normalizeDegrees(sector.centerBearingDeg + $0) }
            angles = rawAngles
            radii = rawAngles.map { angle in
                min(cloverRadius, max(350.0, directionalClearanceMeters(from: anchorOrigin, bearingDeg: angle, bounds: safeBounds)))
            }
        } else {
            let offsets: [(Double, Double)] = strategy == .maxNewHexes
                ? [(-35.0, 0.92), (0.0, 1.0), (35.0, 0.92)]
                : [(-24.0, 1.0), (24.0, 1.0)]
            angles = offsets.map { normalizeDegrees(sector.centerBearingDeg + $0.0) }
            radii = zip(angles, offsets).map { angle, pair in
                let desired = baseRadius * pair.1
                if let safeBounds {
                    return min(desired, max(350.0, directionalClearanceMeters(from: anchorOrigin, bearingDeg: angle, bounds: safeBounds)))
                }
                return desired
            }
        }

        var waypoints: [RedactedGeoPoint] = [origin]
        var anchorHexIds: [UInt64] = []
        for (angle, radius) in zip(angles, radii) {
            let raw = destinationPoint(from: anchorOrigin, bearingDeg: angle, distanceMeters: radius)
            let clamped = safeBounds?.clamp(raw) ?? raw
            let snapped = snapToRideable(anchor: clamped, sampled: sampled, unlocked: unlocked)
            let pt = snapped?.0 ?? clamped
            if let prev = waypoints.last,
               ManualHexRoutePlanner.haversineMeters(prev, pt) >= waypointDedupMeters,
               ManualHexRoutePlanner.haversineMeters(origin, pt) >= waypointDedupMeters {
                waypoints.append(pt)
                if let h3 = snapped?.1 { anchorHexIds.append(h3) }
            }
        }
        if waypoints.count == 1, let firstAngle = angles.first, let firstRadius = radii.first {
            let raw = destinationPoint(from: anchorOrigin, bearingDeg: firstAngle, distanceMeters: firstRadius)
            let fallback = safeBounds?.clamp(raw) ?? raw
            if fallback != origin { waypoints.append(fallback) }
        }
        waypoints.append(origin)

        return SmartFogLoopCandidate(
            waypoints: waypoints,
            anchorHexIds: anchorHexIds,
            sectorIndex: sector.sectorIndex,
            sectorTitleRu: sector.sectorTitleRu,
            preset: preset,
            strategy: strategy
        )
    }

    private static func snapToRideable(
        anchor: RedactedGeoPoint,
        sampled: [SampledCell],
        unlocked: Set<UInt64>
    ) -> (RedactedGeoPoint, UInt64)? {
        guard !sampled.isEmpty else { return nil }
        var bestUnexplored: (SampledCell, Double)?
        var bestAny: (SampledCell, Double)?
        for cell in sampled {
            let d = ManualHexRoutePlanner.haversineMeters(anchor, cell.center)
            if !cell.isUnlocked && !unlocked.contains(cell.h3) && d <= primarySnapRadiusMeters {
                if bestUnexplored == nil || d < bestUnexplored!.1 { bestUnexplored = (cell, d) }
            }
            if d <= fallbackSnapRadiusMeters {
                if bestAny == nil || d < bestAny!.1 { bestAny = (cell, d) }
            }
        }
        if let hit = bestUnexplored { return (hit.0.center, hit.0.h3) }
        if let hit = bestAny { return (hit.0.center, hit.0.h3) }
        return nil
    }

    private static func baseIdealRadiusMeters(preset: LoopDistancePreset, strategy: FogLoopStrategy) -> Double {
        let circuity = strategy == .maxNewHexes ? circuityMaxNewHexes : circuityFastRecon
        let perimeterUnit = strategy == .maxNewHexes ? petal3PerimeterUnit : teardrop2PerimeterUnit
        return preset.targetMeters / (circuity * perimeterUnit)
    }

    private static func safeBoundsFor(_ bbox: RegionPackCatalogBBox) -> SafeBounds {
        let midLat = (bbox.minLat + bbox.maxLat) * 0.5
        let cosLat = max(1e-4, cos(midLat * .pi / 180.0))
        let maxLatMarginDeg = maxBboxSafetyMarginMeters / metersPerDegLat
        let maxLonMarginDeg = maxBboxSafetyMarginMeters / (metersPerDegLat * cosLat)
        let latMargin = min((bbox.maxLat - bbox.minLat) * bboxSafetyMarginFraction, maxLatMarginDeg)
        let lonMargin = min((bbox.maxLon - bbox.minLon) * bboxSafetyMarginFraction, maxLonMarginDeg)
        return SafeBounds(
            minLat: bbox.minLat + latMargin,
            maxLat: bbox.maxLat - latMargin,
            minLon: bbox.minLon + lonMargin,
            maxLon: bbox.maxLon - lonMargin
        )
    }

    private static func directionalClearanceMeters(from origin: RedactedGeoPoint, bearingDeg: Double, bounds: SafeBounds) -> Double {
        let rad = bearingDeg * .pi / 180.0
        let cosLat = max(1e-4, cos(origin.latDeg * .pi / 180.0))
        let north = cos(rad)
        let east = sin(rad)
        var maxDist = Double.infinity
        if north > 1e-6 {
            maxDist = min(maxDist, max(0.0, (bounds.maxLat - origin.latDeg) * metersPerDegLat) / north)
        } else if north < -1e-6 {
            maxDist = min(maxDist, max(0.0, (origin.latDeg - bounds.minLat) * metersPerDegLat) / (-north))
        }
        if east > 1e-6 {
            maxDist = min(maxDist, max(0.0, (bounds.maxLon - origin.lonDeg) * metersPerDegLat * cosLat) / east)
        } else if east < -1e-6 {
            maxDist = min(maxDist, max(0.0, (origin.lonDeg - bounds.minLon) * metersPerDegLat * cosLat) / (-east))
        }
        return maxDist.isFinite ? max(0.0, maxDist) : 0.0
    }

    private static func destinationPoint(from origin: RedactedGeoPoint, bearingDeg: Double, distanceMeters: Double) -> RedactedGeoPoint {
        let rad = bearingDeg * .pi / 180.0
        let ang = distanceMeters / earthRadiusMeters
        let lat1 = origin.latDeg * .pi / 180.0
        let lon1 = origin.lonDeg * .pi / 180.0
        let sinLat2 = sin(lat1) * cos(ang) + cos(lat1) * sin(ang) * cos(rad)
        let lat2 = asin(min(1.0, max(-1.0, sinLat2)))
        let y = sin(rad) * sin(ang) * cos(lat1)
        let x = cos(ang) - sin(lat1) * sin(lat2)
        let lon2 = lon1 + atan2(y, x)
        return RedactedGeoPoint(latDeg: lat2 * 180.0 / .pi, lonDeg: lon2 * 180.0 / .pi)
    }

    private static func forwardAzimuthDeg(from a: RedactedGeoPoint, to b: RedactedGeoPoint) -> Double {
        let lat1 = a.latDeg * .pi / 180.0
        let lat2 = b.latDeg * .pi / 180.0
        let dLon = (b.lonDeg - a.lonDeg) * .pi / 180.0
        let y = sin(dLon) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return normalizeDegrees(atan2(y, x) * 180.0 / .pi)
    }

    private static func normalizeDegrees(_ deg: Double) -> Double {
        guard deg.isFinite else { return 0.0 }
        let w = (deg.truncatingRemainder(dividingBy: 360.0) + 360.0).truncatingRemainder(dividingBy: 360.0)
        return (w == 360.0 || w == -0.0) ? 0.0 : w
    }

    private static func sectorIndexForBearing(_ bearingDeg: Double) -> Int {
        Int(((normalizeDegrees(bearingDeg) + 15.0) / 30.0).rounded(.down)) % sectorCount
    }

    private static func positiveMod(_ value: Int, _ mod: Int) -> Int {
        guard mod > 0 else { return 0 }
        let r = value % mod
        return r < 0 ? r + mod : r
    }
}

// MARK: - v1.3-J Map Camera Heading-Up, 8s Auto-Recenter, Compass, GPS Accuracy & Offline Coverage

public enum MapCameraTrackingMode: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case freePan = "FREE_PAN"
    case followNorthUp = "FOLLOW_NORTH_UP"
    case followHeadingUp = "FOLLOW_HEADING_UP"
}

public enum GpsSignalQuality: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case excellent
    case good
    case weak
    case poorFiltered
    case noSignal

    public var isDegraded: Bool {
        self == .weak || self == .poorFiltered || self == .noSignal
    }

    public var badgeLabelRu: String {
        switch self {
        case .excellent: return "GPS отл"
        case .good: return "GPS норм"
        case .weak: return "Слабый GPS"
        case .poorFiltered: return "Слабый GPS"
        case .noSignal: return "Нет GPS"
        }
    }
}

public enum OfflineCoverageStatus: String, CaseIterable, Codable, Sendable, Equatable, Hashable {
    case activePackCovered
    case otherDownloadedPackAvailable
    case worldOverviewOnly
    case noPackInstalled
}

public enum HeadingSource: String, Sendable, Equatable {
    case gpsCourse
    case displacementAzimuth
    case compass
    case heldLastStable
    case none
}

public struct ResolvedHeading: Sendable, Equatable {
    public let headingDeg: Double?
    public let source: HeadingSource
    public let smoothingAlpha: Double
}

public struct PackCoverageCandidate: Sendable, Equatable, CustomStringConvertible {
    public let packId: String
    public let name: String
    public let bbox: RegionPackCatalogBBox
    public let isDownloaded: Bool

    public init(packId: String, name: String, bbox: RegionPackCatalogBBox, isDownloaded: Bool) {
        self.packId = packId
        self.name = name
        self.bbox = bbox
        self.isDownloaded = isDownloaded
    }

    public var description: String { "PackCoverageCandidate(<redacted>)" }
}

public struct OfflineCoverageAssessment: Sendable, Equatable, CustomStringConvertible {
    public let status: OfflineCoverageStatus
    public let activePackName: String?
    public let suggestedPackId: String?
    public let suggestedPackName: String?
    public let badgeTextRu: String

    public init(
        status: OfflineCoverageStatus,
        activePackName: String? = nil,
        suggestedPackId: String? = nil,
        suggestedPackName: String? = nil,
        badgeTextRu: String
    ) {
        self.status = status
        self.activePackName = activePackName
        self.suggestedPackId = suggestedPackId
        self.suggestedPackName = suggestedPackName
        self.badgeTextRu = badgeTextRu
    }

    public var description: String { "OfflineCoverageAssessment(<redacted>)" }
}

public struct CameraTrackingSnapshot: Sendable, Equatable, CustomStringConvertible {
    public let mode: MapCameraTrackingMode
    public let resumeModeAfterAutoRecenter: MapCameraTrackingMode
    public let cameraBearingDeg: Double
    public let cameraPitchDeg: Double
    public let smoothedHeadingDeg: Double?
    public let headingSource: HeadingSource
    public let freePanStartedAtMs: Int64?
    public let autoRecenterRemainingSeconds: Int?
    public let shouldShowCompassRose: Bool
    public let animateCamera: Bool

    public var description: String { "CameraTrackingSnapshot(<redacted>)" }
}

public final class MapCameraTrackingEngine: @unchecked Sendable {
    public static let movingSpeedThresholdMps: Double = 1.5
    public static let minDisplacementAzimuthMeters: Double = 4.0
    public static let maxCompassAccuracyDeg: Double = 35.0
    public static let headingDeadbandDeg: Double = 2.0
    public static let compassVisibilityThresholdDeg: Double = 2.0
    public static let alphaMovingGps: Double = 0.30
    public static let alphaCompass: Double = 0.16
    public static let hudAutoRecenterMs: Int64 = 8_000
    public static let headingUpPitchDeg: Double = 50.0
    public static let gpsStaleTimeoutMs: Int64 = 12_000

    private var mode: MapCameraTrackingMode
    private var resumeMode: MapCameraTrackingMode
    private var manualCameraBearingDeg: Double = 0.0
    private var manualPitchOverrideDeg: Double?
    private var smoothedHeadingDeg: Double?
    private var lastHeadingSource: HeadingSource = .none
    private var freePanStartedAtMs: Int64?
    private var lastDisplacementAnchor: RedactedGeoPoint?
    private var reduceMotionEnabled: Bool

    public init(initialMode: MapCameraTrackingMode = .followNorthUp, reduceMotion: Bool = false) {
        self.mode = initialMode
        self.resumeMode = initialMode == .freePan ? .followHeadingUp : initialMode
        self.reduceMotionEnabled = reduceMotion
    }

    public func currentSnapshot(nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func setReduceMotion(_ enabled: Bool, nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        reduceMotionEnabled = enabled
        if enabled {
            manualPitchOverrideDeg = nil
        }
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func toggle3DPitch(nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        let currentPitch = resolvedPitchDegInternal()
        manualPitchOverrideDeg = currentPitch >= 20.0 ? 0.0 : Self.headingUpPitchDeg
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func setManualPitchOverride(
        _ pitchDeg: Double?,
        nowMs: Int64 = 0,
        isActiveRideRecording: Bool = false
    ) -> CameraTrackingSnapshot {
        if let pitchDeg, pitchDeg.isFinite {
            manualPitchOverrideDeg = min(max(pitchDeg, 0.0), Self.headingUpPitchDeg)
        } else {
            manualPitchOverrideDeg = nil
        }
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func setMode(_ newMode: MapCameraTrackingMode, nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        mode = newMode
        if newMode != .freePan {
            resumeMode = newMode
            freePanStartedAtMs = nil
        } else {
            freePanStartedAtMs = nowMs
        }
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onUserPanOrRotateGesture(
        nowMs: Int64,
        currentCameraBearingDeg: Double? = nil,
        isActiveRideRecording: Bool = false
    ) -> CameraTrackingSnapshot {
        if mode != .freePan {
            resumeMode = mode
        }
        if let bearing = currentCameraBearingDeg, bearing.isFinite {
            manualCameraBearingDeg = Self.normalizeDegrees(bearing)
        } else {
            manualCameraBearingDeg = currentCameraBearingDegInternal()
        }
        mode = .freePan
        freePanStartedAtMs = nowMs
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onCycleTrackingButtonTapped(nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        // B8: Honest 3-state 2D/3D camera cycle: 2D follow -> 3D 50° heading-up -> 2D overview.
        manualPitchOverrideDeg = nil
        let next: MapCameraTrackingMode
        switch mode {
        case .freePan:
            next = .followNorthUp
            manualCameraBearingDeg = 0.0
        case .followNorthUp:
            next = .followHeadingUp
        case .followHeadingUp:
            next = .freePan
            manualCameraBearingDeg = 0.0
        }
        mode = next
        if next != .freePan {
            resumeMode = next
            freePanStartedAtMs = nil
        } else {
            freePanStartedAtMs = nowMs
        }
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onManualRecenterInHud(nowMs: Int64 = 0, isActiveRideRecording: Bool = true) -> CameraTrackingSnapshot {
        mode = (resumeMode == .freePan) ? .followHeadingUp : resumeMode
        freePanStartedAtMs = nil
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onCompassRoseTapped(nowMs: Int64 = 0, isActiveRideRecording: Bool = false) -> CameraTrackingSnapshot {
        switch mode {
        case .followHeadingUp:
            mode = .followNorthUp
            resumeMode = .followNorthUp
            freePanStartedAtMs = nil
        case .followNorthUp:
            freePanStartedAtMs = nil
        case .freePan:
            manualCameraBearingDeg = 0.0
        }
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onTick(nowMs: Int64, isActiveRideRecording: Bool) -> CameraTrackingSnapshot {
        maybeAutoRecenter(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onLocationUpdate(
        fix: RedactedGeoPoint,
        speedMps: Double?,
        gpsCourseDeg: Double?,
        compassHeadingDeg: Double? = nil,
        compassAccuracyDeg: Double? = nil,
        nowMs: Int64,
        isActiveRideRecording: Bool = false
    ) -> CameraTrackingSnapshot {
        let resolved = Self.resolveHeadingDegrees(
            speedMps: speedMps,
            gpsCourseDeg: gpsCourseDeg,
            previousFix: lastDisplacementAnchor,
            currentFix: fix,
            compassHeadingDeg: compassHeadingDeg,
            compassAccuracyDeg: compassAccuracyDeg,
            lastStableHeadingDeg: smoothedHeadingDeg
        )
        if lastDisplacementAnchor == nil ||
            resolved.source == .gpsCourse ||
            resolved.source == .displacementAzimuth ||
            ManualHexRoutePlanner.haversineMeters(lastDisplacementAnchor!, fix) >= Self.minDisplacementAzimuthMeters {
            lastDisplacementAnchor = fix
        }
        applyResolvedHeading(resolved)
        maybeAutoRecenter(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    public func onCompassUpdate(
        compassHeadingDeg: Double,
        compassAccuracyDeg: Double,
        speedMps: Double?,
        nowMs: Int64,
        isActiveRideRecording: Bool = false
    ) -> CameraTrackingSnapshot {
        let resolved = Self.resolveHeadingDegrees(
            speedMps: speedMps,
            gpsCourseDeg: nil,
            previousFix: nil,
            currentFix: nil,
            compassHeadingDeg: compassHeadingDeg,
            compassAccuracyDeg: compassAccuracyDeg,
            lastStableHeadingDeg: smoothedHeadingDeg
        )
        applyResolvedHeading(resolved)
        maybeAutoRecenter(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
        return buildSnapshot(nowMs: nowMs, isActiveRideRecording: isActiveRideRecording)
    }

    private func applyResolvedHeading(_ resolved: ResolvedHeading) {
        lastHeadingSource = resolved.source
        guard let raw = resolved.headingDeg else { return }
        if resolved.source == .heldLastStable {
            smoothedHeadingDeg = Self.normalizeDegrees(raw)
            return
        }
        smoothedHeadingDeg = Self.smoothHeadingDeg(
            previousDeg: smoothedHeadingDeg,
            rawDeg: raw,
            alpha: resolved.smoothingAlpha,
            deadbandDeg: Self.headingDeadbandDeg
        )
    }

    private func maybeAutoRecenter(nowMs: Int64, isActiveRideRecording: Bool) {
        guard mode == .freePan, isActiveRideRecording, let started = freePanStartedAtMs else { return }
        if nowMs - started >= Self.hudAutoRecenterMs {
            mode = (resumeMode == .freePan) ? .followHeadingUp : resumeMode
            freePanStartedAtMs = nil
        }
    }

    private func currentCameraBearingDegInternal() -> Double {
        switch mode {
        case .followNorthUp: return 0.0
        case .followHeadingUp: return smoothedHeadingDeg ?? 0.0
        case .freePan: return manualCameraBearingDeg
        }
    }

    private func resolvedPitchDegInternal() -> Double {
        if let override = manualPitchOverrideDeg {
            return override
        }
        return (mode == .followHeadingUp && !reduceMotionEnabled) ? Self.headingUpPitchDeg : 0.0
    }

    private func buildSnapshot(nowMs: Int64, isActiveRideRecording: Bool) -> CameraTrackingSnapshot {
        let bearing = currentCameraBearingDegInternal()
        let pitch = resolvedPitchDegInternal()
        let remainingSec: Int? = {
            guard mode == .freePan, isActiveRideRecording, let started = freePanStartedAtMs else { return nil }
            let remMs = max(0, Self.hudAutoRecenterMs - (nowMs - started))
            guard remMs > 0 else { return nil }
            return min(max(Int(ceil(Double(remMs) / 1_000.0)), 1), 8)
        }()
        let showCompass = mode == .followHeadingUp ||
            abs(Self.shortestAngularDeltaDeg(from: 0.0, to: bearing)) >= Self.compassVisibilityThresholdDeg
        return CameraTrackingSnapshot(
            mode: mode,
            resumeModeAfterAutoRecenter: resumeMode,
            cameraBearingDeg: bearing,
            cameraPitchDeg: pitch,
            smoothedHeadingDeg: smoothedHeadingDeg,
            headingSource: lastHeadingSource,
            freePanStartedAtMs: freePanStartedAtMs,
            autoRecenterRemainingSeconds: remainingSec,
            shouldShowCompassRose: showCompass,
            animateCamera: !reduceMotionEnabled
        )
    }

    public static func normalizeDegrees(_ deg: Double) -> Double {
        guard deg.isFinite else { return 0.0 }
        let w = (deg.truncatingRemainder(dividingBy: 360.0) + 360.0).truncatingRemainder(dividingBy: 360.0)
        return (w == 360.0 || w == -0.0) ? 0.0 : w
    }

    public static func shortestAngularDeltaDeg(from: Double, to: Double) -> Double {
        guard from.isFinite, to.isFinite else { return 0.0 }
        let w = (((to - from + 540.0).truncatingRemainder(dividingBy: 360.0)) + 360.0).truncatingRemainder(dividingBy: 360.0) - 180.0
        if w == -180.0 { return 180.0 }
        return w == -0.0 ? 0.0 : w
    }

    public static func smoothHeadingDeg(
        previousDeg: Double?,
        rawDeg: Double,
        alpha: Double,
        deadbandDeg: Double = headingDeadbandDeg
    ) -> Double {
        let normalizedRaw = normalizeDegrees(rawDeg)
        guard let previousDeg, previousDeg.isFinite else { return normalizedRaw }
        let normalizedPrev = normalizeDegrees(previousDeg)
        let delta = shortestAngularDeltaDeg(from: normalizedPrev, to: normalizedRaw)
        if abs(delta) < deadbandDeg { return normalizedPrev }
        let clampedAlpha = min(max(alpha, 0.0), 1.0)
        return normalizeDegrees(normalizedPrev + clampedAlpha * delta)
    }

    public static func computeForwardAzimuthDeg(from: RedactedGeoPoint, to: RedactedGeoPoint) -> Double {
        let lat1 = from.latDeg * .pi / 180.0
        let lat2 = to.latDeg * .pi / 180.0
        let dLon = (to.lonDeg - from.lonDeg) * .pi / 180.0
        let y = sin(dLon) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return normalizeDegrees(atan2(y, x) * 180.0 / .pi)
    }

    public static func resolveHeadingDegrees(
        speedMps: Double?,
        gpsCourseDeg: Double?,
        previousFix: RedactedGeoPoint?,
        currentFix: RedactedGeoPoint?,
        compassHeadingDeg: Double?,
        compassAccuracyDeg: Double?,
        lastStableHeadingDeg: Double?
    ) -> ResolvedHeading {
        let isMoving = (speedMps?.isFinite == true) && (speedMps ?? 0) >= movingSpeedThresholdMps
        if isMoving, let gpsCourseDeg, gpsCourseDeg.isFinite, (0.0...360.0).contains(gpsCourseDeg) {
            return ResolvedHeading(headingDeg: normalizeDegrees(gpsCourseDeg), source: .gpsCourse, smoothingAlpha: alphaMovingGps)
        }
        if let prev = previousFix, let curr = currentFix,
           ManualHexRoutePlanner.haversineMeters(prev, curr) >= minDisplacementAzimuthMeters {
            return ResolvedHeading(
                headingDeg: computeForwardAzimuthDeg(from: prev, to: curr),
                source: .displacementAzimuth,
                smoothingAlpha: alphaMovingGps
            )
        }
        if !isMoving,
           let compassHeadingDeg, compassHeadingDeg.isFinite, (0.0...360.0).contains(compassHeadingDeg),
           let compassAccuracyDeg, compassAccuracyDeg.isFinite, compassAccuracyDeg >= 0, compassAccuracyDeg <= maxCompassAccuracyDeg {
            return ResolvedHeading(headingDeg: normalizeDegrees(compassHeadingDeg), source: .compass, smoothingAlpha: alphaCompass)
        }
        if let lastStableHeadingDeg, lastStableHeadingDeg.isFinite {
            return ResolvedHeading(headingDeg: normalizeDegrees(lastStableHeadingDeg), source: .heldLastStable, smoothingAlpha: 0.0)
        }
        return ResolvedHeading(headingDeg: nil, source: .none, smoothingAlpha: 0.0)
    }

    public static func classifyGpsSignal(
        hasLocationPermission: Bool,
        horizontalAccuracyMeters: Double?,
        fixAgeMs: Int64? = 0
    ) -> GpsSignalQuality {
        guard hasLocationPermission else { return .noSignal }
        if let fixAgeMs, fixAgeMs > gpsStaleTimeoutMs { return .noSignal }
        guard let acc = horizontalAccuracyMeters, acc.isFinite, acc > 0 else { return .noSignal }
        if acc <= 10.0 { return .excellent }
        if acc <= 25.0 { return .good }
        if acc <= 40.0 { return .weak }
        return .poorFiltered
    }

    public static func formatGpsAccuracyPillRu(quality: GpsSignalQuality, horizontalAccuracyMeters: Double?) -> String {
        guard quality != .noSignal, let acc = horizontalAccuracyMeters, acc.isFinite, acc > 0 else {
            return GpsSignalQuality.noSignal.badgeLabelRu
        }
        let meters = max(1, Int(acc.rounded()))
        switch quality {
        case .poorFiltered: return "GPS ±\(meters) м · слабый"
        case .excellent, .good, .weak: return "GPS ±\(meters) м"
        case .noSignal: return GpsSignalQuality.noSignal.badgeLabelRu
        }
    }

    public static func classifyOfflineCoverage(
        targetCoordinate: RedactedGeoPoint?,
        activePackId: String?,
        packs: [PackCoverageCandidate]
    ) -> OfflineCoverageAssessment {
        let downloaded = packs.filter(\.isDownloaded)
        guard !downloaded.isEmpty else {
            return OfflineCoverageAssessment(status: .noPackInstalled, badgeTextRu: "Обзор мира · скачать карту")
        }
        let active = downloaded.first(where: { $0.packId == activePackId }) ?? downloaded[0]
        guard let target = targetCoordinate else {
            return OfflineCoverageAssessment(status: .activePackCovered, activePackName: active.name, badgeTextRu: "\(active.name) · офлайн")
        }
        func contains(_ bbox: RegionPackCatalogBBox, _ pt: RedactedGeoPoint) -> Bool {
            pt.latDeg >= bbox.minLat && pt.latDeg <= bbox.maxLat && pt.lonDeg >= bbox.minLon && pt.lonDeg <= bbox.maxLon
        }
        if contains(active.bbox, target) {
            return OfflineCoverageAssessment(status: .activePackCovered, activePackName: active.name, badgeTextRu: "\(active.name) · офлайн")
        }
        if let other = downloaded.first(where: { $0.packId != active.packId && contains($0.bbox, target) }) {
            return OfflineCoverageAssessment(
                status: .otherDownloadedPackAvailable,
                activePackName: active.name,
                suggestedPackId: other.packId,
                suggestedPackName: other.name,
                badgeTextRu: "Доступна карта «\(other.name)»"
            )
        }
        return OfflineCoverageAssessment(status: .worldOverviewOnly, activePackName: active.name, badgeTextRu: "Вне зоны карты · скачать")
    }
}
