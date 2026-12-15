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

@MainActor
final class Issue167LiveUxPaywallTests: XCTestCase {
    func testLiveEmptyFactoriesHaveZeroPreviewDemoValuesAndPreservePreviewDefaults() {
        let atlas = AtlasMapUiSnapshot.liveEmpty
        XCTAssertEqual(atlas.unlockedPercent, 0)
        XCTAssertEqual(atlas.unlockedHexCount, 0)
        XCTAssertFalse(atlas.privacyZoneMasked)
        XCTAssertEqual(atlas.activePackName, "Region Pack")
        XCTAssertEqual(atlas.activePackSizeLabel, "—")
        XCTAssertEqual(atlas.activePackVersion, "—")
        XCTAssertEqual(atlas.activeDownloadProgress, 0.0)
        XCTAssertFalse(atlas.hasOfflineDownloadInterruption)

        let ride = ActiveRideHudUiSnapshot.liveEmpty
        XCTAssertEqual(ride.phase, .idle)
        XCTAssertEqual(ride.elapsedFormatted, "00:00")
        XCTAssertEqual(ride.distanceKmFormatted, "0.00")
        XCTAssertEqual(ride.avgSpeedKmhFormatted, "0.0")
        XCTAssertEqual(ride.newHexesFormatted, "000")
        XCTAssertEqual(ride.toQuestGoalKmFormatted, "--")
        XCTAssertEqual(ride.progressFraction, 0.0)
        XCTAssertNil(ride.maneuverDistanceText)
        XCTAssertNil(ride.maneuverInstructionText)
        XCTAssertEqual(ride.walSavedPointsCount, 0)

        let postRide = PostRideSummaryUiSnapshot.liveEmpty
        XCTAssertEqual(postRide.acceptedDistanceKm, "0.0")
        XCTAssertEqual(postRide.acceptedHexCount, 0)
        XCTAssertEqual(postRide.quarantinedSegmentCount, 0)
        XCTAssertFalse(postRide.canOverrideDescent)
        XCTAssertEqual(postRide.integrity, .clean)
        XCTAssertEqual(postRide.postcardHeroHexes, 0)
        XCTAssertEqual(postRide.activePrivacyZoneCount, 0)

        let bulkImport = BulkImportUiSnapshot.liveEmpty
        XCTAssertEqual(bulkImport.phase, .idle)
        XCTAssertEqual(bulkImport.archiveName, "")
        XCTAssertEqual(bulkImport.processedCount, 0)
        XCTAssertEqual(bulkImport.totalCount, 0)
        XCTAssertEqual(bulkImport.duplicateCount, 0)
        XCTAssertEqual(bulkImport.unlockedHexCount, 0)
        XCTAssertEqual(bulkImport.matchedBikeName, "Не привязан")
        XCTAssertEqual(bulkImport.quarantinedTrackCount, 0)
        XCTAssertEqual(bulkImport.storageFootprintLabel, "0 МБ")

        let privacy = PrivacyZoneUiSnapshot.liveEmpty
        XCTAssertEqual(privacy.activeZoneCount, 0)
        XCTAssertNil(privacy.selectedCenter)

        let garage = BikeGarageUiSnapshot.liveEmpty
        XCTAssertEqual(garage.bikeCount, 0)
        XCTAssertEqual(garage.rideCount, 0)
        XCTAssertEqual(garage.bikeName, "Мой велосипед")
        XCTAssertEqual(garage.totalDistanceLabel, "0 КМ")
        XCTAssertEqual(garage.chainKmCurrent, 0)
        XCTAssertEqual(garage.padsKmCurrent, 0)

        let backup = ManualBackupUiSnapshot.liveEmpty
        XCTAssertEqual(backup.mainSqliteRidesSummary, "0 RIDE · 0 МБ")
        XCTAssertEqual(backup.unlockedHexSummary, "0 ГЕКСОВ")
        XCTAssertEqual(backup.garageAndPrivacySummary, "0 BIKE · 0 ЗОН")
        XCTAssertEqual(backup.lastSnapshotTimestamp, "НЕТ СНИМКОВ")

        let hk = HealthKitOnboardingUiSnapshot.liveEmpty
        XCTAssertFalse(hk.isImporting)
        XCTAssertNil(hk.importedRideCount)

        let paywall = PaywallUiSnapshot.liveEmpty
        XCTAssertEqual(paywall.accessTier, .free)
        XCTAssertFalse(paywall.showFoundingLifetimeOffer)

        let allLiveEmptyStrings = [
            atlas.locationTitle,
            atlas.activePackName,
            atlas.activePackSizeLabel,
            atlas.activePackVersion,
            atlas.questEyebrowLight,
            atlas.questTitleLight,
            atlas.questSubtitleLight,
            atlas.questPrimaryMetaLight,
            atlas.questSecondaryMetaLight,
            atlas.questEyebrowDark,
            atlas.questTitleDark,
            atlas.questSubtitleDark,
            atlas.questPrimaryMetaDark,
            atlas.questSecondaryMetaDark,
            atlas.reliefElevationGainText,
            atlas.reliefMaxGradeText,
            atlas.reliefPeakLabel,
            atlas.reliefSurfaceText,
            postRide.districtSummaryTitle,
            bulkImport.archiveName,
            bulkImport.matchedBikeName,
            bulkImport.storageFootprintLabel,
            garage.bikeName,
            garage.totalDistanceLabel,
            backup.mainSqliteRidesSummary,
            backup.unlockedHexSummary,
            backup.garageAndPrivacySummary,
            backup.lastSnapshotTimestamp,
        ].joined(separator: " | ")

        let forbiddenDemoTokens = [
            "Амстердам",
            "68 МБ",
            "export_strava_2026.zip",
            "142 из 210",
            "1 284",
            "Canyon Grizl CF 7",
            "1 428",
            "48 RIDE",
            "1.9 МБ",
            "1 822",
            "Ботанический квартал",
            "52%",
            "Набережная",
            "v2026.12",
        ]
        for token in forbiddenDemoTokens {
            XCTAssertFalse(
                allLiveEmptyStrings.contains(token),
                "Demo preview token '\(token)' leaked into .liveEmpty snapshots"
            )
        }

        // Verify .previewDefault snapshots remain intact for existing Figma snapshot tests.
        XCTAssertEqual(AtlasMapUiSnapshot.previewDefault.unlockedPercent, 49)
        XCTAssertEqual(AtlasMapUiSnapshot.previewDefault.activePackName, "Амстердам и окрестности")
        XCTAssertEqual(BulkImportUiSnapshot.previewDefault.phase, .running)
        XCTAssertEqual(BikeGarageUiSnapshot.previewDefault.bikeCount, 1)
        XCTAssertEqual(ManualBackupUiSnapshot.previewDefault.mainSqliteRidesSummary, "48 RIDE · 1.9 МБ")
    }

