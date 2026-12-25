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
    private let bottomInsetExtra: TvDimension
    private let content: Content

    init(bottomInsetExtra: TvDimension = 0, @ViewBuilder content: () -> Content) {
        self.bottomInsetExtra = bottomInsetExtra
        self.content = content()
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let inner = VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            content
        }
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.top, theme.metrics.spacingLg)
        .padding(.bottom, sizing.floatingTabBarClearance + bottomInsetExtra)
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
    // TraVerse 2.0 §5.5: 220pt airy 3D bike showroom (touchHudPrimary=64 * 3 + spacingXl=20 + spacingSm=8 = 220pt)
    var bikeShowcaseHeight: TvDimension { metrics.touchHudPrimary * 3 + metrics.spacingXl + metrics.spacingSm }
    var elevationChartHeight: TvDimension { metrics.touchHudSecondary * 2 }
    var switcherMaxWidth: TvDimension { metrics.touchHudPrimary * 3 + metrics.spacingLg }
    var compactPillMinWidth: TvDimension { metrics.touchMin + metrics.spacing2xl }
    var tabIconSize: TvDimension { metrics.spacingLg + borderStrong }
    // TraVerse 3.0 Concentric Chrome Radii: Dock R_outer=28 -> R_inner=24 (pad 4), Controls R=22, Sheet R_top=32 -> inner R=16.
    var floatingTabBarHeight: TvDimension { metrics.touchHudSecondary + metrics.spacingSm }
    var floatingTabBarRadius: TvDimension { metrics.radiusXl + metrics.spacingXs }
    var floatingTabBarInnerRadius: TvDimension { metrics.radiusXl }
    var controlsStackRadius: TvDimension { metrics.radiusXl - borderStrong }
    var sheetTopRadius: TvDimension { metrics.radiusXl + metrics.spacingSm }
    var floatingTabBarClearance: TvDimension { metrics.touchHudPrimary + metrics.touchMin }
    var primaryCtaHeight: TvDimension { metrics.touchMin + metrics.spacingSm }
    var progressBarHeight: TvDimension { metrics.spacingXs + borderStrong }
    var themeTileHeight: TvDimension { metrics.touchHudSecondary + metrics.spacingXs }
}

struct TraVerseMachinedGlassModifier: ViewModifier {
    @Environment(\.tvTheme) private var theme
    let role: TvSurfaceRole
    let cornerRadius: TvDimension
    let preference: TvSurfaceGlassPreference
    let overrideReduceTransparency: Bool?

    func body(content: Content) -> some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let isSunlight = theme.isOpaqueSurfaceRequired

        content
            .tvSurfaceGlass(
                role: role,
                cornerRadius: cornerRadius,
                preference: preference,
                overrideReduceTransparency: overrideReduceTransparency
            )
            .overlay(
                shape.strokeBorder(
                    isSunlight ? theme.colors.borderStrong : theme.colors.surfaceGlassBorder,
                    lineWidth: isSunlight ? sizing.borderMedium : sizing.hairline
                )
            )
            .overlay(alignment: .top) {
                if !isSunlight {
                    shape
                        .strokeBorder(theme.colors.surfaceGlassSpecular, lineWidth: sizing.hairline)
                        .mask(
                            LinearGradient(
                                colors: [theme.colors.surfaceGlassSpecular, Color.clear],
                                startPoint: .top,
                                endPoint: .center
                            )
                        )
                        .allowsHitTesting(false)
                }
            }
    }
}

extension View {
    func tvMachinedGlass(
        role: TvSurfaceRole = .dock,
        cornerRadius: TvDimension,
        preference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil
    ) -> some View {
        modifier(
            TraVerseMachinedGlassModifier(
                role: role,
                cornerRadius: cornerRadius,
                preference: preference,
                overrideReduceTransparency: overrideReduceTransparency
            )
        )
    }
}

