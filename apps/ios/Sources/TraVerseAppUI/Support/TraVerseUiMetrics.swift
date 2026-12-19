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

struct TraVerseDevProBadge: View {
    @Environment(\.tvTheme) private var theme

    var label: String = "DEV PRO"

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        let textColor = theme.mode == .atlasDark ? theme.colors.accentAmber : theme.colors.accentAmberInk

        Text(label)
            .tvTextStyle(theme.typography.monoCapsule)
            .foregroundStyle(textColor)
            .padding(.horizontal, theme.metrics.spacingSm)
            .padding(.vertical, theme.metrics.spacingXs)
            .background(theme.colors.accentAmberTint, in: shape)
            .overlay(shape.strokeBorder(theme.colors.accentAmberBorder, lineWidth: sizing.hairline))
            .accessibilityLabel(label)
    }
}

struct TraVerseNavigationBackBar: View {
    @Environment(\.tvTheme) private var theme

    let title: String
    var trailingBadge: String? = nil
    let onBack: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        HStack(spacing: theme.metrics.spacingSm) {
            Button(action: onBack) {
                HStack(spacing: theme.metrics.spacingXs) {
                    Text("←")
                        .tvTextStyle(theme.typography.bodyMedium)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("Назад")
                        .tvTextStyle(theme.typography.bodyCaption)
                        .fontWeight(.semibold)
                        .foregroundStyle(theme.colors.inkPrimary)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceDock, in: pillShape)
                .overlay(pillShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Назад")

            Text(title)
                .tvTextStyle(theme.typography.monoCapsule)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)

            if let trailingBadge {
                TraVerseDevProBadge(label: trailingBadge)
            }
        }
    }
}

struct TraVerseBottomTabBar: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let activeTab = store.activePrimaryTab
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)

        VStack(spacing: 0) {
            Rectangle()
                .fill(theme.colors.borderSubtle)
                .frame(height: sizing.hairline)

            HStack(spacing: theme.metrics.spacingXs) {
                ForEach(TraVersePrimaryTab.allCases) { tab in
                    let isSelected = tab == activeTab
                    Button {
                        store.selectTab(tab)
                    } label: {
                        VStack(spacing: theme.metrics.spacingXs) {
                            TvIconView(
                                tab.icon,
                                size: theme.metrics.spacingLg,
                                color: isSelected ? theme.colors.accentCorridor : theme.colors.inkMuted
                            )
                            Text(tab.title)
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkMuted)
                                .lineLimit(1)
                                .minimumScaleFactor(0.8)
                        }
                        .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                        .padding(.vertical, theme.metrics.spacingXs)
                        .background(
                            isSelected ? theme.colors.surfaceCard : Color.clear,
                            in: pillShape
                        )
                        .overlay(
                            pillShape.strokeBorder(
                                isSelected ? theme.colors.borderSubtle : Color.clear,
                                lineWidth: sizing.hairline
                            )
                        )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tab.title)
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(.horizontal, theme.metrics.spacingSm)
            .padding(.top, theme.metrics.spacingXs)
            .padding(.bottom, theme.metrics.spacingSm)
            .background(theme.colors.surfaceDock)
        }
    }
}

struct TraVerseLocationDeniedBanner: View {
    @Environment(\.tvTheme) private var theme

    let onOpenSettings: () -> Void

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingSm) {
            TvStatusBanner(
                title: "ДОСТУП К GPS ОТКЛЮЧЁН",
                message: "Разрешите геолокацию в Настройках, чтобы видеть синюю точку, строить квесты от вас и записывать заезды.",
                tone: .amber
            )
            TvSecondaryButton(title: "ОТКРЫТЬ НАСТРОЙКИ") {
                onOpenSettings()
            }
        }
        .padding(theme.metrics.spacingSm)
        .background(theme.colors.surfaceDock, in: shape)
        .overlay(shape.strokeBorder(theme.colors.accentAmberBorder, lineWidth: sizing.hairline))
    }
}

struct TraVerseGarageBikeHeroCard: View {
    @Environment(\.tvTheme) private var theme

    let bikeName: String
    let profileTag: String
    let profileSubtitle: String
    let totalDistanceLabel: String
    let rideCount: Int
    let isDefault: Bool

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let cardShape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            HStack(alignment: .top, spacing: theme.metrics.spacingSm) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    HStack(spacing: theme.metrics.spacingXs) {
                        Text(profileTag)
                            .tvTextStyle(theme.typography.monoCapsule)
                            .foregroundStyle(theme.colors.accentCorridor)
                            .padding(.horizontal, theme.metrics.spacingSm)
                            .padding(.vertical, theme.metrics.spacingXs)
                            .background(theme.colors.accentCobaltTint, in: pillShape)

                        if isDefault {
                            Text("ПО УМОЛЧ.")
                                .tvTextStyle(theme.typography.monoCapsule)
                                .foregroundStyle(theme.colors.inkSecondary)
                                .padding(.horizontal, theme.metrics.spacingSm)
                                .padding(.vertical, theme.metrics.spacingXs)
                                .background(theme.colors.surfaceElevated, in: pillShape)
                        }
                    }

                    Text(bikeName)
                        .tvTextStyle(theme.typography.headingH1)
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(profileSubtitle)
                        .tvTextStyle(theme.typography.bodyCaption)
                        .foregroundStyle(theme.colors.inkSecondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                VStack(alignment: .trailing, spacing: theme.metrics.spacingXs) {
                    Text(totalDistanceLabel)
                        .tvTextStyle(theme.typography.headingH2)
                        .foregroundStyle(theme.colors.inkPrimary)
                    Text("\(rideCount) RIDE")
                        .tvTextStyle(theme.typography.monoCapsule)
                        .foregroundStyle(theme.colors.inkMuted)
                }
            }
        }
        .padding(theme.metrics.spacingLg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(theme.colors.surfaceCard, in: cardShape)
        .overlay(cardShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
    }
}

struct TraVerseMiniGarageThumbnail: View {
    @Environment(\.tvTheme) private var theme

    var body: some View {
        ZStack {
            theme.colors.accentCobaltTint
            TvIconView(.hexagon, size: theme.metrics.spacing2xl, color: theme.colors.accentCorridor)
        }
        .accessibilityHidden(true)
    }
}
