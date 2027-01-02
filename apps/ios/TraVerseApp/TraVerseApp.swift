#if DEBUG
import AVFoundation
import CoreMedia
#endif
import Combine
import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import TraVerseStorage
#if canImport(UIKit)
import UIKit
#endif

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
                TraVerseRootView(store: store, handlesOpenURL: false)
                    .modifier(AtlasViewportStatusModifier(camera: controller.atlasCamera))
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
        .onOpenURL { url in
            controller.handleIncomingURL(url)
        }
    }
}

private struct AtlasViewportStatusModifier: ViewModifier {
    @ObservedObject var camera: AtlasCameraProjection

    func body(content: Content) -> some View {
        let status = camera.viewContext.map {
            AtlasViewportStatus(title: $0.displayName ?? "Обзор мира", fraction: $0.fraction?.doubleValue)
        }
        content.environment(\.atlasViewportStatus, status)
    }
}

@MainActor
private final class AtlasCameraProjection: ObservableObject {
    @Published private(set) var viewContext: IosAtlasViewContext?
    private var resolver = IosAtlasCamera()
    private var viewport: LiveMapLibreViewportProvider.AtlasViewport?
    private var packs: [IosAtlasPack] = []
    private var globalUnlocked: KotlinInt?

    func move(to sample: LiveMapLibreViewportProvider.AtlasViewport?) {
        viewport = sample
        guard sample != nil else {
            resolver = IosAtlasCamera()
            if viewContext != nil { viewContext = nil }
            return
        }
        project()
    }

    func replaceInputs(_ packs: [IosAtlasPack], global: Int?) {
        self.packs = packs
        globalUnlocked = global.flatMap { Int32(exactly: $0) }.map { KotlinInt(int: $0) }
        project()
    }

    private func project() {
        guard let viewport else { return }
        guard viewport.isCurrent() else {
            move(to: nil)
            return
        }
        viewContext = resolver.resolve(
            latitude: viewport.center.latDeg, longitude: viewport.center.lonDeg, zoom: viewport.zoom,
            packs: packs, globalUnlocked: globalUnlocked
        )
    }
}

@MainActor
private final class TraVerseAppController: ObservableObject {
    private static let onboardingCompletedKey = "traverse.onboarding.completed.v1"
    private static let riderIdKey = "traverse.local.rider_id.v1"
    private static let manuallySelectedPackIdKey = "traverse.region_pack.manually_selected_id.v1"
    // B2: Never default to legacy "ru-mow-moscow-center" — use active installed pack or preferred full pack only when none installed.
    private static let defaultPackId = RegionPackCatalogSelector.preferredFullMoscowPackId

    @Published private(set) var store: TraVerseUiStore?
    @Published private(set) var startupError: String?

