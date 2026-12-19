// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-008), 235 variables.

import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
public typealias TvDimension = CGFloat
#else
public typealias TvDimension = Double
#endif
#if canImport(SwiftUI)
import SwiftUI
#endif

public enum TvThemeMode: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case atlasLight = "atlas-light"
    case atlasDark = "atlas-dark"
    case sunlightHud = "sunlight-hud"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .atlasLight: return "Atlas Light"
        case .atlasDark: return "Atlas Dark"
        case .sunlightHud: return "Sunlight HUD"
        }
    }

    public var requiresOpaqueSurfaces: Bool {
        self == .sunlightHud
    }
}

public struct TvColorRGBA: Sendable, Equatable, Hashable {
    public let red: Double
    public let green: Double
    public let blue: Double
    public let alpha: Double
    public let hex: String

    public init(red: Double, green: Double, blue: Double, alpha: Double, hex: String) {
        self.red = red
        self.green = green
        self.blue = blue
        self.alpha = alpha
        self.hex = hex
    }

    #if canImport(SwiftUI)
    public var color: Color {
        Color(.sRGB, red: red, green: green, blue: blue, opacity: alpha)
    }
    #endif
}

public struct TvColorRGBATokens: Sendable, Equatable, Hashable {
    public let surfaceAtlasCard: TvColorRGBA
    public let surfaceAtlasDock: TvColorRGBA
    public let surfaceBase: TvColorRGBA
    public let surfaceCard: TvColorRGBA
    public let surfaceDock: TvColorRGBA
    public let surfaceElevated: TvColorRGBA
    public let surfaceInversePill: TvColorRGBA
    public let borderAtlasSubtle: TvColorRGBA
    public let borderFocus: TvColorRGBA
    public let borderStrong: TvColorRGBA
    public let borderSubtle: TvColorRGBA
    public let inkInverse: TvColorRGBA
    public let inkMuted: TvColorRGBA
    public let inkOnAccent: TvColorRGBA
    public let inkPrimary: TvColorRGBA
    public let inkSecondary: TvColorRGBA
    public let accentAmber: TvColorRGBA
    public let accentAmberBorder: TvColorRGBA
    public let accentAmberInk: TvColorRGBA
    public let accentAmberTint: TvColorRGBA
    public let accentCobaltTint: TvColorRGBA
    public let accentCorridor: TvColorRGBA
    public let accentRecordGreen: TvColorRGBA
    public let accentRecordGreenTint: TvColorRGBA
    public let accentTimerRed: TvColorRGBA
    public let accentTimerRedTint: TvColorRGBA
    public let hudManeuverBg: TvColorRGBA
    public let hudManeuverInk: TvColorRGBA
    public let hudMetricAccent: TvColorRGBA
    public let hudTimerRed: TvColorRGBA
    public let mapContour: TvColorRGBA
    public let mapCorridorStroke: TvColorRGBA
    public let mapCycleway: TvColorRGBA
    public let mapFog: TvColorRGBA
    public let mapFrontierHalo: TvColorRGBA
    public let mapFrontierStroke: TvColorRGBA
    public let mapGround: TvColorRGBA
    public let mapPark: TvColorRGBA
    public let mapPlannedRoute: TvColorRGBA
    public let mapPrivacyZone: TvColorRGBA
    public let mapRoadCasing: TvColorRGBA
    public let mapRoadFill: TvColorRGBA
    public let mapRouteHighlight: TvColorRGBA
    public let mapTrack: TvColorRGBA
    public let mapWater: TvColorRGBA
    public let mapWaterStroke: TvColorRGBA

