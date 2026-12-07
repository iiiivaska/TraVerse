import Foundation
import MapFogEngine
import OfflineRoutingCore
import RideRecordingCore
import TraVerseDesignSystem

public struct ConsumerContractSummary: Equatable, Sendable {
    public let recordingAbiVersion: UInt32
    public let routingAbiVersion: UInt32
    public let mapFogAbiVersion: UInt32
    public let recordingH3Major: UInt32
    public let mapFogH3Major: UInt32
    public let sunlightRequiresOpaque: Bool
    public let fogAlpha: Double
    public let recordingStaticFogShimmer: Bool
    public let berlinTileIndex: UInt32

    public init(
        recordingAbiVersion: UInt32,
        routingAbiVersion: UInt32,
        mapFogAbiVersion: UInt32,
        recordingH3Major: UInt32,
        mapFogH3Major: UInt32,
        sunlightRequiresOpaque: Bool,
        fogAlpha: Double,
        recordingStaticFogShimmer: Bool,
        berlinTileIndex: UInt32
    ) {
        self.recordingAbiVersion = recordingAbiVersion
        self.routingAbiVersion = routingAbiVersion
        self.mapFogAbiVersion = mapFogAbiVersion
        self.recordingH3Major = recordingH3Major
        self.mapFogH3Major = mapFogH3Major
        self.sunlightRequiresOpaque = sunlightRequiresOpaque
        self.fogAlpha = fogAlpha
        self.recordingStaticFogShimmer = recordingStaticFogShimmer
        self.berlinTileIndex = berlinTileIndex
    }
}

public enum PublishedSDKContractProbe {
    public static func runProbe() throws -> ConsumerContractSummary {
        let lightTheme = TvTheme.resolve(.atlasLight)
        let sunlightTheme = TvTheme.resolve(.sunlightHud)

        let fogToken = lightTheme.rawColors.mapFog
        let fogTint = FogTintRGBA(
            r: Float(fogToken.red),
            g: Float(fogToken.green),
            b: Float(fogToken.blue),
            a: Float(fogToken.alpha)
        )
        let fogConfig = FogVisualConfig(
            opacity: fogToken.alpha,
            edgeSoftness: 0.25,
            fogTintRgba: fogTint,
            isRecordingActive: false,
            shimmerEnabled: true
        )
        let recordingFog = fogConfig.withRecordingActive(true)
        let controller = try MapFogEngineController(
            initialStyle: recordingFog,
            initialBudget: .hudCruise20Fps
        )
        let tile = try OfflineRoutingABI.tileId(lat: 52.5145, lon: 13.3501, level: 2)

        return ConsumerContractSummary(
            recordingAbiVersion: RideRecordingABI.version,
            routingAbiVersion: OfflineRoutingABI.version,
            mapFogAbiVersion: MapFogEngineABI.version,
            recordingH3Major: RideRecordingABI.h3MajorPin,
            mapFogH3Major: MapFogEngineABI.h3MajorPin,
            sunlightRequiresOpaque: sunlightTheme.mode.requiresOpaqueSurfaces,
            fogAlpha: fogToken.alpha,
            recordingStaticFogShimmer: controller.shouldAnimateShimmer,
            berlinTileIndex: tile.tileIndex
        )
    }
}