    func testDatabaseSummaryEmptyAndPopulatedWithDistinctHexesAndActiveZones() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let mainDbURL = dir.appendingPathComponent("main.sqlite", isDirectory: false)

        let store = try SqliteAtlasMainStore(mainSqliteURL: mainDbURL)
        let emptySummary = try store.databaseSummarySync()
        XCTAssertEqual(emptySummary.rideCount, 0)
        XCTAssertEqual(emptySummary.unlockedHexCount, 0)
        XCTAssertEqual(emptySummary.activePrivacyZoneCount, 0)
        XCTAssertGreaterThan(emptySummary.databaseSizeBytes, 0)

        let riderId = TraVerseUuidV7Generator.generate()
        let ride1 = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            title: "Morning Loop",
            startedAtMs: 1_700_000_000_000,
            endedAtMs: 1_700_000_600_000,
            distanceMeters: 4_200,
            startH3Res8: 0x881f1d4817fffff,
            unlockedHexIds: [0x8a1f1d481707fff, 0x8a1f1d481717fff, 0x8a1f1d481727fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: [NativeTrackPoint(timestampMs: 1_700_000_000_000, lat: 55.75, lon: 37.62)]
        )
        let ride2 = AtlasMainRideRecord(
            rideId: TraVerseUuidV7Generator.generate(),
            riderId: riderId,
            title: "Evening Loop",
            startedAtMs: 1_700_100_000_000,
            endedAtMs: 1_700_100_600_000,
            distanceMeters: 5_100,
            startH3Res8: 0x881f1d4817fffff,
            // Overlaps 2 cells with ride1 + adds 1 new unique cell => 4 distinct H3 cells total.
            unlockedHexIds: [0x8a1f1d481717fff, 0x8a1f1d481727fff, 0x8a1f1d481737fff],
            res7FilterHexIds: [0x871f1d481ffffff],
            fixes: [NativeTrackPoint(timestampMs: 1_700_100_000_000, lat: 55.76, lon: 37.63)]
        )
        try store.saveMainRideSync(record: ride1)
        try store.saveMainRideSync(record: ride2)

