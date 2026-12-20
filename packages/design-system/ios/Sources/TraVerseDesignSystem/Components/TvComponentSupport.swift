#if canImport(SwiftUI)
import SwiftUI

public enum TvIcon: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    // Legacy 18 cases preserved for 100% source compatibility
    case arrowRight
    case pause
    case play
    case lock
    case voice
    case plus
    case hexagon
    case layers
    case recenter
    case turnRight
    case turnLeft
    case straight
    case shield
    case warning
    case signalLost
    case check
    case info
    case refresh

    // TraVerse 2.0 native icon expansion (completing all 36 spec symbols)
    case map
    case journal
    case bicycle
    case settings
    case back
    case chevronForward
    case close
    case compass
    case route
    case loop
    case undo
    case trash
    case dragHandle
    case finishFlag
    case rainDrop
    case voiceMuted
    case elevation
    case cycleway
    case road
    case bolt
    case flatTerrain
    case link
    case wrench
    case rotate3d
    case playCircle
    case share
    case downloadOffline
    case archive

    public var id: String { rawValue }

    public var sfSymbolName: String {
        sfSymbolName(filled: false)
    }

    public func sfSymbolName(filled: Bool) -> String {
        switch self {
        case .arrowRight: return "arrow.right"
        case .pause: return "pause.fill"
        case .play: return "play.fill"
        case .lock: return "lock.fill"
        case .voice: return "speaker.wave.2"
        case .plus: return "plus"
        case .hexagon: return filled ? "hexagon.fill" : "hexagon"
        case .layers: return "square.3.layers.3d"
        case .recenter: return filled ? "location.fill" : "location"
        case .turnRight: return "arrow.turn.up.right"
        case .turnLeft: return "arrow.turn.up.left"
        case .straight: return "arrow.up"
        case .shield: return "shield.lefthalf.filled"
        case .warning: return filled ? "exclamationmark.triangle.fill" : "exclamationmark.triangle"
        case .signalLost: return "location.slash"
        case .check: return "checkmark"
        case .info: return filled ? "info.circle.fill" : "info.circle"
        case .refresh: return "arrow.clockwise"
        case .map: return filled ? "map.fill" : "map"
        case .journal:
            if #available(iOS 17.0, macOS 14.0, *) {
                return filled ? "book.pages.fill" : "book.pages"
            }
            return filled ? "book.fill" : "book"
        case .bicycle: return "bicycle"
        case .settings: return filled ? "gearshape.fill" : "gearshape"
        case .back: return "chevron.backward"
        case .chevronForward: return "chevron.forward"
        case .close: return "xmark"
        case .compass: return filled ? "safari.fill" : "safari"
        case .route: return "point.topleft.down.to.point.bottomright.curvepath"
        case .loop: return "repeat"
        case .undo: return "arrow.uturn.backward"
        case .trash: return filled ? "trash.fill" : "trash"
        case .dragHandle: return "line.3.horizontal"
        case .finishFlag: return "flag.checkered"
        case .rainDrop: return filled ? "drop.fill" : "drop"
        case .voiceMuted: return "speaker.slash"
        case .elevation: return filled ? "mountain.2.fill" : "mountain.2"
        case .cycleway: return filled ? "bicycle.circle.fill" : "bicycle.circle"
        case .road: return "road.lanes"
        case .bolt: return filled ? "bolt.fill" : "bolt"
        case .flatTerrain: return "arrow.right"
        case .link: return "link"
        case .wrench: return filled ? "wrench.and.screwdriver.fill" : "wrench.and.screwdriver"
        case .rotate3d:
            if #available(iOS 17.0, macOS 14.0, *) {
                return "rotate.3d"
            }
            return "arrow.triangle.2.circlepath"
        case .playCircle: return filled ? "play.circle.fill" : "play.circle"
        case .share: return "square.and.arrow.up"
        case .downloadOffline: return filled ? "arrow.down.circle.fill" : "arrow.down.circle"
        case .archive: return filled ? "archivebox.fill" : "archivebox"
        }
    }

    public var materialSymbolName: String {
        switch self {
        case .arrowRight: return "arrow_forward"
        case .pause: return "pause"
        case .play: return "play_arrow"
        case .lock: return "lock"
        case .voice: return "volume_up"
        case .plus: return "add"
        case .hexagon: return "hexagon"
        case .layers: return "layers"
        case .recenter: return "my_location"
        case .turnRight: return "turn_right"
        case .turnLeft: return "turn_left"
        case .straight: return "straight"
        case .shield: return "verified_user"
        case .warning: return "warning"
        case .signalLost: return "location_off"
        case .check: return "check"
        case .info: return "info"
        case .refresh: return "refresh"
        case .map: return "map"
        case .journal: return "auto_stories"
        case .bicycle: return "pedal_bike"
        case .settings: return "settings"
        case .back: return "arrow_back"
        case .chevronForward: return "chevron_right"
        case .close: return "close"
        case .compass: return "explore"
        case .route: return "route"
        case .loop: return "loop"
        case .undo: return "undo"
        case .trash: return "delete_outline"
        case .dragHandle: return "drag_handle"
        case .finishFlag: return "sports_score"
        case .rainDrop: return "water_drop"
        case .voiceMuted: return "volume_off"
        case .elevation: return "terrain"
        case .cycleway: return "directions_bike"
        case .road: return "add_road"
        case .bolt: return "bolt"
        case .flatTerrain: return "trending_flat"
        case .link: return "link"
        case .wrench: return "build"
        case .rotate3d: return "360"
        case .playCircle: return "play_circle"
        case .share: return "ios_share"
        case .downloadOffline: return "download_for_offline"
        case .archive: return "inventory_2"
        }
    }
}

