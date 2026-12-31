import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(AVFoundation)
import AVFoundation
#endif

public enum RouteManeuverType: String, Sendable, Equatable, Hashable {
    case turnLeft = "TURN_LEFT"
    case turnRight = "TURN_RIGHT"
    case keepLeft = "KEEP_LEFT"
    case keepRight = "KEEP_RIGHT"
    case uTurn = "U_TURN"
    case arriveGoal = "ARRIVE_GOAL"
}

public struct RouteManeuver: Sendable, Equatable, CustomStringConvertible, CustomDebugStringConvertible {
    public let id: Int
    public let type: RouteManeuverType
    public let alongRouteMeters: Double
    public let lat: Double
    public let lon: Double
    public let turnAngleDeg: Double
    public let odinType: NativeOdinManeuverType?
    public let streetName: String?
    public let roundaboutExitCount: Int
    public let verbalInstruction: String?

    public init(
        id: Int,
        type: RouteManeuverType,
        alongRouteMeters: Double,
        lat: Double,
        lon: Double,
        turnAngleDeg: Double,
        odinType: NativeOdinManeuverType? = nil,
        streetName: String? = nil,
        roundaboutExitCount: Int = 0,
        verbalInstruction: String? = nil
    ) {
        self.id = id
        self.type = type
        self.alongRouteMeters = alongRouteMeters
        self.lat = lat
        self.lon = lon
        self.turnAngleDeg = turnAngleDeg
        self.odinType = odinType
        let trimmedStreet = streetName?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.streetName = (trimmedStreet?.isEmpty == false) ? trimmedStreet : nil
        self.roundaboutExitCount = max(0, roundaboutExitCount)
        let trimmedInstr = verbalInstruction?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.verbalInstruction = (trimmedInstr?.isEmpty == false) ? trimmedInstr : nil
    }

    // INVARIANT: ADR-003 & ADR-006 — Lock Screen / Live Activity label strictly omits streetName and verbalInstruction.
    public var lockScreenSafeManeuverText: String {
        if roundaboutExitCount > 0 || odinType == .roundaboutEnter {
            return roundaboutExitCount > 0 ? "На кольце \(roundaboutExitCount)-й съезд" : "Въезд на кольцо"
        }
        switch type {
        case .turnLeft: return "Налево"
        case .turnRight: return "Направо"
        case .keepLeft: return "Держитесь левее"
        case .keepRight: return "Держитесь правее"
        case .uTurn: return "Разворот"
        case .arriveGoal: return "Финиш маршрута"
        }
    }

    // INVARIANT: ADR-006 §5.2 — never leak GPS coordinates or street names into logs or crash breadcrumbs.
    public var description: String {
        "RouteManeuver(<redacted>)"
    }

    public var debugDescription: String {
        "RouteManeuver(<redacted>)"
    }
}

public struct RouteProgress: Sendable, Equatable, CustomStringConvertible {
    public let alongRouteMeters: Double
    public let crossTrackMeters: Double
    public let remainingRouteMeters: Double
    public let totalRouteMeters: Double
    public let nextManeuver: RouteManeuver?
    public let distanceToNextManeuverMeters: Double?
    public let thenManeuver: RouteManeuver?
    public let thenGapMeters: Double?

    public init(
        alongRouteMeters: Double,
        crossTrackMeters: Double,
        remainingRouteMeters: Double,
        totalRouteMeters: Double,
        nextManeuver: RouteManeuver?,
        distanceToNextManeuverMeters: Double?,
        thenManeuver: RouteManeuver? = nil,
        thenGapMeters: Double? = nil
    ) {
        self.alongRouteMeters = alongRouteMeters
        self.crossTrackMeters = crossTrackMeters
        self.remainingRouteMeters = remainingRouteMeters
        self.totalRouteMeters = totalRouteMeters
        self.nextManeuver = nextManeuver
        self.distanceToNextManeuverMeters = distanceToNextManeuverMeters
        self.thenManeuver = thenManeuver
        self.thenGapMeters = thenGapMeters
    }

    public var description: String { "RouteProgress(<redacted>)" }
}

public struct HudManeuverBanner: Sendable, Equatable {
    public let distanceText: String
    public let instructionText: String
    public let icon: TvIcon
    public let roundaboutExitCount: Int
    public let thenManeuverText: String?
    public let thenManeuverIcon: TvIcon?

    public init(
        distanceText: String,
        instructionText: String,
        icon: TvIcon,
        roundaboutExitCount: Int = 0,
        thenManeuverText: String? = nil,
        thenManeuverIcon: TvIcon? = nil
    ) {
        self.distanceText = distanceText
        self.instructionText = instructionText
        self.icon = icon
        self.roundaboutExitCount = max(0, roundaboutExitCount)
        self.thenManeuverText = thenManeuverText
        self.thenManeuverIcon = thenManeuverIcon
    }
}

public enum RouteManeuverExtractor {
    public static let headingWindowMeters: Double = 25.0
    public static let minTurnAngleDeg: Double = 32.0
    public static let sharpTurnAngleDeg: Double = 55.0
    public static let uTurnAngleDeg: Double = 145.0
    public static let mergeCurveDistanceMeters: Double = 40.0
    public static let localSearchBackMeters: Double = 80.0
    public static let localSearchForwardMeters: Double = 250.0
    public static let closedLoopEndpointThresholdMeters: Double = 80.0
    public static let loopStartWindowMeters: Double = 250.0
    public static let thenManeuverMaxGapMeters: Double = 180.0

    private static let earthRadiusMeters: Double = 6_371_008.8
    private static let metersPerDegLat: Double = 111_320.0
    private static let minRouteLengthMeters: Double = 1.0
    private static let minHeadingLegMeters: Double = 3.0

    private struct ProjectionMatch {
        let alongRouteMeters: Double
        let crossTrackMeters: Double
    }

    private struct TurnCandidate {
        let vertexIndex: Int
        let alongRouteMeters: Double
        let deltaDeg: Double
    }

