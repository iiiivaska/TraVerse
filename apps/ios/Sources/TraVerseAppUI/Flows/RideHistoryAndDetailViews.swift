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

// MARK: - Formatting & Geometry Helpers (Parity with Android PR-W2-6a & KMP RideDetailViewModel)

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

public enum RideHistoryUiFormatter {
    public static let deletedBikeLabelRu = "Байк удалён / Без байка"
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
        return "Заезд · \(formatter.string(from: date))"
    }

    public static func formatRideDateTime(
        startedAtMs: Int64,
        timeZone: TimeZone = .current
    ) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ru_RU")
        formatter.timeZone = timeZone
        formatter.dateFormat = "d MMM yyyy · HH:mm"
        let date = Date(timeIntervalSince1970: Double(max(0, startedAtMs)) / 1_000.0)
        return formatter.string(from: date)
    }

    public static func formatDurationHuman(_ durationMs: Int64) -> String {
        let clampedMs = max(0, durationMs)
        let totalMinutes = clampedMs / 60_000
        let hours = totalMinutes / 60
        let minutes = totalMinutes % 60
        if hours > 0 {
            return "\(hours)ч \(minutes)м"
        }
        if totalMinutes > 0 {
            return "\(minutes)м"
        }
        return clampedMs > 0 ? "< 1м" : "0м"
    }

    public static func formatDistanceKm(_ distanceMeters: Double) -> String {
        let safeKm = distanceMeters.isFinite ? max(0.0, distanceMeters) / 1_000.0 : 0.0
        return String(format: "%.1f км", safeKm)
    }

    public static func formatAvgSpeedKmh(distanceMeters: Double, durationMs: Int64) -> String {
        guard distanceMeters.isFinite, distanceMeters > 0.0, durationMs > 0 else {
            return "0.0 км/ч"
        }
        let kmh = (distanceMeters / (Double(durationMs) / 1_000.0)) * 3.6
        guard kmh.isFinite else { return "0.0 км/ч" }
        return String(format: "%.1f км/ч", kmh)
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
        case .fileImportFit: return "ИМПОРТ · FIT"
        case .fileImportGpx: return "ИМПОРТ · GPX"
        case .fileImportTcx: return "ИМПОРТ · TCX"
        case .appleHealthKit: return "APPLE HEALTH"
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

    public static func formatHiddenPrivacyZonesRu(_ count: Int) -> String {
        let absCount = max(0, count)
        let mod100 = absCount % 100
        let mod10 = absCount % 10
        if (11...14).contains(mod100) {
            return "скрыто \(absCount) зон приватности"
        }
        if mod10 == 1 {
            return "скрыта \(absCount) зона приватности"
        }
        if (2...4).contains(mod10) {
            return "скрыты \(absCount) зоны приватности"
        }
        return "скрыто \(absCount) зон приватности"
    }
}

// MARK: - Ride History Ledger Section (Embedded inside Data Tab)

public struct RideHistoryLedgerSection: View {
    private static let initialVisibleLimit = 25

    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    @State private var visibleLimit: Int = RideHistoryLedgerSection.initialVisibleLimit

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let metricShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let history = store.rideHistory
        let visibleRides = Array(history.filteredSummaries.prefix(visibleLimit))
        let remainingCount = max(0, history.filteredSummaries.count - visibleRides.count)

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            TvInverseHeaderPill(
                title: "ИСТОРИЯ ЗАЕЗДОВ · SQLITE",
                value: "\(TraVerseUiStore.formatGroupedInt(history.totalRidesCount)) RIDE"
            )