struct TvComponentSizing {
    let metrics: TvMetricTokens
    let elevation: TvElevationTokens

    init(theme: TvTheme) {
        self.metrics = theme.metrics
        self.elevation = theme.elevation
    }

    var hairline: TvDimension { elevation.cardSubtle.sunlightBorderWidth }
    var borderMedium: TvDimension { (elevation.cardSubtle.sunlightBorderWidth + elevation.dock.sunlightBorderWidth) / 2 }
    var borderStrong: TvDimension { elevation.dock.sunlightBorderWidth }

    var buttonPrimaryHeight: TvDimension { metrics.touchHudSecondary + borderStrong }
    var buttonSecondaryHeight: TvDimension { metrics.touchMin + metrics.spacingXs }
    var floatingButtonSize: TvDimension { metrics.touchMin + metrics.spacingXs }
    var actionBadgeSize: TvDimension { metrics.spacing3xl + metrics.spacingXs }
    var actionBadgeRadius: TvDimension { metrics.radiusSm + borderStrong }
    var cardMediumRadius: TvDimension { metrics.radiusMd + borderStrong }
    var cardLargeRadius: TvDimension { metrics.radiusLg + borderStrong }
    var maneuverRadius: TvDimension { metrics.radiusLg + metrics.spacingXs }

    var spacingCompact: TvDimension { metrics.spacingXs + borderStrong }
    var spacingMediumPlus: TvDimension { metrics.spacingMd + borderStrong }
    var spacingTight: TvDimension { borderStrong }

    var iconSm: TvDimension { metrics.spacingMd + borderStrong }
    var iconMd: TvDimension { metrics.spacingLg + borderStrong }
    var iconLg: TvDimension { metrics.spacingXl }
    var iconXl: TvDimension { metrics.spacing2xl }
    var iconHud: TvDimension { metrics.spacing2xl + metrics.spacingXs }