    public static func extractFromOdin(
        _ odinManeuvers: [NativeOdinManeuver],
        routePoints: [RedactedGeoPoint]
    ) -> [RouteManeuver] {
        guard !odinManeuvers.isEmpty else { return [] }
        let valid = filterValidPoints(routePoints)
        let cumDist = valid.count >= 2 ? buildCumulativeDistances(valid) : []
        let totalDistance = cumDist.last ?? odinManeuvers.reduce(0.0) { $0 + $1.lengthMeters }

        var converted: [RouteManeuver] = []
        converted.reserveCapacity(odinManeuvers.count)
        var nextId = 0
        var fallbackAlong = 0.0
        var idx = 0

        while idx < odinManeuvers.count {
            let odin = odinManeuvers[idx]
            let alongMeters: Double
            if !cumDist.isEmpty, odin.beginShapeIndex >= 0, odin.beginShapeIndex < cumDist.count {
                alongMeters = cumDist[odin.beginShapeIndex]
            } else {
                alongMeters = min(max(fallbackAlong, 0.0), max(0.0, totalDistance))
            }
            fallbackAlong += odin.lengthMeters

            guard let mapped = mapOdinType(odin.type) else {
                idx += 1
                continue
            }

            // INVARIANT: Multi-leg Valhalla routes emit `destination` at the end of EVERY intermediate leg (A->B->C).
            // Only the final destination at the end of the combined route may become `.arriveGoal`.
            if mapped.type == .arriveGoal {
                let hasFollowingManeuvers = idx < odinManeuvers.count - 1
                let remainingToEndMeters = max(0.0, totalDistance - alongMeters)
                if hasFollowingManeuvers || (totalDistance > 0.0 && remainingToEndMeters > 50.0) {
                    idx += 1
                    continue
                }
            }

            var resolvedStreet = odin.streetName
            var resolvedExitCount = odin.roundaboutExitCount
            if odin.type == .roundaboutEnter, idx + 1 < odinManeuvers.count {
                let following = odinManeuvers[idx + 1]
                if following.type == .roundaboutExit {
                    if resolvedStreet == nil { resolvedStreet = following.streetName }
                    if resolvedExitCount == 0 && following.roundaboutExitCount > 0 {
                        resolvedExitCount = following.roundaboutExitCount
                    }
                    fallbackAlong += following.lengthMeters
                    idx += 1
                }
            }

            let coord: RedactedGeoPoint
            if odin.beginShapeIndex >= 0, odin.beginShapeIndex < valid.count {
                coord = valid[odin.beginShapeIndex]
            } else if let last = valid.last {
                coord = last
            } else {
                coord = RedactedGeoPoint(latDeg: 0, lonDeg: 0)
            }

            converted.append(
                RouteManeuver(
                    id: nextId,
                    type: mapped.type,
                    alongRouteMeters: alongMeters,
                    lat: coord.latDeg,
                    lon: coord.lonDeg,
                    turnAngleDeg: mapped.syntheticAngle,
                    odinType: odin.type,
                    streetName: resolvedStreet,
                    roundaboutExitCount: resolvedExitCount,
                    verbalInstruction: odin.instruction
                )
            )
            nextId += 1
            idx += 1
        }

        if converted.isEmpty && valid.count < 2 { return [] }
        if converted.last?.type != .arriveGoal, let goal = valid.last {
            converted.append(
                RouteManeuver(
                    id: nextId,
                    type: .arriveGoal,
                    alongRouteMeters: totalDistance,
                    lat: goal.latDeg,
                    lon: goal.lonDeg,
                    turnAngleDeg: 0.0,
                    odinType: .destination
                )
            )
        }
        return converted
    }

    private static func mapOdinType(_ type: NativeOdinManeuverType) -> (type: RouteManeuverType, syntheticAngle: Double)? {
        switch type {
        case .destination, .destinationRight, .destinationLeft:
            return (.arriveGoal, 0.0)
        case .right, .rampRight, .exitRight:
            return (.turnRight, 90.0)
        case .sharpRight:
            return (.turnRight, 125.0)
        case .slightRight, .stayRight, .mergeRight:
            return (.keepRight, 40.0)
        case .left, .rampLeft, .exitLeft:
            return (.turnLeft, -90.0)
        case .sharpLeft:
            return (.turnLeft, -125.0)
        case .slightLeft, .stayLeft, .mergeLeft:
            return (.keepLeft, -40.0)
        case .uTurnRight:
            return (.uTurn, 180.0)
        case .uTurnLeft:
            return (.uTurn, -180.0)
        case .roundaboutEnter:
            return (.turnRight, 65.0)
        default:
            return nil
        }
    }

    public static func extractFromPoints(_ points: [RedactedGeoPoint]) -> [RouteManeuver] {
        let valid = filterValidPoints(points)
        guard valid.count >= 2 else { return [] }

        let cumDist = buildCumulativeDistances(valid)
        guard let totalDistance = cumDist.last, totalDistance >= minRouteLengthMeters else { return [] }

        var candidates: [TurnCandidate] = []
        if valid.count > 2 {
            for idx in 1..<(valid.count - 1) {
                let dHere = cumDist[idx]
                let dBefore = max(0.0, dHere - headingWindowMeters)
                let dAfter = min(totalDistance, dHere + headingWindowMeters)
                if dHere - dBefore < minHeadingLegMeters || dAfter - dHere < minHeadingLegMeters {
                    continue
                }
                let ptBefore = interpolateAtDistance(valid, cumDist: cumDist, targetMeters: dBefore)
                let ptHere = valid[idx]
                let ptAfter = interpolateAtDistance(valid, cumDist: cumDist, targetMeters: dAfter)

                let inBearing = bearingDegrees(from: ptBefore, to: ptHere)
                let outBearing = bearingDegrees(from: ptHere, to: ptAfter)
                let deltaDeg = normalizeSignedAngleDeg(outBearing - inBearing)

                if abs(deltaDeg) >= minTurnAngleDeg {
                    candidates.append(TurnCandidate(vertexIndex: idx, alongRouteMeters: dHere, deltaDeg: deltaDeg))
                }
            }
        }

        var maneuvers: [RouteManeuver] = []
        maneuvers.reserveCapacity(candidates.count + 1)
        var nextId = 0

        var clusterStart = 0
        while clusterStart < candidates.count {
            var clusterEnd = clusterStart
            while clusterEnd + 1 < candidates.count &&
                candidates[clusterEnd + 1].alongRouteMeters - candidates[clusterEnd].alongRouteMeters <= mergeCurveDistanceMeters {
                clusterEnd += 1
            }

            var peak = candidates[clusterStart]
            var allSameSign = true
            let firstSign = peak.deltaDeg >= 0.0
            if clusterStart < clusterEnd {
                for k in (clusterStart + 1)...clusterEnd {
                    let cand = candidates[k]
                    if (cand.deltaDeg >= 0.0) != firstSign {
                        allSameSign = false
                    }
                    if abs(cand.deltaDeg) > abs(peak.deltaDeg) {
                        peak = cand
                    }
                }
            }

            var resolvedDelta = peak.deltaDeg
            if clusterEnd > clusterStart && allSameSign {
                let firstAlong = candidates[clusterStart].alongRouteMeters
                let lastAlong = candidates[clusterEnd].alongRouteMeters
                let entryBefore = max(0.0, firstAlong - headingWindowMeters)
                let exitAfter = min(totalDistance, lastAlong + headingWindowMeters)
                if firstAlong - entryBefore >= minHeadingLegMeters && exitAfter - lastAlong >= minHeadingLegMeters {
                    let entryBearing = bearingDegrees(
                        from: interpolateAtDistance(valid, cumDist: cumDist, targetMeters: entryBefore),
                        to: valid[candidates[clusterStart].vertexIndex]
                    )
                    let exitBearing = bearingDegrees(
                        from: valid[candidates[clusterEnd].vertexIndex],
                        to: interpolateAtDistance(valid, cumDist: cumDist, targetMeters: exitAfter)
                    )
                    let netDelta = normalizeSignedAngleDeg(exitBearing - entryBearing)
                    if (netDelta >= 0.0) == firstSign && abs(netDelta) > abs(resolvedDelta) {
                        resolvedDelta = netDelta
                    }
                }
            }

            if let maneuverType = classifyTurn(resolvedDelta) {
                let pt = valid[peak.vertexIndex]
                maneuvers.append(
                    RouteManeuver(
                        id: nextId,
                        type: maneuverType,
                        alongRouteMeters: peak.alongRouteMeters,
                        lat: pt.latDeg,
                        lon: pt.lonDeg,
                        turnAngleDeg: resolvedDelta
                    )
                )
                nextId += 1
            }
            clusterStart = clusterEnd + 1
        }

        let goal = valid[valid.count - 1]
        maneuvers.append(
            RouteManeuver(
                id: nextId,
                type: .arriveGoal,
                alongRouteMeters: totalDistance,
                lat: goal.latDeg,
                lon: goal.lonDeg,
                turnAngleDeg: 0.0
            )
        )
        return maneuvers
    }

