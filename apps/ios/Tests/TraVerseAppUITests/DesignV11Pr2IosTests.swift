import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class DesignV11Pr2IosTests: XCTestCase {
    private struct StubCore: NativeCoreBridging {
        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
        }
        func close() {}
    }

    // MARK: - 1. C1 Topo-Paper & Amber Map Style + Frontier-Only Metal Fog

    func testOfflineAtlasStyleUsesDesignV11C1MapTokensAndZeroHardcodedHex() throws {
        let basemap = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow/basemap.pmtiles")
        for mode in [TvThemeMode.atlasLight, .atlasDark, .sunlightHud] {
            let theme = TvTheme.resolve(mode)
            let json = try OfflineAtlasStyle.json(basemap: basemap, theme: theme, relief: true)
            let obj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
            let layers = try XCTUnwrap(obj["layers"] as? [[String: Any]])
            let ids = Set(layers.compactMap { $0["id"] as? String })

            XCTAssertTrue(ids.contains("background"))
            XCTAssertTrue(ids.contains("landuse-residential"))
            XCTAssertTrue(ids.contains("landcover-wood"))
            XCTAssertTrue(ids.contains("parks"))
            XCTAssertTrue(ids.contains("water"))
            XCTAssertTrue(ids.contains("water-stroke"))
            XCTAssertFalse(ids.contains("contours"))
            XCTAssertTrue(ids.contains("roads-casing"))
            XCTAssertTrue(ids.contains("roads"))
            XCTAssertTrue(ids.contains("road-primary"))
            XCTAssertTrue(ids.contains("road-motorway"))
            XCTAssertTrue(ids.contains("cycleways"))
            XCTAssertTrue(ids.contains("bridge-casing"))
            XCTAssertTrue(ids.contains("bridge-fill"))
            XCTAssertTrue(ids.contains("buildings-2d"))
            XCTAssertTrue(ids.contains("buildings-3d"))
            XCTAssertTrue(ids.contains("place-neighbourhood"))
            XCTAssertTrue(ids.contains("place-city"))

            XCTAssertTrue(json.contains(theme.mapFog.ground.hex))
            XCTAssertTrue(json.contains(theme.mapFog.forest.hex))
            XCTAssertTrue(json.contains(theme.mapFog.park.hex))
            XCTAssertTrue(json.contains(theme.mapFog.water.hex))
            XCTAssertTrue(json.contains(theme.mapFog.waterStroke.hex))
            XCTAssertTrue(json.contains(theme.mapFog.roadFill.hex))
            XCTAssertTrue(json.contains(theme.mapFog.roadCasing.hex))
            XCTAssertTrue(json.contains(theme.mapFog.roadPrimary.hex))
            XCTAssertTrue(json.contains(theme.mapFog.roadMotorway.hex))
            XCTAssertTrue(json.contains(String(theme.mapFog.cycleway.hex.prefix(7))))
            XCTAssertTrue(json.contains(theme.mapFog.bridgeCasing.hex))
            XCTAssertTrue(json.contains("© OpenStreetMap contributors"))
        }
    }

    func testFrontierOnlyMetalFogVisualConfigUsesAmberFrontierAndZeroInteriorOpacity() {
        let light = TvTheme.resolve(.atlasLight)
        let dark = TvTheme.resolve(.atlasDark)
        XCTAssertEqual(light.mapFog.hexInteriorOpacity, 0.0)
        XCTAssertEqual(dark.mapFog.hexInteriorOpacity, 0.0)

        let dayConfig = LiveMapLibreViewportProvider.makeFogVisualConfig(theme: light, isRecordingActive: false)
        XCTAssertEqual(dayConfig.frontierStrokeRgba.r, Float(light.mapFog.frontierStroke.red), accuracy: 1e-4)
        XCTAssertEqual(dayConfig.frontierStrokeRgba.g, Float(light.mapFog.frontierStroke.green), accuracy: 1e-4)
        XCTAssertEqual(dayConfig.frontierStrokeRgba.b, Float(light.mapFog.frontierStroke.blue), accuracy: 1e-4)
        XCTAssertEqual(dayConfig.frontierHaloRgba.a, Float(light.mapFog.frontierHalo.alpha), accuracy: 1e-4)
        XCTAssertFalse(dayConfig.isRecordingActive)

        let nightRecordingConfig = LiveMapLibreViewportProvider.makeFogVisualConfig(theme: dark, isRecordingActive: true)
        XCTAssertEqual(nightRecordingConfig.frontierStrokeRgba.r, Float(dark.mapFog.frontierStroke.red), accuracy: 1e-4)
        XCTAssertEqual(nightRecordingConfig.frontierStrokeRgba.g, Float(dark.mapFog.frontierStroke.green), accuracy: 1e-4)
        XCTAssertEqual(nightRecordingConfig.frontierStrokeRgba.b, Float(dark.mapFog.frontierStroke.blue), accuracy: 1e-4)
        XCTAssertTrue(nightRecordingConfig.isRecordingActive)
        XCTAssertFalse(nightRecordingConfig.shimmerEnabled)

        // Fog Z-order invariant preserved: fog stays strictly below Pass-2 X-ray route / privacy zone / user location.
        XCTAssertEqual(
            FogLayerZOrderPolicy.lowestAnchorLayerId(in: ["background", "roads", "route-stroke-xray", "user-location-dot"]),
            "route-stroke-xray"
        )
    }

    // MARK: - 2. 4-Tab Navigation, Predictable Back, Theme Switcher & Clean Garage

    @MainActor
    func testFourTabArchitectureVisibilityBackParentsAndThemePropagation() {
        XCTAssertEqual(TraVersePrimaryTab.allCases.map(\.title), ["Карта", "Журнал", "Гараж", "Настройки"])

        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        XCTAssertTrue(store.showsBottomTabBar)
        XCTAssertFalse(store.showsBackButton)
        XCTAssertEqual(store.activePrimaryTab, .atlas)

        // Tab 2: Garage -> push EditBike hides Tab Bar and shows "Гараж" Back parent.
        store.selectTab(.garage)
        XCTAssertEqual(store.currentRoute, .garageBikeDetail)
        XCTAssertTrue(store.showsBottomTabBar)
        store.openEditBikeScreen()
        XCTAssertEqual(store.currentRoute, .garageEditBike)
        XCTAssertFalse(store.showsBottomTabBar)
        XCTAssertTrue(store.showsBackButton)
        XCTAssertEqual(store.backParentTitle, "Гараж")
        store.navigateBack()
        XCTAssertEqual(store.currentRoute, .garageBikeDetail)
        XCTAssertTrue(store.showsBottomTabBar)

        // Tab 2: Journal -> push Backup hides Tab Bar and shows "Журнал" Back parent.
        store.selectTab(.data)
        XCTAssertEqual(store.currentRoute, .dataHub)
        XCTAssertTrue(store.showsBottomTabBar)
        store.navigate(to: .settingsBackupManualZip)
        XCTAssertFalse(store.showsBottomTabBar)
        XCTAssertTrue(store.showsBackButton)
        XCTAssertEqual(store.backParentTitle, "Журнал")
        store.navigateBack()
        XCTAssertEqual(store.currentRoute, .dataHub)

        // Tab 4: Settings -> Theme preference propagates Dark/Light across Settings & Offline Packs.
        store.selectTab(.settings)
        XCTAssertEqual(store.currentRoute, .settingsHub)
        XCTAssertTrue(store.showsBottomTabBar)

        store.setThemePreference(.dark)
        XCTAssertEqual(store.resolvedThemeMode, .atlasDark)
        store.navigate(to: .mapHomeOffline)
        XCTAssertFalse(store.showsBottomTabBar)
        XCTAssertTrue(store.showsBackButton)
        XCTAssertEqual(store.backParentTitle, "Настройки")
        XCTAssertEqual(store.resolvedThemeMode, .atlasDark, "Offline packs must be accessible in Dark theme")

        store.navigateBack()
        XCTAssertEqual(store.currentRoute, .settingsHub)
        store.setThemePreference(.light)
        XCTAssertEqual(store.resolvedThemeMode, .atlasLight)
        store.navigate(to: .mapHomeOffline)
        XCTAssertEqual(store.resolvedThemeMode, .atlasLight, "Offline packs must be accessible in Light theme")

        // Active Ride HUD supports Sunlight <-> Night toggle while keeping Tab Bar hidden.
        store.selectTab(.atlas)
        store.startQuestRide(questTitle: "Яузская набережная")
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
        XCTAssertEqual(store.resolvedThemeMode, .sunlightHud)
        XCTAssertFalse(store.showsBottomTabBar)
        store.toggleRideHudTheme()
        XCTAssertEqual(store.currentRoute, .rideHudActiveNight)
        XCTAssertEqual(store.resolvedThemeMode, .atlasDark)
        XCTAssertFalse(store.showsBottomTabBar)
        store.finishActiveRide()
    }

    @MainActor
    func testGarageOneTapValhallaSwitchAndSignedBrakePadsScrubberPersistence() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-garage-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let bikeId = TraVerseUuidV7Generator.generate()
        try sqlite.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon Grizl CF 7",
            valhallaProfile: .city,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true
        ))

        let core = StubCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, intentForwarder: bridge)
        bridge.attach(store: store)
        bridge.loadGarage()
        try await Task.sleep(nanoseconds: 100_000_000)

        var regeneratedCount = 0
        store.onRegenerateQuest = { regeneratedCount += 1 }
        XCTAssertTrue(store.switchActiveBikeValhallaProfile(.lightGravel))
        try await Task.sleep(nanoseconds: 100_000_000)
        XCTAssertEqual(store.bikeGarage.valhallaProfile, .lightGravel)
        XCTAssertEqual(regeneratedCount, 1)

        // Signed pads offset persists on a 0 km bike without resetting to 0.
        store.commitPadsWearScrubber(0.4) // 600 km of 1500 km
        await store.waitForPendingPadsWearCommit()
        try await Task.sleep(nanoseconds: 100_000_000)
        let reloaded = try XCTUnwrap(try sqlite.listBikesWithMileageSync().first(where: { $0.id == bikeId }))
        XCTAssertEqual(reloaded.padsKmCurrent, 600)
        XCTAssertEqual(reloaded.bike.padsKmOffset, -600.0, accuracy: 0.01)
    }

    // MARK: - 3. PR #183 Deferred QA P2: Free-Tier 1st Privacy Zone Re-Save Edits Cleanly

    @MainActor
    func testFreeTierSavingFirstPrivacyZoneLocksCenterSoReSaveEditsInsteadOfOpeningPaywall() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-pz-p2-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let core = StubCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )

        let freeStore = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            isDevProUnlockActive: false,
            intentForwarder: bridge,
            privacyZone: .liveEmpty,
            paywall: .liveEmpty
        )
        bridge.attach(store: freeStore)

        // Save 1st Privacy Zone ("Дом") on Free tier.
        freeStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184))
        freeStore.updatePrivacyZoneRadius(normalizedValue: 0.0) // 500 m
        freeStore.savePrivacyZone()
        XCTAssertEqual(freeStore.privacyZone.activeZoneCount, 1)
        XCTAssertTrue(
            freeStore.privacyZone.isExistingZoneCenterLocked,
            "QA P2: saving 1st Privacy Zone on Free must immediately lock center so re-save edits zone 1"
        )
        XCTAssertEqual(freeStore.currentRoute, .settingsPrivacyZoneEdit)

        // User adjusts radius and taps Save again -> MUST edit zone 1 cleanly, NOT pop Paywall!
        freeStore.updatePrivacyZoneRadius(normalizedValue: 0.5) // 1750 m on 500..3000 range
        freeStore.savePrivacyZone()
        XCTAssertEqual(freeStore.currentRoute, .settingsPrivacyZoneEdit)
        XCTAssertEqual(freeStore.privacyZone.activeZoneCount, 1)
        XCTAssertEqual(try sqlite.activePrivacyZonesSync().count, 1)
        XCTAssertEqual(try XCTUnwrap(try sqlite.activePrivacyZonesSync().first).radiusMeters, 1750.0, accuracy: 1.0)

        // Explicitly starting a 2nd distinct zone on Free MUST still route to Paywall!
        freeStore.beginAddingNewPrivacyZone()
        XCTAssertEqual(freeStore.currentRoute, .paywallProOffer)
        XCTAssertEqual(try sqlite.activePrivacyZonesSync().count, 1)
    }

    // MARK: - 4. PR #183 Deferred Codex P2: Switch to Already-Installed Disjoint Region Pack

    @MainActor
    func testDisjointAlreadyInstalledRegionPackSwitchesCleanlyWhileNestedPrefersLargerEnclosingPack() throws {
        let sha = String(repeating: "b", count: 64)
        let moscowCenter = RegionPackCatalogEntry(
            packId: "ru-mow-moscow-center",
            displayName: "Moscow Center",
            bbox: RegionPackCatalogBBox(minLon: 37.52, minLat: 55.70, maxLon: 37.68, maxLat: 55.79),
            totalBytes: 21_000_000,
            hexCount: 6_730,
            manifestPath: "packs/ru-mow-moscow-center/v1/manifest.json",
            manifestSha256: sha,
            epoch: "v1"
        )
        let fullMoscow = RegionPackCatalogEntry(
            packId: "ru-mow-moscow",
            displayName: "Moscow",
            bbox: RegionPackCatalogBBox(minLon: 37.32, minLat: 55.57, maxLon: 37.88, maxLat: 55.92),
            totalBytes: 85_000_000,
            hexCount: 42_000,
            manifestPath: "packs/ru-mow-moscow/v1/manifest.json",
            manifestSha256: sha,
            epoch: "v1"
        )
        let spb = RegionPackCatalogEntry(
            packId: "ru-spe-spb",
            displayName: "Saint Petersburg",
            bbox: RegionPackCatalogBBox(minLon: 30.00, minLat: 59.75, maxLon: 30.65, maxLat: 60.15),
            totalBytes: 64_000_000,
            hexCount: 31_000,
            manifestPath: "packs/ru-spe-spb/v1/manifest.json",
            manifestSha256: sha,
            epoch: "v1"
        )
        let catalog = [moscowCenter, fullMoscow, spb]
        let installed: Set<String> = ["ru-mow-moscow-center", "ru-mow-moscow", "ru-spe-spb"]

        // Disjoint travel: active is Moscow, user GPS moves to Saint Petersburg (already installed) -> switches to ru-spe-spb!
        let spbGps = RedactedGeoPoint(latDeg: 59.9343, lonDeg: 30.3351)
        let switchToSpb = RegionPackCatalogSelector.selectInstalledPackToMount(
            installedPackIds: installed,
            activePackId: "ru-mow-moscow",
            catalogPacks: catalog,
            userLocation: spbGps
        )
        XCTAssertEqual(switchToSpb?.packId, "ru-spe-spb")

        // Already mounted SPB -> returns nil (no redundant remount).
        XCTAssertNil(
            RegionPackCatalogSelector.selectInstalledPackToMount(
                installedPackIds: installed,
                activePackId: "ru-spe-spb",
                catalogPacks: catalog,
                userLocation: spbGps
            )
        )

        // Travel back to Moscow Center: both Moscow packs are installed & nested -> prefers larger enclosing ru-mow-moscow!
        let moscowCenterGps = RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173)
        let switchBackToMoscow = RegionPackCatalogSelector.selectInstalledPackToMount(
            installedPackIds: installed,
            activePackId: "ru-spe-spb",
            catalogPacks: catalog,
            userLocation: moscowCenterGps
        )
        XCTAssertEqual(switchBackToMoscow?.packId, "ru-mow-moscow")

        // Offline local directory selector without catalog also picks SPB for SPB GPS and full Moscow for Moscow GPS.
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-offline-switch-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: root) }
        for (id, bboxJson) in [
            ("ru-mow-moscow-center", #"{"bbox":{"min_lat":55.70,"max_lat":55.79,"min_lon":37.52,"max_lon":37.68}}"#),
            ("ru-mow-moscow", #"{"bbox":{"min_lat":55.57,"max_lat":55.92,"min_lon":37.32,"max_lon":37.88}}"#),
            ("ru-spe-spb", #"{"bbox":{"min_lat":59.75,"max_lat":60.15,"min_lon":30.00,"max_lon":30.65}}"#),
        ] {
            let dir = root.appendingPathComponent(id, isDirectory: true)
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data(bboxJson.utf8).write(to: dir.appendingPathComponent("manifest.json"))
            try Data([0x01]).write(to: dir.appendingPathComponent("basemap.pmtiles"))
        }

        XCTAssertEqual(
            LiveMapLibreViewportProvider.bestInstalledPackDirectory(in: root, for: spbGps)?.lastPathComponent,
            "ru-spe-spb"
        )
        XCTAssertEqual(
            LiveMapLibreViewportProvider.bestInstalledPackDirectory(in: root, for: moscowCenterGps)?.lastPathComponent,
            "ru-mow-moscow"
        )
    }

    // MARK: - 5. PR #195 QA Review Regressions ([P1] Auto Theme Sync + 3 [P2])

    @MainActor
    func testAutoThemeSynchronizesAtlasAndAllFourTabsWithSystemColorSchemeIncludingDarkToAutoReset() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)
        XCTAssertEqual(store.themePreference, .auto)

        // System switches to Dark Mode while on Atlas (.mapHomeDefault) -> Atlas & all 4 tabs resolve .atlasDark.
        store.updateSystemColorScheme(.dark)
        XCTAssertEqual(store.preferredAtlasRoute, .mapHomeDark)
        XCTAssertEqual(store.currentRoute, .mapHomeDark)
        XCTAssertEqual(store.resolvedThemeMode, .atlasDark)

        for tab in [TraVersePrimaryTab.garage, .data, .settings, .atlas] {
            store.selectTab(tab)
            XCTAssertEqual(store.resolvedThemeMode, .atlasDark, "Tab \(tab.title) must match Dark system theme in .auto")
        }
        XCTAssertEqual(store.currentRoute, .mapHomeDark)

        // System returns to Light Mode -> Atlas switches back to .mapHomeDefault and all tabs resolve .atlasLight.
        store.updateSystemColorScheme(.light)
        XCTAssertEqual(store.preferredAtlasRoute, .mapHomeDefault)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(store.resolvedThemeMode, .atlasLight)

        // Regression: manual Night (.dark) -> back to Auto (.auto) while system is Light MUST NOT stay stuck on .mapHomeDark!
        store.selectTab(.settings)
        store.setThemePreference(.dark)
        XCTAssertEqual(store.preferredAtlasRoute, .mapHomeDark)
        XCTAssertEqual(store.resolvedThemeMode, .atlasDark)

        store.setThemePreference(.auto)
        XCTAssertEqual(store.preferredAtlasRoute, .mapHomeDefault)
        XCTAssertEqual(store.resolvedThemeMode, .atlasLight)
        store.selectTab(.atlas)
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(store.resolvedThemeMode, .atlasLight)
    }

    @MainActor
    func testThemePreferencePersistsAndRestoresFromInjectedUserDefaults() throws {
        let suiteName = "traverse.tests.theme.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let firstLaunch = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
        XCTAssertEqual(firstLaunch.themePreference, .auto)
        firstLaunch.setThemePreference(.dark)
        XCTAssertEqual(defaults.string(forKey: TraVerseUiStore.themePreferenceDefaultsKey), TraVerseThemePreference.dark.rawValue)

        // Relaunch restores .dark and upgrades initial .mapHomeDefault to .mapHomeDark before first render.
        let secondLaunch = TraVerseUiStore(initialRoute: .mapHomeDefault, userDefaults: defaults)
        XCTAssertEqual(secondLaunch.themePreference, .dark)
        XCTAssertEqual(secondLaunch.preferredAtlasRoute, .mapHomeDark)
        XCTAssertEqual(secondLaunch.currentRoute, .mapHomeDark)
        XCTAssertEqual(secondLaunch.resolvedThemeMode, .atlasDark)

        secondLaunch.setThemePreference(.light)
        let thirdLaunch = TraVerseUiStore(initialRoute: .mapHomeDark, userDefaults: defaults)
        XCTAssertEqual(thirdLaunch.themePreference, .light)
        XCTAssertEqual(thirdLaunch.preferredAtlasRoute, .mapHomeDefault)
        XCTAssertEqual(thirdLaunch.currentRoute, .mapHomeDefault)
        XCTAssertEqual(thirdLaunch.resolvedThemeMode, .atlasLight)
    }

    @MainActor
    func testRapidChainThenPadsScrubberCommitsDoNotOverwriteChainOffsetInSqlite() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-scrubber-race-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let bikeId = TraVerseUuidV7Generator.generate()
        try sqlite.saveBikeSync(PersistedBike(
            id: bikeId,
            name: "Canyon Grizl CF 7",
            valhallaProfile: .lightGravel,
            chainKmOffset: 0.0,
            chainKmLimit: 300.0,
            padsKmOffset: 0.0,
            padsKmLimit: 1500.0,
            isDefault: true
        ))

        let core = StubCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, intentForwarder: bridge)
        bridge.attach(store: store)
        bridge.loadGarage()
        try await Task.sleep(nanoseconds: 100_000_000)

        // Trigger Chain commit and immediately trigger Pads commit without awaiting Chain first.
        store.commitChainWearScrubber(0.5) // 150 km of 300 km -> chainKmOffset = -150
        store.commitPadsWearScrubber(0.4)  // 600 km of 1500 km -> padsKmOffset = -600
        await store.waitForPendingChainWearCommit()
        await store.waitForPendingPadsWearCommit()
        try await Task.sleep(nanoseconds: 100_000_000)

        let reloaded = try XCTUnwrap(try sqlite.listBikesWithMileageSync().first(where: { $0.id == bikeId }))
        XCTAssertEqual(reloaded.chainKmCurrent, 150, "Pads commit must never overwrite chainKmOffset with stale in-memory value")
        XCTAssertEqual(reloaded.bike.chainKmOffset, -150.0, accuracy: 0.01)
        XCTAssertEqual(reloaded.padsKmCurrent, 600)
        XCTAssertEqual(reloaded.bike.padsKmOffset, -600.0, accuracy: 0.01)
    }

    @MainActor
    func testProSavingFirstPrivacyZoneLocksCenterSoReSaveUpdatesExistingAndPlusZoneAddsSecond() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-pro-pz-lock-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let core = StubCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )

        let proStore = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            isDevProUnlockActive: true,
            intentForwarder: bridge,
            privacyZone: .liveEmpty,
            paywall: .liveEmpty
        )
        bridge.attach(store: proStore)

        // Save 1st Privacy Zone on Pro/DevPro -> locks center unconditionally.
        proStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184))
        proStore.updatePrivacyZoneRadius(normalizedValue: 0.0) // 500 m
        proStore.savePrivacyZone()
        XCTAssertTrue(proStore.privacyZone.isExistingZoneCenterLocked)
        XCTAssertEqual(proStore.privacyZone.activeZoneCount, 1)
        XCTAssertEqual(try sqlite.activePrivacyZonesSync().count, 1)

        // Adjust radius and tap Save again -> MUST update zone 1 (no duplicate zone!).
        proStore.updatePrivacyZoneRadius(normalizedValue: 0.5) // 1750 m
        proStore.savePrivacyZone()
        XCTAssertEqual(proStore.privacyZone.activeZoneCount, 1)
        let zonesAfterEdit = try sqlite.activePrivacyZonesSync()
        XCTAssertEqual(zonesAfterEdit.count, 1)
        XCTAssertEqual(try XCTUnwrap(zonesAfterEdit.first).radiusMeters, 1750.0, accuracy: 1.0)

        // Tapping "+ Зона" unlocks center and creates zone 2 cleanly on Pro.
        proStore.beginAddingNewPrivacyZone()
        XCTAssertFalse(proStore.privacyZone.isExistingZoneCenterLocked)
        XCTAssertNil(proStore.privacyZone.editingZoneId)
        proStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7900, lonDeg: 37.6500))
        proStore.savePrivacyZone()
        XCTAssertTrue(proStore.privacyZone.isExistingZoneCenterLocked)
        XCTAssertNotNil(proStore.privacyZone.editingZoneId)
        XCTAssertEqual(proStore.privacyZone.activeZoneCount, 2)
        XCTAssertEqual(try sqlite.activePrivacyZonesSync().count, 2)
    }

    @MainActor
    func testProEditingSecondPrivacyZoneRadiusUpdatesSecondZoneWithoutMutatingFirst() async throws {
        let tempRoot = FileManager.default.temporaryDirectory.appendingPathComponent("design-v11-pro-pz-second-edit-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let core = StubCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )

        let proStore = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            isDevProUnlockActive: true,
            intentForwarder: bridge,
            privacyZone: .liveEmpty,
            paywall: .liveEmpty
        )
        bridge.attach(store: proStore)

        // 1. Create 1st Privacy Zone at 500 m.
        proStore.privacyZone.zoneName = "Дом"
        proStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184))
        proStore.updatePrivacyZoneRadius(normalizedValue: 0.0)
        XCTAssertEqual(proStore.privacyZone.radiusMeters, 500)
        proStore.savePrivacyZone()

        let zone1AfterCreate = try XCTUnwrap(try sqlite.activePrivacyZonesSync().first)
        XCTAssertEqual(proStore.privacyZone.editingZoneId, zone1AfterCreate.id)
        XCTAssertEqual(zone1AfterCreate.radiusMeters, 500.0, accuracy: 1.0)

        // 2. Tap "+ Зона" and create 2nd Privacy Zone at 750 m.
        proStore.beginAddingNewPrivacyZone()
        XCTAssertNil(proStore.privacyZone.editingZoneId)
        XCTAssertFalse(proStore.privacyZone.isExistingZoneCenterLocked)
        proStore.privacyZone.zoneName = "Офис"
        proStore.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7900, lonDeg: 37.6500))
        proStore.updatePrivacyZoneRadius(normalizedValue: 0.1)
        XCTAssertEqual(proStore.privacyZone.radiusMeters, 750)
        proStore.savePrivacyZone()

        let zonesAfterSecondCreate = try sqlite.activePrivacyZonesSync()
        XCTAssertEqual(zonesAfterSecondCreate.count, 2)
        let zone2AfterCreate = try XCTUnwrap(zonesAfterSecondCreate.first(where: { $0.id != zone1AfterCreate.id }))
        XCTAssertEqual(proStore.privacyZone.editingZoneId, zone2AfterCreate.id)
        XCTAssertTrue(proStore.privacyZone.isExistingZoneCenterLocked)
        XCTAssertEqual(zone2AfterCreate.radiusMeters, 750.0, accuracy: 1.0)

        // 3. Adjust 2nd zone radius to 2250 m and tap Save again -> MUST update zone 2, leaving zone 1 untouched at 500 m!
        proStore.updatePrivacyZoneRadius(normalizedValue: 0.7)
        XCTAssertEqual(proStore.privacyZone.radiusMeters, 2250)
        proStore.savePrivacyZone()

        let zonesAfterSecondEdit = try sqlite.activePrivacyZonesSync()
        XCTAssertEqual(zonesAfterSecondEdit.count, 2)
        let zone1Final = try XCTUnwrap(zonesAfterSecondEdit.first(where: { $0.id == zone1AfterCreate.id }))
        let zone2Final = try XCTUnwrap(zonesAfterSecondEdit.first(where: { $0.id == zone2AfterCreate.id }))
        XCTAssertEqual(zone1Final.radiusMeters, 500.0, accuracy: 1.0, "Editing zone 2 must NEVER mutate zone 1 radius")
        XCTAssertEqual(zone1Final.name, "Дом")
        XCTAssertEqual(zone1Final.jitterLatDeg, zone1AfterCreate.jitterLatDeg, accuracy: 1e-9)
        XCTAssertEqual(zone2Final.radiusMeters, 2250.0, accuracy: 1.0, "Editing zone 2 must update zone 2 radius to 2250 m")
        XCTAssertEqual(zone2Final.jitterLatDeg, zone2AfterCreate.jitterLatDeg, accuracy: 1e-9)
        XCTAssertEqual(zone2Final.jitterLonDeg, zone2AfterCreate.jitterLonDeg, accuracy: 1e-9)
        XCTAssertEqual(proStore.privacyZone.editingZoneId, zone2AfterCreate.id)
    }
}
