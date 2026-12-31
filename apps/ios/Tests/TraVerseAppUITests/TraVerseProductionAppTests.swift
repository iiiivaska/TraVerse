import CoreLocation
import Foundation
import MapFogEngine
@testable import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerseProductionAppTests: XCTestCase {
    func testRecoveredRideRefreshesConfirmedFactsOnlyAfterSuccessfulSave() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let backing = try SqliteAtlasMainStore(mainSqliteURL: directory.appendingPathComponent("main.sqlite"))
        defer { backing.close() }
        let persistence = SwitchablePersistencePort(backing: backing)
        let bridge = makeConfirmedProgressBridge(persistence: persistence, directory: directory)
        let ride = makeConfirmedProgressRide()

        try bridge.loadPersistedState()
        bridge.loadPostRideSummary(rideId: ride.rideId)
        XCTAssertEqual(persistence.progressRefreshRideCounts, [0, 0])

        let cancelled = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            try await bridge.persistRecoveredRide(ride)
        }
        do {
            try await cancelled.value
            XCTFail("Cancelled recovery saved a ride")
        } catch is CancellationError {}
        XCTAssertEqual(persistence.progressRefreshRideCounts, [0, 0])
        XCTAssertEqual(try backing.persistedRideCountSync(), 0)

        persistence.failSaves = true
        XCTAssertThrowsError(try bridge.persistRecoveredRideSync(ride, title: nil))
        XCTAssertEqual(persistence.progressRefreshRideCounts, [0, 0])

        persistence.failSaves = false
        _ = try bridge.persistRecoveredRideSync(ride, title: nil)
        _ = try bridge.persistRecoveredRideSync(ride, title: nil)
        XCTAssertEqual(persistence.progressRefreshRideCounts, [0, 0, 1, 1])
        XCTAssertNil(try bridge.confirmedRideProgress())
    }

    #if canImport(TraVerseStorage)
    func testLiveConfirmedProgressReloadsAfterRecoveryAndPrivacyChanges() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }
        let storage = LiveAtlasRideStorage(paths: try TraVerseStoragePaths.defaultContainer(baseDirectory: directory))
        let bridge = makeConfirmedProgressBridge(persistence: storage, directory: directory)
        let ride = makeConfirmedProgressRide()

        try bridge.loadPersistedState()
        let before = try await waitForConfirmedProgress(bridge)
        XCTAssertEqual(before.confirmedRideCount, 0)

        try await bridge.persistRecoveredRide(ride)
        let committed = try await waitForConfirmedProgress(bridge)
        XCTAssertEqual(committed.confirmedRideCount, 1)
        XCTAssertEqual(committed.repeatThresholds, [1])
        let selected = try XCTUnwrap(bridge.confirmedRideProgress(rideId: ride.rideId))
        XCTAssertEqual(selected.rideId, ride.rideId)
        XCTAssertEqual(selected.rideRepeatLevel, 1)
        XCTAssertNil(selected.confirmedNewHexCount)
        XCTAssertNil(try bridge.confirmedRideProgress(rideId: TraVerseUuidV7Generator.generate()))
        bridge.loadPostRideSummary(rideId: ride.rideId)
        let reloaded = try await waitForConfirmedProgress(bridge)
        XCTAssertGreaterThan(reloaded.observationVersion, committed.observationVersion)
        XCTAssertEqual(reloaded.repeatThresholds, committed.repeatThresholds)

        let zoneId = TraVerseUuidV7Generator.generate()
        try storage.savePrivacyZoneSync(PersistedPrivacyZone(
            id: zoneId, name: "Synthetic", kind: "HOME", centerLatDeg: 0, centerLonDeg: 0,
            radiusMeters: 500, jitterLatDeg: 0, jitterLonDeg: 0, createdAtMs: 0
        ))
        XCTAssertNil(try bridge.confirmedRideProgress())
        XCTAssertNil(try bridge.confirmedRideProgress(rideId: ride.rideId))
        XCTAssertTrue(try storage.deletePrivacyZoneSync(zoneId: zoneId))
        let restored = try await waitForConfirmedProgress(bridge)
        XCTAssertGreaterThan(restored.observationVersion, reloaded.observationVersion)
        XCTAssertEqual(restored.repeatThresholds, committed.repeatThresholds)
    }

    private func waitForConfirmedProgress(_ bridge: TraVerseLiveRuntimeBridge) async throws -> ConfirmedRideProgressSummary {
        for _ in 0..<100 {
            if let progress = try bridge.confirmedRideProgress() { return progress }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        return try XCTUnwrap(bridge.confirmedRideProgress())
    }
    #endif

    private func makeConfirmedProgressBridge(
        persistence: any AtlasRidePersistencePort,
        directory: URL
    ) -> TraVerseLiveRuntimeBridge {
        let core = MockPersistenceNativeCore()
        return TraVerseLiveRuntimeBridge(
            persistence: persistence, riderID: TraVerseUuidV7Generator.generate(), nativeCore: core,
            walRecorder: LiveWalRideRecorder(walDirectoryURL: directory.appendingPathComponent("wal"), nativeCore: core)
        )
    }

    private func makeConfirmedProgressRide() -> RecoveredWalRide {
        RecoveredWalRide(
            rideId: TraVerseUuidV7Generator.generate(),
            fixes: [
                NativeTrackPoint(timestampMs: 1_000, lat: 0, lon: 0),
                NativeTrackPoint(timestampMs: 2_000, lat: 0, lon: 0.001),
            ],
            unlockedCells: [0x8a283082800ffff], startH3Res8: 0x8828308281fffff,
            distanceMeters: 100, startedAtMs: 1_000, endedAtMs: 2_000, segmentCount: 1,
            gapBreakCount: 0, droppedCorruptTail: false, integrityFlag: .clean
        )
    }

    func testRuntimeConfigurationResolvesValidProductionValuesAndRedactsSecrets() {
        let validSentry = "https://0123456789abcdef@o12345.ingest.de.sentry.io/987654"
        let validRc = "appl_LiveTestKey1234567890"
        let info: [String: Any] = [
            TraVerseRuntimeConfiguration.regionPackCdnUrlInfoKey: "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev",
            TraVerseRuntimeConfiguration.sentryEuDsnInfoKey: validSentry,
            TraVerseRuntimeConfiguration.revenueCatApiKeyInfoKey: validRc,
            TraVerseLegalLinks.privacyPolicyInfoKey: "https://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.termsOfUseInfoKey: "https://traverse-bike.pages.dev/terms",
        ]

        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: info, environment: [:])

        XCTAssertEqual(config.regionPackCatalogBaseURL?.absoluteString, "https://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev")
        XCTAssertEqual(config.sentryEuDsn, validSentry)
        XCTAssertEqual(config.revenueCatApiKey, validRc)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, "https://traverse-bike.pages.dev/privacy")
        XCTAssertEqual(config.termsOfUseURL.absoluteString, "https://traverse-bike.pages.dev/terms")
        XCTAssertFalse(config.description.contains(validSentry))
        XCTAssertFalse(config.description.contains(validRc))
        XCTAssertTrue(config.description.contains("[REDACTED_SECRET]"))
    }

    func testRuntimeConfigurationRejectsInsecureAndPlaceholderValues() {
        let info: [String: Any] = [
            TraVerseRuntimeConfiguration.regionPackCdnUrlInfoKey: "http://pub-6cadd738390a47a6b63ecbd2a703a593.r2.dev",
            TraVerseRuntimeConfiguration.sentryEuDsnInfoKey: "https://0123456789abcdef@o12345.ingest.us.sentry.io/987654",
            TraVerseRuntimeConfiguration.revenueCatApiKeyInfoKey: "YOUR_REVENUECAT_KEY",
            TraVerseLegalLinks.privacyPolicyInfoKey: "http://traverse-bike.pages.dev/privacy",
            TraVerseLegalLinks.termsOfUseInfoKey: "javascript:alert(1)",
        ]

        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: info, environment: [:])

        XCTAssertNil(config.regionPackCatalogBaseURL)
        XCTAssertNil(config.sentryEuDsn)
        XCTAssertNil(config.revenueCatApiKey)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, TraVerseLegalLinks.defaultPrivacyPolicyURLString)
        XCTAssertEqual(config.termsOfUseURL.absoluteString, TraVerseLegalLinks.defaultTermsOfUseURLString)
    }

    func testRuntimeConfigurationDefaultsSafelyWhenEmpty() {
        let config = TraVerseRuntimeConfiguration.resolve(infoDictionary: [:], environment: [:])

        XCTAssertNil(config.regionPackCatalogBaseURL)
        XCTAssertNil(config.sentryEuDsn)
        XCTAssertNil(config.revenueCatApiKey)
        XCTAssertEqual(config.privacyPolicyURL.absoluteString, TraVerseLegalLinks.defaultPrivacyPolicyURLString)
        XCTAssertEqual(config.termsOfUseURL.absoluteString, TraVerseLegalLinks.defaultTermsOfUseURLString)
    }

    func testProductionRedactorScrubsGeoPathsHealthKitAndSecrets() {
        let secret = "appl_SecretToken987654"
        let redactor = TraVerseProductionRedactor(secretLiterals: [secret])
        let raw = "Error at 55.75124, 37.61842 reading /var/mobile/Containers/Data/Application/ABC/TraVerseHealthKit/hk.sqlite with \(secret)"

        let scrubbed = redactor.redactMessage(raw)

        XCTAssertFalse(scrubbed.contains("55.75124"))
        XCTAssertFalse(scrubbed.contains("37.61842"))
        XCTAssertFalse(scrubbed.contains("/var/mobile/"))
        XCTAssertFalse(scrubbed.contains("hk.sqlite"))
        XCTAssertFalse(scrubbed.contains("TraVerseHealthKit"))
        XCTAssertFalse(scrubbed.contains(secret))
        XCTAssertTrue(scrubbed.contains("[REDACTED_GEO]"))
        XCTAssertTrue(scrubbed.contains("[REDACTED_PATH]"))
        XCTAssertTrue(scrubbed.contains("[REDACTED_SECRET]"))
    }

    @MainActor
    func testColdStartWithEmptyRegionPacksDirectoryMountsAfterDownload() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-cold-start-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        XCTAssertNil(LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: root))

        let provider = LiveMapLibreViewportProvider(regionPacksRoot: root)
        XCTAssertFalse(provider.hasInstalledPack)
        XCTAssertNil(provider.basemap)

        let overviewStyle = try OfflineAtlasStyle.json(basemap: provider.basemap, theme: TvTheme.resolve(.atlasDark), relief: false)
        XCTAssertTrue(overviewStyle.contains("\"version\":8"))
        XCTAssertFalse(overviewStyle.contains("pmtiles://"))

        var installedCallbackPack: String?
        struct StubDownloadPort: TraVerseRegionPackDownloadPort {
            let root: URL
            func resumeDownload(packName: String) async throws -> RegionPackDownloadResult {
                let packDir = root.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
                try FileManager.default.createDirectory(at: packDir, withIntermediateDirectories: true)
                try Data("pmtiles".utf8).write(to: packDir.appendingPathComponent("basemap.pmtiles"))
                try Data("{}".utf8).write(to: packDir.appendingPathComponent("manifest.json"))
                return RegionPackDownloadResult(progressFraction: 1.0, isComplete: true)
            }
        }

        let store = TraVerseUiStore(
            initialRoute: .onboardingRegionPack,
            mapViewportProvider: provider,
            regionPackDownloadPort: StubDownloadPort(root: root),
            onRegionPackInstalled: { packKey in
                installedCallbackPack = packKey
                if let installed = LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: root) {
                    try? provider.mountInstalledPack(
                        installed,
                        center: RedactedGeoPoint(latDeg: 55.745, lonDeg: 37.600)
                    )
                }
            }
        )
        store.atlasMap.activePackName = "Moscow Center"

        await store.retryRegionPackDownload()

        XCTAssertEqual(installedCallbackPack, "Moscow Center")
        XCTAssertTrue(provider.hasInstalledPack)
        XCTAssertEqual(provider.basemap?.lastPathComponent, "basemap.pmtiles")
        XCTAssertEqual(provider.center, RedactedGeoPoint(latDeg: 55.745, lonDeg: 37.600))
        XCTAssertGreaterThan(provider.revision, 0)

        let mountedStyle = try OfflineAtlasStyle.json(basemap: provider.basemap, theme: TvTheme.resolve(.atlasDark), relief: false)
        XCTAssertTrue(mountedStyle.contains("pmtiles://"))

        let externalDir = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-outside-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: externalDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: externalDir) }
        try Data("pmtiles".utf8).write(to: externalDir.appendingPathComponent("basemap.pmtiles"))
        XCTAssertThrowsError(try provider.mountInstalledPack(externalDir))
    }

    func testTzDataExtractorUnpacksIdempotentlyAndRejectsTraversal() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-tz-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let tarURL = tmp.appendingPathComponent("tzdata.tar")
        let archiveData = makeSyntheticTar(entries: [
            ("./zone1970.tab", Data("RU\t+554521+0373704\tEurope/Moscow\n".utf8)),
            ("./version", Data("2025b\n".utf8)),
        ])
        try archiveData.write(to: tarURL)

        let dest = tmp.appendingPathComponent("tzdata", isDirectory: true)
        let first = try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: tarURL, destinationDirectoryURL: dest)
        XCTAssertTrue(first)
        XCTAssertEqual(try String(contentsOf: dest.appendingPathComponent("version"), encoding: .utf8), "2025b\n")

        let second = try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: tarURL, destinationDirectoryURL: dest)
        XCTAssertFalse(second)

        let maliciousTar = tmp.appendingPathComponent("malicious.tar")
        try makeSyntheticTar(entries: [("../escape.txt", Data("bad".utf8))]).write(to: maliciousTar)
        let dest2 = tmp.appendingPathComponent("tzdata-2", isDirectory: true)
        XCTAssertThrowsError(try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: maliciousTar, destinationDirectoryURL: dest2))
    }

    func testProductionAppIconIs1024x1024RgbWithoutAlphaAndInfoPlistContractHolds() throws {
        let iosRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
        let appDir = iosRoot.appendingPathComponent("TraVerseApp", isDirectory: true)

        let iconURL = appDir.appendingPathComponent("Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png")
        let iconData = try Data(contentsOf: iconURL)
        XCTAssertGreaterThanOrEqual(iconData.count, 33)
        let pngSignature: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]
        XCTAssertEqual(Array(iconData.prefix(8)), pngSignature)
        let width = iconData[16..<20].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        let height = iconData[20..<24].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) }
        let colorType = iconData[25]
        XCTAssertEqual(width, 1024)
        XCTAssertEqual(height, 1024)
        // INVARIANT: Apple App Store Connect rejects AppIcon PNGs containing an alpha channel (colorType 2 = RGB, no alpha).
        XCTAssertEqual(colorType, 2, "AppIcon-1024.png must be RGB without alpha (PNG color type 2)")

        let infoData = try Data(contentsOf: appDir.appendingPathComponent("Info.plist"))
        let info = try XCTUnwrap(PropertyListSerialization.propertyList(from: infoData, format: nil) as? [String: Any])
        XCTAssertEqual(info["UIBackgroundModes"] as? [String], ["location"])
        XCTAssertEqual(info["ITSAppUsesNonExemptEncryption"] as? Bool, false)
        XCTAssertFalse((info["NSLocationWhenInUseUsageDescription"] as? String ?? "").isEmpty)
        XCTAssertFalse((info["NSLocationAlwaysAndWhenInUseUsageDescription"] as? String ?? "").isEmpty)
        XCTAssertFalse((info["NSHealthShareUsageDescription"] as? String ?? "").isEmpty)

        let entData = try Data(contentsOf: appDir.appendingPathComponent("TraVerseApp.entitlements"))
        let entitlements = try XCTUnwrap(PropertyListSerialization.propertyList(from: entData, format: nil) as? [String: Any])
        XCTAssertEqual(entitlements["com.apple.developer.healthkit"] as? Bool, true)
    }

    func testNativeCoreBundleLocatorTargetsDynamicFrameworkNotLooseDylib() {
        let frameworksURL = URL(fileURLWithPath: "/private/var/containers/Bundle/Application/TEST/TraVerseApp.app/Frameworks", isDirectory: true)
        let resolved = TraVerseNativeCoreBundleLocator.frameworkBinaryURL(in: frameworksURL)

        XCTAssertEqual(resolved.lastPathComponent, "TraVerseNativeCore")
        XCTAssertEqual(resolved.deletingLastPathComponent().lastPathComponent, "TraVerseNativeCore.framework")
        XCTAssertFalse(resolved.path.hasSuffix(".dylib"))
        XCTAssertEqual(TraVerseNativeCoreBundleLocator.installName, "@rpath/TraVerseNativeCore.framework/TraVerseNativeCore")
    }

    @MainActor
    func testFinalizeActiveRidePersistsToMainSqliteBeforeRemovingWalAndSurvivesRestart() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-wal-persist-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)

        let store1 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        let bridge1 = TraVerseLiveRuntimeBridge(
            persistence: store1,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        try walRecorder.openSession(rideId: rideID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 2_000, lat: 55.7510, lon: 37.6100, segment: 0))
        let walURL = walRecorder.walFileURL(for: rideID)
        XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path))

        let finalized = bridge1.finalizeActiveRideFromWal()
        XCTAssertEqual(finalized?.rideId, rideID)
        XCTAssertFalse(FileManager.default.fileExists(atPath: walURL.path), "WAL must be deleted only after SQLite commit succeeds")
        XCTAssertTrue(try store1.hasPersistedRideSync(rideId: rideID))
        let persistedHexes = try store1.unlockedCellIDsSync()
        XCTAssertFalse(persistedHexes.isEmpty)
        store1.close()

        // Simulate app restart with fresh SQLite store and fresh runtime bridge.
        let store2 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { store2.close() }
        let bridge2 = TraVerseLiveRuntimeBridge(
            persistence: store2,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        try bridge2.loadPersistedState()
        let hasRide = try await bridge2.hasPersistedRide(rideId: rideID)
        XCTAssertTrue(hasRide)
        XCTAssertEqual(bridge2.allUnlockedCellIDs(), persistedHexes)
    }

    @MainActor
    func testFinalizeActiveRideAndRecoverPendingRidesPreserveWalWhenSqliteCommitFails() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-wal-fail-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)

        let failingBridge = TraVerseLiveRuntimeBridge(
            persistence: FailingPersistencePort(),
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        try walRecorder.openSession(rideId: rideID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 2_000, lat: 55.7510, lon: 37.6100, segment: 0))
        let walURL = walRecorder.walFileURL(for: rideID)

        let result = failingBridge.finalizeActiveRideFromWal()
        XCTAssertNil(result)
        XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path), "WAL MUST stay on disk when SQLite commit fails")

        do {
            _ = try await walRecorder.recoverPendingRides(into: failingBridge, removeWalAfterPersist: true)
            XCTFail("Expected recoverPendingRides to fail when persistence throws")
        } catch {
            XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path), "WAL MUST stay on disk when recovery commit throws")
        }

        // Subsequent restart with healthy SQLite store must recover the preserved WAL and delete it after commit.
        let healthyStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { healthyStore.close() }
        let healthyBridge = TraVerseLiveRuntimeBridge(
            persistence: healthyStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let recovered = try await walRecorder.recoverPendingRides(into: healthyBridge, removeWalAfterPersist: true)
        XCTAssertEqual(recovered.map(\.rideId), [rideID])
        XCTAssertTrue(try healthyStore.hasPersistedRideSync(rideId: rideID))
        XCTAssertFalse(FileManager.default.fileExists(atPath: walURL.path))
    }

    @MainActor
    func testPrivacyZonePersistedJitterSurvivesRestartAndMasksSharedGpxExport() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-pz-restart-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)

        let homeCenter = RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184)
        let store1 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        let bridge1 = TraVerseLiveRuntimeBridge(
            persistence: store1,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        XCTAssertTrue(bridge1.savePrivacyZone(name: "Дом", radiusMeters: 500, center: homeCenter))
        let savedZones = bridge1.persistedZonesSnapshot()
        XCTAssertEqual(savedZones.count, 1)
        let savedZone = try XCTUnwrap(savedZones.first)
        XCTAssertNotEqual(savedZone.jitterLatDeg, 0.0)
        store1.close()

        // Simulate full app restart before GPX export.
        let store2 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { store2.close() }
        let bridge2 = TraVerseLiveRuntimeBridge(
            persistence: store2,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        try bridge2.loadPersistedState()

        let reloadedZones = bridge2.persistedZonesSnapshot()
        XCTAssertEqual(reloadedZones, savedZones, "Persisted jitter and radius must survive restart identically")
        let circles = bridge2.activePrivacyZones()
        XCTAssertEqual(circles.count, 1)
        XCTAssertEqual(circles[0].lat, savedZone.effectiveCenterLatDeg, accuracy: 1e-9)
        XCTAssertEqual(circles[0].lon, savedZone.effectiveCenterLonDeg, accuracy: 1e-9)
        XCTAssertEqual(circles[0].radiusMeters, 500.0, accuracy: 1e-6)

        let track = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.7512, lon: 37.6184, segment: 0), // Inside home zone
            NativeTrackPoint(timestampMs: 2_000, lat: 55.7520, lon: 37.6184, segment: 0), // Inside home zone
            NativeTrackPoint(timestampMs: 3_000, lat: 55.7750, lon: 37.6184, segment: 0), // ~2.6 km away (outside)
        ]
        let gpxAdapter = LiveRouteGpxExportAdapter(
            nativeCore: nativeCore,
            plannedRoute: { track },
            activeZones: { bridge2.activePrivacyZones() }
        )
        let exported = try await gpxAdapter.exportSharedGpx(title: "Home Ride", source: .completedRide(track))
        let xml = try String(contentsOf: exported.fileURL, encoding: .utf8)
        XCTAssertFalse(xml.contains("55.7512"), "Home point inside persisted Privacy Zone must be clipped")
        XCTAssertTrue(xml.contains("55.7750"), "Point outside Privacy Zone must remain in exported GPX")
    }

    func testPersistedPrivacyZoneDecodesBothExplicitActiveAndOmittedDefaultActiveJson() throws {
        let id = TraVerseUuidV7Generator.generate()
        let fullJson = """
            [{"id":"\(id)","name":"Дом","kind":"HOME","centerLatDeg":55.7512,"centerLonDeg":37.6184,"radiusMeters":500.0,"jitterLatDeg":0.0012,"jitterLonDeg":-0.0015,"createdAtMs":1765100000000,"active":true}]
            """
        let decodedFull = try JSONDecoder().decode([PersistedPrivacyZone].self, from: Data(fullJson.utf8))
        XCTAssertEqual(decodedFull.count, 1)
        XCTAssertEqual(decodedFull[0].id, id)
        XCTAssertTrue(decodedFull[0].active)

        let omittedActiveJson = """
            [{"id":"\(id)","name":"Дом","kind":"HOME","centerLatDeg":55.7512,"centerLonDeg":37.6184,"radiusMeters":500.0,"jitterLatDeg":0.0012,"jitterLonDeg":-0.0015,"createdAtMs":1765100000000}]
            """
        let decodedOmitted = try JSONDecoder().decode([PersistedPrivacyZone].self, from: Data(omittedActiveJson.utf8))
        XCTAssertEqual(decodedOmitted, decodedFull)
        XCTAssertTrue(decodedOmitted[0].active)
    }

    @MainActor
    func testPauseIgnoresGpsFixesAndResumeStartsNewSegmentWithoutDistanceJump() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-pause-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let store = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { store.close() }

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: store,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let fakeManager = MockLocationManager(status: .authorizedAlways)
        let locationAdapter = LiveCoreLocationAdapter(
            manager: fakeManager,
            filter: LiveLocationFixFilter(allowSimulatedLocations: true),
            walRecorder: walRecorder,
            onAcceptedFix: { [weak bridge] point in
                bridge?.recordLiveFix(point)
            }
        )
        bridge.attachPauseController(locationAdapter)
        let screens = bridge.makeScreenBundle()

        XCTAssertTrue(bridge.startRide(title: "Morning Loop"))
        try locationAdapter.startBackgroundSession(rideId: rideID)

        let t0 = Date(timeIntervalSince1970: 1_700_000_000)
        // Segment 0: two points ~111 m apart.
        let fix1 = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 55.7500, longitude: 37.6100), altitude: 140, horizontalAccuracy: 5, verticalAccuracy: 5, course: 0, speed: 6, timestamp: t0)
        let fix2 = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 55.7510, longitude: 37.6100), altitude: 140, horizontalAccuracy: 5, verticalAccuracy: 5, course: 0, speed: 6, timestamp: t0.addingTimeInterval(15))
        if case .accepted(let p1) = locationAdapter.ingestLocation(fix1) { XCTAssertEqual(p1.segment, 0) } else { XCTFail("fix1 rejected") }
        if case .accepted(let p2) = locationAdapter.ingestLocation(fix2) { XCTAssertEqual(p2.segment, 0) } else { XCTFail("fix2 rejected") }
        let distBeforePause = bridge.liveDistanceMeters
        XCTAssertEqual(distBeforePause, 111.2, accuracy: 5.0)
        let hexCountBeforePause = bridge.liveNewHexCount

        // Pause via screen port -> fixes during pause must be ignored (no WAL append, no distance/hex increase).
        screens.activeRideHud.pauseRide()
        XCTAssertTrue(locationAdapter.isPaused)
        XCTAssertTrue(bridge.isRecordingPaused)

        let pausedTeleport = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 55.8000, longitude: 37.6100), altitude: 140, horizontalAccuracy: 5, verticalAccuracy: 5, course: 0, speed: 6, timestamp: t0.addingTimeInterval(60))
        if case .rejected(let reason) = locationAdapter.ingestLocation(pausedTeleport) {
            XCTAssertEqual(reason, .recordingPaused)
        } else {
            XCTFail("Fix while paused must be rejected")
        }
        XCTAssertEqual(bridge.liveDistanceMeters, distBeforePause, accuracy: 0.001)
        XCTAssertEqual(bridge.liveNewHexCount, hexCountBeforePause)

        // Resume via screen port -> new segment 1 starts at new location (~5.5 km away), ZERO teleport distance added!
        screens.activeRideHud.resumeRide()
        XCTAssertFalse(locationAdapter.isPaused)
        XCTAssertEqual(locationAdapter.currentSegmentIndex, 1)

        let fix3 = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 55.8000, longitude: 37.6100), altitude: 140, horizontalAccuracy: 5, verticalAccuracy: 5, course: 0, speed: 6, timestamp: t0.addingTimeInterval(75))
        let fix4 = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 55.8010, longitude: 37.6100), altitude: 140, horizontalAccuracy: 5, verticalAccuracy: 5, course: 0, speed: 6, timestamp: t0.addingTimeInterval(90))
        if case .accepted(let p3) = locationAdapter.ingestLocation(fix3) { XCTAssertEqual(p3.segment, 1) } else { XCTFail("fix3 rejected") }
        if case .accepted(let p4) = locationAdapter.ingestLocation(fix4) { XCTAssertEqual(p4.segment, 1) } else { XCTFail("fix4 rejected") }

        XCTAssertEqual(bridge.liveDistanceMeters, 222.4, accuracy: 10.0, "Pause teleport gap must NOT be added to distance")

        let finalized = bridge.finalizeActiveRideFromWal()
        XCTAssertEqual(finalized?.fixes.count, 4)
        XCTAssertEqual(finalized?.segmentCount, 2)
        XCTAssertEqual(finalized?.distanceMeters ?? 0, 222.4, accuracy: 10.0)
    }

    @MainActor
    func testOverrideQuarantinedDescentRecomputesDistanceAndBindsToActiveTarget() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-override-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore(markAllMotorized: true)
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { sqliteStore.close() }

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let uiStore = TraVerseUiStore(intentForwarder: bridge)
        bridge.attach(store: uiStore)

        try walRecorder.openSession(rideId: rideID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 2_000, lat: 55.7600, lon: 37.6100, segment: 0))
        let finalized = try XCTUnwrap(bridge.finalizeActiveRideFromWal())
        XCTAssertEqual(finalized.integrityFlag, .trimmedMotorized)
        XCTAssertEqual(finalized.distanceMeters, 0.0, accuracy: 0.001)

        // Override descent on the finalized ride -> must restore distance (~1.1 km) AND cells.
        bridge.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(uiStore.postRide.integrity, .userOverriddenDescent)
        XCTAssertEqual(uiStore.postRide.acceptedDistanceKm, "1.1")
        XCTAssertGreaterThan(uiStore.postRide.acceptedHexCount, 0)

        // Now record a second quarantined ride, then import a different quarantined GPX -> override must target the import, not the older ride.
        let ride2ID = TraVerseUuidV7Generator.generate()
        try walRecorder.openSession(rideId: ride2ID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 10_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 11_000, lat: 55.7520, lon: 37.6100, segment: 0))
        _ = bridge.finalizeActiveRideFromWal()

        let importedPoints = [
            NativeTrackPoint(timestampMs: 20_000, lat: 55.8000, lon: 37.7000, segment: 0),
            NativeTrackPoint(timestampMs: 25_000, lat: 55.8200, lon: 37.7000, segment: 0),
        ]
        let imported = ImportedActivity(
            track: NativeParsedTrack(format: .gpx, points: importedPoints),
            cells: [],
            integrityFlag: .trimmedMotorized,
            classifiedSegments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: 2, classification: .suspectedMotorized, maxSpeedKmh: 62, avgGradePct: -5, distanceMeters: 2224),
            ]
        )
        try bridge.recordImportedActivities([imported])
        bridge.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(uiStore.postRide.integrity, .userOverriddenDescent)
        XCTAssertEqual(uiStore.postRide.acceptedDistanceKm, "2.2", "Override must apply to active imported activity (~2.2 km), not stale recorded ride (~0.2 km)")
    }

    @MainActor
    func testRecordImportedActivitiesThrowsOnPersistenceFailureWithoutPollutingUnlockedCells() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-import-fail-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let riderID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal", isDirectory: true), nativeCore: nativeCore)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: FailingPersistencePort(),
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        let points = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 5_000, lat: 55.7520, lon: 37.6100, segment: 0),
        ]
        let cells = try nativeCore.trackToCells(points, resolution: 10)
        let imported = ImportedActivity(
            track: NativeParsedTrack(format: .gpx, points: points),
            cells: cells,
            integrityFlag: .clean
        )

        XCTAssertThrowsError(try bridge.recordImportedActivities([imported]))
        XCTAssertTrue(bridge.allUnlockedCellIDs().isEmpty, "Failed import persistence must NOT pollute in-memory unlockedCells")

        let zeroStartCore = MockPersistenceNativeCore(forceZeroRes8: true)
        let healthyStore = try SqliteAtlasMainStore(mainSqliteURL: tmp.appendingPathComponent("main.sqlite"))
        defer { healthyStore.close() }
        let zeroBridge = TraVerseLiveRuntimeBridge(
            persistence: healthyStore,
            riderID: riderID,
            nativeCore: zeroStartCore,
            walRecorder: LiveWalRideRecorder(walDirectoryURL: tmp.appendingPathComponent("wal2", isDirectory: true), nativeCore: zeroStartCore)
        )
        XCTAssertThrowsError(try zeroBridge.recordImportedActivities([imported]))
        XCTAssertTrue(zeroBridge.allUnlockedCellIDs().isEmpty, "Invalid startRes8 == 0 activity must NOT pollute unlockedCells")
        XCTAssertEqual(try healthyStore.persistedRideCountSync(), 0)
    }

    @MainActor
    func testRecordImportedActivitiesDeduplicatesRepeatedImportInMainSqlite() throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-import-dedup-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { sqliteStore.close() }

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        let points = [
            NativeTrackPoint(timestampMs: 1_765_200_000_000, lat: 55.7500, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 1_765_200_030_000, lat: 55.7520, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 1_765_200_060_000, lat: 55.7540, lon: 37.6100, segment: 0),
        ]
        let cells = try nativeCore.trackToCells(points, resolution: 10)
        let gpxActivity = ImportedActivity(
            track: NativeParsedTrack(format: .gpx, points: points),
            cells: cells,
            integrityFlag: .clean
        )

        try bridge.recordImportedActivities([gpxActivity])
        XCTAssertEqual(try sqliteStore.persistedRideCountSync(), 1)
        XCTAssertEqual(Set(bridge.allUnlockedCellIDs()), Set(cells))

        // Re-importing the exact same GPX must NOT create a duplicate Ride row in main.sqlite.
        try bridge.recordImportedActivities([gpxActivity])
        XCTAssertEqual(try sqliteStore.persistedRideCountSync(), 1)

        // Importing a higher-priority FIT for the same ride upgrades in-place without leaving duplicates.
        let fitActivity = ImportedActivity(
            track: NativeParsedTrack(format: .fit, points: points),
            cells: cells,
            integrityFlag: .clean
        )
        try bridge.recordImportedActivities([fitActivity])
        XCTAssertEqual(try sqliteStore.persistedRideCountSync(), 1)
    }

    @MainActor
    func testLiveNewHexCountExcludesBaselineAlreadyUnlockedAtlasCells() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-hud-baseline-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { sqliteStore.close() }

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let uiStore = TraVerseUiStore(intentForwarder: bridge)
        bridge.attach(store: uiStore)

        // Persist an initial ride unlocking two hexes.
        let existingPoints = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 5_000, lat: 55.7520, lon: 37.6100, segment: 0),
        ]
        let existingCells = try nativeCore.trackToCells(existingPoints, resolution: 10)
        let imported = ImportedActivity(
            track: NativeParsedTrack(format: .gpx, points: existingPoints),
            cells: existingCells,
            integrityFlag: .clean
        )
        try bridge.recordImportedActivities([imported])

        // Start a new ride and revisit those same two hexes -> HUD must report 0 new hexes ("000").
        XCTAssertTrue(bridge.startRide(title: "Repeat Loop"))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 10_000, lat: 55.7500, lon: 37.6100, segment: 0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 15_000, lat: 55.7520, lon: 37.6100, segment: 0))
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(bridge.liveNewHexCount, 0)
        XCTAssertEqual(uiStore.activeRide.newHexesFormatted, "000")

        // Ride into 2 unexplored hexes -> HUD must report 2 new hexes ("002").
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 20_000, lat: 55.7600, lon: 37.6200, segment: 0))
        bridge.recordLiveFix(NativeTrackPoint(timestampMs: 25_000, lat: 55.7650, lon: 37.6250, segment: 0))
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(bridge.liveNewHexCount, 2)
        XCTAssertEqual(uiStore.activeRide.newHexesFormatted, "002")
    }

    @MainActor
    func testFinalizeFailureStopsLocationLeavesFinalizingPhaseAndPreservesWal() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-finalize-recover-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let fakeManager = MockLocationManager(status: .authorizedAlways)
        let locationAdapter = LiveCoreLocationAdapter(
            manager: fakeManager,
            filter: LiveLocationFixFilter(allowSimulatedLocations: true),
            walRecorder: walRecorder
        )

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: FailingPersistencePort(),
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder,
            pauseController: locationAdapter
        )
        let uiStore = TraVerseUiStore(initialRoute: .rideHudActiveSunlight, intentForwarder: bridge)
        uiStore.activeRide.phase = .finalizing
        bridge.attach(store: uiStore)

        try locationAdapter.startBackgroundSession(rideId: rideID)
        XCTAssertTrue(locationAdapter.isUpdatingLocation)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 2_000, lat: 55.7510, lon: 37.6100, segment: 0))
        let walURL = walRecorder.walFileURL(for: rideID)

        let finalized = bridge.finalizeActiveRideFromWal()
        XCTAssertNil(finalized)
        XCTAssertFalse(locationAdapter.isUpdatingLocation, "CoreLocation updates must stop when finalization fails")
        XCTAssertTrue(FileManager.default.fileExists(atPath: walURL.path), "WAL must stay intact on disk when SQLite commit fails")

        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertNotEqual(uiStore.activeRide.phase, .finalizing, "UI must exit locked .finalizing phase on failure")
        XCTAssertEqual(uiStore.activeRide.phase, .idle)
        XCTAssertEqual(uiStore.currentRoute, .mapHomeDefault)
        XCTAssertNotNil(uiStore.atlasMap.errorMessage)
    }

    @MainActor
    func testDescentOverrideFailureLeavesCellsUntouchedKeepsRetryableAndCommitsOnRetry() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-override-err-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore(markAllMotorized: true)
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let backingStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { backingStore.close() }
        let switchable = SwitchablePersistencePort(backing: backingStore)

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: switchable,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let uiStore = TraVerseUiStore(intentForwarder: bridge)
        bridge.attach(store: uiStore)

        // 1) Recorded Ride branch: finalize quarantined ride, fail SQLite commit on override, then retry successfully.
        try walRecorder.openSession(rideId: rideID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 2_000, lat: 55.7600, lon: 37.6100, segment: 0))
        let finalized = try XCTUnwrap(bridge.finalizeActiveRideFromWal())
        XCTAssertEqual(finalized.integrityFlag, .trimmedMotorized)
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(uiStore.postRide.integrity, .trimmedMotorized)
        XCTAssertTrue(uiStore.postRide.canOverrideDescent)
        XCTAssertTrue(bridge.allUnlockedCellIDs().isEmpty)

        switchable.failSaves = true
        uiStore.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)

        XCTAssertTrue(bridge.allUnlockedCellIDs().isEmpty, "Failed SQLite commit must NOT mutate in-memory unlockedCells")
        XCTAssertEqual(uiStore.postRide.integrity, .trimmedMotorized, "UI integrity must remain trimmedMotorized when SQLite fails")
        XCTAssertTrue(uiStore.postRide.canOverrideDescent, "Override button must stay retryable after SQLite failure")
        XCTAssertGreaterThanOrEqual(uiStore.postRide.quarantinedSegmentCount, 1)
        XCTAssertNotNil(uiStore.postRide.errorMessage, "SQLite failure must surface an error message to UI")
        XCTAssertNotNil(bridge.lastDescentOverrideError)
        XCTAssertEqual(try backingStore.loadMainRideSync(rideId: rideID)?.integrityFlag, .trimmedMotorized)

        // Retry after SQLite becomes healthy -> must commit, update unlockedCells, clear error, and disable override button.
        switchable.failSaves = false
        uiStore.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)

        XCTAssertEqual(uiStore.postRide.integrity, .userOverriddenDescent)
        XCTAssertFalse(uiStore.postRide.canOverrideDescent)
        XCTAssertEqual(uiStore.postRide.quarantinedSegmentCount, 0)
        XCTAssertNil(uiStore.postRide.errorMessage)
        XCTAssertNil(bridge.lastDescentOverrideError)
        let recordedCellsAfterRetry = bridge.allUnlockedCellIDs()
        XCTAssertFalse(recordedCellsAfterRetry.isEmpty)
        let persistedRecorded = try XCTUnwrap(try backingStore.loadMainRideSync(rideId: rideID))
        XCTAssertEqual(persistedRecorded.integrityFlag, .userOverriddenDescent)
        XCTAssertEqual(persistedRecorded.quarantinedSegmentCount, 0)

        // 2) Imported Activity branch: import quarantined GPX, fail SQLite commit on override, then retry successfully.
        let importedPoints = [
            NativeTrackPoint(timestampMs: 20_000, lat: 55.8000, lon: 37.7000, segment: 0),
            NativeTrackPoint(timestampMs: 25_000, lat: 55.8200, lon: 37.7000, segment: 0),
        ]
        let imported = ImportedActivity(
            track: NativeParsedTrack(format: .gpx, points: importedPoints),
            cells: [],
            integrityFlag: .trimmedMotorized,
            classifiedSegments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: 2, classification: .suspectedMotorized, maxSpeedKmh: 64, avgGradePct: -4, distanceMeters: 2224),
            ]
        )
        try bridge.recordImportedActivities([imported])
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(uiStore.postRide.integrity, .trimmedMotorized)
        XCTAssertTrue(uiStore.postRide.canOverrideDescent)
        let cellsBeforeImportOverride = Set(bridge.allUnlockedCellIDs())

        switchable.failSaves = true
        uiStore.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)

        XCTAssertEqual(Set(bridge.allUnlockedCellIDs()), cellsBeforeImportOverride, "Failed imported descent-override must NOT mutate unlockedCells")
        XCTAssertEqual(uiStore.postRide.integrity, .trimmedMotorized)
        XCTAssertTrue(uiStore.postRide.canOverrideDescent)
        XCTAssertNotNil(uiStore.postRide.errorMessage)
        XCTAssertNotNil(bridge.lastDescentOverrideError)

        switchable.failSaves = false
        uiStore.overrideQuarantinedDescent()
        try await Task.sleep(nanoseconds: 50_000_000)

        XCTAssertEqual(uiStore.postRide.integrity, .userOverriddenDescent)
        XCTAssertFalse(uiStore.postRide.canOverrideDescent)
        XCTAssertEqual(uiStore.postRide.quarantinedSegmentCount, 0)
        XCTAssertNil(uiStore.postRide.errorMessage)
        XCTAssertNil(bridge.lastDescentOverrideError)
        XCTAssertGreaterThan(bridge.allUnlockedCellIDs().count, cellsBeforeImportOverride.count)
    }

    @MainActor
    func testTrimmedMotorizedRidePersistsQuarantinedSegmentBoundariesAcrossRestart() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-quarantine-seg-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()

        // Mixed ride: clean points [0, 1, 2], motorized segment [2, 3, 4] (shared boundary vertex at 2), clean tail [5, 6].
        let mixedClassification = NativeTrackClassification(
            integrityFlag: .trimmedMotorized,
            segments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: 3, classification: .clean, maxSpeedKmh: 24, avgGradePct: 0.5, distanceMeters: 222),
                NativeClassifiedSegment(startIndex: 2, endIndex: 5, classification: .suspectedMotorized, maxSpeedKmh: 68, avgGradePct: 0.0, distanceMeters: 2224),
                NativeClassifiedSegment(startIndex: 5, endIndex: 7, classification: .clean, maxSpeedKmh: 21, avgGradePct: 0.0, distanceMeters: 111),
            ],
            pointDiscarded: [false, false, false, false, false, false, false],
            suspectedMotorizedCount: 1,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
        let nativeCore = MockPersistenceNativeCore(customClassification: mixedClassification)
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let store1 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)

        let bridge1 = TraVerseLiveRuntimeBridge(
            persistence: store1,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )

        let fixes = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 5_000, lat: 55.7510, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 10_000, lat: 55.7520, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 15_000, lat: 55.7620, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 20_000, lat: 55.7720, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 25_000, lat: 55.7730, lon: 37.6100, segment: 0),
            NativeTrackPoint(timestampMs: 30_000, lat: 55.7740, lon: 37.6100, segment: 0),
        ]
        try walRecorder.openSession(rideId: rideID)
        for fix in fixes {
            try walRecorder.appendFix(fix)
        }
        let finalized = try XCTUnwrap(bridge1.finalizeActiveRideFromWal())
        XCTAssertEqual(finalized.integrityFlag, .trimmedMotorized)

        // Verify KMP Ride JSON payload also contains split segments with suspectedMotorized flags.
        let record = AtlasMainRideRecord(
            rideId: rideID,
            riderId: riderID,
            startedAtMs: 1_000,
            endedAtMs: 30_000,
            distanceMeters: finalized.distanceMeters,
            startH3Res8: finalized.startH3Res8,
            unlockedHexIds: finalized.unlockedCells,
            res7FilterHexIds: [],
            integrityFlag: .trimmedMotorized,
            fixes: fixes,
            classification: mixedClassification,
            dropDiscardedFixes: true
        )
        let rideJSON = try record.encodeRideJSON()
        let rideObj = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(rideJSON.utf8)) as? [String: Any])
        let trackObj = try XCTUnwrap(rideObj["track"] as? [String: Any])
        let jsonSegments = try XCTUnwrap(trackObj["segments"] as? [[String: Any]])
        XCTAssertEqual(jsonSegments.count, 3)
        XCTAssertEqual(jsonSegments.map { $0["suspectedMotorized"] as? Bool }, [false, true, false])
        store1.close()

        // Cold restart: reload from main.sqlite and verify quarantined & cycling segment boundaries are intact.
        let store2 = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { store2.close() }
        let reloaded = try XCTUnwrap(try store2.loadMainRideSync(rideId: rideID))
        XCTAssertEqual(reloaded.integrityFlag, .trimmedMotorized)
        XCTAssertEqual(reloaded.quarantinedSegmentCount, 1)
        let segments = try XCTUnwrap(reloaded.track?.segments)
        XCTAssertEqual(segments.count, 3)
        XCTAssertEqual(segments[0].suspectedMotorized, false)
        XCTAssertEqual(segments[0].points.count, 3)
        XCTAssertEqual(segments[1].suspectedMotorized, true)
        XCTAssertEqual(segments[1].points.count, 2)
        XCTAssertEqual(segments[2].suspectedMotorized, false)
        XCTAssertEqual(segments[2].points.count, 2)

        // Verify TrackClassificationMapper also splits at teleport breaks and drops discarded drift points when enabled.
        let driftAndTeleport = NativeTrackClassification(
            integrityFlag: .clean,
            segments: [
                NativeClassifiedSegment(startIndex: 0, endIndex: 2, classification: .clean, maxSpeedKmh: 20, avgGradePct: 0, distanceMeters: 100),
                NativeClassifiedSegment(startIndex: 1, endIndex: 3, classification: .breakTeleport, maxSpeedKmh: 180, avgGradePct: 0, distanceMeters: 5000),
                NativeClassifiedSegment(startIndex: 2, endIndex: 4, classification: .clean, maxSpeedKmh: 20, avgGradePct: 0, distanceMeters: 100),
            ],
            pointDiscarded: [false, true, false, false],
            suspectedMotorizedCount: 0,
            teleportBreakCount: 1,
            unverifiedNoTimestampCount: 0
        )
        let mapped = TrackClassificationMapper.buildSegments(
            fixes: Array(fixes.prefix(4)),
            classification: driftAndTeleport,
            dropDiscardedFixes: true
        )
        XCTAssertEqual(mapped.count, 2)
        XCTAssertEqual(mapped[0].points.count, 1)
        XCTAssertEqual(mapped[1].points.count, 2)
    }

    @MainActor
    func testCompletingRideDoesNotClobberQuestPlannedRouteAndQuestGpxExportsValhallaRoute() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-quest-route-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let packDirURL = tmp.appendingPathComponent("ru-mow-moscow-center", isDirectory: true)
        try FileManager.default.createDirectory(at: packDirURL, withIntermediateDirectories: true)

        let valhallaQuestRoute = [
            RedactedGeoPoint(latDeg: 55.8100, lonDeg: 37.6500),
            RedactedGeoPoint(latDeg: 55.8150, lonDeg: 37.6550),
            RedactedGeoPoint(latDeg: 55.8200, lonDeg: 37.6600),
        ]
        let nativeCore = MockPersistenceNativeCore(routedCoordinates: valhallaQuestRoute)
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { sqliteStore.close() }

        let riderID = TraVerseUuidV7Generator.generate()
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder,
            installedPackDirectory: packDirURL
        )

        // Before any Quest route is computed, completing a Ride must NOT populate plannedRoutePoints() with recorded Track.
        let preQuestRideID = TraVerseUuidV7Generator.generate()
        try walRecorder.openSession(rideId: preQuestRideID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 1_000, lat: 55.7100, lon: 37.5100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 5_000, lat: 55.7120, lon: 37.5100, segment: 0))
        XCTAssertNotNil(bridge.finalizeActiveRideFromWal())
        XCTAssertTrue(bridge.plannedRoutePoints().isEmpty, "Completed Ride Track must never populate Quest plannedRoutePoints()")

        // Compute Quest Route via Valhalla.
        let planned = try bridge.computeQuestPlannedRoute(waypoints: [
            RedactedGeoPoint(latDeg: 55.8100, lonDeg: 37.6500),
            RedactedGeoPoint(latDeg: 55.8200, lonDeg: 37.6600),
        ])
        XCTAssertEqual(planned.map(\.lat), [55.8100, 55.8150, 55.8200])
        XCTAssertEqual(bridge.plannedRoutePoints().map(\.lat), [55.8100, 55.8150, 55.8200])

        // Record & complete a second Ride along completely different coordinates -> must NOT clobber Quest planned Route.
        let ride2ID = TraVerseUuidV7Generator.generate()
        try walRecorder.openSession(rideId: ride2ID)
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 10_000, lat: 55.7500, lon: 37.6100, segment: 0))
        try walRecorder.appendFix(NativeTrackPoint(timestampMs: 15_000, lat: 55.7520, lon: 37.6100, segment: 0))
        XCTAssertNotNil(bridge.finalizeActiveRideFromWal())

        XCTAssertEqual(bridge.plannedRoutePoints().map(\.lat), [55.8100, 55.8150, 55.8200])

        // Export Quest GPX via TraVerseUiStore -> must contain Valhalla planned Route, NOT recorded Ride Track.
        let gpxAdapter = LiveRouteGpxExportAdapter(
            nativeCore: nativeCore,
            plannedRoute: { bridge.plannedRoutePoints() },
            activeZones: { [] }
        )
        let uiStore = TraVerseUiStore(routeGpxExportPort: gpxAdapter, intentForwarder: bridge)
        let rawExportedURL = await uiStore.exportQuestGpx()
        let exportedURL = try XCTUnwrap(rawExportedURL)
        defer { try? FileManager.default.removeItem(at: exportedURL) }
        let xml = try String(contentsOf: exportedURL, encoding: .utf8)
        XCTAssertTrue(xml.contains("55.8100000"), "Quest GPX must include Valhalla Route start point")
        XCTAssertTrue(xml.contains("55.8150000"), "Quest GPX must include Valhalla Route midpoint")
        XCTAssertTrue(xml.contains("55.8200000"), "Quest GPX must include Valhalla Route goal point")
        XCTAssertFalse(xml.contains("55.7500"), "Quest GPX must NOT export previously recorded Ride Track")
        XCTAssertFalse(xml.contains("55.7100"), "Quest GPX must NOT export earlier recorded Ride Track")
    }

    @MainActor
    func testLiveHudApplies30SecondGapBreakMatchingWalFinalization() async throws {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-tunnel-gap-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tmp, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: tmp) }

        let mainDbURL = tmp.appendingPathComponent("main.sqlite")
        let walDirURL = tmp.appendingPathComponent("wal", isDirectory: true)
        let riderID = TraVerseUuidV7Generator.generate()
        let rideID = TraVerseUuidV7Generator.generate()
        let nativeCore = MockPersistenceNativeCore()
        let walRecorder = LiveWalRideRecorder(walDirectoryURL: walDirURL, nativeCore: nativeCore)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        defer { sqliteStore.close() }

        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder
        )
        let uiStore = TraVerseUiStore(intentForwarder: bridge)
        bridge.attach(store: uiStore)

        XCTAssertTrue(bridge.startRide(title: "Tunnel Ride"))
        try walRecorder.openSession(rideId: rideID)

        let fixes = [
            NativeTrackPoint(timestampMs: 1_000, lat: 55.7500, lon: 37.6100, segment: 0),
            // +15 s (<= 30 s): ~111.2 m accumulated
            NativeTrackPoint(timestampMs: 16_000, lat: 55.7510, lon: 37.6100, segment: 0),
            // +30 s (exact defaultGapBreakMs boundary, <= 30 s): ~111.2 m accumulated
            NativeTrackPoint(timestampMs: 46_000, lat: 55.7520, lon: 37.6100, segment: 0),
            // +60 s tunnel GPS dropout (> 30 s) + 2.2 km straight-line displacement: MUST NOT jump distance or elapsed!
            NativeTrackPoint(timestampMs: 106_000, lat: 55.7720, lon: 37.6100, segment: 0),
            // +15 s after tunnel exit (<= 30 s): ~111.2 m accumulated
            NativeTrackPoint(timestampMs: 121_000, lat: 55.7730, lon: 37.6100, segment: 0),
            // Backward timestamp skew: MUST NOT accumulate distance or elapsed!
            NativeTrackPoint(timestampMs: 115_000, lat: 55.7830, lon: 37.6100, segment: 0),
        ]

        for fix in fixes {
            try walRecorder.appendFix(fix)
            bridge.recordLiveFix(fix)
        }
        try await Task.sleep(nanoseconds: 50_000_000)

        let liveDistance = bridge.liveDistanceMeters
        XCTAssertEqual(liveDistance, 333.6, accuracy: 10.0, "Tunnel >30s gap and backward timestamp must NOT add straight-line jump distance")
        XCTAssertEqual(bridge.liveElapsedMs, 60_000, "Tunnel >30s gap duration must NOT inflate active elapsed time")
        XCTAssertEqual(uiStore.activeRide.distanceKmFormatted, "0.33")
        XCTAssertEqual(uiStore.activeRide.elapsedFormatted, "01:00")

        let finalized = try XCTUnwrap(bridge.finalizeActiveRideFromWal())
        XCTAssertEqual(finalized.gapBreakCount, 2)
        XCTAssertEqual(finalized.segmentCount, 3)
        XCTAssertEqual(finalized.distanceMeters, liveDistance, accuracy: 1e-6, "Live HUD distance must match WAL finalization with zero downward jump")
    }

    private func makeSyntheticTar(entries: [(String, Data)]) -> Data {
        var out = Data()
        for (name, payload) in entries {
            var header = [UInt8](repeating: 0, count: 512)
            let nameBytes = Array(name.utf8)
            for (i, b) in nameBytes.prefix(100).enumerated() { header[i] = b }
            for (i, b) in Array("0000644\0".utf8).enumerated() { header[100 + i] = b }
            let sizeOctal = String(format: "%011o", payload.count)
            for (i, b) in Array(sizeOctal.utf8).enumerated() { header[124 + i] = b }
            header[156] = UInt8(ascii: "0")
            for i in 148..<156 { header[i] = UInt8(ascii: " ") }
            let checksum = header.reduce(0) { $0 + Int($1) }
            let checksumStr = String(format: "%06o\0 ", checksum)
            for (i, b) in Array(checksumStr.utf8).prefix(8).enumerated() { header[148 + i] = b }
            out.append(contentsOf: header)
            out.append(payload)
            let remainder = payload.count % 512
            if remainder != 0 {
                out.append(contentsOf: [UInt8](repeating: 0, count: 512 - remainder))
            }
        }
        out.append(contentsOf: [UInt8](repeating: 0, count: 1024))
        return out
    }
}