            // Source filter chips: Все / GPS / Импорт / Apple Health
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: theme.metrics.spacingSm) {
                    ForEach(RideHistorySourceFilter.allCases) { filter in
                        rideHistoryFilterChip(
                            label: filter.titleRu,
                            selected: history.sourceFilter == filter,
                            sizing: sizing
                        ) {
                            visibleLimit = Self.initialVisibleLimit
                            store.setRideHistorySourceFilter(filter)
                        }
                    }
                }
            }

            // Bike filter chips: Все байки / specific bike
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: theme.metrics.spacingSm) {
                    rideHistoryFilterChip(
                        label: "Все байки",
                        selected: history.bikeFilterId == nil,
                        sizing: sizing
                    ) {
                        visibleLimit = Self.initialVisibleLimit
                        store.setRideHistoryBikeFilter(nil)
                    }
                    ForEach(store.bikeGarage.bikes) { item in
                        rideHistoryFilterChip(
                            label: item.bike.name,
                            selected: history.bikeFilterId == item.id,
                            sizing: sizing
                        ) {
                            visibleLimit = Self.initialVisibleLimit
                            store.setRideHistoryBikeFilter(item.id)
                        }
                    }
                }
            }

            // Aggregated filtered totals
            VStack(spacing: theme.metrics.spacingSm) {
                HStack(spacing: theme.metrics.spacingSm) {
                    rideTotalMetricCell(
                        label: "ЗАЕЗДОВ",
                        value: TraVerseUiStore.formatGroupedInt(history.totalRidesCount),
                        valueColor: theme.colors.inkPrimary
                    )
                    rideTotalMetricCell(
                        label: "ДИСТАНЦИЯ",
                        value: String(format: "%.1f км", history.totalDistanceKm),
                        valueColor: theme.colors.inkPrimary
                    )
                }
                HStack(spacing: theme.metrics.spacingSm) {
                    rideTotalMetricCell(
                        label: "ВРЕМЯ",
                        value: RideHistoryUiFormatter.formatDurationHuman(history.totalDurationMs),
                        valueColor: theme.colors.inkSecondary
                    )
                    rideTotalMetricCell(
                        label: "ГЕКСОВ",
                        value: "+\(TraVerseUiStore.formatGroupedInt(history.totalUnlockedHexes))",
                        valueColor: theme.colors.accentAmber
                    )
                }
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceAtlasCard, in: metricShape)
            .overlay(metricShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

            if let errorMessage = history.errorMessage {
                TvToast(message: errorMessage, tone: .error)
            }

            if history.isLoading && history.allSummaries.isEmpty {
                Text("Загрузка истории заездов…")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .padding(.vertical, theme.metrics.spacingSm)
            } else if history.allSummaries.isEmpty {
                emptyStateCard(
                    title: "История заездов пока пуста",
                    subtitle: "Запишите первый заезд на вкладке «Атлас» или импортируйте .fit / .gpx / .tcx / .zip треки ниже.",
                    actionTitle: nil,
                    shape: metricShape,
                    sizing: sizing,
                    onAction: nil
                )
            } else if history.filteredSummaries.isEmpty {
                emptyStateCard(
                    title: "Нет заездов по выбранному фильтру",
                    subtitle: "Попробуйте выбрать другой источник или сбросить фильтр по велосипеду.",
                    actionTitle: "СБРОСИТЬ ФИЛЬТРЫ",
                    shape: metricShape,
                    sizing: sizing
                ) {
                    visibleLimit = Self.initialVisibleLimit
                    store.resetRideHistoryFilters()
                }
            } else {
                LazyVStack(spacing: theme.metrics.spacingSm) {
                    ForEach(visibleRides) { summary in
                        RideHistorySummaryCardView(
                            summary: summary,
                            bikes: store.bikeGarage.bikes
                        ) {
                            store.openRideDetail(rideId: summary.id)
                        }
                    }
                    if remainingCount > 0 {
                        TvSecondaryButton(title: "ПОКАЗАТЬ ЕЩЁ (\(remainingCount))") {
                            visibleLimit += Self.initialVisibleLimit
                        }
                    }
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func rideHistoryFilterChip(
        label: String,
        selected: Bool,
        sizing: TraVerseUiLayoutMetrics,
        action: @escaping () -> Void
    ) -> some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        return Button(action: action) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(selected ? theme.colors.inkInverse : theme.colors.inkPrimary)
                .lineLimit(1)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(selected ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasCard, in: shape)
                .overlay(
                    shape.strokeBorder(
                        selected ? theme.colors.surfaceInversePill : theme.colors.borderAtlasSubtle,
                        lineWidth: sizing.hairline
                    )
                )
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }

    private func rideTotalMetricCell(
        label: String,
        value: String,
        valueColor: Color
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)
                .lineLimit(1)
            Text(value)
                .tvTextStyle(theme.typography.monoMetricMd)
                .fontWeight(.bold)
                .foregroundStyle(valueColor)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func emptyStateCard(
        title: String,
        subtitle: String,
        actionTitle: String?,
        shape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics,
        onAction: (() -> Void)?
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text(title)
                .tvTextStyle(theme.typography.headingH2)
                .foregroundStyle(theme.colors.inkPrimary)
            Text(subtitle)
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle, let onAction {
                TvSecondaryButton(title: actionTitle, action: onAction)
            }
        }
        .padding(theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasCard, in: shape)
        .overlay(shape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }
}

private struct RideHistorySummaryCardView: View {
    @Environment(\.tvTheme) private var theme

    let summary: PersistedRideSummary
    let bikes: [PersistedBikeWithMileage]
    let onTap: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let chipShape = RoundedRectangle(cornerRadius: theme.metrics.radiusSm, style: .continuous)

        let titleText = RideHistoryUiFormatter.formatRideTitle(
            title: summary.title,
            startedAtMs: summary.startedAtMs
        )
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: summary.startedAtMs)
        let distanceText = RideHistoryUiFormatter.formatDistanceKm(summary.distanceMeters)
        let durationText = RideHistoryUiFormatter.formatDurationHuman(summary.durationMs)
        let sourceLabel = RideHistoryUiFormatter.sourceBadgeLabel(summary.provenance.sourceProvider)
        let bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(
            rideBikeId: summary.bikeId,
            availableBikes: bikes
        )
        let isHealthKit = summary.provenance.sourceProvider.isHealthKit

        Button(action: onTap) {
            VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    Text(titleText)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .truncationMode(.tail)
                    Spacer(minLength: theme.metrics.spacingXs)
                    Text("+\(TraVerseUiStore.formatGroupedInt(summary.unlockedHexCount)) гексов")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .fontWeight(.bold)
                        .foregroundStyle(theme.colors.accentAmber)
                        .lineLimit(1)
                }

                Text("\(dateText) · \(distanceText) · \(durationText)")
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .lineLimit(1)
                    .truncationMode(.tail)

                HStack(spacing: theme.metrics.spacingXs) {
                    Text(sourceLabel)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(isHealthKit ? theme.colors.accentAmber : theme.colors.accentCorridor)
                        .padding(.horizontal, theme.metrics.spacingSm)
                        .padding(.vertical, theme.metrics.spacingXs)
                        .background(
                            isHealthKit ? theme.colors.accentAmberTint : theme.colors.accentCobaltTint,
                            in: chipShape
                        )
                        .overlay(
                            chipShape.strokeBorder(
                                isHealthKit ? theme.colors.accentAmberBorder : theme.colors.accentCorridor,
                                lineWidth: sizing.hairline
                            )
                        )

                    Text(bikeLabel)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .lineLimit(1)
                        .padding(.horizontal, theme.metrics.spacingSm)
                        .padding(.vertical, theme.metrics.spacingXs)
                        .background(theme.colors.surfaceBase, in: chipShape)
                        .overlay(chipShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

                    Spacer(minLength: 0)

                    Text("›")
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.inkMuted)
                }
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin, alignment: .leading)
            .background(theme.colors.surfaceAtlasCard, in: cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(titleText), \(distanceText), +\(summary.unlockedHexCount) гексов")
    }
}

