import CFogPrep
import CoreGraphics
import Foundation
import ImageIO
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

// MARK: - Periodic Torus Cloud & Botanical Stipple Pattern Atlas (C++20 CFogPrep)

public enum Cartography35PatternAtlas {
    public static let cloudMacroImageId = "fog-cloud-macro-512"
    public static let cloudMicroImageId = "fog-cloud-micro-256"
    public static let botanicalStippleImageId = "botanical-stipple-64"

    // INVARIANT: Coprime 11:7 multiples of 64 (704=11*64, 448=7*64, LCM=4928 px) prevent harmonic tiling lock while keeping 256-byte Metal row alignment.
    public static let cloudMacroSizePx = 704
    public static let cloudMicroSizePx = 448
    public static let botanicalStippleSizePx = 64

    public static let cloudMacroSeed: UInt32 = 0x5456_3335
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

    public static func demPalette(for theme: TvTheme) -> tv_fog_dem_palette_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_DEM_PALETTE_SUNLIGHT
        case .obsidian: return TV_FOG_DEM_PALETTE_OBSIDIAN
        case .alpine: return TV_FOG_DEM_PALETTE_ALPINE
        case .alabaster: return TV_FOG_DEM_PALETTE_ALABASTER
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

    public static func cloudMicroPreset(for theme: TvTheme) -> tv_fog_cloud_preset_t {
        switch resolvedAtmospherePalette(for: theme) {
        case .sunlight: return TV_FOG_CLOUD_PRESET_MICRO_SUNLIGHT
        case .obsidian: return TV_FOG_CLOUD_PRESET_MICRO_OBSIDIAN
        case .alpine: return TV_FOG_CLOUD_PRESET_MICRO_ALPINE
        case .alabaster: return TV_FOG_CLOUD_PRESET_MICRO_ALABASTER
        }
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
        preset: tv_fog_cloud_preset_t
    ) -> [UInt8]? {
        guard isValidCloudTileSize(sizePx) else { return nil }
        var buffer = [UInt8](repeating: 0, count: sizePx * sizePx * 4)
        let status = buffer.withUnsafeMutableBufferPointer { ptr in
            tv_fog_build_cloud_tile_rgba(
                UInt32(sizePx),
                seed,
                preset,
                ptr.baseAddress,
                ptr.count
            )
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
        let macro: UIImage
        let micro: UIImage
        let stipple: UIImage
    }

    private static let cacheLock = NSLock()
    private static var tileCache: [String: CachedTileSet] = [:]

    private static func cachedOrBuildTiles(for theme: TvTheme) -> CachedTileSet? {
        let key = themeCacheKey(for: theme)
        cacheLock.lock()
        if let existing = tileCache[key] {
            cacheLock.unlock()
            return existing
        }
        cacheLock.unlock()

        guard let macroRaw = generateCloudTileStraightRgba(
            sizePx: cloudMacroSizePx,
            seed: cloudMacroSeed,
            preset: cloudMacroPreset(for: theme)
        ),
              let microRaw = generateCloudTileStraightRgba(
                sizePx: cloudMicroSizePx,
                seed: cloudMicroSeed,
                preset: cloudMicroPreset(for: theme)
              ),
              let stippleRaw = generateStippleTileStraightRgba(
                sizePx: botanicalStippleSizePx,
                seed: botanicalStippleSeed,
                palette: themePalette(for: theme)
              ),
              let macroImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                macroRaw,
                width: cloudMacroSizePx,
                height: cloudMacroSizePx
              ),
              let microImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                microRaw,
                width: cloudMicroSizePx,
                height: cloudMicroSizePx
              ),
              let stippleImg = Cartography35RgbaConverter.makePinned2xUIImageFromStraightRgba(
                stippleRaw,
                width: botanicalStippleSizePx,
                height: botanicalStippleSizePx
              ) else {
            return nil
        }

