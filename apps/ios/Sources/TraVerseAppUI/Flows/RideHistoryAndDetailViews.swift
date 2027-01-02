import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#elseif canImport(ImageIO)
import ImageIO
#endif
#if canImport(MapLibre) && canImport(UIKit)
import MapLibre
#endif

// MARK: - Formatting & Geometry Helpers (Parity with Android PR-20-7a & KMP RideDetailViewModel)

public struct RideDetailTrackBounds: Equatable, Sendable {
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double

    public var centerLat: Double { (minLat + maxLat) * 0.5 }
    public var centerLon: Double { (minLon + maxLon) * 0.5 }
    public var isDegenerate: Bool {
        abs(maxLat - minLat) < 1e-5 && abs(maxLon - minLon) < 1e-5
    }

    public init(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) {
        self.minLat = minLat
        self.maxLat = maxLat
        self.minLon = minLon
        self.maxLon = maxLon
    }
}

public enum RideDetailTrackGeometry {
    public static let sourceIdentifier = "ride-detail-segments"
    public static let casingLayerIdentifier = "ride-detail-casing"
    public static let cleanLineLayerIdentifier = "ride-detail-line"
    public static let motorizedLineLayerIdentifier = "ride-detail-motorized"
    public static let casingHudTopLayerIdentifier = "ride-detail-casing-hud-top"
    public static let cleanXrayLayerIdentifier = "ride-detail-line-xray"
    public static let motorizedXrayLayerIdentifier = "ride-detail-motorized-xray"
    public static let scrubMarkerSourceIdentifier = "ride-detail-scrub-source"
    public static let scrubMarkerLayerIdentifier = "ride-detail-scrub-marker"
    private static let earthMetersPerDegreeLat: Double = 111_320.0

    // INVARIANT: Split tracks strictly around Privacy Zones and chord intersections so cut segments NEVER connect across Privacy Zones or pauses.
    public static func computeDisplaySegments(
        track: PersistedTrack?,
        activePrivacyZones: [PersistedPrivacyZone],
        maskPrivacyZones: BooleanLiteralType
    ) -> [PersistedTrackSegment] {
        let nonEmpty = (track?.segments ?? []).filter { !$0.points.isEmpty }
        let enabledZones = activePrivacyZones.filter(\.active)
        if !maskPrivacyZones || enabledZones.isEmpty {
            return nonEmpty.enumerated().map { idx, seg in
                PersistedTrackSegment(
                    index: idx,
                    points: seg.points,
                    suspectedMotorized: seg.suspectedMotorized
                )
            }
        }

        var result: [PersistedTrackSegment] = []
        var nextIndex = 0

        for segment in nonEmpty {
            var currentRun: [PersistedTrackPoint] = []
            for point in segment.points {
                if isPointInsideAnyZone(point, zones: enabledZones) {
                    if !currentRun.isEmpty {
                        result.append(PersistedTrackSegment(
                            index: nextIndex,
                            points: currentRun,
                            suspectedMotorized: segment.suspectedMotorized
                        ))
                        nextIndex += 1
                        currentRun.removeAll(keepingCapacity: true)
                    }
                    continue
                }
                if let last = currentRun.last,
                   doesChordIntersectAnyZone(from: last, to: point, zones: enabledZones) {
                    result.append(PersistedTrackSegment(
                        index: nextIndex,
                        points: currentRun,
                        suspectedMotorized: segment.suspectedMotorized
                    ))
                    nextIndex += 1
                    currentRun.removeAll(keepingCapacity: true)
                }
                currentRun.append(point)
            }
            if !currentRun.isEmpty {
                result.append(PersistedTrackSegment(
                    index: nextIndex,
                    points: currentRun,
                    suspectedMotorized: segment.suspectedMotorized
                ))
                nextIndex += 1
            }
        }
        return result
    }

    public static let maxMapDisplayVertices: Int = 1_500

    /// Downsamples display segments to at most `maxVertices` total vertices for MapLibre rendering while
    /// preserving segment boundaries (Privacy Zone / pause gaps), endpoints, and Privacy Zone detour safety
    /// so no simplified chord can ever intersect an active Privacy Zone.
    public static func simplifyForMapDisplay(
        _ segments: [PersistedTrackSegment],
        maxVertices: Int = maxMapDisplayVertices,
        activePrivacyZones: [PersistedPrivacyZone] = [],
        maskPrivacyZones: Bool = false
    ) -> [PersistedTrackSegment] {
        let enabledZones = maskPrivacyZones ? activePrivacyZones.filter(\.active) : []
        let totalPoints = segments.reduce(0) { $0 + $1.points.count }
        guard totalPoints > maxVertices, maxVertices >= 2 else { return segments }

        let safeLimit = max(maxVertices, segments.count * 2)
        var result: [PersistedTrackSegment] = []
        result.reserveCapacity(segments.count)
        var remainingBudget = safeLimit
        var remainingSourcePoints = totalPoints
        var nextSegmentIndex = 0

        for (segPos, seg) in segments.enumerated() {
            let pts = seg.points
            let segCount = pts.count
            remainingSourcePoints -= segCount
            guard segCount > 2 else {
                result.append(
                    PersistedTrackSegment(
                        index: nextSegmentIndex,
                        points: pts,
                        suspectedMotorized: seg.suspectedMotorized
                    )
                )
                nextSegmentIndex += 1
                remainingBudget = max(0, remainingBudget - segCount)
                continue
            }
            let remainingSegs = segments.count - segPos - 1
            let reservedForRest = remainingSegs * 2
            let proportional = Int((Double(segCount) / Double(max(1, segCount + remainingSourcePoints)) * Double(remainingBudget)).rounded())
            let segBudget = min(segCount, max(2, min(remainingBudget - reservedForRest, proportional)))
            remainingBudget = max(0, remainingBudget - segBudget)

            if segCount <= segBudget {
                result.append(
                    PersistedTrackSegment(
                        index: nextSegmentIndex,
                        points: pts,
                        suspectedMotorized: seg.suspectedMotorized
                    )
                )
                nextSegmentIndex += 1
                continue
            }
            var sampledIndices: [Int] = []
            sampledIndices.reserveCapacity(segBudget)
            let lastIdx = segCount - 1
            for i in 0..<segBudget {
                let srcIdx = min(max(Int((Double(i) / Double(segBudget - 1) * Double(lastIdx)).rounded()), 0), lastIdx)
                if sampledIndices.last != srcIdx {
                    sampledIndices.append(srcIdx)
                }
            }
            if sampledIndices.last != lastIdx {
                sampledIndices.append(lastIdx)
            }

            if enabledZones.isEmpty {
                result.append(
                    PersistedTrackSegment(
                        index: nextSegmentIndex,
                        points: sampledIndices.map { pts[$0] },
                        suspectedMotorized: seg.suspectedMotorized
                    )
                )
                nextSegmentIndex += 1
                continue
            }

            // INVARIANT: ADR-003/006 — recursively restore detour vertices whenever a simplified chord would cross an active Privacy Zone.
            var safeIndices: [Int] = []
            safeIndices.reserveCapacity(sampledIndices.count)
            safeIndices.append(sampledIndices[0])
            for k in 1..<sampledIndices.count {
                appendPrivacySafeSpan(
                    from: sampledIndices[k - 1],
                    to: sampledIndices[k],
                    points: pts,
                    zones: enabledZones,
                    into: &safeIndices
                )
            }

            // Defense-in-depth split if any adjacent pair still crosses a zone boundary.
            var currentRun: [PersistedTrackPoint] = []
            currentRun.reserveCapacity(safeIndices.count)
            for idx in safeIndices {
                let pt = pts[idx]
                if isPointInsideAnyZone(pt, zones: enabledZones) {
                    if !currentRun.isEmpty {
                        result.append(
                            PersistedTrackSegment(
                                index: nextSegmentIndex,
                                points: currentRun,
                                suspectedMotorized: seg.suspectedMotorized
                            )
                        )
                        nextSegmentIndex += 1
                        currentRun.removeAll(keepingCapacity: true)
                    }
                    continue
                }
                if let last = currentRun.last,
                   doesChordIntersectAnyZone(from: last, to: pt, zones: enabledZones) {
                    result.append(
                        PersistedTrackSegment(
                            index: nextSegmentIndex,
                            points: currentRun,
                            suspectedMotorized: seg.suspectedMotorized
                        )
                    )
                    nextSegmentIndex += 1
                    currentRun.removeAll(keepingCapacity: true)
                }
                currentRun.append(pt)
            }
            if !currentRun.isEmpty {
                result.append(
                    PersistedTrackSegment(
                        index: nextSegmentIndex,
                        points: currentRun,
                        suspectedMotorized: seg.suspectedMotorized
                    )
                )
                nextSegmentIndex += 1
            }
        }
        return result
    }

    private static func appendPrivacySafeSpan(
        from startIdx: Int,
        to endIdx: Int,
        points: [PersistedTrackPoint],
        zones: [PersistedPrivacyZone],
        into out: inout [Int]
    ) {
        if endIdx <= startIdx + 1 || !doesChordIntersectAnyZone(from: points[startIdx], to: points[endIdx], zones: zones) {
            out.append(endIdx)
            return
        }
        let midIdx = (startIdx + endIdx) / 2
        appendPrivacySafeSpan(from: startIdx, to: midIdx, points: points, zones: zones, into: &out)
        appendPrivacySafeSpan(from: midIdx, to: endIdx, points: points, zones: zones, into: &out)
    }

    public static func computeBounds(displaySegments: [PersistedTrackSegment]) -> RideDetailTrackBounds? {
        var minLat = Double.infinity
        var maxLat = -Double.infinity
        var minLon = Double.infinity
        var maxLon = -Double.infinity
        var found = false

        for segment in displaySegments {
            for point in segment.points where point.latDeg.isFinite && point.lonDeg.isFinite {
                found = true
                if point.latDeg < minLat { minLat = point.latDeg }
                if point.latDeg > maxLat { maxLat = point.latDeg }
                if point.lonDeg < minLon { minLon = point.lonDeg }
                if point.lonDeg > maxLon { maxLon = point.lonDeg }
            }
        }
        guard found else { return nil }
        return RideDetailTrackBounds(minLat: minLat, maxLat: maxLat, minLon: minLon, maxLon: maxLon)
    }

