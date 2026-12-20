#if canImport(SwiftUI)
import SwiftUI

public enum TvHoldGesturePhase: Equatable, Sendable {
    case idle
    case insideBounds
    case outsideBounds
}

public enum TvHoldActionMath {
    public static let restingBorderOpacity: Double = 0.45
    public static let holdingBorderOpacity: Double = 1.0
    public static let minimumLabelScaleFactor: CGFloat = 0.85

    public static func borderOpacity(isActivelyHolding: Bool) -> Double {
        isActivelyHolding ? holdingBorderOpacity : restingBorderOpacity
    }

    public static func progress(elapsedSeconds: Double, durationSeconds: Double) -> Double {
        guard elapsedSeconds.isFinite, durationSeconds.isFinite, durationSeconds > 0 else {
            return 0.0
        }
        return min(max(elapsedSeconds / durationSeconds, 0.0), 1.0)
    }

    public static func hapticMilestone(previousProgress: Double, currentProgress: Double) -> TvHapticCue? {
        guard currentProgress > previousProgress else { return nil }
        let thresholds = TvMotion.holdTickThresholds
        if thresholds.count >= 3 {
            if previousProgress < thresholds[2] && currentProgress >= thresholds[2] {
                return .success
            }
            if previousProgress < thresholds[1] && currentProgress >= thresholds[1] {
                return .mediumImpact
            }
            if previousProgress < thresholds[0] && currentProgress >= thresholds[0] {
                return .lightImpact
            }
        }
        return nil
    }

    public static func discreteProgress(for progress: Double) -> Double {
        let clamped = min(max(progress, 0.0), 1.0)
        if clamped >= 1.0 { return 1.0 }
        if clamped >= (2.0 / 3.0) { return 2.0 / 3.0 }
        if clamped >= (1.0 / 3.0) { return 1.0 / 3.0 }
        return 0.0
    }

    public static func isPointWithinHoldBounds(
        location: CGPoint,
        size: CGSize,
        slop: CGFloat = 0
    ) -> Bool {
        guard size.width > 0, size.height > 0 else { return false }
        let safeSlop = max(slop, 0)
        let bounds = CGRect(origin: .zero, size: size).insetBy(dx: -safeSlop, dy: -safeSlop)
        return bounds.contains(location)
    }

    public static func resolveGesturePhase(
        isGestureActive: Bool,
        location: CGPoint,
        boundsSize: CGSize,
        slop: CGFloat = 0
    ) -> TvHoldGesturePhase {
        guard isGestureActive else { return .idle }
        return isPointWithinHoldBounds(location: location, size: boundsSize, slop: slop)
            ? .insideBounds
            : .outsideBounds
    }

    public static func shouldContinueHold(
        isGestureActive: Bool,
        enabled: Bool,
        hasConfirmedCurrentGesture: Bool,
        location: CGPoint,
        boundsSize: CGSize,
        slop: CGFloat = 0
    ) -> Bool {
        guard enabled, !hasConfirmedCurrentGesture else { return false }
        return resolveGesturePhase(
            isGestureActive: isGestureActive,
            location: location,
            boundsSize: boundsSize,
            slop: slop
        ) == .insideBounds
    }
}

