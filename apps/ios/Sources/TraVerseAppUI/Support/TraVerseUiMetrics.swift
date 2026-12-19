import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

private struct TvSnapshotDisableScrollKey: EnvironmentKey {
    static let defaultValue: Bool = false
}

public extension EnvironmentValues {
    var tvSnapshotDisableScroll: Bool {
        get { self[TvSnapshotDisableScrollKey.self] }
        set { self[TvSnapshotDisableScrollKey.self] = newValue }
    }
}

struct TraVerseScrollableColumn<Content: View>: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.tvSnapshotDisableScroll) private var disableScroll
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        let inner = VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            content
        }
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.vertical, theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)

        if disableScroll {
            VStack(spacing: 0) {
                inner
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(theme.colors.surfaceBase)
        } else {
            ScrollView {
                inner
            }
            .background(theme.colors.surfaceBase)
        }
    }
}

struct TraVerseUiLayoutMetrics {
    let metrics: TvMetricTokens
    let elevation: TvElevationTokens

    init(theme: TvTheme) {
        self.metrics = theme.metrics
        self.elevation = theme.elevation
    }

    var hairline: TvDimension { elevation.cardSubtle.sunlightBorderWidth }
    var borderMedium: TvDimension { (elevation.cardSubtle.sunlightBorderWidth + elevation.dock.sunlightBorderWidth) / 2 }
    var borderStrong: TvDimension { elevation.dock.sunlightBorderWidth }

    var compactGap: TvDimension { metrics.spacingXs + borderStrong }
    var mediumGap: TvDimension { metrics.spacingMd + borderStrong }
    var cardMediumRadius: TvDimension { metrics.radiusMd + borderStrong }

    var mapHeroHeight: TvDimension { metrics.touchHudPrimary * 7 }
    var mapShortHeroHeight: TvDimension { metrics.touchHudPrimary * 6 }
    var postcardMapHeight: TvDimension { metrics.touchHudPrimary * 5 }
    var garageBackdropHeight: TvDimension { metrics.touchHudPrimary * 5 + metrics.spacing2xl }
    var elevationChartHeight: TvDimension { metrics.touchHudSecondary * 2 }
    var switcherMaxWidth: TvDimension { metrics.touchHudPrimary * 3 + metrics.spacingLg }
    var compactPillMinWidth: TvDimension { metrics.touchMin + metrics.spacing2xl }
}

public enum TraVerseMapBackdropStyle: Sendable, Equatable {
    case atlasCorridor
    case coldStartFog
    case reliefHillshade
    case sunlightActiveRide
    case tunnelGpsLost
    case antiCheatQuarantine
    case privacyZoneEditor
    case sharePostcard
}

public struct TraVerseMapViewportContext: Sendable, Equatable {
    public let style: TraVerseMapBackdropStyle
    public let regionPackName: String
    public let unlockedPercent: Int
    public let unlockedHexCount: Int
    public let isFogOverlayVisible: Bool
    public let isOffline: Bool
    public let isReliefMode: Bool
    public let privacyZoneMasked: Bool
    public let privacyRadiusMeters: Int
    public let privacyRadiusFraction: Double
    public let isGpsSignalLost: Bool
    public let isLocationAuthorized: Bool
    public let mapFogTokens: TvMapFogTokens

    public init(
        style: TraVerseMapBackdropStyle,
        regionPackName: String,
        unlockedPercent: Int,
        unlockedHexCount: Int,
        isFogOverlayVisible: Bool,
        isOffline: Bool,
        isReliefMode: Bool,
        privacyZoneMasked: Bool,
        privacyRadiusMeters: Int,
        privacyRadiusFraction: Double,
        isGpsSignalLost: Bool,
        isLocationAuthorized: Bool = false,
        mapFogTokens: TvMapFogTokens
    ) {
        self.style = style
        self.regionPackName = regionPackName
        self.unlockedPercent = unlockedPercent
        self.unlockedHexCount = unlockedHexCount
        self.isFogOverlayVisible = isFogOverlayVisible
        self.isOffline = isOffline
        self.isReliefMode = isReliefMode
        self.privacyZoneMasked = privacyZoneMasked
        self.privacyRadiusMeters = privacyRadiusMeters
        self.privacyRadiusFraction = privacyRadiusFraction
        self.isGpsSignalLost = isGpsSignalLost
        self.isLocationAuthorized = isLocationAuthorized
        self.mapFogTokens = mapFogTokens
    }
}