// MARK: - Full-Screen Ride Detail View (Auto-Hides Bottom Tab Bar, Top Bar ← Данные)

private struct RideDetailShareSheetItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct RideDetailActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#endif

public struct RideDetailView: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject private var store: TraVerseUiStore
    public let rideId: String

    @State private var isEditingMetadata = false
    @State private var draftTitle = ""
    @State private var draftBikeId: String? = nil
    @State private var isDeleteAlertPresented = false
    @State private var shareSheetItem: RideDetailShareSheetItem?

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
            return "Детали заезда"
        }()

        ScrollViewReader { scrollProxy in
            TraVerseScrollableColumn {
                TraVerseNavigationBackBar(
                    parentLabel: store.backParentTitle,
                    title: displayTitle,
                    trailingBadge: ride?.provenance.sourceProvider.isHealthKit == true ? "HEALTH" : nil,
                    onBack: { store.navigateBack() }
                )

                if detail.isLoading && ride == nil {
                    Text("Загрузка трека и профиля высот…")
                        .tvTextStyle(theme.typography.bodyRegular)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .padding(theme.metrics.spacingLg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(theme.colors.surfaceAtlasDock, in: cardShape)
                        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
                } else if let ride {
                    // 1. Live MapLibre Track Preview (independent MLNPolylineFeature per segment, 0 cross-zone chords)
                    RideDetailTrackMapCard(
                        provider: store.mapViewportProvider as? LiveMapLibreViewportProvider,
                        displaySegments: detail.displaySegments,
                        isMaskPrivacyZonesOnPreview: detail.isMaskPrivacyZonesOnPreview,
                        activePrivacyZoneCount: detail.activePrivacyZoneCount,
                        onTogglePrivacyPreview: { store.toggleRideDetailPrivacyPreview() }
                    )

                    // 2. Key Metrics + Bike / Source badges
                    rideMetricsCard(
                        ride: ride,
                        displayTitle: displayTitle,
                        segmentCount: detail.displaySegments.count,
                        cardShape: cardShape,
                        sizing: sizing
                    )

                    // 3. 48-Point DEM / GPS Elevation Profile Chart (SwiftUI Canvas, 0 hardcoded colors)
                    RideDetailElevationProfileCard(profile: detail.elevationProfile)

                    // 4. Inline Metadata Edit Card (Rename Title + Reassign Bike, deleted-bike safe)
                    metadataEditCard(
                        ride: ride,
                        isSaving: detail.isSavingMetadata,
                        cardShape: cardShape,
                        sizing: sizing
                    )

                    // 5. Re-Export Card (9:16 Postcard PNG & GPX 1.1 — Strict Apple 5.1.3(i) Lock)
                    reExportCard(
                        ride: ride,
                        detail: detail,
                        displayTitle: displayTitle,
                        cardShape: cardShape,
                        sizing: sizing
                    )
                    .id("ride-detail-export-section")

                    // 6. Delete Ride Action with Confirmation Alert
                    deleteRideCard(
                        ride: ride,
                        isDeleting: detail.isDeleting,
                        cardShape: cardShape,
                        sizing: sizing
                    )
                    .id("ride-detail-delete-section")
                } else {
                    TvToast(
                        message: detail.errorMessage ?? "Заезд не найден",
                        tone: .error
                    )
                    TvSecondaryButton(title: "ВЕРНУТЬСЯ К ДАННЫМ") {
                        store.navigateBack()
                    }
                }
            }
            #if DEBUG
            .onAppear {
                guard detail.ride != nil,
                      ProcessInfo.processInfo.arguments.contains("--qa-scroll-export") else { return }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                    scrollProxy.scrollTo("ride-detail-delete-section", anchor: .bottom)
                }
            }
            .onChange(of: detail.ride?.id) { loadedId in
                guard loadedId != nil,
                      ProcessInfo.processInfo.arguments.contains("--qa-scroll-export") else { return }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
                    scrollProxy.scrollTo("ride-detail-delete-section", anchor: .bottom)
                }
            }
            #endif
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
                    ? "Заезд Apple Health будет удалён из локальной базы hk.sqlite, а уникальные для него гексы H3 вернутся в туман."
                    : "Заезд будет удалён из истории, пробег привязанного велосипеда пересчитается, а уникальные для этого трека гексы H3 вернутся в туман."
            )
        }
        #if canImport(UIKit)
        .sheet(item: $shareSheetItem) { item in
            RideDetailActivityShareSheet(items: [item.fileURL])
        }
        #endif
    }

    private func rideMetricsCard(
        ride: PersistedRideDetail,
        displayTitle: String,
        segmentCount: Int,
        cardShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let kmText = RideHistoryUiFormatter.formatDistanceKm(ride.distanceMeters)
        let durationText = RideHistoryUiFormatter.formatDurationHuman(ride.durationMs)
        let speedText = RideHistoryUiFormatter.formatAvgSpeedKmh(
            distanceMeters: ride.distanceMeters,
            durationMs: ride.durationMs
        )
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: ride.startedAtMs)
        let sourceTag = RideHistoryUiFormatter.sourceDetailTag(ride.provenance.sourceProvider)
        let bikeLabel = RideHistoryUiFormatter.resolveRideBikeDisplayLabel(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )
        let isDeletedBike = RideHistoryUiFormatter.isRideBikeDeleted(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )

        return VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvInverseHeaderPill(
                title: "\(sourceTag) · \(dateText)".uppercased(),
                value: "+\(TraVerseUiStore.formatGroupedInt(ride.unlockedHexIds.count)) H3"
            )

            Text(displayTitle)
                .tvTextStyle(theme.typography.headingH1)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            HStack(spacing: theme.metrics.spacingSm) {
                detailMetricCell(label: "ДИСТАНЦИЯ", value: kmText, valueColor: theme.colors.inkPrimary)
                detailMetricCell(label: "ВРЕМЯ", value: durationText, valueColor: theme.colors.inkPrimary)
                detailMetricCell(label: "СР. СКОРОСТЬ", value: speedText, valueColor: theme.colors.accentCorridor)
            }

            TvLeaderRow(
                label: "ВЕЛОСИПЕД",
                value: bikeLabel,
                accent: isDeletedBike ? .amber : .default
            )
            TvLeaderRow(
                label: "СЕГМЕНТОВ НА КАРТЕ",
                value: "\(segmentCount)",
                accent: .cobalt
            )
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func detailMetricCell(label: String, value: String, valueColor: Color) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)
                .lineLimit(1)
            Text(value)
                .tvTextStyle(theme.typography.monoMetricMd)
                .fontWeight(.bold)
                .foregroundStyle(valueColor)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func metadataEditCard(
        ride: PersistedRideDetail,
        isSaving: Bool,
        cardShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let fieldShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let isDeletedBike = RideHistoryUiFormatter.isRideBikeDeleted(
            rideBikeId: ride.bikeId,
            availableBikes: store.bikeGarage.bikes
        )
        let unassignedChipLabel = isDeletedBike
            ? RideHistoryUiFormatter.deletedBikeLabelRu
            : RideHistoryUiFormatter.noBikeLabelRu

        return VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvInverseHeaderPill(
                title: "РЕДАКТИРОВАНИЕ ЗАЕЗДА",
                value: isEditingMetadata ? "РЕДАКТОР" : "НАЗВАНИЕ И БАЙК"
            )

            if !isEditingMetadata {
                TvSecondaryButton(title: "ИЗМЕНИТЬ НАЗВАНИЕ И БАЙК") {
                    draftTitle = ride.title ?? ""
                    draftBikeId = RideHistoryUiFormatter.resolveEditableBikeId(
                        rideBikeId: ride.bikeId,
                        availableBikes: store.bikeGarage.bikes
                    )
                    isEditingMetadata = true
                }
            } else {
                Text("НАЗВАНИЕ ЗАЕЗДА")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)

                TextField("Например: Утренний гревел вдоль реки", text: $draftTitle)
                    .tvTextStyle(theme.typography.bodyMedium)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .padding(theme.metrics.spacingMd)
                    .background(theme.colors.surfaceAtlasCard, in: fieldShape)
                    .overlay(fieldShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))

                Text("ПРИВЯЗАННЫЙ ВЕЛОСИПЕД")
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: theme.metrics.spacingSm) {
                        metadataBikeChip(
                            label: unassignedChipLabel,
                            selected: draftBikeId == nil,
                            sizing: sizing
                        ) {
                            draftBikeId = nil
                        }
                        ForEach(store.bikeGarage.bikes) { item in
                            metadataBikeChip(
                                label: item.bike.name,
                                selected: draftBikeId == item.id,
                                sizing: sizing
                            ) {
                                draftBikeId = item.id
                            }
                        }
                    }
                }

                if isDeletedBike {
                    Text("Предыдущий байк удалён из Гаража — при сохранении привязка безопасно очистится (или выберите новый байк).")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }

                TvPrimaryButton(
                    title: "СОХРАНИТЬ ИЗМЕНЕНИЯ",
                    state: isSaving ? .loading : .default
                ) {
                    Task {
                        let saved = await store.saveRideDetailMetadata(
                            title: draftTitle,
                            bikeId: draftBikeId
                        )
                        if saved {
                            isEditingMetadata = false
                        }
                    }
                }

                TvSecondaryButton(
                    title: "ОТМЕНА",
                    state: isSaving ? .disabled : .default
                ) {
                    isEditingMetadata = false
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func metadataBikeChip(
        label: String,
        selected: Bool,
        sizing: TraVerseUiLayoutMetrics,
        action: @escaping () -> Void
    ) -> some View {
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        return Button(action: action) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(selected ? theme.colors.inkInverse : theme.colors.inkPrimary)
                .lineLimit(1)
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minHeight: theme.metrics.touchMin)
                .background(selected ? theme.colors.surfaceInversePill : theme.colors.surfaceAtlasCard, in: shape)
                .overlay(
                    shape.strokeBorder(
                        selected ? theme.colors.surfaceInversePill : theme.colors.borderAtlasSubtle,
                        lineWidth: sizing.hairline
                    )
                )
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }

    private func reExportCard(
        ride: PersistedRideDetail,
        detail: RideDetailUiSnapshot,
        displayTitle: String,
        cardShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        let canShare = detail.isExternalShareAllowed && !ride.provenance.sourceProvider.isHealthKit
        return VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvInverseHeaderPill(
                title: "ЭКСПОРТ · PRIVACY-SAFE",
                value: canShare ? "9:16 + GPX" : "ЛОКАЛЬНО"
            )

            // INVARIANT: Apple 5.1.3(i) — APPLE_HEALTHKIT rides hard-disable external 9:16 PNG and .gpx export.
            if !canShare {
                TvStatusBanner(
                    title: "APPLE 5.1.3 · HEALTHKIT ОГРАНИЧЕНИЕ",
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

            TvPrimaryButton(
                title: "ПОДЕЛИТЬСЯ ОТКРЫТКОЙ 9:16",
                state: {
                    if detail.isPreparingExport { return .loading }
                    if !canShare { return .disabled }
                    return .default
                }()
            ) {
                guard let maskedSegments = store.prepareMaskedSegmentsForExternalRideExport() else {
                    return
                }
                if let pngURL = Self.renderRideDetailPostcardPng(
                    ride: ride,
                    displayTitle: displayTitle,
                    maskedSegments: maskedSegments,
                    elevationProfile: detail.elevationProfile,
                    activePrivacyZoneCount: detail.activePrivacyZoneCount,
                    theme: theme
                ) {
                    store.rideDetail.errorMessage = nil
                    store.rideDetail.statusMessage = "Открытка 9:16 (1080×1920 PNG) готова к отправке"
                    shareSheetItem = RideDetailShareSheetItem(fileURL: pngURL)
                } else {
                    store.rideDetail.errorMessage = "Не удалось сформировать PNG-открытку 9:16."
                }
            }

            TvSecondaryButton(
                title: "ЭКСПОРТ .GPX 1.1 (PRIVACY-SAFE)",
                state: (canShare && !detail.isPreparingExport) ? .default : .disabled
            ) {
                Task {
                    if let gpxURL = await store.exportRideDetailGpx() {
                        shareSheetItem = RideDetailShareSheetItem(fileURL: gpxURL)
                    }
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func deleteRideCard(
        ride: PersistedRideDetail,
        isDeleting: Bool,
        cardShape: RoundedRectangle,
        sizing: TraVerseUiLayoutMetrics
    ) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            Text("УДАЛЕНИЕ ЗАЕЗДА")
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.accentTimerRed)

            Text(
                ride.provenance.sourceProvider.isHealthKit
                    ? "Удалит запись из локальной базы Apple Health (hk.sqlite) и пересоберёт открытые гексы Атласа."
                    : "Удалит запись из main.sqlite, скорректирует пробег велосипеда и пересоберёт открытые гексы Атласа."
            )
            .tvTextStyle(theme.typography.bodyCaption)
            .foregroundStyle(theme.colors.inkSecondary)
            .fixedSize(horizontal: false, vertical: true)

            TvSecondaryButton(
                title: isDeleting ? "УДАЛЕНИЕ…" : "УДАЛИТЬ ЗАЕЗД",
                state: isDeleting ? .disabled : .default
            ) {
                isDeleteAlertPresented = true
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasCard, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    @MainActor
    public static func renderRideDetailPostcardPng(
        ride: PersistedRideDetail,
        displayTitle: String,
        maskedSegments: [PersistedTrackSegment],
        elevationProfile: RideElevationProfileSnapshot,
        activePrivacyZoneCount: Int,
        theme: TvTheme
    ) -> URL? {
        // INVARIANT: Apple 5.1.3(i) defense-in-depth — never render an external PNG for APPLE_HEALTHKIT rides.
        guard !ride.provenance.sourceProvider.isHealthKit && ride.isExternalShareAllowed else {
            return nil
        }

        let content = RideDetailPostcardExportCanvasView(
            theme: theme,
            displayTitle: displayTitle,
            ride: ride,
            maskedSegments: maskedSegments,
            elevationProfile: elevationProfile,
            activePrivacyZoneCount: activePrivacyZoneCount
        )
        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(width: 540, height: 960)
        renderer.scale = 2.0

        // Fixed atomic temp path so repeated exports overwrite cleanly without leaking temp files.
        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("traverse-ride-detail-9x16.png")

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

// MARK: - Ride Detail Map Card (MapLibre Native + Multi-Segment MLNPolylineFeature)

private struct RideDetailTrackMapCard: View {
    @Environment(\.tvTheme) private var theme

    let provider: LiveMapLibreViewportProvider?
    let displaySegments: [PersistedTrackSegment]
    let isMaskPrivacyZonesOnPreview: Bool
    let activePrivacyZoneCount: Int
    let onTogglePrivacyPreview: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let mapHeight = theme.metrics.touchHudPrimary * 4

        let caption: String = {
            if activePrivacyZoneCount == 0 {
                return "Зоны приватности не заданы · на карте показан полный трек"
            }
            if isMaskPrivacyZonesOnPreview {
                return "Скрыть дом: ВКЛ · \(RideHistoryUiFormatter.formatHiddenPrivacyZonesRu(activePrivacyZoneCount)) (превью)"
            }
            return "Показать полный трек (только на экране) · Экспорт 9:16 и .gpx всегда маскирует Privacy Zone"
        }()

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            ZStack(alignment: .topTrailing) {
                #if canImport(MapLibre) && canImport(UIKit)
                if let provider {
                    RideDetailLiveMapLibreView(
                        basemap: provider.basemap,
                        packBBox: provider.packBBox,
                        overviewBasemap: provider.overviewBasemap,
                        displaySegments: displaySegments
                    )
                } else {
                    RideDetailFallbackTrackCanvas(displaySegments: displaySegments)
                }
                #else
                RideDetailFallbackTrackCanvas(displaySegments: displaySegments)
                #endif

                Button(action: onTogglePrivacyPreview) {
                    Text(isMaskPrivacyZonesOnPreview ? "Показать полный трек" : "Скрыть дом")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(isMaskPrivacyZonesOnPreview ? theme.colors.inkInverse : theme.colors.inkPrimary)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minHeight: theme.metrics.touchMin)
                        .background(
                            isMaskPrivacyZonesOnPreview ? theme.colors.surfaceInversePill : theme.colors.surfaceDock,
                            in: pillShape
                        )
                        .overlay(
                            pillShape.strokeBorder(
                                isMaskPrivacyZonesOnPreview ? theme.colors.surfaceInversePill : theme.colors.borderSubtle,
                                lineWidth: sizing.hairline
                            )
                        )
                }
                .buttonStyle(.plain)
                .padding(theme.metrics.spacingSm)
            }
            .frame(maxWidth: .infinity, minHeight: mapHeight, maxHeight: mapHeight)
            .clipShape(cardShape)

            Text(caption)
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, theme.metrics.spacingMd)
                .padding(.bottom, theme.metrics.spacingMd)
        }
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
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
    let packBBox: RegionPackCatalogBBox?
    let overviewBasemap: URL?
    let displaySegments: [PersistedTrackSegment]

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> RideDetailLayoutAwareMapView {
        let styleJson = (try? OfflineAtlasStyle.json(
            basemap: basemap,
            packBBox: packBBox,
            overviewBasemap: overviewBasemap,
            theme: theme,
            relief: false
        )) ?? "{}"
        let map = RideDetailLayoutAwareMapView(frame: .zero, styleJSON: styleJson)
        map.delegate = context.coordinator
        map.logoView.isHidden = true
        map.attributionButton.isHidden = false
        map.showsUserLocation = false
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
            || previous.basemap != basemap
            || previous.packBBox != packBBox
            || previous.overviewBasemap != overviewBasemap
        let segmentsChanged = previous.displaySegments != displaySegments
        context.coordinator.parent = self

        if styleChanged {
            context.coordinator.needsCameraFit = true
            let styleJson = (try? OfflineAtlasStyle.json(
                basemap: basemap,
                packBBox: packBBox,
                overviewBasemap: overviewBasemap,
                theme: theme,
                relief: false
            )) ?? "{}"
            map.styleJSON = styleJson
        } else if segmentsChanged {
            context.coordinator.needsCameraFit = true
            if let style = map.style {
                context.coordinator.syncTrackOverlay(on: map, style: style)
            }
            context.coordinator.fitCameraIfPossible(on: map)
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
            syncTrackOverlay(on: mapView, style: style)
            needsCameraFit = true
            fitCameraIfPossible(on: mapView)
        }

        func syncTrackOverlay(on mapView: MLNMapView, style: MLNStyle) {
            // INVARIANT: Each surviving segment becomes an independent MLNPolylineFeature — NEVER connect across Privacy Zones or pauses.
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

            let casingColor: UIColor = .init(parent.theme.mapFog.roadFill.color)
            let cleanTrackColor: UIColor = .init(parent.theme.mapFog.track.color)
            let motorizedColor: UIColor = .init(parent.theme.colors.accentTimerRed)

            let casingLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.casingLayerIdentifier,
                source: source
            )
            casingLayer.lineColor = NSExpression(forConstantValue: casingColor)
            casingLayer.lineWidth = NSExpression(forConstantValue: 7.0)
            casingLayer.lineCap = NSExpression(forConstantValue: "round")
            casingLayer.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(casingLayer)

            let cleanLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.cleanLineLayerIdentifier,
                source: source
            )
            cleanLayer.predicate = NSPredicate(format: "motorized != YES")
            cleanLayer.lineColor = NSExpression(forConstantValue: cleanTrackColor)
            cleanLayer.lineWidth = NSExpression(forConstantValue: 4.2)
            cleanLayer.lineCap = NSExpression(forConstantValue: "round")
            cleanLayer.lineJoin = NSExpression(forConstantValue: "round")
            style.addLayer(cleanLayer)

            let motorizedLayer = MLNLineStyleLayer(
                identifier: RideDetailTrackGeometry.motorizedLineLayerIdentifier,
                source: source
            )
            motorizedLayer.predicate = NSPredicate(format: "motorized == YES")
            motorizedLayer.lineColor = NSExpression(forConstantValue: motorizedColor)
            motorizedLayer.lineWidth = NSExpression(forConstantValue: 4.2)
            motorizedLayer.lineCap = NSExpression(forConstantValue: "round")
            motorizedLayer.lineJoin = NSExpression(forConstantValue: "round")
            motorizedLayer.lineDashPattern = NSExpression(forConstantValue: [2.0, 1.5])
            style.addLayer(motorizedLayer)
        }

        func fitCameraIfPossible(on mapView: MLNMapView) {
            // INVARIANT: Wait until SwiftUI lays out non-zero bounds so setVisibleCoordinateBounds never computes z0 on a 0×0 map frame.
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
                let bottomPad = min(CGFloat(parent.theme.metrics.spacing2xl), mapView.bounds.height * 0.16)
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
            let casingWidth = sizing.borderStrong * 3.2
            let trackWidth = sizing.borderStrong * 2.0

            // INVARIANT: Each segment builds its own Path so cut Privacy Zones or pauses never draw connecting chords.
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
                    with: .color(theme.mapFog.roadFill.color),
                    style: StrokeStyle(lineWidth: casingWidth, lineCap: .round, lineJoin: .round)
                )
                context.stroke(
                    path,
                    with: .color(segment.suspectedMotorized ? theme.colors.accentTimerRed : theme.mapFog.track.color),
                    style: StrokeStyle(lineWidth: trackWidth, lineCap: .round, lineJoin: .round)
                )
            }
        }
    }
}