private struct FailingPersistencePort: AtlasRidePersistencePort {
    func hasPersistedRideSync(rideId: String) throws -> Bool { false }
    func saveMainRideSync(record: AtlasMainRideRecord) throws { throw CocoaError(.fileWriteOutOfSpace) }
    func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String { throw CocoaError(.fileWriteOutOfSpace) }
    func unlockedCellIDsSync() throws -> [UInt64] { [] }
    func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws { throw CocoaError(.fileWriteOutOfSpace) }
    func activePrivacyZonesSync() throws -> [PersistedPrivacyZone] { [] }
    func deletePrivacyZoneSync(zoneId: String) throws -> Bool { false }
}

private final class MockLocationManager: LocationManagerControlling, @unchecked Sendable {
    weak var delegate: CLLocationManagerDelegate?
    var desiredAccuracy: CLLocationAccuracy = kCLLocationAccuracyBest
    var distanceFilter: CLLocationDistance = kCLDistanceFilterNone
    var authorizationStatus: CLAuthorizationStatus
    var accuracyAuthorization: CLAccuracyAuthorization = .fullAccuracy

    init(status: CLAuthorizationStatus) {
        self.authorizationStatus = status
    }

    func requestWhenInUseAuthorization() {}
    func requestAlwaysAuthorization() {}
    func startUpdatingLocation() {}
    func stopUpdatingLocation() {}
    func configureFitnessBackgroundSession(allowsBackgroundUpdates: Bool) {}
}

