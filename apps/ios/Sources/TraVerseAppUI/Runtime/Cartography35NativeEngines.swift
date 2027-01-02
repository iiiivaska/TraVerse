import CFogPrep
import CoreGraphics
import Foundation
import ImageIO
#if DEBUG
import os.signpost
#endif
import MapFogEngine
import TraVerseAppCore
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif
#if canImport(MapLibre) && canImport(UIKit)
import MapLibre
#endif

// MARK: - Straight-to-Premultiplied RGBA & Pinned 2.0x Scale Tile Utilities

public enum Cartography35RgbaConverter {
    /// Converts straight (non-premultiplied) RGBA bytes from `CFogPrep` into premultiplied-alpha RGBA bytes
    /// suitable for `CGImageAlphaInfo.premultipliedLast`, preventing dark fringing on semi-transparent cloud wisps.
    public static func premultiplyStraightRgba(_ straightRgba: [UInt8]) -> [UInt8] {
        guard !straightRgba.isEmpty, straightRgba.count % 4 == 0 else { return [] }
        var out = [UInt8](repeating: 0, count: straightRgba.count)
        var i = 0
        let count = straightRgba.count
        while i < count {
            let a = UInt16(straightRgba[i + 3])
            if a == 255 {
                out[i] = straightRgba[i]
                out[i + 1] = straightRgba[i + 1]
                out[i + 2] = straightRgba[i + 2]
                out[i + 3] = 255
            } else if a == 0 {
                out[i] = 0
                out[i + 1] = 0
                out[i + 2] = 0
                out[i + 3] = 0
            } else {
                out[i] = UInt8((UInt16(straightRgba[i]) * a + 127) / 255)
                out[i + 1] = UInt8((UInt16(straightRgba[i + 1]) * a + 127) / 255)
                out[i + 2] = UInt8((UInt16(straightRgba[i + 2]) * a + 127) / 255)
                out[i + 3] = UInt8(a)
            }
            i += 4
        }
        return out
    }

    public static func makeCGImageFromStraightRgba(
        _ straightRgba: [UInt8],
        width: Int,
        height: Int
    ) -> CGImage? {
        guard width > 0, height > 0, straightRgba.count == width * height * 4 else { return nil }
        let premul = premultiplyStraightRgba(straightRgba)
        let data = Data(premul)
        guard let provider = CGDataProvider(data: data as CFData) else { return nil }
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue)
        return CGImage(
            width: width,
            height: height,
            bitsPerComponent: 8,
            bitsPerPixel: 32,
            bytesPerRow: width * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo,
            provider: provider,
            decode: nil,
            shouldInterpolate: true,
            intent: .defaultIntent
        )
    }

    public static func encodePngFromStraightRgba(
        _ straightRgba: [UInt8],
        width: Int,
        height: Int
    ) -> Data? {
        guard let cgImage = makeCGImageFromStraightRgba(straightRgba, width: width, height: height) else {
            return nil
        }
        return encodePng(cgImage)
    }

    static func encodePng(_ cgImage: CGImage) -> Data? {
        let mutableData = NSMutableData()
        guard let dest = CGImageDestinationCreateWithData(mutableData, "public.png" as CFString, 1, nil) else {
            return nil
        }
        CGImageDestinationAddImage(dest, cgImage, nil)
        guard CGImageDestinationFinalize(dest) else { return nil }
        return mutableData as Data
    }

    #if canImport(UIKit)
    // INVARIANT: Pin scale to 2.0 for deterministic MLNStyle image metadata; FillPattern divides raw PatternAtlas texels by viewport pixel_ratio.
    public static func makePinned2xUIImageFromStraightRgba(
        _ straightRgba: [UInt8],
        width: Int,
        height: Int
    ) -> UIImage? {
        guard let cgImage = makeCGImageFromStraightRgba(straightRgba, width: width, height: height) else {
            return nil
        }
        return UIImage(cgImage: cgImage, scale: 2.0, orientation: .up)
    }
    #endif
}

// MARK: - Developer Cloud Tuning SSOT Bridge (Cartography 3.5++, Zero User UI)

public struct Cartography35CloudTuning: Sendable, Equatable, Hashable {
    public static let altitudeZoomCurveExponent: Double = 1.75
    public static let altitudeBaseRatio: Double = 0.996
    public static let crownThicknessFraction: Double = 0.52
    public static let altitudeZoomScales: [(zoom: Int, scale: Double)] = [
        (9, 13.5),
        (11, 3.8),
        (13, 1.0),
        (15, 0.30),
        (17, 0.11),
    ]

    public var parallaxLayers: Int
    public var clearingThreshold: Float
    public var clearingSoftness: Float
    public var coverageBias: Float
    public var troughAlphaFloor: Float
    public var puffRadiusScale: Float
    public var canopySaturationH: Float
    public var puffContrast: Float
    public var underbellyStrength: Float
    public var lightingGain: Float
    public var shadowOpacityScale: Float
    public var shadowOffsetCells: Float
    public var crownHeightThreshold: Float
    public var deckBaseHeightM: Float
    public var deckThicknessM: Float
    public var crownOpacity: Double

    public init(
        parallaxLayers: Int,
        clearingThreshold: Float,
        clearingSoftness: Float,
        coverageBias: Float,
        troughAlphaFloor: Float,
        puffRadiusScale: Float,
        canopySaturationH: Float,
        puffContrast: Float,
        underbellyStrength: Float,
        lightingGain: Float,
        shadowOpacityScale: Float,
        shadowOffsetCells: Float,
        crownHeightThreshold: Float,
        deckBaseHeightM: Float,
        deckThicknessM: Float,
        crownOpacity: Double
    ) {
        self.parallaxLayers = parallaxLayers
        self.clearingThreshold = clearingThreshold
        self.clearingSoftness = clearingSoftness
        self.coverageBias = coverageBias
        self.troughAlphaFloor = troughAlphaFloor
        self.puffRadiusScale = puffRadiusScale
        self.canopySaturationH = canopySaturationH
        self.puffContrast = puffContrast
        self.underbellyStrength = underbellyStrength
        self.lightingGain = lightingGain
        self.shadowOpacityScale = shadowOpacityScale
        self.shadowOffsetCells = shadowOffsetCells
        self.crownHeightThreshold = crownHeightThreshold
        self.deckBaseHeightM = deckBaseHeightM
        self.deckThicknessM = deckThicknessM
        self.crownOpacity = crownOpacity
    }

