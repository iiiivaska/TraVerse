#if canImport(SwiftUI)
import SwiftUI

public struct TvFloatingBarAction: Identifiable {
    public let id: String
    public let icon: TvIcon
    public let accessibilityLabel: String
    public let action: () -> Void

    public init(
        id: String,
        icon: TvIcon,
        accessibilityLabel: String,
        action: @escaping () -> Void = {}
    ) {
        self.id = id
        self.icon = icon
        self.accessibilityLabel = accessibilityLabel
        self.action = action
    }
}

public struct TvTopFloatingBar: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let leadingIcon: TvIcon
    private let actions: [TvFloatingBarAction]
    private let horizontalPadding: TvDimension?
    private let surfacePreference: TvSurfaceGlassPreference
    private let overrideReduceTransparency: Bool?
    private let onChipTap: (() -> Void)?

    public init(
        title: String,
        leadingIcon: TvIcon = .hexagon,
        actions: [TvFloatingBarAction] = [],
        horizontalPadding: TvDimension? = nil,
        surfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil,
        onChipTap: (() -> Void)? = nil
    ) {
        self.title = title
        self.leadingIcon = leadingIcon
        self.actions = actions
        self.horizontalPadding = horizontalPadding
        self.surfacePreference = surfacePreference
        self.overrideReduceTransparency = overrideReduceTransparency
        self.onChipTap = onChipTap
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)

        HStack(spacing: theme.metrics.spacingSm) {
            chipView(sizing: sizing)
            Spacer(minLength: theme.metrics.spacingSm)
            HStack(spacing: theme.metrics.spacingSm) {
                ForEach(actions) { item in
                    Button(action: item.action) {
                        TvIconView(item.icon, size: sizing.iconLg, color: theme.colors.inkPrimary)
                            .frame(width: sizing.floatingButtonSize, height: sizing.floatingButtonSize)
                            .tvSurfaceGlass(
                                role: .floatingControl,
                                cornerRadius: sizing.cardMediumRadius,
                                preference: surfacePreference,
                                overrideReduceTransparency: overrideReduceTransparency
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(item.accessibilityLabel)
                }
            }
        }
        .padding(.horizontal, horizontalPadding ?? theme.metrics.safeAreaSide)
    }

    @ViewBuilder
    private func chipView(sizing: TvComponentSizing) -> some View {
        let label = HStack(spacing: theme.metrics.spacingSm) {
            TvIconView(leadingIcon, size: theme.metrics.spacingLg, color: theme.colors.accentCorridor)
            Text(title)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(2)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.leading, sizing.spacingMediumPlus)
        .padding(.trailing, theme.metrics.spacingLg)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
        .tvSurfaceGlass(
            role: .floatingControl,
            cornerRadius: theme.metrics.radiusPill,
            preference: surfacePreference,
            overrideReduceTransparency: overrideReduceTransparency
        )

        if let onChipTap {
            Button(action: onChipTap) {
                label
            }
            .buttonStyle(.plain)
            .accessibilityLabel(title)
        } else {
            label
        }
    }
}