    public init(
        surfaceAtlasCard: TvColorRGBA,
        surfaceAtlasDock: TvColorRGBA,
        surfaceBase: TvColorRGBA,
        surfaceCard: TvColorRGBA,
        surfaceDock: TvColorRGBA,
        surfaceElevated: TvColorRGBA,
        surfaceInversePill: TvColorRGBA,
        borderAtlasSubtle: TvColorRGBA,
        borderFocus: TvColorRGBA,
        borderStrong: TvColorRGBA,
        borderSubtle: TvColorRGBA,
        inkInverse: TvColorRGBA,
        inkMuted: TvColorRGBA,
        inkOnAccent: TvColorRGBA,
        inkPrimary: TvColorRGBA,
        inkSecondary: TvColorRGBA,
        accentAmber: TvColorRGBA,
        accentAmberBorder: TvColorRGBA,
        accentAmberInk: TvColorRGBA,
        accentAmberTint: TvColorRGBA,
        accentCobaltTint: TvColorRGBA,
        accentCorridor: TvColorRGBA,
        accentRecordGreen: TvColorRGBA,
        accentRecordGreenTint: TvColorRGBA,
        accentTimerRed: TvColorRGBA,
        accentTimerRedTint: TvColorRGBA,
        hudManeuverBg: TvColorRGBA,
        hudManeuverInk: TvColorRGBA,
        hudMetricAccent: TvColorRGBA,
        hudTimerRed: TvColorRGBA,
        mapContour: TvColorRGBA,
        mapCorridorStroke: TvColorRGBA,
        mapCycleway: TvColorRGBA,
        mapFog: TvColorRGBA,
        mapFrontierHalo: TvColorRGBA,
        mapFrontierStroke: TvColorRGBA,
        mapGround: TvColorRGBA,
        mapPark: TvColorRGBA,
        mapPlannedRoute: TvColorRGBA,
        mapPrivacyZone: TvColorRGBA,
        mapRoadCasing: TvColorRGBA,
        mapRoadFill: TvColorRGBA,
        mapRouteHighlight: TvColorRGBA,
        mapTrack: TvColorRGBA,
        mapWater: TvColorRGBA,
        mapWaterStroke: TvColorRGBA
    ) {
        self.surfaceAtlasCard = surfaceAtlasCard
        self.surfaceAtlasDock = surfaceAtlasDock
        self.surfaceBase = surfaceBase
        self.surfaceCard = surfaceCard
        self.surfaceDock = surfaceDock
        self.surfaceElevated = surfaceElevated
        self.surfaceInversePill = surfaceInversePill
        self.borderAtlasSubtle = borderAtlasSubtle
        self.borderFocus = borderFocus
        self.borderStrong = borderStrong
        self.borderSubtle = borderSubtle
        self.inkInverse = inkInverse
        self.inkMuted = inkMuted
        self.inkOnAccent = inkOnAccent
        self.inkPrimary = inkPrimary
        self.inkSecondary = inkSecondary
        self.accentAmber = accentAmber
        self.accentAmberBorder = accentAmberBorder
        self.accentAmberInk = accentAmberInk
        self.accentAmberTint = accentAmberTint
        self.accentCobaltTint = accentCobaltTint
        self.accentCorridor = accentCorridor
        self.accentRecordGreen = accentRecordGreen
        self.accentRecordGreenTint = accentRecordGreenTint
        self.accentTimerRed = accentTimerRed
        self.accentTimerRedTint = accentTimerRedTint
        self.hudManeuverBg = hudManeuverBg
        self.hudManeuverInk = hudManeuverInk
        self.hudMetricAccent = hudMetricAccent
        self.hudTimerRed = hudTimerRed
        self.mapContour = mapContour
        self.mapCorridorStroke = mapCorridorStroke
        self.mapCycleway = mapCycleway
        self.mapFog = mapFog
        self.mapFrontierHalo = mapFrontierHalo
        self.mapFrontierStroke = mapFrontierStroke
        self.mapGround = mapGround
        self.mapPark = mapPark
        self.mapPlannedRoute = mapPlannedRoute
        self.mapPrivacyZone = mapPrivacyZone
        self.mapRoadCasing = mapRoadCasing
        self.mapRoadFill = mapRoadFill
        self.mapRouteHighlight = mapRouteHighlight
        self.mapTrack = mapTrack
        self.mapWater = mapWater
        self.mapWaterStroke = mapWaterStroke
    }

    public var surfaceValues: [(name: String, value: TvColorRGBA)] {[
        ("surface/atlas-card", surfaceAtlasCard),
        ("surface/atlas-dock", surfaceAtlasDock),
        ("surface/base", surfaceBase),
        ("surface/card", surfaceCard),
        ("surface/dock", surfaceDock),
        ("surface/elevated", surfaceElevated),
        ("surface/inverse-pill", surfaceInversePill),
    ]}
}

#if canImport(SwiftUI)
public struct TvColorTokens: Sendable, Equatable {
    public let raw: TvColorRGBATokens

    public init(raw: TvColorRGBATokens) {
        self.raw = raw
    }

    public var surfaceAtlasCard: Color { raw.surfaceAtlasCard.color }
    public var surfaceAtlasDock: Color { raw.surfaceAtlasDock.color }
    public var surfaceBase: Color { raw.surfaceBase.color }
    public var surfaceCard: Color { raw.surfaceCard.color }
    public var surfaceDock: Color { raw.surfaceDock.color }
    public var surfaceElevated: Color { raw.surfaceElevated.color }
    public var surfaceInversePill: Color { raw.surfaceInversePill.color }
    public var borderAtlasSubtle: Color { raw.borderAtlasSubtle.color }
    public var borderFocus: Color { raw.borderFocus.color }
    public var borderStrong: Color { raw.borderStrong.color }
    public var borderSubtle: Color { raw.borderSubtle.color }
    public var inkInverse: Color { raw.inkInverse.color }
    public var inkMuted: Color { raw.inkMuted.color }
    public var inkOnAccent: Color { raw.inkOnAccent.color }
    public var inkPrimary: Color { raw.inkPrimary.color }
    public var inkSecondary: Color { raw.inkSecondary.color }
    public var accentAmber: Color { raw.accentAmber.color }
    public var accentAmberBorder: Color { raw.accentAmberBorder.color }
    public var accentAmberInk: Color { raw.accentAmberInk.color }
    public var accentAmberTint: Color { raw.accentAmberTint.color }
    public var accentCobaltTint: Color { raw.accentCobaltTint.color }
    public var accentCorridor: Color { raw.accentCorridor.color }
    public var accentRecordGreen: Color { raw.accentRecordGreen.color }
    public var accentRecordGreenTint: Color { raw.accentRecordGreenTint.color }
    public var accentTimerRed: Color { raw.accentTimerRed.color }
    public var accentTimerRedTint: Color { raw.accentTimerRedTint.color }
    public var hudManeuverBg: Color { raw.hudManeuverBg.color }
    public var hudManeuverInk: Color { raw.hudManeuverInk.color }
    public var hudMetricAccent: Color { raw.hudMetricAccent.color }
    public var hudTimerRed: Color { raw.hudTimerRed.color }
    public var mapContour: Color { raw.mapContour.color }
    public var mapCorridorStroke: Color { raw.mapCorridorStroke.color }
    public var mapCycleway: Color { raw.mapCycleway.color }
    public var mapFog: Color { raw.mapFog.color }
    public var mapFrontierHalo: Color { raw.mapFrontierHalo.color }
    public var mapFrontierStroke: Color { raw.mapFrontierStroke.color }
    public var mapGround: Color { raw.mapGround.color }
    public var mapPark: Color { raw.mapPark.color }
    public var mapPlannedRoute: Color { raw.mapPlannedRoute.color }
    public var mapPrivacyZone: Color { raw.mapPrivacyZone.color }
    public var mapRoadCasing: Color { raw.mapRoadCasing.color }
    public var mapRoadFill: Color { raw.mapRoadFill.color }
    public var mapRouteHighlight: Color { raw.mapRouteHighlight.color }
    public var mapTrack: Color { raw.mapTrack.color }
    public var mapWater: Color { raw.mapWater.color }
    public var mapWaterStroke: Color { raw.mapWaterStroke.color }
}
#endif

