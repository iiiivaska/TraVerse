import AVFoundation
import CoreGraphics
import Foundation
import MapFogEngine
import os
@testable import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerse22Pr5bTests: XCTestCase {
    private final class CountingBatchNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
        private let lock = NSLock()
        var batchCalls: Int = 0
        var batchInputCounts: [Int] = []
        var singleCellToLatLngCalls: Int = 0
        var singleCellToParentCalls: Int = 0
        private let underlying: (any NativeCoreBridging)?

        init(underlying: (any NativeCoreBridging)? = nil) {
            self.underlying = underlying
        }

        func abiSnapshot() throws -> NativeCoreABISnapshot {
            if let underlying { return try underlying.abiSnapshot() }
            return NativeCoreABISnapshot(
                recAbiVersion: 1,
                recH3PinMajor: 4,
                routeAbiVersion: 1,
                fogAbiVersion: 1,
                fogH3PinMajor: 4
            )
        }
        func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
            if let underlying { return try underlying.latLngToCell(lat: lat, lon: lon, resolution: resolution) }
            guard let id = H3CellGeometry.latLngToCell(lat: lat, lon: lon, resolution: resolution) else {
                throw NativeCoreBridgeError.nativeStatus(1)
            }
            return id
        }
        func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
            lock.withLock { singleCellToLatLngCalls += 1 }
            if let underlying { return try underlying.cellToLatLng(cell) }
            guard let pt = H3CellGeometry.cellToLatLng(cell) else { throw NativeCoreBridgeError.nativeStatus(1) }
            return (pt.latDeg, pt.lonDeg)
        }
        func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
            lock.withLock { singleCellToParentCalls += 1 }
            if let underlying { return try underlying.cellToParent(cell, resolution: resolution) }
            return cell
        }
        func gridDiskK1(_ cell: UInt64) throws -> [UInt64] {
            if let underlying { return try underlying.gridDiskK1(cell) }
            return H3CellGeometry.gridDiskK1(cell)
        }
        func decompressZstd(_ data: Data, maxOutputBytes: Int) throws -> Data {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.decompressZstd(data, maxOutputBytes: maxOutputBytes)
        }
        func eligibleImportSegments(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> [[NativeTrackPoint]] {
            guard let underlying else { return [points] }
            return try underlying.eligibleImportSegments(points, elevationProvider: elevationProvider)
        }
        func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.classifyTrack(points, elevationProvider: elevationProvider)
        }
        func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
            guard let underlying else { return [] }
            return try underlying.trackToCells(points, resolution: resolution)
        }
        func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] {
            guard let underlying else { return [] }
            return try underlying.trackToCells(points, resolution: resolution, confirmedDescent: confirmedDescent, elevationProvider: elevationProvider)
        }
        func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.parseImportTrack(fd: fd, format: format)
        }
        func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.streamImportZip(fd: fd)
        }
        func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] {
            guard let underlying else { return points }
            return try underlying.clipCircles(points, circles: circles)
        }
        func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.bicycleRoute(packDirectory: packDirectory, waypoints: waypoints)
        }
        func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint], profile: NativeBicycleRoutingProfile) throws -> [RedactedGeoPoint] {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.bicycleRoute(packDirectory: packDirectory, waypoints: waypoints, profile: profile)
        }
        func bicycleRouteCandidates(packDirectory: URL, waypoints: [RedactedGeoPoint], preferences: NativeRoutingPreferences) throws -> [[RedactedGeoPoint]] {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.bicycleRouteCandidates(packDirectory: packDirectory, waypoints: waypoints, preferences: preferences)
        }
        func bicycleRouteWithManeuvers(packDirectory: URL, waypoints: [RedactedGeoPoint], preferences: NativeRoutingPreferences, language: NativeRouteLanguage) throws -> NativeRouteResult {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.bicycleRouteWithManeuvers(packDirectory: packDirectory, waypoints: waypoints, preferences: preferences, language: language)
        }
        func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.buildGazetteerFromPMTiles(pmtilesPath: pmtilesPath, outputBinPath: outputBinPath)
        }
        func evictCachedRouteActor() { underlying?.evictCachedRouteActor() }
        func openWal(path: String) throws -> UInt64 {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.openWal(path: path)
        }
        func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            try underlying.appendWalFix(handle: handle, point: point)
        }
        func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.recoverWal(path: path, gapBreakMs: gapBreakMs)
        }
        func closeWal(handle: UInt64) throws {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            try underlying.closeWal(handle: handle)
        }

        func batchResolveFogCells(_ cellIds: [UInt64]) throws -> [FogCellResolved] {
            lock.withLock {
                batchCalls += 1
                batchInputCounts.append(cellIds.count)
            }
            if let underlying {
                return try underlying.batchResolveFogCells(cellIds)
            }
            return try cellIds.map { id in
                guard let pt = H3CellGeometry.cellToLatLng(id) else {
                    throw NativeCoreBridgeError.nativeStatus(1)
                }
                return FogCellResolved(
                    cellId: id,
                    res7Parent: id,
                    res8Parent: id,
                    centerLat: pt.latDeg,
                    centerLon: pt.lonDeg
                )
            }
        }

        func makeFogUnionSession(defaultStyle: NativeFogUnionStyle) throws -> NativeFogUnionSession {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.makeFogUnionSession(defaultStyle: defaultStyle)
        }

        func buildDemReliefV2(samples: [NativeDemSample], options: NativeDemReliefV2Options) throws -> NativeDemReliefV2Output {
            guard let underlying else { throw NativeCoreBridgeError.unavailable }
            return try underlying.buildDemReliefV2(samples: samples, options: options)
        }

        func close() {
            underlying?.close()
        }
    }

    // MARK: - Deliverable 1: Batch H3 + Sharp-Hex Fog Union & Decoupled DEM Relief

    @MainActor
    func testReloadExploredCellsUsesSingleBatchCallAndDeltaOnlyWithZeroPerCellFfiLoops() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-batch-h3-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"]
        let liveBridge: DlopenNativeCoreBridge? = (dylibPath != nil && FileManager.default.fileExists(atPath: dylibPath!))
            ? try DlopenNativeCoreBridge(libraryPath: dylibPath!)
            : nil
        let counting = CountingBatchNativeCoreBridge(underlying: liveBridge)
        defer { counting.close() }

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        let origin = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10))
        let disk = H3CellGeometry.gridDiskK1(origin)
        XCTAssertEqual(disk.count, 7)

        // 1. Cold load of 7 cells -> strictly 1 batchResolveFogCells call, 0 single cellToLatLng/cellToParent calls!
        try await provider.reloadExploredCells(nativeCore: counting) { disk }
        XCTAssertEqual(counting.batchCalls, 1)
        XCTAssertEqual(counting.batchInputCounts, [7])
        XCTAssertEqual(counting.singleCellToLatLngCalls, 0)
        XCTAssertEqual(counting.singleCellToParentCalls, 0)
        XCTAssertEqual(provider.lastBatchResolveCallCount, 1)
        XCTAssertEqual(provider.lastBatchResolvedDeltaCount, 7)
        if liveBridge != nil {
            XCTAssertTrue(provider.lastFogUnionUsedNativeEngine)
        }

        // 2. Delta update with +1 new cell -> strictly 1 batch call with ONLY the 1 new cell!
        let extra = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7680, lon: 37.6300, resolution: 10))
        XCTAssertFalse(disk.contains(extra))
        try await provider.reloadExploredCells(nativeCore: counting) { disk + [extra] }
        XCTAssertEqual(counting.batchCalls, 2)
        XCTAssertEqual(counting.batchInputCounts, [7, 1])
        XCTAssertEqual(counting.singleCellToLatLngCalls, 0)
        XCTAssertEqual(counting.singleCellToParentCalls, 0)
        XCTAssertEqual(provider.lastBatchResolvedDeltaCount, 1)

        // 3. Re-reading identical set -> 0 new batch calls!
        try await provider.reloadExploredCells(nativeCore: counting) { disk + [extra] }
        XCTAssertEqual(counting.batchCalls, 2)
        XCTAssertEqual(provider.lastBatchResolveCallCount, 0)
        XCTAssertEqual(provider.lastBatchResolvedDeltaCount, 0)

        // 4. Viewport sharp-hex query (0 H3 FFI calls!)
        let vpBounds = GeoBoundingBox(minLat: 55.74, maxLat: 55.78, minLon: 37.60, maxLon: 37.65)
        let fogGeo = provider.buildViewportSharpHexFogUnion(
            visibleBounds: vpBounds,
            zoom: 14.0,
            maskPrivacyZones: false,
            includeLiveSessionCells: false
        )
        XCTAssertFalse(fogGeo.revealedHoles.isEmpty)
        XCTAssertEqual(counting.batchCalls, 2)
        XCTAssertEqual(counting.singleCellToLatLngCalls, 0)
    }

    @MainActor
    func testReliefModeIs100PercentDecoupledFromBuildings3DAndCameraPitch() throws {
        let basemap = URL(fileURLWithPath: "/tmp/moscow/basemap.pmtiles")
        let styleJson = try OfflineAtlasStyle.json(
            basemap: basemap,
            packBBox: RegionPackCatalogBBox(minLon: 37.3, minLat: 55.5, maxLon: 37.9, maxLat: 55.95),
            overviewBasemap: nil,
            theme: .alabaster,
            relief: true,
            cyclewaysVisible: true,
            contoursVisible: true,
            buildingsVisible: false,
            demRelief: nil,
            is3DMode: false
        )
        let styleObj = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(styleJson.utf8)) as? [String: Any])
        let layers = try XCTUnwrap(styleObj["layers"] as? [[String: Any]])
        let b3d = try XCTUnwrap(layers.first(where: { ($0["id"] as? String) == "buildings-3d" }))
        let b3dLayout = try XCTUnwrap(b3d["layout"] as? [String: Any])
        XCTAssertEqual(b3dLayout["visibility"] as? String, "none", "Relief ON must NOT force buildings-3d visible when buildingsVisible == false")

        let b3dPaint = try XCTUnwrap(b3d["paint"] as? [String: Any])
        let heightJson = String(decoding: try JSONSerialization.data(withJSONObject: try XCTUnwrap(b3dPaint["fill-extrusion-height"])), as: UTF8.self)
        XCTAssertFalse(heightJson.contains("1.25"), "Relief ON must NOT distort 3D building heights by 1.25x")

        // Toggling relief on TraVerseUiStore never changes 2D/3D camera pitch.
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 0.0, accuracy: 0.01)
        store.setReliefModeEnabled(true)
        XCTAssertTrue(store.atlasMap.isReliefMode)
        XCTAssertEqual(store.atlasMap.cameraPitchDeg, 0.0, accuracy: 0.01)

        // Cartography 3.5++ invariants preserved: sharp 120-deg miter join, CHAIKIN = 0, flat Sunlight HUD.
        XCTAssertEqual(VectorFogLayerPolicy.chaikinIterations, 0)
        XCTAssertEqual(VectorFogLayerPolicy.frontierLineJoin, "miter")
        XCTAssertEqual(Cartography35CloudTuning.resolve(for: .sunlightHud).parallaxLayers, 0)
        XCTAssertEqual(Cartography35CloudTuning.resolve(for: .sunlightHud).deckBaseHeightM, 0.0)
        XCTAssertEqual(RouteLineLayerPolicy.xrayOpacity(for: .sunlightHud), 1.0, accuracy: 1e-6)
        XCTAssertTrue(RouteLineLayerPolicy.showsHudTopCasing(for: .sunlightHud))
    }

    // MARK: - Deliverable 2: 9:16 MP4 Time-Lapse Exporter (Real AVAssetWriter, Privacy, Cancel)

    func testTimeLapseVideoPlannerEnforcesApple513AndHonestPrivacyBadge() throws {
        let origin = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10))
        let farHex = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7900, lon: 37.6500, resolution: 10))

        // 1. HealthKit-only data rejected before encoder init (Apple 5.1.3).
        let hkOnly = [PersistedTimedHexUnlock(hexId: origin, unlockedAtMs: 1_700_000_000_000, isSocialAndBackupEligible: false)]
        let rejected = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: hkOnly,
            rideSummaries: [],
            activePrivacyZones: [],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 7
        )
        if case .rejected(let msg, let excludedHk, _) = rejected {
            XCTAssertTrue(msg.contains("Apple Health"))
            XCTAssertEqual(excludedHk, 1)
        } else {
            XCTFail("Expected HealthKit-only video export to be rejected before encoder init")
        }

        // 2. Zero active privacy zones -> honest badge "Атлас открытий" (never "Дом скрыт").
        let shareHexes = [
            PersistedTimedHexUnlock(hexId: origin, unlockedAtMs: 1_700_000_000_000, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: farHex, unlockedAtMs: 1_700_086_400_000, isSocialAndBackupEligible: true),
        ]
        let noZoneResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: shareHexes,
            rideSummaries: [],
            activePrivacyZones: [],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 42,
            cityNameRu: "Москва"
        )
        guard case .ready(let noZonePlan) = noZoneResult else {
            return XCTFail("Expected ready video plan")
        }
        XCTAssertFalse(noZonePlan.hasActivePrivacyZone)
        XCTAssertEqual(noZonePlan.privacyBadgeTextRu, "Атлас открытий")
        XCTAssertEqual(noZonePlan.totalFrames, 210)
        XCTAssertEqual(noZonePlan.fps, 30)
        XCTAssertEqual(noZonePlan.footerBrandText, "TraVerse · traverse.bike")
        XCTAssertEqual(noZonePlan.attributionText, "© OpenStreetMap")

        // 3. Active Home privacy zone -> masks origin hex, computes post-mask bbox around farHex, badge "Дом скрыт · 500 м".
        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7558,
            centerLonDeg: 37.6173,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )
        let withZoneResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: shareHexes,
            rideSummaries: [],
            activePrivacyZones: [homeZone],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 42,
            cityNameRu: "Москва"
        )
        guard case .ready(let withZonePlan) = withZoneResult else {
            return XCTFail("Expected ready video plan with surviving farHex")
        }
        XCTAssertTrue(withZonePlan.hasActivePrivacyZone)
        XCTAssertEqual(withZonePlan.privacyBadgeTextRu, "Дом скрыт · 500 м")
        XCTAssertEqual(withZonePlan.timeline.sortedHexes.map(\.hexId), [farHex])

        // ADR-006 redaction checks
        XCTAssertFalse("\(withZonePlan)".contains("Москва"))
        XCTAssertFalse("\(withZonePlan.cameraFrame)".contains("55."))
        XCTAssertFalse("\(withZonePlan.frames[0])".contains("55."))
    }

    func testRealAvAssetWriterExportsValid916Mp4AndDecodesFrameWithZeroAudioAndCleanCancel() async throws {
        let origin = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10))
        let disk = H3CellGeometry.gridDiskK1(origin)
        let baseTs: Int64 = 1_750_000_000_000
        let timedHexes = disk.enumerated().map { idx, id in
            PersistedTimedHexUnlock(
                hexId: id,
                unlockedAtMs: baseTs + Int64(idx) * 86_400_000,
                isSocialAndBackupEligible: true
            )
        }
        let homeZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7100,
            centerLonDeg: 37.5400,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: baseTs,
            active: true
        )
        let planRes = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: timedHexes,
            rideSummaries: [],
            activePrivacyZones: [homeZone],
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 99,
            resolution: .hd720p,
            totalRideableHexCount: 120,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planRes else {
            return XCTFail("Expected ready video plan")
        }

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-mp4-test-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let gazetteer = [
            GazetteerEntry(kind: .placeCity, coordinate: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173), nameRu: "Москва"),
            GazetteerEntry(kind: .placeDistrict, coordinate: RedactedGeoPoint(latDeg: 55.7620, lonDeg: 37.6280), nameRu: "Китай-город"),
        ]

        final class ProgressTracker: @unchecked Sendable {
            private let lock = NSLock()
            private var maxPct: Int = 0
            func record(_ pct: Int) {
                lock.withLock { maxPct = max(maxPct, pct) }
            }
            var value: Int { lock.withLock { maxPct } }
        }
        let exporter = TimeLapseMp4Exporter()
        let tracker = ProgressTracker()
        let mp4URL = try await exporter.exportMp4(
            plan: plan,
            theme: .alabaster,
            baseMapImage: nil,
            gazetteerEntries: gazetteer,
            outputDirectory: tempDir,
            onProgressPercent: { pct in tracker.record(pct) }
        )
        XCTAssertEqual(tracker.value, 100)
        XCTAssertTrue(FileManager.default.fileExists(atPath: mp4URL.path))
        XCTAssertEqual(mp4URL.pathExtension, "mp4")

        // Verify zero leftover .mp4.tmp files
        let dirItems = try FileManager.default.contentsOfDirectory(at: tempDir, includingPropertiesForKeys: nil)
        XCTAssertFalse(dirItems.contains(where: { $0.lastPathComponent.hasSuffix(".tmp") }))

        // Inspect real encoded MP4 via AVURLAsset + AVAssetImageGenerator at t = 4.5s
        let asset = AVURLAsset(url: mp4URL)
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        let audioTracks = try await asset.loadTracks(withMediaType: .audio)
        XCTAssertEqual(videoTracks.count, 1)
        XCTAssertEqual(audioTracks.count, 0, "MP4 export MUST contain 0 audio tracks")

        let naturalSize = try await videoTracks[0].load(.naturalSize)
        XCTAssertEqual(Int(naturalSize.width), 720)
        XCTAssertEqual(Int(naturalSize.height), 1280)

        let duration = try await asset.load(.duration)
        XCTAssertEqual(CMTimeGetSeconds(duration), 7.0, accuracy: 0.25)

        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = CMTime(value: 2, timescale: 30)
        let frameCGImage = try generator.copyCGImage(at: CMTime(seconds: 4.5, preferredTimescale: 600), actualTime: nil)
        XCTAssertEqual(frameCGImage.width, 720)
        XCTAssertEqual(frameCGImage.height, 1280)

        // Verify mid-flight cancel guarantees unlink of .mp4.tmp and staging files
        let cancelDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-mp4-cancel-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: cancelDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: cancelDir) }

        let cancelHolder = OSAllocatedUnfairLock<Task<URL, Error>?>(initialState: nil)
        let cancelTask = Task {
            try await exporter.exportMp4(
                plan: plan,
                theme: .alabaster,
                baseMapImage: nil,
                gazetteerEntries: gazetteer,
                outputDirectory: cancelDir,
                onProgressPercent: { pct in
                    if pct >= 5 {
                        cancelHolder.withLock { $0?.cancel() }
                    }
                }
            )
        }
        cancelHolder.withLock { $0 = cancelTask }
        do {
            _ = try await cancelTask.value
            XCTFail("Expected cancelled export to throw")
        } catch {
            // Expected cancellation error
        }
        let cancelRemaining = try FileManager.default.contentsOfDirectory(at: cancelDir, includingPropertiesForKeys: nil)
        XCTAssertTrue(cancelRemaining.isEmpty, "Cancelled export MUST unlink .mp4.tmp cleanly, found: \(cancelRemaining)")
    }

    // MARK: - Deliverable 3: Smart Garage 2.2, Remaining-Life Scale, SQLite v4 & Backup v1..4

    func testSmartGarage22PresetsRemainingLifeScaleAlertDedupAndMonthGrouping() {
        XCTAssertEqual(MaintenanceComponentPreset.allCases.count, 7)
        let bikeId = TraVerseUuidV7Generator.generate()
        let nowMs: Int64 = 1_760_000_000_000
        let dayMs = SmartGarage22Evaluator.millisPerDay

        // 1. Overdue distance component: remainingPercent clamped strictly to 0 (NEVER negative or >100).
        let chainSched = PersistedMaintenanceSchedule(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            componentName: "Цепь",
            intervalMeters: 300_000,
            lastServicedAtMs: nowMs - 10 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let chainStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: chainSched,
            meta: PersistedMaintenanceScheduleMeta(scheduleId: chainSched.id, presetKind: MaintenanceComponentPreset.chain.rawValue),
            backupEligibleBikeOdometerMeters: 1_340_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(chainStatus.remainingPercent, 0)
        XCTAssertEqual(chainStatus.subtitleRu, "Пробег превышен на 40 км")
        XCTAssertEqual(chainStatus.actionVerbRu, "Смазал")

        // 2. Overdue time component (Sealant): 95 days elapsed on 90-day interval -> 0%, "Просрочено на 5 дн.".
        let sealantSched = PersistedMaintenanceSchedule(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            componentName: "Герметик",
            intervalMeters: nil,
            intervalDays: 90,
            lastServicedAtMs: nowMs - 95 * dayMs,
            lastServicedOdometerMeters: 1_000_000
        )
        let sealantStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: sealantSched,
            meta: PersistedMaintenanceScheduleMeta(scheduleId: sealantSched.id, presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue),
            backupEligibleBikeOdometerMeters: 1_340_000,
            nowEpochMs: nowMs
        )
        XCTAssertEqual(sealantStatus.remainingPercent, 0)
        XCTAssertEqual(sealantStatus.subtitleRu, "Просрочено на 5 дн.")
        XCTAssertEqual(sealantStatus.actionVerbRu, "Обновил")

        // 3. Proactive alert strictly OFF during active rides, fires once per cycleToken outside rides.
        XCTAssertNil(
            SmartGarage22Evaluator.evaluateProactiveAlert(
                statuses: [chainStatus, sealantStatus],
                isActiveRideInProgress: true
            )
        )
        let firstEval = SmartGarage22Evaluator.evaluateProactiveAlert(
            statuses: [chainStatus, sealantStatus],
            isActiveRideInProgress: false
        )
        XCTAssertNotNil(firstEval)
        XCTAssertTrue(firstEval?.bannerMessageRu.contains("Пора обслужить:") == true)
        XCTAssertTrue(firstEval?.bannerMessageRu.contains("и ещё 1") == true)
        XCTAssertEqual(firstEval?.cycleTokensToStamp.count, 2)

        // After stamping cycleTokens, re-evaluating the same cycle produces nil (zero spam!).
        let stampedChain = SmartGarage22Evaluator.evaluateComponent(
            schedule: chainSched,
            meta: PersistedMaintenanceScheduleMeta(
                scheduleId: chainSched.id,
                presetKind: MaintenanceComponentPreset.chain.rawValue,
                lastAlertedCycleToken: firstEval?.cycleTokensToStamp[chainSched.id]
            ),
            backupEligibleBikeOdometerMeters: 1_340_000,
            nowEpochMs: nowMs
        )
        let stampedSealant = SmartGarage22Evaluator.evaluateComponent(
            schedule: sealantSched,
            meta: PersistedMaintenanceScheduleMeta(
                scheduleId: sealantSched.id,
                presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue,
                lastAlertedCycleToken: firstEval?.cycleTokensToStamp[sealantSched.id]
            ),
            backupEligibleBikeOdometerMeters: 1_340_000,
            nowEpochMs: nowMs
        )
        XCTAssertNil(
            SmartGarage22Evaluator.evaluateProactiveAlert(
                statuses: [stampedChain, stampedSealant],
                isActiveRideInProgress: false
            )
        )
    }

    func testSqliteSmartGarageV4ServiceUndoHistoryAndBackupV1ToV4RoundTrip() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-garage-v4-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let mainURL = tmpDir.appendingPathComponent("main.sqlite")
        let store = try SqliteAtlasMainStore(mainSqliteURL: mainURL)
        defer { store.close() }

        let bikeId = TraVerseUuidV7Generator.generate()
        let bike = PersistedBike(id: bikeId, name: "Canyon Grail CF", valhallaProfile: .lightGravel, isDefault: true)
        try store.saveBikeSync(bike)

        let schedId = TraVerseUuidV7Generator.generate()
        let schedule = PersistedMaintenanceSchedule(
            id: schedId,
            bikeId: bikeId,
            componentName: "Герметик",
            intervalMeters: nil,
            intervalDays: 90,
            lastServicedAtMs: 1_700_000_000_000,
            lastServicedOdometerMeters: 500_000
        )
        try store.saveMaintenanceScheduleSync(schedule)
        try store.upsertMaintenanceScheduleMetaSync(
            PersistedMaintenanceScheduleMeta(
                scheduleId: schedId,
                presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue,
                notes: "Stan's",
                createdAtMs: 1_700_000_000_000
            )
        )

        // 1-tap service creates history entry & updates schedule; Undo reverts both atomically!
        let historyEntry = PersistedMaintenanceHistoryEntry(
            bikeId: bikeId,
            scheduleId: schedId,
            componentName: "Герметик",
            presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue,
            actionLabel: "Обновил",
            servicedAtMs: 1_710_000_000_000,
            odometerMeters: 1_200_000,
            notes: "60 мл"
        )
        _ = try store.recordMaintenanceServiceAndHistorySync(entry: historyEntry, newAlertCycleToken: nil)
        XCTAssertEqual(try store.listMaintenanceHistorySync(bikeId: bikeId).count, 1)

        // Update note & verify persistence
        XCTAssertTrue(try store.updateMaintenanceHistoryNoteSync(entryId: historyEntry.id, notes: "80 мл в переднее"))
        XCTAssertEqual(try store.listMaintenanceHistorySync(bikeId: bikeId).first?.notes, "80 мл в переднее")

        // Export v4 backup & restore into a brand new SQLite DB
        let v4Entries = try store.exportBackupEntriesSync(exportedAtMs: 1_710_000_100_000)
        let manifestObj = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(try XCTUnwrap(v4Entries["manifest.json"]).utf8)) as? [String: Any])
        XCTAssertEqual(manifestObj["formatVersion"] as? Int, 4)
        XCTAssertEqual(manifestObj["includesHealthKitData"] as? Bool, false)
        XCTAssertEqual(manifestObj["maintenanceHistoryCount"] as? Int, 1)

        let restoredStore = try SqliteAtlasMainStore(mainSqliteURL: tmpDir.appendingPathComponent("restored-v4.sqlite"))
        defer { restoredStore.close() }
        _ = try restoredStore.restoreBackupEntriesSync(v4Entries)
        let restoredHistory = try restoredStore.listMaintenanceHistorySync(bikeId: bikeId)
        XCTAssertEqual(restoredHistory.count, 1)
        XCTAssertEqual(restoredHistory[0].notes, "80 мл в переднее")
        let restoredMeta = try restoredStore.listMaintenanceScheduleMetaSync(bikeId: bikeId)
        XCTAssertTrue(restoredMeta.contains(where: { $0.scheduleId == schedId && $0.preset == .tubelessSealant }))

        // Undo removes history row and restores exact previous servicedAtMs & odometerMeters!
        let undoState = MaintenanceServiceUndoState(
            historyEntryId: historyEntry.id,
            bikeId: bikeId,
            scheduleId: schedId,
            componentName: "Герметик",
            previousServicedAtMs: 1_700_000_000_000,
            previousServicedOdometerMeters: 500_000,
            previousAlertCycleToken: nil
        )
        XCTAssertTrue(try store.undoMaintenanceServiceSync(undoState))
        XCTAssertTrue(try store.listMaintenanceHistorySync(bikeId: bikeId).isEmpty)
        let revertedSched = try store.listMaintenanceSchedulesSync(bikeId: bikeId).first(where: { $0.id == schedId })
        XCTAssertEqual(revertedSched?.lastServicedAtMs, 1_700_000_000_000)
        XCTAssertEqual(revertedSched?.lastServicedOdometerMeters ?? -1, 500_000, accuracy: 0.1)

        // Verify v1, v3, and rejected v5/HealthKit backup compatibility!
        let v1Store = try SqliteAtlasMainStore(mainSqliteURL: tmpDir.appendingPathComponent("restored-v1.sqlite"))
        defer { v1Store.close() }
        let v1Entries: [String: String] = [
            "manifest.json": "{\"formatVersion\":1,\"exportedAtMs\":1700000000000,\"includesHealthKitData\":false,\"rideCount\":0,\"rideChunkCount\":1,\"bikeCount\":0,\"privacyZoneCount\":0,\"regionPackCount\":0}",
            "rides.json": "[]",
            "bikes.json": "[]",
            "privacy_zones.json": "[]",
        ]
        XCTAssertEqual(try v1Store.restoreBackupEntriesSync(v1Entries), 0)

        var v5Entries = v4Entries
        v5Entries["manifest.json"] = v4Entries["manifest.json"]?.replacingOccurrences(of: "\"formatVersion\":4", with: "\"formatVersion\":5")
        XCTAssertThrowsError(try v1Store.restoreBackupEntriesSync(v5Entries))

        // ADR-006 redaction checks
        XCTAssertFalse("\(historyEntry)".contains("60 мл"))
        XCTAssertFalse("\(undoState)".contains("Герметик"))
    }

    // MARK: - Round 1 QA & Designer Regression Tests

    @MainActor
    private func waitUntil(
        timeoutNanoseconds: UInt64 = 5_000_000_000,
        pollIntervalNanoseconds: UInt64 = 10_000_000,
        _ predicate: () -> Bool
    ) async throws {
        let deadline = DispatchTime.now().uptimeNanoseconds + timeoutNanoseconds
        while !predicate() {
            if DispatchTime.now().uptimeNanoseconds >= deadline {
                break
            }
            try await Task.sleep(nanoseconds: pollIntervalNanoseconds)
        }
    }

    @MainActor
    func testTimeLapseVideoExportCancelPropagatesToDetachedTaskAndStaleCallbacksCannotClobberRestartedExport() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        let centerHex = H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10) ?? 0x8a11aa6306cffff
        let events = [
            PersistedTimedHexUnlock(hexId: centerHex, unlockedAtMs: 1_710_000_000_000),
        ]
        store.onLoadShareSafeHexUnlockTimeline = { events }
        store.onResolveH3Center = { H3CellGeometry.cellToLatLng($0) }
        store.openAtlasTimeLapse()
        store.loadAtlasTimeLapse(reduceMotion: false)
        await store.waitForTimeLapseLoad()

        @Sendable func waitForLockFlag(
            _ lock: OSAllocatedUnfairLock<Bool>,
            timeoutNanoseconds: UInt64 = 5_000_000_000
        ) async {
            let deadline = DispatchTime.now().uptimeNanoseconds + timeoutNanoseconds
            while !lock.withLock({ $0 }) && DispatchTime.now().uptimeNanoseconds < deadline {
                try? await Task.sleep(nanoseconds: 5_000_000)
            }
        }

        let detachedObservedCancellation = OSAllocatedUnfairLock<Bool>(initialState: false)
        let firstStarted = OSAllocatedUnfairLock<Bool>(initialState: false)
        let staleFileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-stale-\(UUID().uuidString).mp4")
        let freshFileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-fresh-\(UUID().uuidString).mp4")
        defer {
            try? FileManager.default.removeItem(at: staleFileURL)
            try? FileManager.default.removeItem(at: freshFileURL)
        }

        store.timeLapseMp4ExportRunner = { _, _, _, _, _, onProgress in
            firstStarted.withLock { $0 = true }
            onProgress(15)
            let deadline = DispatchTime.now().uptimeNanoseconds + 5_000_000_000
            while DispatchTime.now().uptimeNanoseconds < deadline {
                if Task.isCancelled {
                    detachedObservedCancellation.withLock { $0 = true }
                    throw TimeLapseMp4ExportError.cancelled
                }
                try? await Task.sleep(nanoseconds: 5_000_000)
            }
            return staleFileURL
        }

        store.startTimeLapseVideoExport(theme: .alabaster)
        try await waitUntil { firstStarted.withLock { $0 } }
        XCTAssertTrue(firstStarted.withLock { $0 })
        store.cancelTimeLapseVideoExport()
        try await waitUntil { detachedObservedCancellation.withLock { $0 } }
        XCTAssertTrue(detachedObservedCancellation.withLock { $0 }, "Cancel MUST propagate into detached Task")
        XCTAssertEqual(store.timeLapse.videoExportState, .idle)

        let callIndex = OSAllocatedUnfairLock<Int>(initialState: 0)
        let genAStarted = OSAllocatedUnfairLock<Bool>(initialState: false)
        let genAAllowFinish = OSAllocatedUnfairLock<Bool>(initialState: false)
        let genAWroteStaleFile = OSAllocatedUnfairLock<Bool>(initialState: false)
        let genBAllowFinish = OSAllocatedUnfairLock<Bool>(initialState: false)

        store.timeLapseMp4ExportRunner = { _, _, _, _, _, onProgress in
            let idx = callIndex.withLock { v -> Int in v += 1; return v }
            if idx == 1 {
                genAStarted.withLock { $0 = true }
                await waitForLockFlag(genAAllowFinish)
                onProgress(99)
                try Data("stale".utf8).write(to: staleFileURL)
                genAWroteStaleFile.withLock { $0 = true }
                return staleFileURL
            } else {
                onProgress(30)
                await waitForLockFlag(genBAllowFinish)
                try Data("fresh".utf8).write(to: freshFileURL)
                return freshFileURL
            }
        }

        store.startTimeLapseVideoExport(theme: .alabaster)
        try await waitUntil { genAStarted.withLock { $0 } }
        XCTAssertTrue(genAStarted.withLock { $0 })

        store.cancelTimeLapseVideoExport()
        store.startTimeLapseVideoExport(theme: .alabaster)
        try await waitUntil { store.timeLapse.videoExportState == .encoding(progressPercent: 30) }
        XCTAssertEqual(store.timeLapse.videoExportState, .encoding(progressPercent: 30))

        genAAllowFinish.withLock { $0 = true }
        try await waitUntil {
            genAWroteStaleFile.withLock { $0 } && !FileManager.default.fileExists(atPath: staleFileURL.path)
        }
        await Task.yield()
        XCTAssertEqual(
            store.timeLapse.videoExportState,
            .encoding(progressPercent: 30),
            "Stale generation progress MUST NOT clobber newer export"
        )
        XCTAssertFalse(FileManager.default.fileExists(atPath: staleFileURL.path), "Stale completed file MUST be unlinked")

        genBAllowFinish.withLock { $0 = true }
        try await waitUntil { store.timeLapse.videoExportState == .ready(outputURL: freshFileURL) }
        XCTAssertEqual(store.timeLapse.videoExportState, .ready(outputURL: freshFileURL))
        XCTAssertFalse(FileManager.default.fileExists(atPath: staleFileURL.path), "Stale completed file MUST be unlinked")
    }

    @MainActor
    func testRecordComponentServicedFailureSurfacesErrorAndDoesNotFallThroughToInMemoryReset() {
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        let bikeId = TraVerseUuidV7Generator.generate()
        let schedId = TraVerseUuidV7Generator.generate()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let bike = PersistedBike(id: bikeId, name: "Canyon", valhallaProfile: .lightGravel, isDefault: true, createdAtMs: nowMs)
        store.applyGarageBikes([PersistedBikeWithMileage(bike: bike, totalDistanceMeters: 250_000, rideCount: 5)])
        let sched = PersistedMaintenanceSchedule(
            id: schedId,
            bikeId: bikeId,
            componentName: "Цепь",
            intervalMeters: 300_000,
            lastServicedAtMs: nowMs - 86_400_000,
            lastServicedOdometerMeters: 0
        )
        let status = SmartGarage22Evaluator.evaluateComponent(
            schedule: sched,
            meta: PersistedMaintenanceScheduleMeta(scheduleId: schedId, presetKind: MaintenanceComponentPreset.chain.rawValue),
            backupEligibleBikeOdometerMeters: 250_000,
            nowEpochMs: nowMs
        )
        store.bikeGarage.componentStatuses = [status]
        let originalRemaining = status.remainingPercent
        XCTAssertLessThan(originalRemaining, 50)

        // Persisted callback returns nil (SQLite write failure) -> MUST surface error and NEVER reset UI/Undo in-memory!
        store.onRecordComponentServiced = { _, _, _ in nil }
        store.recordComponentServiced(scheduleId: schedId, notes: "test")

        XCTAssertNotNil(store.bikeGarage.errorMessage, "Persistence failure MUST surface bikeGarage.errorMessage")
        XCTAssertEqual(store.bikeGarage.componentStatuses.first?.remainingPercent, originalRemaining)
        XCTAssertNil(store.bikeGarage.pendingUndoState)
        XCTAssertNil(store.bikeGarage.pendingMaintenanceUndoMessage)
        XCTAssertTrue(store.bikeGarage.maintenanceHistory.isEmpty)
    }

    @MainActor
    func testPendingUndoTimerResumesAfterClosingNoteEditorAndClearsOnHistoryDelete() async throws {
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.maintenanceUndoDurationNanoseconds = 60_000_000
        let bikeId = TraVerseUuidV7Generator.generate()
        let schedId = TraVerseUuidV7Generator.generate()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let bike = PersistedBike(id: bikeId, name: "Canyon", valhallaProfile: .lightGravel, isDefault: true, createdAtMs: nowMs)
        store.applyGarageBikes([PersistedBikeWithMileage(bike: bike, totalDistanceMeters: 100_000, rideCount: 2)])
        let sched = PersistedMaintenanceSchedule(
            id: schedId,
            bikeId: bikeId,
            componentName: "Цепь",
            intervalMeters: 300_000,
            lastServicedAtMs: nowMs - 86_400_000,
            lastServicedOdometerMeters: 0
        )
        store.bikeGarage.componentStatuses = [
            SmartGarage22Evaluator.evaluateComponent(
                schedule: sched,
                meta: PersistedMaintenanceScheduleMeta(scheduleId: schedId, presetKind: MaintenanceComponentPreset.chain.rawValue),
                backupEligibleBikeOdometerMeters: 100_000,
                nowEpochMs: nowMs
            )
        ]

        store.recordComponentServiced(scheduleId: schedId, notes: nil)
        XCTAssertNotNil(store.bikeGarage.pendingUndoState)
        store.openNoteEditorForPendingUndo()
        XCTAssertNotNil(store.bikeGarage.editingHistoryEntryForNote)
        try await Task.sleep(nanoseconds: 100_000_000)
        await Task.yield()
        XCTAssertNotNil(store.bikeGarage.pendingUndoState, "Undo stays alive while editing note")

        store.dismissMaintenanceHistoryNoteEditor()
        XCTAssertNil(store.bikeGarage.editingHistoryEntryForNote)
        try await waitUntil {
            store.bikeGarage.pendingUndoState == nil && store.bikeGarage.pendingMaintenanceUndoMessage == nil
        }
        XCTAssertNil(store.bikeGarage.pendingUndoState, "Undo MUST expire after closing note editor")
        XCTAssertNil(store.bikeGarage.pendingMaintenanceUndoMessage)

        store.maintenanceUndoDurationNanoseconds = 5_000_000_000
        store.recordComponentServiced(scheduleId: schedId, notes: nil)
        let entryId = try XCTUnwrap(store.bikeGarage.pendingUndoState?.historyEntryId)
        XCTAssertTrue(store.deleteMaintenanceHistoryEntry(entryId: entryId))
        XCTAssertNil(store.bikeGarage.pendingUndoState)
        XCTAssertNil(store.bikeGarage.pendingMaintenanceUndoMessage)
    }

    func testBackupRestoreRejectsMissingFilesWithNonZeroManifestCountAndHealthKitRidesWithAtomicRollback() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-backup-atomicity-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let srcStore = try SqliteAtlasMainStore(mainSqliteURL: tmpDir.appendingPathComponent("src.sqlite"))
        defer { srcStore.close() }

        let bikeId = TraVerseUuidV7Generator.generate()
        let bike = PersistedBike(id: bikeId, name: "Export Bike", valhallaProfile: .lightGravel, isDefault: true, createdAtMs: 1_700_000_000_000)
        try srcStore.saveBikeSync(bike)
        let schedId = TraVerseUuidV7Generator.generate()
        try srcStore.saveMaintenanceScheduleSync(PersistedMaintenanceSchedule(
            id: schedId, bikeId: bikeId, componentName: "Герметик",
            intervalMeters: nil, intervalDays: 90, lastServicedAtMs: 1_700_000_000_000, lastServicedOdometerMeters: 0
        ))
        try srcStore.upsertMaintenanceScheduleMetaSync(PersistedMaintenanceScheduleMeta(
            scheduleId: schedId, presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue, createdAtMs: 1_700_000_000_000
        ))
        _ = try srcStore.recordMaintenanceServiceAndHistorySync(
            entry: PersistedMaintenanceHistoryEntry(
                bikeId: bikeId, scheduleId: schedId, componentName: "Герметик",
                presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue,
                actionLabel: "Обновил", servicedAtMs: 1_710_000_000_000, odometerMeters: 10_000, notes: "60 мл"
            ),
            newAlertCycleToken: nil
        )
        let route = try SavedRouteRecord(
            title: "Набережные",
            regionPackId: "ru-mow-moscow",
            encodedPolyline6: Polyline6Codec.encode([
                RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61),
                RedactedGeoPoint(latDeg: 55.76, lonDeg: 37.62),
            ]),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson([
                RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.61),
                RedactedGeoPoint(latDeg: 55.76, lonDeg: 37.62),
            ]),
            distanceMeters: 5_000,
            elevationGainMeters: 40,
            estimatedMinutes: 18,
            bikeProfile: "GRAVEL",
            roadPreference: "BIKE_PATHS_QUIET",
            routeOptimization: "MORE_FOG",
            isLoop: false,
            isFavorite: false,
            sourceKind: SavedRouteRecord.sourceSmartLoop
        )
        try srcStore.saveSavedRouteSync(route, originSource: "NATIVE_GPS")

        let validV4 = try srcStore.exportBackupEntriesSync(exportedAtMs: 1_710_000_100_000)

        let targetStore = try SqliteAtlasMainStore(mainSqliteURL: tmpDir.appendingPathComponent("target.sqlite"))
        defer { targetStore.close() }
        let existingBikeId = TraVerseUuidV7Generator.generate()
        try targetStore.saveBikeSync(PersistedBike(id: existingBikeId, name: "Existing Bike", valhallaProfile: .city, isDefault: true, createdAtMs: 1_690_000_000_000))

        // 1. Missing saved_routes.json while manifest savedRouteCount > 0 MUST throw & leave target DB untouched
        var missingRoutes = validV4
        missingRoutes.removeValue(forKey: "saved_routes.json")
        XCTAssertThrowsError(try targetStore.restoreBackupEntriesSync(missingRoutes))
        XCTAssertEqual(try targetStore.listBikesSync().map(\.id), [existingBikeId])

        // 2. Missing maintenance_schedule_meta.json while manifest maintenanceScheduleMetaCount > 0 MUST throw
        var missingMeta = validV4
        missingMeta.removeValue(forKey: "maintenance_schedule_meta.json")
        XCTAssertThrowsError(try targetStore.restoreBackupEntriesSync(missingMeta))
        XCTAssertEqual(try targetStore.listBikesSync().map(\.id), [existingBikeId])

        // 3. Missing maintenance_history.json while manifest maintenanceHistoryCount > 0 MUST throw
        var missingHistory = validV4
        missingHistory.removeValue(forKey: "maintenance_history.json")
        XCTAssertThrowsError(try targetStore.restoreBackupEntriesSync(missingHistory))
        XCTAssertEqual(try targetStore.listBikesSync().map(\.id), [existingBikeId])

        // 4. Ride with sourceProvider == APPLE_HEALTHKIT MUST throw BEFORE mutating any table (zero partial bikes!)
        var hkEntries = validV4
        let hkRideId = TraVerseUuidV7Generator.generate()
        let riderId = TraVerseUuidV7Generator.generate()
        hkEntries["rides.json"] = "[{\"id\":\"\(hkRideId)\",\"riderId\":\"\(riderId)\",\"sourceProvider\":\"APPLE_HEALTHKIT\",\"distanceMeters\":12000,\"startedAtMs\":1710000000000,\"endedAtMs\":1710003600000}]"
        var hkManifest = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(try XCTUnwrap(hkEntries["manifest.json"]).utf8)) as? [String: Any])
        hkManifest["rideCount"] = 1
        hkEntries["manifest.json"] = String(decoding: try JSONSerialization.data(withJSONObject: hkManifest, options: [.sortedKeys]), as: UTF8.self)
        XCTAssertThrowsError(try targetStore.restoreBackupEntriesSync(hkEntries)) { err in
            XCTAssertEqual(err as? TraVerseAtlasBackupError, .healthKitPhiPathForbidden)
        }
        XCTAssertEqual(try targetStore.listBikesSync().map(\.id), [existingBikeId], "Rejected HK backup MUST leave DB 100% unchanged")

        // 5. Mid-transaction failure (invalid second bike ID after valid first bike) MUST rollback entire restore atomically!
        var rollbackEntries = validV4
        let validNewBikeId = TraVerseUuidV7Generator.generate()
        rollbackEntries["bikes.json"] = "[{\"id\":\"\(validNewBikeId)\",\"name\":\"Should Rollback\",\"valhallaProfile\":\"CITY\",\"isPrimary\":false,\"createdAtMs\":1700000000000},{\"id\":\"not-a-uuid\",\"name\":\"Boom\",\"valhallaProfile\":\"CITY\",\"isPrimary\":false,\"createdAtMs\":1700000000000}]"
        var rbManifest = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(try XCTUnwrap(rollbackEntries["manifest.json"]).utf8)) as? [String: Any])
        rbManifest["bikeCount"] = 2
        rollbackEntries["manifest.json"] = String(decoding: try JSONSerialization.data(withJSONObject: rbManifest, options: [.sortedKeys]), as: UTF8.self)
        XCTAssertThrowsError(try targetStore.restoreBackupEntriesSync(rollbackEntries))
        XCTAssertEqual(try targetStore.listBikesSync().map(\.id), [existingBikeId], "Failed mid-transaction restore MUST rollback completely")
    }

    func testTimeLapseMp4ExporterHandlesAtomicMoveFailureAfterFinishWritingWithoutCrashing() async throws {
        let centerHex = H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10) ?? 0x8a11aa6306cffff
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: [
                PersistedTimedHexUnlock(hexId: centerHex, unlockedAtMs: 1_710_000_000_000),
            ],
            rideSummaries: [],
            activePrivacyZones: [],
            periodFilter: .allTime,
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            resolution: .hd720p,
            totalRideableHexCount: 22_000,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planResult else {
            return XCTFail("Expected ready plan")
        }

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-mp4-movefail-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let exporter = TimeLapseMp4Exporter(atomicMoveFile: { _, _ in
            throw CocoaError(.fileWriteNoPermission)
        })
        do {
            _ = try await exporter.exportMp4(
                plan: plan,
                theme: .alabaster,
                baseMapImage: nil,
                outputDirectory: tmpDir,
                onProgressPercent: { _ in }
            )
            XCTFail("Expected atomicMoveFailed error")
        } catch let err as TimeLapseMp4ExportError {
            XCTAssertEqual(err, .atomicMoveFailed)
        }
        let leftover = try FileManager.default.contentsOfDirectory(at: tmpDir, includingPropertiesForKeys: nil)
        XCTAssertTrue(leftover.isEmpty, "Failed atomic move after finishWriting MUST still unlink .mp4.tmp cleanly")
    }

    func testTimeLapseMp4SubPercentFormattingAndSnapshotAttributionStripping() throws {
        XCTAssertEqual(
            TimeLapseMp4Exporter.formatCityPercentSummaryRu(cityNameRu: "Москва", revealedHexCount: 19, cityPercentTenths: 0),
            "Москва · открыто < 0,1%"
        )
        XCTAssertEqual(
            TimeLapseMp4Exporter.formatCityPercentSummaryRu(cityNameRu: "Москва", revealedHexCount: 0, cityPercentTenths: 0),
            "Москва · открыто 0,0%"
        )
        XCTAssertEqual(
            TimeLapseMp4Exporter.formatCityPercentSummaryRu(cityNameRu: "Москва", revealedHexCount: 500, cityPercentTenths: 14),
            "Москва · открыто 1,4%"
        )

        let rawStyle = try OfflineAtlasStyle.json(
            basemap: nil,
            packBBox: nil,
            overviewBasemap: nil,
            theme: .alabaster,
            relief: false
        )
        let stripped = TimeLapseMp4Exporter.stripSnapshotAttribution(from: rawStyle)
        let obj = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(stripped.utf8)) as? [String: Any])
        let sources = try XCTUnwrap(obj["sources"] as? [String: Any])
        for (_, val) in sources {
            if let src = val as? [String: Any] {
                XCTAssertNil(src["attribution"], "Temporary MP4 snapshot style MUST strip source attribution to prevent duplicate watermarks")
            }
        }
    }

    // MARK: - Round 2 Surgical P1 Regression Tests

    @MainActor
    func testLiveSessionCellsResolveDistinctRes8ParentNotRes7Bucket() throws {
        guard let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
              !dylibPath.isEmpty else {
            throw XCTSkip("TRAVERSE_NATIVE_CORE_DYLIB not set")
        }
        let nativeCore = try DlopenNativeCoreBridge(libraryPath: dylibPath)
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        provider.attachNativeCore(nativeCore)

        // Pick two Moscow res10 cells inside the SAME res7 parent but DIFFERENT res8 parents.
        let cellA = try nativeCore.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10)
        let res7A = try nativeCore.cellToParent(cellA, resolution: 7)
        let res8A = try nativeCore.cellToParent(cellA, resolution: 8)
        XCTAssertNotEqual(res7A, res8A)

        var cellB: UInt64?
        var res8B: UInt64 = 0
        for dLat in stride(from: -0.015, through: 0.015, by: 0.002) {
            for dLon in stride(from: -0.020, through: 0.020, by: 0.002) {
                let candidate = try nativeCore.latLngToCell(lat: 55.7558 + dLat, lon: 37.6173 + dLon, resolution: 10)
                let c7 = try nativeCore.cellToParent(candidate, resolution: 7)
                let c8 = try nativeCore.cellToParent(candidate, resolution: 8)
                if c7 == res7A && c8 != res8A {
                    cellB = candidate
                    res8B = c8
                    break
                }
            }
            if cellB != nil { break }
        }
        let resolvedCellB = try XCTUnwrap(cellB, "Expected sibling res10 cell in same res7 parent with distinct res8 parent")
        let ptA = try nativeCore.cellToLatLng(cellA)
        let ptB = try nativeCore.cellToLatLng(resolvedCellB)

        // Live session inputs store res7 in parentBucketId; resolvedFogCellsForViewport MUST resolve true res8Parent != res7Parent!
        provider.updateLiveRideOverlay(
            sessionCells: [
                FogCellInput(cellId: cellA, parentBucketId: res7A, centerLat: ptA.lat, centerLon: ptA.lon),
                FogCellInput(cellId: resolvedCellB, parentBucketId: res7A, centerLat: ptB.lat, centerLon: ptB.lon),
            ],
            liveTrack: []
        )

        let resolved = provider.resolvedFogCellsForViewport(
            nativeCore: nativeCore,
            maskPrivacyZones: false,
            includeLiveSessionCells: true
        )
        let resolvedA = try XCTUnwrap(resolved.first(where: { $0.cellId == cellA }))
        let resolvedB = try XCTUnwrap(resolved.first(where: { $0.cellId == resolvedCellB }))
        XCTAssertEqual(resolvedA.res7Parent, res7A)
        XCTAssertEqual(resolvedB.res7Parent, res7A)
        XCTAssertEqual(resolvedA.res8Parent, res8A)
        XCTAssertEqual(resolvedB.res8Parent, res8B)
        XCTAssertNotEqual(resolvedA.res8Parent, resolvedA.res7Parent, "Live cell res8Parent MUST NOT collapse to res7 parentBucketId")
        XCTAssertNotEqual(resolvedA.res8Parent, resolvedB.res8Parent, "Distinct res8 live tiles inside same res7 MUST preserve distinct res8Parent")
    }

    func testTimeLapseMp4ExporterExitsImmediatelyWhenWriterLeavesWritingStatusAndCleansUpTemp() async throws {
        // 1. Deterministic wait helper checks for both .failed and .cancelled transitions when isReadyForMoreMediaData stays false.
        for terminalStatus in [AVAssetWriter.Status.failed, AVAssetWriter.Status.cancelled] {
            var checks = 0
            do {
                try await TimeLapseMp4Exporter.waitUntilWriterInputReady(
                    isReady: { false },
                    writerStatus: {
                        checks += 1
                        return terminalStatus
                    },
                    sleepNanoseconds: 1_000_000
                )
                XCTFail("Expected encodingFailed when writer status is \(terminalStatus.rawValue)")
            } catch let err as TimeLapseMp4ExportError {
                XCTAssertEqual(err, .encodingFailed)
                XCTAssertEqual(checks, 1, "Loop MUST exit immediately without spinning when writer status != .writing")
            }
        }

        // 2. End-to-end AVAssetWriter test: force writer out of .writing mid-export and verify immediate failure + temp cleanup.
        let centerHex = H3CellGeometry.latLngToCell(lat: 55.7558, lon: 37.6173, resolution: 10) ?? 0x8a11aa6306cffff
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: [
                PersistedTimedHexUnlock(hexId: centerHex, unlockedAtMs: 1_710_000_000_000),
            ],
            rideSummaries: [],
            activePrivacyZones: [],
            periodFilter: .allTime,
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            resolution: .hd720p,
            totalRideableHexCount: 22_000,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planResult else {
            return XCTFail("Expected ready plan")
        }

        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-mp4-writer-abort-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let exporter = TimeLapseMp4Exporter(onBeforeFrameAppend: { frameIndex, writer in
            if frameIndex == 1 {
                writer.cancelWriting()
            }
        })
        do {
            _ = try await exporter.exportMp4(
                plan: plan,
                theme: .alabaster,
                baseMapImage: nil,
                outputDirectory: tmpDir,
                onProgressPercent: { _ in }
            )
            XCTFail("Expected encodingFailed when writer transitions out of .writing")
        } catch let err as TimeLapseMp4ExportError {
            XCTAssertEqual(err, .encodingFailed)
        }
        let leftover = try FileManager.default.contentsOfDirectory(at: tmpDir, includingPropertiesForKeys: nil)
        XCTAssertTrue(leftover.isEmpty, "Non-.writing abort MUST clean up .mp4.tmp and .staging, found: \(leftover)")
    }

    // MARK: - Round 3 Privacy Zone Wide-Area Zoom-LOD Regression Test (ADR-003 §2.5 / PRRT_kwDOWJDyy87JZqe2)

    func testWideAreaLowZoomMp4FrameKeepsPrivacyZoneCenter100PercentFoggedEvenWithSurvivingCell650mAway() throws {
        guard let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
              !dylibPath.isEmpty else {
            throw XCTSkip("TRAVERSE_NATIVE_CORE_DYLIB not set")
        }
        let nativeCore = try DlopenNativeCoreBridge(libraryPath: dylibPath)

        // Place a surviving cell ~650 m north of Home (so it survives raw 500m + ~70m trim center filter)
        // AND a distant cell ~200 km east so cameraFrame.zoom < 8.5 (RES7 ~1450m LOD!).
        let homeLat = 55.7558
        let homeLon = 37.6173
        let zone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: homeLat,
            centerLonDeg: homeLon,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )
        // Snap candidate res10 cell at ~680 m north so its true H3 center is strictly in 630..720 m (> 500m + 50..100m trim, << 1450m RES7 stamp!).
        let nearHex = try nativeCore.latLngToCell(lat: homeLat + (690.0 / 111_320.0), lon: homeLon, resolution: 10)
        let farHex = try nativeCore.latLngToCell(lat: homeLat, lon: homeLon + 2.8, resolution: 10) // ~175 km east -> zoom < 8.5

        // Pick a deterministic seed yielding extraTrim in [50m, 100m] so effectiveRadius <= 600m < ~650m.
        let lowTrimSeed: UInt64 = 1

        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: [
                PersistedTimedHexUnlock(hexId: nearHex, unlockedAtMs: 1_710_000_000_000),
                PersistedTimedHexUnlock(hexId: farHex, unlockedAtMs: 1_710_000_100_000),
            ],
            rideSummaries: [],
            activePrivacyZones: [zone],
            periodFilter: .allTime,
            hexCenterResolver: { hexId in
                guard let pt = try? nativeCore.cellToLatLng(hexId) else { return nil }
                return RedactedGeoPoint(latDeg: pt.lat, lonDeg: pt.lon)
            },
            privacyTrimSeed: lowTrimSeed,
            resolution: .hd720p,
            totalRideableHexCount: 22_000,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planResult else {
            return XCTFail("Expected ready wide-area plan")
        }

        // Verify wide-area zoom triggers RES7 LOD (< 8.5), effectivePrivacyMasks preserved, and ADR-006 redaction holds!
        XCTAssertLessThan(plan.cameraFrame.zoom, 8.5, "Wide-area test must exercise RES7 LOD (zoom < 8.5)")
        XCTAssertEqual(plan.effectivePrivacyMasks.count, 1)
        let mask = try XCTUnwrap(plan.effectivePrivacyMasks.first)
        XCTAssertFalse("\(mask)".contains("55.75"))
        XCTAssertFalse("\(mask)".contains("37.61"))
        XCTAssertFalse("\(plan)".contains("55.75"))
        XCTAssertTrue(plan.timeline.sortedHexes.contains(where: { $0.hexId == nearHex }), "Cell 650m away must survive raw center filter")

        // 1. Build sharp-hex union with real C++20 native core (Layer 1: privacyCircles + RES7 LOD padding).
        let batch = try nativeCore.batchResolveFogCells(plan.timeline.sortedHexes.map(\.hexId))
        let resolvedByHex = Dictionary(uniqueKeysWithValues: batch.map { ($0.cellId, $0) })
        let runner = SharpHexNativeFogUnionRunner()
        defer { runner.close() }
        let fogGeo = TimeLapseMp4Exporter.buildSharpHexUnionForPrefix(
            prefix: plan.timeline.sortedHexes[...],
            resolvedByHex: resolvedByHex,
            fallbackCenters: plan.resolvedCentersByHexId,
            privacyMasks: plan.effectivePrivacyMasks,
            nativeCore: nativeCore,
            runner: runner,
            cameraFrame: plan.cameraFrame,
            signature: 99
        )

        // 2. Render frame against a bright pure-red sentinel backdrop (R=255, G=0, B=0) and verify rendered pixel at Home center
        // matches pure unrevealed fog (NOT revealed red!), even if a synthetic oversized hole explicitly covers Home!
        let w = plan.resolution.widthPx
        let h = plan.resolution.heightPx
        let cs = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        let sentinelCtx = try XCTUnwrap(CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: cs, bitmapInfo: bitmapInfo))
        sentinelCtx.setFillColor(CGColor(colorSpace: cs, components: [1.0, 0.0, 0.0, 1.0])!)
        sentinelCtx.fill(CGRect(x: 0, y: 0, width: w, height: h))
        let redBackdrop = try XCTUnwrap(sentinelCtx.makeImage())

        let growthSpec = plan.frames[TimeLapseVideoExportPlanner.growthEndFrame]

        // Compare rendered frame (with real fogGeo + ALSO with an adversarial huge revealed hole covering Home!)
        // against a baseline fully-fogged frame (FogUnionGeometry.empty).
        let baselineImg = try XCTUnwrap(TimeLapseMp4Exporter.renderFrameImageForTesting(
            plan: plan, spec: growthSpec, fogGeo: .empty, backdropImage: redBackdrop, theme: .alabaster
        ))
        let actualImg = try XCTUnwrap(TimeLapseMp4Exporter.renderFrameImageForTesting(
            plan: plan, spec: growthSpec, fogGeo: fogGeo, backdropImage: redBackdrop, theme: .alabaster
        ))
        // Adversarial huge revealed hole squarely over Home center to prove Layer 2 post-LOD geometric mask is airtight!
        let adversarialHole: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: homeLat - 0.08, lonDeg: homeLon - 0.14),
            RedactedGeoPoint(latDeg: homeLat - 0.08, lonDeg: homeLon + 0.14),
            RedactedGeoPoint(latDeg: homeLat + 0.08, lonDeg: homeLon + 0.14),
            RedactedGeoPoint(latDeg: homeLat + 0.08, lonDeg: homeLon - 0.14),
        ]
        let adversarialGeo = FogUnionGeometry(
            revealedHoles: [adversarialHole],
            enclosedFogIslands: [],
            frontierRings: [adversarialHole],
            internalFacetSegments: []
        )
        let adversarialImg = try XCTUnwrap(TimeLapseMp4Exporter.renderFrameImageForTesting(
            plan: plan, spec: growthSpec, fogGeo: adversarialGeo, backdropImage: redBackdrop, theme: .alabaster
        ))

        func sampleRgba(_ img: CGImage, x: Int, y: Int) -> (r: UInt8, g: UInt8, b: UInt8) {
            let pxCtx = CGContext(data: nil, width: img.width, height: img.height, bitsPerComponent: 8, bytesPerRow: img.width * 4, space: cs, bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue)!
            pxCtx.draw(img, in: CGRect(x: 0, y: 0, width: img.width, height: img.height))
            let ptr = pxCtx.data!.assumingMemoryBound(to: UInt8.self)
            let clampedX = min(max(x, 0), img.width - 1)
            let clampedY = min(max(y, 0), img.height - 1)
            let off = (clampedY * img.width + clampedX) * 4
            return (ptr[off], ptr[off + 1], ptr[off + 2])
        }

        let homePt = plan.cameraFrame.project(latDeg: homeLat, lonDeg: homeLon)
        let hx = Int(homePt.x.rounded())
        let hy = Int(homePt.y.rounded())
        let basePx = sampleRgba(baselineImg, x: hx, y: hy)
        let actualPx = sampleRgba(actualImg, x: hx, y: hy)
        let advPx = sampleRgba(adversarialImg, x: hx, y: hy)

        // Sanity check: outside the PrivacyZone inside adversarialHole (~6 km east), pixel IS revealed pure red (B ≈ 0)!
        let outsidePt = plan.cameraFrame.project(latDeg: homeLat, lonDeg: homeLon + 0.10)
        let outsideAdvPx = sampleRgba(adversarialImg, x: Int(outsidePt.x.rounded()), y: Int(outsidePt.y.rounded()))
        XCTAssertEqual(outsideAdvPx.r, 255, "Revealed area outside PrivacyZone must expose raw red sentinel")
        XCTAssertLessThan(outsideAdvPx.b, 10, "Revealed area outside PrivacyZone must have no fog blue tint")

        // Home center pixel MUST match 100% fogged baseline (never raw uncovered red 255,0,0)!
        XCTAssertGreaterThan(basePx.b, 30, "Fogged baseline pixel must carry non-zero fog tint over red sentinel")
        XCTAssertEqual(actualPx.r, basePx.r, "Home center pixel R must stay 100% fogged at zoom < 8.5")
        XCTAssertEqual(actualPx.g, basePx.g, "Home center pixel G must stay 100% fogged at zoom < 8.5")
        XCTAssertEqual(actualPx.b, basePx.b, "Home center pixel B must stay 100% fogged at zoom < 8.5")
        XCTAssertEqual(advPx.r, basePx.r, "Post-LOD geometric PrivacyZone mask must keep Home center 100% fogged even against oversized revealed holes")
        XCTAssertEqual(advPx.g, basePx.g)
        XCTAssertEqual(advPx.b, basePx.b)
    }

    // MARK: - Round 4 Final Surgical Regression Tests (HK In-Memory Wear, Antimeridian ±180°, Overlapping Pro Zones)

    @MainActor
    func testInMemoryHealthKitMileageAdvancesSmartGarageWearAndAlertWhileMainSqliteStaysBackupEligibleOnly() throws {
        let tmpDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-hk-garage-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmpDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmpDir) }

        let mainURL = tmpDir.appendingPathComponent("main.sqlite")
        let storage = try SqliteAtlasMainStore(mainSqliteURL: mainURL)
        defer { storage.close() }

        let riderId = TraVerseUuidV7Generator.generate()
        let bikeId = TraVerseUuidV7Generator.generate()
        let t0: Int64 = 1_710_000_000_000
        try storage.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon HK Test",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: t0
        ))
        let schedId = TraVerseUuidV7Generator.generate()
        try storage.saveMaintenanceScheduleSync(PersistedMaintenanceSchedule(
            id: schedId,
            bikeId: bikeId,
            componentName: "Цепь",
            intervalMeters: 300_000.0,
            intervalDays: nil,
            lastServicedAtMs: t0,
            lastServicedOdometerMeters: 0.0
        ))
        try storage.upsertMaintenanceScheduleMetaSync(PersistedMaintenanceScheduleMeta(
            scheduleId: schedId,
            presetKind: MaintenanceComponentPreset.chain.rawValue,
            notes: nil,
            lastAlertedCycleToken: nil,
            createdAtMs: t0
        ))

        // Native GPS ride after service: 50 km -> persisted in main.sqlite (backup-eligible).
        let nativeRide = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            title: "Native Ride",
            startedAtMs: t0 + 3_600_000,
            endedAtMs: t0 + 7_200_000,
            distanceMeters: 50_000.0,
            startH3Res8: 0x8811aa6307fffff,
            unlockedHexIds: [],
            res7FilterHexIds: [],
            sourceProvider: "NATIVE_GPS",
            integrityFlag: .clean,
            fixes: []
        )
        try storage.saveMainRideSync(record: nativeRide)

        // Superseded native GPS ride: 30 km, same start time as a 30 km HK workout -> must NOT double-count!
        let supersededMainRide = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            title: "Superseded Ride",
            startedAtMs: t0 + 10_000_000,
            endedAtMs: t0 + 13_600_000,
            distanceMeters: 30_000.0,
            startH3Res8: 0x8811aa6307fffff,
            unlockedHexIds: [],
            res7FilterHexIds: [],
            sourceProvider: "NATIVE_GPS",
            integrityFlag: .clean,
            fixes: []
        )
        try storage.saveMainRideSync(record: supersededMainRide)

        // Pure in-memory HealthKit rides:
        // 1) Pre-service 400 km (endedAtMs <= t0) -> MUST be ignored!
        // 2) Post-service 190 km -> advances wear!
        // 3) Post-service 30 km overlapping supersededMainRide within 5 min -> deduplicated to 0 net extra!
        let hkPre = PersistedRideSummary(
            id: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            startedAtMs: t0 - 7_200_000,
            endedAtMs: t0 - 3_600_000,
            distanceMeters: 400_000.0,
            unlockedHexCount: 0,
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )
        let hkPostUnique = PersistedRideSummary(
            id: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            startedAtMs: t0 + 20_000_000,
            endedAtMs: t0 + 25_000_000,
            distanceMeters: 190_000.0,
            unlockedHexCount: 0,
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )
        let hkPostDuplicate = PersistedRideSummary(
            id: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            startedAtMs: t0 + 10_060_000, // +60s from supersededMainRide (within 5 min dedup window)
            endedAtMs: t0 + 13_660_000,
            distanceMeters: 30_000.0,
            unlockedHexCount: 0,
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
        )
        let supersededSummary = PersistedRideSummary(
            id: supersededMainRide.rideId,
            riderId: riderId,
            bikeId: bikeId,
            startedAtMs: supersededMainRide.startedAtMs,
            endedAtMs: supersededMainRide.endedAtMs,
            distanceMeters: supersededMainRide.distanceMeters,
            unlockedHexCount: 0,
            provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
        )

        let bikes = try storage.listBikesWithMileageSync()
        let backupEligibleOdo = try XCTUnwrap(bikes.first(where: { $0.id == bikeId })).totalDistanceMeters
        XCTAssertEqual(backupEligibleOdo, 80_000.0, accuracy: 0.1, "main.sqlite persisted odometer MUST remain strictly backup-eligible (80 km, 0 HK)")

        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.applyGarageBikes(bikes)
        store.onLoadSmartGarageForBike = { id in
            let s = (try? storage.listMaintenanceSchedulesSync(bikeId: id)) ?? []
            let m = (try? storage.listMaintenanceScheduleMetaSync(bikeId: id)) ?? []
            let h = (try? storage.listMaintenanceHistorySync(bikeId: id)) ?? []
            return (s, m, h, backupEligibleOdo)
        }
        store.onLoadSmartGarageHealthKitInputs = { _ in
            ([hkPre, hkPostUnique, hkPostDuplicate], [supersededSummary])
        }

        store.refreshSelectedBikeSmartGarage()
        let chainStatus = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.schedule.id == schedId }))
        // 80 km backup-eligible + 190 km net post-service HK (pre-service 400 km ignored, 30 km dup subtracted) = 270 km / 300 km -> 10% remaining!
        XCTAssertEqual(chainStatus.effectiveDistanceSinceServiceMeters, 270_000.0, accuracy: 1.0)
        XCTAssertEqual(chainStatus.remainingPercent, 10)

        let alert = store.evaluateProactiveMaintenanceAlertIfAllowed(forBikeId: bikeId, stampTokens: false)
        XCTAssertNotNil(alert, "In-memory HK mileage pushing wear to 10% (<= 15%) MUST trigger proactive maintenance alert")
        XCTAssertTrue(alert?.contains("Цепь") == true)

        // Verify main.sqlite & backup export remain 100% free of HealthKit mileage/rides (Apple 5.1.3)!
        let backup = try storage.exportBackupEntriesSync(exportedAtMs: t0 + 30_000_000)
        let manifest = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(try XCTUnwrap(backup["manifest.json"]).utf8)) as? [String: Any])
        XCTAssertEqual(manifest["includesHealthKitData"] as? Bool, false)
        XCTAssertFalse((backup["rides.json"] ?? "").contains("APPLE_HEALTHKIT"))
        let freshOdo = try XCTUnwrap(try storage.listBikesWithMileageSync().first(where: { $0.id == bikeId })).totalDistanceMeters
        XCTAssertEqual(freshOdo, 80_000.0, accuracy: 0.1)
    }

    func testAntimeridianCrossingViewportRetainsCellsStraddling180DegreesInSharpHexFogUnion() throws {
        guard let dylibPath = ProcessInfo.processInfo.environment["TRAVERSE_NATIVE_CORE_DYLIB"],
              !dylibPath.isEmpty else {
            throw XCTSkip("TRAVERSE_NATIVE_CORE_DYLIB not set")
        }
        let nativeCore = try DlopenNativeCoreBridge(libraryPath: dylibPath)

        // Antimeridian-crossing raw viewport: minLon = +179.92, maxLon = -179.92 (spans 0.16 deg across ±180°!)
        let crossingRaw = NativeFogViewportBBox(minLat: 16.45, maxLat: 16.55, minLon: 179.92, maxLon: -179.92)
        let expanded = FogViewportCoveragePolicy.expandedViewportBounds(
            minLat: crossingRaw.minLat,
            maxLat: crossingRaw.maxLat,
            minLon: crossingRaw.minLon,
            maxLon: crossingRaw.maxLon
        )
        XCTAssertGreaterThan(expanded.minLon, expanded.maxLon, "Expanded antimeridian bounds MUST preserve wrapped minLon > maxLon")
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(179.999, minLon: expanded.minLon, maxLon: expanded.maxLon))
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(-179.999, minLon: expanded.minLon, maxLon: expanded.maxLon))
        XCTAssertFalse(FogViewportCoveragePolicy.containsLongitude(0.0, minLon: expanded.minLon, maxLon: expanded.maxLon))

        // Near-dateline GeoBoundingBox whose expansion wraps past +180° MUST NOT silently invert to [-179.66, +179.44]!
        let nearDatelineGeo = GeoBoundingBox(minLat: 16.45, maxLat: 16.55, minLon: 179.80, maxLon: 179.98)
        let safeGeoExpanded = FogViewportCoveragePolicy.expandedBounds(for: nearDatelineGeo)
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(179.999, minLon: safeGeoExpanded.minLon, maxLon: safeGeoExpanded.maxLon))
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(-179.999, minLon: safeGeoExpanded.minLon, maxLon: safeGeoExpanded.maxLon))

        let guarded = SharpHexNativeFogUnionRunner.expandedViewportWithGuardBand(rawViewport: crossingRaw)
        XCTAssertGreaterThan(guarded.minLon, guarded.maxLon)
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(179.999, minLon: guarded.minLon, maxLon: guarded.maxLon))
        XCTAssertTrue(FogViewportCoveragePolicy.containsLongitude(-179.999, minLon: guarded.minLon, maxLon: guarded.maxLon))

        // Real H3 cells straddling ±179.999°
        let eastCell = try nativeCore.latLngToCell(lat: 16.50, lon: 179.999, resolution: 10)
        let westCell = try nativeCore.latLngToCell(lat: 16.50, lon: -179.999, resolution: 10)
        let resolved = try nativeCore.batchResolveFogCells([eastCell, westCell])
        XCTAssertEqual(resolved.count, 2)

        let runner = SharpHexNativeFogUnionRunner()
        defer { runner.close() }
        let built = try XCTUnwrap(runner.build(
            nativeCore: nativeCore,
            resolvedCells: resolved,
            privacyCircles: [],
            visibleBounds: nil,
            rawViewportBounds: crossingRaw,
            zoom: 13.0, // Path A (streetDetailMinZoom = 11.0)
            cellsSignature: 77,
            privacySignature: 1
        ))
        XCTAssertFalse(built.geometry.revealedHoles.isEmpty, "Antimeridian-crossing Path A query MUST retain cells straddling ±180° (0 dropped)")
    }

    func testOverlappingProPrivacyZonesExcludeFrontierAndActiveDotInOverlapLensWithoutEvenOddParityInversion() throws {
        // Two overlapping Pro privacy zones 400 m apart, each 500 m radius -> overlap lens at midpoint!
        let lat = 55.7558
        let lonA = 37.6173
        let lonB = 37.6237 // ~400 m east at lat 55.7558
        let overlapLon = (lonA + lonB) * 0.5

        let zoneA = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Дом",
            kind: "HOME",
            centerLatDeg: lat,
            centerLonDeg: lonA,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )
        let zoneB = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Офис",
            kind: "WORK",
            centerLatDeg: lat,
            centerLonDeg: lonB,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_700_000_000_000,
            active: true
        )

        // Surviving hexes symmetrically north and south of both zones so cameraFrame centers dead-on (lat, overlapLon)!
        let northHex = H3CellGeometry.latLngToCell(lat: lat + 0.02, lon: overlapLon, resolution: 10) ?? 0x8a11aa6306cffff
        let southHex = H3CellGeometry.latLngToCell(lat: lat - 0.02, lon: overlapLon, resolution: 10) ?? 0x8a11aa6306dffff
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: [
                PersistedTimedHexUnlock(hexId: northHex, unlockedAtMs: 1_710_000_000_000),
                PersistedTimedHexUnlock(hexId: southHex, unlockedAtMs: 1_710_000_100_000),
            ],
            rideSummaries: [],
            activePrivacyZones: [zoneA, zoneB],
            periodFilter: .allTime,
            hexCenterResolver: { H3CellGeometry.cellToLatLng($0) },
            privacyTrimSeed: 1,
            resolution: .hd720p,
            totalRideableHexCount: 22_000,
            cityNameRu: "Москва"
        )
        guard case .ready(let plan) = planResult else {
            return XCTFail("Expected ready plan with 2 overlapping Pro privacy zones")
        }
        XCTAssertEqual(plan.effectivePrivacyMasks.count, 2)

        let w = plan.resolution.widthPx
        let h = plan.resolution.heightPx
        let cs = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        let sentinelCtx = try XCTUnwrap(CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: cs, bitmapInfo: bitmapInfo))
        sentinelCtx.setFillColor(CGColor(colorSpace: cs, components: [0.95, 0.95, 0.95, 1.0])!)
        sentinelCtx.fill(CGRect(x: 0, y: 0, width: w, height: h))
        let backdrop = try XCTUnwrap(sentinelCtx.makeImage())

        // Craft a growth frame whose activeRideHighlightCoord (bright blue dot) sits DIRECTLY inside the overlap lens of zoneA ∩ zoneB!
        let overlapCoord = RedactedGeoPoint(latDeg: lat, lonDeg: overlapLon)
        let baseSpec = TimeLapseVideoFrameSpec(
            frameIndex: 100,
            presentationTimeNs: 3_333_333_333,
            phase: .growth,
            keyframeIndex: 0,
            revealedHexCount: 1,
            cumulativeDistanceMeters: 5_000.0,
            cityPercentTenths: 1,
            epochTimestampMs: 1_710_000_000_000,
            activeRideHighlightCoord: nil,
            contourDirty: false,
            scaleFactor: 1.0,
            openingPillAlpha: 0.0,
            footerFadeAlpha: 0.0
        )
        let dotInOverlapSpec = TimeLapseVideoFrameSpec(
            frameIndex: 100,
            presentationTimeNs: 3_333_333_333,
            phase: .growth,
            keyframeIndex: 0,
            revealedHexCount: 1,
            cumulativeDistanceMeters: 5_000.0,
            cityPercentTenths: 1,
            epochTimestampMs: 1_710_000_000_000,
            activeRideHighlightCoord: overlapCoord,
            contourDirty: false,
            scaleFactor: 1.0,
            openingPillAlpha: 0.0,
            footerFadeAlpha: 0.0
        )

        let baselineImg = try XCTUnwrap(TimeLapseMp4Exporter.renderFrameImageForTesting(
            plan: plan, spec: baseSpec, fogGeo: .empty, backdropImage: backdrop, theme: .alabaster
        ))
        let overlapImg = try XCTUnwrap(TimeLapseMp4Exporter.renderFrameImageForTesting(
            plan: plan, spec: dotInOverlapSpec, fogGeo: .empty, backdropImage: backdrop, theme: .alabaster
        ))

        func sampleRgba(_ img: CGImage, x: Int, y: Int) -> (r: UInt8, g: UInt8, b: UInt8) {
            let pxCtx = CGContext(data: nil, width: img.width, height: img.height, bitsPerComponent: 8, bytesPerRow: img.width * 4, space: cs, bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue)!
            pxCtx.draw(img, in: CGRect(x: 0, y: 0, width: img.width, height: img.height))
            let ptr = pxCtx.data!.assumingMemoryBound(to: UInt8.self)
            let off = (min(max(y, 0), img.height - 1) * img.width + min(max(x, 0), img.width - 1)) * 4
            return (ptr[off], ptr[off + 1], ptr[off + 2])
        }

        let pt = plan.cameraFrame.project(latDeg: lat, lonDeg: overlapLon)
        let basePx = sampleRgba(baselineImg, x: Int(pt.x.rounded()), y: Int(pt.y.rounded()))
        let overlapPx = sampleRgba(overlapImg, x: Int(pt.x.rounded()), y: Int(pt.y.rounded()))
        XCTAssertEqual(overlapPx.r, basePx.r, "Overlap lens of 2 Pro privacy zones MUST NOT invert evenOdd parity and leak active-ride dot")
        XCTAssertEqual(overlapPx.g, basePx.g)
        XCTAssertEqual(overlapPx.b, basePx.b)
    }

    @MainActor
    func testSmartGarageServiceAndUndoSyncBikeOffsetsSoProfileSwitchAndBikeEditNeverClobberSchedule() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("tv22-pr5b-r5-bike-sync-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let dbURL = dir.appendingPathComponent("main.sqlite")
        let storage = try SqliteAtlasMainStore(mainSqliteURL: dbURL)
        defer { storage.close() }

        let t0: Int64 = 1_710_000_000_000
        let bikeId = TraVerseUuidV7Generator.generate()
        let riderId = TraVerseUuidV7Generator.generate()
        try storage.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon Grizl",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1_500.0,
            isDefault: true,
            createdAtMs: t0
        ))
        // 200 km ride -> chain starts at 200 / 300 km (~33% remaining, lastServicedOdometerMeters = 0).
        let ride = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: bikeId,
            title: "Long Gravel Ride",
            startedAtMs: t0 + 1_000_000,
            endedAtMs: t0 + 2_000_000,
            distanceMeters: 200_000.0,
            startH3Res8: 0x8811aa6307fffff,
            unlockedHexIds: [],
            res7FilterHexIds: [],
            sourceProvider: "NATIVE_GPS",
            integrityFlag: .clean,
            fixes: []
        )
        try storage.saveMainRideSync(record: ride)

        let spy = CountingBatchNativeCoreBridge()
        let wal = LiveWalRideRecorder(walDirectoryURL: dir.appendingPathComponent("wal"), nativeCore: spy)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: storage,
            riderID: riderId,
            nativeCore: spy,
            walRecorder: wal,
            installedPackDirectory: dir
        )
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.onLoadSmartGarageForBike = { [weak bridge] id in
            bridge?.loadSmartGarageData(forBikeId: id) ?? ([], [], [], 0.0)
        }
        store.onRecordComponentServiced = { [weak bridge] id, schedId, notes in
            bridge?.recordComponentServiced(bikeId: id, scheduleId: schedId, notes: notes)
        }
        store.onUndoMaintenanceService = { [weak bridge] undo in
            bridge?.undoMaintenanceService(undo) ?? false
        }
        bridge.attach(store: store)
        store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())

        let initialChain = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain }))
        XCTAssertEqual(initialChain.remainingPercent, 33)
        XCTAssertEqual(initialChain.schedule.lastServicedOdometerMeters, 0.0, accuracy: 0.1)

        // 1. Service chain -> 100% remaining AND bikeGarage.bikes chainKmOffset synced to 200 km.
        store.recordComponentServiced(scheduleId: initialChain.schedule.id)
        let afterServiceChain = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain }))
        XCTAssertEqual(afterServiceChain.remainingPercent, 100)
        XCTAssertEqual(afterServiceChain.schedule.lastServicedOdometerMeters, 200_000.0, accuracy: 0.1)
        XCTAssertEqual(try XCTUnwrap(store.bikeGarage.bikes.first(where: { $0.id == bikeId })).bike.chainKmOffset, 200.0, accuracy: 0.1)

        // 2. Switch Valhalla profile immediately after servicing -> MUST NOT overwrite lastServicedOdometerMeters back to 0!
        XCTAssertTrue(store.switchActiveBikeValhallaProfile(.road))
        store.refreshSelectedBikeSmartGarage()
        let afterProfileSwitch = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain }))
        XCTAssertEqual(afterProfileSwitch.remainingPercent, 100, "Switching active bike Valhalla profile after service MUST keep chain at 100%")
        XCTAssertEqual(afterProfileSwitch.schedule.lastServicedOdometerMeters, 200_000.0, accuracy: 0.1)
        let dbSchedulesAfterSwitch = try storage.listMaintenanceSchedulesSync(bikeId: bikeId)
        let dbChainAfterSwitch = try XCTUnwrap(dbSchedulesAfterSwitch.first(where: { $0.id == initialChain.schedule.id }))
        XCTAssertEqual(dbChainAfterSwitch.lastServicedOdometerMeters, 200_000.0, accuracy: 0.1)

        // 3. Undo maintenance reset -> reverts to 33% AND syncs bikeGarage.bikes chainKmOffset back to 0 km.
        store.undoLastMaintenanceReset()
        let afterUndo = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain }))
        XCTAssertEqual(afterUndo.remainingPercent, 33)
        XCTAssertEqual(afterUndo.schedule.lastServicedOdometerMeters, 0.0, accuracy: 0.1)
        XCTAssertEqual(try XCTUnwrap(store.bikeGarage.bikes.first(where: { $0.id == bikeId })).bike.chainKmOffset, 0.0, accuracy: 0.1)

        // 4. Edit bike name & profile after undo -> MUST keep rolled-back 33% (lastServicedOdometerMeters == 0)!
        XCTAssertTrue(store.saveGarageBike(
            id: bikeId,
            name: "Canyon Grizl CF SL",
            profile: .city,
            isDefault: true
        ))
        store.refreshSelectedBikeSmartGarage()
        let afterBikeEdit = try XCTUnwrap(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain }))
        XCTAssertEqual(afterBikeEdit.remainingPercent, 33, "Editing bike name/profile after undo MUST preserve rolled-back wear")
        XCTAssertEqual(afterBikeEdit.schedule.lastServicedOdometerMeters, 0.0, accuracy: 0.1)
        let dbChainAfterEdit = try XCTUnwrap(try storage.listMaintenanceSchedulesSync(bikeId: bikeId).first(where: { $0.id == initialChain.schedule.id }))
        XCTAssertEqual(dbChainAfterEdit.lastServicedOdometerMeters, 0.0, accuracy: 0.1)

        // 5. Direct SqliteAtlasMainStore metadata save with unchanged offset when schedule was updated independently MUST NOT clobber schedule.
        try storage.saveMaintenanceScheduleSync(PersistedMaintenanceSchedule(
            id: initialChain.schedule.id,
            bikeId: bikeId,
            componentName: initialChain.schedule.componentName,
            intervalMeters: 300_000.0,
            intervalDays: nil,
            lastServicedAtMs: t0 + 3_000_000,
            lastServicedOdometerMeters: 150_000.0
        ))
        let existingRawBike = try XCTUnwrap(try storage.listBikesSync().first(where: { $0.id == bikeId }))
        let renamedMetadataOnly = PersistedBike(
            id: existingRawBike.id,
            name: "Canyon Grizl Renamed",
            valhallaProfile: .mtb,
            chainKmOffset: existingRawBike.chainKmOffset,
            chainKmLimit: existingRawBike.chainKmLimit,
            padsKmOffset: existingRawBike.padsKmOffset,
            padsKmLimit: existingRawBike.padsKmLimit,
            isDefault: true,
            createdAtMs: existingRawBike.createdAtMs
        )
        try storage.saveBikeSync(renamedMetadataOnly, initialChainKm: nil, initialPadsKm: nil)
        let dbChainAfterDirectSave = try XCTUnwrap(try storage.listMaintenanceSchedulesSync(bikeId: bikeId).first(where: { $0.id == initialChain.schedule.id }))
        XCTAssertEqual(dbChainAfterDirectSave.lastServicedOdometerMeters, 150_000.0, accuracy: 0.1)
    }

    func testAntimeridianCoveredFogBoundsPreservesWrappedSpanAndTriggersHorizontalPanRefresh() {
        let initialVisible = NativeFogViewportBBox(minLat: 16.45, maxLat: 16.55, minLon: 179.92, maxLon: -179.92)
        let covered = FogViewportCoveragePolicy.expandedViewportBounds(
            minLat: initialVisible.minLat,
            maxLat: initialVisible.maxLat,
            minLon: initialVisible.minLon,
            maxLon: initialVisible.maxLon
        )
        // Span is 0.16° + 2 * 0.32° = 0.80° across ±180° (minLon = 179.60, maxLon = -179.60), NOT widened to [-180, +180]!
        XCTAssertGreaterThan(covered.minLon, covered.maxLon)
        XCTAssertLessThan(FogViewportCoveragePolicy.wrappedLonSpan(minLon: covered.minLon, maxLon: covered.maxLon), 2.0)

        // Small horizontal pan still inside overscan window -> NO rebuild required.
        let insidePan = NativeFogViewportBBox(minLat: 16.45, maxLat: 16.55, minLon: 179.80, maxLon: -179.80)
        XCTAssertFalse(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: insidePan,
                zoom: 13.0,
                coveredBounds: covered,
                lastZoom: 13.0
            ),
            "Small pan inside antimeridian overscan MUST stay covered"
        )

        // Horizontal pan moving past the wrapped east edge (-179.60 -> -179.20) -> MUST trigger rebuild!
        let pannedPastEast = NativeFogViewportBBox(minLat: 16.45, maxLat: 16.55, minLon: -179.50, maxLon: -179.20)
        XCTAssertTrue(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: pannedPastEast,
                zoom: 13.0,
                coveredBounds: covered,
                lastZoom: 13.0
            ),
            "Horizontal pan past antimeridian overscan edge MUST trigger fog refresh (not stay stuck on [-180, 180])"
        )

        // Complement trap: visible arc spanning the opposite side of the globe MUST trigger rebuild.
        let complementArc = NativeFogViewportBBox(minLat: 16.45, maxLat: 16.55, minLon: -179.70, maxLon: 179.70)
        XCTAssertTrue(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: complementArc,
                zoom: 13.0,
                coveredBounds: covered,
                lastZoom: 13.0
            )
        )
    }
}