@MainActor
public protocol TraVerseMapViewportProviding: AnyObject {
    func makeMapViewport(
        context: TraVerseMapViewportContext,
        onSelectCoordinate: ((RedactedGeoPoint) -> Void)?
    ) -> AnyView
}

struct TraVerseMapViewportBackdrop: View {
    @Environment(\.tvTheme) private var theme

    let context: TraVerseMapViewportContext
    var provider: (any TraVerseMapViewportProviding)?
    var onSelectCoordinate: ((RedactedGeoPoint) -> Void)?

    var body: some View {
        if let provider {
            provider.makeMapViewport(context: context, onSelectCoordinate: onSelectCoordinate)
        } else {
            // INVARIANT: Static fallback backdrop must never emit synthetic coordinates into PrivacyZone persistence.
            fallbackCanvas
        }
    }

    private var fallbackCanvas: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let isDark = theme.mode == .atlasDark
        let isSunlight = theme.isOpaqueSurfaceRequired
        let unlockRatio = CGFloat(min(max(Double(context.unlockedPercent) / 100.0, 0.15), 0.90))

        return Canvas { graphics, size in
            let w = size.width
            let h = size.height
            let baseRect = CGRect(origin: .zero, size: size)

            graphics.fill(Path(baseRect), with: .color(backdropBaseColor(isDark: isDark)))
            drawStreetBlocks(context: &graphics, size: size, isDark: isDark)

            switch context.style {
            case .atlasCorridor:
                if context.isFogOverlayVisible {
                    let revealR = min(w, h) * (0.20 + unlockRatio * 0.28)
                    drawFogLayer(context: &graphics, size: size, opacity: 0.72, revealCenter: CGPoint(x: w * 0.52, y: h * 0.36), revealRadius: revealR)
                }
                drawHexGridAccent(context: &graphics, size: size, strokeColor: theme.colors.mapCorridorStroke.opacity(0.28))
                drawCorridorAndQuestRoute(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .coldStartFog:
                graphics.fill(Path(baseRect), with: .color(theme.colors.mapFog))
                drawColdStartSpark(context: &graphics, size: size, borderWidth: sizing.borderStrong)
            case .reliefHillshade:
                drawReliefContours(context: &graphics, size: size, strokeWidth: sizing.hairline)
                drawCorridorAndQuestRoute(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .sunlightActiveRide:
                drawHexGridAccent(context: &graphics, size: size, strokeColor: theme.colors.borderSubtle.opacity(0.65))
                drawSunlightRideVector(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 3, isSunlight: isSunlight)
            case .tunnelGpsLost:
                drawFogLayer(context: &graphics, size: size, opacity: 0.45, revealCenter: CGPoint(x: w * 0.5, y: h * 0.38), revealRadius: min(w, h) * 0.25)
                drawTunnelSegment(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .antiCheatQuarantine:
                drawQuarantineTrack(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .privacyZoneEditor:
                drawPrivacyZoneCircle(context: &graphics, size: size, radiusFraction: context.privacyRadiusFraction, strokeWidth: sizing.borderStrong)
            case .sharePostcard:
                drawFogLayer(context: &graphics, size: size, opacity: 0.76, revealCenter: CGPoint(x: w * 0.56, y: h * 0.44), revealRadius: min(w, h) * 0.36)
                drawSharePostcardTrackAndPrivacy(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            }
        }
        .accessibilityHidden(true)
    }

    private func backdropBaseColor(isDark: Bool) -> Color {
        switch context.style {
        case .reliefHillshade:
            return theme.colors.accentRecordGreenTint
        case .sharePostcard:
            return theme.colors.surfaceBase
        default:
            return isDark ? theme.colors.surfaceDock : theme.colors.surfaceCard
        }
    }

    private func drawStreetBlocks(context: inout GraphicsContext, size: CGSize, isDark: Bool) {
        let w = size.width
        let h = size.height
        let blockColor = isDark ? theme.colors.surfaceElevated : theme.colors.surfaceDock
        let roadColor = isDark ? theme.colors.surfaceBase : theme.colors.borderSubtle

        var roads = Path()
        for step in 1..<7 {
            let frac = CGFloat(step) / 7.0
            roads.move(to: CGPoint(x: 0, y: h * frac))
            roads.addLine(to: CGPoint(x: w, y: h * frac + w * 0.08))
            roads.move(to: CGPoint(x: w * frac, y: 0))
            roads.addLine(to: CGPoint(x: w * frac - h * 0.06, y: h))
        }
        context.stroke(roads, with: .color(roadColor.opacity(0.65)), lineWidth: 2)

        for row in 0..<5 {
            for col in 0..<5 {
                let x = w * (0.06 + CGFloat(col) * 0.19)
                let y = h * (0.08 + CGFloat(row) * 0.18)
                let rect = CGRect(x: x, y: y, width: w * 0.12, height: h * 0.10)
                context.fill(Path(roundedRect: rect, cornerRadius: 4), with: .color(blockColor.opacity(0.75)))
            }
        }
    }

    private func drawFogLayer(
        context: inout GraphicsContext,
        size: CGSize,
        opacity: Double,
        revealCenter: CGPoint,
        revealRadius: CGFloat
    ) {
        var fogPath = Path()
        fogPath.addRect(CGRect(origin: .zero, size: size))
        let hole = CGRect(
            x: revealCenter.x - revealRadius,
            y: revealCenter.y - revealRadius,
            width: revealRadius * 2,
            height: revealRadius * 2
        )
        fogPath.addEllipse(in: hole)
        context.fill(fogPath, with: .color(theme.colors.mapFog.opacity(opacity)), style: FillStyle(eoFill: true))
    }

    private func drawHexGridAccent(context: inout GraphicsContext, size: CGSize, strokeColor: Color) {
        let r = min(size.width, size.height) * 0.075
        let centers = [
            CGPoint(x: size.width * 0.42, y: size.height * 0.30),
            CGPoint(x: size.width * 0.56, y: size.height * 0.30),
            CGPoint(x: size.width * 0.49, y: size.height * 0.39),
            CGPoint(x: size.width * 0.63, y: size.height * 0.39),
        ]
        for center in centers {
            var hex = Path()
            for idx in 0..<6 {
                let angle = (Double(idx) * 60.0 - 30.0) * .pi / 180.0
                let pt = CGPoint(
                    x: center.x + r * CGFloat(Foundation.cos(angle)),
                    y: center.y + r * CGFloat(Foundation.sin(angle))
                )
                if idx == 0 { hex.move(to: pt) } else { hex.addLine(to: pt) }
            }
            hex.closeSubpath()
            context.stroke(hex, with: .color(strokeColor), lineWidth: 1.5)
        }
    }

    private func drawCorridorAndQuestRoute(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat) {
        let w = size.width
        let h = size.height
        let riderPt = CGPoint(x: w * 0.50, y: h * 0.40)
        let targetPt = CGPoint(x: w * 0.64, y: h * 0.24)

        var revealed = Path()
        revealed.move(to: CGPoint(x: w * 0.50, y: h * 0.56))
        revealed.addLine(to: riderPt)
        context.stroke(
            revealed,
            with: .color(theme.colors.mapCorridorStroke),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
        )

        var quest = Path()
        quest.move(to: riderPt)
        quest.addQuadCurve(to: targetPt, control: CGPoint(x: w * 0.60, y: h * 0.33))
        context.stroke(
            quest,
            with: .color(theme.colors.mapRouteHighlight),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round, dash: [10, 8])
        )

        drawPin(context: &context, at: riderPt, fill: theme.colors.surfaceInversePill, ring: theme.colors.surfaceDock, radius: 14)
        drawPin(context: &context, at: targetPt, fill: theme.colors.surfaceDock, ring: theme.colors.surfaceInversePill, radius: 13)
    }

    private func drawColdStartSpark(context: inout GraphicsContext, size: CGSize, borderWidth: CGFloat) {
        let center = CGPoint(x: size.width * 0.50, y: size.height * 0.32)
        let outerR = min(size.width, size.height) * 0.14
        let innerR = outerR * 0.28
        let outerRect = CGRect(x: center.x - outerR, y: center.y - outerR, width: outerR * 2, height: outerR * 2)
        context.fill(Path(ellipseIn: outerRect), with: .color(theme.colors.accentCobaltTint.opacity(0.65)))
        context.stroke(
            Path(ellipseIn: outerRect),
            with: .color(theme.colors.accentCorridor),
            style: StrokeStyle(lineWidth: borderWidth, dash: [6, 5])
        )
        drawPin(context: &context, at: center, fill: theme.colors.surfaceInversePill, ring: theme.colors.accentAmber, radius: innerR)
    }

    private func drawReliefContours(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat) {
        let w = size.width
        let h = size.height
        for idx in 1...7 {
            let yBase = h * CGFloat(idx) * 0.13
            var ridge = Path()
            ridge.move(to: CGPoint(x: 0, y: yBase))
            ridge.addCurve(
                to: CGPoint(x: w, y: yBase - h * 0.06),
                control1: CGPoint(x: w * 0.35, y: yBase - h * 0.14),
                control2: CGPoint(x: w * 0.68, y: yBase + h * 0.08)
            )
            context.stroke(ridge, with: .color(theme.colors.accentRecordGreen.opacity(0.32)), lineWidth: strokeWidth * 1.5)
        }
    }

    private func drawSunlightRideVector(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat, isSunlight: Bool) {
        let w = size.width
        let h = size.height
        let riderPt = CGPoint(x: w * 0.50, y: h * 0.38)
        let nextTurnPt = CGPoint(x: w * 0.64, y: h * 0.24)

        var track = Path()
        track.move(to: CGPoint(x: w * 0.50, y: h * 0.56))
        track.addLine(to: riderPt)
        context.stroke(
            track,
            with: .color(isSunlight ? theme.colors.inkPrimary : theme.colors.mapCorridorStroke),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round)
        )

        var nextLeg = Path()
        nextLeg.move(to: riderPt)
        nextLeg.addLine(to: nextTurnPt)
        context.stroke(
            nextLeg,
            with: .color(theme.colors.inkPrimary),
            style: StrokeStyle(lineWidth: strokeWidth * 0.8, lineCap: .round, dash: [10, 8])
        )

        drawPin(context: &context, at: riderPt, fill: theme.colors.surfaceInversePill, ring: theme.colors.accentAmber, radius: 16)
    }

    private func drawTunnelSegment(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat) {
        let w = size.width
        let h = size.height
        let entryPt = CGPoint(x: w * 0.50, y: h * 0.38)
        let exitPt = CGPoint(x: w * 0.50, y: h * 0.22)

        var confirmed = Path()
        confirmed.move(to: CGPoint(x: w * 0.50, y: h * 0.54))
        confirmed.addLine(to: entryPt)
        context.stroke(confirmed, with: .color(theme.colors.inkPrimary), style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round))

        var tunnel = Path()
        tunnel.move(to: entryPt)
        tunnel.addLine(to: exitPt)
        context.stroke(
            tunnel,
            with: .color(theme.colors.accentTimerRed),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round, dash: [8, 6])
        )
        drawPin(context: &context, at: entryPt, fill: theme.colors.accentTimerRed, ring: theme.colors.surfaceDock, radius: 14)
    }