public struct TvMetricTokens: Sendable, Equatable, Hashable {
    public let radiusLg: TvDimension
    public let radiusMd: TvDimension
    public let radiusPill: TvDimension
    public let radiusSm: TvDimension
    public let radiusXl: TvDimension
    public let safeAreaBottom: TvDimension
    public let safeAreaSide: TvDimension
    public let safeAreaTop: TvDimension
    public let spacing2xl: TvDimension
    public let spacing3xl: TvDimension
    public let spacingLg: TvDimension
    public let spacingMd: TvDimension
    public let spacingSm: TvDimension
    public let spacingXl: TvDimension
    public let spacingXs: TvDimension
    public let touchHudPrimary: TvDimension
    public let touchHudSecondary: TvDimension
    public let touchMin: TvDimension

    public static let standard = TvMetricTokens(
        radiusLg: 16.0,
        radiusMd: 12.0,
        radiusPill: 999.0,
        radiusSm: 8.0,
        radiusXl: 24.0,
        safeAreaBottom: 34.0,
        safeAreaSide: 20.0,
        safeAreaTop: 59.0,
        spacing2xl: 24.0,
        spacing3xl: 32.0,
        spacingLg: 16.0,
        spacingMd: 12.0,
        spacingSm: 8.0,
        spacingXl: 20.0,
        spacingXs: 4.0,
        touchHudPrimary: 64.0,
        touchHudSecondary: 52.0,
        touchMin: 44.0
    )
}

public enum TvFontRelativeStyle: String, Sendable, Equatable, Hashable {
    case largeTitle
    case title
    case title2
    case title3
    case headline
    case subheadline
    case body
    case caption
    case caption2

    #if canImport(SwiftUI)
    public var swiftUITextStyle: Font.TextStyle {
        switch self {
        case .largeTitle: return .largeTitle
        case .title: return .title
        case .title2: return .title2
        case .title3: return .title3
        case .headline: return .headline
        case .subheadline: return .subheadline
        case .body: return .body
        case .caption: return .caption
        case .caption2: return .caption2
        }
    }
    #endif
}

public struct TvTextStyleToken: Sendable, Equatable, Hashable {
    public let figmaStyle: String
    public let fontFamily: String
    public let fontWeight: Int
    public let fontSize: TvDimension
    public let lineHeight: TvDimension
    public let letterSpacing: TvDimension
    public let tabularNums: Bool
    public let slashedZero: Bool
    public let uppercase: Bool
    public let relativeStyle: TvFontRelativeStyle
    public let hudDynamicTypeMaxScale: Double?

    public var lineSpacing: TvDimension {
        max(0, lineHeight - fontSize)
    }

    #if canImport(SwiftUI)
    public var swiftUIWeight: Font.Weight {
        switch fontWeight {
        case ..<450: return .regular
        case 450..<550: return .medium
        case 550..<650: return .semibold
        default: return .bold
        }
    }

    public static func dynamicTypeScaleFactor(for size: DynamicTypeSize) -> Double {
        switch size {
        case .xSmall: return 0.82
        case .small: return 0.88
        case .medium: return 0.94
        case .large: return 1.00
        case .xLarge: return 1.12
        case .xxLarge: return 1.24
        case .xxxLarge: return 1.35
        case .accessibility1: return 1.60
        case .accessibility2: return 1.85
        case .accessibility3: return 2.00
        case .accessibility4: return 2.20
        case .accessibility5: return 2.35
        @unknown default: return 1.00
        }
    }

    public func effectiveFontSize(for scale: Double) -> TvDimension {
        let safeScale = max(scale, 0.5)
        let clampedScale = hudDynamicTypeMaxScale.map { min(safeScale, $0) } ?? safeScale
        return TvDimension(Double(fontSize) * clampedScale)
    }

    public func effectiveFontSize(for dynamicTypeSize: DynamicTypeSize) -> TvDimension {
        effectiveFontSize(for: Self.dynamicTypeScaleFactor(for: dynamicTypeSize))
    }

    public var font: Font {
        let base = Font.custom(fontFamily, size: fontSize, relativeTo: relativeStyle.swiftUITextStyle).weight(swiftUIWeight)
        return tabularNums ? base.monospacedDigit() : base
    }

