import CoreLocation
import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

private final class Issue179SpyLocationManager: LocationManagerControlling, @unchecked Sendable {
    weak var delegate: CLLocationManagerDelegate?
    var desiredAccuracy: CLLocationAccuracy = 0
    var distanceFilter: CLLocationDistance = 0
    var authorizationStatus: CLAuthorizationStatus
    var accuracyAuthorization: CLAccuracyAuthorization
    private(set) var whenInUseRequests = 0
    private(set) var alwaysRequests = 0
    private(set) var startCalls = 0
    private(set) var stopCalls = 0
    private(set) var configuredAllowsBackground: [Bool] = []

    init(
        status: CLAuthorizationStatus = .notDetermined,
        accuracy: CLAccuracyAuthorization = .fullAccuracy
    ) {
        self.authorizationStatus = status
        self.accuracyAuthorization = accuracy
    }

    func requestWhenInUseAuthorization() { whenInUseRequests += 1 }
    func requestAlwaysAuthorization() { alwaysRequests += 1 }
    func startUpdatingLocation() { startCalls += 1 }
    func stopUpdatingLocation() { stopCalls += 1 }
    func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {
        configuredAllowsBackground.append(allowsBackgroundUpdates)
    }
}

private final class Issue179StubBundle: Bundle, @unchecked Sendable {
    private let modes: [String]?
    init(modes: [String]? = nil) {
        self.modes = modes
        super.init()
    }
    override func object(forInfoDictionaryKey key: String) -> Any? {
        key == "UIBackgroundModes" ? modes : nil
    }
}

private struct Issue179StubCore: NativeCoreBridging {
    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }
    func close() {}
    func openWal(path: String) throws -> UInt64 { 1 }
    func closeWal(handle: UInt64) throws {}
}

private struct Issue179StubHk: HealthKitPort { func purgeAllHealthKitData() {} }
private struct Issue179StubRc: RevenueCatEntitlementPort { func fetchRemoteCustomerIdIfOnline() async -> String? { nil } }
private struct Issue179StubRedactor: RedactorPort { func redactMessage(_ raw: String) -> String { raw } }

