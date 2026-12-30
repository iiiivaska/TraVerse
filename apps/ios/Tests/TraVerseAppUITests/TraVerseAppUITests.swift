import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

#if canImport(AppKit) && canImport(ImageIO)
import AppKit
import ImageIO
#endif

private final class UiSpyNativeCore: NativeCoreBridging, @unchecked Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(
            recAbiVersion: NativeCoreABISnapshot.expectedRecAbiVersion,
            recH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor,
            routeAbiVersion: NativeCoreABISnapshot.expectedRouteAbiVersion,
            fogAbiVersion: NativeCoreABISnapshot.expectedFogAbiVersion,
            fogH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor
        )
    }

    func close() {}
}

private final class UiSpyLocationPort: LocationSessionPort, @unchecked Sendable {
    let authorizationStatus: LocationAuthorizationStatus
    private let lock = NSLock()
    private let shouldFailStart: Bool
    private(set) var startCalls = 0
    private(set) var stopCalls = 0
    private var startedRideId: String?
    var rideId: String? { lock.withLock { startedRideId } }

    init(status: LocationAuthorizationStatus = .authorizedAlways, shouldFailStart: Bool = false) {
        self.authorizationStatus = status
        self.shouldFailStart = shouldFailStart
    }

    func startBackgroundSession(rideId: String) throws {
        lock.withLock {
            startCalls += 1
            startedRideId = rideId
        }
        if shouldFailStart {
            throw NSError(domain: "TraVerseTest", code: 1)
        }
    }

    func stopBackgroundSession() {
        lock.withLock { stopCalls += 1 }
    }
}

private final class UiSpyIntentForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
    private let lock = NSLock()
    var allowStartRide = true
    var allowSavePrivacyZone = true
    var requireCenterOnPrivacySave = false
    var allowStartImport = true
    private(set) var startRideTitles: [String?] = []
    private(set) var loadedSummaryRideIds: [String] = []
    private(set) var loadCompletedSummaryCalls = 0
    private(set) var prepareExportSeeds: [(Int64, Bool)] = []
    private(set) var savedPrivacyZones: [(String, Double, RedactedGeoPoint?)] = []
    private(set) var importedURLs: [[URL]] = []
    private(set) var overrideDescentCalls = 0
    private(set) var selectedSkus: [TraVersePaywallSku] = []
    private(set) var purchaseCalls = 0
    private(set) var continueFreeCalls = 0

    func startRide(title: String?) -> Bool {
        lock.withLock {
            startRideTitles.append(title)
            return allowStartRide
        }
    }

    func loadPostRideSummary(rideId: String) {
        lock.withLock { loadedSummaryRideIds.append(rideId) }
    }

    func loadCompletedRideSummaryIfAvailable() {
        lock.withLock { loadCompletedSummaryCalls += 1 }
    }

    func prepareExportPreview(seed: Int64, forSocialShare: Bool) {
        lock.withLock { prepareExportSeeds.append((seed, forSocialShare)) }
    }

    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool {
        lock.withLock {
            if requireCenterOnPrivacySave && center == nil {
                return false
            }
            savedPrivacyZones.append((name, radiusMeters, center))
            return allowSavePrivacyZone
        }
    }

    func startActivityImport(fileURLs: [URL]) -> Bool {
        lock.withLock {
            importedURLs.append(fileURLs)
            return allowStartImport
        }
    }

    func overrideQuarantinedDescent() { lock.withLock { overrideDescentCalls += 1 } }
    func selectPaywallSku(_ sku: TraVersePaywallSku) { lock.withLock { selectedSkus.append(sku) } }
    func purchaseSelectedSku() { lock.withLock { purchaseCalls += 1 } }
    func continueFree() { lock.withLock { continueFreeCalls += 1 } }
}

private final class UiSpyAtlasBackupPort: TraVerseAtlasBackupPort, @unchecked Sendable {
    private let lock = NSLock()
    private(set) var exportCalls = 0
    private(set) var restoreCalls = 0

    func exportAtlasZip(mainSqliteURL: URL, destinationDirectoryURL: URL) async throws -> AtlasBackupExportResult {
        lock.withLock { exportCalls += 1 }
        try FileManager.default.createDirectory(at: destinationDirectoryURL, withIntermediateDirectories: true)
        let archiveURL = destinationDirectoryURL.appendingPathComponent("atlas-test.zip", isDirectory: false)
        let zipBytes = Data([0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00])
        try zipBytes.write(to: archiveURL, options: .atomic)
        let digest = AtlasBackupPreconditionValidator.sha256Hex(of: zipBytes)
        try Data(digest.utf8).write(to: archiveURL.appendingPathExtension("sha256"), options: .atomic)
        return AtlasBackupExportResult(archiveURL: archiveURL, sha256Hex: digest, byteCount: zipBytes.count)
    }

    func restoreAtlasZip(archiveURL: URL, mainSqliteURL: URL) async throws -> AtlasBackupRestoreResult {
        lock.withLock { restoreCalls += 1 }
        let validated = try AtlasBackupPreconditionValidator.validateZipArchiveForRestore(
            at: archiveURL,
            mainSqliteURL: mainSqliteURL
        )
        return AtlasBackupRestoreResult(
            sha256Hex: validated.sha256Hex,
            byteCount: validated.byteCount,
            restoredRideCount: 48
        )
    }
}

@MainActor
private final class UiSpyMapViewportProvider: TraVerseMapViewportProviding {
    private(set) var capturedContexts: [TraVerseMapViewportContext] = []
    private(set) var lastSelectCallback: ((RedactedGeoPoint) -> Void)?

    func makeMapViewport(
        context: TraVerseMapViewportContext,
        onSelectCoordinate: ((RedactedGeoPoint) -> Void)?
    ) -> AnyView {
        capturedContexts.append(context)
        lastSelectCallback = onSelectCoordinate
        return AnyView(EmptyView())
    }
}

private final class UiSpyHealthKitImportPort: TraVerseHealthKitImportPort, @unchecked Sendable {
    private let lock = NSLock()
    private let result: Result<HealthKitImportResult, Error>
    private(set) var calls = 0

    init(result: Result<HealthKitImportResult, Error>) {
        self.result = result
    }

    func requestAuthorizationAndImportRides() async throws -> HealthKitImportResult {
        lock.withLock { calls += 1 }
        return try result.get()
    }
}

