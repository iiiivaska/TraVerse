#if canImport(SwiftUI)
import SwiftUI

public struct TvManeuverBanner: View {
    @Environment(\.tvTheme) private var theme

    private let distanceText: String
    private let instructionText: String
    private let icon: TvIcon

    public init(
        distanceText: String,
        instructionText: String,
        icon: TvIcon = .turnRight
    ) {
        self.distanceText = distanceText
        self.instructionText = instructionText
        self.icon = icon
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isDark = theme.mode == .atlasDark
        let shape = RoundedRectangle(cornerRadius: sizing.maneuverRadius, style: .continuous)
        let iconShape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)
        let shadow = theme.elevation.floatingControl

        let bgColor = isDark ? theme.colors.surfaceDock : theme.colors.accentAmber
        let borderColor = isDark ? theme.colors.accentAmber : theme.colors.borderStrong
        let boxBg = isDark ? theme.colors.accentAmber : theme.colors.surfaceInversePill
        let boxInk = isDark ? theme.colors.accentAmberInk : theme.colors.inkInverse
        let distanceColor = isDark ? theme.colors.inkPrimary : theme.colors.accentAmberInk
        let instructionColor = isDark ? theme.colors.accentAmber : theme.colors.accentAmberInk

        HStack(spacing: sizing.spacingMediumPlus) {
            ZStack {
                iconShape.fill(boxBg)
                TvIconView(icon, size: sizing.iconHud, color: boxInk)
            }
            .frame(width: sizing.maneuverIconBox, height: sizing.maneuverIconBox)

            VStack(alignment: .leading, spacing: sizing.spacingTight) {
                Text(distanceText)
                    .tvTextStyle(theme.typography.displayHudManeuver)
                    .foregroundStyle(distanceColor)
                    .fixedSize(horizontal: false, vertical: true)

                Text(instructionText)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(instructionColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.leading, sizing.spacingMediumPlus)
        .padding(.trailing, theme.metrics.spacingLg + sizing.spacingTight)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(borderColor, lineWidth: sizing.borderStrong))
        .shadow(
            color: shadow.shadowColor.color.opacity(shadow.opacity),
            radius: shadow.blurRadius,
            x: shadow.offsetX,
            y: shadow.offsetY
        )
        .accessibilityElement(children: .combine)
    }
}

public enum TvMetricAccent: String, CaseIterable, Sendable, Equatable, Hashable {
    case primary
    case cobalt
    case red
}

public struct TvMetricCell: View {
    @Environment(\.tvTheme) private var theme

    private let value: String
    private let unit: String?
    private let label: String
    private let accent: TvMetricAccent

    public init(
        value: String,
        unit: String? = nil,
        label: String,
        accent: TvMetricAccent = .primary
    ) {
        self.value = value
        self.unit = unit
        self.label = label
        self.accent = accent
    }

    private var valueColor: Color {
        switch accent {
        case .primary: return theme.colors.inkPrimary
        case .cobalt: return theme.colors.accentCorridor
        case .red: return theme.colors.accentTimerRed
        }
    }

    private var labelColor: Color {
        accent == .red ? theme.colors.accentTimerRed : theme.colors.inkSecondary
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)

        VStack(alignment: .leading, spacing: sizing.spacingTight) {
            HStack(alignment: .firstTextBaseline, spacing: theme.metrics.spacingXs) {
                Text(value)
                    .tvTextStyle(theme.typography.monoMetricXl)
                    .foregroundStyle(valueColor)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)

                if let unit, !unit.isEmpty {
                    Text(unit)
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: true, vertical: false)
                }
            }

            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(labelColor)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

public enum TvStatusChipState: String, CaseIterable, Sendable, Equatable, Hashable {
    case active
    case paused
    case signalLost
}

public struct TvStatusChip: View {
    @Environment(\.tvTheme) private var theme

    private let label: String
    private let state: TvStatusChipState