public struct TvHoldActionButton: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion

    private let title: String
    private let holdingTitle: String?
    private let icon: TvIcon
    private let holdDurationSeconds: Double
    private let enabled: Bool
    private let overrideReduceMotion: Bool?
    private let onConfirm: () -> Void

    // WHY / INVARIANT: @GestureState resets automatically to .idle on iOS system gesture
    // cancellation (.cancelled — Notification Center, Control Center, Home swipe), ensuring
    // holdTask is always cancelled and never fires onConfirm() spuriously. Keeping .insideBounds
    // / .outsideBounds distinct from .idle also prevents re-triggering while the finger stays down.
    @GestureState private var gesturePhase: TvHoldGesturePhase = .idle
    @State private var buttonSize: CGSize = .zero
    @State private var progress: Double = 0.0
    @State private var hasConfirmedCurrentGesture: Bool = false
    @State private var holdGeneration: Int = 0
    @State private var holdTask: Task<Void, Never>?

    public init(
        title: String,
        holdingTitle: String? = nil,
        icon: TvIcon = .finishFlag,
        holdDurationSeconds: Double = TvMotion.holdConfirm.durationSeconds,
        enabled: Bool = true,
        overrideReduceMotion: Bool? = nil,
        onConfirm: @escaping () -> Void = {}
    ) {
        self.title = title
        self.holdingTitle = holdingTitle
        self.icon = icon
        self.holdDurationSeconds = max(holdDurationSeconds, 0.25)
        self.enabled = enabled
        self.overrideReduceMotion = overrideReduceMotion
        self.onConfirm = onConfirm
    }

    public var isMotionReduced: Bool {
        overrideReduceMotion ?? systemReduceMotion
    }

    private var isActivelyHolding: Bool {
        gesturePhase == .insideBounds && enabled && !hasConfirmedCurrentGesture
    }

    private var displayedProgress: Double {
        isMotionReduced ? TvHoldActionMath.discreteProgress(for: progress) : progress
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let baseBg = enabled ? theme.colors.accentPrimaryTint : theme.colors.surfaceElevated
        let baseInk = enabled ? theme.colors.inkPrimary : theme.colors.inkMuted
        let borderColor: Color = enabled
            ? theme.colors.accentPrimary.opacity(TvHoldActionMath.borderOpacity(isActivelyHolding: isActivelyHolding))
            : theme.colors.borderSubtle
        let borderWidth: TvDimension = sizing.borderMedium
        let labelText = (isActivelyHolding ? (holdingTitle ?? title) : title)

        ZStack {
            shape.fill(baseBg)

            GeometryReader { proxy in
                Rectangle()
                    .fill(theme.colors.accentPrimary)
                    .frame(width: proxy.size.width * displayedProgress, height: proxy.size.height)
                    .animation(
                        isMotionReduced
                            ? TvMotion.resolvedEaseInOut(TvMotion.reduceMotionCrossfade, reduceMotion: true)
                            : nil,
                        value: displayedProgress
                    )
                    .onAppear { buttonSize = proxy.size }
                    .onChange(of: proxy.size) { newSize in
                        buttonSize = newSize
                    }
            }
            .clipShape(shape)

            labelRow(text: labelText, color: baseInk, sizing: sizing)

            labelRow(text: labelText, color: theme.colors.inkOnAccent, sizing: sizing)
                .mask(
                    GeometryReader { proxy in
                        Rectangle()
                            .frame(width: proxy.size.width * displayedProgress, height: proxy.size.height)
                    }
                )
        }
        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary)
        .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
        .scaleEffect(isActivelyHolding && !isMotionReduced ? 0.98 : 1.0)
        .animation(TvMotion.resolved(TvMotion.hudPauseToggle, reduceMotion: isMotionReduced), value: isActivelyHolding)
        .opacity(enabled ? 1.0 : 0.65)
        .contentShape(shape)
        .gesture(
            DragGesture(minimumDistance: 0)
                .updating($gesturePhase) { value, state, _ in
                    state = TvHoldActionMath.resolveGesturePhase(
                        isGestureActive: true,
                        location: value.location,
                        boundsSize: buttonSize
                    )
                }
                .onEnded { _ in
                    hasConfirmedCurrentGesture = false
                    cancelHold()
                }
        )
        .onChange(of: gesturePhase) { phase in
            switch phase {
            case .insideBounds:
                if enabled && !hasConfirmedCurrentGesture {
                    startHold()
                } else {
                    cancelHold()
                }
            case .outsideBounds:
                cancelHold()
            case .idle:
                hasConfirmedCurrentGesture = false
                cancelHold()
            }
        }
        .onChange(of: enabled) { isEnabled in
            if !isEnabled {
                hasConfirmedCurrentGesture = false
                cancelHold()
            }
        }
        .onDisappear {
            hasConfirmedCurrentGesture = false
            cancelHold()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityHint("Hold to confirm")
        .accessibilityValue(isActivelyHolding ? "\(Int((displayedProgress * 100.0).rounded()))%" : "")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction {
            guard enabled else { return }
            TvHaptics.trigger(.success)
            onConfirm()
        }
    }

    private func labelRow(text: String, color: Color, sizing: TvComponentSizing) -> some View {
        HStack(spacing: theme.metrics.spacingSm) {
            TvIconView(icon, size: sizing.iconLg, color: color, weight: .semibold)
            Text(text)
                .tvTextStyle(theme.typography.buttonLabel)
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(TvHoldActionMath.minimumLabelScaleFactor)
                .multilineTextAlignment(.center)
        }
        .padding(.horizontal, theme.metrics.spacingLg)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary)
    }

    private func startHold() {
        guard holdTask == nil, enabled, !hasConfirmedCurrentGesture else { return }
        holdGeneration &+= 1
        let generation = holdGeneration
        progress = 0.0
        let duration = holdDurationSeconds
        let stepNs: UInt64 = 16_000_000

        holdTask = Task { @MainActor in
            let startDate = Date()
            var previous = 0.0
            while !Task.isCancelled && holdGeneration == generation && gesturePhase == .insideBounds && enabled {
                let elapsed = Date().timeIntervalSince(startDate)
                let current = TvHoldActionMath.progress(elapsedSeconds: elapsed, durationSeconds: duration)
                if let cue = TvHoldActionMath.hapticMilestone(previousProgress: previous, currentProgress: current) {
                    TvHaptics.trigger(cue)
                }
                progress = current
                previous = current
                if current >= 1.0 {
                    guard !Task.isCancelled, holdGeneration == generation, gesturePhase == .insideBounds, enabled else {
                        return
                    }
                    hasConfirmedCurrentGesture = true
                    holdTask = nil
                    progress = 0.0
                    onConfirm()
                    return
                }
                do {
                    try await Task.sleep(nanoseconds: stepNs)
                } catch {
                    return
                }
            }
            if holdGeneration == generation {
                progress = 0.0
                holdTask = nil
            }
        }
    }

    private func cancelHold() {
        holdGeneration &+= 1
        holdTask?.cancel()
        holdTask = nil
        progress = 0.0
    }
}
#endif