    public static func computeProgress(
        location: RedactedGeoPoint,
        routePoints: [RedactedGeoPoint],
        maneuvers: [RouteManeuver] = [],
        previousAlongRouteMeters: Double? = nil
    ) -> RouteProgress? {
        computeProgress(
            latDeg: location.latDeg,
            lonDeg: location.lonDeg,
            routePoints: routePoints,
            maneuvers: maneuvers,
            previousAlongRouteMeters: previousAlongRouteMeters
        )
    }

    public static func computeProgress(
        latDeg: Double,
        lonDeg: Double,
        routePoints: [RedactedGeoPoint],
        maneuvers: [RouteManeuver] = [],
        previousAlongRouteMeters: Double? = nil
    ) -> RouteProgress? {
        guard latDeg.isFinite, lonDeg.isFinite,
              (-90.0...90.0).contains(latDeg),
              (-180.0...180.0).contains(lonDeg) else {
            return nil
        }
        let valid = filterValidPoints(routePoints)
        guard valid.count >= 2 else { return nil }

        let cumDist = buildCumulativeDistances(valid)
        guard let totalDistance = cumDist.last else { return nil }
        let cosLat = max(1e-6, cos(latDeg * .pi / 180.0))
        let metersPerDegLon = metersPerDegLat * cosLat

        func findBestInRange(windowMin: Double, windowMax: Double) -> ProjectionMatch? {
            var bestCrossTrack = Double.infinity
            var bestAlong = 0.0
            var found = false

            for i in 0..<(valid.count - 1) {
                let segStart = cumDist[i]
                let segEnd = cumDist[i + 1]
                if segEnd < windowMin || segStart > windowMax { continue }

                let a = valid[i]
                let b = valid[i + 1]
                let segMeters = segEnd - segStart

                let ax = (a.lonDeg - lonDeg) * metersPerDegLon
                let ay = (a.latDeg - latDeg) * metersPerDegLat
                let bx = (b.lonDeg - lonDeg) * metersPerDegLon
                let by = (b.latDeg - latDeg) * metersPerDegLat

                let dx = bx - ax
                let dy = by - ay
                let lenSq = dx * dx + dy * dy
                let rawT: Double
                if lenSq > 1e-9 {
                    rawT = min(max(((-ax) * dx + (-ay) * dy) / lenSq, 0.0), 1.0)
                } else {
                    rawT = 0.0
                }
                let t: Double
                if segMeters > 1e-9 {
                    let tMin = min(max((windowMin - segStart) / segMeters, 0.0), 1.0)
                    let tMax = min(max((windowMax - segStart) / segMeters, 0.0), 1.0)
                    t = min(max(rawT, tMin), tMax)
                } else {
                    t = rawT
                }

                let projLat = a.latDeg + (b.latDeg - a.latDeg) * t
                let projLon = a.lonDeg + (b.lonDeg - a.lonDeg) * t
                let crossTrack = haversineMeters(lat1Deg: latDeg, lon1Deg: lonDeg, lat2Deg: projLat, lon2Deg: projLon)
                if crossTrack < bestCrossTrack {
                    bestCrossTrack = crossTrack
                    bestAlong = segStart + segMeters * t
                    found = true
                }
            }
            return found ? ProjectionMatch(alongRouteMeters: bestAlong, crossTrackMeters: bestCrossTrack) : nil
        }

        // Prefer continuous local window on self-intersecting routes & early start segments on closed loops.
        let preferredMatch: ProjectionMatch?
        if let prev = previousAlongRouteMeters, prev.isFinite {
            let prevClamped = min(max(prev, 0.0), totalDistance)
            let windowMin = max(0.0, prevClamped - localSearchBackMeters)
            let windowMax = min(totalDistance, prevClamped + localSearchForwardMeters)
            if let local = findBestInRange(windowMin: windowMin, windowMax: windowMax),
               local.crossTrackMeters <= RideVoiceCueEngine.maxOnRouteCrossTrackMeters {
                preferredMatch = local
            } else {
                preferredMatch = nil
            }
        } else {
            let startToEndMeters = haversineMeters(
                lat1Deg: valid[0].latDeg,
                lon1Deg: valid[0].lonDeg,
                lat2Deg: valid[valid.count - 1].latDeg,
                lon2Deg: valid[valid.count - 1].lonDeg
            )
            let isClosedLoop = totalDistance > closedLoopEndpointThresholdMeters * 2.0 &&
                startToEndMeters <= closedLoopEndpointThresholdMeters
            if isClosedLoop {
                let startWindowMax = min(loopStartWindowMeters, totalDistance * 0.45)
                if let startMatch = findBestInRange(windowMin: 0.0, windowMax: startWindowMax),
                   startMatch.crossTrackMeters <= RideVoiceCueEngine.maxOnRouteCrossTrackMeters {
                    preferredMatch = startMatch
                } else {
                    preferredMatch = nil
                }
            } else {
                preferredMatch = nil
            }
        }

        let resolved = preferredMatch
            ?? findBestInRange(windowMin: 0.0, windowMax: totalDistance)
            ?? ProjectionMatch(alongRouteMeters: 0.0, crossTrackMeters: 0.0)

        let clampedAlong = min(max(resolved.alongRouteMeters, 0.0), totalDistance)
        let nextIndex = maneuvers.firstIndex(where: { $0.alongRouteMeters >= clampedAlong })
        let nextManeuver = nextIndex.map { maneuvers[$0] }
        let distanceToNext = nextManeuver.map { max(0.0, $0.alongRouteMeters - clampedAlong) }

        var thenManeuver: RouteManeuver?
        var thenGapMeters: Double?
        if let nextIndex, let primary = nextManeuver, nextIndex + 1 < maneuvers.count {
            let candidate = maneuvers[nextIndex + 1]
            let gap = candidate.alongRouteMeters - primary.alongRouteMeters
            if gap >= 0.0 && gap <= thenManeuverMaxGapMeters {
                thenManeuver = candidate
                thenGapMeters = gap
            }
        }

        return RouteProgress(
            alongRouteMeters: clampedAlong,
            crossTrackMeters: resolved.crossTrackMeters.isFinite ? resolved.crossTrackMeters : 0.0,
            remainingRouteMeters: max(0.0, totalDistance - clampedAlong),
            totalRouteMeters: totalDistance,
            nextManeuver: nextManeuver,
            distanceToNextManeuverMeters: distanceToNext,
            thenManeuver: thenManeuver,
            thenGapMeters: thenGapMeters
        )
    }

