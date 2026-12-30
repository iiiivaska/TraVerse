// DO NOT EDIT — GENERATED FROM tokens/
// Source: Figma qUk9Mi2T6aDBg2O11pd6We (rev-009), 298 variables.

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

public enum TvVisualPreset: String, CaseIterable, Codable, Sendable, Equatable, Hashable, Identifiable {
    case alabaster = "alabaster"
    case alpine = "alpine"
    case obsidian = "obsidian"

    // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
    public static let cube: TvVisualPreset = .alabaster
    public static let horizon: TvVisualPreset = .alpine
    public static let vice: TvVisualPreset = .obsidian

    public static func fromStorageCode(_ raw: String?) -> TvVisualPreset? {
        guard let normalized = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !normalized.isEmpty else { return nil }
        switch normalized {
        case "alabaster", "cube": return .alabaster
        case "alpine", "horizon": return .alpine
        case "obsidian", "vice": return .obsidian
        default: return nil
        }
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let raw = try container.decode(String.self)
        guard let resolved = TvVisualPreset.fromStorageCode(raw) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "Unknown TvVisualPreset value: \(raw)"
            )
        }
        self = resolved
    }

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .alabaster: return "Alabaster"
        case .alpine: return "Alpine"
        case .obsidian: return "Obsidian"
        }
    }

    public var defaultMode: TvThemeMode {
        switch self {
        case .alabaster, .alpine: return .atlasLight
        case .obsidian: return .atlasDark
        }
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

// WHY / INVARIANT: Large token aggregates use immutable reference + array storage so TvTheme,
// @Environment(\.tvTheme), ==, and hash stay 8-byte pointers with < 16 KB Debug stack frames.
public struct TvColorRGBATokens: Sendable, Equatable, Hashable {
    private final class Storage: Sendable {
        let values: [TvColorRGBA]

        init(values: [TvColorRGBA]) {
            self.values = values
        }
    }

    private let storage: Storage

    public var surfaceAtlasCard: TvColorRGBA { storage.values[0] }
    public var surfaceAtlasDock: TvColorRGBA { storage.values[1] }
    public var surfaceBase: TvColorRGBA { storage.values[2] }
    public var surfaceCanvas: TvColorRGBA { storage.values[3] }
    public var surfaceCard: TvColorRGBA { storage.values[4] }
    public var surfaceDock: TvColorRGBA { storage.values[5] }
    public var surfaceElevated: TvColorRGBA { storage.values[6] }
    public var surfaceGlass: TvColorRGBA { storage.values[7] }
    public var surfaceGlassBorder: TvColorRGBA { storage.values[8] }
    public var surfaceGlassSpecular: TvColorRGBA { storage.values[9] }
    public var surfaceGlassStroke: TvColorRGBA { storage.values[10] }
    public var surfaceHudBase: TvColorRGBA { storage.values[11] }
    public var surfaceHudCard: TvColorRGBA { storage.values[12] }
    public var surfaceInversePill: TvColorRGBA { storage.values[13] }
    public var surfacePrimary: TvColorRGBA { storage.values[14] }
    public var surfaceScrim: TvColorRGBA { storage.values[15] }
    public var surfaceSunken: TvColorRGBA { storage.values[16] }
    public var borderAtlasSubtle: TvColorRGBA { storage.values[17] }
    public var borderControl: TvColorRGBA { storage.values[18] }
    public var borderFocus: TvColorRGBA { storage.values[19] }
    public var borderSeparator: TvColorRGBA { storage.values[20] }
    public var borderStrong: TvColorRGBA { storage.values[21] }
    public var borderSubtle: TvColorRGBA { storage.values[22] }
    public var inkDisabled: TvColorRGBA { storage.values[23] }
    public var inkInverse: TvColorRGBA { storage.values[24] }
    public var inkMuted: TvColorRGBA { storage.values[25] }
    public var inkOnAccent: TvColorRGBA { storage.values[26] }
    public var inkPrimary: TvColorRGBA { storage.values[27] }
    public var inkSecondary: TvColorRGBA { storage.values[28] }
    public var inkTertiary: TvColorRGBA { storage.values[29] }
    public var accentAmber: TvColorRGBA { storage.values[30] }
    public var accentAmberBorder: TvColorRGBA { storage.values[31] }
    public var accentAmberInk: TvColorRGBA { storage.values[32] }
    public var accentAmberTint: TvColorRGBA { storage.values[33] }
    public var accentCobaltTint: TvColorRGBA { storage.values[34] }
    public var accentCorridor: TvColorRGBA { storage.values[35] }
    public var accentFogFrontier: TvColorRGBA { storage.values[36] }
    public var accentFogGlow: TvColorRGBA { storage.values[37] }
    public var accentPrimary: TvColorRGBA { storage.values[38] }
    public var accentPrimaryPressed: TvColorRGBA { storage.values[39] }
    public var accentPrimarySoft: TvColorRGBA { storage.values[40] }
    public var accentPrimaryTint: TvColorRGBA { storage.values[41] }
    public var accentRecordGreen: TvColorRGBA { storage.values[42] }
    public var accentRecordGreenTint: TvColorRGBA { storage.values[43] }
    public var accentRouteAlt: TvColorRGBA { storage.values[44] }
    public var accentRouteCasing: TvColorRGBA { storage.values[45] }
    public var accentRoutePrimary: TvColorRGBA { storage.values[46] }
    public var accentSecondary: TvColorRGBA { storage.values[47] }
    public var accentSecondarySoft: TvColorRGBA { storage.values[48] }
    public var accentTimerRed: TvColorRGBA { storage.values[49] }
    public var accentTimerRedTint: TvColorRGBA { storage.values[50] }
    public var statusDanger: TvColorRGBA { storage.values[51] }
    public var statusDangerSoft: TvColorRGBA { storage.values[52] }
    public var statusOk: TvColorRGBA { storage.values[53] }
    public var statusOkSoft: TvColorRGBA { storage.values[54] }
    public var statusWarn: TvColorRGBA { storage.values[55] }
    public var statusWarnSoft: TvColorRGBA { storage.values[56] }
    public var hudClimbHigh: TvColorRGBA { storage.values[57] }
    public var hudClimbLow: TvColorRGBA { storage.values[58] }
    public var hudClimbMed: TvColorRGBA { storage.values[59] }
    public var hudManeuverArrow: TvColorRGBA { storage.values[60] }
    public var hudManeuverBg: TvColorRGBA { storage.values[61] }
    public var hudManeuverInk: TvColorRGBA { storage.values[62] }
    public var hudMetricAccent: TvColorRGBA { storage.values[63] }
    public var hudTimerAccent: TvColorRGBA { storage.values[64] }
    public var hudTimerRed: TvColorRGBA { storage.values[65] }
    public var wearOk: TvColorRGBA { storage.values[66] }
    public var wearOkTint: TvColorRGBA { storage.values[67] }
    public var wearOverdue: TvColorRGBA { storage.values[68] }
    public var wearOverdueTint: TvColorRGBA { storage.values[69] }
    public var wearSoon: TvColorRGBA { storage.values[70] }
    public var wearSoonTint: TvColorRGBA { storage.values[71] }
    public var mapBridgeCasing: TvColorRGBA { storage.values[72] }
    public var mapBridgeShadow: TvColorRGBA { storage.values[73] }
    public var mapBuilding: TvColorRGBA { storage.values[74] }
    public var mapBuildingHigh: TvColorRGBA { storage.values[75] }
    public var mapBuildingLow: TvColorRGBA { storage.values[76] }
    public var mapBuildingMid: TvColorRGBA { storage.values[77] }
    public var mapBuildingOutline: TvColorRGBA { storage.values[78] }
    public var mapBuildingShadow: TvColorRGBA { storage.values[79] }
    public var mapContour: TvColorRGBA { storage.values[80] }
    public var mapCorridorStroke: TvColorRGBA { storage.values[81] }
    public var mapCycleway: TvColorRGBA { storage.values[82] }
    public var mapFog: TvColorRGBA { storage.values[83] }
    public var mapFogCloudMacro: TvColorRGBA { storage.values[84] }
    public var mapFogCloudMidtoneBody: TvColorRGBA { storage.values[85] }
    public var mapFogCloudRim: TvColorRGBA { storage.values[86] }
    public var mapFogCloudShadedUnderbelly: TvColorRGBA { storage.values[87] }
    public var mapFogCloudSunlitCrest: TvColorRGBA { storage.values[88] }
    public var mapFogCloudWisp: TvColorRGBA { storage.values[89] }
    public var mapFogFill: TvColorRGBA { storage.values[90] }
    public var mapFogFrontier: TvColorRGBA { storage.values[91] }
    public var mapFogFrontierBloom: TvColorRGBA { storage.values[92] }
    public var mapForest: TvColorRGBA { storage.values[93] }
    public var mapForestOutline: TvColorRGBA { storage.values[94] }
    public var mapFrontierHalo: TvColorRGBA { storage.values[95] }
    public var mapFrontierStroke: TvColorRGBA { storage.values[96] }
    public var mapGrass: TvColorRGBA { storage.values[97] }
    public var mapGround: TvColorRGBA { storage.values[98] }
    public var mapLabelHalo: TvColorRGBA { storage.values[99] }
    public var mapLabelPark: TvColorRGBA { storage.values[100] }
    public var mapLabelPrimary: TvColorRGBA { storage.values[101] }
    public var mapLabelSecondary: TvColorRGBA { storage.values[102] }
    public var mapLabelTransit: TvColorRGBA { storage.values[103] }
    public var mapLabelWater: TvColorRGBA { storage.values[104] }
    public var mapLand: TvColorRGBA { storage.values[105] }
    public var mapLanduseIndustrial: TvColorRGBA { storage.values[106] }
    public var mapLanduseResidential: TvColorRGBA { storage.values[107] }
    public var mapLightSun: TvColorRGBA { storage.values[108] }
    public var mapPark: TvColorRGBA { storage.values[109] }
    public var mapPath: TvColorRGBA { storage.values[110] }
    public var mapPinBorder: TvColorRGBA { storage.values[111] }
    public var mapPinFill: TvColorRGBA { storage.values[112] }
    public var mapPinInk: TvColorRGBA { storage.values[113] }
    public var mapPlannedRoute: TvColorRGBA { storage.values[114] }
    public var mapPrivacyZone: TvColorRGBA { storage.values[115] }
    public var mapRail: TvColorRGBA { storage.values[116] }
    public var mapReliefContour: TvColorRGBA { storage.values[117] }
    public var mapReliefHighlight: TvColorRGBA { storage.values[118] }
    public var mapReliefShadow: TvColorRGBA { storage.values[119] }
    public var mapReliefTerrace: TvColorRGBA { storage.values[120] }
    public var mapReliefTintHigh: TvColorRGBA { storage.values[121] }
    public var mapRoadCasing: TvColorRGBA { storage.values[122] }
    public var mapRoadFill: TvColorRGBA { storage.values[123] }
    public var mapRoadMajor: TvColorRGBA { storage.values[124] }
    public var mapRoadMinor: TvColorRGBA { storage.values[125] }
    public var mapRoadMinorCasing: TvColorRGBA { storage.values[126] }
    public var mapRoadMotorway: TvColorRGBA { storage.values[127] }
    public var mapRoadMotorwayCasing: TvColorRGBA { storage.values[128] }
    public var mapRoadPrimary: TvColorRGBA { storage.values[129] }
    public var mapRoadPrimaryCasing: TvColorRGBA { storage.values[130] }
    public var mapRoadService: TvColorRGBA { storage.values[131] }
    public var mapRouteCasing: TvColorRGBA { storage.values[132] }
    public var mapRouteHighlight: TvColorRGBA { storage.values[133] }
    public var mapRouteStroke: TvColorRGBA { storage.values[134] }
    public var mapSand: TvColorRGBA { storage.values[135] }
    public var mapSkyHorizonTop: TvColorRGBA { storage.values[136] }
    public var mapTrack: TvColorRGBA { storage.values[137] }
    public var mapTrackActive: TvColorRGBA { storage.values[138] }
    public var mapWater: TvColorRGBA { storage.values[139] }
    public var mapWaterDepthShadow: TvColorRGBA { storage.values[140] }
    public var mapWaterShallowRim: TvColorRGBA { storage.values[141] }
    public var mapWaterStroke: TvColorRGBA { storage.values[142] }

    public init(
        surfaceAtlasCard: TvColorRGBA,
        surfaceAtlasDock: TvColorRGBA,
        surfaceBase: TvColorRGBA,
        surfaceCanvas: TvColorRGBA,
        surfaceCard: TvColorRGBA,
        surfaceDock: TvColorRGBA,
        surfaceElevated: TvColorRGBA,
        surfaceGlass: TvColorRGBA,
        surfaceGlassBorder: TvColorRGBA,
        surfaceGlassSpecular: TvColorRGBA,
        surfaceGlassStroke: TvColorRGBA,
        surfaceHudBase: TvColorRGBA,
        surfaceHudCard: TvColorRGBA,
        surfaceInversePill: TvColorRGBA,
        surfacePrimary: TvColorRGBA,
        surfaceScrim: TvColorRGBA,
        surfaceSunken: TvColorRGBA,
        borderAtlasSubtle: TvColorRGBA,
        borderControl: TvColorRGBA,
        borderFocus: TvColorRGBA,
        borderSeparator: TvColorRGBA,
        borderStrong: TvColorRGBA,
        borderSubtle: TvColorRGBA,
        inkDisabled: TvColorRGBA,
        inkInverse: TvColorRGBA,
        inkMuted: TvColorRGBA,
        inkOnAccent: TvColorRGBA,
        inkPrimary: TvColorRGBA,
        inkSecondary: TvColorRGBA,
        inkTertiary: TvColorRGBA,
        accentAmber: TvColorRGBA,
        accentAmberBorder: TvColorRGBA,
        accentAmberInk: TvColorRGBA,
        accentAmberTint: TvColorRGBA,
        accentCobaltTint: TvColorRGBA,
        accentCorridor: TvColorRGBA,
        accentFogFrontier: TvColorRGBA,
        accentFogGlow: TvColorRGBA,
        accentPrimary: TvColorRGBA,
        accentPrimaryPressed: TvColorRGBA,
        accentPrimarySoft: TvColorRGBA,
        accentPrimaryTint: TvColorRGBA,
        accentRecordGreen: TvColorRGBA,
        accentRecordGreenTint: TvColorRGBA,
        accentRouteAlt: TvColorRGBA,
        accentRouteCasing: TvColorRGBA,
        accentRoutePrimary: TvColorRGBA,
        accentSecondary: TvColorRGBA,
        accentSecondarySoft: TvColorRGBA,
        accentTimerRed: TvColorRGBA,
        accentTimerRedTint: TvColorRGBA,
        statusDanger: TvColorRGBA,
        statusDangerSoft: TvColorRGBA,
        statusOk: TvColorRGBA,
        statusOkSoft: TvColorRGBA,
        statusWarn: TvColorRGBA,
        statusWarnSoft: TvColorRGBA,
        hudClimbHigh: TvColorRGBA,
        hudClimbLow: TvColorRGBA,
        hudClimbMed: TvColorRGBA,
        hudManeuverArrow: TvColorRGBA,
        hudManeuverBg: TvColorRGBA,
        hudManeuverInk: TvColorRGBA,
        hudMetricAccent: TvColorRGBA,
        hudTimerAccent: TvColorRGBA,
        hudTimerRed: TvColorRGBA,
        wearOk: TvColorRGBA,
        wearOkTint: TvColorRGBA,
        wearOverdue: TvColorRGBA,
        wearOverdueTint: TvColorRGBA,
        wearSoon: TvColorRGBA,
        wearSoonTint: TvColorRGBA,
        mapBridgeCasing: TvColorRGBA,
        mapBridgeShadow: TvColorRGBA,
        mapBuilding: TvColorRGBA,
        mapBuildingHigh: TvColorRGBA,
        mapBuildingLow: TvColorRGBA,
        mapBuildingMid: TvColorRGBA,
        mapBuildingOutline: TvColorRGBA,
        mapBuildingShadow: TvColorRGBA,
        mapContour: TvColorRGBA,
        mapCorridorStroke: TvColorRGBA,
        mapCycleway: TvColorRGBA,
        mapFog: TvColorRGBA,
        mapFogCloudMacro: TvColorRGBA,
        mapFogCloudMidtoneBody: TvColorRGBA,
        mapFogCloudRim: TvColorRGBA,
        mapFogCloudShadedUnderbelly: TvColorRGBA,
        mapFogCloudSunlitCrest: TvColorRGBA,
        mapFogCloudWisp: TvColorRGBA,
        mapFogFill: TvColorRGBA,
        mapFogFrontier: TvColorRGBA,
        mapFogFrontierBloom: TvColorRGBA,
        mapForest: TvColorRGBA,
        mapForestOutline: TvColorRGBA,
        mapFrontierHalo: TvColorRGBA,
        mapFrontierStroke: TvColorRGBA,
        mapGrass: TvColorRGBA,
        mapGround: TvColorRGBA,
        mapLabelHalo: TvColorRGBA,
        mapLabelPark: TvColorRGBA,
        mapLabelPrimary: TvColorRGBA,
        mapLabelSecondary: TvColorRGBA,
        mapLabelTransit: TvColorRGBA,
        mapLabelWater: TvColorRGBA,
        mapLand: TvColorRGBA,
        mapLanduseIndustrial: TvColorRGBA,
        mapLanduseResidential: TvColorRGBA,
        mapLightSun: TvColorRGBA,
        mapPark: TvColorRGBA,
        mapPath: TvColorRGBA,
        mapPinBorder: TvColorRGBA,
        mapPinFill: TvColorRGBA,
        mapPinInk: TvColorRGBA,
        mapPlannedRoute: TvColorRGBA,
        mapPrivacyZone: TvColorRGBA,
        mapRail: TvColorRGBA,
        mapReliefContour: TvColorRGBA,
        mapReliefHighlight: TvColorRGBA,
        mapReliefShadow: TvColorRGBA,
        mapReliefTerrace: TvColorRGBA,
        mapReliefTintHigh: TvColorRGBA,
        mapRoadCasing: TvColorRGBA,
        mapRoadFill: TvColorRGBA,
        mapRoadMajor: TvColorRGBA,
        mapRoadMinor: TvColorRGBA,
        mapRoadMinorCasing: TvColorRGBA,
        mapRoadMotorway: TvColorRGBA,
        mapRoadMotorwayCasing: TvColorRGBA,
        mapRoadPrimary: TvColorRGBA,
        mapRoadPrimaryCasing: TvColorRGBA,
        mapRoadService: TvColorRGBA,
        mapRouteCasing: TvColorRGBA,
        mapRouteHighlight: TvColorRGBA,
        mapRouteStroke: TvColorRGBA,
        mapSand: TvColorRGBA,
        mapSkyHorizonTop: TvColorRGBA,
        mapTrack: TvColorRGBA,
        mapTrackActive: TvColorRGBA,
        mapWater: TvColorRGBA,
        mapWaterDepthShadow: TvColorRGBA,
        mapWaterShallowRim: TvColorRGBA,
        mapWaterStroke: TvColorRGBA
    ) {
        self.storage = Storage(values: [
            surfaceAtlasCard,
            surfaceAtlasDock,
            surfaceBase,
            surfaceCanvas,
            surfaceCard,
            surfaceDock,
            surfaceElevated,
            surfaceGlass,
            surfaceGlassBorder,
            surfaceGlassSpecular,
            surfaceGlassStroke,
            surfaceHudBase,
            surfaceHudCard,
            surfaceInversePill,
            surfacePrimary,
            surfaceScrim,
            surfaceSunken,
            borderAtlasSubtle,
            borderControl,
            borderFocus,
            borderSeparator,
            borderStrong,
            borderSubtle,
            inkDisabled,
            inkInverse,
            inkMuted,
            inkOnAccent,
            inkPrimary,
            inkSecondary,
            inkTertiary,
            accentAmber,
            accentAmberBorder,
            accentAmberInk,
            accentAmberTint,
            accentCobaltTint,
            accentCorridor,
            accentFogFrontier,
            accentFogGlow,
            accentPrimary,
            accentPrimaryPressed,
            accentPrimarySoft,
            accentPrimaryTint,
            accentRecordGreen,
            accentRecordGreenTint,
            accentRouteAlt,
            accentRouteCasing,
            accentRoutePrimary,
            accentSecondary,
            accentSecondarySoft,
            accentTimerRed,
            accentTimerRedTint,
            statusDanger,
            statusDangerSoft,
            statusOk,
            statusOkSoft,
            statusWarn,
            statusWarnSoft,
            hudClimbHigh,
            hudClimbLow,
            hudClimbMed,
            hudManeuverArrow,
            hudManeuverBg,
            hudManeuverInk,
            hudMetricAccent,
            hudTimerAccent,
            hudTimerRed,
            wearOk,
            wearOkTint,
            wearOverdue,
            wearOverdueTint,
            wearSoon,
            wearSoonTint,
            mapBridgeCasing,
            mapBridgeShadow,
            mapBuilding,
            mapBuildingHigh,
            mapBuildingLow,
            mapBuildingMid,
            mapBuildingOutline,
            mapBuildingShadow,
            mapContour,
            mapCorridorStroke,
            mapCycleway,
            mapFog,
            mapFogCloudMacro,
            mapFogCloudMidtoneBody,
            mapFogCloudRim,
            mapFogCloudShadedUnderbelly,
            mapFogCloudSunlitCrest,
            mapFogCloudWisp,
            mapFogFill,
            mapFogFrontier,
            mapFogFrontierBloom,
            mapForest,
            mapForestOutline,
            mapFrontierHalo,
            mapFrontierStroke,
            mapGrass,
            mapGround,
            mapLabelHalo,
            mapLabelPark,
            mapLabelPrimary,
            mapLabelSecondary,
            mapLabelTransit,
            mapLabelWater,
            mapLand,
            mapLanduseIndustrial,
            mapLanduseResidential,
            mapLightSun,
            mapPark,
            mapPath,
            mapPinBorder,
            mapPinFill,
            mapPinInk,
            mapPlannedRoute,
            mapPrivacyZone,
            mapRail,
            mapReliefContour,
            mapReliefHighlight,
            mapReliefShadow,
            mapReliefTerrace,
            mapReliefTintHigh,
            mapRoadCasing,
            mapRoadFill,
            mapRoadMajor,
            mapRoadMinor,
            mapRoadMinorCasing,
            mapRoadMotorway,
            mapRoadMotorwayCasing,
            mapRoadPrimary,
            mapRoadPrimaryCasing,
            mapRoadService,
            mapRouteCasing,
            mapRouteHighlight,
            mapRouteStroke,
            mapSand,
            mapSkyHorizonTop,
            mapTrack,
            mapTrackActive,
            mapWater,
            mapWaterDepthShadow,
            mapWaterShallowRim,
            mapWaterStroke
        ])
    }

    public static func == (lhs: TvColorRGBATokens, rhs: TvColorRGBATokens) -> Bool {
        lhs.storage === rhs.storage || lhs.storage.values == rhs.storage.values
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.values)
    }

    public var canvas: TvColorRGBA { surfaceCanvas }

    public var surfaceValues: [(name: String, value: TvColorRGBA)] {[
        ("surface/atlas-card", surfaceAtlasCard),
        ("surface/atlas-dock", surfaceAtlasDock),
        ("surface/base", surfaceBase),
        ("surface/canvas", surfaceCanvas),
        ("surface/card", surfaceCard),
        ("surface/dock", surfaceDock),
        ("surface/elevated", surfaceElevated),
        ("surface/hud-base", surfaceHudBase),
        ("surface/hud-card", surfaceHudCard),
        ("surface/inverse-pill", surfaceInversePill),
        ("surface/primary", surfacePrimary),
        ("surface/sunken", surfaceSunken),
    ]}
}

#if canImport(SwiftUI)
public struct TvColorTokens: Sendable, Equatable {
    public let raw: TvColorRGBATokens

    public init(raw: TvColorRGBATokens) {
        self.raw = raw
    }