    public static func resolve(for theme: TvTheme) -> Cartography35CloudTuning {
        let m = theme.mapFog
        if theme.mode == .sunlightHud {
            return Cartography35CloudTuning(
                parallaxLayers: 0,
                clearingThreshold: Float(m.cloudClearingThreshold),
                clearingSoftness: Float(m.cloudClearingSoftness),
                coverageBias: Float(m.cloudCoverageBias),
                troughAlphaFloor: Float(m.cloudTroughAlphaFloor),
                puffRadiusScale: Float(m.cloudPuffRadiusScale),
                canopySaturationH: Float(m.cloudCanopySaturationH),
                puffContrast: Float(m.cloudPuffContrast),
                underbellyStrength: Float(m.cloudUnderbellyStrength),
                lightingGain: Float(m.cloudLightingGain),
                shadowOpacityScale: 0.0,
                shadowOffsetCells: Float(m.cloudShadowOffsetCells),
                crownHeightThreshold: Float(m.cloudCrownHeightThreshold),
                deckBaseHeightM: 0.0,
                deckThicknessM: 0.0,
                crownOpacity: 0.0
            )
        }
        return Cartography35CloudTuning(
            parallaxLayers: max(0, min(m.cloudParallaxLayers, 3)),
            clearingThreshold: Float(m.cloudClearingThreshold),
            clearingSoftness: Float(m.cloudClearingSoftness),
            coverageBias: Float(m.cloudCoverageBias),
            troughAlphaFloor: Float(m.cloudTroughAlphaFloor),
            puffRadiusScale: Float(m.cloudPuffRadiusScale),
            canopySaturationH: Float(m.cloudCanopySaturationH),
            puffContrast: Float(m.cloudPuffContrast),
            underbellyStrength: Float(m.cloudUnderbellyStrength),
            lightingGain: Float(m.cloudLightingGain),
            shadowOpacityScale: Float(m.cloudShadowOpacityScale),
            shadowOffsetCells: Float(m.cloudShadowOffsetCells),
            crownHeightThreshold: Float(m.cloudCrownHeightThreshold),
            deckBaseHeightM: Float(m.cloudDeckBaseHeightM),
            deckThicknessM: Float(m.cloudDeckThicknessM),
            crownOpacity: min(max(m.cloudCrownOpacity, 0.0), 1.0)
        )
    }

    public func toCTuning() -> tv_fog_cloud_tuning_t {
        var c = tv_fog_cloud_tuning_t()
        tv_fog_cloud_tuning_init_default(&c)
        c.struct_size = UInt32(MemoryLayout<tv_fog_cloud_tuning_t>.size)
        c.parallax_layers = UInt32(max(0, min(parallaxLayers, 3)))
        c.clearing_threshold = clearingThreshold
        c.clearing_softness = clearingSoftness
        c.coverage_bias = coverageBias
        c.trough_alpha_floor = troughAlphaFloor
        c.puff_radius_scale = puffRadiusScale
        c.canopy_saturation_h = canopySaturationH
        c.puff_contrast = puffContrast
        c.underbelly_strength = underbellyStrength
        c.lighting_gain = lightingGain
        c.shadow_opacity_scale = shadowOpacityScale
        c.shadow_offset_cells = shadowOffsetCells
        c.crown_height_threshold = crownHeightThreshold
        c.deck_base_height_m = deckBaseHeightM
        c.deck_thickness_m = deckThicknessM
        return c
    }

    public var is3DCloudStackEnabled: Bool {
        parallaxLayers >= 2 && deckBaseHeightM > 0.0
    }

    public var isCrownDeckEnabled: Bool {
        parallaxLayers >= 3 && deckBaseHeightM > 0.0 && crownOpacity > 0.0
    }

    public var macroHeightAtZ13M: Double {
        Double(max(0.0, deckBaseHeightM))
    }

    public var crownHeightAtZ13M: Double {
        Double(max(0.0, deckBaseHeightM)) + Self.crownThicknessFraction * Double(max(0.0, deckThicknessM))
    }

    public var microHeightAtZ13M: Double {
        Double(max(0.0, deckBaseHeightM)) + Double(max(0.0, deckThicknessM))
    }

    public func heightStops(forZ13Meters z13: Double) -> [Int: Double] {
        let clamped = max(0.0, z13)
        var stops: [Int: Double] = [:]
        stops.reserveCapacity(Self.altitudeZoomScales.count)
        for entry in Self.altitudeZoomScales {
            stops[entry.zoom] = clamped * entry.scale
        }
        return stops
    }

    public func baseStops(forZ13Meters z13: Double) -> [Int: Double] {
        let clamped = max(0.0, z13)
        var stops: [Int: Double] = [:]
        stops.reserveCapacity(Self.altitudeZoomScales.count)
        for entry in Self.altitudeZoomScales {
            stops[entry.zoom] = clamped * entry.scale * Self.altitudeBaseRatio
        }
        return stops
    }

    public var cacheKeyFragment: String {
        let bits: [UInt32] = [
            UInt32(max(0, min(parallaxLayers, 3))),
            clearingThreshold.bitPattern,
            clearingSoftness.bitPattern,
            coverageBias.bitPattern,
            troughAlphaFloor.bitPattern,
            puffRadiusScale.bitPattern,
            canopySaturationH.bitPattern,
            puffContrast.bitPattern,
            underbellyStrength.bitPattern,
            lightingGain.bitPattern,
            shadowOpacityScale.bitPattern,
            shadowOffsetCells.bitPattern,
            crownHeightThreshold.bitPattern,
            deckBaseHeightM.bitPattern,
            deckThicknessM.bitPattern,
        ]
        return bits.map { String($0, radix: 16) }.joined(separator: "_")
    }
}

public enum TvMapElevation {
    public static let buildingStops: [(Double, Double)] = [(0.0, 0.0), (50.0, 50.0), (100.0, 88.0), (200.0, 130.0), (400.0, 156.0), (560.0, 164.0)]
    public static let zoomStops: [(Double, Double)] = [(14.0, 1.0), (17.0, 1.0), (18.5, 0.5), (20.0, 0.25)]
    public static let pitchStartDeg: Double = 4.0
    public static let pitchEndDeg: Double = 30.0
    public static let cloudBaseM: Double = 56.0
    public static let cloudTopM: Double = 80.0
    public static let buildingMaxM: Double = 164.0
    public static let cameraHeightFraction: Double = 0.72
    public static let deckBaseRatio: Double = 0.996
    public static let crownThicknessFraction: Double = 0.5
    public static let capThicknessM: Double = 0.01

    public static func pitchFactor(_ pitchDeg: Double) -> Double {
        guard pitchDeg.isFinite else { return 0 }
        return max(0, min(1, (pitchDeg - pitchStartDeg) / (pitchEndDeg - pitchStartDeg)))
    }

    public static func zoomScale(_ zoom: Double) -> Double {
        interpolate(zoom, zoomStops)
    }

    public static func buildingHeight(_ rawHeightM: Double) -> Double {
        interpolate(rawHeightM, buildingStops)
    }

    public static func buildingBase(_ rawBaseM: Double, _ rawHeightM: Double) -> Double {
        let roof = buildingHeight(rawHeightM)
        let base = buildingHeight(rawBaseM)
        guard rawHeightM > rawBaseM, roof == buildingMaxM else { return min(base, roof) }
        return min(base, roof - capThicknessM)
    }

    public static func cameraScale(_ eyeZM: Double, _ topRefM: Double = cloudTopM,
                                   _ buildingMaxM: Double = TvMapElevation.buildingMaxM) -> Double {
        guard eyeZM.isFinite, eyeZM > 0, topRefM.isFinite, topRefM > 0,
              buildingMaxM.isFinite, buildingMaxM > 0 else { return 0 }
        return min(1, cameraHeightFraction * eyeZM / max(topRefM, buildingMaxM))
    }

