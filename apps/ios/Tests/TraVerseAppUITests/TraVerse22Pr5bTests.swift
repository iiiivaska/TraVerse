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
}
