#if canImport(SwiftUI)
import SwiftUI

public enum TvPrimaryButtonState: String, CaseIterable, Sendable, Equatable, Hashable {
    case `default`
    case pressed
    case disabled
    case loading
}

public struct TvPrimaryButton: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let state: TvPrimaryButtonState
    private let trailingIcon: TvIcon
    private let action: () -> Void

    public init(
        title: String,
        state: TvPrimaryButtonState = .default,
        trailingIcon: TvIcon = .arrowRight,
        action: @escaping () -> Void = {}
    ) {
        self.title = title
        self.state = state
        self.trailingIcon = trailingIcon
        self.action = action
    }

    private var isInteractive: Bool {
        state == .default || state == .pressed
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        Button(action: action) {
            content(sizing: sizing)
        }
        .buttonStyle(TvPrimaryButtonStyle(theme: theme, state: state, sizing: sizing))
        .disabled(!isInteractive)
        .accessibilityLabel(title)
        .accessibilityValue(state == .loading ? "Loading" : "")
    }

    private func content(sizing: TvComponentSizing) -> some View {
        let isSunlight = theme.isOpaqueSurfaceRequired
        let isDisabled = state == .disabled
        let titleColor: Color = {
            if isDisabled { return theme.colors.inkMuted }
            return isSunlight ? theme.colors.accentAmberInk : theme.colors.inkInverse
        }()
        let badgeBg: Color = {
            if isDisabled { return theme.colors.surfaceCard }
            return isSunlight ? theme.colors.surfaceInversePill : theme.colors.accentAmber
        }()
        let badgeInk: Color = {
            if isDisabled { return theme.colors.inkMuted }
            return isSunlight ? theme.colors.inkInverse : theme.colors.accentAmberInk
        }()

        return HStack(spacing: theme.metrics.spacingMd) {
            Text(title)
                .tvTextStyle(theme.typography.monoLabel)
                .fontWeight(.bold)
                .foregroundStyle(titleColor)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)

            ZStack {
                RoundedRectangle(cornerRadius: sizing.actionBadgeRadius, style: .continuous)
                    .fill(badgeBg)
                if state == .loading {
                    TvSpinnerView(size: sizing.iconMd, color: badgeInk)
                } else {
                    TvIconView(trailingIcon, size: sizing.iconMd, color: badgeInk)
                }
            }
            .frame(width: sizing.actionBadgeSize, height: sizing.actionBadgeSize)
        }
        .padding(.leading, theme.metrics.spacingXl)
        .padding(.trailing, sizing.spacingCompact + theme.metrics.spacingXs)
        .padding(.vertical, theme.metrics.spacingSm)
        .frame(maxWidth: .infinity, minHeight: sizing.buttonPrimaryHeight)
    }
}

private struct TvPrimaryButtonStyle: ButtonStyle {
    let theme: TvTheme
    let state: TvPrimaryButtonState
    let sizing: TvComponentSizing

    func makeBody(configuration: Configuration) -> some View {
        let isSunlight = theme.isOpaqueSurfaceRequired
        let isDisabled = state == .disabled
        let isPressed = state == .pressed || (configuration.isPressed && state == .default)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        let bgColor: Color = {
            if isDisabled { return theme.colors.surfaceElevated }
            return isSunlight ? theme.colors.accentAmber : theme.colors.surfaceInversePill
        }()
        let borderColor: Color = (isSunlight && !isDisabled) ? theme.colors.borderStrong : Color.clear
        let borderWidth: TvDimension = (isSunlight && !isDisabled) ? sizing.borderMedium : 0
        let opacity: Double = isDisabled ? 0.72 : (isPressed ? 0.88 : 1.0)

        return configuration.label
            .background(bgColor, in: shape)
            .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
            .opacity(opacity)
    }
}

public enum TvSecondaryButtonState: String, CaseIterable, Sendable, Equatable, Hashable {
    case `default`
    case disabled
}