    public static func projectedHeight(_ heightM: Double, _ clearanceM: Double, _ maxSlope: Double) -> Double {
        guard heightM.isFinite, heightM > 0, clearanceM.isFinite, clearanceM > 0,
              maxSlope.isFinite, maxSlope >= 0 else { return 0 }
        return maxSlope == 0 ? heightM : min(heightM, clearanceM / maxSlope)
    }

    private static func interpolate(_ x: Double, _ stops: [(Double, Double)]) -> Double {
        guard x.isFinite, var (a, y) = stops.first else { return 0 }
        if x <= a { return y }
        for (b, z) in stops.dropFirst() {
            if x <= b { return y + (z - y) * ((x - a) / (b - a)) }
            (a, y) = (b, z)
        }
        return y
    }
}

struct MapElevation {
    enum Deck: CaseIterable {
        case macro, crown, micro

        var layerID: String {
            switch self {
            case .macro: VectorFogLayerPolicy.fogCloudMacroLayerId
            case .crown: VectorFogLayerPolicy.fogCloudCrownLayerId
            case .micro: VectorFogLayerPolicy.fogCloudMicroLayerId
            }
        }
    }

    let tuning: Cartography35CloudTuning
    let projection: MapCameraProjection
    let heightFactor: Double

    init(theme: TvTheme, pitch: Double, projection: MapCameraProjection,
         tuning: Cartography35CloudTuning? = nil) {
        let config = tuning ?? .resolve(for: theme)
        self.tuning = config
        self.projection = projection
        let top = Double(config.deckBaseHeightM + config.deckThicknessM)
        heightFactor = theme.mode == .sunlightHud ? 0 : TvMapElevation.pitchFactor(pitch)
            * TvMapElevation.cameraScale(projection.eyeZM, top, max(theme.mapFog.buildingMaxHeightM, TvMapElevation.buildingMaxM))
    }

    func buildingExpression(base: Bool) -> [Any] {
        let roof: [Any] = ["coalesce", ["get", "render_height"], 6]
        let bottom: [Any] = ["coalesce", ["get", "render_min_height"], 0]
        let field: [Any] = base ? ["min", bottom, roof] : roof
        var expression: [Any] = ["interpolate", ["linear"], ["zoom"]]
        for (zoom, zoomScale) in TvMapElevation.zoomStops {
            var curve: [Any] = ["interpolate", ["linear"], field]
            let scale = heightFactor * zoomScale
            for (height, value) in TvMapElevation.buildingStops {
                curve.append(contentsOf: [height, value * scale])
            }
            if base, let cap = TvMapElevation.buildingStops.last {
                let limit = TvMapElevation.buildingBase(cap.0, cap.0 + 1) * scale
                curve = ["case", ["all", [">=", roof, cap.0], ["<", bottom, roof]], ["min", curve, limit], curve]
            }
            expression.append(contentsOf: [zoom, curve] as [Any])
        }
        return expression
    }

    func height(_ deck: Deck, zoom: Double) -> Double {
        guard tuning.is3DCloudStackEnabled && (deck != .crown || tuning.isCrownDeckEnabled) else { return 0 }
        let fraction: Double
        switch deck {
        case .macro: fraction = 0
        case .crown: fraction = TvMapElevation.crownThicknessFraction
        case .micro: fraction = 1
        }
        let reference = Double(tuning.deckBaseHeightM) + Double(tuning.deckThicknessM) * fraction
        return reference * heightFactor * TvMapElevation.zoomScale(zoom)
    }

    func localHeight(_ deck: Deck, zoom: Double, clearanceM: Double) -> Double {
        let top = height(.micro, zoom: zoom)
        guard top > 0 else { return 0 }
        let safeTop = TvMapElevation.projectedHeight(top, clearanceM, projection.maxSlope)
        return height(deck, zoom: zoom) * (safeTop / top)
    }
}

// MARK: - Periodic Torus Cloud & Botanical Stipple Pattern Atlas (C++20 CFogPrep)

public enum Cartography35PatternAtlas {
    public static let cloudGroundShadowImageId = "fog-ground-shadow-704"
    public static let cloudMacroImageId = "fog-cloud-macro-512"
    public static let cloudCrownImageId = "fog-cloud-crown-704"
    public static let cloudMicroImageId = "fog-cloud-micro-256"
    public static let cloudClearImageId = "fog-cloud-clear-16"
    public static let botanicalStippleImageId = "botanical-stipple-64"

    // INVARIANT: Flat-plateau alpha feather levels keep identical sprite dimensions (704/448 px) so world UV phase stays bit-identical across rings.
    public static let cloudFeatherLevels: [Double] = [0.10, 0.28, 0.52, 0.78]

    public static func cloudCrownFeatherImageId(level: Int) -> String {
        "\(cloudCrownImageId)-f\(level)"
    }

    public static func cloudMicroFeatherImageId(level: Int) -> String {
        "\(cloudMicroImageId)-f\(level)"
    }

    // INVARIANT: Coprime 11:7 multiples of 64 (704=11*64, 448=7*64, LCM=4928 px) prevent harmonic tiling lock while keeping 256-byte Metal row alignment.
    public static let cloudGroundShadowSizePx = 704
    public static let cloudMacroSizePx = 704
    public static let cloudCrownSizePx = 704
    public static let cloudMicroSizePx = 448
    public static let botanicalStippleSizePx = 64

    public static let cloudGroundShadowSeed: UInt32 = 0x5456_3335
    public static let cloudMacroSeed: UInt32 = 0x5456_3335
    public static let cloudCrownSeed: UInt32 = 0x5456_3335
    public static let cloudMicroSeed: UInt32 = 0x5456_3336
    public static let botanicalStippleSeed: UInt32 = 0x5456_3337

    private enum ResolvedAtmospherePalette {
        case sunlight
        case obsidian
        case alpine
        case alabaster
    }

    private static func resolvedAtmospherePalette(for theme: TvTheme) -> ResolvedAtmospherePalette {
        if theme.mode == .sunlightHud { return .sunlight }
        if theme.mode == .atlasDark || theme.isDarkAppearance { return .obsidian }
        if theme.preset == .alpine { return .alpine }
        return .alabaster
    }