private final class SwitchablePersistencePort: AtlasRidePersistencePort, @unchecked Sendable {
    private let lock = NSLock()
    private let backing: SqliteAtlasMainStore
    private var _failSaves = false
    private var _progressRefreshRideCounts: [Int] = []

    init(backing: SqliteAtlasMainStore) {
        self.backing = backing
    }

    var failSaves: Bool {
        get { lock.withLock { _failSaves } }
        set { lock.withLock { _failSaves = newValue } }
    }

    var progressRefreshRideCounts: [Int] {
        lock.withLock { _progressRefreshRideCounts }
    }

    func requestConfirmedRideProgressRefresh(riderId: String) {
        guard let count = try? backing.persistedRideCountSync() else { return }
        lock.withLock { _progressRefreshRideCounts.append(count) }
    }

    func hasPersistedRideSync(rideId: String) throws -> Bool {
        try backing.hasPersistedRideSync(rideId: rideId)
    }

    func saveMainRideSync(record: AtlasMainRideRecord) throws {
        if failSaves { throw CocoaError(.fileWriteOutOfSpace) }
        try backing.saveMainRideSync(record: record)
    }

    func ingestMainRideSync(record: AtlasMainRideRecord) throws -> String {
        if failSaves { throw CocoaError(.fileWriteOutOfSpace) }
        return try backing.ingestMainRideSync(record: record)
    }