    public static func coordinateAtFraction(
        _ fraction: Double?,
        displaySegments: [PersistedTrackSegment]
    ) -> RedactedGeoPoint? {
        guard let fraction, fraction.isFinite else { return nil }
        let points = displaySegments.flatMap(\.points).filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
        guard !points.isEmpty else { return nil }
        let clamped = min(max(fraction, 0.0), 1.0)
        let idx = min(max(Int((clamped * Double(points.count - 1)).rounded()), 0), points.count - 1)
        let pt = points[idx]
        return RedactedGeoPoint(latDeg: pt.latDeg, lonDeg: pt.lonDeg)
    }

    public static func buildGeoJsonFeatureCollection(displaySegments: [PersistedTrackSegment]) -> [String: Any] {
        var features: [[String: Any]] = []
        features.reserveCapacity(displaySegments.count)
        for segment in displaySegments {
            let coords: [[Double]] = segment.points
                .filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
                .map { [$0.lonDeg, $0.latDeg] }
            guard coords.count >= 2 else { continue }
            features.append([
                "type": "Feature",
                "properties": [
                    "segment_index": segment.index,
                    "motorized": segment.suspectedMotorized,
                ],
                "geometry": [
                    "type": "LineString",
                    "coordinates": coords,
                ],
            ])
        }
        return [
            "type": "FeatureCollection",
            "features": features,
        ]
    }

    public static func buildMaskedGpxXml(
        title: String,
        maskedSegments: [PersistedTrackSegment]
    ) -> String {
        let escapedTitle = escapeXml(title)
        let locale = Locale(identifier: "en_US_POSIX")
        let isoFormatter = ISO8601DateFormatter()
        isoFormatter.formatOptions = [.withInternetDateTime]

        var xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        xml += "<gpx xmlns=\"http://www.topografix.com/GPX/1/1\" version=\"1.1\" creator=\"TraVerse\">\n"
        xml += "  <trk>\n"
        xml += "    <name>\(escapedTitle)</name>\n"

        for segment in maskedSegments where !segment.points.isEmpty {
            let validPoints = segment.points.filter {
                $0.latDeg.isFinite && $0.lonDeg.isFinite
                    && (-90.0...90.0).contains($0.latDeg)
                    && (-180.0...180.0).contains($0.lonDeg)
            }
            guard !validPoints.isEmpty else { continue }
            xml += "    <trkseg>\n"
            for pt in validPoints {
                let latStr = String(format: "%.7f", locale: locale, pt.latDeg)
                let lonStr = String(format: "%.7f", locale: locale, pt.lonDeg)
                xml += "      <trkpt lat=\"\(latStr)\" lon=\"\(lonStr)\">"
                if let ele = pt.altitudeMeters, ele.isFinite {
                    let eleStr = String(format: "%.1f", locale: locale, ele)
                    xml += "<ele>\(eleStr)</ele>"
                }
                if pt.timestampMs > 0 {
                    let date = Date(timeIntervalSince1970: Double(pt.timestampMs) / 1_000.0)
                    xml += "<time>\(isoFormatter.string(from: date))</time>"
                }
                xml += "</trkpt>\n"
            }
            xml += "    </trkseg>\n"
        }

        xml += "  </trk>\n"
        xml += "</gpx>\n"
        return xml
    }

    public static func writeMaskedGpxFile(
        rideId: String,
        title: String,
        maskedSegments: [PersistedTrackSegment]
    ) throws -> URL {
        let xml = buildMaskedGpxXml(title: title, maskedSegments: maskedSegments)
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_"))
        let safeId = String(rideId.unicodeScalars.filter(allowed.contains))
        let fileName = safeId.isEmpty ? "traverse-ride-export.gpx" : "traverse-ride-\(safeId).gpx"
        let fileURL = FileManager.default.temporaryDirectory.appendingPathComponent(fileName)
        try Data(xml.utf8).write(to: fileURL, options: .atomic)
        return fileURL
    }

    private static func isPointInsideAnyZone(
        _ point: PersistedTrackPoint,
        zones: [PersistedPrivacyZone]
    ) -> Bool {
        zones.contains { zone in
            LiveLocationFixFilter.haversineMeters(
                lat1: point.latDeg,
                lon1: point.lonDeg,
                lat2: zone.effectiveCenterLatDeg,
                lon2: zone.effectiveCenterLonDeg
            ) <= zone.radiusMeters
        }
    }

    private static func doesChordIntersectAnyZone(
        from: PersistedTrackPoint,
        to: PersistedTrackPoint,
        zones: [PersistedPrivacyZone]
    ) -> Bool {
        zones.contains { zone in
            let centerLat = zone.effectiveCenterLatDeg
            let centerLon = zone.effectiveCenterLonDeg
            let cosLat = max(cos(centerLat * .pi / 180.0), 0.01)
            let ax = (from.lonDeg - centerLon) * earthMetersPerDegreeLat * cosLat
            let ay = (from.latDeg - centerLat) * earthMetersPerDegreeLat
            let bx = (to.lonDeg - centerLon) * earthMetersPerDegreeLat * cosLat
            let by = (to.latDeg - centerLat) * earthMetersPerDegreeLat
            let dx = bx - ax
            let dy = by - ay
            let lenSq = dx * dx + dy * dy
            guard lenSq > 1e-9 else { return false }
            let t = min(max(-(ax * dx + ay * dy) / lenSq, 0.0), 1.0)
            let closestX = ax + t * dx
            let closestY = ay + t * dy
            let distSq = closestX * closestX + closestY * closestY
            return distSq <= zone.radiusMeters * zone.radiusMeters
        }
    }

    private static func escapeXml(_ raw: String) -> String {
        let allowed = CharacterSet(charactersIn: "\t\n\r")
            .union(CharacterSet(charactersIn: "\u{20}"..."\u{D7FF}"))
            .union(CharacterSet(charactersIn: "\u{E000}"..."\u{FFFD}"))
            .union(CharacterSet(charactersIn: "\u{10000}"..."\u{10FFFF}"))
        return String(raw.unicodeScalars.filter(allowed.contains))
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
    }
}

public struct RideMonthGroup: Identifiable, Equatable, Sendable {
    public let id: String
    public let titleRu: String
    public let rides: [PersistedRideSummary]
}

public enum RideHistoryUiFormatter {
    public static let deletedBikeLabelRu = "Байк удалён"
    public static let noBikeLabelRu = "Без байка"

    public static func formatRideTitle(
        title: String?,
        startedAtMs: Int64,
        timeZone: TimeZone = .current
    ) -> String {
        if let trimmed = title?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty {
            return trimmed
        }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ru_RU")
        formatter.timeZone = timeZone
        formatter.dateFormat = "d MMM, HH:mm"
        let date = Date(timeIntervalSince1970: Double(max(0, startedAtMs)) / 1_000.0)
        return "Поездка · \(formatter.string(from: date))"
    }

    public static func formatRideDateTime(
        startedAtMs: Int64,
        timeZone: TimeZone = .current
    ) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ru_RU")
        formatter.timeZone = timeZone
        formatter.dateFormat = "d MMM, HH:mm"
        let date = Date(timeIntervalSince1970: Double(max(0, startedAtMs)) / 1_000.0)
        return formatter.string(from: date)
    }

    public static func formatMonthHeading(
        startedAtMs: Int64,
        timeZone: TimeZone = .current
    ) -> (key: String, titleRu: String) {
        let date = Date(timeIntervalSince1970: Double(max(0, startedAtMs)) / 1_000.0)
        let keyFmt = DateFormatter()
        keyFmt.locale = Locale(identifier: "en_US_POSIX")
        keyFmt.timeZone = timeZone
        keyFmt.dateFormat = "yyyy-MM"

        let titleFmt = DateFormatter()
        titleFmt.locale = Locale(identifier: "ru_RU")
        titleFmt.timeZone = timeZone
        titleFmt.dateFormat = "LLLL yyyy"
        let raw = titleFmt.string(from: date)
        let capitalized = raw.prefix(1).uppercased() + raw.dropFirst()
        return (keyFmt.string(from: date), capitalized)
    }

    public static func groupByMonth(
        _ summaries: [PersistedRideSummary],
        timeZone: TimeZone = .current
    ) -> [RideMonthGroup] {
        var order: [String] = []
        var titles: [String: String] = [:]
        var buckets: [String: [PersistedRideSummary]] = [:]
        for ride in summaries {
            let (key, title) = formatMonthHeading(startedAtMs: ride.startedAtMs, timeZone: timeZone)
            if buckets[key] == nil {
                order.append(key)
                titles[key] = title
                buckets[key] = []
            }
            buckets[key]?.append(ride)
        }
        return order.map { key in
            RideMonthGroup(id: key, titleRu: titles[key] ?? key, rides: buckets[key] ?? [])
        }
    }

    public static func formatDurationHuman(_ durationMs: Int64) -> String {
        let clampedMs = max(0, durationMs)
        let totalMinutes = clampedMs / 60_000
        let hours = totalMinutes / 60
        let minutes = totalMinutes % 60
        if hours > 0 {
            return "\(hours) ч \(minutes) мин"
        }
        if totalMinutes > 0 {
            return "\(minutes) мин"
        }
        return clampedMs > 0 ? "< 1 мин" : "0 мин"
    }

    public static func formatDistanceKm(_ distanceMeters: Double) -> String {
        let safeKm = distanceMeters.isFinite ? max(0.0, distanceMeters) / 1_000.0 : 0.0
        return String(format: "%.1f км", safeKm).replacingOccurrences(of: ".", with: ",")
    }

    public static func formatAvgSpeedKmh(distanceMeters: Double, durationMs: Int64) -> String {
        guard distanceMeters.isFinite, distanceMeters > 0.0, durationMs > 0 else {
            return "0,0 км/ч"
        }
        let kmh = (distanceMeters / (Double(durationMs) / 1_000.0)) * 3.6
        guard kmh.isFinite else { return "0,0 км/ч" }
        return String(format: "%.1f км/ч", kmh).replacingOccurrences(of: ".", with: ",")
    }

    public static func sourceBadgeLabel(_ provider: PersistedSourceProvider) -> String {
        switch provider {
        case .nativeGps: return "GPS"
        case .fileImportFit, .fileImportGpx, .fileImportTcx: return "Импорт"
        case .appleHealthKit: return "Apple Health"
        }
    }

    public static func sourceDetailTag(_ provider: PersistedSourceProvider) -> String {
        switch provider {
        case .nativeGps: return "GPS"
        case .fileImportFit: return "FIT"
        case .fileImportGpx: return "GPX"
        case .fileImportTcx: return "TCX"
        case .appleHealthKit: return "Apple Health"
        }
    }

    public static func isRideBikeDeleted(
        rideBikeId: String?,
        availableBikes: [PersistedBikeWithMileage]
    ) -> Bool {
        guard let rideBikeId else { return false }
        return !availableBikes.contains(where: { $0.id == rideBikeId })
    }

    // INVARIANT: Coerce deleted/unknown bikeId to nil on save so pure title renaming never fails FK/bike-exists validation.
    public static func resolveEditableBikeId(
        rideBikeId: String?,
        availableBikes: [PersistedBikeWithMileage]
    ) -> String? {
        guard let rideBikeId else { return nil }
        return availableBikes.contains(where: { $0.id == rideBikeId }) ? rideBikeId : nil
    }

    public static func resolveRideBikeDisplayLabel(
        rideBikeId: String?,
        availableBikes: [PersistedBikeWithMileage]
    ) -> String {
        guard let rideBikeId else { return noBikeLabelRu }
        return availableBikes.first(where: { $0.id == rideBikeId })?.bike.name ?? deletedBikeLabelRu
    }

    public static func formatHiddenPrivacyZonesRu(_ count: Int, radiusMeters: Int? = nil) -> String {
        guard count > 0 else {
            return "Зона «Дом» не настроена"
        }
        if let radiusMeters {
            return "Дом скрыт (\(PrivacyZoneUiSnapshot.formatRadiusRu(Double(radiusMeters))))"
        }
        return "Дом скрыт"
    }
}

