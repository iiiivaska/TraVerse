import Foundation

public enum RideLiveActivityPhase: String, Codable, Equatable, Hashable, Sendable {
    case recording = "RECORDING"
    case paused = "PAUSED"
    case finalizing = "FINALIZING"
}

public enum RideLiveActivityManeuverSymbol: String, Codable, Equatable, Hashable, Sendable {
    case straight = "STRAIGHT"
    case slightLeft = "SLIGHT_LEFT"
    case turnLeft = "TURN_LEFT"
    case sharpLeft = "SHARP_LEFT"
    case slightRight = "SLIGHT_RIGHT"
    case turnRight = "TURN_RIGHT"
    case sharpRight = "SHARP_RIGHT"
    case uTurn = "U_TURN"
    case arrive = "ARRIVE"
    case freeRide = "FREE_RIDE"
}

// INVARIANT: ADR-006 §5.2 & Apple 5.1.3 — strictly aggregate scalar metrics and generic turn directions;
// ZERO coordinates, ZERO H3 cell IDs, ZERO street names, and ZERO HealthKit data.
public struct RideLiveActivityState: Codable, Equatable, Hashable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public static let deepLinkURLString = "traverse://ride/hud"

    public static var deepLinkURL: URL {
        URL(string: deepLinkURLString)!
    }

    public let phase: RideLiveActivityPhase
    public let elapsedActiveMs: Int64
    public let chronometerBaseDate: Date
    public let elapsedStaticText: String
    public let distanceKmText: String
    public let speedKmhText: String
    public let newHexCount: Int
    public let maneuverSymbol: RideLiveActivityManeuverSymbol
    public let maneuverDistanceText: String
    public let maneuverInstructionText: String

    public init(
        phase: RideLiveActivityPhase,
        elapsedActiveMs: Int64,
        chronometerBaseDate: Date,
        elapsedStaticText: String,
        distanceKmText: String,
        speedKmhText: String,
        newHexCount: Int,
        maneuverSymbol: RideLiveActivityManeuverSymbol,
        maneuverDistanceText: String,
        maneuverInstructionText: String
    ) {
        self.phase = phase
        self.elapsedActiveMs = max(0, elapsedActiveMs)
        self.chronometerBaseDate = chronometerBaseDate
        self.elapsedStaticText = elapsedStaticText
        self.distanceKmText = distanceKmText
        self.speedKmhText = speedKmhText
        self.newHexCount = max(0, newHexCount)
        self.maneuverSymbol = maneuverSymbol
        self.maneuverDistanceText = maneuverDistanceText
        self.maneuverInstructionText = maneuverInstructionText
    }

    public var description: String {
        "RideLiveActivityState(<redacted>)"
    }

    public var debugDescription: String {
        "RideLiveActivityState(<redacted>)"
    }
}

public enum RideLiveActivityUpdatePolicy {
    public static let cruiseMinUpdateIntervalMs: Int64 = 5_000
    public static let minDistanceUpdateIntervalMs: Int64 = 2_000
    public static let minDistanceDeltaMeters: Double = 50.0

    public static func shouldPushUpdate(
        previous: RideLiveActivityState?,
        next: RideLiveActivityState,
        previousDistanceMeters: Double,
        nextDistanceMeters: Double,
        elapsedSinceLastPushMs: Int64
    ) -> Bool {
        guard let previous else { return true }
        if previous.phase != next.phase { return true }
        if previous.newHexCount != next.newHexCount { return true }
        if previous.maneuverSymbol != next.maneuverSymbol { return true }
        if elapsedSinceLastPushMs >= cruiseMinUpdateIntervalMs { return true }
        if previousDistanceMeters.isFinite,
           nextDistanceMeters.isFinite,
           abs(nextDistanceMeters - previousDistanceMeters) >= minDistanceDeltaMeters,
           elapsedSinceLastPushMs >= minDistanceUpdateIntervalMs {
            return true
        }
        return false
    }
}

public enum RideLiveActivityTelemetryFormatter {
    private static let metersPerKm: Double = 1_000.0