    public static func formatHudBanner(
        progress: RouteProgress,
        questTitle: String? = nil
    ) -> HudManeuverBanner {
        let distanceMeters = progress.distanceToNextManeuverMeters ?? progress.remainingRouteMeters
        let distanceText = formatBannerDistanceRu(distanceMeters)
        let next = progress.nextManeuver
        let isRoundabout = (next?.roundaboutExitCount ?? 0) > 0 || next?.odinType == .roundaboutEnter
        let hasOdinStreet = (next?.streetName?.isEmpty == false)
        let icon: TvIcon
        let turnLabel: String
        if isRoundabout {
            icon = .loop
            let exitCount = next?.roundaboutExitCount ?? 0
            turnLabel = exitCount > 0 ? "\(exitCount)-й съезд с кольца" : "Въезд на кольцо"
        } else {
            switch next?.type {
            case .turnRight:
                icon = .turnRight
                turnLabel = hasOdinStreet ? "Направо" : "НАПРАВО"
            case .keepRight:
                icon = .turnRight
                turnLabel = hasOdinStreet ? "Держитесь правее" : "ДЕРЖИТЕСЬ ПРАВЕЕ"
            case .turnLeft:
                icon = .turnLeft
                turnLabel = hasOdinStreet ? "Налево" : "НАЛЕВО"
            case .keepLeft:
                icon = .turnLeft
                turnLabel = hasOdinStreet ? "Держитесь левее" : "ДЕРЖИТЕСЬ ЛЕВЕЕ"
            case .uTurn:
                icon = .turnLeft
                turnLabel = hasOdinStreet ? "Разворот" : "РАЗВОРОТ"
            case .arriveGoal:
                icon = .straight
                turnLabel = "К ФИНИШУ КВЕСТА"
            case nil:
                icon = .straight
                turnLabel = "ПРЯМО"
            }
        }

        let instruction: String
        if next?.type == .arriveGoal {
            instruction = "К ФИНИШУ КВЕСТА"
        } else if let street = next?.streetName, !street.isEmpty {
            instruction = "\(turnLabel) · \(street)"
        } else {
            let shortTitle = questTitle?
                .components(separatedBy: "·")
                .first?
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if let shortTitle, !shortTitle.isEmpty {
                instruction = "\(turnLabel) · \(shortTitle.uppercased())"
            } else {
                instruction = "\(turnLabel) · ПО МАРШРУТУ"
            }
        }

        var thenText: String?
        var thenIcon: TvIcon?
        if let then = progress.thenManeuver {
            let thenDir: String
            let tIcon: TvIcon
            if then.roundaboutExitCount > 0 || then.odinType == .roundaboutEnter {
                tIcon = .loop
                thenDir = then.roundaboutExitCount > 0 ? "\(then.roundaboutExitCount)-й съезд" : "кольцо"
            } else {
                switch then.type {
                case .turnRight: tIcon = .turnRight; thenDir = "направо"
                case .keepRight: tIcon = .turnRight; thenDir = "правее"
                case .turnLeft: tIcon = .turnLeft; thenDir = "налево"
                case .keepLeft: tIcon = .turnLeft; thenDir = "левее"
                case .uTurn: tIcon = .undo; thenDir = "разворот"
                case .arriveGoal: tIcon = .finishFlag; thenDir = "финиш"
                }
            }
            let gapSuffix: String = {
                guard let gap = progress.thenGapMeters, gap > 0 else { return "" }
                return " · \(formatCompactMetersRu(gap))"
            }()
            thenText = "Затем \(thenDir)\(gapSuffix)"
            thenIcon = tIcon
        }

        return HudManeuverBanner(
            distanceText: distanceText,
            instructionText: instruction,
            icon: icon,
            roundaboutExitCount: next?.roundaboutExitCount ?? 0,
            thenManeuverText: thenText,
            thenManeuverIcon: thenIcon
        )
    }

    private static func formatCompactMetersRu(_ meters: Double) -> String {
        let safe = max(10, Int((meters / 10.0).rounded()) * 10)
        return "\(safe) м"
    }

    private static func formatBannerDistanceRu(_ meters: Double) -> String {
        let safe = max(0.0, meters.isFinite ? meters : 0.0)
        if safe >= 1_000.0 {
            return String(format: "%.1f КМ", safe / 1_000.0)
        }
        if safe >= 100.0 {
            let roundedTens = Int((safe / 10.0).rounded()) * 10
            return "\(roundedTens) М"
        }
        return "\(max(10, Int(safe.rounded()))) М"
    }

    private static func classifyTurn(_ deltaDeg: Double) -> RouteManeuverType? {
        let absDelta = abs(deltaDeg)
        guard absDelta >= minTurnAngleDeg else { return nil }
        if absDelta >= uTurnAngleDeg { return .uTurn }
        if deltaDeg >= sharpTurnAngleDeg { return .turnRight }
        if deltaDeg <= -sharpTurnAngleDeg { return .turnLeft }
        return deltaDeg > 0.0 ? .keepRight : .keepLeft
    }

    private static func filterValidPoints(_ points: [RedactedGeoPoint]) -> [RedactedGeoPoint] {
        points.filter {
            $0.latDeg.isFinite && $0.lonDeg.isFinite &&
                (-90.0...90.0).contains($0.latDeg) &&
                (-180.0...180.0).contains($0.lonDeg)
        }
    }

    private static func buildCumulativeDistances(_ points: [RedactedGeoPoint]) -> [Double] {
        var cumDist = [Double](repeating: 0.0, count: points.count)
        var acc = 0.0
        for i in 1..<points.count {
            let seg = haversineMeters(
                lat1Deg: points[i - 1].latDeg,
                lon1Deg: points[i - 1].lonDeg,
                lat2Deg: points[i].latDeg,
                lon2Deg: points[i].lonDeg
            )
            if seg.isFinite && seg > 0.0 {
                acc += seg
            }
            cumDist[i] = acc
        }
        return cumDist
    }

    private static func interpolateAtDistance(
        _ points: [RedactedGeoPoint],
        cumDist: [Double],
        targetMeters: Double
    ) -> RedactedGeoPoint {
        if targetMeters <= 0.0 { return points[0] }
        let total = cumDist[cumDist.count - 1]
        if targetMeters >= total { return points[points.count - 1] }

        var lo = 0
        var hi = cumDist.count - 1
        while lo + 1 < hi {
            let mid = (lo + hi) >> 1
            if cumDist[mid] <= targetMeters {
                lo = mid
            } else {
                hi = mid
            }
        }
        let segLen = cumDist[hi] - cumDist[lo]
        if segLen <= 1e-9 { return points[lo] }
        let t = min(max((targetMeters - cumDist[lo]) / segLen, 0.0), 1.0)
        let a = points[lo]
        let b = points[hi]
        return RedactedGeoPoint(
            latDeg: min(max(a.latDeg + (b.latDeg - a.latDeg) * t, -90.0), 90.0),
            lonDeg: min(max(a.lonDeg + (b.lonDeg - a.lonDeg) * t, -180.0), 180.0)
        )
    }

    private static func bearingDegrees(from: RedactedGeoPoint, to: RedactedGeoPoint) -> Double {
        let lat1 = from.latDeg * .pi / 180.0
        let lat2 = to.latDeg * .pi / 180.0
        let dLon = (to.lonDeg - from.lonDeg) * .pi / 180.0
        let y = sin(dLon) * cos(lat2)
        let x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        let deg = atan2(y, x) * 180.0 / .pi
        return (deg + 360.0).truncatingRemainder(dividingBy: 360.0)
    }

    private static func normalizeSignedAngleDeg(_ deltaDeg: Double) -> Double {
        var wrapped = (deltaDeg + 540.0).truncatingRemainder(dividingBy: 360.0)
        if wrapped < 0.0 { wrapped += 360.0 }
        wrapped -= 180.0
        return wrapped == -180.0 ? 180.0 : wrapped
    }