// MARK: - 48-Point DEM Elevation Profile Chart (SwiftUI Canvas, 0 Hardcoded Colors)

public struct RideDetailElevationProfileCard: View {
    @Environment(\.tvTheme) private var theme
    public let profile: RideElevationProfileSnapshot

    public init(profile: RideElevationProfileSnapshot) {
        self.profile = profile
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let chartShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let safeSamples = profile.elevationProfileMeters.filter(\.isFinite)
        let gainInt = max(0, Int(profile.elevationGainMeters.rounded()))
        let gainText = profile.hasElevationData ? "+\(TraVerseUiStore.formatGroupedInt(gainInt)) м" : "—"
        let peakText = profile.peakElevationMeters.map { "\(Int($0.rounded())) м" } ?? "—"
        let gradeText = profile.hasElevationData ? String(format: "%.1f%%", profile.maxGradePercent) : "—"
        let chartHeight = theme.metrics.touchHudPrimary + theme.metrics.touchMin

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvInverseHeaderPill(
                title: "ПРОФИЛЬ ВЫСОТ · 48 ТОЧЕК DEM",
                value: profile.hasElevationData ? "+\(gainInt) М" : "НЕТ ДАННЫХ"
            )

            HStack(spacing: theme.metrics.spacingSm) {
                elevationStatCell(label: "НАБОР", value: gainText, color: theme.colors.inkPrimary)
                elevationStatCell(label: "ПИК", value: peakText, color: theme.colors.accentAmber)
                elevationStatCell(label: "МАКС. УКЛОН", value: gradeText, color: theme.colors.accentCorridor)
            }

            ZStack {
                Canvas { context, size in
                    let w = size.width
                    let h = size.height
                    guard w > 0, h > 0 else { return }

                    let gridColor = theme.colors.borderSubtle
                    let lineColor = theme.colors.accentCorridor
                    let peakHaloColor = theme.colors.surfaceDock
                    let peakDotColor = theme.colors.accentAmber
                    let hairlinePx = sizing.hairline
                    let strokePx = sizing.borderStrong
                    let dotRadius = theme.metrics.spacingSm * 0.7

                    for frac in [CGFloat(0.25), CGFloat(0.55), CGFloat(0.85)] {
                        var gridLine = Path()
                        gridLine.move(to: CGPoint(x: 0, y: h * frac))
                        gridLine.addLine(to: CGPoint(x: w, y: h * frac))
                        context.stroke(gridLine, with: .color(gridColor), lineWidth: hairlinePx)
                    }

                    guard profile.hasElevationData, safeSamples.count >= 2,
                          let minElev = safeSamples.min(),
                          let maxElev = safeSamples.max() else {
                        var dashed = Path()
                        dashed.move(to: CGPoint(x: 0, y: h * 0.68))
                        dashed.addLine(to: CGPoint(x: w, y: h * 0.68))
                        context.stroke(
                            dashed,
                            with: .color(gridColor),
                            style: StrokeStyle(lineWidth: strokePx, dash: [12, 8])
                        )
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
                        let x = w * CGFloat(idx) / CGFloat(lastIdx)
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
                    areaPath.addLine(to: CGPoint(x: w, y: h))
                    areaPath.addLine(to: CGPoint(x: 0, y: h))
                    areaPath.closeSubpath()

                    context.fill(
                        areaPath,
                        with: .linearGradient(
                            Gradient(colors: [lineColor.opacity(0.28), lineColor.opacity(0.03)]),
                            startPoint: CGPoint(x: 0, y: 0),
                            endPoint: CGPoint(x: 0, y: h)
                        )
                    )
                    context.stroke(
                        linePath,
                        with: .color(lineColor),
                        style: StrokeStyle(lineWidth: strokePx, lineCap: .round, lineJoin: .round)
                    )

                    let peakPt = pts[peakIdx]
                    let haloR = dotRadius * 1.35
                    let haloRect = CGRect(x: peakPt.x - haloR, y: peakPt.y - haloR, width: haloR * 2, height: haloR * 2)
                    let dotRect = CGRect(x: peakPt.x - dotRadius, y: peakPt.y - dotRadius, width: dotRadius * 2, height: dotRadius * 2)
                    context.fill(Path(ellipseIn: haloRect), with: .color(peakHaloColor))
                    context.fill(Path(ellipseIn: dotRect), with: .color(peakDotColor))
                }

                if !profile.hasElevationData || safeSamples.count < 2 {
                    Text("Нет данных рельефа (GPS / DEM)")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkMuted)
                }
            }
            .frame(maxWidth: .infinity, minHeight: chartHeight, maxHeight: chartHeight)
            .background(theme.colors.surfaceAtlasCard, in: chartShape)
            .clipShape(chartShape)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceAtlasDock, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
    }