    public static func makeState(
        phase: RideLiveActivityPhase,
        elapsedActiveMs: Int64,
        nowEpochMs: Int64,
        distanceMeters: Double,
        speedKmh: Double,
        newHexCount: Int,
        maneuverSymbol: RideLiveActivityManeuverSymbol = .freeRide,
        distanceToNextManeuverMeters: Double? = nil
    ) -> RideLiveActivityState {
        let safeElapsedMs = max(0, elapsedActiveMs)
        let safeNowMs = max(0, nowEpochMs)
        let baseEpochMs = max(0, safeNowMs - safeElapsedMs)
        let baseDate = Date(timeIntervalSince1970: Double(baseEpochMs) / 1_000.0)

        let safeDistanceMeters = (distanceMeters.isFinite && distanceMeters >= 0.0) ? distanceMeters : 0.0
        let safeSpeedKmh = (speedKmh.isFinite && speedKmh >= 0.0) ? speedKmh : 0.0
        let safeHexCount = max(0, newHexCount)

        let maneuverDistanceText: String = {
            guard maneuverSymbol != .freeRide else { return "" }
            return formatManeuverDistanceRu(distanceToNextManeuverMeters)
        }()

        return RideLiveActivityState(
            phase: phase,
            elapsedActiveMs: safeElapsedMs,
            chronometerBaseDate: baseDate,
            elapsedStaticText: formatElapsedDuration(elapsedMs: safeElapsedMs),
            distanceKmText: formatOneDecimal(safeDistanceMeters / metersPerKm),
            speedKmhText: formatOneDecimal(safeSpeedKmh),
            newHexCount: safeHexCount,
            maneuverSymbol: maneuverSymbol,
            maneuverDistanceText: maneuverDistanceText,
            maneuverInstructionText: formatInstructionRu(phase: phase, symbol: maneuverSymbol)
        )
    }

    public static func formatElapsedDuration(elapsedMs: Int64) -> String {
        let totalSeconds = max(0, elapsedMs) / 1_000
        let hours = totalSeconds / 3_600
        let minutes = (totalSeconds % 3_600) / 60
        let seconds = totalSeconds % 60
        if hours > 0 {
            return String(format: "%lld:%02lld:%02lld", hours, minutes, seconds)
        }
        return String(format: "%02lld:%02lld", minutes, seconds)
    }

    public static func formatManeuverDistanceRu(_ distanceMeters: Double?) -> String {
        guard let distanceMeters, distanceMeters.isFinite, distanceMeters >= 0.0 else { return "" }
        if distanceMeters >= metersPerKm {
            return "\(formatOneDecimal(distanceMeters / metersPerKm)) км"
        }
        let rounded: Int
        if distanceMeters >= 100.0 {
            rounded = max(10, Int((distanceMeters / 10.0).rounded()) * 10)
        } else {
            rounded = max(0, Int((distanceMeters / 5.0).rounded()) * 5)
        }
        if rounded >= 1_000 {
            return "1.0 км"
        }
        return "\(rounded) м"
    }

    public static func formatInstructionRu(
        phase: RideLiveActivityPhase,
        symbol: RideLiveActivityManeuverSymbol
    ) -> String {
        switch phase {
        case .paused:
            return "Пауза"
        case .finalizing:
            return "Сохранение"
        case .recording:
            switch symbol {
            case .freeRide: return "Запись заезда"
            case .straight: return "Прямо"
            case .slightLeft: return "Левее"
            case .turnLeft: return "Налево"
            case .sharpLeft: return "Резко налево"
            case .slightRight: return "Правее"
            case .turnRight: return "Направо"
            case .sharpRight: return "Резко направо"
            case .uTurn: return "Разворот"
            case .arrive: return "Финиш"
            }
        }
    }

    public static func formatOneDecimal(_ value: Double) -> String {
        let clamped = min(max(value.isFinite ? value : 0.0, 0.0), 999_999.9)
        let tenths = max(0, Int64((clamped * 10.0).rounded()))
        let whole = tenths / 10
        let frac = tenths % 10
        return "\(whole).\(frac)"
    }
}

#if canImport(ActivityKit) && os(iOS)
import ActivityKit

public struct RideLiveActivityAttributes: ActivityAttributes, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    public typealias ContentState = RideLiveActivityState

    public let rideSessionTag: String

    public init(rideSessionTag: String) {
        self.rideSessionTag = rideSessionTag
    }

    public var description: String {
        "RideLiveActivityAttributes(<redacted>)"
    }

    public var debugDescription: String {
        "RideLiveActivityAttributes(<redacted>)"
    }
}
#endif