    func unlockedCellIDsSync() throws -> [UInt64] {
        try backing.unlockedCellIDsSync()
    }

    func savePrivacyZoneSync(_ zone: PersistedPrivacyZone) throws {
        if failSaves { throw CocoaError(.fileWriteOutOfSpace) }
        try backing.savePrivacyZoneSync(zone)
    }

    func activePrivacyZonesSync() throws -> [PersistedPrivacyZone] {
        try backing.activePrivacyZonesSync()
    }

    func deletePrivacyZoneSync(zoneId: String) throws -> Bool {
        try backing.deletePrivacyZoneSync(zoneId: zoneId)
    }

    func listBikesSync() throws -> [PersistedBike] {
        try backing.listBikesSync()
    }

    func saveBikeSync(_ bike: PersistedBike) throws {
        if failSaves { throw CocoaError(.fileWriteOutOfSpace) }
        try backing.saveBikeSync(bike)
    }

    func deleteBikeSync(bikeId: String) throws -> Bool {
        if failSaves { throw CocoaError(.fileWriteOutOfSpace) }
        return try backing.deleteBikeSync(bikeId: bikeId)
    }

    func listBikesWithMileageSync() throws -> [PersistedBikeWithMileage] {
        try backing.listBikesWithMileageSync()
    }

