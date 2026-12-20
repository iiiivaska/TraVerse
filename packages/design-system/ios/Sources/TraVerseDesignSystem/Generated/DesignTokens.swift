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

// WHY / INVARIANT: Large token aggregates use immutable reference storage so TvTheme and
// @Environment(\.tvTheme) stay 8-byte pointers and never overflow iOS's 1 MB Debug stack.
public struct TvColorRGBATokens: Sendable, Equatable, Hashable {
    private final class Storage: Sendable {
        let surfaceAtlasCard: TvColorRGBA
        let surfaceAtlasDock: TvColorRGBA
        let surfaceBase: TvColorRGBA
        let surfaceCard: TvColorRGBA
        let surfaceDock: TvColorRGBA
        let surfaceElevated: TvColorRGBA
        let surfaceInversePill: TvColorRGBA
        let borderAtlasSubtle: TvColorRGBA
        let borderFocus: TvColorRGBA
        let borderStrong: TvColorRGBA
        let borderSubtle: TvColorRGBA
        let inkInverse: TvColorRGBA
        let inkMuted: TvColorRGBA
        let inkOnAccent: TvColorRGBA
        let inkPrimary: TvColorRGBA
        let inkSecondary: TvColorRGBA
        let accentAmber: TvColorRGBA
        let accentAmberBorder: TvColorRGBA
        let accentAmberInk: TvColorRGBA
        let accentAmberTint: TvColorRGBA
        let accentCobaltTint: TvColorRGBA
        let accentCorridor: TvColorRGBA
        let accentRecordGreen: TvColorRGBA
        let accentRecordGreenTint: TvColorRGBA
        let accentTimerRed: TvColorRGBA
        let accentTimerRedTint: TvColorRGBA
        let hudManeuverBg: TvColorRGBA
        let hudManeuverInk: TvColorRGBA
        let hudMetricAccent: TvColorRGBA
        let hudTimerRed: TvColorRGBA
        let mapContour: TvColorRGBA
        let mapCorridorStroke: TvColorRGBA
        let mapCycleway: TvColorRGBA
        let mapFog: TvColorRGBA
        let mapFrontierHalo: TvColorRGBA
        let mapFrontierStroke: TvColorRGBA
        let mapGround: TvColorRGBA
        let mapPark: TvColorRGBA
        let mapPlannedRoute: TvColorRGBA
        let mapPrivacyZone: TvColorRGBA
        let mapRoadCasing: TvColorRGBA
        let mapRoadFill: TvColorRGBA
        let mapRouteHighlight: TvColorRGBA
        let mapTrack: TvColorRGBA
        let mapWater: TvColorRGBA
        let mapWaterStroke: TvColorRGBA

        init(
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
    }

    private let storage: Storage