private final class UiSpyRouteGpxExportPort: TraVerseRouteGpxExportPort, @unchecked Sendable {
    private let lock = NSLock()
    private let result: Result<RouteGpxExportResult, Error>
    private(set) var exportedTitles: [String] = []

    init(result: Result<RouteGpxExportResult, Error>) {
        self.result = result
    }

    func exportSharedGpx(title: String, source: SharedGpxSource) async throws -> RouteGpxExportResult { try result.get() }

    func exportPlannedRouteGpx(routeTitle: String) async throws -> RouteGpxExportResult {
        lock.withLock { exportedTitles.append(routeTitle) }
        return try result.get()
    }
}

private final class UiSpyRegionPackDownloadPort: TraVerseRegionPackDownloadPort, @unchecked Sendable {
    private let lock = NSLock()
    private let result: Result<RegionPackDownloadResult, Error>
    private(set) var resumedPacks: [String] = []

    init(result: Result<RegionPackDownloadResult, Error>) {
        self.result = result
    }

    func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
        lock.withLock { resumedPacks.append(packName) }
        return try result.get()
    }
}

private final class UiSpyHealthKitPort: HealthKitPort, @unchecked Sendable {
    func purgeAllHealthKitData() {}
}

private struct UiStubRevenueCatPort: RevenueCatEntitlementPort {
    func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
}

private struct UiStubRedactorPort: RedactorPort {
    func redactMessage(_ raw: String) -> String { raw }
}

