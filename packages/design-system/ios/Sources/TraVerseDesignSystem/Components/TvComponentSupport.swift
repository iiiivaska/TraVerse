#if canImport(SwiftUI)
import SwiftUI

public enum TvIcon: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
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

    public var id: String { rawValue }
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
}

public struct TvIconView: View {
    @Environment(\.tvTheme) private var theme

    private let icon: TvIcon
    private let size: TvDimension
    private let color: Color

    public init(_ icon: TvIcon, size: TvDimension, color: Color) {
        self.icon = icon
        self.size = size
        self.color = color
    }

    public var body: some View {
        let strokeWidth = TvComponentSizing(theme: theme).borderStrong
        Canvas { context, canvasSize in
            let w = canvasSize.width
            let h = canvasSize.height
            let strokeStyle = StrokeStyle(lineWidth: strokeWidth, lineCap: .round, lineJoin: .round)

            switch icon {
            case .arrowRight:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.22, y: h * 0.50))
                path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.50))
                path.move(to: CGPoint(x: w * 0.54, y: h * 0.26))
                path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.50))
                path.addLine(to: CGPoint(x: w * 0.54, y: h * 0.74))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .pause:
                let barW = w * 0.16
                let barH = h * 0.58
                let topY = h * 0.21
                let leftRect = CGRect(x: w * 0.26, y: topY, width: barW, height: barH)
                let rightRect = CGRect(x: w * 0.58, y: topY, width: barW, height: barH)
                context.fill(Path(roundedRect: leftRect, cornerRadius: barW * 0.4), with: .color(color))
                context.fill(Path(roundedRect: rightRect, cornerRadius: barW * 0.4), with: .color(color))

            case .play:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.30, y: h * 0.20))
                path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.50))
                path.addLine(to: CGPoint(x: w * 0.30, y: h * 0.80))
                path.closeSubpath()
                context.fill(path, with: .color(color))

            case .lock:
                let bodyRect = CGRect(x: w * 0.24, y: h * 0.46, width: w * 0.52, height: h * 0.38)
                context.stroke(Path(roundedRect: bodyRect, cornerRadius: w * 0.10), with: .color(color), style: strokeStyle)
                var shackle = Path()
                shackle.move(to: CGPoint(x: w * 0.34, y: h * 0.46))
                shackle.addLine(to: CGPoint(x: w * 0.34, y: h * 0.34))
                shackle.addArc(
                    center: CGPoint(x: w * 0.50, y: h * 0.34),
                    radius: w * 0.16,
                    startAngle: .degrees(180),
                    endAngle: .degrees(0),
                    clockwise: false
                )
                shackle.addLine(to: CGPoint(x: w * 0.66, y: h * 0.46))
                context.stroke(shackle, with: .color(color), style: strokeStyle)

            case .voice:
                var speaker = Path()
                speaker.move(to: CGPoint(x: w * 0.18, y: h * 0.40))
                speaker.addLine(to: CGPoint(x: w * 0.34, y: h * 0.40))
                speaker.addLine(to: CGPoint(x: w * 0.52, y: h * 0.24))
                speaker.addLine(to: CGPoint(x: w * 0.52, y: h * 0.76))
                speaker.addLine(to: CGPoint(x: w * 0.34, y: h * 0.60))
                speaker.addLine(to: CGPoint(x: w * 0.18, y: h * 0.60))
                speaker.closeSubpath()
                context.stroke(speaker, with: .color(color), style: strokeStyle)
                var wave1 = Path()
                wave1.addArc(
                    center: CGPoint(x: w * 0.54, y: h * 0.50),
                    radius: w * 0.16,
                    startAngle: .degrees(-45),
                    endAngle: .degrees(45),
                    clockwise: false
                )
                var wave2 = Path()
                wave2.addArc(
                    center: CGPoint(x: w * 0.54, y: h * 0.50),
                    radius: w * 0.28,
                    startAngle: .degrees(-45),
                    endAngle: .degrees(45),
                    clockwise: false
                )
                context.stroke(wave1, with: .color(color), style: strokeStyle)
                context.stroke(wave2, with: .color(color), style: strokeStyle)

            case .plus:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.50, y: h * 0.22))
                path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.78))
                path.move(to: CGPoint(x: w * 0.22, y: h * 0.50))
                path.addLine(to: CGPoint(x: w * 0.78, y: h * 0.50))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .hexagon:
                var path = Path()
                for idx in 0..<6 {
                    let angle = (Double(idx) * 60.0 - 90.0) * .pi / 180.0
                    let pt = CGPoint(
                        x: w * 0.50 + w * 0.38 * cos(angle),
                        y: h * 0.50 + h * 0.38 * sin(angle)
                    )
                    if idx == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                }
                path.closeSubpath()
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .layers:
                var top = Path()
                top.move(to: CGPoint(x: w * 0.50, y: h * 0.18))
                top.addLine(to: CGPoint(x: w * 0.84, y: h * 0.36))
                top.addLine(to: CGPoint(x: w * 0.50, y: h * 0.54))
                top.addLine(to: CGPoint(x: w * 0.16, y: h * 0.36))
                top.closeSubpath()
                var mid = Path()
                mid.move(to: CGPoint(x: w * 0.16, y: h * 0.54))
                mid.addLine(to: CGPoint(x: w * 0.50, y: h * 0.72))
                mid.addLine(to: CGPoint(x: w * 0.84, y: h * 0.54))
                var bot = Path()
                bot.move(to: CGPoint(x: w * 0.16, y: h * 0.70))
                bot.addLine(to: CGPoint(x: w * 0.50, y: h * 0.86))
                bot.addLine(to: CGPoint(x: w * 0.84, y: h * 0.70))
                context.stroke(top, with: .color(color), style: strokeStyle)
                context.stroke(mid, with: .color(color), style: strokeStyle)
                context.stroke(bot, with: .color(color), style: strokeStyle)

            case .recenter, .signalLost:
                let ring = CGRect(x: w * 0.26, y: h * 0.26, width: w * 0.48, height: h * 0.48)
                context.stroke(Path(ellipseIn: ring), with: .color(color), style: strokeStyle)
                var ticks = Path()
                ticks.move(to: CGPoint(x: w * 0.50, y: h * 0.12))
                ticks.addLine(to: CGPoint(x: w * 0.50, y: h * 0.26))
                ticks.move(to: CGPoint(x: w * 0.50, y: h * 0.74))
                ticks.addLine(to: CGPoint(x: w * 0.50, y: h * 0.88))
                ticks.move(to: CGPoint(x: w * 0.12, y: h * 0.50))
                ticks.addLine(to: CGPoint(x: w * 0.26, y: h * 0.50))
                ticks.move(to: CGPoint(x: w * 0.74, y: h * 0.50))
                ticks.addLine(to: CGPoint(x: w * 0.88, y: h * 0.50))
                if icon == .signalLost {
                    ticks.move(to: CGPoint(x: w * 0.20, y: h * 0.20))
                    ticks.addLine(to: CGPoint(x: w * 0.80, y: h * 0.80))
                } else {
                    let dot = CGRect(x: w * 0.44, y: h * 0.44, width: w * 0.12, height: h * 0.12)
                    context.fill(Path(ellipseIn: dot), with: .color(color))
                }
                context.stroke(ticks, with: .color(color), style: strokeStyle)

            case .turnRight:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.30, y: h * 0.80))
                path.addLine(to: CGPoint(x: w * 0.30, y: h * 0.42))
                path.addQuadCurve(to: CGPoint(x: w * 0.44, y: h * 0.28), control: CGPoint(x: w * 0.30, y: h * 0.28))
                path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.28))
                path.move(to: CGPoint(x: w * 0.58, y: h * 0.14))
                path.addLine(to: CGPoint(x: w * 0.76, y: h * 0.28))
                path.addLine(to: CGPoint(x: w * 0.58, y: h * 0.42))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .turnLeft:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.70, y: h * 0.80))
                path.addLine(to: CGPoint(x: w * 0.70, y: h * 0.42))
                path.addQuadCurve(to: CGPoint(x: w * 0.56, y: h * 0.28), control: CGPoint(x: w * 0.70, y: h * 0.28))
                path.addLine(to: CGPoint(x: w * 0.24, y: h * 0.28))
                path.move(to: CGPoint(x: w * 0.42, y: h * 0.14))
                path.addLine(to: CGPoint(x: w * 0.24, y: h * 0.28))
                path.addLine(to: CGPoint(x: w * 0.42, y: h * 0.42))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .straight:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.50, y: h * 0.82))
                path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.20))
                path.move(to: CGPoint(x: w * 0.30, y: h * 0.38))
                path.addLine(to: CGPoint(x: w * 0.50, y: h * 0.20))
                path.addLine(to: CGPoint(x: w * 0.70, y: h * 0.38))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .shield:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.50, y: h * 0.14))
                path.addLine(to: CGPoint(x: w * 0.80, y: h * 0.26))
                path.addLine(to: CGPoint(x: w * 0.80, y: h * 0.52))
                path.addQuadCurve(to: CGPoint(x: w * 0.50, y: h * 0.86), control: CGPoint(x: w * 0.78, y: h * 0.76))
                path.addQuadCurve(to: CGPoint(x: w * 0.20, y: h * 0.52), control: CGPoint(x: w * 0.22, y: h * 0.76))
                path.addLine(to: CGPoint(x: w * 0.20, y: h * 0.26))
                path.closeSubpath()
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .warning:
                var tri = Path()
                tri.move(to: CGPoint(x: w * 0.50, y: h * 0.16))
                tri.addLine(to: CGPoint(x: w * 0.86, y: h * 0.82))
                tri.addLine(to: CGPoint(x: w * 0.14, y: h * 0.82))
                tri.closeSubpath()
                context.stroke(tri, with: .color(color), style: strokeStyle)
                var stem = Path()
                stem.move(to: CGPoint(x: w * 0.50, y: h * 0.40))
                stem.addLine(to: CGPoint(x: w * 0.50, y: h * 0.58))
                context.stroke(stem, with: .color(color), style: strokeStyle)
                let dot = CGRect(x: w * 0.45, y: h * 0.67, width: w * 0.10, height: h * 0.10)
                context.fill(Path(ellipseIn: dot), with: .color(color))

            case .check:
                var path = Path()
                path.move(to: CGPoint(x: w * 0.20, y: h * 0.52))
                path.addLine(to: CGPoint(x: w * 0.42, y: h * 0.74))
                path.addLine(to: CGPoint(x: w * 0.80, y: h * 0.28))
                context.stroke(path, with: .color(color), style: strokeStyle)

            case .info:
                let circle = CGRect(x: w * 0.16, y: h * 0.16, width: w * 0.68, height: h * 0.68)
                context.stroke(Path(ellipseIn: circle), with: .color(color), style: strokeStyle)
                var stem = Path()
                stem.move(to: CGPoint(x: w * 0.50, y: h * 0.46))
                stem.addLine(to: CGPoint(x: w * 0.50, y: h * 0.68))
                context.stroke(stem, with: .color(color), style: strokeStyle)
                let dot = CGRect(x: w * 0.45, y: h * 0.30, width: w * 0.10, height: h * 0.10)
                context.fill(Path(ellipseIn: dot), with: .color(color))

            case .refresh:
                var arc = Path()
                arc.addArc(
                    center: CGPoint(x: w * 0.50, y: h * 0.50),
                    radius: w * 0.30,
                    startAngle: .degrees(-60),
                    endAngle: .degrees(240),
                    clockwise: false
                )
                context.stroke(arc, with: .color(color), style: strokeStyle)
                var head = Path()
                head.move(to: CGPoint(x: w * 0.66, y: h * 0.16))
                head.addLine(to: CGPoint(x: w * 0.78, y: h * 0.30))
                head.addLine(to: CGPoint(x: w * 0.60, y: h * 0.34))
                context.stroke(head, with: .color(color), style: strokeStyle)
            }
        }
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