    public func font(for dynamicTypeSize: DynamicTypeSize) -> Font {
        if hudDynamicTypeMaxScale != nil {
            let cappedSize = effectiveFontSize(for: dynamicTypeSize)
            let base = Font.custom(fontFamily, fixedSize: cappedSize).weight(swiftUIWeight)
            return tabularNums ? base.monospacedDigit() : base
        }
        return font
    }
    #endif
}

public struct TvTypographyTokens: Sendable, Equatable, Hashable {
    public let fontFamilyDisplay: String
    public let fontFamilyMono: String
    public let fontFamilyUi: String
    public let fontSizeBody: TvDimension
    public let fontSizeCapsule: TvDimension
    public let fontSizeH1: TvDimension
    public let fontSizeH2: TvDimension
    public let fontSizeHero: TvDimension
    public let fontSizeHudManeuver: TvDimension
    public let fontSizeHudSpeed: TvDimension
    public let fontSizeMetricMd: TvDimension
    public let fontSizeMetricXl: TvDimension
    public let displayHero: TvTextStyleToken
    public let displayHudManeuver: TvTextStyleToken
    public let monoMetricXl: TvTextStyleToken
    public let monoMetricMd: TvTextStyleToken
    public let monoLabel: TvTextStyleToken
    public let monoCapsule: TvTextStyleToken
    public let headingH1: TvTextStyleToken
    public let headingH2: TvTextStyleToken
    public let bodyMedium: TvTextStyleToken
    public let bodyRegular: TvTextStyleToken
    public let bodyCaption: TvTextStyleToken
    public let displayHudSpeed: TvTextStyleToken

    public static let standard = TvTypographyTokens(
        fontFamilyDisplay: "Oswald",
        fontFamilyMono: "JetBrains Mono",
        fontFamilyUi: "Inter",
        fontSizeBody: 14.0,
        fontSizeCapsule: 11.0,
        fontSizeH1: 22.0,
        fontSizeH2: 17.0,
        fontSizeHero: 42.0,
        fontSizeHudManeuver: 36.0,
        fontSizeHudSpeed: 58.0,
        fontSizeMetricMd: 20.0,
        fontSizeMetricXl: 30.0,
        displayHero: TvTextStyleToken(
            figmaStyle: "Display/Hero",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 42.0,
            lineHeight: 44.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: true,
            relativeStyle: .largeTitle,
            hudDynamicTypeMaxScale: 1.35
        ),
        displayHudManeuver: TvTextStyleToken(
            figmaStyle: "Display/HUDManeuver",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 36.0,
            lineHeight: 38.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: true,
            relativeStyle: .title,
            hudDynamicTypeMaxScale: 1.30
        ),
        monoMetricXl: TvTextStyleToken(
            figmaStyle: "Mono/MetricXL",
            fontFamily: "JetBrains Mono",
            fontWeight: 700,
            fontSize: 30.0,
            lineHeight: 34.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: true,
            uppercase: false,
            relativeStyle: .title,
            hudDynamicTypeMaxScale: 1.35
        ),
        monoMetricMd: TvTextStyleToken(
            figmaStyle: "Mono/MetricMD",
            fontFamily: "JetBrains Mono",
            fontWeight: 700,
            fontSize: 20.0,
            lineHeight: 24.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: true,
            uppercase: false,
            relativeStyle: .title3,
            hudDynamicTypeMaxScale: 1.40
        ),
        monoLabel: TvTextStyleToken(
            figmaStyle: "Mono/Label",
            fontFamily: "JetBrains Mono",
            fontWeight: 500,
            fontSize: 12.0,
            lineHeight: 16.0,
            letterSpacing: 0.6,
            tabularNums: true,
            slashedZero: true,
            uppercase: true,
            relativeStyle: .caption,
            hudDynamicTypeMaxScale: nil
        ),
        monoCapsule: TvTextStyleToken(
            figmaStyle: "Mono/Capsule",
            fontFamily: "JetBrains Mono",
            fontWeight: 700,
            fontSize: 11.0,
            lineHeight: 14.0,
            letterSpacing: 1.1,
            tabularNums: true,
            slashedZero: true,
            uppercase: true,
            relativeStyle: .caption2,
            hudDynamicTypeMaxScale: nil
        ),
        headingH1: TvTextStyleToken(
            figmaStyle: "Heading/H1",
            fontFamily: "Inter",
            fontWeight: 700,
            fontSize: 22.0,
            lineHeight: 28.0,
            letterSpacing: -0.2,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .title2,
            hudDynamicTypeMaxScale: nil
        ),
        headingH2: TvTextStyleToken(
            figmaStyle: "Heading/H2",
            fontFamily: "Inter",
            fontWeight: 600,
            fontSize: 17.0,
            lineHeight: 22.0,
            letterSpacing: -0.1,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .headline,
            hudDynamicTypeMaxScale: nil
        ),
        bodyMedium: TvTextStyleToken(
            figmaStyle: "Body/Medium",
            fontFamily: "Inter",
            fontWeight: 500,
            fontSize: 14.0,
            lineHeight: 20.0,
            letterSpacing: 0.0,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .subheadline,
            hudDynamicTypeMaxScale: nil
        ),
        bodyRegular: TvTextStyleToken(
            figmaStyle: "Body/Regular",
            fontFamily: "Inter",
            fontWeight: 400,
            fontSize: 14.0,
            lineHeight: 20.0,
            letterSpacing: 0.0,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .subheadline,
            hudDynamicTypeMaxScale: nil
        ),
        bodyCaption: TvTextStyleToken(
            figmaStyle: "Body/Caption",
            fontFamily: "Inter",
            fontWeight: 400,
            fontSize: 12.0,
            lineHeight: 16.0,
            letterSpacing: 0.1,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .caption,
            hudDynamicTypeMaxScale: nil
        ),
        displayHudSpeed: TvTextStyleToken(
            figmaStyle: "Display/HUDSpeed",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 58.0,
            lineHeight: 60.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: true,
            relativeStyle: .largeTitle,
            hudDynamicTypeMaxScale: 1.25
        )
    )
}