    var maneuverIconBox: TvDimension { metrics.touchHudSecondary + metrics.spacingXs }
    var alertIconBox: TvDimension { metrics.spacing3xl + metrics.spacingSm }
    var mediaSlotSize: TvDimension { metrics.touchHudPrimary + metrics.spacingXs + borderStrong }
    var progressHeight: TvDimension { metrics.spacingXs + borderStrong }
    var grabHandleWidth: TvDimension { metrics.spacing3xl + metrics.spacingSm }
    var grabHandleHeight: TvDimension { metrics.spacingXs }
    var statusDotSize: TvDimension { metrics.spacingSm + hairline }
    var radioSize: TvDimension { metrics.spacingLg + borderStrong }
    var radioInnerDot: TvDimension { metrics.spacingXs + borderStrong }
    var inversePillHeight: TvDimension { metrics.safeAreaBottom }
    var scrubberThumbSize: TvDimension { metrics.spacingLg + borderStrong }
    var scrubberTickSize: TvDimension { borderStrong + hairline / 2 }
    var skeletonRadius: TvDimension { metrics.spacingXs + borderStrong }
    var skeletonLineSm: TvDimension { metrics.spacingSm + borderStrong }
    var skeletonLineMd: TvDimension { metrics.spacingMd }
    var skeletonLineLg: TvDimension { metrics.spacingXl }
    var sheetPeekMinHeight: TvDimension { metrics.touchHudPrimary + metrics.touchHudSecondary }
    var sheetCornerRadius: TvDimension { metrics.radiusXl + metrics.spacingXs }
}

public struct TvIconView: View {
    @Environment(\.tvTheme) private var theme

    private let icon: TvIcon
    private let size: TvDimension
    private let color: Color
    private let weight: Font.Weight
    private let filled: Bool

    public init(
        _ icon: TvIcon,
        size: TvDimension,
        color: Color,
        weight: Font.Weight = .medium,
        filled: Bool = false
    ) {
        self.icon = icon
        self.size = size
        self.color = color
        self.weight = weight
        self.filled = filled
    }

    public var body: some View {
        Image(systemName: icon.sfSymbolName(filled: filled))
            .font(theme.typography.symbolFont(size: size, weight: weight))
            .foregroundStyle(color)
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

struct TvSpinnerView: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let size: TvDimension
    let color: Color
    @State private var isSpinning = false

    var body: some View {
        let sizing = TvComponentSizing(theme: theme)
        let shouldAnimate = !reduceMotion && !theme.isOpaqueSurfaceRequired

        Circle()
            .trim(from: 0.08, to: 0.82)
            .stroke(
                color,
                style: StrokeStyle(
                    lineWidth: sizing.borderStrong,
                    lineCap: .round,
                    dash: [sizing.spacingCompact, sizing.spacingCompact]
                )
            )
            .frame(width: size, height: size)
            .rotationEffect(.degrees(isSpinning ? 360 : 0))
            .animation(
                shouldAnimate ? .linear(duration: 1.0).repeatForever(autoreverses: false) : nil,
                value: isSpinning
            )
            .onAppear {
                if shouldAnimate {
                    isSpinning = true
                }
            }
            .accessibilityHidden(true)
    }
}

struct TvTopRoundedShape: InsettableShape {
    let radius: TvDimension
    var insetAmount: CGFloat = 0

    func inset(by amount: CGFloat) -> TvTopRoundedShape {
        var copy = self
        copy.insetAmount += amount
        return copy
    }

    func path(in rect: CGRect) -> Path {
        let insetRect = rect.insetBy(dx: insetAmount, dy: insetAmount)
        let r = max(0, min(radius - insetAmount, min(insetRect.width, insetRect.height) / 2))
        var path = Path()
        path.move(to: CGPoint(x: insetRect.minX, y: insetRect.maxY))
        path.addLine(to: CGPoint(x: insetRect.minX, y: insetRect.minY + r))
        path.addArc(
            center: CGPoint(x: insetRect.minX + r, y: insetRect.minY + r),
            radius: r,
            startAngle: .degrees(180),
            endAngle: .degrees(270),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: insetRect.maxX - r, y: insetRect.minY))
        path.addArc(
            center: CGPoint(x: insetRect.maxX - r, y: insetRect.minY + r),
            radius: r,
            startAngle: .degrees(270),
            endAngle: .degrees(0),
            clockwise: false
        )
        path.addLine(to: CGPoint(x: insetRect.maxX, y: insetRect.maxY))
        path.closeSubpath()
        return path
    }
}

struct TvActionPairLayout<First: View, Second: View>: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private let first: First
    private let second: Second

    init(@ViewBuilder first: () -> First, @ViewBuilder second: () -> Second) {
        self.first = first()
        self.second = second()
    }

    var body: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(spacing: theme.metrics.spacingSm) {
                first
                second
            }
        } else {
            HStack(spacing: theme.metrics.spacingSm) {
                first
                second
            }
        }
    }
}
#endif