    internal static func haversineMeters(
        lat1Deg: Double,
        lon1Deg: Double,
        lat2Deg: Double,
        lon2Deg: Double
    ) -> Double {
        let dLat = (lat2Deg - lat1Deg) * .pi / 180.0
        let dLon = (lon2Deg - lon1Deg) * .pi / 180.0
        let lat1 = lat1Deg * .pi / 180.0
        let lat2 = lat2Deg * .pi / 180.0
        let sinLat = sin(dLat * 0.5)
        let sinLon = sin(dLon * 0.5)
        let h = min(max(sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon, 0.0), 1.0)
        return 2.0 * earthRadiusMeters * asin(sqrt(h))
    }
}

public enum VoiceLocale: String, Sendable, Equatable {
    case ru = "ru-RU"
    case en = "en-US"

    public var bcp47Tag: String { rawValue }

    public static func currentSystemDefault(preferredLanguages: [String] = Locale.preferredLanguages) -> VoiceLocale {
        if let first = preferredLanguages.first?.lowercased(), first.hasPrefix("ru") {
            return .ru
        }
        let identifier = Locale.current.identifier.lowercased()
        if identifier.hasPrefix("ru") {
            return .ru
        }
        return .en
    }
}

public struct RideVoiceUtterance: Sendable, Equatable {
    public let text: String
    public let interruptCurrent: Bool

    public init(text: String, interruptCurrent: Bool) {
        self.text = text
        self.interruptCurrent = interruptCurrent
    }
}

public final class RideVoiceCueEngine {
    public static let preTurnMinMeters: Double = 90.0
    public static let preTurnMaxMeters: Double = 165.0
    public static let turnNowTriggerMeters: Double = 35.0
    public static let maxOnRouteCrossTrackMeters: Double = 60.0
    public static let turnMilestoneCooldownMs: Int64 = 6_000
    public static let minRouteForStartGuardMeters: Double = 120.0
    public static let startDepartureMeters: Double = 60.0
    private static let pastManeuverGraceMeters: Double = 10.0

    public static let hexMilestones: [Int] = [10, 25, 50, 100]

    public var locale: VoiceLocale
    private var announcedPreTurnManeuverIds = Set<Int>()
    private var announcedTurnNowManeuverIds = Set<Int>()
    private var announcedHexMilestones = Set<Int>()
    private var lastTurnCueAtMs: Int64?
    private var maxConfirmedMidRouteAlongMeters: Double = 0.0

    public init(locale: VoiceLocale = .ru) {
        self.locale = locale
    }

    public func reset() {
        announcedPreTurnManeuverIds.removeAll()
        announcedTurnNowManeuverIds.removeAll()
        announcedHexMilestones.removeAll()
        lastTurnCueAtMs = nil
        maxConfirmedMidRouteAlongMeters = 0.0
    }

    public func onRideStarted() -> RideVoiceUtterance {
        RideVoiceUtterance(
            text: locale == .ru ? "Поездка начата. Хорошей дороги." : "Ride started. Have a great ride.",
            interruptCurrent: false
        )
    }

    public func onRidePaused() -> RideVoiceUtterance {
        RideVoiceUtterance(
            text: locale == .ru ? "Запись на паузе." : "Ride paused.",
            interruptCurrent: false
        )
    }

    public func onRideResumed() -> RideVoiceUtterance {
        RideVoiceUtterance(
            text: locale == .ru ? "Запись продолжена." : "Ride resumed.",
            interruptCurrent: false
        )
    }

    public func onRerouted() -> RideVoiceUtterance {
        RideVoiceUtterance(
            text: locale == .ru ? "Маршрут перестроен." : "Route recalculated.",
            interruptCurrent: true
        )
    }

    public func onRideFinished(distanceKm: Double, newHexCount: Int) -> RideVoiceUtterance {
        let safeKm = (distanceKm.isFinite && distanceKm >= 0.0) ? distanceKm : 0.0
        let safeHexes = max(0, newHexCount)
        let text: String
        switch locale {
        case .ru:
            let distText = Self.formatOneDecimal(safeKm, decimalSeparator: ",")
            if safeHexes > 0 {
                let verb = Self.russianUnlockedVerb(safeHexes)
                text = "Поездка завершена. Дистанция \(distText) км. \(verb) \(Self.formatRussianNewHexes(safeHexes))."
            } else {
                text = "Поездка завершена. Дистанция \(distText) км."
            }
        case .en:
            let distText = Self.formatOneDecimal(safeKm, decimalSeparator: ".")
            if safeHexes > 0 {
                text = "Ride finished. Distance \(distText) kilometers. Unlocked \(Self.formatEnglishNewHexes(safeHexes))."
            } else {
                text = "Ride finished. Distance \(distText) kilometers."
            }
        }
        return RideVoiceUtterance(text: text, interruptCurrent: false)
    }

    public func evaluateTick(
        alongRouteMeters: Double,
        crossTrackMeters: Double,
        maneuvers: [RouteManeuver],
        newHexCount: Int,
        nowMs: Int64
    ) -> RideVoiceUtterance? {
        let canEvaluateTurns = alongRouteMeters.isFinite &&
            crossTrackMeters.isFinite &&
            (0.0...Self.maxOnRouteCrossTrackMeters).contains(crossTrackMeters) &&
            !maneuvers.isEmpty

        if canEvaluateTurns {
            let arrivalGoal = maneuvers.last(where: { $0.type == .arriveGoal })
            let inArrivalTriggerZone: Bool
            if let arrivalGoal {
                let delta = arrivalGoal.alongRouteMeters - alongRouteMeters
                inArrivalTriggerZone = delta >= -Self.pastManeuverGraceMeters && delta <= Self.turnNowTriggerMeters
            } else {
                inArrivalTriggerZone = false
            }
            if !inArrivalTriggerZone && alongRouteMeters > maxConfirmedMidRouteAlongMeters {
                maxConfirmedMidRouteAlongMeters = alongRouteMeters
            }

            // 1. Immediate turn-now cue (<= 35 m) takes priority and interrupts current TTS.
            for maneuver in maneuvers {
                if announcedTurnNowManeuverIds.contains(maneuver.id) { continue }
                let distanceToManeuver = maneuver.alongRouteMeters - alongRouteMeters
                if distanceToManeuver >= -Self.pastManeuverGraceMeters &&
                    distanceToManeuver <= Self.turnNowTriggerMeters {
                    // Guard closed loops against false ARRIVE_GOAL at ride start before leaving start zone.
                    if maneuver.type == .arriveGoal &&
                        maneuver.alongRouteMeters > Self.minRouteForStartGuardMeters &&
                        maxConfirmedMidRouteAlongMeters < Self.startDepartureMeters {
                        continue
                    }
                    announcedTurnNowManeuverIds.insert(maneuver.id)
                    announcedPreTurnManeuverIds.insert(maneuver.id)
                    lastTurnCueAtMs = nowMs
                    return RideVoiceUtterance(
                        text: formatTurnNow(maneuver),
                        interruptCurrent: true
                    )
                }
            }

            // 2. Pre-turn advance warning (90..165 m).
            for maneuver in maneuvers {
                if announcedPreTurnManeuverIds.contains(maneuver.id) ||
                    announcedTurnNowManeuverIds.contains(maneuver.id) {
                    continue
                }
                let distanceToManeuver = maneuver.alongRouteMeters - alongRouteMeters
                if distanceToManeuver >= Self.preTurnMinMeters && distanceToManeuver <= Self.preTurnMaxMeters {
                    announcedPreTurnManeuverIds.insert(maneuver.id)
                    lastTurnCueAtMs = nowMs
                    return RideVoiceUtterance(
                        text: formatPreTurn(maneuver),
                        interruptCurrent: false
                    )
                }
            }
        }

        // 3. Session hex discovery milestones (+10, +25, +50, +100), deferred during 6s turn cooldown.
        let unannouncedReached = Self.hexMilestones.filter { $0 <= newHexCount && !announcedHexMilestones.contains($0) }
        if let highestMilestone = unannouncedReached.last {
            if let lastTurn = lastTurnCueAtMs,
               nowMs >= lastTurn,
               (nowMs - lastTurn) < Self.turnMilestoneCooldownMs {
                return nil
            }
            for milestone in unannouncedReached {
                announcedHexMilestones.insert(milestone)
            }
            return RideVoiceUtterance(
                text: formatHexMilestone(highestMilestone),
                interruptCurrent: false
            )
        }

        return nil
    }