// MARK: - Ride History Ledger Section (TraVerse 2.0 Logbook · Поездки)

public struct RideHistoryLedgerSection: View {
    private static let initialVisibleLimit = 25

    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    public var onRequestQuickImport: (() -> Void)?
    @State private var visibleLimit: Int = RideHistoryLedgerSection.initialVisibleLimit

    public init(store: TraVerseUiStore, onRequestQuickImport: (() -> Void)? = nil) {
        self.store = store
        self.onRequestQuickImport = onRequestQuickImport
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let history = store.rideHistory
        let visibleRides = Array(history.filteredSummaries.prefix(visibleLimit))
        let remainingCount = max(0, history.filteredSummaries.count - visibleRides.count)
        let monthGroups = RideHistoryUiFormatter.groupByMonth(visibleRides)

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            if !history.allSummaries.isEmpty {
                // Edge-to-edge horizontal filter chips (Source + Bikes)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: theme.metrics.spacingSm) {
                        ForEach(RideHistorySourceFilter.allCases) { filter in
                            logbookFilterChip(
                                label: filter.titleRu,
                                selected: history.sourceFilter == filter
                            ) {
                                visibleLimit = Self.initialVisibleLimit
                                store.setRideHistorySourceFilter(filter)
                            }
                        }
                        if store.bikeGarage.bikes.count >= 2 {
                            ForEach(store.bikeGarage.bikes) { item in
                                logbookFilterChip(
                                    label: item.bike.name,
                                    selected: history.bikeFilterId == item.id
                                ) {
                                    visibleLimit = Self.initialVisibleLimit
                                    store.setRideHistoryBikeFilter(
                                        history.bikeFilterId == item.id ? nil : item.id
                                    )
                                }
                            }
                        }
                    }
                    .padding(.horizontal, theme.metrics.safeAreaSide)
                }
                .padding(.horizontal, -theme.metrics.safeAreaSide)
            }

            if let errorMessage = history.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            if !history.allSummaries.isEmpty {
                ConfirmedRideProgressCard(content: .init(progress: store.confirmedRideProgress(rideId: nil), isHistory: true))
            }

            if history.isLoading && history.allSummaries.isEmpty {
                TvLoadingSkeleton(lineCount: 3)
            } else if history.allSummaries.isEmpty {
                cleanEmptyState(cardShape: cardShape, sizing: sizing)
            } else if history.filteredSummaries.isEmpty {
                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                    Text("Нет поездок по выбранному фильтру")
                        .tvTextStyle(theme.typography.sectionTitle)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Попробуйте выбрать другой источник или сбросить фильтр.")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                    TvSecondaryButton(title: "Сбросить фильтры") {
                        visibleLimit = Self.initialVisibleLimit
                        store.resetRideHistoryFilters()
                    }
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard, in: cardShape)
            } else {
                ForEach(monthGroups) { group in
                    VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                        Text(group.titleRu)
                            .tvTextStyle(theme.typography.sectionTitle)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .padding(.top, theme.metrics.spacingSm)

                        VStack(spacing: 0) {
                            ForEach(Array(group.rides.enumerated()), id: \.element.id) { idx, summary in
                                RideHistoryRowView(
                                    summary: summary,
                                    bikes: store.bikeGarage.bikes,
                                    silhouette: store.rideTrackSilhouettes[summary.id] ?? []
                                ) {
                                    store.openRideDetail(rideId: summary.id)
                                }
                                if idx < group.rides.count - 1 {
                                    Rectangle()
                                        .fill(theme.colors.borderSeparator)
                                        .frame(height: sizing.hairline)
                                        .padding(.leading, theme.metrics.touchMin + theme.metrics.spacingLg)
                                }
                            }
                        }
                        .background(theme.colors.surfaceCard, in: cardShape)
                    }
                }

                if remainingCount > 0 {
                    TvSecondaryButton(title: "Показать ещё (\(remainingCount))") {
                        visibleLimit += Self.initialVisibleLimit
                    }
                }
            }
        }
    }

    private func cleanEmptyState(cardShape: RoundedRectangle, sizing: TraVerseUiLayoutMetrics) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            ZStack {
                RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                    .fill(theme.colors.surfaceElevated)
                    .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchHudSecondary)
                TvIconView(.route, size: theme.metrics.spacing2xl, color: theme.colors.accentPrimary, weight: .medium)
            }

            Text("Здесь появятся ваши поездки")
                .tvTextStyle(theme.typography.titleScreen)
                .foregroundStyle(theme.colors.inkPrimary)

            Text("Запишите первый заезд на карте или загрузите прошлые маршруты из файлов.")
                .tvTextStyle(theme.typography.bodySecondary)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)

            TvPrimaryButton(title: "Начать поездку") {
                store.selectTab(.atlas)
                store.startQuestRide()
            }

            TvSecondaryButton(title: "Импортировать GPX или FIT") {
                if let onRequestQuickImport {
                    onRequestQuickImport()
                } else {
                    store.navigate(to: .importLocalBulkZip)
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceCard, in: cardShape)
    }

    private func logbookFilterChip(
        label: String,
        selected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        return Button {
            TvHaptics.trigger(.selection)
            action()
        } label: {
            Text(label)
                .tvTextStyle(theme.typography.bodySecondary)
                .fontWeight(selected ? .semibold : .regular)
                .foregroundStyle(selected ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                .lineLimit(1)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(selected ? theme.colors.accentPrimary : theme.colors.surfaceCard, in: shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }
}

private struct RideTrackSilhouetteThumbnail: View {
    @Environment(\.tvTheme) private var theme
    let silhouette: [NormalizedSilhouettePoint]
    let seed: Int

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let insetRatio: CGFloat = 0.16

        Canvas { context, size in
            let w = size.width
            let h = size.height
            guard w > 4, h > 4 else { return }
            var path = Path()
            if silhouette.count >= 2 {
                let drawW = w * (1.0 - insetRatio * 2.0)
                let drawH = h * (1.0 - insetRatio * 2.0)
                let offsetX = w * insetRatio
                let offsetY = h * insetRatio
                for (index, pt) in silhouette.enumerated() {
                    let point = CGPoint(
                        x: offsetX + CGFloat(pt.x) * drawW,
                        y: offsetY + CGFloat(pt.y) * drawH
                    )
                    if index == 0 {
                        path.move(to: point)
                    } else {
                        path.addLine(to: point)
                    }
                }
            } else {
                // Graceful fallback only for legacy rides without stored track vertices.
                let variant = abs(seed) % 3
                switch variant {
                case 0:
                    path.move(to: CGPoint(x: w * 0.22, y: h * 0.76))
                    path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.44))
                    path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.24))
                case 1:
                    path.move(to: CGPoint(x: w * 0.24, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.28))
                    path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.72))
                    path.addLine(to: CGPoint(x: w * 0.24, y: h * 0.72))
                default:
                    path.move(to: CGPoint(x: w * 0.20, y: h * 0.34))
                    path.addLine(to: CGPoint(x: w * 0.52, y: h * 0.66))
                    path.addLine(to: CGPoint(x: w * 0.80, y: h * 0.34))
                }
            }
            context.stroke(
                path,
                with: .color(theme.colors.accentRoutePrimary),
                style: StrokeStyle(lineWidth: sizing.borderStrong, lineCap: .round, lineJoin: .round)
            )
        }
        .frame(width: theme.metrics.touchMin + theme.metrics.spacingXs, height: theme.metrics.touchMin + theme.metrics.spacingXs)
        .background(theme.mapFog.land.color, in: shape)
        .overlay(shape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        .accessibilityHidden(true)
    }
}

private struct RideHistoryRowView: View {
    @Environment(\.tvTheme) private var theme

    let summary: PersistedRideSummary
    let bikes: [PersistedBikeWithMileage]
    let silhouette: [NormalizedSilhouettePoint]
    let onTap: () -> Void

    var body: some View {
        let titleText = RideHistoryUiFormatter.formatRideTitle(
            title: summary.title,
            startedAtMs: summary.startedAtMs
        )
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: summary.startedAtMs)
        let distanceText = RideHistoryUiFormatter.formatDistanceKm(summary.distanceMeters)
        let bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(
            rideBikeId: summary.bikeId,
            availableBikes: bikes
        )
        let subtitle: String = summary.provenance.sourceProvider.isHealthKit
            ? "\(dateText) · Apple Health"
            : "\(dateText) · \(bikeLabel)"

        Button(action: onTap) {
            HStack(spacing: theme.metrics.spacingMd) {
                RideTrackSilhouetteThumbnail(silhouette: silhouette, seed: summary.id.hashValue)

                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(titleText)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .truncationMode(.tail)

                    Text(subtitle)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Text(distanceText)
                    .tvTextStyle(theme.typography.metricInline)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(1)

                TvIconView(.chevronForward, size: theme.metrics.spacingMd + theme.metrics.spacingXs * 0.5, color: theme.colors.inkTertiary, weight: .semibold)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.vertical, theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(titleText), \(distanceText)")
    }
}

// MARK: - Full-Screen Ride Detail View (TraVerse 2.0 — 42% Live Map, Time-Lapse, Scrubbing Elevation)

private struct RideDetailShareSheetItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct RideDetailActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    var onComplete: (() -> Void)? = nil

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onComplete?()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

public struct RideDetailView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var store: TraVerseUiStore
    public let rideId: String