        let activeZone = try PersistedPrivacyZone.createWithPersistedJitter(
            name: "Дом",
            kind: "HOME",
            center: RedactedGeoPoint(latDeg: 55.753930, lonDeg: 37.620795),
            radiusMeters: 600,
            jitterFraction: 0.25,
            bearingRad: 1.0
        )
        let inactiveZone = PersistedPrivacyZone(
            id: TraVerseUuidV7Generator.generate(),
            name: "Архив",
            kind: "CUSTOM",
            centerLatDeg: 55.70,
            centerLonDeg: 37.60,
            radiusMeters: 500,
            jitterLatDeg: 0.001,
            jitterLonDeg: 0.001,
            createdAtMs: 1_700_000_000_000,
            active: false
        )
        try store.savePrivacyZoneSync(activeZone)
        try store.savePrivacyZoneSync(inactiveZone)

        let populatedSummary = try store.databaseSummarySync()
        XCTAssertEqual(populatedSummary.rideCount, 2)
        XCTAssertEqual(populatedSummary.unlockedHexCount, 4)
        XCTAssertEqual(populatedSummary.activePrivacyZoneCount, 1)
        XCTAssertGreaterThanOrEqual(populatedSummary.databaseSizeBytes, emptySummary.databaseSizeBytes)

        // Independent read-only reader path used by LiveAtlasRideStorage.databaseSummary().
        let readOnlySummary = try SqliteAtlasMainStore.readDatabaseSummary(at: mainDbURL)
        XCTAssertEqual(readOnlySummary, populatedSummary)

        XCTAssertTrue(try store.deletePrivacyZoneSync(zoneId: activeZone.id))
        let afterDelete = try store.databaseSummarySync()
        XCTAssertEqual(afterDelete.activePrivacyZoneCount, 0)

