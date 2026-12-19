import Foundation
import TraVerseAppCore

public struct QuestRouteMetrics: Equatable, Sendable {
    public let distanceMeters: Double
    public let distanceKm: Double
    public let estimatedMinutes: Int
    public let newHexCount: Int
    public let totalRouteHexCount: Int
    public let elevationGainMeters: Double
    public let maxGradePercent: Double
    public let peakElevationMeters: Double?
    public let elevationProfileMeters: [Double]
    public let hasDemData: Bool
    public let profile: BikeValhallaProfile
    public let questTitle: String
    public let questSubtitle: String

    public init(
        distanceMeters: Double,
        estimatedMinutes: Int,
        newHexCount: Int,
        totalRouteHexCount: Int,
        elevationGainMeters: Double,
        maxGradePercent: Double,
        peakElevationMeters: Double?,
        elevationProfileMeters: [Double],
        hasDemData: Bool,
        profile: BikeValhallaProfile,
        questTitle: String,
        questSubtitle: String
    ) {
        let safeDistance = distanceMeters.isFinite ? max(0.0, distanceMeters) : 0.0
        self.distanceMeters = safeDistance
        self.distanceKm = safeDistance / 1000.0
        self.estimatedMinutes = max(0, estimatedMinutes)
        self.newHexCount = max(0, newHexCount)
        self.totalRouteHexCount = max(0, totalRouteHexCount)
        self.elevationGainMeters = elevationGainMeters.isFinite ? max(0.0, elevationGainMeters) : 0.0
        self.maxGradePercent = maxGradePercent.isFinite ? max(0.0, maxGradePercent) : 0.0
        if let peak = peakElevationMeters, peak.isFinite {
            self.peakElevationMeters = peak
        } else {
            self.peakElevationMeters = nil
        }
        self.elevationProfileMeters = elevationProfileMeters.filter(\.isFinite)
        self.hasDemData = hasDemData
        self.profile = profile
        self.questTitle = questTitle
        self.questSubtitle = questSubtitle
    }

    public static func empty(
        profile: BikeValhallaProfile = .city,
        regionName: String = "Атлас"
    ) -> QuestRouteMetrics {
        QuestRouteMetrics(
            distanceMeters: 0.0,
            estimatedMinutes: 0,
            newHexCount: 0,
            totalRouteHexCount: 0,
            elevationGainMeters: 0.0,
            maxGradePercent: 0.0,
            peakElevationMeters: nil,
            elevationProfileMeters: [],
            hasDemData: false,
            profile: profile,
            questTitle: "Свободный заезд в туман · \(regionName)",
            questSubtitle: "Запись трека 1 Гц и открытие новых гексов"
        )
    }
}

public struct QuestOriginResolution: Equatable, Sendable {
    public let origin: RedactedGeoPoint
    public let isUsingUserLocation: Bool
    public let badgeText: String

    public init(origin: RedactedGeoPoint, isUsingUserLocation: Bool, badgeText: String) {
        self.origin = origin
        self.isUsingUserLocation = isUsingUserLocation
        self.badgeText = badgeText
    }
}

public enum QuestRouteMetricsCalculator {
    public static let averageCyclingSpeedKmh: Double = 18.0
    public static let offRouteSnapThresholdMeters: Double = 250.0
    private static let hexSamplingStepMeters: Double = 50.0
    private static let minGradeWindowMeters: Double = 15.0
    private static let maxPlausibleGradePct: Double = 45.0
    private static let maxChartSampleCount: Int = 48