public struct TvTactileDock<Content: View>: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceTransparency) private var systemReduceTransparency

    private let showGrabHandle: Bool
    private let surfacePreference: TvSurfaceGlassPreference
    private let overrideReduceTransparency: Bool?
    private let content: Content

    public init(
        showGrabHandle: Bool = true,
        surfacePreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil,
        @ViewBuilder content: () -> Content
    ) {
        self.showGrabHandle = showGrabHandle
        self.surfacePreference = surfacePreference
        self.overrideReduceTransparency = overrideReduceTransparency
        self.content = content()
    }

    public var resolvedRecipe: TvGlassSurfaceRecipe {
        let effectiveReduce = overrideReduceTransparency ?? (systemReduceTransparency || TvAccessibilitySupport.isSystemReduceTransparencyEnabled)
        return TvGlassSurfaceRecipe.resolve(
            themeMode: theme.mode,
            preference: surfacePreference,
            reduceTransparency: effectiveReduce
        )
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shape = TvTopRoundedShape(radius: theme.metrics.radiusXl)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let recipe = resolvedRecipe
        let elevation = theme.elevation.dock
        let borderColor = isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle
        let borderWidth = isSunlight ? elevation.sunlightBorderWidth : sizing.hairline

        VStack(spacing: theme.metrics.spacingMd) {
            if showGrabHandle {
                Capsule()
                    .fill(theme.colors.borderSubtle)
                    .frame(width: sizing.grabHandleWidth, height: sizing.grabHandleHeight)
                    .accessibilityHidden(true)
            }
            content
        }
        .padding(.top, sizing.spacingCompact + theme.metrics.spacingXs)
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.bottom, theme.metrics.spacing2xl)
        .frame(maxWidth: .infinity)
        .background {
            dockBackground(shape: shape, recipe: recipe)
        }
        .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
        .shadow(
            color: elevation.shadowColor.color.opacity(elevation.opacity),
            radius: elevation.blurRadius,
            x: elevation.offsetX,
            y: elevation.offsetY
        )
    }

    @ViewBuilder
    private func dockBackground(shape: TvTopRoundedShape, recipe: TvGlassSurfaceRecipe) -> some View {
        switch recipe.resolvedMode {
        case .opaqueFallback:
            shape.fill(theme.colors.surfaceDock)
        case .ios26Glass:
            #if compiler(>=6.2)
            #if os(iOS)
            if #available(iOS 26.0, *) {
                shape
                    .fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
                    .glassEffect(.regular, in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
                }
            }
            #elseif os(macOS)
            if #available(macOS 26.0, *) {
                shape
                    .fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
                    .glassEffect(.regular, in: shape)
            } else {
                ZStack {
                    shape.fill(.ultraThinMaterial)
                    shape.fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
                }
            }
            #else
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
            }
            #endif
            #else
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
            }
            #endif
        case .iosLegacyMaterial:
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(theme.colors.surfaceDock.opacity(recipe.tintOpacity))
            }
        }
    }
}

public enum TvMediaSummaryStatus: String, CaseIterable, Sendable, Equatable, Hashable {
    case ready
    case downloading
}

public struct TvMediaSummaryCard<MediaSlot: View>: View {
    @Environment(\.tvTheme) private var theme

    private let eyebrow: String
    private let title: String
    private let subtitle: String
    private let primaryMeta: String
    private let secondaryMeta: String
    private let status: TvMediaSummaryStatus
    private let mediaTag: String?
    private let mediaSlot: MediaSlot

    public init(
        eyebrow: String,
        title: String,
        subtitle: String,
        primaryMeta: String,
        secondaryMeta: String,
        status: TvMediaSummaryStatus = .ready,
        mediaTag: String? = nil,
        @ViewBuilder mediaSlot: () -> MediaSlot
    ) {
        self.eyebrow = eyebrow
        self.title = title
        self.subtitle = subtitle
        self.primaryMeta = primaryMeta
        self.secondaryMeta = secondaryMeta
        self.status = status
        self.mediaTag = mediaTag
        self.mediaSlot = mediaSlot()
    }

    // INVARIANT: Amber eyebrow on light surfaceCard fails WCAG AA (1.83:1); use accentAmberInk on accentAmberTint in light/sunlight.
    public static func resolvedEyebrowColor(for status: TvMediaSummaryStatus, theme: TvTheme) -> TvColorRGBA {
        switch status {
        case .ready:
            return theme.rawColors.accentCorridor
        case .downloading:
            return theme.mode == .atlasDark ? theme.rawColors.accentAmber : theme.rawColors.accentAmberInk
        }
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let mediaShape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)
        let eyebrowColor = Self.resolvedEyebrowColor(for: status, theme: theme).color
        let usesAmberHighlight = status == .downloading && theme.mode != .atlasDark