    public static func themeCacheKey(for theme: TvTheme) -> String {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return "sunlight"
        case .obsidian: return "obsidian"
        case .alpine: return "alpine"
        case .alabaster: return "alabaster"
        }
    }

    public static func themePalette(for theme: TvTheme) -> tv_fog_theme_palette_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_THEME_SUNLIGHT
        case .obsidian: return TV_FOG_THEME_OBSIDIAN
        case .alpine: return TV_FOG_THEME_ALPINE
        case .alabaster: return TV_FOG_THEME_ALABASTER
        }
    }

    public static func nativeDemPalette(for theme: TvTheme) -> NativeDemPalette {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return .sunlight
        case .obsidian: return .obsidian
        case .alpine: return .alpine
        case .alabaster: return .alabaster
        }
    }

    public static func demPalette(for theme: TvTheme) -> tv_fog_dem_palette_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_DEM_PALETTE_SUNLIGHT
        case .obsidian: return TV_FOG_DEM_PALETTE_OBSIDIAN
        case .alpine: return TV_FOG_DEM_PALETTE_ALPINE
        case .alabaster: return TV_FOG_DEM_PALETTE_ALABASTER
        }
    }

    public static func cloudGroundShadowPreset(for theme: TvTheme) -> tv_fog_cloud_preset_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_CLOUD_PRESET_GROUND_SHADOW_SUNLIGHT
        case .obsidian: return TV_FOG_CLOUD_PRESET_GROUND_SHADOW_OBSIDIAN
        case .alpine: return TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALPINE
        case .alabaster: return TV_FOG_CLOUD_PRESET_GROUND_SHADOW_ALABASTER
        }
    }

    public static func cloudMacroPreset(for theme: TvTheme) -> tv_fog_cloud_preset_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_CLOUD_PRESET_MACRO_SUNLIGHT
        case .obsidian: return TV_FOG_CLOUD_PRESET_MACRO_OBSIDIAN
        case .alpine: return TV_FOG_CLOUD_PRESET_MACRO_ALPINE
        case .alabaster: return TV_FOG_CLOUD_PRESET_MACRO_ALABASTER
        }
    }

    public static func cloudCrownPreset(for theme: TvTheme) -> tv_fog_cloud_preset_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_CLOUD_PRESET_CROWN_SUNLIGHT
        case .obsidian: return TV_FOG_CLOUD_PRESET_CROWN_OBSIDIAN
        case .alpine: return TV_FOG_CLOUD_PRESET_CROWN_ALPINE
        case .alabaster: return TV_FOG_CLOUD_PRESET_CROWN_ALABASTER
        }
    }

    public static func cloudMicroPreset(for theme: TvTheme) -> tv_fog_cloud_preset_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT
        case .obsidian: return TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN
        case .alpine: return TV_FOG_CLOUD_PRESET_MICRO_ALPINE
        case .alabaster: return TV_FOG_CLOUD_PRESET_MICRO_ALABASTER
        }
    }

    public static func tileCacheKey(for theme: TvTheme, tuning: Cartography35CloudTuning) -> String {
        "\(themeCacheKey(for: theme))|\(tuning.cacheKeyFragment)"
    }

    public static func isValidCloudTileSize(_ sizePx: Int) -> Bool {
        guard sizePx >= 16, sizePx <= 1024 else { return false }
        let isPowerOfTwo = (sizePx & (sizePx - 1)) == 0
        let isMultipleOf64 = sizePx >= 192 && (sizePx % 64) == 0
        return isPowerOfTwo || isMultipleOf64
    }

    public static func generateCloudTileStraightRgba(
        sizePx: Int,
        seed: UInt32,
        preset: tv_fog_cloud_preset_t,
        tuning: Cartography35CloudTuning? = nil
    ) -> [UInt8]? {
        guard isValidCloudTileSize(sizePx) else { return nil }
        var buffer = [UInt8](repeating: 0, count: sizePx * sizePx * 4)
        let status: tv_fog_status_t
        if let tuning {
            var cTuning = tuning.toCTuning()
            status = buffer.withUnsafeMutableBufferPointer { ptr in
                tv_fog_build_cloud_tile_rgba_v2(
                    UInt32(sizePx),
                    seed,
                    preset,
                    &cTuning,
                    ptr.baseAddress,
                    ptr.count
                )
            }
        } else {
            status = buffer.withUnsafeMutableBufferPointer { ptr in
                tv_fog_build_cloud_tile_rgba_v2(
                    UInt32(sizePx),
                    seed,
                    preset,
                    nil,
                    ptr.baseAddress,
                    ptr.count
                )
            }
        }
        return status == TV_FOG_OK ? buffer : nil
    }

    public static func generateStippleTileStraightRgba(
        sizePx: Int = botanicalStippleSizePx,
        seed: UInt32 = botanicalStippleSeed,
        palette: tv_fog_theme_palette_t
    ) -> [UInt8]? {
        guard sizePx >= 16, sizePx <= 512, (sizePx & (sizePx - 1)) == 0 else { return nil }
        var buffer = [UInt8](repeating: 0, count: sizePx * sizePx * 4)
        let status = buffer.withUnsafeMutableBufferPointer { ptr in
            tv_fog_build_stipple_tile_rgba(
                UInt32(sizePx),
                seed,
                palette.rawValue,
                ptr.baseAddress,
                ptr.count
            )
        }
        return status == TV_FOG_OK ? buffer : nil
    }

    #if canImport(UIKit)
    private struct CachedTileSet {
        let groundShadow: UIImage
        let macro: UIImage
        let crown: UIImage
        let crownFeathers: [UIImage]
        let micro: UIImage
        let microFeathers: [UIImage]
        let clear: UIImage
        let stipple: UIImage
    }

    private static func scaleStraightRgbaAlpha(_ rgba: [UInt8], factor: Double) -> [UInt8] {
        var scaled = rgba
        let clamped = min(max(factor, 0.0), 1.0)
        var i = 3
        while i < scaled.count {
            scaled[i] = UInt8(min(255, max(0, Int((Double(scaled[i]) * clamped).rounded()))))
            i += 4
        }
        return scaled
    }

    private static let cacheLock = NSLock()
    private static var tileCache: [String: CachedTileSet] = [:]
    private static var stippleCache: [String: UIImage] = [:]

    private static func cachedOrBuildStipple(for theme: TvTheme) -> UIImage? {
        let key = themeCacheKey(for: theme)
        cacheLock.lock()
        if let existing = stippleCache[key] {
            cacheLock.unlock()
            return existing
        }
        cacheLock.unlock()

        guard let stippleRaw = generateStippleTileStraightRgba(
            sizePx: botanicalStippleSizePx,
            seed: botanicalStippleSeed,
            palette: themePalette(for: theme)
        ),
              let stippleImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                stippleRaw,
                width: botanicalStippleSizePx,
                height: botanicalStippleSizePx
              ) else {
            return nil
        }
        cacheLock.lock()
        stippleCache[key] = stippleImg
        cacheLock.unlock()
        return stippleImg
    }

    private static func cachedOrBuildTiles(
        for theme: TvTheme,
        tuning: Cartography35CloudTuning
    ) -> CachedTileSet? {
        let key = tileCacheKey(for: theme, tuning: tuning)
        cacheLock.lock()
        if let existing = tileCache[key] {
            cacheLock.unlock()
            return existing
        }
        cacheLock.unlock()

        guard let groundShadowRaw = generateCloudTileStraightRgba(
            sizePx: cloudGroundShadowSizePx,
            seed: cloudGroundShadowSeed,
            preset: cloudGroundShadowPreset(for: theme),
            tuning: tuning
        ),
              let macroRaw = generateCloudTileStraightRgba(
                sizePx: cloudMacroSizePx,
                seed: cloudMacroSeed,
                preset: cloudMacroPreset(for: theme),
                tuning: tuning
              ),
              let crownRaw = generateCloudTileStraightRgba(
                sizePx: cloudCrownSizePx,
                seed: cloudCrownSeed,
                preset: cloudCrownPreset(for: theme),
                tuning: tuning
              ),
              let microRaw = generateCloudTileStraightRgba(
                sizePx: cloudMicroSizePx,
                seed: cloudMicroSeed,
                preset: cloudMicroPreset(for: theme),
                tuning: tuning
              ),
              let stippleRaw = generateStippleTileStraightRgba(
                sizePx: botanicalStippleSizePx,
                seed: botanicalStippleSeed,
                palette: themePalette(for: theme)
              ),
              let groundShadowImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                groundShadowRaw,
                width: cloudGroundShadowSizePx,
                height: cloudGroundShadowSizePx
              ),
              let macroImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                macroRaw,
                width: cloudMacroSizePx,
                height: cloudMacroSizePx
              ),
              let crownImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                crownRaw,
                width: cloudCrownSizePx,
                height: cloudCrownSizePx
              ),
              let microImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                microRaw,
                width: cloudMicroSizePx,
                height: cloudMicroSizePx
              ),
              let clearImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                [UInt8](repeating: 0, count: 16 * 16 * 4),
                width: 16,
                height: 16
              ),
              let stippleImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                stippleRaw,
                width: botanicalStippleSizePx,
                height: botanicalStippleSizePx
              ) else {
            return nil
        }

        var crownFeathers: [UIImage] = []
        var microFeathers: [UIImage] = []
        for level in cloudFeatherLevels {
            guard let crownStep = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                scaleStraightRgbaAlpha(crownRaw, factor: level),
                width: cloudCrownSizePx,
                height: cloudCrownSizePx
            ),
                  let microStep = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                scaleStraightRgbaAlpha(microRaw, factor: level),
                width: cloudMicroSizePx,
                height: cloudMicroSizePx
            ) else {
                return nil
            }
            crownFeathers.append(crownStep)
            microFeathers.append(microStep)
        }

        let built = CachedTileSet(
            groundShadow: groundShadowImg,
            macro: macroImg,
            crown: crownImg,
            crownFeathers: crownFeathers,
            micro: microImg,
            microFeathers: microFeathers,
            clear: clearImg,
            stipple: stippleImg
        )
        cacheLock.lock()
        tileCache[key] = built
        cacheLock.unlock()
        return built
    }

    #if canImport(MapLibre)
    /// Registers all Cartography 3.5++ procedural pattern tiles synchronously on an `MLNStyle`.
    /// Must be called inside `didFinishLoadingStyle` for both live `MLNMapView` and `MLNMapSnapshotter`.
    @MainActor
    public static func registerImages(
        on style: MLNStyle,
        theme: TvTheme,
        tuning: Cartography35CloudTuning? = nil
    ) {
        let resolvedTuning = tuning ?? Cartography35CloudTuning.resolve(for: theme)
        guard let tiles = cachedOrBuildTiles(for: theme, tuning: resolvedTuning) else { return }
        style.setImage(tiles.groundShadow, forName: cloudGroundShadowImageId)
        style.setImage(tiles.macro, forName: cloudMacroImageId)
        style.setImage(tiles.crown, forName: cloudCrownImageId)
        for (index, image) in tiles.crownFeathers.enumerated() {
            style.setImage(image, forName: cloudCrownFeatherImageId(level: index))
        }
        style.setImage(tiles.micro, forName: cloudMicroImageId)
        for (index, image) in tiles.microFeathers.enumerated() {
            style.setImage(image, forName: cloudMicroFeatherImageId(level: index))
        }
        style.setImage(tiles.clear, forName: cloudClearImageId)
        style.setImage(tiles.stipple, forName: botanicalStippleImageId)
    }

    /// Lightweight registration for fog-free maps (e.g. RideDetailView) that skips generating 4 volumetric cloud textures.
    @MainActor
    public static func registerBotanicalStippleOnly(
        on style: MLNStyle,
        theme: TvTheme
    ) {
        guard let stipple = cachedOrBuildStipple(for: theme) else { return }
        style.setImage(stipple, forName: botanicalStippleImageId)
    }
    #endif
    #endif
}