    public var surfaceAtlasCard: TvColorRGBA { storage.surfaceAtlasCard }
    public var surfaceAtlasDock: TvColorRGBA { storage.surfaceAtlasDock }
    public var surfaceBase: TvColorRGBA { storage.surfaceBase }
    public var surfaceCard: TvColorRGBA { storage.surfaceCard }
    public var surfaceDock: TvColorRGBA { storage.surfaceDock }
    public var surfaceElevated: TvColorRGBA { storage.surfaceElevated }
    public var surfaceInversePill: TvColorRGBA { storage.surfaceInversePill }
    public var borderAtlasSubtle: TvColorRGBA { storage.borderAtlasSubtle }
    public var borderFocus: TvColorRGBA { storage.borderFocus }
    public var borderStrong: TvColorRGBA { storage.borderStrong }
    public var borderSubtle: TvColorRGBA { storage.borderSubtle }
    public var inkInverse: TvColorRGBA { storage.inkInverse }
    public var inkMuted: TvColorRGBA { storage.inkMuted }
    public var inkOnAccent: TvColorRGBA { storage.inkOnAccent }
    public var inkPrimary: TvColorRGBA { storage.inkPrimary }
    public var inkSecondary: TvColorRGBA { storage.inkSecondary }
    public var accentAmber: TvColorRGBA { storage.accentAmber }
    public var accentAmberBorder: TvColorRGBA { storage.accentAmberBorder }
    public var accentAmberInk: TvColorRGBA { storage.accentAmberInk }
    public var accentAmberTint: TvColorRGBA { storage.accentAmberTint }
    public var accentCobaltTint: TvColorRGBA { storage.accentCobaltTint }
    public var accentCorridor: TvColorRGBA { storage.accentCorridor }
    public var accentRecordGreen: TvColorRGBA { storage.accentRecordGreen }
    public var accentRecordGreenTint: TvColorRGBA { storage.accentRecordGreenTint }
    public var accentTimerRed: TvColorRGBA { storage.accentTimerRed }
    public var accentTimerRedTint: TvColorRGBA { storage.accentTimerRedTint }
    public var hudManeuverBg: TvColorRGBA { storage.hudManeuverBg }
    public var hudManeuverInk: TvColorRGBA { storage.hudManeuverInk }
    public var hudMetricAccent: TvColorRGBA { storage.hudMetricAccent }
    public var hudTimerRed: TvColorRGBA { storage.hudTimerRed }
    public var mapContour: TvColorRGBA { storage.mapContour }
    public var mapCorridorStroke: TvColorRGBA { storage.mapCorridorStroke }
    public var mapCycleway: TvColorRGBA { storage.mapCycleway }
    public var mapFog: TvColorRGBA { storage.mapFog }
    public var mapFrontierHalo: TvColorRGBA { storage.mapFrontierHalo }
    public var mapFrontierStroke: TvColorRGBA { storage.mapFrontierStroke }
    public var mapGround: TvColorRGBA { storage.mapGround }
    public var mapPark: TvColorRGBA { storage.mapPark }
    public var mapPlannedRoute: TvColorRGBA { storage.mapPlannedRoute }
    public var mapPrivacyZone: TvColorRGBA { storage.mapPrivacyZone }
    public var mapRoadCasing: TvColorRGBA { storage.mapRoadCasing }
    public var mapRoadFill: TvColorRGBA { storage.mapRoadFill }
    public var mapRouteHighlight: TvColorRGBA { storage.mapRouteHighlight }
    public var mapTrack: TvColorRGBA { storage.mapTrack }
    public var mapWater: TvColorRGBA { storage.mapWater }
    public var mapWaterStroke: TvColorRGBA { storage.mapWaterStroke }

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
        self.storage = Storage(
            surfaceAtlasCard: surfaceAtlasCard,
            surfaceAtlasDock: surfaceAtlasDock,
            surfaceBase: surfaceBase,
            surfaceCard: surfaceCard,
            surfaceDock: surfaceDock,
            surfaceElevated: surfaceElevated,
            surfaceInversePill: surfaceInversePill,
            borderAtlasSubtle: borderAtlasSubtle,
            borderFocus: borderFocus,
            borderStrong: borderStrong,
            borderSubtle: borderSubtle,
            inkInverse: inkInverse,
            inkMuted: inkMuted,
            inkOnAccent: inkOnAccent,
            inkPrimary: inkPrimary,
            inkSecondary: inkSecondary,
            accentAmber: accentAmber,
            accentAmberBorder: accentAmberBorder,
            accentAmberInk: accentAmberInk,
            accentAmberTint: accentAmberTint,
            accentCobaltTint: accentCobaltTint,
            accentCorridor: accentCorridor,
            accentRecordGreen: accentRecordGreen,
            accentRecordGreenTint: accentRecordGreenTint,
            accentTimerRed: accentTimerRed,
            accentTimerRedTint: accentTimerRedTint,
            hudManeuverBg: hudManeuverBg,
            hudManeuverInk: hudManeuverInk,
            hudMetricAccent: hudMetricAccent,
            hudTimerRed: hudTimerRed,
            mapContour: mapContour,
            mapCorridorStroke: mapCorridorStroke,
            mapCycleway: mapCycleway,
            mapFog: mapFog,
            mapFrontierHalo: mapFrontierHalo,
            mapFrontierStroke: mapFrontierStroke,
            mapGround: mapGround,
            mapPark: mapPark,
            mapPlannedRoute: mapPlannedRoute,
            mapPrivacyZone: mapPrivacyZone,
            mapRoadCasing: mapRoadCasing,
            mapRoadFill: mapRoadFill,
            mapRouteHighlight: mapRouteHighlight,
            mapTrack: mapTrack,
            mapWater: mapWater,
            mapWaterStroke: mapWaterStroke
        )
    }