        VStack(alignment: .leading, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
            HStack(alignment: .center, spacing: theme.metrics.spacingMd) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    if usesAmberHighlight {
                        Text(eyebrow)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(eyebrowColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.horizontal, sizing.spacingCompact)
                            .padding(.vertical, sizing.spacingTight)
                            .background(
                                theme.colors.accentAmberTint,
                                in: RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous)
                            )
                    } else {
                        Text(eyebrow)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(eyebrowColor)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    Text(title)
                        .tvTextStyle(theme.typography.headingH2)
                        .fontWeight(.bold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(subtitle)
                        .tvTextStyle(theme.typography.bodyRegular)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                ZStack(alignment: .bottomLeading) {
                    mediaSlot
                        .frame(width: sizing.mediaSlotSize, height: sizing.mediaSlotSize)
                        .clipShape(mediaShape)
                        .overlay(
                            mediaShape.strokeBorder(
                                isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle,
                                lineWidth: sizing.hairline
                            )
                        )

                    if let mediaTag {
                        Text(mediaTag)
                            .tvTextStyle(theme.typography.bodyCaption)
                            .fontWeight(.semibold)
                            .foregroundStyle(theme.colors.inkInverse)
                            .lineLimit(1)
                            .padding(.horizontal, sizing.spacingCompact)
                            .padding(.vertical, sizing.spacingTight)
                            .background(
                                theme.colors.surfaceInversePill.opacity(isSunlight ? 1.0 : 0.86),
                                in: RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous)
                            )
                            .padding(sizing.spacingCompact)
                    }
                }
                .frame(width: sizing.mediaSlotSize, height: sizing.mediaSlotSize)
            }

            HStack(spacing: theme.metrics.spacingSm) {
                Text(primaryMeta)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.accentCorridor)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: theme.metrics.spacingSm)
                Text(secondaryMeta)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkMuted)
                    .multilineTextAlignment(.trailing)
                    .fixedSize(horizontal: false, vertical: true)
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
    }
}

public extension TvMediaSummaryCard where MediaSlot == TvDefaultMediaPlaceholder {
    init(
        eyebrow: String,
        title: String,
        subtitle: String,
        primaryMeta: String,
        secondaryMeta: String,
        status: TvMediaSummaryStatus = .ready,
        mediaTag: String? = nil,
        placeholderIcon: TvIcon = .layers
    ) {
        self.init(
            eyebrow: eyebrow,
            title: title,
            subtitle: subtitle,
            primaryMeta: primaryMeta,
            secondaryMeta: secondaryMeta,
            status: status,
            mediaTag: mediaTag
        ) {
            TvDefaultMediaPlaceholder(icon: placeholderIcon)
        }
    }
}

public struct TvDefaultMediaPlaceholder: View {
    @Environment(\.tvTheme) private var theme
    private let icon: TvIcon

    public init(icon: TvIcon = .layers) {
        self.icon = icon
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        ZStack {
            theme.colors.surfaceElevated
            TvIconView(icon, size: sizing.iconXl, color: theme.colors.inkMuted)
        }
    }
}

public enum TvProfileMetricTone: String, CaseIterable, Sendable, Equatable, Hashable {
    case neutral
    case amber
    case green
    case cobalt
    case red
}

public struct TvProfileMetricItem: Identifiable, Sendable, Equatable, Hashable {
    public let id: String
    public let label: String
    public let value: String
    public let progress: Double?
    public let tone: TvProfileMetricTone

    public init(
        id: String,
        label: String,
        value: String,
        progress: Double? = nil,
        tone: TvProfileMetricTone = .neutral
    ) {
        self.id = id
        self.label = label
        self.value = value
        self.progress = progress.map { min(max($0, 0.0), 1.0) }
        self.tone = tone
    }
}

