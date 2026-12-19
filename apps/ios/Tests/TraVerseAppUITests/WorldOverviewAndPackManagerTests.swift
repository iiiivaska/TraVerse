import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class WorldOverviewAndPackManagerTests: XCTestCase {

    func testTwoLayerOfflineAtlasStyleComposesOverviewRegionalGroundAndDetailLayers() throws {
        let overview = URL(fileURLWithPath: "/tmp/world-overview-z0-z6.pmtiles")
        let regional = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow/basemap.pmtiles")
        let bbox = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)

        for mode in [TvThemeMode.atlasLight, .atlasDark] {
            let theme = TvTheme.resolve(mode)
            let json = try OfflineAtlasStyle.json(
                basemap: regional,
                packBBox: bbox,
                overviewBasemap: overview,
                theme: theme,
                relief: false
            )
            let obj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
            let sources = try XCTUnwrap(obj["sources"] as? [String: Any])
            XCTAssertNotNil(sources["overview"])
            XCTAssertNotNil(sources["basemap"])
            XCTAssertNotNil(sources["regional-mask"])

            let layers = try XCTUnwrap(obj["layers"] as? [[String: Any]])
            let ids = layers.compactMap { $0["id"] as? String }
            let overviewWaterIdx = try XCTUnwrap(ids.firstIndex(of: "overview-water"))
            let overviewRoadsIdx = try XCTUnwrap(ids.firstIndex(of: "overview-roads"))
            let regionalGroundIdx = try XCTUnwrap(ids.firstIndex(of: "regional-ground"))
            let regionalWaterIdx = try XCTUnwrap(ids.firstIndex(of: "water"))
            let buildingsIdx = try XCTUnwrap(ids.firstIndex(of: "buildings-3d"))

            XCTAssertLessThan(overviewWaterIdx, overviewRoadsIdx)
            XCTAssertLessThan(overviewRoadsIdx, regionalGroundIdx)
            XCTAssertLessThan(regionalGroundIdx, regionalWaterIdx)
            XCTAssertLessThan(regionalWaterIdx, buildingsIdx)

            // Overview layers must have NO maxzoom cap so MapLibre overzooms z6 everywhere outside packBBox.
            for layer in layers where (layer["source"] as? String) == "overview" {
                XCTAssertNil(layer["maxzoom"], "Overview layer \(layer["id"] ?? "") must not cap maxzoom")
            }

            // regional-ground covers coarse z6 vectors strictly inside packBBox at minzoom 7.
            let regionalGround = layers[regionalGroundIdx]
            XCTAssertEqual(regionalGround["type"] as? String, "fill")
            XCTAssertEqual(regionalGround["source"] as? String, "regional-mask")
            XCTAssertEqual(regionalGround["minzoom"] as? Int, 7)
            let paint = try XCTUnwrap(regionalGround["paint"] as? [String: Any])
            XCTAssertEqual(paint["fill-color"] as? String, theme.mapFog.ground.hex)

            // Regional detail layers start at minzoom 7.
            for layer in layers where (layer["source"] as? String) == "basemap" {
                XCTAssertEqual(layer["minzoom"] as? Int, 7)
            }
        }
    }

    func testOverviewOnlyStyleRendersGlobalBasemapWithoutRegionalPack() throws {
        let overview = URL(fileURLWithPath: "/tmp/world-overview-z0-z6.pmtiles")
        let theme = TvTheme.resolve(.atlasLight)
        let json = try OfflineAtlasStyle.json(
            basemap: nil,
            packBBox: nil,
            overviewBasemap: overview,
            theme: theme,
            relief: false
        )
        let obj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any])
        let sources = try XCTUnwrap(obj["sources"] as? [String: Any])
        XCTAssertNotNil(sources["overview"])
        XCTAssertNil(sources["basemap"])
        XCTAssertNil(sources["regional-mask"])

        let layers = try XCTUnwrap(obj["layers"] as? [[String: Any]])
        let ids = Set(layers.compactMap { $0["id"] as? String })
        XCTAssertTrue(ids.contains("overview-water"))
        XCTAssertTrue(ids.contains("overview-roads"))
        XCTAssertFalse(ids.contains("regional-ground"))
    }

    func testRegionPackDisplayNamesLocalizeMoscowSpbAndPreserveCustomCatalogName() {
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "ru-mow-moscow", fallback: "Moscow"), "Москва")
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "ru-mow-moscow-center", fallback: "Moscow Center"), "Москва · Центр")
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "ru-spe-saint-petersburg", fallback: "Saint Petersburg"), "Санкт-Петербург")
        XCTAssertEqual(RegionPackDisplayNameResolver.localizedName(packId: "nl-nh-amsterdam", fallback: "Amsterdam"), "Amsterdam")
    }

    @MainActor
    func testMultiPackManagerFreeQuotaAntiAbuseCooldownAndDevProUnlimited() async {
        let t0: Int64 = 1_700_000_000_000
        let freeStore = TraVerseUiStore(
            initialRoute: .mapHomeOffline,
            isDevProUnlockActive: false,
            paywall: PaywallUiSnapshot(accessTier: .free)
        )
        freeStore.configureRegionPackCatalog(entries: [], installedPackIds: [], activePackId: nil, nowEpochMs: t0)

        // 1. Download first pack on Free succeeds.
        await freeStore.downloadManagedRegionPack(packId: "ru-mow-moscow", nowEpochMs: t0)
        XCTAssertEqual(freeStore.regionPackManager.downloadedPackCount, 1)
        XCTAssertEqual(freeStore.regionPackManager.activePackId, "ru-mow-moscow")
        XCTAssertEqual(freeStore.regionPackManager.homePackId, "ru-mow-moscow")

        // 2. Trying to download 2nd pack while 1st is installed hits Free limit -> Paywall.
        await freeStore.downloadManagedRegionPack(packId: "ru-spe-saint-petersburg", nowEpochMs: t0)
        XCTAssertEqual(freeStore.currentRoute, .paywallProOffer)
        XCTAssertEqual(freeStore.regionPackManager.downloadedPackCount, 1)

        // 3. Delete Moscow -> anti-abuse: homePackId preserved, isDownloaded cleared.
        freeStore.navigate(to: .mapHomeOffline)
        await freeStore.deleteManagedRegionPack(packId: "ru-mow-moscow", nowEpochMs: t0)
        XCTAssertEqual(freeStore.regionPackManager.downloadedPackCount, 0)
        XCTAssertEqual(freeStore.regionPackManager.homePackId, "ru-mow-moscow")

        // 4. First city switch to SPb succeeds and starts 30-day cooldown.
        await freeStore.downloadManagedRegionPack(packId: "ru-spe-saint-petersburg", nowEpochMs: t0)
        XCTAssertEqual(freeStore.regionPackManager.homePackId, "ru-spe-saint-petersburg")
        XCTAssertEqual(freeStore.regionPackManager.lastHomePackSwitchEpochMs, t0)

        // 5. Delete SPb and try switching back to Moscow after 5 days -> blocked by 30-day cooldown!
        let t5 = t0 + 5 * RegionPackManagerSnapshot.dayMs
        await freeStore.deleteManagedRegionPack(packId: "ru-spe-saint-petersburg", nowEpochMs: t5)
        XCTAssertEqual(freeStore.regionPackManager.homePackId, "ru-spe-saint-petersburg")
        XCTAssertEqual(freeStore.regionPackManager.lastHomePackSwitchEpochMs, t0)

        await freeStore.downloadManagedRegionPack(packId: "ru-mow-moscow", nowEpochMs: t5)
        XCTAssertEqual(freeStore.currentRoute, .paywallProOffer)
        XCTAssertEqual(freeStore.regionPackManager.homePackCooldownDaysRemaining, 25)

        // 6. Re-downloading current home pack (SPb) during cooldown IS allowed!
        freeStore.navigate(to: .mapHomeOffline)
        await freeStore.downloadManagedRegionPack(packId: "ru-spe-saint-petersburg", nowEpochMs: t5)
        XCTAssertEqual(freeStore.regionPackManager.downloadedPackCount, 1)
        XCTAssertEqual(freeStore.regionPackManager.activePackId, "ru-spe-saint-petersburg")

        // 7. DevPro unlocks unlimited concurrent packs and active switching!
        let devProStore = TraVerseUiStore(
            initialRoute: .mapHomeOffline,
            isDevProUnlockActive: true,
            paywall: PaywallUiSnapshot(accessTier: .free)
        )
        devProStore.configureRegionPackCatalog(entries: [], installedPackIds: [], activePackId: nil, nowEpochMs: t0)
        await devProStore.downloadManagedRegionPack(packId: "ru-mow-moscow", nowEpochMs: t0)
        await devProStore.downloadManagedRegionPack(packId: "ru-spe-saint-petersburg", nowEpochMs: t0)
        XCTAssertEqual(devProStore.regionPackManager.downloadedPackCount, 2)
        XCTAssertEqual(devProStore.regionPackManager.activePackId, "ru-spe-saint-petersburg")

        await devProStore.activateManagedRegionPack(packId: "ru-mow-moscow")
        XCTAssertEqual(devProStore.regionPackManager.activePackId, "ru-mow-moscow")
    }

    @MainActor
    func testAsyncCreatePrivacyZoneDoesNotBindToStaleZoneIdAndSyncsFromEmittedSnapshot() {
        final class AsyncCreatePrivacyForwarder: TraVerseKmpIntentForwarding, @unchecked Sendable {
            var lastUpdateExisting: Bool?
            var lastTargetZoneId: String?

            func startRide(title: String?) -> Bool { false }
            func loadPostRideSummary(rideId: String) {}
            func loadCompletedRideSummaryIfAvailable() {}
            func prepareExportPreview(seed: Int64, forSocialShare: Bool) {}
            func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { true }
            func savePrivacyZoneReturningId(
                name: String,
                radiusMeters: Double,
                center: RedactedGeoPoint?,
                updateExisting: Bool,
                targetZoneId: String?
            ) -> TraVersePrivacyZoneSaveResult {
                lastUpdateExisting = updateExisting
                lastTargetZoneId = targetZoneId
                // Mirrors LiveKmpIntentForwarder create path: returns nil until KMP emits newly created zone.
                return TraVersePrivacyZoneSaveResult(saved: true, zoneId: updateExisting ? targetZoneId : nil)
            }
            func startActivityImport(fileURLs: [URL]) -> Bool { false }
            func overrideQuarantinedDescent() {}
            func selectPaywallSku(_ sku: TraVersePaywallSku) {}
            func purchaseSelectedSku() {}
            func continueFree() {}
        }

        let forwarder = AsyncCreatePrivacyForwarder()
        let store = TraVerseUiStore(
            initialRoute: .settingsPrivacyZoneEdit,
            isDevProUnlockActive: true,
            intentForwarder: forwarder,
            privacyZone: PrivacyZoneUiSnapshot(
                zoneName: "Дом",
                radiusMeters: 550,
                selectedCenter: RedactedGeoPoint(latDeg: 55.751, lonDeg: 37.618),
                editingZoneId: "zone-existing-1",
                isExistingZoneCenterLocked: true,
                activeZoneCount: 1,
                canCreateMore: true
            )
        )
        // Seed known KMP zone snapshot with the existing zone.
        store.applyObservedPrivacyZones(
            [
                ObservedPrivacyZoneSnapshot(
                    id: "zone-existing-1",
                    name: "Дом",
                    centerLatDeg: 55.751,
                    centerLonDeg: 37.618,
                    radiusMeters: 550
                )
            ],
            canCreateMore: true
        )
        XCTAssertEqual(store.privacyZone.editingZoneId, "zone-existing-1")

        // User initiates creating a 2nd Privacy Zone.
        store.beginAddingNewPrivacyZone()
        store.privacyZone.zoneName = "Офис"
        store.privacyZone.radiusMeters = 650
        store.selectPrivacyZoneCenter(RedactedGeoPoint(latDeg: 55.762, lonDeg: 37.640))
        store.savePrivacyZone()

        XCTAssertEqual(forwarder.lastUpdateExisting, false)
        XCTAssertNil(forwarder.lastTargetZoneId)
        // CRITICAL: must NOT bind to stale "zone-existing-1" synchronously before KMP CreateZone completes!
        XCTAssertNil(store.privacyZone.editingZoneId)

        // KMP emits updated zones snapshot containing the newly created zone.
        store.applyObservedPrivacyZones(
            [
                ObservedPrivacyZoneSnapshot(
                    id: "zone-existing-1",
                    name: "Дом",
                    centerLatDeg: 55.751,
                    centerLonDeg: 37.618,
                    radiusMeters: 550
                ),
                ObservedPrivacyZoneSnapshot(
                    id: "zone-created-2",
                    name: "Офис",
                    centerLatDeg: 55.762,
                    centerLonDeg: 37.640,
                    radiusMeters: 650
                ),
            ],
            canCreateMore: true
        )
        XCTAssertEqual(store.privacyZone.editingZoneId, "zone-created-2")
        XCTAssertEqual(store.privacyZone.zoneName, "Офис")
        XCTAssertEqual(store.privacyZone.radiusMeters, 650)
    }

    func testManuallySelectedPackIsNotOverriddenByGpsTicksOrCatalogRefresh() {
        let moscowBBox = RegionPackCatalogBBox(minLon: 37.30, minLat: 55.55, maxLon: 37.90, maxLat: 55.95)
        let spbBBox = RegionPackCatalogBBox(minLon: 29.62, minLat: 59.78, maxLon: 30.63, maxLat: 60.13)
        let sha = String(repeating: "a", count: 64)
        let moscowEntry = RegionPackCatalogEntry(
            packId: "ru-mow-moscow",
            displayName: "Moscow",
            bbox: moscowBBox,
            totalBytes: 94 * 1024 * 1024,
            hexCount: 72_000,
            manifestPath: "packs/ru-mow-moscow/v1/manifest.json",
            manifestSha256: sha,
            epoch: "2026-12"
        )
        let spbEntry = RegionPackCatalogEntry(
            packId: "ru-spe-saint-petersburg",
            displayName: "Saint Petersburg",
            bbox: spbBBox,
            totalBytes: 98 * 1024 * 1024,
            hexCount: 54_000,
            manifestPath: "packs/ru-spe-saint-petersburg/v1/manifest.json",
            manifestSha256: sha,
            epoch: "2026-12"
        )
        let moscowGps = RedactedGeoPoint(latDeg: 55.7512, lonDeg: 37.6184)
        let installedIds: Set<String> = ["ru-mow-moscow", "ru-spe-saint-petersburg"]

        // Without manual override, Moscow GPS auto-mounts Moscow over SPb.
        let autoPick = RegionPackCatalogSelector.selectInstalledPackToMount(
            installedPackIds: installedIds,
            activePackId: "ru-spe-saint-petersburg",
            catalogPacks: [moscowEntry, spbEntry],
            userLocation: moscowGps,
            manuallySelectedPackId: nil
        )
        XCTAssertEqual(autoPick?.packId, "ru-mow-moscow")
        XCTAssertTrue(
            RegionPackCatalogSelector.shouldAllowOfflineGpsAutoMount(
                manuallySelectedPackId: nil,
                installedPackIds: installedIds
            )
        )

        // When user explicitly activates SPb, Moscow 1Hz GPS ticks MUST NOT revert to Moscow.
        let manualLockedPick = RegionPackCatalogSelector.selectInstalledPackToMount(
            installedPackIds: installedIds,
            activePackId: "ru-spe-saint-petersburg",
            catalogPacks: [moscowEntry, spbEntry],
            userLocation: moscowGps,
            manuallySelectedPackId: "ru-spe-saint-petersburg"
        )
        XCTAssertNil(manualLockedPick)
        XCTAssertFalse(
            RegionPackCatalogSelector.shouldAllowOfflineGpsAutoMount(
                manuallySelectedPackId: "ru-spe-saint-petersburg",
                installedPackIds: installedIds
            )
        )

        // After deleting SPb, auto-mount resumes seamlessly for remaining Moscow pack.
        let afterDeletePick = RegionPackCatalogSelector.selectInstalledPackToMount(
            installedPackIds: ["ru-mow-moscow"],
            activePackId: nil,
            catalogPacks: [moscowEntry, spbEntry],
            userLocation: moscowGps,
            manuallySelectedPackId: "ru-spe-saint-petersburg"
        )
        XCTAssertEqual(afterDeletePick?.packId, "ru-mow-moscow")

        // Catalog refresh MUST preserve activePackDirectory (SPb) instead of overwriting with firstInstalledPackDirectory (Moscow).
        let moscowDir = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow")
        let spbDir = URL(fileURLWithPath: "/tmp/region_packs/ru-spe-saint-petersburg")
        let resolvedActive = RegionPackCatalogSelector.resolveActiveInstalledPackDirectory(
            activePackDirectory: spbDir,
            installedDirectories: [moscowDir, spbDir],
            fallbackFirst: moscowDir
        )
        XCTAssertEqual(resolvedActive?.lastPathComponent, "ru-spe-saint-petersburg")

        // If activePackDirectory was deleted, fall back cleanly to firstInstalledPackDirectory.
        let resolvedFallback = RegionPackCatalogSelector.resolveActiveInstalledPackDirectory(
            activePackDirectory: spbDir,
            installedDirectories: [moscowDir],
            fallbackFirst: moscowDir
        )
        XCTAssertEqual(resolvedFallback?.lastPathComponent, "ru-mow-moscow")
    }
}