private final class UiSpyAtlasPort: AtlasMapScreenPort, @unchecked Sendable {
    let screenIdentifier = "AtlasMapViewModel"
    private let lock = NSLock()
    private(set) var loadCalls = 0
    private(set) var refreshCalls = 0
    private(set) var clearRouteCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func loadAtlas() { lock.withLock { loadCalls += 1 } }
    func refreshTerritory() { lock.withLock { refreshCalls += 1 } }
    func clearRoute() { lock.withLock { clearRouteCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyActiveRidePort: ActiveRideHudScreenPort, @unchecked Sendable {
    let screenIdentifier = "ActiveRideHudViewModel"
    private let lock = NSLock()
    private(set) var pauseCalls = 0
    private(set) var resumeCalls = 0
    private(set) var finishCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func pauseRide() { lock.withLock { pauseCalls += 1 } }
    func resumeRide() { lock.withLock { resumeCalls += 1 } }
    func finishRide() { lock.withLock { finishCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyPostRidePort: PostRideSummaryScreenPort, @unchecked Sendable {
    let screenIdentifier = "PostRideSummaryViewModel"
    private let lock = NSLock()
    private(set) var confirmCalls = 0
    private(set) var clearPreviewCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func confirmExport() { lock.withLock { confirmCalls += 1 } }
    func clearExportPreview() { lock.withLock { clearPreviewCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyBulkImportPort: BulkImportScreenPort, @unchecked Sendable {
    let screenIdentifier = "BulkImportViewModel"
    private let lock = NSLock()
    private(set) var cancelCalls = 0
    private(set) var resetCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func cancelImport() { lock.withLock { cancelCalls += 1 } }
    func reset() { lock.withLock { resetCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyPrivacyPort: PrivacyZoneScreenPort, @unchecked Sendable {
    let screenIdentifier = "PrivacyZoneViewModel"
    private let lock = NSLock()
    private(set) var loadCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func loadZones() { lock.withLock { loadCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyGaragePort: BikeGarageScreenPort, @unchecked Sendable {
    let screenIdentifier = "BikeGarageViewModel"
    private let lock = NSLock()
    private(set) var loadCalls = 0
    private(set) var recalculateCalls = 0
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func loadGarage() { lock.withLock { loadCalls += 1 } }
    func recalculateMileage() { lock.withLock { recalculateCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

private final class UiSpyPaywallPort: PaywallScreenPort, @unchecked Sendable {
    let screenIdentifier = "PaywallViewModel"
    private let lock = NSLock()
    private(set) var loadCalls = 0
    private(set) var refreshCalls = 0
    private(set) var restoreCalls = 0
    private(set) var lastLoadRideActive: Bool?
    private var cleared = false
    var isCleared: Bool { lock.withLock { cleared } }
    func load(isRideActive: Bool) {
        lock.withLock {
            loadCalls += 1
            lastLoadRideActive = isRideActive
        }
    }
    func refreshEntitlement(isRideActive: Bool) { lock.withLock { refreshCalls += 1 } }
    func restorePurchases() { lock.withLock { restoreCalls += 1 } }
    func clear() { lock.withLock { cleared = true } }
}

@MainActor
final class TraVerseAppUITests: XCTestCase {
    private func makeTestGraph(
        locationStatus: LocationAuthorizationStatus = .authorizedAlways,
        shouldFailLocationStart: Bool = false
    ) throws -> (
        graph: TraVerseAppGraph,
        location: UiSpyLocationPort,
        atlas: UiSpyAtlasPort,
        ride: UiSpyActiveRidePort,
        summary: UiSpyPostRidePort,
        imports: UiSpyBulkImportPort,
        privacy: UiSpyPrivacyPort,
        garage: UiSpyGaragePort,
        paywall: UiSpyPaywallPort
    ) {
        let base = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let location = UiSpyLocationPort(status: locationStatus, shouldFailStart: shouldFailLocationStart)
        let atlas = UiSpyAtlasPort()
        let ride = UiSpyActiveRidePort()
        let summary = UiSpyPostRidePort()
        let imports = UiSpyBulkImportPort()
        let privacy = UiSpyPrivacyPort()
        let garage = UiSpyGaragePort()
        let paywall = UiSpyPaywallPort()
        let bundle = PresentationScreenBundle(
            atlasMap: atlas,
            activeRideHud: ride,
            postRideSummary: summary,
            bulkImport: imports,
            privacyZone: privacy,
            bikeGarage: garage,
            paywall: paywall
        )
        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: UiSpyNativeCore(),
            locationSession: location,
            healthKit: UiSpyHealthKitPort(),
            entitlements: UiStubRevenueCatPort(),
            redactor: UiStubRedactorPort(),
            screens: bundle
        )
        return (graph, location, atlas, ride, summary, imports, privacy, garage, paywall)
    }

    func testAllNineteenFigmaScreensCoverFiveFlowsAndInstantiateAcrossAllThemes() {
        XCTAssertEqual(TraVerseFlow.allCases.count, 5)
        XCTAssertEqual(TraVerseScreenRoute.allCases.count, 25)

        let byFlow = Dictionary(grouping: TraVerseScreenRoute.allCases, by: \.flow)
        XCTAssertEqual(byFlow[.onboarding]?.count, 4)
        XCTAssertEqual(byFlow[.atlasMap]?.count, 5)
        XCTAssertEqual(byFlow[.activeRide]?.count, 5)
        XCTAssertEqual(byFlow[.importPrivacyGarageBackup]?.count, 9)
        XCTAssertEqual(byFlow[.paywall]?.count, 2)

        for route in TraVerseScreenRoute.allCases {
            XCTAssertFalse(route.figmaNodeId.isEmpty)
            for mode in TvThemeMode.allCases {
                let store = TraVerseUiStore(initialRoute: route, themeModeOverride: mode)
                let root = TraVerseRootView(store: store)
                XCTAssertEqual(store.resolvedThemeMode, mode)
                XCTAssertNotNil(root.body)
            }
        }
    }

    func testDefaultThemesMatchFigmaSpecifications() {
        XCTAssertEqual(TraVerseScreenRoute.onboardingWelcome.defaultThemeMode, .atlasLight)
        XCTAssertEqual(TraVerseScreenRoute.mapHomeDefault.defaultThemeMode, .atlasLight)
        XCTAssertEqual(TraVerseScreenRoute.mapHomeDark.defaultThemeMode, .atlasDark)
        XCTAssertEqual(TraVerseScreenRoute.rideHudActiveSunlight.defaultThemeMode, .sunlightHud)
        XCTAssertEqual(TraVerseScreenRoute.rideHudGpsLostTunnel.defaultThemeMode, .sunlightHud)
        XCTAssertEqual(TraVerseScreenRoute.postRideShareCard.defaultThemeMode, .atlasDark)
        XCTAssertEqual(TraVerseScreenRoute.paywallProOffer.defaultThemeMode, .atlasLight)
    }

    func testUiStoreRoutesAllUserIntentsThroughTraVerseAppGraphPorts() async throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        let hkImport = UiSpyHealthKitImportPort(result: .success(HealthKitImportResult(importedRideCount: 12, unlockedHexCount: 184)))
        let routeExport = UiSpyRouteGpxExportPort(
            result: .success(RouteGpxExportResult(fileURL: URL(fileURLWithPath: "/tmp/quest.gpx"), byteCount: 2048))
        )
        let packDownload = UiSpyRegionPackDownloadPort(
            result: .success(RegionPackDownloadResult(progressFraction: 1.0, isComplete: true))
        )
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .onboardingWelcome,
            healthKitImportPort: hkImport,
            routeGpxExportPort: routeExport,
            regionPackDownloadPort: packDownload,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )

        store.navigate(to: .onboardingRegionPack)
        await store.retryRegionPackDownload()
        XCTAssertEqual(packDownload.resumedPacks.count, 1)
        XCTAssertEqual(store.atlasMap.activeDownloadProgress, 1.0, accuracy: 0.001)
        XCTAssertFalse(store.atlasMap.hasOfflineDownloadInterruption)
        XCTAssertEqual(env.atlas.loadCalls, 1)

        await store.requestHealthKitImport()
        XCTAssertEqual(hkImport.calls, 1)
        XCTAssertEqual(store.healthKitOnboarding.importedRideCount, 12)
        XCTAssertEqual(store.currentRoute, .onboardingTrialSoftSkip)
        XCTAssertEqual(store.lastHealthKitPromptCount, 1)

        store.continueFreeFromPaywall()
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(env.atlas.loadCalls, 2)
        XCTAssertEqual(forwarder.continueFreeCalls, 1)

        store.refreshTerritory()
        XCTAssertEqual(env.atlas.refreshCalls, 1)

        store.toggleAtlasRelief(selection: .right)
        XCTAssertEqual(store.currentRoute, .mapReliefModeToggle)
        XCTAssertTrue(store.atlasMap.isReliefMode)

        store.navigate(to: .mapHomeOffline)
        XCTAssertTrue(store.atlasMap.isOffline)
        await store.exportQuestGpx()
        XCTAssertEqual(routeExport.exportedTitles.count, 1)
        XCTAssertEqual(env.summary.confirmCalls, 0)
        XCTAssertNotNil(store.lastGpxExportStatus)
        XCTAssertNil(store.lastGpxExportError)

        store.startQuestRide(questTitle: "Ботанический квартал")
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:00")
        XCTAssertEqual(env.location.startCalls, 1)
        XCTAssertEqual(forwarder.startRideTitles.count, 1)

        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .paused)
        XCTAssertEqual(env.ride.pauseCalls, 1)

        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertEqual(env.ride.resumeCalls, 1)

        store.finishActiveRide()
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        XCTAssertEqual(env.ride.finishCalls, 1)
        XCTAssertEqual(env.location.stopCalls, 0)

        let rideId = try XCTUnwrap(env.location.rideId)
        XCTAssertTrue(forwarder.loadedSummaryRideIds.isEmpty)
        store.notifyCompletedRideAvailable(rideId: TraVerseUuidV7Generator.generate())
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        XCTAssertEqual(env.location.stopCalls, 0)
        XCTAssertTrue(forwarder.loadedSummaryRideIds.isEmpty)

        store.notifyCompletedRideAvailable(rideId: rideId)
        XCTAssertEqual(store.currentRoute, .postRideAntiCheat)
        XCTAssertEqual(env.location.stopCalls, 1)
        XCTAssertEqual(forwarder.loadedSummaryRideIds, [rideId])
        XCTAssertEqual(store.activeRide.phase, .summary)

        store.notifyCompletedRideAvailable(rideId: rideId)
        XCTAssertEqual(env.location.stopCalls, 1)
        XCTAssertEqual(forwarder.loadedSummaryRideIds, [rideId])

        store.overrideQuarantinedDescent()
        XCTAssertEqual(store.postRide.integrity, .userOverriddenDescent)
        XCTAssertEqual(forwarder.overrideDescentCalls, 1)

        store.keepQuarantinedTrim()
        XCTAssertEqual(store.currentRoute, .postRideShareCard)
        XCTAssertEqual(forwarder.prepareExportSeeds.count, 1)
        XCTAssertFalse(store.postRide.isExportPreviewReady)

        // Attempting to confirm before export preview is ready must NOT prematurely mark exportConfirmed or call confirmExport
        store.confirmPostcardShare()
        XCTAssertFalse(store.postRide.exportConfirmed)
        XCTAssertEqual(env.summary.confirmCalls, 0)

        // Once export preview becomes ready, confirmPostcardShare dispatches confirmExport cleanly
        store.notifyExportPreviewReady()
        store.confirmPostcardShare()
        XCTAssertTrue(store.postRide.exportConfirmed)
        XCTAssertEqual(env.summary.confirmCalls, 1)

        store.dismissPostcardToAtlas()
        XCTAssertEqual(env.summary.clearPreviewCalls, 1)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)

        store.navigate(to: .importLocalBulkZip)
        store.cancelBulkImport()
        XCTAssertEqual(env.imports.cancelCalls, 1)
        let sampleFit = URL(fileURLWithPath: "/tmp/sample-ride.fit")
        await store.handleImportedActivityFiles([sampleFit])
        XCTAssertEqual(forwarder.importedURLs.count, 1)
        XCTAssertEqual(store.bulkImport.phase, .running)
        XCTAssertEqual(store.bulkImport.archiveName, "sample-ride.fit")

        store.navigate(to: .settingsPrivacyZoneEdit)
        XCTAssertEqual(env.privacy.loadCalls, 1)
        store.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 52.3676, lonDeg: 4.9041))
        store.updatePrivacyZoneRadius(normalizedValue: 0.5)
        store.savePrivacyZone()
        XCTAssertEqual(forwarder.savedPrivacyZones.count, 1)
        XCTAssertEqual(forwarder.savedPrivacyZones.first?.1, 1750.0)
        XCTAssertEqual(forwarder.savedPrivacyZones.first?.2, RedactedGeoPoint(latDeg: 52.3676, lonDeg: 4.9041))
        XCTAssertEqual(store.currentRoute, .settingsPrivacyZoneEdit)
        XCTAssertNotNil(store.privacyZone.statusMessage)
        XCTAssertTrue(store.atlasMap.privacyZoneMasked)

        store.navigate(to: .garageBikeDetail)
        XCTAssertEqual(env.garage.loadCalls, 1)

        store.recalculateGarageMileage()
        XCTAssertEqual(env.garage.recalculateCalls, 1)

        store.navigate(to: .paywallProOffer)
        XCTAssertEqual(env.paywall.loadCalls, 1)
        store.selectPaywallSku(.foundingLifetime)
        XCTAssertEqual(store.paywall.primaryCtaTitle, "КУПИТЬ FOUNDING LIFETIME · $79.99")
        store.startSelectedPaywallPurchase()
        XCTAssertEqual(env.paywall.refreshCalls, 1)
        XCTAssertEqual(forwarder.purchaseCalls, 1)
        store.restorePaywallPurchases()
        XCTAssertEqual(env.paywall.restoreCalls, 1)
    }

    func testStartRideFailureAndPrivacyZoneSaveFailureDoNotNavigateFalsely() throws {
        let env = try makeTestGraph(locationStatus: .denied, shouldFailLocationStart: true)
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        forwarder.requireCenterOnPrivacySave = true
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .mapHomeDefault,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )

        store.startQuestRide()
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertNotNil(store.atlasMap.errorMessage)
        XCTAssertEqual(forwarder.startRideTitles.count, 0)

        store.navigate(to: .settingsPrivacyZoneEdit)
        store.savePrivacyZoneAndOpenGarage()
        XCTAssertEqual(store.currentRoute, .settingsPrivacyZoneEdit)
        XCTAssertNotNil(store.privacyZone.errorMessage)
        XCTAssertTrue(store.privacyZone.errorMessage?.contains("центр") == true)
    }

    func testManualBackupValidatesZipNeverOverwritesMainSqliteOnInvalidInputAndRejectsHealthKitPhi() async throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let mainDbURL = env.graph.storagePaths.mainSqliteURL
        try FileManager.default.createDirectory(
            at: mainDbURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        let originalBytes = Data("SQLite format 3\0live-database-must-stay-intact".utf8)
        try originalBytes.write(to: mainDbURL)

        // Without an AtlasBackupService port, store fails closed and never mutates main.sqlite
        let unwiredStore = TraVerseUiStore(appGraph: env.graph, initialRoute: .settingsBackupManualZip)
        await unwiredStore.exportManualAtlasZip()
        XCTAssertNotNil(unwiredStore.manualBackup.errorMessage)
        XCTAssertNil(unwiredStore.manualBackup.lastExportedArchiveURL)

        // With an AtlasBackupService-backed port, valid ZIP export + restore succeeds
        var fogRefreshes = 0
        let spyBackup = UiSpyAtlasBackupPort()
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .settingsBackupManualZip,
            refreshMapCells: { fogRefreshes += 1 },
            backupPort: spyBackup
        )

        await store.exportManualAtlasZip()
        XCTAssertNil(store.manualBackup.errorMessage)
        XCTAssertEqual(spyBackup.exportCalls, 1)
        let archiveURL = try XCTUnwrap(store.manualBackup.lastExportedArchiveURL)

        // Invalid non-ZIP file must be rejected BEFORE calling restore, leaving main.sqlite untouched
        let bogusFile = mainDbURL.deletingLastPathComponent().appendingPathComponent("not-a-zip.bin")
        try Data("random-non-zip-bytes".utf8).write(to: bogusFile)
        await store.restoreManualAtlasZip(from: bogusFile)
        XCTAssertNotNil(store.manualBackup.errorMessage)
        XCTAssertEqual(spyBackup.restoreCalls, 0)
        XCTAssertEqual(try Data(contentsOf: mainDbURL), originalBytes)

        // Tampered SHA-256 sidecar must fail BEFORE calling restore
        let sidecarURL = archiveURL.appendingPathExtension("sha256")
        let validChecksum = try String(contentsOf: sidecarURL, encoding: .utf8)
        try Data("0000deadbeef".utf8).write(to: sidecarURL)
        await store.restoreManualAtlasZip(from: archiveURL)
        XCTAssertNotNil(store.manualBackup.errorMessage)
        XCTAssertEqual(spyBackup.restoreCalls, 0)

        // Restoring valid checksum lets verified ZIP proceed to backupPort
        try Data(validChecksum.utf8).write(to: sidecarURL)
        await store.restoreManualAtlasZip(from: archiveURL)
        XCTAssertNil(store.manualBackup.errorMessage)
        XCTAssertEqual(spyBackup.restoreCalls, 1)
        XCTAssertEqual(fogRefreshes, 1)

        // Apple 5.1.3 invariant: hk.sqlite must be rejected by AtlasBackupPreconditionValidator
        XCTAssertThrowsError(
            try AtlasBackupPreconditionValidator.assertNotHealthKitPath(env.graph.storagePaths.healthKitSqliteURL)
        ) { error in
            XCTAssertEqual(error as? TraVerseAtlasBackupError, .healthKitPhiPathForbidden)
        }
    }

    func testInjectableMapViewportProviderReceivesLiveStateContextAndCenterCallback() {
        let provider = UiSpyMapViewportProvider()
        let store = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            mapViewportProvider: provider
        )
        store.atlasMap.unlockedPercent = 77
        store.atlasMap.unlockedHexCount = 912
        store.privacyZone.radiusMeters = 1200

        let context = store.makeMapViewportContext(for: .atlasCorridor)
        XCTAssertEqual(context.unlockedPercent, 77)
        XCTAssertEqual(context.unlockedHexCount, 912)
        XCTAssertEqual(context.privacyRadiusMeters, 1200)

        let root = TraVerseRootView(store: store)
        #if os(macOS)
        let renderer = ImageRenderer(content: root)
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        XCTAssertFalse(provider.capturedContexts.isEmpty)
        XCTAssertEqual(provider.capturedContexts.last?.unlockedPercent, 77)
        XCTAssertNotNil(provider.lastSelectCallback)
        provider.lastSelectCallback?(RedactedGeoPoint(latDeg: 52.3702, lonDeg: 4.8952))
        XCTAssertEqual(store.privacyZone.selectedCenter, RedactedGeoPoint(latDeg: 52.3702, lonDeg: 4.8952))
        #endif
    }

    func testHealthKitImportHandlesDeniedAndUnavailableWithoutSilentlyAdvancing() async throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let unwiredStore = TraVerseUiStore(appGraph: env.graph, initialRoute: .onboardingImportHealthKit)
        await unwiredStore.requestHealthKitImport()
        XCTAssertEqual(unwiredStore.currentRoute, .onboardingImportHealthKit)
        XCTAssertNotNil(unwiredStore.healthKitOnboarding.errorMessage)

        let deniedPort = UiSpyHealthKitImportPort(result: .failure(TraVerseHealthKitImportError.authorizationDenied))
        let deniedStore = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .onboardingImportHealthKit,
            healthKitImportPort: deniedPort
        )
        await deniedStore.requestHealthKitImport()
        XCTAssertEqual(deniedPort.calls, 1)
        XCTAssertEqual(deniedStore.currentRoute, .onboardingImportHealthKit)
        XCTAssertNotNil(deniedStore.healthKitOnboarding.errorMessage)
    }

    func testFallbackMapViewportNeverSynthesizesPrivacyZoneCoordinates() throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        forwarder.requireCenterOnPrivacySave = true
        let fallbackStore = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .settingsPrivacyZoneEdit,
            mapViewportProvider: nil,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )
        let fallbackRoot = TraVerseRootView(store: fallbackStore)
        #if os(macOS)
        let renderer = ImageRenderer(content: fallbackRoot)
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        #endif
        XCTAssertNil(fallbackStore.privacyZone.selectedCenter)
        fallbackStore.savePrivacyZoneAndOpenGarage()
        XCTAssertTrue(forwarder.savedPrivacyZones.isEmpty)
        XCTAssertEqual(fallbackStore.currentRoute, .settingsPrivacyZoneEdit)
        XCTAssertNotNil(fallbackStore.privacyZone.errorMessage)
    }

    func testSecurityScopedFileAccessWrapsSingleAndBatchOperationsEvenOnFailure() async {
        enum SampleError: Error { case readFailed }

        let urlA = URL(fileURLWithPath: "/tmp/icloud-backup.zip")
        let urlB = URL(fileURLWithPath: "/tmp/local-ride.fit")
        var events: [String] = []

        await SecurityScopedFileAccess.withSecurityScopedAccess(
            to: urlA,
            startAccess: { url in
                events.append("start:\(url.lastPathComponent)")
                return true
            },
            stopAccess: { url in
                events.append("stop:\(url.lastPathComponent)")
            },
            operation: { url in
                events.append("op:\(url.lastPathComponent)")
            }
        )
        XCTAssertEqual(events, ["start:icloud-backup.zip", "op:icloud-backup.zip", "stop:icloud-backup.zip"])

        events.removeAll()
        do {
            try await SecurityScopedFileAccess.withSecurityScopedAccess(
                to: urlA,
                startAccess: { _ in
                    events.append("start")
                    return true
                },
                stopAccess: { _ in
                    events.append("stop")
                },
                operation: { _ in
                    events.append("throw")
                    throw SampleError.readFailed
                }
            )
            XCTFail("Expected operation error to propagate")
        } catch {
            XCTAssertEqual(events, ["start", "throw", "stop"])
        }

        events.removeAll()
        await SecurityScopedFileAccess.withSecurityScopedAccess(
            to: [urlA, urlB],
            startAccess: { url in
                let granted = (url == urlA)
                events.append("start:\(url.lastPathComponent):\(granted)")
                return granted
            },
            stopAccess: { url in
                events.append("stop:\(url.lastPathComponent)")
            },
            operation: { urls in
                events.append("op:\(urls.count)")
            }
        )
        XCTAssertEqual(
            events,
            [
                "start:icloud-backup.zip:true",
                "start:local-ride.fit:false",
                "op:2",
                "stop:icloud-backup.zip",
            ]
        )
    }

    func testUuidV7GeneratorProducesValidRfc9562AndRejectsUuidV4() {
        let earlier = TraVerseUuidV7Generator.generate(timestampMs: 1_700_000_000_000)
        let later = TraVerseUuidV7Generator.generate(timestampMs: 1_700_000_060_000)

        XCTAssertTrue(TraVerseUuidV7Generator.isValid(earlier), "Generated UUIDv7 must pass RFC 9562 validation: \(earlier)")
        XCTAssertTrue(TraVerseUuidV7Generator.isValid(later), "Generated UUIDv7 must pass RFC 9562 validation: \(later)")
        XCTAssertLessThan(earlier, later)
        XCTAssertEqual(Array(earlier)[14], "7")
        XCTAssertTrue(["8", "9", "a", "b"].contains(Array(earlier)[19]))

        let uuidV4 = UUID().uuidString.lowercased()
        XCTAssertFalse(TraVerseUuidV7Generator.isValid(uuidV4), "Foundation UUIDv4 must be rejected by UUIDv7 validator")
        XCTAssertFalse(TraVerseUuidV7Generator.isValid(earlier.uppercased()))
        XCTAssertFalse(TraVerseUuidV7Generator.isValid("018bc6d0-0000-7000-c000-000000000000"))
        XCTAssertFalse(TraVerseUuidV7Generator.isValid(""))
    }

    func testLocalImportFailsClosedWithoutNativeParserInsteadOfFakingRunning() async throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        forwarder.allowStartImport = false
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .importLocalBulkZip,
            intentForwarder: forwarder
        )
        store.bulkImport.phase = .idle

        let sampleFit = URL(fileURLWithPath: "/tmp/sunday-gravel.fit")
        await store.handleImportedActivityFiles([sampleFit])

        XCTAssertEqual(store.bulkImport.phase, .idle)
        XCTAssertNotNil(store.bulkImport.errorMessage)
    }

    func testFinishRideFailureStaysInHudAndUnwiredRouteGpxExportNeverConfirmsRideExport() async throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .mapHomeOffline,
            intentForwarder: forwarder
        )

        await store.exportQuestGpx()
        XCTAssertEqual(env.summary.confirmCalls, 0)
        XCTAssertNil(store.lastGpxExportStatus)
        XCTAssertNotNil(store.lastGpxExportError)

        store.startQuestRide(questTitle: "Проверка финализации")
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:00")
        store.finishActiveRide()
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.activeRide.phase, .finalizing)