    private func drawQuarantineTrack(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat) {
        let w = size.width
        let h = size.height
        let startPt = CGPoint(x: w * 0.22, y: h * 0.38)
        let cutPt = CGPoint(x: w * 0.62, y: h * 0.26)
        let tailPt = CGPoint(x: w * 0.84, y: h * 0.18)

        var cleanTrack = Path()
        cleanTrack.move(to: startPt)
        cleanTrack.addQuadCurve(to: cutPt, control: CGPoint(x: w * 0.45, y: h * 0.34))
        context.stroke(cleanTrack, with: .color(theme.colors.mapCorridorStroke), style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round))

        var tail = Path()
        tail.move(to: cutPt)
        tail.addLine(to: tailPt)
        context.stroke(
            tail,
            with: .color(theme.colors.accentTimerRed),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round, dash: [10, 7])
        )
        drawPin(context: &context, at: cutPt, fill: theme.colors.accentTimerRed, ring: theme.colors.surfaceDock, radius: 10)
    }

    private func drawPrivacyZoneCircle(context: inout GraphicsContext, size: CGSize, radiusFraction: Double, strokeWidth: CGFloat) {
        let center = CGPoint(x: size.width * 0.50, y: size.height * 0.26)
        let minR = min(size.width, size.height) * 0.18
        let maxR = min(size.width, size.height) * 0.28
        let r = minR + (maxR - minR) * CGFloat(min(max(radiusFraction, 0), 1))
        let circleRect = CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)
        context.fill(Path(ellipseIn: circleRect), with: .color(theme.colors.mapPrivacyZone))
        context.stroke(
            Path(ellipseIn: circleRect),
            with: .color(theme.colors.accentCorridor),
            style: StrokeStyle(lineWidth: strokeWidth, dash: [8, 6])
        )
        let jitteredCenter = CGPoint(x: center.x - r * 0.24, y: center.y + r * 0.14)
        drawPin(context: &context, at: jitteredCenter, fill: theme.colors.surfaceInversePill, ring: theme.colors.surfaceDock, radius: 9)
    }

    private func drawSharePostcardTrackAndPrivacy(context: inout GraphicsContext, size: CGSize, strokeWidth: CGFloat) {
        let w = size.width
        let h = size.height
        let pzCenter = CGPoint(x: w * 0.30, y: h * 0.66)
        let pzR = min(w, h) * 0.19
        let pzRect = CGRect(x: pzCenter.x - pzR, y: pzCenter.y - pzR, width: pzR * 2, height: pzR * 2)
        context.fill(Path(ellipseIn: pzRect), with: .color(theme.colors.mapPrivacyZone))
        context.stroke(
            Path(ellipseIn: pzRect),
            with: .color(theme.colors.borderFocus),
            style: StrokeStyle(lineWidth: 2, dash: [6, 5])
        )

        let exitPt = CGPoint(x: pzCenter.x + pzR * 0.85, y: pzCenter.y - pzR * 0.55)
        let finishPt = CGPoint(x: w * 0.78, y: h * 0.22)
        var track = Path()
        track.move(to: exitPt)
        track.addQuadCurve(to: finishPt, control: CGPoint(x: w * 0.54, y: h * 0.36))
        context.stroke(track, with: .color(theme.colors.surfaceDock), style: StrokeStyle(lineWidth: strokeWidth + 3, lineCap: .round))
        context.stroke(track, with: .color(theme.colors.mapCorridorStroke), style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round))
        drawPin(context: &context, at: finishPt, fill: theme.colors.accentAmber, ring: theme.colors.surfaceInversePill, radius: 9)
    }

    private func drawPin(context: inout GraphicsContext, at point: CGPoint, fill: Color, ring: Color, radius: CGFloat) {
        let outer = CGRect(x: point.x - radius, y: point.y - radius, width: radius * 2, height: radius * 2)
        context.fill(Path(ellipseIn: outer), with: .color(ring))
        let innerR = radius * 0.72
        let inner = CGRect(x: point.x - innerR, y: point.y - innerR, width: innerR * 2, height: innerR * 2)
        context.fill(Path(ellipseIn: inner), with: .color(fill))
    }
}