    @State private var isEditingMetadata = false
    @State private var draftTitle = ""
    @State private var draftBikeId: String? = nil
    @State private var isDeleteAlertPresented = false
    @State private var consentState = HealthKitConsentDispatchState()
    @State private var shareSheetItem: RideDetailShareSheetItem?
    @State private var lastPresentedShareURL: URL?

    public init(store: TraVerseUiStore, rideId: String) {
        self.store = store
        self.rideId = rideId
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let detail = store.rideDetail
        let ride = detail.ride
        let displayTitle: String = {
            if let ride {
                return RideHistoryUiFormatter.formatRideTitle(
                    title: ride.title,
                    startedAtMs: ride.startedAtMs
                )
            }
            return "Детали поездки"
        }()

        GeometryReader { proxy in
            let mapHeight = max(theme.metrics.touchHudPrimary * 4, proxy.size.height * 0.42)

            ZStack(alignment: .top) {
                ScrollViewReader { scrollProxy in
                    ScrollView {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                            if detail.isLoading && ride == nil {
                                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                                    TraVerseNavigationBackBar(
                                        parentLabel: store.backParentTitle,
                                        title: displayTitle,
                                        onBack: { store.navigateBack() }
                                    )
                                    TvLoadingSkeleton(lineCount: 4)
                                }
                                .padding(.horizontal, theme.metrics.safeAreaSide)
                                .padding(.top, theme.metrics.spacingMd)
                            } else if let ride {
                                // 1. 42% Live MapLibre map with solid 2-layer route + floating glass Таймлапс button
                                RideDetailTrackMapHero(
                                    provider: store.mapViewportProvider as? LiveMapLibreViewportProvider,
                                    displaySegments: detail.mapDisplaySegments,
                                    scrubCoordinate: store.rideDetailScrubCoordinate(for: detail.elevationScrubFraction),
                                    height: mapHeight,
                                    isLoadingDetails: detail.isLoading,
                                    surfacePreference: store.surfaceGlassPreference,
                                    overrideReduceTransparency: store.overrideReduceTransparency,
                                    onOpenTimeLapse: {
                                        TvHaptics.trigger(.selection)
                                        store.openAtlasTimeLapse(focusRideId: ride.id)
                                    }
                                )

                                VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
                                    // 2. Editable Title + Date & Bike + Single Calm 3-Metric Row
                                    rideHeaderAndMetricsSection(
                                        ride: ride,
                                        displayTitle: displayTitle,
                                        detail: detail,
                                        cardShape: cardShape,
                                        sizing: sizing
                                    )

                                    if ride.id == rideId {
                                        ConfirmedRideProgressCard(content: .init(progress: store.confirmedRideProgress(rideId: rideId)))
                                    }

                                    // 3. Interactive Elevation Profile Chart (12pt horizontal Canvas inset, scrubs live map marker)
                                    RideDetailElevationProfileCard(
                                        profile: detail.elevationProfile,
                                        totalDistanceKm: max(0.0, ride.distanceMeters) / 1_000.0,
                                        scrubFraction: detail.elevationScrubFraction,
                                        onScrubFraction: { store.scrubRideDetailElevation(fraction: $0) }
                                    )

                                    // 4. Bottom Action Row: Открытка 9:16 + Экспорт GPX (Strict Apple 5.1.3 Lock)
                                    reExportActionsSection(
                                        ride: ride,
                                        detail: detail,
                                        displayTitle: displayTitle
                                    )
                                    .id("ride-detail-export-section")

                                    // 5. Quiet Delete Action
                                    Button {
                                        isDeleteAlertPresented = true
                                    } label: {
                                        HStack(spacing: theme.metrics.spacingSm) {
                                            TvIconView(.trash, size: theme.metrics.spacingLg, color: theme.colors.accentTimerRed, weight: .medium)
                                            Text(detail.isDeleting ? "Удаление…" : "Удалить поездку")
                                                .tvTextStyle(theme.typography.buttonLabel)
                                                .foregroundStyle(theme.colors.accentTimerRed)
                                        }
                                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(detail.isLoading || detail.isDeleting)
                                    .id("ride-detail-delete-section")
                                }
                                .padding(.horizontal, theme.metrics.safeAreaSide)
                                .padding(.bottom, theme.metrics.spacing2xl)
                            } else {
                                VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                                    TraVerseNavigationBackBar(
                                        parentLabel: store.backParentTitle,
                                        title: "Поездка",
                                        onBack: { store.navigateBack() }
                                    )
                                    TvToast(message: detail.errorMessage ?? "Поездка не найдена", tone: .error)
                                    TvSecondaryButton(title: "Вернуться в Журнал") {
                                        store.navigateBack()
                                    }
                                }
                                .padding(.horizontal, theme.metrics.safeAreaSide)
                                .padding(.top, theme.metrics.spacingMd)
                            }
                        }
                    }
                    .background(theme.colors.surfaceBase)
                    #if DEBUG
                    .onAppear {
                        guard detail.ride != nil else { return }
                        let args = ProcessInfo.processInfo.arguments
                        if args.contains("--qa-scroll-export") {
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                                scrollProxy.scrollTo("ride-detail-delete-section", anchor: .bottom)
                            }
                        }
                        if args.contains("--qa-hk-consent-sheet") {
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.85) {
                                consentState.requestConsent(for: .rideDetailPostcard)
                            }
                        }
                    }
                    .onChange(of: detail.ride?.id) { loadedId in
                        guard loadedId != nil else { return }
                        let args = ProcessInfo.processInfo.arguments
                        if args.contains("--qa-scroll-export") {
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                                scrollProxy.scrollTo("ride-detail-delete-section", anchor: .bottom)
                            }
                        }
                        if args.contains("--qa-hk-consent-sheet") {
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.85) {
                                consentState.requestConsent(for: .rideDetailPostcard)
                            }
                        }
                    }
                    #endif
                }

                // Pinned strictly inside safeArea (outside ScrollView) so top floating controls never collide with iOS status bar / Dynamic Island.
                if ride != nil {
                    RideDetailFloatingTopHeaderBar(
                        parentBackLabel: store.backParentTitle,
                        isMaskPrivacyZonesOnPreview: detail.isMaskPrivacyZonesOnPreview,
                        activePrivacyZoneCount: detail.activePrivacyZoneCount,
                        surfacePreference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency,
                        onBack: { store.navigateBack() },
                        onTogglePrivacyPreview: { store.toggleRideDetailPrivacyPreview() }
                    )
                    .padding(.horizontal, theme.metrics.safeAreaSide)
                    .padding(.top, theme.metrics.spacingSm)
                }
            }
        }
        .alert("Удалить «\(displayTitle)»?", isPresented: $isDeleteAlertPresented) {
            Button("Удалить", role: .destructive) {
                Task {
                    _ = await store.deleteCurrentRideDetail()
                }
            }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text(
                ride?.provenance.sourceProvider.isHealthKit == true
                    ? "Поездка из Apple Health будет удалена из приложения, а уникальные участки снова скроет туман."
                    : "Поездка будет удалена из журнала, пробег велосипеда обновится, а уникальные участки снова скроет туман."
            )
        }
        .sheet(
            item: $consentState.presentedKind,
            onDismiss: { handleConsentSheetDismissed() }
        ) { kind in
            HealthKitVisualExportConsentSheet(
                exportKind: kind,
                activePrivacyZoneCount: store.rideDetail.activePrivacyZoneCount,
                activePrivacyRadiusMeters: store.rideDetail.activePrivacyRadiusMeters,
                onConfirm: {
                    consentState.confirmConsent()
                },
                onCancel: {
                    consentState.cancelConsent()
                }
            )
            .tvTheme(theme)
            .presentationDetents([.medium])
            .presentationDragIndicator(.visible)
        }
        #if canImport(UIKit)
        .sheet(
            item: $shareSheetItem,
            onDismiss: {
                TraVerseShareTempStorage.cleanupExportedFile(at: lastPresentedShareURL)
                lastPresentedShareURL = nil
            }
        ) { item in
            RideDetailActivityShareSheet(items: [item.fileURL]) {
                TraVerseShareTempStorage.cleanupExportedFile(at: item.fileURL)
                if lastPresentedShareURL == item.fileURL {
                    lastPresentedShareURL = nil
                }
            }
        }
        #endif
    }

    private func rideHeaderAndMetricsSection(
        ride: PersistedRideDetail,
        displayTitle: String,
        detail: RideDetailUiSnapshot,
        cardShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let kmText = RideHistoryUiFormatter.formatDistanceKm(ride.distanceMeters)
        let durationText = RideHistoryUiFormatter.formatDurationHuman(ride.durationMs)
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: ride.startedAtMs)
        let bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let isDeletedBike = RideHistoryUiFormatter.isRideBikeDeleted(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )

        return VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            if !isEditingMetadata {
                HStack(alignment: .top, spacing: theme.metrics.spacingSm) {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Button {
                            beginEditing(ride: ride)
                        } label: {
                            Text(displayTitle)
                                .tvTextStyle(theme.typography.titleScreen)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .multilineTextAlignment(.leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .buttonStyle(.plain)

                        Text("\(dateText) · \(bikeLabel)")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Button {
                        beginEditing(ride: ride)
                    } label: {
                        Image(systemName: "pencil")
                            .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                            .foregroundStyle(theme.colors.inkPrimary)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                            .background(theme.colors.surfaceElevated, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Редактировать название и велосипед")
                }
            } else {
                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    TextField("Название поездки", text: $draftTitle)
                        .tvTextStyle(theme.typography.bodyPrimary)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(theme.colors.surfaceCard, in: fieldShape)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: theme.metrics.spacingSm) {
                            metadataBikeChip(
                                label: isDeletedBike ? RideHistoryUiFormatter.deletedBikeLabelRu : RideHistoryUiFormatter.noBikeLabelRu,
                                selected: draftBikeId == nil
                            ) { draftBikeId = nil }

                            ForEach(store.bikeGarage.bikes) { item in
                                metadataBikeChip(
                                    label: item.bike.name,
                                    selected: draftBikeId == item.id
                                ) { draftBikeId = item.id }
                            }
                        }
                    }

                    HStack(spacing: theme.metrics.spacingSm) {
                        TvSecondaryButton(
                            title: "Отмена",
                            state: detail.isSavingMetadata ? .disabled : .default
                        ) {
                            isEditingMetadata = false
                        }
                        TvPrimaryButton(
                            title: "Сохранить",
                            state: detail.isSavingMetadata ? .loading : .default
                        ) {
                            Task {
                                let saved = await store.saveRideDetailMetadata(
                                    title: draftTitle,
                                    bikeId: draftBikeId
                                )
                                if saved { isEditingMetadata = false }
                            }
                        }
                    }
                }
                .padding(theme.metrics.spacingMd)
                .background(theme.colors.surfaceElevated, in: cardShape)
            }

            Text("\(kmText) · \(durationText)")
                .tvTextStyle(theme.typography.metricInline)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func beginEditing(ride: PersistedRideDetail) {
        draftTitle = ride.title ?? ""
        draftBikeId = RideHistoryUiFormatter.resolveEditableBikeId(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )
        isEditingMetadata = true
    }

    private func metadataBikeChip(
        label: String,
        selected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        return Button(action: action) {
            Text(label)
                .tvTextStyle(theme.typography.bodySecondary)
                .fontWeight(selected ? .semibold : .regular)
                .foregroundStyle(selected ? theme.colors.inkOnAccent : theme.colors.inkPrimary)
                .lineLimit(1)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(selected ? theme.colors.accentPrimary : theme.colors.surfaceCard, in: shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }

    private func reExportActionsSection(
        ride: PersistedRideDetail,
        detail: RideDetailUiSnapshot,
        displayTitle: String
    ) -> some View {
        let isHealthKitRide = ride.provenance.sourceProvider.isHealthKit
        let canShareGpxAndRepeat = detail.isExternalShareAllowed && !isHealthKitRide
        let canExportPostcard = canShareGpxAndRepeat || isHealthKitRide
        let ctaShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let actions = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: theme.metrics.spacingSm))
            : AnyLayout(HStackLayout(spacing: theme.metrics.spacingSm))

        return VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            if isHealthKitRide {
                TvStatusBanner(
                    title: "Поездка из Apple Health",
                    message: RideDetailUiSnapshot.healthKitGpxAndRepeatBlockedNoteRu(
                        hasActivePrivacyZone: detail.activePrivacyZoneCount > 0
                    ),
                    tone: .info
                )
            } else if !canShareGpxAndRepeat {
                TvStatusBanner(
                    title: "Ограничение Apple Health",
                    message: detail.shareBlockedReason ?? RideDetailUiSnapshot.healthKitShareBlockedMessageRu,
                    tone: .info
                )
            }

            if let statusMessage = detail.statusMessage {
                TvToast(message: statusMessage, tone: .success)
            }
            if let errorMessage = detail.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            actions {
                Button {
                    if isHealthKitRide {
                        TvHaptics.trigger(.lightImpact)
                        consentState.requestConsent(for: .rideDetailPostcard)
                    } else {
                        Task {
                            await exportRidePostcardAsync(
                                ride: ride,
                                detail: detail,
                                displayTitle: displayTitle,
                                includeHealthKitVisualsOnDevice: false
                            )
                        }
                    }
                } label: {
                    HStack(spacing: theme.metrics.spacingXs) {
                        TvIconView(.share, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                        Text("Открытка 9:16")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(theme.colors.inkOnAccent)
                            .multilineTextAlignment(.center)
                    }
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.vertical, theme.metrics.spacingXs)
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                    .background(canExportPostcard ? theme.colors.accentPrimary : theme.colors.surfaceElevated, in: ctaShape)
                }
                .buttonStyle(.plain)
                .disabled(!canExportPostcard || detail.isLoading || detail.isPreparingExport)

                Button {
                    Task {
                        if let gpxURL = await store.exportRideDetailGpx() {
                            lastPresentedShareURL = gpxURL
                            shareSheetItem = RideDetailShareSheetItem(fileURL: gpxURL)
                        }
                    }
                } label: {
                    Text("Экспорт GPX")
                        .tvTextStyle(theme.typography.buttonLabel)
                        .foregroundStyle(canShareGpxAndRepeat && !detail.isLoading ? theme.colors.inkPrimary : theme.colors.inkTertiary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .padding(.vertical, theme.metrics.spacingXs)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                        .background(theme.colors.surfaceElevated, in: ctaShape)
                }
                .buttonStyle(.plain)
                .disabled(!canShareGpxAndRepeat || detail.isLoading || detail.isPreparingExport)
            }

            // INVARIANT: Apple 5.1.3 — "Повторить маршрут" blocks APPLE_HEALTHKIT rides from saving into main.sqlite saved_routes.
            if !isHealthKitRide {
                Button {
                    TvHaptics.trigger(.selection)
                    _ = store.repeatRideAsRoute(ride, saveToLibrary: true)
                } label: {
                    HStack(spacing: theme.metrics.spacingXs) {
                        TvIconView(.route, size: theme.metrics.spacingLg, color: detail.isLoading ? theme.colors.inkTertiary : theme.colors.inkPrimary, weight: .semibold)
                        Text("Повторить маршрут")
                            .tvTextStyle(theme.typography.buttonLabel)
                            .foregroundStyle(detail.isLoading ? theme.colors.inkTertiary : theme.colors.inkPrimary)
                    }
                    .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin + theme.metrics.spacingXs)
                    .background(theme.colors.surfaceElevated, in: ctaShape)
                }
                .buttonStyle(.plain)
                .disabled(detail.isLoading)
            }
        }
    }

    private func handleConsentSheetDismissed() {
        guard consentState.consumeConfirmedActionOnDismiss() == .rideDetailPostcard,
              let currentRide = store.rideDetail.ride else { return }
        let title = RideHistoryUiFormatter.formatRideTitle(
            title: currentRide.title,
            startedAtMs: currentRide.startedAtMs
        )
        Task {
            await exportRidePostcardAsync(
                ride: currentRide,
                detail: store.rideDetail,
                displayTitle: title,
                includeHealthKitVisualsOnDevice: true
            )
        }
    }

    @MainActor
    private func exportRidePostcardAsync(
        ride: PersistedRideDetail,
        detail: RideDetailUiSnapshot,
        displayTitle: String,
        includeHealthKitVisualsOnDevice: Bool
    ) async {
        guard !store.rideDetail.isPreparingExport else { return }
        guard let maskedSegments = store.prepareMaskedSegmentsForExternalRideExport(
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice
        ) else { return }
        store.rideDetail.isPreparingExport = true
        defer { store.rideDetail.isPreparingExport = false }

        let activeZones = (store.onActivePrivacyZones?() ?? detail.activePrivacyZones).filter(\.active)
        let mapProvider = store.mapViewportProvider as? LiveMapLibreViewportProvider
        let nativeCore = mapProvider?.attachedNativeCore
        let gazetteer = store.onLoadGazetteerMacroEntries?() ?? []
        let expectedProgress = store.confirmedRideProgress(rideId: ride.id)
        let preRenderedMap = await TimeLapseMp4Exporter.renderRidePostcardMapImage(
            ride: ride,
            maskedSegments: maskedSegments,
            activePrivacyZones: activeZones,
            theme: theme,
            mapProvider: mapProvider,
            nativeCore: nativeCore,
            hexCenterResolver: store.onResolveH3Center,
            gazetteerEntries: gazetteer
        )
        guard store.rideDetail.ride?.id == ride.id else { return }
        let confirmedNewHexCount = activeZones.isEmpty
            ? store.confirmedPostcardOpenings(rideId: ride.id, expected: expectedProgress)
            : nil
        if let pngURL = Self.renderRideDetailPostcardPng(
            ride: ride,
            displayTitle: displayTitle,
            maskedSegments: maskedSegments,
            elevationProfile: detail.elevationProfile,
            activePrivacyZoneCount: activeZones.count,
            activePrivacyRadiusMeters: activeZones.map { Int($0.radiusMeters.rounded()) }.max(),
            theme: theme,
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice,
            preRenderedMapImage: preRenderedMap,
            confirmedNewHexCount: confirmedNewHexCount
        ) {
            if confirmedNewHexCount != nil,
               store.confirmedPostcardOpenings(rideId: ride.id, expected: expectedProgress) != confirmedNewHexCount {
                try? FileManager.default.removeItem(at: pngURL)
                store.rideDetail.errorMessage = "Прогресс поездки изменился. Повторите экспорт."
                return
            }
            store.rideDetail.errorMessage = nil
            store.rideDetail.statusMessage = "Открытка 9:16 готова к отправке"
            lastPresentedShareURL = pngURL
            shareSheetItem = RideDetailShareSheetItem(fileURL: pngURL)
        } else {
            store.rideDetail.errorMessage = "Не удалось подготовить открытку 9:16."
        }
    }

    @MainActor
    public static func renderRideDetailPostcardPng(
        ride: PersistedRideDetail,
        displayTitle: String,
        maskedSegments: [PersistedTrackSegment],
        elevationProfile: RideElevationProfileSnapshot,
        activePrivacyZoneCount: Int,
        activePrivacyRadiusMeters: Int? = nil,
        theme: TvTheme,
        includeHealthKitVisualsOnDevice: Bool = false,
        preRenderedMapImage: CGImage? = nil,
        confirmedNewHexCount: Int? = nil
    ) -> URL? {
        // INVARIANT: Apple 5.1.3(i) defense-in-depth — default path rejects APPLE_HEALTHKIT rides;
        // only explicit on-device visual opt-in (includeHealthKitVisualsOnDevice == true) renders a zero-biometric PNG.
        let isAllowed = (!ride.provenance.sourceProvider.isHealthKit && ride.isExternalShareAllowed)
            || (includeHealthKitVisualsOnDevice && ride.provenance.sourceProvider.isHealthKit)
        guard isAllowed else {
            return nil
        }

        let content = RideDetailPostcardExportCanvasView(
            theme: theme,
            displayTitle: displayTitle,
            ride: ride,
            maskedSegments: maskedSegments,
            elevationProfile: elevationProfile,
            activePrivacyZoneCount: activePrivacyZoneCount,
            activePrivacyRadiusMeters: activePrivacyRadiusMeters,
            preRenderedMapImage: preRenderedMapImage,
            confirmedNewHexCount: !ride.provenance.sourceProvider.isHealthKit && activePrivacyZoneCount == 0 ? confirmedNewHexCount : nil
        )
        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(width: 540, height: 960)
        renderer.scale = 2.0

        let fileURL = TraVerseShareTempStorage.shareTempDirectory()
            .appendingPathComponent("traverse-ride-detail-9x16-\(UUID().uuidString.lowercased()).png")

        #if canImport(UIKit)
        guard let uiImage = renderer.uiImage, let data = uiImage.pngData() else { return nil }
        do {
            try data.write(to: fileURL, options: .atomic)
            return fileURL
        } catch {
            return nil
        }
        #elseif canImport(ImageIO)
        guard let cgImage = renderer.cgImage,
              let pngData = CFDataCreateMutable(nil, 0),
              let destination = CGImageDestinationCreateWithData(pngData, "public.png" as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(destination, cgImage, nil)
        guard CGImageDestinationFinalize(destination) else {
            return nil
        }
        do {
            try (pngData as Data).write(to: fileURL, options: .atomic)
            return fileURL
        } catch {
            return nil
        }
        #else
        return nil
        #endif
    }
}