public struct TvProfileSummaryCard: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let title: String
    private let subtitle: String
    private let badgeText: String
    private let metrics: [TvProfileMetricItem]

    public init(
        title: String,
        subtitle: String,
        badgeText: String,
        metrics: [TvProfileMetricItem]
    ) {
        self.title = title
        self.subtitle = subtitle
        self.badgeText = badgeText
        self.metrics = metrics
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(alignment: .leading, spacing: sizing.spacingCompact + theme.metrics.spacingXs) {
            HStack(alignment: .top, spacing: theme.metrics.spacingSm) {
                VStack(alignment: .leading, spacing: sizing.spacingTight) {
                    Text(title)
                        .tvTextStyle(theme.typography.headingH2)
                        .fontWeight(.bold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(subtitle)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Text(badgeText)
                    .tvTextStyle(theme.typography.monoCapsule)
                    .foregroundStyle(theme.colors.inkInverse)
                    .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
                    .padding(.vertical, sizing.spacingCompact)
                    .background(
                        theme.colors.surfaceInversePill,
                        in: RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
                    )
                    .fixedSize(horizontal: true, vertical: false)
            }

            if !metrics.isEmpty {
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(spacing: theme.metrics.spacingSm) {
                        ForEach(metrics) { item in
                            metricTile(item: item, sizing: sizing)
                        }
                    }
                } else {
                    HStack(spacing: theme.metrics.spacingMd) {
                        ForEach(metrics) { item in
                            metricTile(item: item, sizing: sizing)
                        }
                    }
                }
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
    }

    // INVARIANT: Amber text on white dock fails WCAG AA (2.03:1); use accentAmberInk on accentAmberTint for light/sunlight.
    public static func resolvedMetricTextColor(for tone: TvProfileMetricTone, theme: TvTheme) -> TvColorRGBA {
        switch tone {
        case .neutral: return theme.rawColors.inkPrimary
        case .amber: return theme.mode == .atlasDark ? theme.rawColors.accentAmber : theme.rawColors.accentAmberInk
        case .green: return theme.rawColors.accentRecordGreen
        case .cobalt: return theme.rawColors.accentCorridor
        case .red: return theme.rawColors.accentTimerRed
        }
    }

    private func indicatorColor(_ tone: TvProfileMetricTone) -> Color {
        switch tone {
        case .neutral: return theme.colors.inkPrimary
        case .amber: return theme.colors.accentAmber
        case .green: return theme.colors.accentRecordGreen
        case .cobalt: return theme.colors.accentCorridor
        case .red: return theme.colors.accentTimerRed
        }
    }

    private func metricTile(item: TvProfileMetricItem, sizing: TvComponentSizing) -> some View {
        let barAccent = indicatorColor(item.tone)
        let textColor = Self.resolvedMetricTextColor(for: item.tone, theme: theme).color
        let usesAmberHighlight = item.tone == .amber && theme.mode != .atlasDark
        let tileShape = RoundedRectangle(cornerRadius: sizing.actionBadgeRadius, style: .continuous)

        return VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(item.label)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkMuted)
                .fixedSize(horizontal: false, vertical: true)

            if usesAmberHighlight {
                Text(item.value)
                    .tvTextStyle(theme.typography.monoLabel)
                    .fontWeight(.bold)
                    .foregroundStyle(textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, sizing.spacingCompact)
                    .padding(.vertical, sizing.spacingTight)
                    .background(
                        theme.colors.accentAmberTint,
                        in: RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous)
                    )
            } else {
                Text(item.value)
                    .tvTextStyle(theme.typography.monoLabel)
                    .fontWeight(.bold)
                    .foregroundStyle(textColor)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let progress = item.progress {
                GeometryReader { proxy in
                    ZStack(alignment: .leading) {
                        Capsule().fill(theme.colors.surfaceElevated)
                        Capsule()
                            .fill(barAccent)
                            .frame(width: proxy.size.width * progress)
                    }
                }
                .frame(height: theme.metrics.spacingXs)
            }
        }
        .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
        .padding(.vertical, theme.metrics.spacingSm)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceDock, in: tileShape)
    }
}