struct TraVerseElevationProfileChart: View {
    @Environment(\.tvTheme) private var theme

    let peakLabel: String
    var elevationSamples: [Double] = []

    static func normalizedChartPoints(samples: [Double]) -> (points: [(x: Double, y: Double)], peakIndex: Int?) {
        let finite = samples.filter(\.isFinite)
        guard finite.count >= 2 else {
            return ([(0.0, 0.72), (1.0, 0.72)], nil)
        }
        guard let minVal = finite.min(), let maxVal = finite.max() else {
            return ([(0.0, 0.72), (1.0, 0.72)], nil)
        }
        let span = maxVal - minVal
        let denom = Double(finite.count - 1)
        guard denom > 0 else {
            return ([(0.0, 0.72), (1.0, 0.72)], nil)
        }

        if span <= 1e-6 {
            let flat = finite.indices.map { idx in
                (x: Double(idx) / denom, y: 0.56)
            }
            return (flat, finite.count / 2)
        }

        var peakIdx = 0
        var peakVal = finite[0]
        var pts: [(x: Double, y: Double)] = []
        pts.reserveCapacity(finite.count)
        for (idx, value) in finite.enumerated() {
            if value > peakVal {
                peakVal = value
                peakIdx = idx
            }
            let x = Double(idx) / denom
            let normalized = (value - minVal) / span
            let y = 0.84 - normalized * 0.60
            pts.append((x: x, y: min(max(y, 0.20), 0.88)))
        }
        return (pts, peakIdx)
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let normalized = Self.normalizedChartPoints(samples: elevationSamples)

        ZStack(alignment: .topTrailing) {
            Canvas { context, size in
                let w = size.width
                let h = size.height
                guard w > 0, h > 0 else { return }

                let pts = normalized.points.map { CGPoint(x: w * $0.x, y: h * $0.y) }
                guard pts.count >= 2 else { return }

                var area = Path()
                area.move(to: CGPoint(x: 0, y: h))
                for pt in pts {
                    area.addLine(to: pt)
                }
                area.addLine(to: CGPoint(x: w, y: h))
                area.closeSubpath()
                context.fill(area, with: .color(theme.colors.surfaceElevated))

                var ridge = Path()
                for (index, pt) in pts.enumerated() {
                    if index == 0 { ridge.move(to: pt) } else { ridge.addLine(to: pt) }
                }
                context.stroke(ridge, with: .color(theme.colors.inkPrimary), style: StrokeStyle(lineWidth: sizing.borderStrong, lineCap: .round, lineJoin: .round))

                if let peakIdx = normalized.peakIndex, pts.indices.contains(peakIdx) {
                    let peak = pts[peakIdx]
                    let dotR = theme.metrics.spacingXs + sizing.hairline
                    let dotRect = CGRect(x: peak.x - dotR, y: peak.y - dotR, width: dotR * 2, height: dotR * 2)
                    context.fill(Path(ellipseIn: dotRect), with: .color(theme.colors.accentAmber))
                    context.stroke(Path(ellipseIn: dotRect), with: .color(theme.colors.inkPrimary), lineWidth: sizing.hairline)
                }
            }

            Text(peakLabel)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkInverse)
                .padding(.horizontal, theme.metrics.spacingSm)
                .padding(.vertical, theme.metrics.spacingXs)
                .background(
                    theme.colors.surfaceInversePill,
                    in: RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
                )
                .padding(.top, theme.metrics.spacingSm)
                .padding(.trailing, theme.metrics.spacing2xl)
        }
        .frame(maxWidth: .infinity, minHeight: sizing.elevationChartHeight, maxHeight: sizing.elevationChartHeight)
        .background(theme.colors.surfaceCard, in: shape)
        .overlay(shape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        .accessibilityElement(children: .combine)
        .accessibilityLabel(peakLabel)
    }
}

