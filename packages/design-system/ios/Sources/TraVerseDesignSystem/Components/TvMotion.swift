import Foundation
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SwiftUI)
import SwiftUI
#endif

public struct TvSpringSpec: Sendable, Equatable, Hashable {
    public let response: Double
    public let dampingFraction: Double

    public init(response: Double, dampingFraction: Double) {
        self.response = response
        self.dampingFraction = dampingFraction
    }

    #if canImport(SwiftUI)
    public var animation: Animation {
        .spring(response: response, dampingFraction: dampingFraction)
    }
    #endif
}

public struct TvTimingSpec: Sendable, Equatable, Hashable {
    public let durationSeconds: Double

    public init(durationSeconds: Double) {
        self.durationSeconds = durationSeconds
    }

    public var durationMilliseconds: Int {
        Int((durationSeconds * 1000.0).rounded())
    }
}

public enum TvHapticCue: String, CaseIterable, Sendable, Equatable, Hashable {
    case lightImpact
    case mediumImpact
    case heavyImpact
    case selection
    case success
    case warning
}

public enum TvMotion {
    // 12 canonical Operate Mode motion parameters (160ms - 400ms, Reduce Motion -> 150ms crossfade).
    public static let reduceMotionCrossfade = TvTimingSpec(durationSeconds: 0.15)

    // 1. Sheet detent transition (Peek <-> Half <-> Full)
    public static let sheetDetent = TvSpringSpec(response: 0.36, dampingFraction: 0.86)
    // 2. Route mode entry (Tab Bar hide + compact sheet)
    public static let routeModeTransition = TvSpringSpec(response: 0.34, dampingFraction: 0.88)
    // 3. Waypoint pin drop / lift
    public static let waypointPin = TvSpringSpec(response: 0.28, dampingFraction: 0.72)
    // 4. Active telemetry HUD entry
    public static let activeHudEnter = TvSpringSpec(response: 0.40, dampingFraction: 0.88)
    // 5. Pause / Resume 64pt button tap
    public static let hudPauseToggle = TvSpringSpec(response: 0.26, dampingFraction: 0.82)
    // 6. Hold 1.5s confirmation duration & progressive haptic milestones (0.5s, 1.0s, 1.5s)
    public static let holdConfirm = TvTimingSpec(durationSeconds: 1.50)
    public static let holdTickThresholds: [Double] = [1.0 / 3.0, 2.0 / 3.0, 1.0]
    // 7. Fog alpha reveal dissolve
    public static let fogReveal = TvTimingSpec(durationSeconds: 0.36)
    // 8. Elevation profile direct scrubbing (0ms immediate tracking)
    public static let elevationScrub = TvTimingSpec(durationSeconds: 0.0)
    // 9. Tab bar switch
    public static let tabSwitch = TvTimingSpec(durationSeconds: 0.16)
    // 10. Vehicle profile morph
    public static let profileMorph = TvSpringSpec(response: 0.32, dampingFraction: 0.84)
    // 11. Maintenance reset fill
    public static let maintenanceReset = TvSpringSpec(response: 0.34, dampingFraction: 0.85)
    // 12. Theme preset crossfade (Cube <-> Horizon <-> Vice)
    public static let themeCrossfade = TvTimingSpec(durationSeconds: 0.24)

    public static let allSpringSpecs: [TvSpringSpec] = [
        sheetDetent,
        routeModeTransition,
        waypointPin,
        activeHudEnter,
        hudPauseToggle,
        profileMorph,
        maintenanceReset
    ]

    public static func resolvedDurationSeconds(_ spec: TvTimingSpec, reduceMotion: Bool) -> Double {
        let clamped = max(0.0, spec.durationSeconds)
        if reduceMotion {
            return min(clamped, reduceMotionCrossfade.durationSeconds)
        }
        return clamped
    }

    #if canImport(SwiftUI)
    public static func resolved(_ spec: TvSpringSpec, reduceMotion: Bool) -> Animation {
        if reduceMotion {
            return .easeInOut(duration: reduceMotionCrossfade.durationSeconds)
        }
        return spec.animation
    }

    public static func resolvedEaseOut(_ spec: TvTimingSpec, reduceMotion: Bool) -> Animation {
        .easeOut(duration: resolvedDurationSeconds(spec, reduceMotion: reduceMotion))
    }

    public static func resolvedEaseInOut(_ spec: TvTimingSpec, reduceMotion: Bool) -> Animation {
        .easeInOut(duration: resolvedDurationSeconds(spec, reduceMotion: reduceMotion))
    }
    #endif
}

public enum TvHaptics {
    public static func trigger(_ cue: TvHapticCue) {
        #if canImport(UIKit) && !os(watchOS)
        DispatchQueue.main.async { triggerNow(cue) }
        #endif
    }

    @MainActor
    public static func triggerNow(_ cue: TvHapticCue) {
        #if canImport(UIKit) && !os(watchOS)
        switch cue {
        case .lightImpact:
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        case .mediumImpact:
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        case .heavyImpact:
            UIImpactFeedbackGenerator(style: .heavy).impactOccurred()
        case .selection:
            UISelectionFeedbackGenerator().selectionChanged()
        case .success:
            UINotificationFeedbackGenerator().notificationOccurred(.success)
        case .warning:
            UINotificationFeedbackGenerator().notificationOccurred(.warning)
        }
        #endif
    }
}