public enum TraVerseMapBackdropStyle: Sendable, Equatable {
    case atlasCorridor
    case coldStartFog
    case reliefHillshade
    case sunlightActiveRide
    case tunnelGpsLost
    case antiCheatQuarantine
    case privacyZoneEditor
    case postRideCelebration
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
    public let isPrivacyZoneCenterLocked: Bool
    public let isGpsSignalLost: Bool
    public let isLocationAuthorized: Bool
    public let mapFogTokens: TvMapFogTokens
    public let isCyclewaysVisible: Bool
    public let isContoursVisible: Bool
    public let isBuildings3DVisible: Bool
    public let isRouteBuilderActive: Bool
    public let isRouteBuilderElevationExpanded: Bool
    public let cameraTrackingMode: MapCameraTrackingMode
    public let cameraBearingDeg: Double
    public let cameraPitchDeg: Double
    public let animateCamera: Bool
    public let bottomInsetOverride: Double?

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
        isPrivacyZoneCenterLocked: Bool = false,
        isGpsSignalLost: Bool,
        isLocationAuthorized: Bool = false,
        mapFogTokens: TvMapFogTokens,
        isCyclewaysVisible: Bool = true,
        isContoursVisible: Bool = true,
        isBuildings3DVisible: Bool = true,
        isRouteBuilderActive: Bool = false,
        isRouteBuilderElevationExpanded: Bool = false,
        cameraTrackingMode: MapCameraTrackingMode = .followNorthUp,
        cameraBearingDeg: Double = 0.0,
        cameraPitchDeg: Double = 0.0,
        animateCamera: Bool = true,
        bottomInsetOverride: Double? = nil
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
        self.isPrivacyZoneCenterLocked = isPrivacyZoneCenterLocked
        self.isGpsSignalLost = isGpsSignalLost
        self.isLocationAuthorized = isLocationAuthorized
        self.mapFogTokens = mapFogTokens
        self.isCyclewaysVisible = isCyclewaysVisible
        self.isContoursVisible = isContoursVisible
        self.isBuildings3DVisible = isBuildings3DVisible
        self.isRouteBuilderActive = isRouteBuilderActive
        self.isRouteBuilderElevationExpanded = isRouteBuilderElevationExpanded
        self.cameraTrackingMode = cameraTrackingMode
        self.cameraBearingDeg = cameraBearingDeg
        self.cameraPitchDeg = cameraPitchDeg
        self.animateCamera = animateCamera
        self.bottomInsetOverride = bottomInsetOverride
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
                    let center = CGPoint(x: w * 0.52, y: h * 0.36)
                    drawFogLayer(context: &graphics, size: size, opacity: theme.mapFog.fog.alpha, revealCenter: center, revealRadius: revealR)
                    drawFrontierOutline(context: &graphics, center: center, radius: revealR)
                }
                drawCorridorAndQuestRoute(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.2)
            case .coldStartFog:
                graphics.fill(Path(baseRect), with: .color(theme.colors.mapFog))
                drawColdStartSpark(context: &graphics, size: size, borderWidth: sizing.borderStrong)
            case .reliefHillshade:
                drawReliefContours(context: &graphics, size: size, strokeWidth: sizing.hairline)
                drawCorridorAndQuestRoute(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.2)
            case .sunlightActiveRide:
                let revealR = min(w, h) * 0.30
                let center = CGPoint(x: w * 0.50, y: h * 0.38)
                drawFogLayer(context: &graphics, size: size, opacity: theme.mapFog.fog.alpha, revealCenter: center, revealRadius: revealR)
                drawFrontierOutline(context: &graphics, center: center, radius: revealR)
                drawSunlightRideVector(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5, isSunlight: isSunlight)
            case .tunnelGpsLost:
                drawFogLayer(context: &graphics, size: size, opacity: 0.45, revealCenter: CGPoint(x: w * 0.5, y: h * 0.38), revealRadius: min(w, h) * 0.25)
                drawTunnelSegment(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .antiCheatQuarantine:
                drawQuarantineTrack(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            case .privacyZoneEditor:
                drawPrivacyZoneCircle(context: &graphics, size: size, radiusFraction: context.privacyRadiusFraction, strokeWidth: sizing.borderStrong)
            case .postRideCelebration:
                let center = CGPoint(x: w * 0.56, y: h * 0.44)
                let revealR = min(w, h) * 0.36
                if context.isFogOverlayVisible {
                    drawFogLayer(context: &graphics, size: size, opacity: theme.mapFog.fog.alpha, revealCenter: center, revealRadius: revealR)
                    drawFrontierOutline(context: &graphics, center: center, radius: revealR)
                }
                if context.privacyZoneMasked {
                    drawSharePostcardTrackAndPrivacy(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
                } else {
                    drawCorridorAndQuestRoute(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.2)
                }
            case .sharePostcard:
                let center = CGPoint(x: w * 0.56, y: h * 0.44)
                let revealR = min(w, h) * 0.36
                drawFogLayer(context: &graphics, size: size, opacity: theme.mapFog.fog.alpha, revealCenter: center, revealRadius: revealR)
                drawFrontierOutline(context: &graphics, center: center, radius: revealR)
                drawSharePostcardTrackAndPrivacy(context: &graphics, size: size, strokeWidth: sizing.borderStrong * 2.5)
            }
        }
        .accessibilityHidden(true)
    }

    private func backdropBaseColor(isDark: Bool) -> Color {
        switch context.style {
        case .reliefHillshade:
            return theme.mapFog.park.color
        default:
            return theme.mapFog.ground.color
        }
    }

    private func drawStreetBlocks(context: inout GraphicsContext, size: CGSize, isDark: Bool) {
        let w = size.width
        let h = size.height

        // C1 Topo-Paper & Amber: sage/pine park & azure/sapphire water accents
        let parkRect = CGRect(x: w * 0.08, y: h * 0.14, width: w * 0.34, height: h * 0.26)
        context.fill(Path(roundedRect: parkRect, cornerRadius: 16), with: .color(theme.mapFog.park.color))

        var river = Path()
        river.move(to: CGPoint(x: 0, y: h * 0.62))
        river.addCurve(
            to: CGPoint(x: w, y: h * 0.42),
            control1: CGPoint(x: w * 0.34, y: h * 0.54),
            control2: CGPoint(x: w * 0.66, y: h * 0.60)
        )
        context.stroke(river, with: .color(theme.mapFog.waterStroke.color), style: StrokeStyle(lineWidth: 16, lineCap: .round))
        context.stroke(river, with: .color(theme.mapFog.water.color), style: StrokeStyle(lineWidth: 12, lineCap: .round))

        var roads = Path()
        for step in 1..<7 {
            let frac = CGFloat(step) / 7.0
            roads.move(to: CGPoint(x: 0, y: h * frac))
            roads.addLine(to: CGPoint(x: w, y: h * frac + w * 0.08))
            roads.move(to: CGPoint(x: w * frac, y: 0))
            roads.addLine(to: CGPoint(x: w * frac - h * 0.06, y: h))
        }
        context.stroke(roads, with: .color(theme.mapFog.roadCasing.color), lineWidth: 4.5)
        context.stroke(roads, with: .color(theme.mapFog.roadFill.color), lineWidth: 2.5)

        var cycleway = Path()
        cycleway.move(to: CGPoint(x: w * 0.18, y: h * 0.56))
        cycleway.addQuadCurve(to: CGPoint(x: w * 0.78, y: h * 0.26), control: CGPoint(x: w * 0.48, y: h * 0.34))
        context.stroke(
            cycleway,
            with: .color(theme.mapFog.cycleway.color),
            style: StrokeStyle(lineWidth: 2.8, lineCap: .round, dash: [6, 4])
        )
    }

    private func sharpHexPath(center: CGPoint, radius: CGFloat) -> Path {
        var path = Path()
        for vertex in 0..<6 {
            let angle = (Double.pi / 3.0) * Double(vertex) + (Double.pi / 6.0)
            let pt = CGPoint(
                x: center.x + radius * CGFloat(cos(angle)),
                y: center.y + radius * CGFloat(sin(angle))
            )
            if vertex == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
        }
        path.closeSubpath()
        return path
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
        fogPath.addPath(sharpHexPath(center: revealCenter, radius: revealRadius))
        context.fill(fogPath, with: .color(theme.colors.mapFog.opacity(opacity)), style: FillStyle(eoFill: true))
    }

    private func drawFrontierOutline(
        context: inout GraphicsContext,
        center: CGPoint,
        radius: CGFloat
    ) {
        // INVARIANT: Razor-sharp 120° geometric hexagon frontier with miter joins (zero circles, zero Chaikin rounding).
        let hex = sharpHexPath(center: center, radius: radius)
        context.stroke(
            hex,
            with: .color(theme.colors.mapFrontierHalo),
            style: StrokeStyle(lineWidth: 6.5, lineCap: .butt, lineJoin: .miter)
        )
        context.stroke(
            hex,
            with: .color(theme.colors.mapFrontierStroke),
            style: StrokeStyle(lineWidth: 2.2, lineCap: .butt, lineJoin: .miter)
        )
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
            with: .color(theme.colors.mapRouteCasing),
            style: StrokeStyle(lineWidth: strokeWidth + 3.5, lineCap: .round, lineJoin: .round)
        )
        context.stroke(
            quest,
            with: .color(theme.colors.mapPlannedRoute),
            style: StrokeStyle(lineWidth: strokeWidth, lineCap: .round, lineJoin: .round)
        )

        drawPin(context: &context, at: riderPt, fill: theme.colors.mapPinFill, ring: theme.colors.mapPinBorder, radius: 14)
        drawPin(context: &context, at: targetPt, fill: theme.colors.mapPinFill, ring: theme.colors.mapPinBorder, radius: 13)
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
            with: .color(theme.colors.mapRouteCasing),
            style: StrokeStyle(lineWidth: strokeWidth + 3.0, lineCap: .round, lineJoin: .round)
        )
        context.stroke(
            nextLeg,
            with: .color(theme.colors.mapPlannedRoute),
            style: StrokeStyle(lineWidth: strokeWidth * 0.9, lineCap: .round, lineJoin: .round)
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
    var scrubFraction: Double? = nil
    var onScrubFraction: ((Double?) -> Void)? = nil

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

    static func resolvePeakBadgeLabel(peakLabel: String, elevationSamples: [Double]) -> String {
        guard let maxSample = elevationSamples.filter(\.isFinite).max() else {
            return peakLabel
        }
        let maxRounded = Int(maxSample.rounded())
        let trimmed = peakLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != "—", trimmed != "-", trimmed != "−" else {
            return "\(maxRounded) м"
        }
        let normalized = trimmed.replacingOccurrences(of: "−", with: "-")
        var idx = normalized.startIndex
        if idx < normalized.endIndex, normalized[idx] == "-" || normalized[idx] == "+" {
            idx = normalized.index(after: idx)
        }
        let digitStart = idx
        while idx < normalized.endIndex, normalized[idx].isASCII && normalized[idx].isNumber {
            idx = normalized.index(after: idx)
        }
        guard digitStart < idx, let parsed = Int(normalized[..<idx]) else {
            return "\(maxRounded) м"
        }
        if parsed < maxRounded {
            return "\(maxRounded) м"
        }
        return peakLabel
    }

    private var resolvedPeakBadgeLabel: String {
        Self.resolvePeakBadgeLabel(peakLabel: peakLabel, elevationSamples: elevationSamples)
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let normalized = Self.normalizedChartPoints(samples: elevationSamples)
        let effectivePeakLabel = resolvedPeakBadgeLabel

        GeometryReader { proxy in
            ZStack(alignment: .topTrailing) {
                Canvas { context, size in
                    let w = size.width
                    let h = size.height
                    guard w > 0, h > 0 else { return }

                    // INVARIANT: 12pt horizontal inset inside Canvas so edge scrubber/peak dots never clip against chart bounds.
                    let padX = min(theme.metrics.spacingMd, w * 0.12)
                    let drawW = max(1.0, w - padX * 2.0)
                    let pts = normalized.points.map { CGPoint(x: padX + drawW * $0.x, y: h * $0.y) }
                    guard pts.count >= 2 else { return }

                    var area = Path()
                    area.move(to: CGPoint(x: padX, y: h))
                    for pt in pts {
                        area.addLine(to: pt)
                    }
                    area.addLine(to: CGPoint(x: padX + drawW, y: h))
                    area.closeSubpath()
                    context.fill(area, with: .color(theme.colors.accentPrimaryTint))

                    var ridge = Path()
                    for (index, pt) in pts.enumerated() {
                        if index == 0 { ridge.move(to: pt) } else { ridge.addLine(to: pt) }
                    }
                    context.stroke(ridge, with: .color(theme.colors.accentPrimary), style: StrokeStyle(lineWidth: sizing.borderStrong, lineCap: .round, lineJoin: .round))

                    if let fraction = scrubFraction {
                        let clamped = min(max(fraction, 0.0), 1.0)
                        let idxF = clamped * Double(pts.count - 1)
                        let lo = Int(floor(idxF))
                        let hi = min(pts.count - 1, lo + 1)
                        let t = CGFloat(idxF - Double(lo))
                        let x = pts[lo].x + (pts[hi].x - pts[lo].x) * t
                        let y = pts[lo].y + (pts[hi].y - pts[lo].y) * t
                        var guide = Path()
                        guide.move(to: CGPoint(x: x, y: 0))
                        guide.addLine(to: CGPoint(x: x, y: h))
                        context.stroke(guide, with: .color(theme.colors.accentPrimary.opacity(0.45)), lineWidth: sizing.hairline)
                        let dotR = theme.metrics.spacingXs + sizing.borderStrong
                        let dotRect = CGRect(x: x - dotR, y: y - dotR, width: dotR * 2, height: dotR * 2)
                        context.fill(Path(ellipseIn: dotRect), with: .color(theme.colors.accentPrimary))
                        context.stroke(Path(ellipseIn: dotRect), with: .color(theme.colors.surfaceCard), lineWidth: sizing.borderStrong)
                    } else if let peakIdx = normalized.peakIndex, pts.indices.contains(peakIdx) {
                        let peak = pts[peakIdx]
                        let dotR = theme.metrics.spacingXs + sizing.hairline
                        let dotRect = CGRect(x: peak.x - dotR, y: peak.y - dotR, width: dotR * 2, height: dotR * 2)
                        context.fill(Path(ellipseIn: dotRect), with: .color(theme.colors.accentSecondary))
                        context.stroke(Path(ellipseIn: dotRect), with: .color(theme.colors.surfaceCard), lineWidth: sizing.hairline)
                    }
                }

                Text(effectivePeakLabel)
                    .tvTextStyle(theme.typography.captionMetric)
                    .monospacedDigit()
                    .foregroundStyle(theme.colors.inkSecondary)
                    .padding(.horizontal, theme.metrics.spacingSm)
                    .padding(.vertical, theme.metrics.spacingXs)
                    .background(
                        theme.colors.surfaceCard.opacity(0.92),
                        in: RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)
                    )
                    .padding(.top, theme.metrics.spacingSm)
                    .padding(.trailing, theme.metrics.spacingSm)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        guard let onScrubFraction, proxy.size.width > 1 else { return }
                        let frac = min(max(Double(value.location.x / proxy.size.width), 0.0), 1.0)
                        onScrubFraction(frac)
                    }
                    .onEnded { _ in
                        onScrubFraction?(nil)
                    }
            )
        }
        .frame(maxWidth: .infinity, minHeight: sizing.elevationChartHeight, maxHeight: sizing.elevationChartHeight)
        .background(theme.colors.surfaceElevated, in: shape)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(effectivePeakLabel)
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

    let parentLabel: String
    let title: String
    var trailingBadge: String? = nil
    var trailingActionTitle: String? = nil
    var onTrailingAction: (() -> Void)? = nil
    let onBack: () -> Void

    init(
        parentLabel: String = "Назад",
        title: String,
        trailingBadge: String? = nil,
        trailingActionTitle: String? = nil,
        onTrailingAction: (() -> Void)? = nil,
        onBack: @escaping () -> Void
    ) {
        self.parentLabel = parentLabel
        self.title = title
        self.trailingBadge = trailingBadge
        self.trailingActionTitle = trailingActionTitle
        self.onTrailingAction = onTrailingAction
        self.onBack = onBack
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let pillShape = RoundedRectangle(cornerRadius: theme.metrics.radiusPill, style: .continuous)

        HStack(spacing: theme.metrics.spacingSm) {
            Button(action: onBack) {
                HStack(spacing: theme.metrics.spacingXs) {
                    TvIconView(.back, size: theme.metrics.spacingMd + sizing.borderStrong, color: theme.colors.accentPrimary, weight: .semibold)
                    Text(parentLabel)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.accentPrimary)
                        .lineLimit(1)
                }
                .padding(.horizontal, theme.metrics.spacingMd)
                .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                .background(theme.colors.surfaceAtlasDock, in: pillShape)
                .overlay(pillShape.strokeBorder(theme.colors.borderAtlasSubtle, lineWidth: sizing.hairline))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Назад: \(parentLabel)")

            Text(title)
                .tvTextStyle(theme.typography.headingH2)
                .foregroundStyle(theme.colors.inkPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.85)
                .frame(maxWidth: .infinity, alignment: .center)

            if let trailingActionTitle, let onTrailingAction {
                Button(action: onTrailingAction) {
                    Text(trailingActionTitle)
                        .tvTextStyle(theme.typography.bodyMedium)
                        .foregroundStyle(theme.colors.accentCorridor)
                        .padding(.horizontal, theme.metrics.spacingMd)
                        .frame(minWidth: theme.metrics.touchMin, minHeight: theme.metrics.touchMin)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(trailingActionTitle)
            } else if let trailingBadge {
                TraVerseDevProBadge(label: trailingBadge)
            } else {
                Spacer()
                    .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
            }
        }
    }
}