    private func formatPreTurn(_ maneuver: RouteManeuver) -> String {
        let base: String
        if maneuver.roundaboutExitCount > 0 || maneuver.odinType == .roundaboutEnter {
            switch locale {
            case .ru:
                base = maneuver.roundaboutExitCount > 0
                    ? "Через 150 метров на кольце \(maneuver.roundaboutExitCount)-й съезд"
                    : "Через 150 метров въезд на кольцо"
            case .en:
                base = maneuver.roundaboutExitCount > 0
                    ? "In 150 meters, take exit \(maneuver.roundaboutExitCount) at the roundabout"
                    : "In 150 meters, enter the roundabout"
            }
        } else {
            base = formatPreTurn(maneuver.type)
        }
        if let street = maneuver.streetName, !street.isEmpty, maneuver.type != .arriveGoal {
            return locale == .ru ? "\(base) на \(street)" : "\(base) onto \(street)"
        }
        return base
    }

    private func formatTurnNow(_ maneuver: RouteManeuver) -> String {
        let base: String
        if maneuver.roundaboutExitCount > 0 || maneuver.odinType == .roundaboutEnter {
            switch locale {
            case .ru:
                base = maneuver.roundaboutExitCount > 0
                    ? "На кольце \(maneuver.roundaboutExitCount)-й съезд"
                    : "Въезжайте на кольцо"
            case .en:
                base = maneuver.roundaboutExitCount > 0
                    ? "Take exit \(maneuver.roundaboutExitCount) at the roundabout"
                    : "Enter the roundabout"
            }
        } else {
            base = formatTurnNow(maneuver.type)
        }
        if let street = maneuver.streetName, !street.isEmpty, maneuver.type != .arriveGoal {
            return locale == .ru ? "\(base) на \(street)" : "\(base) onto \(street)"
        }
        return base
    }

    private func formatPreTurn(_ type: RouteManeuverType) -> String {
        switch locale {
        case .ru:
            switch type {
            case .turnLeft: return "Через 150 метров поверните налево"
            case .turnRight: return "Через 150 метров поверните направо"
            case .keepLeft: return "Через 150 метров держитесь левее"
            case .keepRight: return "Через 150 метров держитесь правее"
            case .uTurn: return "Через 150 метров выполните разворот"
            case .arriveGoal: return "Через 150 метров финиш маршрута"
            }
        case .en:
            switch type {
            case .turnLeft: return "In 150 meters, turn left"
            case .turnRight: return "In 150 meters, turn right"
            case .keepLeft: return "In 150 meters, keep left"
            case .keepRight: return "In 150 meters, keep right"
            case .uTurn: return "In 150 meters, make a U-turn"
            case .arriveGoal: return "In 150 meters, arrive at destination"
            }
        }
    }

    private func formatTurnNow(_ type: RouteManeuverType) -> String {
        switch locale {
        case .ru:
            switch type {
            case .turnLeft: return "Поверните налево"
            case .turnRight: return "Поверните направо"
            case .keepLeft: return "Держитесь левее"
            case .keepRight: return "Держитесь правее"
            case .uTurn: return "Выполните разворот"
            case .arriveGoal: return "Вы прибыли к финишу маршрута"
            }
        case .en:
            switch type {
            case .turnLeft: return "Turn left now"
            case .turnRight: return "Turn right now"
            case .keepLeft: return "Keep left"
            case .keepRight: return "Keep right"
            case .uTurn: return "Make a U-turn now"
            case .arriveGoal: return "You have arrived at your destination"
            }
        }
    }

    private func formatHexMilestone(_ milestone: Int) -> String {
        switch locale {
        case .ru: return "Открыто \(Self.formatRussianNewHexes(milestone))"
        case .en: return "Unlocked \(Self.formatEnglishNewHexes(milestone))"
        }
    }

    public static func russianUnlockedVerb(_ count: Int) -> String {
        let safe = max(0, count)
        return (safe % 10 == 1 && safe % 100 != 11) ? "Открыт" : "Открыто"
    }

    public static func formatRussianNewHexes(_ count: Int) -> String {
        let safe = max(0, count)
        let mod100 = safe % 100
        let mod10 = safe % 10
        let phrase: String
        if (11...14).contains(mod100) {
            phrase = "новых гексов"
        } else if mod10 == 1 {
            phrase = "новый гекс"
        } else if (2...4).contains(mod10) {
            phrase = "новых гекса"
        } else {
            phrase = "новых гексов"
        }
        return "\(safe) \(phrase)"
    }

    public static func formatEnglishNewHexes(_ count: Int) -> String {
        let safe = max(0, count)
        let noun = safe == 1 ? "new hex" : "new hexes"
        return "\(safe) \(noun)"
    }

    private static func formatOneDecimal(_ value: Double, decimalSeparator: String) -> String {
        let clamped = min(max(value, 0.0), 999_999.9)
        let tenths = max(0, Int64((clamped * 10.0).rounded()))
        let whole = tenths / 10
        let frac = tenths % 10
        return "\(whole)\(decimalSeparator)\(frac)"
    }
}

public protocol AudioDuckingSessionControlling: AnyObject, Sendable {
    func activateForVoiceDucking() -> Bool
    func deactivateAndNotifyOthers()
}

public struct OfflineSpeechRequest: Sendable, Equatable {
    public let id: UInt64
    public let text: String
    public let languageCode: String
    public let interruptCurrent: Bool

    public init(id: UInt64, text: String, languageCode: String, interruptCurrent: Bool) {
        self.id = id
        self.text = text
        self.languageCode = languageCode
        self.interruptCurrent = interruptCurrent
    }
}

public protocol OfflineVoiceSpeakingDelegate: AnyObject, Sendable {
    func offlineVoiceSpeaker(didFinishUtteranceId id: UInt64)
    func offlineVoiceSpeaker(didCancelUtteranceId id: UInt64)
}

public protocol OfflineVoiceSpeaking: AnyObject, Sendable {
    var delegate: (any OfflineVoiceSpeakingDelegate)? { get set }
    func speak(_ request: OfflineSpeechRequest) -> Bool
    func stopImmediately()
}

public protocol RideVoiceAnnouncing: AnyObject, Sendable {
    func speak(_ utterance: RideVoiceUtterance, locale: VoiceLocale)
    func stopAndDeactivateSession()
}

public final class NoOpIosVoiceAnnouncer: RideVoiceAnnouncing, @unchecked Sendable {
    public init() {}
    public func speak(_ utterance: RideVoiceUtterance, locale: VoiceLocale) {}
    public func stopAndDeactivateSession() {}
}

public final class LiveIosAudioDuckingSessionController: AudioDuckingSessionControlling, @unchecked Sendable {
    private let lock = NSLock()
    private var isActive = false

