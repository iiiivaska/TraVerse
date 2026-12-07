import CFogPrep
import COfflineRoutingCore
import CRideRecordingCore
import Foundation
import MapFogEngine
import OfflineRoutingCore
import RideRecordingCore
import TraVerseDesignSystem

private final class LockedCounterBox: @unchecked Sendable {
    private let lock = NSLock()
    private var totalCount: Int = 0
    private var badLayoutCount: Int = 0

    func record(validLayout: Bool) {
        lock.lock()
        defer { lock.unlock() }
        totalCount += 1
        if !validLayout {
            badLayoutCount += 1
        }
    }

    func snapshot() -> (count: Int, badLayout: Int) {
        lock.lock()
        defer { lock.unlock() }
        return (totalCount, badLayoutCount)
    }
}

public struct NativeLogSinkRegistrationReport: Equatable, Sendable {
    public let recFirstStatus: UInt32
    public let recRepeatStatus: UInt32
    public let routeFirstStatus: UInt32
    public let routeRepeatStatus: UInt32
    public let fogFirstStatus: UInt32
    public let fogRepeatStatus: UInt32
    public let recDictVersion: UInt16
    public let routeDictVersion: UInt16
    public let fogDictVersion: UInt16
    public let recEventName: String
    public let routeEventName: String
    public let fogEventName: String
}

private let recCounterBox = LockedCounterBox()
private let routeCounterBox = LockedCounterBox()
private let fogCounterBox = LockedCounterBox()

private func recLogSinkCallback(
    _ record: UnsafePointer<tv_rec_log_record_t>?,
    _ ctx: UnsafeMutableRawPointer?
) {
    guard let record, ctx == nil else { return }
    let valid =
        Int(record.pointee.struct_size) == MemoryLayout<tv_rec_log_record_t>.size &&
        record.pointee.abi_version == UInt16(TV_REC_LOG_ABI_VERSION) &&
        record.pointee.dict_version == UInt16(TV_REC_LOG_DICT_VERSION)
    recCounterBox.record(validLayout: valid)
}

private func routeLogSinkCallback(
    _ record: UnsafePointer<tv_route_log_record_t>?,
    _ ctx: UnsafeMutableRawPointer?
) {
    guard let record, ctx == nil else { return }
    let valid =
        Int(record.pointee.struct_size) == MemoryLayout<tv_route_log_record_t>.size &&
        record.pointee.abi_version == UInt16(TV_ROUTE_LOG_ABI_VERSION) &&
        record.pointee.dict_version == UInt16(TV_ROUTE_LOG_DICT_VERSION)
    routeCounterBox.record(validLayout: valid)
}

private func fogLogSinkCallback(
    _ record: UnsafePointer<tv_fog_log_record_t>?,
    _ ctx: UnsafeMutableRawPointer?
) {
    guard let record, ctx == nil else { return }
    let valid =
        Int(record.pointee.struct_size) == MemoryLayout<tv_fog_log_record_t>.size &&
        record.pointee.abi_version == UInt16(TV_FOG_LOG_ABI_VERSION) &&
        record.pointee.dict_version == UInt16(TV_FOG_LOG_DICT_VERSION)
    fogCounterBox.record(validLayout: valid)
}

/// INVARIANT (ADR-006 §3.1): register process-lifetime C11 sinks once before any SDK handle exists.
public enum NativeLogSinkBootstrap {
    private static let cachedReport: NativeLogSinkRegistrationReport = {
        let recFirst = tv_rec_log_register_sink(recLogSinkCallback, nil)
        let recRepeat = tv_rec_log_register_sink(recLogSinkCallback, nil)
        let routeFirst = tv_route_log_register_sink(routeLogSinkCallback, nil)
        let routeRepeat = tv_route_log_register_sink(routeLogSinkCallback, nil)
        let fogFirst = tv_fog_log_register_sink(fogLogSinkCallback, nil)
        let fogRepeat = tv_fog_log_register_sink(fogLogSinkCallback, nil)

        tv_rec_log_set_channel_level(UInt16(TV_REC_LOG_CH_WAL.rawValue), TV_REC_LOG_INFO)
        tv_route_log_set_channel_level(UInt16(TV_ROUTE_LOG_CH_ACTOR.rawValue), TV_ROUTE_LOG_INFO)
        tv_fog_log_set_channel_level(UInt16(TV_FOG_LOG_CH_PREP.rawValue), TV_FOG_LOG_INFO)

        return NativeLogSinkRegistrationReport(
            recFirstStatus: recFirst.rawValue,
            recRepeatStatus: recRepeat.rawValue,
            routeFirstStatus: routeFirst.rawValue,
            routeRepeatStatus: routeRepeat.rawValue,
            fogFirstStatus: fogFirst.rawValue,
            fogRepeatStatus: fogRepeat.rawValue,
            recDictVersion: tv_rec_log_dict_version(),
            routeDictVersion: tv_route_log_dict_version(),
            fogDictVersion: tv_fog_log_dict_version(),
            recEventName: String(cString: tv_rec_log_event_name(UInt16(TV_REC_EV_WAL_OPEN.rawValue))),
            routeEventName: String(cString: tv_route_log_event_name(UInt16(TV_ROUTE_EV_ACTOR_OPEN.rawValue))),
            fogEventName: String(cString: tv_fog_log_event_name(UInt16(TV_FOG_EV_PREP_CREATE.rawValue)))
        )
    }()

    @discardableResult
    public static func ensureRegistered() -> NativeLogSinkRegistrationReport {
        cachedReport
    }

    public static func recCounts() -> (count: Int, badLayout: Int) {
        recCounterBox.snapshot()
    }

    public static func routeCounts() -> (count: Int, badLayout: Int) {
        routeCounterBox.snapshot()
    }

    public static func fogCounts() -> (count: Int, badLayout: Int) {
        fogCounterBox.snapshot()
    }

    public static func verifyReleaseClamps() -> (
        routeWarnDropped: Bool,
        routeErrorEmitted: Bool,
        fogWarnDropped: Bool,
        fogErrorEmitted: Bool
    ) {
        _ = ensureRegistered()

        tv_route_log_set_runtime_profile(TV_ROUTE_PROFILE_RELEASE)
        let routeBeforeWarn = routeCounterBox.snapshot().count
        tv_route_midgard_ingest_message(TV_ROUTE_LOG_WARN, "drop-in-release", 0)
        let routeAfterWarn = routeCounterBox.snapshot().count
        tv_route_midgard_ingest_message(TV_ROUTE_LOG_ERROR, "no suitable edges", 171)
        let routeAfterError = routeCounterBox.snapshot().count

        MapLibreLogClamp.configure(profile: .release)
        let fogBeforeWarn = fogCounterBox.snapshot().count
        MapLibreLogClamp.ingestMapLibreLog(
            severity: .warning,
            rawMessage: "https://tiles.example/14/8801/5374.pbf",
            statusCode: 0
        )
        let fogAfterWarn = fogCounterBox.snapshot().count
        MapLibreLogClamp.ingestMapLibreLog(
            severity: .error,
            rawMessage: "pmtiles tile error https://tiles.example/14/8801/5374.pbf",
            statusCode: 503
        )
        let fogAfterError = fogCounterBox.snapshot().count

        return (
            routeWarnDropped: routeAfterWarn == routeBeforeWarn,
            routeErrorEmitted: routeAfterError > routeAfterWarn,
            fogWarnDropped: fogAfterWarn == fogBeforeWarn,
            fogErrorEmitted: fogAfterError > fogAfterWarn
        )
    }
}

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