private struct TraVerseTabIconView: View {
    let tab: TraVersePrimaryTab
    let size: TvDimension
    let color: Color
    let filled: Bool

    var body: some View {
        let icon: TvIcon = {
            switch tab {
            case .atlas: return .map
            case .garage: return .bicycle
            case .data: return .journal
            case .settings: return .settings
            }
        }()
        TvIconView(icon, size: size, color: color, weight: filled ? .semibold : .medium, filled: filled)
    }
}

struct TraVerseBottomTabBar: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var store: TraVerseUiStore

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let activeTab = store.activePrimaryTab
        // Concentric Liquid Glass Dock: R_outer = 28pt, pad = 4pt -> active inner pill R_inner = 24pt.
        let innerPillShape = RoundedRectangle(cornerRadius: sizing.floatingTabBarInnerRadius, style: .continuous)

        HStack(spacing: theme.metrics.spacingXs) {
            ForEach(TraVersePrimaryTab.allCases) { tab in
                let isSelected = tab == activeTab
                Button {
                    TvHaptics.trigger(.selection)
                    withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: reduceMotion)) {
                        store.selectTab(tab)
                    }
                } label: {
                    VStack(spacing: theme.metrics.spacingXs * 0.5) {
                        TraVerseTabIconView(
                            tab: tab,
                            size: sizing.tabIconSize,
                            color: isSelected ? theme.colors.accentPrimary : theme.colors.inkTertiary,
                            filled: isSelected
                        )
                        Text(tab.title)
                            .tvTextStyle(theme.typography.captionMetric)
                            .fontWeight(isSelected ? .semibold : .medium)
                            .foregroundStyle(isSelected ? theme.colors.accentPrimary : theme.colors.inkTertiary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity, minHeight: sizing.floatingTabBarHeight - theme.metrics.spacingSm)
                    .background(
                        isSelected ? theme.colors.surfaceElevated : Color.clear,
                        in: innerPillShape
                    )
                    .overlay {
                        if isSelected {
                            innerPillShape.strokeBorder(
                                theme.isDarkAppearance ? theme.colors.surfaceGlassBorder : theme.colors.borderSubtle,
                                lineWidth: sizing.hairline
                            )
                        }
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tab.title)
                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
            }
        }
        .padding(theme.metrics.spacingXs)
        .frame(height: sizing.floatingTabBarHeight)
        .tvMachinedGlass(
            role: .dock,
            cornerRadius: sizing.floatingTabBarRadius,
            preference: store.surfaceGlassPreference,
            overrideReduceTransparency: store.overrideReduceTransparency
        )
        .padding(.horizontal, theme.metrics.safeAreaSide)
        .padding(.bottom, theme.metrics.spacingXs)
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