// MARK: - 42% Ride Detail Live MapLibre Hero (Solid 2-Layer Route + Scrub Marker + Floating Таймлапс)

private struct RideDetailFloatingTopHeaderBar: View {
    @Environment(\.tvTheme) private var theme

    let parentBackLabel: String
    let isMaskPrivacyZonesOnPreview: Bool
    let activePrivacyZoneCount: Int
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onBack: () -> Void
    let onTogglePrivacyPreview: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        HStack(spacing: theme.metrics.spacingSm) {
            Button(action: onBack) {
                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(.back, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.inkPrimary, weight: .semibold)
                    Text(parentBackLabel)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .tvSurfaceGlass(
                    role: .floatingControl,
                    cornerRadius: theme.metrics.radiusPill,
                    preference: surfacePreference,
                    overrideReduceTransparency: overrideReduceTransparency
                )
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Назад: \(parentBackLabel)")

            Spacer(minLength: theme.metrics.spacingSm)

            if activePrivacyZoneCount > 0 {
                Button(action: onTogglePrivacyPreview) {
                    HStack(spacing: theme.metrics.spacingXs) {
                        TvIconView(.shield, size: theme.metrics.spacingMd + sizing.borderStrong, color: isMaskPrivacyZonesOnPreview ? theme.colors.wearOk : theme.colors.inkSecondary)
                        Text(isMaskPrivacyZonesOnPreview ? "Дом скрыт" : "Полный трек")
                            .tvTextStyle(theme.typography.captionMetric)
                            .foregroundStyle(theme.colors.inkPrimary)
                    }
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .frame(minHeight: theme.metrics.touchMin)
                    .tvSurfaceGlass(
                        role: .floatingControl,
                        cornerRadius: theme.metrics.radiusPill,
                        preference: surfacePreference,
                        overrideReduceTransparency: overrideReduceTransparency
                    )
                }
                .buttonStyle(.plain)
            }
        }
    }
}

