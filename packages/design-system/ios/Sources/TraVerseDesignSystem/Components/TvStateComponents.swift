#if canImport(SwiftUI)
import SwiftUI

public enum TvStatusBannerTone: String, CaseIterable, Sendable, Equatable, Hashable {
    case amber
    case info
    case success
}

public struct TvStatusBanner: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let message: String
    private let tone: TvStatusBannerTone

    public init(
        title: String,
        message: String,
        tone: TvStatusBannerTone = .amber
    ) {
        self.title = title
        self.message = message
        self.tone = tone
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)

        let bgColor: Color = {
            switch tone {
            case .amber: return theme.colors.accentAmberTint
            case .info: return theme.colors.accentCobaltTint
            case .success: return theme.colors.accentRecordGreenTint
            }
        }()
        let borderColor: Color = {
            switch tone {
            case .amber: return theme.colors.accentAmber
            case .info: return theme.colors.accentCorridor
            case .success: return theme.colors.accentRecordGreen
            }
        }()

        VStack(alignment: .leading, spacing: sizing.spacingTight) {
            Text(title)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text(message)
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(borderColor, lineWidth: sizing.borderMedium))
        .accessibilityElement(children: .combine)
    }
}

public struct TvAlertBanner: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let message: String
    private let icon: TvIcon

    public init(
        title: String,
        message: String,
        icon: TvIcon = .signalLost
    ) {
        self.title = title
        self.message = message
        self.icon = icon
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let iconShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
            ZStack {
                iconShape.fill(theme.colors.accentTimerRed)
                TvIconView(icon, size: sizing.iconLg, color: theme.colors.inkOnAccent)
            }
            .frame(width: sizing.alertIconBox, height: sizing.alertIconBox)

            VStack(alignment: .leading, spacing: sizing.spacingTight) {
                Text(title)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.accentTimerRed)
                    .fixedSize(horizontal: false, vertical: true)

                Text(message)
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkPrimary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.accentTimerRedTint, in: shape)
        .overlay(shape.strokeBorder(theme.colors.accentTimerRed, lineWidth: sizing.borderStrong))
        .accessibilityElement(children: .combine)
    }
}

public struct TvEmptyStateCard: View {
    @Environment(\.tvTheme) private var theme

    private let eyebrow: String
    private let title: String
    private let message: String
    private let primaryActionLabel: String
    private let secondaryActionLabel: String
    private let onPrimaryAction: () -> Void
    private let onSecondaryAction: () -> Void

    public init(
        eyebrow: String,
        title: String,
        message: String,
        primaryActionLabel: String,
        secondaryActionLabel: String,
        onPrimaryAction: @escaping () -> Void = {},
        onSecondaryAction: @escaping () -> Void = {}
    ) {
        self.eyebrow = eyebrow
        self.title = title
        self.message = message
        self.primaryActionLabel = primaryActionLabel
        self.secondaryActionLabel = secondaryActionLabel
        self.onPrimaryAction = onPrimaryAction
        self.onSecondaryAction = onSecondaryAction
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let cardShape = RoundedRectangle(cornerRadius: sizing.cardLargeRadius, style: .continuous)
        let buttonShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        VStack(alignment: .leading, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
            Text(eyebrow)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.accentCorridor)
                .fixedSize(horizontal: false, vertical: true)

            Text(title)
                .tvTextStyle(theme.typography.headingH2)
                .fontWeight(.bold)
                .foregroundStyle(theme.colors.inkPrimary)
                .fixedSize(horizontal: false, vertical: true)

            Text(message)
                .tvTextStyle(theme.typography.bodyCaption)
                .foregroundStyle(theme.colors.inkSecondary)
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
                            .padding(theme.metrics.spacingMd)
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
                            .padding(theme.metrics.spacingMd)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(theme.colors.surfaceCard, in: buttonShape)
                            .overlay(
                                buttonShape.strokeBorder(
                                    isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                                    lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
                                )
                            )
                    }
                    .buttonStyle(.plain)
                }
            )
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceDock, in: cardShape)
        .overlay(
            cardShape.strokeBorder(
                isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
            )
        )
    }
}

public enum TvToastTone: String, CaseIterable, Sendable, Equatable, Hashable {
    case error
    case success
    case info
}

public struct TvToast: View {
    @Environment(\.tvTheme) private var theme

    private let message: String
    private let tone: TvToastTone
    private let showIcon: Bool

    public init(
        message: String,
        tone: TvToastTone = .error,
        showIcon: Bool = true
    ) {
        self.message = message
        self.tone = tone
        self.showIcon = showIcon
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        let bgColor: Color = {
            switch tone {
            case .error: return theme.colors.accentTimerRedTint
            case .success: return theme.colors.accentRecordGreenTint
            case .info: return theme.colors.accentCobaltTint
            }
        }()
        let accentColor: Color = {
            switch tone {
            case .error: return theme.colors.accentTimerRed
            case .success: return theme.colors.accentRecordGreen
            case .info: return theme.colors.accentCorridor
            }
        }()
        let icon: TvIcon = {
            switch tone {
            case .error: return .warning
            case .success: return .check
            case .info: return .info
            }
        }()

        HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
            if showIcon {
                TvIconView(icon, size: theme.metrics.spacingLg, color: accentColor)
            }
            Text(message)
                .tvTextStyle(theme.typography.bodyCaption)
                .fontWeight(.medium)
                .foregroundStyle(accentColor)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, sizing.spacingCompact + theme.metrics.spacingXs)
        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin, alignment: .leading)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(accentColor, lineWidth: isSunlight ? sizing.borderStrong : sizing.hairline))
        .accessibilityElement(children: .combine)
    }
}

public struct TvLoadingSkeleton: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion

    private let lineCount: Int
    private let overrideReduceMotion: Bool?
    @State private var isPulsing = false

    public init(lineCount: Int = 4, overrideReduceMotion: Bool? = nil) {
        self.lineCount = max(1, min(lineCount, 6))
        self.overrideReduceMotion = overrideReduceMotion
    }

    public var isMotionReduced: Bool {
        (overrideReduceMotion ?? systemReduceMotion) || theme.isOpaqueSurfaceRequired
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let barShape = RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous)
        let widthFactors: [CGFloat] = [0.38, 0.72, 1.0, 0.62, 0.85, 0.48]
        let heights: [TvDimension] = [
            sizing.skeletonLineSm,
            sizing.skeletonLineLg,
            sizing.skeletonLineMd,
            sizing.skeletonLineMd,
            sizing.skeletonLineMd,
            sizing.skeletonLineSm
        ]

        VStack(alignment: .leading, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
            ForEach(0..<lineCount, id: \.self) { idx in
                GeometryReader { proxy in
                    barShape
                        .fill(theme.colors.surfaceElevated)
                        .frame(width: proxy.size.width * widthFactors[idx], height: heights[idx])
                        .opacity(isMotionReduced ? 1.0 : (isPulsing ? 0.55 : 1.0))
                }
                .frame(height: heights[idx])
            }
        }
        .padding(.horizontal, theme.metrics.spacingLg)
        .padding(.vertical, sizing.spacingMediumPlus)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceCard, in: shape)
        .overlay(
            shape.strokeBorder(
                isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
            )
        )
        .onAppear {
            guard !isMotionReduced else { return }
            withAnimation(.easeInOut(duration: 1.1).repeatForever(autoreverses: true)) {
                isPulsing = true
            }
        }
        .accessibilityLabel("Loading")
    }
}
#endif