struct BikeShowcaseSlot3DReady: View {
    #if !canImport(UIKit)
    private enum DragAxisLock {
        case undecided
        case horizontal
        case vertical
    }
    #endif

    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion

    let profile: BikeValhallaProfile
    let chainWearFraction: Double
    let padsWearFraction: Double
    let initialPreset: Bike3DCameraPreset
    let reduceMotionOverride: Bool?
    let onFocusComponent: ((BikeMaintenanceFocus) -> Void)?

    @State private var showcaseState: Bike3DShowcaseState
    @State private var animatedYaw: Double
    @State private var animatedPitch: Double
    @State private var fromProfile: BikeValhallaProfile
    @State private var targetProfile: BikeValhallaProfile
    @State private var morphProgress: Double = 1.0
    @State private var dragStartYaw: Double?
    @State private var hasInteractedWithStage: Bool = false
    #if !canImport(UIKit)
    @State private var dragAxisLock: DragAxisLock = .undecided
    #endif

    init(
        profile: BikeValhallaProfile,
        chainWearFraction: Double = 0.0,
        padsWearFraction: Double = 0.0,
        initialPreset: Bike3DCameraPreset = .threeQuarter,
        reduceMotionOverride: Bool? = nil,
        onFocusComponent: ((BikeMaintenanceFocus) -> Void)? = nil
    ) {
        self.profile = profile
        self.chainWearFraction = chainWearFraction
        self.padsWearFraction = padsWearFraction
        self.initialPreset = initialPreset
        self.reduceMotionOverride = reduceMotionOverride
        self.onFocusComponent = onFocusComponent
        let initial = Bike3DShowcaseState(preset: initialPreset, showPresetLabel: false)
        _showcaseState = State(initialValue: initial)
        _animatedYaw = State(initialValue: Double(initial.yawRadians))
        _animatedPitch = State(initialValue: Double(initial.pitchRadians))
        _fromProfile = State(initialValue: profile)
        _targetProfile = State(initialValue: profile)
    }

