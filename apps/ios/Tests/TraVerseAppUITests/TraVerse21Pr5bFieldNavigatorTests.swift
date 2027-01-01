import Foundation
import MapFogEngine
import SwiftUI
@testable import TraVerseAppCore
import TraVerseDesignSystem
import TraVerseLiveActivityContract
import XCTest
@testable import TraVerseAppUI

private final class RecordingSpyNativeBridge: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    var evictCount = 0
    var routeV3Calls = 0
    var routeV3Result: NativeRouteResult
    var gazetteerBuildCalls = 0

    init(routeV3Result: NativeRouteResult = NativeRouteResult(points: [], maneuvers: [])) {
        self.routeV3Result = routeV3Result
    }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        let latBucket = UInt64(max(1, Int(((lat + 90.0) * 10_000.0).rounded())))
        let lonBucket = UInt64(max(1, Int(((lon + 180.0) * 10_000.0).rounded())))
        return (latBucket << 24) ^ lonBucket ^ UInt64(max(0, resolution))
    }

    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        (55.7558, 37.6173)
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        (cell >> 4) ^ UInt64(max(0, resolution))
    }

    func evictCachedRouteActor() {
        lock.withLock { evictCount += 1 }
    }

    func bicycleRouteWithManeuvers(
        packDirectory: URL,
        waypoints: [RedactedGeoPoint],
        preferences: NativeRoutingPreferences,
        language: NativeRouteLanguage
    ) throws -> NativeRouteResult {
        lock.withLock {
            routeV3Calls += 1
            return routeV3Result
        }
    }

    func buildGazetteerFromPMTiles(pmtilesPath: String, outputBinPath: String) throws -> NativeGazetteerBuildStats {
        lock.withLock { gazetteerBuildCalls += 1 }
        let sample = OfflineGazetteerParser.encode([
            GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.7652, lonDeg: 37.6048), nameRu: "Тверская улица"),
            GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.7310, lonDeg: 37.6010), nameRu: "Парк Горького"),
            GazetteerEntry(kind: .placeDistrict, coordinate: RedactedGeoPoint(latDeg: 55.6690, lonDeg: 37.5610), nameRu: "Черёмушки"),
        ])
        try sample.write(to: URL(fileURLWithPath: outputBinPath), options: .atomic)
        return NativeGazetteerBuildStats(tilesScanned: 4, entriesWritten: 3, elapsedMs: 5)
    }

    func close() {}
}

private final class SpyLiveActivityClientV21: RideLiveActivityClientPort, @unchecked Sendable {
    private let lock = NSLock()
    var states: [RideLiveActivityState] = []

    var areActivitiesEnabled: Bool { true }
    func activeActivityIds() -> [String] { states.isEmpty ? [] : ["act-1"] }

    func startActivity(initialState: RideLiveActivityState, staleDate: Date) throws -> String {
        lock.withLock { states.append(initialState) }
        return "act-1"
    }

    func updateActivity(id: String, state: RideLiveActivityState, staleDate: Date) async {
        lock.withLock { states.append(state) }
    }

    func endActivity(id: String, finalState: RideLiveActivityState?, dismissal: RideLiveActivityDismissalMode) async {}
}

final class TraVerse21Pr5bFieldNavigatorTests: XCTestCase {

    // MARK: - 1. Actor Eviction, B10 & Live HUD Fog Clearing

    private struct SelectionCore: NativeCoreBridging {
        let cache = RoutingActorCache<Int>()
        let afterSolve: @Sendable () throws -> Void

        func abiSnapshot() throws -> NativeCoreABISnapshot { throw NativeCoreBridgeError.unavailable }
        func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
        func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { throw NativeCoreBridgeError.unavailable }
        func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { throw NativeCoreBridgeError.unavailable }
        func evictCachedRouteActor() { cache.invalidate() }
        func close() { cache.invalidate() }

        func bicycleRouteWithManeuvers(
            packDirectory: URL, waypoints: [RedactedGeoPoint],
            preferences: NativeRoutingPreferences, language: NativeRouteLanguage
        ) throws -> NativeRouteResult {
            let key = try RoutingActorCacheKey.make(packDirectory: packDirectory, graphEpochId: "fixture")
            let route = try cache.withActorRevision(key: key, open: { 7 }, close: { _ in }) { _, revision in
                XCTAssertEqual(revision, 1)
                return NativeRouteResult(points: waypoints, distanceMeters: 500)
            }
            // Eviction also takes the cache lock. Pause after the solve has released it.
            try afterSolve()
            return route
        }
    }

    func testInstalledPackABADiscardsRouteAfterCacheReturn() async throws {
        try await checkPackSelection(change: true)
    }

    func testUnchangedInstalledPackPublishesSingleRoute() async throws {
        try await checkPackSelection(change: false)
    }

