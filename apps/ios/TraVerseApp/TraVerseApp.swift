import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

@main
struct TraVerseApp: App {
    @StateObject private var controller = TraVerseAppController()

    var body: some Scene {
        WindowGroup {
            TraVerseAppShellView(controller: controller)
                .task {
                    await controller.startIfNeeded()
                }
        }
    }
}

private struct TraVerseAppShellView: View {
    @ObservedObject var controller: TraVerseAppController
    private let fallbackTheme = TvTheme.resolve(.atlasDark)

    var body: some View {
        Group {
            if let store = controller.store {
                TraVerseRootView(store: store)
                    .onChange(of: store.currentRoute) { route in
                        controller.handleRouteTransition(route)
                    }
            } else if let errorMessage = controller.startupError {
                VStack(spacing: fallbackTheme.metrics.spacingMd) {
                    Text("TraVerse")
                        .tvTextStyle(fallbackTheme.typography.headingH1)
                        .foregroundStyle(fallbackTheme.colors.inkPrimary)
                    Text(errorMessage)
                        .tvTextStyle(fallbackTheme.typography.bodyRegular)
                        .foregroundStyle(fallbackTheme.colors.inkSecondary)
                        .multilineTextAlignment(.center)
                }
                .padding(fallbackTheme.metrics.spacingLg)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(fallbackTheme.colors.surfaceBase)
                .tvTheme(fallbackTheme)
            } else {
                ProgressView()
                    .tint(fallbackTheme.colors.accentCorridor)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(fallbackTheme.colors.surfaceBase)
                    .tvTheme(fallbackTheme)
            }
        }
    }
}

@MainActor
private final class TraVerseAppController: ObservableObject {
    private static let onboardingCompletedKey = "traverse.onboarding.completed.v1"
    private static let riderIdKey = "traverse.local.rider_id.v1"
    private static let defaultPackId = "ru-mow-moscow-center"

    @Published private(set) var store: TraVerseUiStore?
    @Published private(set) var startupError: String?

    private var started = false
    private var autoDownloadTriggered = false
    private var appGraph: TraVerseAppGraph?
    private var runtimeBridge: TraVerseLiveRuntimeBridge?
    private var mapProvider: LiveMapLibreViewportProvider?
    private var catalogClient: RegionPackCatalogClient?
    private var storagePaths: TraVerseStoragePaths?
    private var atlasStorage: LiveAtlasRideStorage?
    private var catalogEntries: [RegionPackCatalogEntry] = []

    func startIfNeeded() async {
        guard !started else { return }
        started = true

        do {
            try await bootstrap()
        } catch {
            startupError = "Не удалось инициализировать локальное ядро TraVerse. Перезапустите приложение."
        }
    }

    func handleRouteTransition(_ route: TraVerseScreenRoute) {
        switch route {
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            UserDefaults.standard.set(true, forKey: Self.onboardingCompletedKey)
        case .onboardingRegionPack:
            guard !autoDownloadTriggered, mapProvider?.hasInstalledPack == false, let store else { return }
            autoDownloadTriggered = true
            Task { @MainActor in
                await store.retryRegionPackDownload()
            }
        default:
            break
        }
    }

    private func bootstrap() async throws {
        let fm = FileManager.default
        let libraryURL = try fm.url(for: .libraryDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        let appSupportURL = try fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)

        if let bundledTzData = Bundle.main.url(forResource: "tzdata", withExtension: "tar") {
            let tzDest = libraryURL.appendingPathComponent("tzdata", isDirectory: true)
            _ = try? await Task.detached(priority: .userInitiated) {
                try TraVerseTzDataExtractor.extractIfNeeded(archiveURL: bundledTzData, destinationDirectoryURL: tzDest)
            }.value
        }

        let config = TraVerseRuntimeConfiguration.resolve()
        let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: appSupportURL)
        self.storagePaths = paths

        guard let frameworksURL = Bundle.main.privateFrameworksURL else {
            throw NativeCoreBridgeError.unavailable
        }
        let nativeCorePath = TraVerseNativeCoreBundleLocator.frameworkBinaryURL(in: frameworksURL).path
        let nativeCore = try DlopenNativeCoreBridge(libraryPath: nativeCorePath)