public struct TvSecondaryButton: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let state: TvSecondaryButtonState
    private let action: () -> Void

    public init(
        title: String,
        state: TvSecondaryButtonState = .default,
        action: @escaping () -> Void = {}
    ) {
        self.title = title
        self.state = state
        self.action = action
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isDisabled = state == .disabled
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)

        Button(action: action) {
            Text(title)
                .tvTextStyle(theme.typography.monoLabel)
                .fontWeight(.bold)
                .foregroundStyle(isDisabled ? theme.colors.inkMuted : theme.colors.inkPrimary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, theme.metrics.spacingLg)
                .padding(.vertical, theme.metrics.spacingMd)
                .frame(maxWidth: .infinity, minHeight: sizing.buttonSecondaryHeight)
                .background(theme.colors.surfaceCard, in: shape)
                .overlay(
                    shape.strokeBorder(
                        isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                        lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
                    )
                )
                .opacity(isDisabled ? (isSunlight ? 0.72 : 0.55) : 1.0)
        }
        .buttonStyle(.plain)
        .disabled(isDisabled)
        .accessibilityLabel(title)
    }
}

public enum TvRoundHudButtonRole: String, CaseIterable, Sendable, Equatable, Hashable {
    case primary
    case secondary
}

public struct TvRoundHudButton: View {
    @Environment(\.tvTheme) private var theme

    private let icon: TvIcon
    private let role: TvRoundHudButtonRole
    private let accessibilityLabelText: String
    private let action: () -> Void

    public init(
        icon: TvIcon,
        role: TvRoundHudButtonRole = .primary,
        accessibilityLabel: String,
        action: @escaping () -> Void = {}
    ) {
        self.icon = icon
        self.role = role
        self.accessibilityLabelText = accessibilityLabel
        self.action = action
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isPrimary = role == .primary
        let isSunlight = theme.isOpaqueSurfaceRequired
        let diameter = isPrimary ? theme.metrics.touchHudPrimary : theme.metrics.touchHudSecondary
        let iconSize = isPrimary ? sizing.iconXl : sizing.iconLg
        let fillColor = isPrimary ? theme.colors.accentAmber : theme.colors.surfaceElevated
        let inkColor = isPrimary ? theme.colors.accentAmberInk : theme.colors.inkPrimary
        let borderColor: Color = (isPrimary || isSunlight) ? theme.colors.borderStrong : theme.colors.borderSubtle
        let borderWidth: TvDimension = isSunlight ? (isPrimary ? sizing.borderStrong : sizing.borderMedium) : sizing.hairline
        let shadow = theme.elevation.floatingControl

        Button(action: action) {
            TvIconView(icon, size: iconSize, color: inkColor)
                .frame(width: diameter, height: diameter)
                .background(fillColor, in: Circle())
                .overlay(Circle().strokeBorder(borderColor, lineWidth: borderWidth))
                .shadow(
                    color: isPrimary ? shadow.shadowColor.color.opacity(shadow.opacity) : Color.clear,
                    radius: isPrimary ? shadow.blurRadius : 0,
                    x: shadow.offsetX,
                    y: isPrimary ? shadow.offsetY : 0
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabelText)
    }
}

public enum TvPillSelection: String, CaseIterable, Sendable, Equatable, Hashable {
    case left
    case right
}

public struct TvPillSwitcher: View {
    @Environment(\.tvTheme) private var theme

    private let leftTitle: String
    private let rightTitle: String
    private let selection: TvPillSelection
    private let onSelect: (TvPillSelection) -> Void

    public init(
        leftTitle: String,
        rightTitle: String,
        selection: TvPillSelection,
        onSelect: @escaping (TvPillSelection) -> Void = { _ in }
    ) {
        self.leftTitle = leftTitle
        self.rightTitle = rightTitle
        self.selection = selection
        self.onSelect = onSelect
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let outerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        HStack(spacing: theme.metrics.spacingXs) {
            segmentButton(title: leftTitle, segment: .left)
            segmentButton(title: rightTitle, segment: .right)
        }
        .padding(theme.metrics.spacingXs)
        .frame(minHeight: theme.metrics.touchMin)
        .background(theme.colors.surfaceCard, in: outerShape)
        .overlay(
            outerShape.strokeBorder(
                isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
            )
        )
    }

