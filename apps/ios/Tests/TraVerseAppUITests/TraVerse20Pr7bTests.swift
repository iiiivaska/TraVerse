import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerse20Pr7bTests: XCTestCase {
    private struct StubNativeCore: NativeCoreBridging {
        func abiSnapshot() throws -> NativeCoreABISnapshot {
            NativeCoreABISnapshot(recAbiVersion: 1, recH3PinMajor: 4, routeAbiVersion: 1, fogAbiVersion: 1, fogH3PinMajor: 4)
        }
        func close() {}
    }

    // MARK: - 1. Clean 4-Tab IA, Native NavigationStack & Anti-Slop Copy Audit

    @MainActor
    func testCleanFourTabArchitectureAndNativeNavigationStackPushPop() {
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault)

        XCTAssertEqual(TraVersePrimaryTab.allCases, [.atlas, .data, .garage, .settings])
        XCTAssertEqual(TraVersePrimaryTab.atlas.title, "Карта")
        XCTAssertEqual(TraVersePrimaryTab.data.title, "Журнал")
        XCTAssertEqual(TraVersePrimaryTab.garage.title, "Гараж")
        XCTAssertEqual(TraVersePrimaryTab.settings.title, "Настройки")
        XCTAssertEqual(store.navigationRootRoute, .mapHomeDefault)
        XCTAssertTrue(store.navigationStackPath.isEmpty)
        XCTAssertTrue(store.showsBottomTabBar)

        // Switching to Tab 2 (Журнал) resets root & stack cleanly.
        store.selectTab(.data)
        XCTAssertEqual(store.currentRoute, .dataHub)
        XCTAssertEqual(store.navigationRootRoute, .dataHub)
        XCTAssertTrue(store.navigationStackPath.isEmpty)
        XCTAssertTrue(store.showsBottomTabBar)

        // Pushing RideDetail -> AtlasTimeLapse builds native NavigationStack path.
        let rideId = TraVerseUuidV7Generator.generate()
        store.openRideDetail(rideId: rideId)
        XCTAssertEqual(store.currentRoute, .rideDetail(rideId: rideId))
        XCTAssertEqual(store.navigationStackPath, [.rideDetail(rideId: rideId)])
        XCTAssertFalse(store.showsBottomTabBar)

        store.openAtlasTimeLapse(focusRideId: rideId)
        XCTAssertEqual(store.currentRoute, .atlasTimeLapse)
        XCTAssertEqual(store.navigationStackPath, [.rideDetail(rideId: rideId), .atlasTimeLapse])
        XCTAssertFalse(store.showsBottomTabBar)

        // Interactive swipe-back pops stack path & restores currentRoute cleanly.
        store.syncNavigationStackPath([.rideDetail(rideId: rideId)])
        XCTAssertEqual(store.currentRoute, .rideDetail(rideId: rideId))
        store.syncNavigationStackPath([])
        XCTAssertEqual(store.currentRoute, .dataHub)
        XCTAssertTrue(store.showsBottomTabBar)
    }

    func testPr7bFilesEliminateBannedSlopCopyAndUnicodeIconHacks() throws {
        let testsDir = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        let iosRoot = testsDir.deletingLastPathComponent().deletingLastPathComponent()
        let auditedFiles = [
            "Sources/TraVerseAppUI/Flows/AtlasTimeLapseFlowViews.swift",
            "Sources/TraVerseAppUI/Flows/RideHistoryAndDetailViews.swift",
            "Sources/TraVerseAppUI/Flows/ImportPrivacyGarageBackupFlowViews.swift",
            "Sources/TraVerseAppUI/Flows/PaywallFlowViews.swift",
            "Sources/TraVerseAppUI/TraVerseRootView.swift",
            "TraVerseApp/TraVerseApp.swift",
        ]
        let bannedPhrases = [
            "Остров H3",
            "БЕЗ МАНИПУЛЯЦИЙ",
            "ПЕРЕСЧИТАТЬ ПРОБЕГ",
        ]
        let bannedUnicodeIcons = ["‹", "›", "☀", "☾", "↺", "▶", "★"]

        for rel in auditedFiles {
            let fileURL = iosRoot.appendingPathComponent(rel)
            let content = try String(contentsOf: fileURL, encoding: .utf8)
            for phrase in bannedPhrases {
                XCTAssertFalse(
                    content.contains(phrase),
                    "\(rel) must not contain banned Anti-Slop phrase '\(phrase)'"
                )
            }
            for icon in bannedUnicodeIcons {
                XCTAssertFalse(
                    content.contains("\"\(icon)\""),
                    "\(rel) must not use Unicode icon hack '\(icon)' — use TvIconView / SF Symbols"
                )
            }
        }
    }

    // MARK: - 2. v1.3-K Atlas Time-Lapse & Strict Apple 5.1.3 Isolation

    func testSqliteShareSafeTimelineExcludesHealthKitHexesAndNeverReadsHealthKitDb() throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("pr7b-timelapse-513-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let riderId = TraVerseUuidV7Generator.generate()
        let gpsRideId = TraVerseUuidV7Generator.generate()
        let hkRideId = TraVerseUuidV7Generator.generate()
        let gpsHex1: UInt64 = 0x8a11aa648007fff
        let gpsHex2: UInt64 = 0x8a11aa648017fff
        let hkOnlyHex: UInt64 = 0x8a11aa648027fff

        try sqlite.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: gpsRideId,
            riderId: riderId,
            title: "Велодорожка вдоль Яузы",
            startedAtMs: 1_710_000_000_000,
            endedAtMs: 1_710_003_600_000,
            distanceMeters: 14_200,
            startH3Res8: 0x8811aa6481fffff,
            unlockedHexIds: [gpsHex1, gpsHex2],
            res7FilterHexIds: [0x8711aa648ffffff],
            sourceProvider: "NATIVE_GPS",
            fixes: [
                NativeTrackPoint(timestampMs: 1_710_000_000_000, lat: 55.7558, lon: 37.6173, accuracy: 5),
                NativeTrackPoint(timestampMs: 1_710_003_600_000, lat: 55.7658, lon: 37.6273, accuracy: 5),
            ]
        ))

        // INVARIANT: Apple 5.1.3(i) — main.sqlite MUST hard-reject APPLE_HEALTHKIT writes at the persistence boundary.
        XCTAssertThrowsError(try sqlite.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: hkRideId,
            riderId: riderId,
            title: "Apple Health импорт",
            startedAtMs: 1_710_100_000_000,
            endedAtMs: 1_710_103_600_000,
            distanceMeters: 18_500,
            startH3Res8: 0x8811aa6481fffff,
            unlockedHexIds: [hkOnlyHex],
            res7FilterHexIds: [0x8711aa648ffffff],
            sourceProvider: "APPLE_HEALTHKIT",
            fixes: [
                NativeTrackPoint(timestampMs: 1_710_100_000_000, lat: 55.7758, lon: 37.6373, accuracy: 5),
                NativeTrackPoint(timestampMs: 1_710_103_600_000, lat: 55.7858, lon: 37.6473, accuracy: 5),
            ]
        )))

        let shareSafe = try sqlite.shareSafeHexUnlockTimelineSync()
        XCTAssertEqual(Set(shareSafe.map(\.hexId)), [gpsHex1, gpsHex2])
        XCTAssertFalse(shareSafe.contains { $0.hexId == hkOnlyHex }, "Apple 5.1.3: HK-only hex must never enter share-safe timeline")
        XCTAssertTrue(shareSafe.allSatisfy(\.isSocialAndBackupEligible))
    }

    func testAtlasTimeLapseEngineEnforcesApple513ShareLockReduceMotionAndPrivacyMasking() {
        let hexHome: UInt64 = 0x8a11aa648007fff
        let hexPark: UInt64 = 0x8a11aa648017fff
        let hexHk: UInt64 = 0x8a11aa648027fff

        let centerMap: [UInt64: RedactedGeoPoint] = [
            hexHome: RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184),
            hexPark: RedactedGeoPoint(latDeg: 55.7850, lonDeg: 37.6700),
            hexHk: RedactedGeoPoint(latDeg: 55.7950, lonDeg: 37.6900),
        ]

        let unlocks = [
            PersistedTimedHexUnlock(hexId: hexPark, unlockedAtMs: 1_710_200_000_000, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: hexHome, unlockedAtMs: 1_710_000_000_000, isSocialAndBackupEligible: true),
            PersistedTimedHexUnlock(hexId: hexHk, unlockedAtMs: 1_710_100_000_000, isSocialAndBackupEligible: false),
        ]
        let rides = [
            PersistedRideSummary(
                id: "ride-gps",
                riderId: "rider-1",
                bikeId: nil,
                questId: nil,
                title: "Парк",
                startedAtMs: 1_710_000_000_000,
                endedAtMs: 1_710_003_600_000,
                distanceMeters: 12_400,
                unlockedHexCount: 2,
                provenance: PersistedRideProvenance(sourceProvider: .nativeGps)
            ),
            PersistedRideSummary(
                id: "ride-hk",
                riderId: "rider-1",
                bikeId: nil,
                questId: nil,
                title: "Apple Health",
                startedAtMs: 1_710_100_000_000,
                endedAtMs: 1_710_103_600_000,
                distanceMeters: 21_000,
                unlockedHexCount: 1,
                provenance: PersistedRideProvenance(sourceProvider: .appleHealthKit)
            ),
        ]
        let homeZone = PersistedPrivacyZone(
            id: "pz-home",
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7512,
            centerLonDeg: 37.6184,
            radiusMeters: 1500,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_709_000_000_000,
            active: true
        )

        // Even if caller passes personalAllSources + maskPrivacyZones: false, forExternalShare: true MUST lock both!
        let shareTimeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: unlocks,
            rideSummaries: rides,
            scope: .personalAllSources,
            activePrivacyZones: [homeZone],
            maskPrivacyZones: false,
            hexCenterResolver: { centerMap[$0] },
            privacyTrimSeed: 42,
            forExternalShare: true
        )

        XCTAssertEqual(shareTimeline.scope, .shareSafeNonHealthKit)
        XCTAssertTrue(shareTimeline.privacyZonesMasked)
        XCTAssertEqual(shareTimeline.sortedHexes.map(\.hexId), [hexPark])
        XCTAssertEqual(shareTimeline.excludedHealthKitHexCount, 1)
        XCTAssertEqual(shareTimeline.excludedHealthKitRideCount, 1)
        XCTAssertEqual(shareTimeline.maskedPrivacyZoneHexCount, 1)
        XCTAssertEqual(shareTimeline.totalDistanceKm, 12.4, accuracy: 0.05)

        // Personal timeline keeps HK hex when not sharing externally and privacy mask disabled.
        let personalTimeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: unlocks,
            rideSummaries: rides,
            scope: .personalAllSources,
            activePrivacyZones: [homeZone],
            maskPrivacyZones: false,
            hexCenterResolver: { centerMap[$0] },
            privacyTrimSeed: 42,
            forExternalShare: false
        )
        XCTAssertEqual(personalTimeline.sortedHexes.map(\.hexId), [hexHome, hexHk, hexPark])
        XCTAssertTrue(personalTimeline.shouldAutoPlayOnOpen(reduceMotion: false))
        XCTAssertFalse(personalTimeline.shouldAutoPlayOnOpen(reduceMotion: true))
        XCTAssertEqual(personalTimeline.initialKeyframeIndex(reduceMotion: true), personalTimeline.keyframes.count - 1)
        XCTAssertEqual(personalTimeline.playbackFps(reduceMotion: true), 2)
    }

    @MainActor
    func testHonestPrivacyStatusCopyAcrossTimeLapseAndMilestonePostcard() {
        let unconfiguredTimeLapse = AtlasTimeLapseUiSnapshot(
            isMaskPrivacyZonesEnabled: true,
            activePrivacyZoneCount: 0,
            activePrivacyRadiusMeters: nil
        )
        XCTAssertEqual(unconfiguredTimeLapse.privacyStatusLabelRu, "Зона «Дом» не настроена")

        let configuredTimeLapse = AtlasTimeLapseUiSnapshot(
            isMaskPrivacyZonesEnabled: true,
            activePrivacyZoneCount: 1,
            activePrivacyRadiusMeters: 2300
        )
        XCTAssertEqual(configuredTimeLapse.privacyStatusLabelRu, "Скрыть дом (2,3 км)")

        let dashboard = TerritoryMilestoneEvaluator.evaluateDashboard(
            shareableHexIds: [0x8a11aa648007fff],
            regionName: "Москва",
            activePackTotalRideableHexCount: 100,
            neighborsOf: { [$0] }
        )
        let unconfiguredSpec = TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: dashboard,
            shareableHexIds: [0x8a11aa648007fff],
            activePrivacyZones: [],
            hexCenterResolver: { _ in RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173) },
            neighborsOf: { [$0] }
        )
        XCTAssertEqual(unconfiguredSpec.privacyStatusLabelRu, "Зона «Дом» не настроена")
        XCTAssertNil(unconfiguredSpec.privacyRadiusMeters)

        let zone = PersistedPrivacyZone(
            id: "pz-1",
            name: "Дом",
            kind: "HOME",
            centerLatDeg: 55.7558,
            centerLonDeg: 37.6173,
            radiusMeters: 3000,
            jitterLatDeg: 0.0,
            jitterLonDeg: 0.0,
            createdAtMs: 1_710_000_000_000,
            active: true
        )
        let configuredSpec = TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: dashboard,
            shareableHexIds: [0x8a11aa648007fff],
            activePrivacyZones: [zone],
            hexCenterResolver: { _ in RedactedGeoPoint(latDeg: 55.7858, lonDeg: 37.6573) },
            neighborsOf: { [$0] }
        )
        XCTAssertEqual(configuredSpec.privacyRadiusMeters, 3000)
        XCTAssertEqual(configuredSpec.privacyStatusLabelRu, "Дом скрыт (3 км)")
    }

    // MARK: - 3. Garage P1-3 initialChainKm Fix, Draft Cleanup, 5s Undo & 3D Wear Hit-Testing

    @MainActor
    func testGarageInitialChainAndPadsKmAppliedAfterAssigningUnownedRidesToFirstBike() throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("pr7b-garage-p13-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let riderId = TraVerseUuidV7Generator.generate()
        // Pre-existing 120 km unowned ride recorded BEFORE user creates their 1st bike.
        try sqlite.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            bikeId: nil,
            title: "До создания велосипеда",
            startedAtMs: 1_710_000_000_000,
            endedAtMs: 1_710_010_000_000,
            distanceMeters: 120_000,
            startH3Res8: 0x8811aa6481fffff,
            unlockedHexIds: [],
            res7FilterHexIds: [],
            sourceProvider: "NATIVE_GPS",
            fixes: [
                NativeTrackPoint(timestampMs: 1_710_000_000_000, lat: 55.7558, lon: 37.6173, accuracy: 5),
                NativeTrackPoint(timestampMs: 1_710_010_000_000, lat: 55.7658, lon: 37.6273, accuracy: 5),
            ]
        ))

        let core = StubNativeCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: riderId,
            nativeCore: core,
            walRecorder: wal
        )
        let store = TraVerseUiStore(
            initialRoute: .garageEditBike,
            isDevProUnlockActive: false,
            intentForwarder: bridge,
            bikeGarage: .liveEmpty
        )
        bridge.attach(store: store)

        let saved = store.saveGarageBike(
            id: nil,
            name: "Canyon Grail CF",
            profile: .lightGravel,
            isDefault: true,
            chainKmLimit: 500,
            padsKmLimit: 2500,
            currentChainKm: 180,
            initialPadsKm: 420
        )
        XCTAssertTrue(saved)

        let bikes = try sqlite.listBikesWithMileageSync()
        XCTAssertEqual(bikes.count, 1)
        let firstBike = try XCTUnwrap(bikes.first)
        XCTAssertEqual(firstBike.totalDistanceKm, 120.0, accuracy: 0.1)
        XCTAssertEqual(firstBike.chainKmCurrent, 180, "P1-3: initialChainKm must survive unowned-ride assignment without drifting or snapping to 0")
        XCTAssertEqual(firstBike.padsKmCurrent, 420, "P1-3: initialPadsKm must survive unowned-ride assignment")
        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 180)
        XCTAssertEqual(store.bikeGarage.padsKmCurrent, 420)
        XCTAssertFalse(store.bikeGarage.editingBikeIsCreating, "Draft flags must clear after save")
        XCTAssertNil(store.bikeGarage.editingBikeId)

        // Attempting 2nd bike on Free routes to Paywall and clears draft state.
        store.bikeGarage.editingBikeIsCreating = true
        let secondSaved = store.saveGarageBike(
            id: nil,
            name: "Second Bike",
            profile: .road,
            isDefault: false,
            currentChainKm: 90
        )
        XCTAssertFalse(secondSaved)
        XCTAssertEqual(store.currentRoute, .paywallProOffer)
        XCTAssertFalse(store.bikeGarage.editingBikeIsCreating)

        // Resetting chain arms 5s Undo toast and undoLastMaintenanceReset restores 180 km!
        store.resetChainLubrication()
        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 0)
        XCTAssertNotNil(store.bikeGarage.pendingMaintenanceUndoMessage)

        store.undoLastMaintenanceReset()
        XCTAssertEqual(store.bikeGarage.chainKmCurrent, 180)
        XCTAssertNil(store.bikeGarage.pendingMaintenanceUndoMessage)
    }

    func testBike3DShowcaseHitTestDistinguishesChainAndBrakePads() throws {
        guard let assetRoot = StudioBikeBundleAssetSource.resolveRepoAssetsInDebugWorkingTree() else {
            XCTFail("Expected repo assets/garage-bikes directory")
            return
        }
        let manifestData = try Data(contentsOf: assetRoot.appendingPathComponent("manifest.json"))
        let manifest = try XCTUnwrap(GarageBikeManifest.parseManifestData(manifestData))
        let contentRect = StudioBikeTurntableProjection.computeContentRect(
            stageWidthPt: 360.0,
            stageHeightPt: 220.0,
            frameWidth: manifest.width,
            frameHeight: manifest.height
        )
        let inputs = [
            StudioBikeWearInput(anchorKey: .chain, labelRu: "Цепь", wearRatio: 0.92, remainingPercent: 8),
            StudioBikeWearInput(anchorKey: .brakePads, labelRu: "Колодки", wearRatio: 0.72, remainingPercent: 28),
        ]

        let drivePins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .lightGravel,
            frameIndex: manifest.defaultHeroFrame,
            wearInputs: inputs,
            selectedAnchorKey: nil,
            contentRect: contentRect
        )
        let chainPin = try XCTUnwrap(drivePins.first(where: { $0.anchorKey == .chain }))
        XCTAssertNil(drivePins.first(where: { $0.anchorKey == .brakePads }))
        XCTAssertEqual(
            StudioBikeTurntableProjection.hitTestWearPins(
                tapX: chainPin.projected.x + 6.0,
                tapY: chainPin.projected.y - 4.0,
                pins: drivePins,
                minHitRadiusPt: 22.0
            ),
            .chain
        )
        XCTAssertNil(
            StudioBikeTurntableProjection.hitTestWearPins(
                tapX: 4.0,
                tapY: 4.0,
                pins: drivePins,
                minHitRadiusPt: 22.0
            )
        )

        let nonDrivePins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .lightGravel,
            frameIndex: 20,
            wearInputs: inputs,
            selectedAnchorKey: nil,
            contentRect: contentRect
        )
        let padsPin = try XCTUnwrap(nonDrivePins.first(where: { $0.anchorKey == .brakePads }))
        XCTAssertNil(nonDrivePins.first(where: { $0.anchorKey == .chain }))
        XCTAssertEqual(
            StudioBikeTurntableProjection.hitTestWearPins(
                tapX: padsPin.projected.x,
                tapY: padsPin.projected.y,
                pins: nonDrivePins,
                minHitRadiusPt: 22.0
            ),
            .brakePads
        )
    }

    // MARK: - 4. Settings 4-Theme Picker, 65% Privacy Zone Editor & Human Region Names

    @MainActor
    func testSettingsFourThemePickerSwitchesInstantlyAndPrivacyZoneDeleteUnlocksEditor() throws {
        let tempRoot = FileManager.default.temporaryDirectory
            .appendingPathComponent("pr7b-settings-pz-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: tempRoot) }
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: tempRoot)
        let sqlite = try SqliteAtlasMainStore(mainSqliteURL: paths.mainSqliteURL)

        let core = StubNativeCore()
        let wal = LiveWalRideRecorder(walDirectoryURL: paths.walDirectoryURL, nativeCore: core)
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: sqlite,
            riderID: TraVerseUuidV7Generator.generate(),
            nativeCore: core,
            walRecorder: wal
        )
        let store = TraVerseUiStore(
            initialRoute: .settingsHub,
            isDevProUnlockActive: false,
            intentForwarder: bridge,
            privacyZone: .liveEmpty
        )
        bridge.attach(store: store)
        store.onDeletePrivacyZone = { [weak bridge] zoneId in
            bridge?.deletePrivacyZone(zoneId: zoneId) ?? false
        }

        // 4 theme tiles: Авто / Cube / Horizon / Vice
        store.setVisualThemeSelection(.cube)
        XCTAssertEqual(store.resolvedVisualPreset, .cube)
        store.setVisualThemeSelection(.horizon)
        XCTAssertEqual(store.resolvedVisualPreset, .horizon)
        store.setVisualThemeSelection(.vice)
        XCTAssertEqual(store.resolvedVisualPreset, .vice)
        store.setVisualThemeSelection(.auto)
        XCTAssertEqual(store.visualThemeSelection, .auto)

        // Human region names (zero raw packId slugs).
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "ru-mow-moscow"), "Москва")
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "by-hm-minsk"), "Минск")

        // Privacy Zone 65% editor: create -> center locked -> camera pan ignored -> delete -> unlocked!
        store.navigate(to: .settingsPrivacyZoneEdit)
        store.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184))
        store.updatePrivacyZoneRadius(normalizedValue: 1.0)
        XCTAssertEqual(store.privacyZone.radiusMeters, 3000)
        XCTAssertEqual(store.privacyZone.formattedRadiusLower, "3 км")
        store.savePrivacyZone()
        XCTAssertTrue(store.privacyZone.isExistingZoneCenterLocked)

        // Camera center callback MUST NOT move center when existing zone center is locked (ADR-003 §2.5).
        let lockedCenter = store.privacyZone.selectedCenter
        store.handlePrivacyZoneCameraCenterChanged(RedactedGeoPoint(latDeg: 55.8000, lonDeg: 37.7000))
        XCTAssertEqual(store.privacyZone.selectedCenter, lockedCenter)
        XCTAssertTrue(store.makeMapViewportContext(for: .privacyZoneEditor).isPrivacyZoneCenterLocked)

        // Deleting zone unlocks editor so user can set a new Home center.
        let deleted = store.deleteActivePrivacyZone()
        XCTAssertTrue(deleted)
        XCTAssertFalse(store.privacyZone.isExistingZoneCenterLocked)
        XCTAssertEqual(store.privacyZone.activeZoneCount, 0)
        XCTAssertEqual(try sqlite.activePrivacyZonesSync().count, 0)

        // Diagnostics export contains zero raw GPS coordinates.
        let diagURL = store.exportDiagnosticsReport()
        XCTAssertNotNil(diagURL)
        if let diagURL {
            defer { try? FileManager.default.removeItem(at: diagURL) }
            let body = try String(contentsOf: diagURL, encoding: .utf8)
            XCTAssertTrue(body.contains("\"app\" : \"TraVerse\""))
            XCTAssertFalse(body.contains("55.7512"))
            XCTAssertFalse(body.contains("37.6184"))
        }
    }

    // MARK: - 5. Round 2 QA & Design Regression Tests

    func testInteractivePopGesturePolicyPreventsRootSwipeFreeze() {
        XCTAssertFalse(TraVerseInteractivePopPolicy.shouldBeginInteractivePop(viewControllerCount: 0, hasActiveTransition: false))
        XCTAssertFalse(TraVerseInteractivePopPolicy.shouldBeginInteractivePop(viewControllerCount: 1, hasActiveTransition: false))
        XCTAssertFalse(TraVerseInteractivePopPolicy.shouldBeginInteractivePop(viewControllerCount: 2, hasActiveTransition: true))
        XCTAssertTrue(TraVerseInteractivePopPolicy.shouldBeginInteractivePop(viewControllerCount: 2, hasActiveTransition: false))
        XCTAssertTrue(TraVerseInteractivePopPolicy.shouldBeginInteractivePop(viewControllerCount: 3, hasActiveTransition: false))
    }

    func testPrivacyZoneEditorHidesUserLocationPuck() {
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .privacyZoneEditor, isLocationAuthorized: true))
        XCTAssertFalse(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .privacyZoneEditor, isLocationAuthorized: false))
        XCTAssertTrue(LiveMapLibreViewportProvider.shouldShowUserLocation(style: .atlasCorridor, isLocationAuthorized: true))
    }

    @MainActor
    func testBackupErrorsUseCleanHumanRussianWithoutTechnicalJargon() async {
        let store = TraVerseUiStore(initialRoute: .settingsBackupManualZip)
        await store.exportManualAtlasZip()
        let exportErr = try? XCTUnwrap(store.manualBackup.errorMessage)
        XCTAssertNotNil(exportErr)
        if let exportErr {
            XCTAssertFalse(exportErr.contains("AtlasBackupService"))
            XCTAssertFalse(exportErr.contains("main.sqlite"))
            XCTAssertFalse(exportErr.contains("SHA-256"))
        }

        let missingURL = FileManager.default.temporaryDirectory.appendingPathComponent("missing-backup.zip")
        await store.restoreManualAtlasZip(from: missingURL)
        let restoreErr = try? XCTUnwrap(store.manualBackup.errorMessage)
        XCTAssertNotNil(restoreErr)
        if let restoreErr {
            XCTAssertFalse(restoreErr.contains("AtlasBackupService"))
            XCTAssertFalse(restoreErr.contains("main.sqlite"))
            XCTAssertFalse(restoreErr.contains("SHA-256"))
        }
    }
}