    private var effectiveReduceMotion: Bool {
        reduceMotionOverride ?? systemReduceMotion
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let slotShape = RoundedRectangle(cornerRadius: theme.metrics.radiusXl, style: .continuous)
        let chainFloat = Float(chainWearFraction)
        let padsFloat = Float(padsWearFraction)
        let chainSeverity = ProceduralBike3DModel.wearSeverity(chainFloat)
        let padsSeverity = ProceduralBike3DModel.wearSeverity(padsFloat)
        let wearAccessibility = "Интерактивный 3D-велосипед. Цепь: \(Bike3DShowcaseLogic.wearStatusLabelRu(chainSeverity)); тормозные колодки: \(Bike3DShowcaseLogic.wearStatusLabelRu(padsSeverity)). Свайпните горизонтально для вращения или нажмите на узел для перехода к износу."

        let bikeCanvas = ProceduralBike3DCanvas(
            fromProfile: fromProfile,
            targetProfile: targetProfile,
            morphProgress: morphProgress,
            yawRadians: animatedYaw,
            pitchRadians: animatedPitch,
            chainWearFraction: chainFloat,
            padsWearFraction: padsFloat,
            theme: theme
        )
        .accessibilityHidden(true)

        GeometryReader { geometry in
            let canvasSize = geometry.size
            #if !canImport(UIKit)
            let slotWidth = max(Float(canvasSize.width), 1.0)
            #endif

            ZStack(alignment: .topTrailing) {
                bikeCanvas

                #if canImport(UIKit)
                Bike3DHorizontalPanOverlay(
                    onDragStart: {
                        dragStartYaw = animatedYaw
                        if !hasInteractedWithStage {
                            withAnimation(TvMotion.resolvedEaseOut(TvMotion.tabSwitch, reduceMotion: effectiveReduceMotion)) {
                                hasInteractedWithStage = true
                            }
                        }
                    },
                    onDragChanged: { translationX, width in
                        let baseYaw = dragStartYaw ?? animatedYaw
                        let deltaYaw = (Float(translationX) / Float(max(width, 1.0))) * ProceduralBike3DModel.twoPi
                        animatedYaw = baseYaw + Double(deltaYaw)
                    },
                    onDragEnded: { velocityX, width in
                        dragStartYaw = nil
                        let velocityRadPerSec = (Float(velocityX) / Float(max(width, 1.0))) * ProceduralBike3DModel.twoPi
                        let inertiaDelta = Bike3DShowcaseLogic.resolveInertiaDeltaYaw(
                            velocityRadPerSec: velocityRadPerSec,
                            reduceMotion: effectiveReduceMotion
                        )
                        if inertiaDelta != 0.0 {
                            withAnimation(.interactiveSpring(response: 0.36, dampingFraction: 0.92)) {
                                animatedYaw += Double(inertiaDelta)
                            }
                        }
                        showcaseState.yawRadians = ProceduralBike3DModel.normalizeYawRadians(Float(animatedYaw))
                    }
                )
                .simultaneousGesture(
                    SpatialTapGesture()
                        .onEnded { value in
                            handleStageTap(at: value.location, canvasSize: canvasSize)
                        }
                )
                #else
                Color.clear
                    .contentShape(Rectangle())
                    .simultaneousGesture(
                        SpatialTapGesture()
                            .onEnded { value in
                                handleStageTap(at: value.location, canvasSize: canvasSize)
                            }
                    )
                    .simultaneousGesture(
                        DragGesture(minimumDistance: 10, coordinateSpace: .local)
                            .onChanged { value in
                                let dx = value.translation.width
                                let dy = value.translation.height
                                if dragAxisLock == .undecided {
                                    if abs(dx) >= abs(dy) * 1.15 {
                                        dragAxisLock = .horizontal
                                        dragStartYaw = animatedYaw
                                        if !hasInteractedWithStage {
                                            hasInteractedWithStage = true
                                        }
                                    } else {
                                        dragAxisLock = .vertical
                                    }
                                }
                                guard dragAxisLock == .horizontal, let baseYaw = dragStartYaw else { return }
                                let deltaYaw = (Float(dx) / slotWidth) * ProceduralBike3DModel.twoPi
                                animatedYaw = baseYaw + Double(deltaYaw)
                            }
                            .onEnded { value in
                                defer {
                                    dragAxisLock = .undecided
                                    dragStartYaw = nil
                                }
                                guard dragAxisLock == .horizontal else { return }
                                let extraWidth = Float(value.predictedEndTranslation.width - value.translation.width)
                                let velocityProxy = (extraWidth / slotWidth) * ProceduralBike3DModel.twoPi * 2.5
                                let inertiaDelta = Bike3DShowcaseLogic.resolveInertiaDeltaYaw(
                                    velocityRadPerSec: velocityProxy,
                                    reduceMotion: effectiveReduceMotion
                                )
                                if inertiaDelta != 0.0 {
                                    withAnimation(.interactiveSpring(response: 0.36, dampingFraction: 0.92)) {
                                        animatedYaw += Double(inertiaDelta)
                                    }
                                }
                                showcaseState.yawRadians = ProceduralBike3DModel.normalizeYawRadians(Float(animatedYaw))
                            }
                    )
                #endif

                // TraVerse 2.0 §5.5: Zero 4-corner badge clutter — ONLY 1 quiet rotate.3d cue fading out after first drag.
                if !hasInteractedWithStage {
                    TvIconView(.rotate3d, size: theme.metrics.spacingXl, color: theme.colors.inkTertiary, weight: .medium)
                        .padding(theme.metrics.spacingMd)
                        .transition(.opacity)
                        .allowsHitTesting(false)
                }
            }
        }
        .frame(maxWidth: .infinity, minHeight: sizing.bikeShowcaseHeight, maxHeight: sizing.bikeShowcaseHeight)
        .background(theme.colors.surfaceCard, in: slotShape)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(wearAccessibility)
        .onChange(of: profile) { newProfile in
            guard newProfile != targetProfile else { return }
            fromProfile = targetProfile
            targetProfile = newProfile
            if Bike3DShowcaseLogic.shouldAnimateTransition(reduceMotion: effectiveReduceMotion) {
                morphProgress = 0.0
                withAnimation(TvMotion.resolved(TvMotion.profileMorph, reduceMotion: effectiveReduceMotion)) {
                    morphProgress = 1.0
                }
            } else {
                fromProfile = newProfile
                morphProgress = 1.0
            }
        }
    }

