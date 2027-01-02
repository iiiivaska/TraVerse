import Foundation
import MapFogEngine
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

// MARK: - v1.3-K Atlas Time-Lapse Engine (Mirror of KMP AtlasTimeLapseEngine with Apple 5.1.3 Isolation)

public enum TimeLapseScope: String, CaseIterable, Codable, Identifiable, Sendable, Equatable, Hashable {
    case personalAllSources = "PERSONAL_ALL_SOURCES"
    case shareSafeNonHealthKit = "SHARE_SAFE_NON_HEALTHKIT"

    public var id: String { rawValue }

    public var labelRu: String {
        switch self {
        case .personalAllSources: return "Личный"
        case .shareSafeNonHealthKit: return "Для открытки"
        }
    }
}

public enum TimeLapsePeriodFilter: String, CaseIterable, Codable, Identifiable, Sendable, Equatable, Hashable {
    case last30Days = "LAST_30_DAYS"
    case season = "SEASON"
    case year = "YEAR"
    case allTime = "ALL_TIME"

    public var id: String { rawValue }

    public var labelRu: String {
        switch self {
        case .last30Days: return "30 дн"
        case .season: return "Сезон"
        case .year: return "Год"
        case .allTime: return "Всё время"
        }
    }

    public func cutoffEpochMs(nowEpochMs: Int64) -> Int64? {
        let dayMs: Int64 = 86_400_000
        let safeNow = max(0, nowEpochMs)
        switch self {
        case .allTime:
            return nil
        case .last30Days:
            return max(0, safeNow - 30 * dayMs)
        case .year:
            guard safeNow > 0 else { return nil }
            let (year, _, _) = Self.civilFromEpochDays(Self.floorDiv(safeNow, dayMs))
            return Self.epochDaysFromCivil(year: year, month: 1, day: 1) * dayMs
        case .season:
            guard safeNow > 0 else { return nil }
            let (year, month, _) = Self.civilFromEpochDays(Self.floorDiv(safeNow, dayMs))
            let (seasonYear, seasonMonth): (Int, Int) = {
                switch month {
                case 3...5: return (year, 3)
                case 6...8: return (year, 6)
                case 9...11: return (year, 9)
                case 12: return (year, 12)
                default: return (year - 1, 12)
                }
            }()
            return Self.epochDaysFromCivil(year: seasonYear, month: seasonMonth, day: 1) * dayMs
        }
    }

    private static func floorDiv(_ a: Int64, _ b: Int64) -> Int64 {
        let q = a / b
        return ((a ^ b) < 0 && q * b != a) ? (q - 1) : q
    }

    private static func civilFromEpochDays(_ zDays: Int64) -> (Int, Int, Int) {
        let z = zDays + 719_468
        let era = z >= 0 ? (z / 146_097) : ((z - 146_096) / 146_097)
        let doe = z - era * 146_097
        let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        let y = yoe + era * 400
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        let mp = (5 * doy + 2) / 153
        let day = Int(doy - (153 * mp + 2) / 5 + 1)
        let month = Int(mp + (mp < 10 ? 3 : -9))
        let year = Int(y + (month <= 2 ? 1 : 0))
        return (year, month, day)
    }

    private static func epochDaysFromCivil(year: Int, month: Int, day: Int) -> Int64 {
        let y = Int64(year) - (month <= 2 ? 1 : 0)
        let era = y >= 0 ? (y / 400) : ((y - 399) / 400)
        let yoe = y - era * 400
        let m = Int64(month)
        let doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + Int64(day) - 1
        let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }
}

public enum TimeLapsePlaybackSpeed: String, CaseIterable, Codable, Identifiable, Sendable, Equatable, Hashable {
    case normal1x = "1X"
    case fast2x = "2X"

    public var id: String { rawValue }

    public var multiplier: Double {
        switch self {
        case .normal1x: return 1.0
        case .fast2x: return 2.0
        }
    }

    public var targetDurationSeconds: Int {
        switch self {
        case .normal1x: return 10
        case .fast2x: return 5
        }
    }

    public var chipLabelRu: String {
        switch self {
        case .normal1x: return "1×"
        case .fast2x: return "2×"
        }
    }

    public var nextSpeed: TimeLapsePlaybackSpeed {
        self == .normal1x ? .fast2x : .normal1x
    }
}

public struct AtlasTimeLapseKeyframe: Equatable, Hashable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let index: Int
    public let epochMs: Int64
    public let endExclusiveCellIndex: Int
    public let cumulativeHexCount: Int
    public let deltaHexCount: Int
    public let cumulativeRideCount: Int
    public let cumulativeDistanceMeters: Double
    public let cumulativeDistanceKm: Double
    public let dateLabelRu: String

    public var description: String { "AtlasTimeLapseKeyframe(<redacted>)" }
    public var debugDescription: String { "AtlasTimeLapseKeyframe(<redacted>)" }

    public init(
        index: Int,
        epochMs: Int64,
        endExclusiveCellIndex: Int,
        cumulativeHexCount: Int,
        deltaHexCount: Int,
        cumulativeRideCount: Int,
        cumulativeDistanceMeters: Double,
        cumulativeDistanceKm: Double,
        dateLabelRu: String
    ) {
        self.index = max(0, index)
        self.epochMs = max(0, epochMs)
        self.endExclusiveCellIndex = max(0, endExclusiveCellIndex)
        self.cumulativeHexCount = max(0, cumulativeHexCount)
        self.deltaHexCount = max(0, deltaHexCount)
        self.cumulativeRideCount = max(0, cumulativeRideCount)
        self.cumulativeDistanceMeters = cumulativeDistanceMeters.isFinite ? max(0.0, cumulativeDistanceMeters) : 0.0
        self.cumulativeDistanceKm = cumulativeDistanceKm.isFinite ? max(0.0, cumulativeDistanceKm) : 0.0
        self.dateLabelRu = dateLabelRu
    }
}

public struct AtlasTimeLapseTimeline: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public let scope: TimeLapseScope
    public let privacyZonesMasked: Bool
    public let sortedHexes: [PersistedTimedHexUnlock]
    public let preResolvedFogCells: [FogCellInput]
    public let keyframeFogCellEndIndices: [Int]
    public let keyframes: [AtlasTimeLapseKeyframe]
    public let growthCurveNormalized: [Double]
    public let totalHexCount: Int
    public let totalRideCount: Int
    public let totalDistanceKm: Double
    public let excludedHealthKitHexCount: Int
    public let excludedHealthKitRideCount: Int
    public let maskedPrivacyZoneHexCount: Int

    public var isEmpty: Bool { sortedHexes.isEmpty && keyframes.isEmpty }
    public var description: String { "AtlasTimeLapseTimeline(<redacted>)" }
    public var debugDescription: String { "AtlasTimeLapseTimeline(<redacted>)" }

    public init(
        scope: TimeLapseScope,
        privacyZonesMasked: Bool,
        sortedHexes: [PersistedTimedHexUnlock],
        preResolvedFogCells: [FogCellInput] = [],
        keyframeFogCellEndIndices: [Int] = [],
        keyframes: [AtlasTimeLapseKeyframe],
        growthCurveNormalized: [Double],
        totalHexCount: Int,
        totalRideCount: Int,
        totalDistanceKm: Double,
        excludedHealthKitHexCount: Int,
        excludedHealthKitRideCount: Int,
        maskedPrivacyZoneHexCount: Int
    ) {
        self.scope = scope
        self.privacyZonesMasked = privacyZonesMasked
        self.sortedHexes = sortedHexes
        self.preResolvedFogCells = preResolvedFogCells
        self.keyframeFogCellEndIndices = keyframeFogCellEndIndices
        self.keyframes = keyframes
        self.growthCurveNormalized = growthCurveNormalized
        self.totalHexCount = totalHexCount
        self.totalRideCount = totalRideCount
        self.totalDistanceKm = totalDistanceKm
        self.excludedHealthKitHexCount = excludedHealthKitHexCount
        self.excludedHealthKitRideCount = excludedHealthKitRideCount
        self.maskedPrivacyZoneHexCount = maskedPrivacyZoneHexCount
    }

    public static let empty = AtlasTimeLapseTimeline(
        scope: .personalAllSources,
        privacyZonesMasked: true,
        sortedHexes: [],
        preResolvedFogCells: [],
        keyframeFogCellEndIndices: [],
        keyframes: [],
        growthCurveNormalized: [],
        totalHexCount: 0,
        totalRideCount: 0,
        totalDistanceKm: 0.0,
        excludedHealthKitHexCount: 0,
        excludedHealthKitRideCount: 0,
        maskedPrivacyZoneHexCount: 0
    )

    // O(1) zero-copy prefix slice of unlocked cells up to keyframeIndex.
    public func hexesAtKeyframe(_ keyframeIndex: Int) -> ArraySlice<PersistedTimedHexUnlock> {
        guard !keyframes.isEmpty, !sortedHexes.isEmpty else { return [] }
        let clamped = min(max(keyframeIndex, 0), keyframes.count - 1)
        let endExclusive = min(max(keyframes[clamped].endExclusiveCellIndex, 0), sortedHexes.count)
        return sortedHexes[0..<endExclusive]
    }

    // O(1) zero-copy prefix slice of pre-resolved FogCellInput with real H3 cell IDs (zero MainActor H3 work per tick).
    public func fogCellsAtKeyframe(_ keyframeIndex: Int) -> ArraySlice<FogCellInput> {
        guard !keyframes.isEmpty, !preResolvedFogCells.isEmpty else { return [] }
        let clamped = min(max(keyframeIndex, 0), keyframes.count - 1)
        let rawEnd: Int
        if clamped < keyframeFogCellEndIndices.count {
            rawEnd = keyframeFogCellEndIndices[clamped]
        } else {
            rawEnd = keyframes[clamped].endExclusiveCellIndex
        }
        let endExclusive = min(max(rawEnd, 0), preResolvedFogCells.count)
        return preResolvedFogCells[0..<endExclusive]
    }

    public func keyframeAtProgress(_ progress: Double) -> AtlasTimeLapseKeyframe? {
        guard !keyframes.isEmpty else { return nil }
        let safeProgress = progress.isFinite ? min(max(progress, 0.0), 1.0) : 0.0
        let idx = min(max(Int((safeProgress * Double(keyframes.count - 1)).rounded()), 0), keyframes.count - 1)
        return keyframes[idx]
    }

    public func initialKeyframeIndex(reduceMotion: Bool) -> Int {
        guard !keyframes.isEmpty else { return 0 }
        return reduceMotion ? (keyframes.count - 1) : 0
    }

    public func shouldAutoPlayOnOpen(reduceMotion: Bool) -> Bool {
        !reduceMotion && keyframes.count > 1
    }

    public func playbackFps(reduceMotion: Bool) -> Int {
        reduceMotion ? AtlasTimeLapseEngine.reduceMotionFps : AtlasTimeLapseEngine.smoothFps
    }
}