    public init() {}

    public func activateForVoiceDucking() -> Bool {
        lock.withLock {
            if isActive { return true }
            #if os(iOS)
            let session = AVAudioSession.sharedInstance()
            do {
                // INVARIANT: v1.2-F — transient voicePrompt ducking only; deactivated immediately in didFinish/didCancel.
                try session.setCategory(
                    .playback,
                    mode: .voicePrompt,
                    options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers]
                )
                try session.setActive(true)
                isActive = true
                return true
            } catch {
                return false
            }
            #else
            isActive = true
            return true
            #endif
        }
    }

    public func deactivateAndNotifyOthers() {
        lock.withLock {
            guard isActive else { return }
            isActive = false
            #if os(iOS)
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
            #endif
        }
    }
}

#if canImport(AVFoundation)
public final class LiveAVSpeechOfflineSpeaker: NSObject, OfflineVoiceSpeaking, AVSpeechSynthesizerDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private let synthesizer = AVSpeechSynthesizer()
    private var utteranceIds: [ObjectIdentifier: UInt64] = [:]
    private weak var _delegate: (any OfflineVoiceSpeakingDelegate)?

    public var delegate: (any OfflineVoiceSpeakingDelegate)? {
        get { lock.withLock { _delegate } }
        set { lock.withLock { _delegate = newValue } }
    }

    private let installedRussianOnly: Bool

    public override convenience init() {
        self.init(installedRussianOnly: false)
    }

    init(installedRussianOnly: Bool) {
        self.installedRussianOnly = installedRussianOnly
        super.init()
        synthesizer.delegate = self
        #if os(iOS)
        if installedRussianOnly { synthesizer.usesApplicationAudioSession = true }
        #endif
    }

    static func installedRussianVoice() -> AVSpeechSynthesisVoice? {
        let voices = AVSpeechSynthesisVoice.speechVoices()
        let candidates = voices.map {
            IosGuidanceVoice(identifier: $0.identifier, language: $0.language, compact: $0.quality == .default)
        }
        let selected = IosGuidanceVoice.installedRussian(in: candidates) { identifier in
            guard let voice = AVSpeechSynthesisVoice(identifier: identifier) else { return nil }
            return IosGuidanceVoice(identifier: voice.identifier, language: voice.language, compact: voice.quality == .default)
        }
        guard let selected, let voice = AVSpeechSynthesisVoice(identifier: selected.identifier),
              voice.identifier == selected.identifier, voice.quality == .default,
              voice.language.caseInsensitiveCompare("ru-RU") == .orderedSame else { return nil }
        return voice
    }

    public func speak(_ request: OfflineSpeechRequest) -> Bool {
        let voice: AVSpeechSynthesisVoice?
        if installedRussianOnly {
            guard request.languageCode == "ru-RU", let localVoice = Self.installedRussianVoice() else { return false }
            voice = localVoice
        } else {
            voice = AVSpeechSynthesisVoice.speechVoices()
                .first(where: { $0.language.lowercased() == request.languageCode.lowercased() })
                ?? AVSpeechSynthesisVoice(language: request.languageCode)
        }
        if request.interruptCurrent {
            synthesizer.stopSpeaking(at: .immediate)
        }
        let utterance = AVSpeechUtterance(string: request.text)
        utterance.voice = voice
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate

        lock.withLock {
            utteranceIds[ObjectIdentifier(utterance)] = request.id
        }
        synthesizer.speak(utterance)
        return true
    }

    public func stopImmediately() {
        synthesizer.stopSpeaking(at: .immediate)
    }

    public func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        let (finishedId, targetDelegate): (UInt64?, (any OfflineVoiceSpeakingDelegate)?) = lock.withLock {
            (utteranceIds.removeValue(forKey: ObjectIdentifier(utterance)), _delegate)
        }
        if let finishedId {
            targetDelegate?.offlineVoiceSpeaker(didFinishUtteranceId: finishedId)
        }
    }

    public func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didCancel utterance: AVSpeechUtterance) {
        let (cancelledId, targetDelegate): (UInt64?, (any OfflineVoiceSpeakingDelegate)?) = lock.withLock {
            (utteranceIds.removeValue(forKey: ObjectIdentifier(utterance)), _delegate)
        }
        if let cancelledId {
            targetDelegate?.offlineVoiceSpeaker(didCancelUtteranceId: cancelledId)
        }
    }
}
#endif

public final class IosOfflineVoiceAnnouncer: RideVoiceAnnouncing, OfflineVoiceSpeakingDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private let speaker: any OfflineVoiceSpeaking
    private let audioSession: any AudioDuckingSessionControlling
    private var inFlightIds = Set<UInt64>()
    private var nextId: UInt64 = 0
    private var completions: [UInt64: @Sendable (Bool) -> Void] = [:]
    private var isSessionActive = false

    public init(
        speaker: any OfflineVoiceSpeaking,
        audioSession: any AudioDuckingSessionControlling
    ) {
        self.speaker = speaker
        self.audioSession = audioSession
        self.speaker.delegate = self
    }

    #if canImport(AVFoundation)
    public convenience init() {
        self.init(
            speaker: LiveAVSpeechOfflineSpeaker(),
            audioSession: LiveIosAudioDuckingSessionController()
        )
    }
    #endif

    public func speak(_ utterance: RideVoiceUtterance, locale: VoiceLocale) {
        submit(utterance, locale: locale, completion: nil)
    }

    func speak(
        _ utterance: RideVoiceUtterance,
        locale: VoiceLocale,
        completion: @escaping @Sendable (Bool) -> Void
    ) {
        submit(utterance, locale: locale, completion: completion)
    }

    private func submit(
        _ utterance: RideVoiceUtterance,
        locale: VoiceLocale,
        completion: (@Sendable (Bool) -> Void)?
    ) {
        let text = utterance.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else {
            completion?(false)
            return
        }

        let (request, cancelled): (OfflineSpeechRequest?, [@Sendable (Bool) -> Void]) = lock.withLock {
            if !isSessionActive {
                guard audioSession.activateForVoiceDucking() else { return (nil, []) }
                isSessionActive = true
            }
            nextId &+= 1
            let id = nextId
            let cancelled: [@Sendable (Bool) -> Void]
            if utterance.interruptCurrent {
                // Register the replacement before stopSpeaking can deliver didCancel for the previous utterance.
                cancelled = Array(completions.values)
                completions.removeAll()
                inFlightIds.removeAll()
            } else {
                cancelled = []
            }
            inFlightIds.insert(id)
            completions[id] = completion
            return (OfflineSpeechRequest(
                id: id,
                text: text,
                languageCode: locale.bcp47Tag,
                interruptCurrent: utterance.interruptCurrent
            ), cancelled)
        }
        cancelled.forEach { $0(false) }
        guard let request else {
            completion?(false)
            return
        }
        if !speaker.speak(request) {
            completeUtterance(id: request.id, success: false)
        }
    }

    public func offlineVoiceSpeaker(didFinishUtteranceId id: UInt64) {
        completeUtterance(id: id, success: true)
    }

    public func offlineVoiceSpeaker(didCancelUtteranceId id: UInt64) {
        completeUtterance(id: id, success: false)
    }

    public func stopAndDeactivateSession() {
        let cancelled = lock.withLock {
            inFlightIds.removeAll()
            let cancelled = Array(completions.values)
            completions.removeAll()
            return cancelled
        }
        speaker.stopImmediately()
        lock.withLock {
            if inFlightIds.isEmpty && isSessionActive {
                isSessionActive = false
                audioSession.deactivateAndNotifyOthers()
            }
        }
        cancelled.forEach { $0(false) }
    }

    private func completeUtterance(id: UInt64, success: Bool) {
        let completion: (@Sendable (Bool) -> Void)? = lock.withLock {
            guard inFlightIds.remove(id) != nil else { return nil }
            if inFlightIds.isEmpty && isSessionActive {
                isSessionActive = false
                audioSession.deactivateAndNotifyOthers()
            }
            return completions.removeValue(forKey: id)
        }
        completion?(success)
    }
}

