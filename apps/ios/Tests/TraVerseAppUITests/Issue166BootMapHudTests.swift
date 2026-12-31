import Combine
import CoreLocation
import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

private final class Issue166MockURLProtocol: URLProtocol {
    typealias Handler = @Sendable (URLRequest) throws -> (HTTPURLResponse, Data)

    private static let lock = NSLock()
    private static var handler: Handler?

    static func setHandler(_ newHandler: Handler?) {
        lock.withLock { handler = newHandler }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let current = Issue166MockURLProtocol.lock.withLock { Issue166MockURLProtocol.handler }
        guard let current else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotFindHost))
            return
        }
        do {
            let (response, data) = try current(request)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            let chunkSize = 16 * 1024
            var offset = 0
            while offset < data.count {
                let end = min(data.count, offset + chunkSize)
                client?.urlProtocol(self, didLoad: data[offset..<end])
                offset = end
            }
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private final class Issue166SpyLocationManager: LocationManagerControlling, @unchecked Sendable {
    weak var delegate: CLLocationManagerDelegate?
    var desiredAccuracy: CLLocationAccuracy = 0
    var distanceFilter: CLLocationDistance = 0
    var authorizationStatus: CLAuthorizationStatus
    var accuracyAuthorization: CLAccuracyAuthorization
    private(set) var whenInUseRequests = 0
    private(set) var startCalls = 0
    private(set) var stopCalls = 0

    init(
        status: CLAuthorizationStatus = .notDetermined,
        accuracy: CLAccuracyAuthorization = .fullAccuracy
    ) {
        self.authorizationStatus = status
        self.accuracyAuthorization = accuracy
    }

    func requestWhenInUseAuthorization() { whenInUseRequests += 1 }
    func requestAlwaysAuthorization() {}
    func startUpdatingLocation() { startCalls += 1 }
    func stopUpdatingLocation() { stopCalls += 1 }
    func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {}
}

private final class Issue166StubBundle: Bundle, @unchecked Sendable {
    override func object(forInfoDictionaryKey key: String) -> Any? { nil }
}

private final class Issue166SpyIntentForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
    private let lock = NSLock()
    private(set) var startRideTitles: [String?] = []

    func startRide(title: String?) -> Bool {
        lock.withLock {
            startRideTitles.append(title)
            return true
        }
    }

    func loadPostRideSummary(rideId: String) {}
    func loadCompletedRideSummaryIfAvailable() {}
    func prepareExportPreview(seed: Int64, forSocialShare: Bool) {}
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { true }
    func startActivityImport(fileURLs: [URL]) -> Bool { false }
    func overrideQuarantinedDescent() {}
    func selectPaywallSku(_ sku: TraVersePaywallSku) {}
    func purchaseSelectedSku() {}
    func continueFree() {}
}

private struct Issue166StubCore: NativeCoreBridging {
    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }
    func close() {}
}

private struct Issue166StubHk: HealthKitPort { func purgeAllHealthKitData() {} }
private struct Issue166StubRc: RevenueCatEntitlementPort { func fetchRemoteCustomerIdIfOnline() async -> String? { nil } }
private struct Issue166StubRedactor: RedactorPort { func redactMessage(_ raw: String) -> String { raw } }

private final class Issue166StubScreen: AtlasMapScreenPort, ActiveRideHudScreenPort, PostRideSummaryScreenPort,
    BulkImportScreenPort, PrivacyZoneScreenPort, BikeGarageScreenPort, PaywallScreenPort, @unchecked Sendable {
    let screenIdentifier = "Issue166Stub"
    let isCleared = false
    func clear() {}
    func loadAtlas() {}
    func refreshTerritory() {}
    func clearRoute() {}
    func pauseRide() {}
    func resumeRide() {}
    func finishRide() {}
    func confirmExport() {}
    func clearExportPreview() {}
    func cancelImport() {}
    func reset() {}
    func loadZones() {}
    func loadGarage() {}
    func recalculateMileage() {}
    func load(isRideActive: Bool) {}
    func refreshEntitlement(isRideActive: Bool) {}
    func restorePurchases() {}
}

private actor ControlledRegionPackDownloadPort: TraVerseRegionPackDownloadPort {
    private(set) var callCount = 0
    private var continuation: CheckedContinuation<RegionPackDownloadResult, Error>?

    var hasPendingContinuation: Bool {
        continuation != nil
    }

    func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
        callCount += 1
        return try await withCheckedThrowingContinuation { cont in
            self.continuation = cont
        }
    }

    func finishSuccess() {
        continuation?.resume(returning: RegionPackDownloadResult(progressFraction: 1.0, isComplete: true))
        continuation = nil
    }
}