private struct RideDetailTrackMapHero: View {
    @Environment(\.tvTheme) private var theme

    let provider: LiveMapLibreViewportProvider?
    let displaySegments: [PersistedTrackSegment]
    let scrubCoordinate: RedactedGeoPoint?
    let height: CGFloat
    let isLoadingDetails: Bool
    let surfacePreference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?
    let onOpenTimeLapse: () -> Void

    var body: some View {
        ZStack {
            #if canImport(MapLibre) && canImport(UIKit)
            if let provider {
                RideDetailLiveMapLibreView(
                    basemap: provider.basemap,
                    basemapSourceURLString: provider.effectiveBasemapSourceURLString,
                    packBBox: provider.packBBox,
                    regionalMaskBBoxes: provider.effectiveRegionalMaskBBoxes,
                    overviewBasemap: provider.overviewBasemap,
                    displaySegments: displaySegments,
                    scrubCoordinate: scrubCoordinate
                )
            } else {
                RideDetailFallbackTrackCanvas(displaySegments: displaySegments, scrubCoordinate: scrubCoordinate)
            }
            #else
            RideDetailFallbackTrackCanvas(displaySegments: displaySegments, scrubCoordinate: scrubCoordinate)
            #endif
        }
        .frame(maxWidth: .infinity, minHeight: height, maxHeight: height)
        .overlay(alignment: .bottomTrailing) {
            Button(action: onOpenTimeLapse) {
                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(.playCircle, size: theme.metrics.spacingLg, color: theme.colors.accentPrimary, weight: .semibold)
                    Text("Таймлапс")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .tvSurfaceGlass(
                    role: .floatingControl,
                    cornerRadius: theme.metrics.radiusPill,
                    preference: surfacePreference,
                    overrideReduceTransparency: overrideReduceTransparency
                )
            }
            .buttonStyle(.plain)
            .disabled(isLoadingDetails)
            .opacity(isLoadingDetails ? 0.5 : 1.0)
            .padding(.trailing, theme.metrics.touchMin + theme.metrics.spacingSm)
            .padding(.bottom, theme.metrics.spacingMd)
            .accessibilityLabel("Открыть таймлапс поездки")
        }
    }
}

#if canImport(MapLibre) && canImport(UIKit)
private final class RideDetailLayoutAwareMapView: MLNMapView {
    var onBoundsReady: ((MLNMapView) -> Void)?
    private var lastLaidOutSize: CGSize = .zero

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 1, bounds.height > 1, bounds.size != lastLaidOutSize else { return }
        lastLaidOutSize = bounds.size
        onBoundsReady?(self)
    }
}

private struct RideDetailLiveMapLibreView: UIViewRepresentable {
    @Environment(\.tvTheme) var theme

    let basemap: URL?
    let basemapSourceURLString: String?
    let packBBox: RegionPackCatalogBBox?
    let regionalMaskBBoxes: [RegionPackCatalogBBox]
    let overviewBasemap: URL?
    let displaySegments: [PersistedTrackSegment]
    let scrubCoordinate: RedactedGeoPoint?

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> RideDetailLayoutAwareMapView {
        IosWorldTileMapLibreBootstrap.install()
        let styleJson = (try? OfflineAtlasStyle.json(
            basemap: basemap,
            basemapSourceURLString: basemapSourceURLString,
            packBBox: packBBox,
            packBBoxes: regionalMaskBBoxes,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false
        )) ?? "{}"
        let map = RideDetailLayoutAwareMapView(frame: .zero, styleJSON: styleJson)
        map.delegate = context.coordinator
        map.logoView.isHidden = true
        map.attributionButton.isHidden = false
        map.showsUserLocation = false
        map.compassView.isHidden = true
        map.onBoundsReady = { [weak coordinator = context.coordinator] mapView in
            coordinator?.fitCameraIfPossible(on: mapView)
        }
        if let style = map.style {
            context.coordinator.mapView(map, didFinishLoading: style)
        }
        return map
    }

    func updateUIView(_ map: RideDetailLayoutAwareMapView, context: Context) {
        let previous = context.coordinator.parent
        let styleChanged = previous.theme.mode != theme.mode
            || previous.theme.preset != theme.preset
            || previous.basemap != basemap
            || previous.basemapSourceURLString != basemapSourceURLString
            || previous.packBBox != packBBox
            || previous.regionalMaskBBoxes != regionalMaskBBoxes
            || previous.overviewBasemap != overviewBasemap
        let segmentsChanged = previous.displaySegments != displaySegments
        let scrubChanged = previous.scrubCoordinate != scrubCoordinate
        context.coordinator.parent = self

        if styleChanged {
            context.coordinator.needsCameraFit = true
            let styleJson = (try? OfflineAtlasStyle.json(
                basemap: basemap,
                basemapSourceURLString: basemapSourceURLString,
                packBBox: packBBox,
                packBBoxes: regionalMaskBBoxes,
                overviewBasemap: overviewBasemap,
                theme: theme,
                relief: false
            )) ?? "{}"
            map.styleJSON = styleJson
        } else if segmentsChanged {
            context.coordinator.needsCameraFit = true
            if let style = map.style {
                context.coordinator.syncTrackOverlay(on: map, style: style)
                context.coordinator.syncScrubMarker(on: style)
            }
            context.coordinator.fitCameraIfPossible(on: map)
        } else if scrubChanged, let style = map.style {
            context.coordinator.syncScrubMarker(on: style)
        } else if context.coordinator.needsCameraFit {
            context.coordinator.fitCameraIfPossible(on: map)
        }
    }

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        var parent: RideDetailLiveMapLibreView
        var needsCameraFit = true

        init(_ parent: RideDetailLiveMapLibreView) {
            self.parent = parent
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            Cartography35PatternAtlas.registerBotanicalStippleOnly(on: style, theme: parent.theme)
            syncTrackOverlay(on: mapView, style: style)
            syncScrubMarker(on: style)
            needsCameraFit = true
            fitCameraIfPossible(on: mapView)
        }