    private func segmentButton(title: String, segment: TvPillSelection) -> some View {
        let isActive = selection == segment
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        return Button(action: { onSelect(segment) }) {
            Text(title)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(isActive ? theme.colors.inkInverse : theme.colors.inkSecondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, theme.metrics.spacingSm)
                .padding(.vertical, theme.metrics.spacingSm)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                .background(isActive ? theme.colors.surfaceInversePill : Color.clear, in: pillShape)
                .contentShape(pillShape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isActive ? [.isSelected] : [])
    }
}

public struct TvTactileScrubber: View {
    @Environment(\.tvTheme) private var theme

    private let value: Double
    private let valueLabel: String
    private let tickCount: Int
    private let accessibilityLabelText: String
    private let onValueChange: (Double) -> Void
    private let onValueChangeEnded: ((Double) -> Void)?

    public init(
        value: Double,
        valueLabel: String,
        tickCount: Int = 11,
        accessibilityLabel: String = "Scrubber",
        onValueChange: @escaping (Double) -> Void = { _ in },
        onValueChangeEnded: ((Double) -> Void)? = nil
    ) {
        self.value = min(max(value, 0.0), 1.0)
        self.valueLabel = valueLabel
        self.tickCount = max(tickCount, 2)
        self.accessibilityLabelText = accessibilityLabel
        self.onValueChange = onValueChange
        self.onValueChangeEnded = onValueChangeEnded
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let clamped = value

        HStack(spacing: theme.metrics.spacingMd) {
            GeometryReader { proxy in
                let width = max(proxy.size.width, sizing.scrubberThumbSize)
                let usableWidth = max(width - sizing.scrubberThumbSize, 1)
                let activeWidth = sizing.scrubberThumbSize / 2 + usableWidth * clamped

                ZStack(alignment: .leading) {
                    Canvas { context, canvasSize in
                        let midY = canvasSize.height / 2
                        let trackH = sizing.progressHeight
                        let trackRect = CGRect(x: 0, y: midY - trackH / 2, width: canvasSize.width, height: trackH)
                        context.fill(
                            Path(roundedRect: trackRect, cornerRadius: trackH / 2),
                            with: .color(theme.colors.surfaceElevated)
                        )

                        let activeRect = CGRect(x: 0, y: midY - trackH / 2, width: min(activeWidth, canvasSize.width), height: trackH)
                        context.fill(
                            Path(roundedRect: activeRect, cornerRadius: trackH / 2),
                            with: .color(theme.colors.surfaceInversePill)
                        )

                        let tickD = sizing.scrubberTickSize
                        let inset = sizing.scrubberThumbSize / 2
                        let span = max(canvasSize.width - inset * 2, 1)
                        for idx in 0..<tickCount {
                            let fraction = Double(idx) / Double(max(tickCount - 1, 1))
                            let x = inset + span * fraction
                            let dotRect = CGRect(x: x - tickD / 2, y: midY - tickD / 2, width: tickD, height: tickD)
                            let tickColor = fraction <= clamped ? theme.colors.inkInverse : theme.colors.inkMuted
                            context.fill(Path(ellipseIn: dotRect), with: .color(tickColor))
                        }
                    }

                    Circle()
                        .fill(theme.colors.surfaceInversePill)
                        .overlay(Circle().strokeBorder(theme.colors.surfaceDock, lineWidth: sizing.borderStrong))
                        .frame(width: sizing.scrubberThumbSize, height: sizing.scrubberThumbSize)
                        .offset(x: usableWidth * clamped)
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { gesture in
                            let next = min(max((gesture.location.x - sizing.scrubberThumbSize / 2) / usableWidth, 0.0), 1.0)
                            onValueChange(next)
                        }
                        .onEnded { gesture in
                            let finalValue = min(max((gesture.location.x - sizing.scrubberThumbSize / 2) / usableWidth, 0.0), 1.0)
                            onValueChange(finalValue)
                            onValueChangeEnded?(finalValue)
                        }
                )
            }
            .frame(height: theme.metrics.touchMin)

            Text(valueLabel)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: true, vertical: false)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityLabelText)
        .accessibilityValue(valueLabel)
        .accessibilityAdjustableAction { direction in
            let step = 1.0 / Double(max(tickCount - 1, 1))
            switch direction {
            case .increment:
                let next = min(clamped + step, 1.0)
                onValueChange(next)
                onValueChangeEnded?(next)
            case .decrement:
                let next = max(clamped - step, 0.0)
                onValueChange(next)
                onValueChangeEnded?(next)
            @unknown default:
                break
            }
        }
    }
}

public struct TvInverseHeaderPill: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let title: String
    private let value: String