    private func elevationStatCell(label: String, value: String, color: Color) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)
                .lineLimit(1)
            Text(value)
                .tvTextStyle(theme.typography.monoMetricMd)
                .fontWeight(.bold)
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - 9:16 Masked Postcard Export Canvas View (1080×1920 @ 2x)

private struct RideDetailPostcardExportCanvasView: View {
    let theme: TvTheme
    let displayTitle: String
    let ride: PersistedRideDetail
    let maskedSegments: [PersistedTrackSegment]
    let elevationProfile: RideElevationProfileSnapshot
    let activePrivacyZoneCount: Int

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let kmText = RideHistoryUiFormatter.formatDistanceKm(ride.distanceMeters)
        let durationText = RideHistoryUiFormatter.formatDurationHuman(ride.durationMs)
        let dateText = RideHistoryUiFormatter.formatRideDateTime(startedAtMs: ride.startedAtMs)
        let gainInt = max(0, Int(elevationProfile.elevationGainMeters.rounded()))

        VStack(spacing: theme.metrics.spacingMd) {
            TvInverseHeaderPill(
                title: "TRAVERSE · ИСТОРИЯ ЗАЕЗДА",
                value: "+\(TraVerseUiStore.formatGroupedInt(ride.unlockedHexIds.count)) H3"
            )

            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    RideDetailFallbackTrackCanvas(displaySegments: maskedSegments)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .overlay(alignment: .topLeading) {
                            if activePrivacyZoneCount > 0 {
                                Text("PRIVACY ZONE MASKED")
                                    .tvTextStyle(theme.typography.monoCapsule)
                                    .foregroundStyle(theme.colors.inkInverse)
                                    .padding(.horizontal, theme.metrics.spacingMd)
                                    .padding(.vertical, theme.metrics.spacingXs)
                                    .background(theme.colors.surfaceInversePill, in: pillShape)
                                    .padding(theme.metrics.spacingMd)
                            }
                        }

                    TvOverlayBadge(
                        leadingText: activePrivacyZoneCount > 0
                            ? "Privacy Zone скрыта"
                            : "Локальный GPS-трек",
                        trailingText: "© OpenStreetMap contributors",
                        icon: .shield,
                        surfacePreference: .opaqueFallback,
                        overrideReduceTransparency: true
                    )
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.bottom, theme.metrics.spacingMd)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                    Text("+\(TraVerseUiStore.formatGroupedInt(ride.unlockedHexIds.count)) H3 · \(kmText)")
                        .tvTextStyle(theme.typography.displayHero)
                        .foregroundStyle(theme.colors.accentAmber)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)

                    Text(displayTitle)
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(2)

                    HStack(spacing: theme.metrics.spacingSm) {
                        Text("\(dateText) · \(durationText)")
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.inkSecondary)
                        Spacer(minLength: theme.metrics.spacingSm)
                        if elevationProfile.hasElevationData {
                            Text("+\(gainInt) М НАБОР")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.accentCorridor)
                        }
                    }

                    Text("TRAVERSE · TRAVERSE-BIKE.PAGES.DEV")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkMuted)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceDock)
            }
            .clipShape(cardShape)
            .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
    }
}