        func syncTrackOverlay(on mapView: MLNMapView, style: MLNStyle) {
            // INVARIANT: Solid 2-layer cased route track (Law #7) with independent MLNPolylineFeature per segment (0 cross-zone chords).
            var features: [MLNPolylineFeature] = []
            features.reserveCapacity(parent.displaySegments.count)
            for segment in parent.displaySegments {
                var coords: [CLLocationCoordinate2D] = segment.points.compactMap { pt in
                    guard pt.latDeg.isFinite, pt.lonDeg.isFinite else { return nil }
                    return CLLocationCoordinate2D(latitude: pt.latDeg, longitude: pt.lonDeg)
                }
                guard coords.count >= 2 else { continue }
                let feature = MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count))
                feature.attributes = [
                    "segment_index": segment.index,
                    "motorized": segment.suspectedMotorized,
                ]
                features.append(feature)
            }
            let collection = MLNShapeCollectionFeature(shapes: features)

            if let existingSource = style.source(withIdentifier: RideDetailTrackGeometry.sourceIdentifier) as? MLNShapeSource {
                existingSource.shape = collection
                return
            }

            let source = MLNShapeSource(
                identifier: RideDetailTrackGeometry.sourceIdentifier,
                shape: collection,
                options: nil
            )
            style.addSource(source)

            let casingColor: UIColor = .init(parent.theme.colors.mapRouteCasing)
            let cleanTrackColor: UIColor = .init(parent.theme.colors.mapPlannedRoute)
            let motorizedColor: UIColor = .init(parent.theme.colors.accentTimerRed)
            let xrayOpacity = RouteLineLayerPolicy.xrayOpacity(for: parent.theme)
            let showsHudTopCasing = RouteLineLayerPolicy.showsHudTopCasing(for: parent.theme)

            // Pass 1 (grounded strictly below buildings-3d): solid cased ride detail track
            let casingLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.casingLayerIdentifier,
                source: source
            )
            casingLayer.lineColor = NSExpression(forConstantValue: casingColor)
            casingLayer.lineWidth = NSExpression(forConstantValue: 9.0)
            casingLayer.lineCap = NSExpression(forConstantValue: "round")
            casingLayer.lineJoin = NSExpression(forConstantValue: "round")

            let cleanLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.cleanLineLayerIdentifier,
                source: source
            )
            cleanLayer.predicate = NSPredicate(format: "motorized != YES")
            cleanLayer.lineColor = NSExpression(forConstantValue: cleanTrackColor)
            cleanLayer.lineWidth = NSExpression(forConstantValue: 5.5)
            cleanLayer.lineCap = NSExpression(forConstantValue: "round")
            cleanLayer.lineJoin = NSExpression(forConstantValue: "round")
            cleanLayer.lineDashPattern = nil

            let motorizedLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.motorizedLineLayerIdentifier,
                source: source
            )
            motorizedLayer.predicate = NSPredicate(format: "motorized == YES")
            motorizedLayer.lineColor = NSExpression(forConstantValue: motorizedColor)
            motorizedLayer.lineWidth = NSExpression(forConstantValue: 5.0)
            motorizedLayer.lineCap = NSExpression(forConstantValue: "round")
            motorizedLayer.lineJoin = NSExpression(forConstantValue: "round")

            Cartography35FogStyleApplier.insertGroundedLayer(
                motorizedLayer,
                in: style,
                before: [FogLayerZOrderPolicy.buildings3DLayerId]
            )
            style.insertLayer(cleanLayer, below: motorizedLayer)
            style.insertLayer(casingLayer, below: cleanLayer)

            // Pass 2 (above place-city, strictly below scrub marker): translucent X-ray peek-through (100% + white casing in Sunlight HUD)
            let hudTopCasing = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.casingHudTopLayerIdentifier,
                source: source
            )
            hudTopCasing.isVisible = showsHudTopCasing
            hudTopCasing.lineColor = NSExpression(forConstantValue: casingColor)
            hudTopCasing.lineWidth = NSExpression(forConstantValue: 9.0)
            hudTopCasing.lineCap = NSExpression(forConstantValue: "round")
            hudTopCasing.lineJoin = NSExpression(forConstantValue: "round")

            let cleanXrayLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.cleanXrayLayerIdentifier,
                source: source
            )
            cleanXrayLayer.predicate = NSPredicate(format: "motorized != YES")
            cleanXrayLayer.lineColor = NSExpression(forConstantValue: cleanTrackColor)
            cleanXrayLayer.lineWidth = NSExpression(forConstantValue: 5.5)
            cleanXrayLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
            cleanXrayLayer.lineCap = NSExpression(forConstantValue: "round")
            cleanXrayLayer.lineJoin = NSExpression(forConstantValue: "round")
            cleanXrayLayer.lineDashPattern = nil

            let motorizedXrayLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.motorizedXrayLayerIdentifier,
                source: source
            )
            motorizedXrayLayer.predicate = NSPredicate(format: "motorized == YES")
            motorizedXrayLayer.lineColor = NSExpression(forConstantValue: motorizedColor)
            motorizedXrayLayer.lineWidth = NSExpression(forConstantValue: 5.0)
            motorizedXrayLayer.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
            motorizedXrayLayer.lineCap = NSExpression(forConstantValue: "round")
            motorizedXrayLayer.lineJoin = NSExpression(forConstantValue: "round")

            Cartography35FogStyleApplier.insertXrayRouteLayer(
                motorizedXrayLayer,
                in: style,
                before: [RideDetailTrackGeometry.scrubMarkerLayerIdentifier]
            )
            style.insertLayer(cleanXrayLayer, below: motorizedXrayLayer)
            style.insertLayer(hudTopCasing, below: cleanXrayLayer)
        }

        func syncScrubMarker(on style: MLNStyle) {
            let features: [MLNPointFeature]
            if let coord = parent.scrubCoordinate {
                let pt = MLNPointFeature()
                pt.coordinate = CLLocationCoordinate2D(latitude: coord.latDeg, longitude: coord.lonDeg)
                features = [pt]
            } else {
                features = []
            }
            let collection = MLNShapeCollectionFeature(shapes: features)
            if let existing = style.source(withIdentifier: RideDetailTrackGeometry.scrubMarkerSourceIdentifier) as? MLNShapeSource {
                existing.shape = collection
                return
            }
            let source = MLNShapeSource(
                identifier: RideDetailTrackGeometry.scrubMarkerSourceIdentifier,
                shape: collection,
                options: nil
            )
            style.addSource(source)

            let marker = MLNCircleStyleLayer(
                identifier: RideDetailTrackGeometry.scrubMarkerLayerIdentifier,
                source: source
            )
            let fillColor: UIColor = .init(parent.theme.colors.accentPrimary)
            let strokeColor: UIColor = .init(parent.theme.colors.surfaceCard)
            marker.circleRadius = NSExpression(forConstantValue: 7.5)
            marker.circleColor = NSExpression(forConstantValue: fillColor)
            marker.circleStrokeColor = NSExpression(forConstantValue: strokeColor)
            marker.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
            style.addLayer(marker)
        }

        func fitCameraIfPossible(on mapView: MLNMapView) {
            guard mapView.bounds.width > 1, mapView.bounds.height > 1 else {
                needsCameraFit = true
                return
            }
            guard let bounds = RideDetailTrackGeometry.computeBounds(displaySegments: parent.displaySegments) else {
                return
            }
            needsCameraFit = false
            if bounds.isDegenerate {
                mapView.setCenter(
                    CLLocationCoordinate2D(latitude: bounds.centerLat, longitude: bounds.centerLon),
                    zoomLevel: 14.5,
                    animated: false
                )
            } else {
                let sidePad = min(CGFloat(parent.theme.metrics.spacing2xl), mapView.bounds.width * 0.16)
                let topPad = min(CGFloat(parent.theme.metrics.spacing2xl + parent.theme.metrics.touchMin), mapView.bounds.height * 0.28)
                let bottomPad = min(CGFloat(parent.theme.metrics.spacing2xl + parent.theme.metrics.touchMin), mapView.bounds.height * 0.28)
                let mlBounds = MLNCoordinateBounds(
                    sw: CLLocationCoordinate2D(latitude: bounds.minLat, longitude: bounds.minLon),
                    ne: CLLocationCoordinate2D(latitude: bounds.maxLat, longitude: bounds.maxLon)
                )
                mapView.setVisibleCoordinateBounds(
                    mlBounds,
                    edgePadding: UIEdgeInsets(top: topPad, left: sidePad, bottom: bottomPad, right: sidePad),
                    animated: false,
                    completionHandler: nil
                )
            }
        }
    }
}
#endif

private struct RideDetailFallbackTrackCanvas: View {
    @Environment(\.tvTheme) private var theme
    let displaySegments: [PersistedTrackSegment]
    var scrubCoordinate: RedactedGeoPoint? = nil

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let bounds = RideDetailTrackGeometry.computeBounds(displaySegments: displaySegments)

        Canvas { context, size in
            let w = size.width
            let h = size.height
            guard w > 0, h > 0 else { return }

            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.mapFog.ground.color))
            guard let bounds else { return }

            let pad = min(w, h) * 0.14
            let drawW = max(1.0, w - pad * 2.0)
            let drawH = max(1.0, h - pad * 2.0)
            let lonSpan = (bounds.maxLon - bounds.minLon) > 1e-6 ? (bounds.maxLon - bounds.minLon) : 1e-4
            let latSpan = (bounds.maxLat - bounds.minLat) > 1e-6 ? (bounds.maxLat - bounds.minLat) : 1e-4
            let casingWidth = sizing.borderStrong * 3.8
            let trackWidth = sizing.borderStrong * 2.3

            for segment in displaySegments where segment.points.count >= 2 {
                var path = Path()
                for (idx, pt) in segment.points.enumerated() {
                    let normX = min(max((pt.lonDeg - bounds.minLon) / lonSpan, 0.0), 1.0)
                    let normY = min(max((pt.latDeg - bounds.minLat) / latSpan, 0.0), 1.0)
                    let cgPt = CGPoint(x: pad + CGFloat(normX) * drawW, y: pad + CGFloat(1.0 - normY) * drawH)
                    if idx == 0 { path.move(to: cgPt) } else { path.addLine(to: cgPt) }
                }
                context.stroke(
                    path,
                    with: .color(theme.colors.mapRouteCasing),
                    style: StrokeStyle(lineWidth: casingWidth, lineCap: .round, lineJoin: .round)
                )
                context.stroke(
                    path,
                    with: .color(segment.suspectedMotorized ? theme.colors.accentTimerRed : theme.colors.mapPlannedRoute),
                    style: StrokeStyle(lineWidth: trackWidth, lineCap: .round, lineJoin: .round)
                )
            }

            if let scrub = scrubCoordinate {
                let normX = min(max((scrub.lonDeg - bounds.minLon) / lonSpan, 0.0), 1.0)
                let normY = min(max((scrub.latDeg - bounds.minLat) / latSpan, 0.0), 1.0)
                let pt = CGPoint(x: pad + CGFloat(normX) * drawW, y: pad + CGFloat(1.0 - normY) * drawH)
                let r = theme.metrics.spacingSm
                let rect = CGRect(x: pt.x - r, y: pt.y - r, width: r * 2, height: r * 2)
                context.fill(Path(ellipseIn: rect), with: .color(theme.colors.accentPrimary))
                context.stroke(Path(ellipseIn: rect), with: .color(theme.colors.surfaceCard), lineWidth: sizing.borderStrong)
            }
        }
    }
}

// MARK: - Interactive 48-Point Elevation Profile Chart (12pt Horizontal Canvas Padding, Scrubs Live Map)

public struct RideDetailElevationProfileCard: View {
    @Environment(\.tvTheme) private var theme
    public let profile: RideElevationProfileSnapshot
    public var totalDistanceKm: Double
    public var scrubFraction: Double?
    public var onScrubFraction: ((Double?) -> Void)?