    private func handleStageTap(at point: CGPoint, canvasSize: CGSize) {
        guard let onFocusComponent else { return }
        if let hitRole = Bike3DShowcaseLogic.hitTestWearComponent(
            tapPoint: point,
            canvasSize: canvasSize,
            profile: targetProfile,
            yawRadians: Float(animatedYaw),
            pitchRadians: Float(animatedPitch)
        ) {
            TvHaptics.trigger(.selection)
            switch hitRole {
            case .chainDrivetrain:
                onFocusComponent(.chain)
            case .brakeCalipersRotors:
                onFocusComponent(.pads)
            default:
                break
            }
        }
    }
}

struct TraVerseGarageBikeHeroCard: View {
    @Environment(\.tvTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let bikeName: String
    let profile: BikeValhallaProfile
    let totalDistanceLabel: String
    let rideCount: Int
    let isDefault: Bool
    let chainWearFraction: Double
    let padsWearFraction: Double
    let onEdit: () -> Void
    let onSelectProfile: (BikeValhallaProfile) -> Void
    let onFocusComponent: ((BikeMaintenanceFocus) -> Void)?

    init(
        bikeName: String,
        profile: BikeValhallaProfile,
        totalDistanceLabel: String,
        rideCount: Int,
        isDefault: Bool,
        chainWearFraction: Double = 0.0,
        padsWearFraction: Double = 0.0,
        onEdit: @escaping () -> Void,
        onSelectProfile: @escaping (BikeValhallaProfile) -> Void,
        onFocusComponent: ((BikeMaintenanceFocus) -> Void)? = nil
    ) {
        self.bikeName = bikeName
        self.profile = profile
        self.totalDistanceLabel = totalDistanceLabel
        self.rideCount = rideCount
        self.isDefault = isDefault
        self.chainWearFraction = chainWearFraction
        self.padsWearFraction = padsWearFraction
        self.onEdit = onEdit
        self.onSelectProfile = onSelectProfile
        self.onFocusComponent = onFocusComponent
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let segmentShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd, style: .continuous)
        let segmentContainerShape = RoundedRectangle(cornerRadius: theme.metrics.radiusMd + theme.metrics.spacingXs, style: .continuous)
        let distanceSubtitle = Self.formatTotalDistanceSubtitle(totalDistanceLabel)

        VStack(alignment: .leading, spacing: theme.metrics.spacingLg) {
            BikeShowcaseSlot3DReady(
                profile: profile,
                chainWearFraction: chainWearFraction,
                padsWearFraction: padsWearFraction,
                onFocusComponent: onFocusComponent
            )

            HStack(alignment: .center, spacing: theme.metrics.spacingSm) {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text(bikeName)
                        .font(theme.typography.symbolFont(size: theme.typography.titleScreen.fontSize, weight: .bold))
                        .foregroundStyle(theme.colors.inkPrimary)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(distanceSubtitle)
                        .tvTextStyle(theme.typography.bodySecondary)
                        .foregroundStyle(theme.colors.inkSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                Button(action: onEdit) {
                    Image(systemName: "pencil")
                        .font(theme.typography.symbolFont(size: theme.metrics.spacingLg, weight: .medium))
                        .foregroundStyle(theme.colors.inkPrimary)
                        .frame(width: theme.metrics.touchMin, height: theme.metrics.touchMin)
                        .background(theme.colors.surfaceElevated, in: Circle())
                        .overlay(Circle().strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Редактировать велосипед")
            }

            HStack(spacing: theme.metrics.spacingXs) {
                ForEach([BikeValhallaProfile.lightGravel, .road, .city, .mtb]) { item in
                    let isSelected = item == profile
                    let shortTitle: String = {
                        switch item {
                        case .lightGravel: return "Гравел"
                        case .road: return "Шоссе"
                        case .city: return "Город"
                        case .mtb: return "МТБ"
                        }
                    }()

                    Button {
                        TvHaptics.trigger(.selection)
                        withAnimation(TvMotion.resolved(TvMotion.profileMorph, reduceMotion: reduceMotion)) {
                            onSelectProfile(item)
                        }
                    } label: {
                        Text(shortTitle)
                            .tvTextStyle(theme.typography.bodySecondary)
                            .fontWeight(isSelected ? .semibold : .medium)
                            .foregroundStyle(isSelected ? theme.colors.inkPrimary : theme.colors.inkSecondary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                            .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin)
                            .background(
                                isSelected ? theme.colors.surfaceElevated : Color.clear,
                                in: segmentShape
                            )
                            .overlay {
                                if isSelected {
                                    segmentShape
                                        .strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline)
                                }
                            }
                            .shadow(
                                color: isSelected ? theme.colors.inkPrimary.opacity(0.08) : Color.clear,
                                radius: theme.metrics.spacingXs,
                                x: 0,
                                y: sizing.borderStrong * 0.5
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Профиль маршрутов: \(shortTitle)")
                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                }
            }
            .padding(theme.metrics.spacingXs)
            .background(theme.colors.surfaceSunken, in: segmentContainerShape)
            .overlay(segmentContainerShape.strokeBorder(theme.colors.borderSubtle, lineWidth: sizing.hairline))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private static func formatTotalDistanceSubtitle(_ rawLabel: String) -> String {
        let lower = rawLabel
            .replacingOccurrences(of: " КМ", with: " км")
            .replacingOccurrences(of: ".", with: ",")
        return "\(lower) за всё время"
    }
}

struct TraVerseAccentPrimaryButton: View {
    @Environment(\.tvTheme) private var theme

    let title: String
    let leadingIcon: TvIcon?
    let isLoading: Bool
    let isDisabled: Bool
    let action: () -> Void

    init(
        title: String,
        leadingIcon: TvIcon? = nil,
        isLoading: Bool = false,
        isDisabled: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.leadingIcon = leadingIcon
        self.isLoading = isLoading
        self.isDisabled = isDisabled
        self.action = action
    }

    var body: some View {
        let sizing = TraVerseUiLayoutMetrics(theme: theme)
        let shape = RoundedRectangle(cornerRadius: theme.metrics.radiusLg, style: .continuous)

        Button {
            guard !isLoading && !isDisabled else { return }
            TvHaptics.trigger(.lightImpact)
            action()
        } label: {
            HStack(spacing: theme.metrics.spacingSm) {
                if isLoading {
                    ProgressView()
                        .tint(theme.colors.inkOnAccent)
                } else if let leadingIcon {
                    TvIconView(leadingIcon, size: theme.metrics.spacingLg, color: theme.colors.inkOnAccent, weight: .semibold)
                }
                Text(title)
                    .tvTextStyle(theme.typography.buttonLabel)
                    .foregroundStyle(theme.colors.inkOnAccent)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, minHeight: sizing.primaryCtaHeight)
            .background(theme.colors.accentPrimary, in: shape)
            .opacity(isDisabled ? 0.55 : 1.0)
        }
        .buttonStyle(.plain)
        .disabled(isLoading || isDisabled)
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
