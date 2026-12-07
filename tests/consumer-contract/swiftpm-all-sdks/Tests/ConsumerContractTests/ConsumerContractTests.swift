import ConsumerContractHarness
import Foundation
import MapFogEngine
import OfflineRoutingCore
import RideRecordingCore
import TraVerseDesignSystem
import XCTest

final class ConsumerContractTests: XCTestCase {
    func testAllFourPublishedSDKsCoexistAndBridgeTokens() throws {
        let summary = try PublishedSDKContractProbe.runProbe()

        XCTAssertEqual(summary.recordingAbiVersion, 1)
        XCTAssertEqual(summary.routingAbiVersion, 1)
        XCTAssertEqual(summary.mapFogAbiVersion, 1)
        XCTAssertEqual(summary.recordingH3Major, 4)
        XCTAssertEqual(summary.mapFogH3Major, 4)
        XCTAssertEqual(summary.recordingH3Major, summary.mapFogH3Major)
        XCTAssertTrue(summary.sunlightRequiresOpaque)
        XCTAssertGreaterThanOrEqual(summary.fogAlpha, FogVisualConfig.minOpacity)
        XCTAssertLessThanOrEqual(summary.fogAlpha, FogVisualConfig.maxOpacity)
        XCTAssertFalse(summary.recordingStaticFogShimmer)
        XCTAssertGreaterThan(summary.berlinTileIndex, 0)
    }

    func testDesignSystemThemesAndMetricsResolve() {
        for mode in TvThemeMode.allCases {
            let theme = TvTheme.resolve(mode)
            XCTAssertEqual(theme.mode, mode)
            XCTAssertGreaterThanOrEqual(theme.rawColors.mapFog.alpha, 0.70)
            XCTAssertLessThanOrEqual(theme.rawColors.mapFog.alpha, 0.85)
        }
        XCTAssertTrue(TvThemeMode.sunlightHud.requiresOpaqueSurfaces)
        XCTAssertFalse(TvThemeMode.atlasLight.requiresOpaqueSurfaces)
        XCTAssertFalse(TvThemeMode.atlasDark.requiresOpaqueSurfaces)
    }

    func testRideRecordingWALCellsetAndCircleClip() throws {
        XCTAssertEqual(RideRecordingABI.allocateZeroedByteCount(64), 64)

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv-swiftpm-consumer-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let walPath = tempDir.appendingPathComponent("ride.wal").path
        let wal = try DurableWAL(path: walPath)
        let baseTs: Int64 = 1_767_254_400_000
        let fixes = [
            GPSFix(timestampMs: baseTs, latitude: 52.5100, longitude: 13.3500, altitudeMeters: 35, horizontalAccuracyMeters: 4, speedMetersPerSecond: 6),
            GPSFix(timestampMs: baseTs + 1_000, latitude: 52.5145, longitude: 13.3550, altitudeMeters: 35, horizontalAccuracyMeters: 4, speedMetersPerSecond: 6),
            GPSFix(timestampMs: baseTs + 2_000, latitude: 52.5190, longitude: 13.3600, altitudeMeters: 36, horizontalAccuracyMeters: 4, speedMetersPerSecond: 6),
        ]
        for fix in fixes {
            try wal.append(fix)
        }
        try wal.close()

        let recovered = try DurableWAL.recover(path: walPath)
        XCTAssertEqual(recovered.fixes.count, fixes.count)
        XCTAssertEqual(recovered.formatVersion, 1)

        let cells: [UInt64] = [0x8a1f1d488007fff, 0x8a1f1d48800ffff]
        let encoded = try RideRecordingABI.encodeCellset(cells)
        let decoded = try RideRecordingABI.decodeCellset(encoded)
        XCTAssertEqual(decoded.h3Major, 4)
        XCTAssertEqual(decoded.cellIds, cells)

        let clipped = try RideRecordingABI.clipCircles(
            points: recovered.fixes,
            circles: [ClipCircle(centerLatitude: 52.5145, centerLongitude: 13.3550, radiusMeters: 150.0)],
            seed: 0x20261207
        )
        XCTAssertGreaterThanOrEqual(clipped.segmentCount, 2)
        XCTAssertGreaterThanOrEqual(clipped.appliedTrimMeters, 50.0)
        XCTAssertLessThanOrEqual(clipped.appliedTrimMeters, 150.0)
    }

    func testOfflineRoutingAndMapFogStandaloneAllocatorsAndBudgets() throws {
        XCTAssertEqual(OfflineRoutingABI.allocateZeroedByteCount(64), 64)
        XCTAssertEqual(OfflineRoutingABI.defaultSearchCutoffMeters, 500.0)
        XCTAssertEqual(OfflineRoutingABI.actorStackSizeBytes, 16 * 1024 * 1024)

        XCTAssertEqual(MapFogEngineABI.allocateZeroedByteCount(64), 64)
        XCTAssertEqual(RenderBudgetMode.interactive60Fps.targetFramesPerSecond, 60)
        XCTAssertEqual(RenderBudgetMode.hudCruise20Fps.targetFramesPerSecond, 20)
        XCTAssertEqual(RenderBudgetMode.background0Fps.targetFramesPerSecond, 0)

        let controller = try MapFogEngineController()
        XCTAssertEqual(controller.effectiveTargetFps, 60)
    }
}