    public init(title: String, value: String) {
        self.title = title
        self.value = value
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(title)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkInverse)
                        .fixedSize(horizontal: false, vertical: true)
                    Text(value)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkInverse)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(spacing: theme.metrics.spacingSm) {
                    Text(title)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkInverse)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: theme.metrics.spacingSm)
                    Text(value)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkInverse)
                        .multilineTextAlignment(.trailing)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, theme.metrics.spacingSm)
        .frame(maxWidth: .infinity, minHeight: sizing.inversePillHeight)
        .background(theme.colors.surfaceInversePill, in: shape)
    }
}

public enum TvLeaderRowAccent: String, CaseIterable, Sendable, Equatable, Hashable {
    case `default`
    case cobalt
    case amber
    case red
}

public struct TvLeaderRow: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let label: String
    private let value: String
    private let accent: TvLeaderRowAccent

    public init(label: String, value: String, accent: TvLeaderRowAccent = .default) {
        self.label = label
        self.value = value
        self.accent = accent
    }

    // INVARIANT: Amber on light/sunlight surfaces fails WCAG AA (2.03:1); use high-contrast amberInk text on amberTint badge.
    public static func resolvedValueColor(for accent: TvLeaderRowAccent, theme: TvTheme) -> TvColorRGBA {
        switch accent {
        case .default: return theme.rawColors.inkPrimary
        case .cobalt: return theme.rawColors.accentCorridor
        case .amber: return theme.mode == .atlasDark ? theme.rawColors.accentAmber : theme.rawColors.accentAmberInk
        case .red: return theme.rawColors.accentTimerRed
        }
    }

    private var valueColor: Color {
        Self.resolvedValueColor(for: accent, theme: theme).color
    }

    private var usesAmberBadge: Bool {
        accent == .amber && theme.mode != .atlasDark
    }

    @ViewBuilder
    private func valueLabelView(sizing: TvComponentSizing) -> some View {
        let text = Text(value)
            .tvTextStyle(theme.typography.monoLabel)
            .fontWeight(.bold)
            .foregroundStyle(valueColor)
            .multilineTextAlignment(.trailing)
            .fixedSize(horizontal: false, vertical: true)

        if usesAmberBadge {
            text
                .padding(.horizontal, sizing.spacingCompact)
                .padding(.vertical, sizing.spacingTight)
                .background(
                    theme.colors.accentAmberTint,
                    in: RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous)
                )
        } else {
            text
        }
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)

        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(label)
                        .tvTextStyle(theme.typography.monoLabel)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)
                    Rectangle()
                        .fill(theme.colors.borderSubtle)
                        .frame(height: sizing.hairline)
                    valueLabelView(sizing: sizing)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                HStack(alignment: .center, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
                    Text(label)
                        .tvTextStyle(theme.typography.monoLabel)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)

                    Rectangle()
                        .fill(theme.colors.borderSubtle)
                        .frame(minWidth: theme.metrics.spacingLg, maxWidth: .infinity, maxHeight: sizing.hairline)

                    valueLabelView(sizing: sizing)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }
}
#endif