        let built = CachedTileSet(macro: macroImg, micro: microImg, stipple: stippleImg)
        cacheLock.lock()
        tileCache[key] = built
        cacheLock.unlock()
        return built
    }

    #if canImport(MapLibre)
    /// Registers all Cartography 3.5 procedural pattern tiles synchronously on an `MLNStyle`.
    /// Must be called inside `didFinishLoadingStyle` for both live `MLNMapView` and `MLNMapSnapshotter`.
    @MainActor
    public static func registerImages(on style: MLNStyle, theme: TvTheme) {
        guard let tiles = cachedOrBuildTiles(for: theme) else { return }
        style.setImage(tiles.macro, forName: cloudMacroImageId)
        style.setImage(tiles.micro, forName: cloudMicroImageId)
        style.setImage(tiles.stipple, forName: botanicalStippleImageId)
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

// MARK: - Offline 3D Maquette DEM Relief Generator & Disk Cache

public struct Cartography35DemReliefDescriptor: Sendable, Equatable {
    public let packId: String
    public let presetKey: String
    public let bbox: RegionPackCatalogBBox
    public let hillshadeImageURL: URL
    public let terracesGeoJsonURL: URL
    public let contoursGeoJsonURL: URL
    public let terraceBandCount: Int

    public init(
        packId: String,
        presetKey: String,
        bbox: RegionPackCatalogBBox,
        hillshadeImageURL: URL,
        terracesGeoJsonURL: URL,
        contoursGeoJsonURL: URL,
        terraceBandCount: Int
    ) {
        self.packId = packId
        self.presetKey = presetKey
        self.bbox = bbox
        self.hillshadeImageURL = hillshadeImageURL
        self.terracesGeoJsonURL = terracesGeoJsonURL
        self.contoursGeoJsonURL = contoursGeoJsonURL
        self.terraceBandCount = terraceBandCount
    }
}

public enum Cartography35DemReliefCache {
    public static let hillshadeSourceId = "dem-hillshade-source"
    public static let terracesSourceId = "dem-terraces-source"
    public static let contoursSourceId = "dem-contours-source"

    public static let hillshadeLayerId = "dem-hillshade-raster"
    public static let terracesLayerId = "dem-terraces-3d"
    public static let contoursLineLayerId = "dem-contours-line"
    public static let contoursLabelLayerId = "dem-contours-label"

    private static let cacheVersion = 2
    private static let defaultMaxDimensionPx: UInt32 = 1024
    private static let defaultMinorStepMeters: UInt32 = 10
    private static let defaultMajorStepMeters: UInt32 = 20
    private static let defaultTerraceBandCount: UInt32 = 6
    private static let defaultTerraceMaxDimPx: UInt32 = 512
    private static let defaultTerraceStepHeightMeters: Float = 1.6
    private static let defaultMinElevationStepMeters: Float = 8.0

    private struct CacheMeta: Codable, Equatable {
        let version: Int
        let hexIndexSize: UInt64
        let hexIndexMtime: Int64
        let terraceBandCount: Int
    }

    public static func hillshadeURL(in packDirectory: URL, presetKey: String) -> URL {
        packDirectory.appendingPathComponent("dem_relief_v2_\(presetKey).png", isDirectory: false)
    }

    public static func terracesURL(in packDirectory: URL) -> URL {
        packDirectory.appendingPathComponent("dem_terraces_v2.geojson", isDirectory: false)
    }

    public static func contoursURL(in packDirectory: URL) -> URL {
        packDirectory.appendingPathComponent("dem_contours_v2.geojson", isDirectory: false)
    }

    private static func metaURL(in packDirectory: URL, presetKey: String) -> URL {
        packDirectory.appendingPathComponent(".dem_relief_v2_\(presetKey).meta.json", isDirectory: false)
    }

    private static let pngSignature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]

    private static func isNonEmptyFile(at url: URL) -> Bool {
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
              let size = (attrs[.size] as? NSNumber)?.uint64Value else {
            return false
        }
        return size > 0
    }

    public static func isValidPngFile(at url: URL) -> Bool {
        guard isNonEmptyFile(at: url),
              let handle = try? FileHandle(forReadingFrom: url) else {
            return false
        }
        defer { try? handle.close() }
        guard let header = try? handle.read(upToCount: pngSignature.count),
              header.count == pngSignature.count else {
            return false
        }
        return Array(header) == pngSignature
    }

    public static func isValidCachedArtifactSet(
        pngURL: URL,
        terrURL: URL,
        contURL: URL
    ) -> Bool {
        isValidPngFile(at: pngURL) && isNonEmptyFile(at: terrURL) && isNonEmptyFile(at: contURL)
    }

    /// Loads cached 3D Maquette DEM relief artifacts from `<packDir>` or builds them off-MainActor via C++20 `tv_fog_dem_build_relief_v2`.
    /// Returns `nil` cleanly on Sunlight HUD, missing `hex_index.bin.zst`, or completely flat packs.
    public static func loadOrBuild(
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        theme: TvTheme,
        demProvider: RegionPackDemProvider
    ) -> Cartography35DemReliefDescriptor? {
        guard theme.mode != .sunlightHud else { return nil }
        let packId = packDirectory.lastPathComponent
        let presetKey = Cartography35PatternAtlas.themeCacheKey(for: theme)
        let fm = FileManager.default
        let hexIndexFile = packDirectory.appendingPathComponent(RegionPackDemProvider.hexIndexFilename, isDirectory: false)
        guard let hexAttrs = try? fm.attributesOfItem(atPath: hexIndexFile.path),
              let hexSize = (hexAttrs[.size] as? NSNumber)?.uint64Value,
              hexSize > 0 else {
            return nil
        }
        let hexMtime = Int64(((hexAttrs[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0).rounded())

        let pngURL = hillshadeURL(in: packDirectory, presetKey: presetKey)
        let terrURL = terracesURL(in: packDirectory)
        let contURL = contoursURL(in: packDirectory)
        let metaFile = metaURL(in: packDirectory, presetKey: presetKey)

        if isValidCachedArtifactSet(pngURL: pngURL, terrURL: terrURL, contURL: contURL),
           let metaData = try? Data(contentsOf: metaFile),
           let meta = try? JSONDecoder().decode(CacheMeta.self, from: metaData),
           meta.version == cacheVersion,
           meta.hexIndexSize == hexSize,
           meta.hexIndexMtime == hexMtime {
            return Cartography35DemReliefDescriptor(
                packId: packId,
                presetKey: presetKey,
                bbox: packBBox,
                hillshadeImageURL: pngURL,
                terracesGeoJsonURL: terrURL,
                contoursGeoJsonURL: contURL,
                terraceBandCount: meta.terraceBandCount
            )
        }

        guard let snapshot = demProvider.rideableHexSnapshot(packId: packId), !snapshot.isEmpty else {
            return nil
        }

        var samples: [tv_fog_dem_sample_t] = []
        samples.reserveCapacity(snapshot.count)
        for i in 0..<snapshot.count {
            let elev = snapshot.elevationsMeters[i]
            guard RideableHexSnapshot.isValidElevationMeters(elev) else { continue }
            guard let center = H3CellGeometry.cellToLatLng(snapshot.sortedH3Ids[i]) else { continue }
            samples.append(tv_fog_dem_sample_t(
                lat_deg: center.latDeg,
                lon_deg: center.lonDeg,
                elevation_m: elev,
                reserved: 0
            ))
        }
        guard !samples.isEmpty else { return nil }

        return buildAndCacheFromSamples(
            samples: samples,
            packDirectory: packDirectory,
            packBBox: packBBox,
            theme: theme,
            hexSize: hexSize,
            hexMtime: hexMtime
        )
    }

    /// Direct C++20 `tv_fog_dem_build_relief_v2` builder exposed for deterministic unit tests and cache generation.
    public static func buildAndCacheFromSamples(
        samples: [tv_fog_dem_sample_t],
        packDirectory: URL,
        packBBox: RegionPackCatalogBBox,
        theme: TvTheme,
        hexSize: UInt64 = 0,
        hexMtime: Int64 = 0
    ) -> Cartography35DemReliefDescriptor? {
        guard theme.mode != .sunlightHud, !samples.isEmpty else { return nil }
        let packId = packDirectory.lastPathComponent
        let presetKey = Cartography35PatternAtlas.themeCacheKey(for: theme)

        var options = tv_fog_dem_v2_options_t(
            bbox: tv_fog_dem_bbox_t(
                min_lat: packBBox.minLat,
                max_lat: packBBox.maxLat,
                min_lon: packBBox.minLon,
                max_lon: packBBox.maxLon,
                max_dimension_px: defaultMaxDimensionPx,
                minor_step_m: defaultMinorStepMeters,
                major_step_m: defaultMajorStepMeters
            ),
            palette: Cartography35PatternAtlas.demPalette(for: theme).rawValue,
            terrace_band_count: defaultTerraceBandCount,
            terrace_max_dim_px: defaultTerraceMaxDimPx,
            terrace_step_height_m: defaultTerraceStepHeightMeters,
            min_elevation_step_m: defaultMinElevationStepMeters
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
        guard let pngData = Cartography35RgbaConverter.encodePngFromStraightRgba(
            straightRgba,
            width: Int(out.width),
            height: Int(out.height)
        ) else {
            return nil
        }

        let emptyCollection = Data("{\"type\":\"FeatureCollection\",\"features\":[]}".utf8)
        let terracesData: Data = {
            if let ptr = out.terraces_geojson_utf8, out.terraces_geojson_len > 0 {
                return Data(bytes: ptr, count: out.terraces_geojson_len)
            }
            return emptyCollection
        }()
        let contoursData: Data = {
            if let ptr = out.contours_geojson_utf8, out.contours_geojson_len > 0 {
                return Data(bytes: ptr, count: out.contours_geojson_len)
            }
            return emptyCollection
        }()

        let pngURL = hillshadeURL(in: packDirectory, presetKey: presetKey)
        let terrURL = terracesURL(in: packDirectory)
        let contURL = contoursURL(in: packDirectory)
        let metaFile = metaURL(in: packDirectory, presetKey: presetKey)

        do {
            try pngData.write(to: pngURL, options: .atomic)
            try terracesData.write(to: terrURL, options: .atomic)
            try contoursData.write(to: contURL, options: .atomic)
            if hexSize > 0 {
                let meta = CacheMeta(
                    version: cacheVersion,
                    hexIndexSize: hexSize,
                    hexIndexMtime: hexMtime,
                    terraceBandCount: Int(out.terrace_band_count)
                )
                let encodedMeta = try JSONEncoder().encode(meta)
                try encodedMeta.write(to: metaFile, options: .atomic)
            }
            for var url in [pngURL, terrURL, contURL, metaFile] {
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try? url.setResourceValues(values)
            }
        } catch {
            return nil
        }

        return Cartography35DemReliefDescriptor(
            packId: packId,
            presetKey: presetKey,
            bbox: packBBox,
            hillshadeImageURL: pngURL,
            terracesGeoJsonURL: terrURL,
            contoursGeoJsonURL: contURL,
            terraceBandCount: Int(out.terrace_band_count)
        )
    }
}