    public var canvas: Color { raw.surfaceCanvas.color }
    public var surfaceAtlasCard: Color { raw.surfaceAtlasCard.color }
    public var surfaceAtlasDock: Color { raw.surfaceAtlasDock.color }
    public var surfaceBase: Color { raw.surfaceBase.color }
    public var surfaceCanvas: Color { raw.surfaceCanvas.color }
    public var surfaceCard: Color { raw.surfaceCard.color }
    public var surfaceDock: Color { raw.surfaceDock.color }
    public var surfaceElevated: Color { raw.surfaceElevated.color }
    public var surfaceGlass: Color { raw.surfaceGlass.color }
    public var surfaceGlassBorder: Color { raw.surfaceGlassBorder.color }
    public var surfaceGlassSpecular: Color { raw.surfaceGlassSpecular.color }
    public var surfaceGlassStroke: Color { raw.surfaceGlassStroke.color }
    public var surfaceHudBase: Color { raw.surfaceHudBase.color }
    public var surfaceHudCard: Color { raw.surfaceHudCard.color }
    public var surfaceInversePill: Color { raw.surfaceInversePill.color }
    public var surfacePrimary: Color { raw.surfacePrimary.color }
    public var surfaceScrim: Color { raw.surfaceScrim.color }
    public var surfaceSunken: Color { raw.surfaceSunken.color }
    public var borderAtlasSubtle: Color { raw.borderAtlasSubtle.color }
    public var borderControl: Color { raw.borderControl.color }
    public var borderFocus: Color { raw.borderFocus.color }
    public var borderSeparator: Color { raw.borderSeparator.color }
    public var borderStrong: Color { raw.borderStrong.color }
    public var borderSubtle: Color { raw.borderSubtle.color }
    public var inkDisabled: Color { raw.inkDisabled.color }
    public var inkInverse: Color { raw.inkInverse.color }
    public var inkMuted: Color { raw.inkMuted.color }
    public var inkOnAccent: Color { raw.inkOnAccent.color }
    public var inkPrimary: Color { raw.inkPrimary.color }
    public var inkSecondary: Color { raw.inkSecondary.color }
    public var inkTertiary: Color { raw.inkTertiary.color }
    public var accentAmber: Color { raw.accentAmber.color }
    public var accentAmberBorder: Color { raw.accentAmberBorder.color }
    public var accentAmberInk: Color { raw.accentAmberInk.color }
    public var accentAmberTint: Color { raw.accentAmberTint.color }
    public var accentCobaltTint: Color { raw.accentCobaltTint.color }
    public var accentCorridor: Color { raw.accentCorridor.color }
    public var accentFogFrontier: Color { raw.accentFogFrontier.color }
    public var accentFogGlow: Color { raw.accentFogGlow.color }
    public var accentPrimary: Color { raw.accentPrimary.color }
    public var accentPrimaryPressed: Color { raw.accentPrimaryPressed.color }
    public var accentPrimarySoft: Color { raw.accentPrimarySoft.color }
    public var accentPrimaryTint: Color { raw.accentPrimaryTint.color }
    public var accentRecordGreen: Color { raw.accentRecordGreen.color }
    public var accentRecordGreenTint: Color { raw.accentRecordGreenTint.color }
    public var accentRouteAlt: Color { raw.accentRouteAlt.color }
    public var accentRouteCasing: Color { raw.accentRouteCasing.color }
    public var accentRoutePrimary: Color { raw.accentRoutePrimary.color }
    public var accentSecondary: Color { raw.accentSecondary.color }
    public var accentSecondarySoft: Color { raw.accentSecondarySoft.color }
    public var accentTimerRed: Color { raw.accentTimerRed.color }
    public var accentTimerRedTint: Color { raw.accentTimerRedTint.color }
    public var statusDanger: Color { raw.statusDanger.color }
    public var statusDangerSoft: Color { raw.statusDangerSoft.color }
    public var statusOk: Color { raw.statusOk.color }
    public var statusOkSoft: Color { raw.statusOkSoft.color }
    public var statusWarn: Color { raw.statusWarn.color }
    public var statusWarnSoft: Color { raw.statusWarnSoft.color }
    public var hudClimbHigh: Color { raw.hudClimbHigh.color }
    public var hudClimbLow: Color { raw.hudClimbLow.color }
    public var hudClimbMed: Color { raw.hudClimbMed.color }
    public var hudManeuverArrow: Color { raw.hudManeuverArrow.color }
    public var hudManeuverBg: Color { raw.hudManeuverBg.color }
    public var hudManeuverInk: Color { raw.hudManeuverInk.color }
    public var hudMetricAccent: Color { raw.hudMetricAccent.color }
    public var hudTimerAccent: Color { raw.hudTimerAccent.color }
    public var hudTimerRed: Color { raw.hudTimerRed.color }
    public var wearOk: Color { raw.wearOk.color }
    public var wearOkTint: Color { raw.wearOkTint.color }
    public var wearOverdue: Color { raw.wearOverdue.color }
    public var wearOverdueTint: Color { raw.wearOverdueTint.color }
    public var wearSoon: Color { raw.wearSoon.color }
    public var wearSoonTint: Color { raw.wearSoonTint.color }
    public var mapBridgeCasing: Color { raw.mapBridgeCasing.color }
    public var mapBridgeShadow: Color { raw.mapBridgeShadow.color }
    public var mapBuilding: Color { raw.mapBuilding.color }
    public var mapBuildingHigh: Color { raw.mapBuildingHigh.color }
    public var mapBuildingLow: Color { raw.mapBuildingLow.color }
    public var mapBuildingMid: Color { raw.mapBuildingMid.color }
    public var mapBuildingOutline: Color { raw.mapBuildingOutline.color }
    public var mapBuildingShadow: Color { raw.mapBuildingShadow.color }
    public var mapContour: Color { raw.mapContour.color }
    public var mapCorridorStroke: Color { raw.mapCorridorStroke.color }
    public var mapCycleway: Color { raw.mapCycleway.color }
    public var mapFog: Color { raw.mapFog.color }
    public var mapFogCloudMacro: Color { raw.mapFogCloudMacro.color }
    public var mapFogCloudMidtoneBody: Color { raw.mapFogCloudMidtoneBody.color }
    public var mapFogCloudRim: Color { raw.mapFogCloudRim.color }
    public var mapFogCloudShadedUnderbelly: Color { raw.mapFogCloudShadedUnderbelly.color }
    public var mapFogCloudSunlitCrest: Color { raw.mapFogCloudSunlitCrest.color }
    public var mapFogCloudWisp: Color { raw.mapFogCloudWisp.color }
    public var mapFogFill: Color { raw.mapFogFill.color }
    public var mapFogFrontier: Color { raw.mapFogFrontier.color }
    public var mapFogFrontierBloom: Color { raw.mapFogFrontierBloom.color }
    public var mapForest: Color { raw.mapForest.color }
    public var mapForestOutline: Color { raw.mapForestOutline.color }
    public var mapFrontierHalo: Color { raw.mapFrontierHalo.color }
    public var mapFrontierStroke: Color { raw.mapFrontierStroke.color }
    public var mapGrass: Color { raw.mapGrass.color }
    public var mapGround: Color { raw.mapGround.color }
    public var mapLabelHalo: Color { raw.mapLabelHalo.color }
    public var mapLabelPark: Color { raw.mapLabelPark.color }
    public var mapLabelPrimary: Color { raw.mapLabelPrimary.color }
    public var mapLabelSecondary: Color { raw.mapLabelSecondary.color }
    public var mapLabelTransit: Color { raw.mapLabelTransit.color }
    public var mapLabelWater: Color { raw.mapLabelWater.color }
    public var mapLand: Color { raw.mapLand.color }
    public var mapLanduseIndustrial: Color { raw.mapLanduseIndustrial.color }
    public var mapLanduseResidential: Color { raw.mapLanduseResidential.color }
    public var mapLightSun: Color { raw.mapLightSun.color }
    public var mapPark: Color { raw.mapPark.color }
    public var mapPath: Color { raw.mapPath.color }
    public var mapPinBorder: Color { raw.mapPinBorder.color }
    public var mapPinFill: Color { raw.mapPinFill.color }
    public var mapPinInk: Color { raw.mapPinInk.color }
    public var mapPlannedRoute: Color { raw.mapPlannedRoute.color }
    public var mapPrivacyZone: Color { raw.mapPrivacyZone.color }
    public var mapRail: Color { raw.mapRail.color }
    public var mapReliefContour: Color { raw.mapReliefContour.color }
    public var mapReliefHighlight: Color { raw.mapReliefHighlight.color }
    public var mapReliefShadow: Color { raw.mapReliefShadow.color }
    public var mapReliefTerrace: Color { raw.mapReliefTerrace.color }
    public var mapReliefTintHigh: Color { raw.mapReliefTintHigh.color }
    public var mapRoadCasing: Color { raw.mapRoadCasing.color }
    public var mapRoadFill: Color { raw.mapRoadFill.color }
    public var mapRoadMajor: Color { raw.mapRoadMajor.color }
    public var mapRoadMinor: Color { raw.mapRoadMinor.color }
    public var mapRoadMinorCasing: Color { raw.mapRoadMinorCasing.color }
    public var mapRoadMotorway: Color { raw.mapRoadMotorway.color }
    public var mapRoadMotorwayCasing: Color { raw.mapRoadMotorwayCasing.color }
    public var mapRoadPrimary: Color { raw.mapRoadPrimary.color }
    public var mapRoadPrimaryCasing: Color { raw.mapRoadPrimaryCasing.color }
    public var mapRoadService: Color { raw.mapRoadService.color }
    public var mapRouteCasing: Color { raw.mapRouteCasing.color }
    public var mapRouteHighlight: Color { raw.mapRouteHighlight.color }
    public var mapRouteStroke: Color { raw.mapRouteStroke.color }
    public var mapSand: Color { raw.mapSand.color }
    public var mapSkyHorizonTop: Color { raw.mapSkyHorizonTop.color }
    public var mapTrack: Color { raw.mapTrack.color }
    public var mapTrackActive: Color { raw.mapTrackActive.color }
    public var mapWater: Color { raw.mapWater.color }
    public var mapWaterDepthShadow: Color { raw.mapWaterDepthShadow.color }
    public var mapWaterShallowRim: Color { raw.mapWaterShallowRim.color }
    public var mapWaterStroke: Color { raw.mapWaterStroke.color }
}
#endif

public struct TvMetricTokens: Sendable, Equatable, Hashable {
    private final class Storage: Sendable {
        let cartographyBuildingMaxHeightM: Double
        let cartographyCloudAmphitheaterInsetMacroM: Double
        let cartographyCloudAmphitheaterInsetUpperM: Double
        let cartographyCloudCanopySaturationH: Double
        let cartographyCloudClearingSoftness: Double
        let cartographyCloudClearingThreshold: Double
        let cartographyCloudCollar3dOpacityRatio: Double
        let cartographyCloudCoverageBias: Double
        let cartographyCloudCrownHeightThreshold: Double
        let cartographyCloudCrownOpacity: Double
        let cartographyCloudDeckBaseHeightM: Double
        let cartographyCloudDeckThicknessM: Double
        let cartographyCloudLightingGain: Double
        let cartographyCloudParallaxLayers: Int
        let cartographyCloudPuffContrast: Double
        let cartographyCloudPuffRadiusScale: Double
        let cartographyCloudShadowOffsetCells: Double
        let cartographyCloudShadowOpacityScale: Double
        let cartographyCloudTroughAlphaFloor: Double
        let cartographyCloudUnderbellyStrength: Double
        let cartographyFrontierMiterLimit: Double
        let cartographyFrontierWidthSunlightZ10: TvDimension
        let cartographyFrontierWidthSunlightZ17: TvDimension
        let cartographyFrontierWidthZ10: TvDimension
        let cartographyFrontierWidthZ12: TvDimension
        let cartographyFrontierWidthZ14: TvDimension
        let cartographyFrontierWidthZ15: TvDimension
        let cartographyFrontierWidthZ17: TvDimension
        let cartographyHexFacetMinZoom: Double
        let cartographyHexFacetOpacity: Double
        let cartographyHexFacetWidthMax: TvDimension
        let cartographyHexFacetWidthMin: TvDimension
        let cartographyRouteXrayOpacity: Double
        let radiusBadgeSm: TvDimension
        let radiusButtonLg: TvDimension
        let radiusButtonMd: TvDimension
        let radiusCard: TvDimension
        let radiusChip: TvDimension
        let radiusDock: TvDimension
        let radiusDockPill: TvDimension
        let radiusInnerCard: TvDimension
        let radiusLg: TvDimension
        let radiusMd: TvDimension
        let radiusPill: TvDimension
        let radiusSheet: TvDimension
        let radiusSm: TvDimension
        let radiusXl: TvDimension
        let safeAreaBottom: TvDimension
        let safeAreaSide: TvDimension
        let safeAreaTop: TvDimension
        let space1: TvDimension
        let space2: TvDimension
        let space3: TvDimension
        let space4: TvDimension
        let space5: TvDimension
        let space6: TvDimension
        let space8: TvDimension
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
            cartographyBuildingMaxHeightM: Double,
            cartographyCloudAmphitheaterInsetMacroM: Double,
            cartographyCloudAmphitheaterInsetUpperM: Double,
            cartographyCloudCanopySaturationH: Double,
            cartographyCloudClearingSoftness: Double,
            cartographyCloudClearingThreshold: Double,
            cartographyCloudCollar3dOpacityRatio: Double,
            cartographyCloudCoverageBias: Double,
            cartographyCloudCrownHeightThreshold: Double,
            cartographyCloudCrownOpacity: Double,
            cartographyCloudDeckBaseHeightM: Double,
            cartographyCloudDeckThicknessM: Double,
            cartographyCloudLightingGain: Double,
            cartographyCloudParallaxLayers: Int,
            cartographyCloudPuffContrast: Double,
            cartographyCloudPuffRadiusScale: Double,
            cartographyCloudShadowOffsetCells: Double,
            cartographyCloudShadowOpacityScale: Double,
            cartographyCloudTroughAlphaFloor: Double,
            cartographyCloudUnderbellyStrength: Double,
            cartographyFrontierMiterLimit: Double,
            cartographyFrontierWidthSunlightZ10: TvDimension,
            cartographyFrontierWidthSunlightZ17: TvDimension,
            cartographyFrontierWidthZ10: TvDimension,
            cartographyFrontierWidthZ12: TvDimension,
            cartographyFrontierWidthZ14: TvDimension,
            cartographyFrontierWidthZ15: TvDimension,
            cartographyFrontierWidthZ17: TvDimension,
            cartographyHexFacetMinZoom: Double,
            cartographyHexFacetOpacity: Double,
            cartographyHexFacetWidthMax: TvDimension,
            cartographyHexFacetWidthMin: TvDimension,
            cartographyRouteXrayOpacity: Double,
            radiusBadgeSm: TvDimension,
            radiusButtonLg: TvDimension,
            radiusButtonMd: TvDimension,
            radiusCard: TvDimension,
            radiusChip: TvDimension,
            radiusDock: TvDimension,
            radiusDockPill: TvDimension,
            radiusInnerCard: TvDimension,
            radiusLg: TvDimension,
            radiusMd: TvDimension,
            radiusPill: TvDimension,
            radiusSheet: TvDimension,
            radiusSm: TvDimension,
            radiusXl: TvDimension,
            safeAreaBottom: TvDimension,
            safeAreaSide: TvDimension,
            safeAreaTop: TvDimension,
            space1: TvDimension,
            space2: TvDimension,
            space3: TvDimension,
            space4: TvDimension,
            space5: TvDimension,
            space6: TvDimension,
            space8: TvDimension,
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
            self.cartographyBuildingMaxHeightM = cartographyBuildingMaxHeightM
            self.cartographyCloudAmphitheaterInsetMacroM = cartographyCloudAmphitheaterInsetMacroM
            self.cartographyCloudAmphitheaterInsetUpperM = cartographyCloudAmphitheaterInsetUpperM
            self.cartographyCloudCanopySaturationH = cartographyCloudCanopySaturationH
            self.cartographyCloudClearingSoftness = cartographyCloudClearingSoftness
            self.cartographyCloudClearingThreshold = cartographyCloudClearingThreshold
            self.cartographyCloudCollar3dOpacityRatio = cartographyCloudCollar3dOpacityRatio
            self.cartographyCloudCoverageBias = cartographyCloudCoverageBias
            self.cartographyCloudCrownHeightThreshold = cartographyCloudCrownHeightThreshold
            self.cartographyCloudCrownOpacity = cartographyCloudCrownOpacity
            self.cartographyCloudDeckBaseHeightM = cartographyCloudDeckBaseHeightM
            self.cartographyCloudDeckThicknessM = cartographyCloudDeckThicknessM
            self.cartographyCloudLightingGain = cartographyCloudLightingGain
            self.cartographyCloudParallaxLayers = cartographyCloudParallaxLayers
            self.cartographyCloudPuffContrast = cartographyCloudPuffContrast
            self.cartographyCloudPuffRadiusScale = cartographyCloudPuffRadiusScale
            self.cartographyCloudShadowOffsetCells = cartographyCloudShadowOffsetCells
            self.cartographyCloudShadowOpacityScale = cartographyCloudShadowOpacityScale
            self.cartographyCloudTroughAlphaFloor = cartographyCloudTroughAlphaFloor
            self.cartographyCloudUnderbellyStrength = cartographyCloudUnderbellyStrength
            self.cartographyFrontierMiterLimit = cartographyFrontierMiterLimit
            self.cartographyFrontierWidthSunlightZ10 = cartographyFrontierWidthSunlightZ10
            self.cartographyFrontierWidthSunlightZ17 = cartographyFrontierWidthSunlightZ17
            self.cartographyFrontierWidthZ10 = cartographyFrontierWidthZ10
            self.cartographyFrontierWidthZ12 = cartographyFrontierWidthZ12
            self.cartographyFrontierWidthZ14 = cartographyFrontierWidthZ14
            self.cartographyFrontierWidthZ15 = cartographyFrontierWidthZ15
            self.cartographyFrontierWidthZ17 = cartographyFrontierWidthZ17
            self.cartographyHexFacetMinZoom = cartographyHexFacetMinZoom
            self.cartographyHexFacetOpacity = cartographyHexFacetOpacity
            self.cartographyHexFacetWidthMax = cartographyHexFacetWidthMax
            self.cartographyHexFacetWidthMin = cartographyHexFacetWidthMin
            self.cartographyRouteXrayOpacity = cartographyRouteXrayOpacity
            self.radiusBadgeSm = radiusBadgeSm
            self.radiusButtonLg = radiusButtonLg
            self.radiusButtonMd = radiusButtonMd
            self.radiusCard = radiusCard
            self.radiusChip = radiusChip
            self.radiusDock = radiusDock
            self.radiusDockPill = radiusDockPill
            self.radiusInnerCard = radiusInnerCard
            self.radiusLg = radiusLg
            self.radiusMd = radiusMd
            self.radiusPill = radiusPill
            self.radiusSheet = radiusSheet
            self.radiusSm = radiusSm
            self.radiusXl = radiusXl
            self.safeAreaBottom = safeAreaBottom
            self.safeAreaSide = safeAreaSide
            self.safeAreaTop = safeAreaTop
            self.space1 = space1
            self.space2 = space2
            self.space3 = space3
            self.space4 = space4
            self.space5 = space5
            self.space6 = space6
            self.space8 = space8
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