private final class Issue179StubScreen: AtlasMapScreenPort, ActiveRideHudScreenPort, PostRideSummaryScreenPort,
    BulkImportScreenPort, PrivacyZoneScreenPort, BikeGarageScreenPort, PaywallScreenPort, @unchecked Sendable {
    let screenIdentifier = "Issue179Stub"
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

private final class Issue179FreeBillingPort: TraVerseBillingPort, @unchecked Sendable {
    let isConfigured = false
    let anonymousAppUserId = "anon-issue179-user"
    func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
    func fetchRemoteSnapshot() async -> BillingRemoteSnapshot? { nil }
    func fetchStorefront() async -> BillingStorefrontSnapshot { .offlineDefault }
    func purchase(sku: BillingSkuId) async -> BillingPurchaseResult { .cancelled }
    func restorePurchases() async -> BillingPurchaseResult { .cancelled }
    func logOut() async -> BillingRemoteSnapshot? { nil }
    func refreshAndReconcile(isRideActive: Bool, annualPriceDisplay: String?) async -> BillingEntitlementReconciliation {
        BillingEntitlementReconciliation(
            accessState: .free,
            updatedState: BillingPersistedEntitlementState(),
            effectiveNowEpochMs: 1_700_000_000_000,
            graceUntilEpochMs: nil,
            trialReminderAtEpochMs: nil,
            activeRideDowngradeDeferred: false,
            showOfflineRecheckBanner: false,
            showFoundingLifetimeOffer: false
        )
    }
    func syncTrialReminder(accessState: BillingAccessState, trialReminderAtEpochMs: Int64?, annualPriceDisplay: String?) async {}
}

final class Issue179RealDeviceGpsFogNavDevProTests: XCTestCase {
    private func makeGraph(locationSession: any LocationSessionPort) throws -> TraVerseAppGraph {
        let base = FileManager.default.temporaryDirectory
            .appendingPathComponent("issue179-\(UUID().uuidString)", isDirectory: true)
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: base)
        let screen = Issue179StubScreen()
        return try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: Issue179StubCore(),
            locationSession: locationSession,
            healthKit: Issue179StubHk(),
            entitlements: Issue179StubRc(),
            redactor: Issue179StubRedactor(),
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

    // MARK: - 1. GPS Prompt on Atlas, Foreground Location Tracking, Blue Dot & Real-Location Recenter

    @MainActor
    func testWelcomeNeverPromptsGpsWhileEnteringAtlasPromptsAndStartsForegroundTracking() throws {
        final class FixRecorder: @unchecked Sendable {
            private let lock = NSLock()
            private var _walCount = 0
            private var _foreground: [RedactedGeoPoint] = []
            var walCount: Int { lock.withLock { _walCount } }
            var foreground: [RedactedGeoPoint] { lock.withLock { _foreground } }
            func recordWal() { lock.withLock { _walCount += 1 } }
            func recordForeground(_ pt: RedactedGeoPoint) { lock.withLock { _foreground.append(pt) } }
        }
        let manager = Issue179SpyLocationManager(status: .notDetermined)
        let recorder = FixRecorder()
        let adapter = LiveCoreLocationAdapter(
            manager: manager,
            bundle: Issue179StubBundle(),
            onAcceptedFix: { _ in recorder.recordWal() },
            onUserLocationUpdate: { pt in recorder.recordForeground(pt) }
        )
        let graph = try makeGraph(locationSession: adapter)
        defer { graph.close() }

        let tempPacks = FileManager.default.temporaryDirectory.appendingPathComponent("issue179-packs-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: tempPacks, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tempPacks) }
        let mapProvider = LiveMapLibreViewportProvider(regionPacksRoot: tempPacks)

        let store = TraVerseUiStore(
            appGraph: graph,
            initialRoute: .onboardingWelcome,
            mapViewportProvider: mapProvider
        )
        XCTAssertEqual(manager.whenInUseRequests, 0, "Welcome must NOT trigger GPS permission prompt")
        XCTAssertFalse(store.makeMapViewportContext(for: .atlasCorridor).isLocationAuthorized)

        // Even explicit requestLocationAuthorizationAndStartForegroundTrackingIfNeeded during onboarding is guarded.
        store.requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        XCTAssertEqual(manager.whenInUseRequests, 0)

        // Entering Atlas Home actively requests WhenInUse authorization.
        store.navigate(to: .mapHomeDefault)
        XCTAssertEqual(manager.whenInUseRequests, 1)
        XCTAssertTrue(adapter.isMonitoringForegroundLocation)

        // Granting authorization automatically starts foreground CLLocation updates and enables blue dot.
        #if os(iOS)
        let granted: CLAuthorizationStatus = .authorizedWhenInUse
        #else
        let granted: CLAuthorizationStatus = .authorizedAlways
        #endif
        manager.authorizationStatus = granted
        adapter.handleAuthorizationChange(status: granted, accuracy: .fullAccuracy)
        store.handleLiveLocationAuthorizationChange(.authorizedWhenInUse, accuracy: .full)

        XCTAssertEqual(manager.startCalls, 1)
        XCTAssertTrue(store.makeMapViewportContext(for: .atlasCorridor).isLocationAuthorized)
        XCTAssertTrue(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .atlasCorridor, isLocationAuthorized: true))

        // Live CLLocation updates latestUserLocation without touching WAL recording.
        let realFix = CLLocation(
            coordinate: CLLocationCoordinate2D(latitude: 55.8321, longitude: 37.4412),
            altitude: 150.0,
            horizontalAccuracy: 8.0,
            verticalAccuracy: 5.0,
            course: 0.0,
            speed: 0.0,
            timestamp: Date()
        )
        adapter.locationManager(CLLocationManager(), didUpdateLocations: [realFix])
        XCTAssertEqual(recorder.walCount, 0, "Passive foreground tracking must not emit WAL fixes")
        XCTAssertEqual(recorder.foreground.count, 1)
        let pt = try XCTUnwrap(recorder.foreground.first)
        store.handleLiveUserLocationUpdate(pt)
        XCTAssertEqual(store.latestUserLocation, pt)
        XCTAssertEqual(mapProvider.latestUserLocation, pt)

        // Recenter target resolves to real user GPS, NOT hardcoded Moscow Center.
        let target = LiveMapLibreViewportProvider.resolveRecenterTarget(
            mapUserLocation: nil,
            latestUserLocation: mapProvider.latestUserLocation,
            fallbackCenter: LiveMapLibreViewportProvider.defaultOverviewCenter
        )
        XCTAssertTrue(target.usedRealLocation)
        XCTAssertEqual(target.coordinate, pt)
    }

    @MainActor
    func testDeniedGpsShowsErrorAndOpenAppSettingsInvokesAction() throws {
        let manager = Issue179SpyLocationManager(status: .denied)
        let adapter = LiveCoreLocationAdapter(manager: manager, bundle: Issue179StubBundle())
        let graph = try makeGraph(locationSession: adapter)
        defer { graph.close() }

        let store = TraVerseUiStore(appGraph: graph, initialRoute: .mapHomeDefault)
        var openedSettingsCount = 0
        store.onOpenAppSettings = { openedSettingsCount += 1 }

        store.recenterMap()
        XCTAssertEqual(store.atlasMap.locationAuthorization, .denied)
        XCTAssertNotNil(store.atlasMap.errorMessage)
        XCTAssertTrue(store.atlasMap.errorMessage?.contains("Настройки") == true)

        store.openAppSettings()
        XCTAssertEqual(openedSettingsCount, 1)
    }

    // MARK: - 2. Quest Origin (Inside vs Outside Installed Pack BBox) & HUD Remaining Distance

    func testQuestOriginUsesUserLocationInsidePackBBoxAndReportsHonestLabelOutsideBBox() {
        let moscowCenterBBox = (minLat: 55.70, maxLat: 55.79, minLon: 37.52, maxLon: 37.68)
        let packCenter = RedactedGeoPoint(latDeg: 55.745, lonDeg: 37.600)

        let insideUser = RedactedGeoPoint(latDeg: 55.758, lonDeg: 37.622)
        let insideResult = QuestRouteMetricsCalculator.resolveQuestOrigin(
            userLocation: insideUser,
            packBBox: moscowCenterBBox,
            packCenter: packCenter,
            packDisplayName: "Moscow Center"
        )
        XCTAssertTrue(insideResult.isUsingUserLocation)
        XCTAssertEqual(insideResult.origin, insideUser)
        XCTAssertEqual(insideResult.badgeText, "Квест от вашей геопозиции")

        // Outer Moscow (e.g. northern district outside TTK bbox [55.70..55.79, 37.52..37.68])
        let outerMoscowUser = RedactedGeoPoint(latDeg: 55.850, lonDeg: 37.480)
        let outsideResult = QuestRouteMetricsCalculator.resolveQuestOrigin(
            userLocation: outerMoscowUser,
            packBBox: moscowCenterBBox,
            packCenter: packCenter,
            packDisplayName: "Moscow Center"
        )
        XCTAssertFalse(outsideResult.isUsingUserLocation)
        XCTAssertEqual(outsideResult.origin, packCenter)
        XCTAssertTrue(outsideResult.badgeText.contains("вы вне зоны Moscow Center"))

        let noGpsResult = QuestRouteMetricsCalculator.resolveQuestOrigin(
            userLocation: nil,
            packBBox: moscowCenterBBox,
            packCenter: packCenter,
            packDisplayName: "Moscow Center"
        )
        XCTAssertFalse(noGpsResult.isUsingUserLocation)
        XCTAssertEqual(noGpsResult.origin, packCenter)
        XCTAssertTrue(noGpsResult.badgeText.contains("Квест от центра пака"))
    }

    @MainActor
    func testActiveRideHudDisplaysLiveRemainingQuestDistanceInsteadOfDashes() throws {
        // Straight ~2.22 km north-bound quest route in Moscow Center
        let route: [RedactedGeoPoint] = [
            RedactedGeoPoint(latDeg: 55.7400, lonDeg: 37.6200),
            RedactedGeoPoint(latDeg: 55.7500, lonDeg: 37.6200),
            RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6200),
        ]
        let totalMeters = try XCTUnwrap(QuestRouteMetricsCalculator.remainingDistanceMeters(from: nil, along: route))
        XCTAssertEqual(totalMeters, 2224.0, accuracy: 30.0)

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        store.setActiveQuestRoute(route, totalDistanceMeters: totalMeters)
        store.handleLiveUserLocationUpdate(route[0])

        store.startQuestRide(questTitle: "Северный коридор")
        XCTAssertNotEqual(store.activeRide.toQuestGoalKmFormatted, "--", "HUD must show real km to quest goal")
        XCTAssertEqual(store.activeRide.toQuestGoalKmFormatted, "2.2")

        // Rider moves halfway along the quest route -> remaining drops to ~1.1 km
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_112.0,
            elapsedMs: 180_000,
            newHexCount: 8,
            currentLocation: route[1]
        )
        XCTAssertEqual(store.activeRide.toQuestGoalKmFormatted, "1.1")
        XCTAssertEqual(store.activeRide.progressFraction, 0.5, accuracy: 0.05)

        // Rider reaches quest destination -> 0.0 km remaining
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_224.0,
            elapsedMs: 360_000,
            newHexCount: 16,
            currentLocation: route[2]
        )
        XCTAssertEqual(store.activeRide.toQuestGoalKmFormatted, "0.0")
        XCTAssertEqual(store.activeRide.progressFraction, 1.0, accuracy: 0.05)

        // Off-route rider (~1.1 km east of goal) still gets straight-line remaining km instead of "--"
        let offRoutePoint = RedactedGeoPoint(latDeg: 55.7600, lonDeg: 37.6380)
        store.handleLiveWalFixRecorded(
            distanceMeters: 2_500.0,
            elapsedMs: 420_000,
            newHexCount: 18,
            currentLocation: offRoutePoint
        )
        XCTAssertNotEqual(store.activeRide.toQuestGoalKmFormatted, "--")
        XCTAssertGreaterThan(Double(store.activeRide.toQuestGoalKmFormatted) ?? 0.0, 0.8)

        store.finishActiveRide()
    }

    // MARK: - 3. Fog of War Real-Time Pan / Pinch-Zoom Overscan Coverage

    @MainActor
    func testFogViewportCoveragePolicyOverscansAndRefreshesMidGestureOnPanZoomAndLod() throws {
        let initialVisible = GeoBoundingBox(minLat: 55.740, maxLat: 55.760, minLon: 37.600, maxLon: 37.630)
        let expanded = FogViewportCoveragePolicy.expandedBounds(for: initialVisible)

        XCTAssertLessThan(expanded.minLat, initialVisible.minLat - 0.03)
        XCTAssertGreaterThan(expanded.maxLat, initialVisible.maxLat + 0.03)
        XCTAssertLessThan(expanded.minLon, initialVisible.minLon - 0.05)
        XCTAssertGreaterThan(expanded.maxLon, initialVisible.maxLon + 0.05)

        // Small pan inside expanded bounds does NOT spam fog-prep.
        let smallPan = GeoBoundingBox(minLat: 55.745, maxLat: 55.765, minLon: 37.610, maxLon: 37.640)
        XCTAssertFalse(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: smallPan,
                zoom: 14.0,
                coveredBounds: expanded,
                lastZoom: 14.0
            )
        )

        // Panning past expanded coverage edge immediately triggers mid-gesture submission.
        let farPan = GeoBoundingBox(minLat: 55.740, maxLat: 55.760, minLon: 37.700, maxLon: 37.730)
        XCTAssertTrue(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: farPan,
                zoom: 14.0,
                coveredBounds: expanded,
                lastZoom: 14.0
            )
        )

        // Pinch-zoom delta >= 1.25 immediately triggers mid-gesture submission.
        XCTAssertTrue(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: initialVisible,
                zoom: 12.5,
                coveredBounds: expanded,
                lastZoom: 14.0
            )
        )

        // Crossing LOD threshold (z10) triggers mid-gesture submission even for small zoom step.
        XCTAssertTrue(
            FogViewportCoveragePolicy.shouldSubmitDuringGesture(
                visible: initialVisible,
                zoom: 9.8,
                coveredBounds: expanded,
                lastZoom: 10.2
            )
        )

        // B10: Dead AtlasFogViewport / submitIfNeededForGesture removed; LiveMapLibreViewportProvider updates live corridor without full-city pan rebuilds.
        let tmpRoot = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: tmpRoot)
        let liveCell = FogCellInput(cellId: 0x8a11aa634807fff, parentBucketId: 0x8711aa634ffffff, centerLat: 55.7558, centerLon: 37.6173)
        provider.updateLiveRideOverlay(sessionCells: [liveCell], liveTrack: [RedactedGeoPoint(latDeg: 55.7550, lonDeg: 37.6160), RedactedGeoPoint(latDeg: 55.7560, lonDeg: 37.6180)])
        XCTAssertEqual(provider.liveSessionCells.count, 1)
        XCTAssertFalse(provider.cachedOrBuildLiveSessionFogUnionGeometry().revealedHoles.isEmpty)
    }

    // MARK: - 4. DevPro Debug vs Production Release Split

    @MainActor
    func testDevProUnlockVsProductionReleaseEntitlementGatingAndProjectYmlSplit() async throws {
        // Production/SwiftPM default MUST have compile-time DevPro unlock OFF.
        XCTAssertFalse(TraVerseBuildEntitlementPolicy.isCompileTimeDevProUnlockEnabled)

        // Production Free store stays Free after billing reconciliation.
        let freeStore = TraVerseUiStore(
            isDevProUnlockActive: false,
            billingPort: Issue179FreeBillingPort(),
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            paywall: .liveEmpty
        )
        XCTAssertFalse(freeStore.effectiveHasProAccess)
        XCTAssertEqual(freeStore.paywall.accessTier, .free)
        XCTAssertEqual(freeStore.bikeGarage.accessTier, .free)
        XCTAssertEqual(freeStore.privacyZone.accessTier, .free)
        await freeStore.loadPaywallState()
        XCTAssertFalse(freeStore.effectiveHasProAccess)
        XCTAssertEqual(freeStore.paywall.accessTier, .free)

        // Debug/DevPro store unlocks Pro across Paywall, Garage, and Privacy Zone even when billing returns Free.
        let devProStore = TraVerseUiStore(
            isDevProUnlockActive: true,
            billingPort: Issue179FreeBillingPort(),
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            paywall: .liveEmpty
        )
        XCTAssertTrue(devProStore.effectiveHasProAccess)
        XCTAssertEqual(devProStore.paywall.accessTier, .proActive)
        XCTAssertEqual(devProStore.bikeGarage.accessTier, .proActive)
        XCTAssertEqual(devProStore.privacyZone.accessTier, .proActive)
        XCTAssertTrue(devProStore.privacyZone.canCreateMore)
        await devProStore.loadPaywallState()
        XCTAssertTrue(devProStore.effectiveHasProAccess)
        XCTAssertEqual(devProStore.paywall.accessTier, .proActive)

        // Verify project.yml keeps TRAVERSE_DEV_PRO_UNLOCK in Debug & optimized DevPro, and strictly OFF in Release.
        let repoRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let projectYml = try String(
            contentsOf: repoRoot.appendingPathComponent("apps/ios/TraVerseApp/project.yml"),
            encoding: .utf8
        )
        XCTAssertTrue(projectYml.contains("DevPro: release"), "Top-level DevPro config must inherit release optimization defaults")
        XCTAssertTrue(projectYml.contains("DEBUG TRAVERSE_DEV_PRO_UNLOCK"))
        let devProTargetSection = projectYml.components(separatedBy: "        DevPro:").dropFirst().first ?? ""
        let devProBlock = devProTargetSection.components(separatedBy: "        Release:").first ?? ""
        XCTAssertTrue(devProBlock.contains("SWIFT_OPTIMIZATION_LEVEL: -O"), "DevPro must compile Swift with -O")
        XCTAssertTrue(devProBlock.contains("SWIFT_COMPILATION_MODE: wholemodule"), "DevPro must use wholemodule")
        XCTAssertTrue(devProBlock.contains("TRAVERSE_DEV_PRO_UNLOCK"), "DevPro must enable TRAVERSE_DEV_PRO_UNLOCK")
        XCTAssertFalse(devProBlock.contains("DEBUG"), "DevPro must not define DEBUG")
        XCTAssertTrue(devProBlock.contains("releaseFramework"), "DevPro must link KMP releaseFramework")

        let schemeDevProSection = projectYml.components(separatedBy: "  TraVerseApp-DevPro:").dropFirst().first ?? ""
        XCTAssertTrue(schemeDevProSection.contains("config: DevPro"), "TraVerseApp-DevPro scheme must run/archive in DevPro config")
        XCTAssertFalse(schemeDevProSection.contains("config: Debug"), "TraVerseApp-DevPro scheme must not use unoptimized Debug config")

        // Verify settings.base for TraVerseApp never sets TRAVERSE_DEV_PRO_UNLOCK or DEBUG.
        let targetTraVerseSection = projectYml.components(separatedBy: "\n  TraVerseApp:").dropFirst().first ?? ""
        let baseSettingsSection = targetTraVerseSection.components(separatedBy: "\n      base:").dropFirst().first ?? ""
        let baseSettingsBlock = baseSettingsSection.components(separatedBy: "\n      configs:").first ?? ""
        XCTAssertFalse(baseSettingsBlock.isEmpty, "Expected TraVerseApp settings.base block in project.yml")
        XCTAssertFalse(baseSettingsBlock.contains("TRAVERSE_DEV_PRO_UNLOCK"), "settings.base MUST NOT enable TRAVERSE_DEV_PRO_UNLOCK")
        XCTAssertFalse(baseSettingsBlock.contains("DEBUG"), "settings.base MUST NOT enable DEBUG")

        // Verify primary App Store scheme TraVerseApp archives strictly with config: Release.
        let schemesSection = projectYml.components(separatedBy: "\nschemes:").dropFirst().first ?? ""
        let mainSchemeSection = schemesSection.components(separatedBy: "\n  TraVerseApp:").dropFirst().first ?? ""
        let mainSchemeBlock = mainSchemeSection.components(separatedBy: "\n  TraVerseApp-DevPro:").first ?? ""
        let archiveSection = mainSchemeBlock.components(separatedBy: "\n    archive:").dropFirst().first ?? ""
        let archiveLines = archiveSection.components(separatedBy: .newlines).prefix(3).joined(separator: "\n")
        XCTAssertTrue(archiveLines.contains("config: Release"), "TraVerseApp scheme must archive with config: Release")
        XCTAssertFalse(archiveLines.contains("config: DevPro"), "TraVerseApp scheme must NOT archive with DevPro")
        XCTAssertFalse(archiveLines.contains("config: Debug"), "TraVerseApp scheme must NOT archive with Debug")

        // Every Release: block in project.yml must strictly exclude TRAVERSE_DEV_PRO_UNLOCK and DEBUG.
        let releaseSections = projectYml.components(separatedBy: "        Release:").dropFirst()
        XCTAssertFalse(releaseSections.isEmpty, "Expected target Release config block in project.yml")
        for section in releaseSections {
            let releaseLines = section.components(separatedBy: .newlines).prefix(5).joined(separator: "\n")
            XCTAssertFalse(releaseLines.contains("TRAVERSE_DEV_PRO_UNLOCK"), "Release config MUST NOT enable TRAVERSE_DEV_PRO_UNLOCK")
            XCTAssertFalse(releaseLines.contains("DEBUG"), "Release config MUST NOT enable DEBUG")
        }
    }

    // MARK: - 5. Navigation Tab Bar, Back Stack, Light/Dark Symmetry & Clean Garage

    @MainActor
    func testTabBarVisibilityBackNavigationStackAndCleanGarageWithoutPlaceholder() throws {
        let store = TraVerseUiStore(initialRoute: .onboardingWelcome)
        XCTAssertFalse(store.showsBottomTabBar, "Tab Bar must be hidden during Onboarding")
        XCTAssertFalse(store.showsBackButton)

        // Entering Atlas shows Tab Bar.
        store.navigate(to: .mapHomeDefault)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertEqual(store.activePrimaryTab, .atlas)
        XCTAssertFalse(store.showsBackButton)

        // Switching to Dark Atlas updates preferredAtlasRoute; switching tabs and returning keeps Dark Atlas!
        store.navigate(to: .mapHomeDark)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertEqual(store.preferredAtlasRoute, .mapHomeDark)

        store.selectTab(.garage)
        XCTAssertEqual(store.currentRoute, .garageBikeDetail)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertEqual(store.activePrimaryTab, .garage)

        store.selectTab(.importBackup)
        XCTAssertEqual(store.currentRoute, .dataHub)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertEqual(store.activePrimaryTab, .data)

        store.selectTab(.settings)
        XCTAssertEqual(store.currentRoute, .settingsHub)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertEqual(store.activePrimaryTab, .settings)

        store.selectTab(.atlas)
        XCTAssertEqual(store.currentRoute, .mapHomeDark)

        // Secondary screens push onto navigationHistory and pop cleanly via navigateBack().
        store.navigate(to: .paywallProOffer)
        XCTAssertTrue(store.showsBackButton)
        XCTAssertFalse(store.showsBottomTabBar)
        store.navigate(to: .paywallProFreeComparison)
        XCTAssertTrue(store.showsBackButton)

        store.navigateBack()
        XCTAssertEqual(store.currentRoute, .paywallProOffer)
        store.navigateBack()
        XCTAssertEqual(store.currentRoute, .mapHomeDark)

        // Active Ride HUD hides Tab Bar (starting from Dark Atlas opens Night Hybrid HUD).
        store.startQuestRide(questTitle: "Тест")
        XCTAssertEqual(store.currentRoute, .rideHudActiveNight)
        XCTAssertFalse(store.showsBottomTabBar)
        store.finishActiveRide()

        // Verify Garage no longer uses ugly clipped 3D diorama placeholder.
        let repoRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let garageFile = try String(
            contentsOf: repoRoot.appendingPathComponent("apps/ios/Sources/TraVerseAppUI/Flows/ImportPrivacyGarageBackupFlowViews.swift"),
            encoding: .utf8
        )
        XCTAssertFalse(garageFile.contains("TraVerseGarageDioramaBackdrop"))
        XCTAssertFalse(garageFile.contains("3D-ГАРАЖ"))
        XCTAssertTrue(garageFile.contains("TraVerseGarageBikeHeroCard"))
    }

    // MARK: - 6. Full-Moscow Pack Selection & Existing-Install Auto-Upgrade

    @MainActor
    func testCatalogSelectorPrefersLargestMatchingBBoxAndUpgradesMoscowCenterToFullMoscow() throws {
        let sha = String(repeating: "a", count: 64)
        let centerPack = RegionPackCatalogEntry(
            packId: "ru-mow-moscow-center",
            displayName: "Moscow Center",
            bbox: RegionPackCatalogBBox(minLon: 37.52, minLat: 55.70, maxLon: 37.68, maxLat: 55.79),
            totalBytes: 21_271_447,
            hexCount: 6_730,
            manifestPath: "packs/ru-mow-moscow-center/v1/manifest.json",
            manifestSha256: sha,
            epoch: "center-v1"
        )
        let fullMoscowPack = RegionPackCatalogEntry(
            packId: "ru-mow-moscow",
            displayName: "Moscow",
            bbox: RegionPackCatalogBBox(minLon: 37.32, minLat: 55.57, maxLon: 37.88, maxLat: 55.92),
            totalBytes: 85_000_000,
            hexCount: 42_000,
            manifestPath: "packs/ru-mow-moscow/v1/manifest.json",
            manifestSha256: sha,
            epoch: "moscow-v1"
        )

        // Inside central Moscow: both bboxes cover the user, largest-area full Moscow wins.
        let centerGps = RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173)
        XCTAssertEqual(
            RegionPackCatalogSelector.selectPreferredPack(from: [centerPack, fullMoscowPack], userLocation: centerGps)?.packId,
            "ru-mow-moscow"
        )

        // Outer Moscow (e.g. northern district): only full Moscow covers the user.
        let outerGps = RedactedGeoPoint(latDeg: 55.8500, lonDeg: 37.4800)
        XCTAssertEqual(
            RegionPackCatalogSelector.selectPreferredPack(from: [centerPack, fullMoscowPack], userLocation: outerGps)?.packId,
            "ru-mow-moscow"
        )

        // No GPS yet: prefer ru-mow-moscow if present, else fallback to ru-mow-moscow-center.
        XCTAssertEqual(
            RegionPackCatalogSelector.selectPreferredPack(from: [centerPack, fullMoscowPack], userLocation: nil)?.packId,
            "ru-mow-moscow"
        )
        XCTAssertEqual(
            RegionPackCatalogSelector.selectPreferredPack(from: [centerPack], userLocation: nil)?.packId,
            "ru-mow-moscow-center"
        )

        // Existing install with ru-mow-moscow-center automatically detects ru-mow-moscow upgrade candidate.
        XCTAssertEqual(
            RegionPackCatalogSelector.selectUpgradeCandidate(
                installedPackIds: ["ru-mow-moscow-center"],
                catalogPacks: [centerPack, fullMoscowPack],
                userLocation: nil
            )?.packId,
            "ru-mow-moscow"
        )
        XCTAssertEqual(
            RegionPackCatalogSelector.selectUpgradeCandidate(
                installedPackIds: ["ru-mow-moscow-center"],
                catalogPacks: [centerPack, fullMoscowPack],
                userLocation: outerGps
            )?.packId,
            "ru-mow-moscow"
        )
        // Once ru-mow-moscow is installed, no redundant upgrade triggers.
        XCTAssertNil(
            RegionPackCatalogSelector.selectUpgradeCandidate(
                installedPackIds: ["ru-mow-moscow-center", "ru-mow-moscow"],
                catalogPacks: [centerPack, fullMoscowPack],
                userLocation: outerGps
            )
        )

        // Local directory picker prefers the larger-bbox installed pack over nested center pack.
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("issue179-pack-pick-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: root) }
        for (id, bboxJson) in [
            ("ru-mow-moscow-center", #"{"bbox":{"min_lat":55.70,"max_lat":55.79,"min_lon":37.52,"max_lon":37.68}}"#),
            ("ru-mow-moscow", #"{"bbox":{"min_lat":55.57,"max_lat":55.92,"min_lon":37.32,"max_lon":37.88}}"#)
        ] {
            let dir = root.appendingPathComponent(id, isDirectory: true)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data(bboxJson.utf8).write(to: dir.appendingPathComponent("manifest.json"))
            try Data([0x01]).write(to: dir.appendingPathComponent("basemap.pmtiles"))
        }
        XCTAssertEqual(
            LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: root)?.lastPathComponent,
            "ru-mow-moscow"
        )
    }

    // MARK: - 7. Round 2 QA Regression Tests (P0 Free Limits, P1 Background GPS & Post-Ride Blue Dot, P1 Auto-Upgrade Backoff, P2 Fog Sync & Z-Order)

    @MainActor
    func testReleaseFreeTierBlocksSecondGarageBikeAndSecondPrivacyZoneWhileDevProAllowsBoth() throws {
        // Production Free store (isDevProUnlockActive == false):
        let freeStore = TraVerseUiStore(
            initialRoute: .garageBikeDetail,
            isDevProUnlockActive: false,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            paywall: .liveEmpty
        )
        XCTAssertFalse(freeStore.effectiveHasProAccess)
        XCTAssertTrue(freeStore.canCreateAdditionalGarageBike)

        // 1st bike on Free succeeds.
        XCTAssertTrue(freeStore.saveGarageBike(id: nil, name: "Shulz Wanderer", profile: .lightGravel, isDefault: true))
        XCTAssertEqual(freeStore.bikeGarage.bikes.count, 1)
        XCTAssertEqual(freeStore.currentRoute, .garageBikeDetail)
        XCTAssertFalse(freeStore.canCreateAdditionalGarageBike)

        // Editing the 1 existing Free bike succeeds.
        let firstBikeId = try XCTUnwrap(freeStore.bikeGarage.bikes.first?.id)
        XCTAssertTrue(freeStore.saveGarageBike(id: firstBikeId, name: "Shulz Wanderer Pro", profile: .mtb, isDefault: true))
        XCTAssertEqual(freeStore.bikeGarage.bikes.count, 1)
        XCTAssertEqual(freeStore.bikeGarage.bikeName, "Shulz Wanderer Pro")
        XCTAssertEqual(freeStore.currentRoute, .garageBikeDetail)

        // Adding a 2nd bike on Free is blocked and opens Paywall.
        XCTAssertFalse(freeStore.saveGarageBike(id: nil, name: "Second Road Bike", profile: .road, isDefault: false))
        XCTAssertEqual(freeStore.bikeGarage.bikes.count, 1)
        XCTAssertEqual(freeStore.currentRoute, .paywallProOffer)

        // Privacy Zone on Free: 1st zone succeeds.
        freeStore.navigate(to: .settingsPrivacyZoneEdit)
        freeStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.755, lonDeg: 37.617))
        freeStore.savePrivacyZone()
        XCTAssertEqual(freeStore.privacyZone.activeZoneCount, 1)
        XCTAssertEqual(freeStore.currentRoute, .settingsPrivacyZoneEdit)

        // Editing the 1 existing Free zone (center locked) remains allowed.
        freeStore.privacyZone.isExistingZoneCenterLocked = true
        freeStore.updatePrivacyZoneRadius(normalizedValue: 0.5)
        freeStore.savePrivacyZone()
        XCTAssertEqual(freeStore.privacyZone.activeZoneCount, 1)
        XCTAssertEqual(freeStore.currentRoute, .settingsPrivacyZoneEdit)

        // Adding a 2nd Privacy Zone on Free (unlocked new zone) is blocked and opens Paywall.
        freeStore.privacyZone.isExistingZoneCenterLocked = false
        freeStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.790, lonDeg: 37.650))
        freeStore.savePrivacyZone()
        XCTAssertEqual(freeStore.privacyZone.activeZoneCount, 1)
        XCTAssertEqual(freeStore.currentRoute, .paywallProOffer)

        // DevPro store (isDevProUnlockActive == true): 2nd bike & 2nd Privacy Zone both succeed.
        let devProStore = TraVerseUiStore(
            initialRoute: .garageBikeDetail,
            isDevProUnlockActive: true,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            paywall: .liveEmpty
        )
        XCTAssertTrue(devProStore.effectiveHasProAccess)
        XCTAssertTrue(devProStore.saveGarageBike(id: nil, name: "Bike One", profile: .city, isDefault: true))
        XCTAssertTrue(devProStore.canCreateAdditionalGarageBike)
        XCTAssertTrue(devProStore.saveGarageBike(id: nil, name: "Bike Two", profile: .road, isDefault: false))
        XCTAssertEqual(devProStore.bikeGarage.bikes.count, 2)
        XCTAssertEqual(devProStore.currentRoute, .garageBikeDetail)

        devProStore.navigate(to: .settingsPrivacyZoneEdit)
        devProStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.755, lonDeg: 37.617))
        devProStore.savePrivacyZone()
        XCTAssertTrue(devProStore.privacyZone.isExistingZoneCenterLocked)
        devProStore.beginAddingNewPrivacyZone()
        devProStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.790, lonDeg: 37.650))
        devProStore.savePrivacyZone()
        XCTAssertEqual(devProStore.privacyZone.activeZoneCount, 2)
        XCTAssertEqual(devProStore.currentRoute, .settingsPrivacyZoneEdit)
    }

    @MainActor
    func testPassiveGpsNeverEnablesBackgroundUpdatesStopsInBackgroundAndResumesAfterRide() throws {
        let manager = Issue179SpyLocationManager(status: .authorizedAlways)
        let walDirectory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: walDirectory) }
        let recorder = LiveWalRideRecorder(walDirectoryURL: walDirectory, nativeCore: Issue179StubCore())
        defer { recorder.closeActiveSession() }
        let adapter = LiveCoreLocationAdapter(
            manager: manager,
            bundle: Issue179StubBundle(modes: ["location"]),
            walRecorder: recorder
        )
        let graph = try makeGraph(locationSession: adapter)
        defer { graph.close() }

        // Init MUST keep background location updates OFF (Apple 2.5.4).
        XCTAssertFalse(adapter.isBackgroundLocationEnabled)
        XCTAssertEqual(manager.configuredAllowsBackground, [false])

        let store = TraVerseUiStore(
            appGraph: graph,
            initialRoute: .onboardingWelcome,
            activeRide: .liveEmpty
        )

        // Entering Atlas starts passive foreground monitoring WITHOUT enabling background updates.
        store.navigate(to: .mapHomeDefault)
        XCTAssertEqual(manager.startCalls, 1)
        XCTAssertTrue(adapter.isMonitoringForegroundLocation)
        XCTAssertFalse(adapter.isBackgroundLocationEnabled)
        XCTAssertFalse(manager.configuredAllowsBackground.contains(true), "Passive Atlas monitoring must NEVER enable allowsBackgroundLocationUpdates")

        // App entering background without active ride stops passive GPS immediately.
        store.handleAppDidEnterBackground()
        XCTAssertEqual(manager.stopCalls, 1)
        XCTAssertFalse(adapter.isMonitoringForegroundLocation)

        // Returning to foreground on Atlas resumes passive GPS cleanly.
        store.handleAppDidBecomeActive()
        XCTAssertEqual(manager.startCalls, 2)
        XCTAssertTrue(adapter.isMonitoringForegroundLocation)

        // Leaving Atlas to Garage stops passive GPS cleanly.
        store.selectTab(.garage)
        XCTAssertEqual(manager.stopCalls, 2)
        XCTAssertFalse(adapter.isMonitoringForegroundLocation)

        // Returning to Atlas starts passive GPS again.
        store.selectTab(.atlas)
        XCTAssertEqual(manager.startCalls, 3)
        XCTAssertTrue(adapter.isMonitoringForegroundLocation)

        // Starting an active ride enables background updates; app backgrounding MUST NOT stop recording.
        store.startQuestRide(questTitle: "Фоновый заезд")
        XCTAssertTrue(adapter.isUpdatingLocation)
        XCTAssertTrue(adapter.isBackgroundLocationEnabled)
        XCTAssertEqual(manager.configuredAllowsBackground.last, true)
        let stopsBeforeBg = manager.stopCalls
        store.handleAppDidEnterBackground()
        XCTAssertEqual(manager.stopCalls, stopsBeforeBg, "Backgrounding during active ride must keep recording alive")

        // Finishing the ride stops background session, turns background updates OFF, and resets _isMonitoringForegroundLocation.
        let rideId = try XCTUnwrap(recorder.currentRideId)
        store.finishActiveRide()
        XCTAssertEqual(store.activeRide.phase, .finalizing)
        store.notifyCompletedRideAvailable(rideId: rideId)
        XCTAssertFalse(adapter.isUpdatingLocation)
        XCTAssertFalse(adapter.isBackgroundLocationEnabled)
        XCTAssertFalse(adapter.isMonitoringForegroundLocation, "stopBackgroundSession must reset foreground monitoring flag")
        XCTAssertEqual(manager.configuredAllowsBackground.last, false)

        // Returning to Atlas after ride MUST call startUpdatingLocation() again so blue dot is never frozen!
        let startsBeforeReturn = manager.startCalls
        store.dismissPostcardToAtlas()
        XCTAssertEqual(manager.startCalls, startsBeforeReturn + 1, "Returning to Atlas post-ride must restart live blue-dot tracking")
        XCTAssertTrue(adapter.isMonitoringForegroundLocation)
        XCTAssertFalse(adapter.isBackgroundLocationEnabled)
    }

    func testAutoUpgradePolicyBlocksActiveRideAppliesExponentialBackoffAndPreservesInstalledProgress() {
        var policy = RegionPackAutoUpgradePolicy(baseFailureCooldownSeconds: 900)

        // Active or paused ride MUST block background pack auto-upgrade.
        XCTAssertFalse(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: true, nowSec: 1_000))

        // First attempt allowed when idle.
        XCTAssertTrue(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 1_000))
        policy.beginAttempt(packId: "ru-mow-moscow")
        XCTAssertFalse(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 1_001), "In-flight attempt must block concurrent triggers")

        // Failure triggers 15-min cooldown — subsequent 1Hz GPS ticks MUST NOT retry!
        policy.markFailed(at: 1_005)
        XCTAssertEqual(policy.currentBackoffSeconds, 900)
        for tick in stride(from: 1_006.0, through: 1_904.0, by: 60.0) {
            XCTAssertFalse(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: tick))
        }

        // After 15 min cooldown elapses, retry is allowed; 2nd failure doubles backoff to 30 min.
        XCTAssertTrue(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 1_905))
        policy.beginAttempt(packId: "ru-mow-moscow")
        policy.markFailed(at: 1_910)
        XCTAssertEqual(policy.currentBackoffSeconds, 1_800)
        XCTAssertFalse(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 3_000))
        XCTAssertTrue(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 3_710))

        // Manual retry / network recovery resets backoff immediately.
        policy.resetForManualRetryOrNetworkRecovery()
        XCTAssertTrue(policy.canStartAutomaticUpgrade(packId: "ru-mow-moscow", isRideActive: false, nowSec: 2_000))

        // Installed fallback pack MUST keep activeDownloadProgress == 1.0 even if background download reports partial/failed progress.
        XCTAssertEqual(RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(reportedProgress: 0.35, hasInstalledPack: true), 1.0)
        XCTAssertEqual(RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(reportedProgress: 0.0, hasInstalledPack: true), 1.0)
        XCTAssertEqual(RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(reportedProgress: 0.35, hasInstalledPack: false), 0.35, accuracy: 0.001)
    }

    func testMapOverlaySyncPlanSkipsFogOnGpsTicksAndPrivacyDragAndPreservesFogZOrder() {
        // Pure 1Hz GPS tick updates ONLY user location puck — never reloads style or submits fog viewport.
        let gpsTickPlan = MapOverlaySyncPlan.compute(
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
            userLocationChanged: true,
            locationAuthorizedChanged: false
        )
        XCTAssertFalse(gpsTickPlan.reloadStyle)
        XCTAssertFalse(gpsTickPlan.syncFog)
        XCTAssertFalse(gpsTickPlan.syncRoute)
        XCTAssertFalse(gpsTickPlan.syncPrivacyZone)
        XCTAssertTrue(gpsTickPlan.syncUserLocation)

        // Pure Privacy Zone radius drag updates ONLY privacy overlay — never submits fog viewport.
        let radiusDragPlan = MapOverlaySyncPlan.compute(
            themeModeChanged: false,
            reliefModeChanged: false,
            providerChanged: false,
            basemapChanged: false,
            fogVisibilityChanged: false,
            revisionChanged: false,
            styleChanged: false,
            privacyZoneMaskedChanged: false,
            privacyPreviewChanged: false,
            privacyRadiusChanged: true,
            userLocationChanged: false,
            locationAuthorizedChanged: false
        )
        XCTAssertFalse(radiusDragPlan.reloadStyle)
        XCTAssertFalse(radiusDragPlan.syncFog)
        XCTAssertFalse(radiusDragPlan.syncRoute)
        XCTAssertTrue(radiusDragPlan.syncPrivacyZone)
        XCTAssertFalse(radiusDragPlan.syncUserLocation)

        // Fog layer insertion anchor keeps fog BELOW Pass-2 X-ray route, privacy zone, and user location blue dot.
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["background", "roads", "privacy-zone-fill", "privacy-zone-stroke", "user-location-halo", "user-location-dot"]),
            "privacy-zone-fill"
        )
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["background", "roads", "user-location-halo", "user-location-dot"]),
            "user-location-halo"
        )
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["background", "roads", "route-stroke-xray", "user-location-halo", "user-location-dot"]),
            "route-stroke-xray"
        )
        XCTAssertNil(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["background", "water", "roads"])
        )
    }
}