// MARK: - 3D Atmospheric Horizon Mist Policy

public enum Cartography35HorizonPolicy {
    public static let maxCameraPitchDeg: Double = 55.0
    public static let fadeStartPitchDeg: Double = 25.0
    public static let fadeFullPitchDeg: Double = 50.0

    public static func clampedPitch(_ pitchDeg: Double) -> Double {
        guard pitchDeg.isFinite else { return 0.0 }
        return min(max(pitchDeg, 0.0), maxCameraPitchDeg)
    }

    public static func opacity(
        pitchDeg: Double,
        theme: TvTheme,
        style: TraVerseMapBackdropStyle = .atlasCorridor
    ) -> Double {
        guard theme.mode != .sunlightHud,
              theme.mapFog.skyHorizonTop.alpha > 0.001,
              style != .sharePostcard,
              style != .privacyZoneEditor,
              pitchDeg.isFinite else {
            return 0.0
        }
        let span = max(1.0, fadeFullPitchDeg - fadeStartPitchDeg)
        return min(max((pitchDeg - fadeStartPitchDeg) / span, 0.0), 1.0)
    }
}

#if DEBUG
enum DemTiming {
    private static let log = OSLog(subsystem: "app.traverse", category: .pointsOfInterest)

    static func mark(_ phase: StaticString) {
        guard ProcessInfo.processInfo.arguments.contains("--qa-dem-timing") else { return }
        os_signpost(.event, log: log, name: phase)
    }
}
#endif

struct DemIndexRevision: Codable, Equatable, Sendable {
    let inode: UInt64
    let size: UInt64
    let modified: TimeInterval

    init?(_ directory: URL) {
        let index = directory.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: index.path),
              let inode = attrs[.systemFileNumber] as? NSNumber,
              let size = attrs[.size] as? NSNumber, size.uint64Value > 0,
              let date = attrs[.modificationDate] as? Date else { return nil }
        self.inode = inode.uint64Value
        self.size = size.uint64Value
        modified = date.timeIntervalSince1970
    }
}

public struct Cartography35DemReliefDescriptor: Sendable, Equatable {
    let id = UUID()
    public let packId: String
    public let presetKey: String
    public let bbox: RegionPackCatalogBBox
    public let hillshadeImageURL: URL
    public let contoursGeoJsonURL: URL
    let image: CGImage
    let contours: Data
    let indexRevision: DemIndexRevision?
    let needsPersistence: Bool

    public static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
}

struct DemPresentation {
    let minor: Double
    let major: Double
    let duration: Double

    init(theme: TvTheme, reduceMotion: Bool) {
        switch Cartography35PatternAtlas.themeCacheKey(for: theme) {
        case "alpine": (minor, major) = (0.50, 0.88)
        case "obsidian": (minor, major) = (0.49, 0.88)
        case "sunlight": (minor, major) = (0, 0)
        default: (minor, major) = (0.46, 0.86)
        }
        duration = reduceMotion ? 0 : 0.24
    }
}