public struct TvElevationStyleToken: Sendable, Equatable, Hashable {
    public let figmaStyle: String
    public let offsetX: TvDimension
    public let offsetY: TvDimension
    public let blurRadius: TvDimension
    public let opacity: Double
    public let sunlightBorderWidth: TvDimension
    public let shadowColor: TvColorRGBA
}

public struct TvElevationTokens: Sendable, Equatable, Hashable {
    public let dock: TvElevationStyleToken
    public let floatingControl: TvElevationStyleToken
    public let cardSubtle: TvElevationStyleToken
}

public enum TvSurfaceGlassPreference: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case ios26Glass = "ios26-glass"
    case iosLegacyMaterial = "ios-legacy-material"
    case opaqueFallback = "opaque-fallback"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .ios26Glass: return "iOS 26 Glass"
        case .iosLegacyMaterial: return "iOS 16.4 Material"
        case .opaqueFallback: return "Reduce Transparency"
        }
    }
}

public struct TvGlassSurfaceRecipe: Sendable, Equatable, Hashable {
    public let resolvedMode: TvSurfaceGlassPreference
    public let tintOpacity: Double
    public let requiresOpaqueBacking: Bool

    public static func resolve(
        themeMode: TvThemeMode,
        preference: TvSurfaceGlassPreference,
        reduceTransparency: Bool
    ) -> TvGlassSurfaceRecipe {
        if themeMode.requiresOpaqueSurfaces || reduceTransparency || preference == .opaqueFallback {
            return TvGlassSurfaceRecipe(
                resolvedMode: .opaqueFallback,
                tintOpacity: 1.00,
                requiresOpaqueBacking: true
            )
        }
        switch preference {
        case .ios26Glass:
            return TvGlassSurfaceRecipe(
                resolvedMode: .ios26Glass,
                tintOpacity: 0.16,
                requiresOpaqueBacking: false
            )
        case .iosLegacyMaterial:
            return TvGlassSurfaceRecipe(
                resolvedMode: .iosLegacyMaterial,
                tintOpacity: 0.22,
                requiresOpaqueBacking: false
            )
        case .opaqueFallback:
            return TvGlassSurfaceRecipe(
                resolvedMode: .opaqueFallback,
                tintOpacity: 1.00,
                requiresOpaqueBacking: true
            )
        }
    }
}

public struct TvMapFogTokens: Sendable, Equatable, Hashable {
    public let fog: TvColorRGBA
    public let privacyZone: TvColorRGBA
    public let routeHighlight: TvColorRGBA
    public let corridorStroke: TvColorRGBA
    public let ground: TvColorRGBA
    public let park: TvColorRGBA
    public let water: TvColorRGBA
    public let waterStroke: TvColorRGBA
    public let roadFill: TvColorRGBA
    public let roadCasing: TvColorRGBA
    public let cycleway: TvColorRGBA
    public let contour: TvColorRGBA
    public let frontierStroke: TvColorRGBA
    public let frontierHalo: TvColorRGBA
    public let track: TvColorRGBA
    public let plannedRoute: TvColorRGBA
    public let hexInteriorOpacity: Double
}

public struct TvTheme: Sendable, Equatable {
    public let mode: TvThemeMode
    public let rawColors: TvColorRGBATokens
    #if canImport(SwiftUI)
    public let colors: TvColorTokens
    #endif
    public let metrics: TvMetricTokens
    public let typography: TvTypographyTokens
    public let elevation: TvElevationTokens
    public let mapFog: TvMapFogTokens

    public var isOpaqueSurfaceRequired: Bool { mode.requiresOpaqueSurfaces }

    public init(
        mode: TvThemeMode,
        rawColors: TvColorRGBATokens,
        metrics: TvMetricTokens,
        typography: TvTypographyTokens,
        elevation: TvElevationTokens,
        hexInteriorOpacity: Double = 0.0
    ) {
        self.mode = mode
        self.rawColors = rawColors
        #if canImport(SwiftUI)
        self.colors = TvColorTokens(raw: rawColors)
        #endif
        self.metrics = metrics
        self.typography = typography
        self.elevation = elevation
        self.mapFog = TvMapFogTokens(
            fog: rawColors.mapFog,
            privacyZone: rawColors.mapPrivacyZone,
            routeHighlight: rawColors.mapRouteHighlight,
            corridorStroke: rawColors.mapCorridorStroke,
            ground: rawColors.mapGround,
            park: rawColors.mapPark,
            water: rawColors.mapWater,
            waterStroke: rawColors.mapWaterStroke,
            roadFill: rawColors.mapRoadFill,
            roadCasing: rawColors.mapRoadCasing,
            cycleway: rawColors.mapCycleway,
            contour: rawColors.mapContour,
            frontierStroke: rawColors.mapFrontierStroke,
            frontierHalo: rawColors.mapFrontierHalo,
            track: rawColors.mapTrack,
            plannedRoute: rawColors.mapPlannedRoute,
            hexInteriorOpacity: hexInteriorOpacity
        )
    }