    public var cartographyBuildingMaxHeightM: Double { storage.cartographyBuildingMaxHeightM }
    public var cartographyCloudAmphitheaterInsetMacroM: Double { storage.cartographyCloudAmphitheaterInsetMacroM }
    public var cartographyCloudAmphitheaterInsetUpperM: Double { storage.cartographyCloudAmphitheaterInsetUpperM }
    public var cartographyCloudCanopySaturationH: Double { storage.cartographyCloudCanopySaturationH }
    public var cartographyCloudClearingSoftness: Double { storage.cartographyCloudClearingSoftness }
    public var cartographyCloudClearingThreshold: Double { storage.cartographyCloudClearingThreshold }
    public var cartographyCloudCollar3dOpacityRatio: Double { storage.cartographyCloudCollar3dOpacityRatio }
    public var cartographyCloudCoverageBias: Double { storage.cartographyCloudCoverageBias }
    public var cartographyCloudCrownHeightThreshold: Double { storage.cartographyCloudCrownHeightThreshold }
    public var cartographyCloudCrownOpacity: Double { storage.cartographyCloudCrownOpacity }
    public var cartographyCloudDeckBaseHeightM: Double { storage.cartographyCloudDeckBaseHeightM }
    public var cartographyCloudDeckThicknessM: Double { storage.cartographyCloudDeckThicknessM }
    public var cartographyCloudLightingGain: Double { storage.cartographyCloudLightingGain }
    public var cartographyCloudParallaxLayers: Int { storage.cartographyCloudParallaxLayers }
    public var cartographyCloudPuffContrast: Double { storage.cartographyCloudPuffContrast }
    public var cartographyCloudPuffRadiusScale: Double { storage.cartographyCloudPuffRadiusScale }
    public var cartographyCloudShadowOffsetCells: Double { storage.cartographyCloudShadowOffsetCells }
    public var cartographyCloudShadowOpacityScale: Double { storage.cartographyCloudShadowOpacityScale }
    public var cartographyCloudTroughAlphaFloor: Double { storage.cartographyCloudTroughAlphaFloor }
    public var cartographyCloudUnderbellyStrength: Double { storage.cartographyCloudUnderbellyStrength }
    public var cartographyFrontierMiterLimit: Double { storage.cartographyFrontierMiterLimit }
    public var cartographyFrontierWidthSunlightZ10: TvDimension { storage.cartographyFrontierWidthSunlightZ10 }
    public var cartographyFrontierWidthSunlightZ17: TvDimension { storage.cartographyFrontierWidthSunlightZ17 }
    public var cartographyFrontierWidthZ10: TvDimension { storage.cartographyFrontierWidthZ10 }
    public var cartographyFrontierWidthZ12: TvDimension { storage.cartographyFrontierWidthZ12 }
    public var cartographyFrontierWidthZ14: TvDimension { storage.cartographyFrontierWidthZ14 }
    public var cartographyFrontierWidthZ15: TvDimension { storage.cartographyFrontierWidthZ15 }
    public var cartographyFrontierWidthZ17: TvDimension { storage.cartographyFrontierWidthZ17 }
    public var cartographyHexFacetMinZoom: Double { storage.cartographyHexFacetMinZoom }
    public var cartographyHexFacetOpacity: Double { storage.cartographyHexFacetOpacity }
    public var cartographyHexFacetWidthMax: TvDimension { storage.cartographyHexFacetWidthMax }
    public var cartographyHexFacetWidthMin: TvDimension { storage.cartographyHexFacetWidthMin }
    public var cartographyRouteXrayOpacity: Double { storage.cartographyRouteXrayOpacity }
    public var radiusBadgeSm: TvDimension { storage.radiusBadgeSm }
    public var radiusButtonLg: TvDimension { storage.radiusButtonLg }
    public var radiusButtonMd: TvDimension { storage.radiusButtonMd }
    public var radiusCard: TvDimension { storage.radiusCard }
    public var radiusChip: TvDimension { storage.radiusChip }
    public var radiusDock: TvDimension { storage.radiusDock }
    public var radiusDockPill: TvDimension { storage.radiusDockPill }
    public var radiusInnerCard: TvDimension { storage.radiusInnerCard }
    public var radiusLg: TvDimension { storage.radiusLg }
    public var radiusMd: TvDimension { storage.radiusMd }
    public var radiusPill: TvDimension { storage.radiusPill }
    public var radiusSheet: TvDimension { storage.radiusSheet }
    public var radiusSm: TvDimension { storage.radiusSm }
    public var radiusXl: TvDimension { storage.radiusXl }
    public var safeAreaBottom: TvDimension { storage.safeAreaBottom }
    public var safeAreaSide: TvDimension { storage.safeAreaSide }
    public var safeAreaTop: TvDimension { storage.safeAreaTop }
    public var space1: TvDimension { storage.space1 }
    public var space2: TvDimension { storage.space2 }
    public var space3: TvDimension { storage.space3 }
    public var space4: TvDimension { storage.space4 }
    public var space5: TvDimension { storage.space5 }
    public var space6: TvDimension { storage.space6 }
    public var space8: TvDimension { storage.space8 }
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
        cartographyBuildingMaxHeightM: Double,
        cartographyCloudAmphitheaterInsetMacroM: Double,
        cartographyCloudAmphitheaterInsetUpperM: Double,
        cartographyCloudCanopySaturationH: Double,
        cartographyCloudClearingSoftness: Double,
        cartographyCloudClearingThreshold: Double,
        cartographyCloudCollar3dOpacityRatio: Double,
        cartographyCloudCoverageBias: Double,
        cartographyCloudCrownHeightThreshold: Double,
        cartographyCloudCrownOpacity: Double,
        cartographyCloudDeckBaseHeightM: Double,
        cartographyCloudDeckThicknessM: Double,
        cartographyCloudLightingGain: Double,
        cartographyCloudParallaxLayers: Int,
        cartographyCloudPuffContrast: Double,
        cartographyCloudPuffRadiusScale: Double,
        cartographyCloudShadowOffsetCells: Double,
        cartographyCloudShadowOpacityScale: Double,
        cartographyCloudTroughAlphaFloor: Double,
        cartographyCloudUnderbellyStrength: Double,
        cartographyFrontierMiterLimit: Double,
        cartographyFrontierWidthSunlightZ10: TvDimension,
        cartographyFrontierWidthSunlightZ17: TvDimension,
        cartographyFrontierWidthZ10: TvDimension,
        cartographyFrontierWidthZ12: TvDimension,
        cartographyFrontierWidthZ14: TvDimension,
        cartographyFrontierWidthZ15: TvDimension,
        cartographyFrontierWidthZ17: TvDimension,
        cartographyHexFacetMinZoom: Double,
        cartographyHexFacetOpacity: Double,
        cartographyHexFacetWidthMax: TvDimension,
        cartographyHexFacetWidthMin: TvDimension,
        cartographyRouteXrayOpacity: Double,
        radiusBadgeSm: TvDimension,
        radiusButtonLg: TvDimension,
        radiusButtonMd: TvDimension,
        radiusCard: TvDimension,
        radiusChip: TvDimension,
        radiusDock: TvDimension,
        radiusDockPill: TvDimension,
        radiusInnerCard: TvDimension,
        radiusLg: TvDimension,
        radiusMd: TvDimension,
        radiusPill: TvDimension,
        radiusSheet: TvDimension,
        radiusSm: TvDimension,
        radiusXl: TvDimension,
        safeAreaBottom: TvDimension,
        safeAreaSide: TvDimension,
        safeAreaTop: TvDimension,
        space1: TvDimension,
        space2: TvDimension,
        space3: TvDimension,
        space4: TvDimension,
        space5: TvDimension,
        space6: TvDimension,
        space8: TvDimension,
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
            cartographyBuildingMaxHeightM: cartographyBuildingMaxHeightM,
            cartographyCloudAmphitheaterInsetMacroM: cartographyCloudAmphitheaterInsetMacroM,
            cartographyCloudAmphitheaterInsetUpperM: cartographyCloudAmphitheaterInsetUpperM,
            cartographyCloudCanopySaturationH: cartographyCloudCanopySaturationH,
            cartographyCloudClearingSoftness: cartographyCloudClearingSoftness,
            cartographyCloudClearingThreshold: cartographyCloudClearingThreshold,
            cartographyCloudCollar3dOpacityRatio: cartographyCloudCollar3dOpacityRatio,
            cartographyCloudCoverageBias: cartographyCloudCoverageBias,
            cartographyCloudCrownHeightThreshold: cartographyCloudCrownHeightThreshold,
            cartographyCloudCrownOpacity: cartographyCloudCrownOpacity,
            cartographyCloudDeckBaseHeightM: cartographyCloudDeckBaseHeightM,
            cartographyCloudDeckThicknessM: cartographyCloudDeckThicknessM,
            cartographyCloudLightingGain: cartographyCloudLightingGain,
            cartographyCloudParallaxLayers: cartographyCloudParallaxLayers,
            cartographyCloudPuffContrast: cartographyCloudPuffContrast,
            cartographyCloudPuffRadiusScale: cartographyCloudPuffRadiusScale,
            cartographyCloudShadowOffsetCells: cartographyCloudShadowOffsetCells,
            cartographyCloudShadowOpacityScale: cartographyCloudShadowOpacityScale,
            cartographyCloudTroughAlphaFloor: cartographyCloudTroughAlphaFloor,
            cartographyCloudUnderbellyStrength: cartographyCloudUnderbellyStrength,
            cartographyFrontierMiterLimit: cartographyFrontierMiterLimit,
            cartographyFrontierWidthSunlightZ10: cartographyFrontierWidthSunlightZ10,
            cartographyFrontierWidthSunlightZ17: cartographyFrontierWidthSunlightZ17,
            cartographyFrontierWidthZ10: cartographyFrontierWidthZ10,
            cartographyFrontierWidthZ12: cartographyFrontierWidthZ12,
            cartographyFrontierWidthZ14: cartographyFrontierWidthZ14,
            cartographyFrontierWidthZ15: cartographyFrontierWidthZ15,
            cartographyFrontierWidthZ17: cartographyFrontierWidthZ17,
            cartographyHexFacetMinZoom: cartographyHexFacetMinZoom,
            cartographyHexFacetOpacity: cartographyHexFacetOpacity,
            cartographyHexFacetWidthMax: cartographyHexFacetWidthMax,
            cartographyHexFacetWidthMin: cartographyHexFacetWidthMin,
            cartographyRouteXrayOpacity: cartographyRouteXrayOpacity,
            radiusBadgeSm: radiusBadgeSm,
            radiusButtonLg: radiusButtonLg,
            radiusButtonMd: radiusButtonMd,
            radiusCard: radiusCard,
            radiusChip: radiusChip,
            radiusDock: radiusDock,
            radiusDockPill: radiusDockPill,
            radiusInnerCard: radiusInnerCard,
            radiusLg: radiusLg,
            radiusMd: radiusMd,
            radiusPill: radiusPill,
            radiusSheet: radiusSheet,
            radiusSm: radiusSm,
            radiusXl: radiusXl,
            safeAreaBottom: safeAreaBottom,
            safeAreaSide: safeAreaSide,
            safeAreaTop: safeAreaTop,
            space1: space1,
            space2: space2,
            space3: space3,
            space4: space4,
            space5: space5,
            space6: space6,
            space8: space8,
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
        if lhs.storage.cartographyBuildingMaxHeightM != rhs.storage.cartographyBuildingMaxHeightM { return false }
        if lhs.storage.cartographyCloudAmphitheaterInsetMacroM != rhs.storage.cartographyCloudAmphitheaterInsetMacroM { return false }
        if lhs.storage.cartographyCloudAmphitheaterInsetUpperM != rhs.storage.cartographyCloudAmphitheaterInsetUpperM { return false }
        if lhs.storage.cartographyCloudCanopySaturationH != rhs.storage.cartographyCloudCanopySaturationH { return false }
        if lhs.storage.cartographyCloudClearingSoftness != rhs.storage.cartographyCloudClearingSoftness { return false }
        if lhs.storage.cartographyCloudClearingThreshold != rhs.storage.cartographyCloudClearingThreshold { return false }
        if lhs.storage.cartographyCloudCollar3dOpacityRatio != rhs.storage.cartographyCloudCollar3dOpacityRatio { return false }
        if lhs.storage.cartographyCloudCoverageBias != rhs.storage.cartographyCloudCoverageBias { return false }
        if lhs.storage.cartographyCloudCrownHeightThreshold != rhs.storage.cartographyCloudCrownHeightThreshold { return false }
        if lhs.storage.cartographyCloudCrownOpacity != rhs.storage.cartographyCloudCrownOpacity { return false }
        if lhs.storage.cartographyCloudDeckBaseHeightM != rhs.storage.cartographyCloudDeckBaseHeightM { return false }
        if lhs.storage.cartographyCloudDeckThicknessM != rhs.storage.cartographyCloudDeckThicknessM { return false }
        if lhs.storage.cartographyCloudLightingGain != rhs.storage.cartographyCloudLightingGain { return false }
        if lhs.storage.cartographyCloudParallaxLayers != rhs.storage.cartographyCloudParallaxLayers { return false }
        if lhs.storage.cartographyCloudPuffContrast != rhs.storage.cartographyCloudPuffContrast { return false }
        if lhs.storage.cartographyCloudPuffRadiusScale != rhs.storage.cartographyCloudPuffRadiusScale { return false }
        if lhs.storage.cartographyCloudShadowOffsetCells != rhs.storage.cartographyCloudShadowOffsetCells { return false }
        if lhs.storage.cartographyCloudShadowOpacityScale != rhs.storage.cartographyCloudShadowOpacityScale { return false }
        if lhs.storage.cartographyCloudTroughAlphaFloor != rhs.storage.cartographyCloudTroughAlphaFloor { return false }
        if lhs.storage.cartographyCloudUnderbellyStrength != rhs.storage.cartographyCloudUnderbellyStrength { return false }
        if lhs.storage.cartographyFrontierMiterLimit != rhs.storage.cartographyFrontierMiterLimit { return false }
        if lhs.storage.cartographyFrontierWidthSunlightZ10 != rhs.storage.cartographyFrontierWidthSunlightZ10 { return false }
        if lhs.storage.cartographyFrontierWidthSunlightZ17 != rhs.storage.cartographyFrontierWidthSunlightZ17 { return false }
        if lhs.storage.cartographyFrontierWidthZ10 != rhs.storage.cartographyFrontierWidthZ10 { return false }
        if lhs.storage.cartographyFrontierWidthZ12 != rhs.storage.cartographyFrontierWidthZ12 { return false }
        if lhs.storage.cartographyFrontierWidthZ14 != rhs.storage.cartographyFrontierWidthZ14 { return false }
        if lhs.storage.cartographyFrontierWidthZ15 != rhs.storage.cartographyFrontierWidthZ15 { return false }
        if lhs.storage.cartographyFrontierWidthZ17 != rhs.storage.cartographyFrontierWidthZ17 { return false }
        if lhs.storage.cartographyHexFacetMinZoom != rhs.storage.cartographyHexFacetMinZoom { return false }
        if lhs.storage.cartographyHexFacetOpacity != rhs.storage.cartographyHexFacetOpacity { return false }
        if lhs.storage.cartographyHexFacetWidthMax != rhs.storage.cartographyHexFacetWidthMax { return false }
        if lhs.storage.cartographyHexFacetWidthMin != rhs.storage.cartographyHexFacetWidthMin { return false }
        if lhs.storage.cartographyRouteXrayOpacity != rhs.storage.cartographyRouteXrayOpacity { return false }
        if lhs.storage.radiusBadgeSm != rhs.storage.radiusBadgeSm { return false }
        if lhs.storage.radiusButtonLg != rhs.storage.radiusButtonLg { return false }
        if lhs.storage.radiusButtonMd != rhs.storage.radiusButtonMd { return false }
        if lhs.storage.radiusCard != rhs.storage.radiusCard { return false }
        if lhs.storage.radiusChip != rhs.storage.radiusChip { return false }
        if lhs.storage.radiusDock != rhs.storage.radiusDock { return false }
        if lhs.storage.radiusDockPill != rhs.storage.radiusDockPill { return false }
        if lhs.storage.radiusInnerCard != rhs.storage.radiusInnerCard { return false }
        if lhs.storage.radiusLg != rhs.storage.radiusLg { return false }
        if lhs.storage.radiusMd != rhs.storage.radiusMd { return false }
        if lhs.storage.radiusPill != rhs.storage.radiusPill { return false }
        if lhs.storage.radiusSheet != rhs.storage.radiusSheet { return false }
        if lhs.storage.radiusSm != rhs.storage.radiusSm { return false }
        if lhs.storage.radiusXl != rhs.storage.radiusXl { return false }
        if lhs.storage.safeAreaBottom != rhs.storage.safeAreaBottom { return false }
        if lhs.storage.safeAreaSide != rhs.storage.safeAreaSide { return false }
        if lhs.storage.safeAreaTop != rhs.storage.safeAreaTop { return false }
        if lhs.storage.space1 != rhs.storage.space1 { return false }
        if lhs.storage.space2 != rhs.storage.space2 { return false }
        if lhs.storage.space3 != rhs.storage.space3 { return false }
        if lhs.storage.space4 != rhs.storage.space4 { return false }
        if lhs.storage.space5 != rhs.storage.space5 { return false }
        if lhs.storage.space6 != rhs.storage.space6 { return false }
        if lhs.storage.space8 != rhs.storage.space8 { return false }
        if lhs.storage.spacing2xl != rhs.storage.spacing2xl { return false }
        if lhs.storage.spacing3xl != rhs.storage.spacing3xl { return false }
        if lhs.storage.spacingLg != rhs.storage.spacingLg { return false }
        if lhs.storage.spacingMd != rhs.storage.spacingMd { return false }
        if lhs.storage.spacingSm != rhs.storage.spacingSm { return false }
        if lhs.storage.spacingXl != rhs.storage.spacingXl { return false }
        if lhs.storage.spacingXs != rhs.storage.spacingXs { return false }
        if lhs.storage.touchHudPrimary != rhs.storage.touchHudPrimary { return false }
        if lhs.storage.touchHudSecondary != rhs.storage.touchHudSecondary { return false }
        if lhs.storage.touchMin != rhs.storage.touchMin { return false }
        return true
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.cartographyBuildingMaxHeightM)
        hasher.combine(storage.cartographyCloudAmphitheaterInsetMacroM)
        hasher.combine(storage.cartographyCloudAmphitheaterInsetUpperM)
        hasher.combine(storage.cartographyCloudCanopySaturationH)
        hasher.combine(storage.cartographyCloudClearingSoftness)
        hasher.combine(storage.cartographyCloudClearingThreshold)
        hasher.combine(storage.cartographyCloudCollar3dOpacityRatio)
        hasher.combine(storage.cartographyCloudCoverageBias)
        hasher.combine(storage.cartographyCloudCrownHeightThreshold)
        hasher.combine(storage.cartographyCloudCrownOpacity)
        hasher.combine(storage.cartographyCloudDeckBaseHeightM)
        hasher.combine(storage.cartographyCloudDeckThicknessM)
        hasher.combine(storage.cartographyCloudLightingGain)
        hasher.combine(storage.cartographyCloudParallaxLayers)
        hasher.combine(storage.cartographyCloudPuffContrast)
        hasher.combine(storage.cartographyCloudPuffRadiusScale)
        hasher.combine(storage.cartographyCloudShadowOffsetCells)
        hasher.combine(storage.cartographyCloudShadowOpacityScale)
        hasher.combine(storage.cartographyCloudTroughAlphaFloor)
        hasher.combine(storage.cartographyCloudUnderbellyStrength)
        hasher.combine(storage.cartographyFrontierMiterLimit)
        hasher.combine(storage.cartographyFrontierWidthSunlightZ10)
        hasher.combine(storage.cartographyFrontierWidthSunlightZ17)
        hasher.combine(storage.cartographyFrontierWidthZ10)
        hasher.combine(storage.cartographyFrontierWidthZ12)
        hasher.combine(storage.cartographyFrontierWidthZ14)
        hasher.combine(storage.cartographyFrontierWidthZ15)
        hasher.combine(storage.cartographyFrontierWidthZ17)
        hasher.combine(storage.cartographyHexFacetMinZoom)
        hasher.combine(storage.cartographyHexFacetOpacity)
        hasher.combine(storage.cartographyHexFacetWidthMax)
        hasher.combine(storage.cartographyHexFacetWidthMin)
        hasher.combine(storage.cartographyRouteXrayOpacity)
        hasher.combine(storage.radiusBadgeSm)
        hasher.combine(storage.radiusButtonLg)
        hasher.combine(storage.radiusButtonMd)
        hasher.combine(storage.radiusCard)
        hasher.combine(storage.radiusChip)
        hasher.combine(storage.radiusDock)
        hasher.combine(storage.radiusDockPill)
        hasher.combine(storage.radiusInnerCard)
        hasher.combine(storage.radiusLg)
        hasher.combine(storage.radiusMd)
        hasher.combine(storage.radiusPill)
        hasher.combine(storage.radiusSheet)
        hasher.combine(storage.radiusSm)
        hasher.combine(storage.radiusXl)
        hasher.combine(storage.safeAreaBottom)
        hasher.combine(storage.safeAreaSide)
        hasher.combine(storage.safeAreaTop)
        hasher.combine(storage.space1)
        hasher.combine(storage.space2)
        hasher.combine(storage.space3)
        hasher.combine(storage.space4)
        hasher.combine(storage.space5)
        hasher.combine(storage.space6)
        hasher.combine(storage.space8)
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
        cartographyBuildingMaxHeightM: 54.0,
        cartographyCloudAmphitheaterInsetMacroM: 68.0,
        cartographyCloudAmphitheaterInsetUpperM: 96.0,
        cartographyCloudCanopySaturationH: 0.78,
        cartographyCloudClearingSoftness: 0.3,
        cartographyCloudClearingThreshold: 0.34,
        cartographyCloudCollar3dOpacityRatio: 0.25,
        cartographyCloudCoverageBias: 0.022,
        cartographyCloudCrownHeightThreshold: 0.74,
        cartographyCloudCrownOpacity: 0.9,
        cartographyCloudDeckBaseHeightM: 58.0,
        cartographyCloudDeckThicknessM: 24.0,
        cartographyCloudLightingGain: 1.12,
        cartographyCloudParallaxLayers: 3,
        cartographyCloudPuffContrast: 1.08,
        cartographyCloudPuffRadiusScale: 1.03,
        cartographyCloudShadowOffsetCells: 3.5,
        cartographyCloudShadowOpacityScale: 1.35,
        cartographyCloudTroughAlphaFloor: 0.22,
        cartographyCloudUnderbellyStrength: 1.12,
        cartographyFrontierMiterLimit: 2.05,
        cartographyFrontierWidthSunlightZ10: 1.35,
        cartographyFrontierWidthSunlightZ17: 1.75,
        cartographyFrontierWidthZ10: 0.7,
        cartographyFrontierWidthZ12: 0.9,
        cartographyFrontierWidthZ14: 1.1,
        cartographyFrontierWidthZ15: 1.25,
        cartographyFrontierWidthZ17: 1.4,
        cartographyHexFacetMinZoom: 13.5,
        cartographyHexFacetOpacity: 0.075,
        cartographyHexFacetWidthMax: 0.5,
        cartographyHexFacetWidthMin: 0.38,
        cartographyRouteXrayOpacity: 0.38,
        radiusBadgeSm: 8.0,
        radiusButtonLg: 16.0,
        radiusButtonMd: 12.0,
        radiusCard: 22.0,
        radiusChip: 12.0,
        radiusDock: 28.0,
        radiusDockPill: 24.0,
        radiusInnerCard: 16.0,
        radiusLg: 16.0,
        radiusMd: 12.0,
        radiusPill: 999.0,
        radiusSheet: 32.0,
        radiusSm: 8.0,
        radiusXl: 24.0,
        safeAreaBottom: 34.0,
        safeAreaSide: 20.0,
        safeAreaTop: 59.0,
        space1: 4.0,
        space2: 8.0,
        space3: 12.0,
        space4: 16.0,
        space5: 20.0,
        space6: 24.0,
        space8: 32.0,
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
        let hudSpeedHero: TvTextStyleToken
        let hudManeuverDistance: TvTextStyleToken
        let titleLarge: TvTextStyleToken
        let titleScreen: TvTextStyleToken
        let sectionTitle: TvTextStyleToken
        let bodyPrimary: TvTextStyleToken
        let buttonLabel: TvTextStyleToken
        let bodySecondary: TvTextStyleToken
        let metricLarge: TvTextStyleToken
        let metricInline: TvTextStyleToken
        let captionMetric: TvTextStyleToken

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
            displayHudSpeed: TvTextStyleToken,
            hudSpeedHero: TvTextStyleToken,
            hudManeuverDistance: TvTextStyleToken,
            titleLarge: TvTextStyleToken,
            titleScreen: TvTextStyleToken,
            sectionTitle: TvTextStyleToken,
            bodyPrimary: TvTextStyleToken,
            buttonLabel: TvTextStyleToken,
            bodySecondary: TvTextStyleToken,
            metricLarge: TvTextStyleToken,
            metricInline: TvTextStyleToken,
            captionMetric: TvTextStyleToken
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
            self.hudSpeedHero = hudSpeedHero
            self.hudManeuverDistance = hudManeuverDistance
            self.titleLarge = titleLarge
            self.titleScreen = titleScreen
            self.sectionTitle = sectionTitle
            self.bodyPrimary = bodyPrimary
            self.buttonLabel = buttonLabel
            self.bodySecondary = bodySecondary
            self.metricLarge = metricLarge
            self.metricInline = metricInline
            self.captionMetric = captionMetric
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
    public var hudSpeedHero: TvTextStyleToken { storage.hudSpeedHero }
    public var hudManeuverDistance: TvTextStyleToken { storage.hudManeuverDistance }
    public var titleLarge: TvTextStyleToken { storage.titleLarge }
    public var titleScreen: TvTextStyleToken { storage.titleScreen }
    public var sectionTitle: TvTextStyleToken { storage.sectionTitle }
    public var bodyPrimary: TvTextStyleToken { storage.bodyPrimary }
    public var buttonLabel: TvTextStyleToken { storage.buttonLabel }
    public var bodySecondary: TvTextStyleToken { storage.bodySecondary }
    public var metricLarge: TvTextStyleToken { storage.metricLarge }
    public var metricInline: TvTextStyleToken { storage.metricInline }
    public var captionMetric: TvTextStyleToken { storage.captionMetric }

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
        displayHudSpeed: TvTextStyleToken,
        hudSpeedHero: TvTextStyleToken,
        hudManeuverDistance: TvTextStyleToken,
        titleLarge: TvTextStyleToken,
        titleScreen: TvTextStyleToken,
        sectionTitle: TvTextStyleToken,
        bodyPrimary: TvTextStyleToken,
        buttonLabel: TvTextStyleToken,
        bodySecondary: TvTextStyleToken,
        metricLarge: TvTextStyleToken,
        metricInline: TvTextStyleToken,
        captionMetric: TvTextStyleToken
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
            displayHudSpeed: displayHudSpeed,
            hudSpeedHero: hudSpeedHero,
            hudManeuverDistance: hudManeuverDistance,
            titleLarge: titleLarge,
            titleScreen: titleScreen,
            sectionTitle: sectionTitle,
            bodyPrimary: bodyPrimary,
            buttonLabel: buttonLabel,
            bodySecondary: bodySecondary,
            metricLarge: metricLarge,
            metricInline: metricInline,
            captionMetric: captionMetric
        )
    }

    public static func == (lhs: TvTypographyTokens, rhs: TvTypographyTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        if lhs.storage.fontFamilyDisplay != rhs.storage.fontFamilyDisplay { return false }
        if lhs.storage.fontFamilyMono != rhs.storage.fontFamilyMono { return false }
        if lhs.storage.fontFamilyUi != rhs.storage.fontFamilyUi { return false }
        if lhs.storage.fontSizeBody != rhs.storage.fontSizeBody { return false }
        if lhs.storage.fontSizeCapsule != rhs.storage.fontSizeCapsule { return false }
        if lhs.storage.fontSizeH1 != rhs.storage.fontSizeH1 { return false }
        if lhs.storage.fontSizeH2 != rhs.storage.fontSizeH2 { return false }
        if lhs.storage.fontSizeHero != rhs.storage.fontSizeHero { return false }
        if lhs.storage.fontSizeHudManeuver != rhs.storage.fontSizeHudManeuver { return false }
        if lhs.storage.fontSizeHudSpeed != rhs.storage.fontSizeHudSpeed { return false }
        if lhs.storage.fontSizeMetricMd != rhs.storage.fontSizeMetricMd { return false }
        if lhs.storage.fontSizeMetricXl != rhs.storage.fontSizeMetricXl { return false }
        if lhs.storage.displayHero != rhs.storage.displayHero { return false }
        if lhs.storage.displayHudManeuver != rhs.storage.displayHudManeuver { return false }
        if lhs.storage.monoMetricXl != rhs.storage.monoMetricXl { return false }
        if lhs.storage.monoMetricMd != rhs.storage.monoMetricMd { return false }
        if lhs.storage.monoLabel != rhs.storage.monoLabel { return false }
        if lhs.storage.monoCapsule != rhs.storage.monoCapsule { return false }
        if lhs.storage.headingH1 != rhs.storage.headingH1 { return false }
        if lhs.storage.headingH2 != rhs.storage.headingH2 { return false }
        if lhs.storage.bodyMedium != rhs.storage.bodyMedium { return false }
        if lhs.storage.bodyRegular != rhs.storage.bodyRegular { return false }
        if lhs.storage.bodyCaption != rhs.storage.bodyCaption { return false }
        if lhs.storage.displayHudSpeed != rhs.storage.displayHudSpeed { return false }
        if lhs.storage.hudSpeedHero != rhs.storage.hudSpeedHero { return false }
        if lhs.storage.hudManeuverDistance != rhs.storage.hudManeuverDistance { return false }
        if lhs.storage.titleLarge != rhs.storage.titleLarge { return false }
        if lhs.storage.titleScreen != rhs.storage.titleScreen { return false }
        if lhs.storage.sectionTitle != rhs.storage.sectionTitle { return false }
        if lhs.storage.bodyPrimary != rhs.storage.bodyPrimary { return false }
        if lhs.storage.buttonLabel != rhs.storage.buttonLabel { return false }
        if lhs.storage.bodySecondary != rhs.storage.bodySecondary { return false }
        if lhs.storage.metricLarge != rhs.storage.metricLarge { return false }
        if lhs.storage.metricInline != rhs.storage.metricInline { return false }
        if lhs.storage.captionMetric != rhs.storage.captionMetric { return false }
        return true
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
        hasher.combine(storage.hudSpeedHero)
        hasher.combine(storage.hudManeuverDistance)
        hasher.combine(storage.titleLarge)
        hasher.combine(storage.titleScreen)
        hasher.combine(storage.sectionTitle)
        hasher.combine(storage.bodyPrimary)
        hasher.combine(storage.buttonLabel)
        hasher.combine(storage.bodySecondary)
        hasher.combine(storage.metricLarge)
        hasher.combine(storage.metricInline)
        hasher.combine(storage.captionMetric)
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
        ),
        hudSpeedHero: TvTextStyleToken(
            figmaStyle: "HUD/SpeedHero",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 64.0,
            lineHeight: 68.0,
            letterSpacing: -0.5,
            tabularNums: true,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .largeTitle,
            hudDynamicTypeMaxScale: 1.25
        ),
        hudManeuverDistance: TvTextStyleToken(
            figmaStyle: "HUD/ManeuverDistance",
            fontFamily: "Oswald",
            fontWeight: 700,
            fontSize: 30.0,
            lineHeight: 34.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .title,
            hudDynamicTypeMaxScale: 1.30
        ),
        titleLarge: TvTextStyleToken(
            figmaStyle: "Title/Large",
            fontFamily: "Inter",
            fontWeight: 700,
            fontSize: 32.0,
            lineHeight: 38.0,
            letterSpacing: -0.4,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .largeTitle,
            hudDynamicTypeMaxScale: nil
        ),
        titleScreen: TvTextStyleToken(
            figmaStyle: "Title/Screen",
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
        sectionTitle: TvTextStyleToken(
            figmaStyle: "Title/Section",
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
        bodyPrimary: TvTextStyleToken(
            figmaStyle: "Body/Primary",
            fontFamily: "Inter",
            fontWeight: 400,
            fontSize: 16.0,
            lineHeight: 22.0,
            letterSpacing: 0.0,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .body,
            hudDynamicTypeMaxScale: nil
        ),
        buttonLabel: TvTextStyleToken(
            figmaStyle: "Body/Button",
            fontFamily: "Inter",
            fontWeight: 600,
            fontSize: 16.0,
            lineHeight: 20.0,
            letterSpacing: 0.0,
            tabularNums: false,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .body,
            hudDynamicTypeMaxScale: nil
        ),
        bodySecondary: TvTextStyleToken(
            figmaStyle: "Body/Secondary",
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
        metricLarge: TvTextStyleToken(
            figmaStyle: "Metric/Large",
            fontFamily: "Inter",
            fontWeight: 700,
            fontSize: 28.0,
            lineHeight: 32.0,
            letterSpacing: -0.3,
            tabularNums: true,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .title,
            hudDynamicTypeMaxScale: 1.35
        ),
        metricInline: TvTextStyleToken(
            figmaStyle: "Metric/Inline",
            fontFamily: "Inter",
            fontWeight: 600,
            fontSize: 15.0,
            lineHeight: 20.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .subheadline,
            hudDynamicTypeMaxScale: nil
        ),
        captionMetric: TvTextStyleToken(
            figmaStyle: "Caption/Metric",
            fontFamily: "Inter",
            fontWeight: 500,
            fontSize: 12.0,
            lineHeight: 16.0,
            letterSpacing: 0.0,
            tabularNums: true,
            slashedZero: false,
            uppercase: false,
            relativeStyle: .caption,
            hudDynamicTypeMaxScale: nil
        )
    )

    #if canImport(SwiftUI)
    public func symbolFont(size: TvDimension, weight: Font.Weight = .medium) -> Font {
        Font.system(size: size, weight: weight)
    }
    #endif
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
        let colors: [TvColorRGBA]
        let scalars: [Double]
        let routeSolid: Bool
        let cloudParallaxLayers: Int

        init(
            colors: [TvColorRGBA],
            scalars: [Double],
            routeSolid: Bool,
            cloudParallaxLayers: Int
        ) {
            self.colors = colors
            self.scalars = scalars
            self.routeSolid = routeSolid
            self.cloudParallaxLayers = cloudParallaxLayers
        }
    }

    private let storage: Storage

    public var fog: TvColorRGBA { storage.colors[0] }
    public var fogCloudMacro: TvColorRGBA { storage.colors[1] }
    public var fogCloudWisp: TvColorRGBA { storage.colors[2] }
    public var fogCloudRim: TvColorRGBA { storage.colors[3] }
    public var fogCloudSunlitCrest: TvColorRGBA { storage.colors[4] }
    public var fogCloudMidtoneBody: TvColorRGBA { storage.colors[5] }
    public var fogCloudShadedUnderbelly: TvColorRGBA { storage.colors[6] }
    public var fogFrontierBloom: TvColorRGBA { storage.colors[7] }
    public var privacyZone: TvColorRGBA { storage.colors[8] }
    public var routeHighlight: TvColorRGBA { storage.colors[9] }
    public var corridorStroke: TvColorRGBA { storage.colors[10] }
    public var ground: TvColorRGBA { storage.colors[11] }
    public var landuseResidential: TvColorRGBA { storage.colors[12] }
    public var landuseIndustrial: TvColorRGBA { storage.colors[13] }
    public var forest: TvColorRGBA { storage.colors[14] }
    public var forestOutline: TvColorRGBA { storage.colors[15] }
    public var park: TvColorRGBA { storage.colors[16] }
    public var grass: TvColorRGBA { storage.colors[17] }
    public var sand: TvColorRGBA { storage.colors[18] }
    public var water: TvColorRGBA { storage.colors[19] }
    public var waterStroke: TvColorRGBA { storage.colors[20] }
    public var waterShallowRim: TvColorRGBA { storage.colors[21] }
    public var waterDepthShadow: TvColorRGBA { storage.colors[22] }
    public var building: TvColorRGBA { storage.colors[23] }
    public var buildingLow: TvColorRGBA { storage.colors[24] }
    public var buildingMid: TvColorRGBA { storage.colors[25] }
    public var buildingHigh: TvColorRGBA { storage.colors[26] }
    public var buildingShadow: TvColorRGBA { storage.colors[27] }
    public var buildingOutline: TvColorRGBA { storage.colors[28] }
    public var roadMotorway: TvColorRGBA { storage.colors[29] }
    public var roadMotorwayCasing: TvColorRGBA { storage.colors[30] }
    public var roadPrimary: TvColorRGBA { storage.colors[31] }
    public var roadPrimaryCasing: TvColorRGBA { storage.colors[32] }
    public var roadFill: TvColorRGBA { storage.colors[33] }
    public var roadCasing: TvColorRGBA { storage.colors[34] }
    public var roadMinor: TvColorRGBA { storage.colors[35] }
    public var roadMinorCasing: TvColorRGBA { storage.colors[36] }
    public var roadService: TvColorRGBA { storage.colors[37] }
    public var path: TvColorRGBA { storage.colors[38] }
    public var cycleway: TvColorRGBA { storage.colors[39] }
    public var rail: TvColorRGBA { storage.colors[40] }
    public var bridgeCasing: TvColorRGBA { storage.colors[41] }
    public var bridgeShadow: TvColorRGBA { storage.colors[42] }
    public var lightSun: TvColorRGBA { storage.colors[43] }
    public var reliefTerrace: TvColorRGBA { storage.colors[44] }
    public var skyHorizonTop: TvColorRGBA { storage.colors[45] }
    public var contour: TvColorRGBA { storage.colors[46] }
    public var labelPrimary: TvColorRGBA { storage.colors[47] }
    public var labelSecondary: TvColorRGBA { storage.colors[48] }
    public var labelHalo: TvColorRGBA { storage.colors[49] }
    public var labelWater: TvColorRGBA { storage.colors[50] }
    public var labelPark: TvColorRGBA { storage.colors[51] }
    public var labelTransit: TvColorRGBA { storage.colors[52] }
    public var frontierStroke: TvColorRGBA { storage.colors[53] }
    public var frontierHalo: TvColorRGBA { storage.colors[54] }
    public var reliefShadow: TvColorRGBA { storage.colors[55] }
    public var reliefHighlight: TvColorRGBA { storage.colors[56] }
    public var reliefTintHigh: TvColorRGBA { storage.colors[57] }
    public var track: TvColorRGBA { storage.colors[58] }
    public var plannedRoute: TvColorRGBA { storage.colors[59] }
    public var routeCasing: TvColorRGBA { storage.colors[60] }
    public var routeAlt: TvColorRGBA { storage.colors[61] }
    public var pinFill: TvColorRGBA { storage.colors[62] }
    public var pinInk: TvColorRGBA { storage.colors[63] }
    public var pinBorder: TvColorRGBA { storage.colors[64] }
    public var hexInteriorOpacity: Double { storage.scalars[0] }
    public var routeWidth: Double { storage.scalars[1] }
    public var routeCasingWidth: Double { storage.scalars[2] }
    public var frontierWidthZ10: Double { storage.scalars[3] }
    public var frontierWidthZ12: Double { storage.scalars[4] }
    public var frontierWidthZ14: Double { storage.scalars[5] }
    public var frontierWidthZ15: Double { storage.scalars[6] }
    public var frontierWidthZ17: Double { storage.scalars[7] }
    public var hexFacetWidthMin: Double { storage.scalars[8] }
    public var hexFacetWidthMax: Double { storage.scalars[9] }
    public var hexFacetMinZoom: Double { storage.scalars[10] }
    public var hexFacetOpacity: Double { storage.scalars[11] }
    public var frontierMiterLimit: Double { storage.scalars[12] }
    public var cloudClearingThreshold: Double { storage.scalars[13] }
    public var cloudClearingSoftness: Double { storage.scalars[14] }
    public var cloudCoverageBias: Double { storage.scalars[15] }
    public var cloudTroughAlphaFloor: Double { storage.scalars[16] }
    public var cloudPuffRadiusScale: Double { storage.scalars[17] }
    public var cloudCanopySaturationH: Double { storage.scalars[18] }
    public var cloudPuffContrast: Double { storage.scalars[19] }
    public var cloudUnderbellyStrength: Double { storage.scalars[20] }
    public var cloudLightingGain: Double { storage.scalars[21] }
    public var cloudShadowOpacityScale: Double { storage.scalars[22] }
    public var cloudShadowOffsetCells: Double { storage.scalars[23] }
    public var cloudCrownHeightThreshold: Double { storage.scalars[24] }
    public var cloudDeckBaseHeightM: Double { storage.scalars[25] }
    public var cloudDeckThicknessM: Double { storage.scalars[26] }
    public var buildingMaxHeightM: Double { storage.scalars[27] }
    public var cloudAmphitheaterInsetMacroM: Double { storage.scalars[28] }
    public var cloudAmphitheaterInsetUpperM: Double { storage.scalars[29] }
    public var cloudCollar3dOpacityRatio: Double { storage.scalars[30] }
    public var cloudCrownOpacity: Double { storage.scalars[31] }
    public var routeXrayOpacity: Double { storage.scalars[32] }
    public var routeSolid: Bool { storage.routeSolid }
    public var cloudParallaxLayers: Int { storage.cloudParallaxLayers }

    // TraVerse 3.0 canonical Cartography 3.0 aliases
    public var land: TvColorRGBA { ground }
    public var roadMajor: TvColorRGBA { roadFill }
    public var fogFill: TvColorRGBA { fog }
    public var fogFrontier: TvColorRGBA { frontierStroke }
    public var fogGlow: TvColorRGBA { frontierHalo }
    public var reliefContour: TvColorRGBA { contour }
    public var routePrimary: TvColorRGBA { plannedRoute }

    public init(
        fog: TvColorRGBA,
        fogCloudMacro: TvColorRGBA,
        fogCloudWisp: TvColorRGBA,
        fogCloudRim: TvColorRGBA,
        fogCloudSunlitCrest: TvColorRGBA,
        fogCloudMidtoneBody: TvColorRGBA,
        fogCloudShadedUnderbelly: TvColorRGBA,
        fogFrontierBloom: TvColorRGBA,
        privacyZone: TvColorRGBA,
        routeHighlight: TvColorRGBA,
        corridorStroke: TvColorRGBA,
        ground: TvColorRGBA,
        landuseResidential: TvColorRGBA,
        landuseIndustrial: TvColorRGBA,
        forest: TvColorRGBA,
        forestOutline: TvColorRGBA,
        park: TvColorRGBA,
        grass: TvColorRGBA,
        sand: TvColorRGBA,
        water: TvColorRGBA,
        waterStroke: TvColorRGBA,
        waterShallowRim: TvColorRGBA,
        waterDepthShadow: TvColorRGBA,
        building: TvColorRGBA,
        buildingLow: TvColorRGBA,
        buildingMid: TvColorRGBA,
        buildingHigh: TvColorRGBA,
        buildingShadow: TvColorRGBA,
        buildingOutline: TvColorRGBA,
        roadMotorway: TvColorRGBA,
        roadMotorwayCasing: TvColorRGBA,
        roadPrimary: TvColorRGBA,
        roadPrimaryCasing: TvColorRGBA,
        roadFill: TvColorRGBA,
        roadCasing: TvColorRGBA,
        roadMinor: TvColorRGBA,
        roadMinorCasing: TvColorRGBA,
        roadService: TvColorRGBA,
        path: TvColorRGBA,
        cycleway: TvColorRGBA,
        rail: TvColorRGBA,
        bridgeCasing: TvColorRGBA,
        bridgeShadow: TvColorRGBA,
        lightSun: TvColorRGBA,
        reliefTerrace: TvColorRGBA,
        skyHorizonTop: TvColorRGBA,
        contour: TvColorRGBA,
        labelPrimary: TvColorRGBA,
        labelSecondary: TvColorRGBA,
        labelHalo: TvColorRGBA,
        labelWater: TvColorRGBA,
        labelPark: TvColorRGBA,
        labelTransit: TvColorRGBA,
        frontierStroke: TvColorRGBA,
        frontierHalo: TvColorRGBA,
        reliefShadow: TvColorRGBA,
        reliefHighlight: TvColorRGBA,
        reliefTintHigh: TvColorRGBA,
        track: TvColorRGBA,
        plannedRoute: TvColorRGBA,
        routeCasing: TvColorRGBA,
        routeAlt: TvColorRGBA,
        pinFill: TvColorRGBA,
        pinInk: TvColorRGBA,
        pinBorder: TvColorRGBA,
        hexInteriorOpacity: Double,
        routeWidth: Double = 5.5,
        routeCasingWidth: Double = 10.0,
        routeSolid: Bool = true,
        frontierWidthZ10: Double = 0.70,
        frontierWidthZ12: Double = 0.90,
        frontierWidthZ14: Double = 1.10,
        frontierWidthZ15: Double = 1.25,
        frontierWidthZ17: Double = 1.40,
        hexFacetWidthMin: Double = 0.38,
        hexFacetWidthMax: Double = 0.50,
        hexFacetMinZoom: Double = 13.5,
        hexFacetOpacity: Double = 0.075,
        frontierMiterLimit: Double = 2.05,
        cloudParallaxLayers: Int = 3,
        cloudClearingThreshold: Double = 0.34,
        cloudClearingSoftness: Double = 0.30,
        cloudCoverageBias: Double = 0.022,
        cloudTroughAlphaFloor: Double = 0.22,
        cloudPuffRadiusScale: Double = 1.03,
        cloudCanopySaturationH: Double = 0.78,
        cloudPuffContrast: Double = 1.08,
        cloudUnderbellyStrength: Double = 1.12,
        cloudLightingGain: Double = 1.12,
        cloudShadowOpacityScale: Double = 1.35,
        cloudShadowOffsetCells: Double = 3.5,
        cloudCrownHeightThreshold: Double = 0.74,
        cloudDeckBaseHeightM: Double = 58.0,
        cloudDeckThicknessM: Double = 24.0,
        buildingMaxHeightM: Double = 54.0,
        cloudAmphitheaterInsetMacroM: Double = 68.0,
        cloudAmphitheaterInsetUpperM: Double = 96.0,
        cloudCollar3dOpacityRatio: Double = 0.25,
        cloudCrownOpacity: Double = 0.90,
        routeXrayOpacity: Double = 0.38
    ) {
        self.storage = Storage(
            colors: [
                fog,
                fogCloudMacro,
                fogCloudWisp,
                fogCloudRim,
                fogCloudSunlitCrest,
                fogCloudMidtoneBody,
                fogCloudShadedUnderbelly,
                fogFrontierBloom,
                privacyZone,
                routeHighlight,
                corridorStroke,
                ground,
                landuseResidential,
                landuseIndustrial,
                forest,
                forestOutline,
                park,
                grass,
                sand,
                water,
                waterStroke,
                waterShallowRim,
                waterDepthShadow,
                building,
                buildingLow,
                buildingMid,
                buildingHigh,
                buildingShadow,
                buildingOutline,
                roadMotorway,
                roadMotorwayCasing,
                roadPrimary,
                roadPrimaryCasing,
                roadFill,
                roadCasing,
                roadMinor,
                roadMinorCasing,
                roadService,
                path,
                cycleway,
                rail,
                bridgeCasing,
                bridgeShadow,
                lightSun,
                reliefTerrace,
                skyHorizonTop,
                contour,
                labelPrimary,
                labelSecondary,
                labelHalo,
                labelWater,
                labelPark,
                labelTransit,
                frontierStroke,
                frontierHalo,
                reliefShadow,
                reliefHighlight,
                reliefTintHigh,
                track,
                plannedRoute,
                routeCasing,
                routeAlt,
                pinFill,
                pinInk,
                pinBorder
            ],
            scalars: [
                hexInteriorOpacity,
                routeWidth,
                routeCasingWidth,
                frontierWidthZ10,
                frontierWidthZ12,
                frontierWidthZ14,
                frontierWidthZ15,
                frontierWidthZ17,
                hexFacetWidthMin,
                hexFacetWidthMax,
                hexFacetMinZoom,
                hexFacetOpacity,
                frontierMiterLimit,
                cloudClearingThreshold,
                cloudClearingSoftness,
                cloudCoverageBias,
                cloudTroughAlphaFloor,
                cloudPuffRadiusScale,
                cloudCanopySaturationH,
                cloudPuffContrast,
                cloudUnderbellyStrength,
                cloudLightingGain,
                cloudShadowOpacityScale,
                cloudShadowOffsetCells,
                cloudCrownHeightThreshold,
                cloudDeckBaseHeightM,
                cloudDeckThicknessM,
                buildingMaxHeightM,
                cloudAmphitheaterInsetMacroM,
                cloudAmphitheaterInsetUpperM,
                cloudCollar3dOpacityRatio,
                cloudCrownOpacity,
                routeXrayOpacity
            ],
            routeSolid: routeSolid,
            cloudParallaxLayers: cloudParallaxLayers
        )
    }

    public static func == (lhs: TvMapFogTokens, rhs: TvMapFogTokens) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.routeSolid == rhs.storage.routeSolid
            && lhs.storage.cloudParallaxLayers == rhs.storage.cloudParallaxLayers
            && lhs.storage.scalars == rhs.storage.scalars
            && lhs.storage.colors == rhs.storage.colors
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(storage.colors)
        hasher.combine(storage.scalars)
        hasher.combine(storage.routeSolid)
        hasher.combine(storage.cloudParallaxLayers)
    }
}