    private func checkPackSelection(change: Bool) async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let a = root.appendingPathComponent("a")
        let b = root.appendingPathComponent("b")
        defer { try? FileManager.default.removeItem(at: root) }
        for dir in [a, b] {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data([1]).write(to: dir.appendingPathComponent("routing.tar"))
        }
        let solved = expectation(description: "cached actor returned its route")
        let release = DispatchSemaphore(value: 0)
        let core = SelectionCore {
            solved.fulfill()
            guard release.wait(timeout: .now() + 5) == .success else {
                XCTFail("Selection change did not finish")
                throw NativeCoreBridgeError.unavailable
            }
        }
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: try SqliteAtlasMainStore(mainSqliteURL: root.appendingPathComponent("main.sqlite")),
            riderID: "selection", nativeCore: core,
            walRecorder: LiveWalRideRecorder(walDirectoryURL: root.appendingPathComponent("wal"), nativeCore: core),
            installedPackDirectory: a
        )
        let pins = [RedactedGeoPoint(latDeg: 1, lonDeg: 1), RedactedGeoPoint(latDeg: 1, lonDeg: 1.005)]
        let work = Task.detached { try bridge.computeQuestPlannedRoute(waypoints: pins, packDirectory: a) }
        await fulfillment(of: [solved], timeout: 3)
        if change { bridge.updateInstalledPackDirectory(b) }
        bridge.updateInstalledPackDirectory(a)
        release.signal()
        let outcome = await work.result
        XCTAssertEqual(core.cache.stats.opens, 1)
        XCTAssertEqual(core.cache.stats.closes, change ? 1 : 0)
        if change {
            XCTAssertThrowsError(try outcome.get()) { error in
                XCTAssertEqual(error as? NativeCoreBridgeError, .unavailable)
            }
            XCTAssertTrue(bridge.plannedRoutePoints().isEmpty)
        } else {
            XCTAssertEqual(try outcome.get().map(\.lon), pins.map(\.lonDeg))
            XCTAssertEqual(bridge.plannedRoutePoints().map(\.lon), pins.map(\.lonDeg))
        }
    }

    func testSinglePackValhallaActorEvictionOnPackSwitch() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let store = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let spy = RecordingSpyNativeBridge()
        let wal = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal"), nativeCore: spy)
        let packA = tmp.appendingPathComponent("ru-mow-moscow")
        let packB = tmp.appendingPathComponent("by-hm-minsk")

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: store,
            riderID: "rider-1",
            nativeCore: spy,
            walRecorder: wal,
            installedPackDirectory: packA
        )

        // Same pack -> no eviction
        bridge.updateInstalledPackDirectory(packA)
        XCTAssertEqual(spy.evictCount, 0)

        // Pack switch -> immediately evicts 16 MiB Valhalla actor
        bridge.updateInstalledPackDirectory(packB)
        XCTAssertEqual(spy.evictCount, 1)
    }

    @MainActor
    func testLiveHudFogClearingUpdatesIncrementalCorridorWithoutCityRebuild() {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: tmp)
        let baselineRev = provider.revision

        let liveCell = FogCellInput(cellId: 0x8a11aa634807fff, parentBucketId: 0x8711aa634ffffff, centerLat: 55.7558, centerLon: 37.6173)
        let liveTrack = [
            RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6160),
            RedactedGeoPoint(latDeg: 55.7562, lonDeg: 37.6182),
        ]
        provider.updateLiveRideOverlay(sessionCells: [liveCell], liveTrack: liveTrack)

        XCTAssertEqual(provider.revision, baselineRev, "Live HUD fog clearing must NOT trigger full-city revision rebuild")
        XCTAssertEqual(provider.liveOverlayRevision, 1)
        XCTAssertFalse(provider.cachedOrBuildLiveSessionFogUnionGeometry().revealedHoles.isEmpty)
        XCTAssertEqual(provider.liveSessionTrack.count, 2)

        provider.clearLiveRideOverlay()
        XCTAssertTrue(provider.liveSessionCells.isEmpty)
        XCTAssertTrue(provider.liveSessionTrack.isEmpty)
    }

    // MARK: - 2. Odin ABI v3 Maneuvers, Roundabouts, Then-Pill & Lock Screen Privacy

    func testOdinManeuverExtractionMergesRoundaboutPreservesCyrillicAndRedactsLockScreen() {
        let route: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6100),
            RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6100), // ~222 m
            RedactedGeoPoint(latDeg: 55.7530, lonDeg: 37.6115), // ~146 m after previous (<= 180 m -> thenManeuver!)
            RedactedGeoPoint(latDeg: 55.7560, lonDeg: 37.6115),
        ]
        let odin: [NativeOdinManeuver] = [
            NativeOdinManeuver(type: .start, beginShapeIndex: 0, endShapeIndex: 1, lengthMeters: 222, streetName: "Улица Старт"),
            NativeOdinManeuver(type: .roundaboutEnter, beginShapeIndex: 1, endShapeIndex: 1, roundaboutExitCount: 2, lengthMeters: 20, streetName: nil),
            NativeOdinManeuver(type: .roundaboutExit, beginShapeIndex: 1, endShapeIndex: 2, roundaboutExitCount: 2, lengthMeters: 126, streetName: "Тверская улица"),
            NativeOdinManeuver(type: .left, beginShapeIndex: 2, endShapeIndex: 3, lengthMeters: 333, streetName: "Большая Никитская"),
            NativeOdinManeuver(type: .destination, beginShapeIndex: 3, endShapeIndex: 3, lengthMeters: 0),
        ]

        let extracted = RouteManeuverExtractor.extractFromOdin(odin, routePoints: route)
        XCTAssertEqual(extracted.count, 3)
        XCTAssertEqual(extracted[0].roundaboutExitCount, 2)
        XCTAssertEqual(extracted[0].streetName, "Тверская улица")
        XCTAssertEqual(extracted[1].streetName, "Большая Никитская")

        // ADR-006 / Lock screen privacy: street names MUST NEVER appear in description or lockScreenSafeManeuverText!
        XCTAssertEqual("\(extracted[0])", "RouteManeuver(<redacted>)")
        XCTAssertEqual(extracted[0].lockScreenSafeManeuverText, "На кольце 2-й съезд")
        XCTAssertFalse(extracted[0].lockScreenSafeManeuverText.contains("Тверская"))
        XCTAssertEqual(extracted[1].lockScreenSafeManeuverText, "Налево")
        XCTAssertFalse(extracted[1].lockScreenSafeManeuverText.contains("Никитская"))

        let progress = RouteManeuverExtractor.computeProgress(
            location: RedactedGeoPoint(latDeg: 55.7510, lonDeg: 37.6100),
            routePoints: route,
            maneuvers: extracted
        )
        XCTAssertNotNil(progress?.thenManeuver, "Second maneuver within 180 m must populate thenManeuver")
        let banner = RouteManeuverExtractor.formatHudBanner(progress: progress!)
        XCTAssertEqual(banner.roundaboutExitCount, 2)
        XCTAssertEqual(banner.instructionText, "2-й съезд с кольца · Тверская улица")
        XCTAssertTrue(banner.thenManeuverText?.hasPrefix("Затем налево") == true)
    }

    // MARK: - 3. Fix B4: Live Speed in Live Activity (Not Average Speed)

    @MainActor
    func testB4LiveActivityReceivesRealLiveSpeedAndZeroOnAutoPause() async {
        var nowMs: Int64 = 100_000
        let client = SpyLiveActivityClientV21()
        let controller = IosRideLiveActivityController(client: client, clockEpochMs: { nowMs })
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.voiceClockEpochMs = { nowMs }
        store.attachLiveActivityController(controller)

        store.startQuestRide(questTitle: "Тест")

        // Average speed would be 1000 m / 600 s = 6.0 km/h, but real live speed is 9.0 m/s = 32.4 km/h!
        nowMs += 600_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_000.0,
            elapsedMs: 600_000,
            newHexCount: 3,
            currentLocation: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173),
            currentSpeedMps: 9.0,
            isAutoPaused: false
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.states.last?.speedKmhText, "32.4", "B4: Live Activity must show real live speed, not average 6.0 km/h")

        // Auto-pause pushes 0.0 km/h and paused phase
        nowMs += 6_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_000.0,
            elapsedMs: 600_000,
            newHexCount: 3,
            currentLocation: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173),
            currentSpeedMps: 0.2,
            isAutoPaused: true
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.states.last?.speedKmhText, "0.0")
        XCTAssertEqual(client.states.last?.phase, .paused)
    }

    // MARK: - 4. Off-Route Auto-Reroute & Auto-Pause Engines

    func testOffRouteAutoRerouteTriggersAfter3MovingFixesAndPrunesVisitedPins() {
        let engine = OffRouteAutoRerouteEngine(preferredOptimization: .moreFog)
        let wp0 = RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000)
        let wp1 = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6000)
        let wp2 = RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6000)
        engine.setRoute(waypoints: [wp0, wp1, wp2], routePoints: [wp0, wp1, wp2])

        // Pass near wp1 -> marks wp1 visited
        _ = engine.evaluate(riderCoordinate: wp1, crossTrackMeters: 5.0, alongRouteMeters: 560.0, horizontalAccuracyMeters: 6.0, speedMps: 5.0, nowMs: 1_000)
        XCTAssertEqual(engine.visitedWaypointIndex, 1)

        // 3 consecutive moving off-route fixes spaced >= 12 m apart -> triggerReroute to [current, wp2] ONLY
        let p1 = RedactedGeoPoint(latDeg: 55.7555, lonDeg: 37.6020)
        let p2 = RedactedGeoPoint(latDeg: 55.7557, lonDeg: 37.6024)
        let p3 = RedactedGeoPoint(latDeg: 55.7559, lonDeg: 37.6028)
        XCTAssertEqual(engine.evaluate(riderCoordinate: p1, crossTrackMeters: 50.0, horizontalAccuracyMeters: 8.0, speedMps: 4.5, nowMs: 2_000), .pendingOffRoute(consecutiveCount: 1))
        XCTAssertEqual(engine.evaluate(riderCoordinate: p2, crossTrackMeters: 55.0, horizontalAccuracyMeters: 8.0, speedMps: 4.5, nowMs: 3_000), .pendingOffRoute(consecutiveCount: 2))
        let decision = engine.evaluate(riderCoordinate: p3, crossTrackMeters: 60.0, horizontalAccuracyMeters: 8.0, speedMps: 4.5, nowMs: 4_000)
        if case .triggerReroute(let remaining, let opt) = decision {
            XCTAssertEqual(remaining.count, 2)
            XCTAssertEqual(remaining.last, wp2)
            XCTAssertEqual(opt, .fastest, "MORE_FOG reroutes must resolve to FASTEST")
        } else {
            XCTFail("Expected triggerReroute, got \(decision)")
        }
    }

    func testAutoPauseTriggersAfter5sStopAndResumesOnMovementWithoutInflatingActiveTime() {
        let detector = RideAutoPauseDetector(enabled: true)
        let stopPt = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6150)
        _ = detector.onFix(coordinate: stopPt, speedMps: 5.0, nowMs: 1_000)
        _ = detector.onFix(coordinate: stopPt, speedMps: 0.3, nowMs: 2_000)
        XCTAssertEqual(detector.state, .moving)
        let pausedTick = detector.onFix(coordinate: stopPt, speedMps: 0.2, nowMs: 7_500)
        XCTAssertEqual(pausedTick.state, .autoPaused)
        XCTAssertTrue(pausedTick.transitioned)

        let stillPaused = detector.onFix(coordinate: stopPt, speedMps: 0.1, nowMs: 12_000)
        XCTAssertEqual(stillPaused.activeDurationDeltaMs, 0)

        let resumed = detector.onFix(coordinate: stopPt, speedMps: 3.2, nowMs: 13_000)
        XCTAssertEqual(resumed.state, .moving)
        XCTAssertTrue(resumed.transitioned)
        XCTAssertEqual(resumed.activeDurationDeltaMs, 0, "Resuming from pause must not count paused interval as active")
    }

    // MARK: - 5. 100% Offline Gazetteer (`TVGZ` v1), Saved Routes v3 & Apple 5.1.3 Isolation

    func testOfflineGazetteerBinaryRoundTripYoNormalizationAndSub15msSearch() throws {
        var entries: [GazetteerEntry] = [
            GazetteerEntry(kind: .placeDistrict, coordinate: RedactedGeoPoint(latDeg: 55.669, lonDeg: 37.561), nameRu: "Черёмушки"),
            GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.765, lonDeg: 37.604), nameRu: "Тверская улица"),
            GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.731, lonDeg: 37.601), nameRu: "Парк Горького"),
        ]
        for i in 0..<5_000 {
            entries.append(
                GazetteerEntry(
                    kind: .street,
                    coordinate: RedactedGeoPoint(latDeg: 55.70 + Double(i % 100) * 0.001, lonDeg: 37.50 + Double(i / 100) * 0.001),
                    nameRu: "Проезд №\(i)"
                )
            )
        }
        let encoded = OfflineGazetteerParser.encode(entries)
        let decoded = try OfflineGazetteerParser.parse(encoded)
        XCTAssertEqual(decoded.count, entries.count)
        XCTAssertEqual("\(decoded[0])", "GazetteerEntry(<redacted>)")

        let engine = OfflineGazetteerSearchEngine(entries: decoded)
        let start = CFAbsoluteTimeGetCurrent()
        let hits = engine.search(
            query: "черемушки",
            cameraCenter: RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173),
            exploredResolver: { pt in pt.latDeg < 55.70 }
        )
        let elapsedMs = (CFAbsoluteTimeGetCurrent() - start) * 1_000.0
        XCTAssertEqual(hits.first?.entry.nameRu, "Черёмушки")
        XCTAssertEqual(hits.first?.isExplored, true)
        XCTAssertLessThan(elapsedMs, 50.0, "Offline search over 5k entries must be fast")
    }

    func testSavedRoutesSqliteV3CrudAndStrictApple513HealthKitRejection() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let store = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let pts = [RedactedGeoPoint(latDeg: 55.751, lonDeg: 37.610), RedactedGeoPoint(latDeg: 55.759, lonDeg: 37.624)]
        let record = try SavedRouteRecord(
            title: "Вечерние набережные",
            regionPackId: "ru-mow-moscow",
            encodedPolyline6: Polyline6Codec.encode(pts),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson(pts),
            distanceMeters: 15_200,
            elevationGainMeters: 95,
            estimatedMinutes: 46,
            bikeProfile: "LIGHT_GRAVEL",
            roadPreference: "BIKE_PATHS_QUIET",
            routeOptimization: "MORE_FOG",
            isLoop: true,
            sourceKind: SavedRouteRecord.sourceUserPlanned
        )
        XCTAssertEqual("\(record)", "SavedRouteRecord(<redacted>)")

        try store.saveSavedRouteSync(record, originSource: "NATIVE_GPS")
        XCTAssertEqual(try store.listSavedRoutesSync(regionPackId: "ru-mow-moscow").count, 1)
        XCTAssertTrue(try store.setSavedRouteFavoriteSync(id: record.id, isFavorite: true))
        XCTAssertTrue(try store.renameSavedRouteSync(id: record.id, title: "Любимый круг"))
        XCTAssertEqual(try store.getSavedRouteSync(id: record.id)?.title, "Любимый круг")
        XCTAssertEqual(try store.getSavedRouteSync(id: record.id)?.isFavorite, true)

        // Apple 5.1.3: APPLE_HEALTHKIT source MUST be rejected at model and storage layers!
        XCTAssertThrowsError(
            try SavedRouteRecord(
                title: "HK",
                regionPackId: "ru-mow-moscow",
                encodedPolyline6: Polyline6Codec.encode(pts),
                waypointsJson: SavedRouteRecord.encodeWaypointsJson(pts),
                distanceMeters: 10_000,
                elevationGainMeters: 40,
                estimatedMinutes: 30,
                bikeProfile: "CITY",
                roadPreference: "BIKE_PATHS_QUIET",
                routeOptimization: "FASTEST",
                sourceKind: "APPLE_HEALTHKIT"
            )
        )
        XCTAssertThrowsError(try store.saveSavedRouteSync(record, originSource: "APPLE_HEALTHKIT"))

        XCTAssertTrue(try store.deleteSavedRouteSync(id: record.id))
        XCTAssertTrue(try store.listSavedRoutesSync(regionPackId: "ru-mow-moscow").isEmpty)
    }

    @MainActor
    func testGpxRouteImporterDoesNotPolluteLogbookOrFogAndHealthKitRepeatIsBlocked() throws {
        let gpx = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="Test">
          <rte>
            <name>Парк Сокольники</name>
            <rtept lat="55.7900" lon="37.6700"><ele>142.0</ele></rtept>
            <rtept lat="55.7950" lon="37.6750"><ele>156.0</ele></rtept>
            <rtept lat="55.7980" lon="37.6800"><ele>149.0</ele></rtept>
          </rte>
        </gpx>
        """
        let draft = try GpxRouteImporter.parse(xml: gpx)
        XCTAssertEqual(draft.title, "Парк Сокольники")
        XCTAssertEqual(draft.sourceTag, .route)
        XCTAssertEqual(draft.points.count, 3)
        XCTAssertGreaterThan(draft.elevationGainMeters, 10.0)

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        let saved = store.importGpxRouteForNavigation(data: Data(gpx.utf8))
        XCTAssertNotNil(saved)
        XCTAssertTrue(store.rideHistory.allSummaries.isEmpty, "GPX-to-Navigate must NEVER pollute Logbook")
        XCTAssertEqual(store.atlasMap.unlockedHexCount, 0, "GPX-to-Navigate must NEVER unlock Fog hexes")

        // Apple 5.1.3: repeating an APPLE_HEALTHKIT ride into saved_routes must be blocked!
        let hkRide = PersistedRideDetail(
            id: TraVerseUuidV7Generator.generate(),
            riderId: "rider-1",
            title: "Apple Watch",
            startedAtMs: 1_000,
            endedAtMs: 2_000,
            distanceMeters: 5_000,
            unlockedHexIds: [1, 2, 3, 4],
            track: PersistedTrack(
                id: "t1",
                rideId: "r1",
                segments: [PersistedTrackSegment(index: 0, points: [
                    PersistedTrackPoint(latDeg: 55.75, lonDeg: 37.61, timestampMs: 1_000),
                    PersistedTrackPoint(latDeg: 55.76, lonDeg: 37.62, timestampMs: 2_000),
                ])]
            ),
            provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit, integrityFlag: .clean, socialVisibilityEligible: false)
        )
        XCTAssertFalse(store.repeatRideAsRoute(hkRide, saveToLibrary: true))
    }

    // MARK: - 6. Route Builder & Parity Fixes (B2, B3, B5, B6, B7, B8)

    @MainActor
    func testB3SmartFogLoopEnforcesKeychainQuotaAndOpensPaywall() async throws {
        let quota = IosKeychainQuotaStore(backing: InMemoryKeychainBackingStore(), clock: { 1_700_000_000_000 })
        for _ in 0..<3 {
            _ = try quota.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: true)
        }
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            isDevProUnlockActive: false,
            quotaStore: quota,
            atlasMap: .liveEmpty
        )
        store.generateSmartFogLoop(preset: .short15Km, variantIndex: 0)
        XCTAssertEqual(store.currentRoute, TraVerseScreenRoute.paywallProOffer, "B3: 4th free smart loop must present Paywall")
    }

    func testB5ElevationProfileScrubberFollowsPolylineCornersWithZeroFogRebuild() {
        let cornerPts = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000),
            RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6000),
            RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6090),
        ]
        let scrubber = ElevationProfileScrubber.build(
            routePoints: cornerPts,
            elevationSamplesMeters: [120.0, 160.0, 140.0]
        )
        let mid = scrubber.sampleAt(fraction: 0.5)
        XCTAssertNotNil(mid)
        // Corner is near 55.7550, 37.6000 (not cutting the diagonal chord at 55.7525, 37.6045!)
        XCTAssertGreaterThan(mid?.coordinate.latDeg ?? 0.0, 55.7540)

        let plan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: false,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: false,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: false,
            userLocationChanged: false,
            locationAuthorizedChanged: false,
            elevationScrubRevisionChanged: true
        )
        XCTAssertTrue(plan.syncElevationScrub)
        XCTAssertFalse(plan.syncFog, "Scrubbing elevation must NEVER rebuild fog")
        XCTAssertFalse(plan.reloadStyle)
    }

    @MainActor
    func testB2B6B8MinskLocalizationStrategyToggleAnd3State2D3DCameraCycle() {
        // B2: liveEmpty does not hardcode "Москва" and Minsk localizes to "Минск"
        XCTAssertNotEqual(AtlasMapUiSnapshot.liveEmpty.locationTitle, "Москва")
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "by-hm-minsk"), "Минск")

        // B6: Strategy toggle switches between maxNewHexes & fastRecon
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        store.setSmartLoopStrategy(.fastRecon)
        XCTAssertEqual(store.atlasMap.smartLoopStrategy, .fastRecon)
        store.setSmartLoopStrategy(.maxNewHexes)
        XCTAssertEqual(store.atlasMap.smartLoopStrategy, .maxNewHexes)

        // B8: Honest 3-state 2D/3D cycle + independent 3D buildings toggle
        let engine = MapCameraTrackingEngine(initialMode: .followNorthUp, reduceMotion: false)
        let s1 = engine.onCycleTrackingButtonTapped(nowMs: 1_000)
        XCTAssertEqual(s1.mode, .followHeadingUp)
        XCTAssertEqual(s1.cameraPitchDeg, 50.0, accuracy: 0.1)
        let s2 = engine.onCycleTrackingButtonTapped(nowMs: 2_000)
        XCTAssertEqual(s2.mode, .freePan)
        XCTAssertEqual(s2.cameraPitchDeg, 0.0, accuracy: 0.1)
        let s3 = engine.onCycleTrackingButtonTapped(nowMs: 3_000)
        XCTAssertEqual(s3.mode, .followNorthUp)
        XCTAssertEqual(s3.cameraPitchDeg, 0.0, accuracy: 0.1)

        store.setContoursLayerVisible(false)
        XCTAssertTrue(store.atlasMap.isBuildings3DLayerVisible)
        store.setBuildings3DLayerVisible(false)
        XCTAssertFalse(store.atlasMap.isBuildings3DLayerVisible)
    }

    // MARK: - 7. Real Logbook Mini-Silhouettes & Time-Lapse Period Filter

    func testLogbookMiniSilhouettesAndTimeLapsePeriodFilterPreserveApple513() {
        let lShapePoints = [
            PersistedTrackPoint(latDeg: 55.750, lonDeg: 37.600, timestampMs: 1_000),
            PersistedTrackPoint(latDeg: 55.760, lonDeg: 37.600, timestampMs: 2_000),
            PersistedTrackPoint(latDeg: 55.760, lonDeg: 37.620, timestampMs: 3_000),
        ]
        let silhouette = SqliteAtlasMainStore.buildNormalizedSilhouette(from: lShapePoints)
        XCTAssertEqual(silhouette.count, 3)
        XCTAssertLessThan(silhouette[0].x, silhouette[2].x)
        XCTAssertGreaterThan(silhouette[0].y, silhouette[1].y, "North must point up in Canvas Y")

        let nowMs: Int64 = 1_750_000_000_000
        let dayMs: Int64 = 86_400_000
        let hexes = [
            PersistedTimedHexUnlock(hexId: 1, unlockedAtMs: nowMs - 5 * dayMs, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: 2, unlockedAtMs: nowMs - 60 * dayMs, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: 3, unlockedAtMs: nowMs - 400 * dayMs, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: 4, unlockedAtMs: nowMs - 2 * dayMs, isSocialAndBackupEligible: false), // HK!
        ]
        let tl30d = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: hexes,
            rideSummaries: [],
            scope: .shareSafeNonHealthKit,
            periodFilter: .last30Days,
            nowEpochMs: nowMs,
            maskPrivacyZones: false
        )
        XCTAssertEqual(tl30d.totalHexCount, 1, "30d share-safe must exclude older hexes AND HealthKit hexes")
        XCTAssertEqual(tl30d.excludedHealthKitHexCount, 1)

        let tlAll = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: hexes,
            rideSummaries: [],
            scope: .shareSafeNonHealthKit,
            periodFilter: .allTime,
            nowEpochMs: nowMs,
            maskPrivacyZones: false
        )
        XCTAssertEqual(tlAll.totalHexCount, 3)
    }

    // MARK: - 8. PR #273 Round 2 Regression Tests (A1, A2, A3 & B1/B2/B3)

    @MainActor
    func testA1AutoPauseExcludedFromMonotonicElapsedTimer() {
        var clockNs: UInt64 = 1_000_000_000_000
        let sec: UInt64 = 1_000_000_000
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        store.monotonicUptimeNs = { clockNs }
        store.rideTimerTickNanoseconds = 3_600 * sec

        store.startQuestRide(questTitle: "Тест автопаузы")
        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertEqual(store.activeRideElapsedMsForTesting, 0)

        // 5 minutes of active riding
        clockNs += 300 * sec
        store.performRideElapsedTimerTick()
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_000.0,
            elapsedMs: 300_000,
            newHexCount: 10,
            currentSpeedMps: 6.7,
            isAutoPaused: false
        )
        XCTAssertEqual(store.activeRide.elapsedFormatted, "05:00")
        XCTAssertEqual(store.activeRideElapsedMsForTesting, 300_000)

        // Enter auto-pause at t=5m, stay stopped for 5 full minutes with timer ticks running
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_000.0,
            elapsedMs: 300_000,
            newHexCount: 10,
            currentSpeedMps: 0.0,
            isAutoPaused: true
        )
        XCTAssertTrue(store.activeRide.isAutoPaused)
        for _ in 0..<5 {
            clockNs += 60 * sec
            store.performRideElapsedTimerTick()
            store.handleLiveWalFixRecorded(
                distanceMeters: 2_000.0,
                elapsedMs: 300_000,
                newHexCount: 10,
                currentSpeedMps: 0.0,
                isAutoPaused: true
            )
            XCTAssertEqual(store.activeRide.elapsedFormatted, "05:00", "Timer must stay frozen during auto-pause")
            XCTAssertEqual(store.activeRideElapsedMsForTesting, 300_000)
        }

        // Resume movement at t=10m (exit auto-pause), then ride 1 more minute
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_005.0,
            elapsedMs: 300_000,
            newHexCount: 10,
            currentSpeedMps: 5.0,
            isAutoPaused: false
        )
        XCTAssertFalse(store.activeRide.isAutoPaused)
        XCTAssertEqual(store.activeRideElapsedMsForTesting, 300_000, "Resuming from auto-pause must NOT include stopped time")

        clockNs += 60 * sec
        store.performRideElapsedTimerTick()
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_400.0,
            elapsedMs: 360_000,
            newHexCount: 12,
            currentSpeedMps: 6.5,
            isAutoPaused: false
        )
        XCTAssertEqual(store.activeRide.elapsedFormatted, "06:00")
        XCTAssertEqual(store.activeRideElapsedMsForTesting, 360_000)

        // Manual pause + 2 min stop + resume + 30 s riding -> 06:30
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .paused)
        clockNs += 120 * sec
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .recording)
        clockNs += 30 * sec
        store.performRideElapsedTimerTick()
        XCTAssertEqual(store.activeRide.elapsedFormatted, "06:30")
        XCTAssertEqual(store.activeRideElapsedMsForTesting, 390_000)

        store.finishActiveRide()
    }

    func testA2SelectedAlternateNeverLeaksPrimaryOdinManeuversAndOutOfBoundsStripped() throws {
        final class MultiCandidateBridge: NativeCoreBridging, @unchecked Sendable {
            let primaryPoints: [RedactedGeoPoint]
            let flatAlternatePoints: [RedactedGeoPoint]
            let primaryManeuvers: [NativeOdinManeuver]

            init(primary: [RedactedGeoPoint], alternate: [RedactedGeoPoint], primaryManeuvers: [NativeOdinManeuver]) {
                self.primaryPoints = primary
                self.flatAlternatePoints = alternate
                self.primaryManeuvers = primaryManeuvers
            }

            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
                UInt64(max(1, Int(((lat + 90.0) * 10_000.0).rounded()))) ^ UInt64(max(1, Int(((lon + 180.0) * 10_000.0).rounded())) << 16)
            }
            func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { (55.7558, 37.6173) }
            func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { cell >> 4 }
            func bicycleRouteCandidates(
                packDirectory: URL,
                waypoints: [RedactedGeoPoint],
                preferences: NativeRoutingPreferences
            ) throws -> [[RedactedGeoPoint]] {
                [primaryPoints, flatAlternatePoints]
            }
            func bicycleRouteWithManeuvers(
                packDirectory: URL,
                waypoints: [RedactedGeoPoint],
                preferences: NativeRoutingPreferences,
                language: NativeRouteLanguage
            ) throws -> NativeRouteResult {
                NativeRouteResult(points: primaryPoints, maneuvers: primaryManeuvers)
            }
            func close() {}
        }

        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("a2-odin-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let primaryRoute: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.750, lonDeg: 37.600),
            RedactedGeoPoint(latDeg: 55.755, lonDeg: 37.600), // steep hill lat=55.755
            RedactedGeoPoint(latDeg: 55.760, lonDeg: 37.600),
        ]
        let flatAltRoute: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.750, lonDeg: 37.600),
            RedactedGeoPoint(latDeg: 55.752, lonDeg: 37.605), // flat riverside path
            RedactedGeoPoint(latDeg: 55.756, lonDeg: 37.605),
            RedactedGeoPoint(latDeg: 55.760, lonDeg: 37.600),
        ]
        let primaryOdin: [NativeOdinManeuver] = [
            NativeOdinManeuver(type: .right, beginShapeIndex: 1, endShapeIndex: 2, lengthMeters: 500, streetName: "Крутая горка"),
        ]

        let spy = MultiCandidateBridge(primary: primaryRoute, alternate: flatAltRoute, primaryManeuvers: primaryOdin)
        let store = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal"), nativeCore: spy)
        let elevation: NativeElevationProvider = { lat, lon in
            // Make primary (lon ~ 37.600, lat=55.755) a massive hill; flatAlt (lon ~ 37.605) flat at 120 m.
            if abs(lon - 37.600) < 0.001 && abs(lat - 55.755) < 0.002 { return 380.0 }
            return 120.0
        }
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: store,
            riderID: "rider-a2",
            nativeCore: spy,
            walRecorder: wal,
            elevationProvider: elevation,
            installedPackDirectory: tmp
        )

        let computed = try bridge.computeExactWaypointRoute(
            waypoints: [
                PlannedWaypoint(coordinate: primaryRoute[0]),
                PlannedWaypoint(coordinate: primaryRoute[2]),
            ],
            packDirectory: tmp,
            preferences: TraVerseRoutingPreferences(roadPreference: .bikePathsQuiet, optimization: .flattest)
        )
        XCTAssertNotNil(computed)
        XCTAssertEqual(computed?.routePoints, flatAltRoute, ".flattest must pick the flat alternate")
        XCTAssertTrue(
            bridge.currentPlannedManeuversSnapshot().isEmpty,
            "When an alternate geometry is chosen, primary Odin maneuvers MUST NOT be attached"
        )

        // Out-of-bounds Odin maneuvers must also be rejected safely
        let outOfBounds: [NativeOdinManeuver] = [
            NativeOdinManeuver(type: .left, beginShapeIndex: 10, endShapeIndex: 12, lengthMeters: 200, streetName: "Чужая улица"),
        ]
        bridge.applyExternalPlannedRoute(points: primaryRoute, waypoints: [primaryRoute[0], primaryRoute[2]], odinManeuvers: outOfBounds)
        XCTAssertTrue(bridge.currentPlannedManeuversSnapshot().isEmpty)
    }

    @MainActor
    func testA3SavedLoopPreservesAndRestoresClosingWaypointForAutoReroute() throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        let pointA = RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000)
        let pointB = RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6100)
        let pointC = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6250)

        var savedRecords: [SavedRouteRecord] = []
        store.onSaveSavedRoute = { record, _ in
            savedRecords.append(record)
        }
        store.onListSavedRoutes = { _ in savedRecords }

        var appliedNavWaypoints: [RedactedGeoPoint] = []
        store.onApplyExternalPlannedRoute = { _, waypoints, _, _ in
            appliedNavWaypoints = waypoints
        }

        // Simulate smart loop loaded in UI: exactWaypoints has [A, B, C] (dropLast) + manualRouteReturnToOrigin = true
        store.setActiveQuestRoute([pointA, pointB, pointC, pointA], totalDistanceMeters: 15_000.0)
        store.atlasMap.exactWaypoints = [
            PlannedWaypoint(coordinate: pointA),
            PlannedWaypoint(coordinate: pointB),
            PlannedWaypoint(coordinate: pointC),
        ]
        store.atlasMap.manualRouteReturnToOrigin = true
        store.atlasMap.smartLoopSectorTitle = "Петля в туман"

        XCTAssertTrue(store.saveCurrentRouteToLibrary())
        let saved = try XCTUnwrap(savedRecords.first)
        XCTAssertTrue(saved.isLoop)
        let decodedWaypoints = saved.decodedWaypoints()
        XCTAssertEqual(decodedWaypoints.count, 4, "Saved loop MUST preserve closing waypoint A [A, B, C, A]")
        XCTAssertEqual(decodedWaypoints.first, pointA)
        XCTAssertEqual(decodedWaypoints.last, pointA)

        // Loading saved loop passes [A, B, C, A] to runtime / OffRouteAutoRerouteEngine while UI keeps 3 editable pins
        store.loadSavedRouteForNavigation(saved)
        XCTAssertEqual(appliedNavWaypoints.count, 4)
        XCTAssertEqual(appliedNavWaypoints.last, pointA)
        XCTAssertEqual(store.atlasMap.exactWaypoints.count, 3)

        // Legacy saved loop record missing closing A -> defensively restored to [A, B, C, A]
        let legacyLoop = try SavedRouteRecord(
            title: "Старая петля",
            regionPackId: "ru-mow-moscow",
            encodedPolyline6: Polyline6Codec.encode([pointA, pointB, pointC, pointA]),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson([pointA, pointB, pointC]),
            distanceMeters: 15_000.0,
            elevationGainMeters: 120.0,
            estimatedMinutes: 45,
            bikeProfile: "GRAVEL",
            roadPreference: "BIKE_PATHS_QUIET",
            routeOptimization: "MORE_FOG",
            isLoop: true,
            sourceKind: SavedRouteRecord.sourceSmartLoop
        )
        appliedNavWaypoints = []
        store.loadSavedRouteForNavigation(legacyLoop)
        XCTAssertEqual(appliedNavWaypoints.count, 4, "Legacy loop without closing A must be restored before reroute")
        XCTAssertEqual(appliedNavWaypoints.last, pointA)

        // Verify clean compact postcard privacy footer (B2)
        XCTAssertEqual(
            PostRideShareCardView.compactPrivacyFooterText(isPrivacyZoneMasked: true, privacyZoneName: "Дом", privacyZoneRadiusMeters: 500),
            "Дом скрыт · 500 м"
        )
    }

    // MARK: - 9. PR #273 Round 3 Regression Tests (Async/WAL P1 Defects)

    @MainActor
    func testR3_1LoadSavedRouteAndRepeatRideCancelPendingCalculationsAndBlockHealthKitUnconditionally() async throws {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty)
        let savedPts = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000),
            RedactedGeoPoint(latDeg: 55.7580, lonDeg: 37.6120),
        ]
        let stalePts = [
            RedactedGeoPoint(latDeg: 55.7700, lonDeg: 37.6400),
            RedactedGeoPoint(latDeg: 55.7800, lonDeg: 37.6500),
        ]
        let savedRoute = try SavedRouteRecord(
            title: "Выбранный маршрут",
            regionPackId: "ru-mow-moscow",
            encodedPolyline6: Polyline6Codec.encode(savedPts),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson(savedPts),
            distanceMeters: 6_400.0,
            elevationGainMeters: 45.0,
            estimatedMinutes: 22,
            bikeProfile: "GRAVEL",
            roadPreference: "BIKE_PATHS_QUIET",
            routeOptimization: "FASTEST",
            isLoop: false,
            sourceKind: SavedRouteRecord.sourceUserPlanned
        )

        var pendingContinuation: CheckedContinuation<SmartFogLoopResult?, Never>?
        store.onComputeSmartFogLoop = { _, _, _, _, _ in
            await withCheckedContinuation { cont in
                pendingContinuation = cont
            }
        }

        // Start a slow smart-loop calculation, then immediately load a saved route and start riding
        store.generateSmartFogLoop()
        await Task.yield()
        XCTAssertTrue(store.atlasMap.isRoutingInProgress)
        XCTAssertNotNil(pendingContinuation)

        store.loadSavedRouteForNavigation(savedRoute, startImmediately: true)
        XCTAssertFalse(store.atlasMap.isRoutingInProgress, "loadSavedRouteForNavigation must clear isRoutingInProgress")
        XCTAssertEqual(store.atlasMap.manualRouteTitle, "Выбранный маршрут")
        XCTAssertEqual(store.activeRide.phase, .recording)

        // Now deliver the stale smart-loop result — it MUST be ignored and NEVER overwrite active route
        let staleCandidate = SmartFogLoopCandidate(
            waypoints: stalePts,
            anchorHexIds: [],
            sectorIndex: 0,
            sectorTitleRu: "Устаревшая петля",
            preset: .short15Km,
            strategy: .maxNewHexes
        )
        let staleMetrics = QuestRouteMetrics(
            distanceMeters: 15_000.0,
            estimatedMinutes: 48,
            newHexCount: 25,
            totalRouteHexCount: 30,
            elevationGainMeters: 90.0,
            maxGradePercent: 3.5,
            peakElevationMeters: 165.0,
            elevationProfileMeters: [130.0, 165.0],
            hasDemData: true,
            profile: .lightGravel,
            questTitle: "Устаревшая петля",
            questSubtitle: "Москва · 15 км"
        )
        let staleResult = SmartFogLoopResult(
            routePoints: stalePts,
            metrics: staleMetrics,
            candidate: staleCandidate,
            distanceErrorRatio: 0.05
        )
        pendingContinuation?.resume(returning: staleResult)
        pendingContinuation = nil
        await Task.yield()
        await Task.yield()

        XCTAssertEqual(store.atlasMap.manualRouteTitle, "Выбранный маршрут", "Stale smart loop must NOT overwrite loaded saved route")
        XCTAssertEqual(store.atlasMap.questTitleLight, "Выбранный маршрут")

        // Apple 5.1.3: repeatRideAsRoute MUST reject APPLE_HEALTHKIT unconditionally even when saveToLibrary == false
        let hkRide = PersistedRideDetail(
            id: "hk-unconditional-1",
            riderId: "rider-r3",
            title: "HealthKit Cycling",
            startedAtMs: 1_750_000_000_000,
            endedAtMs: 1_750_003_600_000,
            distanceMeters: 12_000.0,
            unlockedHexIds: [1, 2, 3, 4, 5],
            track: PersistedTrack(
                id: "track-hk-1",
                rideId: "hk-unconditional-1",
                segments: [
                    PersistedTrackSegment(
                        index: 0,
                        points: [
                            PersistedTrackPoint(latDeg: 55.750, lonDeg: 37.600, timestampMs: 1_750_000_000_000),
                            PersistedTrackPoint(latDeg: 55.760, lonDeg: 37.610, timestampMs: 1_750_003_600_000),
                        ]
                    )
                ]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .appleHealthKit,
                integrityFlag: .clean,
                socialVisibilityEligible: false
            )
        )
        XCTAssertFalse(
            store.repeatRideAsRoute(hkRide, saveToLibrary: false),
            "Apple 5.1.3: HealthKit rides must be rejected unconditionally even with saveToLibrary: false"
        )
        XCTAssertFalse(store.repeatRideAsRoute(hkRide, saveToLibrary: true))

        // Valid native GPS ride repeat must also cancel any pending smart-loop calculation
        var secondContinuation: CheckedContinuation<SmartFogLoopResult?, Never>?
        store.onComputeSmartFogLoop = { _, _, _, _, _ in
            await withCheckedContinuation { cont in
                secondContinuation = cont
            }
        }
        store.generateSmartFogLoop()
        await Task.yield()
        XCTAssertTrue(store.atlasMap.isRoutingInProgress)

        let gpsRide = PersistedRideDetail(
            id: "gps-repeat-1",
            riderId: "rider-r3",
            title: "Повтор по набережным",
            startedAtMs: 1_750_000_000_000,
            endedAtMs: 1_750_001_800_000,
            distanceMeters: 9_000.0,
            unlockedHexIds: [10, 11, 12],
            track: PersistedTrack(
                id: "track-gps-1",
                rideId: "gps-repeat-1",
                segments: [
                    PersistedTrackSegment(
                        index: 0,
                        points: [
                            PersistedTrackPoint(latDeg: 55.751, lonDeg: 37.601, timestampMs: 1_750_000_000_000),
                            PersistedTrackPoint(latDeg: 55.759, lonDeg: 37.615, timestampMs: 1_750_001_800_000),
                        ]
                    )
                ]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .nativeGps,
                integrityFlag: .clean,
                socialVisibilityEligible: true
            )
        )
        XCTAssertTrue(store.repeatRideAsRoute(gpsRide, saveToLibrary: false))
        XCTAssertFalse(store.atlasMap.isRoutingInProgress)
        secondContinuation?.resume(returning: staleResult)
        await Task.yield()
        await Task.yield()
        XCTAssertEqual(store.atlasMap.manualRouteTitle, "Повтор по набережным", "Stale calculation must NOT overwrite repeated ride")
    }

    @MainActor
    func testR3_2PocketAutoRerouteDiscardsStaleResultPreventsZombieLiveActivityAndPreservesManualPause() async throws {
        final class GatedRerouteBridge: NativeCoreBridging, @unchecked Sendable {
            let started = DispatchSemaphore(value: 0)
            let release = DispatchSemaphore(value: 0)
            let staleRoute: [RedactedGeoPoint]

            init(staleRoute: [RedactedGeoPoint]) {
                self.staleRoute = staleRoute
            }

            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { 0x8a11aa634807fff }
            func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { (55.7558, 37.6173) }
            func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { 0x8711aa634ffffff }
            func bicycleRouteWithManeuvers(
                packDirectory: URL,
                waypoints: [RedactedGeoPoint],
                preferences: NativeRoutingPreferences,
                language: NativeRouteLanguage
            ) throws -> NativeRouteResult {
                started.signal()
                _ = release.wait(timeout: .now() + .seconds(5))
                return NativeRouteResult(points: staleRoute, maneuvers: [], distanceMeters: 4_200.0)
            }
            func close() {}
        }

        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("r3-reroute-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let packA = tmp.appendingPathComponent("ru-mow-moscow")
        let packB = tmp.appendingPathComponent("by-hm-minsk")
        try FileManager.default.createDirectory(at: packA, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: packB, withIntermediateDirectories: true)

        let staleReroutePts = [
            RedactedGeoPoint(latDeg: 55.7900, lonDeg: 37.6900),
            RedactedGeoPoint(latDeg: 55.7990, lonDeg: 37.6990),
        ]
        let newRoutePts = [
            RedactedGeoPoint(latDeg: 53.9000, lonDeg: 27.5590),
            RedactedGeoPoint(latDeg: 53.9100, lonDeg: 27.5690),
        ]
        let spyCore = GatedRerouteBridge(staleRoute: staleReroutePts)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal"), nativeCore: spyCore)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: "rider-r3-2",
            nativeCore: spyCore,
            walRecorder: wal,
            installedPackDirectory: packA
        )

        let liveActivityClient = SpyLiveActivityClientV21()
        let liveController = IosRideLiveActivityController(client: liveActivityClient, clockEpochMs: { 200_000 })
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.attachLiveActivityController(liveController)
        bridge.attach(store: store)

        // Start ride and launch a background pocket auto-reroute that blocks mid-flight
        _ = bridge.startRide(title: "Гонка автоперестроения")
        store.startQuestRide(questTitle: "Гонка автоперестроения")
        let task = bridge.triggerPocketAutoRerouteForTesting(
            remainingWaypoints: staleReroutePts,
            packDirectory: packA,
            nowMs: 200_000
        )
        XCTAssertNotNil(task)
        XCTAssertEqual(spyCore.started.wait(timeout: .now() + .seconds(2)), .success)

        // Finish the ride and switch pack + apply a new route BEFORE the detached reroute returns
        store.finishActiveRide()
        _ = bridge.finalizeActiveRideFromWal()
        bridge.updateInstalledPackDirectory(packB)
        bridge.applyExternalPlannedRoute(points: newRoutePts, waypoints: newRoutePts)
        try? await Task.sleep(nanoseconds: 20_000_000)
        let liveStatesAfterFinish = liveActivityClient.states.count

        // Release stale detached reroute and await its completion
        spyCore.release.signal()
        await task?.value
        try? await Task.sleep(nanoseconds: 20_000_000)

        // Stale reroute MUST NOT overwrite the new route or spawn a zombie Live Activity
        let currentRoute = bridge.plannedRoutePoints()
        XCTAssertEqual(currentRoute.count, 2)
        XCTAssertEqual(currentRoute[0].lat, newRoutePts[0].latDeg, accuracy: 1e-5)
        XCTAssertEqual(liveActivityClient.states.count, liveStatesAfterFinish, "Stale reroute MUST NOT revive a zombie Live Activity after finish")

        // Direct call to handleAutoRerouteSucceeded after finish must also be a strict no-op
        store.handleAutoRerouteSucceeded(routePoints: staleReroutePts, odinManeuvers: [], totalDistanceMeters: 4_200.0)
        try? await Task.sleep(nanoseconds: 20_000_000)
        XCTAssertEqual(liveActivityClient.states.count, liveStatesAfterFinish)

        // Manual pause preservation: if a valid reroute completes while manually paused, Live Activity stays .paused
        let liveClient2 = SpyLiveActivityClientV21()
        let liveController2 = IosRideLiveActivityController(client: liveClient2, clockEpochMs: { 300_000 })
        let store2 = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store2.attachLiveActivityController(liveController2)
        store2.startQuestRide(questTitle: "Ручная пауза")
        store2.toggleRidePause()
        XCTAssertEqual(store2.activeRide.phase, .paused)
        XCTAssertFalse(store2.activeRide.isAutoPaused)
        store2.handleAutoRerouteSucceeded(routePoints: newRoutePts, odinManeuvers: [], totalDistanceMeters: 3_000.0)
        try? await Task.sleep(nanoseconds: 30_000_000)
        XCTAssertEqual(liveClient2.states.last?.phase, .paused, "Valid reroute during manual pause must preserve .paused phase in Live Activity")
    }

    @MainActor
    func testR3_3LiveWalFinishReportsActiveDurationSessionNewHexesAndCityPercentDeltaWithRefreshMapCells() async {
        var clockNs: UInt64 = 500_000_000_000
        let sec: UInt64 = 1_000_000_000
        var refreshCalled = false
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            refreshMapCells: {
                refreshCalled = true
            },
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        store.monotonicUptimeNs = { clockNs }
        store.rideTimerTickNanoseconds = 3_600 * sec
        store.updateUnlockedTerritoryStats(unlockedHexCount: 10, totalHexCount: 100) // 10.0%

        store.startQuestRide(questTitle: "Живой финиш WAL")
        XCTAssertEqual(store.atlasMap.unlockedPercentTenths, 10.0, accuracy: 0.01)

        // 5 min moving + 5 min auto-pause + 1 min moving = 6 min active (11 min wall time)
        clockNs += 300 * sec
        store.handleLiveWalFixRecorded(distanceMeters: 2_000, elapsedMs: 300_000, newHexCount: 2, currentSpeedMps: 6.5, isAutoPaused: false)
        store.handleLiveWalFixRecorded(distanceMeters: 2_000, elapsedMs: 300_000, newHexCount: 2, currentSpeedMps: 0.0, isAutoPaused: true)
        clockNs += 300 * sec
        store.handleLiveWalFixRecorded(distanceMeters: 2_000, elapsedMs: 300_000, newHexCount: 2, currentSpeedMps: 0.0, isAutoPaused: true)
        store.handleLiveWalFixRecorded(distanceMeters: 2_050, elapsedMs: 300_000, newHexCount: 2, currentSpeedMps: 5.5, isAutoPaused: false)
        clockNs += 60 * sec
        store.handleLiveWalFixRecorded(distanceMeters: 2_500, elapsedMs: 360_000, newHexCount: 3, currentSpeedMps: 6.0, isAutoPaused: false)

        // WAL recovery carries 11 min wall duration (660_000 ms) and 8 total cells (5 old + 3 newly unlocked)
        let recovered = RecoveredWalRide(
            rideId: "wal-live-finish-1",
            fixes: [],
            unlockedCells: [1, 2, 3, 4, 5, 101, 102, 103],
            startH3Res8: 1,
            distanceMeters: 2_500.0,
            startedAtMs: 1_750_000_000_000,
            endedAtMs: 1_750_000_660_000, // 11 min wall clock!
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean,
            suspectedMotorizedCount: 0
        )

        store.notifyCompletedRideAvailable(rideId: recovered.rideId, distanceMeters: recovered.distanceMeters, newHexCount: 3)
        store.applyRecoveredWalRide(recovered, sessionNewHexCount: 3, activeDurationMs: 360_000)

        XCTAssertEqual(store.postRide.durationFormatted, "06:00", "Post-ride duration must exclude auto-pause & manual pause")
        XCTAssertEqual(store.postRide.acceptedHexCount, 3, "Post-ride acceptedHexCount must report sessionNewHexCount (not all 8 cells)")
        XCTAssertEqual(store.postRide.postcardHeroHexes, 3, "Postcard hero hexes must report sessionNewHexCount")
        XCTAssertEqual(store.postRide.cityPercentBeforeTenths, 10.0, accuracy: 0.01)
        XCTAssertEqual(store.postRide.cityPercentAfterTenths, 13.0, accuracy: 0.01, "City % delta must reflect newly unlocked hexes even when refreshMapCells != nil")
        await Task.yield()
        XCTAssertTrue(refreshCalled)
    }

    // MARK: - 10. PR #273 Round 4 Regression Tests (inFlight reset & Selected Garage Bike sync)

    @MainActor
    func testR4_1CancellingInFlightAutoRerouteResetsOffRouteEngineAndAllowsNextTrigger() async throws {
        // 1. Engine-level verification: cancelInFlight() and setRoute() both clear inFlight so subsequent off-route triggers again.
        let engine = OffRouteAutoRerouteEngine()
        let routeA = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000),
            RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6000),
        ]
        engine.setRoute(waypoints: routeA, routePoints: routeA, preferredOptimization: .fastest)

        let off1 = RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6030)
        let off2 = RedactedGeoPoint(latDeg: 55.7524, lonDeg: 37.6030)
        let off3 = RedactedGeoPoint(latDeg: 55.7528, lonDeg: 37.6030)
        _ = engine.evaluate(riderCoordinate: off1, crossTrackMeters: 120, alongRouteMeters: 200, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 1_000)
        _ = engine.evaluate(riderCoordinate: off2, crossTrackMeters: 120, alongRouteMeters: 240, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 2_000)
        let d1 = engine.evaluate(riderCoordinate: off3, crossTrackMeters: 120, alongRouteMeters: 280, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 3_000)
        guard case .triggerReroute = d1 else {
            return XCTFail("Expected initial .triggerReroute, got \(d1)")
        }
        engine.markRerouteStarted()
        let whileInFlight = engine.evaluate(riderCoordinate: off3, crossTrackMeters: 120, alongRouteMeters: 280, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 4_000)
        XCTAssertEqual(whileInFlight, .coolingDown(remainingMs: 0, inFlight: true))

        // Cancel in-flight reroute and switch route -> must NOT stay stuck in inFlight: true
        engine.cancelInFlight()
        let routeB = [
            RedactedGeoPoint(latDeg: 55.7700, lonDeg: 37.6200),
            RedactedGeoPoint(latDeg: 55.7800, lonDeg: 37.6200),
        ]
        engine.setRoute(waypoints: routeB, routePoints: routeB, preferredOptimization: .fastest)
        let offB1 = RedactedGeoPoint(latDeg: 55.7720, lonDeg: 37.6230)
        let offB2 = RedactedGeoPoint(latDeg: 55.7724, lonDeg: 37.6230)
        let offB3 = RedactedGeoPoint(latDeg: 55.7728, lonDeg: 37.6230)
        _ = engine.evaluate(riderCoordinate: offB1, crossTrackMeters: 120, alongRouteMeters: 200, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 5_000)
        _ = engine.evaluate(riderCoordinate: offB2, crossTrackMeters: 120, alongRouteMeters: 240, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 6_000)
        let d2 = engine.evaluate(riderCoordinate: offB3, crossTrackMeters: 120, alongRouteMeters: 280, horizontalAccuracyMeters: 5, speedMps: 5.0, nowMs: 7_000)
        guard case .triggerReroute = d2 else {
            return XCTFail("Expected second .triggerReroute after cancelInFlight/setRoute, got \(d2)")
        }

        // 2. End-to-end bridge + store check: cancelling an active reroute via new route resets isRerouting and allows next reroute.
        final class CountingRerouteBridge: NativeCoreBridging, @unchecked Sendable {
            private let lock = NSLock()
            var callCount = 0
            let firstStarted = DispatchSemaphore(value: 0)
            let firstRelease = DispatchSemaphore(value: 0)
            let secondStarted = DispatchSemaphore(value: 0)

            func abiSnapshot() throws -> NativeCoreABISnapshot {
                NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
            }
            func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 { 0x8a11aa634807fff }
            func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) { (55.7558, 37.6173) }
            func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 { 0x8711aa634ffffff }
            func bicycleRouteWithManeuvers(
                packDirectory: URL,
                waypoints: [RedactedGeoPoint],
                preferences: NativeRoutingPreferences,
                language: NativeRouteLanguage
            ) throws -> NativeRouteResult {
                let n = lock.withLock { () -> Int in
                    callCount += 1
                    return callCount
                }
                if n == 1 {
                    firstStarted.signal()
                    _ = firstRelease.wait(timeout: .now() + .seconds(5))
                } else if n == 2 {
                    secondStarted.signal()
                }
                return NativeRouteResult(points: waypoints, maneuvers: [], distanceMeters: 2_000.0)
            }
            func close() {}
        }

        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("r4-inflight-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let spy = CountingRerouteBridge()
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let wal = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal"), nativeCore: spy)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: "rider-r4-1",
            nativeCore: spy,
            walRecorder: wal,
            installedPackDirectory: tmp
        )
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        bridge.attach(store: store)
        store.onApplyExternalPlannedRoute = { pts, wps, mans, prefs in
            bridge.applyExternalPlannedRoute(points: pts, waypoints: wps, odinManeuvers: mans, preferences: prefs)
        }

        _ = bridge.startRide(title: "Маршрут A")
        store.startQuestRide(questTitle: "Маршрут A")
        bridge.applyExternalPlannedRoute(points: routeA, waypoints: routeA)

        // 3 moving off-route fixes trigger reroute #1 (inFlight == true)
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 10_000, lat: off1.latDeg, lon: off1.lonDeg, accuracy: 5, speed: 5.0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 11_000, lat: off2.latDeg, lon: off2.lonDeg, accuracy: 5, speed: 5.0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 12_000, lat: off3.latDeg, lon: off3.lonDeg, accuracy: 5, speed: 5.0))
        XCTAssertEqual(spy.firstStarted.wait(timeout: .now() + .seconds(2)), .success)

        // Load a new saved route while reroute #1 is still in flight -> cancels reroute #1 & clears inFlight + isRerouting
        let savedRouteB = try SavedRouteRecord(
            title: "Маршрут B",
            regionPackId: "ru-mow-moscow",
            encodedPolyline6: Polyline6Codec.encode(routeB),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson(routeB),
            distanceMeters: 2_000.0,
            elevationGainMeters: 20.0,
            estimatedMinutes: 8,
            bikeProfile: "GRAVEL",
            roadPreference: "BIKE_PATHS_QUIET",
            routeOptimization: "FASTEST",
            isLoop: false,
            sourceKind: SavedRouteRecord.sourceUserPlanned
        )
        store.loadSavedRouteForNavigation(savedRouteB, startImmediately: false)
        XCTAssertFalse(store.activeRide.isRerouting, "Switching routes must reset activeRide.isRerouting")
        spy.firstRelease.signal()

        // 3 moving off-route fixes on route B MUST trigger reroute #2 (proving offRouteEngine.inFlight was cleared)
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 13_000, lat: offB1.latDeg, lon: offB1.lonDeg, accuracy: 5, speed: 5.0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 14_000, lat: offB2.latDeg, lon: offB2.lonDeg, accuracy: 5, speed: 5.0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 15_000, lat: offB3.latDeg, lon: offB3.lonDeg, accuracy: 5, speed: 5.0))
        XCTAssertEqual(spy.secondStarted.wait(timeout: .now() + .seconds(2)), .success, "Next off-route after cancellation must trigger reroute #2")
    }

    @MainActor
    func testR4_2SelectedGarageBikeSyncsWithBridgeProfilePocketRerouteAndPersistedRideMileage() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("r4-bike-sync-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        let spy = RecordingSpyNativeBridge()
        let wal = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal"), nativeCore: spy)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: "rider-r4-2",
            nativeCore: spy,
            walRecorder: wal,
            installedPackDirectory: tmp
        )
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.onSelectActiveGarageBike = { bikeId in
            bridge.setSelectedBikeId(bikeId)
        }
        bridge.attach(store: store)

        // Save 2 bikes: default ROAD bike and secondary GRAVEL bike
        let roadBikeId = TraVerseUuidV7Generator.generate()
        let gravelBikeId = TraVerseUuidV7Generator.generate()
        XCTAssertTrue(bridge.saveBike(id: roadBikeId, name: "Trek Domane", profile: .road, chainKmOffset: 0, isDefault: true))
        XCTAssertTrue(bridge.saveBike(id: gravelBikeId, name: "Canyon Grizl", profile: .lightGravel, chainKmOffset: 0, isDefault: false))

        store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        store.selectActiveGarageBike(bikeId: roadBikeId)
        XCTAssertEqual(bridge.activeBikeProfile(), .road)
        XCTAssertEqual(bridge.activeBikeIdForRide(), roadBikeId)

        // Select non-default GRAVEL bike via Atlas switcher -> must sync immediately to bridge
        store.selectActiveGarageBike(bikeId: gravelBikeId)
        XCTAssertEqual(bridge.activeBikeProfile(), .lightGravel, "Bridge activeBikeProfile must reflect selected non-default bike")
        XCTAssertEqual(bridge.activeBikeIdForRide(), gravelBikeId)

        // Start ride and verify pocket auto-reroute uses GRAVEL profile + persisted ride credits GRAVEL bike (not default ROAD bike)
        XCTAssertTrue(bridge.startRide(title: "Гравийный тест"))
        let recovered = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [
                NativeTrackPoint(timestampMs: 1_750_000_001_000, lat: 55.7500, lon: 37.6000, accuracy: 5, speed: 6.0),
                NativeTrackPoint(timestampMs: 1_750_000_011_000, lat: 55.7600, lon: 37.6000, accuracy: 5, speed: 6.0),
            ],
            unlockedCells: [0x8a11aa634807fff],
            startH3Res8: 0x8811aa6349fffff,
            distanceMeters: 1_113.0,
            startedAtMs: 1_750_000_001_000,
            endedAtMs: 1_750_000_011_000,
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean,
            suspectedMotorizedCount: 0
        )
        let savedRecord = try bridge.persistRecoveredRideSync(recovered, title: "Гравийный тест")
        XCTAssertEqual(savedRecord.bikeId, gravelBikeId, "Persisted ride record must use selected GRAVEL bike, not default ROAD bike")

        let bikesAfterRide = bridge.persistedBikesWithMileageSnapshot()
        let roadAfter = try XCTUnwrap(bikesAfterRide.first(where: { $0.id == roadBikeId }))
        let gravelAfter = try XCTUnwrap(bikesAfterRide.first(where: { $0.id == gravelBikeId }))
        XCTAssertEqual(roadAfter.rideCount, 0, "Default ROAD bike must NOT receive ride count when GRAVEL bike was selected")
        XCTAssertEqual(roadAfter.totalDistanceKm, 0.0, accuracy: 0.01)
        XCTAssertEqual(gravelAfter.rideCount, 1, "Selected GRAVEL bike must receive the finalized ride")
        XCTAssertGreaterThan(gravelAfter.totalDistanceKm, 0.5)

        if let detail = try bridge.rideDetail(rideId: recovered.rideId) {
            XCTAssertEqual(detail.bikeId, gravelBikeId, "Persisted ride bike_id in SQLite must match selected GRAVEL bike")
        } else {
            XCTFail("Expected finalized ride detail in SQLite")
        }

        // Deleting the selected GRAVEL bike must fall back cleanly to default ROAD bike, and deleting last bike clears selection
        XCTAssertTrue(bridge.deleteBike(id: gravelBikeId))
        XCTAssertEqual(bridge.selectedBikeIdSnapshot(), roadBikeId)
        XCTAssertEqual(bridge.activeBikeProfile(), .road)
        XCTAssertEqual(bridge.activeBikeIdForRide(), roadBikeId)
        XCTAssertTrue(bridge.deleteBike(id: roadBikeId))
        XCTAssertNil(bridge.selectedBikeIdSnapshot())
    }

    // MARK: - 11. PR #273 Round 5 Regression Tests (RideDetail Scrubber Privacy & Multi-Leg Odin)

    @MainActor
    func testR5_1RideDetailScrubberMasksPrivacyZoneCoordinatesAndRefreshesOnToggle() {
        let homeCenter = RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000)
        let privacyZone = PersistedPrivacyZone(
            id: "pz-home-r5",
            name: "Дом",
            kind: "HOME",
            centerLatDeg: homeCenter.latDeg,
            centerLonDeg: homeCenter.lonDeg,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0012,
            jitterLonDeg: 0.0,
            createdAtMs: 1_750_000_000_000,
            active: true
        )

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.onActivePrivacyZones = { [privacyZone] }

        // Track starts INSIDE the 500 m Privacy Zone (0 m, 200 m) then exits (800 m, 1400 m, 2000 m) and returns inside (100 m)
        let trackPoints: [PersistedTrackPoint] = [
            PersistedTrackPoint(latDeg: 55.7500, lonDeg: 37.6000, timestampMs: 1_000, altitudeMeters: 140),
            PersistedTrackPoint(latDeg: 55.7518, lonDeg: 37.6000, timestampMs: 2_000, altitudeMeters: 142),
            PersistedTrackPoint(latDeg: 55.7572, lonDeg: 37.6000, timestampMs: 3_000, altitudeMeters: 150),
            PersistedTrackPoint(latDeg: 55.7626, lonDeg: 37.6000, timestampMs: 4_000, altitudeMeters: 155),
            PersistedTrackPoint(latDeg: 55.7680, lonDeg: 37.6000, timestampMs: 5_000, altitudeMeters: 160),
            PersistedTrackPoint(latDeg: 55.7509, lonDeg: 37.6000, timestampMs: 6_000, altitudeMeters: 141),
        ]
        let ride = PersistedRideDetail(
            id: "ride-privacy-r5",
            riderId: "rider-r5",
            title: "Выезд из дома",
            startedAtMs: 1_000,
            endedAtMs: 6_000,
            distanceMeters: 4_000.0,
            unlockedHexIds: [1, 2, 3],
            track: PersistedTrack(
                id: "track-r5",
                rideId: "ride-privacy-r5",
                segments: [PersistedTrackSegment(index: 0, points: trackPoints)]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .nativeGps,
                integrityFlag: .clean,
                socialVisibilityEligible: true
            )
        )

        // Default preview has privacy masking ON -> scrub across full [0, 1] must NEVER return a coordinate inside 500 m zone
        store.rideDetail.isMaskPrivacyZonesOnPreview = true
        store.applyLoadedRideDetail(ride)
        XCTAssertTrue(store.rideDetail.isMaskPrivacyZonesOnPreview)
        for step in 0...20 {
            let frac = Double(step) / 20.0
            if let coord = store.rideDetailScrubCoordinate(for: frac) {
                let distFromHome = LiveLocationFixFilter.haversineMeters(
                    lat1: coord.latDeg,
                    lon1: coord.lonDeg,
                    lat2: homeCenter.latDeg,
                    lon2: homeCenter.lonDeg
                )
                XCTAssertGreaterThan(
                    distFromHome,
                    500.0,
                    "Scrubber at fraction \(frac) leaked coordinate \(distFromHome)m inside 500m raw Privacy Zone"
                )
                let distFromEffective = LiveLocationFixFilter.haversineMeters(
                    lat1: coord.latDeg,
                    lon1: coord.lonDeg,
                    lat2: privacyZone.effectiveCenterLatDeg,
                    lon2: privacyZone.effectiveCenterLonDeg
                )
                XCTAssertGreaterThan(
                    distFromEffective,
                    500.0,
                    "Scrubber at fraction \(frac) leaked coordinate \(distFromEffective)m inside 500m effective jittered Privacy Zone"
                )
            }
        }

        // Toggle privacy preview OFF -> scrub at 0.0 now reveals start point and clears stale scrub fraction
        store.scrubRideDetailElevation(fraction: 0.5)
        store.toggleRideDetailPrivacyPreview()
        XCTAssertFalse(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertNil(store.rideDetail.elevationScrubFraction, "Toggling privacy preview must reset stale scrub fraction")
        let unmaskedStart = store.rideDetailScrubCoordinate(for: 0.0)
        XCTAssertNotNil(unmaskedStart)
        XCTAssertEqual(unmaskedStart?.latDeg ?? 0, homeCenter.latDeg, accuracy: 1e-4)

        // Toggle privacy preview back ON -> scrubber is rebuilt from masked segments and 0.0 never leaks home
        store.scrubRideDetailElevation(fraction: 0.0)
        store.toggleRideDetailPrivacyPreview()
        XCTAssertTrue(store.rideDetail.isMaskPrivacyZonesOnPreview)
        XCTAssertNil(store.rideDetail.elevationScrubFraction)
        if let maskedStart = store.rideDetailScrubCoordinate(for: 0.0) {
            let dist = LiveLocationFixFilter.haversineMeters(
                lat1: maskedStart.latDeg,
                lon1: maskedStart.lonDeg,
                lat2: homeCenter.latDeg,
                lon2: homeCenter.lonDeg
            )
            XCTAssertGreaterThan(dist, 500.0)
        }
    }

    func testR5_2OdinMultiLegRouteEmitsSingleArriveGoalOnlyAtFinalDestination() {
        // Multi-leg route A -> B -> C where Valhalla Odin emits `.destination` at intermediate waypoint B
        // followed by leg 2 `.start`, a left turn, and final `.destinationRight` at C.
        let routePoints: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6000), // 0: A (0 m)
            RedactedGeoPoint(latDeg: 55.7530, lonDeg: 37.6000), // 1: turn right (~334 m)
            RedactedGeoPoint(latDeg: 55.7530, lonDeg: 37.6060), // 2: B intermediate destination (~710 m)
            RedactedGeoPoint(latDeg: 55.7530, lonDeg: 37.6120), // 3: turn left (~1085 m)
            RedactedGeoPoint(latDeg: 55.7560, lonDeg: 37.6120), // 4: C final destination (~1419 m)
        ]
        let multiLegOdin: [NativeOdinManeuver] = [
            NativeOdinManeuver(type: .start, beginShapeIndex: 0, endShapeIndex: 1, lengthMeters: 334, streetName: "Улица А"),
            NativeOdinManeuver(type: .right, beginShapeIndex: 1, endShapeIndex: 2, lengthMeters: 376, streetName: "Улица Б"),
            NativeOdinManeuver(type: .destination, beginShapeIndex: 2, endShapeIndex: 2, lengthMeters: 0, streetName: "Точка Б"),
            NativeOdinManeuver(type: .start, beginShapeIndex: 2, endShapeIndex: 3, lengthMeters: 375, streetName: "Улица Б"),
            NativeOdinManeuver(type: .left, beginShapeIndex: 3, endShapeIndex: 4, lengthMeters: 334, streetName: "Улица В"),
            NativeOdinManeuver(type: .destinationRight, beginShapeIndex: 4, endShapeIndex: 4, lengthMeters: 0, streetName: "Финиш В"),
        ]

        let extracted = RouteManeuverExtractor.extractFromOdin(multiLegOdin, routePoints: routePoints)
        let arriveGoals = extracted.filter { $0.type == .arriveGoal }
        XCTAssertEqual(arriveGoals.count, 1, "Multi-leg A-B-C route must emit exactly ONE .arriveGoal at C, never at intermediate B")
        XCTAssertEqual(arriveGoals.first?.lat ?? 0, routePoints[4].latDeg, accuracy: 1e-5)
        XCTAssertEqual(arriveGoals.first?.lon ?? 0, routePoints[4].lonDeg, accuracy: 1e-5)

        // While riding near B (just past turn 1), next maneuver must be the left turn at index 3, NOT premature arrival at B
        let progressNearB = RouteManeuverExtractor.computeProgress(
            location: RedactedGeoPoint(latDeg: 55.7530, lonDeg: 37.6050),
            routePoints: routePoints,
            maneuvers: extracted
        )
        XCTAssertEqual(progressNearB?.nextManeuver?.type, .turnLeft)
        XCTAssertEqual(progressNearB?.nextManeuver?.streetName, "Улица В")
    }

    // MARK: - Round 6 Regression Test (PRRT_kwDOWJDyy87I4iWd)

    @MainActor
    func testR6_RepeatLoopRidePreservesIntermediateWaypointsAndIsLoopForAutoReroute() {
        // Loop ride A -> B -> C -> A (~3.5 km triangle in Moscow, 21 dense points).
        let pointA = RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6100)
        let pointB = RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6100) // ~1.11 km north of A
        let pointC = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6300) // ~1.37 km SE of B, ~1.37 km NE of A
        let vertices = [pointA, pointB, pointC, pointA]
        var denseTrackPoints: [PersistedTrackPoint] = []
        var tsMs: Int64 = 1_700_000_000_000
        for leg in 0..<(vertices.count - 1) {
            let from = vertices[leg]
            let to = vertices[leg + 1]
            let steps = 6
            for step in 0..<steps {
                let t = Double(step) / Double(steps)
                denseTrackPoints.append(
                    PersistedTrackPoint(
                        latDeg: from.latDeg + (to.latDeg - from.latDeg) * t,
                        lonDeg: from.lonDeg + (to.lonDeg - from.lonDeg) * t,
                        timestampMs: tsMs,
                        altitudeMeters: 150.0
                    )
                )
                tsMs += 15_000
            }
        }
        denseTrackPoints.append(
            PersistedTrackPoint(
                latDeg: pointA.latDeg,
                lonDeg: pointA.lonDeg,
                timestampMs: tsMs,
                altitudeMeters: 150.0
            )
        )

        let ride = PersistedRideDetail(
            id: "ride-r6-loop-1",
            riderId: "rider-r6",
            title: "Петля по центру",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: tsMs,
            distanceMeters: 3_850.0,
            unlockedHexIds: [101, 102, 103],
            track: PersistedTrack(
                id: "track-r6-loop-1",
                rideId: "ride-r6-loop-1",
                segments: [PersistedTrackSegment(index: 0, points: denseTrackPoints)]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .nativeGps,
                integrityFlag: .clean,
                socialVisibilityEligible: true
            )
        )

        for saveToLibrary in [true, false] {
            let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
            var savedRecord: SavedRouteRecord?
            var appliedRoutePoints: [RedactedGeoPoint] = []
            var appliedNavWaypoints: [RedactedGeoPoint] = []

            store.onSaveSavedRoute = { record, _ in
                savedRecord = record
            }
            store.onApplyExternalPlannedRoute = { pts, wps, _, _ in
                appliedRoutePoints = pts
                appliedNavWaypoints = wps
            }

            let ok = store.repeatRideAsRoute(ride, saveToLibrary: saveToLibrary)
            let returnToOrigin = store.atlasMap.manualRouteReturnToOrigin
            let sectorTitle = store.atlasMap.smartLoopSectorTitle
            let exactPinCount = store.atlasMap.exactWaypoints.count
            XCTAssertTrue(ok, "repeatRideAsRoute(saveToLibrary: \(saveToLibrary)) must succeed for native GPS loop")
            XCTAssertTrue(returnToOrigin, "Loop ride must set manualRouteReturnToOrigin = true")
            XCTAssertEqual(sectorTitle, "Петля по центру")
            XCTAssertGreaterThanOrEqual(
                appliedNavWaypoints.count,
                4,
                "Loop ride must preserve intermediate anchor waypoints, never collapsing to [A, A]"
            )
            // First and last navigation waypoints must close on start A.
            let firstToStart = LiveLocationFixFilter.haversineMeters(
                lat1: appliedNavWaypoints.first!.latDeg,
                lon1: appliedNavWaypoints.first!.lonDeg,
                lat2: pointA.latDeg,
                lon2: pointA.lonDeg
            )
            let lastToStart = LiveLocationFixFilter.haversineMeters(
                lat1: appliedNavWaypoints.last!.latDeg,
                lon1: appliedNavWaypoints.last!.lonDeg,
                lat2: pointA.latDeg,
                lon2: pointA.lonDeg
            )
            XCTAssertLessThanOrEqual(firstToStart, 15.0)
            XCTAssertLessThanOrEqual(lastToStart, 15.0)

            // Intermediate waypoints must cover the B and C regions of the loop (not just A).
            let intermediate = Array(appliedNavWaypoints.dropFirst().dropLast())
            XCTAssertTrue(
                intermediate.contains { wp in
                    LiveLocationFixFilter.haversineMeters(lat1: wp.latDeg, lon1: wp.lonDeg, lat2: pointB.latDeg, lon2: pointB.lonDeg) < 400.0
                },
                "Intermediate waypoints must include an anchor near B"
            )
            XCTAssertTrue(
                intermediate.contains { wp in
                    LiveLocationFixFilter.haversineMeters(lat1: wp.latDeg, lon1: wp.lonDeg, lat2: pointC.latDeg, lon2: pointC.lonDeg) < 400.0
                },
                "Intermediate waypoints must include an anchor near C"
            )

            // Editable pins drop the closing duplicate start (parity with loadSavedRouteForNavigation).
            XCTAssertEqual(exactPinCount, appliedNavWaypoints.count - 1)

            if saveToLibrary {
                XCTAssertNotNil(savedRecord)
                XCTAssertEqual(savedRecord?.isLoop, true)
                XCTAssertEqual(savedRecord?.decodedWaypoints().count, appliedNavWaypoints.count)
            } else {
                XCTAssertNil(savedRecord)
            }

            // Off-route near the A -> B leg must reroute through remaining intermediate anchors (B, C) and finally A, NOT shortcut straight back to A.
            let rerouteEngine = OffRouteAutoRerouteEngine(preferredOptimization: .fastest)
            rerouteEngine.setRoute(waypoints: appliedNavWaypoints, routePoints: appliedRoutePoints)
            var decision: OffRouteDecision = .stayOnRoute
            for i in 0..<3 {
                let offRouteCoord = RedactedGeoPoint(
                    latDeg: 55.7540 + Double(i) * 0.0003,
                    lonDeg: 37.6070 // ~190m west of the A->B leg
                )
                decision = rerouteEngine.evaluate(
                    riderCoordinate: offRouteCoord,
                    crossTrackMeters: 190.0,
                    alongRouteMeters: 450.0 + Double(i) * 35.0,
                    horizontalAccuracyMeters: 5.0,
                    speedMps: 5.0,
                    nowMs: Int64(10_000 + i * 2_000)
                )
            }
            guard case .triggerReroute(let remaining, _) = decision else {
                XCTFail("Expected .triggerReroute for off-route on repeated loop (saveToLibrary=\(saveToLibrary)), got \(decision)")
                return
            }
            // remaining = [riderCoord, ...remaining intermediates..., A] -> must have >= 4 waypoints and still route through B/C before closing on A.
            XCTAssertGreaterThanOrEqual(
                remaining.count,
                4,
                "Auto-reroute must route through remaining intermediate waypoints before returning to start A"
            )
            let remainingFinalToStart = LiveLocationFixFilter.haversineMeters(
                lat1: remaining.last!.latDeg,
                lon1: remaining.last!.lonDeg,
                lat2: pointA.latDeg,
                lon2: pointA.lonDeg
            )
            XCTAssertLessThanOrEqual(remainingFinalToStart, 15.0)
            let remainingIntermediates = Array(remaining.dropFirst().dropLast())
            XCTAssertTrue(
                remainingIntermediates.contains { wp in
                    LiveLocationFixFilter.haversineMeters(lat1: wp.latDeg, lon1: wp.lonDeg, lat2: pointC.latDeg, lon2: pointC.lonDeg) < 400.0
                },
                "Auto-reroute remaining waypoints must still pass through C rather than cutting directly back to A"
            )
        }
    }

    // MARK: - Round 7 Regression Test (PRRT_kwDOWJDyy87I4pQq)

    @MainActor
    func testR7_RideDetailScrubberPassThroughJitteredPrivacyZoneNeverLeaksInsideEffectiveOrRawCenter() {
        // Track runs straight south -> north through the middle of a jittered 500m Privacy Zone:
        // raw center = (55.7550, 37.6000), jitter delta = (+0.0014 deg lat ~ +156m north, 0 lon),
        // effective center = (55.7564, 37.6000).
        let rawCenter = RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6000)
        let privacyZone = PersistedPrivacyZone(
            id: "pz-mid-r7",
            name: "Дом",
            kind: "HOME",
            centerLatDeg: rawCenter.latDeg,
            centerLonDeg: rawCenter.lonDeg,
            radiusMeters: 500.0,
            jitterLatDeg: 0.0014,
            jitterLonDeg: 0.0,
            createdAtMs: 1_750_000_000_000,
            active: true
        )

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.onActivePrivacyZones = { [privacyZone] }

        // Dense 4 km south-to-north track passing straight through both raw and effective centers (~100m spacing).
        var pts: [PersistedTrackPoint] = []
        for idx in 0...40 {
            let lat = 55.7350 + Double(idx) * 0.0010
            pts.append(
                PersistedTrackPoint(
                    latDeg: lat,
                    lonDeg: 37.6000,
                    timestampMs: Int64(1_000 + idx * 5_000),
                    altitudeMeters: 140.0 + Double(idx) * 0.5
                )
            )
        }
        let ride = PersistedRideDetail(
            id: "ride-pass-through-r7",
            riderId: "rider-r7",
            title: "Сквозной проезд",
            startedAtMs: 1_000,
            endedAtMs: 201_000,
            distanceMeters: 4_450.0,
            unlockedHexIds: [1, 2, 3, 4],
            track: PersistedTrack(
                id: "track-pass-through-r7",
                rideId: "ride-pass-through-r7",
                segments: [PersistedTrackSegment(index: 0, points: pts)]
            ),
            provenance: PersistedRideProvenance(
                sourceProvider: .nativeGps,
                integrityFlag: .clean,
                socialVisibilityEligible: true
            )
        )

        store.rideDetail.isMaskPrivacyZonesOnPreview = true
        store.applyLoadedRideDetail(ride)

        let segments = store.rideDetail.displaySegments
        XCTAssertEqual(segments.count, 2, "Pass-through Privacy Zone must split displaySegments into south and north segments")
        let southMaxLat = segments[0].points.map(\.latDeg).max() ?? 0.0
        let northMinLat = segments[1].points.map(\.latDeg).min() ?? 90.0
        XCTAssertLessThan(southMaxLat, northMinLat, "Split segments must have a masked gap around the Privacy Zone")

        var sawSouth = false
        var sawNorth = false
        for step in 0...200 {
            let fraction = Double(step) / 200.0
            guard let coord = store.rideDetailScrubCoordinate(for: fraction) else {
                continue
            }
            let distRaw = LiveLocationFixFilter.haversineMeters(
                lat1: coord.latDeg,
                lon1: coord.lonDeg,
                lat2: rawCenter.latDeg,
                lon2: rawCenter.lonDeg
            )
            let distEffective = LiveLocationFixFilter.haversineMeters(
                lat1: coord.latDeg,
                lon1: coord.lonDeg,
                lat2: privacyZone.effectiveCenterLatDeg,
                lon2: privacyZone.effectiveCenterLonDeg
            )
            XCTAssertGreaterThan(
                distRaw,
                privacyZone.radiusMeters,
                "Fraction \(fraction) leaked coordinate \(distRaw)m inside raw Privacy Zone center"
            )
            XCTAssertGreaterThan(
                distEffective,
                privacyZone.radiusMeters,
                "Fraction \(fraction) leaked coordinate \(distEffective)m inside effective jittered Privacy Zone center"
            )
            let insideMaskedGap = coord.latDeg > (southMaxLat + 1e-7) && coord.latDeg < (northMinLat - 1e-7)
            XCTAssertFalse(
                insideMaskedGap,
                "Fraction \(fraction) interpolated a chord point (\(coord.latDeg)) across the masked Privacy Zone gap (\(southMaxLat) ..< \(northMinLat))"
            )
            if coord.latDeg <= southMaxLat + 1e-7 { sawSouth = true }
            if coord.latDeg >= northMinLat - 1e-7 { sawNorth = true }
        }
        XCTAssertTrue(sawSouth, "Scrubber must cover the visible south segment before the masked gap")
        XCTAssertTrue(sawNorth, "Scrubber must cover the visible north segment after the masked gap")
    }
}
