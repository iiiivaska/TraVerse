#if canImport(SwiftUI)
import SwiftUI

public enum TvHoldActionMath {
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

    @State private var isHolding: Bool = false
    @State private var progress: Double = 0.0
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

    private var displayedProgress: Double {
        isMotionReduced ? TvHoldActionMath.discreteProgress(for: progress) : progress
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let baseBg = enabled ? theme.colors.accentPrimaryTint : theme.colors.surfaceElevated
        let baseInk = enabled ? theme.colors.accentPrimary : theme.colors.inkMuted
        let borderColor: Color = {
            if !enabled { return theme.colors.borderSubtle }
            return isSunlight ? theme.colors.borderStrong : theme.colors.accentPrimary
        }()
        let borderWidth: TvDimension = isSunlight ? sizing.borderStrong : sizing.hairline
        let labelText = (isHolding ? (holdingTitle ?? title) : title)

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
        .scaleEffect(isHolding && !isMotionReduced ? 0.98 : 1.0)
        .animation(TvMotion.resolved(TvMotion.hudPauseToggle, reduceMotion: isMotionReduced), value: isHolding)
        .opacity(enabled ? 1.0 : 0.65)
        .contentShape(shape)
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { _ in
                    guard enabled, !isHolding else { return }
                    startHold()
                }
                .onEnded { _ in
                    cancelHold()
                }
        )
        .onDisappear {
            cancelHold()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityHint("Hold to confirm")
        .accessibilityValue(isHolding ? "\(Int((displayedProgress * 100.0).rounded()))%" : "")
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
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, theme.metrics.spacingLg)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchHudPrimary)
    }

    private func startHold() {
        isHolding = true
        progress = 0.0
        holdTask?.cancel()
        let duration = holdDurationSeconds
        let stepNs: UInt64 = 16_000_000

        holdTask = Task { @MainActor in
            let startDate = Date()
            var previous = 0.0
            while !Task.isCancelled && isHolding {
                let elapsed = Date().timeIntervalSince(startDate)
                let current = TvHoldActionMath.progress(elapsedSeconds: elapsed, durationSeconds: duration)
                if let cue = TvHoldActionMath.hapticMilestone(previousProgress: previous, currentProgress: current) {
                    TvHaptics.trigger(cue)
                }
                progress = current
                previous = current
                if current >= 1.0 {
                    isHolding = false
                    onConfirm()
                    progress = 0.0
                    return
                }
                try? await Task.sleep(nanoseconds: stepNs)
            }
        }
    }

    private func cancelHold() {
        holdTask?.cancel()
        holdTask = nil
        isHolding = false
        progress = 0.0
    }
}
#endif
