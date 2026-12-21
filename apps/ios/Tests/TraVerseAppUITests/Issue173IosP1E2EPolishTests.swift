import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class Issue173IosP1E2EPolishTests: XCTestCase {
    private final class SpyRoutingNativeCore: NativeCoreBridging, @unchecked Sendable {
        private let lock = NSLock()
        private var _recordedProfiles: [NativeBicycleRoutingProfile] = []
        private let latLngCellProvider: @Sendable (Double, Double) -> UInt64

        var recordedProfiles: [NativeBicycleRoutingProfile] {
            lock.withLock { _recordedProfiles }
        }

        init(latLngCellProvider: @escaping @Sendable (Double, Double) -> UInt64 = { lat, lon in
            let latBucket = UInt64(max(0, Int(((lat + 90.0) * 10_000.0).rounded())))
            let lonBucket = UInt64(max(0, Int(((lon + 180.0) * 10_000.0).rounded())))
            return (latBucket << 24) ^ lonBucket
        }) {
            self.latLngCellProvider = latLngCellProvider
        }

        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
        }

        func latLngToCell(lat: Double, lon: Double, resolution: Int32) throws -> UInt64 {
            latLngCellProvider(lat, lon)
        }

        func trackToCells(_ points: [NativeTrackPoint], resolution: Int32) throws -> [UInt64] { [] }
        func trackToCells(_ points: [NativeTrackPoint], resolution: Int32, confirmedDescent: Bool, elevationProvider: NativeElevationProvider?) throws -> [UInt64] { [] }
        func parseImportTrack(fd: Int32, format: NativeImportFormat) throws -> NativeParsedTrack { throw NativeCoreBridgeError.unavailable }
        func streamImportZip(fd: Int32) throws -> [NativeParsedTrack] { [] }
        func close() {}

        func bicycleRoute(
            packDirectory: URL,
            waypoints: [RedactedGeoPoint],
            profile: NativeBicycleRoutingProfile
        ) throws -> [RedactedGeoPoint] {
            lock.withLock { _recordedProfiles.append(profile) }
            return waypoints
        }
    }

    // MARK: - P1-1 Delayed GPS Permission / Welcome Steal

    @MainActor
    func testUserLocationOverlayIsDisabledUntilLocationPermissionGranted() {
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .atlasCorridor, isLocationAuthorized: false))
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .sunlightActiveRide, isLocationAuthorized: false))
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .sharePostcard, isLocationAuthorized: true))
        XCTAssertTrue(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .atlasCorridor, isLocationAuthorized: true))
        XCTAssertTrue(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .sunlightActiveRide, isLocationAuthorized: true))

        let store = TraVerseUiStore(initialRoute: .onboardingWelcome)
        store.atlasMap.locationAuthorization = .notDetermined
        XCTAssertFalse(store.makeMapViewportContext(for: .atlasCorridor).isLocationAuthorized)

        store.atlasMap.locationAuthorization = .denied
        XCTAssertFalse(store.makeMapViewportContext(for: .atlasCorridor).isLocationAuthorized)

        store.handleLiveLocationAuthorizationChange(.authorizedWhenInUse, accuracy: .full)
        XCTAssertTrue(store.makeMapViewportContext(for: .atlasCorridor).isLocationAuthorized)
    }

    // MARK: - P1-2 Honest Postcard 9:16 Copy

    func testPostcardPrivacyCopyIsHonestWhenNoPrivacyZonesConfigured() {
        let unmasked = PostRideShareCardView.privacyCopy(isPrivacyZoneMasked: false, privacyZoneName: "Дом")
        XCTAssertEqual(unmasked.headerPillValue, "АТЛАС · ЛОКАЛЬНО")
        XCTAssertEqual(unmasked.overlayLeadingText, "Зона «Дом» не настроена")
        XCTAssertFalse(unmasked.showMapPrivacyPill)
        XCTAssertFalse(unmasked.headerPillValue.contains("СКРЫТ"))
        XCTAssertFalse(unmasked.overlayLeadingText.contains("скрыта"))
        XCTAssertFalse(unmasked.footerText.contains("скрыта"))

        let masked = PostRideShareCardView.privacyCopy(
            isPrivacyZoneMasked: true,
            privacyZoneName: "Дом",
            privacyZoneRadiusMeters: 1500
        )
        XCTAssertEqual(masked.headerPillValue, "ДОМ СКРЫТ")
        XCTAssertEqual(masked.overlayLeadingText, "Дом скрыт (1,5 км)")
        XCTAssertTrue(masked.showMapPrivacyPill)
        XCTAssertTrue(masked.footerText.contains("Зона «Дом» скрыта (1,5 км)"))
    }

    // MARK: - P1-3 Chain Scrubber Negative Offset Round-Trip

    @MainActor
    func testGarageChainScrubberPersistsInitialWearGreaterThanBikeTotalDistance() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("issue173-chain-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let bikeId = TraVerseUuidV7Generator.generate()
        try sqliteStore.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Trek Checkpoint SL",
            valhallaProfile: .road,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true,
            createdAtMs: 1_700_000_000_000
        ))
        _ = try sqliteStore.ingestMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "Short ride",
            startedAtMs: 1_700_000_100_000,
            endedAtMs: 1_700_000_200_000,
            distanceMeters: 100.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "NATIVE_GPS",
            fixes: [NativeTrackPoint(timestampMs: 1_700_000_100_000, lat: 55.75, lon: 37.62)]
        ))

        let core = SpyRoutingNativeCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, intentForwarder: bridge)
        bridge.attach(store: store)
        bridge.loadGarage()
        try await Task.sleep(nanoseconds: 100_000_000)

        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 0)
        // Drag scrubber to 60% of 300 km = 180 km on a bike with only 0.1 km total distance.
        store.commitChainWearScrubber(0.6)
        await store.waitForPendingChainWearCommit()
        try await Task.sleep(nanoseconds: 100_000_000)

        let reloaded = try sqliteStore.listBikesWithMileageSync()
        let savedBike = try XCTUnwrap(reloaded.first(where: { $0.id == bikeId }))
        XCTAssertEqual(savedBike.bike.chainKmOffset, -179.9, accuracy: 0.01)
        XCTAssertEqual(savedBike.chainKmCurrent, 180)
        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 180)

        // Adding a subsequent 10 km ride should advance chain wear from 180 km to 190 km.
        _ = try sqliteStore.ingestMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            title: "Follow-up ride",
            startedAtMs: 1_700_001_100_000,
            endedAtMs: 1_700_002_200_000,
            distanceMeters: 10_000.0,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            sourceProvider: "NATIVE_GPS",
            fixes: [NativeTrackPoint(timestampMs: 1_700_001_100_000, lat: 55.75, lon: 37.62)]
        ))
        let afterFollowUp = try XCTUnwrap(try sqliteStore.listBikesWithMileageSync().first(where: { $0.id == bikeId }))
        XCTAssertEqual(afterFollowUp.chainKmCurrent, 190)
    }

    // MARK: - QA P1-A Fog Filter Across All variantIndex Values

    func testFogQuestWaypointsPrioritizeUnexploredHexesForNonZeroVariantIndex() throws {
        let center = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)
        let bbox = (minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.69)
        let core = SpyRoutingNativeCore()

        let dir0 = QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: bbox, unlockedCells: [], nativeCore: core, variantIndex: 0)
        let dir1 = QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: bbox, unlockedCells: [], nativeCore: core, variantIndex: 1)

        let cell0 = try core.latLngToCell(lat: dir0.waypoints[1].latDeg, lon: dir0.waypoints[1].lonDeg, resolution: 10)
        let cell1 = try core.latLngToCell(lat: dir1.waypoints[1].latDeg, lon: dir1.waypoints[1].lonDeg, resolution: 10)
        let unlocked: Set<UInt64> = [cell0, cell1]

        let picked = QuestRouteMetricsCalculator.fogQuestWaypoints(
            center: center,
            bbox: bbox,
            unlockedCells: unlocked,
            nativeCore: core,
            variantIndex: 1
        )
        XCTAssertNotEqual(picked.sectorTitle, dir0.sectorTitle)
        XCTAssertNotEqual(picked.sectorTitle, dir1.sectorTitle)
    }

    func testFogQuestWaypointsCycleThroughDistinctFogSectorsWithoutRepetition() throws {
        let center = RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423)
        let bbox = (minLat: 55.70, maxLat: 55.80, minLon: 37.55, maxLon: 37.69)
        let core = SpyRoutingNativeCore()

        let allDirs = (0..<6).map { idx in
            QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: bbox, unlockedCells: [], nativeCore: core, variantIndex: idx)
        }
        // Mark sectors 0..2 unlocked; sectors 3..5 remain in fog.
        let unlocked = Set(try (0..<3).map { idx in
            try core.latLngToCell(lat: allDirs[idx].waypoints[1].latDeg, lon: allDirs[idx].waypoints[1].lonDeg, resolution: 10)
        })

        let pickedTitles = (0..<3).map { variant in
            QuestRouteMetricsCalculator.fogQuestWaypoints(
                center: center,
                bbox: bbox,
                unlockedCells: unlocked,
                nativeCore: core,
                variantIndex: variant
            ).sectorTitle
        }
        XCTAssertEqual(pickedTitles, [allDirs[3].sectorTitle, allDirs[4].sectorTitle, allDirs[5].sectorTitle])
        XCTAssertEqual(Set(pickedTitles).count, 3)

        // When all 6 sectors are unlocked, fall back deterministically to normalizedStart.
        let allUnlocked = Set(try (0..<6).map { idx in
            try core.latLngToCell(lat: allDirs[idx].waypoints[1].latDeg, lon: allDirs[idx].waypoints[1].lonDeg, resolution: 10)
        })
        XCTAssertEqual(
            QuestRouteMetricsCalculator.fogQuestWaypoints(center: center, bbox: bbox, unlockedCells: allUnlocked, nativeCore: core, variantIndex: 2).sectorTitle,
            allDirs[2].sectorTitle
        )
    }

    // MARK: - QA P1-B Pass Active Garage Bike Profile to Valhalla Routing

    func testComputeQuestPlannedRoutePassesActiveBikeProfileToValhalla() throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("issue173-valhalla-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqliteStore = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let core = SpyRoutingNativeCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqliteStore,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal,
            installedPackDirectory: tempRoot
        )
        let waypoints = [
            RedactedGeoPoint(latDeg: 55.751244, lonDeg: 37.618423),
            RedactedGeoPoint(latDeg: 55.758000, lonDeg: 37.628000)
        ]

        // Default with no bikes -> .city
        _ = try bridge.computeQuestPlannedRoute(waypoints: waypoints)

        // Default bike with Road profile -> .road
        try sqliteStore.saveBikeSync(PersistedBike(
            id: TraVerseUuidV7Generator.generate(),
            name: "Roadie",
            valhallaProfile: .road,
            isDefault: true,
            createdAtMs: 1_000
        ))
        _ = try bridge.computeQuestPlannedRoute(waypoints: waypoints)

        // Default bike with Light Gravel profile -> .gravel
        try sqliteStore.saveBikeSync(PersistedBike(
            id: TraVerseUuidV7Generator.generate(),
            name: "Gravel",
            valhallaProfile: .lightGravel,
            isDefault: true,
            createdAtMs: 2_000
        ))
        _ = try bridge.computeQuestPlannedRoute(waypoints: waypoints)

        // Default bike with MTB profile -> .mtb
        try sqliteStore.saveBikeSync(PersistedBike(
            id: TraVerseUuidV7Generator.generate(),
            name: "MTB",
            valhallaProfile: .mtb,
            isDefault: true,
            createdAtMs: 3_000
        ))
        _ = try bridge.computeQuestPlannedRoute(waypoints: waypoints)

        XCTAssertEqual(core.recordedProfiles, [.city, .road, .gravel, .mtb])
    }

    // MARK: - P1-4 Localized InfoPlist.strings & Clean iOS Copy

    func testRussianInfoPlistStringsExistAndIosFlowsHaveNoAndroidReferences() throws {
        let repoRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()

        let ruStringsURL = repoRoot.appendingPathComponent("apps/ios/TraVerseApp/ru.lproj/InfoPlist.strings")
        let ruStrings = try String(contentsOf: ruStringsURL, encoding: .utf8)
        XCTAssertTrue(ruStrings.contains("\"NSLocationWhenInUseUsageDescription\""))
        XCTAssertTrue(ruStrings.contains("\"NSLocationAlwaysAndWhenInUseUsageDescription\""))
        XCTAssertTrue(ruStrings.contains("\"NSHealthShareUsageDescription\""))
        XCTAssertTrue(ruStrings.contains("\"NSHealthUpdateUsageDescription\""))
        XCTAssertTrue(ruStrings.contains("геолокацию"))

        let flowFiles = [
            "apps/ios/Sources/TraVerseAppUI/Flows/OnboardingFlowViews.swift",
            "apps/ios/Sources/TraVerseAppUI/Flows/ImportPrivacyGarageBackupFlowViews.swift",
            "apps/ios/Sources/TraVerseAppUI/Flows/PaywallFlowViews.swift"
        ]
        for relPath in flowFiles {
            let content = try String(contentsOf: repoRoot.appendingPathComponent(relPath), encoding: .utf8)
            XCTAssertFalse(content.localizedCaseInsensitiveContains("android"), "Found 'Android' in iOS UI file \(relPath)")
            XCTAssertFalse(content.localizedCaseInsensitiveContains("google play"), "Found 'Google Play' in iOS UI file \(relPath)")
            XCTAssertFalse(content.contains("АТЛАС-БЭКАП · D-47 A"), "Found internal 'D-47 A' in \(relPath)")
        }
    }
}