actor DemReliefLoader {
    func load(
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        theme: TvTheme,
        demProvider: RegionPackDemProvider,
        nativeCore: (any NativeCoreBridging)?
    ) -> Cartography35DemReliefDescriptor? {
        guard !Task.isCancelled else { return nil }
        return Cartography35DemReliefCache.loadOrBuild(
            packDirectory: packDirectory, packBBox: packBBox, theme: theme,
            demProvider: demProvider, nativeCore: nativeCore, deferPersistence: true
        )
    }

    func persist(_ descriptor: Cartography35DemReliefDescriptor) {
        Cartography35DemReliefCache.persist(descriptor)
    }
}

public struct DemViewportPackCandidate: Sendable, Equatable {
    public let packId: String
    public let directory: URL
    public let bbox: RegionPackCatalogBBox

    public init(packId: String, directory: URL, bbox: RegionPackCatalogBBox) {
        self.packId = packId
        self.directory = directory
        self.bbox = bbox
    }
}

struct DemPackCatalogFingerprint: Equatable, Sendable {
    let rootPath: String
    let rootInode: UInt64
    let rootModified: TimeInterval
    let rootReferenceCount: UInt64
    let mountedBasemap: URL?
    let mountedPackBBox: RegionPackCatalogBBox?

    init(root: URL, mountedBasemap: URL?, mountedPackBBox: RegionPackCatalogBBox?) {
        self.rootPath = root.path
        if let attrs = try? FileManager.default.attributesOfItem(atPath: root.path) {
            self.rootInode = (attrs[.systemFileNumber] as? NSNumber)?.uint64Value ?? 0
            self.rootModified = (attrs[.modificationDate] as? Date)?.timeIntervalSinceReferenceDate ?? 0
            self.rootReferenceCount = (attrs[.referenceCount] as? NSNumber)?.uint64Value ?? 0
        } else {
            self.rootInode = 0
            self.rootModified = 0
            self.rootReferenceCount = 0
        }
        self.mountedBasemap = mountedBasemap
        self.mountedPackBBox = mountedPackBBox
    }
}

struct DemPackCandidateCache: Sendable {
    private var lastFingerprint: DemPackCatalogFingerprint?
    private var cachedCandidates: [DemViewportPackCandidate] = []

    mutating func invalidate() {
        lastFingerprint = nil
        cachedCandidates = []
    }

    mutating func resolve(
        root: URL,
        mountedBasemap: URL?,
        mountedPackBBox: RegionPackCatalogBBox?,
        load: () -> [DemViewportPackCandidate]
    ) -> [DemViewportPackCandidate] {
        let fingerprint = DemPackCatalogFingerprint(
            root: root,
            mountedBasemap: mountedBasemap,
            mountedPackBBox: mountedPackBBox
        )
        if lastFingerprint == fingerprint {
            return cachedCandidates
        }
        let loaded = load()
        lastFingerprint = fingerprint
        cachedCandidates = loaded
        return loaded
    }
}

public enum Cartography35DemReliefCache {
    public static let hillshadeSourceId = "dem-hillshade-source"
    public static let hillshadeSecondarySourceId = "dem-hillshade-source-2"
    public static let contoursSourceId = "dem-contours-source"

    public static let hillshadeLayerId = "dem-hillshade-raster"
    public static let hillshadeSecondaryLayerId = "dem-hillshade-raster-2"
    public static let contoursLineLayerId = "dem-contours-line"
    public static let contoursLabelLayerId = "dem-contours-label"

    public static let maxActiveDemSlots = 2
    public static let hillshadeMinZoom: Double = 7.0
    public static let emptyFeatureCollectionGeoJson = #"{"type":"FeatureCollection","features":[]}"#

    private static let cacheVersion = 3
    private static let defaultMaxDimensionPx: UInt32 = 1024
    // Zero delegates contour spacing to the native P95–P05 relief calculation.
    private static let adaptiveStepMeters: UInt32 = 0

    private struct CacheMeta: Codable, Equatable {
        let version: Int
        let packId: String
        let indexRevision: DemIndexRevision
        let bbox: RegionPackCatalogBBox
    }

    public static func hillshadeURL(in packDirectory: URL, presetKey: String) -> URL {
        packDirectory.appendingPathComponent("dem_relief_v3_\(presetKey).png", isDirectory: false)
    }

    public static func contoursURL(in packDirectory: URL) -> URL {
        packDirectory.appendingPathComponent("dem_contours_v3.geojson", isDirectory: false)
    }

    private static func metaURL(in packDirectory: URL, presetKey: String) -> URL {
        packDirectory.appendingPathComponent(".dem_relief_v3_\(presetKey).meta.json", isDirectory: false)
    }