    public static func == (lhs: TvColorRGBATokens, rhs: TvColorRGBATokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.surfaceAtlasCard == rhs.storage.surfaceAtlasCard
            && lhs.storage.surfaceAtlasDock == rhs.storage.surfaceAtlasDock
            && lhs.storage.surfaceBase == rhs.storage.surfaceBase
            && lhs.storage.surfaceCard == rhs.storage.surfaceCard
            && lhs.storage.surfaceDock == rhs.storage.surfaceDock
            && lhs.storage.surfaceElevated == rhs.storage.surfaceElevated
            && lhs.storage.surfaceInversePill == rhs.storage.surfaceInversePill
            && lhs.storage.borderAtlasSubtle == rhs.storage.borderAtlasSubtle
            && lhs.storage.borderFocus == rhs.storage.borderFocus
            && lhs.storage.borderStrong == rhs.storage.borderStrong
            && lhs.storage.borderSubtle == rhs.storage.borderSubtle
            && lhs.storage.inkInverse == rhs.storage.inkInverse
            && lhs.storage.inkMuted == rhs.storage.inkMuted
            && lhs.storage.inkOnAccent == rhs.storage.inkOnAccent
            && lhs.storage.inkPrimary == rhs.storage.inkPrimary
            && lhs.storage.inkSecondary == rhs.storage.inkSecondary
            && lhs.storage.accentAmber == rhs.storage.accentAmber
            && lhs.storage.accentAmberBorder == rhs.storage.accentAmberBorder
            && lhs.storage.accentAmberInk == rhs.storage.accentAmberInk
            && lhs.storage.accentAmberTint == rhs.storage.accentAmberTint
            && lhs.storage.accentCobaltTint == rhs.storage.accentCobaltTint
            && lhs.storage.accentCorridor == rhs.storage.accentCorridor
            && lhs.storage.accentRecordGreen == rhs.storage.accentRecordGreen
            && lhs.storage.accentRecordGreenTint == rhs.storage.accentRecordGreenTint
            && lhs.storage.accentTimerRed == rhs.storage.accentTimerRed
            && lhs.storage.accentTimerRedTint == rhs.storage.accentTimerRedTint
            && lhs.storage.hudManeuverBg == rhs.storage.hudManeuverBg
            && lhs.storage.hudManeuverInk == rhs.storage.hudManeuverInk
            && lhs.storage.hudMetricAccent == rhs.storage.hudMetricAccent
            && lhs.storage.hudTimerRed == rhs.storage.hudTimerRed
            && lhs.storage.mapContour == rhs.storage.mapContour
            && lhs.storage.mapCorridorStroke == rhs.storage.mapCorridorStroke
            && lhs.storage.mapCycleway == rhs.storage.mapCycleway
            && lhs.storage.mapFog == rhs.storage.mapFog
            && lhs.storage.mapFrontierHalo == rhs.storage.mapFrontierHalo
            && lhs.storage.mapFrontierStroke == rhs.storage.mapFrontierStroke
            && lhs.storage.mapGround == rhs.storage.mapGround
            && lhs.storage.mapPark == rhs.storage.mapPark
            && lhs.storage.mapPlannedRoute == rhs.storage.mapPlannedRoute
            && lhs.storage.mapPrivacyZone == rhs.storage.mapPrivacyZone
            && lhs.storage.mapRoadCasing == rhs.storage.mapRoadCasing
            && lhs.storage.mapRoadFill == rhs.storage.mapRoadFill
            && lhs.storage.mapRouteHighlight == rhs.storage.mapRouteHighlight
            && lhs.storage.mapTrack == rhs.storage.mapTrack
            && lhs.storage.mapWater == rhs.storage.mapWater
            && lhs.storage.mapWaterStroke == rhs.storage.mapWaterStroke
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.surfaceAtlasCard)
        hasher.combine(storage.surfaceAtlasDock)
        hasher.combine(storage.surfaceBase)
        hasher.combine(storage.surfaceCard)
        hasher.combine(storage.surfaceDock)
        hasher.combine(storage.surfaceElevated)
        hasher.combine(storage.surfaceInversePill)
        hasher.combine(storage.borderAtlasSubtle)
        hasher.combine(storage.borderFocus)
        hasher.combine(storage.borderStrong)
        hasher.combine(storage.borderSubtle)
        hasher.combine(storage.inkInverse)
        hasher.combine(storage.inkMuted)
        hasher.combine(storage.inkOnAccent)
        hasher.combine(storage.inkPrimary)
        hasher.combine(storage.inkSecondary)
        hasher.combine(storage.accentAmber)
        hasher.combine(storage.accentAmberBorder)
        hasher.combine(storage.accentAmberInk)
        hasher.combine(storage.accentAmberTint)
        hasher.combine(storage.accentCobaltTint)
        hasher.combine(storage.accentCorridor)
        hasher.combine(storage.accentRecordGreen)
        hasher.combine(storage.accentRecordGreenTint)
        hasher.combine(storage.accentTimerRed)
        hasher.combine(storage.accentTimerRedTint)
        hasher.combine(storage.hudManeuverBg)
        hasher.combine(storage.hudManeuverInk)
        hasher.combine(storage.hudMetricAccent)
        hasher.combine(storage.hudTimerRed)
        hasher.combine(storage.mapContour)
        hasher.combine(storage.mapCorridorStroke)
        hasher.combine(storage.mapCycleway)
        hasher.combine(storage.mapFog)
        hasher.combine(storage.mapFrontierHalo)
        hasher.combine(storage.mapFrontierStroke)
        hasher.combine(storage.mapGround)
        hasher.combine(storage.mapPark)
        hasher.combine(storage.mapPlannedRoute)
        hasher.combine(storage.mapPrivacyZone)
        hasher.combine(storage.mapRoadCasing)
        hasher.combine(storage.mapRoadFill)
        hasher.combine(storage.mapRouteHighlight)
        hasher.combine(storage.mapTrack)
        hasher.combine(storage.mapWater)
        hasher.combine(storage.mapWaterStroke)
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
    private final class Storage: Sendable {
        let radiusLg: TvDimension
        let radiusMd: TvDimension
        let radiusPill: TvDimension
        let radiusSm: TvDimension
        let radiusXl: TvDimension
        let safeAreaBottom: TvDimension
        let safeAreaSide: TvDimension
        let safeAreaTop: TvDimension
        let spacing2xl: TvDimension
        let spacing3xl: TvDimension
        let spacingLg: TvDimension
        let spacingMd: TvDimension
        let spacingSm: TvDimension
        let spacingXl: TvDimension
        let spacingXs: TvDimension
        let touchHudPrimary: TvDimension
        let touchHudSecondary: TvDimension
        let touchMin: TvDimension