    public static let figmaFileId = "qUk9Mi2T6aDBg2O11pd6We"
    public static let figmaChangelogRev = "rev-008"
    public static let totalVariableCount = 235

    public static let atlasLight = TvTheme(
        mode: .atlasLight,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.949020, green: 0.933333, blue: 0.898039, alpha: 1.000000, hex: "#F2EEE5"),
            surfaceAtlasDock: TvColorRGBA(red: 0.988235, green: 0.984314, blue: 0.972549, alpha: 1.000000, hex: "#FCFBF8"),
            surfaceBase: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
            surfaceCard: TvColorRGBA(red: 0.945098, green: 0.952941, blue: 0.964706, alpha: 1.000000, hex: "#F1F3F6"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.901961, green: 0.913725, blue: 0.937255, alpha: 1.000000, hex: "#E6E9EF"),
            surfaceInversePill: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            borderAtlasSubtle: TvColorRGBA(red: 0.866667, green: 0.835294, blue: 0.772549, alpha: 1.000000, hex: "#DDD5C5"),
            borderFocus: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            borderStrong: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            borderSubtle: TvColorRGBA(red: 0.835294, green: 0.854902, blue: 0.890196, alpha: 1.000000, hex: "#D5DAE3"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.364706, green: 0.400000, blue: 0.458824, alpha: 1.000000, hex: "#5D6675"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            inkSecondary: TvColorRGBA(red: 0.262745, green: 0.294118, blue: 0.349020, alpha: 1.000000, hex: "#434B59"),
            accentAmber: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 1.000000, hex: "#F5A600"),
            accentAmberBorder: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 1.000000, hex: "#F5A600"),
            accentAmberInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            accentAmberTint: TvColorRGBA(red: 1.000000, green: 0.956863, blue: 0.839216, alpha: 1.000000, hex: "#FFF4D6"),
            accentCobaltTint: TvColorRGBA(red: 0.909804, green: 0.941176, blue: 0.996078, alpha: 1.000000, hex: "#E8F0FE"),
            accentCorridor: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            accentRecordGreen: TvColorRGBA(red: 0.082353, green: 0.501961, blue: 0.239216, alpha: 1.000000, hex: "#15803D"),
            accentRecordGreenTint: TvColorRGBA(red: 0.901961, green: 0.968627, blue: 0.929412, alpha: 1.000000, hex: "#E6F7ED"),
            accentTimerRed: TvColorRGBA(red: 0.850980, green: 0.176471, blue: 0.125490, alpha: 1.000000, hex: "#D92D20"),
            accentTimerRedTint: TvColorRGBA(red: 0.996078, green: 0.925490, blue: 0.921569, alpha: 1.000000, hex: "#FEECEB"),
            hudManeuverBg: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            hudManeuverInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            hudMetricAccent: TvColorRGBA(red: 0.784314, green: 0.490196, blue: 0.000000, alpha: 1.000000, hex: "#C87D00"),
            hudTimerRed: TvColorRGBA(red: 0.850980, green: 0.176471, blue: 0.125490, alpha: 1.000000, hex: "#D92D20"),
            mapContour: TvColorRGBA(red: 0.709804, green: 0.607843, blue: 0.447059, alpha: 0.549020, hex: "#B59B728C"),
            mapCorridorStroke: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            mapCycleway: TvColorRGBA(red: 0.078431, green: 0.490196, blue: 0.247059, alpha: 1.000000, hex: "#147D3F"),
            mapFog: TvColorRGBA(red: 0.874510, green: 0.850980, blue: 0.800000, alpha: 0.780392, hex: "#DFD9CCC7"),
            mapFrontierHalo: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 0.180392, hex: "#F5A6002E"),
            mapFrontierStroke: TvColorRGBA(red: 0.850980, green: 0.545098, blue: 0.000000, alpha: 1.000000, hex: "#D98B00"),
            mapGround: TvColorRGBA(red: 0.952941, green: 0.937255, blue: 0.901961, alpha: 1.000000, hex: "#F3EFE6"),
            mapPark: TvColorRGBA(red: 0.776471, green: 0.886275, blue: 0.745098, alpha: 1.000000, hex: "#C6E2BE"),
            mapPlannedRoute: TvColorRGBA(red: 0.850980, green: 0.466667, blue: 0.023529, alpha: 1.000000, hex: "#D97706"),
            mapPrivacyZone: TvColorRGBA(red: 0.486275, green: 0.227451, blue: 0.929412, alpha: 0.219608, hex: "#7C3AED38"),
            mapRoadCasing: TvColorRGBA(red: 0.788235, green: 0.760784, blue: 0.705882, alpha: 1.000000, hex: "#C9C2B4"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.784314, green: 0.509804, blue: 0.000000, alpha: 1.000000, hex: "#C88200"),
            mapTrack: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            mapWater: TvColorRGBA(red: 0.560784, green: 0.768627, blue: 0.933333, alpha: 1.000000, hex: "#8FC4EE"),
            mapWaterStroke: TvColorRGBA(red: 0.372549, green: 0.627451, blue: 0.839216, alpha: 1.000000, hex: "#5FA0D6")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 20.0,
                opacity: 0.08,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 12.0,
                opacity: 0.12,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 1.0,
                blurRadius: 4.0,
                opacity: 0.05,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            )
        ),
        hexInteriorOpacity: 0.0
    )

    public static let atlasDark = TvTheme(
        mode: .atlasDark,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.109804, green: 0.141176, blue: 0.196078, alpha: 1.000000, hex: "#1C2432"),
            surfaceAtlasDock: TvColorRGBA(red: 0.078431, green: 0.101961, blue: 0.141176, alpha: 1.000000, hex: "#141A24"),
            surfaceBase: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            surfaceCard: TvColorRGBA(red: 0.117647, green: 0.133333, blue: 0.164706, alpha: 1.000000, hex: "#1E222A"),
            surfaceDock: TvColorRGBA(red: 0.086275, green: 0.098039, blue: 0.121569, alpha: 1.000000, hex: "#16191F"),
            surfaceElevated: TvColorRGBA(red: 0.164706, green: 0.184314, blue: 0.227451, alpha: 1.000000, hex: "#2A2F3A"),
            surfaceInversePill: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
            borderAtlasSubtle: TvColorRGBA(red: 0.164706, green: 0.207843, blue: 0.282353, alpha: 1.000000, hex: "#2A3548"),
            borderFocus: TvColorRGBA(red: 0.321569, green: 0.545098, blue: 1.000000, alpha: 1.000000, hex: "#528BFF"),
            borderStrong: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
            borderSubtle: TvColorRGBA(red: 0.164706, green: 0.184314, blue: 0.227451, alpha: 1.000000, hex: "#2A2F3A"),
            inkInverse: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            inkMuted: TvColorRGBA(red: 0.509804, green: 0.549020, blue: 0.615686, alpha: 1.000000, hex: "#828C9D"),
            inkOnAccent: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            inkPrimary: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
            inkSecondary: TvColorRGBA(red: 0.647059, green: 0.682353, blue: 0.741176, alpha: 1.000000, hex: "#A5AEBD"),
            accentAmber: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            accentAmberBorder: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            accentAmberInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            accentAmberTint: TvColorRGBA(red: 0.200000, green: 0.145098, blue: 0.027451, alpha: 1.000000, hex: "#332507"),
            accentCobaltTint: TvColorRGBA(red: 0.070588, green: 0.137255, blue: 0.278431, alpha: 1.000000, hex: "#122347"),
            accentCorridor: TvColorRGBA(red: 0.321569, green: 0.545098, blue: 1.000000, alpha: 1.000000, hex: "#528BFF"),
            accentRecordGreen: TvColorRGBA(red: 0.133333, green: 0.772549, blue: 0.368627, alpha: 1.000000, hex: "#22C55E"),
            accentRecordGreenTint: TvColorRGBA(red: 0.058824, green: 0.160784, blue: 0.101961, alpha: 1.000000, hex: "#0F291A"),
            accentTimerRed: TvColorRGBA(red: 1.000000, green: 0.352941, blue: 0.305882, alpha: 1.000000, hex: "#FF5A4E"),
            accentTimerRedTint: TvColorRGBA(red: 0.200000, green: 0.078431, blue: 0.070588, alpha: 1.000000, hex: "#331412"),
            hudManeuverBg: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            hudManeuverInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            hudMetricAccent: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            hudTimerRed: TvColorRGBA(red: 1.000000, green: 0.352941, blue: 0.305882, alpha: 1.000000, hex: "#FF5A4E"),
            mapContour: TvColorRGBA(red: 0.278431, green: 0.333333, blue: 0.411765, alpha: 0.549020, hex: "#4755698C"),
            mapCorridorStroke: TvColorRGBA(red: 0.321569, green: 0.545098, blue: 1.000000, alpha: 1.000000, hex: "#528BFF"),
            mapCycleway: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            mapFog: TvColorRGBA(red: 0.035294, green: 0.050980, blue: 0.078431, alpha: 0.839216, hex: "#090D14D6"),
            mapFrontierHalo: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 0.239216, hex: "#FFB81C3D"),
            mapFrontierStroke: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            mapGround: TvColorRGBA(red: 0.070588, green: 0.094118, blue: 0.129412, alpha: 1.000000, hex: "#121821"),
            mapPark: TvColorRGBA(red: 0.090196, green: 0.200000, blue: 0.156863, alpha: 1.000000, hex: "#173328"),
            mapPlannedRoute: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            mapPrivacyZone: TvColorRGBA(red: 0.654902, green: 0.545098, blue: 0.980392, alpha: 0.278431, hex: "#A78BFA47"),
            mapRoadCasing: TvColorRGBA(red: 0.035294, green: 0.050980, blue: 0.070588, alpha: 1.000000, hex: "#090D12"),
            mapRoadFill: TvColorRGBA(red: 0.160784, green: 0.203922, blue: 0.270588, alpha: 1.000000, hex: "#293445"),
            mapRouteHighlight: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            mapTrack: TvColorRGBA(red: 0.972549, green: 0.980392, blue: 0.988235, alpha: 1.000000, hex: "#F8FAFC"),
            mapWater: TvColorRGBA(red: 0.062745, green: 0.172549, blue: 0.286275, alpha: 1.000000, hex: "#102C49"),
            mapWaterStroke: TvColorRGBA(red: 0.113725, green: 0.301961, blue: 0.482353, alpha: 1.000000, hex: "#1D4D7B")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 20.0,
                opacity: 0.36,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 12.0,
                opacity: 0.44,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 1.0,
                blurRadius: 4.0,
                opacity: 0.24,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            )
        ),
        hexInteriorOpacity: 0.0
    )

    public static let sunlightHud = TvTheme(
        mode: .sunlightHud,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.949020, green: 0.933333, blue: 0.898039, alpha: 1.000000, hex: "#F2EEE5"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 0.945098, green: 0.952941, blue: 0.964706, alpha: 1.000000, hex: "#F1F3F6"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.901961, green: 0.913725, blue: 0.937255, alpha: 1.000000, hex: "#E6E9EF"),
            surfaceInversePill: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            borderAtlasSubtle: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            borderFocus: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            borderStrong: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            borderSubtle: TvColorRGBA(red: 0.725490, green: 0.756863, blue: 0.807843, alpha: 1.000000, hex: "#B9C1CE"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.262745, green: 0.294118, blue: 0.349020, alpha: 1.000000, hex: "#434B59"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            inkSecondary: TvColorRGBA(red: 0.164706, green: 0.184314, blue: 0.227451, alpha: 1.000000, hex: "#2A2F3A"),
            accentAmber: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 1.000000, hex: "#F5A600"),
            accentAmberBorder: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            accentAmberInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            accentAmberTint: TvColorRGBA(red: 1.000000, green: 0.956863, blue: 0.839216, alpha: 1.000000, hex: "#FFF4D6"),
            accentCobaltTint: TvColorRGBA(red: 0.909804, green: 0.941176, blue: 0.996078, alpha: 1.000000, hex: "#E8F0FE"),
            accentCorridor: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            accentRecordGreen: TvColorRGBA(red: 0.082353, green: 0.501961, blue: 0.239216, alpha: 1.000000, hex: "#15803D"),
            accentRecordGreenTint: TvColorRGBA(red: 0.901961, green: 0.968627, blue: 0.929412, alpha: 1.000000, hex: "#E6F7ED"),
            accentTimerRed: TvColorRGBA(red: 0.850980, green: 0.176471, blue: 0.125490, alpha: 1.000000, hex: "#D92D20"),
            accentTimerRedTint: TvColorRGBA(red: 0.996078, green: 0.925490, blue: 0.921569, alpha: 1.000000, hex: "#FEECEB"),
            hudManeuverBg: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C"),
            hudManeuverInk: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            hudMetricAccent: TvColorRGBA(red: 0.784314, green: 0.490196, blue: 0.000000, alpha: 1.000000, hex: "#C87D00"),
            hudTimerRed: TvColorRGBA(red: 0.850980, green: 0.176471, blue: 0.125490, alpha: 1.000000, hex: "#D92D20"),
            mapContour: TvColorRGBA(red: 0.709804, green: 0.607843, blue: 0.447059, alpha: 0.549020, hex: "#B59B728C"),
            mapCorridorStroke: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            mapCycleway: TvColorRGBA(red: 0.078431, green: 0.490196, blue: 0.247059, alpha: 1.000000, hex: "#147D3F"),
            mapFog: TvColorRGBA(red: 0.874510, green: 0.850980, blue: 0.800000, alpha: 0.741176, hex: "#DFD9CCBD"),
            mapFrontierHalo: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 0.180392, hex: "#F5A6002E"),
            mapFrontierStroke: TvColorRGBA(red: 0.850980, green: 0.545098, blue: 0.000000, alpha: 1.000000, hex: "#D98B00"),
            mapGround: TvColorRGBA(red: 0.952941, green: 0.937255, blue: 0.901961, alpha: 1.000000, hex: "#F3EFE6"),
            mapPark: TvColorRGBA(red: 0.776471, green: 0.886275, blue: 0.745098, alpha: 1.000000, hex: "#C6E2BE"),
            mapPlannedRoute: TvColorRGBA(red: 0.850980, green: 0.466667, blue: 0.023529, alpha: 1.000000, hex: "#D97706"),
            mapPrivacyZone: TvColorRGBA(red: 0.486275, green: 0.227451, blue: 0.929412, alpha: 0.219608, hex: "#7C3AED38"),
            mapRoadCasing: TvColorRGBA(red: 0.788235, green: 0.760784, blue: 0.705882, alpha: 1.000000, hex: "#C9C2B4"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 1.000000, hex: "#F5A600"),
            mapTrack: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
            mapWater: TvColorRGBA(red: 0.560784, green: 0.768627, blue: 0.933333, alpha: 1.000000, hex: "#8FC4EE"),
            mapWaterStroke: TvColorRGBA(red: 0.372549, green: 0.627451, blue: 0.839216, alpha: 1.000000, hex: "#5FA0D6")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 20.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 1.0,
                blurRadius: 4.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F")
            )
        ),
        hexInteriorOpacity: 0.0
    )

    public static func resolve(_ mode: TvThemeMode) -> TvTheme {
        switch mode {
        case .atlasLight: return .atlasLight
        case .atlasDark: return .atlasDark
        case .sunlightHud: return .sunlightHud
        }
    }
}

#if canImport(SwiftUI)
private struct TvThemeEnvironmentKey: EnvironmentKey {
    static let defaultValue: TvTheme = .atlasLight
}

public extension EnvironmentValues {
    var tvTheme: TvTheme {
        get { self[TvThemeEnvironmentKey.self] }
        set { self[TvThemeEnvironmentKey.self] = newValue }
    }
}

public extension View {
    func tvTheme(_ theme: TvTheme) -> some View {
        environment(\.tvTheme, theme)
    }
}
#endif