public enum TvDownloadRowState: String, CaseIterable, Sendable, Equatable, Hashable {
    case `default`
    case downloading
    case offlineError
    case installed
}

public struct TvDownloadRowCard: View {
    @Environment(\.tvTheme) private var theme

    private let title: String
    private let subtitle: String
    private let actionLabel: String
    private let state: TvDownloadRowState
    private let progress: Double
    private let onAction: (() -> Void)?

    public init(
        title: String,
        subtitle: String,
        actionLabel: String,
        state: TvDownloadRowState = .default,
        progress: Double = 0.0,
        onAction: (() -> Void)? = nil
    ) {
        self.title = title
        self.subtitle = subtitle
        self.actionLabel = actionLabel
        self.state = state
        self.progress = min(max(progress, 0.0), 1.0)
        self.onAction = onAction
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let isError = state == .offlineError
        let showsProgress = state == .downloading || state == .offlineError
        let shape = RoundedRectangle(cornerRadius: sizing.cardMediumRadius, style: .continuous)

        let bgColor = isError ? theme.colors.accentTimerRedTint : theme.colors.surfaceCard
        let borderColor: Color = isError ? theme.colors.accentTimerRed : (isSunlight ? theme.colors.borderStrong : theme.colors.borderSubtle)
        let borderWidth: TvDimension = (isError || isSunlight) ? sizing.borderMedium : sizing.hairline

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                VStack(alignment: .leading, spacing: sizing.spacingTight) {
                    Text(title)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(subtitle)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(isError ? theme.colors.accentTimerRed : theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                actionPill(sizing: sizing)
            }

            if showsProgress {
                GeometryReader { proxy in
                    ZStack(alignment: .leading) {
                        Capsule().fill(theme.colors.surfaceElevated)
                        Capsule()
                            .fill(isError ? theme.colors.accentTimerRed : theme.colors.accentCorridor)
                            .frame(width: proxy.size.width * progress)
                    }
                }
                .frame(height: sizing.progressHeight)
            }
        }
        .padding(.horizontal, sizing.spacingMediumPlus)
        .padding(.vertical, theme.metrics.spacingMd)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(bgColor, in: shape)
        .overlay(shape.strokeBorder(borderColor, lineWidth: borderWidth))
    }

    @ViewBuilder
    private func actionPill(sizing: TvComponentSizing) -> some View {
        let pillBg: Color = {
            switch state {
            case .default: return theme.colors.surfaceInversePill
            case .downloading: return theme.colors.accentCobaltTint
            case .offlineError: return theme.colors.accentTimerRed
            case .installed: return theme.colors.accentRecordGreenTint
            }
        }()
        let pillInk: Color = {
            switch state {
            case .default: return theme.colors.inkInverse
            case .downloading: return theme.colors.accentCorridor
            case .offlineError: return theme.colors.inkOnAccent
            case .installed: return theme.colors.accentRecordGreen
            }
        }()
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        let label = Text(actionLabel)
            .tvTextStyle(theme.typography.monoCapsule)
            .foregroundStyle(pillInk)
            .padding(.horizontal, sizing.spacingCompact + theme.metrics.spacingXs)
            .padding(.vertical, sizing.spacingCompact)
            .background(pillBg, in: pillShape)
            .fixedSize(horizontal: true, vertical: false)

        if let onAction {
            Button(action: onAction) {
                label
                    .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(title), \(actionLabel)")
        } else {
            label
        }
    }
}

public enum TvTierBadgeTone: String, CaseIterable, Sendable, Equatable, Hashable {
    case highlighted
    case subtle
    case accent
}

public struct TvSelectableTierCard: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let title: String
    private let priceText: String
    private let subtitle: String
    private let badgeText: String?
    private let badgeTone: TvTierBadgeTone
    private let isSelected: Bool
    private let onSelect: () -> Void

