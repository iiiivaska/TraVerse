import CryptoKit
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

            // Overview geometry layers must have NO maxzoom cap so MapLibre overzooms z6 everywhere outside packBBox;
            // overview-places symbol labels cap at maxzoom 7 to match Android and prevent regional label collisions.
            for layer in layers where (layer["source"] as? String) == "overview" {
                let id = layer["id"] as? String ?? ""
                if id == "overview-places" {
                    XCTAssertEqual(layer["type"] as? String, "symbol")
                    XCTAssertEqual((layer["maxzoom"] as? NSNumber)?.doubleValue, 7.0)
                } else {
                    XCTAssertNil(layer["maxzoom"], "Overview layer \(id) must not cap maxzoom")
                }
            }

            // regional-ground covers coarse z6 vectors strictly inside packBBox at minzoom 7.
            let regionalGround = layers[regionalGroundIdx]
            XCTAssertEqual(regionalGround["type"] as? String, "fill")
            XCTAssertEqual(regionalGround["source"] as? String, "regional-mask")
            XCTAssertEqual(regionalGround["minzoom"] as? Int, 7)
            let paint = try XCTUnwrap(regionalGround["paint"] as? [String: Any])
            XCTAssertEqual(paint["fill-color"] as? String, theme.mapFog.ground.hex)

            // Regional detail layers start at minzoom >= 7 (progressive zoom hierarchy, never double-drawing over z0..z6 overview).
            for layer in layers where (layer["source"] as? String) == "basemap" {
                let minZoom = (layer["minzoom"] as? NSNumber)?.doubleValue
                XCTAssertNotNil(minZoom, "Regional layer \(layer["id"] ?? "") must set minzoom when overview is present")
                XCTAssertGreaterThanOrEqual(minZoom ?? 0.0, 7.0, "Regional layer \(layer["id"] ?? "") must not draw below z7")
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

    @MainActor
    func testDeletingActivePackMountsFallbackEvenWhenDeleteHandlerResyncsCatalogWithoutMounting() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("trv-delete-fallback-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }

        let moscowDir = root.appendingPathComponent("ru-mow-moscow", isDirectory: true)
        let spbDir = root.appendingPathComponent("ru-spe-saint-petersburg", isDirectory: true)
        for dir in [moscowDir, spbDir] {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try Data("pmtiles".utf8).write(to: dir.appendingPathComponent("basemap.pmtiles"))
            try Data("{}".utf8).write(to: dir.appendingPathComponent("manifest.json"))
        }

        let provider = try LiveMapLibreViewportProvider(
            installedPack: spbDir,
            regionPacksRoot: root,
            route: [],
            cells: [],
            center: RedactedGeoPoint(latDeg: 59.93, lonDeg: 30.31)
        )
        let store = TraVerseUiStore(
            initialRoute: .mapHomeOffline,
            isDevProUnlockActive: true,
            mapViewportProvider: provider
        )
        store.configureRegionPackCatalog(
            entries: [],
            installedPackIds: ["ru-mow-moscow", "ru-spe-saint-petersburg"],
            activePackId: "ru-spe-saint-petersburg"
        )

        var activatedPackIds: [String] = []
        store.onActivateManagedRegionPack = { packId in
            activatedPackIds.append(packId)
            let dir = root.appendingPathComponent(packId, isDirectory: true)
            guard (try? provider.mountInstalledPack(dir)) != nil else { return false }
            return true
        }
        store.onDeleteManagedRegionPack = { packId in
            let dir = root.appendingPathComponent(packId, isDirectory: true)
            try? FileManager.default.removeItem(at: dir)
            provider.unmountInstalledPack()
            // Reproduces Codex PRRT_kwDOWJDyy87GjRrT: handler updates catalog activePackId WITHOUT mounting fallback.
            let remaining = Set(LiveMapLibreViewportProvider.installedPackDirectories(in: root).map(\.lastPathComponent))
            store.configureRegionPackCatalog(entries: [], installedPackIds: remaining, activePackId: nil)
            return true
        }

        // Delete active SPb -> MUST still mount fallback Moscow on mapViewportProvider!
        await store.deleteManagedRegionPack(packId: "ru-spe-saint-petersburg")
        XCTAssertEqual(activatedPackIds, ["ru-mow-moscow"])
        XCTAssertEqual(store.regionPackManager.activePackId, "ru-mow-moscow")
        XCTAssertEqual(provider.basemap?.deletingLastPathComponent().lastPathComponent, "ru-mow-moscow")

        // Delete last remaining pack (Moscow) -> cleanly unmounted back to global z0-z6 overview.
        await store.deleteManagedRegionPack(packId: "ru-mow-moscow")
        XCTAssertNil(store.regionPackManager.activePackId)
        XCTAssertFalse(provider.hasInstalledPack)
    }

    func testSingleDownloadAdapterActorSupportsPerCallProgressAndRealCancellationWithoutAtomicSwap() async throws {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("trv-cancel-download-\(UUID().uuidString)", isDirectory: true)
        let sourceA = FileManager.default.temporaryDirectory
            .appendingPathComponent("trv-src-mow-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: sourceA, withIntermediateDirectories: true)
        defer {
            try? FileManager.default.removeItem(at: root)
            try? FileManager.default.removeItem(at: sourceA)
        }

        func sha256Hex(_ data: Data) -> String {
            SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        }

        let baseBytes = Data(repeating: 0x11, count: 4096)
        let routeBytes = Data(repeating: 0x22, count: 4096)
        let hexBytes = Data(repeating: 0x33, count: 2048)

        // Build local file source for ru-mow-moscow (verifies per-call onProgress + isolated default progress).
        try baseBytes.write(to: sourceA.appendingPathComponent("basemap.pmtiles"))
        try routeBytes.write(to: sourceA.appendingPathComponent("routing.tar"))
        try hexBytes.write(to: sourceA.appendingPathComponent("hex_index.bin.zst"))
        let moscowManifest = """
        {
          "schema_version": 1,
          "pack_id": "ru-mow-moscow",
          "artifacts": {
            "basemap_pmtiles": {"filename": "basemap.pmtiles", "bytes": \(baseBytes.count), "sha256": "\(sha256Hex(baseBytes))"},
            "routing_tar": {"filename": "routing.tar", "bytes": \(routeBytes.count), "sha256": "\(sha256Hex(routeBytes))"},
            "hex_index_bin_zst": {"filename": "hex_index.bin.zst", "bytes": \(hexBytes.count), "sha256": "\(sha256Hex(hexBytes))"}
          }
        }
        """
        try Data(moscowManifest.utf8).write(to: sourceA.appendingPathComponent("manifest.json"))

        // Build stalled HTTPS URLProtocol source for ru-spe-saint-petersburg to test live cancelDownload(packName:).
        let spbManifest = Data("""
        {
          "schema_version": 1,
          "pack_id": "ru-spe-saint-petersburg",
          "artifacts": {
            "basemap_pmtiles": {"filename": "basemap.pmtiles", "bytes": \(baseBytes.count), "sha256": "\(sha256Hex(baseBytes))"},
            "routing_tar": {"filename": "routing.tar", "bytes": \(routeBytes.count), "sha256": "\(sha256Hex(routeBytes))"},
            "hex_index_bin_zst": {"filename": "hex_index.bin.zst", "bytes": \(hexBytes.count), "sha256": "\(sha256Hex(hexBytes))"}
          }
        }
        """.utf8)
        let spbBaseURL = URL(string: "https://packs.traverse.test/ru-spe-saint-petersburg")!
        let artifactStarted = XCTestExpectation(description: "SPb artifact stream started")
        SlowStallingPackURLProtocol.configure(
            manifestURL: spbBaseURL.appendingPathComponent("manifest.json"),
            manifestData: spbManifest,
            stalledArtifactURL: spbBaseURL.appendingPathComponent("basemap.pmtiles"),
            initialChunk: Data(repeating: 0x11, count: 1024),
            onArtifactStarted: { artifactStarted.fulfill() }
        )
        defer { SlowStallingPackURLProtocol.reset() }

        let sessionConfig = URLSessionConfiguration.ephemeral
        sessionConfig.protocolClasses = [SlowStallingPackURLProtocol.self]
        let session = URLSession(configuration: sessionConfig)

        final class LockedBox<T>: @unchecked Sendable {
            private let lock = NSLock()
            private var value: T
            init(_ value: T) { self.value = value }
            func mutate(_ body: (inout T) -> Void) { lock.withLock { body(&value) } }
            var current: T { lock.withLock { value } }
        }

        let defaultProgressEvents = LockedBox<[Double]>([])
        let managerProgressEvents = LockedBox<[Double]>([])
        let adapter = LiveRegionPackDownloadAdapter(
            root: root,
            sources: [
                "ru-mow-moscow": sourceA,
                "ru-spe-saint-petersburg": spbBaseURL,
            ],
            session: session,
            availableCapacity: { _ in 500 * 1024 * 1024 },
            progress: { value in defaultProgressEvents.mutate { $0.append(value) } }
        )

        // 1. Per-call onProgress with reportDefaultProgress=false delivers progress to manager without polluting onboarding progress.
        let installed = try await adapter.resumeDownload(
            packName: "ru-mow-moscow",
            onProgress: { value in managerProgressEvents.mutate { $0.append(value) } },
            reportDefaultProgress: false
        )
        XCTAssertTrue(installed.isComplete)
        XCTAssertEqual(defaultProgressEvents.current, [])
        XCTAssertEqual(managerProgressEvents.current.last, 1.0)

        // 2. Cancelling an in-flight download cancels the internal actor Task, prevents atomic swap, and removes .partial-*.
        let downloadTask = Task {
            try await adapter.resumeDownload(
                packName: "ru-spe-saint-petersburg",
                onProgress: { _ in },
                reportDefaultProgress: false
            )
        }
        await fulfillment(of: [artifactStarted], timeout: 5.0)

        await adapter.cancelDownload(packName: "ru-spe-saint-petersburg", cleanupPartial: true)

        do {
            _ = try await downloadTask.value
            XCTFail("Expected cancelled download to throw")
        } catch {
            // Expected cancellation error.
        }

        let spbInstalledDir = root.appendingPathComponent("ru-spe-saint-petersburg")
        XCTAssertFalse(
            FileManager.default.fileExists(atPath: spbInstalledDir.path),
            "Cancelled download must NEVER atomic-swap into final pack directory"
        )
        let remainingPartials = (try? FileManager.default.contentsOfDirectory(atPath: root.path))?
            .filter { $0.hasPrefix(".partial-") } ?? []
        XCTAssertTrue(remainingPartials.isEmpty, "cancelDownload must clean up .partial-* staging directory")
    }

    @MainActor
    func testRegionPackQuotaSurvivesUserDefaultsWipeAndMigratesLegacyDefaultsToKeychain() async {
        let suiteName = "com.traverse.tests.quota.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let t0: Int64 = 1_700_000_000_000
        let keychainBacking = InMemoryKeychainBackingStore()
        let quotaStore = IosKeychainQuotaStore(backing: keychainBacking, clock: { t0 })

        // 1. Seed legacy UserDefaults values (pre-Keychain migration).
        defaults.set("ru-mow-moscow", forKey: TraVerseUiStore.homePackQuotaIdDefaultsKey)
        defaults.set(NSNumber(value: t0), forKey: TraVerseUiStore.homePackSwitchEpochDefaultsKey)
        defaults.set(NSNumber(value: t0 + 2 * RegionPackManagerSnapshot.dayMs), forKey: TraVerseUiStore.homePackMaxWallClockDefaultsKey)

        // 2. First store init migrates legacy UserDefaults into Keychain and clears UserDefaults keys.
        let store1 = TraVerseUiStore(
            initialRoute: .mapHomeOffline,
            isDevProUnlockActive: false,
            userDefaults: defaults,
            quotaStore: quotaStore,
            paywall: PaywallUiSnapshot(accessTier: .free)
        )
        XCTAssertEqual(store1.regionPackManager.homePackId, "ru-mow-moscow")
        XCTAssertEqual(store1.regionPackManager.lastHomePackSwitchEpochMs, t0)
        XCTAssertEqual(store1.regionPackManager.maxSeenWallClockMs, t0 + 2 * RegionPackManagerSnapshot.dayMs)
        XCTAssertNil(defaults.string(forKey: TraVerseUiStore.homePackQuotaIdDefaultsKey))
        XCTAssertEqual(quotaStore.loadQuotaState().homeRegionPackId, "ru-mow-moscow")
        XCTAssertEqual(quotaStore.loadQuotaState().lastHomePackSwitchEpochMs, t0)

        // 3. Simulate app reinstall: wipe UserDefaults completely while Keychain backing persists!
        defaults.removePersistentDomain(forName: suiteName)
        let freshDefaults = UserDefaults(suiteName: suiteName)!
        let storeAfterReinstall = TraVerseUiStore(
            initialRoute: .mapHomeOffline,
            isDevProUnlockActive: false,
            userDefaults: freshDefaults,
            quotaStore: quotaStore,
            paywall: PaywallUiSnapshot(accessTier: .free)
        )
        storeAfterReinstall.configureRegionPackCatalog(
            entries: [],
            installedPackIds: [],
            activePackId: nil,
            nowEpochMs: t0 + 5 * RegionPackManagerSnapshot.dayMs
        )

        XCTAssertEqual(storeAfterReinstall.regionPackManager.homePackId, "ru-mow-moscow")
        XCTAssertEqual(storeAfterReinstall.regionPackManager.lastHomePackSwitchEpochMs, t0)
        XCTAssertEqual(storeAfterReinstall.regionPackManager.maxSeenWallClockMs, t0 + 2 * RegionPackManagerSnapshot.dayMs)

        // 4. Attempting to switch city after reinstall (even with rolled-back clock!) MUST still be blocked by 30d cooldown.
        await storeAfterReinstall.downloadManagedRegionPack(
            packId: "ru-spe-saint-petersburg",
            nowEpochMs: t0 - 10 * RegionPackManagerSnapshot.dayMs
        )
        XCTAssertEqual(storeAfterReinstall.currentRoute, .paywallProOffer)
        XCTAssertEqual(storeAfterReinstall.regionPackManager.homePackCooldownDaysRemaining, 28)
        XCTAssertEqual(storeAfterReinstall.regionPackManager.downloadedPackCount, 0)
    }

    func testInitialInstalledPackRestoresPersistedManualSelectionOverAlphabeticalFirstAndProtectsAgainstGps() {
        let moscowDir = URL(fileURLWithPath: "/tmp/region_packs/ru-mow-moscow")
        let spbDir = URL(fileURLWithPath: "/tmp/region_packs/ru-spe-saint-petersburg")

        let restored = RegionPackCatalogSelector.resolveInitialInstalledPackDirectory(
            installedDirectories: [moscowDir, spbDir],
            manuallySelectedPackId: "ru-spe-saint-petersburg",
            fallbackFirst: moscowDir
        )
        XCTAssertEqual(restored?.lastPathComponent, "ru-spe-saint-petersburg")

        // When persisted manual pack was removed from disk, cleanly fall back to fallbackFirst.
        let fallback = RegionPackCatalogSelector.resolveInitialInstalledPackDirectory(
            installedDirectories: [moscowDir],
            manuallySelectedPackId: "ru-spe-saint-petersburg",
            fallbackFirst: moscowDir
        )
        XCTAssertEqual(fallback?.lastPathComponent, "ru-mow-moscow")

        // Invalid / traversal persisted value is rejected safely.
        let safeFallback = RegionPackCatalogSelector.resolveInitialInstalledPackDirectory(
            installedDirectories: [moscowDir, spbDir],
            manuallySelectedPackId: "../escape",
            fallbackFirst: moscowDir
        )
        XCTAssertEqual(safeFallback?.lastPathComponent, "ru-mow-moscow")
    }
}

private final class SlowStallingPackURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    private static var manifestURL: URL?
    private static var manifestData: Data?
    private static var stalledArtifactURL: URL?
    private static var initialChunk: Data?
    private static var onArtifactStarted: (@Sendable () -> Void)?

    static func configure(
        manifestURL: URL,
        manifestData: Data,
        stalledArtifactURL: URL,
        initialChunk: Data,
        onArtifactStarted: @escaping @Sendable () -> Void
    ) {
        lock.withLock {
            self.manifestURL = manifestURL
            self.manifestData = manifestData
            self.stalledArtifactURL = stalledArtifactURL
            self.initialChunk = initialChunk
            self.onArtifactStarted = onArtifactStarted
        }
    }

    static func reset() {
        lock.withLock {
            manifestURL = nil
            manifestData = nil
            stalledArtifactURL = nil
            initialChunk = nil
            onArtifactStarted = nil
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let url = request.url else { return }
        let snapshot = Self.lock.withLock {
            (Self.manifestURL, Self.manifestData, Self.stalledArtifactURL, Self.initialChunk, Self.onArtifactStarted)
        }
        if url == snapshot.0, let data = snapshot.1 {
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil)!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        if url == snapshot.2, let chunk = snapshot.3 {
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: nil)!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: chunk)
            snapshot.4?()
            // Deliberately keep response open until URLSession cancels the task!
            return
        }
        client?.urlProtocol(self, didFailWithError: URLError(.fileDoesNotExist))
    }

    override func stopLoading() {}
}