public enum AtlasTimeLapseEngine {
    public static let maxKeyframes: Int = 180
    public static let growthCurvePoints: Int = 48
    public static let smoothFps: Int = 15
    public static let reduceMotionFps: Int = 2
    public static let privacyExtraTrimMinMeters: Double = 50.0
    public static let privacyExtraTrimMaxMeters: Double = 150.0

    private static let millisPerDay: Int64 = 86_400_000
    private static let millisPerWeek: Int64 = 7 * 86_400_000
    private static let metersPerDegLat: Double = 111_320.0
    private static let russianMonthsShort: [String] = [
        "янв", "фев", "мар", "апр", "май", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек",
    ]

    private struct EffectivePrivacyMask {
        let centerLatDeg: Double
        let centerLonDeg: Double
        let radiusMeters: Double
        let minLat: Double
        let maxLat: Double
        let minLon: Double
        let maxLon: Double
    }

    private struct KeyframeBucket {
        let epochMs: Int64
        let rideCount: Int
        let distanceMeters: Double
    }

    public static func buildTimeline(
        unlockedHexes: [PersistedTimedHexUnlock],
        rideSummaries: [PersistedRideSummary],
        scope: TimeLapseScope = .personalAllSources,
        periodFilter: TimeLapsePeriodFilter = .allTime,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0),
        activePrivacyZones: [PersistedPrivacyZone] = [],
        maskPrivacyZones: Bool = true,
        hexCenterResolver: ((UInt64) -> RedactedGeoPoint?)? = nil,
        privacyTrimSeed: UInt64 = 0,
        forExternalShare: Bool = false,
        allowOnDeviceHealthVisualExport: Bool = false,
        focusRide: PersistedRideDetail? = nil,
        hasFocusTrackVertices: Bool = false
    ) -> AtlasTimeLapseTimeline {
        // INVARIANT: Apple 5.1.3 & ADR-003 §2.5 — external share ALWAYS enforces PrivacyZone masking, and enforces
        // shareSafeNonHealthKit unless allowOnDeviceHealthVisualExport == true after explicit user opt-in (zero biometrics).
        let effectiveScope: TimeLapseScope = (forExternalShare && !allowOnDeviceHealthVisualExport)
            ? .shareSafeNonHealthKit
            : scope
        let effectiveMaskPrivacy = maskPrivacyZones || forExternalShare
        let activeZones = effectiveMaskPrivacy ? activePrivacyZones.filter(\.active) : []
        let cutoffMs = periodFilter.cutoffEpochMs(nowEpochMs: nowEpochMs)

        let privacyMasks: [EffectivePrivacyMask]
        if !activeZones.isEmpty {
            let deterministicFrac = deterministicUnitFraction(seed: privacyTrimSeed)
            let extraTrim = privacyExtraTrimMinMeters
                + deterministicFrac * (privacyExtraTrimMaxMeters - privacyExtraTrimMinMeters)
            privacyMasks = activeZones.map { zone in
                let effectiveRadius = zone.radiusMeters + extraTrim
                let latPad = effectiveRadius / metersPerDegLat
                let cosLat = max(cos(zone.effectiveCenterLatDeg * .pi / 180.0), 0.01)
                let lonPad = effectiveRadius / (metersPerDegLat * cosLat)
                return EffectivePrivacyMask(
                    centerLatDeg: zone.effectiveCenterLatDeg,
                    centerLonDeg: zone.effectiveCenterLonDeg,
                    radiusMeters: effectiveRadius,
                    minLat: zone.effectiveCenterLatDeg - latPad,
                    maxLat: zone.effectiveCenterLatDeg + latPad,
                    minLon: zone.effectiveCenterLonDeg - lonPad,
                    maxLon: zone.effectiveCenterLonDeg + lonPad
                )
            }
        } else {
            privacyMasks = []
        }

        // When launched from RideDetailView for a specific ride, prioritize animating that focused ride cleanly.
        let effectiveFocusRide: PersistedRideDetail? = {
            guard !forExternalShare, let focusRide else { return nil }
            let isHkOrNonShareable = focusRide.provenance.sourceProvider.isHealthKit
                || !focusRide.provenance.socialVisibilityEligible
            if effectiveScope == .shareSafeNonHealthKit && isHkOrNonShareable {
                return nil
            }
            return focusRide
        }()

        let inputHexes: [PersistedTimedHexUnlock]
        let inputRides: [PersistedRideSummary]
        if let focus = effectiveFocusRide {
            let focusHexSet = Set(focus.unlockedHexIds)
            var matched = unlockedHexes.filter { focusHexSet.contains($0.hexId) }
            let matchedIds = Set(matched.map(\.hexId))
            let defaultEligible = !focus.provenance.sourceProvider.isHealthKit && focus.provenance.socialVisibilityEligible
            for missingId in focus.unlockedHexIds where !matchedIds.contains(missingId) {
                matched.append(
                    PersistedTimedHexUnlock(
                        hexId: missingId,
                        unlockedAtMs: focus.startedAtMs,
                        isSocialAndBackupEligible: defaultEligible
                    )
                )
            }
            inputHexes = matched
            if let existingSummary = rideSummaries.first(where: { $0.id == focus.id }) {
                inputRides = [existingSummary]
            } else {
                inputRides = [
                    PersistedRideSummary(
                        id: focus.id,
                        riderId: focus.riderId,
                        bikeId: focus.bikeId,
                        questId: focus.questId,
                        title: focus.title,
                        startedAtMs: focus.startedAtMs,
                        endedAtMs: focus.endedAtMs,
                        distanceMeters: focus.distanceMeters,
                        unlockedHexCount: focus.unlockedHexIds.count,
                        provenance: focus.provenance
                    ),
                ]
            }
        } else {
            inputHexes = unlockedHexes
            inputRides = rideSummaries
        }

        var excludedHkHexCount = 0
        var maskedPrivacyCount = 0
        var earliestByHex: [UInt64: Int] = [:]
        earliestByHex.reserveCapacity(inputHexes.count)
        var survivingHexes: [PersistedTimedHexUnlock] = []
        survivingHexes.reserveCapacity(inputHexes.count)
        var resolvedCenterByHexId: [UInt64: RedactedGeoPoint] = [:]
        resolvedCenterByHexId.reserveCapacity(inputHexes.count)

        let resolveCenter: (UInt64) -> RedactedGeoPoint? = { hexId in
            if let cached = resolvedCenterByHexId[hexId] {
                return cached
            }
            if let center = hexCenterResolver?(hexId) ?? H3CellGeometry.cellToLatLng(hexId) {
                resolvedCenterByHexId[hexId] = center
                return center
            }
            return nil
        }

        for hex in inputHexes {
            if effectiveScope == .shareSafeNonHealthKit && !hex.isSocialAndBackupEligible {
                excludedHkHexCount += 1
                continue
            }
            if let cutoffMs, hex.unlockedAtMs > 0, hex.unlockedAtMs < cutoffMs {
                continue
            }
            if !privacyMasks.isEmpty {
                guard let center = hexCenterResolver?(hex.hexId),
                      !isMaskedByAnyZone(center, masks: privacyMasks) else {
                    maskedPrivacyCount += 1
                    continue
                }
                resolvedCenterByHexId[hex.hexId] = center
            }
            if let existingIdx = earliestByHex[hex.hexId] {
                if hex.unlockedAtMs < survivingHexes[existingIdx].unlockedAtMs {
                    survivingHexes[existingIdx] = hex
                }
            } else {
                earliestByHex[hex.hexId] = survivingHexes.count
                survivingHexes.append(hex)
            }
        }

        // O(N log N) deterministic chronological sort.
        survivingHexes.sort()

        var excludedHkRideCount = 0
        var survivingRides: [PersistedRideSummary] = []
        survivingRides.reserveCapacity(inputRides.count)
        for ride in inputRides {
            let isHkOrNonShareable = ride.provenance.sourceProvider.isHealthKit
                || !ride.provenance.socialVisibilityEligible
            if effectiveScope == .shareSafeNonHealthKit && isHkOrNonShareable {
                excludedHkRideCount += 1
                continue
            }
            if let cutoffMs {
                let referenceMs = ride.startedAtMs > 0 ? ride.startedAtMs : ride.endedAtMs
                if referenceMs > 0 && referenceMs < cutoffMs {
                    continue
                }
            }
            survivingRides.append(ride)
        }
        survivingRides.sort { lhs, rhs in
            if lhs.endedAtMs != rhs.endedAtMs { return lhs.endedAtMs < rhs.endedAtMs }
            if lhs.startedAtMs != rhs.startedAtMs { return lhs.startedAtMs < rhs.startedAtMs }
            return lhs.id < rhs.id
        }

        let buckets = buildKeyframeBuckets(sortedRides: survivingRides, sortedHexes: survivingHexes)
        var keyframes = materializeKeyframes(buckets: buckets, sortedHexes: survivingHexes)
        let effectiveHasTrack = hasFocusTrackVertices || (effectiveFocusRide?.track?.segments.contains(where: { $0.points.count >= 2 }) == true)
        if keyframes.count == 1 && (survivingHexes.count >= 2 || effectiveHasTrack || survivingRides.count == 1) {
            keyframes = synthesizeSingleRideSubKeyframes(
                baseKeyframe: keyframes[0],
                singleRide: survivingRides.first,
                sortedHexes: survivingHexes,
                hasFocusTrackVertices: effectiveHasTrack
            )
        } else if keyframes.isEmpty && effectiveHasTrack && !survivingRides.isEmpty,
                  let focus = effectiveFocusRide,
                  survivingRides.contains(where: { $0.id == focus.id }) {
            let syntheticBase = AtlasTimeLapseKeyframe(
                index: 0,
                epochMs: focus.endedAtMs,
                endExclusiveCellIndex: 0,
                cumulativeHexCount: 0,
                deltaHexCount: 0,
                cumulativeRideCount: 1,
                cumulativeDistanceMeters: focus.distanceMeters,
                cumulativeDistanceKm: focus.distanceMeters / 1_000.0,
                dateLabelRu: formatUtcDateRu(epochMs: focus.endedAtMs)
            )
            keyframes = synthesizeSingleRideSubKeyframes(
                baseKeyframe: syntheticBase,
                singleRide: survivingRides.first,
                sortedHexes: [],
                hasFocusTrackVertices: true
            )
        }

        // Pre-resolve FogCellInput with real H3 cell IDs once off MainActor so playback ticks do zero H3 math.
        var preResolvedCells: [FogCellInput] = []
        preResolvedCells.reserveCapacity(survivingHexes.count)
        var hexPrefixToFogCount = [Int](repeating: 0, count: survivingHexes.count + 1)
        for (idx, item) in survivingHexes.enumerated() {
            if let center = resolveCenter(item.hexId) {
                preResolvedCells.append(
                    FogCellInput(
                        cellId: item.hexId,
                        parentBucketId: 0,
                        centerLat: center.latDeg,
                        centerLon: center.lonDeg
                    )
                )
            }
            hexPrefixToFogCount[idx + 1] = preResolvedCells.count
        }
        let keyframeFogEndIndices: [Int] = keyframes.map { kf in
            let clamped = min(max(kf.endExclusiveCellIndex, 0), survivingHexes.count)
            return hexPrefixToFogCount[clamped]
        }

        let growthCurve = buildNormalizedGrowthCurve(keyframes: keyframes, totalHexCount: survivingHexes.count)
        let totalRideCount = keyframes.last?.cumulativeRideCount ?? 0
        let totalDistanceKm = keyframes.last?.cumulativeDistanceKm ?? 0.0

        return AtlasTimeLapseTimeline(
            scope: effectiveScope,
            privacyZonesMasked: effectiveMaskPrivacy,
            sortedHexes: survivingHexes,
            preResolvedFogCells: preResolvedCells,
            keyframeFogCellEndIndices: keyframeFogEndIndices,
            keyframes: keyframes,
            growthCurveNormalized: growthCurve,
            totalHexCount: survivingHexes.count,
            totalRideCount: totalRideCount,
            totalDistanceKm: totalDistanceKm,
            excludedHealthKitHexCount: excludedHkHexCount,
            excludedHealthKitRideCount: excludedHkRideCount,
            maskedPrivacyZoneHexCount: maskedPrivacyCount
        )
    }

    private static func synthesizeSingleRideSubKeyframes(
        baseKeyframe: AtlasTimeLapseKeyframe,
        singleRide: PersistedRideSummary?,
        sortedHexes: [PersistedTimedHexUnlock],
        hasFocusTrackVertices: Bool
    ) -> [AtlasTimeLapseKeyframe] {
        let hexCount = sortedHexes.count
        let frameCount: Int
        if hasFocusTrackVertices {
            frameCount = max(12, min(24, max(2, hexCount)))
        } else {
            frameCount = min(24, max(2, hexCount))
        }
        let startMs: Int64 = {
            if let ride = singleRide, ride.startedAtMs > 0 { return ride.startedAtMs }
            if let firstHex = sortedHexes.first?.unlockedAtMs, firstHex > 0 { return firstHex }
            return baseKeyframe.epochMs
        }()
        let endMs = max(startMs, singleRide?.endedAtMs ?? baseKeyframe.epochMs)
        let totalDistMeters = baseKeyframe.cumulativeDistanceMeters
        let totalRides = baseKeyframe.cumulativeRideCount

        var frames: [AtlasTimeLapseKeyframe] = []
        frames.reserveCapacity(frameCount)
        var prevEnd = 0
        for step in 0..<frameCount {
            let progress = frameCount > 1 ? Double(step) / Double(frameCount - 1) : 1.0
            let stepRatio = Double(step + 1) / Double(frameCount)
            let isLast = (step == frameCount - 1)
            let epochMs = isLast
                ? endMs
                : (startMs + Int64((Double(endMs - startMs) * progress).rounded()))
            let endExclusive: Int
            if hexCount == 0 {
                endExclusive = 0
            } else if isLast {
                endExclusive = hexCount
            } else {
                endExclusive = min(hexCount, max(prevEnd, Int((Double(hexCount) * stepRatio).rounded(.up))))
            }
            let delta = max(0, endExclusive - prevEnd)
            prevEnd = endExclusive
            let distMeters = isLast ? totalDistMeters : (totalDistMeters * progress)
            frames.append(
                AtlasTimeLapseKeyframe(
                    index: step,
                    epochMs: epochMs,
                    endExclusiveCellIndex: endExclusive,
                    cumulativeHexCount: endExclusive,
                    deltaHexCount: delta,
                    cumulativeRideCount: totalRides,
                    cumulativeDistanceMeters: distMeters,
                    cumulativeDistanceKm: distMeters / 1_000.0,
                    dateLabelRu: formatUtcDateRu(epochMs: epochMs)
                )
            )
        }
        return frames
    }

    public static func frameDelayMs(
        keyframeCount: Int,
        speed: TimeLapsePlaybackSpeed,
        reduceMotion: Bool
    ) -> UInt64 {
        if reduceMotion { return UInt64(1_000 / reduceMotionFps) }
        let safeCount = max(1, keyframeCount)
        let idealDelay = (speed.targetDurationSeconds * 1_000) / safeCount
        return UInt64(min(max(idealDelay, 50), 500))
    }

    public static func formatUtcDateRu(epochMs: Int64) -> String {
        let safeMs = max(0, epochMs)
        let epochDay = safeMs / millisPerDay
        let z = epochDay + 719_468
        let era = (z >= 0 ? z : z - 146_096) / 146_097
        let doe = z - era * 146_097
        let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        let y = yoe + era * 400
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        let mp = (5 * doy + 2) / 153
        let day = Int(doy - (153 * mp + 2) / 5 + 1)
        let month = Int(mp + (mp < 10 ? 3 : -9))
        let year = Int(y + (month <= 2 ? 1 : 0))
        let monthLabel = russianMonthsShort[min(max(month - 1, 0), 11)]
        return "\(day) \(monthLabel) \(year)"
    }

    private static func deterministicUnitFraction(seed: UInt64) -> Double {
        var x = seed &+ 0x9E3779B97F4A7C15
        x = (x ^ (x >> 30)) &* 0xBF58476D1CE4E5B9
        x = (x ^ (x >> 27)) &* 0x94D049BB133111EB
        x = x ^ (x >> 31)
        return Double(x >> 11) / Double(UInt64(1) << 53)
    }

    private static func buildKeyframeBuckets(
        sortedRides: [PersistedRideSummary],
        sortedHexes: [PersistedTimedHexUnlock]
    ) -> [KeyframeBucket] {
        if sortedRides.isEmpty {
            guard !sortedHexes.isEmpty else { return [] }
            let daily = coalesceHexesByInterval(sortedHexes, intervalMs: millisPerDay)
            if daily.count <= maxKeyframes { return daily }
            let weekly = coalesceHexesByInterval(sortedHexes, intervalMs: millisPerWeek)
            if weekly.count <= maxKeyframes { return weekly }
            return coalesceBucketsToCap(weekly, maxCount: maxKeyframes)
        }

        let baseBuckets: [KeyframeBucket]
        if sortedRides.count <= maxKeyframes {
            baseBuckets = sortedRides.map { ride in
                KeyframeBucket(epochMs: ride.endedAtMs, rideCount: 1, distanceMeters: ride.distanceMeters)
            }
        } else {
            let daily = coalesceRidesByInterval(sortedRides, intervalMs: millisPerDay)
            if daily.count <= maxKeyframes {
                baseBuckets = daily
            } else {
                let weekly = coalesceRidesByInterval(sortedRides, intervalMs: millisPerWeek)
                baseBuckets = weekly.count <= maxKeyframes ? weekly : coalesceBucketsToCap(weekly, maxCount: maxKeyframes)
            }
        }

        guard let lastHexTs = sortedHexes.last?.unlockedAtMs, let lastBucket = baseBuckets.last,
              lastBucket.epochMs < lastHexTs else {
            return baseBuckets
        }
        var mutable = baseBuckets
        if mutable.count < maxKeyframes {
            mutable.append(KeyframeBucket(epochMs: lastHexTs, rideCount: 0, distanceMeters: 0.0))
        } else {
            mutable[mutable.count - 1] = KeyframeBucket(
                epochMs: lastHexTs,
                rideCount: lastBucket.rideCount,
                distanceMeters: lastBucket.distanceMeters
            )
        }
        return mutable
    }

    private static func coalesceHexesByInterval(
        _ sortedHexes: [PersistedTimedHexUnlock],
        intervalMs: Int64
    ) -> [KeyframeBucket] {
        var result: [KeyframeBucket] = []
        var currentKey = sortedHexes[0].unlockedAtMs / intervalMs
        var maxEpoch = sortedHexes[0].unlockedAtMs
        for idx in 1..<sortedHexes.count {
            let ts = sortedHexes[idx].unlockedAtMs
            let key = ts / intervalMs
            if key == currentKey {
                if ts > maxEpoch { maxEpoch = ts }
            } else {
                result.append(KeyframeBucket(epochMs: maxEpoch, rideCount: 0, distanceMeters: 0.0))
                currentKey = key
                maxEpoch = ts
            }
        }
        result.append(KeyframeBucket(epochMs: maxEpoch, rideCount: 0, distanceMeters: 0.0))
        return result
    }

    private static func coalesceRidesByInterval(
        _ sortedRides: [PersistedRideSummary],
        intervalMs: Int64
    ) -> [KeyframeBucket] {
        var result: [KeyframeBucket] = []
        var currentKey = sortedRides[0].endedAtMs / intervalMs
        var maxEpoch = sortedRides[0].endedAtMs
        var rides = 1
        var dist = sortedRides[0].distanceMeters
        for idx in 1..<sortedRides.count {
            let ride = sortedRides[idx]
            let key = ride.endedAtMs / intervalMs
            if key == currentKey {
                if ride.endedAtMs > maxEpoch { maxEpoch = ride.endedAtMs }
                rides += 1
                dist += ride.distanceMeters
            } else {
                result.append(KeyframeBucket(epochMs: maxEpoch, rideCount: rides, distanceMeters: dist))
                currentKey = key
                maxEpoch = ride.endedAtMs
                rides = 1
                dist = ride.distanceMeters
            }
        }
        result.append(KeyframeBucket(epochMs: maxEpoch, rideCount: rides, distanceMeters: dist))
        return result
    }

    private static func coalesceBucketsToCap(_ buckets: [KeyframeBucket], maxCount: Int) -> [KeyframeBucket] {
        guard buckets.count > maxCount else { return buckets }
        var result: [KeyframeBucket] = []
        result.reserveCapacity(maxCount)
        let n = buckets.count
        for slot in 0..<maxCount {
            let startIdx = (slot * n) / maxCount
            let endExclusive = ((slot + 1) * n) / maxCount
            var maxEpoch = buckets[startIdx].epochMs
            var rides = 0
            var dist = 0.0
            for idx in startIdx..<endExclusive {
                let b = buckets[idx]
                if b.epochMs > maxEpoch { maxEpoch = b.epochMs }
                rides += b.rideCount
                dist += b.distanceMeters
            }
            result.append(KeyframeBucket(epochMs: maxEpoch, rideCount: rides, distanceMeters: dist))
        }
        return result
    }

    private static func materializeKeyframes(
        buckets: [KeyframeBucket],
        sortedHexes: [PersistedTimedHexUnlock]
    ) -> [AtlasTimeLapseKeyframe] {
        guard !buckets.isEmpty else { return [] }
        var result: [AtlasTimeLapseKeyframe] = []
        result.reserveCapacity(buckets.count)
        var prevEnd = 0
        var cumulativeRides = 0
        var cumulativeDistanceMeters = 0.0

        for (idx, bucket) in buckets.enumerated() {
            cumulativeRides += bucket.rideCount
            cumulativeDistanceMeters += bucket.distanceMeters
            let endExclusive = upperBoundByTimestamp(sortedHexes, targetEpochMs: bucket.epochMs)
            let delta = max(0, endExclusive - prevEnd)
            prevEnd = endExclusive
            result.append(
                AtlasTimeLapseKeyframe(
                    index: idx,
                    epochMs: bucket.epochMs,
                    endExclusiveCellIndex: endExclusive,
                    cumulativeHexCount: endExclusive,
                    deltaHexCount: delta,
                    cumulativeRideCount: cumulativeRides,
                    cumulativeDistanceMeters: cumulativeDistanceMeters,
                    cumulativeDistanceKm: cumulativeDistanceMeters / 1_000.0,
                    dateLabelRu: formatUtcDateRu(epochMs: bucket.epochMs)
                )
            )
        }
        return result
    }

    private static func upperBoundByTimestamp(
        _ sortedHexes: [PersistedTimedHexUnlock],
        targetEpochMs: Int64
    ) -> Int {
        var lo = 0
        var hi = sortedHexes.count
        while lo < hi {
            let mid = (lo + hi) >> 1
            if sortedHexes[mid].unlockedAtMs <= targetEpochMs {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private static func buildNormalizedGrowthCurve(
        keyframes: [AtlasTimeLapseKeyframe],
        totalHexCount: Int
    ) -> [Double] {
        guard !keyframes.isEmpty else { return [] }
        let denom = Double(max(1, totalHexCount))
        let lastIdx = keyframes.count - 1
        var curve: [Double] = []
        curve.reserveCapacity(growthCurvePoints)
        for i in 0..<growthCurvePoints {
            let kfIdx = lastIdx == 0
                ? 0
                : min(max(Int((Double(i) / Double(growthCurvePoints - 1) * Double(lastIdx)).rounded()), 0), lastIdx)
            curve.append(min(max(Double(keyframes[kfIdx].cumulativeHexCount) / denom, 0.0), 1.0))
        }
        return curve
    }

    private static func isMaskedByAnyZone(
        _ point: RedactedGeoPoint,
        masks: [EffectivePrivacyMask]
    ) -> Bool {
        let lat = point.latDeg
        let lon = point.lonDeg
        for mask in masks {
            if lat < mask.minLat || lat > mask.maxLat { continue }
            let wrapsAntimeridian = mask.minLon < -180.0 || mask.maxLon > 180.0
            if !wrapsAntimeridian && (lon < mask.minLon || lon > mask.maxLon) { continue }
            if LiveLocationFixFilter.haversineMeters(
                lat1: lat, lon1: lon,
                lat2: mask.centerLatDeg, lon2: mask.centerLonDeg
            ) <= mask.radiusMeters {
                return true
            }
        }
        return false
    }
}

public struct AtlasTimeLapseUiSnapshot: Equatable, Sendable {
    public var isLoading: Bool
    public var scope: TimeLapseScope
    public var periodFilter: TimeLapsePeriodFilter
    public var speed: TimeLapsePlaybackSpeed
    public var isPlaying: Bool
    public var isMaskPrivacyZonesEnabled: Bool
    public var activePrivacyZoneCount: Int
    public var activePrivacyRadiusMeters: Int?
    public var hasHealthKitData: Bool
    public var includeHealthKitVisualsOnDevice: Bool
    public var hasAnyPersonalData: Bool
    public var currentKeyframeIndex: Int
    public var timeline: AtlasTimeLapseTimeline
    public var focusRideTitle: String?
    public var focusTrackSegments: [PersistedTrackSegment]
    public var videoExportState: TimeLapseVideoExportState
    public var statusMessage: String?
    public var errorMessage: String?

    public var currentKeyframe: AtlasTimeLapseKeyframe? {
        guard !timeline.keyframes.isEmpty else { return nil }
        let idx = min(max(currentKeyframeIndex, 0), timeline.keyframes.count - 1)
        return timeline.keyframes[idx]
    }

    public var progressFraction: Double {
        guard timeline.keyframes.count > 1 else {
            return timeline.keyframes.isEmpty ? 0.0 : 1.0
        }
        return min(max(Double(currentKeyframeIndex) / Double(timeline.keyframes.count - 1), 0.0), 1.0)
    }

    public var privacyStatusLabelRu: String {
        guard activePrivacyZoneCount > 0 else {
            return "Зона «Дом» не настроена"
        }
        let radiusText = activePrivacyRadiusMeters.map { PrivacyZoneUiSnapshot.formatRadiusRu(Double($0)) } ?? "500 м"
        return isMaskPrivacyZonesEnabled
            ? "Скрыть дом (\(radiusText))"
            : "Показан полный атлас"
    }

    public var showsFilterControlsWhenEmpty: Bool {
        periodFilter != .allTime || scope != .personalAllSources || hasHealthKitData || hasAnyPersonalData
    }

    public init(
        isLoading: Bool = false,
        scope: TimeLapseScope = .personalAllSources,
        periodFilter: TimeLapsePeriodFilter = .allTime,
        speed: TimeLapsePlaybackSpeed = .normal1x,
        isPlaying: Bool = false,
        isMaskPrivacyZonesEnabled: Bool = true,
        activePrivacyZoneCount: Int = 0,
        activePrivacyRadiusMeters: Int? = nil,
        hasHealthKitData: Bool = false,
        includeHealthKitVisualsOnDevice: Bool = false,
        hasAnyPersonalData: Bool = false,
        currentKeyframeIndex: Int = 0,
        timeline: AtlasTimeLapseTimeline = .empty,
        focusRideTitle: String? = nil,
        focusTrackSegments: [PersistedTrackSegment] = [],
        videoExportState: TimeLapseVideoExportState = .idle,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.scope = scope
        self.periodFilter = periodFilter
        self.speed = speed
        self.isPlaying = isPlaying
        self.isMaskPrivacyZonesEnabled = isMaskPrivacyZonesEnabled
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.activePrivacyRadiusMeters = activePrivacyRadiusMeters
        self.hasHealthKitData = hasHealthKitData
        self.includeHealthKitVisualsOnDevice = includeHealthKitVisualsOnDevice
        self.hasAnyPersonalData = hasAnyPersonalData
        self.currentKeyframeIndex = max(0, currentKeyframeIndex)
        self.timeline = timeline
        self.focusRideTitle = focusRideTitle
        self.focusTrackSegments = focusTrackSegments
        self.videoExportState = videoExportState
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let empty = AtlasTimeLapseUiSnapshot()
}

// MARK: - Explicit Apple Health On-Device Visual Export Opt-In Copy & Consent Sheet (Option B)

public enum HealthKitVisualExportCopy {
    public static let optInToggleLabelRu = "Включить поездки из Apple Health"
    public static let honestHelperCaptionRu = honestHelperCaptionRu(hasActivePrivacyZone: true)
    public static let sheetTitleRu = "Локальный экспорт с Apple Health"

    public static func honestHelperCaptionRu(hasActivePrivacyZone: Bool) -> String {
        if hasActivePrivacyZone {
            return "Открытка и видео создаются локально на устройстве без пульса и биометрии; зона «Дом» скрыта. TraVerse не отправляет данные на сервер."
        }
        return "Открытка и видео создаются локально на устройстве без пульса и биометрии. Зона «Дом» не настроена — можно добавить в Настройках. TraVerse не отправляет данные на сервер."
    }

    public static func privacyStatusLineRu(
        activePrivacyZoneCount: Int,
        activePrivacyRadiusMeters: Int? = nil
    ) -> String {
        guard activePrivacyZoneCount > 0 else {
            return "Зона «Дом» не настроена — при желании задайте её в Настройках"
        }
        let radiusText = activePrivacyRadiusMeters.map { PrivacyZoneUiSnapshot.formatRadiusRu(Double($0)) } ?? "500 м"
        return "Зона «Дом» скрыта (\(radiusText))"
    }
}

public struct HealthKitConsentDispatchState: Equatable, Sendable {
    public var presentedKind: HealthKitVisualExportKind?
    public var confirmedActionPendingDismiss: HealthKitVisualExportKind?

    public init(
        presentedKind: HealthKitVisualExportKind? = nil,
        confirmedActionPendingDismiss: HealthKitVisualExportKind? = nil
    ) {
        self.presentedKind = presentedKind
        self.confirmedActionPendingDismiss = confirmedActionPendingDismiss
    }

    public mutating func requestConsent(for kind: HealthKitVisualExportKind) {
        confirmedActionPendingDismiss = nil
        presentedKind = kind
    }

    public mutating func confirmConsent() {
        confirmedActionPendingDismiss = presentedKind
        presentedKind = nil
    }

    public mutating func cancelConsent() {
        confirmedActionPendingDismiss = nil
        presentedKind = nil
    }

    public mutating func consumeConfirmedActionOnDismiss() -> HealthKitVisualExportKind? {
        defer { confirmedActionPendingDismiss = nil }
        return confirmedActionPendingDismiss
    }
}

public enum HealthKitVisualExportKind: String, Identifiable, Sendable, Equatable {
    case timeLapsePostcard
    case timeLapseVideo
    case rideDetailPostcard

    public var id: String { rawValue }

    public var confirmButtonTitleRu: String {
        switch self {
        case .timeLapsePostcard, .rideDetailPostcard:
            return "Создать открытку локально"
        case .timeLapseVideo:
            return "Создать видео 9:16 локально"
        }
    }
}

public struct HealthKitVisualExportConsentSheet: View {
    @Environment(\.tvTheme) private var theme
    public let exportKind: HealthKitVisualExportKind
    public let activePrivacyZoneCount: Int
    public let activePrivacyRadiusMeters: Int?
    public let onConfirm: () -> Void
    public let onCancel: () -> Void

    public init(
        exportKind: HealthKitVisualExportKind,
        activePrivacyZoneCount: Int,
        activePrivacyRadiusMeters: Int? = nil,
        onConfirm: @escaping () -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.exportKind = exportKind
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.activePrivacyRadiusMeters = activePrivacyRadiusMeters
        self.onConfirm = onConfirm
        self.onCancel = onCancel
    }

    public var body: some View {
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let privacyLine = HealthKitVisualExportCopy.privacyStatusLineRu(
            activePrivacyZoneCount: activePrivacyZoneCount,
            activePrivacyRadiusMeters: activePrivacyRadiusMeters
        )

        VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            HStack(spacing: theme.metrics.spacingSm) {
                TvIconView(.shield, size: theme.metrics.spacingXl, color: theme.colors.wearOk, weight: .semibold)
                Text(HealthKitVisualExportCopy.sheetTitleRu)
                    .tvTextStyle(theme.typography.titleScreen)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                Text(HealthKitVisualExportCopy.optInToggleLabelRu)
                    .tvTextStyle(theme.typography.bodyPrimary)
                    .fontWeight(.semibold)
                    .foregroundStyle(theme.colors.inkPrimary)

                Text(HealthKitVisualExportCopy.honestHelperCaptionRu(hasActivePrivacyZone: activePrivacyZoneCount > 0))
                    .tvTextStyle(theme.typography.bodySecondary)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)

                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(
                        .shield,
                        size: theme.metrics.spacingMd,
                        color: activePrivacyZoneCount > 0 ? theme.colors.wearOk : theme.colors.inkSecondary
                    )
                    Text(privacyLine)
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(theme.colors.surfaceElevated, in: cardShape)

            VStack(spacing: theme.metrics.spacingSm) {
                TvPrimaryButton(title: exportKind.confirmButtonTitleRu) {
                    TvHaptics.trigger(.mediumImpact)
                    onConfirm()
                }
                TvSecondaryButton(title: "Отмена") {
                    TvHaptics.trigger(.lightImpact)
                    onCancel()
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(theme.colors.surfaceBase)
    }
}

// MARK: - Full-Screen Interactive Atlas Time-Lapse View (v1.3-K)

private struct TimeLapseShareItem: Identifiable {
    let id = UUID()
    let fileURL: URL
}

#if canImport(UIKit)
private struct TimeLapseActivityShareSheet: UIViewControllerRepresentable {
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

private struct TimeLapsePeriodFilterBar: View {
    @Environment(\.tvTheme) private var theme
    let selected: TimeLapsePeriodFilter
    let onSelect: (TimeLapsePeriodFilter) -> Void

    var body: some View {
        let itemShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let containerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)

        HStack(spacing: theme.metrics.spacingXs) {
            ForEach(TimeLapsePeriodFilter.allCases) { period in
                let isSelected = period == selected
                Button {
                    TvHaptics.trigger(.selection)
                    onSelect(period)
                } label: {
                    Text(period.labelRu)
                        .tvTextStyle(theme.typography.captionMetric)
                        .fontWeight(isSelected ? .semibold : .regular)
                        .foregroundStyle(isSelected ? theme.colors.inkOnAccent : theme.colors.inkSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .background(isSelected ? theme.colors.accentPrimary : Color.clear, in: itemShape)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
            }
        }
        .padding(theme.metrics.spacingXs)
        .background(theme.colors.surfaceElevated, in: containerShape)
    }
}

public struct TimeLapseVideoExportBarView: View {
    @Environment(\.tvTheme) private var theme
    let exportState: TimeLapseVideoExportState
    let onExportPostcard: () -> Void
    let onStartVideoExport: () -> Void
    let onCancelVideoExport: () -> Void

    public init(
        exportState: TimeLapseVideoExportState,
        onExportPostcard: @escaping () -> Void,
        onStartVideoExport: @escaping () -> Void,
        onCancelVideoExport: @escaping () -> Void
    ) {
        self.exportState = exportState
        self.onExportPostcard = onExportPostcard
        self.onStartVideoExport = onStartVideoExport
        self.onCancelVideoExport = onCancelVideoExport
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let barHeight = theme.metrics.touchMin + theme.metrics.spacingXs
        let barRadius = theme.metrics.radiusMd + sizing.borderStrong
        let buttonGap = theme.metrics.spacingSm + sizing.borderStrong
        let barShape = RoundedRectangle(cornerRadius: barRadius, style: .continuous)

        if exportState.isInProgress {
            let progressPct = exportState.progressPercent
            let progressFraction = CGFloat(min(max(Double(progressPct) / 100.0, 0.0), 1.0))
            let labelText = progressPct > 0 ? "Готовим видео… \(progressPct)%" : "Готовим видео…"

            ZStack(alignment: .bottomLeading) {
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        theme.colors.surfaceElevated
                        theme.colors.accentPrimaryTint
                            .frame(width: geo.size.width * progressFraction)
                    }
                    .overlay(alignment: .bottomLeading) {
                        Rectangle()
                            .fill(theme.colors.accentPrimary)
                            .frame(width: geo.size.width * progressFraction, height: sizing.borderStrong)
                    }
                }

                HStack(spacing: theme.metrics.spacingSm) {
                    Text(labelText)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .fontWeight(.semibold)
                        .monospacedDigit()
                        .foregroundStyle(theme.colors.inkPrimary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    Button {
                        TvHaptics.trigger(.lightImpact)
                        onCancelVideoExport()
                    } label: {
                        Text("Отмена")
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .lineLimit(1)
                            .padding(.horizontal, theme.metrics.spacingSm)
                            .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Отменить экспорт видео")
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .frame(maxWidth: .infinity, minHeight: barHeight, maxHeight: barHeight)
            .clipShape(barShape)
        } else {
            GeometryReader { geo in
                let totalW = max(0, geo.size.width - buttonGap)
                let leftW = totalW * (1.0 / 2.25)
                let rightW = totalW * (1.25 / 2.25)

                HStack(spacing: buttonGap) {
                    Button {
                        TvHaptics.trigger(.lightImpact)
                        onExportPostcard()
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            Image(systemName: "photo")
                                .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + sizing.borderStrong, weight: .semibold))
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text("Открытка")
                                .tvTextStyle(theme.typography.buttonLabel)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                        }
                        .frame(width: leftW, height: barHeight)
                        .background(theme.colors.surfaceElevated, in: barShape)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Поделиться открыткой 9:16")

                    Button {
                        TvHaptics.trigger(.mediumImpact)
                        onStartVideoExport()
                    } label: {
                        HStack(spacing: theme.metrics.spacingXs) {
                            Image(systemName: "film")
                                .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + sizing.borderStrong, weight: .semibold))
                                .foregroundStyle(theme.colors.inkOnAccent)
                            Text("Видео 9:16")
                                .tvTextStyle(theme.typography.buttonLabel)
                                .foregroundStyle(theme.colors.inkOnAccent)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                        }
                        .frame(width: rightW, height: barHeight)
                        .background(theme.colors.accentPrimary, in: barShape)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Экспортировать видео 9:16")
                }
            }
            .frame(maxWidth: .infinity, minHeight: barHeight, maxHeight: barHeight)
        }
    }
}

public struct AtlasTimeLapseView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var store: TraVerseUiStore

    @State private var shareItem: TimeLapseShareItem?
    @State private var lastPresentedShareURL: URL?
    @State private var consentState = HealthKitConsentDispatchState()

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let tl = store.timeLapse
        let keyframe = tl.currentKeyframe
        let visibleFogCells: [FogCellInput] = Array(tl.timeline.fogCellsAtKeyframe(tl.currentKeyframeIndex))
        let distanceText = Self.formatKmRu(keyframe?.cumulativeDistanceKm ?? 0.0)
        let hexCount = keyframe?.cumulativeHexCount ?? 0
        let counterText = "\(distanceText) · +\(TraVerseUiStore.formatGroupedInt(hexCount)) \(TraVerseUiStore.russianHexWord(for: hexCount))"
        let dateText = keyframe?.dateLabelRu ?? "Таймлапс"
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let dockRadius = theme.metrics.radiusXl

        ZStack(alignment: .bottom) {
            AtlasTimeLapseMapCanvas(
                provider: store.mapViewportProvider as? LiveMapLibreViewportProvider,
                unlockedFogCells: visibleFogCells,
                trackSegments: tl.focusTrackSegments,
                progressFraction: tl.progressFraction,
                animateCamera: !reduceMotion
            )
            .ignoresSafeArea()

            // Top floating glass bar: only xmark (left) + calm counter (right)
            VStack {
                HStack(spacing: theme.metrics.spacingSm) {
                    Button {
                        TvHaptics.trigger(.lightImpact)
                        store.stopTimeLapsePlayback()
                        store.navigateBack()
                    } label: {
                        TvIconView(.close, size: theme.metrics.spacingLg, color: theme.colors.inkPrimary, weight: .semibold)
                            .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                            .tvSurfaceGlass(
                                role: .floatingControl,
                                cornerRadius: theme.metrics.radiusPill,
                                preference: store.surfaceGlassPreference,
                                overrideReduceTransparency: store.overrideReduceTransparency
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Закрыть таймлапс")

                    Spacer(minLength: theme.metrics.spacingSm)

                    VStack(alignment: .trailing, spacing: sizing.hairline) {
                        Text(counterText)
                            .tvTextStyle(theme.typography.metricInline)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                        Text(dateText)
                            .tvTextStyle(theme.typography.captionMetric)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .lineLimit(1)
                    }
                    .padding(.horizontal, theme.metrics.spacingMd)
                    .padding(.vertical, theme.metrics.spacingSm)
                    .tvSurfaceGlass(
                        role: .floatingControl,
                        cornerRadius: theme.metrics.radiusPill,
                        preference: store.surfaceGlassPreference,
                        overrideReduceTransparency: store.overrideReduceTransparency
                    )
                }
                .padding(.horizontal, theme.metrics.safeAreaSide)
                .padding(.top, theme.metrics.spacingSm)

                Spacer(minLength: 0)
            }

            // Minimal bottom glass control panel (surface.glass, 24pt radius)
            VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
                if tl.isLoading && tl.timeline.isEmpty {
                    Text("Готовим историю открытий…")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                } else {
                    let isFilteredEmpty = tl.timeline.isEmpty && tl.focusTrackSegments.isEmpty
                    if !isFilteredEmpty || tl.showsFilterControlsWhenEmpty {
                        TimeLapsePeriodFilterBar(selected: tl.periodFilter) { period in
                            store.setTimeLapsePeriodFilter(period, reduceMotion: reduceMotion)
                        }

                        if tl.hasHealthKitData || tl.scope != .personalAllSources {
                            let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                            let trackShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)
                            HStack(spacing: theme.metrics.spacingXs) {
                                ForEach(TimeLapseScope.allCases) { scope in
                                    let selected = tl.scope == scope
                                    Button {
                                        TvHaptics.trigger(.selection)
                                        store.setTimeLapseScope(scope, reduceMotion: reduceMotion)
                                    } label: {
                                        Text(scope.labelRu)
                                            .tvTextStyle(theme.typography.bodySecondary)
                                            .fontWeight(selected ? .semibold : .medium)
                                            .foregroundStyle(selected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                                            .background(selected ? theme.colors.surfaceCard : Color.clear, in: pillShape)
                                            .overlay {
                                                if selected {
                                                    pillShape.strokeBorder(
                                                        theme.colors.borderSubtle,
                                                        lineWidth: sizing.hairline
                                                    )
                                                }
                                            }
                                            .shadow(
                                                color: selected ? theme.colors.inkPrimary.opacity(0.08) : Color.clear,
                                                radius: theme.metrics.spacingXs,
                                                x: 0,
                                                y: sizing.borderStrong * 0.5
                                            )
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityAddTraits(selected ? [.isSelected] : [])
                                }
                            }
                            .padding(theme.metrics.spacingXs)
                            .background(theme.colors.surfaceSunken, in: trackShape)
                            .overlay(trackShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                        }
                    }

                    if isFilteredEmpty {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
                            Text(tl.showsFilterControlsWhenEmpty ? "Нет участков за выбранный период" : "Пока нет открытых участков")
                                .tvTextStyle(theme.typography.titleScreen)
                                .foregroundStyle(theme.colors.inkPrimary)
                            Text(
                                tl.showsFilterControlsWhenEmpty
                                    ? "Выберите «Всё время» или «Личный», чтобы увидеть историю открытий."
                                    : "Запишите первую поездку или импортируйте GPX/FIT, чтобы увидеть таймлапс открытия карты."
                            )
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .fixedSize(horizontal: false, vertical: true)
                        }
                    } else {

                    // Subtle 48-point territory growth curve + timeline scrubber
                    VStack(spacing: theme.metrics.spacingSm) {
                        if !tl.timeline.growthCurveNormalized.isEmpty {
                            TimeLapseGrowthSparkline(
                                points: tl.timeline.growthCurveNormalized,
                                progress: tl.progressFraction
                            )
                        }

                        Slider(
                            value: Binding(
                                get: { tl.progressFraction },
                                set: { store.scrubTimeLapse(progress: $0) }
                            ),
                            in: 0.0...1.0
                        )
                        .tint(theme.colors.accentPrimary)
                        .accessibilityLabel("Прогресс таймлапса")
                    }

                    // Controls: Сначала (arrow.counterclockwise) | Play/Pause | 1× / 2×
                    HStack(spacing: theme.metrics.spacingSm) {
                        Button {
                            TvHaptics.trigger(.lightImpact)
                            store.restartTimeLapse(reduceMotion: reduceMotion)
                        } label: {
                            HStack(spacing: theme.metrics.spacingXs) {
                                Image(systemName: "arrow.counterclockwise")
                                    .font(theme.typography.symbolFont(size: theme.metrics.spacingMd + sizing.borderStrong, weight: .semibold))
                                    .foregroundStyle(theme.colors.inkPrimary)
                                Text("Сначала")
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .foregroundStyle(theme.colors.inkPrimary)
                            }
                            .padding(.horizontal, theme.metrics.spacingMd)
                            .frame(minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceElevated, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Запустить таймлапс сначала")

                        Spacer(minLength: theme.metrics.spacingXs)

                        Button {
                            TvHaptics.trigger(.mediumImpact)
                            store.toggleTimeLapsePlayback(reduceMotion: reduceMotion)
                        } label: {
                            TvIconView(
                                tl.isPlaying ? .pause : .play,
                                size: theme.metrics.spacingLg,
                                color: theme.colors.inkOnAccent,
                                weight: .semibold
                            )
                            .frame(width: theme.metrics.touchHudSecondary, height: theme.metrics.touchMin)
                            .background(theme.colors.accentPrimary, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(tl.isPlaying ? "Пауза" : "Воспроизвести")

                        Spacer(minLength: theme.metrics.spacingXs)

                        Button {
                            TvHaptics.trigger(.selection)
                            store.cycleTimeLapseSpeed()
                        } label: {
                            Text(tl.speed.chipLabelRu)
                                .tvTextStyle(theme.typography.metricInline)
                                .foregroundStyle(theme.colors.inkPrimary)
                                .padding(.horizontal, theme.metrics.spacingMd)
                                .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                                .background(theme.colors.surfaceElevated, in: pillShape)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Скорость воспроизведения: \(tl.speed.chipLabelRu)")
                    }

                    // Honest Privacy Zone toggle/status
                    HStack(spacing: theme.metrics.spacingSm) {
                        TvIconView(
                            .shield,
                            size: theme.metrics.spacingLg,
                            color: tl.activePrivacyZoneCount > 0 && tl.isMaskPrivacyZonesEnabled
                                ? theme.colors.wearOk
                                : theme.colors.inkSecondary
                        )
                        Text(tl.privacyStatusLabelRu)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .foregroundStyle(theme.colors.inkSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if tl.activePrivacyZoneCount > 0 {
                            Toggle("", isOn: Binding(
                                get: { tl.isMaskPrivacyZonesEnabled },
                                set: { store.setTimeLapseMaskPrivacyZones($0, reduceMotion: reduceMotion) }
                            ))
                            .labelsHidden()
                            .tint(theme.colors.accentPrimary)
                            .accessibilityLabel("Скрыть дом")
                        }
                    }

                    if tl.hasHealthKitData {
                        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                            HStack(spacing: theme.metrics.spacingSm) {
                                Text(HealthKitVisualExportCopy.optInToggleLabelRu)
                                    .tvTextStyle(theme.typography.bodySecondary)
                                    .fontWeight(.semibold)
                                    .foregroundStyle(theme.colors.inkPrimary)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                Toggle("", isOn: Binding(
                                    get: { tl.includeHealthKitVisualsOnDevice },
                                    set: { store.setTimeLapseIncludeHealthKitVisualsOnDevice($0) }
                                ))
                                .labelsHidden()
                                .tint(theme.colors.accentPrimary)
                                .accessibilityLabel(HealthKitVisualExportCopy.optInToggleLabelRu)
                            }
                            Text(HealthKitVisualExportCopy.honestHelperCaptionRu(hasActivePrivacyZone: tl.activePrivacyZoneCount > 0))
                                .tvTextStyle(theme.typography.captionMetric)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(theme.metrics.spacingSm)
                        .background(
                            theme.colors.surfaceElevated,
                            in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
                        )
                    }

                    if let errorMessage = tl.errorMessage {
                        TvToast(message: errorMessage, tone: .error)
                    } else if let statusMessage = tl.statusMessage {
                        TvToast(message: statusMessage, tone: .success)
                    }

                    TimeLapseVideoExportBarView(
                        exportState: tl.videoExportState,
                        onExportPostcard: { handleExportPostcardTap() },
                        onStartVideoExport: { handleStartVideoExportTap() },
                        onCancelVideoExport: {
                            store.cancelTimeLapseVideoExport()
                        }
                    )
                    }
                }
            }
            .padding(theme.metrics.spacingLg)
            .tvSurfaceGlass(
                role: .dock,
                cornerRadius: dockRadius,
                preference: store.surfaceGlassPreference,
                overrideReduceTransparency: store.overrideReduceTransparency
            )
            .padding(.horizontal, theme.metrics.safeAreaSide)
            .padding(.bottom, theme.metrics.spacingXl)
        }
        .onAppear {
            store.loadAtlasTimeLapse(reduceMotion: reduceMotion)
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--qa-hk-consent-sheet") {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) {
                    consentState.requestConsent(for: .timeLapsePostcard)
                }
            }
            #endif
        }
        .onDisappear {
            store.stopTimeLapsePlayback()
            store.cancelTimeLapseVideoExport()
        }
        .onChange(of: store.timeLapse.videoExportState) { newState in
            if case .ready(let outputURL) = newState {
                TvHaptics.trigger(.success)
                presentShareFile(outputURL)
                store.consumeReadyTimeLapseVideoExport()
            }
        }
        .sheet(
            item: $consentState.presentedKind,
            onDismiss: { handleConsentSheetDismissed() }
        ) { kind in
            HealthKitVisualExportConsentSheet(
                exportKind: kind,
                activePrivacyZoneCount: store.timeLapse.activePrivacyZoneCount,
                activePrivacyRadiusMeters: store.timeLapse.activePrivacyRadiusMeters,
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
            item: $shareItem,
            onDismiss: {
                TraVerseShareTempStorage.cleanupExportedFile(at: lastPresentedShareURL)
                lastPresentedShareURL = nil
            }
        ) { item in
            TimeLapseActivityShareSheet(items: [item.fileURL]) {
                TraVerseShareTempStorage.cleanupExportedFile(at: item.fileURL)
                if lastPresentedShareURL == item.fileURL {
                    lastPresentedShareURL = nil
                }
            }
        }
        #endif
    }

    private func presentShareFile(_ url: URL) {
        lastPresentedShareURL = url
        shareItem = TimeLapseShareItem(fileURL: url)
    }

    private func handleConsentSheetDismissed() {
        guard let confirmed = consentState.consumeConfirmedActionOnDismiss() else { return }
        store.setTimeLapseIncludeHealthKitVisualsOnDevice(true)
        switch confirmed {
        case .timeLapsePostcard:
            shareEraPostcard(includeHealthKitVisualsOnDevice: true)
        case .timeLapseVideo:
            store.startTimeLapseVideoExport(
                theme: theme,
                includeHealthKitVisualsOnDevice: true
            )
        case .rideDetailPostcard:
            break
        }
    }

    private func handleExportPostcardTap() {
        if store.timeLapse.includeHealthKitVisualsOnDevice {
            shareEraPostcard(includeHealthKitVisualsOnDevice: true)
            return
        }
        if store.requiresHealthKitOptInForTimeLapseExport {
            store.timeLapse.errorMessage = nil
            consentState.requestConsent(for: .timeLapsePostcard)
            return
        }
        shareEraPostcard(includeHealthKitVisualsOnDevice: false)
    }

    private func handleStartVideoExportTap() {
        if store.timeLapse.includeHealthKitVisualsOnDevice {
            store.startTimeLapseVideoExport(
                theme: theme,
                includeHealthKitVisualsOnDevice: true
            )
            return
        }
        if store.requiresHealthKitOptInForTimeLapseExport {
            store.timeLapse.errorMessage = nil
            consentState.requestConsent(for: .timeLapseVideo)
            return
        }
        store.startTimeLapseVideoExport(
            theme: theme,
            includeHealthKitVisualsOnDevice: false
        )
    }

    private func shareEraPostcard(includeHealthKitVisualsOnDevice: Bool = false) {
        guard let shareTimeline = store.buildTimeLapseTimelineForExport(
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice
        ) else {
            if !includeHealthKitVisualsOnDevice && store.timeLapse.hasHealthKitData {
                store.timeLapse.errorMessage = nil
                consentState.requestConsent(for: .timeLapsePostcard)
                return
            }
            store.timeLapse.errorMessage = "Нет поездок, доступных для открытки. Данные Apple Health не экспортируются."
            return
        }
        let targetProgress = store.timeLapse.progressFraction
        guard let kf = shareTimeline.keyframeAtProgress(targetProgress) else {
            store.timeLapse.errorMessage = "Нет открытых участков для открытки."
            return
        }
        let visibleHexSlice = shareTimeline.hexesAtKeyframe(kf.index)
        let coords = visibleHexSlice.compactMap { store.onResolveH3Center?($0.hexId) }
        if let url = Self.renderEraPostcardPng(
            keyframe: kf,
            coordinates: coords,
            regionName: store.atlasMap.locationTitle,
            activePrivacyZoneCount: store.timeLapse.activePrivacyZoneCount,
            privacyRadiusMeters: store.timeLapse.activePrivacyRadiusMeters,
            theme: theme
        ) {
            store.timeLapse.errorMessage = nil
            store.timeLapse.statusMessage = "Открытка эпохи 9:16 готова к отправке"
            presentShareFile(url)
        } else {
            store.timeLapse.errorMessage = "Не удалось подготовить открытку 9:16."
        }
    }

    public static func formatKmRu(_ km: Double) -> String {
        let safe = km.isFinite ? max(0.0, km) : 0.0
        return String(format: "%.1f км", safe).replacingOccurrences(of: ".", with: ",")
    }

    @MainActor
    public static func renderEraPostcardPng(
        keyframe: AtlasTimeLapseKeyframe,
        coordinates: [RedactedGeoPoint],
        regionName: String,
        activePrivacyZoneCount: Int,
        privacyRadiusMeters: Int?,
        theme: TvTheme
    ) -> URL? {
        let content = TimeLapseEraPostcardCanvasView(
            theme: theme,
            keyframe: keyframe,
            coordinates: coordinates,
            regionName: regionName,
            activePrivacyZoneCount: activePrivacyZoneCount,
            privacyRadiusMeters: privacyRadiusMeters
        )
        let renderer = ImageRenderer(content: content)
        renderer.proposedSize = ProposedViewSize(width: 540, height: 960)
        renderer.scale = 2.0
        let fileURL = TraVerseShareTempStorage.shareTempDirectory()
            .appendingPathComponent("traverse-timelapse-9x16-\(UUID().uuidString.lowercased()).png")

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
        guard CGImageDestinationFinalize(destination) else { return nil }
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

private struct TimeLapseGrowthSparkline: View {
    @Environment(\.tvTheme) private var theme
    let points: [Double]
    let progress: Double

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let height = theme.metrics.spacing3xl
        Canvas { context, size in
            let w = size.width
            let h = size.height
            guard w > 1, h > 1, points.count >= 2 else { return }
            let padX = min(theme.metrics.spacingSm, w * 0.08)
            let drawW = max(1.0, w - padX * 2.0)
            let lastIdx = points.count - 1
            var path = Path()
            for (idx, val) in points.enumerated() {
                let x = padX + drawW * CGFloat(idx) / CGFloat(lastIdx)
                let y = h * (0.88 - CGFloat(min(max(val, 0.0), 1.0)) * 0.72)
                if idx == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
            }
            context.stroke(
                path,
                with: .color(theme.colors.borderControl),
                style: StrokeStyle(lineWidth: sizing.borderMedium, lineCap: .round, lineJoin: .round)
            )
            let activeX = padX + drawW * CGFloat(min(max(progress, 0.0), 1.0))
            let activeIdx = min(max(Int((min(max(progress, 0.0), 1.0) * Double(lastIdx)).rounded()), 0), lastIdx)
            let activeY = h * (0.88 - CGFloat(min(max(points[activeIdx], 0.0), 1.0)) * 0.72)
            let dotR = theme.metrics.spacingXs + sizing.hairline
            context.fill(
                Path(ellipseIn: CGRect(x: activeX - dotR, y: activeY - dotR, width: dotR * 2, height: dotR * 2)),
                with: .color(theme.colors.accentPrimary)
            )
        }
        .frame(maxWidth: .infinity, minHeight: height, maxHeight: height)
        .accessibilityHidden(true)
    }
}

private struct AtlasTimeLapseMapCanvas: View {
    @Environment(\.tvTheme) private var theme
    let provider: LiveMapLibreViewportProvider?
    let unlockedFogCells: [FogCellInput]
    let trackSegments: [PersistedTrackSegment]
    let progressFraction: Double
    let animateCamera: Bool

    var body: some View {
        #if canImport(MapLibre) && canImport(UIKit)
        if let provider {
            AtlasTimeLapseLiveMapLibreView(
                basemap: provider.basemap,
                basemapSourceURLString: provider.effectiveBasemapSourceURLString,
                packBBox: provider.packBBox,
                regionalMaskBBoxes: provider.effectiveRegionalMaskBBoxes,
                overviewBasemap: provider.overviewBasemap,
                fallbackCenter: provider.center,
                unlockedFogCells: unlockedFogCells,
                trackSegments: trackSegments,
                progressFraction: progressFraction,
                animateCamera: animateCamera
            )
        } else {
            fallbackCanvas
        }
        #else
        fallbackCanvas
        #endif
    }

    private var fallbackCanvas: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let unionGeo = FogUnionContourBuilder.build(cells: unlockedFogCells)
        return Canvas { context, size in
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.mapFog.ground.color))
            let allPoints: [RedactedGeoPoint] = !unlockedFogCells.isEmpty
                ? unlockedFogCells.map { RedactedGeoPoint(latDeg: $0.centerLat, lonDeg: $0.centerLon) }
                : trackSegments.flatMap(\.points).map { RedactedGeoPoint(latDeg: $0.latDeg, lonDeg: $0.lonDeg) }
            guard let minLat = allPoints.map(\.latDeg).min(),
                  let maxLat = allPoints.map(\.latDeg).max(),
                  let minLon = allPoints.map(\.lonDeg).min(),
                  let maxLon = allPoints.map(\.lonDeg).max() else {
                context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.mapFog.fog.color))
                return
            }
            let pad = min(size.width, size.height) * 0.16
            let drawW = max(1.0, size.width - pad * 2.0)
            let drawH = max(1.0, size.height - pad * 2.0)
            let lonSpan = max(maxLon - minLon, 0.008)
            let latSpan = max(maxLat - minLat, 0.008)
            func project(_ pt: RedactedGeoPoint) -> CGPoint {
                CGPoint(
                    x: pad + CGFloat((pt.lonDeg - minLon) / lonSpan) * drawW,
                    y: pad + CGFloat(1.0 - (pt.latDeg - minLat) / latSpan) * drawH
                )
            }

            var fogPath = Path()
            fogPath.addRect(CGRect(origin: .zero, size: size))
            for ring in unionGeo.revealedHoles where ring.count >= 3 {
                fogPath.move(to: project(ring[0]))
                for pt in ring.dropFirst() { fogPath.addLine(to: project(pt)) }
                fogPath.closeSubpath()
            }
            context.fill(fogPath, with: .color(theme.mapFog.fog.color), style: FillStyle(eoFill: true))

            for ring in unionGeo.frontierRings where ring.count >= 3 {
                var contour = Path()
                contour.move(to: project(ring[0]))
                for pt in ring.dropFirst() { contour.addLine(to: project(pt)) }
                contour.closeSubpath()
                context.stroke(contour, with: .color(theme.mapFog.frontierHalo.color), style: StrokeStyle(lineWidth: sizing.borderStrong * 2.5, lineCap: .butt, lineJoin: .miter))
                context.stroke(contour, with: .color(theme.mapFog.frontierStroke.color), style: StrokeStyle(lineWidth: sizing.borderStrong, lineCap: .butt, lineJoin: .miter))
            }
        }
    }
}

#if canImport(MapLibre) && canImport(UIKit)
private final class AtlasTimeLapseLayoutAwareMapView: MLNMapView {
    var onBoundsReady: ((MLNMapView) -> Void)?
    private var lastLaidOutSize: CGSize = .zero

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.width > 1, bounds.height > 1, bounds.size != lastLaidOutSize else { return }
        lastLaidOutSize = bounds.size
        onBoundsReady?(self)
    }
}

private struct AtlasTimeLapseLiveMapLibreView: UIViewRepresentable {
    @Environment(\.tvTheme) var theme

    let basemap: URL?
    let basemapSourceURLString: String?
    let packBBox: RegionPackCatalogBBox?
    let regionalMaskBBoxes: [RegionPackCatalogBBox]
    let overviewBasemap: URL?
    let fallbackCenter: RedactedGeoPoint
    let unlockedFogCells: [FogCellInput]
    let trackSegments: [PersistedTrackSegment]
    let progressFraction: Double
    let animateCamera: Bool

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> AtlasTimeLapseLayoutAwareMapView {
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
        let map = AtlasTimeLapseLayoutAwareMapView(frame: .zero, styleJSON: styleJson)
        map.delegate = context.coordinator
        map.logoView.isHidden = true
        map.attributionButton.isHidden = false
        map.showsUserLocation = false
        map.compassView.isHidden = true
        map.setCenter(
            CLLocationCoordinate2D(latitude: fallbackCenter.latDeg, longitude: fallbackCenter.lonDeg),
            zoomLevel: 12.6,
            animated: false
        )
        let coordinator = context.coordinator
        map.onBoundsReady = { [weak coordinator] readyMap in
            guard let coordinator, !coordinator.hasFittedInitialBounds else { return }
            coordinator.fitBoundsIfPossible(on: readyMap)
        }
        if let style = map.style {
            context.coordinator.mapView(map, didFinishLoading: style)
        }
        return map
    }

    func updateUIView(_ map: AtlasTimeLapseLayoutAwareMapView, context: Context) {
        let previous = context.coordinator.parent
        let styleChanged = previous.theme.preset != theme.preset
            || previous.theme.mode != theme.mode
            || previous.basemap != basemap
            || previous.basemapSourceURLString != basemapSourceURLString
            || previous.regionalMaskBBoxes != regionalMaskBBoxes
        let contentChanged = previous.unlockedFogCells.count != unlockedFogCells.count
            || previous.unlockedFogCells.first?.cellId != unlockedFogCells.first?.cellId
            || previous.unlockedFogCells.last?.cellId != unlockedFogCells.last?.cellId
            || abs(previous.progressFraction - progressFraction) > 0.001
            || previous.trackSegments.count != trackSegments.count
        context.coordinator.parent = self

        if styleChanged {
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
        } else if contentChanged, let style = map.style {
            context.coordinator.syncOverlay(on: map, style: style)
        }
    }

    @MainActor
    final class Coordinator: NSObject, @preconcurrency MLNMapViewDelegate {
        private static let trackSourceId = "timelapse-track-source"
        private static let trackCasingLayerId = "timelapse-track-casing"
        private static let trackLineLayerId = "timelapse-track-line"
        private static let trackCasingHudTopLayerId = "timelapse-track-casing-hud-top"
        private static let trackXrayLayerId = "timelapse-track-xray"

        var parent: AtlasTimeLapseLiveMapLibreView
        var hasFittedInitialBounds = false

        init(_ parent: AtlasTimeLapseLiveMapLibreView) {
            self.parent = parent
        }

        func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
            Cartography35PatternAtlas.registerImages(on: style, theme: parent.theme)
            syncOverlay(on: mapView, style: style)
            if !hasFittedInitialBounds {
                fitBoundsIfPossible(on: mapView)
            }
        }

        func syncOverlay(on mapView: MLNMapView, style: MLNStyle) {
            let unionGeo = FogUnionContourBuilder.build(cells: parent.unlockedFogCells)
            Cartography35FogStyleApplier.applyFogLayers(
                on: style,
                fogGeo: unionGeo,
                theme: parent.theme
            )

            // Dual-pass animated track slice when replaying a specific ride (Pass 1 below buildings-3d + Pass 2 translucent X-ray above place-city)
            let trackFeatures = buildSlicedTrackFeatures()
            let trackCollection = MLNShapeCollectionFeature(shapes: trackFeatures)
            let casingColor: UIColor = .init(parent.theme.colors.mapRouteCasing)
            let lineColor: UIColor = .init(parent.theme.colors.mapPlannedRoute)
            let xrayOpacity = RouteLineLayerPolicy.xrayOpacity(for: parent.theme)
            let showsHudTopCasing = RouteLineLayerPolicy.showsHudTopCasing(for: parent.theme)

            if let existingTrack = style.source(withIdentifier: Self.trackSourceId) as? MLNShapeSource {
                existingTrack.shape = trackCollection
                if let hudCasing = style.layer(withIdentifier: Self.trackCasingHudTopLayerId) as? MLNLineStyleLayer {
                    hudCasing.isVisible = showsHudTopCasing
                    hudCasing.lineColor = NSExpression(forConstantValue: casingColor)
                }
                if let xray = style.layer(withIdentifier: Self.trackXrayLayerId) as? MLNLineStyleLayer {
                    xray.lineColor = NSExpression(forConstantValue: lineColor)
                    xray.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
                }
            } else {
                let source = MLNShapeSource(identifier: Self.trackSourceId, shape: trackCollection, options: nil)
                style.addSource(source)

                let casing = MLNLineStyleLayer(identifier: Self.trackCasingLayerId, source: source)
                casing.lineColor = NSExpression(forConstantValue: casingColor)
                casing.lineWidth = NSExpression(forConstantValue: 9.0)
                casing.lineCap = NSExpression(forConstantValue: "round")
                casing.lineJoin = NSExpression(forConstantValue: "round")

                let line = MLNLineStyleLayer(identifier: Self.trackLineLayerId, source: source)
                line.lineColor = NSExpression(forConstantValue: lineColor)
                line.lineWidth = NSExpression(forConstantValue: 5.5)
                line.lineCap = NSExpression(forConstantValue: "round")
                line.lineJoin = NSExpression(forConstantValue: "round")

                Cartography35FogStyleApplier.insertGroundedLayer(
                    line,
                    in: style,
                    before: [VectorFogLayerPolicy.fogHexFacetLayerId, FogLayerZOrderPolicy.buildings3DLayerId]
                )
                style.insertLayer(casing, below: line)

                let hudTopCasing = MLNLineStyleLayer(identifier: Self.trackCasingHudTopLayerId, source: source)
                hudTopCasing.isVisible = showsHudTopCasing
                hudTopCasing.lineColor = NSExpression(forConstantValue: casingColor)
                hudTopCasing.lineWidth = NSExpression(forConstantValue: 9.0)
                hudTopCasing.lineCap = NSExpression(forConstantValue: "round")
                hudTopCasing.lineJoin = NSExpression(forConstantValue: "round")

                let xray = MLNLineStyleLayer(identifier: Self.trackXrayLayerId, source: source)
                xray.lineColor = NSExpression(forConstantValue: lineColor)
                xray.lineWidth = NSExpression(forConstantValue: 5.5)
                xray.lineOpacity = NSExpression(forConstantValue: NSNumber(value: xrayOpacity))
                xray.lineCap = NSExpression(forConstantValue: "round")
                xray.lineJoin = NSExpression(forConstantValue: "round")

                Cartography35FogStyleApplier.insertXrayRouteLayer(xray, in: style)
                style.insertLayer(hudTopCasing, below: xray)
            }

            if !hasFittedInitialBounds {
                fitBoundsIfPossible(on: mapView)
            }
        }

        private func buildSlicedTrackFeatures() -> [MLNPolylineFeature] {
            let allCount = parent.trackSegments.reduce(0) { $0 + $1.points.count }
            guard allCount >= 2 else { return [] }
            let targetCount = max(2, Int((Double(allCount) * min(max(parent.progressFraction, 0.05), 1.0)).rounded()))
            var remaining = targetCount
            var result: [MLNPolylineFeature] = []
            for seg in parent.trackSegments where remaining > 0 {
                let take = min(remaining, seg.points.count)
                remaining -= take
                guard take >= 2 else { continue }
                var coords = seg.points.prefix(take).map {
                    CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg)
                }
                result.append(MLNPolylineFeature(coordinates: &coords, count: UInt(coords.count)))
            }
            return result
        }

        func fitBoundsIfPossible(on mapView: MLNMapView) {
            guard mapView.bounds.width > 1, mapView.bounds.height > 1 else { return }
            var coords: [CLLocationCoordinate2D] = parent.unlockedFogCells.map {
                CLLocationCoordinate2D(latitude: $0.centerLat, longitude: $0.centerLon)
            }
            if coords.isEmpty {
                coords = parent.trackSegments.flatMap(\.points).map {
                    CLLocationCoordinate2D(latitude: $0.latDeg, longitude: $0.lonDeg)
                }
            }
            guard !coords.isEmpty else { return }
            hasFittedInitialBounds = true
            if coords.count == 1 {
                mapView.setCenter(coords[0], zoomLevel: 13.5, animated: false)
                return
            }
            var minLat = coords[0].latitude
            var maxLat = coords[0].latitude
            var minLon = coords[0].longitude
            var maxLon = coords[0].longitude
            for c in coords {
                minLat = min(minLat, c.latitude)
                maxLat = max(maxLat, c.latitude)
                minLon = min(minLon, c.longitude)
                maxLon = max(maxLon, c.longitude)
            }
            let mlBounds = MLNCoordinateBounds(
                sw: CLLocationCoordinate2D(latitude: minLat, longitude: minLon),
                ne: CLLocationCoordinate2D(latitude: maxLat, longitude: maxLon)
            )
            mapView.setVisibleCoordinateBounds(
                mlBounds,
                edgePadding: UIEdgeInsets(top: 100, left: 40, bottom: 260, right: 40),
                animated: parent.animateCamera,
                completionHandler: nil
            )
        }
    }
}
#endif

private struct TimeLapseEraPostcardCanvasView: View {
    let theme: TvTheme
    let keyframe: AtlasTimeLapseKeyframe
    let coordinates: [RedactedGeoPoint]
    let regionName: String
    let activePrivacyZoneCount: Int
    let privacyRadiusMeters: Int?

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let kmText = AtlasTimeLapseView.formatKmRu(keyframe.cumulativeDistanceKm)
        let privacyText: String = {
            guard activePrivacyZoneCount > 0 else {
                return "Зона «Дом» не настроена"
            }
            let radius = privacyRadiusMeters.map { PrivacyZoneUiSnapshot.formatRadiusRu(Double($0)) } ?? "500 м"
            return "Дом скрыт (\(radius))"
        }()

        VStack(spacing: theme.metrics.spacingMd) {
            VStack(spacing: 0) {
                ZStack(alignment: .bottom) {
                    Canvas { context, size in
                        context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.mapFog.ground.color))
                        let fogCells: [FogCellInput] = coordinates.enumerated().map { idx, pt in
                            FogCellInput(cellId: UInt64(idx + 1), parentBucketId: 0, centerLat: pt.latDeg, centerLon: pt.lonDeg)
                        }
                        let unionGeo = FogUnionContourBuilder.build(cells: fogCells)
                        guard let minLat = coordinates.map(\.latDeg).min(),
                              let maxLat = coordinates.map(\.latDeg).max(),
                              let minLon = coordinates.map(\.lonDeg).min(),
                              let maxLon = coordinates.map(\.lonDeg).max() else {
                            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.mapFog.fog.color))
                            return
                        }
                        let pad = min(size.width, size.height) * 0.14
                        let drawW = max(1.0, size.width - pad * 2.0)
                        let drawH = max(1.0, size.height - pad * 2.0)
                        let lonSpan = max(maxLon - minLon, 0.008)
                        let latSpan = max(maxLat - minLat, 0.008)
                        func project(_ pt: RedactedGeoPoint) -> CGPoint {
                            CGPoint(
                                x: pad + CGFloat((pt.lonDeg - minLon) / lonSpan) * drawW,
                                y: pad + CGFloat(1.0 - (pt.latDeg - minLat) / latSpan) * drawH
                            )
                        }
                        var fogPath = Path()
                        fogPath.addRect(CGRect(origin: .zero, size: size))
                        for ring in unionGeo.revealedHoles where ring.count >= 3 {
                            fogPath.move(to: project(ring[0]))
                            for pt in ring.dropFirst() { fogPath.addLine(to: project(pt)) }
                            fogPath.closeSubpath()
                        }
                        context.fill(fogPath, with: .color(theme.mapFog.fog.color), style: FillStyle(eoFill: true))
                        for ring in unionGeo.frontierRings where ring.count >= 3 {
                            var contour = Path()
                            contour.move(to: project(ring[0]))
                            for pt in ring.dropFirst() { contour.addLine(to: project(pt)) }
                            contour.closeSubpath()
                            context.stroke(contour, with: .color(theme.mapFog.frontierHalo.color), style: StrokeStyle(lineWidth: sizing.borderStrong * 2.5, lineCap: .round, lineJoin: .round))
                            context.stroke(contour, with: .color(theme.mapFog.frontierStroke.color), style: StrokeStyle(lineWidth: sizing.borderStrong, lineCap: .round, lineJoin: .round))
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                    TvOverlayBadge(
                        leadingText: privacyText,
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
                    Text("\(regionName) · \(keyframe.dateLabelRu)")
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)

                    Text("+\(TraVerseUiStore.formatGroupedInt(keyframe.cumulativeHexCount)) \(TraVerseUiStore.russianHexWord(for: keyframe.cumulativeHexCount))")
                        .tvTextStyle(theme.typography.titleLarge)
                        .foregroundStyle(theme.colors.accentPrimary)

                    Text("\(kmText) · \(keyframe.cumulativeRideCount) поездок")
                        .tvTextStyle(theme.typography.metricInline)
                        .foregroundStyle(theme.colors.inkPrimary)

                    Text("TraVerse · Локальный атлас")
                        .tvTextStyle(theme.typography.captionMetric)
                        .foregroundStyle(theme.colors.inkTertiary)
                }
                .padding(theme.metrics.spacingLg)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(theme.colors.surfaceCard)
            }
            .clipShape(cardShape)
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(theme.colors.surfaceBase)
        .tvTheme(theme)
    }
}