    public static func isPoint(
        _ point: RedactedGeoPoint,
        inside bbox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)
    ) -> Bool {
        guard point.latDeg.isFinite, point.lonDeg.isFinite else { return false }
        return point.latDeg >= bbox.minLat && point.latDeg <= bbox.maxLat
            && point.lonDeg >= bbox.minLon && point.lonDeg <= bbox.maxLon
    }

    public static func resolveQuestOrigin(
        userLocation: RedactedGeoPoint?,
        packBBox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)?,
        packCenter: RedactedGeoPoint,
        packDisplayName: String
    ) -> QuestOriginResolution {
        let trimmedName = packDisplayName.trimmingCharacters(in: .whitespacesAndNewlines)
        let labelName = trimmedName.isEmpty ? "Region Pack" : trimmedName
        if let userLocation,
           userLocation.latDeg.isFinite,
           userLocation.lonDeg.isFinite {
            if let packBBox {
                if isPoint(userLocation, inside: packBBox) {
                    return QuestOriginResolution(
                        origin: userLocation,
                        isUsingUserLocation: true,
                        badgeText: "Квест от вашей геопозиции"
                    )
                }
                return QuestOriginResolution(
                    origin: packCenter,
                    isUsingUserLocation: false,
                    badgeText: "Квест от центра пака: вы вне зоны \(labelName)"
                )
            }
            return QuestOriginResolution(
                origin: userLocation,
                isUsingUserLocation: true,
                badgeText: "Квест от вашей геопозиции"
            )
        }
        return QuestOriginResolution(
            origin: packCenter,
            isUsingUserLocation: false,
            badgeText: "Квест от центра пака · \(labelName)"
        )
    }

    public static func remainingDistanceMeters(
        from currentLocation: RedactedGeoPoint?,
        along routePoints: [RedactedGeoPoint],
        fallbackTotalMeters: Double = 0.0
    ) -> Double? {
        let validPoints = routePoints.filter {
            $0.latDeg.isFinite && $0.lonDeg.isFinite
                && (-90.0...90.0).contains($0.latDeg)
                && (-180.0...180.0).contains($0.lonDeg)
        }
        guard validPoints.count >= 2 else {
            return (fallbackTotalMeters.isFinite && fallbackTotalMeters > 0.0) ? fallbackTotalMeters : nil
        }

        var suffixRemaining = [Double](repeating: 0.0, count: validPoints.count)
        for idx in stride(from: validPoints.count - 2, through: 0, by: -1) {
            let seg = LiveLocationFixFilter.haversineMeters(
                lat1: validPoints[idx].latDeg, lon1: validPoints[idx].lonDeg,
                lat2: validPoints[idx + 1].latDeg, lon2: validPoints[idx + 1].lonDeg
            )
            suffixRemaining[idx] = suffixRemaining[idx + 1] + (seg.isFinite ? max(0.0, seg) : 0.0)
        }

        guard let currentLocation,
              currentLocation.latDeg.isFinite,
              currentLocation.lonDeg.isFinite else {
            let total = suffixRemaining[0]
            if total > 0.0 { return total }
            return (fallbackTotalMeters.isFinite && fallbackTotalMeters > 0.0) ? fallbackTotalMeters : nil
        }

        var bestDistanceToRoute = Double.greatestFiniteMagnitude
        var bestRemainingAlongRoute = suffixRemaining[0]

        for idx in 0..<(validPoints.count - 1) {
            let a = validPoints[idx]
            let b = validPoints[idx + 1]
            let projected = projectPoint(currentLocation, ontoSegmentStart: a, end: b)
            let distToProj = LiveLocationFixFilter.haversineMeters(
                lat1: currentLocation.latDeg, lon1: currentLocation.lonDeg,
                lat2: projected.point.latDeg, lon2: projected.point.lonDeg
            )
            if distToProj < bestDistanceToRoute {
                bestDistanceToRoute = distToProj
                let distProjToB = LiveLocationFixFilter.haversineMeters(
                    lat1: projected.point.latDeg, lon1: projected.point.lonDeg,
                    lat2: b.latDeg, lon2: b.lonDeg
                )
                bestRemainingAlongRoute = max(0.0, distProjToB) + suffixRemaining[idx + 1]
            }
        }

        if bestDistanceToRoute <= offRouteSnapThresholdMeters {
            return max(0.0, bestDistanceToRoute + bestRemainingAlongRoute)
        }

        let target = validPoints[validPoints.count - 1]
        let directMeters = LiveLocationFixFilter.haversineMeters(
            lat1: currentLocation.latDeg, lon1: currentLocation.lonDeg,
            lat2: target.latDeg, lon2: target.lonDeg
        )
        return directMeters.isFinite ? max(0.0, directMeters) : nil
    }

    private static func projectPoint(
        _ p: RedactedGeoPoint,
        ontoSegmentStart a: RedactedGeoPoint,
        end b: RedactedGeoPoint
    ) -> (point: RedactedGeoPoint, t: Double) {
        let cosLat = max(1e-6, cos(a.latDeg * .pi / 180.0))
        let ax = 0.0
        let ay = 0.0
        let bx = (b.lonDeg - a.lonDeg) * cosLat
        let by = b.latDeg - a.latDeg
        let px = (p.lonDeg - a.lonDeg) * cosLat
        let py = p.latDeg - a.latDeg
        let dx = bx - ax
        let dy = by - ay
        let lenSq = dx * dx + dy * dy
        guard lenSq > 1e-18 else { return (a, 0.0) }
        let t = min(1.0, max(0.0, (px * dx + py * dy) / lenSq))
        return (
            RedactedGeoPoint(
                latDeg: a.latDeg + (b.latDeg - a.latDeg) * t,
                lonDeg: a.lonDeg + (b.lonDeg - a.lonDeg) * t
            ),
            t
        )
    }

    public static func compute(
        routePoints: [RedactedGeoPoint],
        alreadyUnlockedCells: Set<UInt64> = [],
        nativeCore: (any NativeCoreBridging)? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        profile: BikeValhallaProfile = .city,
        regionName: String = "Атлас",
        sectorTitle: String? = nil
    ) -> QuestRouteMetrics {
        let validPoints = routePoints.filter {
            $0.latDeg.isFinite && $0.lonDeg.isFinite &&
                (-90.0...90.0).contains($0.latDeg) &&
                (-180.0...180.0).contains($0.lonDeg)
        }
        guard validPoints.count >= 2 else {
            return .empty(profile: profile, regionName: regionName)
        }

        var totalDistanceMeters = 0.0
        var cumulativeDistances: [Double] = [0.0]
        cumulativeDistances.reserveCapacity(validPoints.count)

        for idx in 1..<validPoints.count {
            let prev = validPoints[idx - 1]
            let curr = validPoints[idx]
            let segMeters = LiveLocationFixFilter.haversineMeters(
                lat1: prev.latDeg, lon1: prev.lonDeg,
                lat2: curr.latDeg, lon2: curr.lonDeg
            )
            let safeSeg = segMeters.isFinite ? max(0.0, segMeters) : 0.0
            totalDistanceMeters += safeSeg
            cumulativeDistances.append(totalDistanceMeters)
        }

        let distanceKm = totalDistanceMeters / 1000.0
        let estimatedMinutes: Int
        if totalDistanceMeters > 0.0 {
            estimatedMinutes = max(1, Int(((distanceKm / averageCyclingSpeedKmh) * 60.0).rounded()))
        } else {
            estimatedMinutes = 0
        }

        var routeHexes = Set<UInt64>()
        if let nativeCore {
            for idx in validPoints.indices {
                let pt = validPoints[idx]
                if let cell = try? nativeCore.latLngToCell(lat: pt.latDeg, lon: pt.lonDeg, resolution: 10), cell != 0 {
                    routeHexes.insert(cell)
                }
                if idx + 1 < validPoints.count {
                    let next = validPoints[idx + 1]
                    let segDist = cumulativeDistances[idx + 1] - cumulativeDistances[idx]
                    if segDist > hexSamplingStepMeters {
                        let steps = min(200, Int((segDist / hexSamplingStepMeters).rounded(.down)))
                        if steps >= 1 {
                            for step in 1...steps {
                                let t = Double(step) / Double(steps + 1)
                                let lat = pt.latDeg + (next.latDeg - pt.latDeg) * t
                                let lon = pt.lonDeg + (next.lonDeg - pt.lonDeg) * t
                                if let cell = try? nativeCore.latLngToCell(lat: lat, lon: lon, resolution: 10), cell != 0 {
                                    routeHexes.insert(cell)
                                }
                            }
                        }
                    }
                }
            }
        }
        let newHexCount = routeHexes.subtracting(alreadyUnlockedCells).count

        var demSamples: [(distanceMeters: Double, elevationMeters: Double)] = []
        if let elevationProvider {
            demSamples.reserveCapacity(validPoints.count)
            for idx in validPoints.indices {
                let pt = validPoints[idx]
                if let elev = elevationProvider(pt.latDeg, pt.lonDeg), elev.isFinite {
                    demSamples.append((cumulativeDistances[idx], elev))
                }
            }
        }

        let hasDemData = !demSamples.isEmpty
        var elevationGainMeters = 0.0
        var maxGradePercent = 0.0
        let peakElevationMeters = demSamples.map(\.elevationMeters).max()

        if demSamples.count >= 2 {
            var windowStart = demSamples[0]
            for idx in 1..<demSamples.count {
                let prev = demSamples[idx - 1]
                let curr = demSamples[idx]
                let deltaElev = curr.elevationMeters - prev.elevationMeters
                if deltaElev > 0.0 {
                    elevationGainMeters += deltaElev
                }

                let windowDist = curr.distanceMeters - windowStart.distanceMeters
                if windowDist >= minGradeWindowMeters {
                    let grade = abs(curr.elevationMeters - windowStart.elevationMeters) / windowDist * 100.0
                    if grade.isFinite {
                        maxGradePercent = max(maxGradePercent, min(maxPlausibleGradePct, grade))
                    }
                    windowStart = curr
                }
            }
            if maxGradePercent == 0.0, let first = demSamples.first, let last = demSamples.last {
                let overallDist = last.distanceMeters - first.distanceMeters
                if overallDist >= 1.0 {
                    let grade = abs(last.elevationMeters - first.elevationMeters) / overallDist * 100.0
                    if grade.isFinite {
                        maxGradePercent = min(maxPlausibleGradePct, grade)
                    }
                }
            }
        }

        let chartSamples = downsamplePreservingPeak(demSamples.map(\.elevationMeters), maxCount: maxChartSampleCount)
        let resolvedSector = sectorTitle ?? deriveSectorTitle(from: validPoints.first!, to: validPoints.last!)
        let trimmedRegion = regionName.trimmingCharacters(in: .whitespacesAndNewlines)
        let questTitle = trimmedRegion.isEmpty ? resolvedSector : "\(resolvedSector) · \(trimmedRegion)"
        let questSubtitle = hasDemData
            ? "Офлайн-маршрут Valhalla + рельеф DEM в туман"
            : "Офлайн-маршрут Valhalla в нераскрытые гексы"

        return QuestRouteMetrics(
            distanceMeters: totalDistanceMeters,
            estimatedMinutes: estimatedMinutes,
            newHexCount: newHexCount,
            totalRouteHexCount: routeHexes.count,
            elevationGainMeters: elevationGainMeters,
            maxGradePercent: maxGradePercent,
            peakElevationMeters: peakElevationMeters,
            elevationProfileMeters: chartSamples,
            hasDemData: hasDemData,
            profile: profile,
            questTitle: questTitle,
            questSubtitle: questSubtitle
        )
    }

    public static func fogQuestWaypoints(
        center: RedactedGeoPoint,
        bbox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)?,
        unlockedCells: Set<UInt64> = [],
        nativeCore: (any NativeCoreBridging)? = nil,
        variantIndex: Int = 0
    ) -> (waypoints: [RedactedGeoPoint], sectorTitle: String) {
        let latSpan: Double
        let lonSpan: Double
        if let bbox {
            latSpan = min(0.014, max(0.003, (bbox.maxLat - bbox.minLat) * 0.22))
            lonSpan = min(0.022, max(0.004, (bbox.maxLon - bbox.minLon) * 0.22))
        } else {
            latSpan = 0.008
            lonSpan = 0.014
        }

        let directions: [(angleDeg: Double, label: String)] = [
            (30.0, "Северо-восточный коридор"),
            (90.0, "Восточный коридор"),
            (150.0, "Юго-восточный коридор"),
            (210.0, "Юго-западный коридор"),
            (270.0, "Западный коридор"),
            (330.0, "Северо-западный коридор"),
        ]

        let goalPoint: (Int) -> RedactedGeoPoint = { idx in
            let rad = directions[idx].angleDeg * .pi / 180.0
            var goalLat = center.latDeg + cos(rad) * latSpan
            var goalLon = center.lonDeg + sin(rad) * lonSpan
            if let bbox {
                let latMargin = max(0.0005, (bbox.maxLat - bbox.minLat) * 0.08)
                let lonMargin = max(0.0005, (bbox.maxLon - bbox.minLon) * 0.08)
                goalLat = min(max(goalLat, bbox.minLat + latMargin), bbox.maxLat - latMargin)
                goalLon = min(max(goalLon, bbox.minLon + lonMargin), bbox.maxLon - lonMargin)
            }
            return RedactedGeoPoint(latDeg: goalLat, lonDeg: goalLon)
        }

        let normalizedStart = ((variantIndex % directions.count) + directions.count) % directions.count
        let chosenIndex: Int
        if let nativeCore, !unlockedCells.isEmpty {
            let fogIndices = (0..<directions.count).filter { idx in
                let candidate = goalPoint(idx)
                guard let cell = try? nativeCore.latLngToCell(lat: candidate.latDeg, lon: candidate.lonDeg, resolution: 10), cell != 0 else {
                    return true
                }
                return !unlockedCells.contains(cell)
            }
            if !fogIndices.isEmpty {
                let fogSlot = ((variantIndex % fogIndices.count) + fogIndices.count) % fogIndices.count
                chosenIndex = fogIndices[fogSlot]
            } else {
                chosenIndex = normalizedStart
            }
        } else {
            chosenIndex = normalizedStart
        }

        let chosen = directions[chosenIndex]
        let start = center
        let goal = goalPoint(chosenIndex)
        return ([start, goal], chosen.label)
    }

    private static func deriveSectorTitle(from start: RedactedGeoPoint, to end: RedactedGeoPoint) -> String {
        let dLat = end.latDeg - start.latDeg
        let dLon = end.lonDeg - start.lonDeg
        if abs(dLat) < 1e-6 && abs(dLon) < 1e-6 {
            return "Локальный квест"
        }
        let angle = atan2(dLon, dLat) * 180.0 / .pi
        let bearing = angle >= 0 ? angle : angle + 360.0
        switch bearing {
        case 337.5..<360.0, 0.0..<22.5: return "Северный коридор"
        case 22.5..<67.5: return "Северо-восточный коридор"
        case 67.5..<112.5: return "Восточный коридор"
        case 112.5..<157.5: return "Юго-восточный коридор"
        case 157.5..<202.5: return "Южный коридор"
        case 202.5..<247.5: return "Юго-западный коридор"
        case 247.5..<292.5: return "Западный коридор"
        default: return "Северо-западный коридор"
        }
    }

    private static func downsamplePreservingPeak(_ values: [Double], maxCount: Int) -> [Double] {
        guard values.count > maxCount, maxCount >= 3 else {
            return values
        }
        var peakIndex = 0
        var peakValue = values[0]
        for (idx, v) in values.enumerated() where v > peakValue {
            peakValue = v
            peakIndex = idx
        }
        var result: [Double] = []
        result.reserveCapacity(maxCount)
        let lastIndex = values.count - 1
        var includedPeak = false
        for i in 0..<maxCount {
            let srcIdx = Int((Double(i) / Double(maxCount - 1) * Double(lastIndex)).rounded())
            if srcIdx == peakIndex {
                includedPeak = true
            }
            result.append(values[srcIdx])
        }
        if !includedPeak {
            let targetSlot = max(1, min(maxCount - 2, Int((Double(peakIndex) / Double(lastIndex) * Double(maxCount - 1)).rounded())))
            result[targetSlot] = peakValue
        }
        return result
    }
}