final class Issue166BootMapHudTests: XCTestCase {
    override func tearDown() {
        Issue166MockURLProtocol.setHandler(nil)
        super.tearDown()
    }

    private func makeGraph(locationSession: any LocationSessionPort) throws -> TraVerseAppGraph {
        let base = FileManager.default.temporaryDirectory
            .appendingPathComponent("issue166-\(UUID().uuidString)", isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let screen = Issue166StubScreen()
        return try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: Issue166StubCore(),
            locationSession: locationSession,
            healthKit: Issue166StubHk(),
            entitlements: Issue166StubRc(),
            redactor: Issue166StubRedactor(),
            screens: PresentationScreenBundle(
                atlasMap: screen,
                activeRideHud: screen,
                postRideSummary: screen,
                bulkImport: screen,
                privacyZone: screen,
                bikeGarage: screen,
                paywall: screen
            )
        )
    }

    @MainActor
    private func waitUntil(
        timeoutSeconds: TimeInterval = 2.0,
        pollIntervalNs: UInt64 = 20_000_000,
        condition: @MainActor () async -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while Date() < deadline {
            if await condition() {
                return
            }
            try await Task.sleep(nanoseconds: pollIntervalNs)
        }
    }

    @MainActor
    func testCurrentRouteCombineSubscriptionDeliversOnboardingAndAtlasTransitions() {
        let store = TraVerseUiStore(initialRoute: .onboardingWelcome)
        var observed: [TraVerseScreenRoute] = []
        let cancellable = store.$currentRoute
            .removeDuplicates()
            .sink { route in
                observed.append(route)
            }
        defer { cancellable.cancel() }

        store.navigate(to: .onboardingRegionPack)
        store.navigate(to: .onboardingRegionPack)
        store.navigate(to: .onboardingImportHealthKit)
        store.navigate(to: .onboardingTrialSoftSkip)
        store.continueFreeFromPaywall()

        XCTAssertEqual(
            observed,
            [
                .onboardingWelcome,
                .onboardingRegionPack,
                .onboardingImportHealthKit,
                .onboardingTrialSoftSkip,
                .mapHomeDefault,
            ]
        )
    }