struct TraVerseGarageDioramaBackdrop: View {
    @Environment(\.tvTheme) private var theme
    var isCompactThumbnail: Bool = false

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)

        Canvas { context, size in
            let w = size.width
            let h = size.height
            let sceneH = isCompactThumbnail ? h : min(h * 0.44, w * 0.92)
            let yOffset = isCompactThumbnail ? 0 : h * 0.06
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(theme.colors.surfaceCard))

            let floorY = yOffset + sceneH * 0.72
            let floorRect = CGRect(x: 0, y: floorY, width: w, height: max(h - floorY, 0))
            context.fill(Path(floorRect), with: .color(theme.colors.surfaceElevated))

            let podium = CGRect(x: w * 0.12, y: yOffset + sceneH * 0.66, width: w * 0.76, height: sceneH * 0.14)
            context.fill(Path(roundedRect: podium, cornerRadius: theme.metrics.radiusSm), with: .color(theme.colors.surfaceDock))
            context.stroke(Path(roundedRect: podium, cornerRadius: theme.metrics.radiusSm), with: .color(theme.colors.borderSubtle), lineWidth: sizing.hairline)

            let wallMap = CGRect(x: w * 0.56, y: yOffset + sceneH * 0.12, width: w * 0.30, height: sceneH * 0.36)
            context.fill(Path(roundedRect: wallMap, cornerRadius: theme.metrics.radiusSm), with: .color(theme.colors.surfaceInversePill))
            var wallRoute = Path()
            wallRoute.move(to: CGPoint(x: wallMap.minX + wallMap.width * 0.2, y: wallMap.maxY - wallMap.height * 0.2))
            wallRoute.addQuadCurve(
                to: CGPoint(x: wallMap.maxX - wallMap.width * 0.2, y: wallMap.minY + wallMap.height * 0.25),
                control: CGPoint(x: wallMap.midX, y: wallMap.midY - wallMap.height * 0.1)
            )
            context.stroke(wallRoute, with: .color(theme.colors.accentCorridor), lineWidth: sizing.borderStrong)

            let wheelR = min(w, sceneH) * 0.14
            let wheelY = yOffset + sceneH * 0.58
            let rearWheel = CGPoint(x: w * 0.34, y: wheelY)
            let frontWheel = CGPoint(x: w * 0.66, y: wheelY)
            for wheel in [rearWheel, frontWheel] {
                let rect = CGRect(x: wheel.x - wheelR, y: wheel.y - wheelR, width: wheelR * 2, height: wheelR * 2)
                context.stroke(Path(ellipseIn: rect), with: .color(theme.colors.inkPrimary), lineWidth: sizing.borderStrong * 1.4)
            }

            let bb = CGPoint(x: w * 0.48, y: wheelY)
            let seatTop = CGPoint(x: w * 0.43, y: yOffset + sceneH * 0.38)
            let headTop = CGPoint(x: w * 0.59, y: yOffset + sceneH * 0.39)
            var frame = Path()
            frame.move(to: rearWheel)
            frame.addLine(to: bb)
            frame.addLine(to: headTop)
            frame.addLine(to: seatTop)
            frame.addLine(to: rearWheel)
            frame.move(to: seatTop)
            frame.addLine(to: bb)
            frame.move(to: headTop)
            frame.addLine(to: frontWheel)
            context.stroke(frame, with: .color(theme.colors.accentRecordGreen), style: StrokeStyle(lineWidth: sizing.borderStrong * 1.6, lineCap: .round, lineJoin: .round))
        }
        .accessibilityHidden(true)
    }
}

struct TraVerseMiniGarageThumbnail: View {
    @Environment(\.tvTheme) private var theme

    var body: some View {
        TraVerseGarageDioramaBackdrop(isCompactThumbnail: true)
            .background(theme.colors.surfaceElevated)
    }
}