public struct TvTheme: Sendable, Equatable {
    private final class Storage: Sendable {
        let preset: TvVisualPreset
        let mode: TvThemeMode
        let isDarkAppearance: Bool
        let rawColors: TvColorRGBATokens
        #if canImport(SwiftUI)
        let colors: TvColorTokens
        #endif
        let metrics: TvMetricTokens
        let typography: TvTypographyTokens
        let elevation: TvElevationTokens
        let mapFog: TvMapFogTokens

        init(
            preset: TvVisualPreset,
            mode: TvThemeMode,
            isDarkAppearance: Bool,
            rawColors: TvColorRGBATokens,
            metrics: TvMetricTokens,
            typography: TvTypographyTokens,
            elevation: TvElevationTokens,
            mapFog: TvMapFogTokens
        ) {
            self.preset = preset
            self.mode = mode
            self.isDarkAppearance = isDarkAppearance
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

    public var preset: TvVisualPreset { storage.preset }
    public var mode: TvThemeMode { storage.mode }
    public var isDarkAppearance: Bool { storage.isDarkAppearance }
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
        preset: TvVisualPreset? = nil,
        mode: TvThemeMode,
        isDarkAppearance: Bool? = nil,
        rawColors: TvColorRGBATokens,
        metrics: TvMetricTokens,
        typography: TvTypographyTokens,
        elevation: TvElevationTokens,
        hexInteriorOpacity: Double = 0.0,
        routeWidth: Double = 5.5,
        routeCasingWidth: Double = 10.0,
        routeSolid: Bool = true
    ) {
        let resolvedPreset = preset ?? (mode == .atlasDark ? .obsidian : .alabaster)
        let resolvedDark = isDarkAppearance ?? (mode == .atlasDark)
        let isSunlight = mode == .sunlightHud
        let sunZ10 = Double(metrics.cartographyFrontierWidthSunlightZ10)
        let sunZ17 = Double(metrics.cartographyFrontierWidthSunlightZ17)
        let sunSpan = sunZ17 - sunZ10
        let mapFog = TvMapFogTokens(
            fog: rawColors.mapFog,
            fogCloudMacro: rawColors.mapFogCloudMacro,
            fogCloudWisp: rawColors.mapFogCloudWisp,
            fogCloudRim: rawColors.mapFogCloudRim,
            fogCloudSunlitCrest: rawColors.mapFogCloudSunlitCrest,
            fogCloudMidtoneBody: rawColors.mapFogCloudMidtoneBody,
            fogCloudShadedUnderbelly: rawColors.mapFogCloudShadedUnderbelly,
            fogFrontierBloom: rawColors.mapFogFrontierBloom,
            privacyZone: rawColors.mapPrivacyZone,
            routeHighlight: rawColors.mapRouteHighlight,
            corridorStroke: rawColors.mapCorridorStroke,
            ground: rawColors.mapGround,
            landuseResidential: rawColors.mapLanduseResidential,
            landuseIndustrial: rawColors.mapLanduseIndustrial,
            forest: rawColors.mapForest,
            forestOutline: rawColors.mapForestOutline,
            park: rawColors.mapPark,
            grass: rawColors.mapGrass,
            sand: rawColors.mapSand,
            water: rawColors.mapWater,
            waterStroke: rawColors.mapWaterStroke,
            waterShallowRim: rawColors.mapWaterShallowRim,
            waterDepthShadow: rawColors.mapWaterDepthShadow,
            building: rawColors.mapBuilding,
            buildingLow: rawColors.mapBuildingLow,
            buildingMid: rawColors.mapBuildingMid,
            buildingHigh: rawColors.mapBuildingHigh,
            buildingShadow: rawColors.mapBuildingShadow,
            buildingOutline: rawColors.mapBuildingOutline,
            roadMotorway: rawColors.mapRoadMotorway,
            roadMotorwayCasing: rawColors.mapRoadMotorwayCasing,
            roadPrimary: rawColors.mapRoadPrimary,
            roadPrimaryCasing: rawColors.mapRoadPrimaryCasing,
            roadFill: rawColors.mapRoadFill,
            roadCasing: rawColors.mapRoadCasing,
            roadMinor: rawColors.mapRoadMinor,
            roadMinorCasing: rawColors.mapRoadMinorCasing,
            roadService: rawColors.mapRoadService,
            path: rawColors.mapPath,
            cycleway: rawColors.mapCycleway,
            rail: rawColors.mapRail,
            bridgeCasing: rawColors.mapBridgeCasing,
            bridgeShadow: rawColors.mapBridgeShadow,
            lightSun: rawColors.mapLightSun,
            reliefTerrace: rawColors.mapReliefTerrace,
            skyHorizonTop: rawColors.mapSkyHorizonTop,
            contour: rawColors.mapContour,
            labelPrimary: rawColors.mapLabelPrimary,
            labelSecondary: rawColors.mapLabelSecondary,
            labelHalo: rawColors.mapLabelHalo,
            labelWater: rawColors.mapLabelWater,
            labelPark: rawColors.mapLabelPark,
            labelTransit: rawColors.mapLabelTransit,
            frontierStroke: rawColors.mapFrontierStroke,
            frontierHalo: rawColors.mapFrontierHalo,
            reliefShadow: rawColors.mapReliefShadow,
            reliefHighlight: rawColors.mapReliefHighlight,
            reliefTintHigh: rawColors.mapReliefTintHigh,
            track: rawColors.mapTrack,
            plannedRoute: rawColors.mapPlannedRoute,
            routeCasing: rawColors.mapRouteCasing,
            routeAlt: rawColors.accentRouteAlt,
            pinFill: rawColors.mapPinFill,
            pinInk: rawColors.mapPinInk,
            pinBorder: rawColors.mapPinBorder,
            hexInteriorOpacity: hexInteriorOpacity,
            routeWidth: routeWidth,
            routeCasingWidth: routeCasingWidth,
            routeSolid: routeSolid,
            frontierWidthZ10: isSunlight ? sunZ10 : Double(metrics.cartographyFrontierWidthZ10),
            frontierWidthZ12: isSunlight ? (sunZ10 + sunSpan * 0.25) : Double(metrics.cartographyFrontierWidthZ12),
            frontierWidthZ14: isSunlight ? (sunZ10 + sunSpan * 0.50) : Double(metrics.cartographyFrontierWidthZ14),
            frontierWidthZ15: isSunlight ? (sunZ10 + sunSpan * 0.75) : Double(metrics.cartographyFrontierWidthZ15),
            frontierWidthZ17: isSunlight ? sunZ17 : Double(metrics.cartographyFrontierWidthZ17),
            hexFacetWidthMin: Double(metrics.cartographyHexFacetWidthMin),
            hexFacetWidthMax: Double(metrics.cartographyHexFacetWidthMax),
            hexFacetMinZoom: metrics.cartographyHexFacetMinZoom,
            hexFacetOpacity: isSunlight ? 0.0 : metrics.cartographyHexFacetOpacity,
            frontierMiterLimit: metrics.cartographyFrontierMiterLimit,
            cloudParallaxLayers: isSunlight ? 0 : metrics.cartographyCloudParallaxLayers,
            cloudClearingThreshold: metrics.cartographyCloudClearingThreshold,
            cloudClearingSoftness: metrics.cartographyCloudClearingSoftness,
            cloudCoverageBias: metrics.cartographyCloudCoverageBias,
            cloudTroughAlphaFloor: metrics.cartographyCloudTroughAlphaFloor,
            cloudPuffRadiusScale: metrics.cartographyCloudPuffRadiusScale,
            cloudCanopySaturationH: metrics.cartographyCloudCanopySaturationH,
            cloudPuffContrast: metrics.cartographyCloudPuffContrast,
            cloudUnderbellyStrength: metrics.cartographyCloudUnderbellyStrength,
            cloudLightingGain: metrics.cartographyCloudLightingGain,
            cloudShadowOpacityScale: isSunlight ? 0.0 : metrics.cartographyCloudShadowOpacityScale,
            cloudShadowOffsetCells: metrics.cartographyCloudShadowOffsetCells,
            cloudCrownHeightThreshold: metrics.cartographyCloudCrownHeightThreshold,
            cloudDeckBaseHeightM: isSunlight ? 0.0 : metrics.cartographyCloudDeckBaseHeightM,
            cloudDeckThicknessM: isSunlight ? 0.0 : metrics.cartographyCloudDeckThicknessM,
            buildingMaxHeightM: metrics.cartographyBuildingMaxHeightM,
            cloudAmphitheaterInsetMacroM: isSunlight ? 0.0 : metrics.cartographyCloudAmphitheaterInsetMacroM,
            cloudAmphitheaterInsetUpperM: isSunlight ? 0.0 : metrics.cartographyCloudAmphitheaterInsetUpperM,
            cloudCollar3dOpacityRatio: isSunlight ? 0.0 : metrics.cartographyCloudCollar3dOpacityRatio,
            cloudCrownOpacity: isSunlight ? 0.0 : metrics.cartographyCloudCrownOpacity,
            routeXrayOpacity: isSunlight ? 1.0 : metrics.cartographyRouteXrayOpacity
        )
        self.storage = Storage(
            preset: resolvedPreset,
            mode: mode,
            isDarkAppearance: resolvedDark,
            rawColors: rawColors,
            metrics: metrics,
            typography: typography,
            elevation: elevation,
            mapFog: mapFog
        )
    }

    public static func == (lhs: TvTheme, rhs: TvTheme) -> Bool {
        if lhs.storage === rhs.storage { return true }
        return lhs.storage.preset == rhs.storage.preset
            && lhs.storage.mode == rhs.storage.mode
            && lhs.storage.isDarkAppearance == rhs.storage.isDarkAppearance
            && lhs.storage.rawColors == rhs.storage.rawColors
            && lhs.storage.metrics == rhs.storage.metrics
            && lhs.storage.typography == rhs.storage.typography
            && lhs.storage.elevation == rhs.storage.elevation
            && lhs.storage.mapFog == rhs.storage.mapFog
    }

    public static let figmaFileId = "qUk9Mi2T6aDBg2O11pd6We"
    public static let figmaChangelogRev = "rev-009"
    public static let totalVariableCount = 298