        init(
            radiusLg: TvDimension,
            radiusMd: TvDimension,
            radiusPill: TvDimension,
            radiusSm: TvDimension,
            radiusXl: TvDimension,
            safeAreaBottom: TvDimension,
            safeAreaSide: TvDimension,
            safeAreaTop: TvDimension,
            spacing2xl: TvDimension,
            spacing3xl: TvDimension,
            spacingLg: TvDimension,
            spacingMd: TvDimension,
            spacingSm: TvDimension,
            spacingXl: TvDimension,
            spacingXs: TvDimension,
            touchHudPrimary: TvDimension,
            touchHudSecondary: TvDimension,
            touchMin: TvDimension
        ) {
            self.radiusLg = radiusLg
            self.radiusMd = radiusMd
            self.radiusPill = radiusPill
            self.radiusSm = radiusSm
            self.radiusXl = radiusXl
            self.safeAreaBottom = safeAreaBottom
            self.safeAreaSide = safeAreaSide
            self.safeAreaTop = safeAreaTop
            self.spacing2xl = spacing2xl
            self.spacing3xl = spacing3xl
            self.spacingLg = spacingLg
            self.spacingMd = spacingMd
            self.spacingSm = spacingSm
            self.spacingXl = spacingXl
            self.spacingXs = spacingXs
            self.touchHudPrimary = touchHudPrimary
            self.touchHudSecondary = touchHudSecondary
            self.touchMin = touchMin
        }
    }

    private let storage: Storage

    public var radiusLg: TvDimension { storage.radiusLg }
    public var radiusMd: TvDimension { storage.radiusMd }
    public var radiusPill: TvDimension { storage.radiusPill }
    public var radiusSm: TvDimension { storage.radiusSm }
    public var radiusXl: TvDimension { storage.radiusXl }
    public var safeAreaBottom: TvDimension { storage.safeAreaBottom }
    public var safeAreaSide: TvDimension { storage.safeAreaSide }
    public var safeAreaTop: TvDimension { storage.safeAreaTop }
    public var spacing2xl: TvDimension { storage.spacing2xl }
    public var spacing3xl: TvDimension { storage.spacing3xl }
    public var spacingLg: TvDimension { storage.spacingLg }
    public var spacingMd: TvDimension { storage.spacingMd }
    public var spacingSm: TvDimension { storage.spacingSm }
    public var spacingXl: TvDimension { storage.spacingXl }
    public var spacingXs: TvDimension { storage.spacingXs }
    public var touchHudPrimary: TvDimension { storage.touchHudPrimary }
    public var touchHudSecondary: TvDimension { storage.touchHudSecondary }
    public var touchMin: TvDimension { storage.touchMin }

    public init(
        radiusLg: TvDimension,
        radiusMd: TvDimension,
        radiusPill: TvDimension,
        radiusSm: TvDimension,
        radiusXl: TvDimension,
        safeAreaBottom: TvDimension,
        safeAreaSide: TvDimension,
        safeAreaTop: TvDimension,
        spacing2xl: TvDimension,
        spacing3xl: TvDimension,
        spacingLg: TvDimension,
        spacingMd: TvDimension,
        spacingSm: TvDimension,
        spacingXl: TvDimension,
        spacingXs: TvDimension,
        touchHudPrimary: TvDimension,
        touchHudSecondary: TvDimension,
        touchMin: TvDimension
    ) {
        self.storage = Storage(
            radiusLg: radiusLg,
            radiusMd: radiusMd,
            radiusPill: radiusPill,
            radiusSm: radiusSm,
            radiusXl: radiusXl,
            safeAreaBottom: safeAreaBottom,
            safeAreaSide: safeAreaSide,
            safeAreaTop: safeAreaTop,
            spacing2xl: spacing2xl,
            spacing3xl: spacing3xl,
            spacingLg: spacingLg,
            spacingMd: spacingMd,
            spacingSm: spacingSm,
            spacingXl: spacingXl,
            spacingXs: spacingXs,
            touchHudPrimary: touchHudPrimary,
            touchHudSecondary: touchHudSecondary,
            touchMin: touchMin
        )
    }