        store.close()
        XCTAssertThrowsError(try store.databaseSummarySync())
    }

    func testPaywallErrorLocalizationAndVisualStates() {
        let notConfigured = PaywallProOfferView.localizedBillingError("Billing SDK not configured")
        XCTAssertTrue(notConfigured.contains("App Store"))
        XCTAssertTrue(notConfigured.contains("Free"))
        XCTAssertFalse(notConfigured.contains("SDK"))

        let noOffering = PaywallProOfferView.localizedBillingError("No active store offering available")
        XCTAssertEqual(noOffering, notConfigured)

        let unavailableProduct = PaywallProOfferView.localizedBillingError("Product traverse_pro_annual is unavailable in current offering")
        XCTAssertEqual(unavailableProduct, notConfigured)

        let lifetimeUnavailable = PaywallProOfferView.localizedBillingError("Founding Lifetime offer is currently unavailable")
        XCTAssertTrue(lifetimeUnavailable.contains("Founding Lifetime"))
        XCTAssertTrue(lifetimeUnavailable.contains("недоступно"))

        let blankFallback = PaywallProOfferView.localizedBillingError("   ")
        XCTAssertFalse(blankFallback.isEmpty)

        let customRussian = PaywallProOfferView.localizedBillingError("Нет подключения к сети")
        XCTAssertEqual(customRussian, "Нет подключения к сети")

        let store = makeLiveEmptyStore(initialRoute: .paywallProOffer)
        store.paywall.errorMessage = "Billing SDK not configured"
        assertRendersCleanly(store: store)

        store.paywall.errorMessage = nil
        store.paywall.isRestoreInProgress = true
        assertRendersCleanly(store: store)

        store.paywall.isRestoreInProgress = false
        store.paywall.accessTier = .proActive
        assertRendersCleanly(store: store)
    }

    func testLiveEmptyScreensRenderCleanlyAndPrivacyZoneNeverLeaksRawCoordinates() throws {
        let routes: [TraVerseScreenRoute] = [
            .mapHomeDefault,
            .mapHomeDark,
            .mapHomeOffline,
            .mapHomeColdStartFog,
            .importLocalBulkZip,
            .settingsPrivacyZoneEdit,
            .garageBikeDetail,
            .settingsBackupManualZip,
            .paywallProOffer,
            .paywallProFreeComparison,
        ]

        for route in routes {
            let store = makeLiveEmptyStore(initialRoute: route)
            assertRendersCleanly(store: store)
        }

        // Verify Privacy Zone editor renders cleanly both before and after selecting a center,
        // and confirm RedactedGeoPoint never exposes raw coordinates in string interpolation.
        let secretCenter = RedactedGeoPoint(latDeg: 55.753930, lonDeg: 37.620795)
        XCTAssertFalse("\(secretCenter)".contains("55.753930"))
        XCTAssertFalse("\(secretCenter)".contains("37.620795"))

        let privacyStore = makeLiveEmptyStore(initialRoute: .settingsPrivacyZoneEdit)
        assertRendersCleanly(store: privacyStore)
        privacyStore.selectPrivacyZoneCenter(secretCenter)
        XCTAssertEqual(privacyStore.privacyZone.selectedCenter, secretCenter)
        assertRendersCleanly(store: privacyStore)

        // Verify ImportLocalBulkZipView renders cleanly both in .idle (empty) and .running states.
        let importStore = makeLiveEmptyStore(initialRoute: .importLocalBulkZip)
        XCTAssertEqual(importStore.bulkImport.phase, .idle)
        assertRendersCleanly(store: importStore)
        importStore.bulkImport = .previewDefault
        XCTAssertEqual(importStore.bulkImport.phase, .running)
        assertRendersCleanly(store: importStore)

        // Verify GarageBikeDetailView renders cleanly at bikeCount == 0 and bikeCount == 1.
        let garageStore = makeLiveEmptyStore(initialRoute: .garageBikeDetail)
        XCTAssertEqual(garageStore.bikeGarage.bikeCount, 0)
        assertRendersCleanly(store: garageStore)
        garageStore.bikeGarage = .previewDefault
        XCTAssertEqual(garageStore.bikeGarage.bikeCount, 1)
        assertRendersCleanly(store: garageStore)
    }

    #if os(macOS) && canImport(AppKit) && canImport(ImageIO)
    func testExportIssue167VerificationScreenshotsWhenEnabled() throws {
        guard let dirPath = ProcessInfo.processInfo.environment["TV_EXPORT_ISSUE167_SNAPSHOTS_DIR"],
              !dirPath.isEmpty else {
            return
        }

        let outputDir = URL(fileURLWithPath: dirPath, isDirectory: true)
        try FileManager.default.createDirectory(at: outputDir, withIntermediateDirectories: true)

        let cases: [(String, TraVerseUiStore)] = [
            ("01-map-home-live-empty.png", makeLiveEmptyStore(initialRoute: .mapHomeDefault)),
            ("02-map-offline-live-empty.png", makeLiveEmptyStore(initialRoute: .mapHomeOffline)),
            ("03-map-cold-start-live-empty.png", makeLiveEmptyStore(initialRoute: .mapHomeColdStartFog)),
            ("04-import-idle-live-empty.png", makeLiveEmptyStore(initialRoute: .importLocalBulkZip)),
            ("05-privacy-zone-unselected.png", makeLiveEmptyStore(initialRoute: .settingsPrivacyZoneEdit)),
            ("06-privacy-zone-selected.png", {
                let s = makeLiveEmptyStore(initialRoute: .settingsPrivacyZoneEdit)
                s.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.753930, lonDeg: 37.620795))
                return s
            }()),
            ("07-garage-empty.png", makeLiveEmptyStore(initialRoute: .garageBikeDetail)),
            ("08-paywall-billing-error.png", {
                let s = makeLiveEmptyStore(initialRoute: .paywallProOffer)
                s.paywall.errorMessage = "Billing SDK not configured"
                s.paywall.isRestoreInProgress = true
                return s
            }()),
        ]

        for (filename, store) in cases {
            let content = TraVerseRootView(store: store)
                .environment(\.tvSnapshotDisableScroll, true)
                .transaction { $0.disablesAnimations = true }
            let renderer = ImageRenderer(content: content)
            renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
            renderer.scale = 2.0

            let cgImage = try XCTUnwrap(renderer.cgImage, "Failed to render \(filename)")
            let destinationURL = outputDir.appendingPathComponent(filename)
            let destination = try XCTUnwrap(
                CGImageDestinationCreateWithURL(destinationURL as CFURL, "public.png" as CFString, 1, nil)
            )
            CGImageDestinationAddImage(destination, cgImage, nil)
            XCTAssertTrue(CGImageDestinationFinalize(destination))
        }
    }
    #endif

    private func makeLiveEmptyStore(initialRoute: TraVerseScreenRoute) -> TraVerseUiStore {
        TraVerseUiStore(
            initialRoute: initialRoute,
            surfaceGlassPreference: .opaqueFallback,
            overrideReduceTransparency: true,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            postRide: .liveEmpty,
            bulkImport: .liveEmpty,
            privacyZone: .liveEmpty,
            bikeGarage: .liveEmpty,
            manualBackup: .liveEmpty,
            paywall: .liveEmpty,
            healthKitOnboarding: .liveEmpty
        )
    }

    private func assertRendersCleanly(store: TraVerseUiStore, file: StaticString = #filePath, line: UInt = #line) {
        let root = TraVerseRootView(store: store)
        XCTAssertNotNil(root.body, file: file, line: line)
        #if os(macOS)
        let renderer = ImageRenderer(content: root.environment(\.tvSnapshotDisableScroll, true))
        renderer.proposedSize = ProposedViewSize(width: CGFloat(390), height: CGFloat(844))
        XCTAssertNotNil(renderer.cgImage, "Failed to render route \(store.currentRoute.rawValue)", file: file, line: line)
        #endif
    }
}