    func databaseSummarySync() throws -> AtlasDatabaseSummary {
        try backing.databaseSummarySync()
    }
}

private final class MockPersistenceNativeCore: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    private let markAllMotorized: Bool
    private let forceZeroRes8: Bool
    private let customClassification: NativeTrackClassification?
    private let routedCoordinates: [RedactedGeoPoint]?
    private var nextHandle: UInt64 = 1
    private var walPathByHandle: [UInt64: String] = [:]
    private var walFixesByPath: [String: [NativeTrackPoint]] = [:]

    init(
        markAllMotorized: Bool = false,
        forceZeroRes8: Bool = false,
        customClassification: NativeTrackClassification? = nil,
        routedCoordinates: [RedactedGeoPoint]? = nil
    ) {
        self.markAllMotorized = markAllMotorized
        self.forceZeroRes8 = forceZeroRes8
        self.customClassification = customClassification
        self.routedCoordinates = routedCoordinates
    }

    func abiSnapshot() throws -> NativeCoreABISnapshot {
        NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
    }

    func close() {}

    func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
        if forceZeroRes8 && resolution == 8 {
            return 0
        }
        let latBucket = UInt64(max(1, Int(((lat + 90.0) * 1_000.0).rounded())))
        let lonBucket = UInt64(max(1, Int(((lon + 180.0) * 1_000.0).rounded())))
        return (UInt64(max(1, resolution)) << 56) | (latBucket << 24) | lonBucket
    }

    func cellToLatLng(_ cell: UInt64) throws -> (lat: Double, lon: Double) {
        (55.75, 37.61)
    }

    func cellToParent(_ cell: UInt64, resolution: Int32) throws -> UInt64 {
        (UInt64(max(1, resolution)) << 56) | (cell & 0x00FF_FFFF_FFFF_FF00)
    }

    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] {
        try trackToCells(points, resolution: resolution, confirmedDescent: false, elevationProvider: nil)
    }

    func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] {
        if markAllMotorized && !confirmedDescent {
            return []
        }
        return try Array(Set(points.map { try latLngToCell(lat: $0.lat, lon: $0.lon, resolution: resolution) })).sorted()
    }

    func classifyTrack(_ points: [NativeTrackPoint], elevationProvider: NativeElevationProvider?) throws -> NativeTrackClassification {
        if let customClassification {
            return customClassification
        }
        guard !points.isEmpty else {
            return NativeTrackClassification(integrityFlag: .clean, segments: [], pointDiscarded: [], suspectedMotorizedCount: 0, teleportBreakCount: 0, unverifiedNoTimestampCount: 0)
        }
        if markAllMotorized {
            return NativeTrackClassification(
                integrityFlag: .trimmedMotorized,
                segments: [NativeClassifiedSegment(startIndex: 0, endIndex: points.count, classification: .suspectedMotorized, maxSpeedKmh: 62, avgGradePct: -5, distanceMeters: 0)],
                pointDiscarded: [Bool](repeating: false, count: points.count),
                suspectedMotorizedCount: 1,
                teleportBreakCount: 0,
                unverifiedNoTimestampCount: 0
            )
        }
        return NativeTrackClassification(
            integrityFlag: .clean,
            segments: [NativeClassifiedSegment(startIndex: 0, endIndex: points.count, classification: .clean, maxSpeedKmh: 22, avgGradePct: 0, distanceMeters: 0)],
            pointDiscarded: [Bool](repeating: false, count: points.count),
            suspectedMotorizedCount: 0,
            teleportBreakCount: 0,
            unverifiedNoTimestampCount: 0
        )
    }

    func clipCircles(_ points: [NativeTrackPoint], circles: [NativeCircle]) throws -> [NativeTrackPoint] {
        points.filter { pt in
            !circles.contains { circle in
                LiveLocationFixFilter.haversineMeters(lat1: pt.lat, lon1: pt.lon, lat2: circle.lat, lon2: circle.lon) <= circle.radiusMeters
            }
        }
    }

    func bicycleRoute(packDirectory: URL, waypoints: [RedactedGeoPoint]) throws -> [RedactedGeoPoint] {
        routedCoordinates ?? waypoints
    }

    func openWal(path: String) throws -> UInt64 {
        FileManager.default.createFile(atPath: path, contents: Data("TVW1".utf8))
        return lock.withLock {
            let h = nextHandle
            nextHandle += 1
            walPathByHandle[h] = path
            if walFixesByPath[path] == nil { walFixesByPath[path] = [] }
            return h
        }
    }

    func appendWalFix(handle: UInt64, point: NativeTrackPoint) throws {
        try lock.withLock {
            guard let path = walPathByHandle[handle] else { throw NativeCoreBridgeError.unavailable }
            walFixesByPath[path, default: []].append(point)
        }
    }

    func closeWal(handle: UInt64) throws {
        lock.withLock {
            walPathByHandle[handle] = nil
        }
    }

    func recoverWal(path: String, gapBreakMs: UInt64) throws -> NativeWalRecoveryResult {
        let rawFixes = lock.withLock { walFixesByPath[path] ?? [] }
        let effectiveGap = (gapBreakMs == 0) ? LiveWalRideRecorder.defaultGapBreakMs : gapBreakMs
        var recoveredFixes = [NativeTrackPoint]()
        var hasPrev = false
        var prevTs: Int64 = 0
        var prevRawSeg: UInt32 = 0
        var logicalSeg: UInt32 = 0
        var gapBreaks: UInt32 = 0

        for var fix in rawFixes {
            if hasPrev {
                let backwardOrGap = (fix.timestampMs < prevTs)
                    || ((UInt64(bitPattern: fix.timestampMs) &- UInt64(bitPattern: prevTs)) > effectiveGap)
                if backwardOrGap {
                    logicalSeg &+= 1
                    gapBreaks &+= 1
                } else if fix.segment != prevRawSeg {
                    logicalSeg &+= 1
                }
            } else {
                hasPrev = true
                logicalSeg = 0
            }
            prevTs = fix.timestampMs
            prevRawSeg = fix.segment
            fix.segment = logicalSeg
            recoveredFixes.append(fix)
        }
        return NativeWalRecoveryResult(
            fixes: recoveredFixes,
            formatVersion: 1,
            droppedCorruptTail: false,
            segmentCount: recoveredFixes.isEmpty ? 0 : (logicalSeg + 1),
            gapBreakCount: gapBreaks,
            truncatedTailBytes: 0
        )
    }
}
