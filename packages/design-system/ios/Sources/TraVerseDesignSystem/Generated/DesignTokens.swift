// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-004), 147 variables.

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
    public let surfaceBase: TvColorRGBA
    public let surfaceCard: TvColorRGBA
    public let surfaceDock: TvColorRGBA
    public let surfaceElevated: TvColorRGBA
    public let surfaceInversePill: TvColorRGBA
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
    public let mapCorridorStroke: TvColorRGBA
    public let mapFog: TvColorRGBA
    public let mapPrivacyZone: TvColorRGBA
    public let mapRouteHighlight: TvColorRGBA

    public init(
        surfaceBase: TvColorRGBA,
        surfaceCard: TvColorRGBA,
        surfaceDock: TvColorRGBA,
        surfaceElevated: TvColorRGBA,
        surfaceInversePill: TvColorRGBA,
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
        mapCorridorStroke: TvColorRGBA,
        mapFog: TvColorRGBA,
        mapPrivacyZone: TvColorRGBA,
        mapRouteHighlight: TvColorRGBA
    ) {
        self.surfaceBase = surfaceBase
        self.surfaceCard = surfaceCard
        self.surfaceDock = surfaceDock
        self.surfaceElevated = surfaceElevated
        self.surfaceInversePill = surfaceInversePill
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
        self.mapCorridorStroke = mapCorridorStroke
        self.mapFog = mapFog
        self.mapPrivacyZone = mapPrivacyZone
        self.mapRouteHighlight = mapRouteHighlight
    }

    public var surfaceValues: [(name: String, value: TvColorRGBA)] {[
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

    public var surfaceBase: Color { raw.surfaceBase.color }
    public var surfaceCard: Color { raw.surfaceCard.color }
    public var surfaceDock: Color { raw.surfaceDock.color }
    public var surfaceElevated: Color { raw.surfaceElevated.color }
    public var surfaceInversePill: Color { raw.surfaceInversePill.color }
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
    public var mapCorridorStroke: Color { raw.mapCorridorStroke.color }
    public var mapFog: Color { raw.mapFog.color }
    public var mapPrivacyZone: Color { raw.mapPrivacyZone.color }
    public var mapRouteHighlight: Color { raw.mapRouteHighlight.color }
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
        elevation: TvElevationTokens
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
            corridorStroke: rawColors.mapCorridorStroke
        )
    }

    public static let figmaFileId = "qUk9Mi2T6aDBg2O11pd6We"
    public static let figmaChangelogRev = "rev-004"
    public static let totalVariableCount = 147

    public static let atlasLight = TvTheme(
        mode: .atlasLight,
        rawColors: TvColorRGBATokens(
            surfaceBase: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
            surfaceCard: TvColorRGBA(red: 0.945098, green: 0.952941, blue: 0.964706, alpha: 1.000000, hex: "#F1F3F6"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.901961, green: 0.913725, blue: 0.937255, alpha: 1.000000, hex: "#E6E9EF"),
            surfaceInversePill: TvColorRGBA(red: 0.066667, green: 0.074510, blue: 0.090196, alpha: 1.000000, hex: "#111317"),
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
            mapCorridorStroke: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            mapFog: TvColorRGBA(red: 0.839216, green: 0.862745, blue: 0.901961, alpha: 0.780392, hex: "#D6DCE6C7"),
            mapPrivacyZone: TvColorRGBA(red: 0.486275, green: 0.227451, blue: 0.929412, alpha: 0.219608, hex: "#7C3AED38"),
            mapRouteHighlight: TvColorRGBA(red: 0.784314, green: 0.509804, blue: 0.000000, alpha: 1.000000, hex: "#C88200")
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
        )
    )

    public static let atlasDark = TvTheme(
        mode: .atlasDark,
        rawColors: TvColorRGBATokens(
            surfaceBase: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
            surfaceCard: TvColorRGBA(red: 0.117647, green: 0.133333, blue: 0.164706, alpha: 1.000000, hex: "#1E222A"),
            surfaceDock: TvColorRGBA(red: 0.086275, green: 0.098039, blue: 0.121569, alpha: 1.000000, hex: "#16191F"),
            surfaceElevated: TvColorRGBA(red: 0.164706, green: 0.184314, blue: 0.227451, alpha: 1.000000, hex: "#2A2F3A"),
            surfaceInversePill: TvColorRGBA(red: 0.968627, green: 0.972549, blue: 0.980392, alpha: 1.000000, hex: "#F7F8FA"),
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
            mapCorridorStroke: TvColorRGBA(red: 0.321569, green: 0.545098, blue: 1.000000, alpha: 1.000000, hex: "#528BFF"),
            mapFog: TvColorRGBA(red: 0.043137, green: 0.054902, blue: 0.078431, alpha: 0.800000, hex: "#0B0E14CC"),
            mapPrivacyZone: TvColorRGBA(red: 0.654902, green: 0.545098, blue: 0.980392, alpha: 0.278431, hex: "#A78BFA47"),
            mapRouteHighlight: TvColorRGBA(red: 1.000000, green: 0.721569, blue: 0.109804, alpha: 1.000000, hex: "#FFB81C")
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
        )
    )

    public static let sunlightHud = TvTheme(
        mode: .sunlightHud,
        rawColors: TvColorRGBATokens(
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 0.945098, green: 0.952941, blue: 0.964706, alpha: 1.000000, hex: "#F1F3F6"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.901961, green: 0.913725, blue: 0.937255, alpha: 1.000000, hex: "#E6E9EF"),
            surfaceInversePill: TvColorRGBA(red: 0.039216, green: 0.047059, blue: 0.058824, alpha: 1.000000, hex: "#0A0C0F"),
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
            mapCorridorStroke: TvColorRGBA(red: 0.113725, green: 0.305882, blue: 0.847059, alpha: 1.000000, hex: "#1D4ED8"),
            mapFog: TvColorRGBA(red: 0.784314, green: 0.815686, blue: 0.862745, alpha: 0.721569, hex: "#C8D0DCB8"),
            mapPrivacyZone: TvColorRGBA(red: 0.486275, green: 0.227451, blue: 0.929412, alpha: 0.219608, hex: "#7C3AED38"),
            mapRouteHighlight: TvColorRGBA(red: 0.960784, green: 0.650980, blue: 0.000000, alpha: 1.000000, hex: "#F5A600")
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
        )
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