    public init(
        title: String,
        priceText: String,
        subtitle: String,
        badgeText: String? = nil,
        badgeTone: TvTierBadgeTone = .highlighted,
        isSelected: Bool,
        onSelect: @escaping () -> Void = {}
    ) {
        self.title = title
        self.priceText = priceText
        self.subtitle = subtitle
        self.badgeText = badgeText
        self.badgeTone = badgeTone
        self.isSelected = isSelected
        self.onSelect = onSelect
    }

    public var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let isSunlight = theme.isOpaqueSurfaceRequired
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        Button(action: onSelect) {
            VStack(alignment: .leading, spacing: sizing.spacingCompact) {
                HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                    if let badgeText {
                        badgeView(text: badgeText, sizing: sizing)
                    }
                    Spacer(minLength: theme.metrics.spacingSm)
                    radioIndicator(sizing: sizing)
                }

                if dynamicTypeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                        Text(title)
                            .tvTextStyle(theme.typography.bodyMedium)
                            .fontWeight(.bold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)
                        Text(priceText)
                            .tvTextStyle(theme.typography.monoLabel)
                            .fontWeight(.bold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: theme.metrics.spacingSm) {
                        Text(title)
                            .tvTextStyle(theme.typography.bodyMedium)
                            .fontWeight(.bold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: theme.metrics.spacingSm)
                        Text(priceText)
                            .tvTextStyle(theme.typography.monoLabel)
                            .fontWeight(.bold)
                            .foregroundStyle(theme.colors.inkPrimary)
                            .multilineTextAlignment(.trailing)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }

                Text(subtitle)
                    .tvTextStyle(theme.typography.bodyCaption)
                    .foregroundStyle(theme.colors.inkSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, theme.metrics.spacingLg)
            .padding(.vertical, theme.metrics.spacingMd)
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
            .background(isSelected ? theme.colors.surfaceDock : theme.colors.surfaceCard, in: shape)
            .overlay(
                shape.strokeBorder(
                    (isSelected || isSunlight) ? theme.colors.borderStrong : theme.colors.borderSubtle,
                    lineWidth: isSelected ? sizing.borderStrong : (isSunlight ? sizing.borderMedium : sizing.hairline)
                )
            )
        }
        .buttonStyle(.plain)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityLabel("\(title), \(priceText)")
        .accessibilityHint(subtitle)
    }

    private func badgeView(text: String, sizing: TvComponentSizing) -> some View {
        let bg: Color = {
            switch badgeTone {
            case .highlighted: return theme.colors.accentAmber
            case .subtle: return theme.colors.surfaceElevated
            case .accent: return theme.colors.accentCobaltTint
            }
        }()
        let fg: Color = {
            switch badgeTone {
            case .highlighted: return theme.colors.accentAmberInk
            case .subtle: return theme.colors.inkSecondary
            case .accent: return theme.colors.accentCorridor
            }
        }()

        return Text(text)
            .tvTextStyle(theme.typography.monoCapsule)
            .foregroundStyle(fg)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, theme.metrics.spacingSm)
            .padding(.vertical, theme.metrics.spacingXs)
            .background(bg, in: RoundedRectangle(cornerRadius: sizing.skeletonRadius, style: .continuous))
    }

    private func radioIndicator(sizing: TvComponentSizing) -> some View {
        ZStack {
            if isSelected {
                Circle()
                    .fill(theme.colors.surfaceInversePill)
                Circle()
                    .fill(theme.colors.inkInverse)
                    .frame(width: sizing.radioInnerDot, height: sizing.radioInnerDot)
            } else {
                Circle()
                    .strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.borderStrong)
            }
        }
        .frame(width: sizing.radioSize, height: sizing.radioSize)
        .accessibilityHidden(true)
    }
}
#endif