    @discardableResult
    public static func purgeLegacyV2Cache(in directory: URL) -> Int {
        var names = ["dem_contours_v2.geojson", "dem_terraces_v2.geojson", "dem_bounds_v2.meta"]
        for key in ["alabaster", "alpine", "obsidian", "sunlight"] {
            names += ["dem_relief_v2_\(key).png", ".dem_relief_v2_\(key).meta.json"]
        }
        var removed = 0
        for name in names {
            let url = directory.appendingPathComponent(name, isDirectory: false)
            guard let values = try? url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey]),
                  values.isRegularFile == true,
                  values.isSymbolicLink != true else { continue }
            if (try? FileManager.default.removeItem(at: url)) != nil {
                removed += 1
            }
        }
        return removed
    }

    static func bboxAreaDegreesSq(_ bbox: RegionPackCatalogBBox) -> Double {
        max(0.0, bbox.maxLon - bbox.minLon) * max(0.0, bbox.maxLat - bbox.minLat)
    }

    static func bboxesIntersect(_ a: RegionPackCatalogBBox, _ b: RegionPackCatalogBBox) -> Bool {
        a.minLon < b.maxLon && a.maxLon > b.minLon
            && a.minLat < b.maxLat && a.maxLat > b.minLat
    }

    static func bboxContains(outer: RegionPackCatalogBBox, inner: RegionPackCatalogBBox) -> Bool {
        inner.minLon >= outer.minLon && inner.maxLon <= outer.maxLon
            && inner.minLat >= outer.minLat && inner.maxLat <= outer.maxLat
    }

    private static func squaredDistanceToBBox(lat: Double, lon: Double, bbox: RegionPackCatalogBBox) -> Double {
        let clampedLat = min(max(lat, bbox.minLat), bbox.maxLat)
        let clampedLon = min(max(lon, bbox.minLon), bbox.maxLon)
        let dLat = lat - clampedLat
        let dLon = lon - clampedLon
        return dLat * dLat + dLon * dLon
    }

    public static func selectViewportDemPacks(
        mountedPacks: [DemViewportPackCandidate],
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double,
        maxSlots: Int = maxActiveDemSlots
    ) -> [DemViewportPackCandidate] {
        guard zoom.isFinite, zoom >= hillshadeMinZoom, !mountedPacks.isEmpty, maxSlots > 0 else {
            return []
        }
        guard minLat.isFinite, maxLat.isFinite, minLon.isFinite, maxLon.isFinite else {
            return []
        }
        let vpMinLat = min(minLat, maxLat)
        let vpMaxLat = max(minLat, maxLat)
        let vpMinLon = min(minLon, maxLon)
        let vpMaxLon = max(minLon, maxLon)
        let viewportBox = RegionPackCatalogBBox(
            minLon: vpMinLon,
            minLat: vpMinLat,
            maxLon: vpMaxLon > vpMinLon ? vpMaxLon : vpMinLon + 1e-4,
            maxLat: vpMaxLat > vpMinLat ? vpMaxLat : vpMinLat + 1e-4
        )
        let intersecting = mountedPacks.filter { pack in
            bboxesIntersect(pack.bbox, viewportBox)
        }
        guard !intersecting.isEmpty else { return [] }

        // Suppress child city pack when its enclosing oblast pack is also installed & visible to prevent double hillshade stacking.
        let filtered = intersecting.filter { candidate in
            let candidateArea = bboxAreaDegreesSq(candidate.bbox)
            return !intersecting.contains { parent in
                parent.packId != candidate.packId
                    && bboxAreaDegreesSq(parent.bbox) > candidateArea
                    && bboxContains(outer: parent.bbox, inner: candidate.bbox)
            }
        }
        let nonNested = filtered.isEmpty ? intersecting : filtered

        let centerLat = (vpMinLat + vpMaxLat) * 0.5
        let centerLon = (vpMinLon + vpMaxLon) * 0.5
        let sorted = nonNested.sorted { lhs, rhs in
            let lhsDistSq = squaredDistanceToBBox(lat: centerLat, lon: centerLon, bbox: lhs.bbox)
            let rhsDistSq = squaredDistanceToBBox(lat: centerLat, lon: centerLon, bbox: rhs.bbox)
            if lhsDistSq != rhsDistSq {
                return lhsDistSq < rhsDistSq
            }
            let lhsArea = bboxAreaDegreesSq(lhs.bbox)
            let rhsArea = bboxAreaDegreesSq(rhs.bbox)
            if lhsArea != rhsArea {
                return lhsArea < rhsArea
            }
            return lhs.packId < rhs.packId
        }
        return Array(sorted.prefix(maxSlots))
    }

    public static func mergeDemContourFeatureCollections(_ geoJsons: [String]) -> String {
        let merged = mergeDemContourFeatureCollectionsData(geoJsons.map { Data($0.utf8) })
        return String(data: merged, encoding: .utf8) ?? emptyFeatureCollectionGeoJson
    }

    public static func mergeDemContourFeatureCollectionsData(_ geoJsons: [Data]) -> Data {
        var mergedFeatures: [[String: Any]] = []
        for raw in geoJsons where !raw.isEmpty {
            guard let json = try? JSONSerialization.jsonObject(with: raw) as? [String: Any],
                  (json["type"] as? String) == "FeatureCollection",
                  let features = json["features"] as? [Any],
                  !features.isEmpty else {
                continue
            }
            for case let feature as [String: Any] in features {
                mergedFeatures.append(feature)
            }
        }
        guard !mergedFeatures.isEmpty else {
            return Data(emptyFeatureCollectionGeoJson.utf8)
        }
        let collection: [String: Any] = [
            "type": "FeatureCollection",
            "features": mergedFeatures,
        ]
        guard let encoded = try? JSONSerialization.data(withJSONObject: collection, options: [.sortedKeys]) else {
            return Data(emptyFeatureCollectionGeoJson.utf8)
        }
        return encoded
    }

    private static func decodePNG(_ url: URL) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              CGImageSourceGetType(source) as String? == "public.png",
              CGImageSourceGetStatus(source) == .statusComplete,
              let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = info[kCGImagePropertyPixelWidth] as? Int,
              let height = info[kCGImagePropertyPixelHeight] as? Int,
              max(width, height) <= defaultMaxDimensionPx else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
    }

    public static func isValidPngFile(at url: URL) -> Bool { decodePNG(url) != nil }

    public static func loadOrBuild(
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        theme: TvTheme,
        demProvider: RegionPackDemProvider,
        nativeCore: (any NativeCoreBridging)? = nil,
        deferPersistence: Bool = false
    ) -> Cartography35DemReliefDescriptor? {
        guard theme.mode != .sunlightHud else { return nil }
        purgeLegacyV2Cache(in: packDirectory)
        let packId = packDirectory.lastPathComponent
        let presetKey = Cartography35PatternAtlas.themeCacheKey(for: theme)
        guard let indexRevision = DemIndexRevision(packDirectory) else { return nil }
        let pngURL = hillshadeURL(in: packDirectory, presetKey: presetKey)
        let contURL = contoursURL(in: packDirectory)
        let metaFile = metaURL(in: packDirectory, presetKey: presetKey)
        if let metaData = try? Data(contentsOf: metaFile),
           let meta = try? JSONDecoder().decode(CacheMeta.self, from: metaData),
           meta == CacheMeta(version: cacheVersion, packId: packId, indexRevision: indexRevision, bbox: packBBox),
           let image = decodePNG(pngURL),
           let data = try? Data(contentsOf: contURL),
           let collection = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           collection["type"] as? String == "FeatureCollection", collection["features"] is [Any],
           !Task.isCancelled, indexRevision == DemIndexRevision(packDirectory) {
            return Cartography35DemReliefDescriptor(
                packId: packId, presetKey: presetKey, bbox: packBBox,
                hillshadeImageURL: pngURL, contoursGeoJsonURL: contURL, image: image, contours: data,
                indexRevision: indexRevision, needsPersistence: false
            )
        }

        demProvider.invalidateSnapshot()
        guard let snapshot = demProvider.rideableHexSnapshot(packId: packId), !snapshot.isEmpty else {
            return nil
        }

        var validIds: [UInt64] = []
        var validElevs: [Int16] = []
        validIds.reserveCapacity(snapshot.count)
        validElevs.reserveCapacity(snapshot.count)
        for i in 0..<snapshot.count {
            if i.isMultiple(of: 16_384), Task.isCancelled { return nil }
            let elev = snapshot.elevationsMeters[i]
            guard RideableHexSnapshot.isValidElevationMeters(elev) else { continue }
            validIds.append(snapshot.sortedH3Ids[i])
            validElevs.append(elev)
        }
        guard !validIds.isEmpty, !Task.isCancelled else { return nil }

        if let nativeCore,
           let batchResolved = try? nativeCore.batchResolveFogCells(validIds),
           batchResolved.count == validIds.count {
            var bridgeSamples: [NativeDemSample] = []
            bridgeSamples.reserveCapacity(batchResolved.count)
            for idx in 0..<batchResolved.count {
                bridgeSamples.append(NativeDemSample(
                    latDeg: batchResolved[idx].centerLat,
                    lonDeg: batchResolved[idx].centerLon,
                    elevationMeters: validElevs[idx]
                ))
            }
            let opts = NativeDemReliefV2Options(
                minLat: packBBox.minLat,
                maxLat: packBBox.maxLat,
                minLon: packBBox.minLon,
                maxLon: packBBox.maxLon,
                maxDimensionPx: defaultMaxDimensionPx,
                minorStepMeters: adaptiveStepMeters,
                majorStepMeters: adaptiveStepMeters,
                palette: Cartography35PatternAtlas.nativeDemPalette(for: theme),
                terraceBandCount: 0,
                terraceMaxDimensionPx: 0,
                terraceStepHeightMeters: 0,
                minElevationStepMeters: 0
            )
            if let output = try? nativeCore.buildDemReliefV2(samples: bridgeSamples, options: opts),
               output.width > 0,
               output.height > 0,
               output.rgbaPixels.count == output.width * output.height * 4,
               let descriptor = prepareDemRelief(
                   straightRgba: Array(output.rgbaPixels),
                   width: output.width,
                   height: output.height,
                   contoursData: Data(output.contoursGeoJson.utf8),
                   packDirectory: packDirectory,
                   packBBox: packBBox,
                   presetKey: presetKey,
                   indexRevision: indexRevision, deferPersistence: deferPersistence
               ) {
                return descriptor
            }
        }

        guard !Task.isCancelled else { return nil }
        var samples: [tv_fog_dem_sample_t] = []
        samples.reserveCapacity(validIds.count)
        for i in 0..<validIds.count {
            guard let center = H3CellGeometry.cellToLatLng(validIds[i]) else { continue }
            samples.append(tv_fog_dem_sample_t(
                lat_deg: center.latDeg,
                lon_deg: center.lonDeg,
                elevation_m: validElevs[i],
                reserved: 0
            ))
        }
        guard !samples.isEmpty else { return nil }

        return buildAndCacheFromSamples(
            samples: samples,
            packDirectory: packDirectory,
            packBBox: packBBox,
            theme: theme,
            indexRevision: indexRevision, deferPersistence: deferPersistence
        )
    }

    // Native DEM combines hypsometric tint and directional light. Keep the low-slope tint and coverage holes intact.
    static func enhanceShading(_ pixels: inout [UInt8], presetKey: String) {
        let dark = presetKey == "obsidian"
        let low = dark ? 52 : 150
        let high = dark ? 150 : 190
        let levels: [Int] = (0...255).map { value in
            let deviation = max(0, low - value, value - high)
            return min(100, deviation * (dark ? 3 : 2))
        }
        guard pixels.count.isMultiple(of: 4) else { return }
        for i in stride(from: 0, to: pixels.count, by: 4) {
            let alpha = Int(pixels[i + 3])
            guard alpha > 6, alpha < 220 else { continue }
            let luminance = (Int(pixels[i]) + 2 * Int(pixels[i + 1]) + Int(pixels[i + 2])) / 4
            let amount = levels[luminance] * min(100, (alpha - 6) * 5)
            let boost = alpha * (220 - alpha) * amount / 2_500_000
            pixels[i + 3] = UInt8(alpha + boost)
        }
    }

    private static func prepareDemRelief(
        straightRgba: [UInt8],
        width: Int,
        height: Int,
        contoursData: Data,
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        presetKey: String,
        indexRevision: DemIndexRevision?,
        deferPersistence: Bool
    ) -> Cartography35DemReliefDescriptor? {
        guard !Task.isCancelled else { return nil }
        var enhanced = straightRgba
        enhanceShading(&enhanced, presetKey: presetKey)
        guard let image = Cartography35RgbaConverter.makeCGImageFromStraightRgba(enhanced, width: width, height: height),
              !Task.isCancelled, indexRevision == DemIndexRevision(packDirectory) else { return nil }
        let dem = Cartography35DemReliefDescriptor(
            packId: packDirectory.lastPathComponent, presetKey: presetKey, bbox: packBBox,
            hillshadeImageURL: hillshadeURL(in: packDirectory, presetKey: presetKey),
            contoursGeoJsonURL: contoursURL(in: packDirectory), image: image, contours: contoursData,
            indexRevision: indexRevision, needsPersistence: deferPersistence
        )
        if !deferPersistence { persist(dem) }
        return dem
    }

    static func persist(_ dem: Cartography35DemReliefDescriptor) {
        let directory = dem.hillshadeImageURL.deletingLastPathComponent()
        guard !Task.isCancelled, let png = Cartography35RgbaConverter.encodePng(dem.image),
              !Task.isCancelled, dem.indexRevision == DemIndexRevision(directory) else { return }
        let header = metaURL(in: directory, presetKey: dem.presetKey)
        do {
            // Publish metadata last so an interrupted write cannot validate a partial cache.
            if FileManager.default.fileExists(atPath: header.path) { try FileManager.default.removeItem(at: header) }
            try png.write(to: dem.hillshadeImageURL, options: .atomic)
            try dem.contours.write(to: dem.contoursGeoJsonURL, options: .atomic)
            if let revision = dem.indexRevision, revision == DemIndexRevision(directory) {
                let meta = CacheMeta(version: cacheVersion, packId: dem.packId, indexRevision: revision, bbox: dem.bbox)
                try JSONEncoder().encode(meta).write(to: header, options: .atomic)
            }
            for var url in [dem.hillshadeImageURL, dem.contoursGeoJsonURL, header] {
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try? url.setResourceValues(values)
            }
            purgeLegacyV2Cache(in: directory)
        } catch {
            // A read-only region can still display the in-memory relief.
        }
    }

    static func buildAndCacheFromSamples(
        samples: [tv_fog_dem_sample_t],
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        theme: TvTheme,
        indexRevision: DemIndexRevision? = nil,
        deferPersistence: Bool = false
    ) -> Cartography35DemReliefDescriptor? {
        guard theme.mode != .sunlightHud, !samples.isEmpty else { return nil }
        let revision = indexRevision ?? DemIndexRevision(packDirectory)
        let presetKey = Cartography35PatternAtlas.themeCacheKey(for: theme)

        var options = tv_fog_dem_v2_options_t(
            bbox: tv_fog_dem_bbox_t(
                min_lat: packBBox.minLat,
                max_lat: packBBox.maxLat,
                min_lon: packBBox.minLon,
                max_lon: packBBox.maxLon,
                max_dimension_px: defaultMaxDimensionPx,
                minor_step_m: adaptiveStepMeters,
                major_step_m: adaptiveStepMeters
            ),
            palette: Cartography35PatternAtlas.demPalette(for: theme).rawValue,
            terrace_band_count: 0,
            terrace_max_dim_px: 0,
            terrace_step_height_m: 0,
            min_elevation_step_m: 0
        )

        var out = tv_fog_dem_output_v2_t()
        let status = samples.withUnsafeBufferPointer { buf in
            tv_fog_dem_build_relief_v2(buf.baseAddress, buf.count, &options, &out)
        }
        defer { tv_fog_dem_output_v2_free(&out) }

        guard status == TV_FOG_OK,
              let rgbaPtr = out.rgba_pixels,
              out.width > 0,
              out.height > 0 else {
            return nil
        }

        let byteCount = Int(out.width) * Int(out.height) * 4
        let straightRgba = Array(UnsafeBufferPointer(start: rgbaPtr, count: byteCount))
        guard let contours = out.contours_geojson_utf8, out.contours_geojson_len > 0 else { return nil }
        return prepareDemRelief(
            straightRgba: straightRgba, width: Int(out.width), height: Int(out.height),
            contoursData: Data(bytes: contours, count: out.contours_geojson_len),
            packDirectory: packDirectory, packBBox: packBBox, presetKey: presetKey,
            indexRevision: revision, deferPersistence: deferPersistence
        )
    }
}