    public init(label: String, state: TvStatusChipState = .active) {
        self.label = label
        self.state = state
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
        let shadow = theme.elevation.floatingControl

        let bgColor: Color = {
            switch state {
            case .active: return theme.colors.surfaceDock
            case .paused: return theme.colors.accentAmberTint
            case .signalLost: return theme.colors.accentTimerRedTint
            }
        }()
        let borderColor: Color = {
            switch state {
            case .active: return theme.colors.borderStrong
            case .paused: return theme.colors.accentAmberBorder
            case .signalLost: return theme.colors.accentTimerRed
            }
        }()
        let dotColor: Color = {
            switch state {
            case .active: return theme.colors.accentRecordGreen
            case .paused: return theme.colors.accentAmber
            case .signalLost: return theme.colors.accentTimerRed
            }
        }()
        let textColor: Color = state == .signalLost ? theme.colors.accentTimerRed : theme.colors.inkPrimary

        HStack(spacing: theme.metrics.spacingSm) {
            Circle()
                .fill(dotColor)
                .frame(width: sizing.statusDotSize, height: sizing.statusDotSize)
                .accessibilityHidden(true)

            Text(label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(textColor)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, theme.metrics.spacingSm)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(borderColor, lineWidth: sizing.borderMedium))
        .shadow(
            color: shadow.shadowColor.color.opacity(shadow.opacity),
            radius: shadow.blurRadius,
            x: shadow.offsetX,
            y: shadow.offsetY
        )
        .accessibilityElement(children: .combine)
    }
}

public struct TvOverlayBadge: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let leadingText: String
    private let trailingText: String?
    private let icon: TvIcon?
    private let surfacePreference: TvSurfaceGlassPreference
    private let overrideReduceTransparency: Bool?

    public init(
        leadingText: String,
        trailingText: String? = nil,
        icon: TvIcon? = .shield,
        surfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil
    ) {
        self.leadingText = leadingText
        self.trailingText = trailingText
        self.icon = icon
        self.surfacePreference = surfacePreference
        self.overrideReduceTransparency = overrideReduceTransparency
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)

        Group {
            if dynamicTypeSize.isAccessibilitySize, let trailingText, !trailingText.isEmpty {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    leadingCluster(sizing: sizing)
                    Text(trailingText)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
            } else {
                HStack(spacing: theme.metrics.spacingSm) {
                    leadingCluster(sizing: sizing)
                    if let trailingText, !trailingText.isEmpty {
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text(trailingText)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .foregroundStyle(theme.colors.inkMuted)
                            .multilineTextAlignment(.trailing)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
        }
        .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
        .padding(.vertical, sizing.spacingCompact)
        .frame(maxWidth: .infinity, alignment: .leading)
        .tvSurfaceGlass(
            role: .floatingControl,
            cornerRadius: sizing.actionBadgeRadius,
            preference: surfacePreference,
            overrideReduceTransparency: overrideReduceTransparency
        )
        .accessibilityElement(children: .combine)
    }

    private func leadingCluster(sizing: TvComponentSizing) -> some View {
        HStack(spacing: sizing.spacingCompact) {
            if let icon {
                TvIconView(icon, size: sizing.iconSm, color: theme.colors.accentCorridor)
            }
            Text(leadingText)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

public struct TvWarningActionCard: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let message: String
    private let primaryActionLabel: String
    private let secondaryActionLabel: String
    private let icon: TvIcon
    private let onPrimaryAction: () -> Void
    private let onSecondaryAction: () -> Void

    public init(
        title: String,
        message: String,
        primaryActionLabel: String,
        secondaryActionLabel: String,
        icon: TvIcon = .warning,
        onPrimaryAction: @escaping () -> Void = {},
        onSecondaryAction: @escaping () -> Void = {}
    ) {
        self.title = title
        self.message = message
        self.primaryActionLabel = primaryActionLabel
        self.secondaryActionLabel = secondaryActionLabel
        self.icon = icon
        self.onPrimaryAction = onPrimaryAction
        self.onSecondaryAction = onSecondaryAction
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        VStack(alignment: .leading, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
            HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                TvIconView(icon, size: sizing.iconMd, color: theme.colors.accentTimerRed)
                Text(title)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.accentTimerRed)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Text(message)
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            TvActionPairLayout(
                first: {
                    Button(action: onPrimaryAction) {
                        Text(primaryActionLabel)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkInverse)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
                            .padding(.vertical, theme.metrics.spacingMd)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceInversePill, in: buttonShape)
                    }
                    .buttonStyle(.plain)
                },
                second: {
                    Button(action: onSecondaryAction) {
                        Text(secondaryActionLabel)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
                            .padding(.vertical, theme.metrics.spacingMd)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceDock, in: buttonShape)
                            .overlay(buttonShape.strokeBorder(theme.colors.borderStrong, lineWidth: sizing.hairline))
                    }
                    .buttonStyle(.plain)
                }
            )
        }
        .padding(.horizontal, theme.metrics.spacingLg)
        .padding(.vertical, sizing.spacingMediumPlus)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.accentTimerRedTint, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.accentTimerRed, lineWidth: sizing.borderMedium))
    }
}
#endif