        let redactor = TraVerseProductionRedactor(
            secretLiterals: [config.revenueCatApiKey, config.sentryEuDsn].compactMap { $0 }
        )
        let storage = LiveAtlasRideStorage(paths: paths)
        self.atlasStorage = storage

        let healthKitPort = LiveHealthKitStoragePort(paths: paths) {
            Task {
                try? await storage.purgeHealthKitDatabase()
            }
        }

        let billingAdapter = LiveRevenueCatBillingAdapter(
            apiKey: config.revenueCatApiKey,
            trialReminderScheduler: IosTrialReminderScheduler(
                center: SystemUserNotificationCenterPort(),
                redactor: redactor
            ),
            redactor: redactor
        )

        let demProvider = RegionPackDemProvider(
            regionPacksDirectory: paths.regionPacksDirectoryURL,
            nativeCore: nativeCore
        )
        // INVARIANT: retain demProvider strongly across app lifetime (RegionPackDemProvider.elevationProvider captures weak self).
        let retainedElevationProvider: NativeElevationProvider = { lat, lon in
            demProvider.elevationMeters(latitude: lat, longitude: lon)
        }

        let walRecorder = LiveWalRideRecorder(
            walDirectoryURL: paths.walDirectoryURL,
            nativeCore: nativeCore,
            demProvider: demProvider
        )