    public init(
        profile: RideElevationProfileSnapshot,
        totalDistanceKm: Double = 0.0,
        scrubFraction: Double? = nil,
        onScrubFraction: ((Double?) -> Void)? = nil
    ) {
        self.profile = profile
        self.totalDistanceKm = totalDistanceKm
        self.scrubFraction = scrubFraction
        self.onScrubFraction = onScrubFraction
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let chartShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let safeSamples = profile.elevationProfileMeters.filter(\.isFinite)
        let gainInt = max(0, Int(profile.elevationGainMeters.rounded()))
        let summaryLabel: String = {
            if let fraction = scrubFraction, safeSamples.count >= 2 {
                let clamped = min(max(fraction, 0.0), 1.0)
                let idxF = clamped * Double(safeSamples.count - 1)
                let lo = Int(floor(idxF))
                let hi = min(safeSamples.count - 1, lo + 1)
                let t = idxF - Double(lo)
                let elev = safeSamples[lo] + (safeSamples[hi] - safeSamples[lo]) * t
                let km = totalDistanceKm * clamped
                let kmStr = String(format: "%.1f км", km).replacingOccurrences(of: ".", with: ",")
                return "\(kmStr) · \(Int(elev.rounded())) м"
            }
            if profile.hasElevationData {
                let peak = profile.peakElevationMeters.map { " · пик \(Int($0.rounded())) м" } ?? ""
                return "Набор +\(TraVerseUiStore.formatGroupedInt(gainInt)) м\(peak)"
            }
            return "Нет данных высот"
        }()
        let chartHeight = theme.metrics.touchHudPrimary + theme.metrics.touchMin

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            HStack {
                Text("Профиль высот")
                    .tvTextStyle(theme.typography.sectionTitle)
                    .foregroundStyle(theme.colors.inkPrimary)
                Spacer(minLength: theme.metrics.spacingSm)
                Text(summaryLabel)
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(scrubFraction != nil ? theme.colors.accentPrimary : theme.colors.inkSecondary)
            }

            GeometryReader { proxy in
                ZStack {
                    Canvas { context, size in
                        let w = size.width
                        let h = size.height
                        guard w > 0, h > 0 else { return }

                        // INVARIANT: 12pt horizontal padding inside Canvas so start/end/peak/scrub dots never clip.
                        let padX = min(theme.metrics.spacingMd, w * 0.12)
                        let drawW = max(1.0, w - padX * 2.0)
                        let gridColor = theme.colors.borderSeparator
                        let lineColor = theme.colors.accentPrimary
                        let peakHaloColor = theme.colors.surfaceCard
                        let peakDotColor = theme.colors.accentSecondary
                        let hairlinePx = sizing.hairline
                        let strokePx = sizing.borderStrong
                        let dotRadius = theme.metrics.spacingSm * 0.65

                        for frac in [CGFloat(0.25), CGFloat(0.55), CGFloat(0.85)] {
                            var gridLine = Path()
                            gridLine.move(to: CGPoint(x: padX, y: h * frac))
                            gridLine.addLine(to: CGPoint(x: padX + drawW, y: h * frac))
                            context.stroke(gridLine, with: .color(gridColor), lineWidth: hairlinePx)
                        }

                        guard profile.hasElevationData, safeSamples.count >= 2,
                              let minElev = safeSamples.min(),
                              let maxElev = safeSamples.max() else {
                            return
                        }

                        let span = maxElev - minElev
                        let isFlat = span <= 0.5
                        var peakIdx = 0
                        var peakVal = safeSamples[0]
                        let lastIdx = max(1, safeSamples.count - 1)
                        var pts: [CGPoint] = []
                        pts.reserveCapacity(safeSamples.count)

                        for (idx, elev) in safeSamples.enumerated() {
                            if elev > peakVal {
                                peakVal = elev
                                peakIdx = idx
                            }
                            let x = padX + drawW * CGFloat(idx) / CGFloat(lastIdx)
                            let normalized: CGFloat = isFlat
                                ? 0.5
                                : CGFloat(min(max((elev - minElev) / span, 0.0), 1.0))
                            let y = h * (0.85 - normalized * 0.65)
                            pts.append(CGPoint(x: x, y: y))
                        }

                        var linePath = Path()
                        linePath.move(to: pts[0])
                        for i in 1..<pts.count {
                            let prev = pts[i - 1]
                            let curr = pts[i]
                            let midX = (prev.x + curr.x) * 0.5
                            linePath.addCurve(
                                to: curr,
                                control1: CGPoint(x: midX, y: prev.y),
                                control2: CGPoint(x: midX, y: curr.y)
                            )
                        }

                        var areaPath = linePath
                        areaPath.addLine(to: CGPoint(x: padX + drawW, y: h))
                        areaPath.addLine(to: CGPoint(x: padX, y: h))
                        areaPath.closeSubpath()

                        context.fill(
                            areaPath,
                            with: .linearGradient(
                                Gradient(colors: [lineColor.opacity(0.24), lineColor.opacity(0.02)]),
                                startPoint: CGPoint(x: 0, y: 0),
                                endPoint: CGPoint(x: 0, y: h)
                            )
                        )
                        context.stroke(
                            linePath,
                            with: .color(lineColor),
                            style: StrokeStyle(lineWidth: strokePx, lineCap: .round, lineJoin: .round)
                        )

                        if let fraction = scrubFraction {
                            let clamped = min(max(fraction, 0.0), 1.0)
                            let idxF = clamped * Double(pts.count - 1)
                            let lo = Int(floor(idxF))
                            let hi = min(pts.count - 1, lo + 1)
                            let t = CGFloat(idxF - Double(lo))
                            let sx = pts[lo].x + (pts[hi].x - pts[lo].x) * t
                            let sy = pts[lo].y + (pts[hi].y - pts[lo].y) * t
                            var guide = Path()
                            guide.move(to: CGPoint(x: sx, y: 0))
                            guide.addLine(to: CGPoint(x: sx, y: h))
                            context.stroke(guide, with: .color(lineColor.opacity(0.45)), lineWidth: hairlinePx)
                            let dotRect = CGRect(x: sx - dotRadius, y: sy - dotRadius, width: dotRadius * 2, height: dotRadius * 2)
                            context.fill(Path(ellipseIn: dotRect), with: .color(lineColor))
                            context.stroke(Path(ellipseIn: dotRect), with: .color(peakHaloColor), lineWidth: strokePx)
                        } else {
                            let peakPt = pts[peakIdx]
                            let haloR = dotRadius * 1.35
                            let haloRect = CGRect(x: peakPt.x - haloR, y: peakPt.y - haloR, width: haloR * 2, height: haloR * 2)
                            let dotRect = CGRect(x: peakPt.x - dotRadius, y: peakPt.y - dotRadius, width: dotRadius * 2, height: dotRadius * 2)
                            context.fill(Path(ellipseIn: haloRect), with: .color(peakHaloColor))
                            context.fill(Path(ellipseIn: dotRect), with: .color(peakDotColor))
                        }
                    }

                    if !profile.hasElevationData || safeSamples.count < 2 {
                        Text("Нет данных рельефа для этой поездки")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkTertiary)
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            guard let onScrubFraction, profile.hasElevationData, proxy.size.width > 1 else { return }
                            let padX = min(theme.metrics.spacingMd, proxy.size.width * 0.12)
                            let drawW = max(1.0, proxy.size.width - padX * 2.0)
                            let frac = min(max(Double((value.location.x - padX) / drawW), 0.0), 1.0)
                            onScrubFraction(frac)
                        }
                        .onEnded { _ in
                            onScrubFraction?(nil)
                        }
                )
            }
            .frame(maxWidth: .infinity, minHeight: chartHeight, maxHeight: chartHeight)
            .background(theme.colors.surfaceElevated, in: chartShape)
            .clipShape(chartShape)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceCard, in: cardShape)
    }
}

// MARK: - 9:16 Masked Postcard Export Canvas View (1080×1920 @ 2x — Parity with 9:16 MP4)

private struct RideDetailPostcardExportCanvasView: View {
    let theme: TvTheme
    let displayTitle: String
    let ride: PersistedRideDetail
    let maskedSegments: [PersistedTrackSegment]
    let elevationProfile: RideElevationProfileSnapshot
    let activePrivacyZoneCount: Int
    let activePrivacyRadiusMeters: Int?
    let preRenderedMapImage: CGImage?
    let confirmedNewHexCount: Int?

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let kmText = RideHistoryUiFormatter.formatDistanceKm(ride.distanceMeters)
        let durationText = RideHistoryUiFormatter.formatDurationHuman(ride.durationMs)
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: ride.startedAtMs)
        let gainInt = max(0, Int(elevationProfile.elevationGainMeters.rounded()))
        let hasActivePrivacyZone = activePrivacyZoneCount > 0
        let privacyBadgeText: String = {
            guard hasActivePrivacyZone else { return "Атлас открытий" }
            let radius = activePrivacyRadiusMeters.map { PrivacyZoneUiSnapshot.formatRadiusRu(Double($0)) } ?? "500 м"
            return "Дом скрыт · \(radius)"
        }()
        let hero = [PostRideShareCardView.confirmedOpeningLabel(confirmedNewHexCount), kmText]
            .compactMap { $0 }
            .joined(separator: " · ")
        let secondaryMetrics = elevationProfile.hasElevationData
            ? "\(durationText) · Набор +\(gainInt) м"
            : durationText

        ZStack(alignment: .bottom) {
            if let preRenderedMapImage {
                Image(decorative: preRenderedMapImage, scale: 2.0)
                    .resizable()
                    .scaledToFill()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
            } else {
                RideDetailFallbackTrackCanvas(displaySegments: maskedSegments)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }

            // Floating frosted metrics card matching Time-Lapse 9:16 MP4 visual language 1:1
            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text(hero)
                    .tvTextStyle(theme.typography.titleLarge)
                    .foregroundStyle(theme.colors.accentPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)

                Text(displayTitle)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .lineLimit(2)

                HStack(spacing: theme.metrics.spacingSm) {
                    Text(secondaryMetrics)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Spacer(minLength: theme.metrics.spacingSm)
                    Text(dateText)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                }

                Rectangle()
                    .fill(theme.colors.borderSeparator)
                    .frame(maxWidth: .infinity, minHeight: sizing.hairline, maxHeight: sizing.hairline)

                HStack(spacing: theme.metrics.spacingXs) {
                    Text("\(TimeLapseVideoExportPlanner.footerBrandText) ·")
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)

                    if hasActivePrivacyZone {
                        TvIconView(.shield, size: theme.metrics.spacingMd, color: theme.colors.wearOk, weight: .semibold)
                    }

                    Text(privacyBadgeText)
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)

                    Spacer(minLength: theme.metrics.spacingXs)

                    Text(TimeLapseVideoExportPlanner.attributionText)
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkTertiary)
                        .lineLimit(1)
                }
            }
            .padding(theme.metrics.spacingLg)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceCard.opacity(0.94), in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.bottom, theme.metrics.spacing3xl)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
    }
}