    func testLiveRegionPackDownloadAdapterEmitsSmoothByteProgressAndCapsBeforeFinalInstall() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("issue166-dl-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let packsRoot = tempDir.appendingPathComponent("region_packs")
        let cdnBase = try XCTUnwrap(URL(string: "https://cdn.traverse.test"))

        let basemap = Data(repeating: 0x11, count: 140 * 1024)
        let routing = Data(repeating: 0x22, count: 200 * 1024)
        let hexIndex = Data(repeating: 0x33, count: 80 * 1024)
        let expectedTotalBytes = Int64(basemap.count + routing.count + hexIndex.count)

        let manifestDict: [String: Any] = [
            "schema_version": 1,
            "pack_id": "ru-mow-moscow-center",
            "artifacts": [
                "basemap_pmtiles": [
                    "filename": "basemap.pmtiles",
                    "bytes": basemap.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: basemap),
                ],
                "routing_tar": [
                    "filename": "routing.tar",
                    "bytes": routing.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: routing),
                ],
                "hex_index_bin_zst": [
                    "filename": "hex_index.bin.zst",
                    "bytes": hexIndex.count,
                    "sha256": AtlasBackupPreconditionValidator.sha256Hex(of: hexIndex),
                ],
            ],
        ]
        let manifestData = try JSONSerialization.data(withJSONObject: manifestDict, options: .sortedKeys)

        Issue166MockURLProtocol.setHandler { request in
            let url = try XCTUnwrap(request.url)
            let ok = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil))
            switch url.lastPathComponent {
            case "manifest.json": return (ok, manifestData)
            case "basemap.pmtiles": return (ok, basemap)
            case "routing.tar": return (ok, routing)
            case "hex_index.bin.zst": return (ok, hexIndex)
            default:
                let nf = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 404, httpVersion: "HTTP/1.1", headerFields: nil))
                return (nf, Data())
            }
        }

        final class ProgressRecorder: @unchecked Sendable {
            private let lock = NSLock()
            private var fractions: [Double] = []
            private var bytes: [(Int64, Int64)] = []
            func recordFraction(_ f: Double) { lock.withLock { fractions.append(f) } }
            func recordBytes(_ d: Int64, _ t: Int64) { lock.withLock { bytes.append((d, t)) } }
            func snapshot() -> ([Double], [(Int64, Int64)]) { lock.withLock { (fractions, bytes) } }
        }
        let recorder = ProgressRecorder()

        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Issue166MockURLProtocol.self]
        let session = URLSession(configuration: config)

        let adapter = LiveRegionPackDownloadAdapter(
            root: packsRoot,
            sources: ["ru-mow-moscow-center": cdnBase.appendingPathComponent("packs/moscow")],
            session: session,
            progress: { recorder.recordFraction($0) },
            byteProgress: { d, t in recorder.recordBytes(d, t) }
        )

        let result = try await adapter.resumeDownload(packName: "ru-mow-moscow-center")
        XCTAssertTrue(result.isComplete)
        XCTAssertEqual(result.progressFraction, 1.0, accuracy: 0.0001)

        let (fractions, byteSamples) = recorder.snapshot()
        let intermediate = fractions.filter { $0 > 0.0 && $0 < 1.0 }
        XCTAssertGreaterThanOrEqual(intermediate.count, 5, "Expected smooth byte-level progress updates, got \(fractions)")
        for idx in 1..<fractions.count {
            XCTAssertGreaterThanOrEqual(fractions[idx], fractions[idx - 1], "Progress must be monotonic")
        }
        XCTAssertEqual(fractions.last ?? 0.0, 1.0, accuracy: 0.0001)
        XCTAssertTrue(byteSamples.allSatisfy { $0.1 == expectedTotalBytes })
        XCTAssertEqual(byteSamples.last?.0, expectedTotalBytes)
    }

    @MainActor
    func testOnboardingDownloadCardUsesRealTotalBytesAndDeduplicatesConcurrentRetries() async throws {
        let port = ControlledRegionPackDownloadPort()
        let store = TraVerseUiStore(
            initialRoute: .onboardingRegionPack,
            regionPackDownloadPort: port
        )
        store.atlasMap.activePackName = "Moscow Center"
        store.atlasMap.activePackSizeLabel = "20 МБ"
        store.activePackTotalBytes = 20 * 1024 * 1024
        store.activePackDownloadedBytes = 10 * 1024 * 1024
        store.atlasMap.activeDownloadProgress = 0.5
        store.atlasMap.hasOfflineDownloadInterruption = false

        let midSubtitle = OnboardingRegionPackDownloadingView.downloadSubtitle(
            store: store,
            progress: 0.5,
            progressPct: 50,
            isInterrupted: false,
            isInstalled: false
        )
        XCTAssertEqual(midSubtitle, "Карта: Moscow Center · 10 МБ из 20 МБ — загружается в фоне")
        XCTAssertFalse(midSubtitle.contains("68 МБ"))
        XCTAssertFalse(midSubtitle.contains("Valhalla"))
        XCTAssertFalse(midSubtitle.contains("H3"))

        // Fallback parsing from sizeLabel when activePackTotalBytes is nil must also avoid hardcoded 68.0
        store.activePackTotalBytes = nil
        store.activePackDownloadedBytes = nil
        let parsedSubtitle = OnboardingRegionPackDownloadingView.downloadSubtitle(
            store: store,
            progress: 0.5,
            progressPct: 50,
            isInterrupted: false,
            isInstalled: false
        )
        XCTAssertEqual(parsedSubtitle, "Карта: Moscow Center · 10 МБ из 20 МБ — загружается в фоне")

        // Bug Hypothesis #1: concurrent retryRegionPackDownload calls must not launch two parallel downloads
        let firstTask = Task { @MainActor in
            await store.retryRegionPackDownload()
        }
        try await waitUntil {
            guard store.isRegionPackDownloading else { return false }
            return await port.hasPendingContinuation
        }
        XCTAssertTrue(store.isRegionPackDownloading)

        await store.retryRegionPackDownload()
        let callsDuringFlight = await port.callCount
        XCTAssertEqual(callsDuringFlight, 1, "Double-tap / re-entry must not launch a second parallel download")

        await port.finishSuccess()
        await firstTask.value
        XCTAssertFalse(store.isRegionPackDownloading)
        XCTAssertEqual(store.atlasMap.activeDownloadProgress, 1.0, accuracy: 0.0001)
        XCTAssertFalse(store.atlasMap.hasOfflineDownloadInterruption)

        let installedSubtitle = OnboardingRegionPackDownloadingView.downloadSubtitle(
            store: store,
            progress: 1.0,
            progressPct: 100,
            isInterrupted: false,
            isInstalled: true
        )
        XCTAssertTrue(installedSubtitle.contains("готова к работе офлайн"))
    }

    @MainActor
    func testDeferredGpsPermissionAutoStartsOnAllowAndClearsOnDenyWithoutFalseError() throws {
        // Scenario A: Allow after system dialog
        let allowManager = Issue166SpyLocationManager(status: .notDetermined)
        let allowAdapter = LiveCoreLocationAdapter(manager: allowManager, bundle: Issue166StubBundle())
        let allowGraph = try makeGraph(locationSession: allowAdapter)
        defer { allowGraph.close() }
        let allowForwarder = Issue166SpyIntentForwarder()
        let allowStore = TraVerseUiStore(
            appGraph: allowGraph,
            initialRoute: .mapHomeDefault,
            intentForwarder: allowForwarder
        )

        allowStore.startQuestRide(questTitle: "Парковый круг")
        XCTAssertEqual(allowStore.currentRoute, .mapHomeDefault)
        XCTAssertNil(allowStore.atlasMap.errorMessage, "Must NOT display red error banner over iOS permission dialog")
        XCTAssertTrue(allowStore.hasPendingDeferredQuestStart)
        XCTAssertEqual(allowManager.whenInUseRequests, 1)
        XCTAssertEqual(allowForwarder.startRideTitles.count, 0)

        #if os(iOS)
        allowManager.authorizationStatus = .authorizedWhenInUse
        #else
        allowManager.authorizationStatus = .authorizedAlways
        #endif
        allowStore.handleLiveLocationAuthorizationChange(.authorizedWhenInUse, accuracy: .full)

        XCTAssertFalse(allowStore.hasPendingDeferredQuestStart)
        XCTAssertEqual(allowStore.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(allowStore.activeRide.phase, .recording)
        XCTAssertEqual(allowForwarder.startRideTitles, ["Парковый круг"])
        XCTAssertEqual(allowManager.startCalls, 1)
        allowStore.notifyRideDiscardedEmpty()

        // Scenario B (Bug Hypothesis #2): Denial clears pendingQuestTitle and surfaces banner without looping
        let denyManager = Issue166SpyLocationManager(status: .notDetermined)
        let denyAdapter = LiveCoreLocationAdapter(manager: denyManager, bundle: Issue166StubBundle())
        let denyGraph = try makeGraph(locationSession: denyAdapter)
        defer { denyGraph.close() }
        let denyForwarder = Issue166SpyIntentForwarder()
        let denyStore = TraVerseUiStore(
            appGraph: denyGraph,
            initialRoute: .mapHomeDefault,
            intentForwarder: denyForwarder
        )

        denyStore.startQuestRide(questTitle: "Запрещённый квест")
        XCTAssertTrue(denyStore.hasPendingDeferredQuestStart)
        XCTAssertNil(denyStore.atlasMap.errorMessage)

        denyManager.authorizationStatus = .denied
        denyStore.handleLiveLocationAuthorizationChange(.denied, accuracy: .full)

        XCTAssertFalse(denyStore.hasPendingDeferredQuestStart)
        XCTAssertEqual(denyStore.currentRoute, .mapHomeDefault)
        XCTAssertEqual(denyStore.atlasMap.locationAuthorization, .denied)
        XCTAssertNotNil(denyStore.atlasMap.errorMessage)
        XCTAssertEqual(denyForwarder.startRideTitles.count, 0)

        // Later authorization change must NOT unexpectedly hijack the user into a ride
        denyManager.authorizationStatus = .authorizedAlways
        denyStore.handleLiveLocationAuthorizationChange(.authorizedAlways, accuracy: .full)
        XCTAssertEqual(denyStore.currentRoute, .mapHomeDefault)
        XCTAssertEqual(denyForwarder.startRideTitles.count, 0)
    }

    @MainActor
    func testLiveHudElapsedTimerTicksAccountsForPauseAndStopsOnRevocationAndFinish() async throws {
        var fakeUptimeNs: UInt64 = 10_000_000_000
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.rideTimerTickNanoseconds = 15_000_000 // 15 ms for deterministic fast test
        store.monotonicUptimeNs = { fakeUptimeNs }

        store.startQuestRide(questTitle: "Тест таймера")
        XCTAssertTrue(store.isRideElapsedTimerActive)
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:00")

        // Advance 3 seconds while stationary -> HUD timer must tick on its own
        fakeUptimeNs += 3_000_000_000
        try await waitUntil {
            store.activeRide.elapsedFormatted == "00:03"
        }
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:03")

        // Bug Hypothesis #3: Pause cancels Task and freezes active duration
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .paused)
        XCTAssertFalse(store.isRideElapsedTimerActive)

        fakeUptimeNs += 10_000_000_000 // 10 seconds spent paused must NOT be counted
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:03")

        // Resume restarts timer cleanly without adding paused duration
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertTrue(store.isRideElapsedTimerActive)

        fakeUptimeNs += 2_000_000_000
        try await waitUntil {
            store.activeRide.elapsedFormatted == "00:05"
        }
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:05")

        // Mid-ride GPS revocation pauses ride and cancels timer Task
        store.handleLiveLocationAuthorizationChange(.denied, accuracy: .full)
        XCTAssertEqual(store.activeRide.phase, .paused)
        XCTAssertFalse(store.isRideElapsedTimerActive)

        // Resume and finish stops timer cleanly
        store.toggleRidePause()
        XCTAssertTrue(store.isRideElapsedTimerActive)
        store.finishActiveRide()
        XCTAssertFalse(store.isRideElapsedTimerActive)
        XCTAssertEqual(store.currentRoute, .postRideAntiCheat)
    }

    @MainActor
    func testTerritoryStatsRecalculateAfterRideFinishAndRecenterIncrementsProviderRevision() async throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("issue166-map-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: tempDir)
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            mapViewportProvider: provider
        )
        store.atlasMap.locationTitle = "Moscow Center"
        store.atlasMap.unlockedHexCount = 0
        store.atlasMap.unlockedPercent = 0
        store.activeRegionPackTotalHexCount = 157

        XCTAssertEqual(provider.recenterRevision, 0)
        store.recenterMap()
        XCTAssertEqual(provider.recenterRevision, 1)
        XCTAssertEqual(store.recenterRequestID, 1)

        // Recovered ride unlocks 2 hexes -> immediately updates both postRide and atlasMap stats
        let recovered = RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [NativeTrackPoint(timestampMs: 1_000, lat: 55.75, lon: 37.61)],
            unlockedCells: [0x8a11aa630007fff, 0x8a11aa630017fff],
            startH3Res8: 0x8811aa6301fffff,
            distanceMeters: 1_800.0,
            startedAtMs: 1_000,
            endedAtMs: 300_000,
            segmentCount: 1,
            gapBreakCount: 0,
            droppedCorruptTail: false,
            integrityFlag: .clean
        )
        store.applyRecoveredWalRide(recovered)

        XCTAssertEqual(store.postRide.acceptedHexCount, 2)
        XCTAssertEqual(store.postRide.postcardHeroHexes, 2)
        XCTAssertEqual(store.atlasMap.unlockedHexCount, 2)
        XCTAssertEqual(store.atlasMap.unlockedPercent, 1)
        XCTAssertTrue(store.postRide.districtSummaryTitle.contains("Moscow Center"))

        // Wiring onRefreshTerritoryStats simulates SQLite union refresh after subsequent rides/imports
        var refreshedCount = 16
        let refreshExp = expectation(description: "onRefreshTerritoryStats executed")
        store.onRefreshTerritoryStats = { [weak store] in
            store?.updateUnlockedTerritoryStats(unlockedHexCount: refreshedCount, totalHexCount: 157)
            refreshExp.fulfill()
        }
        store.refreshTerritory()
        await fulfillment(of: [refreshExp], timeout: 2.0)
        XCTAssertEqual(store.atlasMap.unlockedHexCount, 16)
        XCTAssertEqual(store.atlasMap.unlockedPercent, 10)
        refreshedCount = 0
        _ = refreshedCount
    }

    @MainActor
    func testPrivacyCircleGeometryPostcardMaskingAndApple513PostcardExport() throws {
        let moscowCenter = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)
        let circle = LiveMapLibreViewportProvider.makePrivacyCircleCoordinates(
            center: moscowCenter,
            radiusMeters: 500,
            segments: 48
        )
        XCTAssertEqual(circle.count, 48)
        for vertex in circle {
            let distance = LiveLocationFixFilter.haversineMeters(
                lat1: moscowCenter.latDeg, lon1: moscowCenter.lonDeg,
                lat2: vertex.latDeg, lon2: vertex.lonDeg
            )
            XCTAssertEqual(distance, 500.0, accuracy: 5.0)
        }

        // Route & cell masking for sharePostcard hides points inside Privacy Zone while keeping outside points
        let zone = NativeCircle(lat: 55.751244, lon: 37.618423, radiusMeters: 500)
        let route = [
            RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423), // inside
            RedactedGeoPoint(latDeg: 55.752000, lonDeg: 37.618423), // inside (~84m)
            RedactedGeoPoint(latDeg: 55.760000, lonDeg: 37.618423), // outside (~973m)
            RedactedGeoPoint(latDeg: 55.765000, lonDeg: 37.618423), // outside (~1529m)
        ]
        let filteredSegments = LiveMapLibreViewportProvider.filterRouteSegments(route, excluding: [zone], extraTrimMeters: 100.0)
        XCTAssertEqual(filteredSegments.count, 1)
        XCTAssertEqual(filteredSegments[0].count, 3)
        let exitDistance = LiveLocationFixFilter.haversineMeters(
            lat1: zone.lat, lon1: zone.lon,
            lat2: filteredSegments[0][0].latDeg, lon2: filteredSegments[0][0].lonDeg
        )
        XCTAssertEqual(exitDistance, 600.0, accuracy: 3.0)
        XCTAssertEqual(filteredSegments[0][1], route[2])
        XCTAssertEqual(filteredSegments[0][2], route[3])

        let cells = [
            FogCellInput(cellId: 1, parentBucketId: 1, centerLat: 55.751244, centerLon: 37.618423),
            FogCellInput(cellId: 2, parentBucketId: 1, centerLat: 55.765000, centerLon: 37.618423),
        ]
        let filteredCells = LiveMapLibreViewportProvider.filterCells(cells, excluding: [zone])
        XCTAssertEqual(filteredCells.map(\.cellId), [2])

        // Postcard PNG export: eligible native GPS ride produces valid 9:16 PNG
        let store = TraVerseUiStore(initialRoute: .postRideShareCard)
        store.atlasMap.locationTitle = "Moscow Center"
        store.atlasMap.unlockedHexCount = 3
        store.atlasMap.unlockedPercent = 2
        store.postRide.acceptedHexCount = 3
        store.postRide.acceptedDistanceKm = "4.6"
        store.postRide.isSocialShareEligible = true

        store.atlasMap.privacyZoneMasked = true
        store.postRide.activePrivacyZoneCount = 1
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store), "A protected export requires a live map")
        store.atlasMap.privacyZoneMasked = false
        store.postRide.activePrivacyZoneCount = 0
        let exportedURL = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(store: store))
        defer { try? FileManager.default.removeItem(at: exportedURL) }
        let pngData = try Data(contentsOf: exportedURL)
        XCTAssertGreaterThan(pngData.count, 1_000)
        let pngSignature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        XCTAssertEqual(Array(pngData.prefix(8)), pngSignature)
        let width = pngData[16..<20].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        let height = pngData[20..<24].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        XCTAssertEqual(width, 1080)
        XCTAssertEqual(height, 1920)

        // Bug Hypothesis #4: Apple 5.1.3 — HealthKit ride (isSocialShareEligible == false) MUST stay blocked
        store.postRide.isSocialShareEligible = false
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))

        // Helper pluralization & friendly paywall error copy
        XCTAssertEqual(PostRideShareCardView.russianHexWord(for: 1), "ГЕКС")
        XCTAssertEqual(PostRideShareCardView.russianHexWord(for: 2), "ГЕКСА")
        XCTAssertEqual(PostRideShareCardView.russianHexWord(for: 5), "ГЕКСОВ")
        XCTAssertEqual(PostRideShareCardView.russianHexWord(for: 11), "ГЕКСОВ")
        XCTAssertEqual(PostRideShareCardView.russianHexWord(for: 21), "ГЕКС")
        XCTAssertTrue(
            OnboardingTrialSoftSkipView.friendlyPaywallError("Billing SDK not configured")
                .contains("Продолжить бесплатно")
        )
    }

    @MainActor
    func testSegmentCircleClippingSplitsCrossingSegmentWithOutsideEndpointsAndAppliesPerExportTrim() {
        let centerLat = 55.751244
        let centerLon = 37.618423
        let zone = NativeCircle(lat: centerLat, lon: centerLon, radiusMeters: 500.0)

        // Both endpoints are ~1.5 km outside the 500 m Privacy Zone, but the connecting segment crosses straight through the center.
        let southOutside = RedactedGeoPoint(latDeg: centerLat - 0.0135, lonDeg: centerLon)
        let northOutside = RedactedGeoPoint(latDeg: centerLat + 0.0135, lonDeg: centerLon)
        XCTAssertFalse(LiveMapLibreViewportProvider.isCoordinate(southOutside, insideAny: [zone]))
        XCTAssertFalse(LiveMapLibreViewportProvider.isCoordinate(northOutside, insideAny: [zone]))

        let clipped100 = LiveMapLibreViewportProvider.filterRouteSegments(
            [southOutside, northOutside],
            excluding: [zone],
            extraTrimMeters: 100.0
        )
        XCTAssertEqual(clipped100.count, 2, "Segment crossing Privacy Zone with outside endpoints must be split into 2 segments")
        XCTAssertEqual(clipped100[0].first, southOutside)
        XCTAssertEqual(clipped100[1].last, northOutside)

        let enterBoundaryDist = LiveLocationFixFilter.haversineMeters(
            lat1: zone.lat, lon1: zone.lon,
            lat2: clipped100[0].last!.latDeg, lon2: clipped100[0].last!.lonDeg
        )
        let exitBoundaryDist = LiveLocationFixFilter.haversineMeters(
            lat1: zone.lat, lon1: zone.lon,
            lat2: clipped100[1].first!.latDeg, lon2: clipped100[1].first!.lonDeg
        )
        XCTAssertEqual(enterBoundaryDist, 600.0, accuracy: 3.0)
        XCTAssertEqual(exitBoundaryDist, 600.0, accuracy: 3.0)

        // Every clipped segment midpoint must stay strictly outside the expanded circle (500 + 100 m)
        for segment in clipped100 {
            for idx in 0..<(segment.count - 1) {
                let midLat = (segment[idx].latDeg + segment[idx + 1].latDeg) * 0.5
                let midLon = (segment[idx].lonDeg + segment[idx + 1].lonDeg) * 0.5
                let midDist = LiveLocationFixFilter.haversineMeters(
                    lat1: zone.lat, lon1: zone.lon,
                    lat2: midLat, lon2: midLon
                )
                XCTAssertGreaterThan(midDist, 597.0)
            }
        }

        // Per-export trim clamp & mandatory 50–150 m band (ADR-003 §2.5)
        XCTAssertEqual(LiveMapLibreViewportProvider.resolvePerExportTrimMeters(0.0), 50.0, accuracy: 0.001)
        XCTAssertEqual(LiveMapLibreViewportProvider.resolvePerExportTrimMeters(400.0), 150.0, accuracy: 0.001)
        for _ in 0..<25 {
            let randomTrim = LiveMapLibreViewportProvider.resolvePerExportTrimMeters()
            XCTAssertGreaterThanOrEqual(randomTrim, 50.0)
            XCTAssertLessThanOrEqual(randomTrim, 150.0)
        }

        // Chord passing ~530 m east of center is outside 500 m, yet MUST be clipped by mandatory >=50 m per-export trim
        let cosLat = cos(centerLat * .pi / 180.0)
        let offsetLon530m = 530.0 / (111_320.0 * cosLat)
        let chordSouth = RedactedGeoPoint(latDeg: centerLat - 0.012, lonDeg: centerLon + offsetLon530m)
        let chordNorth = RedactedGeoPoint(latDeg: centerLat + 0.012, lonDeg: centerLon + offsetLon530m)
        let defaultClippedChord = LiveMapLibreViewportProvider.filterRouteSegments(
            [chordSouth, chordNorth],
            excluding: [zone]
        )
        XCTAssertEqual(defaultClippedChord.count, 2, "Default per-export trim (50–150 m) must clip a 530 m tangent chord")

        // Multiple Privacy Zones along a single segment produce 3 disconnected segments
        let secondZone = NativeCircle(lat: centerLat + 0.020, lon: centerLon, radiusMeters: 500.0)
        let farNorth = RedactedGeoPoint(latDeg: centerLat + 0.035, lonDeg: centerLon)
        let multiClipped = LiveMapLibreViewportProvider.filterRouteSegments(
            [southOutside, farNorth],
            excluding: [zone, secondZone],
            extraTrimMeters: 50.0
        )
        XCTAssertEqual(multiClipped.count, 3)
    }

    #if os(macOS) && canImport(ImageIO)
    @MainActor
    func testExportIssue166VerificationScreenshotsWhenEnabled() throws {
        guard let dirPath = ProcessInfo.processInfo.environment["TV_EXPORT_ISSUE166_SCREENSHOTS_DIR"],
              !dirPath.isEmpty else {
            return
        }
        let outputDir = URL(fileURLWithPath: dirPath, isDirectory: true)
        try FileManager.default.createDirectory(at: outputDir, withIntermediateDirectories: true)

        func save(_ view: some View, filename: String) throws {
            let renderer = ImageRenderer(
                content: view
                    .environment(\.tvSnapshotDisableScroll, true)
                    .transaction { $0.disablesAnimations = true }
            )
            renderer.proposedSize = ProposedViewSize(width: 390, height: 844)
            renderer.scale = 2.0
            let cgImage = try XCTUnwrap(renderer.cgImage, "Failed to render \(filename)")
            let url = outputDir.appendingPathComponent(filename)
            let dest = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil))
            CGImageDestinationAddImage(dest, cgImage, nil)
            XCTAssertTrue(CGImageDestinationFinalize(dest))
        }

        // 1. Region Pack downloading (clean single card, real MB, no debug hypothesis text)
        let dlStore = TraVerseUiStore(
            initialRoute: .onboardingRegionPack,
            surfaceGlassPreference: .opaqueFallback,
            overrideReduceTransparency: true
        )
        dlStore.atlasMap.activePackName = "Moscow Center"
        dlStore.atlasMap.activePackSizeLabel = "20 МБ"
        dlStore.activePackTotalBytes = 20 * 1024 * 1024
        dlStore.activePackDownloadedBytes = 9 * 1024 * 1024
        dlStore.atlasMap.activeDownloadProgress = 0.45
        dlStore.atlasMap.hasOfflineDownloadInterruption = false
        try save(TraVerseRootView(store: dlStore), filename: "01-onboarding-region-pack.png")

        // 2. Main Atlas map (Moscow Center with updated hex counter)
        let mapStore = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            themeModeOverride: .atlasLight,
            surfaceGlassPreference: .opaqueFallback,
            overrideReduceTransparency: true
        )
        mapStore.atlasMap.locationTitle = "Moscow Center"
        mapStore.atlasMap.activePackName = "Moscow Center"
        mapStore.atlasMap.unlockedHexCount = 3
        mapStore.atlasMap.unlockedPercent = 2
        try save(TraVerseRootView(store: mapStore), filename: "02-map-home-moscow.png")

        // 3. Active Ride Sunlight HUD (ticking timer, WAL row, no interactive scrubber)
        let hudStore = TraVerseUiStore(
            initialRoute: .rideHudActiveSunlight,
            themeModeOverride: .sunlightHud,
            surfaceGlassPreference: .opaqueFallback,
            overrideReduceTransparency: true
        )
        hudStore.activeRide.phase = .recording
        hudStore.activeRide.elapsedFormatted = "00:42"
        hudStore.activeRide.distanceKmFormatted = "0.35"
        hudStore.activeRide.avgSpeedKmhFormatted = "18.4"
        hudStore.activeRide.newHexesFormatted = "003"
        hudStore.activeRide.toQuestGoalKmFormatted = "--"
        hudStore.activeRide.walSavedPointsCount = 42
        hudStore.activeRide.maneuverDistanceText = nil
        hudStore.activeRide.maneuverInstructionText = nil
        try save(TraVerseRootView(store: hudStore), filename: "03-active-ride-hud.png")

        // 4. Post-Ride 9:16 Share Postcard (real map, real hex count & region)
        let shareStore = TraVerseUiStore(
            initialRoute: .postRideShareCard,
            themeModeOverride: .atlasDark,
            surfaceGlassPreference: .opaqueFallback,
            overrideReduceTransparency: true
        )
        shareStore.atlasMap.locationTitle = "Moscow Center"
        shareStore.atlasMap.unlockedHexCount = 3
        shareStore.atlasMap.unlockedPercent = 2
        shareStore.postRide.acceptedHexCount = 3
        shareStore.postRide.acceptedDistanceKm = "1.8"
        shareStore.postRide.isSocialShareEligible = true
        try save(TraVerseRootView(store: shareStore), filename: "04-postride-share-card.png")
    }
    #endif
}