        let installedPack = LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: paths.regionPacksDirectoryURL)
        let provider: LiveMapLibreViewportProvider
        if let installedPack {
            let center = Self.packCenter(at: installedPack) ?? LiveMapLibreViewportProvider.defaultOverviewCenter
            provider = try LiveMapLibreViewportProvider(
                installedPack: installedPack,
                regionPacksRoot: paths.regionPacksDirectoryURL,
                route: [],
                cells: [],
                center: center
            )
        } else {
            provider = LiveMapLibreViewportProvider(regionPacksRoot: paths.regionPacksDirectoryURL)
        }
        self.mapProvider = provider

        let riderID = Self.loadOrCreateLocalRiderID()
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: storage,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder,
            demProvider: demProvider,
            elevationProvider: retainedElevationProvider,
            billingAdapter: billingAdapter,
            installedPackDirectory: installedPack
        )
        // INVARIANT: ADR-003 §2.5 — restore persisted Rides, Hexes, and Privacy Zones from main.sqlite before exposing UI or GPX export.
        try bridge.loadPersistedState()
        self.runtimeBridge = bridge

        #if DEBUG
        let allowSimulatedLocations = true
        #else
        let allowSimulatedLocations = false
        #endif

        let locationAdapter = LiveCoreLocationAdapter(
            filter: LiveLocationFixFilter(allowSimulatedLocations: allowSimulatedLocations),
            walRecorder: walRecorder,
            onAcceptedFix: { [weak bridge] point in
                bridge?.recordLiveFix(point)
            },
            onAuthorizationChange: { [weak bridge] status, accuracy in
                bridge?.notifyAuthorizationChanged(status, accuracy: accuracy)
            }
        )
        bridge.attachPauseController(locationAdapter)

        let graph = try TraVerseAppGraph(
            storagePaths: paths,
            nativeCore: nativeCore,
            locationSession: locationAdapter,
            healthKit: healthKitPort,
            entitlements: billingAdapter,
            redactor: redactor,
            screens: bridge.makeScreenBundle(),
            sentryEuDsn: config.sentryEuDsn
        )
        self.appGraph = graph

        let catalog = RegionPackCatalogClient(
            baseURL: config.regionPackCatalogBaseURL,
            cacheFileURL: paths.regionPacksDirectoryURL.appendingPathComponent(".catalog-cache.json")
        )
        self.catalogClient = catalog

        let onboardingCompleted = UserDefaults.standard.bool(forKey: Self.onboardingCompletedKey)
        let initialRoute: TraVerseScreenRoute = onboardingCompleted ? .mapHomeDefault : .onboardingWelcome

        weak var weakStore: TraVerseUiStore?
        let downloadAdapter = LiveRegionPackDownloadAdapter(
            root: paths.regionPacksDirectoryURL,
            catalogClient: catalog,
            progress: { fraction in
                Task { @MainActor in
                    weakStore?.atlasMap.activeDownloadProgress = fraction
                }
            }
        )

        let uiStore = TraVerseUiStore(
            liveGraph: graph,
            riderID: riderID,
            initialRoute: initialRoute,
            map: provider,
            storage: storage,
            regionPackCatalogClient: catalog,
            regionPackDownloadPort: downloadAdapter,
            onRegionPackInstalled: { [weak self] packKey in
                await self?.handleRegionPackInstalled(packKey: packKey)
            },
            elevationProvider: retainedElevationProvider,
            intentForwarder: bridge,
            additionalUnlockedCellIDs: { [weak bridge] in
                bridge?.allUnlockedCellIDs() ?? []
            },
            persistImportedActivities: { [weak bridge] activities in
                try bridge?.recordImportedActivities(activities)
            },
            plannedRoute: { [weak bridge] in
                bridge?.plannedRoutePoints() ?? []
            },
            activeZones: { [weak bridge] in
                bridge?.activePrivacyZones() ?? []
            }
        )
        weakStore = uiStore
        bridge.attach(store: uiStore)

        let restoredZones = bridge.activePrivacyZones()
        let restoredHexCount = bridge.allUnlockedCellIDs().count
        uiStore.atlasMap.hasOfflineDownloadInterruption = false
        uiStore.atlasMap.activeDownloadProgress = installedPack == nil ? 0.0 : 1.0
        uiStore.atlasMap.unlockedHexCount = restoredHexCount
        uiStore.atlasMap.unlockedPercent = 0
        uiStore.atlasMap.privacyZoneMasked = !restoredZones.isEmpty
        uiStore.privacyZone.activeZoneCount = restoredZones.count
        uiStore.atlasMap.activePackName = Self.defaultPackId
        uiStore.atlasMap.locationTitle = "TRAVERSE · АТЛАС"

        if let installedPack {
            await applyInstalledPack(at: installedPack, to: uiStore, catalogEntry: nil)
        }

        if let recovered = try? await walRecorder.recoverPendingRides(into: bridge).last {
            uiStore.applyRecoveredWalRide(recovered)
        }

        self.store = uiStore

        Task { @MainActor [weak self] in
            await self?.refreshCatalogMetadata()
        }
    }

    private func refreshCatalogMetadata() async {
        guard let catalogClient, let store else { return }
        let fetched: RegionPackCatalog?
        if let remote = try? await catalogClient.fetchCatalog() {
            fetched = remote
        } else {
            fetched = try? await catalogClient.loadCachedCatalog()
        }
        guard let catalog = fetched, !catalog.packs.isEmpty else { return }
        catalogEntries = catalog.packs
        guard let primary = catalog.packs.first else { return }

        if mapProvider?.hasInstalledPack == false {
            store.atlasMap.activePackName = primary.displayName
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(primary.totalBytes)
            store.atlasMap.activePackVersion = primary.epoch
            store.atlasMap.locationTitle = primary.displayName
        } else if let installedDir = LiveMapLibreViewportProvider.firstInstalledPackDirectory(
            in: storagePaths?.regionPacksDirectoryURL ?? FileManager.default.temporaryDirectory
        ), let match = catalog.packs.first(where: { $0.packId == installedDir.lastPathComponent }) {
            store.atlasMap.activePackName = match.displayName
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(match.totalBytes)
            store.atlasMap.activePackVersion = match.epoch
            store.atlasMap.locationTitle = match.displayName
        }
    }

    private func handleRegionPackInstalled(packKey: String) async {
        guard let paths = storagePaths, let store else { return }
        let matchedEntry = catalogEntries.first(where: { $0.packId == packKey || $0.displayName == packKey })
        let packId = matchedEntry?.packId ?? packKey
        let candidate = paths.regionPacksDirectoryURL.appendingPathComponent(packId, isDirectory: true)
        let installedDir = FileManager.default.fileExists(atPath: candidate.appendingPathComponent("basemap.pmtiles").path)
            ? candidate
            : LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: paths.regionPacksDirectoryURL)
        guard let installedDir else { return }
        await applyInstalledPack(at: installedDir, to: store, catalogEntry: matchedEntry)
    }

    private func applyInstalledPack(
        at packDirectory: URL,
        to store: TraVerseUiStore,
        catalogEntry: RegionPackCatalogEntry?
    ) async {
        let center: RedactedGeoPoint
        if let bbox = catalogEntry?.bbox {
            center = RedactedGeoPoint(
                latDeg: (bbox.minLat + bbox.maxLat) / 2.0,
                lonDeg: (bbox.minLon + bbox.maxLon) / 2.0
            )
        } else {
            center = Self.packCenter(at: packDirectory) ?? LiveMapLibreViewportProvider.defaultOverviewCenter
        }

        try? mapProvider?.mountInstalledPack(packDirectory, center: center)
        runtimeBridge?.updateInstalledPackDirectory(packDirectory)

        let packName = catalogEntry?.displayName ?? packDirectory.lastPathComponent
        store.atlasMap.activePackName = packName
        store.atlasMap.locationTitle = packName
        store.atlasMap.activeDownloadProgress = 1.0
        store.atlasMap.hasOfflineDownloadInterruption = false
        if let entry = catalogEntry {
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(entry.totalBytes)
            store.atlasMap.activePackVersion = entry.epoch
        }

        let totalHexCount = catalogEntry?.hexCount ?? Self.manifestHexCount(at: packDirectory) ?? 1
        let storedIds = (try? await atlasStorage?.unlockedCellIDs()) ?? []
        let unlockedSet = Set(storedIds).union(runtimeBridge?.allUnlockedCellIDs() ?? [])
        store.atlasMap.unlockedHexCount = unlockedSet.count
        store.atlasMap.unlockedPercent = min(100, Int((Double(unlockedSet.count) / Double(max(1, totalHexCount)) * 100.0).rounded()))
        store.refreshTerritory()
    }

    private static func loadOrCreateLocalRiderID() -> String {
        if let existing = UserDefaults.standard.string(forKey: riderIdKey),
           TraVerseUuidV7Generator.isValid(existing) {
            return existing
        }
        let fresh = TraVerseUuidV7Generator.generate()
        UserDefaults.standard.set(fresh, forKey: riderIdKey)
        return fresh
    }

    private static func formatMegabytes(_ totalBytes: Int64) -> String {
        let mb = max(1, Int((Double(totalBytes) / (1024.0 * 1024.0)).rounded()))
        return "\(mb) МБ"
    }

    private static func manifestHexCount(at packDirectory: URL) -> Int? {
        struct Manifest: Decodable {
            struct HexIndex: Decodable { let hex_count: Int }
            struct Artifacts: Decodable { let hex_index_bin_zst: HexIndex }
            let artifacts: Artifacts
        }
        let manifestURL = packDirectory.appendingPathComponent("manifest.json")
        guard let data = try? Data(contentsOf: manifestURL),
              let manifest = try? JSONDecoder().decode(Manifest.self, from: data) else {
            return nil
        }
        return manifest.artifacts.hex_index_bin_zst.hex_count
    }

    private static func packCenter(at packDirectory: URL) -> RedactedGeoPoint? {
        struct Manifest: Decodable {
            struct BBox: Decodable {
                let min_lat: Double
                let max_lat: Double
                let min_lon: Double
                let max_lon: Double
            }
            let bbox: BBox?
        }
        let manifestURL = packDirectory.appendingPathComponent("manifest.json")
        guard let data = try? Data(contentsOf: manifestURL),
              let manifest = try? JSONDecoder().decode(Manifest.self, from: data),
              let bbox = manifest.bbox else {
            return nil
        }
        return RedactedGeoPoint(
            latDeg: (bbox.min_lat + bbox.max_lat) / 2.0,
            lonDeg: (bbox.min_lon + bbox.max_lon) / 2.0
        )
    }
}