    public static let atlasLight = TvTheme(
        preset: .alabaster,
        mode: .atlasLight,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.921569, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EBF0F5"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCanvas: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.780392, hex: "#FFFFFFC7"),
            surfaceGlassBorder: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.921569, hex: "#FFFFFFEB"),
            surfaceGlassStroke: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceHudBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.360784, hex: "#0D11175C"),
            surfaceSunken: TvColorRGBA(red: 0.921569, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EBF0F5"),
            borderAtlasSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderControl: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            borderSeparator: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderStrong: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            inkDisabled: TvColorRGBA(red: 0.596078, green: 0.635294, blue: 0.701961, alpha: 1.000000, hex: "#98A2B3"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            inkSecondary: TvColorRGBA(red: 0.278431, green: 0.329412, blue: 0.403922, alpha: 1.000000, hex: "#475467"),
            inkTertiary: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            accentAmber: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberBorder: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberInk: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            accentFogGlow: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.721569, alpha: 1.000000, hex: "#003DB8"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentRecordGreen: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 0.721569, hex: "#64748BB8"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentSecondary: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            accentSecondarySoft: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 0.121569, hex: "#C946121F"),
            accentTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            statusDangerSoft: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            statusOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            statusOkSoft: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            statusWarn: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            statusWarnSoft: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            hudClimbHigh: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudClimbLow: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            hudClimbMed: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            hudTimerAccent: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            wearOkTint: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            wearOverdue: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOverdueTint: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            wearSoon: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            wearSoonTint: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            mapBridgeCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.807843, alpha: 1.000000, hex: "#B4BFCE"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.141176, hex: "#00000024"),
            mapBuilding: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingHigh: TvColorRGBA(red: 0.945098, green: 0.933333, blue: 0.909804, alpha: 1.000000, hex: "#F1EEE8"),
            mapBuildingLow: TvColorRGBA(red: 0.917647, green: 0.898039, blue: 0.854902, alpha: 1.000000, hex: "#EAE5DA"),
            mapBuildingMid: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingOutline: TvColorRGBA(red: 0.811765, green: 0.788235, blue: 0.737255, alpha: 1.000000, hex: "#CFC9BC"),
            mapBuildingShadow: TvColorRGBA(red: 0.101961, green: 0.133333, blue: 0.188235, alpha: 0.090196, hex: "#1A223017"),
            mapContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapCycleway: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.901961, hex: "#0E7A55E6"),
            mapFog: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogCloudMacro: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.933333, green: 0.956863, blue: 0.988235, alpha: 1.000000, hex: "#EEF4FC"),
            mapFogCloudRim: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.341176, hex: "#FFFFFF57"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.760784, green: 0.827451, blue: 0.909804, alpha: 1.000000, hex: "#C2D3E8"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapFogCloudWisp: TvColorRGBA(red: 0.956863, green: 0.972549, blue: 0.992157, alpha: 0.721569, hex: "#F4F8FDB8"),
            mapFogFill: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.141176, hex: "#E05A2224"),
            mapForest: TvColorRGBA(red: 0.721569, green: 0.847059, blue: 0.741176, alpha: 1.000000, hex: "#B8D8BD"),
            mapForestOutline: TvColorRGBA(red: 0.619608, green: 0.768627, blue: 0.650980, alpha: 0.219608, hex: "#9EC4A638"),
            mapFrontierHalo: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            mapFrontierStroke: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapGrass: TvColorRGBA(red: 0.886275, green: 0.941176, blue: 0.862745, alpha: 1.000000, hex: "#E2F0DC"),
            mapGround: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLabelHalo: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 0.921569, hex: "#F5F7FAEB"),
            mapLabelPark: TvColorRGBA(red: 0.054902, green: 0.400000, blue: 0.278431, alpha: 1.000000, hex: "#0E6647"),
            mapLabelPrimary: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.160784, alpha: 1.000000, hex: "#161E29"),
            mapLabelSecondary: TvColorRGBA(red: 0.294118, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4B586B"),
            mapLabelTransit: TvColorRGBA(red: 0.243137, green: 0.298039, blue: 0.376471, alpha: 1.000000, hex: "#3E4C60"),
            mapLabelWater: TvColorRGBA(red: 0.086275, green: 0.305882, blue: 0.478431, alpha: 1.000000, hex: "#164E7A"),
            mapLand: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.905882, green: 0.898039, blue: 0.874510, alpha: 1.000000, hex: "#E7E5DF"),
            mapLanduseResidential: TvColorRGBA(red: 0.933333, green: 0.921569, blue: 0.894118, alpha: 1.000000, hex: "#EEEBE4"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 0.976471, blue: 0.933333, alpha: 1.000000, hex: "#FFF9EE"),
            mapPark: TvColorRGBA(red: 0.819608, green: 0.909804, blue: 0.827451, alpha: 1.000000, hex: "#D1E8D3"),
            mapPath: TvColorRGBA(red: 0.721569, green: 0.682353, blue: 0.627451, alpha: 1.000000, hex: "#B8AEA0"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPrivacyZone: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.160784, hex: "#0E7A5529"),
            mapRail: TvColorRGBA(red: 0.658824, green: 0.701961, blue: 0.760784, alpha: 1.000000, hex: "#A8B3C2"),
            mapReliefContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.258824, hex: "#FFFFFF42"),
            mapReliefShadow: TvColorRGBA(red: 0.356863, green: 0.400000, blue: 0.470588, alpha: 0.121569, hex: "#5B66781F"),
            mapReliefTerrace: TvColorRGBA(red: 0.901961, green: 0.882353, blue: 0.835294, alpha: 1.000000, hex: "#E6E1D5"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.121569, hex: "#CBD5E11F"),
            mapRoadCasing: TvColorRGBA(red: 0.835294, green: 0.823529, blue: 0.788235, alpha: 1.000000, hex: "#D5D2C9"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.980392, green: 0.976471, blue: 0.964706, alpha: 1.000000, hex: "#FAF9F6"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.886275, green: 0.905882, blue: 0.933333, alpha: 1.000000, hex: "#E2E7EE"),
            mapRoadMotorway: TvColorRGBA(red: 0.976471, green: 0.898039, blue: 0.717647, alpha: 1.000000, hex: "#F9E5B7"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.839216, green: 0.737255, blue: 0.521569, alpha: 1.000000, hex: "#D6BC85"),
            mapRoadPrimary: TvColorRGBA(red: 0.992157, green: 0.964706, blue: 0.890196, alpha: 1.000000, hex: "#FDF6E3"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.866667, green: 0.827451, blue: 0.737255, alpha: 1.000000, hex: "#DDD3BC"),
            mapRoadService: TvColorRGBA(red: 0.952941, green: 0.945098, blue: 0.925490, alpha: 0.749020, hex: "#F3F1ECBF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapSand: TvColorRGBA(red: 0.937255, green: 0.925490, blue: 0.890196, alpha: 1.000000, hex: "#EFECE3"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.917647, green: 0.941176, blue: 0.972549, alpha: 0.850980, hex: "#EAF0F8D9"),
            mapTrack: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapTrackActive: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapWater: TvColorRGBA(red: 0.698039, green: 0.835294, blue: 0.941176, alpha: 1.000000, hex: "#B2D5F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.427451, green: 0.603922, blue: 0.760784, alpha: 0.239216, hex: "#6D9AC23D"),
            mapWaterShallowRim: TvColorRGBA(red: 0.831373, green: 0.917647, blue: 0.984314, alpha: 0.478431, hex: "#D4EAFB7A"),
            mapWaterStroke: TvColorRGBA(red: 0.482353, green: 0.658824, blue: 0.807843, alpha: 1.000000, hex: "#7BA8CE")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.11,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.09,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.05,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let atlasDark = TvTheme(
        preset: .obsidian,
        mode: .atlasDark,
        isDarkAppearance: true,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.094118, green: 0.117647, blue: 0.164706, alpha: 1.000000, hex: "#181E2A"),
            surfaceAtlasDock: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCanvas: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceDock: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceElevated: TvColorRGBA(red: 0.094118, green: 0.117647, blue: 0.164706, alpha: 1.000000, hex: "#181E2A"),
            surfaceGlass: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 0.780392, hex: "#11151EC7"),
            surfaceGlassBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.180392, hex: "#FFFFFF2E"),
            surfaceGlassStroke: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceHudBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceHudCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceInversePill: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfacePrimary: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceScrim: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.639216, hex: "#020408A3"),
            surfaceSunken: TvColorRGBA(red: 0.050980, green: 0.062745, blue: 0.090196, alpha: 1.000000, hex: "#0D1017"),
            borderAtlasSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderControl: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderFocus: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            borderSeparator: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderStrong: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            inkDisabled: TvColorRGBA(red: 0.305882, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4E586B"),
            inkInverse: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            inkMuted: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            inkOnAccent: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            inkPrimary: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            inkSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            inkTertiary: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            accentAmber: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberBorder: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberInk: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            accentAmberTint: TvColorRGBA(red: 0.176471, green: 0.133333, blue: 0.050980, alpha: 1.000000, hex: "#2D220D"),
            accentCobaltTint: TvColorRGBA(red: 0.062745, green: 0.117647, blue: 0.219608, alpha: 1.000000, hex: "#101E38"),
            accentCorridor: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            accentFogGlow: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            accentPrimary: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentPrimaryPressed: TvColorRGBA(red: 0.227451, green: 0.501961, blue: 0.921569, alpha: 1.000000, hex: "#3A80EB"),
            accentPrimarySoft: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentPrimaryTint: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentRecordGreen: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            accentRecordGreenTint: TvColorRGBA(red: 0.058824, green: 0.160784, blue: 0.129412, alpha: 1.000000, hex: "#0F2921"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.470588, blue: 0.588235, alpha: 0.749020, hex: "#647896BF"),
            accentRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            accentRoutePrimary: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            accentSecondary: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            accentSecondarySoft: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.141176, hex: "#2DD4BF24"),
            accentTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            accentTimerRedTint: TvColorRGBA(red: 0.196078, green: 0.082353, blue: 0.109804, alpha: 1.000000, hex: "#32151C"),
            statusDanger: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            statusDangerSoft: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            statusOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            statusOkSoft: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            statusWarn: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            statusWarnSoft: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            hudClimbHigh: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudClimbLow: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudClimbMed: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            hudManeuverArrow: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudManeuverBg: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudManeuverInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudMetricAccent: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            hudTimerAccent: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            wearOkTint: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            wearOverdue: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOverdueTint: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            wearSoon: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            wearSoonTint: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            mapBridgeCasing: TvColorRGBA(red: 0.023529, green: 0.031373, blue: 0.054902, alpha: 1.000000, hex: "#06080E"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.321569, hex: "#00000052"),
            mapBuilding: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingHigh: TvColorRGBA(red: 0.145098, green: 0.196078, blue: 0.294118, alpha: 1.000000, hex: "#25324B"),
            mapBuildingLow: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.180392, alpha: 1.000000, hex: "#161E2E"),
            mapBuildingMid: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingOutline: TvColorRGBA(red: 0.180392, green: 0.239216, blue: 0.349020, alpha: 0.650980, hex: "#2E3D59A6"),
            mapBuildingShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.035294, alpha: 0.380392, hex: "#02040961"),
            mapContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapCorridorStroke: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapCycleway: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.780392, hex: "#2DD4BFC7"),
            mapFog: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogCloudMacro: TvColorRGBA(red: 0.454902, green: 0.572549, blue: 0.768627, alpha: 0.929412, hex: "#7492C4ED"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.090196, green: 0.137255, blue: 0.231373, alpha: 1.000000, hex: "#17233B"),
            mapFogCloudRim: TvColorRGBA(red: 0.274510, green: 0.380392, blue: 0.560784, alpha: 0.321569, hex: "#46618F52"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.050980, green: 0.082353, blue: 0.156863, alpha: 1.000000, hex: "#0D1528"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.207843, green: 0.286275, blue: 0.431373, alpha: 1.000000, hex: "#35496E"),
            mapFogCloudWisp: TvColorRGBA(red: 0.321569, green: 0.447059, blue: 0.658824, alpha: 0.678431, hex: "#5272A8AD"),
            mapFogFill: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.200000, hex: "#2DD4BF33"),
            mapForest: TvColorRGBA(red: 0.050980, green: 0.121569, blue: 0.101961, alpha: 1.000000, hex: "#0D1F1A"),
            mapForestOutline: TvColorRGBA(red: 0.113725, green: 0.231373, blue: 0.196078, alpha: 0.278431, hex: "#1D3B3247"),
            mapFrontierHalo: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            mapFrontierStroke: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapGrass: TvColorRGBA(red: 0.078431, green: 0.160784, blue: 0.133333, alpha: 1.000000, hex: "#142922"),
            mapGround: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLabelHalo: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.921569, hex: "#090B10EB"),
            mapLabelPark: TvColorRGBA(red: 0.368627, green: 0.831373, blue: 0.658824, alpha: 1.000000, hex: "#5ED4A8"),
            mapLabelPrimary: TvColorRGBA(red: 0.901961, green: 0.925490, blue: 0.960784, alpha: 1.000000, hex: "#E6ECF5"),
            mapLabelSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            mapLabelTransit: TvColorRGBA(red: 0.650980, green: 0.705882, blue: 0.788235, alpha: 1.000000, hex: "#A6B4C9"),
            mapLabelWater: TvColorRGBA(red: 0.462745, green: 0.737255, blue: 0.937255, alpha: 1.000000, hex: "#76BCEF"),
            mapLand: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.058824, green: 0.078431, blue: 0.125490, alpha: 1.000000, hex: "#0F1420"),
            mapLanduseResidential: TvColorRGBA(red: 0.066667, green: 0.090196, blue: 0.149020, alpha: 1.000000, hex: "#111726"),
            mapLightSun: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.972549, alpha: 1.000000, hex: "#8AB4F8"),
            mapPark: TvColorRGBA(red: 0.070588, green: 0.152941, blue: 0.129412, alpha: 1.000000, hex: "#122721"),
            mapPath: TvColorRGBA(red: 0.180392, green: 0.254902, blue: 0.321569, alpha: 1.000000, hex: "#2E4152"),
            mapPinBorder: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            mapPinFill: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapPinInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            mapPlannedRoute: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapPrivacyZone: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.180392, hex: "#2DD4BF2E"),
            mapRail: TvColorRGBA(red: 0.168627, green: 0.207843, blue: 0.282353, alpha: 1.000000, hex: "#2B3548"),
            mapReliefContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapReliefHighlight: TvColorRGBA(red: 0.278431, green: 0.364706, blue: 0.521569, alpha: 0.141176, hex: "#475D8524"),
            mapReliefShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.321569, hex: "#02040852"),
            mapReliefTerrace: TvColorRGBA(red: 0.094118, green: 0.137255, blue: 0.211765, alpha: 1.000000, hex: "#182336"),
            mapReliefTintHigh: TvColorRGBA(red: 0.137255, green: 0.196078, blue: 0.301961, alpha: 0.141176, hex: "#23324D24"),
            mapRoadCasing: TvColorRGBA(red: 0.047059, green: 0.066667, blue: 0.109804, alpha: 1.000000, hex: "#0C111C"),
            mapRoadFill: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMajor: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMinor: TvColorRGBA(red: 0.094118, green: 0.125490, blue: 0.188235, alpha: 1.000000, hex: "#182030"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.047059, green: 0.062745, blue: 0.094118, alpha: 1.000000, hex: "#0C1018"),
            mapRoadMotorway: TvColorRGBA(red: 0.200000, green: 0.254902, blue: 0.360784, alpha: 1.000000, hex: "#33415C"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.031373, green: 0.047059, blue: 0.082353, alpha: 1.000000, hex: "#080C15"),
            mapRoadPrimary: TvColorRGBA(red: 0.156863, green: 0.203922, blue: 0.294118, alpha: 1.000000, hex: "#28344B"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.039216, green: 0.054902, blue: 0.094118, alpha: 1.000000, hex: "#0A0E18"),
            mapRoadService: TvColorRGBA(red: 0.074510, green: 0.101961, blue: 0.156863, alpha: 0.690196, hex: "#131A28B0"),
            mapRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            mapRouteHighlight: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapRouteStroke: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapSand: TvColorRGBA(red: 0.101961, green: 0.117647, blue: 0.149020, alpha: 1.000000, hex: "#1A1E26"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.043137, green: 0.074510, blue: 0.141176, alpha: 0.921569, hex: "#0B1324EB"),
            mapTrack: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapTrackActive: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapWater: TvColorRGBA(red: 0.047059, green: 0.125490, blue: 0.219608, alpha: 1.000000, hex: "#0C2038"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.023529, green: 0.074510, blue: 0.149020, alpha: 0.321569, hex: "#06132652"),
            mapWaterShallowRim: TvColorRGBA(red: 0.094118, green: 0.231373, blue: 0.388235, alpha: 0.478431, hex: "#183B637A"),
            mapWaterStroke: TvColorRGBA(red: 0.141176, green: 0.317647, blue: 0.501961, alpha: 1.000000, hex: "#245180")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.48,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.42,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let sunlightHud = TvTheme(
        preset: .alabaster,
        mode: .sunlightHud,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.949020, green: 0.956863, blue: 0.972549, alpha: 1.000000, hex: "#F2F4F8"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCanvas: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.949020, green: 0.956863, blue: 0.972549, alpha: 1.000000, hex: "#F2F4F8"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.980392, hex: "#FFFFFFFA"),
            surfaceGlassBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.000000, hex: "#FFFFFF00"),
            surfaceGlassStroke: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceHudBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.549020, hex: "#0000008C"),
            surfaceSunken: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 1.000000, hex: "#EEF1F6"),
            borderAtlasSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderControl: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            borderSeparator: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderStrong: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            inkDisabled: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 1.000000, hex: "#6B7280"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            inkSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            inkTertiary: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            accentAmber: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            accentAmberBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberInk: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogGlow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.109804, blue: 0.349020, alpha: 1.000000, hex: "#001C59"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentRecordGreen: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.901961, hex: "#374151E6"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentSecondary: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            accentSecondarySoft: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 0.141176, hex: "#9A340024"),
            accentTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            statusDangerSoft: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            statusOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            statusOkSoft: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            statusWarn: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            statusWarnSoft: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            hudClimbHigh: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudClimbLow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudClimbMed: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            hudTimerAccent: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            wearOkTint: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            wearOverdue: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOverdueTint: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            wearSoon: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            wearSoonTint: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            mapBridgeCasing: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 1.000000, hex: "#64748B"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapBuilding: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingHigh: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingLow: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingMid: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingOutline: TvColorRGBA(red: 0.682353, green: 0.725490, blue: 0.780392, alpha: 1.000000, hex: "#AEB9C7"),
            mapBuildingShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapCycleway: TvColorRGBA(red: 0.043137, green: 0.419608, blue: 0.274510, alpha: 1.000000, hex: "#0B6B46"),
            mapFog: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogCloudMacro: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudWisp: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogFill: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapForest: TvColorRGBA(red: 0.796078, green: 0.878431, blue: 0.800000, alpha: 1.000000, hex: "#CBE0CC"),
            mapForestOutline: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFrontierHalo: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            mapFrontierStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapGrass: TvColorRGBA(red: 0.898039, green: 0.945098, blue: 0.898039, alpha: 1.000000, hex: "#E5F1E5"),
            mapGround: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLabelHalo: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapLabelPark: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            mapLabelPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapLabelSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelTransit: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelWater: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.450980, alpha: 1.000000, hex: "#003D73"),
            mapLand: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.929412, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EDF0F5"),
            mapLanduseResidential: TvColorRGBA(red: 0.956863, green: 0.964706, blue: 0.976471, alpha: 1.000000, hex: "#F4F6F9"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPark: TvColorRGBA(red: 0.862745, green: 0.921569, blue: 0.862745, alpha: 1.000000, hex: "#DCEBDC"),
            mapPath: TvColorRGBA(red: 0.486275, green: 0.529412, blue: 0.596078, alpha: 1.000000, hex: "#7C8798"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPrivacyZone: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.160784, hex: "#0E7A5529"),
            mapRail: TvColorRGBA(red: 0.482353, green: 0.521569, blue: 0.580392, alpha: 1.000000, hex: "#7B8594"),
            mapReliefContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.301961, hex: "#FFFFFF4D"),
            mapReliefShadow: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.141176, hex: "#37415124"),
            mapReliefTerrace: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.101961, hex: "#CBD5E11A"),
            mapRoadCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.803922, alpha: 1.000000, hex: "#B4BFCD"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.898039, green: 0.913725, blue: 0.941176, alpha: 1.000000, hex: "#E5E9F0"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.760784, green: 0.796078, blue: 0.839216, alpha: 1.000000, hex: "#C2CBD6"),
            mapRoadMotorway: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.580392, green: 0.639216, blue: 0.721569, alpha: 1.000000, hex: "#94A3B8"),
            mapRoadPrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.639216, green: 0.694118, blue: 0.760784, alpha: 1.000000, hex: "#A3B1C2"),
            mapRoadService: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 0.749020, hex: "#EEF1F6BF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapSand: TvColorRGBA(red: 0.941176, green: 0.937255, blue: 0.905882, alpha: 1.000000, hex: "#F0EFE7"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapTrack: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapTrackActive: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapWater: TvColorRGBA(red: 0.701961, green: 0.831373, blue: 0.941176, alpha: 1.000000, hex: "#B3D4F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterShallowRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterStroke: TvColorRGBA(red: 0.474510, green: 0.705882, blue: 0.886275, alpha: 1.000000, hex: "#79B4E2")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alabasterLight = TvTheme(
        preset: .alabaster,
        mode: .atlasLight,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceAtlasDock: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCanvas: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.780392, hex: "#FFFFFFC7"),
            surfaceGlassBorder: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.921569, hex: "#FFFFFFEB"),
            surfaceGlassStroke: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceHudBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.360784, hex: "#0D11175C"),
            surfaceSunken: TvColorRGBA(red: 0.921569, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EBF0F5"),
            borderAtlasSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderControl: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            borderSeparator: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderStrong: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            inkDisabled: TvColorRGBA(red: 0.596078, green: 0.635294, blue: 0.701961, alpha: 1.000000, hex: "#98A2B3"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            inkSecondary: TvColorRGBA(red: 0.278431, green: 0.329412, blue: 0.403922, alpha: 1.000000, hex: "#475467"),
            inkTertiary: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            accentAmber: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberBorder: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberInk: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            accentFogGlow: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.721569, alpha: 1.000000, hex: "#003DB8"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentRecordGreen: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 0.721569, hex: "#64748BB8"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentSecondary: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            accentSecondarySoft: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 0.121569, hex: "#C946121F"),
            accentTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            statusDangerSoft: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            statusOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            statusOkSoft: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            statusWarn: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            statusWarnSoft: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            hudClimbHigh: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudClimbLow: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            hudClimbMed: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            hudTimerAccent: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            wearOkTint: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            wearOverdue: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOverdueTint: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            wearSoon: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            wearSoonTint: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            mapBridgeCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.807843, alpha: 1.000000, hex: "#B4BFCE"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.141176, hex: "#00000024"),
            mapBuilding: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingHigh: TvColorRGBA(red: 0.945098, green: 0.933333, blue: 0.909804, alpha: 1.000000, hex: "#F1EEE8"),
            mapBuildingLow: TvColorRGBA(red: 0.917647, green: 0.898039, blue: 0.854902, alpha: 1.000000, hex: "#EAE5DA"),
            mapBuildingMid: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingOutline: TvColorRGBA(red: 0.811765, green: 0.788235, blue: 0.737255, alpha: 1.000000, hex: "#CFC9BC"),
            mapBuildingShadow: TvColorRGBA(red: 0.101961, green: 0.133333, blue: 0.188235, alpha: 0.090196, hex: "#1A223017"),
            mapContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapCycleway: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.901961, hex: "#0E7A55E6"),
            mapFog: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogCloudMacro: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.933333, green: 0.956863, blue: 0.988235, alpha: 1.000000, hex: "#EEF4FC"),
            mapFogCloudRim: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.341176, hex: "#FFFFFF57"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.760784, green: 0.827451, blue: 0.909804, alpha: 1.000000, hex: "#C2D3E8"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapFogCloudWisp: TvColorRGBA(red: 0.956863, green: 0.972549, blue: 0.992157, alpha: 0.721569, hex: "#F4F8FDB8"),
            mapFogFill: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.141176, hex: "#E05A2224"),
            mapForest: TvColorRGBA(red: 0.721569, green: 0.847059, blue: 0.741176, alpha: 1.000000, hex: "#B8D8BD"),
            mapForestOutline: TvColorRGBA(red: 0.619608, green: 0.768627, blue: 0.650980, alpha: 0.219608, hex: "#9EC4A638"),
            mapFrontierHalo: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            mapFrontierStroke: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapGrass: TvColorRGBA(red: 0.886275, green: 0.941176, blue: 0.862745, alpha: 1.000000, hex: "#E2F0DC"),
            mapGround: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLabelHalo: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 0.921569, hex: "#F5F7FAEB"),
            mapLabelPark: TvColorRGBA(red: 0.054902, green: 0.400000, blue: 0.278431, alpha: 1.000000, hex: "#0E6647"),
            mapLabelPrimary: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.160784, alpha: 1.000000, hex: "#161E29"),
            mapLabelSecondary: TvColorRGBA(red: 0.294118, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4B586B"),
            mapLabelTransit: TvColorRGBA(red: 0.243137, green: 0.298039, blue: 0.376471, alpha: 1.000000, hex: "#3E4C60"),
            mapLabelWater: TvColorRGBA(red: 0.086275, green: 0.305882, blue: 0.478431, alpha: 1.000000, hex: "#164E7A"),
            mapLand: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.905882, green: 0.898039, blue: 0.874510, alpha: 1.000000, hex: "#E7E5DF"),
            mapLanduseResidential: TvColorRGBA(red: 0.933333, green: 0.921569, blue: 0.894118, alpha: 1.000000, hex: "#EEEBE4"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 0.976471, blue: 0.933333, alpha: 1.000000, hex: "#FFF9EE"),
            mapPark: TvColorRGBA(red: 0.819608, green: 0.909804, blue: 0.827451, alpha: 1.000000, hex: "#D1E8D3"),
            mapPath: TvColorRGBA(red: 0.721569, green: 0.682353, blue: 0.627451, alpha: 1.000000, hex: "#B8AEA0"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPrivacyZone: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.160784, hex: "#0E7A5529"),
            mapRail: TvColorRGBA(red: 0.658824, green: 0.701961, blue: 0.760784, alpha: 1.000000, hex: "#A8B3C2"),
            mapReliefContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.258824, hex: "#FFFFFF42"),
            mapReliefShadow: TvColorRGBA(red: 0.356863, green: 0.400000, blue: 0.470588, alpha: 0.121569, hex: "#5B66781F"),
            mapReliefTerrace: TvColorRGBA(red: 0.901961, green: 0.882353, blue: 0.835294, alpha: 1.000000, hex: "#E6E1D5"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.121569, hex: "#CBD5E11F"),
            mapRoadCasing: TvColorRGBA(red: 0.835294, green: 0.823529, blue: 0.788235, alpha: 1.000000, hex: "#D5D2C9"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.980392, green: 0.976471, blue: 0.964706, alpha: 1.000000, hex: "#FAF9F6"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.886275, green: 0.905882, blue: 0.933333, alpha: 1.000000, hex: "#E2E7EE"),
            mapRoadMotorway: TvColorRGBA(red: 0.976471, green: 0.898039, blue: 0.717647, alpha: 1.000000, hex: "#F9E5B7"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.839216, green: 0.737255, blue: 0.521569, alpha: 1.000000, hex: "#D6BC85"),
            mapRoadPrimary: TvColorRGBA(red: 0.992157, green: 0.964706, blue: 0.890196, alpha: 1.000000, hex: "#FDF6E3"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.866667, green: 0.827451, blue: 0.737255, alpha: 1.000000, hex: "#DDD3BC"),
            mapRoadService: TvColorRGBA(red: 0.952941, green: 0.945098, blue: 0.925490, alpha: 0.749020, hex: "#F3F1ECBF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapSand: TvColorRGBA(red: 0.937255, green: 0.925490, blue: 0.890196, alpha: 1.000000, hex: "#EFECE3"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.917647, green: 0.941176, blue: 0.972549, alpha: 0.850980, hex: "#EAF0F8D9"),
            mapTrack: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapTrackActive: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapWater: TvColorRGBA(red: 0.698039, green: 0.835294, blue: 0.941176, alpha: 1.000000, hex: "#B2D5F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.427451, green: 0.603922, blue: 0.760784, alpha: 0.239216, hex: "#6D9AC23D"),
            mapWaterShallowRim: TvColorRGBA(red: 0.831373, green: 0.917647, blue: 0.984314, alpha: 0.478431, hex: "#D4EAFB7A"),
            mapWaterStroke: TvColorRGBA(red: 0.482353, green: 0.658824, blue: 0.807843, alpha: 1.000000, hex: "#7BA8CE")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.11,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.09,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.05,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alabasterDark = TvTheme(
        preset: .alabaster,
        mode: .atlasDark,
        isDarkAppearance: true,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceAtlasDock: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCanvas: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceDock: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceElevated: TvColorRGBA(red: 0.094118, green: 0.117647, blue: 0.164706, alpha: 1.000000, hex: "#181E2A"),
            surfaceGlass: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 0.780392, hex: "#11151EC7"),
            surfaceGlassBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.180392, hex: "#FFFFFF2E"),
            surfaceGlassStroke: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceHudBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceHudCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceInversePill: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            surfacePrimary: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceScrim: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.639216, hex: "#020408A3"),
            surfaceSunken: TvColorRGBA(red: 0.050980, green: 0.062745, blue: 0.090196, alpha: 1.000000, hex: "#0D1017"),
            borderAtlasSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderControl: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderFocus: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            borderSeparator: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderStrong: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            inkDisabled: TvColorRGBA(red: 0.305882, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4E586B"),
            inkInverse: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            inkMuted: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            inkOnAccent: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            inkPrimary: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            inkSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            inkTertiary: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            accentAmber: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberBorder: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberInk: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            accentAmberTint: TvColorRGBA(red: 0.176471, green: 0.133333, blue: 0.050980, alpha: 1.000000, hex: "#2D220D"),
            accentCobaltTint: TvColorRGBA(red: 0.062745, green: 0.117647, blue: 0.219608, alpha: 1.000000, hex: "#101E38"),
            accentCorridor: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            accentFogGlow: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            accentPrimary: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentPrimaryPressed: TvColorRGBA(red: 0.227451, green: 0.501961, blue: 0.921569, alpha: 1.000000, hex: "#3A80EB"),
            accentPrimarySoft: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentPrimaryTint: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentRecordGreen: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            accentRecordGreenTint: TvColorRGBA(red: 0.058824, green: 0.160784, blue: 0.129412, alpha: 1.000000, hex: "#0F2921"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.470588, blue: 0.588235, alpha: 0.749020, hex: "#647896BF"),
            accentRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            accentRoutePrimary: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            accentSecondary: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            accentSecondarySoft: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.141176, hex: "#2DD4BF24"),
            accentTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            accentTimerRedTint: TvColorRGBA(red: 0.196078, green: 0.082353, blue: 0.109804, alpha: 1.000000, hex: "#32151C"),
            statusDanger: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            statusDangerSoft: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            statusOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            statusOkSoft: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            statusWarn: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            statusWarnSoft: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            hudClimbHigh: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudClimbLow: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudClimbMed: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            hudManeuverArrow: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudManeuverBg: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudManeuverInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudMetricAccent: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            hudTimerAccent: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            wearOkTint: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            wearOverdue: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOverdueTint: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            wearSoon: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            wearSoonTint: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            mapBridgeCasing: TvColorRGBA(red: 0.023529, green: 0.031373, blue: 0.054902, alpha: 1.000000, hex: "#06080E"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.321569, hex: "#00000052"),
            mapBuilding: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingHigh: TvColorRGBA(red: 0.145098, green: 0.196078, blue: 0.294118, alpha: 1.000000, hex: "#25324B"),
            mapBuildingLow: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.180392, alpha: 1.000000, hex: "#161E2E"),
            mapBuildingMid: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingOutline: TvColorRGBA(red: 0.180392, green: 0.239216, blue: 0.349020, alpha: 0.650980, hex: "#2E3D59A6"),
            mapBuildingShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.035294, alpha: 0.380392, hex: "#02040961"),
            mapContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapCorridorStroke: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapCycleway: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.780392, hex: "#2DD4BFC7"),
            mapFog: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogCloudMacro: TvColorRGBA(red: 0.454902, green: 0.572549, blue: 0.768627, alpha: 0.929412, hex: "#7492C4ED"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.090196, green: 0.137255, blue: 0.231373, alpha: 1.000000, hex: "#17233B"),
            mapFogCloudRim: TvColorRGBA(red: 0.274510, green: 0.380392, blue: 0.560784, alpha: 0.321569, hex: "#46618F52"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.050980, green: 0.082353, blue: 0.156863, alpha: 1.000000, hex: "#0D1528"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.207843, green: 0.286275, blue: 0.431373, alpha: 1.000000, hex: "#35496E"),
            mapFogCloudWisp: TvColorRGBA(red: 0.321569, green: 0.447059, blue: 0.658824, alpha: 0.678431, hex: "#5272A8AD"),
            mapFogFill: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.200000, hex: "#2DD4BF33"),
            mapForest: TvColorRGBA(red: 0.050980, green: 0.121569, blue: 0.101961, alpha: 1.000000, hex: "#0D1F1A"),
            mapForestOutline: TvColorRGBA(red: 0.113725, green: 0.231373, blue: 0.196078, alpha: 0.278431, hex: "#1D3B3247"),
            mapFrontierHalo: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            mapFrontierStroke: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapGrass: TvColorRGBA(red: 0.078431, green: 0.160784, blue: 0.133333, alpha: 1.000000, hex: "#142922"),
            mapGround: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLabelHalo: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.921569, hex: "#090B10EB"),
            mapLabelPark: TvColorRGBA(red: 0.368627, green: 0.831373, blue: 0.658824, alpha: 1.000000, hex: "#5ED4A8"),
            mapLabelPrimary: TvColorRGBA(red: 0.901961, green: 0.925490, blue: 0.960784, alpha: 1.000000, hex: "#E6ECF5"),
            mapLabelSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            mapLabelTransit: TvColorRGBA(red: 0.650980, green: 0.705882, blue: 0.788235, alpha: 1.000000, hex: "#A6B4C9"),
            mapLabelWater: TvColorRGBA(red: 0.462745, green: 0.737255, blue: 0.937255, alpha: 1.000000, hex: "#76BCEF"),
            mapLand: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.058824, green: 0.078431, blue: 0.125490, alpha: 1.000000, hex: "#0F1420"),
            mapLanduseResidential: TvColorRGBA(red: 0.066667, green: 0.090196, blue: 0.149020, alpha: 1.000000, hex: "#111726"),
            mapLightSun: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.972549, alpha: 1.000000, hex: "#8AB4F8"),
            mapPark: TvColorRGBA(red: 0.070588, green: 0.152941, blue: 0.129412, alpha: 1.000000, hex: "#122721"),
            mapPath: TvColorRGBA(red: 0.180392, green: 0.254902, blue: 0.321569, alpha: 1.000000, hex: "#2E4152"),
            mapPinBorder: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            mapPinFill: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapPinInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            mapPlannedRoute: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapPrivacyZone: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.180392, hex: "#2DD4BF2E"),
            mapRail: TvColorRGBA(red: 0.168627, green: 0.207843, blue: 0.282353, alpha: 1.000000, hex: "#2B3548"),
            mapReliefContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapReliefHighlight: TvColorRGBA(red: 0.278431, green: 0.364706, blue: 0.521569, alpha: 0.141176, hex: "#475D8524"),
            mapReliefShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.321569, hex: "#02040852"),
            mapReliefTerrace: TvColorRGBA(red: 0.094118, green: 0.137255, blue: 0.211765, alpha: 1.000000, hex: "#182336"),
            mapReliefTintHigh: TvColorRGBA(red: 0.137255, green: 0.196078, blue: 0.301961, alpha: 0.141176, hex: "#23324D24"),
            mapRoadCasing: TvColorRGBA(red: 0.047059, green: 0.066667, blue: 0.109804, alpha: 1.000000, hex: "#0C111C"),
            mapRoadFill: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMajor: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMinor: TvColorRGBA(red: 0.094118, green: 0.125490, blue: 0.188235, alpha: 1.000000, hex: "#182030"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.047059, green: 0.062745, blue: 0.094118, alpha: 1.000000, hex: "#0C1018"),
            mapRoadMotorway: TvColorRGBA(red: 0.200000, green: 0.254902, blue: 0.360784, alpha: 1.000000, hex: "#33415C"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.031373, green: 0.047059, blue: 0.082353, alpha: 1.000000, hex: "#080C15"),
            mapRoadPrimary: TvColorRGBA(red: 0.156863, green: 0.203922, blue: 0.294118, alpha: 1.000000, hex: "#28344B"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.039216, green: 0.054902, blue: 0.094118, alpha: 1.000000, hex: "#0A0E18"),
            mapRoadService: TvColorRGBA(red: 0.074510, green: 0.101961, blue: 0.156863, alpha: 0.690196, hex: "#131A28B0"),
            mapRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            mapRouteHighlight: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapRouteStroke: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapSand: TvColorRGBA(red: 0.101961, green: 0.117647, blue: 0.149020, alpha: 1.000000, hex: "#1A1E26"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.043137, green: 0.074510, blue: 0.141176, alpha: 0.921569, hex: "#0B1324EB"),
            mapTrack: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapTrackActive: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapWater: TvColorRGBA(red: 0.047059, green: 0.125490, blue: 0.219608, alpha: 1.000000, hex: "#0C2038"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.023529, green: 0.074510, blue: 0.149020, alpha: 0.321569, hex: "#06132652"),
            mapWaterShallowRim: TvColorRGBA(red: 0.094118, green: 0.231373, blue: 0.388235, alpha: 0.478431, hex: "#183B637A"),
            mapWaterStroke: TvColorRGBA(red: 0.141176, green: 0.317647, blue: 0.501961, alpha: 1.000000, hex: "#245180")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.48,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.42,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alabasterSunlightHud = TvTheme(
        preset: .alabaster,
        mode: .sunlightHud,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCanvas: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.949020, green: 0.956863, blue: 0.972549, alpha: 1.000000, hex: "#F2F4F8"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.980392, hex: "#FFFFFFFA"),
            surfaceGlassBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.000000, hex: "#FFFFFF00"),
            surfaceGlassStroke: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceHudBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.549020, hex: "#0000008C"),
            surfaceSunken: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 1.000000, hex: "#EEF1F6"),
            borderAtlasSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderControl: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            borderSeparator: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderStrong: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            inkDisabled: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 1.000000, hex: "#6B7280"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            inkSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            inkTertiary: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            accentAmber: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            accentAmberBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberInk: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogGlow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.109804, blue: 0.349020, alpha: 1.000000, hex: "#001C59"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentRecordGreen: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.901961, hex: "#374151E6"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentSecondary: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            accentSecondarySoft: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 0.141176, hex: "#9A340024"),
            accentTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            statusDangerSoft: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            statusOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            statusOkSoft: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            statusWarn: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            statusWarnSoft: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            hudClimbHigh: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudClimbLow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudClimbMed: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            hudTimerAccent: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            wearOkTint: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            wearOverdue: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOverdueTint: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            wearSoon: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            wearSoonTint: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            mapBridgeCasing: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 1.000000, hex: "#64748B"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapBuilding: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingHigh: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingLow: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingMid: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingOutline: TvColorRGBA(red: 0.682353, green: 0.725490, blue: 0.780392, alpha: 1.000000, hex: "#AEB9C7"),
            mapBuildingShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapCycleway: TvColorRGBA(red: 0.043137, green: 0.419608, blue: 0.274510, alpha: 1.000000, hex: "#0B6B46"),
            mapFog: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogCloudMacro: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudWisp: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogFill: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapForest: TvColorRGBA(red: 0.796078, green: 0.878431, blue: 0.800000, alpha: 1.000000, hex: "#CBE0CC"),
            mapForestOutline: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFrontierHalo: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            mapFrontierStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapGrass: TvColorRGBA(red: 0.898039, green: 0.945098, blue: 0.898039, alpha: 1.000000, hex: "#E5F1E5"),
            mapGround: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLabelHalo: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapLabelPark: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            mapLabelPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapLabelSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelTransit: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelWater: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.450980, alpha: 1.000000, hex: "#003D73"),
            mapLand: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.929412, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EDF0F5"),
            mapLanduseResidential: TvColorRGBA(red: 0.956863, green: 0.964706, blue: 0.976471, alpha: 1.000000, hex: "#F4F6F9"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPark: TvColorRGBA(red: 0.862745, green: 0.921569, blue: 0.862745, alpha: 1.000000, hex: "#DCEBDC"),
            mapPath: TvColorRGBA(red: 0.486275, green: 0.529412, blue: 0.596078, alpha: 1.000000, hex: "#7C8798"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPrivacyZone: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.160784, hex: "#004D3329"),
            mapRail: TvColorRGBA(red: 0.482353, green: 0.521569, blue: 0.580392, alpha: 1.000000, hex: "#7B8594"),
            mapReliefContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.301961, hex: "#FFFFFF4D"),
            mapReliefShadow: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.141176, hex: "#37415124"),
            mapReliefTerrace: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.101961, hex: "#CBD5E11A"),
            mapRoadCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.803922, alpha: 1.000000, hex: "#B4BFCD"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.898039, green: 0.913725, blue: 0.941176, alpha: 1.000000, hex: "#E5E9F0"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.760784, green: 0.796078, blue: 0.839216, alpha: 1.000000, hex: "#C2CBD6"),
            mapRoadMotorway: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.580392, green: 0.639216, blue: 0.721569, alpha: 1.000000, hex: "#94A3B8"),
            mapRoadPrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.639216, green: 0.694118, blue: 0.760784, alpha: 1.000000, hex: "#A3B1C2"),
            mapRoadService: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 0.749020, hex: "#EEF1F6BF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapSand: TvColorRGBA(red: 0.941176, green: 0.937255, blue: 0.905882, alpha: 1.000000, hex: "#F0EFE7"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapTrack: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapTrackActive: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapWater: TvColorRGBA(red: 0.701961, green: 0.831373, blue: 0.941176, alpha: 1.000000, hex: "#B3D4F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterShallowRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterStroke: TvColorRGBA(red: 0.474510, green: 0.705882, blue: 0.886275, alpha: 1.000000, hex: "#79B4E2")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alpineLight = TvTheme(
        preset: .alpine,
        mode: .atlasLight,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            surfaceAtlasDock: TvColorRGBA(red: 0.933333, green: 0.949020, blue: 0.933333, alpha: 1.000000, hex: "#EEF2EE"),
            surfaceBase: TvColorRGBA(red: 0.933333, green: 0.949020, blue: 0.933333, alpha: 1.000000, hex: "#EEF2EE"),
            surfaceCanvas: TvColorRGBA(red: 0.933333, green: 0.949020, blue: 0.933333, alpha: 1.000000, hex: "#EEF2EE"),
            surfaceCard: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            surfaceDock: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            surfaceElevated: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceGlass: TvColorRGBA(red: 0.972549, green: 0.980392, blue: 0.968627, alpha: 0.800000, hex: "#F8FAF7CC"),
            surfaceGlassBorder: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.101961, hex: "#101C171A"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.878431, hex: "#FFFFFFE0"),
            surfaceGlassStroke: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.101961, hex: "#101C171A"),
            surfaceHudBase: TvColorRGBA(red: 0.933333, green: 0.949020, blue: 0.933333, alpha: 1.000000, hex: "#EEF2EE"),
            surfaceHudCard: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            surfaceInversePill: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            surfacePrimary: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            surfaceScrim: TvColorRGBA(red: 0.043137, green: 0.078431, blue: 0.062745, alpha: 0.400000, hex: "#0B141066"),
            surfaceSunken: TvColorRGBA(red: 0.886275, green: 0.909804, blue: 0.886275, alpha: 1.000000, hex: "#E2E8E2"),
            borderAtlasSubtle: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.078431, hex: "#101C1714"),
            borderControl: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.180392, hex: "#101C172E"),
            borderFocus: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            borderSeparator: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.078431, hex: "#101C1714"),
            borderStrong: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.180392, hex: "#101C172E"),
            borderSubtle: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 0.078431, hex: "#101C1714"),
            inkDisabled: TvColorRGBA(red: 0.552941, green: 0.619608, blue: 0.584314, alpha: 1.000000, hex: "#8D9E95"),
            inkInverse: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            inkMuted: TvColorRGBA(red: 0.325490, green: 0.396078, blue: 0.364706, alpha: 1.000000, hex: "#53655D"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            inkSecondary: TvColorRGBA(red: 0.247059, green: 0.325490, blue: 0.290196, alpha: 1.000000, hex: "#3F534A"),
            inkTertiary: TvColorRGBA(red: 0.325490, green: 0.396078, blue: 0.364706, alpha: 1.000000, hex: "#53655D"),
            accentAmber: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 1.000000, hex: "#A8590A"),
            accentAmberBorder: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 1.000000, hex: "#A8590A"),
            accentAmberInk: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            accentFogFrontier: TvColorRGBA(red: 0.784314, green: 0.352941, blue: 0.090196, alpha: 0.878431, hex: "#C85A17E0"),
            accentFogGlow: TvColorRGBA(red: 0.831373, green: 0.396078, blue: 0.133333, alpha: 0.219608, hex: "#D4652238"),
            accentPrimary: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            accentPrimaryPressed: TvColorRGBA(red: 0.031373, green: 0.360784, blue: 0.254902, alpha: 1.000000, hex: "#085C41"),
            accentPrimarySoft: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.121569, hex: "#0B75531F"),
            accentPrimaryTint: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.121569, hex: "#0B75531F"),
            accentRecordGreen: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.360784, green: 0.450980, blue: 0.411765, alpha: 0.749020, hex: "#5C7369BF"),
            accentRouteCasing: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 0.949020, hex: "#FAFBF9F2"),
            accentRoutePrimary: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            accentSecondary: TvColorRGBA(red: 0.721569, green: 0.305882, blue: 0.078431, alpha: 1.000000, hex: "#B84E14"),
            accentSecondarySoft: TvColorRGBA(red: 0.721569, green: 0.305882, blue: 0.078431, alpha: 0.129412, hex: "#B84E1421"),
            accentTimerRed: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            statusDangerSoft: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 0.121569, hex: "#BE25321F"),
            statusOk: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            statusOkSoft: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.121569, hex: "#0B75531F"),
            statusWarn: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 1.000000, hex: "#A8590A"),
            statusWarnSoft: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 0.129412, hex: "#A8590A21"),
            hudClimbHigh: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            hudClimbLow: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            hudClimbMed: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 1.000000, hex: "#A8590A"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.721569, green: 0.305882, blue: 0.078431, alpha: 1.000000, hex: "#B84E14"),
            hudTimerAccent: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            hudTimerRed: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            wearOk: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            wearOkTint: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.121569, hex: "#0B75531F"),
            wearOverdue: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 1.000000, hex: "#BE2532"),
            wearOverdueTint: TvColorRGBA(red: 0.745098, green: 0.145098, blue: 0.196078, alpha: 0.121569, hex: "#BE25321F"),
            wearSoon: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 1.000000, hex: "#A8590A"),
            wearSoonTint: TvColorRGBA(red: 0.658824, green: 0.349020, blue: 0.039216, alpha: 0.129412, hex: "#A8590A21"),
            mapBridgeCasing: TvColorRGBA(red: 0.658824, green: 0.717647, blue: 0.674510, alpha: 1.000000, hex: "#A8B7AC"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.141176, hex: "#00000024"),
            mapBuilding: TvColorRGBA(red: 0.870588, green: 0.843137, blue: 0.776471, alpha: 1.000000, hex: "#DED7C6"),
            mapBuildingHigh: TvColorRGBA(red: 0.925490, green: 0.905882, blue: 0.858824, alpha: 1.000000, hex: "#ECE7DB"),
            mapBuildingLow: TvColorRGBA(red: 0.909804, green: 0.882353, blue: 0.815686, alpha: 1.000000, hex: "#E8E1D0"),
            mapBuildingMid: TvColorRGBA(red: 0.870588, green: 0.843137, blue: 0.776471, alpha: 1.000000, hex: "#DED7C6"),
            mapBuildingOutline: TvColorRGBA(red: 0.780392, green: 0.749020, blue: 0.662745, alpha: 1.000000, hex: "#C7BFA9"),
            mapBuildingShadow: TvColorRGBA(red: 0.105882, green: 0.160784, blue: 0.121569, alpha: 0.109804, hex: "#1B291F1C"),
            mapContour: TvColorRGBA(red: 0.431373, green: 0.313725, blue: 0.203922, alpha: 1.000000, hex: "#6E5034"),
            mapCorridorStroke: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            mapCycleway: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.949020, hex: "#0B7553F2"),
            mapFog: TvColorRGBA(red: 0.839216, green: 0.886275, blue: 0.850980, alpha: 0.211765, hex: "#D6E2D936"),
            mapFogCloudMacro: TvColorRGBA(red: 1.000000, green: 0.992157, blue: 0.968627, alpha: 0.949020, hex: "#FFFDF7F2"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.933333, green: 0.952941, blue: 0.925490, alpha: 1.000000, hex: "#EEF3EC"),
            mapFogCloudRim: TvColorRGBA(red: 0.968627, green: 0.980392, blue: 0.960784, alpha: 0.321569, hex: "#F7FAF552"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.721569, green: 0.796078, blue: 0.756863, alpha: 1.000000, hex: "#B8CBC1"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 1.000000, green: 0.992157, blue: 0.968627, alpha: 1.000000, hex: "#FFFDF7"),
            mapFogCloudWisp: TvColorRGBA(red: 0.941176, green: 0.960784, blue: 0.933333, alpha: 0.701961, hex: "#F0F5EEB3"),
            mapFogFill: TvColorRGBA(red: 0.839216, green: 0.886275, blue: 0.850980, alpha: 0.211765, hex: "#D6E2D936"),
            mapFogFrontier: TvColorRGBA(red: 0.784314, green: 0.352941, blue: 0.090196, alpha: 0.878431, hex: "#C85A17E0"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.831373, green: 0.396078, blue: 0.133333, alpha: 0.160784, hex: "#D4652229"),
            mapForest: TvColorRGBA(red: 0.650980, green: 0.796078, blue: 0.639216, alpha: 1.000000, hex: "#A6CBA3"),
            mapForestOutline: TvColorRGBA(red: 0.533333, green: 0.701961, blue: 0.521569, alpha: 0.278431, hex: "#88B38547"),
            mapFrontierHalo: TvColorRGBA(red: 0.831373, green: 0.396078, blue: 0.133333, alpha: 0.219608, hex: "#D4652238"),
            mapFrontierStroke: TvColorRGBA(red: 0.784314, green: 0.352941, blue: 0.090196, alpha: 0.878431, hex: "#C85A17E0"),
            mapGrass: TvColorRGBA(red: 0.850980, green: 0.925490, blue: 0.807843, alpha: 1.000000, hex: "#D9ECCE"),
            mapGround: TvColorRGBA(red: 0.949020, green: 0.937255, blue: 0.898039, alpha: 1.000000, hex: "#F2EFE5"),
            mapLabelHalo: TvColorRGBA(red: 0.937255, green: 0.949020, blue: 0.929412, alpha: 0.921569, hex: "#EFF2EDEB"),
            mapLabelPark: TvColorRGBA(red: 0.043137, green: 0.384314, blue: 0.266667, alpha: 1.000000, hex: "#0B6244"),
            mapLabelPrimary: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            mapLabelSecondary: TvColorRGBA(red: 0.247059, green: 0.325490, blue: 0.290196, alpha: 1.000000, hex: "#3F534A"),
            mapLabelTransit: TvColorRGBA(red: 0.219608, green: 0.298039, blue: 0.262745, alpha: 1.000000, hex: "#384C43"),
            mapLabelWater: TvColorRGBA(red: 0.070588, green: 0.301961, blue: 0.431373, alpha: 1.000000, hex: "#124D6E"),
            mapLand: TvColorRGBA(red: 0.949020, green: 0.937255, blue: 0.898039, alpha: 1.000000, hex: "#F2EFE5"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.815686, alpha: 1.000000, hex: "#E2DDD0"),
            mapLanduseResidential: TvColorRGBA(red: 0.917647, green: 0.898039, blue: 0.847059, alpha: 1.000000, hex: "#EAE5D8"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 0.976471, blue: 0.933333, alpha: 1.000000, hex: "#FFF9EE"),
            mapPark: TvColorRGBA(red: 0.764706, green: 0.874510, blue: 0.737255, alpha: 1.000000, hex: "#C3DFBC"),
            mapPath: TvColorRGBA(red: 0.658824, green: 0.517647, blue: 0.352941, alpha: 1.000000, hex: "#A8845A"),
            mapPinBorder: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 1.000000, hex: "#FAFBF9"),
            mapPinFill: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            mapPrivacyZone: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 0.160784, hex: "#0B755329"),
            mapRail: TvColorRGBA(red: 0.588235, green: 0.647059, blue: 0.607843, alpha: 1.000000, hex: "#96A59B"),
            mapReliefContour: TvColorRGBA(red: 0.431373, green: 0.313725, blue: 0.203922, alpha: 1.000000, hex: "#6E5034"),
            mapReliefHighlight: TvColorRGBA(red: 0.980392, green: 0.988235, blue: 0.972549, alpha: 0.278431, hex: "#FAFCF847"),
            mapReliefShadow: TvColorRGBA(red: 0.270588, green: 0.345098, blue: 0.298039, alpha: 0.168627, hex: "#45584C2B"),
            mapReliefTerrace: TvColorRGBA(red: 0.870588, green: 0.847059, blue: 0.772549, alpha: 1.000000, hex: "#DED8C5"),
            mapReliefTintHigh: TvColorRGBA(red: 0.721569, green: 0.780392, blue: 0.737255, alpha: 0.141176, hex: "#B8C7BC24"),
            mapRoadCasing: TvColorRGBA(red: 0.807843, green: 0.780392, blue: 0.713725, alpha: 1.000000, hex: "#CEC7B6"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 0.992157, blue: 0.968627, alpha: 1.000000, hex: "#FFFDF7"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 0.992157, blue: 0.968627, alpha: 1.000000, hex: "#FFFDF7"),
            mapRoadMinor: TvColorRGBA(red: 0.968627, green: 0.956863, blue: 0.925490, alpha: 1.000000, hex: "#F7F4EC"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.862745, green: 0.890196, blue: 0.858824, alpha: 1.000000, hex: "#DCE3DB"),
            mapRoadMotorway: TvColorRGBA(red: 0.956863, green: 0.850980, blue: 0.603922, alpha: 1.000000, hex: "#F4D99A"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.807843, green: 0.686275, blue: 0.419608, alpha: 1.000000, hex: "#CEAF6B"),
            mapRoadPrimary: TvColorRGBA(red: 0.980392, green: 0.941176, blue: 0.811765, alpha: 1.000000, hex: "#FAF0CF"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.831373, green: 0.780392, blue: 0.619608, alpha: 1.000000, hex: "#D4C79E"),
            mapRoadService: TvColorRGBA(red: 0.937255, green: 0.917647, blue: 0.878431, alpha: 0.721569, hex: "#EFEAE0B8"),
            mapRouteCasing: TvColorRGBA(red: 0.980392, green: 0.984314, blue: 0.976471, alpha: 0.949020, hex: "#FAFBF9F2"),
            mapRouteHighlight: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            mapRouteStroke: TvColorRGBA(red: 0.043137, green: 0.458824, blue: 0.325490, alpha: 1.000000, hex: "#0B7553"),
            mapSand: TvColorRGBA(red: 0.921569, green: 0.909804, blue: 0.862745, alpha: 1.000000, hex: "#EBE8DC"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.909804, alpha: 0.878431, hex: "#E6EFE8E0"),
            mapTrack: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            mapTrackActive: TvColorRGBA(red: 0.062745, green: 0.109804, blue: 0.090196, alpha: 1.000000, hex: "#101C17"),
            mapWater: TvColorRGBA(red: 0.596078, green: 0.788235, blue: 0.874510, alpha: 1.000000, hex: "#98C9DF"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.313725, green: 0.537255, blue: 0.658824, alpha: 0.239216, hex: "#5089A83D"),
            mapWaterShallowRim: TvColorRGBA(red: 0.752941, green: 0.886275, blue: 0.941176, alpha: 0.478431, hex: "#C0E2F07A"),
            mapWaterStroke: TvColorRGBA(red: 0.376471, green: 0.596078, blue: 0.709804, alpha: 1.000000, hex: "#6098B5")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.11,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.09,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.05,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alpineDark = TvTheme(
        preset: .alpine,
        mode: .atlasDark,
        isDarkAppearance: true,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceAtlasDock: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCanvas: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceDock: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceElevated: TvColorRGBA(red: 0.094118, green: 0.117647, blue: 0.164706, alpha: 1.000000, hex: "#181E2A"),
            surfaceGlass: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 0.780392, hex: "#11151EC7"),
            surfaceGlassBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.180392, hex: "#FFFFFF2E"),
            surfaceGlassStroke: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceHudBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceHudCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceInversePill: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            surfacePrimary: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceScrim: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.639216, hex: "#020408A3"),
            surfaceSunken: TvColorRGBA(red: 0.050980, green: 0.062745, blue: 0.090196, alpha: 1.000000, hex: "#0D1017"),
            borderAtlasSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderControl: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderFocus: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            borderSeparator: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderStrong: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            inkDisabled: TvColorRGBA(red: 0.305882, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4E586B"),
            inkInverse: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            inkMuted: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            inkOnAccent: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            inkPrimary: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            inkSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            inkTertiary: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            accentAmber: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberBorder: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberInk: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            accentAmberTint: TvColorRGBA(red: 0.176471, green: 0.133333, blue: 0.050980, alpha: 1.000000, hex: "#2D220D"),
            accentCobaltTint: TvColorRGBA(red: 0.062745, green: 0.117647, blue: 0.219608, alpha: 1.000000, hex: "#101E38"),
            accentCorridor: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            accentFogGlow: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            accentPrimary: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentPrimaryPressed: TvColorRGBA(red: 0.227451, green: 0.501961, blue: 0.921569, alpha: 1.000000, hex: "#3A80EB"),
            accentPrimarySoft: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentPrimaryTint: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentRecordGreen: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            accentRecordGreenTint: TvColorRGBA(red: 0.058824, green: 0.160784, blue: 0.129412, alpha: 1.000000, hex: "#0F2921"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.470588, blue: 0.588235, alpha: 0.749020, hex: "#647896BF"),
            accentRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            accentRoutePrimary: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            accentSecondary: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            accentSecondarySoft: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.141176, hex: "#2DD4BF24"),
            accentTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            accentTimerRedTint: TvColorRGBA(red: 0.196078, green: 0.082353, blue: 0.109804, alpha: 1.000000, hex: "#32151C"),
            statusDanger: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            statusDangerSoft: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            statusOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            statusOkSoft: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            statusWarn: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            statusWarnSoft: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            hudClimbHigh: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudClimbLow: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudClimbMed: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            hudManeuverArrow: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudManeuverBg: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudManeuverInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudMetricAccent: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            hudTimerAccent: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            wearOkTint: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            wearOverdue: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOverdueTint: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            wearSoon: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            wearSoonTint: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            mapBridgeCasing: TvColorRGBA(red: 0.023529, green: 0.031373, blue: 0.054902, alpha: 1.000000, hex: "#06080E"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.321569, hex: "#00000052"),
            mapBuilding: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingHigh: TvColorRGBA(red: 0.145098, green: 0.196078, blue: 0.294118, alpha: 1.000000, hex: "#25324B"),
            mapBuildingLow: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.180392, alpha: 1.000000, hex: "#161E2E"),
            mapBuildingMid: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingOutline: TvColorRGBA(red: 0.180392, green: 0.239216, blue: 0.349020, alpha: 0.650980, hex: "#2E3D59A6"),
            mapBuildingShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.035294, alpha: 0.380392, hex: "#02040961"),
            mapContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapCorridorStroke: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapCycleway: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.780392, hex: "#2DD4BFC7"),
            mapFog: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogCloudMacro: TvColorRGBA(red: 0.454902, green: 0.572549, blue: 0.768627, alpha: 0.929412, hex: "#7492C4ED"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.090196, green: 0.137255, blue: 0.231373, alpha: 1.000000, hex: "#17233B"),
            mapFogCloudRim: TvColorRGBA(red: 0.274510, green: 0.380392, blue: 0.560784, alpha: 0.321569, hex: "#46618F52"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.050980, green: 0.082353, blue: 0.156863, alpha: 1.000000, hex: "#0D1528"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.207843, green: 0.286275, blue: 0.431373, alpha: 1.000000, hex: "#35496E"),
            mapFogCloudWisp: TvColorRGBA(red: 0.321569, green: 0.447059, blue: 0.658824, alpha: 0.678431, hex: "#5272A8AD"),
            mapFogFill: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.200000, hex: "#2DD4BF33"),
            mapForest: TvColorRGBA(red: 0.050980, green: 0.121569, blue: 0.101961, alpha: 1.000000, hex: "#0D1F1A"),
            mapForestOutline: TvColorRGBA(red: 0.113725, green: 0.231373, blue: 0.196078, alpha: 0.278431, hex: "#1D3B3247"),
            mapFrontierHalo: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            mapFrontierStroke: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapGrass: TvColorRGBA(red: 0.078431, green: 0.160784, blue: 0.133333, alpha: 1.000000, hex: "#142922"),
            mapGround: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLabelHalo: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.921569, hex: "#090B10EB"),
            mapLabelPark: TvColorRGBA(red: 0.368627, green: 0.831373, blue: 0.658824, alpha: 1.000000, hex: "#5ED4A8"),
            mapLabelPrimary: TvColorRGBA(red: 0.901961, green: 0.925490, blue: 0.960784, alpha: 1.000000, hex: "#E6ECF5"),
            mapLabelSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            mapLabelTransit: TvColorRGBA(red: 0.650980, green: 0.705882, blue: 0.788235, alpha: 1.000000, hex: "#A6B4C9"),
            mapLabelWater: TvColorRGBA(red: 0.462745, green: 0.737255, blue: 0.937255, alpha: 1.000000, hex: "#76BCEF"),
            mapLand: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.058824, green: 0.078431, blue: 0.125490, alpha: 1.000000, hex: "#0F1420"),
            mapLanduseResidential: TvColorRGBA(red: 0.066667, green: 0.090196, blue: 0.149020, alpha: 1.000000, hex: "#111726"),
            mapLightSun: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.972549, alpha: 1.000000, hex: "#8AB4F8"),
            mapPark: TvColorRGBA(red: 0.070588, green: 0.152941, blue: 0.129412, alpha: 1.000000, hex: "#122721"),
            mapPath: TvColorRGBA(red: 0.180392, green: 0.254902, blue: 0.321569, alpha: 1.000000, hex: "#2E4152"),
            mapPinBorder: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            mapPinFill: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapPinInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            mapPlannedRoute: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapPrivacyZone: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.180392, hex: "#2DD4BF2E"),
            mapRail: TvColorRGBA(red: 0.168627, green: 0.207843, blue: 0.282353, alpha: 1.000000, hex: "#2B3548"),
            mapReliefContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapReliefHighlight: TvColorRGBA(red: 0.278431, green: 0.364706, blue: 0.521569, alpha: 0.141176, hex: "#475D8524"),
            mapReliefShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.321569, hex: "#02040852"),
            mapReliefTerrace: TvColorRGBA(red: 0.094118, green: 0.137255, blue: 0.211765, alpha: 1.000000, hex: "#182336"),
            mapReliefTintHigh: TvColorRGBA(red: 0.137255, green: 0.196078, blue: 0.301961, alpha: 0.141176, hex: "#23324D24"),
            mapRoadCasing: TvColorRGBA(red: 0.047059, green: 0.066667, blue: 0.109804, alpha: 1.000000, hex: "#0C111C"),
            mapRoadFill: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMajor: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMinor: TvColorRGBA(red: 0.094118, green: 0.125490, blue: 0.188235, alpha: 1.000000, hex: "#182030"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.047059, green: 0.062745, blue: 0.094118, alpha: 1.000000, hex: "#0C1018"),
            mapRoadMotorway: TvColorRGBA(red: 0.200000, green: 0.254902, blue: 0.360784, alpha: 1.000000, hex: "#33415C"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.031373, green: 0.047059, blue: 0.082353, alpha: 1.000000, hex: "#080C15"),
            mapRoadPrimary: TvColorRGBA(red: 0.156863, green: 0.203922, blue: 0.294118, alpha: 1.000000, hex: "#28344B"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.039216, green: 0.054902, blue: 0.094118, alpha: 1.000000, hex: "#0A0E18"),
            mapRoadService: TvColorRGBA(red: 0.074510, green: 0.101961, blue: 0.156863, alpha: 0.690196, hex: "#131A28B0"),
            mapRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            mapRouteHighlight: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapRouteStroke: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapSand: TvColorRGBA(red: 0.101961, green: 0.117647, blue: 0.149020, alpha: 1.000000, hex: "#1A1E26"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.043137, green: 0.074510, blue: 0.141176, alpha: 0.921569, hex: "#0B1324EB"),
            mapTrack: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapTrackActive: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapWater: TvColorRGBA(red: 0.047059, green: 0.125490, blue: 0.219608, alpha: 1.000000, hex: "#0C2038"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.023529, green: 0.074510, blue: 0.149020, alpha: 0.321569, hex: "#06132652"),
            mapWaterShallowRim: TvColorRGBA(red: 0.094118, green: 0.231373, blue: 0.388235, alpha: 0.478431, hex: "#183B637A"),
            mapWaterStroke: TvColorRGBA(red: 0.141176, green: 0.317647, blue: 0.501961, alpha: 1.000000, hex: "#245180")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.48,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.42,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let alpineSunlightHud = TvTheme(
        preset: .alpine,
        mode: .sunlightHud,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCanvas: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.949020, green: 0.956863, blue: 0.972549, alpha: 1.000000, hex: "#F2F4F8"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.980392, hex: "#FFFFFFFA"),
            surfaceGlassBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.000000, hex: "#FFFFFF00"),
            surfaceGlassStroke: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceHudBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.549020, hex: "#0000008C"),
            surfaceSunken: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 1.000000, hex: "#EEF1F6"),
            borderAtlasSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderControl: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            borderSeparator: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderStrong: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            inkDisabled: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 1.000000, hex: "#6B7280"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            inkSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            inkTertiary: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            accentAmber: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            accentAmberBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberInk: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogGlow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.109804, blue: 0.349020, alpha: 1.000000, hex: "#001C59"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentRecordGreen: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.901961, hex: "#374151E6"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentSecondary: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            accentSecondarySoft: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 0.141176, hex: "#9A340024"),
            accentTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            statusDangerSoft: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            statusOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            statusOkSoft: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            statusWarn: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            statusWarnSoft: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            hudClimbHigh: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudClimbLow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudClimbMed: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            hudTimerAccent: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            wearOkTint: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            wearOverdue: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOverdueTint: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            wearSoon: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            wearSoonTint: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            mapBridgeCasing: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 1.000000, hex: "#64748B"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapBuilding: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingHigh: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingLow: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingMid: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingOutline: TvColorRGBA(red: 0.682353, green: 0.725490, blue: 0.780392, alpha: 1.000000, hex: "#AEB9C7"),
            mapBuildingShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapCycleway: TvColorRGBA(red: 0.043137, green: 0.419608, blue: 0.274510, alpha: 1.000000, hex: "#0B6B46"),
            mapFog: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogCloudMacro: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudWisp: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogFill: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapForest: TvColorRGBA(red: 0.796078, green: 0.878431, blue: 0.800000, alpha: 1.000000, hex: "#CBE0CC"),
            mapForestOutline: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFrontierHalo: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            mapFrontierStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapGrass: TvColorRGBA(red: 0.898039, green: 0.945098, blue: 0.898039, alpha: 1.000000, hex: "#E5F1E5"),
            mapGround: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLabelHalo: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapLabelPark: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            mapLabelPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapLabelSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelTransit: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelWater: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.450980, alpha: 1.000000, hex: "#003D73"),
            mapLand: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.929412, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EDF0F5"),
            mapLanduseResidential: TvColorRGBA(red: 0.956863, green: 0.964706, blue: 0.976471, alpha: 1.000000, hex: "#F4F6F9"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPark: TvColorRGBA(red: 0.862745, green: 0.921569, blue: 0.862745, alpha: 1.000000, hex: "#DCEBDC"),
            mapPath: TvColorRGBA(red: 0.486275, green: 0.529412, blue: 0.596078, alpha: 1.000000, hex: "#7C8798"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPrivacyZone: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.160784, hex: "#004D3329"),
            mapRail: TvColorRGBA(red: 0.482353, green: 0.521569, blue: 0.580392, alpha: 1.000000, hex: "#7B8594"),
            mapReliefContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.301961, hex: "#FFFFFF4D"),
            mapReliefShadow: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.141176, hex: "#37415124"),
            mapReliefTerrace: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.101961, hex: "#CBD5E11A"),
            mapRoadCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.803922, alpha: 1.000000, hex: "#B4BFCD"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.898039, green: 0.913725, blue: 0.941176, alpha: 1.000000, hex: "#E5E9F0"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.760784, green: 0.796078, blue: 0.839216, alpha: 1.000000, hex: "#C2CBD6"),
            mapRoadMotorway: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.580392, green: 0.639216, blue: 0.721569, alpha: 1.000000, hex: "#94A3B8"),
            mapRoadPrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.639216, green: 0.694118, blue: 0.760784, alpha: 1.000000, hex: "#A3B1C2"),
            mapRoadService: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 0.749020, hex: "#EEF1F6BF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapSand: TvColorRGBA(red: 0.941176, green: 0.937255, blue: 0.905882, alpha: 1.000000, hex: "#F0EFE7"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapTrack: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapTrackActive: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapWater: TvColorRGBA(red: 0.701961, green: 0.831373, blue: 0.941176, alpha: 1.000000, hex: "#B3D4F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterShallowRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterStroke: TvColorRGBA(red: 0.474510, green: 0.705882, blue: 0.886275, alpha: 1.000000, hex: "#79B4E2")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let obsidianLight = TvTheme(
        preset: .obsidian,
        mode: .atlasLight,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceAtlasDock: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCanvas: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.780392, hex: "#FFFFFFC7"),
            surfaceGlassBorder: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.921569, hex: "#FFFFFFEB"),
            surfaceGlassStroke: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.090196, hex: "#0D111717"),
            surfaceHudBase: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 1.000000, hex: "#F5F7FA"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.360784, hex: "#0D11175C"),
            surfaceSunken: TvColorRGBA(red: 0.921569, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EBF0F5"),
            borderAtlasSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderControl: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            borderSeparator: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            borderStrong: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.160784, hex: "#0D111729"),
            borderSubtle: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 0.070588, hex: "#0D111712"),
            inkDisabled: TvColorRGBA(red: 0.596078, green: 0.635294, blue: 0.701961, alpha: 1.000000, hex: "#98A2B3"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            inkSecondary: TvColorRGBA(red: 0.278431, green: 0.329412, blue: 0.403922, alpha: 1.000000, hex: "#475467"),
            inkTertiary: TvColorRGBA(red: 0.388235, green: 0.427451, blue: 0.494118, alpha: 1.000000, hex: "#636D7E"),
            accentAmber: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberBorder: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            accentAmberInk: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            accentFogGlow: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.721569, alpha: 1.000000, hex: "#003DB8"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 0.109804, hex: "#0052E61C"),
            accentRecordGreen: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 0.721569, hex: "#64748BB8"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            accentSecondary: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            accentSecondarySoft: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 0.121569, hex: "#C946121F"),
            accentTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            statusDangerSoft: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            statusOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            statusOkSoft: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            statusWarn: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            statusWarnSoft: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            hudClimbHigh: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudClimbLow: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            hudClimbMed: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.788235, green: 0.274510, blue: 0.070588, alpha: 1.000000, hex: "#C94612"),
            hudTimerAccent: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            hudTimerRed: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOk: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 1.000000, hex: "#0E7A55"),
            wearOkTint: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.121569, hex: "#0E7A551F"),
            wearOverdue: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 1.000000, hex: "#C81E32"),
            wearOverdueTint: TvColorRGBA(red: 0.784314, green: 0.117647, blue: 0.196078, alpha: 0.121569, hex: "#C81E321F"),
            wearSoon: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 1.000000, hex: "#B25E09"),
            wearSoonTint: TvColorRGBA(red: 0.698039, green: 0.368627, blue: 0.035294, alpha: 0.129412, hex: "#B25E0921"),
            mapBridgeCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.807843, alpha: 1.000000, hex: "#B4BFCE"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.141176, hex: "#00000024"),
            mapBuilding: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingHigh: TvColorRGBA(red: 0.945098, green: 0.933333, blue: 0.909804, alpha: 1.000000, hex: "#F1EEE8"),
            mapBuildingLow: TvColorRGBA(red: 0.917647, green: 0.898039, blue: 0.854902, alpha: 1.000000, hex: "#EAE5DA"),
            mapBuildingMid: TvColorRGBA(red: 0.886275, green: 0.866667, blue: 0.827451, alpha: 1.000000, hex: "#E2DDD3"),
            mapBuildingOutline: TvColorRGBA(red: 0.811765, green: 0.788235, blue: 0.737255, alpha: 1.000000, hex: "#CFC9BC"),
            mapBuildingShadow: TvColorRGBA(red: 0.101961, green: 0.133333, blue: 0.188235, alpha: 0.090196, hex: "#1A223017"),
            mapContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapCycleway: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.901961, hex: "#0E7A55E6"),
            mapFog: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogCloudMacro: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.933333, green: 0.956863, blue: 0.988235, alpha: 1.000000, hex: "#EEF4FC"),
            mapFogCloudRim: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.341176, hex: "#FFFFFF57"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.760784, green: 0.827451, blue: 0.909804, alpha: 1.000000, hex: "#C2D3E8"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapFogCloudWisp: TvColorRGBA(red: 0.956863, green: 0.972549, blue: 0.992157, alpha: 0.721569, hex: "#F4F8FDB8"),
            mapFogFill: TvColorRGBA(red: 0.847059, green: 0.894118, blue: 0.956863, alpha: 0.219608, hex: "#D8E4F438"),
            mapFogFrontier: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.141176, hex: "#E05A2224"),
            mapForest: TvColorRGBA(red: 0.721569, green: 0.847059, blue: 0.741176, alpha: 1.000000, hex: "#B8D8BD"),
            mapForestOutline: TvColorRGBA(red: 0.619608, green: 0.768627, blue: 0.650980, alpha: 0.219608, hex: "#9EC4A638"),
            mapFrontierHalo: TvColorRGBA(red: 0.878431, green: 0.352941, blue: 0.133333, alpha: 0.200000, hex: "#E05A2233"),
            mapFrontierStroke: TvColorRGBA(red: 0.850980, green: 0.325490, blue: 0.117647, alpha: 0.858824, hex: "#D9531EDB"),
            mapGrass: TvColorRGBA(red: 0.886275, green: 0.941176, blue: 0.862745, alpha: 1.000000, hex: "#E2F0DC"),
            mapGround: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLabelHalo: TvColorRGBA(red: 0.960784, green: 0.968627, blue: 0.980392, alpha: 0.921569, hex: "#F5F7FAEB"),
            mapLabelPark: TvColorRGBA(red: 0.054902, green: 0.400000, blue: 0.278431, alpha: 1.000000, hex: "#0E6647"),
            mapLabelPrimary: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.160784, alpha: 1.000000, hex: "#161E29"),
            mapLabelSecondary: TvColorRGBA(red: 0.294118, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4B586B"),
            mapLabelTransit: TvColorRGBA(red: 0.243137, green: 0.298039, blue: 0.376471, alpha: 1.000000, hex: "#3E4C60"),
            mapLabelWater: TvColorRGBA(red: 0.086275, green: 0.305882, blue: 0.478431, alpha: 1.000000, hex: "#164E7A"),
            mapLand: TvColorRGBA(red: 0.960784, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#F5F3EE"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.905882, green: 0.898039, blue: 0.874510, alpha: 1.000000, hex: "#E7E5DF"),
            mapLanduseResidential: TvColorRGBA(red: 0.933333, green: 0.921569, blue: 0.894118, alpha: 1.000000, hex: "#EEEBE4"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 0.976471, blue: 0.933333, alpha: 1.000000, hex: "#FFF9EE"),
            mapPark: TvColorRGBA(red: 0.819608, green: 0.909804, blue: 0.827451, alpha: 1.000000, hex: "#D1E8D3"),
            mapPath: TvColorRGBA(red: 0.721569, green: 0.682353, blue: 0.627451, alpha: 1.000000, hex: "#B8AEA0"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapPrivacyZone: TvColorRGBA(red: 0.054902, green: 0.478431, blue: 0.333333, alpha: 0.160784, hex: "#0E7A5529"),
            mapRail: TvColorRGBA(red: 0.658824, green: 0.701961, blue: 0.760784, alpha: 1.000000, hex: "#A8B3C2"),
            mapReliefContour: TvColorRGBA(red: 0.486275, green: 0.352941, blue: 0.235294, alpha: 1.000000, hex: "#7C5A3C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.258824, hex: "#FFFFFF42"),
            mapReliefShadow: TvColorRGBA(red: 0.356863, green: 0.400000, blue: 0.470588, alpha: 0.121569, hex: "#5B66781F"),
            mapReliefTerrace: TvColorRGBA(red: 0.901961, green: 0.882353, blue: 0.835294, alpha: 1.000000, hex: "#E6E1D5"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.121569, hex: "#CBD5E11F"),
            mapRoadCasing: TvColorRGBA(red: 0.835294, green: 0.823529, blue: 0.788235, alpha: 1.000000, hex: "#D5D2C9"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.980392, green: 0.976471, blue: 0.964706, alpha: 1.000000, hex: "#FAF9F6"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.886275, green: 0.905882, blue: 0.933333, alpha: 1.000000, hex: "#E2E7EE"),
            mapRoadMotorway: TvColorRGBA(red: 0.976471, green: 0.898039, blue: 0.717647, alpha: 1.000000, hex: "#F9E5B7"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.839216, green: 0.737255, blue: 0.521569, alpha: 1.000000, hex: "#D6BC85"),
            mapRoadPrimary: TvColorRGBA(red: 0.992157, green: 0.964706, blue: 0.890196, alpha: 1.000000, hex: "#FDF6E3"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.866667, green: 0.827451, blue: 0.737255, alpha: 1.000000, hex: "#DDD3BC"),
            mapRoadService: TvColorRGBA(red: 0.952941, green: 0.945098, blue: 0.925490, alpha: 0.749020, hex: "#F3F1ECBF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.949020, hex: "#FFFFFFF2"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.321569, blue: 0.901961, alpha: 1.000000, hex: "#0052E6"),
            mapSand: TvColorRGBA(red: 0.937255, green: 0.925490, blue: 0.890196, alpha: 1.000000, hex: "#EFECE3"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.917647, green: 0.941176, blue: 0.972549, alpha: 0.850980, hex: "#EAF0F8D9"),
            mapTrack: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapTrackActive: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117"),
            mapWater: TvColorRGBA(red: 0.698039, green: 0.835294, blue: 0.941176, alpha: 1.000000, hex: "#B2D5F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.427451, green: 0.603922, blue: 0.760784, alpha: 0.239216, hex: "#6D9AC23D"),
            mapWaterShallowRim: TvColorRGBA(red: 0.831373, green: 0.917647, blue: 0.984314, alpha: 0.478431, hex: "#D4EAFB7A"),
            mapWaterStroke: TvColorRGBA(red: 0.482353, green: 0.658824, blue: 0.807843, alpha: 1.000000, hex: "#7BA8CE")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.11,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.09,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.05,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let obsidianDark = TvTheme(
        preset: .obsidian,
        mode: .atlasDark,
        isDarkAppearance: true,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceAtlasDock: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCanvas: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceDock: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceElevated: TvColorRGBA(red: 0.094118, green: 0.117647, blue: 0.164706, alpha: 1.000000, hex: "#181E2A"),
            surfaceGlass: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 0.780392, hex: "#11151EC7"),
            surfaceGlassBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.180392, hex: "#FFFFFF2E"),
            surfaceGlassStroke: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.109804, hex: "#FFFFFF1C"),
            surfaceHudBase: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            surfaceHudCard: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceInversePill: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            surfacePrimary: TvColorRGBA(red: 0.066667, green: 0.082353, blue: 0.117647, alpha: 1.000000, hex: "#11151E"),
            surfaceScrim: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.639216, hex: "#020408A3"),
            surfaceSunken: TvColorRGBA(red: 0.050980, green: 0.062745, blue: 0.090196, alpha: 1.000000, hex: "#0D1017"),
            borderAtlasSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderControl: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderFocus: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            borderSeparator: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            borderStrong: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.160784, hex: "#FFFFFF29"),
            borderSubtle: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.070588, hex: "#FFFFFF12"),
            inkDisabled: TvColorRGBA(red: 0.305882, green: 0.345098, blue: 0.419608, alpha: 1.000000, hex: "#4E586B"),
            inkInverse: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            inkMuted: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            inkOnAccent: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            inkPrimary: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            inkSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            inkTertiary: TvColorRGBA(red: 0.521569, green: 0.568627, blue: 0.650980, alpha: 1.000000, hex: "#8591A6"),
            accentAmber: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberBorder: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            accentAmberInk: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            accentAmberTint: TvColorRGBA(red: 0.176471, green: 0.133333, blue: 0.050980, alpha: 1.000000, hex: "#2D220D"),
            accentCobaltTint: TvColorRGBA(red: 0.062745, green: 0.117647, blue: 0.219608, alpha: 1.000000, hex: "#101E38"),
            accentCorridor: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            accentFogGlow: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            accentPrimary: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            accentPrimaryPressed: TvColorRGBA(red: 0.227451, green: 0.501961, blue: 0.921569, alpha: 1.000000, hex: "#3A80EB"),
            accentPrimarySoft: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentPrimaryTint: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 0.149020, hex: "#4F95FF26"),
            accentRecordGreen: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            accentRecordGreenTint: TvColorRGBA(red: 0.058824, green: 0.160784, blue: 0.129412, alpha: 1.000000, hex: "#0F2921"),
            accentRouteAlt: TvColorRGBA(red: 0.392157, green: 0.470588, blue: 0.588235, alpha: 0.749020, hex: "#647896BF"),
            accentRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            accentRoutePrimary: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            accentSecondary: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            accentSecondarySoft: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.141176, hex: "#2DD4BF24"),
            accentTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            accentTimerRedTint: TvColorRGBA(red: 0.196078, green: 0.082353, blue: 0.109804, alpha: 1.000000, hex: "#32151C"),
            statusDanger: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            statusDangerSoft: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            statusOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            statusOkSoft: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            statusWarn: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            statusWarnSoft: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            hudClimbHigh: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudClimbLow: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudClimbMed: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            hudManeuverArrow: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudManeuverBg: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            hudManeuverInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            hudMetricAccent: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 1.000000, hex: "#2DD4BF"),
            hudTimerAccent: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            hudTimerRed: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOk: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 1.000000, hex: "#34D399"),
            wearOkTint: TvColorRGBA(red: 0.203922, green: 0.827451, blue: 0.600000, alpha: 0.141176, hex: "#34D39924"),
            wearOverdue: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 1.000000, hex: "#FB7185"),
            wearOverdueTint: TvColorRGBA(red: 0.984314, green: 0.443137, blue: 0.521569, alpha: 0.149020, hex: "#FB718526"),
            wearSoon: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 1.000000, hex: "#FBBF24"),
            wearSoonTint: TvColorRGBA(red: 0.984314, green: 0.749020, blue: 0.141176, alpha: 0.149020, hex: "#FBBF2426"),
            mapBridgeCasing: TvColorRGBA(red: 0.023529, green: 0.031373, blue: 0.054902, alpha: 1.000000, hex: "#06080E"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.321569, hex: "#00000052"),
            mapBuilding: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingHigh: TvColorRGBA(red: 0.145098, green: 0.196078, blue: 0.294118, alpha: 1.000000, hex: "#25324B"),
            mapBuildingLow: TvColorRGBA(red: 0.086275, green: 0.117647, blue: 0.180392, alpha: 1.000000, hex: "#161E2E"),
            mapBuildingMid: TvColorRGBA(red: 0.109804, green: 0.149020, blue: 0.227451, alpha: 1.000000, hex: "#1C263A"),
            mapBuildingOutline: TvColorRGBA(red: 0.180392, green: 0.239216, blue: 0.349020, alpha: 0.650980, hex: "#2E3D59A6"),
            mapBuildingShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.035294, alpha: 0.380392, hex: "#02040961"),
            mapContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapCorridorStroke: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapCycleway: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.780392, hex: "#2DD4BFC7"),
            mapFog: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogCloudMacro: TvColorRGBA(red: 0.454902, green: 0.572549, blue: 0.768627, alpha: 0.929412, hex: "#7492C4ED"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.090196, green: 0.137255, blue: 0.231373, alpha: 1.000000, hex: "#17233B"),
            mapFogCloudRim: TvColorRGBA(red: 0.274510, green: 0.380392, blue: 0.560784, alpha: 0.321569, hex: "#46618F52"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.050980, green: 0.082353, blue: 0.156863, alpha: 1.000000, hex: "#0D1528"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.207843, green: 0.286275, blue: 0.431373, alpha: 1.000000, hex: "#35496E"),
            mapFogCloudWisp: TvColorRGBA(red: 0.321569, green: 0.447059, blue: 0.658824, alpha: 0.678431, hex: "#5272A8AD"),
            mapFogFill: TvColorRGBA(red: 0.019608, green: 0.035294, blue: 0.078431, alpha: 0.360784, hex: "#0509145C"),
            mapFogFrontier: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.200000, hex: "#2DD4BF33"),
            mapForest: TvColorRGBA(red: 0.050980, green: 0.121569, blue: 0.101961, alpha: 1.000000, hex: "#0D1F1A"),
            mapForestOutline: TvColorRGBA(red: 0.113725, green: 0.231373, blue: 0.196078, alpha: 0.278431, hex: "#1D3B3247"),
            mapFrontierHalo: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.239216, hex: "#2DD4BF3D"),
            mapFrontierStroke: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.878431, hex: "#2DD4BFE0"),
            mapGrass: TvColorRGBA(red: 0.078431, green: 0.160784, blue: 0.133333, alpha: 1.000000, hex: "#142922"),
            mapGround: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLabelHalo: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.921569, hex: "#090B10EB"),
            mapLabelPark: TvColorRGBA(red: 0.368627, green: 0.831373, blue: 0.658824, alpha: 1.000000, hex: "#5ED4A8"),
            mapLabelPrimary: TvColorRGBA(red: 0.901961, green: 0.925490, blue: 0.960784, alpha: 1.000000, hex: "#E6ECF5"),
            mapLabelSecondary: TvColorRGBA(red: 0.603922, green: 0.647059, blue: 0.721569, alpha: 1.000000, hex: "#9AA5B8"),
            mapLabelTransit: TvColorRGBA(red: 0.650980, green: 0.705882, blue: 0.788235, alpha: 1.000000, hex: "#A6B4C9"),
            mapLabelWater: TvColorRGBA(red: 0.462745, green: 0.737255, blue: 0.937255, alpha: 1.000000, hex: "#76BCEF"),
            mapLand: TvColorRGBA(red: 0.050980, green: 0.070588, blue: 0.113725, alpha: 1.000000, hex: "#0D121D"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.058824, green: 0.078431, blue: 0.125490, alpha: 1.000000, hex: "#0F1420"),
            mapLanduseResidential: TvColorRGBA(red: 0.066667, green: 0.090196, blue: 0.149020, alpha: 1.000000, hex: "#111726"),
            mapLightSun: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.972549, alpha: 1.000000, hex: "#8AB4F8"),
            mapPark: TvColorRGBA(red: 0.070588, green: 0.152941, blue: 0.129412, alpha: 1.000000, hex: "#122721"),
            mapPath: TvColorRGBA(red: 0.180392, green: 0.254902, blue: 0.321569, alpha: 1.000000, hex: "#2E4152"),
            mapPinBorder: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 1.000000, hex: "#090B10"),
            mapPinFill: TvColorRGBA(red: 0.309804, green: 0.584314, blue: 1.000000, alpha: 1.000000, hex: "#4F95FF"),
            mapPinInk: TvColorRGBA(red: 0.023529, green: 0.062745, blue: 0.129412, alpha: 1.000000, hex: "#061021"),
            mapPlannedRoute: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapPrivacyZone: TvColorRGBA(red: 0.176471, green: 0.831373, blue: 0.749020, alpha: 0.180392, hex: "#2DD4BF2E"),
            mapRail: TvColorRGBA(red: 0.168627, green: 0.207843, blue: 0.282353, alpha: 1.000000, hex: "#2B3548"),
            mapReliefContour: TvColorRGBA(red: 0.541176, green: 0.705882, blue: 0.909804, alpha: 1.000000, hex: "#8AB4E8"),
            mapReliefHighlight: TvColorRGBA(red: 0.278431, green: 0.364706, blue: 0.521569, alpha: 0.141176, hex: "#475D8524"),
            mapReliefShadow: TvColorRGBA(red: 0.007843, green: 0.015686, blue: 0.031373, alpha: 0.321569, hex: "#02040852"),
            mapReliefTerrace: TvColorRGBA(red: 0.094118, green: 0.137255, blue: 0.211765, alpha: 1.000000, hex: "#182336"),
            mapReliefTintHigh: TvColorRGBA(red: 0.137255, green: 0.196078, blue: 0.301961, alpha: 0.141176, hex: "#23324D24"),
            mapRoadCasing: TvColorRGBA(red: 0.047059, green: 0.066667, blue: 0.109804, alpha: 1.000000, hex: "#0C111C"),
            mapRoadFill: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMajor: TvColorRGBA(red: 0.129412, green: 0.172549, blue: 0.250980, alpha: 1.000000, hex: "#212C40"),
            mapRoadMinor: TvColorRGBA(red: 0.094118, green: 0.125490, blue: 0.188235, alpha: 1.000000, hex: "#182030"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.047059, green: 0.062745, blue: 0.094118, alpha: 1.000000, hex: "#0C1018"),
            mapRoadMotorway: TvColorRGBA(red: 0.200000, green: 0.254902, blue: 0.360784, alpha: 1.000000, hex: "#33415C"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.031373, green: 0.047059, blue: 0.082353, alpha: 1.000000, hex: "#080C15"),
            mapRoadPrimary: TvColorRGBA(red: 0.156863, green: 0.203922, blue: 0.294118, alpha: 1.000000, hex: "#28344B"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.039216, green: 0.054902, blue: 0.094118, alpha: 1.000000, hex: "#0A0E18"),
            mapRoadService: TvColorRGBA(red: 0.074510, green: 0.101961, blue: 0.156863, alpha: 0.690196, hex: "#131A28B0"),
            mapRouteCasing: TvColorRGBA(red: 0.035294, green: 0.043137, blue: 0.062745, alpha: 0.949020, hex: "#090B10F2"),
            mapRouteHighlight: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapRouteStroke: TvColorRGBA(red: 0.360784, green: 0.627451, blue: 1.000000, alpha: 1.000000, hex: "#5CA0FF"),
            mapSand: TvColorRGBA(red: 0.101961, green: 0.117647, blue: 0.149020, alpha: 1.000000, hex: "#1A1E26"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.043137, green: 0.074510, blue: 0.141176, alpha: 0.921569, hex: "#0B1324EB"),
            mapTrack: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapTrackActive: TvColorRGBA(red: 0.952941, green: 0.964706, blue: 0.980392, alpha: 1.000000, hex: "#F3F6FA"),
            mapWater: TvColorRGBA(red: 0.047059, green: 0.125490, blue: 0.219608, alpha: 1.000000, hex: "#0C2038"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.023529, green: 0.074510, blue: 0.149020, alpha: 0.321569, hex: "#06132652"),
            mapWaterShallowRim: TvColorRGBA(red: 0.094118, green: 0.231373, blue: 0.388235, alpha: 0.478431, hex: "#183B637A"),
            mapWaterStroke: TvColorRGBA(red: 0.141176, green: 0.317647, blue: 0.501961, alpha: 1.000000, hex: "#245180")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.48,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.42,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static let obsidianSunlightHud = TvTheme(
        preset: .obsidian,
        mode: .sunlightHud,
        isDarkAppearance: false,
        rawColors: TvColorRGBATokens(
            surfaceAtlasCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceAtlasDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCanvas: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceDock: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceElevated: TvColorRGBA(red: 0.949020, green: 0.956863, blue: 0.972549, alpha: 1.000000, hex: "#F2F4F8"),
            surfaceGlass: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.980392, hex: "#FFFFFFFA"),
            surfaceGlassBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceGlassSpecular: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.000000, hex: "#FFFFFF00"),
            surfaceGlassStroke: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.239216, hex: "#0000003D"),
            surfaceHudBase: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceHudCard: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceInversePill: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            surfacePrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            surfaceScrim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.549020, hex: "#0000008C"),
            surfaceSunken: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 1.000000, hex: "#EEF1F6"),
            borderAtlasSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderControl: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderFocus: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            borderSeparator: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            borderStrong: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            borderSubtle: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.180392, hex: "#0000002E"),
            inkDisabled: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 1.000000, hex: "#6B7280"),
            inkInverse: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkMuted: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            inkOnAccent: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            inkPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            inkSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            inkTertiary: TvColorRGBA(red: 0.176471, green: 0.207843, blue: 0.258824, alpha: 1.000000, hex: "#2D3542"),
            accentAmber: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            accentAmberBorder: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberInk: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            accentAmberTint: TvColorRGBA(red: 0.988235, green: 0.933333, blue: 0.905882, alpha: 1.000000, hex: "#FCEEE7"),
            accentCobaltTint: TvColorRGBA(red: 0.901961, green: 0.937255, blue: 0.988235, alpha: 1.000000, hex: "#E6EFFC"),
            accentCorridor: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentFogGlow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            accentPrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentPrimaryPressed: TvColorRGBA(red: 0.000000, green: 0.109804, blue: 0.349020, alpha: 1.000000, hex: "#001C59"),
            accentPrimarySoft: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentPrimaryTint: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.141176, hex: "#002A8024"),
            accentRecordGreen: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            accentRecordGreenTint: TvColorRGBA(red: 0.898039, green: 0.952941, blue: 0.933333, alpha: 1.000000, hex: "#E5F3EE"),
            accentRouteAlt: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.901961, hex: "#374151E6"),
            accentRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            accentRoutePrimary: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            accentSecondary: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            accentSecondarySoft: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 0.141176, hex: "#9A340024"),
            accentTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            accentTimerRedTint: TvColorRGBA(red: 0.984314, green: 0.909804, blue: 0.921569, alpha: 1.000000, hex: "#FBE8EB"),
            statusDanger: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            statusDangerSoft: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            statusOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            statusOkSoft: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            statusWarn: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            statusWarnSoft: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            hudClimbHigh: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudClimbLow: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudClimbMed: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            hudManeuverArrow: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudManeuverBg: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            hudManeuverInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            hudMetricAccent: TvColorRGBA(red: 0.603922, green: 0.203922, blue: 0.000000, alpha: 1.000000, hex: "#9A3400"),
            hudTimerAccent: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            hudTimerRed: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOk: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            wearOkTint: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.141176, hex: "#004D3324"),
            wearOverdue: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 1.000000, hex: "#7A0012"),
            wearOverdueTint: TvColorRGBA(red: 0.478431, green: 0.000000, blue: 0.070588, alpha: 0.141176, hex: "#7A001224"),
            wearSoon: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 1.000000, hex: "#7C3F00"),
            wearSoonTint: TvColorRGBA(red: 0.486275, green: 0.247059, blue: 0.000000, alpha: 0.149020, hex: "#7C3F0026"),
            mapBridgeCasing: TvColorRGBA(red: 0.392157, green: 0.454902, blue: 0.545098, alpha: 1.000000, hex: "#64748B"),
            mapBridgeShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapBuilding: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingHigh: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingLow: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingMid: TvColorRGBA(red: 0.847059, green: 0.874510, blue: 0.909804, alpha: 1.000000, hex: "#D8DFE8"),
            mapBuildingOutline: TvColorRGBA(red: 0.682353, green: 0.725490, blue: 0.780392, alpha: 1.000000, hex: "#AEB9C7"),
            mapBuildingShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapCorridorStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapCycleway: TvColorRGBA(red: 0.043137, green: 0.419608, blue: 0.274510, alpha: 1.000000, hex: "#0B6B46"),
            mapFog: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogCloudMacro: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudMidtoneBody: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudShadedUnderbelly: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudSunlitCrest: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogCloudWisp: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFogFill: TvColorRGBA(red: 0.835294, green: 0.862745, blue: 0.901961, alpha: 0.580392, hex: "#D5DCE694"),
            mapFogFrontier: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapFogFrontierBloom: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapForest: TvColorRGBA(red: 0.796078, green: 0.878431, blue: 0.800000, alpha: 1.000000, hex: "#CBE0CC"),
            mapForestOutline: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapFrontierHalo: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 0.180392, hex: "#002A802E"),
            mapFrontierStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapGrass: TvColorRGBA(red: 0.898039, green: 0.945098, blue: 0.898039, alpha: 1.000000, hex: "#E5F1E5"),
            mapGround: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLabelHalo: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.960784, hex: "#FFFFFFF5"),
            mapLabelPark: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 1.000000, hex: "#004D33"),
            mapLabelPrimary: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapLabelSecondary: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelTransit: TvColorRGBA(red: 0.117647, green: 0.141176, blue: 0.180392, alpha: 1.000000, hex: "#1E242E"),
            mapLabelWater: TvColorRGBA(red: 0.000000, green: 0.239216, blue: 0.450980, alpha: 1.000000, hex: "#003D73"),
            mapLand: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapLanduseIndustrial: TvColorRGBA(red: 0.929412, green: 0.941176, blue: 0.960784, alpha: 1.000000, hex: "#EDF0F5"),
            mapLanduseResidential: TvColorRGBA(red: 0.956863, green: 0.964706, blue: 0.976471, alpha: 1.000000, hex: "#F4F6F9"),
            mapLightSun: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPark: TvColorRGBA(red: 0.862745, green: 0.921569, blue: 0.862745, alpha: 1.000000, hex: "#DCEBDC"),
            mapPath: TvColorRGBA(red: 0.486275, green: 0.529412, blue: 0.596078, alpha: 1.000000, hex: "#7C8798"),
            mapPinBorder: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPinFill: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPinInk: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapPlannedRoute: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapPrivacyZone: TvColorRGBA(red: 0.000000, green: 0.301961, blue: 0.200000, alpha: 0.160784, hex: "#004D3329"),
            mapRail: TvColorRGBA(red: 0.482353, green: 0.521569, blue: 0.580392, alpha: 1.000000, hex: "#7B8594"),
            mapReliefContour: TvColorRGBA(red: 0.419608, green: 0.447059, blue: 0.501961, alpha: 0.549020, hex: "#6B72808C"),
            mapReliefHighlight: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 0.301961, hex: "#FFFFFF4D"),
            mapReliefShadow: TvColorRGBA(red: 0.215686, green: 0.254902, blue: 0.317647, alpha: 0.141176, hex: "#37415124"),
            mapReliefTerrace: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapReliefTintHigh: TvColorRGBA(red: 0.796078, green: 0.835294, blue: 0.882353, alpha: 0.101961, hex: "#CBD5E11A"),
            mapRoadCasing: TvColorRGBA(red: 0.705882, green: 0.749020, blue: 0.803922, alpha: 1.000000, hex: "#B4BFCD"),
            mapRoadFill: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMajor: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMinor: TvColorRGBA(red: 0.898039, green: 0.913725, blue: 0.941176, alpha: 1.000000, hex: "#E5E9F0"),
            mapRoadMinorCasing: TvColorRGBA(red: 0.760784, green: 0.796078, blue: 0.839216, alpha: 1.000000, hex: "#C2CBD6"),
            mapRoadMotorway: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadMotorwayCasing: TvColorRGBA(red: 0.580392, green: 0.639216, blue: 0.721569, alpha: 1.000000, hex: "#94A3B8"),
            mapRoadPrimary: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRoadPrimaryCasing: TvColorRGBA(red: 0.639216, green: 0.694118, blue: 0.760784, alpha: 1.000000, hex: "#A3B1C2"),
            mapRoadService: TvColorRGBA(red: 0.933333, green: 0.945098, blue: 0.964706, alpha: 0.749020, hex: "#EEF1F6BF"),
            mapRouteCasing: TvColorRGBA(red: 1.000000, green: 1.000000, blue: 1.000000, alpha: 1.000000, hex: "#FFFFFF"),
            mapRouteHighlight: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapRouteStroke: TvColorRGBA(red: 0.000000, green: 0.164706, blue: 0.501961, alpha: 1.000000, hex: "#002A80"),
            mapSand: TvColorRGBA(red: 0.941176, green: 0.937255, blue: 0.905882, alpha: 1.000000, hex: "#F0EFE7"),
            mapSkyHorizonTop: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapTrack: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapTrackActive: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 1.000000, hex: "#000000"),
            mapWater: TvColorRGBA(red: 0.701961, green: 0.831373, blue: 0.941176, alpha: 1.000000, hex: "#B3D4F0"),
            mapWaterDepthShadow: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterShallowRim: TvColorRGBA(red: 0.000000, green: 0.000000, blue: 0.000000, alpha: 0.000000, hex: "#00000000"),
            mapWaterStroke: TvColorRGBA(red: 0.474510, green: 0.705882, blue: 0.886275, alpha: 1.000000, hex: "#79B4E2")
        ),
        metrics: .standard,
        typography: .standard,
        elevation: TvElevationTokens(
            dock: TvElevationStyleToken(
                figmaStyle: "Elevation/Dock",
                offsetX: 0.0,
                offsetY: -4.0,
                blurRadius: 28.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            floatingControl: TvElevationStyleToken(
                figmaStyle: "Elevation/FloatingControl",
                offsetX: 0.0,
                offsetY: 4.0,
                blurRadius: 16.0,
                opacity: 0.00,
                sunlightBorderWidth: 2.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            ),
            cardSubtle: TvElevationStyleToken(
                figmaStyle: "Elevation/CardSubtle",
                offsetX: 0.0,
                offsetY: 2.0,
                blurRadius: 12.0,
                opacity: 0.00,
                sunlightBorderWidth: 1.0,
                shadowColor: TvColorRGBA(red: 0.050980, green: 0.066667, blue: 0.090196, alpha: 1.000000, hex: "#0D1117")
            )
        ),
        hexInteriorOpacity: 0.0,
        routeWidth: 5.5,
        routeCasingWidth: 10.0,
        routeSolid: true
    )

    public static var alabaster: TvTheme { alabasterLight }
    public static var alpine: TvTheme { alpineLight }
    public static var obsidian: TvTheme { obsidianDark }

    // Backward-compatible TraVerse 2.0 preset aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
    public static var cube: TvTheme { alabasterLight }
    public static var cubeLight: TvTheme { alabasterLight }
    public static var cubeDark: TvTheme { alabasterDark }
    public static var cubeSunlightHud: TvTheme { alabasterSunlightHud }
    public static var horizon: TvTheme { alpineLight }
    public static var horizonLight: TvTheme { alpineLight }
    public static var horizonDark: TvTheme { alpineDark }
    public static var horizonSunlightHud: TvTheme { alpineSunlightHud }
    public static var vice: TvTheme { obsidianDark }
    public static var viceLight: TvTheme { obsidianLight }
    public static var viceDark: TvTheme { obsidianDark }
    public static var viceSunlightHud: TvTheme { obsidianSunlightHud }

    public static func resolve(_ mode: TvThemeMode) -> TvTheme {
        switch mode {
        case .atlasLight: return .atlasLight
        case .atlasDark: return .atlasDark
        case .sunlightHud: return .sunlightHud
        }
    }

    public static func resolve(preset: TvVisualPreset, mode: TvThemeMode? = nil) -> TvTheme {
        let resolvedMode = mode ?? preset.defaultMode
        switch (preset, resolvedMode) {
        case (.alabaster, .atlasLight): return .alabasterLight
        case (.alabaster, .atlasDark): return .alabasterDark
        case (.alabaster, .sunlightHud): return .alabasterSunlightHud
        case (.alpine, .atlasLight): return .alpineLight
        case (.alpine, .atlasDark): return .alpineDark
        case (.alpine, .sunlightHud): return .alpineSunlightHud
        case (.obsidian, .atlasLight): return .obsidianLight
        case (.obsidian, .atlasDark): return .obsidianDark
        case (.obsidian, .sunlightHud): return .obsidianSunlightHud
        }
    }
}

#if canImport(SwiftUI)
private struct TvThemeEnvironmentKey: EnvironmentKey {
    static let defaultValue: TvTheme = .alabasterLight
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