    public static func == (lhs: TvMetricTokens, rhs: TvMetricTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.radiusLg == rhs.storage.radiusLg
            && lhs.storage.radiusMd == rhs.storage.radiusMd
            && lhs.storage.radiusPill == rhs.storage.radiusPill
            && lhs.storage.radiusSm == rhs.storage.radiusSm
            && lhs.storage.radiusXl == rhs.storage.radiusXl
            && lhs.storage.safeAreaBottom == rhs.storage.safeAreaBottom
            && lhs.storage.safeAreaSide == rhs.storage.safeAreaSide
            && lhs.storage.safeAreaTop == rhs.storage.safeAreaTop
            && lhs.storage.spacing2xl == rhs.storage.spacing2xl
            && lhs.storage.spacing3xl == rhs.storage.spacing3xl
            && lhs.storage.spacingLg == rhs.storage.spacingLg
            && lhs.storage.spacingMd == rhs.storage.spacingMd
            && lhs.storage.spacingSm == rhs.storage.spacingSm
            && lhs.storage.spacingXl == rhs.storage.spacingXl
            && lhs.storage.spacingXs == rhs.storage.spacingXs
            && lhs.storage.touchHudPrimary == rhs.storage.touchHudPrimary
            && lhs.storage.touchHudSecondary == rhs.storage.touchHudSecondary
            && lhs.storage.touchMin == rhs.storage.touchMin
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.radiusLg)
        hasher.combine(storage.radiusMd)
        hasher.combine(storage.radiusPill)
        hasher.combine(storage.radiusSm)
        hasher.combine(storage.radiusXl)
        hasher.combine(storage.safeAreaBottom)
        hasher.combine(storage.safeAreaSide)
        hasher.combine(storage.safeAreaTop)
        hasher.combine(storage.spacing2xl)
        hasher.combine(storage.spacing3xl)
        hasher.combine(storage.spacingLg)
        hasher.combine(storage.spacingMd)
        hasher.combine(storage.spacingSm)
        hasher.combine(storage.spacingXl)
        hasher.combine(storage.spacingXs)
        hasher.combine(storage.touchHudPrimary)
        hasher.combine(storage.touchHudSecondary)
        hasher.combine(storage.touchMin)
    }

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
    private final class Storage: Sendable {
        let fontFamilyDisplay: String
        let fontFamilyMono: String
        let fontFamilyUi: String
        let fontSizeBody: TvDimension
        let fontSizeCapsule: TvDimension
        let fontSizeH1: TvDimension
        let fontSizeH2: TvDimension
        let fontSizeHero: TvDimension
        let fontSizeHudManeuver: TvDimension
        let fontSizeHudSpeed: TvDimension
        let fontSizeMetricMd: TvDimension
        let fontSizeMetricXl: TvDimension
        let displayHero: TvTextStyleToken
        let displayHudManeuver: TvTextStyleToken
        let monoMetricXl: TvTextStyleToken
        let monoMetricMd: TvTextStyleToken
        let monoLabel: TvTextStyleToken
        let monoCapsule: TvTextStyleToken
        let headingH1: TvTextStyleToken
        let headingH2: TvTextStyleToken
        let bodyMedium: TvTextStyleToken
        let bodyRegular: TvTextStyleToken
        let bodyCaption: TvTextStyleToken
        let displayHudSpeed: TvTextStyleToken

        init(
            fontFamilyDisplay: String,
            fontFamilyMono: String,
            fontFamilyUi: String,
            fontSizeBody: TvDimension,
            fontSizeCapsule: TvDimension,
            fontSizeH1: TvDimension,
            fontSizeH2: TvDimension,
            fontSizeHero: TvDimension,
            fontSizeHudManeuver: TvDimension,
            fontSizeHudSpeed: TvDimension,
            fontSizeMetricMd: TvDimension,
            fontSizeMetricXl: TvDimension,
            displayHero: TvTextStyleToken,
            displayHudManeuver: TvTextStyleToken,
            monoMetricXl: TvTextStyleToken,
            monoMetricMd: TvTextStyleToken,
            monoLabel: TvTextStyleToken,
            monoCapsule: TvTextStyleToken,
            headingH1: TvTextStyleToken,
            headingH2: TvTextStyleToken,
            bodyMedium: TvTextStyleToken,
            bodyRegular: TvTextStyleToken,
            bodyCaption: TvTextStyleToken,
            displayHudSpeed: TvTextStyleToken
        ) {
            self.fontFamilyDisplay = fontFamilyDisplay
            self.fontFamilyMono = fontFamilyMono
            self.fontFamilyUi = fontFamilyUi
            self.fontSizeBody = fontSizeBody
            self.fontSizeCapsule = fontSizeCapsule
            self.fontSizeH1 = fontSizeH1
            self.fontSizeH2 = fontSizeH2
            self.fontSizeHero = fontSizeHero
            self.fontSizeHudManeuver = fontSizeHudManeuver
            self.fontSizeHudSpeed = fontSizeHudSpeed
            self.fontSizeMetricMd = fontSizeMetricMd
            self.fontSizeMetricXl = fontSizeMetricXl
            self.displayHero = displayHero
            self.displayHudManeuver = displayHudManeuver
            self.monoMetricXl = monoMetricXl
            self.monoMetricMd = monoMetricMd
            self.monoLabel = monoLabel
            self.monoCapsule = monoCapsule
            self.headingH1 = headingH1
            self.headingH2 = headingH2
            self.bodyMedium = bodyMedium
            self.bodyRegular = bodyRegular
            self.bodyCaption = bodyCaption
            self.displayHudSpeed = displayHudSpeed
        }
    }

    private let storage: Storage

    public var fontFamilyDisplay: String { storage.fontFamilyDisplay }
    public var fontFamilyMono: String { storage.fontFamilyMono }
    public var fontFamilyUi: String { storage.fontFamilyUi }
    public var fontSizeBody: TvDimension { storage.fontSizeBody }
    public var fontSizeCapsule: TvDimension { storage.fontSizeCapsule }
    public var fontSizeH1: TvDimension { storage.fontSizeH1 }
    public var fontSizeH2: TvDimension { storage.fontSizeH2 }
    public var fontSizeHero: TvDimension { storage.fontSizeHero }
    public var fontSizeHudManeuver: TvDimension { storage.fontSizeHudManeuver }
    public var fontSizeHudSpeed: TvDimension { storage.fontSizeHudSpeed }
    public var fontSizeMetricMd: TvDimension { storage.fontSizeMetricMd }
    public var fontSizeMetricXl: TvDimension { storage.fontSizeMetricXl }
    public var displayHero: TvTextStyleToken { storage.displayHero }
    public var displayHudManeuver: TvTextStyleToken { storage.displayHudManeuver }
    public var monoMetricXl: TvTextStyleToken { storage.monoMetricXl }
    public var monoMetricMd: TvTextStyleToken { storage.monoMetricMd }
    public var monoLabel: TvTextStyleToken { storage.monoLabel }
    public var monoCapsule: TvTextStyleToken { storage.monoCapsule }
    public var headingH1: TvTextStyleToken { storage.headingH1 }
    public var headingH2: TvTextStyleToken { storage.headingH2 }
    public var bodyMedium: TvTextStyleToken { storage.bodyMedium }
    public var bodyRegular: TvTextStyleToken { storage.bodyRegular }
    public var bodyCaption: TvTextStyleToken { storage.bodyCaption }
    public var displayHudSpeed: TvTextStyleToken { storage.displayHudSpeed }

    public init(
        fontFamilyDisplay: String,
        fontFamilyMono: String,
        fontFamilyUi: String,
        fontSizeBody: TvDimension,
        fontSizeCapsule: TvDimension,
        fontSizeH1: TvDimension,
        fontSizeH2: TvDimension,
        fontSizeHero: TvDimension,
        fontSizeHudManeuver: TvDimension,
        fontSizeHudSpeed: TvDimension,
        fontSizeMetricMd: TvDimension,
        fontSizeMetricXl: TvDimension,
        displayHero: TvTextStyleToken,
        displayHudManeuver: TvTextStyleToken,
        monoMetricXl: TvTextStyleToken,
        monoMetricMd: TvTextStyleToken,
        monoLabel: TvTextStyleToken,
        monoCapsule: TvTextStyleToken,
        headingH1: TvTextStyleToken,
        headingH2: TvTextStyleToken,
        bodyMedium: TvTextStyleToken,
        bodyRegular: TvTextStyleToken,
        bodyCaption: TvTextStyleToken,
        displayHudSpeed: TvTextStyleToken
    ) {
        self.storage = Storage(
            fontFamilyDisplay: fontFamilyDisplay,
            fontFamilyMono: fontFamilyMono,
            fontFamilyUi: fontFamilyUi,
            fontSizeBody: fontSizeBody,
            fontSizeCapsule: fontSizeCapsule,
            fontSizeH1: fontSizeH1,
            fontSizeH2: fontSizeH2,
            fontSizeHero: fontSizeHero,
            fontSizeHudManeuver: fontSizeHudManeuver,
            fontSizeHudSpeed: fontSizeHudSpeed,
            fontSizeMetricMd: fontSizeMetricMd,
            fontSizeMetricXl: fontSizeMetricXl,
            displayHero: displayHero,
            displayHudManeuver: displayHudManeuver,
            monoMetricXl: monoMetricXl,
            monoMetricMd: monoMetricMd,
            monoLabel: monoLabel,
            monoCapsule: monoCapsule,
            headingH1: headingH1,
            headingH2: headingH2,
            bodyMedium: bodyMedium,
            bodyRegular: bodyRegular,
            bodyCaption: bodyCaption,
            displayHudSpeed: displayHudSpeed
        )
    }

    public static func == (lhs: TvTypographyTokens, rhs: TvTypographyTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.fontFamilyDisplay == rhs.storage.fontFamilyDisplay
            && lhs.storage.fontFamilyMono == rhs.storage.fontFamilyMono
            && lhs.storage.fontFamilyUi == rhs.storage.fontFamilyUi
            && lhs.storage.fontSizeBody == rhs.storage.fontSizeBody
            && lhs.storage.fontSizeCapsule == rhs.storage.fontSizeCapsule
            && lhs.storage.fontSizeH1 == rhs.storage.fontSizeH1
            && lhs.storage.fontSizeH2 == rhs.storage.fontSizeH2
            && lhs.storage.fontSizeHero == rhs.storage.fontSizeHero
            && lhs.storage.fontSizeHudManeuver == rhs.storage.fontSizeHudManeuver
            && lhs.storage.fontSizeHudSpeed == rhs.storage.fontSizeHudSpeed
            && lhs.storage.fontSizeMetricMd == rhs.storage.fontSizeMetricMd
            && lhs.storage.fontSizeMetricXl == rhs.storage.fontSizeMetricXl
            && lhs.storage.displayHero == rhs.storage.displayHero
            && lhs.storage.displayHudManeuver == rhs.storage.displayHudManeuver
            && lhs.storage.monoMetricXl == rhs.storage.monoMetricXl
            && lhs.storage.monoMetricMd == rhs.storage.monoMetricMd
            && lhs.storage.monoLabel == rhs.storage.monoLabel
            && lhs.storage.monoCapsule == rhs.storage.monoCapsule
            && lhs.storage.headingH1 == rhs.storage.headingH1
            && lhs.storage.headingH2 == rhs.storage.headingH2
            && lhs.storage.bodyMedium == rhs.storage.bodyMedium
            && lhs.storage.bodyRegular == rhs.storage.bodyRegular
            && lhs.storage.bodyCaption == rhs.storage.bodyCaption
            && lhs.storage.displayHudSpeed == rhs.storage.displayHudSpeed
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.fontFamilyDisplay)
        hasher.combine(storage.fontFamilyMono)
        hasher.combine(storage.fontFamilyUi)
        hasher.combine(storage.fontSizeBody)
        hasher.combine(storage.fontSizeCapsule)
        hasher.combine(storage.fontSizeH1)
        hasher.combine(storage.fontSizeH2)
        hasher.combine(storage.fontSizeHero)
        hasher.combine(storage.fontSizeHudManeuver)
        hasher.combine(storage.fontSizeHudSpeed)
        hasher.combine(storage.fontSizeMetricMd)
        hasher.combine(storage.fontSizeMetricXl)
        hasher.combine(storage.displayHero)
        hasher.combine(storage.displayHudManeuver)
        hasher.combine(storage.monoMetricXl)
        hasher.combine(storage.monoMetricMd)
        hasher.combine(storage.monoLabel)
        hasher.combine(storage.monoCapsule)
        hasher.combine(storage.headingH1)
        hasher.combine(storage.headingH2)
        hasher.combine(storage.bodyMedium)
        hasher.combine(storage.bodyRegular)
        hasher.combine(storage.bodyCaption)
        hasher.combine(storage.displayHudSpeed)
    }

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
    private final class Storage: Sendable {
        let dock: TvElevationStyleToken
        let floatingControl: TvElevationStyleToken
        let cardSubtle: TvElevationStyleToken

        init(
            dock: TvElevationStyleToken,
            floatingControl: TvElevationStyleToken,
            cardSubtle: TvElevationStyleToken
        ) {
            self.dock = dock
            self.floatingControl = floatingControl
            self.cardSubtle = cardSubtle
        }
    }

    private let storage: Storage

    public var dock: TvElevationStyleToken { storage.dock }
    public var floatingControl: TvElevationStyleToken { storage.floatingControl }
    public var cardSubtle: TvElevationStyleToken { storage.cardSubtle }

    public init(
        dock: TvElevationStyleToken,
        floatingControl: TvElevationStyleToken,
        cardSubtle: TvElevationStyleToken
    ) {
        self.storage = Storage(
            dock: dock,
            floatingControl: floatingControl,
            cardSubtle: cardSubtle
        )
    }

    public static func == (lhs: TvElevationTokens, rhs: TvElevationTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.dock == rhs.storage.dock
            && lhs.storage.floatingControl == rhs.storage.floatingControl
            && lhs.storage.cardSubtle == rhs.storage.cardSubtle
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.dock)
        hasher.combine(storage.floatingControl)
        hasher.combine(storage.cardSubtle)
    }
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
    private final class Storage: Sendable {
        let fog: TvColorRGBA
        let privacyZone: TvColorRGBA
        let routeHighlight: TvColorRGBA
        let corridorStroke: TvColorRGBA
        let ground: TvColorRGBA
        let park: TvColorRGBA
        let water: TvColorRGBA
        let waterStroke: TvColorRGBA
        let roadFill: TvColorRGBA
        let roadCasing: TvColorRGBA
        let cycleway: TvColorRGBA
        let contour: TvColorRGBA
        let frontierStroke: TvColorRGBA
        let frontierHalo: TvColorRGBA
        let track: TvColorRGBA
        let plannedRoute: TvColorRGBA
        let hexInteriorOpacity: Double

        init(
            fog: TvColorRGBA,
            privacyZone: TvColorRGBA,
            routeHighlight: TvColorRGBA,
            corridorStroke: TvColorRGBA,
            ground: TvColorRGBA,
            park: TvColorRGBA,
            water: TvColorRGBA,
            waterStroke: TvColorRGBA,
            roadFill: TvColorRGBA,
            roadCasing: TvColorRGBA,
            cycleway: TvColorRGBA,
            contour: TvColorRGBA,
            frontierStroke: TvColorRGBA,
            frontierHalo: TvColorRGBA,
            track: TvColorRGBA,
            plannedRoute: TvColorRGBA,
            hexInteriorOpacity: Double
        ) {
            self.fog = fog
            self.privacyZone = privacyZone
            self.routeHighlight = routeHighlight
            self.corridorStroke = corridorStroke
            self.ground = ground
            self.park = park
            self.water = water
            self.waterStroke = waterStroke
            self.roadFill = roadFill
            self.roadCasing = roadCasing
            self.cycleway = cycleway
            self.contour = contour
            self.frontierStroke = frontierStroke
            self.frontierHalo = frontierHalo
            self.track = track
            self.plannedRoute = plannedRoute
            self.hexInteriorOpacity = hexInteriorOpacity
        }
    }

    private let storage: Storage

    public var fog: TvColorRGBA { storage.fog }
    public var privacyZone: TvColorRGBA { storage.privacyZone }
    public var routeHighlight: TvColorRGBA { storage.routeHighlight }
    public var corridorStroke: TvColorRGBA { storage.corridorStroke }
    public var ground: TvColorRGBA { storage.ground }
    public var park: TvColorRGBA { storage.park }
    public var water: TvColorRGBA { storage.water }
    public var waterStroke: TvColorRGBA { storage.waterStroke }
    public var roadFill: TvColorRGBA { storage.roadFill }
    public var roadCasing: TvColorRGBA { storage.roadCasing }
    public var cycleway: TvColorRGBA { storage.cycleway }
    public var contour: TvColorRGBA { storage.contour }
    public var frontierStroke: TvColorRGBA { storage.frontierStroke }
    public var frontierHalo: TvColorRGBA { storage.frontierHalo }
    public var track: TvColorRGBA { storage.track }
    public var plannedRoute: TvColorRGBA { storage.plannedRoute }
    public var hexInteriorOpacity: Double { storage.hexInteriorOpacity }

    public init(
        fog: TvColorRGBA,
        privacyZone: TvColorRGBA,
        routeHighlight: TvColorRGBA,
        corridorStroke: TvColorRGBA,
        ground: TvColorRGBA,
        park: TvColorRGBA,
        water: TvColorRGBA,
        waterStroke: TvColorRGBA,
        roadFill: TvColorRGBA,
        roadCasing: TvColorRGBA,
        cycleway: TvColorRGBA,
        contour: TvColorRGBA,
        frontierStroke: TvColorRGBA,
        frontierHalo: TvColorRGBA,
        track: TvColorRGBA,
        plannedRoute: TvColorRGBA,
        hexInteriorOpacity: Double
    ) {
        self.storage = Storage(
            fog: fog,
            privacyZone: privacyZone,
            routeHighlight: routeHighlight,
            corridorStroke: corridorStroke,
            ground: ground,
            park: park,
            water: water,
            waterStroke: waterStroke,
            roadFill: roadFill,
            roadCasing: roadCasing,
            cycleway: cycleway,
            contour: contour,
            frontierStroke: frontierStroke,
            frontierHalo: frontierHalo,
            track: track,
            plannedRoute: plannedRoute,
            hexInteriorOpacity: hexInteriorOpacity
        )
    }

    public static func == (lhs: TvMapFogTokens, rhs: TvMapFogTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.fog == rhs.storage.fog
            && lhs.storage.privacyZone == rhs.storage.privacyZone
            && lhs.storage.routeHighlight == rhs.storage.routeHighlight
            && lhs.storage.corridorStroke == rhs.storage.corridorStroke
            && lhs.storage.ground == rhs.storage.ground
            && lhs.storage.park == rhs.storage.park
            && lhs.storage.water == rhs.storage.water
            && lhs.storage.waterStroke == rhs.storage.waterStroke
            && lhs.storage.roadFill == rhs.storage.roadFill
            && lhs.storage.roadCasing == rhs.storage.roadCasing
            && lhs.storage.cycleway == rhs.storage.cycleway
            && lhs.storage.contour == rhs.storage.contour
            && lhs.storage.frontierStroke == rhs.storage.frontierStroke
            && lhs.storage.frontierHalo == rhs.storage.frontierHalo
            && lhs.storage.track == rhs.storage.track
            && lhs.storage.plannedRoute == rhs.storage.plannedRoute
            && lhs.storage.hexInteriorOpacity == rhs.storage.hexInteriorOpacity
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.fog)
        hasher.combine(storage.privacyZone)
        hasher.combine(storage.routeHighlight)
        hasher.combine(storage.corridorStroke)
        hasher.combine(storage.ground)
        hasher.combine(storage.park)
        hasher.combine(storage.water)
        hasher.combine(storage.waterStroke)
        hasher.combine(storage.roadFill)
        hasher.combine(storage.roadCasing)
        hasher.combine(storage.cycleway)
        hasher.combine(storage.contour)
        hasher.combine(storage.frontierStroke)
        hasher.combine(storage.frontierHalo)
        hasher.combine(storage.track)
        hasher.combine(storage.plannedRoute)
        hasher.combine(storage.hexInteriorOpacity)
    }
}