public final class IosRideVoiceGuidanceController: @unchecked Sendable {
    private let lock = NSLock()
    private var announcer: any RideVoiceAnnouncing
    private let localeProvider: @Sendable () -> VoiceLocale
    private let cueEngine: RideVoiceCueEngine

    private var isVoiceEnabled: Bool
    private var plannedRoutePoints: [RedactedGeoPoint] = []
    private var maneuvers: [RouteManeuver] = []
    private var previousAlongRouteMeters: Double?
    private var lastProgress: RouteProgress?

    public init(
        announcer: any RideVoiceAnnouncing = NoOpIosVoiceAnnouncer(),
        isVoiceEnabled: Bool = true,
        localeProvider: @escaping @Sendable () -> VoiceLocale = { VoiceLocale.currentSystemDefault() }
    ) {
        self.announcer = announcer
        self.isVoiceEnabled = isVoiceEnabled
        self.localeProvider = localeProvider
        self.cueEngine = RideVoiceCueEngine(locale: localeProvider())
    }

    public func replaceAnnouncer(_ newAnnouncer: any RideVoiceAnnouncing) {
        let oldAnnouncer: any RideVoiceAnnouncing = lock.withLock {
            let old = announcer
            announcer = newAnnouncer
            return old
        }
        oldAnnouncer.stopAndDeactivateSession()
    }

    public func setVoiceEnabled(_ enabled: Bool) {
        let targetAnnouncer: (any RideVoiceAnnouncing)? = lock.withLock {
            isVoiceEnabled = enabled
            return enabled ? nil : announcer
        }
        targetAnnouncer?.stopAndDeactivateSession()
    }

    public func updatePlannedRoute(_ points: [RedactedGeoPoint], odinManeuvers: [NativeOdinManeuver] = []) {
        lock.withLock {
            let nextManeuvers: [RouteManeuver]
            if !odinManeuvers.isEmpty {
                let extracted = RouteManeuverExtractor.extractFromOdin(odinManeuvers, routePoints: points)
                nextManeuvers = extracted.isEmpty ? RouteManeuverExtractor.extractFromPoints(points) : extracted
            } else {
                nextManeuvers = points.count >= 2 ? RouteManeuverExtractor.extractFromPoints(points) : []
            }
            guard points != plannedRoutePoints || nextManeuvers != maneuvers else { return }
            plannedRoutePoints = points
            maneuvers = nextManeuvers
            previousAlongRouteMeters = nil
            lastProgress = nil
        }
    }

    public func onRouteRerouted() {
        let payload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)? = lock.withLock {
            let locale = localeProvider()
            cueEngine.locale = locale
            cueEngine.reset()
            previousAlongRouteMeters = nil
            lastProgress = nil
            guard isVoiceEnabled else { return nil }
            return (announcer, cueEngine.onRerouted(), locale)
        }
        payload?.0.speak(payload!.1, locale: payload!.2)
    }

    public func onRideStarted() {
        let payload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)? = lock.withLock {
            let locale = localeProvider()
            cueEngine.locale = locale
            cueEngine.reset()
            previousAlongRouteMeters = nil
            lastProgress = nil
            guard isVoiceEnabled else { return nil }
            return (announcer, cueEngine.onRideStarted(), locale)
        }
        payload?.0.speak(payload!.1, locale: payload!.2)
    }

    public func onRidePaused() {
        let payload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)? = lock.withLock {
            let locale = localeProvider()
            cueEngine.locale = locale
            guard isVoiceEnabled else { return nil }
            return (announcer, cueEngine.onRidePaused(), locale)
        }
        payload?.0.speak(payload!.1, locale: payload!.2)
    }

    public func onRideResumed() {
        let payload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)? = lock.withLock {
            let locale = localeProvider()
            cueEngine.locale = locale
            guard isVoiceEnabled else { return nil }
            return (announcer, cueEngine.onRideResumed(), locale)
        }
        payload?.0.speak(payload!.1, locale: payload!.2)
    }

    public func onRideFinished(distanceMeters: Double, newHexCount: Int) {
        let payload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)? = lock.withLock {
            let locale = localeProvider()
            cueEngine.locale = locale
            previousAlongRouteMeters = nil
            lastProgress = nil
            guard isVoiceEnabled else { return nil }
            return (
                announcer,
                cueEngine.onRideFinished(distanceKm: distanceMeters / 1_000.0, newHexCount: newHexCount),
                locale
            )
        }
        payload?.0.speak(payload!.1, locale: payload!.2)
    }

    public func onRideDiscarded() {
        let targetAnnouncer: any RideVoiceAnnouncing = lock.withLock {
            cueEngine.reset()
            previousAlongRouteMeters = nil
            lastProgress = nil
            return announcer
        }
        targetAnnouncer.stopAndDeactivateSession()
    }

    public func currentRouteProgress(for location: RedactedGeoPoint?) -> RouteProgress? {
        lock.withLock {
            guard plannedRoutePoints.count >= 2 else { return nil }
            let anchor = location ?? plannedRoutePoints[0]
            return RouteManeuverExtractor.computeProgress(
                location: anchor,
                routePoints: plannedRoutePoints,
                maneuvers: maneuvers,
                previousAlongRouteMeters: previousAlongRouteMeters
            )
        }
    }

    @discardableResult
    public func evaluateLiveFix(
        location: RedactedGeoPoint?,
        newHexCount: Int,
        nowMs: Int64
    ) -> RouteProgress? {
        let result: (RouteProgress?, (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)?) = lock.withLock {
            let progress: RouteProgress?
            if let location, plannedRoutePoints.count >= 2 {
                progress = RouteManeuverExtractor.computeProgress(
                    location: location,
                    routePoints: plannedRoutePoints,
                    maneuvers: maneuvers,
                    previousAlongRouteMeters: previousAlongRouteMeters
                )
                if let progress {
                    previousAlongRouteMeters = progress.alongRouteMeters
                    lastProgress = progress
                }
            } else {
                progress = lastProgress
            }

            let locale = localeProvider()
            cueEngine.locale = locale
            let utterance = cueEngine.evaluateTick(
                alongRouteMeters: progress?.alongRouteMeters ?? .nan,
                crossTrackMeters: progress?.crossTrackMeters ?? .nan,
                maneuvers: progress != nil ? maneuvers : [],
                newHexCount: newHexCount,
                nowMs: nowMs
            )
            let speechPayload: (any RideVoiceAnnouncing, RideVoiceUtterance, VoiceLocale)?
            if let utterance, isVoiceEnabled {
                speechPayload = (announcer, utterance, locale)
            } else {
                speechPayload = nil
            }
            return (progress, speechPayload)
        }

        if let speech = result.1 {
            speech.0.speak(speech.1, locale: speech.2)
        }
        return result.0
    }
}