    private var started = false
    private let deepLinkBuffer = ColdStartDeepLinkBuffer()
    private var autoDownloadTriggered = false
    private var autoUpgradePolicy = RegionPackAutoUpgradePolicy()
    private var routeCancellable: AnyCancellable?
    private var activePackTotalBytes: Int64?
    private var activePackTotalHexCount: Int?
    private struct PackMount {
        let directory: URL
        let center: RedactedGeoPoint
        let bbox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)?
        let title: String
    }
    private var pendingMount: PackMount?
    private var activePackDirectory: URL?
    private var manuallySelectedPackId: String?
    private var activePackBBox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)?
    private var activePackCenter: RedactedGeoPoint?
    private var activePackDisplayName: String = "Region Pack"
    private var lastQuestOriginUserLocation: RedactedGeoPoint?
    private var questVariantIndex: Int = 0
    private var questGeneration: UInt64 = 0
    private var appGraph: TraVerseAppGraph?
    private var runtimeBridge: TraVerseLiveRuntimeBridge?
    let atlasCamera = AtlasCameraProjection()
    private var cameraStatsGeneration: UInt64 = 0
    private var cameraUnlocked: Set<UInt64>?
    private var mapProvider: LiveMapLibreViewportProvider?
    private var worldTileRouterCoordinator: IosWorldTileRouterCoordinator?
    private var catalogClient: RegionPackCatalogClient?
    private var regionPackDownloadAdapter: LiveRegionPackDownloadAdapter?
    private var storagePaths: TraVerseStoragePaths?
    private var atlasStorage: LiveAtlasRideStorage?
    private var demProvider: RegionPackDemProvider?
    private var healthKitWriteBackAdapter: IosHealthKitWriteBackAdapter?
    private var protectedDataObserver: NSObjectProtocol?
    private var catalogEntries: [RegionPackCatalogEntry] = []

    init() {
        IosWorldTileMapLibreBootstrap.install()
    }

    deinit {
        worldTileRouterCoordinator?.close()
        if let protectedDataObserver {
            NotificationCenter.default.removeObserver(protectedDataObserver)
        }
    }

    func startIfNeeded() async {
        guard !started else { return }
        started = true

        do {
            try await bootstrap()
        } catch {
            startupError = "Не удалось инициализировать локальное ядро TraVerse. Перезапустите приложение."
        }
    }

    func handleIncomingURL(_ url: URL) {
        deepLinkBuffer.receive(url, store: store)
    }

    func handleRouteTransition(_ route: TraVerseScreenRoute) {
        switch route {
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            UserDefaults.standard.set(true, forKey: Self.onboardingCompletedKey)
            mapProvider?.updateMaskedPrivacyZones(runtimeBridge?.activePrivacyZones() ?? [])
        case .onboardingRegionPack:
            guard !autoDownloadTriggered,
                  mapProvider?.hasInstalledPack == false,
                  let store,
                  !store.isRegionPackDownloading else { return }
            autoDownloadTriggered = true
            Task { @MainActor in
                await store.retryRegionPackDownload()
            }
        case .postRideShareCard:
            mapProvider?.updateMaskedPrivacyZones(runtimeBridge?.activePrivacyZones() ?? [])
        default:
            break
        }
    }

    private func bootstrap() async throws {
        // INVARIANT: Purge any stale ephemeral share PNG/MP4 files left in Caches/TraVerseShareTemp/ after a prior crash or termination.
        TraVerseShareTempStorage.purgeAll()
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
        self.demProvider = demProvider
        // INVARIANT: retain demProvider strongly across app lifetime (RegionPackDemProvider.elevationProvider captures weak self).
        let retainedElevationProvider: NativeElevationProvider = { lat, lon in
            demProvider.elevationMeters(latitude: lat, longitude: lon)
        }

        let walRecorder = LiveWalRideRecorder(
            walDirectoryURL: paths.walDirectoryURL,
            nativeCore: nativeCore,
            demProvider: demProvider
        )

        let installedDirs = LiveMapLibreViewportProvider.installedPackDirectories(in: paths.regionPacksDirectoryURL)
        #if DEBUG
        let qaPackIdOverride: String? = {
            let args = ProcessInfo.processInfo.arguments
            guard let idx = args.firstIndex(of: "--qa-pack"), idx + 1 < args.count else { return nil }
            let candidate = args[idx + 1]
            return RegionPackPathValidator.isValidPackID(candidate) ? candidate : nil
        }()
        #else
        let qaPackIdOverride: String? = nil
        #endif
        let persistedManualPackId = qaPackIdOverride ?? UserDefaults.standard.string(forKey: Self.manuallySelectedPackIdKey)
            .flatMap { RegionPackPathValidator.isValidPackID($0) ? $0 : nil }
        let installedPack = RegionPackCatalogSelector.resolveInitialInstalledPackDirectory(
            installedDirectories: installedDirs,
            manuallySelectedPackId: persistedManualPackId,
            fallbackFirst: LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: paths.regionPacksDirectoryURL)
        )
        if let persistedManualPackId, installedDirs.contains(where: { $0.lastPathComponent == persistedManualPackId }) {
            self.manuallySelectedPackId = persistedManualPackId
        } else if persistedManualPackId != nil, qaPackIdOverride == nil {
            UserDefaults.standard.removeObject(forKey: Self.manuallySelectedPackIdKey)
            self.manuallySelectedPackId = nil
        }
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
        provider.onReadPostcardPrivacyZones = { [weak storage] in
            guard let storage else { throw CocoaError(.fileReadUnknown) }
            return try storage.activePrivacyZonesSync()
        }
        provider.onAtlasViewport = { [weak atlasCamera] in atlasCamera?.move(to: $0) }
        provider.attachDemProvider(demProvider)
        provider.attachNativeCore(nativeCore)
        let worldRouterSession = try? nativeCore.makeWorldTileRouter(maxOpenFiles: 16)
        let worldRouterCoordinator = IosWorldTileRouterCoordinator(
            regionPacksRoot: paths.regionPacksDirectoryURL,
            session: worldRouterSession
        )
        self.worldTileRouterCoordinator = worldRouterCoordinator
        provider.attachWorldTileRouter(worldRouterCoordinator)

        let riderID = Self.loadOrCreateLocalRiderID()
        let bridge = TraVerseLiveRuntimeBridge(
            persistence: storage,
            riderID: riderID,
            nativeCore: nativeCore,
            walRecorder: walRecorder,
            demProvider: demProvider,
            elevationProvider: retainedElevationProvider,
            billingAdapter: billingAdapter,
            installedPackDirectory: installedPack,
            regionPacksRoot: paths.regionPacksDirectoryURL
        )
        #if canImport(HealthKit) && os(iOS)
        let writeBackAdapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: paths.healthKitDirectoryURL,
            writer: LiveHealthKitCyclingWorkoutWriter(),
            authorizationChecker: LiveHealthKitWriteAuthorizationChecker(),
            userDefaults: .standard
        )
        #else
        let writeBackAdapter = IosHealthKitWriteBackAdapter(
            healthKitDirectoryURL: paths.healthKitDirectoryURL,
            writer: UnavailableCyclingWorkoutWriter(),
            authorizationChecker: UnavailableHealthKitWriteAuthorizationChecker(),
            userDefaults: .standard
        )
        #endif
        self.healthKitWriteBackAdapter = writeBackAdapter
        bridge.attachHealthKitWriteBack(writeBackAdapter)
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
            bikeIdForNewRide: { [weak bridge] in bridge?.selectedBikeIdSnapshot() },
            onAcceptedFix: { [weak bridge] point in
                bridge?.recordLiveFix(point)
            },
            onAuthorizationChange: { [weak bridge] status, accuracy in
                bridge?.notifyAuthorizationChanged(status, accuracy: accuracy)
            },
            onUserLocationUpdate: { [weak bridge] location in
                bridge?.notifyUserLocationUpdated(location)
            },
            onHeadingUpdate: { [weak bridge] heading in
                bridge?.notifyHeadingUpdated(heading)
            },
            onLocationTelemetryUpdate: { [weak bridge] telemetry in
                bridge?.notifyLocationTelemetryUpdated(telemetry)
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
            progress: { [weak self] fraction in
                Task { @MainActor in
                    guard let store = weakStore else { return }
                    let hasInstalled = self?.mapProvider?.hasInstalledPack == true
                    store.atlasMap.activeDownloadProgress = RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(
                        reportedProgress: fraction,
                        hasInstalledPack: hasInstalled
                    )
                }
            },
            byteProgress: { [weak self] downloadedBytes, totalBytes in
                Task { @MainActor in
                    guard let store = weakStore, self?.mapProvider?.hasInstalledPack == false else { return }
                    if totalBytes > 0 {
                        self?.activePackTotalBytes = totalBytes
                        store.activePackTotalBytes = totalBytes
                        store.atlasMap.activePackSizeLabel = Self.formatMegabytes(totalBytes)
                    }
                    store.activePackDownloadedBytes = downloadedBytes
                }
            }
        )
        // INVARIANT: Single LiveRegionPackDownloadAdapter actor serializes onboarding, background auto-upgrade, and Region Pack Manager on regionPacksDirectoryURL (shared jobs[] & 150 MiB WAL budget).
        self.regionPackDownloadAdapter = downloadAdapter

        // INVARIANT: ADR-004 §2.3 — persist Free home-pack cooldown and monotonic high-water clock in device-only iOS Keychain so reinstall cannot bypass quotas.
        let keychainQuotaStore = IosKeychainQuotaStore()
        let uiStore = TraVerseUiStore(
            liveGraph: graph,
            riderID: riderID,
            initialRoute: initialRoute,
            quotaStore: keychainQuotaStore,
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
            },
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
        weakStore = uiStore
        bridge.attach(store: uiStore)
        uiStore.attachVoiceAnnouncer(IosOfflineVoiceAnnouncer())
        let liveActivityController = IosRideLiveActivityController(client: SystemRideLiveActivityClient())
        uiStore.attachLiveActivityController(liveActivityController)
        liveActivityController.reconcileOnLaunch(isRideActive: uiStore.activeRide.isRideActive)
        uiStore.attachHealthKitWriteBack(writeBackAdapter)
        #if canImport(UIKit)
        if let existingObserver = protectedDataObserver {
            NotificationCenter.default.removeObserver(existingObserver)
        }
        protectedDataObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.protectedDataDidBecomeAvailableNotification,
            object: nil,
            queue: nil
        ) { [weak writeBackAdapter] _ in
            guard let writeBackAdapter else { return }
            Task(priority: .utility) {
                _ = await writeBackAdapter.flushPendingWriteBacks()
            }
        }
        #endif
        Task(priority: .utility) { [weak writeBackAdapter] in
            _ = await writeBackAdapter?.flushPendingWriteBacks()
        }
        uiStore.onRefreshTerritoryStats = { [weak self] in
            await self?.recalculateTerritoryStats()
        }
        uiStore.onRefreshDatabaseSummary = { [weak self] in
            await self?.refreshDatabaseSummary()
        }
        uiStore.onRegenerateQuest = { [weak self] in
            await self?.regenerateQuest()
        }
        uiStore.onUserLocationUpdated = { [weak self] location in
            self?.handleUserLocationUpdate(location)
        }
        uiStore.onManagedReleaseInstalled = { [weak self] entry in
            guard let self, self.activePackDirectory?.lastPathComponent == entry.packId else { return }
            self.catalogEntries.removeAll { $0.packId == entry.packId }
            self.catalogEntries.append(entry)
            await self.handleRegionPackInstalled(packKey: entry.packId)
        }
        uiStore.onDownloadManagedRegionPack = { [weak self] packId, onProgress in
            try await self?.downloadManagedRegionPack(packId: packId, onProgress: onProgress) ?? false
        }
        uiStore.onCancelManagedRegionPackDownload = { [weak self] packId in
            Task { [weak self] in
                await self?.regionPackDownloadAdapter?.cancelDownload(packName: packId, cleanupPartial: true)
            }
        }
        uiStore.onActivateManagedRegionPack = { [weak self] packId in
            await self?.activateManagedRegionPack(packId: packId) ?? false
        }
        uiStore.onDeleteManagedRegionPack = { [weak self] packId in
            await self?.deleteManagedRegionPack(packId: packId) ?? false
        }
        uiStore.onResolveH3Cell = { [weak nativeCore] point in
            try? nativeCore?.latLngToCell(lat: point.latDeg, lon: point.lonDeg, resolution: 10)
        }
        uiStore.onResolveH3Center = { [weak nativeCore] cell in
            guard let pair = try? nativeCore?.cellToLatLng(cell) else { return nil }
            return RedactedGeoPoint(latDeg: pair.lat, lonDeg: pair.lon)
        }
        uiStore.onResolveElevationMeters = retainedElevationProvider
        uiStore.onResolveElevationMetersBatch = { points in
            demProvider.elevationMetersBatch(points: points)
        }
        uiStore.onActivePackBBox = { [weak self] in
            guard let bbox = self?.activePackBBox else { return nil }
            return RegionPackCatalogBBox(
                minLon: bbox.minLon,
                minLat: bbox.minLat,
                maxLon: bbox.maxLon,
                maxLat: bbox.maxLat
            )
        }
        uiStore.onUnlockedHexIds = { [weak bridge] in
            Set(bridge?.allUnlockedCellIDs() ?? [])
        }
        uiStore.onShareableUnlockedHexIds = { [weak bridge] in
            Set(bridge?.shareableUnlockedCellIDs() ?? [])
        }
        uiStore.onReadVerifiedPostcardAtlasCoverage = { [weak self, weak demProvider, weak storage] packId in
            guard let directory = self?.activePackDirectory, directory.lastPathComponent == packId,
                  let expectedCount = Self.manifestHexCount(at: directory), expectedCount > 0,
                  let index = demProvider?.rideableHexSnapshot(packId: packId), index.count == expectedCount,
                  let storage, let zones = try? storage.activePrivacyZonesSync(), zones.isEmpty,
                  let unlocked = try? storage.verifiedPostcardUnlockedCellIDsSync() else { return nil }
            let opened = Set(unlocked).reduce(into: 0) { count, cellId in
                if index.containsCell(cellId) { count += 1 }
            }
            return (opened, expectedCount)
        }
        uiStore.onResolveH3Neighbors = { [weak nativeCore] cell in
            (try? nativeCore?.gridDiskK1(cell)) ?? [cell]
        }
        uiStore.onActivePrivacyZones = { [weak bridge] in
            bridge?.persistedZonesSnapshot() ?? []
        }
        uiStore.onCompletedQuestsCount = { [weak bridge] in
            bridge?.completedQuestsCount() ?? 0
        }
        uiStore.onCountHexesInPack = { [weak demProvider] packId, shareableIds in
            demProvider?.countUnlockedHexesInPack(packId: packId, unlockedHexIds: shareableIds)
        }
        uiStore.onInstalledRegionPacks = { [weak self] in
            self?.installedRegionPackDescriptorsSnapshot() ?? []
        }
        uiStore.onComputeManualRoute = { [weak self] waypoints, selectedHexes, returnToOrigin, profile in
            await self?.computeManualRoute(
                waypoints: waypoints,
                selectedHexes: selectedHexes,
                returnToOrigin: returnToOrigin,
                profile: profile
            )
        }
        uiStore.onComputeExactWaypointRoute = { [weak self] waypoints, riderOrigin, returnToOrigin, profile, preferences in
            await self?.computeExactWaypointRoute(
                waypoints: waypoints,
                riderOrigin: riderOrigin,
                returnToOrigin: returnToOrigin,
                profile: profile,
                preferences: preferences
            )
        }
        uiStore.onComputeSmartFogLoop = { [weak self] preset, strategy, variantIndex, profile, preferences in
            await self?.computeSmartFogLoop(
                preset: preset,
                strategy: strategy,
                variantIndex: variantIndex,
                profile: profile,
                preferences: preferences
            )
        }
        uiStore.onRestoreAutoQuest = { [weak self] in
            guard let self, let currentStore = self.store else { return }
            await self.computeAndApplyQuest(for: currentStore, variantIndex: self.questVariantIndex, updatePackMount: false)
        }
        uiStore.onLoadRideSummaries = { [weak bridge] in
            guard let bridge else { return [] }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.allRideSummaries()
            }.value
        }
        uiStore.onLoadRideDetail = { [weak bridge] rideId in
            guard let bridge else { return nil }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.rideDetail(rideId: rideId)
            }.value
        }
        uiStore.onUpdateRideMetadata = { [weak bridge] rideId, title, bikeId in
            guard let bridge else { return false }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.updateRideMetadata(rideId: rideId, title: title, bikeId: bikeId)
            }.value
        }
        uiStore.onDeleteRide = { [weak bridge] rideId in
            guard let bridge else { return false }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.deleteRide(rideId: rideId)
            }.value
        }
        uiStore.onLoadShareSafeHexUnlockTimeline = { [weak bridge] in
            guard let bridge else { return [] }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.shareSafeHexUnlockTimeline()
            }.value
        }
        uiStore.onLoadPersonalHexUnlockTimeline = { [weak bridge] in
            guard let bridge else { return [] }
            return try await Task.detached(priority: .userInitiated) {
                try bridge.personalHexUnlockTimeline()
            }.value
        }
        uiStore.onDeletePrivacyZone = { [weak bridge] zoneId in
            bridge?.deletePrivacyZone(zoneId: zoneId) ?? false
        }
        uiStore.onEnsureGazetteerReady = { [weak bridge] in
            guard let bridge else { return false }
            return await Task.detached(priority: .utility) {
                let sources = bridge.ensureMultiPackGazetteerSources()
                return sources.contains { !$0.entries.isEmpty }
            }.value
        }
        uiStore.onLoadGazetteerMacroEntries = { [weak bridge] in
            guard let bridge else { return [] }
            return bridge.multiPackGazetteerMacroEntries()
        }
        uiStore.onSearchOfflineGazetteer = { [weak bridge, weak nativeCore, weak uiStore] query, cameraCenter in
            guard let bridge else { return [] }
            if uiStore?.isReplayingOfflineSearchAfterWarmup != true {
                bridge.scheduleBackgroundGazetteerRefreshIfNeeded { [weak uiStore] ready in
                    Task { @MainActor in
                        uiStore?.handleGazetteerWarmupCompleted(isReady: ready)
                    }
                }
            }
            let unlocked = Set(bridge.allUnlockedCellIDs())
            return bridge.searchMultiPackGazetteer(
                query: query,
                cameraCenter: cameraCenter,
                allowSynchronousWarmup: false,
                exploredResolver: { coord in
                    guard let cell = try? nativeCore?.latLngToCell(lat: coord.latDeg, lon: coord.lonDeg, resolution: 10) else {
                        return nil
                    }
                    return unlocked.contains(cell)
                }
            )
        }
        uiStore.onSaveSavedRoute = { [weak bridge] record, originSource in
            try bridge?.saveSavedRoute(record, originSource: originSource)
        }
        uiStore.onListSavedRoutes = { [weak bridge] packId in
            (try? bridge?.listSavedRoutes(regionPackId: packId)) ?? []
        }
        uiStore.onSetSavedRouteFavorite = { [weak bridge] id, isFav in
            (try? bridge?.setSavedRouteFavorite(id: id, isFavorite: isFav)) ?? false
        }
        uiStore.onTouchSavedRouteUsed = { [weak bridge] id in
            (try? bridge?.touchSavedRouteUsed(id: id)) ?? false
        }
        uiStore.onRenameSavedRoute = { [weak bridge] id, title in
            (try? bridge?.renameSavedRoute(id: id, title: title)) ?? false
        }
        uiStore.onDeleteSavedRoute = { [weak bridge] id in
            (try? bridge?.deleteSavedRoute(id: id)) ?? false
        }
        uiStore.onApplyExternalPlannedRoute = { [weak bridge] points, waypoints, maneuvers, prefs in
            bridge?.applyExternalPlannedRoute(
                points: points,
                waypoints: waypoints,
                odinManeuvers: maneuvers,
                preferences: prefs
            )
        }
        uiStore.onPlannedRouteManeuvers = { [weak bridge] in
            bridge?.plannedRouteManeuvers() ?? []
        }
        uiStore.onLoadRideSilhouettes = { [weak bridge] in
            guard let bridge else { return [:] }
            return try await Task.detached(priority: .utility) {
                try bridge.loadRideSilhouettes()
            }.value
        }
        uiStore.onSetAutoPauseEnabled = { [weak bridge] enabled in
            bridge?.setAutoPauseEnabled(enabled)
        }
        bridge.setAutoPauseEnabled(uiStore.activeRide.isAutoPauseEnabled)
        uiStore.onSelectActiveGarageBike = { [weak bridge] bikeId in
            bridge?.setSelectedBikeId(bikeId)
        }
        uiStore.onLoadSmartGarageForBike = { [weak bridge] bikeId in
            bridge?.loadSmartGarageData(forBikeId: bikeId) ?? ([], [], [], 0.0)
        }
        uiStore.onAddCustomMaintenanceComponent = { [weak bridge] bikeId, preset, title, intervalKm, intervalDays, usedKm, elapsedDays, notes in
            bridge?.addCustomMaintenanceComponent(
                bikeId: bikeId,
                preset: preset,
                title: title,
                intervalKm: intervalKm,
                intervalDays: intervalDays,
                alreadyUsedKm: usedKm,
                alreadyElapsedDays: elapsedDays,
                notes: notes
            ) ?? false
        }
        uiStore.onRecordComponentServiced = { [weak bridge] bikeId, scheduleId, notes in
            bridge?.recordComponentServiced(bikeId: bikeId, scheduleId: scheduleId, notes: notes)
        }
        uiStore.onUndoMaintenanceService = { [weak bridge] undoState in
            bridge?.undoMaintenanceService(undoState) ?? false
        }
        uiStore.onDeleteMaintenanceComponent = { [weak bridge] scheduleId in
            bridge?.deleteMaintenanceComponent(scheduleId: scheduleId) ?? false
        }
        uiStore.onUpdateMaintenanceHistoryNote = { [weak bridge] entryId, notes in
            bridge?.updateMaintenanceHistoryNote(entryId: entryId, notes: notes) ?? false
        }
        uiStore.onDeleteMaintenanceHistoryEntry = { [weak bridge] entryId in
            bridge?.deleteMaintenanceHistoryEntry(entryId: entryId) ?? false
        }
        uiStore.onStampMaintenanceAlertCycleTokens = { [weak bridge] tokens in
            bridge?.stampMaintenanceAlertCycleTokens(tokens)
        }
        syncRegionPackManagerState(for: uiStore)

        let restoredPersistedZones = bridge.persistedZonesSnapshot()
        let restoredZones = restoredPersistedZones.map { $0.toNativeCircle() }
        let restoredHexCount = bridge.allUnlockedCellIDs().count
        provider.updateMaskedPrivacyZones(restoredZones)
        uiStore.atlasMap.hasOfflineDownloadInterruption = false
        uiStore.atlasMap.activeDownloadProgress = installedPack == nil ? 0.0 : 1.0
        uiStore.atlasMap.unlockedHexCount = restoredHexCount
        uiStore.atlasMap.unlockedPercent = 0
        uiStore.atlasMap.privacyZoneMasked = !restoredZones.isEmpty
        uiStore.privacyZone.activeZoneCount = restoredZones.count
        uiStore.privacyZone.isExistingZoneCenterLocked = !restoredZones.isEmpty
        if let firstZone = restoredPersistedZones.first {
            uiStore.privacyZone.editingZoneId = firstZone.id
            uiStore.privacyZone.zoneName = firstZone.name
            uiStore.privacyZone.radiusMeters = max(
                PrivacyZoneUiSnapshot.minHomeRadiusMeters,
                min(Int(firstZone.radiusMeters.rounded()), PrivacyZoneUiSnapshot.maxRadiusMeters)
            )
            uiStore.privacyZone.selectedCenter = RedactedGeoPoint(
                latDeg: firstZone.centerLatDeg,
                lonDeg: firstZone.centerLonDeg
            )
        }
        uiStore.postRide.activePrivacyZoneCount = restoredZones.count
        uiStore.postRide.privacyZoneRadiusMeters = restoredPersistedZones.map { Int($0.radiusMeters.rounded()) }.max()
        let initialDisplayPackId = installedPack?.lastPathComponent ?? Self.defaultPackId
        let initialLocalizedPackName = RegionPackDisplayNameResolver.localizedName(packId: initialDisplayPackId)
        uiStore.atlasMap.activePackName = initialLocalizedPackName
        if installedPack == nil {
            uiStore.atlasMap.activePackSizeLabel = "—"
            uiStore.atlasMap.locationTitle = initialLocalizedPackName
        }

        uiStore.onOnboardingRidingStyleChanged = { [weak bridge] profile in
            bridge?.updateFallbackRidingStyle(profile)
        }
        bridge.updateFallbackRidingStyle(uiStore.selectedOnboardingRidingStyle)
        uiStore.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        bridge.setSelectedBikeId(uiStore.bikeGarage.selectedBikeId)
        await refreshDatabaseSummary(for: uiStore)

        if let installedPack {
            let cached = try? await catalog.loadCachedCatalog()
            let entry = cached?.packs.first { $0.packId == installedPack.lastPathComponent }
            await applyInstalledPack(at: installedPack, to: uiStore, catalogEntry: nil, cachedTitleEntry: entry)
        }
        uiStore.refreshTerritoryDashboard()
        uiStore.refreshRideHistory()

        if let recovered = try? await walRecorder.recoverPendingRides(into: bridge).last {
            bridge.applyRecoveredRideSummary(recovered, to: uiStore)
            await refreshDatabaseSummary(for: uiStore)
        }

        self.store = uiStore
        deepLinkBuffer.flushIfNeeded(into: uiStore)
        routeCancellable = uiStore.$currentRoute
            .removeDuplicates()
            .sink { [weak self] route in
                self?.handleRouteTransition(route)
            }

        if initialRoute.flow == .atlasMap {
            uiStore.requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        }

        #if DEBUG
        applyDebugLaunchOverridesIfNeeded(to: uiStore)
        #endif

        Task { @MainActor [weak self] in
            await self?.refreshCatalogMetadata()
        }
    }

    #if DEBUG
    private func applyDebugLaunchOverridesIfNeeded(to store: TraVerseUiStore) {
        let args = ProcessInfo.processInfo.arguments
        if let presetIdx = args.firstIndex(of: "--qa-preset"), presetIdx + 1 < args.count {
            switch args[presetIdx + 1].lowercased() {
            case "alabaster", "cube": store.setVisualThemeSelection(.alabaster)
            case "alpine", "horizon": store.setVisualThemeSelection(.alpine)
            case "obsidian", "vice": store.setVisualThemeSelection(.obsidian)
            case "auto": store.setVisualThemeSelection(.auto)
            default: break
            }
        } else if args.contains("--qa-theme-dark") {
            store.setThemePreference(.dark)
        } else if args.contains("--qa-theme-light") {
            store.setThemePreference(.light)
        }
        if args.contains("--qa-seed-pr6"), let bridge = runtimeBridge, let nativeCore = appGraph?.nativeCore {
            seedDebugPr6FixtureIfNeeded(store: store, bridge: bridge, nativeCore: nativeCore)
        }
        var seededPr6bRideIds: (gpsRideId: String, hkRideId: String)?
        if args.contains("--qa-seed-pr6b"), let bridge = runtimeBridge, let nativeCore = appGraph?.nativeCore {
            seededPr6bRideIds = seedDebugPr6bFixtureIfNeeded(store: store, bridge: bridge, nativeCore: nativeCore)
        }
        var seededHkOnlyRideId: String?
        if args.contains("--qa-seed-hk-export"), let bridge = runtimeBridge, let nativeCore = appGraph?.nativeCore {
            seededHkOnlyRideId = seedDebugHkExportFixtureIfNeeded(store: store, bridge: bridge, nativeCore: nativeCore)
        }
        if let routeIdx = args.firstIndex(of: "--qa-route"), routeIdx + 1 < args.count {
            let rawRoute = args[routeIdx + 1]
            switch rawRoute {
            case "onboarding":
                store.navigate(to: .onboardingWelcome)
            case "onboarding-step2":
                store.navigate(to: .onboardingRegionPack)
            case "map":
                store.navigate(to: store.preferredAtlasRoute)
            case "route-builder":
                store.navigate(to: store.preferredAtlasRoute)
                mapProvider?.debugInitialZoomLevel = 13.5
                store.setManualRouteBuilderActive(true)
                store.atlasMap.isRouteBuilderElevationExpanded = true
                store.atlasMap.reliefElevationSamplesMeters = [128, 134, 146, 152, 141, 138, 164, 172, 158, 144, 139, 148]
                store.atlasMap.reliefElevationGainText = "+142 м"
                store.atlasMap.reliefPeakLabel = "172 м"
                let sampleCoords: [RedactedGeoPoint] = [
                    RedactedGeoPoint(latDeg: 55.7438, lonDeg: 37.6056),
                    RedactedGeoPoint(latDeg: 55.7494, lonDeg: 37.6242),
                    RedactedGeoPoint(latDeg: 55.7436, lonDeg: 37.6432),
                ]
                for pt in sampleCoords {
                    store.handleExactRouteMapTap(at: pt)
                }
                store.scrubElevationProfile(fraction: 0.62)
            case "saved-routes":
                store.navigate(to: store.preferredAtlasRoute)
                store.selectActiveSheetTab(.savedRoutes)
                if store.atlasMap.savedRoutes.isEmpty {
                    let samplePts = [
                        RedactedGeoPoint(latDeg: 55.7510, lonDeg: 37.6100),
                        RedactedGeoPoint(latDeg: 55.7590, lonDeg: 37.6240),
                        RedactedGeoPoint(latDeg: 55.7540, lonDeg: 37.6380),
                    ]
                    if let r1 = try? SavedRouteRecord(
                        title: "Набережные Москвы · Вечерний круг",
                        regionPackId: store.regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId,
                        encodedPolyline6: Polyline6Codec.encode(samplePts),
                        waypointsJson: SavedRouteRecord.encodeWaypointsJson([samplePts[0], samplePts[2]]),
                        distanceMeters: 22_400,
                        elevationGainMeters: 165,
                        estimatedMinutes: 68,
                        bikeProfile: "GRAVEL",
                        roadPreference: "BIKE_PATHS_QUIET",
                        routeOptimization: "MORE_FOG",
                        isLoop: true,
                        isFavorite: true,
                        sourceKind: SavedRouteRecord.sourceSmartLoop
                    ), let r2 = try? SavedRouteRecord(
                        title: "Лосиный остров · GPX трек",
                        regionPackId: store.regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId,
                        encodedPolyline6: Polyline6Codec.encode(samplePts),
                        waypointsJson: SavedRouteRecord.encodeWaypointsJson([samplePts[0], samplePts[2]]),
                        distanceMeters: 31_800,
                        elevationGainMeters: 210,
                        estimatedMinutes: 94,
                        bikeProfile: "GRAVEL",
                        roadPreference: "MIXED_TRAILS",
                        routeOptimization: "FASTEST",
                        isLoop: false,
                        isFavorite: false,
                        sourceKind: SavedRouteRecord.sourceGpxImport
                    ) {
                        try? runtimeBridge?.saveSavedRoute(r1, originSource: "NATIVE_GPS")
                        try? runtimeBridge?.saveSavedRoute(r2, originSource: SavedRouteRecord.sourceGpxImport)
                        store.refreshSavedRoutes()
                    }
                }
            case "offline-search":
                store.navigate(to: store.preferredAtlasRoute)
                store.atlasMap.offlineSearchQuery = "Воробь"
                let demoEntries: [GazetteerEntry] = [
                    GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.7102, lonDeg: 37.5430), nameRu: "Воробьёвы горы"),
                    GazetteerEntry(kind: .water, coordinate: RedactedGeoPoint(latDeg: 55.7128, lonDeg: 37.5472), nameRu: "Воробьёвская набережная"),
                    GazetteerEntry(kind: .street, coordinate: RedactedGeoPoint(latDeg: 55.7215, lonDeg: 37.5378), nameRu: "Воробьёвское шоссе, 2"),
                    GazetteerEntry(kind: .placeDistrict, coordinate: RedactedGeoPoint(latDeg: 55.7109, lonDeg: 37.5774), nameRu: "Смотровая площадка РАН"),
                    GazetteerEntry(kind: .park, coordinate: RedactedGeoPoint(latDeg: 55.7165, lonDeg: 37.5882), nameRu: "Нескучный сад"),
                ]
                let engine = OfflineGazetteerSearchEngine(entries: demoEntries)
                let results = engine.search(
                    query: "Воробь",
                    cameraCenter: RedactedGeoPoint(latDeg: 55.7410, lonDeg: 37.5860),
                    exploredResolver: { pt in pt.lonDeg > 37.545 }
                )
                store.atlasMap.offlineSearchResults = results
            case "hud":
                let hudRoutePts: [RedactedGeoPoint] = [
                    RedactedGeoPoint(latDeg: 55.7558, lonDeg: 37.6173),
                    RedactedGeoPoint(latDeg: 55.7570, lonDeg: 37.6173),
                    RedactedGeoPoint(latDeg: 55.7570, lonDeg: 37.6190),
                    RedactedGeoPoint(latDeg: 55.7580, lonDeg: 37.6190),
                ]
                let hudOdin: [NativeOdinManeuver] = [
                    NativeOdinManeuver(
                        type: .right,
                        beginShapeIndex: 1,
                        endShapeIndex: 2,
                        roundaboutExitCount: 0,
                        lengthMeters: 133,
                        timeSeconds: 20,
                        streetName: "улица Охотный Ряд",
                        instruction: "Направо · улица Охотный Ряд"
                    ),
                    NativeOdinManeuver(
                        type: .left,
                        beginShapeIndex: 2,
                        endShapeIndex: 3,
                        roundaboutExitCount: 0,
                        lengthMeters: 111,
                        timeSeconds: 18,
                        streetName: "Большая Дмитровка",
                        instruction: "Налево · Большая Дмитровка"
                    ),
                ]
                store.setActiveQuestRoute(hudRoutePts, totalDistanceMeters: 18_400, odinManeuvers: hudOdin)
                let liveHudCells: [FogCellInput] = hudRoutePts.enumerated().map { idx, pt in
                    FogCellInput(cellId: UInt64(9_000 + idx), parentBucketId: 1, centerLat: pt.latDeg, centerLon: pt.lonDeg)
                }
                let activeRiderPos = hudRoutePts[2]
                mapProvider?.updateLiveRideOverlay(sessionCells: liveHudCells, liveTrack: Array(hudRoutePts.prefix(3)))
                mapProvider?.updateUserLocation(activeRiderPos)
                store.atlasMap.locationAuthorization = .authorizedAlways
                store.atlasMap.cameraBearingDeg = 0.0
                store.activeRide = ActiveRideHudUiSnapshot(
                    phase: .recording,
                    elapsedFormatted: "42:18",
                    distanceKmFormatted: "18.6",
                    avgSpeedKmhFormatted: "26.1",
                    liveSpeedKmhFormatted: "28.4",
                    newHexesFormatted: "14",
                    toQuestGoalKmFormatted: "6.2",
                    progressFraction: 0.72,
                    targetDurationLabel: "60 мин",
                    maneuverDistanceText: "120 м",
                    maneuverInstructionText: "Направо на ул. Сретенка",
                    maneuverIcon: .turnRight,
                    isScreenLocked: false,
                    isVoiceGuidanceEnabled: true,
                    isGpsSignalLost: false,
                    currentGradePercent: 5.4,
                    climbRemainingMeters: 340,
                    hasActivePlannedRoute: true,
                    roundaboutExitCount: 0,
                    thenManeuverText: "Затем налево · 340 м",
                    thenManeuverIcon: .turnLeft,
                    isRerouting: false,
                    isAutoPaused: false,
                    isAutoPauseEnabled: true,
                    elevationGainMeters: 165.0
                )
                let isObsidian = store.visualThemeSelection == .obsidian
                store.navigate(to: isObsidian ? .rideHudActiveNight : .rideHudActiveSunlight)
            case "post-ride":
                store.activeRide.avgSpeedKmhFormatted = "20.5"
                store.postRide = PostRideSummaryUiSnapshot(
                    acceptedDistanceKm: "24.6",
                    acceptedHexCount: 38,
                    quarantinedSegmentCount: 0,
                    canOverrideDescent: false,
                    integrity: .clean,
                    isSocialShareEligible: true,
                    activePrivacyZoneCount: 1,
                    districtSummaryTitle: "Москва · Открыто 19,2%",
                    postcardHeroHexes: 38,
                    privacyZoneName: "Дом",
                    privacyZoneRadiusMeters: 500,
                    rideTitle: "Набережные и Китай-Город",
                    selectedBikeId: store.bikeGarage.selectedBikeId ?? store.bikeGarage.bikes.first?.id,
                    durationFormatted: "1:12:00",
                    elevationGainMeters: 215.0,
                    cityPercentBeforeTenths: 18.9,
                    cityPercentAfterTenths: 19.2,
                    overdueMaintenanceMessage: "Пора смазать цепь · Canyon Grail CF",
                    postcardThemePreset: .cube
                )
                store.navigate(to: .postRideAntiCheat)
            case "postcard":
                store.postRide = PostRideSummaryUiSnapshot(
                    acceptedDistanceKm: "24.6",
                    acceptedHexCount: 38,
                    quarantinedSegmentCount: 0,
                    canOverrideDescent: false,
                    integrity: .clean,
                    isSocialShareEligible: true,
                    activePrivacyZoneCount: 1,
                    districtSummaryTitle: "Москва · Открыто 19,2%",
                    postcardHeroHexes: 38,
                    privacyZoneName: "Дом",
                    privacyZoneRadiusMeters: 500,
                    rideTitle: "Набережные и Китай-Город",
                    durationFormatted: "1:12:00",
                    elevationGainMeters: 215.0,
                    cityPercentBeforeTenths: 18.9,
                    cityPercentAfterTenths: 19.2,
                    postcardThemePreset: store.visualThemeSelection == .vice ? .vice : .cube
                )
                store.navigate(to: .postRideShareCard)
            case "garage":
                store.selectTab(.garage)
            case "garage-22":
                seedDebugSmartGarage22FixtureIfNeeded(store: store)
                store.selectTab(.garage)
                store.refreshSelectedBikeSmartGarage()
                if let firstSched = store.bikeGarage.componentStatuses.first(where: { $0.preset == .tires })?.schedule.id {
                    store.recordComponentServiced(scheduleId: firstSched, notes: "Continental Terra Speed 40 мм")
                }
            case "garage-add-component":
                seedDebugSmartGarage22FixtureIfNeeded(store: store)
                store.selectTab(.garage)
                store.refreshSelectedBikeSmartGarage()
                store.bikeGarage.isAddComponentSheetPresented = true
            case "garage-history":
                seedDebugSmartGarage22FixtureIfNeeded(store: store)
                store.selectTab(.garage)
                store.refreshSelectedBikeSmartGarage()
                store.bikeGarage.isHistorySheetPresented = true
            case "garage-g3d-gravel":
                store.setVisualThemeSelection(.alabaster)
                seedDebugGarage3DTurntablePreset(
                    store: store,
                    bikeName: "Canyon Grail CF SLX",
                    profile: .lightGravel,
                    totalKmLabel: "1 840 км",
                    chainUsedKm: 360,
                    chainLimitKm: 500,
                    padsUsedKm: 360,
                    padsLimitKm: 1500,
                    tiresUsedKm: 640,
                    cassetteUsedKm: 600,
                    forkUsedKm: 120,
                    initialAngleDeg: nil,
                    focusedComponent: nil
                )
            case "garage-g3d-road-pin":
                store.setVisualThemeSelection(.alabaster)
                seedDebugGarage3DTurntablePreset(
                    store: store,
                    bikeName: "Specialized Tarmac SL8",
                    profile: .road,
                    totalKmLabel: "2 650 км",
                    chainUsedKm: 140,
                    chainLimitKm: 500,
                    padsUsedKm: 1320,
                    padsLimitKm: 1500,
                    tiresUsedKm: 900,
                    cassetteUsedKm: 1100,
                    forkUsedKm: 180,
                    initialAngleDeg: 150.0,
                    focusedComponent: .pads
                )
            case "garage-g3d-city-dark":
                store.setVisualThemeSelection(.obsidian)
                seedDebugGarage3DTurntablePreset(
                    store: store,
                    bikeName: "VanMoof S5 Urban",
                    profile: .city,
                    totalKmLabel: "940 км",
                    chainUsedKm: 110,
                    chainLimitKm: 500,
                    padsUsedKm: 280,
                    padsLimitKm: 1500,
                    tiresUsedKm: 520,
                    cassetteUsedKm: 480,
                    forkUsedKm: 140,
                    initialAngleDeg: nil,
                    focusedComponent: nil
                )
            case "garage-g3d-mtb-wear":
                store.setVisualThemeSelection(.alabaster)
                seedDebugGarage3DTurntablePreset(
                    store: store,
                    bikeName: "Santa Cruz Hightower",
                    profile: .mtb,
                    totalKmLabel: "1 640 км",
                    chainUsedKm: 460,
                    chainLimitKm: 500,
                    padsUsedKm: 320,
                    padsLimitKm: 1500,
                    tiresUsedKm: 720,
                    cassetteUsedKm: 3600,
                    forkUsedKm: 720,
                    initialAngleDeg: nil,
                    focusedComponent: nil
                )
            case "garage-g3d-scrolled":
                store.setVisualThemeSelection(.alabaster)
                seedDebugGarage3DTurntablePreset(
                    store: store,
                    bikeName: "Canyon Grail CF SLX",
                    profile: .lightGravel,
                    totalKmLabel: "1 840 км",
                    chainUsedKm: 360,
                    chainLimitKm: 500,
                    padsUsedKm: 1320,
                    padsLimitKm: 1500,
                    tiresUsedKm: 640,
                    cassetteUsedKm: 600,
                    forkUsedKm: 120,
                    initialAngleDeg: nil,
                    focusedComponent: nil
                )
                store.bikeGarage.scrollToMaintenanceOnAppear = true
            case "timelapse-exporting":
                store.selectTab(.data)
                store.openAtlasTimeLapse()
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) {
                    store.timeLapse.videoExportState = .encoding(progressPercent: 45)
                }
            case "garage-edit":
                store.selectTab(.garage)
                store.openEditBikeScreen()
            case "data":
                store.journalSegment = .rides
                store.selectTab(.data)
            case "logbook-progress":
                store.journalSegment = .progress
                store.selectTab(.data)
            case "timelapse":
                store.selectTab(.data)
                store.openAtlasTimeLapse()
            case "settings":
                store.selectTab(.settings)
            case "privacy-zone":
                store.selectTab(.settings)
                store.navigate(to: .settingsPrivacyZoneEdit)
            case "import":
                store.selectTab(.settings)
                store.navigate(to: .importLocalBulkZip)
            case "backup":
                store.selectTab(.settings)
                store.navigate(to: .settingsBackupManualZip)
            case "paywall":
                store.selectTab(.settings)
                store.navigate(to: .paywallProOffer)
            case "milestone":
                store.openMilestonePostcard()
            case "ride-detail":
                store.selectTab(.data)
                if let rideId = seededPr6bRideIds?.gpsRideId {
                    store.openRideDetail(rideId: rideId)
                }
            case "ride-detail-hk":
                store.selectTab(.data)
                if let hkId = seededHkOnlyRideId ?? seededPr6bRideIds?.hkRideId {
                    store.openRideDetail(rideId: hkId)
                }
            default:
                break
            }
        }
        if let latIdx = args.firstIndex(of: "--qa-lat"), latIdx + 1 < args.count,
           let lonIdx = args.firstIndex(of: "--qa-lon"), lonIdx + 1 < args.count,
           let lat = Double(args[latIdx + 1]), let lon = Double(args[lonIdx + 1]) {
            let zoom: Double = {
                if let zIdx = args.firstIndex(of: "--qa-zoom"), zIdx + 1 < args.count, let z = Double(args[zIdx + 1]) {
                    return z
                }
                return 13.8
            }()
            mapProvider?.debugInitialZoomLevel = zoom
            let focusPt = RedactedGeoPoint(latDeg: lat, lonDeg: lon)
            if let packDir = activePackDirectory {
                try? mapProvider?.mountInstalledPack(packDir, center: focusPt)
            }
        }
        if args.contains("--qa-relief") {
            store.setReliefModeEnabled(true)
        }
        if args.contains("--qa-3d") && store.atlasMap.cameraPitchDeg < 20.0 {
            store.toggleMap3DPitch()
        }
        if let mp4FrameIdx = args.firstIndex(of: "--qa-export-mp4-frame"), mp4FrameIdx + 1 < args.count {
            let outName = args[mp4FrameIdx + 1]
            let capturedProvider = mapProvider
            let capturedNativeCore = appGraph?.nativeCore
            Task { @MainActor [weak self, weak store] in
                try? await Task.sleep(nanoseconds: 2_500_000_000)
                guard let self, let store else { return }
                await self.exportDebugRealMp4Frame(
                    store: store,
                    mapProvider: capturedProvider,
                    nativeCore: capturedNativeCore,
                    outputFilename: outName,
                    includeHealthKitVisualsOnDevice: false
                )
            }
        }
        if let hkMp4Idx = args.firstIndex(of: "--qa-export-hk-mp4-frame"), hkMp4Idx + 1 < args.count {
            let outName = args[hkMp4Idx + 1]
            let capturedProvider = mapProvider
            let capturedNativeCore = appGraph?.nativeCore
            Task { @MainActor [weak self, weak store] in
                try? await Task.sleep(nanoseconds: 2_500_000_000)
                guard let self, let store else { return }
                await self.exportDebugRealMp4Frame(
                    store: store,
                    mapProvider: capturedProvider,
                    nativeCore: capturedNativeCore,
                    outputFilename: outName,
                    includeHealthKitVisualsOnDevice: true
                )
            }
        }
        if let hkPostcardIdx = args.firstIndex(of: "--qa-export-hk-postcard"), hkPostcardIdx + 1 < args.count {
            let outName = args[hkPostcardIdx + 1]
            let targetHkRideId = seededHkOnlyRideId ?? seededPr6bRideIds?.hkRideId
            Task { @MainActor [weak self, weak store] in
                try? await Task.sleep(nanoseconds: 2_500_000_000)
                guard let self, let store, let rideId = targetHkRideId else { return }
                await self.exportDebugHkRidePostcardPng(
                    store: store,
                    rideId: rideId,
                    outputFilename: outName
                )
            }
        }
        if args.contains("--qa-manual-builder") {
            mapProvider?.debugInitialZoomLevel = 13.4
            store.setManualRouteBuilderActive(true)
            let sampleCoords: [RedactedGeoPoint] = [
                RedactedGeoPoint(latDeg: 55.7460, lonDeg: 37.6065),
                RedactedGeoPoint(latDeg: 55.7495, lonDeg: 37.6175),
                RedactedGeoPoint(latDeg: 55.7415, lonDeg: 37.6245),
            ]
            for pt in sampleCoords {
                store.handleExactRouteMapTap(at: pt)
            }
            if args.contains("--qa-manual-loop") {
                store.toggleExactRouteLoop()
            }
        }
    }

    private func exportDebugRealMp4Frame(
        store: TraVerseUiStore,
        mapProvider: LiveMapLibreViewportProvider?,
        nativeCore: (any NativeCoreBridging)?,
        outputFilename: String,
        includeHealthKitVisualsOnDevice: Bool
    ) async {
        let tmpDir = FileManager.default.temporaryDirectory
        let outURL = tmpDir.appendingPathComponent(outputFilename, isDirectory: false)
        let doneURL = tmpDir.appendingPathComponent("\(outputFilename).done", isDirectory: false)
        try? FileManager.default.removeItem(at: outURL)
        try? FileManager.default.removeItem(at: doneURL)

        let bridge = runtimeBridge
        let hexEvents: [PersistedTimedHexUnlock] = includeHealthKitVisualsOnDevice
            ? ((try? bridge?.personalHexUnlockTimeline()) ?? [])
            : ((try? bridge?.shareSafeHexUnlockTimeline()) ?? [])
        let rides = (try? bridge?.allRideSummaries()) ?? []
        let zones = bridge?.persistedZonesSnapshot() ?? []
        let gazetteer = bridge?.multiPackGazetteerMacroEntries() ?? []
        let theme = store.resolvedTheme
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: hexEvents,
            rideSummaries: rides,
            activePrivacyZones: zones,
            periodFilter: .allTime,
            hexCenterResolver: { hexId in
                if let pt = try? nativeCore?.cellToLatLng(hexId) {
                    return RedactedGeoPoint(latDeg: pt.lat, lonDeg: pt.lon)
                }
                return H3CellGeometry.cellToLatLng(hexId)
            },
            resolution: .hd1080p,
            totalRideableHexCount: activePackTotalHexCount ?? 22_000,
            cityNameRu: "Москва",
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice
        )
        guard case .ready(let plan) = planResult else {
            try? "PLAN_ERROR".write(to: doneURL, atomically: true, encoding: .utf8)
            return
        }
        let baseMapImage: CGImage?
        if let mapProvider {
            baseMapImage = await mapProvider.captureCleanTimeLapseBaseSnapshotAsync(
                theme: theme,
                cameraFrame: plan.cameraFrame
            )
        } else {
            baseMapImage = nil
        }
        do {
            let exporter = TimeLapseMp4Exporter()
            let mp4URL = try await exporter.exportMp4(
                plan: plan,
                theme: theme,
                baseMapImage: baseMapImage,
                gazetteerEntries: gazetteer,
                nativeCore: nativeCore,
                outputDirectory: tmpDir,
                onProgressPercent: { _ in }
            )
            let asset = AVURLAsset(url: mp4URL)
            let generator = AVAssetImageGenerator(asset: asset)
            generator.appliesPreferredTrackTransform = true
            generator.requestedTimeToleranceBefore = CMTime.zero
            generator.requestedTimeToleranceAfter = CMTime(value: 2, timescale: 30)
            let cgImage = try generator.copyCGImage(at: CMTime(seconds: 4.5, preferredTimescale: 600), actualTime: nil)
            #if canImport(UIKit)
            if let png = UIImage(cgImage: cgImage).pngData() {
                try png.write(to: outURL, options: .atomic)
            }
            #endif
            try? "OK:\(cgImage.width)x\(cgImage.height):\(mp4URL.lastPathComponent)".write(to: doneURL, atomically: true, encoding: .utf8)
        } catch {
            try? "ERROR:\(error)".write(to: doneURL, atomically: true, encoding: .utf8)
        }
    }

    private func seedDebugSmartGarage22FixtureIfNeeded(store: TraVerseUiStore) {
        guard let bridge = runtimeBridge else { return }
        if let firstBike = bridge.persistedBikesWithMileageSnapshot().first {
            _ = bridge.saveBike(
                id: firstBike.bike.id,
                name: "Canyon Grail CF",
                profile: .lightGravel,
                chainKmOffset: firstBike.totalDistanceKm - 340.0,
                chainKmLimit: 300.0,
                padsKmOffset: firstBike.totalDistanceKm - 1170.0,
                padsKmLimit: 1500.0,
                isDefault: true
            )
            store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        } else {
            _ = bridge.saveBike(
                id: nil,
                name: "Canyon Grail CF",
                profile: .lightGravel,
                chainKmOffset: -340.0,
                chainKmLimit: 300.0,
                padsKmOffset: -1170.0,
                padsKmLimit: 1500.0,
                isDefault: true
            )
            store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        }
        guard let bikeId = store.bikeGarage.selectedBikeId ?? store.bikeGarage.bikes.first?.id else { return }
        let existing = bridge.loadSmartGarageData(forBikeId: bikeId)
        if !existing.schedules.contains(where: { $0.componentName.contains("Герметик") }) {
            _ = bridge.addCustomMaintenanceComponent(
                bikeId: bikeId,
                preset: .tubelessSealant,
                title: "Герметик",
                intervalKm: nil,
                intervalDays: 90,
                alreadyUsedKm: 0,
                alreadyElapsedDays: 95,
                notes: "Stan's NoTubes"
            )
        }
        if !existing.schedules.contains(where: { $0.componentName.contains("Покрышки") }) {
            _ = bridge.addCustomMaintenanceComponent(
                bikeId: bikeId,
                preset: .tires,
                title: "Покрышки",
                intervalKm: 4000,
                intervalDays: nil,
                alreadyUsedKm: 1850,
                alreadyElapsedDays: 0,
                notes: nil
            )
        }
        if existing.history.isEmpty {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
            let dayMs: Int64 = 86_400_000
            let schedules = bridge.loadSmartGarageData(forBikeId: bikeId).schedules
            let chainId = schedules.first(where: { $0.componentName.contains("Цеп") || $0.componentName.contains("цеп") })?.id
            let sealantId = schedules.first(where: { $0.componentName.contains("Герметик") })?.id
            let entries = [
                PersistedMaintenanceHistoryEntry(
                    bikeId: bikeId,
                    scheduleId: chainId,
                    componentName: "Цепь",
                    presetKind: MaintenanceComponentPreset.chain.rawValue,
                    actionLabel: "Смазал",
                    servicedAtMs: nowMs - 4 * dayMs,
                    odometerMeters: 1_420_000,
                    notes: "Парафиновая смазка Squirt"
                ),
                PersistedMaintenanceHistoryEntry(
                    bikeId: bikeId,
                    scheduleId: sealantId,
                    componentName: "Герметик",
                    presetKind: MaintenanceComponentPreset.tubelessSealant.rawValue,
                    actionLabel: "Обновил",
                    servicedAtMs: nowMs - 38 * dayMs,
                    odometerMeters: 1_180_000,
                    notes: "60 мл в каждое колесо"
                ),
                PersistedMaintenanceHistoryEntry(
                    bikeId: bikeId,
                    scheduleId: nil,
                    componentName: "ТО вилки",
                    presetKind: MaintenanceComponentPreset.forkService.rawValue,
                    actionLabel: "Обслужил",
                    servicedAtMs: nowMs - 72 * dayMs,
                    odometerMeters: 940_000,
                    notes: "Замена масла в штанах"
                ),
            ]
            for entry in entries {
                _ = try? atlasStorage?.recordMaintenanceServiceAndHistorySync(entry: entry, newAlertCycleToken: nil)
                if entry.scheduleId == nil, let storage = atlasStorage {
                    let fallbackEntry = PersistedMaintenanceHistoryEntry(
                        id: entry.id,
                        bikeId: entry.bikeId,
                        scheduleId: chainId,
                        componentName: entry.componentName,
                        presetKind: entry.presetKind,
                        actionLabel: entry.actionLabel,
                        servicedAtMs: entry.servicedAtMs,
                        odometerMeters: entry.odometerMeters,
                        notes: entry.notes
                    )
                    _ = try? storage.recordMaintenanceServiceAndHistorySync(entry: fallbackEntry, newAlertCycleToken: nil)
                }
            }
        }
    }

    private func seedDebugGarage3DTurntablePreset(
        store: TraVerseUiStore,
        bikeName: String,
        profile: BikeValhallaProfile,
        totalKmLabel: String,
        chainUsedKm: Double,
        chainLimitKm: Double,
        padsUsedKm: Double,
        padsLimitKm: Double,
        tiresUsedKm: Double,
        cassetteUsedKm: Double,
        forkUsedKm: Double,
        initialAngleDeg: Double?,
        focusedComponent: BikeMaintenanceFocus?
    ) {
        if let bridge = runtimeBridge {
            for old in bridge.persistedBikesWithMileageSnapshot() {
                let oldData = bridge.loadSmartGarageData(forBikeId: old.bike.id)
                for sched in oldData.schedules {
                    _ = bridge.deleteMaintenanceComponent(scheduleId: sched.id)
                }
                _ = bridge.deleteBike(id: old.bike.id)
            }
            _ = bridge.saveBike(
                id: nil,
                name: bikeName,
                profile: profile,
                chainKmOffset: -chainUsedKm,
                chainKmLimit: chainLimitKm,
                padsKmOffset: -padsUsedKm,
                padsKmLimit: padsLimitKm,
                isDefault: true
            )
            store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
            if let bikeId = store.bikeGarage.selectedBikeId ?? store.bikeGarage.bikes.first?.id {
                _ = bridge.addCustomMaintenanceComponent(
                    bikeId: bikeId,
                    preset: .tires,
                    title: "Покрышки",
                    intervalKm: 4000,
                    intervalDays: nil,
                    alreadyUsedKm: tiresUsedKm,
                    alreadyElapsedDays: 0,
                    notes: nil
                )
                _ = bridge.addCustomMaintenanceComponent(
                    bikeId: bikeId,
                    preset: .cassette,
                    title: "Кассета",
                    intervalKm: 5000,
                    intervalDays: nil,
                    alreadyUsedKm: cassetteUsedKm,
                    alreadyElapsedDays: 0,
                    notes: nil
                )
                _ = bridge.addCustomMaintenanceComponent(
                    bikeId: bikeId,
                    preset: .forkService,
                    title: "ТО вилки",
                    intervalKm: 1000,
                    intervalDays: nil,
                    alreadyUsedKm: forkUsedKm,
                    alreadyElapsedDays: 0,
                    notes: nil
                )
            }
        }
        store.selectTab(.garage)
        store.refreshSelectedBikeSmartGarage()
        store.bikeGarage.totalDistanceLabel = totalKmLabel
        store.bikeGarage.turntableInitialAngleDeg = initialAngleDeg
        store.focusGarageMaintenanceComponent(focusedComponent)
    }

    private func seedDebugPr6FixtureIfNeeded(
        store: TraVerseUiStore,
        bridge: TraVerseLiveRuntimeBridge,
        nativeCore: any NativeCoreBridging
    ) {
        if bridge.persistedBikesWithMileageSnapshot().isEmpty {
            _ = bridge.saveBike(
                id: nil,
                name: "Canyon Grail CF",
                profile: .lightGravel,
                chainKmOffset: -312.0,
                chainKmLimit: 300.0,
                padsKmOffset: -1120.0,
                padsKmLimit: 1500.0,
                isDefault: true
            )
        }
        if bridge.persistedZonesSnapshot().isEmpty {
            _ = bridge.savePrivacyZoneReturningId(
                name: "Дом",
                radiusMeters: 500.0,
                center: RedactedGeoPoint(latDeg: 55.7420, lonDeg: 37.6020),
                updateExisting: false,
                targetZoneId: nil
            )
        }
        let isMinskPack = activePackDirectory?.lastPathComponent == "by-hm-minsk"
        let seedCenterLat = isMinskPack ? 53.9025 : 55.7558
        let seedCenterLon = isMinskPack ? 27.5590 : 37.6173
        let hasHexNearSeedCenter: Bool = bridge.shareableUnlockedCellIDs().contains { id in
            guard let pt = try? nativeCore.cellToLatLng(id) else { return false }
            return abs(pt.lat - seedCenterLat) < 0.08 && abs(pt.lon - seedCenterLon) < 0.08
        }
        if !hasHexNearSeedCenter {
            // Seed a real connected H3 hexagonal corridor around active city center (Moscow or Minsk) in main.sqlite
            if let centerCell = try? nativeCore.latLngToCell(lat: seedCenterLat, lon: seedCenterLon, resolution: 10) {
                var islandSet: Set<UInt64> = [centerCell]
                var frontier: [UInt64] = [centerCell]
                for _ in 0..<2 {
                    var nextFrontier: [UInt64] = []
                    for cell in frontier {
                        if let disk = try? nativeCore.gridDiskK1(cell) {
                            for n in disk where islandSet.insert(n).inserted {
                                nextFrontier.append(n)
                            }
                        }
                    }
                    frontier = nextFrontier
                }
                let sortedCells = islandSet.sorted()
                let res7 = Set(sortedCells.compactMap { try? nativeCore.cellToParent($0, resolution: 7) }).sorted()
                let startRes8 = (try? nativeCore.latLngToCell(lat: seedCenterLat, lon: seedCenterLon, resolution: 8)) ?? 0x881f1d4817fffff
                let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
                let record = AtlasMainRideRecord(
                    rideId: TraVerseUuidV7Generator.generate(),
                    riderId: Self.loadOrCreateLocalRiderID(),
                    bikeId: bridge.activeDefaultBikeId(),
                    title: isMinskPack ? "Набережная Свислочи · Минск" : "Набережные Москвы · Утренний круг",
                    startedAtMs: nowMs - 3_600_000,
                    endedAtMs: nowMs,
                    distanceMeters: 28_400.0,
                    startH3Res8: startRes8,
                    unlockedHexIds: sortedCells,
                    res7FilterHexIds: res7,
                    sourceProvider: "NATIVE_GPS",
                    fixes: [
                        NativeTrackPoint(timestampMs: nowMs - 3_600_000, lat: seedCenterLat - 0.004, lon: seedCenterLon - 0.006),
                        NativeTrackPoint(timestampMs: nowMs, lat: seedCenterLat + 0.004, lon: seedCenterLon + 0.006),
                    ]
                )
                try? atlasStorage?.saveMainRideSync(record: record)
                try? bridge.loadPersistedState()
            }
        }
        store.activeRegionPackTotalHexCount = 120
        let cityLabel = isMinskPack ? "Минск" : "Москва"
        store.atlasMap.activePackName = cityLabel
        store.atlasMap.locationTitle = cityLabel
        store.updateUnlockedTerritoryStats(
            unlockedHexCount: bridge.shareableUnlockedCellIDs().count,
            totalHexCount: 120
        )
        store.atlasMap.unlockedPercentTenths = 19.2
        store.atlasMap.unlockedPercent = 19
        store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        store.refreshTerritoryDashboard()
        Task { @MainActor [weak self, weak bridge, weak store] in
            guard let self, let bridge, let provider = self.mapProvider else { return }
            try? await provider.reloadExploredCells(nativeCore: nativeCore) {
                bridge.allUnlockedCellIDs()
            }
            // Keep realistic QA demo percentage after async pack/quest refresh completes.
            try? await Task.sleep(nanoseconds: 1_200_000_000)
            store?.atlasMap.unlockedPercentTenths = isMinskPack ? 14.8 : 19.2
            store?.atlasMap.unlockedPercent = isMinskPack ? 15 : 19
        }
    }

    private func seedDebugPr6bFixtureIfNeeded(
        store: TraVerseUiStore,
        bridge: TraVerseLiveRuntimeBridge,
        nativeCore: any NativeCoreBridging
    ) -> (gpsRideId: String, hkRideId: String) {
        if bridge.persistedBikesWithMileageSnapshot().isEmpty {
            _ = bridge.saveBike(
                id: nil,
                name: "Canyon Grizl CF 7",
                profile: .lightGravel,
                chainKmOffset: 0.0,
                chainKmLimit: 300.0,
                padsKmOffset: 0.0,
                padsKmLimit: 1500.0,
                isDefault: true
            )
            _ = bridge.saveBike(
                id: nil,
                name: "Cervélo Soloist",
                profile: .road,
                chainKmOffset: 0.0,
                chainKmLimit: 400.0,
                padsKmOffset: 0.0,
                padsKmLimit: 1500.0,
                isDefault: false
            )
        }
        let bikes = bridge.persistedBikesWithMileageSnapshot()
        let gravelBikeId = bikes.first?.id
        let roadBikeId = bikes.count > 1 ? bikes[1].id : gravelBikeId

        if bridge.persistedZonesSnapshot().isEmpty {
            _ = bridge.savePrivacyZoneReturningId(
                name: "Дом",
                radiusMeters: 500.0,
                center: RedactedGeoPoint(latDeg: 55.7520, lonDeg: 37.6150),
                updateExisting: false,
                targetZoneId: nil
            )
        }

        let existingSummaries = (try? bridge.allRideSummaries()) ?? []
        if let existingGps = existingSummaries.first(where: { $0.provenance.sourceProvider == .nativeGps }),
           let existingHk = existingSummaries.first(where: { $0.provenance.sourceProvider == .appleHealthKit }) {
            store.applyGarageBikes(bikes)
            store.refreshTerritoryDashboard()
            store.refreshRideHistory()
            return (existingGps.id, existingHk.id)
        }

        let riderId = Self.loadOrCreateLocalRiderID()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let gpsRideId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 7_200_000)
        let gpxRideId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 86_400_000)
        let hkRideId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 172_800_000)

        var gpsFixes: [NativeTrackPoint] = []
        for step in 0..<48 {
            let t = Double(step) / 47.0
            let lat = 55.7440 + t * 0.0220 + sin(t * .pi * 2.0) * 0.0025
            let lon = 37.5960 + t * 0.0440
            let alt = Float(132.0 + sin(t * .pi) * 46.0 + cos(t * .pi * 4.0) * 7.5)
            gpsFixes.append(NativeTrackPoint(
                timestampMs: nowMs - 7_200_000 + Int64(step) * 75_000,
                lat: lat,
                lon: lon,
                altitude: alt,
                accuracy: 4.0,
                speed: 6.8,
                segment: 0
            ))
        }
        let gpsCells = ((try? nativeCore.trackToCells(gpsFixes, resolution: 10)) ?? []).sorted()
        let gpsRes7 = Set(gpsCells.compactMap { try? nativeCore.cellToParent($0, resolution: 7) }).sorted()
        let gpsStartRes8 = (try? nativeCore.latLngToCell(lat: 55.7440, lon: 37.5960, resolution: 8)) ?? 0x881f1d4817fffff
        try? atlasStorage?.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: gpsRideId,
            riderId: riderId,
            bikeId: gravelBikeId,
            title: "Утренний гравел\u{00A0}· Набережные",
            startedAtMs: nowMs - 7_200_000,
            endedAtMs: nowMs - 3_600_000,
            distanceMeters: 24_600.0,
            startH3Res8: gpsStartRes8,
            unlockedHexIds: gpsCells,
            res7FilterHexIds: gpsRes7,
            sourceProvider: "NATIVE_GPS",
            fixes: gpsFixes
        ))

        var gpxFixes: [NativeTrackPoint] = []
        for step in 0..<24 {
            let t = Double(step) / 23.0
            let lat = 55.7360 - t * 0.0060
            let lon = 37.5900 + t * 0.0240
            let alt = Float(140.0 + sin(t * .pi) * 28.0)
            gpxFixes.append(NativeTrackPoint(
                timestampMs: nowMs - 86_400_000 + Int64(step) * 150_000,
                lat: lat,
                lon: lon,
                altitude: alt,
                accuracy: 5.0,
                speed: 7.5,
                segment: 0
            ))
        }
        let gpxCells = ((try? nativeCore.trackToCells(gpxFixes, resolution: 10)) ?? []).sorted()
        let gpxRes7 = Set(gpxCells.compactMap { try? nativeCore.cellToParent($0, resolution: 7) }).sorted()
        let gpxStartRes8 = (try? nativeCore.latLngToCell(lat: 55.7360, lon: 37.5900, resolution: 8)) ?? 0x881f1d4817fffff
        try? atlasStorage?.saveMainRideSync(record: AtlasMainRideRecord(
            rideId: gpxRideId,
            riderId: riderId,
            bikeId: roadBikeId,
            title: "Крылатские холмы · Импорт GPX",
            startedAtMs: nowMs - 86_400_000,
            endedAtMs: nowMs - 82_200_000,
            distanceMeters: 34_200.0,
            startH3Res8: gpxStartRes8,
            unlockedHexIds: gpxCells,
            res7FilterHexIds: gpxRes7,
            sourceProvider: "FILE_IMPORT_GPX",
            fixes: gpxFixes
        ))

        let hkCell = (try? nativeCore.latLngToCell(lat: 55.7680, lon: 37.6320, resolution: 10)) ?? 0x8a1f1d481707fff
        let hkRes7 = (try? nativeCore.cellToParent(hkCell, resolution: 7)) ?? 0x871f1d481ffffff
        let hkStartRes8 = (try? nativeCore.latLngToCell(lat: 55.7680, lon: 37.6320, resolution: 8)) ?? 0x881f1d4817fffff
        let hkRideObj: [String: Any] = [
            "id": hkRideId,
            "riderId": riderId,
            "title": "Тренировка Apple Watch · Парк",
            "startedAtMs": nowMs - 172_800_000,
            "endedAtMs": nowMs - 170_400_000,
            "distanceMeters": 14_800.0,
            "startH3Res8": Int64(bitPattern: hkStartRes8),
            "unlockedHexIds": [Int64(bitPattern: hkCell)],
            "res7FilterHexIds": [Int64(bitPattern: hkRes7)],
            "h3LibraryVersion": 4,
            "hexSetFormatVersion": 1,
            "provenance": [
                "sourceProvider": "APPLE_HEALTHKIT",
                "integrityFlag": "CLEAN",
                "socialVisibilityEligible": false,
                "externalSourceId": UUID().uuidString,
            ] as [String: Any],
            "track": [
                "id": TraVerseUuidV7Generator.generate(),
                "rideId": hkRideId,
                "formatVersion": 1,
                "segments": [
                    [
                        "index": 0,
                        "suspectedMotorized": false,
                        "points": [
                            ["latDeg": 55.7660, "lonDeg": 37.6240, "timestampMs": nowMs - 172_800_000, "altitudeMeters": 145.0],
                            ["latDeg": 55.7700, "lonDeg": 37.6360, "timestampMs": nowMs - 171_600_000, "altitudeMeters": 162.0],
                            ["latDeg": 55.7740, "lonDeg": 37.6480, "timestampMs": nowMs - 170_400_000, "altitudeMeters": 151.0],
                        ],
                    ] as [String: Any],
                ],
            ] as [String: Any],
        ]
        if let hkData = try? JSONSerialization.data(withJSONObject: hkRideObj, options: [.sortedKeys]),
           let hkJson = String(data: hkData, encoding: .utf8) {
            let storageRef = atlasStorage
            Task {
                _ = try? await storageRef?.ingestHealthKitRide(json: hkJson)
                await MainActor.run {
                    store.refreshRideHistory()
                    if case .rideDetail(let activeId) = store.currentRoute, activeId == hkRideId {
                        store.loadRideDetail(rideId: hkRideId)
                    }
                }
            }
        }

        try? bridge.loadPersistedState()
        store.activeRegionPackTotalHexCount = 120
        store.atlasMap.activePackName = "Москва"
        store.updateUnlockedTerritoryStats(
            unlockedHexCount: bridge.shareableUnlockedCellIDs().count,
            totalHexCount: 120
        )
        store.applyGarageBikes(bridge.persistedBikesWithMileageSnapshot())
        store.refreshTerritoryDashboard()
        store.refreshRideHistory()
        return (gpsRideId, hkRideId)
    }

    private func exportDebugHkRidePostcardPng(
        store: TraVerseUiStore,
        rideId: String,
        outputFilename: String
    ) async {
        let tmpDir = FileManager.default.temporaryDirectory
        let outURL = tmpDir.appendingPathComponent(outputFilename, isDirectory: false)
        let doneURL = tmpDir.appendingPathComponent("\(outputFilename).done", isDirectory: false)
        try? FileManager.default.removeItem(at: outURL)
        try? FileManager.default.removeItem(at: doneURL)

        store.loadRideDetail(rideId: rideId)
        await store.waitForRideDetailLoad()
        guard let ride = store.rideDetail.ride,
              let masked = store.prepareMaskedSegmentsForExternalRideExport(includeHealthKitVisualsOnDevice: true) else {
            try? "POSTCARD_PLAN_ERROR".write(to: doneURL, atomically: true, encoding: .utf8)
            return
        }
        let title = RideHistoryUiFormatter.formatRideTitle(title: ride.title, startedAtMs: ride.startedAtMs)
        let activeZones = (store.onActivePrivacyZones?() ?? store.rideDetail.activePrivacyZones).filter(\.active)
        let nativeCore = appGraph?.nativeCore
        let gazetteer = runtimeBridge?.multiPackGazetteerMacroEntries() ?? []
        let preRenderedMap = await TimeLapseMp4Exporter.renderRidePostcardMapImage(
            ride: ride,
            maskedSegments: masked,
            activePrivacyZones: activeZones,
            theme: store.resolvedTheme,
            mapProvider: mapProvider,
            nativeCore: nativeCore,
            hexCenterResolver: store.onResolveH3Center,
            gazetteerEntries: gazetteer
        )
        guard let pngURL = RideDetailView.renderRideDetailPostcardPng(
            ride: ride,
            displayTitle: title,
            maskedSegments: masked,
            elevationProfile: store.rideDetail.elevationProfile,
            activePrivacyZoneCount: activeZones.count,
            activePrivacyRadiusMeters: activeZones.map { Int($0.radiusMeters.rounded()) }.max(),
            theme: store.resolvedTheme,
            includeHealthKitVisualsOnDevice: true,
            preRenderedMapImage: preRenderedMap
        ) else {
            try? "POSTCARD_RENDER_ERROR".write(to: doneURL, atomically: true, encoding: .utf8)
            return
        }
        do {
            let data = try Data(contentsOf: pngURL)
            try data.write(to: outURL, options: .atomic)
            TraVerseShareTempStorage.cleanupExportedFile(at: pngURL)
            try? "OK:\(data.count):\(masked.count)".write(to: doneURL, atomically: true, encoding: .utf8)
        } catch {
            try? "ERROR:\(error)".write(to: doneURL, atomically: true, encoding: .utf8)
        }
    }

    private func seedDebugHkExportFixtureIfNeeded(
        store: TraVerseUiStore,
        bridge: TraVerseLiveRuntimeBridge,
        nativeCore: any NativeCoreBridging
    ) -> String {
        // Under --qa-seed-hk-export only: ensure an active Home Privacy Zone overlaps the demo HK route start (55.7445, 37.5990)
        // even if persisted zones are non-empty, so 02-hk-postcard-9x16.png visibly proves Privacy Zone masking.
        let routeStartAnchor = RedactedGeoPoint(latDeg: 55.7445, lonDeg: 37.5990)
        let hasOverlappingZone = bridge.persistedZonesSnapshot().contains { zone in
            guard zone.active else { return false }
            let d = LiveLocationFixFilter.haversineMeters(
                lat1: zone.centerLatDeg, lon1: zone.centerLonDeg,
                lat2: routeStartAnchor.latDeg, lon2: routeStartAnchor.lonDeg
            )
            return d <= max(zone.radiusMeters, 500.0)
        }
        if !hasOverlappingZone {
            let existingHome = bridge.persistedZonesSnapshot().first(where: { $0.kind == "HOME" })
            _ = bridge.savePrivacyZoneReturningId(
                name: "Дом",
                radiusMeters: 500.0,
                center: routeStartAnchor,
                updateExisting: existingHome != nil,
                targetZoneId: existingHome?.id
            )
        }
        let existingSummaries = (try? bridge.allRideSummaries()) ?? []
        if let existingHk = existingSummaries.first(where: { $0.provenance.sourceProvider == .appleHealthKit && $0.unlockedHexCount >= 8 }) {
            store.refreshTerritoryDashboard()
            store.refreshRideHistory()
            return existingHk.id
        }

        let riderId = Self.loadOrCreateLocalRiderID()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let hkRideId = TraVerseUuidV7Generator.generate(timestampMs: nowMs - 86_400_000)

        var hkFixes: [NativeTrackPoint] = []
        var trackPointsJson: [[String: Any]] = []
        for step in 0..<42 {
            let t = Double(step) / 41.0
            // Crosses squarely through Home Privacy Zone midpoint (55.7600, 37.6260) so Privacy Zone clipping splits the corridor visibly.
            let lat = 55.7440 + t * 0.0320
            let lon = 37.5980 + t * 0.0560
            let alt = 136.0 + sin(t * .pi) * 38.0 + cos(t * .pi * 3.0) * 6.0
            let ts = nowMs - 86_400_000 + Int64(step) * 60_000
            hkFixes.append(NativeTrackPoint(
                timestampMs: ts,
                lat: lat,
                lon: lon,
                altitude: Float(alt),
                accuracy: 4.5,
                speed: 6.4,
                segment: 0
            ))
            trackPointsJson.append([
                "latDeg": lat,
                "lonDeg": lon,
                "timestampMs": ts,
                "altitudeMeters": alt,
            ])
        }
        let hkCells = ((try? nativeCore.trackToCells(hkFixes, resolution: 10)) ?? []).sorted()
        let hkRes7 = Set(hkCells.compactMap { try? nativeCore.cellToParent($0, resolution: 7) }).sorted()
        let hkStartRes8 = (try? nativeCore.latLngToCell(lat: 55.7440, lon: 37.5980, resolution: 8)) ?? 0x881f1d4817fffff
        let hkRideObj: [String: Any] = [
            "id": hkRideId,
            "riderId": riderId,
            "title": "Велотренировка Apple Watch · Набережные",
            "startedAtMs": nowMs - 86_400_000,
            "endedAtMs": nowMs - 83_400_000,
            "distanceMeters": 18_400.0,
            "startH3Res8": Int64(bitPattern: hkStartRes8),
            "unlockedHexIds": hkCells.map { Int64(bitPattern: $0) },
            "res7FilterHexIds": hkRes7.map { Int64(bitPattern: $0) },
            "h3LibraryVersion": 4,
            "hexSetFormatVersion": 1,
            "provenance": [
                "sourceProvider": "APPLE_HEALTHKIT",
                "integrityFlag": "CLEAN",
                "socialVisibilityEligible": false,
                "externalSourceId": UUID().uuidString,
            ] as [String: Any],
            "track": [
                "id": TraVerseUuidV7Generator.generate(),
                "rideId": hkRideId,
                "formatVersion": 1,
                "segments": [
                    [
                        "index": 0,
                        "suspectedMotorized": false,
                        "points": trackPointsJson,
                    ] as [String: Any],
                ],
            ] as [String: Any],
        ]
        if let hkData = try? JSONSerialization.data(withJSONObject: hkRideObj, options: [.sortedKeys]),
           let hkJson = String(data: hkData, encoding: .utf8) {
            let storageRef = atlasStorage
            Task {
                _ = try? await storageRef?.ingestHealthKitRide(json: hkJson)
                await MainActor.run {
                    store.refreshRideHistory()
                    if case .rideDetail(let activeId) = store.currentRoute, activeId == hkRideId {
                        store.loadRideDetail(rideId: hkRideId)
                    }
                    if store.currentRoute == .atlasTimeLapse {
                        store.loadAtlasTimeLapse(reduceMotion: true)
                    }
                }
            }
        }
        try? bridge.loadPersistedState()
        store.activeRegionPackTotalHexCount = 120
        store.atlasMap.activePackName = "Москва"
        store.refreshTerritoryDashboard()
        store.refreshRideHistory()
        return hkRideId
    }
    #endif

    private func handleUserLocationUpdate(_ location: RedactedGeoPoint) {
        guard let store else { return }
        if let bbox = activePackBBox {
            store.atlasMap.isUserOutsideInstalledPackBounds = !QuestRouteMetricsCalculator.isPoint(location, inside: bbox)
        } else {
            store.atlasMap.isUserOutsideInstalledPackBounds = false
        }
        if !store.activeRide.isRideActive,
           let packsRoot = storagePaths?.regionPacksDirectoryURL {
            let installedDirs = LiveMapLibreViewportProvider.installedPackDirectories(in: packsRoot)
            let installedIds = Set(installedDirs.map(\.lastPathComponent))
            let activePackId = activePackDirectory?.lastPathComponent

            if let switchEntry = RegionPackCatalogSelector.selectInstalledPackToMount(
                installedPackIds: installedIds,
                activePackId: activePackId,
                catalogPacks: catalogEntries,
                userLocation: location,
                manuallySelectedPackId: manuallySelectedPackId
            ), let targetDir = installedDirs.first(where: { $0.lastPathComponent == switchEntry.packId }) {
                Task { @MainActor [weak self] in
                    guard let self, let currentStore = self.store else { return }
                    await self.applyInstalledPack(at: targetDir, to: currentStore, catalogEntry: switchEntry)
                }
                return
            }

            let allowGpsAutoMount = RegionPackCatalogSelector.shouldAllowOfflineGpsAutoMount(
                manuallySelectedPackId: manuallySelectedPackId,
                installedPackIds: installedIds
            )
            if allowGpsAutoMount,
               store.atlasMap.isUserOutsideInstalledPackBounds,
               let offlineDir = LiveMapLibreViewportProvider.bestInstalledPackDirectory(in: packsRoot, for: location),
               offlineDir.lastPathComponent != activePackId,
               let offlineBBox = Self.packBBox(at: offlineDir),
               QuestRouteMetricsCalculator.isPoint(location, inside: offlineBBox) {
                let matchedEntry = catalogEntries.first(where: { $0.packId == offlineDir.lastPathComponent })
                Task { @MainActor [weak self] in
                    guard let self, let currentStore = self.store else { return }
                    await self.applyInstalledPack(at: offlineDir, to: currentStore, catalogEntry: matchedEntry)
                }
                return
            }

            if allowGpsAutoMount,
               store.atlasMap.isUserOutsideInstalledPackBounds,
               !catalogEntries.isEmpty,
               let candidate = RegionPackCatalogSelector.selectUpgradeCandidate(
                   installedPackIds: installedIds,
                   catalogPacks: catalogEntries,
                   userLocation: location
               ), autoUpgradePolicy.canStartAutomaticUpgrade(
                   packId: candidate.packId,
                   isRideActive: store.activeRide.isRideActive,
                   nowSec: Date().timeIntervalSince1970
               ) {
                let entries = catalogEntries
                Task { @MainActor [weak self] in
                    await self?.triggerAutomaticPackUpgradeIfNeeded(installedIds: installedIds, catalogPacks: entries)
                }
            }
        }
        guard !store.activeRide.isRideActive,
              !store.atlasMap.isManualRouteBuilderActive,
              store.atlasMap.manualSelectedHexes.isEmpty,
              store.atlasMap.exactWaypoints.isEmpty,
              store.atlasMap.smartLoopSectorTitle == nil,
              activePackDirectory != nil else { return }
        if let prev = lastQuestOriginUserLocation {
            let movedMeters = LiveLocationFixFilter.haversineMeters(
                lat1: prev.latDeg, lon1: prev.lonDeg,
                lat2: location.latDeg, lon2: location.lonDeg
            )
            guard movedMeters >= 300.0 else { return }
        }
        lastQuestOriginUserLocation = location
        Task { @MainActor [weak self] in
            guard let self, let currentStore = self.store else { return }
            await self.computeAndApplyQuest(for: currentStore, variantIndex: self.questVariantIndex, updatePackMount: false)
        }
    }

    private func refreshCatalogMetadata() async {
        guard let catalogClient, let store else { return }
        let fetched: RegionPackCatalog?
        if let remote = try? await catalogClient.fetchCatalog() {
            fetched = remote
            if !autoUpgradePolicy.isInFlight && autoUpgradePolicy.lastFailureTimestampSec != nil {
                autoUpgradePolicy.resetForManualRetryOrNetworkRecovery()
            }
        } else {
            fetched = try? await catalogClient.loadCachedCatalog()
        }
        guard let catalog = fetched, !catalog.packs.isEmpty else { return }
        catalogEntries = catalog.packs
        runtimeBridge?.updateCatalogEntriesForGazetteer(catalog.packs)
        mapProvider?.refreshWorldTileRouter(catalogEntries: catalog.packs)
        // A metadata-only quest must not supersede a mount still awaiting its route.
        guard pendingMount == nil else { return }
        syncRegionPackManagerState(for: store)
        guard let primary = RegionPackCatalogSelector.selectPreferredPack(
            from: catalog.packs,
            userLocation: store.latestUserLocation
        ) else { return }

        let packsRoot = storagePaths?.regionPacksDirectoryURL ?? FileManager.default.temporaryDirectory
        if mapProvider?.hasInstalledPack == false {
            activePackTotalBytes = primary.totalBytes
            activePackTotalHexCount = primary.hexCount
            store.activePackTotalBytes = primary.totalBytes
            store.activeRegionPackTotalHexCount = primary.hexCount
            store.atlasMap.activePackName = primary.displayName
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(primary.totalBytes)
            store.atlasMap.activePackVersion = primary.epoch
            store.atlasMap.locationTitle = primary.displayName
            return
        }

        let installedDirs = LiveMapLibreViewportProvider.installedPackDirectories(in: packsRoot)
        let installedIds = Set(installedDirs.map(\.lastPathComponent))
        if let activeDir = RegionPackCatalogSelector.resolveActiveInstalledPackDirectory(
            activePackDirectory: activePackDirectory,
            installedDirectories: installedDirs,
            fallbackFirst: LiveMapLibreViewportProvider.firstInstalledPackDirectory(in: packsRoot)
        ), activeDir.standardizedFileURL.path == activePackDirectory?.standardizedFileURL.path,
           isMounted(activeDir),
           let match = catalog.packs.first(where: { $0.packId == activeDir.lastPathComponent }) {
            let localizedName = RegionPackDisplayNameResolver.localizedName(
                packId: match.packId,
                fallback: match.displayName
            )
            activePackTotalBytes = match.totalBytes
            activePackTotalHexCount = match.hexCount
            activePackDisplayName = RegionPackDisplayNameResolver.installedTitle(in: activeDir, entry: match)
            store.activePackTotalBytes = match.totalBytes
            store.activeRegionPackTotalHexCount = match.hexCount
            store.atlasMap.activePackName = localizedName
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(match.totalBytes)
            store.atlasMap.activePackVersion = match.epoch
            publishMountedTitle(to: store)
            await recalculateTerritoryStats()
            if !store.activeRide.isRideActive
                && !store.atlasMap.isManualRouteBuilderActive
                && store.atlasMap.manualSelectedHexes.isEmpty
                && store.atlasMap.exactWaypoints.isEmpty
                && store.atlasMap.smartLoopSectorTitle == nil {
                await computeAndApplyQuest(for: store, variantIndex: questVariantIndex, updatePackMount: false)
            }
        }

        await triggerAutomaticPackUpgradeIfNeeded(installedIds: installedIds, catalogPacks: catalog.packs)
    }

    private func triggerAutomaticPackUpgradeIfNeeded(
        installedIds: Set<String>,
        catalogPacks: [RegionPackCatalogEntry]
    ) async {
        guard let store,
              !store.activeRide.isRideActive,
              let downloadAdapter = regionPackDownloadAdapter,
              let paths = storagePaths else { return }
        guard let upgrade = RegionPackCatalogSelector.selectUpgradeCandidate(
            installedPackIds: installedIds,
            catalogPacks: catalogPacks,
            userLocation: store.latestUserLocation
        ) else { return }

        let nowSec = Date().timeIntervalSince1970
        guard autoUpgradePolicy.canStartAutomaticUpgrade(
            packId: upgrade.packId,
            isRideActive: store.activeRide.isRideActive,
            nowSec: nowSec
        ) else { return }

        autoUpgradePolicy.beginAttempt(packId: upgrade.packId)
        store.atlasMap.locationStatusNotice = "Обновляем офлайн-карту до «\(upgrade.displayName)»…"
        do {
            let result = try await downloadAdapter.resumeDownload(
                packName: upgrade.packId,
                onProgress: nil,
                reportDefaultProgress: false
            )
            if result.isComplete {
                let targetDir = paths.regionPacksDirectoryURL.appendingPathComponent(upgrade.packId, isDirectory: true)
                if FileManager.default.fileExists(atPath: targetDir.appendingPathComponent("basemap.pmtiles").path) {
                    await applyInstalledPack(at: targetDir, to: store, catalogEntry: upgrade)
                    autoUpgradePolicy.markSucceeded()
                } else {
                    autoUpgradePolicy.markFailed(at: Date().timeIntervalSince1970)
                }
            } else {
                autoUpgradePolicy.markFailed(at: Date().timeIntervalSince1970)
            }
            store.atlasMap.activeDownloadProgress = RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(
                reportedProgress: store.atlasMap.activeDownloadProgress,
                hasInstalledPack: mapProvider?.hasInstalledPack == true
            )
            store.atlasMap.locationStatusNotice = nil
        } catch {
            autoUpgradePolicy.markFailed(at: Date().timeIntervalSince1970)
            store.atlasMap.activeDownloadProgress = RegionPackAutoUpgradePolicy.resolvedAtlasDownloadProgress(
                reportedProgress: store.atlasMap.activeDownloadProgress,
                hasInstalledPack: mapProvider?.hasInstalledPack == true
            )
            store.atlasMap.locationStatusNotice = nil
        }
    }

    private func refreshDatabaseSummary(for targetStore: TraVerseUiStore? = nil) async {
        guard let store = targetStore ?? self.store, let storage = atlasStorage else { return }
        if let summary = try? await storage.databaseSummary() {
            store.applyDatabaseSummary(summary)
        }
        mapProvider?.updateMaskedPrivacyZones(runtimeBridge?.activePrivacyZones() ?? [])
        store.refreshTerritoryDashboard()
    }

    private func recalculateTerritoryStats(for targetStore: TraVerseUiStore? = nil) async {
        guard let store = targetStore ?? self.store else { return }
        cameraStatsGeneration &+= 1
        let generation = cameraStatsGeneration
        let storedIds = try? await atlasStorage?.unlockedCellIDs()
        let unlockedSet = Set(storedIds ?? []).union(runtimeBridge?.allUnlockedCellIDs() ?? [])
        if generation == cameraStatsGeneration {
            cameraUnlocked = storedIds.map { Set($0) }
            refreshAtlasCameraInputs(for: store)
        }
        store.updateUnlockedTerritoryStats(
            unlockedHexCount: unlockedSet.count,
            totalHexCount: activePackTotalHexCount
        )
        mapProvider?.updateMaskedPrivacyZones(runtimeBridge?.activePrivacyZones() ?? [])
        store.refreshTerritoryDashboard()
    }

    private func regenerateQuest() async {
        guard let store else { return }
        questVariantIndex += 1
        await computeAndApplyQuest(for: store, variantIndex: questVariantIndex, updatePackMount: false)
    }

    private func computeExactWaypointRoute(
        waypoints: [PlannedWaypoint],
        riderOrigin: RedactedGeoPoint?,
        returnToOrigin: Bool,
        profile: BikeValhallaProfile,
        preferences: TraVerseRoutingPreferences
    ) async -> ExactWaypointComputedRoute? {
        questGeneration &+= 1
        guard let packDirectory = activePackDirectory,
              let bridge = runtimeBridge,
              !waypoints.isEmpty else {
            return nil
        }
        let regionName = activePackDisplayName
        let packId = packDirectory.lastPathComponent
        let bbox = activePackBBox.map {
            RegionPackCatalogBBox(minLon: $0.minLon, minLat: $0.minLat, maxLon: $0.maxLon, maxLat: $0.maxLat)
        }
        return await Task.detached(priority: .userInitiated) {
            try? bridge.computeExactWaypointRoute(
                waypoints: waypoints,
                riderOrigin: riderOrigin,
                activePackBBox: bbox,
                returnToOrigin: returnToOrigin,
                packDirectory: packDirectory,
                packId: packId,
                profile: profile,
                preferences: preferences,
                regionName: regionName
            )
        }.value
    }

    private func computeSmartFogLoop(
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        variantIndex: Int,
        profile: BikeValhallaProfile,
        preferences: TraVerseRoutingPreferences
    ) async -> SmartFogLoopResult? {
        questGeneration &+= 1
        guard let packDirectory = activePackDirectory,
              let bridge = runtimeBridge else {
            return nil
        }
        let regionName = activePackDisplayName
        let packId = packDirectory.lastPathComponent
        let bbox = activePackBBox.map {
            RegionPackCatalogBBox(minLon: $0.minLon, minLat: $0.minLat, maxLon: $0.maxLon, maxLat: $0.maxLat)
        }
        let origin = store?.latestUserLocation ?? activePackCenter
        return await Task.detached(priority: .userInitiated) {
            try? bridge.computeSmartFogLoop(
                riderOrigin: origin,
                activePackBBox: bbox,
                preset: preset,
                strategy: strategy,
                packDirectory: packDirectory,
                packId: packId,
                profile: profile,
                preferences: preferences,
                regionName: regionName,
                variantIndex: variantIndex
            )
        }.value
    }

    private func computeManualRoute(
        waypoints: [RedactedGeoPoint],
        selectedHexes: [ManualSelectedRouteHex],
        returnToOrigin: Bool,
        profile: BikeValhallaProfile
    ) async -> ManualComputedRouteResult? {
        questGeneration &+= 1
        guard let packDirectory = activePackDirectory,
              let bridge = runtimeBridge,
              waypoints.count >= 2 else {
            return nil
        }
        let regionName = activePackDisplayName
        let sectorTitle = ManualHexRoutePlanner.sectorTitle(
            hexCount: selectedHexes.count,
            returnToOrigin: returnToOrigin
        )
        return await Task.detached(priority: .userInitiated) {
            guard let routed = try? bridge.computeQuestPlannedRoute(
                waypoints: waypoints,
                packDirectory: packDirectory,
                profile: profile
            ), routed.count >= 2 else {
                return nil
            }
            let coords = routed.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) }
            let metrics = bridge.computeQuestMetrics(
                for: coords,
                regionName: regionName,
                sectorTitle: sectorTitle,
                profile: profile
            )
            return ManualComputedRouteResult(routePoints: coords, metrics: metrics)
        }.value
    }

    private func isMounted(_ directory: URL) -> Bool {
        mapProvider?.isMounted(directory) == true
    }

    private func publishMountedTitle(to store: TraVerseUiStore) {
        guard let directory = activePackDirectory, isMounted(directory) else { return }
        mapProvider?.presentAtlasTitle(activePackDisplayName) { [weak store] title in
            store?.atlasMap.locationTitle = title
        }
    }

    @discardableResult
    private func computeAndApplyQuest(
        for store: TraVerseUiStore,
        variantIndex: Int,
        updatePackMount: Bool
    ) async -> Bool {
        guard updatePackMount == (pendingMount != nil) else { return false }
        let mount = pendingMount
        guard let packDirectory = mount?.directory ?? activePackDirectory,
              let packCenter = mount?.center ?? activePackCenter,
              let bridge = runtimeBridge else {
            store.atlasMap.isRoutingInProgress = false
            return false
        }
        let bbox = mount == nil ? activePackBBox : mount?.bbox
        let regionName = mount?.title ?? activePackDisplayName
        let originResolution = QuestRouteMetricsCalculator.resolveQuestOrigin(
            userLocation: store.latestUserLocation,
            packBBox: bbox,
            packCenter: packCenter,
            packDisplayName: regionName
        )
        let questCenter = originResolution.origin
        let nativeCore = appGraph?.nativeCore
        let activeProfile = store.bikeGarage.valhallaProfile
        bridge.updateFallbackRidingStyle(store.selectedOnboardingRidingStyle)
        questGeneration &+= 1
        let generation = questGeneration
        let result: ([RedactedGeoPoint], QuestRouteMetrics)? = await Task.detached(priority: .userInitiated) {
            let unlocked = Set(bridge.allUnlockedCellIDs())
            let plan = QuestRouteMetricsCalculator.fogQuestWaypoints(
                center: questCenter,
                bbox: bbox,
                unlockedCells: unlocked,
                nativeCore: nativeCore,
                variantIndex: variantIndex
            )
            let routedPoints = (try? bridge.computeQuestPlannedRoute(
                waypoints: plan.waypoints,
                packDirectory: packDirectory,
                profile: activeProfile
            ))?.map { RedactedGeoPoint(latDeg: $0.lat, lonDeg: $0.lon) } ?? []
            let metrics = bridge.computeQuestMetrics(
                for: routedPoints,
                regionName: regionName,
                sectorTitle: plan.sectorTitle,
                profile: activeProfile
            )
            return (routedPoints, metrics)
        }.value

        guard !store.activeRide.isRideActive,
              ManualHexRoutePlanner.shouldApplyAutoQuestResult(
            updatePackMount: updatePackMount,
            startedGeneration: generation,
            currentGeneration: questGeneration,
            isManualRouteBuilderActive: store.atlasMap.isManualRouteBuilderActive,
            hasManualSelectedHexes: !store.atlasMap.manualSelectedHexes.isEmpty,
            hasExactWaypoints: !store.atlasMap.exactWaypoints.isEmpty,
            hasSmartFogLoop: store.atlasMap.smartLoopSectorTitle != nil
        ) else {
            return false
        }

        if let (routedCoords, metrics) = result {
            if updatePackMount {
                let catalogBBox = bbox.map {
                    RegionPackCatalogBBox(minLon: $0.minLon, minLat: $0.minLat, maxLon: $0.maxLon, maxLat: $0.maxLat)
                }
                guard let mapProvider else { return false }
                do {
                    try mapProvider.mountInstalledPack(
                        packDirectory,
                        center: packCenter,
                        route: routedCoords,
                        packBBox: catalogBBox,
                        refreshWorldRouter: true,
                        catalogEntries: catalogEntries
                    )
                } catch {
                    return false
                }
                guard isMounted(packDirectory) else { return false }
            } else {
                mapProvider?.updateRoute(routedCoords)
            }
            let isOutsidePack: Bool = {
                guard let userLoc = store.latestUserLocation, let bbox else { return false }
                return !QuestRouteMetricsCalculator.isPoint(userLoc, inside: bbox)
            }()
            store.setActiveQuestRoute(routedCoords, totalDistanceMeters: metrics.distanceMeters)
            store.applyQuestMetrics(
                metrics,
                originNotice: originResolution.badgeText,
                isUsingUserLocation: originResolution.isUsingUserLocation,
                isOutsideInstalledPackBounds: isOutsidePack
            )
            return true
        } else {
            store.atlasMap.isRoutingInProgress = false
            return false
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
        let applied = await applyInstalledPack(at: installedDir, to: store, catalogEntry: matchedEntry)
        if !applied {
            // Ensure newly installed pack is visible to composite world router & gazetteer even if mount/quest deferred.
            mapProvider?.refreshWorldTileRouter(catalogEntries: catalogEntries)
            runtimeBridge?.invalidateMultiPackGazetteerIndex()
        }
    }

    @discardableResult
    private func applyInstalledPack(
        at packDirectory: URL,
        to store: TraVerseUiStore,
        catalogEntry: RegionPackCatalogEntry?,
        cachedTitleEntry: RegionPackCatalogEntry? = nil
    ) async -> Bool {
        guard pendingMount == nil else {
            mapProvider?.refreshWorldTileRouter(catalogEntries: catalogEntries)
            runtimeBridge?.invalidateMultiPackGazetteerIndex()
            return false
        }
        demProvider?.invalidateSnapshot()
        let resolvedBBox: (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)?
        if let bbox = catalogEntry?.bbox {
            resolvedBBox = (bbox.minLat, bbox.maxLat, bbox.minLon, bbox.maxLon)
        } else {
            resolvedBBox = Self.packBBox(at: packDirectory)
        }
        let center: RedactedGeoPoint
        if let bbox = resolvedBBox {
            center = RedactedGeoPoint(
                latDeg: (bbox.minLat + bbox.maxLat) / 2.0,
                lonDeg: (bbox.minLon + bbox.maxLon) / 2.0
            )
        } else {
            center = LiveMapLibreViewportProvider.defaultOverviewCenter
        }

        let packName = RegionPackDisplayNameResolver.localizedName(
            packId: packDirectory.lastPathComponent,
            fallback: catalogEntry?.displayName
        )
        let title = RegionPackDisplayNameResolver.installedTitle(
            in: packDirectory, entry: catalogEntry ?? cachedTitleEntry
        )
        pendingMount = PackMount(directory: packDirectory, center: center, bbox: resolvedBBox, title: title)
        runtimeBridge?.updateInstalledPackDirectory(packDirectory)
        if store.atlasMap.isManualRouteBuilderActive
            || !store.atlasMap.manualSelectedHexes.isEmpty
            || !store.atlasMap.exactWaypoints.isEmpty
            || store.atlasMap.smartLoopSectorTitle != nil {
            store.clearExactRoute(restoreAutoQuest: false)
            store.clearManualRoute(restoreAutoQuest: false)
            store.atlasMap.isManualRouteBuilderActive = false
        }
        let applied = await computeAndApplyQuest(for: store, variantIndex: questVariantIndex, updatePackMount: true)
        pendingMount = nil
        guard applied, isMounted(packDirectory) else {
            runtimeBridge?.updateInstalledPackDirectory(activePackDirectory)
            mapProvider?.refreshWorldTileRouter(catalogEntries: catalogEntries)
            runtimeBridge?.invalidateMultiPackGazetteerIndex()
            return false
        }
        activePackDirectory = packDirectory
        activePackBBox = resolvedBBox
        activePackCenter = center
        let latest = catalogEntries.first { $0.packId == packDirectory.lastPathComponent }
        activePackDisplayName = latest.map {
            RegionPackDisplayNameResolver.installedTitle(in: packDirectory, entry: $0)
        } ?? title
        runtimeBridge?.updateCatalogEntriesForGazetteer(catalogEntries)
        // Lazily build/load per-pack gazetteer_v1-<gen>.bin off main thread (isExcludedFromBackup = true).
        let bridgeForGazetteer = runtimeBridge
        Task.detached(priority: .utility) { [weak store] in
            let sources = bridgeForGazetteer?.ensureMultiPackGazetteerSources() ?? []
            let hasEntries = sources.contains { !$0.entries.isEmpty }
            await MainActor.run {
                store?.handleGazetteerWarmupCompleted(isReady: hasEntries)
            }
        }
        publishMountedTitle(to: store)
        store.atlasMap.activePackName = packName
        store.atlasMap.activeDownloadProgress = 1.0
        store.atlasMap.hasOfflineDownloadInterruption = false
        if let entry = catalogEntry {
            activePackTotalBytes = entry.totalBytes
            store.activePackTotalBytes = entry.totalBytes
            store.atlasMap.activePackSizeLabel = Self.formatMegabytes(entry.totalBytes)
            store.atlasMap.activePackVersion = entry.epoch
        }

        let totalHexCount = catalogEntry?.hexCount ?? Self.manifestHexCount(at: packDirectory) ?? activePackTotalHexCount ?? 1
        activePackTotalHexCount = totalHexCount
        store.activeRegionPackTotalHexCount = totalHexCount
        syncRegionPackManagerState(for: store)
        store.refreshSavedRoutes()
        await recalculateTerritoryStats(for: store)
        await refreshDatabaseSummary(for: store)
        store.reloadTerritoryCells()
        store.refreshTerritoryDashboard()
        return isMounted(packDirectory) && activePackDirectory == packDirectory
    }

    private func installedRegionPackDescriptorsSnapshot() -> [InstalledRegionPackDescriptor] {
        guard let packsRoot = storagePaths?.regionPacksDirectoryURL else { return [] }
        let installedDirs = LiveMapLibreViewportProvider.installedPackDirectories(in: packsRoot)
        return installedDirs.map { dir in
            let packId = dir.lastPathComponent
            let catalogEntry = catalogEntries.first(where: { $0.packId == packId })
            let totalHexes = demProvider?.totalRideableHexCount(packId: packId)
                ?? catalogEntry?.hexCount
                ?? Self.manifestHexCount(at: dir)
                ?? 0
            let resolvedBBox: RegionPackCatalogBBox?
            if let entryBBox = catalogEntry?.bbox {
                resolvedBBox = entryBBox
            } else if let manifestBBox = Self.packBBox(at: dir) {
                resolvedBBox = RegionPackCatalogBBox(
                    minLon: manifestBBox.minLon,
                    minLat: manifestBBox.minLat,
                    maxLon: manifestBBox.maxLon,
                    maxLat: manifestBBox.maxLat
                )
            } else {
                resolvedBBox = nil
            }
            return InstalledRegionPackDescriptor(
                packId: packId,
                totalRideableHexCount: totalHexes,
                bbox: resolvedBBox,
                displayName: RegionPackDisplayNameResolver.installedTitle(in: dir, entry: catalogEntry),
                installedBBox: RegionPackDisplayNameResolver.installedBBox(in: dir)
            )
        }
    }

    private func refreshAtlasCameraInputs(for store: TraVerseUiStore) {
        guard let root = storagePaths?.regionPacksDirectoryURL else { return }
        let installed = installedRegionPackDescriptorsSnapshot()
        let installedIDs = Set(installed.map(\.packId))
        var packs: [IosAtlasPack] = []
        for pack in installed {
            let directory = root.appendingPathComponent(pack.packId)
            guard mapProvider?.isUsableInstalledPack(pack.packId) == true,
                  let bbox = Self.packBBox(at: directory) else { continue }
            let entry = catalogEntries.first { $0.packId == pack.packId }
            let verified = entry.flatMap { item -> String? in
                let file = directory.appendingPathComponent("manifest.json")
                guard let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                      size > 0, size <= RegionPackCatalogClient.maxCatalogBytes,
                      let data = try? Data(contentsOf: file), data.count == size,
                      AtlasBackupPreconditionValidator.sha256Hex(of: data) == item.manifestSha256 else { return nil }
                return item.displayName
            }
            let usable = pack.totalRideableHexCount > 0
                && Self.manifestHexCount(at: directory) == pack.totalRideableHexCount
                && demProvider?.totalRideableHexCount(packId: pack.packId) == pack.totalRideableHexCount
            let opened = usable ? cameraUnlocked.flatMap {
                demProvider?.countUnlockedHexesInPack(packId: pack.packId, unlockedHexIds: $0)
            } : nil
            packs.append(IosAtlasPack(
                packId: pack.packId,
                displayName: RegionPackDisplayNameResolver.localizedName(packId: pack.packId, fallback: verified ?? "Офлайн-карта"),
                minLat: bbox.minLat, maxLat: bbox.maxLat, minLon: bbox.minLon, maxLon: bbox.maxLon,
                sizeBytes: 0, installed: true, total: usable ? Int64(pack.totalRideableHexCount) : 0,
                unlocked: opened.flatMap { Int32(exactly: $0) }.map { KotlinInt(int: $0) }, downloadProgress: nil
            ))
        }
        for entry in catalogEntries where !installedIDs.contains(entry.packId) {
            let bbox = entry.bbox
            guard (try? bbox.validate()) != nil else { continue }
            let download = store.regionPackManager.packs.first { $0.packId == entry.packId && $0.isDownloading }
            packs.append(IosAtlasPack(
                packId: entry.packId,
                displayName: RegionPackDisplayNameResolver.localizedName(packId: entry.packId, fallback: entry.displayName),
                minLat: bbox.minLat, maxLat: bbox.maxLat, minLon: bbox.minLon, maxLon: bbox.maxLon,
                sizeBytes: entry.totalBytes, installed: false, total: Int64(entry.hexCount), unlocked: nil,
                downloadProgress: download.map { KotlinDouble(double: $0.downloadFraction) }
            ))
        }
        atlasCamera.replaceInputs(packs, global: cameraUnlocked?.count)
    }

    private func syncRegionPackManagerState(for targetStore: TraVerseUiStore? = nil) {
        guard let store = targetStore ?? self.store,
              let packsRoot = storagePaths?.regionPacksDirectoryURL else { return }
        let installedDirs = LiveMapLibreViewportProvider.installedPackDirectories(in: packsRoot)
        let installedIds = Set(installedDirs.map(\.lastPathComponent))
        store.configureRegionPackCatalog(
            entries: catalogEntries,
            installedPackIds: installedIds,
            activePackId: activePackDirectory?.lastPathComponent
        )
        refreshAtlasCameraInputs(for: store)
    }

    private func setManuallySelectedPackId(_ packId: String?) {
        manuallySelectedPackId = packId
        if let packId, RegionPackPathValidator.isValidPackID(packId) {
            UserDefaults.standard.set(packId, forKey: Self.manuallySelectedPackIdKey)
        } else {
            UserDefaults.standard.removeObject(forKey: Self.manuallySelectedPackIdKey)
        }
    }

    private func downloadManagedRegionPack(
        packId: String,
        onProgress: @escaping @MainActor (Double) -> Void
    ) async throws -> Bool {
        guard let downloadAdapter = regionPackDownloadAdapter else { return false }
        let result = try await downloadAdapter.resumeDownload(
            packName: packId,
            onProgress: { fraction in
                Task { @MainActor in onProgress(fraction) }
            },
            reportDefaultProgress: false
        )
        if result.isComplete {
            setManuallySelectedPackId(packId)
            await handleRegionPackInstalled(packKey: packId)
            return true
        }
        return false
    }

    private func activateManagedRegionPack(packId: String) async -> Bool {
        guard let paths = storagePaths, let store else { return false }
        guard RegionPackPathValidator.isValidPackID(packId) else { return false }
        let targetDir = paths.regionPacksDirectoryURL.appendingPathComponent(packId, isDirectory: true)
        guard FileManager.default.fileExists(atPath: targetDir.appendingPathComponent("basemap.pmtiles").path) else {
            return false
        }
        let entry = catalogEntries.first(where: { $0.packId == packId })
        guard await applyInstalledPack(at: targetDir, to: store, catalogEntry: entry) else { return false }
        setManuallySelectedPackId(packId)
        return true
    }

    private func deleteManagedRegionPack(packId: String) async -> Bool {
        guard let paths = storagePaths,
              RegionPackPathValidator.isValidPackID(packId) else { return false }
        // INVARIANT: cancel and await any in-flight download for packId before deleting files so atomic swap never races with deletion.
        await regionPackDownloadAdapter?.cancelDownload(packName: packId, cleanupPartial: true)
        let root = paths.regionPacksDirectoryURL.resolvingSymlinksInPath().standardizedFileURL
        let target = root.appendingPathComponent(packId, isDirectory: true).resolvingSymlinksInPath().standardizedFileURL
        guard target.deletingLastPathComponent().path == root.path else { return false }
        do {
            if FileManager.default.fileExists(atPath: target.path) {
                try FileManager.default.removeItem(at: target)
            }
            demProvider?.invalidateSnapshot()
            _ = runtimeBridge?.evictDeletedPackGazetteers()
            mapProvider?.refreshWorldTileRouter(catalogEntries: catalogEntries)
            if manuallySelectedPackId == packId {
                setManuallySelectedPackId(nil)
            }
            let wasActive = (activePackDirectory?.lastPathComponent == packId)
            if wasActive {
                if let store,
                   let fallbackDir = LiveMapLibreViewportProvider.bestInstalledPackDirectory(
                       in: root,
                       for: store.latestUserLocation
                   ) {
                    let fallbackEntry = catalogEntries.first(where: { $0.packId == fallbackDir.lastPathComponent })
                    await applyInstalledPack(at: fallbackDir, to: store, catalogEntry: fallbackEntry)
                    return true
                }
                activePackDirectory = nil
                activePackBBox = nil
                activePackCenter = nil
                runtimeBridge?.updateInstalledPackDirectory(nil)
                mapProvider?.unmountInstalledPack()
            }
            syncRegionPackManagerState()
            store?.refreshTerritoryDashboard()
            return true
        } catch {
            return false
        }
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

    private static func packBBox(at packDirectory: URL) -> (minLat: Double, maxLat: Double, minLon: Double, maxLon: Double)? {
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
        return (bbox.min_lat, bbox.max_lat, bbox.min_lon, bbox.max_lon)
    }

    private static func packCenter(at packDirectory: URL) -> RedactedGeoPoint? {
        guard let bbox = packBBox(at: packDirectory) else { return nil }
        return RedactedGeoPoint(
            latDeg: (bbox.minLat + bbox.maxLat) / 2.0,
            lonDeg: (bbox.minLon + bbox.maxLon) / 2.0
        )
    }
}