        store.activeRide.phase = .paused
        store.activeRide.errorMessage = "Ошибка сохранения Ride в SQLite"
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(env.location.stopCalls, 0)

        let hudRoot = TraVerseRootView(store: store)
        XCTAssertNotNil(hudRoot.body)
        #if os(macOS)
        let renderer = ImageRenderer(content: hudRoot)
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        #endif

        XCTAssertEqual(TraVerseUiFormatters.formatElapsed(milliseconds: -500), "00:00")
        XCTAssertEqual(TraVerseUiFormatters.formatElapsed(milliseconds: 0), "00:00")
        XCTAssertEqual(TraVerseUiFormatters.formatElapsed(milliseconds: 65_000), "01:05")
        XCTAssertEqual(TraVerseUiFormatters.formatElapsed(milliseconds: 3_661_000), "1:01:01")
    }

    func testEmptyRideDiscardedStopsLocationAndAverageSpeedHandlesZeroDuration() throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .mapHomeDefault,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )

        store.startQuestRide(questTitle: "Короткий выезд")
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.activeRide.elapsedFormatted, "00:00")
        XCTAssertEqual(store.activeRide.distanceKmFormatted, "0.00")
        XCTAssertEqual(store.activeRide.avgSpeedKmhFormatted, "0.0")
        XCTAssertEqual(store.activeRide.newHexesFormatted, "000")
        XCTAssertEqual(store.activeRide.walSavedPointsCount, 0)

        store.finishActiveRide()
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        XCTAssertEqual(env.location.stopCalls, 0)
        XCTAssertEqual(env.ride.finishCalls, 1)

        // Tapping pause or finish again during .finalizing must be ignored so finalizing state is preserved
        store.toggleRidePause()
        store.finishActiveRide()
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        XCTAssertEqual(env.ride.pauseCalls, 0)
        XCTAssertEqual(env.ride.resumeCalls, 0)
        XCTAssertEqual(env.ride.finishCalls, 1)

        store.notifyRideDiscardedEmpty()
        XCTAssertEqual(store.activeRide.phase, .idle)
        XCTAssertEqual(env.location.stopCalls, 1)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)

        XCTAssertEqual(TraVerseUiFormatters.formatAverageSpeedKmh(distanceMeters: 0, elapsedActiveMs: 0), "0.0")
        XCTAssertEqual(TraVerseUiFormatters.formatAverageSpeedKmh(distanceMeters: 5000, elapsedActiveMs: 0), "0.0")
        XCTAssertEqual(TraVerseUiFormatters.formatAverageSpeedKmh(distanceMeters: .nan, elapsedActiveMs: 60_000), "0.0")
        XCTAssertEqual(TraVerseUiFormatters.formatAverageSpeedKmh(distanceMeters: 10_000, elapsedActiveMs: 1_800_000), "20.0")
        XCTAssertEqual(TraVerseUiFormatters.formatAverageSpeedKmh(distanceMeters: 14_200, elapsedActiveMs: 2_148_000), "23.8")
    }

    func testExistingPrivacyZoneLocksCenterAgainstSilentMove() {
        let provider = UiSpyMapViewportProvider()
        let originalCenter = RedactedGeoPoint(latDeg: 52.3702, lonDeg: 4.8952)
        let movedCenter = RedactedGeoPoint(latDeg: 48.8566, lonDeg: 2.3522)

        let store = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            mapViewportProvider: provider,
            privacyZone: PrivacyZoneUiSnapshot(
                selectedCenter: originalCenter,
                isExistingZoneCenterLocked: true
            )
        )

        let root = TraVerseRootView(store: store)
        #if os(macOS)
        let renderer = ImageRenderer(content: root)
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        XCTAssertNil(provider.lastSelectCallback)
        #endif

        store.selectPrivacyZoneCenter(movedCenter)
        XCTAssertEqual(store.privacyZone.selectedCenter, originalCenter)
        XCTAssertNotNil(store.privacyZone.errorMessage)
    }

    func testGpsLostHudAllowsReturnToActiveHudAndCleanPostRideHidesQuarantine() {
        let store = TraVerseUiStore(
            initialRoute: .rideHudGpsLostTunnel,
            postRide: PostRideSummaryUiSnapshot(
                quarantinedSegmentCount: 0,
                canOverrideDescent: false,
                quarantinedTailKm: nil,
                quarantinedSpeedKmh: nil,
                integrity: .clean
            )
        )

        XCTAssertFalse(store.postRide.hasQuarantinedSegments)
        let tunnelRoot = TraVerseRootView(store: store)
        #if os(macOS)
        let tunnelRenderer = ImageRenderer(content: tunnelRoot)
        tunnelRenderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(tunnelRenderer.cgImage)
        #endif

        store.navigate(to: .rideHudActiveSunlight)
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)

        store.navigate(to: .postRideAntiCheat)
        let cleanPostRideRoot = TraVerseRootView(store: store)
        #if os(macOS)
        let postRideRenderer = ImageRenderer(content: cleanPostRideRoot)
        postRideRenderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(postRideRenderer.cgImage)
        #endif

        let quarantinedSnapshot = PostRideSummaryUiSnapshot(
            quarantinedSegmentCount: 2,
            canOverrideDescent: true,
            quarantinedTailKm: nil,
            quarantinedSpeedKmh: nil,
            integrity: .trimmedMotorized
        )
        XCTAssertTrue(quarantinedSnapshot.hasQuarantinedSegments)
    }

    func testLiveRideClearsPreviewManeuverAndScreenLockBlocksRideControls() throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .mapHomeDefault,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )

        store.startQuestRide(questTitle: "Утренний выезд")
        XCTAssertNil(store.activeRide.maneuverDistanceText)
        XCTAssertNil(store.activeRide.maneuverInstructionText)
        XCTAssertEqual(store.activeRide.toQuestGoalKmFormatted, "--")
        XCTAssertFalse(store.activeRide.isScreenLocked)

        let initialVoice = store.activeRide.isVoiceGuidanceEnabled
        let initialProgress = store.activeRide.progressFraction

        store.toggleRideScreenLock()
        XCTAssertTrue(store.activeRide.isScreenLocked)

        store.toggleRidePause()
        store.toggleRideVoiceGuidance()
        store.updateRideProgressScrubber(0.95)
        store.finishActiveRide()

        XCTAssertEqual(store.activeRide.phase, .recording)
        XCTAssertEqual(env.ride.pauseCalls, 0)
        XCTAssertEqual(env.ride.finishCalls, 0)
        XCTAssertEqual(store.activeRide.isVoiceGuidanceEnabled, initialVoice)
        XCTAssertEqual(store.activeRide.progressFraction, initialProgress, accuracy: 0.0001)

        let lockedHudRoot = TraVerseRootView(store: store)
        #if os(macOS)
        let renderer = ImageRenderer(content: lockedHudRoot)
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        #endif

        store.toggleRideScreenLock()
        XCTAssertFalse(store.activeRide.isScreenLocked)
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .paused)
        XCTAssertEqual(env.ride.pauseCalls, 1)
    }

    func testRegionPackDownloadRetryFailsClosedWhenUnwiredOrError() async throws {
        enum PackError: Error { case networkLost }

        let env = try makeTestGraph()
        defer { env.graph.close() }

        let unwiredStore = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .onboardingRegionPack
        )
        await unwiredStore.retryRegionPackDownload()
        XCTAssertTrue(unwiredStore.atlasMap.hasOfflineDownloadInterruption)
        XCTAssertNotNil(unwiredStore.atlasMap.errorMessage)
        XCTAssertEqual(env.atlas.loadCalls, 0)

        let failingPort = UiSpyRegionPackDownloadPort(result: .failure(PackError.networkLost))
        let failingStore = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .onboardingRegionPack,
            regionPackDownloadPort: failingPort
        )
        await failingStore.retryRegionPackDownload()
        XCTAssertEqual(failingPort.resumedPacks.count, 1)
        XCTAssertTrue(failingStore.atlasMap.hasOfflineDownloadInterruption)
        XCTAssertNotNil(failingStore.atlasMap.errorMessage)
        XCTAssertEqual(env.atlas.loadCalls, 0)
    }

    func testAsyncRideStartFailureStopsGpsReturnsToAtlasAndBackupViewExitsToAtlas() throws {
        let env = try makeTestGraph()
        defer { env.graph.close() }

        let forwarder = UiSpyIntentForwarder()
        let store = TraVerseUiStore(
            appGraph: env.graph,
            initialRoute: .mapHomeDefault,
            intentForwarder: forwarder,
            privacyZone: .liveEmpty
        )

        store.startQuestRide(questTitle: "Тест отказа старта")
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(env.location.startCalls, 1)
        XCTAssertEqual(env.location.stopCalls, 0)

        store.notifyRideStartFailed(message: "Не удалось открыть WAL-файл заезда")
        XCTAssertEqual(store.activeRide.phase, .idle)
        XCTAssertEqual(env.location.stopCalls, 1)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(store.atlasMap.errorMessage, "Не удалось открыть WAL-файл заезда")

        store.navigate(to: .settingsBackupManualZip)
        XCTAssertEqual(store.currentRoute, .settingsBackupManualZip)
        let backupRoot = TraVerseRootView(store: store)
        #if os(macOS)
        let renderer = ImageRenderer(content: backupRoot.environment(\.tvSnapshotDisableScroll, true))
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        #endif
        store.navigate(to: .mapHomeDefault)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
    }

    func testCyclingEdgeCasesPrivacyRadiusClampLocationDeniedAndSunlightOpacity() throws {
        let env = try makeTestGraph(locationStatus: .denied)
        defer { env.graph.close() }

        let store = TraVerseUiStore(appGraph: env.graph, initialRoute: .mapHomeDefault)
        XCTAssertEqual(store.atlasMap.locationAuthorization, .denied)

        store.updatePrivacyZoneRadius(normalizedValue: -0.5)
        XCTAssertEqual(store.privacyZone.radiusMeters, 500)
        XCTAssertEqual(store.privacyZone.formattedRadiusLower, "500 м")

        store.updatePrivacyZoneRadius(normalizedValue: 1.5)
        XCTAssertEqual(store.privacyZone.radiusMeters, 3000)
        XCTAssertEqual(store.privacyZone.formattedRadiusLower, "3 км")

        let sunlightRecipe = TvGlassSurfaceRecipe.resolve(
            themeMode: TraVerseScreenRoute.rideHudActiveSunlight.defaultThemeMode,
            preference: .ios26Glass,
            reduceTransparency: false
        )
        XCTAssertTrue(sunlightRecipe.requiresOpaqueBacking)
        XCTAssertEqual(sunlightRecipe.tintOpacity, 1.0, accuracy: 0.001)

        store.postRide.isSocialShareEligible = false
        store.currentRoute = .postRideShareCard
        let postcardRoot = TraVerseRootView(store: store)
        XCTAssertNotNil(postcardRoot.body)
        #if os(macOS)
        let renderer = ImageRenderer(content: postcardRoot.environment(\.tvSnapshotDisableScroll, true))
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage)
        #endif
    }

    func testDynamicType200PercentStressRendersKeyScreensCleanly() {
        let store = TraVerseUiStore(initialRoute: .rideHudActiveSunlight)
        for route in [
            TraVerseScreenRoute.onboardingTrialSoftSkip,
            .mapHomeDefault,
            .rideHudActiveSunlight,
            .settingsBackupManualZip,
            .paywallProFreeComparison,
        ] {
            store.currentRoute = route
            let view = TraVerseRootView(store: store)
            XCTAssertNotNil(view.body)
            #if os(macOS)
            let renderer = ImageRenderer(content: view.dynamicTypeSize(.accessibility3))
            renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
            XCTAssertNotNil(renderer.cgImage, "Failed to render 200% Dynamic Type for \(route.rawValue)")
            #endif
        }
    }

    #if os(macOS) && canImport(AppKit) && canImport(ImageIO)
    func testExportIosUiScreenSnapshotsWhenEnabled() throws {
        guard let dirPath = ProcessInfo.processInfo.environment["TV_EXPORT_IOS_UI_SNAPSHOTS_DIR"],
              !dirPath.isEmpty else {
            return
        }

        let outputDir = URL(fileURLWithPath: dirPath, isDirectory: true)
        try FileManager.default.createDirectory(at: outputDir, withIntermediateDirectories: true)

        let presets: [(String, TraVerseScreenRoute, TvThemeMode?, DynamicTypeSize)] = [
            ("01-flow1-onboarding-welcome.png", .onboardingWelcome, nil, .large),
            ("02-flow1-onboarding-trial.png", .onboardingTrialSoftSkip, nil, .large),
            ("03-flow2-map-home-light.png", .mapHomeDefault, .atlasLight, .large),
            ("04-flow2-map-home-dark.png", .mapHomeDark, .atlasDark, .large),
            ("05-flow2-map-relief.png", .mapReliefModeToggle, .atlasLight, .large),
            ("06-flow3-ride-hud-sunlight.png", .rideHudActiveSunlight, .sunlightHud, .large),
            ("07-flow3-postride-sharecard.png", .postRideShareCard, .atlasDark, .large),
            ("08-flow4-garage-bike.png", .garageBikeDetail, .atlasLight, .large),
            ("09-flow4-backup-manual-zip.png", .settingsBackupManualZip, .atlasLight, .large),
            ("10-flow5-paywall-offer.png", .paywallProOffer, .atlasLight, .large),
            ("11-flow5-paywall-comparison.png", .paywallProFreeComparison, .atlasLight, .large),
            ("12-stress-sunlight-200pct.png", .rideHudActiveSunlight, .sunlightHud, .accessibility3),
        ]

        let viewportWidth = CGFloat(390)
        let viewportHeight = CGFloat(844)

        for (filename, route, modeOverride, dynamicType) in presets {
            let store = TraVerseUiStore(
                initialRoute: route,
                themeModeOverride: modeOverride,
                surfaceGlassPreference: .opaqueFallback,
                overrideReduceTransparency: true
            )
            let content = TraVerseRootView(store: store)
                .environment(\.tvSnapshotDisableScroll, true)
                .dynamicTypeSize(dynamicType)
                .transaction { transaction in
                    transaction.disablesAnimations = true
                }

            let renderer = ImageRenderer(content: content)
            renderer.proposedSize = ProposedViewSize(width: viewportWidth, height: viewportHeight)
            renderer.scale = 2.0

            guard let cgImage = renderer.cgImage else {
                XCTFail("Failed to render snapshot \(filename)")
                continue
            }

            let destinationURL = outputDir.appendingPathComponent(filename)
            guard let destination = CGImageDestinationCreateWithURL(
                destinationURL as CFURL,
                "public.png" as CFString,
                1,
                nil
            ) else {
                XCTFail("Failed to create PNG destination for \(filename)")
                continue
            }
            CGImageDestinationAddImage(destination, cgImage, nil)
            XCTAssertTrue(CGImageDestinationFinalize(destination), "Failed to finalize PNG \(filename)")
        }
    }
    #endif

    func testLegalLinksDefaultToCanonicalHttpsUrlsAndRejectInvalidOverrides() {
        XCTAssertEqual(TraVerseLegalLinks.privacyPolicyURL().absoluteString, "https://traverse-bike.pages.dev/privacy")
        XCTAssertEqual(TraVerseLegalLinks.termsOfUseURL().absoluteString, "https://traverse-bike.pages.dev/terms")

        XCTAssertEqual(
            TraVerseLegalLinks.privacyPolicyURL(overrideRaw: "https://legal.traverse.bike/privacy").absoluteString,
            "https://legal.traverse.bike/privacy"
        )
        XCTAssertEqual(
            TraVerseLegalLinks.termsOfUseURL(overrideRaw: "https://legal.traverse.bike/terms").absoluteString,
            "https://legal.traverse.bike/terms"
        )

        // Non-HTTPS or blank overrides must safely fall back to canonical HTTPS defaults
        XCTAssertEqual(
            TraVerseLegalLinks.privacyPolicyURL(overrideRaw: "http://traverse.bike/privacy").absoluteString,
            "https://traverse-bike.pages.dev/privacy"
        )
        XCTAssertEqual(
            TraVerseLegalLinks.termsOfUseURL(overrideRaw: "   ").absoluteString,
            "https://traverse-bike.pages.dev/terms"
        )
    }
}