public struct TvTheme: Sendable, Equatable {
    private final class Storage: Sendable {
        let mode: TvThemeMode
        let rawColors: TvColorRGBATokens
        #if canImport(SwiftUI)
        let colors: TvColorTokens
        #endif
        let metrics: TvMetricTokens
        let typography: TvTypographyTokens
        let elevation: TvElevationTokens
        let mapFog: TvMapFogTokens

        init(
            mode: TvThemeMode,
            rawColors: TvColorRGBATokens,
            metrics: TvMetricTokens,
            typography: TvTypographyTokens,
            elevation: TvElevationTokens,
            mapFog: TvMapFogTokens
        ) {
            self.mode = mode
            self.rawColors = rawColors
            #if canImport(SwiftUI)
            self.colors = TvColorTokens(raw: rawColors)
            #endif
            self.metrics = metrics
            self.typography = typography
            self.elevation = elevation
            self.mapFog = mapFog
        }
    }

    private let storage: Storage

    public var mode: TvThemeMode { storage.mode }
    public var rawColors: TvColorRGBATokens { storage.rawColors }
    #if canImport(SwiftUI)
    public var colors: TvColorTokens { storage.colors }
    #endif
    public var metrics: TvMetricTokens { storage.metrics }
    public var typography: TvTypographyTokens { storage.typography }
    public var elevation: TvElevationTokens { storage.elevation }
    public var mapFog: TvMapFogTokens { storage.mapFog }

    public var isOpaqueSurfaceRequired: Bool { mode.requiresOpaqueSurfaces }

    public init(
        mode: TvThemeMode,
        rawColors: TvColorRGBATokens,
        metrics: TvMetricTokens,
        typography: TvTypographyTokens,
        elevation: TvElevationTokens,
        hexInteriorOpacity: Double = 0.0
    ) {
        let mapFog = TvMapFogTokens(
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
        self.storage = Storage(
            mode: mode,
            rawColors: rawColors,
            metrics: metrics,
            typography: typography,
            elevation: elevation,
            mapFog: mapFog
        )
    }

    public static func == (lhs: TvTheme, rhs: TvTheme) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.mode == rhs.storage.mode
            && lhs.storage.rawColors == rhs.storage.rawColors
            && lhs.storage.metrics == rhs.storage.metrics
            && lhs.storage.typography == rhs.storage.typography
            && lhs.storage.elevation == rhs.storage.elevation
            && lhs.storage.mapFog == rhs.storage.mapFog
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
