import Foundation
import MapFogEngine
import TraVerseAppCore
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

public final class TraVerseLiveScreenPort: AtlasMapScreenPort, ActiveRideHudScreenPort, PostRideSummaryScreenPort,
    BulkImportScreenPort, PrivacyZoneScreenPort, BikeGarageScreenPort, PaywallScreenPort, @unchecked Sendable {
    public let screenIdentifier: String
    private let lock = NSLock()
    private var cleared = false
    private let onClearRoute: (@Sendable () -> Void)?
    private let onPauseRide: (@Sendable () -> Void)?
    private let onResumeRide: (@Sendable () -> Void)?
    private let onFinishRide: (@Sendable () -> Void)?
    private let onLoadPaywall: (@Sendable (Bool) -> Void)?
    private let onRestorePurchases: (@Sendable () -> Void)?
    private let onLoadGarage: (@Sendable () -> Void)?
    private let onRecalculateMileage: (@Sendable () -> Void)?

    public init(
        id: String,
        onClearRoute: (@Sendable () -> Void)? = nil,
        onPauseRide: (@Sendable () -> Void)? = nil,
        onResumeRide: (@Sendable () -> Void)? = nil,
        onFinishRide: (@Sendable () -> Void)? = nil,
        onLoadPaywall: (@Sendable (Bool) -> Void)? = nil,
        onRestorePurchases: (@Sendable () -> Void)? = nil,
        onLoadGarage: (@Sendable () -> Void)? = nil,
        onRecalculateMileage: (@Sendable () -> Void)? = nil
    ) {
        self.screenIdentifier = id
        self.onClearRoute = onClearRoute
        self.onPauseRide = onPauseRide
        self.onResumeRide = onResumeRide
        self.onFinishRide = onFinishRide
        self.onLoadPaywall = onLoadPaywall
        self.onRestorePurchases = onRestorePurchases
        self.onLoadGarage = onLoadGarage
        self.onRecalculateMileage = onRecalculateMileage
    }

    public var isCleared: Bool { lock.withLock { cleared } }
    public func clear() { lock.withLock { cleared = true } }
    public func loadAtlas() {}
    public func refreshTerritory() {}
    public func clearRoute() { onClearRoute?() }
    public func pauseRide() { onPauseRide?() }
    public func resumeRide() { onResumeRide?() }
    public func finishRide() { onFinishRide?() }
    public func confirmExport() {}
    public func clearExportPreview() {}
    public func cancelImport() {}
    public func reset() {}
    public func loadZones() {}
    public func loadGarage() { onLoadGarage?() }
    public func recalculateMileage() { onRecalculateMileage?() }
    public func load(isRideActive: Bool) { onLoadPaywall?(isRideActive) }
    public func refreshEntitlement(isRideActive: Bool) { onLoadPaywall?(isRideActive) }
    public func restorePurchases() { onRestorePurchases?() }
}

public final class TraVerseLiveRuntimeBridge: TraVerseKmpIntentForwarding, RecoveredWalRidePersisting, @unchecked Sendable {
    private enum PostRideOverrideTarget: Sendable {
        case recordedRide(RecoveredWalRide, title: String?, questId: String?, bikeId: String?)
        case importedActivity(ImportedActivity, rideId: String, startedAtMs: Int64, endedAtMs: Int64)
    }

    private let lock = NSLock()
    private let routingLock = NSLock()
    private let persistence: any AtlasRidePersistencePort
    private let riderID: String
    private let nativeCore: any NativeCoreBridging
    private let walRecorder: LiveWalRideRecorder
    private let demProvider: RegionPackDemProvider?
    private let elevationProvider: NativeElevationProvider?
    private let billingAdapter: LiveRevenueCatBillingAdapter?
    private var healthKitWriteBackPort: (any TraVerseHealthKitWriteBackPort)?
    private weak var pauseController: (any RideRecordingPauseControlling)?
    private weak var store: TraVerseUiStore?

    private struct CachedIosPackGazetteer: Sendable {
        let binURL: URL
        let activeBasemapPath: String
        let pmtilesSize: UInt64
        let pmtilesMtimeSeconds: Int64
        let pmtilesMtimeNanoseconds: Int64
        let releaseGeneration: UUID?
        let source: PackGazetteerSource
        let singlePackEngine: OfflineGazetteerSearchEngine
    }

    private var installedPackDirectory: URL?
    private var regionPacksRoot: URL?
    private var gazetteerCatalogEntriesById: [String: RegionPackCatalogEntry] = [:]
    // Unlocks change atlasRouteRevision without changing the graph selected for a ride.
    private var packSelectionGeneration: UInt64 = 0
    private var activeRideTitle: String?
    private var activeRideQuestId: String?
    private var selectedBikeId: String?
    private var activeRideBikeId: String?
    private var isPaused = false
    private var lastFix: NativeTrackPoint?
    private var activeDistanceMeters: Double = 0
    private var activeElapsedMs: Int64 = 0
    private var lastFinalizedActiveElapsedMs: Int64 = 0
    private var activeElevationGainMeters: Double = 0
    private var lastValidAltitudeMeters: Double?
    private var isRideSessionActive = false
    private var phoneOwnsGuidance = false
    private var navigationSessionGeneration: UInt64 = 0
    private var activeAutoRerouteTask: Task<Void, Never>?
    private var activeCells = Set<UInt64>()
    private var liveSessionCellInputs: [FogCellInput] = []
    private var liveSessionTrackPoints: [RedactedGeoPoint] = []
    private var lastPublishedLiveCellCount: Int = 0
    private var rideBaselineCells = Set<UInt64>()
    private var atlasRouteRevision: Int64 = 0
    private var unlockedCells = Set<UInt64>() {
        didSet { if oldValue != unlockedCells { atlasRouteRevision &+= 1 } }
    }
    private var persistedPrivacyZones: [PersistedPrivacyZone] = [] {
        didSet { if oldValue != persistedPrivacyZones { atlasRouteRevision &+= 1 } }
    }
    private var cachedBikes: [PersistedBikeWithMileage] = []
    private var garageRevision: UInt64 = 0
    private var activeOverrideTarget: PostRideOverrideTarget?
    private var currentPlannedRoute: [NativeTrackPoint] = []
    private var currentPlannedManeuvers: [NativeOdinManeuver] = []
    private var currentPlannedRouteCoords: [RedactedGeoPoint] = []
    private var currentExtractedManeuvers: [RouteManeuver] = []
    private var currentRouteAlongMeters: Double?
    private var currentRoutingPreferences: TraVerseRoutingPreferences = .default
    private struct CachedMergedGazetteerSearchEngine: Sendable {
        let packSetSignature: String
        let localPackIds: [String]
        let engine: OfflineGazetteerSearchEngine
    }

    private let autoPauseDetector = RideAutoPauseDetector(enabled: true)
    private let offRouteEngine = OffRouteAutoRerouteEngine()
    private var cachedPackGazetteers: [String: CachedIosPackGazetteer] = [:]
    private var cachedMergedGazetteerEngine: (signature: String, engine: OfflineGazetteerSearchEngine)?
    private var cachedMergedSearchEngine: CachedMergedGazetteerSearchEngine?
    private var gazetteerIndexDirty = true
    private var gazetteerWarmupInFlight = false
    private var pendingGazetteerWarmupCallback: (@Sendable (Bool) -> Void)?
    private var gazetteerDiskScanCount = 0
    private var gazetteerEngineMergeCount = 0
    private var _lastDescentOverrideError: String?

    public init(
        persistence: any AtlasRidePersistencePort,
        riderID: String,
        nativeCore: any NativeCoreBridging,
        walRecorder: LiveWalRideRecorder,
        demProvider: RegionPackDemProvider? = nil,
        elevationProvider: NativeElevationProvider? = nil,
        billingAdapter: LiveRevenueCatBillingAdapter? = nil,
        healthKitWriteBackPort: (any TraVerseHealthKitWriteBackPort)? = nil,
        pauseController: (any RideRecordingPauseControlling)? = nil,
        installedPackDirectory: URL? = nil,
        regionPacksRoot: URL? = nil
    ) {
        self.persistence = persistence
        self.riderID = riderID
        self.nativeCore = nativeCore
        self.walRecorder = walRecorder
        self.demProvider = demProvider
        self.elevationProvider = elevationProvider
        self.billingAdapter = billingAdapter
        self.healthKitWriteBackPort = healthKitWriteBackPort
        self.pauseController = pauseController
        self.installedPackDirectory = installedPackDirectory
        self.regionPacksRoot = regionPacksRoot?.resolvingSymlinksInPath().standardizedFileURL
    }

    public func attachHealthKitWriteBack(_ port: any TraVerseHealthKitWriteBackPort) {
        lock.withLock {
            healthKitWriteBackPort = port
        }
    }

    public func attachPauseController(_ controller: any RideRecordingPauseControlling) {
        lock.withLock {
            pauseController = controller
        }
    }

    public func loadPersistedState() throws {
        let loadedCells = try persistence.unlockedCellIDsSync()
        let loadedZones = try persistence.activePrivacyZonesSync()
        let loadedBikes = (try? persistence.listBikesWithMileageSync()) ?? []
        lock.withLock {
            unlockedCells = Set(loadedCells)
            persistedPrivacyZones = loadedZones
            cachedBikes = loadedBikes
        }
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
    }

    private func invalidateActiveAutoRerouteLocked() {
        navigationSessionGeneration &+= 1
        activeAutoRerouteTask?.cancel()
        activeAutoRerouteTask = nil
        offRouteEngine.cancelInFlight()
    }

    private func isRerouteGenerationStillCurrent(_ expectedGeneration: UInt64, expectedPackPath: String) -> Bool {
        lock.withLock {
            isRideSessionActive
                && navigationSessionGeneration == expectedGeneration
                && installedPackDirectory?.standardizedFileURL.path == expectedPackPath
        }
    }

    public func updateInstalledPackDirectory(_ directory: URL?) {
        let packChanged: Bool = lock.withLock {
            let changed = installedPackDirectory?.standardizedFileURL != directory?.standardizedFileURL
            if changed {
                packSelectionGeneration += 1
                invalidateActiveAutoRerouteLocked()
                currentPlannedRoute = []
                currentPlannedManeuvers = []
                currentPlannedRouteCoords = []
                currentExtractedManeuvers = []
                currentRouteAlongMeters = nil
                offRouteEngine.reset()
                cachedMergedGazetteerEngine = nil
                cachedMergedSearchEngine = nil
                gazetteerIndexDirty = true
            }
            installedPackDirectory = directory
            atlasRouteRevision &+= 1
            return changed
        }
        if packChanged {
            // INVARIANT: Evict cached 16 MiB Valhalla actor immediately on pack switch so RAM never holds >1 actor.
            nativeCore.evictCachedRouteActor()
            let storeRef = lock.withLock { store }
            Task { @MainActor in storeRef?.revokePhoneGuidance() }
        }
    }

    public func setAutoPauseEnabled(_ enabled: Bool) {
        lock.withLock {
            autoPauseDetector.setEnabled(enabled)
        }
    }

    public func isAutoPauseEnabled() -> Bool {
        lock.withLock { autoPauseDetector.enabled }
    }

    public func updateRegionPacksRoot(_ root: URL?) {
        lock.withLock {
            let normalized = root?.resolvingSymlinksInPath().standardizedFileURL
            if regionPacksRoot != normalized {
                regionPacksRoot = normalized
                cachedPackGazetteers.removeAll()
                cachedMergedGazetteerEngine = nil
                cachedMergedSearchEngine = nil
                gazetteerIndexDirty = true
            }
        }
    }

    public func updateCatalogEntriesForGazetteer(_ entries: [RegionPackCatalogEntry]) {
        lock.withLock {
            var map: [String: RegionPackCatalogEntry] = [:]
            map.reserveCapacity(entries.count)
            for entry in entries {
                map[entry.packId] = entry
            }
            gazetteerCatalogEntriesById = map
            gazetteerIndexDirty = true
        }
    }

    public func invalidateMultiPackGazetteerIndex() {
        lock.withLock {
            cachedMergedGazetteerEngine = nil
            cachedMergedSearchEngine = nil
            gazetteerIndexDirty = true
        }
    }

    public var isMultiPackGazetteerDirty: Bool {
        lock.withLock { gazetteerIndexDirty }
    }

    public func scheduleBackgroundGazetteerRefreshIfNeeded(
        onComplete: (@Sendable (Bool) -> Void)? = nil
    ) {
        let shouldLaunch: Bool = lock.withLock {
            guard gazetteerIndexDirty else { return false }
            if let onComplete {
                pendingGazetteerWarmupCallback = onComplete
            }
            guard !gazetteerWarmupInFlight else { return false }
            gazetteerWarmupInFlight = true
            return true
        }
        guard shouldLaunch else { return }
        Task.detached(priority: .utility) { [weak self] in
            guard let self else { return }
            let sources = self.ensureMultiPackGazetteerSources()
            let ready = sources.contains { !$0.entries.isEmpty }
            let callback: (@Sendable (Bool) -> Void)? = self.lock.withLock {
                self.gazetteerWarmupInFlight = false
                let pending = self.pendingGazetteerWarmupCallback
                self.pendingGazetteerWarmupCallback = nil
                return pending
            }
            callback?(ready)
        }
    }

    public func cachedPackGazetteerIdsSnapshot() -> Set<String> {
        lock.withLock { Set(cachedPackGazetteers.keys) }
    }

    public func gazetteerCacheDiagnosticsForTesting() -> (diskScans: Int, engineMerges: Int, cachedPackCount: Int) {
        lock.withLock {
            (gazetteerDiskScanCount, gazetteerEngineMergeCount, cachedPackGazetteers.count)
        }
    }

    @discardableResult
    public func evictDeletedPackGazetteers(in rootOverride: URL? = nil) -> Set<String> {
        guard let root = resolvedRegionPacksRoot(override: rootOverride) else {
            return lock.withLock {
                let removed = Set(cachedPackGazetteers.keys)
                if !removed.isEmpty {
                    cachedPackGazetteers.removeAll()
                    cachedMergedGazetteerEngine = nil
                    cachedMergedSearchEngine = nil
                }
                gazetteerIndexDirty = true
                return removed
            }
        }
        let validIds = Set(
            LiveMapLibreViewportProvider.installedPackDirectories(in: root).map(\.lastPathComponent)
        )
        return lock.withLock {
            let staleIds = Set(cachedPackGazetteers.keys).subtracting(validIds)
            if !staleIds.isEmpty {
                for id in staleIds {
                    cachedPackGazetteers.removeValue(forKey: id)
                }
                cachedMergedGazetteerEngine = nil
                cachedMergedSearchEngine = nil
            }
            return staleIds
        }
    }

    public func ensureMultiPackGazetteerSources(
        in rootOverride: URL? = nil,
        catalogEntries: [RegionPackCatalogEntry]? = nil
    ) -> [PackGazetteerSource] {
        guard let root = resolvedRegionPacksRoot(override: rootOverride) else { return [] }
        lock.withLock { gazetteerDiskScanCount &+= 1 }
        let catalogById: [String: RegionPackCatalogEntry] = {
            if let catalogEntries {
                var map: [String: RegionPackCatalogEntry] = [:]
                for entry in catalogEntries { map[entry.packId] = entry }
                return map
            }
            return lock.withLock { gazetteerCatalogEntriesById }
        }()

        let validDirs = LiveMapLibreViewportProvider
            .installedPackDirectories(in: root)
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
        let validIds = Set(validDirs.map(\.lastPathComponent))

        // INVARIANT: ADR-0009 §3.1 — evict deleted packs immediately so stale results vanish from offline search.
        lock.withLock {
            let staleIds = cachedPackGazetteers.keys.filter { !validIds.contains($0) }
            if !staleIds.isEmpty {
                for staleId in staleIds {
                    cachedPackGazetteers.removeValue(forKey: staleId)
                }
                cachedMergedGazetteerEngine = nil
                cachedMergedSearchEngine = nil
            }
        }

        var sources: [PackGazetteerSource] = []
        sources.reserveCapacity(validDirs.count)
        var allLoadedCleanly = true
        for dir in validDirs {
            let packId = dir.lastPathComponent
            if let cached = loadOrReusePackGazetteer(
                packDirectory: dir,
                regionPacksRoot: root,
                catalogEntry: catalogById[packId]
            ) {
                sources.append(cached.source)
            } else {
                allLoadedCleanly = false
            }
        }
        if rootOverride == nil && catalogEntries == nil {
            lock.withLock {
                // Keep dirty if any pack failed transiently so a later refresh can recover.
                gazetteerIndexDirty = !allLoadedCleanly
            }
        }
        return sources
    }

    public func multiPackGazetteerMacroEntries(
        in rootOverride: URL? = nil,
        catalogEntries: [RegionPackCatalogEntry]? = nil
    ) -> [GazetteerEntry] {
        let sources: [PackGazetteerSource]
        if rootOverride == nil && catalogEntries == nil {
            let (dirty, cached) = lock.withLock {
                (gazetteerIndexDirty, cachedPackGazetteers.values.sorted { $0.source.packId < $1.source.packId }.map(\.source))
            }
            sources = (!dirty && !cached.isEmpty) ? cached : ensureMultiPackGazetteerSources()
        } else {
            sources = ensureMultiPackGazetteerSources(in: rootOverride, catalogEntries: catalogEntries)
        }
        if !sources.isEmpty {
            return IosMultiPackGazetteer.macroPlaceEntries(packs: sources)
        }
        return ensureGazetteerEngine().macroPlaceEntries()
    }

    public func searchMultiPackGazetteer(
        query: String,
        cameraCenter: RedactedGeoPoint? = nil,
        limit: Int = OfflineGazetteerSearchEngine.defaultMaxResults,
        maxLocalPacks: Int = IosMultiPackGazetteer.maxLocalPacks,
        in rootOverride: URL? = nil,
        catalogEntries: [RegionPackCatalogEntry]? = nil,
        refreshFromDisk: Bool = false,
        allowSynchronousWarmup: Bool = true,
        exploredResolver: ((RedactedGeoPoint) -> Bool?)? = nil
    ) -> [GazetteerSearchResult] {
        guard !OfflineGazetteerSearchEngine.normalize(query).isEmpty else { return [] }

        let useCachedFastPath = (rootOverride == nil && catalogEntries == nil && !refreshFromDisk)
        if useCachedFastPath {
            let isDirty = lock.withLock { gazetteerIndexDirty }
            if isDirty && allowSynchronousWarmup {
                _ = ensureMultiPackGazetteerSources()
            }
            let snapshot: (sources: [PackGazetteerSource], signature: String) = lock.withLock {
                let sorted = cachedPackGazetteers.values.sorted { $0.source.packId < $1.source.packId }
                let sources = sorted.map(\.source)
                let sig = sorted.map {
                    "\($0.source.packId)|\($0.binURL.path)|\($0.activeBasemapPath)|\($0.pmtilesSize)|\($0.pmtilesMtimeSeconds).\($0.pmtilesMtimeNanoseconds)|\($0.releaseGeneration?.uuidString ?? "legacy")"
                }.joined(separator: ";")
                return (sources, sig)
            }
            if !snapshot.sources.isEmpty {
                let localPackIds = IosMultiPackGazetteer.selectNearestPackIds(
                    snapshot.sources,
                    cameraCenter: cameraCenter,
                    maxLocalPacks: maxLocalPacks
                )
                let engine: OfflineGazetteerSearchEngine
                if let cached = lock.withLock({ cachedMergedSearchEngine }),
                   cached.packSetSignature == snapshot.signature,
                   cached.localPackIds == localPackIds {
                    engine = cached.engine
                } else {
                    let built: OfflineGazetteerSearchEngine
                    if snapshot.sources.count == 1,
                       let onlyId = snapshot.sources.first?.packId,
                       maxLocalPacks >= 1,
                       let single = lock.withLock({ cachedPackGazetteers[onlyId]?.singlePackEngine }) {
                        built = single
                    } else {
                        built = IosMultiPackGazetteer.buildEngine(
                            packs: snapshot.sources,
                            cameraCenter: cameraCenter,
                            maxLocalPacks: maxLocalPacks
                        )
                    }
                    lock.withLock {
                        cachedMergedSearchEngine = CachedMergedGazetteerSearchEngine(
                            packSetSignature: snapshot.signature,
                            localPackIds: localPackIds,
                            engine: built
                        )
                        gazetteerEngineMergeCount &+= 1
                    }
                    engine = built
                }
                return engine.search(
                    query: query,
                    cameraCenter: cameraCenter,
                    limit: limit,
                    exploredResolver: exploredResolver
                )
            }
            guard allowSynchronousWarmup else { return [] }
        }

        let sources = ensureMultiPackGazetteerSources(in: rootOverride, catalogEntries: catalogEntries)
        if !sources.isEmpty {
            let built = IosMultiPackGazetteer.buildEngine(
                packs: sources,
                cameraCenter: cameraCenter,
                maxLocalPacks: maxLocalPacks
            )
            lock.withLock { gazetteerEngineMergeCount &+= 1 }
            return built.search(
                query: query,
                cameraCenter: cameraCenter,
                limit: limit,
                exploredResolver: exploredResolver
            )
        }
        return ensureGazetteerEngine().search(
            query: query,
            cameraCenter: cameraCenter,
            limit: limit,
            exploredResolver: exploredResolver
        )
    }

    public func ensureGazetteerEngine(for packDirectory: URL? = nil) -> OfflineGazetteerSearchEngine {
        if let explicitDir = packDirectory {
            let packId = explicitDir.lastPathComponent
            let catalogEntry = lock.withLock { gazetteerCatalogEntriesById[packId] }
            let root = explicitDir.resolvingSymlinksInPath().standardizedFileURL.deletingLastPathComponent()
            if let cached = loadOrReusePackGazetteer(
                packDirectory: explicitDir,
                regionPacksRoot: root,
                catalogEntry: catalogEntry
            ) {
                return cached.singlePackEngine
            }
            return loadUnindexedSinglePackGazetteerFallback(for: explicitDir)
        }

        if let root = resolvedRegionPacksRoot(override: nil) {
            let sources = ensureMultiPackGazetteerSources(in: root)
            if sources.count == 1, let onlyPackId = sources.first?.packId,
               let cached = lock.withLock({ cachedPackGazetteers[onlyPackId] }) {
                return cached.singlePackEngine
            }
            if !sources.isEmpty {
                let signature = lock.withLock {
                    sources.compactMap { src -> String? in
                        guard let c = cachedPackGazetteers[src.packId] else { return nil }
                        return "\(src.packId)|\(c.binURL.path)|\(c.activeBasemapPath)|\(c.pmtilesSize)|\(c.pmtilesMtimeSeconds).\(c.pmtilesMtimeNanoseconds)|\(c.releaseGeneration?.uuidString ?? "legacy")"
                    }.joined(separator: ";")
                }
                if let existing = lock.withLock({
                    cachedMergedGazetteerEngine?.signature == signature ? cachedMergedGazetteerEngine?.engine : nil
                }) {
                    return existing
                }
                let built = IosMultiPackGazetteer.buildEngine(packs: sources, cameraCenter: nil)
                lock.withLock {
                    cachedMergedGazetteerEngine = (signature, built)
                }
                return built
            }
        }

        if let fallbackDir = lock.withLock({ installedPackDirectory }) {
            return loadUnindexedSinglePackGazetteerFallback(for: fallbackDir)
        }
        return OfflineGazetteerSearchEngine()
    }

    private func resolvedRegionPacksRoot(override: URL?) -> URL? {
        if let override {
            return override.resolvingSymlinksInPath().standardizedFileURL
        }
        return lock.withLock {
            regionPacksRoot ?? installedPackDirectory?.resolvingSymlinksInPath().standardizedFileURL.deletingLastPathComponent()
        }
    }

    private static func isSafeRegularFileOrAbsent(at url: URL, parentDirectory: URL) -> Bool {
        var st = stat()
        if lstat(url.path, &st) != 0 {
            return errno == ENOENT
        }
        guard (st.st_mode & mode_t(S_IFMT)) == mode_t(S_IFREG) else {
            return false
        }
        let resolved = url.resolvingSymlinksInPath().standardizedFileURL
        return resolved.deletingLastPathComponent().path == parentDirectory.path
            && resolved.lastPathComponent == url.lastPathComponent
    }

    private static func isSafeExistingRegularFile(at url: URL, parentDirectory: URL) -> Bool {
        var st = stat()
        guard lstat(url.path, &st) == 0,
              (st.st_mode & mode_t(S_IFMT)) == mode_t(S_IFREG),
              st.st_size > 0 else {
            return false
        }
        let resolved = url.resolvingSymlinksInPath().standardizedFileURL
        return resolved.deletingLastPathComponent().path == parentDirectory.path
            && resolved.lastPathComponent == url.lastPathComponent
    }

    private func loadOrReusePackGazetteer(
        packDirectory: URL,
        regionPacksRoot: URL,
        catalogEntry: RegionPackCatalogEntry?
    ) -> CachedIosPackGazetteer? {
        let packId = packDirectory.lastPathComponent
        guard let info = IosWorldPackPathCanonicalizer.canonicalizeActiveBasemap(
            regionPacksRoot: regionPacksRoot,
            packId: packId,
            createGenerationLinkIfNeeded: false
        ) else {
            return nil
        }

        let binName = info.releaseGeneration.map { "gazetteer_v1-\($0.uuidString).bin" } ?? "gazetteer_v1.bin"
        let binURL = info.canonicalPackDirectory.appendingPathComponent(binName)

        // INVARIANT: Reject symlinked or escaping gazetteer .bin files before any read or write.
        guard Self.isSafeRegularFileOrAbsent(at: binURL, parentDirectory: info.canonicalPackDirectory) else {
            lock.withLock {
                cachedPackGazetteers.removeValue(forKey: packId)
                cachedMergedGazetteerEngine = nil
                cachedMergedSearchEngine = nil
            }
            return nil
        }

        if let existing = lock.withLock({ cachedPackGazetteers[packId] }),
           existing.binURL == binURL,
           existing.activeBasemapPath == info.activePmtilesURL.path,
           existing.pmtilesSize == info.fileSize,
           existing.pmtilesMtimeSeconds == info.mtimeSeconds,
           existing.pmtilesMtimeNanoseconds == info.mtimeNanoseconds,
           existing.releaseGeneration == info.releaseGeneration {
            return existing
        }

        if !Self.isSafeExistingRegularFile(at: binURL, parentDirectory: info.canonicalPackDirectory) {
            // If a non-regular file appeared concurrently, fail closed without building.
            guard Self.isSafeRegularFileOrAbsent(at: binURL, parentDirectory: info.canonicalPackDirectory) else {
                return nil
            }
            do {
                _ = try nativeCore.buildGazetteerFromPMTiles(
                    pmtilesPath: info.activePmtilesURL.path,
                    outputBinPath: binURL.path
                )
            } catch {
                // Never poison cachedPackGazetteers on transient build errors.
                return nil
            }
        }

        guard Self.isSafeExistingRegularFile(at: binURL, parentDirectory: info.canonicalPackDirectory) else {
            return nil
        }
        var mutableURL = binURL
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? mutableURL.setResourceValues(values)

        let verifiedTitle = RegionPackDisplayNameResolver.installedTitle(
            in: info.canonicalPackDirectory,
            entry: catalogEntry
        )
        let regionLabel: String = (verifiedTitle != "Офлайн-карта")
            ? verifiedTitle
            : RegionPackDisplayNameResolver.localizedName(packId: packId, fallback: catalogEntry?.displayName)

        let bbox = RegionPackDisplayNameResolver.installedBBox(in: info.canonicalPackDirectory)
            ?? catalogEntry?.bbox
            ?? RegionPackCatalogBBox(minLon: -180.0, minLat: -90.0, maxLon: 180.0, maxLat: 90.0)

        guard let data = try? Data(contentsOf: binURL), !data.isEmpty,
              let entries = try? OfflineGazetteerParser.parse(data, packId: packId, regionLabel: regionLabel) else {
            // Never cache corrupt or unreadable .bin files so a later recovery can succeed.
            return nil
        }

        // An older builder can finish after a pack swap. Verify release generation post-read before caching.
        guard (try? InstalledPackRelease.read(info.canonicalPackDirectory).generation) == info.releaseGeneration else {
            return nil
        }

        let source = PackGazetteerSource(
            packId: packId,
            regionLabel: regionLabel,
            bbox: bbox,
            entries: entries
        )
        let singleEngine = OfflineGazetteerSearchEngine(entries: entries)
        let cached = CachedIosPackGazetteer(
            binURL: binURL,
            activeBasemapPath: info.activePmtilesURL.path,
            pmtilesSize: info.fileSize,
            pmtilesMtimeSeconds: info.mtimeSeconds,
            pmtilesMtimeNanoseconds: info.mtimeNanoseconds,
            releaseGeneration: info.releaseGeneration,
            source: source,
            singlePackEngine: singleEngine
        )
        lock.withLock {
            cachedPackGazetteers[packId] = cached
            cachedMergedGazetteerEngine = nil
            cachedMergedSearchEngine = nil
        }
        return cached
    }

    private func loadUnindexedSinglePackGazetteerFallback(for packDirectory: URL) -> OfflineGazetteerSearchEngine {
        let resolvedDir = packDirectory.resolvingSymlinksInPath().standardizedFileURL
        let generation = try? InstalledPackRelease.read(resolvedDir).generation
        let name = generation.map { "gazetteer_v1-\($0.uuidString).bin" } ?? "gazetteer_v1.bin"
        let binURL = resolvedDir.appendingPathComponent(name)
        guard Self.isSafeRegularFileOrAbsent(at: binURL, parentDirectory: resolvedDir) else {
            return OfflineGazetteerSearchEngine()
        }
        let fm = FileManager.default
        if !Self.isSafeExistingRegularFile(at: binURL, parentDirectory: resolvedDir) {
            let pmtilesURL = resolvedDir.appendingPathComponent("basemap.pmtiles")
            if fm.fileExists(atPath: pmtilesURL.path) {
                _ = try? nativeCore.buildGazetteerFromPMTiles(
                    pmtilesPath: pmtilesURL.path,
                    outputBinPath: binURL.path
                )
            }
        }
        guard Self.isSafeExistingRegularFile(at: binURL, parentDirectory: resolvedDir) else {
            return OfflineGazetteerSearchEngine()
        }
        var mutableURL = binURL
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? mutableURL.setResourceValues(values)
        guard let data = try? Data(contentsOf: binURL), !data.isEmpty,
              (try? InstalledPackRelease.read(resolvedDir).generation) == generation else {
            return OfflineGazetteerSearchEngine()
        }
        let packId = resolvedDir.lastPathComponent
        let regionLabel = RegionPackDisplayNameResolver.localizedName(packId: packId)
        let entries = (try? OfflineGazetteerParser.parse(data, packId: packId, regionLabel: regionLabel)) ?? []
        return OfflineGazetteerSearchEngine(entries: entries)
    }

    public func saveSavedRoute(_ record: SavedRouteRecord, originSource: String = "NATIVE_GPS") throws {
        try persistence.saveSavedRouteSync(record, originSource: originSource)
    }

    public func listSavedRoutes(regionPackId: String? = nil) throws -> [SavedRouteRecord] {
        try persistence.listSavedRoutesSync(regionPackId: regionPackId)
    }

    @discardableResult
    public func setSavedRouteFavorite(id: String, isFavorite: Bool) throws -> Bool {
        try persistence.setSavedRouteFavoriteSync(id: id, isFavorite: isFavorite)
    }

    @discardableResult
    public func touchSavedRouteUsed(id: String, usedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)) throws -> Bool {
        try persistence.touchSavedRouteUsedSync(id: id, usedAtMs: usedAtMs)
    }

    @discardableResult
    public func renameSavedRoute(id: String, title: String) throws -> Bool {
        try persistence.renameSavedRouteSync(id: id, title: title)
    }

    @discardableResult
    public func deleteSavedRoute(id: String) throws -> Bool {
        try persistence.deleteSavedRouteSync(id: id)
    }

    public func loadRideSilhouettes() throws -> [String: [NormalizedSilhouettePoint]] {
        try persistence.loadRideSilhouettesSync()
    }

    public func allUnlockedCellIDs() -> [UInt64] {
        if let fresh = try? persistence.unlockedCellIDsSync() {
            return lock.withLock {
                unlockedCells = Set(fresh)
                return Array(unlockedCells).sorted()
            }
        }
        return lock.withLock { Array(unlockedCells).sorted() }
    }

    public func allRideSummaries() throws -> [PersistedRideSummary] {
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
        return try persistence.allRideSummariesSync()
    }

    public func confirmedRideProgress(rideId: String? = nil) throws -> ConfirmedRideProgressSummary? {
        try persistence.confirmedRideProgressSync(riderId: riderID, rideId: rideId)
    }

    public func rideDetail(rideId: String) throws -> PersistedRideDetail? {
        try persistence.rideByIdSync(rideId: rideId)
    }

    @discardableResult
    public func updateRideMetadata(rideId: String, title: String?, bikeId: String?) throws -> Bool {
        let updated = try persistence.updateRideMetadataSync(rideId: rideId, title: title, bikeId: bikeId)
        guard updated else { return false }
        let refreshedBikes = (try? persistence.listBikesWithMileageSync()) ?? []
        let storeRef = lock.withLock { () -> TraVerseUiStore? in
            cachedBikes = refreshedBikes
            return store
        }
        if let storeRef {
            Task { @MainActor in
                storeRef.applyGarageBikes(refreshedBikes)
                storeRef.refreshDatabaseSummary()
            }
        }
        return true
    }

    @discardableResult
    public func deleteRide(rideId: String) throws -> Bool {
        let deleted = try persistence.deleteRideSync(rideId: rideId)
        guard deleted else { return false }
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
        let freshCells = (try? persistence.unlockedCellIDsSync()) ?? []
        let refreshedBikes = (try? persistence.listBikesWithMileageSync()) ?? []
        let storeRef = lock.withLock { () -> TraVerseUiStore? in
            unlockedCells = Set(freshCells)
            cachedBikes = refreshedBikes
            return store
        }
        if let storeRef {
            Task { @MainActor in
                storeRef.applyGarageBikes(refreshedBikes)
                storeRef.refreshDatabaseSummary()
                storeRef.refreshTerritoryDashboard()
                storeRef.reloadTerritoryCells()
            }
        }
        return true
    }

    // INVARIANT: Apple 5.1.3 — strictly excludes APPLE_HEALTHKIT-only hexes for Territory Island, Achievements, and 9:16 Milestone Postcard.
    public func shareableUnlockedCellIDs() -> [UInt64] {
        if let fresh = try? persistence.shareableUnlockedCellIDsSync() {
            return fresh
        }
        return []
    }

    // INVARIANT: Apple 5.1.3 — share-safe unlock timeline reads strictly from main.sqlite, never hk.sqlite.
    public func shareSafeHexUnlockTimeline() throws -> [PersistedTimedHexUnlock] {
        try persistence.shareSafeHexUnlockTimelineSync()
    }

    public func personalHexUnlockTimeline() throws -> [PersistedTimedHexUnlock] {
        try persistence.personalHexUnlockTimelineSync()
    }

    public func completedQuestsCount() -> Int {
        (try? persistence.completedQuestsCountSync()) ?? 0
    }

    public func plannedRoutePoints() -> [NativeTrackPoint] {
        lock.withLock { currentPlannedRoute }
    }

    public func plannedRouteManeuvers() -> [NativeOdinManeuver] {
        lock.withLock { currentPlannedManeuvers }
    }

    private func routingSelection(_ requested: URL?) throws -> (URL, UInt64) {
        try lock.withLock {
            guard let pack = requested ?? installedPackDirectory else { throw NativeCoreBridgeError.unavailable }
            if let installedPackDirectory, pack.standardizedFileURL != installedPackDirectory.standardizedFileURL {
                throw NativeCoreBridgeError.unavailable
            }
            return (pack, packSelectionGeneration)
        }
    }

    public func applyExternalPlannedRoute(
        points: [RedactedGeoPoint],
        waypoints: [RedactedGeoPoint] = [],
        odinManeuvers: [NativeOdinManeuver] = [],
        preferences: TraVerseRoutingPreferences = .default
    ) {
        _ = publishPlannedRoute(points: points, waypoints: waypoints, odinManeuvers: odinManeuvers,
                                preferences: preferences, expectedSelection: nil)
    }

    private func publishPlannedRoute(
        points: [RedactedGeoPoint], waypoints: [RedactedGeoPoint], odinManeuvers: [NativeOdinManeuver],
        preferences: TraVerseRoutingPreferences, expectedSelection: UInt64?
    ) -> [NativeTrackPoint]? {
        let planned = points.enumerated().map { idx, coord in
            NativeTrackPoint(timestampMs: Int64(idx) * 1_000, lat: coord.latDeg, lon: coord.lonDeg, segment: 0)
        }
        let safeManeuvers = Self.validatedOdinManeuvers(odinManeuvers, for: points)
        let extracted: [RouteManeuver] = !safeManeuvers.isEmpty
            ? RouteManeuverExtractor.extractFromOdin(safeManeuvers, routePoints: points)
            : RouteManeuverExtractor.extractFromPoints(points)
        let effectiveWaypoints = waypoints.count >= 2
            ? waypoints
            : (points.count >= 2 ? [points[0], points[points.count - 1]] : [])
        return lock.withLock {
            if let expectedSelection, expectedSelection != packSelectionGeneration { return nil }
            invalidateActiveAutoRerouteLocked()
            currentPlannedRoute = planned
            currentPlannedRouteCoords = points
            currentPlannedManeuvers = safeManeuvers
            currentExtractedManeuvers = extracted
            currentRouteAlongMeters = nil
            currentRoutingPreferences = preferences
            offRouteEngine.setRoute(
                waypoints: effectiveWaypoints,
                routePoints: points,
                preferredOptimization: preferences.optimization
            )
            return planned
        }
    }

    @discardableResult
    public func computeQuestPlannedRoute(
        waypoints: [RedactedGeoPoint],
        packDirectory: URL? = nil,
        profile: BikeValhallaProfile? = nil
    ) throws -> [NativeTrackPoint] {
        try computeQuestPlannedRoute(
            waypoints: waypoints,
            packDirectory: packDirectory,
            profile: profile,
            preferences: .default
        )
    }

    @discardableResult
    public func computeQuestPlannedRoute(
        waypoints: [RedactedGeoPoint],
        packDirectory: URL? = nil,
        profile: BikeValhallaProfile? = nil,
        preferences: TraVerseRoutingPreferences
    ) throws -> [NativeTrackPoint] {
        let (resolvedPackDirectory, selection) = try routingSelection(packDirectory)
        guard waypoints.count >= 2 else {
            throw NativeCoreBridgeError.unavailable
        }
        let resolvedProfile = profile ?? activeBikeProfile()
        let nativePrefs = preferences.toNative(profile: resolvedProfile, maxAlternates: 0)
        let routedResult: NativeRouteResult = try routingLock.withLock {
            try nativeCore.bicycleRouteWithManeuvers(
                packDirectory: resolvedPackDirectory,
                waypoints: waypoints,
                preferences: nativePrefs,
                language: VoiceLocale.currentSystemDefault() == .ru ? .ru : .en
            )
        }
        guard routedResult.points.count >= 2, let planned = publishPlannedRoute(
            points: routedResult.points,
            waypoints: waypoints,
            odinManeuvers: routedResult.maneuvers,
            preferences: preferences,
            expectedSelection: selection
        ) else { throw NativeCoreBridgeError.unavailable }
        return planned
    }

    public func computeQuestRouteCandidates(
        waypoints: [RedactedGeoPoint],
        packDirectory: URL? = nil,
        profile: BikeValhallaProfile? = nil,
        preferences: TraVerseRoutingPreferences = .default,
        maxAlternates: Int = 0
    ) throws -> [[RedactedGeoPoint]] {
        guard waypoints.count >= 2 else {
            throw NativeCoreBridgeError.unavailable
        }
        let (resolvedPackDirectory, selection) = try routingSelection(packDirectory)
        let resolvedProfile = profile ?? activeBikeProfile()
        let nativePrefs = preferences.toNative(profile: resolvedProfile, maxAlternates: maxAlternates)
        // INVARIANT: Serialize native Valhalla pack assembly/routing so rapid pin drags never race on <pack>/routing/.
        let candidates = try routingLock.withLock {
            try nativeCore.bicycleRouteCandidates(
                packDirectory: resolvedPackDirectory,
                waypoints: waypoints,
                preferences: nativePrefs
            )
        }
        guard let primary = candidates.first, primary.count >= 2,
              lock.withLock({ packSelectionGeneration == selection }) else {
            throw NativeCoreBridgeError.unavailable
        }
        return candidates
    }

    internal static func geometriesMatch(_ lhs: [RedactedGeoPoint], _ rhs: [RedactedGeoPoint]) -> Bool {
        guard lhs.count == rhs.count, !lhs.isEmpty else { return false }
        let eps = 1e-5
        for idx in 0..<lhs.count {
            if abs(lhs[idx].latDeg - rhs[idx].latDeg) > eps || abs(lhs[idx].lonDeg - rhs[idx].lonDeg) > eps {
                return false
            }
        }
        return true
    }

    internal static func validatedOdinManeuvers(
        _ maneuvers: [NativeOdinManeuver],
        for routePoints: [RedactedGeoPoint]
    ) -> [NativeOdinManeuver] {
        guard !maneuvers.isEmpty, routePoints.count >= 2 else { return [] }
        for m in maneuvers {
            if m.beginShapeIndex < 0
                || m.beginShapeIndex >= routePoints.count
                || m.endShapeIndex < m.beginShapeIndex
                || m.endShapeIndex >= routePoints.count {
                return []
            }
        }
        return maneuvers
    }

    internal func currentPlannedManeuversSnapshot() -> [NativeOdinManeuver] {
        lock.withLock { currentPlannedManeuvers }
    }

    public func computeExactWaypointRoute(
        waypoints: [PlannedWaypoint],
        riderOrigin: RedactedGeoPoint? = nil,
        viewportOrigin: RedactedGeoPoint? = nil,
        activePackBBox: RegionPackCatalogBBox? = nil,
        returnToOrigin: Bool = false,
        packDirectory: URL? = nil,
        packId: String? = nil,
        profile: BikeValhallaProfile? = nil,
        preferences: TraVerseRoutingPreferences = .default,
        regionName: String = "Атлас"
    ) throws -> ExactWaypointComputedRoute? {
        let valhallaWaypoints = ExactWaypointRouteBuilder.buildValhallaWaypoints(
            waypoints: waypoints,
            riderOrigin: riderOrigin,
            activePackBBox: activePackBBox,
            returnToOrigin: returnToOrigin,
            viewportOrigin: viewportOrigin
        )
        guard valhallaWaypoints.count >= 2 else { return nil }
        let (resolvedPackDirectory, selection) = try routingSelection(packDirectory)
        let resolvedProfile = profile ?? activeBikeProfile()
        let routeLanguage: NativeRouteLanguage = VoiceLocale.currentSystemDefault() == .ru ? .ru : .en
        let maxAlts: Int = (preferences.optimization == .fastest || valhallaWaypoints.count != 2) ? 0 : 2

        var primaryV3Result: NativeRouteResult?
        let candidates: [[RedactedGeoPoint]]
        if maxAlts == 0 {
            let v3 = try routingLock.withLock {
                try nativeCore.bicycleRouteWithManeuvers(
                    packDirectory: resolvedPackDirectory,
                    waypoints: valhallaWaypoints,
                    preferences: preferences.toNative(profile: resolvedProfile, maxAlternates: 0),
                    language: routeLanguage
                )
            }
            guard v3.points.count >= 2 else { throw NativeCoreBridgeError.unavailable }
            primaryV3Result = v3
            candidates = [v3.points]
        } else {
            candidates = try computeQuestRouteCandidates(
                waypoints: valhallaWaypoints,
                packDirectory: resolvedPackDirectory,
                profile: resolvedProfile,
                preferences: preferences,
                maxAlternates: maxAlts
            )
        }

        let unlocked = Set(allUnlockedCellIDs())
        let effectivePackId = packId ?? resolvedPackDirectory.lastPathComponent
        var detourV3Result: NativeRouteResult?
        if preferences.optimization == .moreFog,
           let snapshot = demProvider?.rideableHexSnapshot(packId: effectivePackId),
           !snapshot.isEmpty,
           let detour = ExactWaypointRouteBuilder.findMoreFogViaWaypoint(
               valhallaWaypoints: valhallaWaypoints,
               rideableSnapshot: snapshot,
               alreadyUnlockedHexIds: unlocked,
               hexCenterResolver: { [nativeCore] cell in
                   guard let pair = try? nativeCore.cellToLatLng(cell) else { return nil }
                   return RedactedGeoPoint(latDeg: pair.lat, lonDeg: pair.lon)
               },
               activePackBBox: activePackBBox
           ) {
            var detourWaypoints: [RedactedGeoPoint] = []
            detourWaypoints.reserveCapacity(valhallaWaypoints.count + 1)
            for (idx, pt) in valhallaWaypoints.enumerated() {
                detourWaypoints.append(pt)
                if idx == detour.insertAfterWaypointIndex {
                    detourWaypoints.append(detour.viaCoordinate)
                }
            }
            if let detourRes = try? routingLock.withLock({
                try nativeCore.bicycleRouteWithManeuvers(
                    packDirectory: resolvedPackDirectory,
                    waypoints: detourWaypoints,
                    preferences: preferences.toNative(profile: resolvedProfile, maxAlternates: 0),
                    language: routeLanguage
                )
            }), detourRes.points.count >= 2 {
                detourV3Result = detourRes
            }
        }

        guard let best = ExactWaypointRouteBuilder.selectBestCandidate(
            candidates: candidates,
            preferences: preferences,
            detourCandidate: detourV3Result?.points,
            alreadyUnlockedHexIds: unlocked,
            nativeCore: nativeCore,
            elevationProvider: elevationProvider,
            profile: resolvedProfile,
            regionName: regionName,
            waypointCount: waypoints.count,
            returnToOrigin: returnToOrigin
        ) else {
            return nil
        }

        // INVARIANT: Attach Odin maneuvers ONLY when their geometry matches `best.routePoints` 1:1
        // and every begin/end shape index is in bounds; otherwise fall back to `[]` (geometric turns).
        let matchedManeuvers: [NativeOdinManeuver]
        if let detourRes = detourV3Result, Self.geometriesMatch(detourRes.points, best.routePoints) {
            matchedManeuvers = Self.validatedOdinManeuvers(detourRes.maneuvers, for: best.routePoints)
        } else if let primaryRes = primaryV3Result, Self.geometriesMatch(primaryRes.points, best.routePoints) {
            matchedManeuvers = Self.validatedOdinManeuvers(primaryRes.maneuvers, for: best.routePoints)
        } else if let primaryCand = candidates.first, Self.geometriesMatch(primaryCand, best.routePoints) {
            if let fetchedPrimary = try? routingLock.withLock({
                try nativeCore.bicycleRouteWithManeuvers(
                    packDirectory: resolvedPackDirectory,
                    waypoints: valhallaWaypoints,
                    preferences: preferences.toNative(profile: resolvedProfile, maxAlternates: 0),
                    language: routeLanguage
                )
            }), Self.geometriesMatch(fetchedPrimary.points, best.routePoints) {
                matchedManeuvers = Self.validatedOdinManeuvers(fetchedPrimary.maneuvers, for: best.routePoints)
            } else {
                matchedManeuvers = []
            }
        } else {
            matchedManeuvers = []
        }

        guard publishPlannedRoute(
            points: best.routePoints,
            waypoints: valhallaWaypoints,
            odinManeuvers: matchedManeuvers,
            preferences: preferences,
            expectedSelection: selection
        ) != nil else { return nil }
        return best
    }

    public func computeSmartFogLoop(
        riderOrigin: RedactedGeoPoint?,
        activePackBBox: RegionPackCatalogBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy = .maxNewHexes,
        packDirectory: URL? = nil,
        packId: String? = nil,
        profile: BikeValhallaProfile? = nil,
        preferences: TraVerseRoutingPreferences = .default,
        regionName: String = "Атлас",
        variantIndex: Int = 0
    ) throws -> SmartFogLoopResult? {
        let (resolvedPackDirectory, selection) = try routingSelection(packDirectory)
        let resolvedProfile = profile ?? activeBikeProfile()
        let effectivePackId = packId ?? resolvedPackDirectory.lastPathComponent
        let snapshot = demProvider?.rideableHexSnapshot(packId: effectivePackId) ?? .empty
        let unlocked = Set(allUnlockedCellIDs())
        let routeLanguage: NativeRouteLanguage = VoiceLocale.currentSystemDefault() == .ru ? .ru : .en
        var routedResultsByWaypoints: [(points: [RedactedGeoPoint], maneuvers: [NativeOdinManeuver])] = []
        let result = SmartFogLoopGenerator.generateLoop(
            riderOrigin: riderOrigin,
            activePackBBox: activePackBBox,
            preset: preset,
            strategy: strategy,
            bikeProfile: resolvedProfile,
            regionName: regionName,
            rideableSnapshot: snapshot,
            unlockedHexIds: unlocked,
            hexCenterResolver: { [nativeCore] cell in
                guard let pair = try? nativeCore.cellToLatLng(cell) else { return nil }
                return RedactedGeoPoint(latDeg: pair.lat, lonDeg: pair.lon)
            },
            cellResolver: { [nativeCore] pt in
                try? nativeCore.latLngToCell(lat: pt.latDeg, lon: pt.lonDeg, resolution: 10)
            },
            nativeCore: nativeCore,
            elevationProvider: elevationProvider,
            variantIndex: variantIndex,
            routeBuilder: { [weak self] loopWaypoints in
                guard let self else { return nil }
                guard let v3 = try? self.routingLock.withLock({
                    try self.nativeCore.bicycleRouteWithManeuvers(
                        packDirectory: resolvedPackDirectory,
                        waypoints: loopWaypoints,
                        preferences: preferences.toNative(profile: resolvedProfile, maxAlternates: 0),
                        language: routeLanguage
                    )
                }), v3.points.count >= 2 else {
                    return nil
                }
                routedResultsByWaypoints.append((points: v3.points, maneuvers: v3.maneuvers))
                return v3.points
            }
        )
        if let result {
            let matchedManeuvers: [NativeOdinManeuver] = routedResultsByWaypoints
                .first(where: { Self.geometriesMatch($0.points, result.routePoints) })
                .map { Self.validatedOdinManeuvers($0.maneuvers, for: result.routePoints) } ?? []
            guard publishPlannedRoute(
                points: result.routePoints,
                waypoints: result.candidate.waypoints,
                odinManeuvers: matchedManeuvers,
                preferences: preferences,
                expectedSelection: selection
            ) != nil else { return nil }
        }
        return result
    }

    public func clearPlannedRoute() {
        lock.withLock {
            invalidateActiveAutoRerouteLocked()
            currentPlannedRoute = []
            currentPlannedManeuvers = []
            currentPlannedRouteCoords = []
            currentExtractedManeuvers = []
            currentRouteAlongMeters = nil
            offRouteEngine.reset()
        }
    }

    public func computeQuestMetrics(
        for routePoints: [RedactedGeoPoint],
        regionName: String,
        sectorTitle: String? = nil,
        profile: BikeValhallaProfile? = nil
    ) -> QuestRouteMetrics {
        let unlocked = Set(allUnlockedCellIDs())
        let resolvedProfile = profile ?? activeBikeProfile()
        return QuestRouteMetricsCalculator.compute(
            routePoints: routePoints,
            alreadyUnlockedCells: unlocked,
            nativeCore: nativeCore,
            elevationProvider: elevationProvider,
            profile: resolvedProfile,
            regionName: regionName,
            sectorTitle: sectorTitle
        )
    }

    public func setSelectedBikeId(_ bikeId: String?) {
        let normalized = bikeId?.trimmingCharacters(in: .whitespacesAndNewlines)
        lock.withLock {
            selectedBikeId = (normalized?.isEmpty == false) ? normalized : nil
        }
    }

    public func selectedBikeIdSnapshot() -> String? {
        lock.withLock { selectedBikeId }
    }

    public func activeDefaultBikeId() -> String? {
        if let bikes = try? persistence.listBikesSync(), !bikes.isEmpty {
            return (bikes.first(where: \.isDefault) ?? bikes.first)?.id
        }
        return lock.withLock {
            (cachedBikes.first(where: { $0.bike.isDefault }) ?? cachedBikes.first)?.id
        }
    }

    public func activeBikeIdForRide(preferredBikeId: String? = nil) -> String? {
        let requestedId = preferredBikeId ?? lock.withLock { activeRideBikeId ?? selectedBikeId }
        if let bikes = try? persistence.listBikesSync(), !bikes.isEmpty {
            if let requestedId, let matched = bikes.first(where: { $0.id == requestedId }) {
                return matched.id
            }
            return (bikes.first(where: \.isDefault) ?? bikes.first)?.id
        }
        return lock.withLock {
            if let requestedId, let matched = cachedBikes.first(where: { $0.id == requestedId }) {
                return matched.id
            }
            return (cachedBikes.first(where: { $0.bike.isDefault }) ?? cachedBikes.first)?.id
        }
    }

    private var fallbackRidingStyle: BikeValhallaProfile = .city

    public func updateFallbackRidingStyle(_ profile: BikeValhallaProfile) {
        lock.withLock { fallbackRidingStyle = profile }
    }

    public func activeBikeProfile() -> BikeValhallaProfile {
        let requestedId = lock.withLock { activeRideBikeId ?? selectedBikeId }
        if let bikes = try? persistence.listBikesSync(), !bikes.isEmpty {
            if let requestedId, let matched = bikes.first(where: { $0.id == requestedId }) {
                return matched.valhallaProfile
            }
            return (bikes.first(where: \.isDefault) ?? bikes.first)?.valhallaProfile ?? lock.withLock { fallbackRidingStyle }
        }
        return lock.withLock {
            if let requestedId, let matched = cachedBikes.first(where: { $0.id == requestedId }) {
                return matched.bike.valhallaProfile
            }
            return (cachedBikes.first(where: { $0.bike.isDefault }) ?? cachedBikes.first)?.bike.valhallaProfile ?? fallbackRidingStyle
        }
    }

    public func persistedBikesWithMileageSnapshot() -> [PersistedBikeWithMileage] {
        if let fresh = try? persistence.listBikesWithMileageSync() {
            lock.withLock { cachedBikes = fresh }
            return fresh
        }
        return lock.withLock { cachedBikes }
    }

    public func loadGarage() {
        do {
            let items = try persistence.listBikesWithMileageSync()
            let (storeRef, revision) = lock.withLock { () -> (TraVerseUiStore?, UInt64) in
                cachedBikes = items
                garageRevision &+= 1
                return (store, garageRevision)
            }
            if Thread.isMainThread {
                MainActor.assumeIsolated {
                    storeRef?.applyGarageBikes(items)
                    storeRef?.refreshDatabaseSummary()
                }
            } else {
                Task { @MainActor [weak self] in
                    guard let self, self.lock.withLock({ self.garageRevision }) == revision else { return }
                    storeRef?.applyGarageBikes(items)
                    storeRef?.refreshDatabaseSummary()
                }
            }
        } catch {
            let storeRef = lock.withLock { store }
            Task { @MainActor in
                storeRef?.bikeGarage.errorMessage = "Не удалось загрузить Гараж из main.sqlite."
            }
        }
    }

    public func recalculateGarageMileage() {
        loadGarage()
    }

    public func saveBike(
        id: String?,
        name: String,
        profile: BikeValhallaProfile,
        chainKmOffset: Double?,
        isDefault: Bool
    ) -> Bool {
        saveBike(
            id: id,
            name: name,
            profile: profile,
            chainKmOffset: chainKmOffset,
            chainKmLimit: nil,
            padsKmOffset: nil,
            padsKmLimit: nil,
            isDefault: isDefault
        )
    }

    public func saveBike(
        id: String?,
        name: String,
        profile: BikeValhallaProfile,
        chainKmOffset: Double?,
        chainKmLimit: Double?,
        padsKmOffset: Double?,
        padsKmLimit: Double?,
        isDefault: Bool
    ) -> Bool {
        saveBike(
            id: id,
            name: name,
            profile: profile,
            chainKmOffset: chainKmOffset,
            chainKmLimit: chainKmLimit,
            padsKmOffset: padsKmOffset,
            padsKmLimit: padsKmLimit,
            isDefault: isDefault,
            initialChainKm: nil,
            initialPadsKm: nil
        )
    }

    public func saveBike(
        id: String?,
        name: String,
        profile: BikeValhallaProfile,
        chainKmOffset: Double?,
        chainKmLimit: Double?,
        padsKmOffset: Double?,
        padsKmLimit: Double?,
        isDefault: Bool,
        initialChainKm: Double?,
        initialPadsKm: Double?
    ) -> Bool {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        let existing = (try? persistence.listBikesSync())?.first(where: { $0.id == id })
        let bikeId: String
        if let id, TraVerseUuidV7Generator.isValid(id) {
            bikeId = id
        } else {
            bikeId = TraVerseUuidV7Generator.generate()
        }
        let bike = PersistedBike(
            id: bikeId,
            name: trimmed,
            valhallaProfile: profile,
            chainKmOffset: chainKmOffset ?? existing?.chainKmOffset ?? 0.0,
            chainKmLimit: chainKmLimit ?? existing?.chainKmLimit ?? 300.0,
            padsKmOffset: padsKmOffset ?? existing?.padsKmOffset ?? 0.0,
            padsKmLimit: padsKmLimit ?? existing?.padsKmLimit ?? 1500.0,
            isDefault: isDefault,
            createdAtMs: existing?.createdAtMs ?? Int64(Date().timeIntervalSince1970 * 1_000.0)
        )
        do {
            try persistence.saveBikeSync(bike, initialChainKm: initialChainKm, initialPadsKm: initialPadsKm)
            let updated = try persistence.listBikesWithMileageSync()
            let (storeRef, revision) = lock.withLock { () -> (TraVerseUiStore?, UInt64) in
                cachedBikes = updated
                if selectedBikeId == id { selectedBikeId = nil }
                if activeRideBikeId == id { activeRideBikeId = nil }
                garageRevision &+= 1
                return (store, garageRevision)
            }
            if Thread.isMainThread {
                MainActor.assumeIsolated {
                    storeRef?.bikeGarage.selectedBikeId = bikeId
                    storeRef?.applyGarageBikes(updated)
                    storeRef?.refreshDatabaseSummary()
                }
            } else {
                Task { @MainActor [weak self] in
                    guard let self, self.lock.withLock({ self.garageRevision }) == revision else { return }
                    storeRef?.bikeGarage.selectedBikeId = bikeId
                    storeRef?.applyGarageBikes(updated)
                    storeRef?.refreshDatabaseSummary()
                }
            }
            return true
        } catch {
            return false
        }
    }

    public func deletePrivacyZone(zoneId: String) -> Bool {
        do {
            let deleted = try persistence.deletePrivacyZoneSync(zoneId: zoneId)
            guard deleted else { return false }
            persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
            let updatedZones = try persistence.activePrivacyZonesSync()
            let storeRef = lock.withLock { () -> TraVerseUiStore? in
                persistedPrivacyZones = updatedZones
                return store
            }
            if Thread.isMainThread {
                MainActor.assumeIsolated {
                    storeRef?.atlasMap.privacyZoneMasked = !updatedZones.isEmpty
                    storeRef?.privacyZone.activeZoneCount = updatedZones.count
                    storeRef?.postRide.activePrivacyZoneCount = updatedZones.count
                    storeRef?.postRide.privacyZoneRadiusMeters = updatedZones.first.map { Int($0.radiusMeters.rounded()) }
                    if let first = updatedZones.first {
                        storeRef?.postRide.privacyZoneName = first.name
                    }
                    storeRef?.refreshDatabaseSummary()
                }
            } else {
                Task { @MainActor in
                    storeRef?.atlasMap.privacyZoneMasked = !updatedZones.isEmpty
                    storeRef?.privacyZone.activeZoneCount = updatedZones.count
                    storeRef?.postRide.activePrivacyZoneCount = updatedZones.count
                    storeRef?.postRide.privacyZoneRadiusMeters = updatedZones.first.map { Int($0.radiusMeters.rounded()) }
                    if let first = updatedZones.first {
                        storeRef?.postRide.privacyZoneName = first.name
                    }
                    storeRef?.refreshDatabaseSummary()
                }
            }
            return true
        } catch {
            return false
        }
    }

    public func deleteBike(id: String) -> Bool {
        do {
            let deleted = try persistence.deleteBikeSync(bikeId: id)
            guard deleted else { return false }
            let updated = try persistence.listBikesWithMileageSync()
            let (storeRef, revision) = lock.withLock { () -> (TraVerseUiStore?, UInt64) in
                cachedBikes = updated
                if selectedBikeId == id { selectedBikeId = nil }
                if activeRideBikeId == id { activeRideBikeId = nil }
                garageRevision &+= 1
                return (store, garageRevision)
            }
            if Thread.isMainThread {
                MainActor.assumeIsolated {
                    if storeRef?.bikeGarage.selectedBikeId == id {
                        storeRef?.bikeGarage.selectedBikeId = nil
                    }
                    storeRef?.applyGarageBikes(updated)
                    storeRef?.refreshDatabaseSummary()
                }
            } else {
                Task { @MainActor [weak self] in
                    guard let self, self.lock.withLock({ self.garageRevision }) == revision else { return }
                    if storeRef?.bikeGarage.selectedBikeId == id {
                        storeRef?.bikeGarage.selectedBikeId = nil
                    }
                    storeRef?.applyGarageBikes(updated)
                    storeRef?.refreshDatabaseSummary()
                }
            }
            return true
        } catch {
            return false
        }
    }

    public func activePrivacyZones() -> [NativeCircle] {
        if let fresh = try? persistence.activePrivacyZonesSync() {
            lock.withLock { persistedPrivacyZones = fresh }
            return fresh.map { $0.toNativeCircle() }
        }
        return lock.withLock { persistedPrivacyZones.map { $0.toNativeCircle() } }
    }

    public func persistedZonesSnapshot() -> [PersistedPrivacyZone] {
        if let fresh = try? persistence.activePrivacyZonesSync() {
            lock.withLock { persistedPrivacyZones = fresh }
            return fresh
        }
        return lock.withLock { persistedPrivacyZones }
    }

    public var isRecordingPaused: Bool {
        lock.withLock { isPaused }
    }

    public var liveDistanceMeters: Double {
        lock.withLock { activeDistanceMeters }
    }

    public var liveElapsedMs: Int64 {
        lock.withLock { activeElapsedMs }
    }

    public var liveNewHexCount: Int {
        lock.withLock { activeCells.subtracting(rideBaselineCells).count }
    }

    public var lastDescentOverrideError: String? {
        lock.withLock { _lastDescentOverrideError }
    }

    @MainActor
    public func attach(store: TraVerseUiStore) {
        lock.withLock { self.store = store }
        store.onPhoneGuidanceOwnershipChanged = { [weak self] owns in
            guard let self else { return }
            self.lock.withLock {
                self.phoneOwnsGuidance = owns
                self.invalidateActiveAutoRerouteLocked()
            }
        }
        store.onPreviewAtlasRoute = { [weak self] input in
            guard let self else { return .unavailable("Планировщик закрыт.") }
            let (pack, revision, selection) = self.lock.withLock {
                (self.installedPackDirectory, self.atlasRouteRevision, self.packSelectionGeneration)
            }
            guard let policy = try? self.persistence.activePrivacyZonesSync() else {
                return .unavailable("Настройки приватности недоступны.")
            }
            let result = AtlasOfflineRouteBridge.plan(
                input, pack: pack, core: nativeCore, routingLock: routingLock, dem: elevationProvider,
                provider: demProvider, revision: revision,
                permitted: {
                    guard try self.persistence.activePrivacyZonesSync() == policy else { throw NativeCoreBridgeError.unavailable }
                    return try self.persistence.shareableUnlockedCellIDsSync()
                },
                current: { self.lock.withLock { self.atlasRouteRevision == revision && !self.isRideSessionActive } },
                rideCurrent: { [weak self] in
                    guard let self else { return false }
                    return self.lock.withLock {
                        self.packSelectionGeneration == selection && self.installedPackDirectory == pack &&
                            self.persistedPrivacyZones == policy
                    }
                }
            )
            if case .preview = result, !self.lock.withLock({ self.packSelectionGeneration == selection }) {
                return .unavailable("Данные изменились. Постройте маршрут заново.")
            }
            return result
        }
        store.onClearAtlasRoute = { [weak self] in self?.clearPlannedRoute() }
        store.onReadConfirmedRideProgress = { [weak self] rideId in
            try? self?.confirmedRideProgress(rideId: rideId)
        }
        persistence.observeConfirmedRideProgress { [weak store] in
            Task { @MainActor in store?.objectWillChange.send() }
        }
        if store.onLoadSmartGarageHealthKitInputs == nil {
            store.onLoadSmartGarageHealthKitInputs = { [weak self] bikeId in
                self?.loadSmartGarageHealthKitInputs(forBikeId: bikeId) ?? ([], [])
            }
        }
    }

    public func makeScreenBundle() -> PresentationScreenBundle {
        PresentationScreenBundle(
            atlasMap: TraVerseLiveScreenPort(
                id: "AtlasMapViewModel",
                onClearRoute: { [weak self] in
                    self?.clearPlannedRoute()
                }
            ),
            activeRideHud: TraVerseLiveScreenPort(
                id: "ActiveRideHudViewModel",
                onPauseRide: { [weak self] in
                    self?.pauseRide()
                },
                onResumeRide: { [weak self] in
                    self?.resumeRide()
                },
                onFinishRide: { [weak self] in
                    self?.finalizeActiveRideFromWal()
                }
            ),
            postRideSummary: TraVerseLiveScreenPort(id: "PostRideSummaryViewModel"),
            bulkImport: TraVerseLiveScreenPort(id: "BulkImportViewModel"),
            privacyZone: TraVerseLiveScreenPort(id: "PrivacyZoneViewModel"),
            bikeGarage: TraVerseLiveScreenPort(
                id: "BikeGarageViewModel",
                onLoadGarage: { [weak self] in
                    self?.loadGarage()
                },
                onRecalculateMileage: { [weak self] in
                    self?.recalculateGarageMileage()
                }
            ),
            paywall: TraVerseLiveScreenPort(
                id: "PaywallViewModel",
                onLoadPaywall: { [weak self] isRideActive in
                    self?.refreshBillingState(isRideActive: isRideActive)
                },
                onRestorePurchases: { [weak self] in
                    let storeRef = self?.lock.withLock { self?.store }
                    Task { @MainActor in
                        _ = await storeRef?.performRestorePaywallPurchases()
                    }
                }
            )
        )
    }

    public func pauseRide() {
        let controller: (any RideRecordingPauseControlling)? = lock.withLock {
            isPaused = true
            lastFix = nil
            return pauseController
        }
        controller?.pauseRecording()
    }

    public func resumeRide() {
        let controller: (any RideRecordingPauseControlling)? = lock.withLock {
            isPaused = false
            lastFix = nil
            return pauseController
        }
        controller?.resumeRecording()
    }

    public func hasPersistedRide(rideId: String) async throws -> Bool {
        try persistence.hasPersistedRideSync(rideId: rideId)
    }

    private enum RecoveryError: Error { case recordedBikeUnavailable, checkedCommitUnconfirmed }

    public func persistRecoveredRide(_ ride: RecoveredWalRide) async throws {
        try Task.checkCancellation()
        try persistRecoveredRideSync(ride, title: nil, questId: nil, bikeId: nil) {
            try persistence.saveMainRideSync(record: $0, measureOpeningDelta: false)
        }
    }

    @MainActor
    public func applyRecoveredRideSummary(_ recovered: RecoveredWalRide, to store: TraVerseUiStore) {
        let savedRide = try? rideDetail(rideId: recovered.rideId)
        let recordedBikeId = savedRide == nil ? recovered.bikeId : savedRide?.bikeId
        store.applyRecoveredWalRide(recovered, recordedBikeId: recordedBikeId)
    }

    @discardableResult
    public func persistRecoveredRideSync(
        _ ride: RecoveredWalRide,
        title: String?,
        questId: String? = nil,
        bikeId: String? = nil
    ) throws -> AtlasMainRideRecord {
        try persistRecoveredRideSync(ride, title: title, questId: questId, bikeId: bikeId) {
            try persistence.saveMainRideSync(record: $0)
        }
    }

    @discardableResult
    private func persistRecoveredRideSync(
        _ ride: RecoveredWalRide, title: String?, questId: String?, bikeId: String?,
        save: (AtlasMainRideRecord) throws -> Void
    ) throws -> AtlasMainRideRecord {
        let res7Parents = try Set(ride.unlockedCells.map { try nativeCore.cellToParent($0, resolution: 7) }).sorted()
        let effectiveClassification: NativeTrackClassification?
        if let existing = ride.classification {
            effectiveClassification = existing
        } else if !ride.fixes.isEmpty {
            effectiveClassification = try nativeCore.classifyTrack(ride.fixes, elevationProvider: elevationProvider)
        } else {
            effectiveClassification = nil
        }
        let resolvedBikeId = activeBikeIdForRide(preferredBikeId: ride.bikeId ?? bikeId)
        if let recorded = ride.bikeId, resolvedBikeId != recorded {
            throw RecoveryError.recordedBikeUnavailable
        }
        let record = AtlasMainRideRecord(
            rideId: ride.rideId,
            riderId: riderID,
            bikeId: resolvedBikeId,
            questId: questId,
            title: title,
            startedAtMs: ride.startedAtMs,
            endedAtMs: ride.endedAtMs,
            distanceMeters: ride.distanceMeters,
            startH3Res8: ride.startH3Res8,
            unlockedHexIds: ride.unlockedCells.sorted(),
            res7FilterHexIds: res7Parents,
            sourceProvider: "NATIVE_GPS",
            integrityFlag: ride.integrityFlag,
            fixes: ride.fixes,
            classification: effectiveClassification,
            dropDiscardedFixes: true
        )
        // INVARIANT: ADR-003 §2.1–2.3 — commit Ride/Track/Hex to main.sqlite before removing WAL; never clobber Quest planned Route with completed Track.
        try save(record)
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
        let refreshedBikes = (try? persistence.listBikesWithMileageSync()) ?? []
        let (storeRef, writeBackPort) = lock.withLock { () -> (TraVerseUiStore?, (any TraVerseHealthKitWriteBackPort)?) in
            unlockedCells.formUnion(record.unlockedHexIds)
            cachedBikes = refreshedBikes
            activeOverrideTarget = .recordedRide(ride, title: title, questId: questId, bikeId: record.bikeId)
            return (store, healthKitWriteBackPort)
        }
        if let writeBackPort {
            // INVARIANT: HealthKit write-back runs asynchronously AFTER main.sqlite commit so locked DB/errors never block ride saving.
            Task(priority: .utility) {
                _ = await writeBackPort.enqueueOrWriteCompletedRide(record)
            }
        }
        if let storeRef {
            Task { @MainActor in
                storeRef.applyGarageBikes(refreshedBikes)
                storeRef.refreshTerritoryDashboard()
                storeRef.refreshRideHistory()
            }
        }
        return record
    }

    public func recordImportedActivities(_ activities: [ImportedActivity]) throws {
        guard !activities.isEmpty else { return }
        var processedCount = 0
        var lastPersisted: (ImportedActivity, String, Int64, Int64)?
        for activity in activities {
            guard let first = activity.track.points.first, let lastPoint = activity.track.points.last else { continue }
            let startMs = max(0, first.timestampMs)
            let endMs = max(startMs, lastPoint.timestampMs)
            let startRes8 = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
            guard startRes8 != 0 else { continue }
            let rideId = TraVerseUuidV7Generator.generate(timestampMs: startMs)
            let res7Parents = try Set(activity.cells.map { try nativeCore.cellToParent($0, resolution: 7) }).sorted()
            let nativeClassification = try nativeCore.classifyTrack(activity.track.points, elevationProvider: elevationProvider)
            let effectiveClassification = Self.resolvedClassification(
                nativeClassification: nativeClassification,
                fallbackSegments: activity.classifiedSegments,
                fallbackFlag: activity.integrityFlag,
                pointCount: activity.track.points.count
            )
            let distanceMeters = LiveWalRideRecorder.computeEligibleDistanceMeters(
                fixes: activity.track.points,
                classification: effectiveClassification,
                includeMotorized: activity.integrityFlag == .userOverriddenDescent
            )
            let providerName: String
            switch activity.track.format {
            case .fit: providerName = "FILE_IMPORT_FIT"
            case .gpx: providerName = "FILE_IMPORT_GPX"
            case .tcx: providerName = "FILE_IMPORT_TCX"
            }
            let record = AtlasMainRideRecord(
                rideId: rideId,
                riderId: riderID,
                bikeId: activeDefaultBikeId(),
                title: nil,
                startedAtMs: startMs,
                endedAtMs: endMs,
                distanceMeters: distanceMeters,
                startH3Res8: startRes8,
                unlockedHexIds: activity.cells.sorted(),
                res7FilterHexIds: res7Parents,
                sourceProvider: providerName,
                integrityFlag: activity.integrityFlag,
                fixes: activity.track.points,
                classification: effectiveClassification,
                dropDiscardedFixes: false
            )
            // INVARIANT: ADR-003 §2.4 — deduplicate and commit to main.sqlite BEFORE updating in-memory unlockedCells.
            let canonicalRideId = try persistence.ingestMainRideSync(record: record)
            let persistedHexes = try persistence.unlockedCellIDsSync()
            let refreshedBikes = (try? persistence.listBikesWithMileageSync()) ?? []
            lock.withLock {
                unlockedCells = Set(persistedHexes)
                cachedBikes = refreshedBikes
            }
            processedCount += 1
            if canonicalRideId == rideId {
                lastPersisted = (activity, canonicalRideId, startMs, endMs)
            }
        }
        guard processedCount > 0 else {
            throw CocoaError(.fileReadCorruptFile)
        }
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
        let (storeRefAfterImport, latestBikes) = lock.withLock { (store, cachedBikes) }
        if let storeRefAfterImport {
            Task { @MainActor in
                storeRefAfterImport.applyGarageBikes(latestBikes)
                storeRefAfterImport.refreshDatabaseSummary()
                storeRefAfterImport.refreshTerritoryDashboard()
                storeRefAfterImport.refreshRideHistory()
            }
        }
        guard let (last, lastRideId, startMs, endMs) = lastPersisted else { return }
        lock.withLock {
            activeOverrideTarget = .importedActivity(last, rideId: lastRideId, startedAtMs: startMs, endedAtMs: endMs)
        }
        if last.integrityFlag == .trimmedMotorized {
            let storeRef = lock.withLock { store }
            let quarantinedCount = max(1, last.classifiedSegments.filter { $0.classification == .suspectedMotorized }.count)
            Task { @MainActor in
                storeRef?.postRide.integrity = .trimmedMotorized
                storeRef?.postRide.canOverrideDescent = true
                storeRef?.postRide.quarantinedSegmentCount = quarantinedCount
                storeRef?.postRide.acceptedHexCount = last.cells.count
            }
        }
    }

    public func recordLiveFix(_ point: NativeTrackPoint) {
        let shouldIgnore = lock.withLock { isPaused }
        guard !shouldIgnore else { return }
        let guidanceRideId = walRecorder.currentRideId
        let guidanceSampleMs = IosPhoneGuidanceOwner.sampleTime(
            timestampMs: point.timestampMs,
            receivedWallMs: Int64(Date().timeIntervalSince1970 * 1_000),
            receivedUptimeMs: Int64(ProcessInfo.processInfo.systemUptime * 1_000)
        )

        let cell = try? nativeCore.latLngToCell(lat: point.lat, lon: point.lon, resolution: 10)
        let cellCenter: (lat: Double, lon: Double)? = cell.flatMap { try? nativeCore.cellToLatLng($0) }
        let cellParent: UInt64? = cell.flatMap { try? nativeCore.cellToParent($0, resolution: 7) }
        let currentLocation = RedactedGeoPoint(latDeg: point.lat, lonDeg: point.lon)
        let speedMps: Double? = (point.speed.isFinite && point.speed >= 0) ? Double(point.speed) : nil
        let accuracyM: Double? = (point.accuracy.isFinite && point.accuracy >= 0) ? Double(point.accuracy) : nil
        let nowMs = point.timestampMs > 0 ? point.timestampMs : Int64(Date().timeIntervalSince1970 * 1_000.0)

        struct LiveFixDispatch {
            let distance: Double
            let elapsedMs: Int64
            let elevationGainMeters: Double
            let hexCount: Int
            let currentSpeedMps: Double?
            let isAutoPaused: Bool
            let liveSessionCells: [FogCellInput]?
            let liveTrack: [RedactedGeoPoint]?
            let rerouteRequest: (waypoints: [RedactedGeoPoint], optimization: TraVerseRouteOptimization, packDir: URL)?
            let storeRef: TraVerseUiStore?
        }

        let dispatch: LiveFixDispatch = lock.withLock {
            guard !isPaused else {
                return LiveFixDispatch(
                    distance: activeDistanceMeters,
                    elapsedMs: activeElapsedMs,
                    elevationGainMeters: activeElevationGainMeters,
                    hexCount: activeCells.subtracting(rideBaselineCells).count,
                    currentSpeedMps: 0.0,
                    isAutoPaused: false,
                    liveSessionCells: nil,
                    liveTrack: nil,
                    rerouteRequest: nil,
                    storeRef: nil
                )
            }

            // 1. Pocket-safe Auto-Pause state machine (runs inside 1 Hz background location callback).
            let pauseTick = autoPauseDetector.onFix(
                coordinate: currentLocation,
                speedMps: speedMps,
                nowMs: nowMs
            )
            let autoPaused = pauseTick.state == .autoPaused

            // INVARIANT: Match wal.cpp gap-break rule (defaultGapBreakMs = 30s) so live HUD metrics never jump across tunnels and drop on WAL finalization.
            if !autoPaused, let prev = lastFix, prev.segment == point.segment {
                let isContinuous = point.timestampMs >= prev.timestampMs
                    && (UInt64(bitPattern: point.timestampMs) &- UInt64(bitPattern: prev.timestampMs)) <= LiveWalRideRecorder.defaultGapBreakMs
                if isContinuous {
                    activeDistanceMeters += LiveLocationFixFilter.haversineMeters(
                        lat1: prev.lat, lon1: prev.lon,
                        lat2: point.lat, lon2: point.lon
                    )
                    activeElapsedMs += max(0, pauseTick.activeDurationDeltaMs > 0 ? pauseTick.activeDurationDeltaMs : (point.timestampMs - prev.timestampMs))
                }
            }
            if !autoPaused {
                let resolvedAlt: Double? = point.altitude.isFinite
                    ? Double(point.altitude)
                    : elevationProvider?(point.lat, point.lon)
                if let resolvedAlt, resolvedAlt.isFinite {
                    if let prevAlt = lastValidAltitudeMeters, resolvedAlt > prevAlt + 1.5 {
                        activeElevationGainMeters += (resolvedAlt - prevAlt)
                        lastValidAltitudeMeters = resolvedAlt
                    } else if lastValidAltitudeMeters == nil || resolvedAlt < (lastValidAltitudeMeters! - 1.5) {
                        lastValidAltitudeMeters = resolvedAlt
                    }
                }
                if liveSessionTrackPoints.isEmpty
                    || LiveLocationFixFilter.haversineMeters(
                        lat1: liveSessionTrackPoints.last!.latDeg,
                        lon1: liveSessionTrackPoints.last!.lonDeg,
                        lat2: currentLocation.latDeg,
                        lon2: currentLocation.lonDeg
                    ) >= 4.0 {
                    liveSessionTrackPoints.append(currentLocation)
                }
            }
            lastFix = point

            var newlyAddedCell = false
            if let cell, activeCells.insert(cell).inserted {
                if !rideBaselineCells.contains(cell), let center = cellCenter, let parent = cellParent {
                    liveSessionCellInputs.append(
                        FogCellInput(cellId: cell, parentBucketId: parent, centerLat: center.lat, centerLon: center.lon)
                    )
                    newlyAddedCell = true
                }
            }

            // Throttle live HUD fog-corridor overlay every 1-2 newly unlocked hexes.
            let shouldPushLiveCells = newlyAddedCell && (liveSessionCellInputs.count - lastPublishedLiveCellCount >= 1)
            if shouldPushLiveCells {
                lastPublishedLiveCellCount = liveSessionCellInputs.count
            }

            // 2. Pocket-safe Off-Route Auto-Reroute evaluation directly in 1 Hz callback.
            var rerouteRequest: (waypoints: [RedactedGeoPoint], optimization: TraVerseRouteOptimization, packDir: URL)?
            if !autoPaused, !phoneOwnsGuidance,
               currentPlannedRouteCoords.count >= 2,
               let packDir = installedPackDirectory,
               let progress = RouteManeuverExtractor.computeProgress(
                   location: currentLocation,
                   routePoints: currentPlannedRouteCoords,
                   maneuvers: currentExtractedManeuvers,
                   previousAlongRouteMeters: currentRouteAlongMeters
               ) {
                currentRouteAlongMeters = progress.alongRouteMeters
                let decision = offRouteEngine.evaluate(
                    riderCoordinate: currentLocation,
                    crossTrackMeters: progress.crossTrackMeters,
                    alongRouteMeters: progress.alongRouteMeters,
                    horizontalAccuracyMeters: accuracyM,
                    speedMps: speedMps,
                    nowMs: nowMs
                )
                if case .triggerReroute(let remainingWaypoints, let preferredOpt) = decision {
                    offRouteEngine.markRerouteStarted()
                    rerouteRequest = (remainingWaypoints, preferredOpt, packDir)
                }
            }

            return LiveFixDispatch(
                distance: activeDistanceMeters,
                elapsedMs: activeElapsedMs,
                elevationGainMeters: activeElevationGainMeters,
                hexCount: activeCells.subtracting(rideBaselineCells).count,
                currentSpeedMps: autoPaused ? 0.0 : speedMps,
                isAutoPaused: autoPaused,
                liveSessionCells: shouldPushLiveCells ? liveSessionCellInputs : nil,
                liveTrack: liveSessionTrackPoints.count >= 2 ? liveSessionTrackPoints : nil,
                rerouteRequest: rerouteRequest,
                storeRef: store
            )
        }

        if let req = dispatch.rerouteRequest {
            executePocketAutoReroute(
                remainingWaypoints: req.waypoints,
                preferredOptimization: req.optimization,
                packDirectory: req.packDir,
                nowMs: nowMs,
                storeRef: dispatch.storeRef
            )
        }

        guard let storeRef = dispatch.storeRef else { return }
        Task { @MainActor in
            storeRef.handleLiveWalFixRecorded(
                distanceMeters: dispatch.distance,
                elapsedMs: dispatch.elapsedMs,
                newHexCount: dispatch.hexCount,
                currentLocation: currentLocation,
                currentSpeedMps: dispatch.currentSpeedMps,
                isAutoPaused: dispatch.isAutoPaused,
                elevationGainMeters: dispatch.elevationGainMeters,
                liveSessionCells: dispatch.liveSessionCells,
                liveTrackPoints: dispatch.liveTrack,
                sourceRideId: guidanceRideId
            )
            if let guidanceRideId, let guidanceSampleMs {
                storeRef.acceptPhoneGuidanceFix(
                    rideId: guidanceRideId, point: currentLocation, sampleMs: guidanceSampleMs,
                    accuracy: accuracyM ?? .nan, speed: speedMps ?? .nan
                )
            }
        }
    }

    @discardableResult
    internal func triggerPocketAutoRerouteForTesting(
        remainingWaypoints: [RedactedGeoPoint],
        preferredOptimization: TraVerseRouteOptimization = .fastest,
        packDirectory: URL,
        nowMs: Int64
    ) -> Task<Void, Never>? {
        let storeRef = lock.withLock { store }
        return executePocketAutoReroute(
            remainingWaypoints: remainingWaypoints,
            preferredOptimization: preferredOptimization,
            packDirectory: packDirectory,
            nowMs: nowMs,
            storeRef: storeRef
        )
    }

    @discardableResult
    private func executePocketAutoReroute(
        remainingWaypoints: [RedactedGeoPoint],
        preferredOptimization: TraVerseRouteOptimization,
        packDirectory: URL,
        nowMs: Int64,
        storeRef: TraVerseUiStore?
    ) -> Task<Void, Never>? {
        let expectedPackPath = packDirectory.standardizedFileURL.path
        let expectedGeneration: UInt64 = lock.withLock {
            guard isRideSessionActive,
                  installedPackDirectory?.standardizedFileURL.path == expectedPackPath else {
                return 0
            }
            navigationSessionGeneration &+= 1
            activeAutoRerouteTask?.cancel()
            activeAutoRerouteTask = nil
            return navigationSessionGeneration
        }
        guard expectedGeneration != 0 else { return nil }

        if let storeRef {
            Task { @MainActor in
                guard self.isRerouteGenerationStillCurrent(expectedGeneration, expectedPackPath: expectedPackPath) else { return }
                storeRef.handleAutoRerouteStarted()
            }
        }
        let profile = activeBikeProfile()
        let prefs = TraVerseRoutingPreferences(
            roadPreference: lock.withLock { currentRoutingPreferences.roadPreference },
            optimization: preferredOptimization
        )
        let rerouteTask = Task.detached(priority: .userInitiated) { [weak self] in
            guard let self else { return }
            do {
                let result: NativeRouteResult = try self.routingLock.withLock {
                    try self.nativeCore.bicycleRouteWithManeuvers(
                        packDirectory: packDirectory,
                        waypoints: remainingWaypoints,
                        preferences: prefs.toNative(profile: profile, maxAlternates: 0),
                        language: VoiceLocale.currentSystemDefault() == .ru ? .ru : .en
                    )
                }
                guard !Task.isCancelled else { return }
                guard result.points.count >= 2 else {
                    throw NativeCoreBridgeError.unavailable
                }
                let planned = result.points.enumerated().map { idx, coord in
                    NativeTrackPoint(timestampMs: Int64(idx) * 1_000, lat: coord.latDeg, lon: coord.lonDeg, segment: 0)
                }
                let safeManeuvers = Self.validatedOdinManeuvers(result.maneuvers, for: result.points)
                let extracted: [RouteManeuver] = !safeManeuvers.isEmpty
                    ? RouteManeuverExtractor.extractFromOdin(safeManeuvers, routePoints: result.points)
                    : RouteManeuverExtractor.extractFromPoints(result.points)
                let effectiveWaypoints = remainingWaypoints.count >= 2
                    ? remainingWaypoints
                    : [result.points[0], result.points[result.points.count - 1]]

                // INVARIANT: Verify generation, active ride, and pack identity atomically before mutating runtime state.
                let applied: Bool = self.lock.withLock {
                    guard self.isRideSessionActive,
                          self.navigationSessionGeneration == expectedGeneration,
                          self.installedPackDirectory?.standardizedFileURL.path == expectedPackPath else {
                        return false
                    }
                    self.currentPlannedRoute = planned
                    self.currentPlannedRouteCoords = result.points
                    self.currentPlannedManeuvers = safeManeuvers
                    self.currentExtractedManeuvers = extracted
                    self.currentRouteAlongMeters = nil
                    self.currentRoutingPreferences = prefs
                    self.offRouteEngine.markRerouteSucceeded(
                        nowMs: nowMs,
                        newWaypoints: effectiveWaypoints,
                        newRoutePoints: result.points
                    )
                    self.activeAutoRerouteTask = nil
                    return true
                }
                guard applied, !Task.isCancelled else { return }
                if let storeRef {
                    let distMeters = result.distanceMeters > 0
                        ? result.distanceMeters
                        : (QuestRouteMetricsCalculator.remainingDistanceMeters(from: nil, along: result.points, fallbackTotalMeters: 0.0) ?? 0.0)
                    await MainActor.run {
                        guard !Task.isCancelled,
                              self.isRerouteGenerationStillCurrent(expectedGeneration, expectedPackPath: expectedPackPath),
                              storeRef.activeRide.isRideActive else {
                            return
                        }
                        storeRef.handleAutoRerouteSucceeded(
                            routePoints: result.points,
                            odinManeuvers: safeManeuvers,
                            totalDistanceMeters: distMeters
                        )
                    }
                }
            } catch {
                let stillCurrent: Bool = self.lock.withLock {
                    guard self.isRideSessionActive,
                          self.navigationSessionGeneration == expectedGeneration,
                          self.installedPackDirectory?.standardizedFileURL.path == expectedPackPath else {
                        return false
                    }
                    self.offRouteEngine.markRerouteFailed(nowMs: nowMs)
                    self.activeAutoRerouteTask = nil
                    return true
                }
                guard stillCurrent, !Task.isCancelled, let storeRef else { return }
                await MainActor.run {
                    guard !Task.isCancelled,
                          self.isRerouteGenerationStillCurrent(expectedGeneration, expectedPackPath: expectedPackPath),
                          storeRef.activeRide.isRideActive else {
                        return
                    }
                    storeRef.handleAutoRerouteFailed()
                }
            }
        }
        lock.withLock {
            if navigationSessionGeneration == expectedGeneration {
                activeAutoRerouteTask = rerouteTask
            } else {
                rerouteTask.cancel()
            }
        }
        return rerouteTask
    }

    public func notifyAuthorizationChanged(_ status: LocationAuthorizationStatus, accuracy: LocationAccuracyLevel) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveLocationAuthorizationChange(status, accuracy: accuracy)
        }
    }

    public func notifyUserLocationUpdated(_ location: RedactedGeoPoint) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveUserLocationUpdate(location)
        }
    }

    public func notifyHeadingUpdated(_ sample: LiveHeadingSample) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveHeadingUpdate(sample)
        }
    }

    public func notifyLocationTelemetryUpdated(_ telemetry: LiveLocationTelemetry) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveLocationTelemetryUpdate(telemetry)
        }
    }

    public func startRide(title: String?) -> Bool {
        startRide(title: title, questId: nil)
    }

    public func startRide(title: String?, questId: String?) -> Bool {
        let persisted = (try? persistence.unlockedCellIDsSync()) ?? []
        let normalizedQuestId = questId.flatMap { raw in
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        lock.withLock {
            invalidateActiveAutoRerouteLocked()
            isRideSessionActive = true
            unlockedCells.formUnion(persisted)
            rideBaselineCells = unlockedCells
            activeRideTitle = title
            activeRideQuestId = normalizedQuestId
            activeRideBikeId = selectedBikeId
            isPaused = false
            lastFix = nil
            activeDistanceMeters = 0
            activeElapsedMs = 0
            lastFinalizedActiveElapsedMs = 0
            activeElevationGainMeters = 0
            lastValidAltitudeMeters = nil
            activeCells.removeAll()
            liveSessionCellInputs.removeAll()
            liveSessionTrackPoints.removeAll()
            lastPublishedLiveCellCount = 0
            currentRouteAlongMeters = nil
            autoPauseDetector.reset()
        }
        return true
    }

    @discardableResult
    public func finalizeActiveRideFromWal() -> RecoveredWalRide? {
        let pauseControllerRef = lock.withLock { pauseController }
        let locationAdapter = (pauseControllerRef as? LiveCoreLocationAdapter).flatMap {
            $0.walRecorder === walRecorder ? $0 : nil
        }
        let finalizingSession: LiveCoreLocationAdapter.RecordingSession?
        if let locationAdapter {
            switch locationAdapter.claimWalFinalization() {
            case .active(let session):
                finalizingSession = session
            case .stoppedForPermission(let session):
                let storeRef = lock.withLock { store }
                Task { @MainActor in
                    guard let storeRef, storeRef.activeRide.phase == .finalizing,
                          locationAdapter.isCurrentPermissionStop(session) else { return }
                    self.lock.withLock {
                        self.invalidateActiveAutoRerouteLocked()
                        self.isRideSessionActive = false
                        self.isPaused = false
                        self.lastFix = nil
                    }
                    storeRef.notifyRideFinalizationFailed(
                        message: "Запись остановлена после отзыва доступа к GPS. WAL сохранён для восстановления.",
                        rideId: session.rideId,
                        locationAlreadyStopped: true
                    )
                }
                return nil
            case .inFlight, .unavailable:
                return nil
            }
        } else {
            finalizingSession = nil
        }
        let (storeRef, rideTitle, rideQuestId, rideBikeId, sessionActiveElapsedMs) = lock.withLock {
            invalidateActiveAutoRerouteLocked()
            isRideSessionActive = false
            isPaused = false
            lastFix = nil
            let capturedQuestId = activeRideQuestId
            let capturedBikeId = activeRideBikeId ?? selectedBikeId
            let capturedElapsedMs = activeElapsedMs
            lastFinalizedActiveElapsedMs = capturedElapsedMs
            activeRideQuestId = nil
            activeRideBikeId = nil
            return (store, activeRideTitle, capturedQuestId, capturedBikeId, capturedElapsedMs)
        }
        let activeRideId = finalizingSession?.rideId ?? walRecorder.currentRideId
        func completeLocationSession(removeWalId: String? = nil, removeAfterStop: Bool = false) {
            if let locationAdapter, let finalizingSession {
                locationAdapter.completeWalFinalization(finalizingSession, removeWal: removeWalId == finalizingSession.rideId)
                return
            }
            if !removeAfterStop, let removeWalId { walRecorder.removeWalFile(rideId: removeWalId) }
            pauseControllerRef?.stopBackgroundSession()
            if removeAfterStop, let removeWalId { walRecorder.removeWalFile(rideId: removeWalId) }
        }
        // INVARIANT: ADR-003 §2.3 — keep WAL intact during recovery; delete WAL only after main.sqlite commit succeeds.
        let recovered: RecoveredWalRide?
        var durable: LiveWalRideRecorder.DurableFinish?
        var discardedDurableEmpty = false
        do {
            if let locationAdapter, let finalizingSession {
                switch try locationAdapter.recoverFinalizingWal(finalizingSession) {
                case .ordinary(let ordinary): recovered = ordinary
                case .durableEmpty:
                    discardedDurableEmpty = true
                    recovered = nil
                case .durable(let finish):
                    durable = finish
                    recovered = finish.ride
                }
            } else {
                recovered = try walRecorder.finalizeActiveRide(confirmedDescent: false, removeWalAfterRecovery: false)
            }
        } catch LiveCoreLocationAdapter.WalFinalizationError.superseded {
            completeLocationSession()
            return nil
        } catch {
            completeLocationSession()
            Task { @MainActor in
                storeRef?.notifyRideFinalizationFailed(
                    message: "Не удалось прочитать WAL-файл заезда — данные сохранены на диске для восстановления.",
                    rideId: activeRideId
                )
            }
            return nil
        }

        guard let recovered else {
            completeLocationSession(removeWalId: discardedDurableEmpty ? nil : activeRideId, removeAfterStop: true)
            Task { @MainActor in storeRef?.notifyRideDiscardedEmpty(rideId: activeRideId) }
            return nil
        }

        let savedRide: AtlasMainRideRecord
        do {
            savedRide = try persistRecoveredRideSync(
                recovered, title: rideTitle, questId: rideQuestId, bikeId: rideBikeId
            ) { record in
                guard let durable else {
                    try persistence.saveMainRideSync(record: record)
                    return
                }
                guard record.rideId == durable.claim.rideID, record.riderId == durable.claim.riderID,
                      let writer = persistence as? any CheckedWalMainRideWriting
                else { throw RecoveryError.checkedCommitUnconfirmed }
                try durable.owner.submit(durable.claim)
                guard try writer.insertCheckedWalMainRide(record)
                else { throw RecoveryError.checkedCommitUnconfirmed }
                // An acknowledged save remains successful if the filesystem cannot be retired.
                if (try? durable.owner.retireAfterCommit(durable.claim)) != nil {
                    try? durable.owner.removeRetired(durable.claim.operation)
                }
            }
        } catch {
            completeLocationSession()
            Task { @MainActor in
                storeRef?.notifyRideFinalizationFailed(
                    message: "Не удалось сохранить заезд в main.sqlite — WAL сохранён на диске для восстановления.",
                    rideId: activeRideId
                )
            }
            return nil
        }

        let sessionNewHexCount = lock.withLock {
            Set(recovered.unlockedCells).subtracting(rideBaselineCells).count
        }
        completeLocationSession(removeWalId: durable == nil ? recovered.rideId : nil)
        Task { @MainActor in
            storeRef?.notifyCompletedRideAvailable(
                rideId: recovered.rideId,
                distanceMeters: recovered.distanceMeters,
                newHexCount: sessionNewHexCount
            )
            storeRef?.applyRecoveredWalRide(
                recovered,
                recordedBikeId: savedRide.bikeId,
                sessionNewHexCount: sessionNewHexCount,
                activeDurationMs: sessionActiveElapsedMs > 0 ? sessionActiveElapsedMs : nil
            )
        }
        return recovered
    }

    public func loadPostRideSummary(rideId: String) {
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
    }

    public func loadCompletedRideSummaryIfAvailable() {
        persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
    }

    public func prepareExportPreview(seed: Int64, forSocialShare: Bool) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in storeRef?.notifyExportPreviewReady() }
    }

    public func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool {
        savePrivacyZoneReturningId(
            name: name,
            radiusMeters: radiusMeters,
            center: center,
            updateExisting: false,
            targetZoneId: nil
        ).saved
    }

    public func savePrivacyZone(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool
    ) -> Bool {
        savePrivacyZoneReturningId(
            name: name,
            radiusMeters: radiusMeters,
            center: center,
            updateExisting: updateExisting,
            targetZoneId: nil
        ).saved
    }

    public func savePrivacyZoneReturningId(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool,
        targetZoneId: String?
    ) -> TraVersePrivacyZoneSaveResult {
        let zone: PersistedPrivacyZone
        if updateExisting {
            let activeZones = (try? persistence.activePrivacyZonesSync()) ?? lock.withLock { persistedPrivacyZones }
            // INVARIANT: match exact targetZoneId; fallback to first zone ONLY when targetZoneId == nil so editing zone N never mutates zone 1.
            let matchedExisting: PersistedPrivacyZone? = {
                if let targetZoneId {
                    return activeZones.first(where: { $0.id == targetZoneId })
                }
                return activeZones.first
            }()
            guard let existing = matchedExisting else {
                return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
            }
            let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
            let clampedRadius = existing.kind == "HOME" ? max(500.0, radiusMeters) : max(100.0, radiusMeters)
            zone = PersistedPrivacyZone(
                id: existing.id,
                name: trimmedName.isEmpty ? existing.name : trimmedName,
                kind: existing.kind,
                centerLatDeg: existing.centerLatDeg,
                centerLonDeg: existing.centerLonDeg,
                radiusMeters: clampedRadius,
                jitterLatDeg: existing.jitterLatDeg,
                jitterLonDeg: existing.jitterLonDeg,
                createdAtMs: existing.createdAtMs,
                active: existing.active
            )
        } else {
            guard let center else {
                return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
            }
            guard let created = try? PersistedPrivacyZone.createWithPersistedJitter(
                name: name,
                kind: "HOME",
                center: center,
                radiusMeters: radiusMeters
            ) else {
                return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
            }
            zone = created
        }
        do {
            try persistence.savePrivacyZoneSync(zone)
            persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
            let updatedZones = try persistence.activePrivacyZonesSync()
            let storeRef = lock.withLock { () -> TraVerseUiStore? in
                persistedPrivacyZones = updatedZones
                return store
            }
            Task { @MainActor in
                storeRef?.atlasMap.privacyZoneMasked = !updatedZones.isEmpty
                storeRef?.privacyZone.activeZoneCount = updatedZones.count
                storeRef?.postRide.activePrivacyZoneCount = updatedZones.count
                storeRef?.postRide.privacyZoneRadiusMeters = updatedZones.first.map { Int($0.radiusMeters.rounded()) }
                if let first = updatedZones.first {
                    storeRef?.postRide.privacyZoneName = first.name
                }
                storeRef?.refreshDatabaseSummary()
            }
            return TraVersePrivacyZoneSaveResult(saved: true, zoneId: zone.id)
        } catch {
            return TraVersePrivacyZoneSaveResult(saved: false, zoneId: nil)
        }
    }

    public func startActivityImport(fileURLs: [URL]) -> Bool { false }

    public func overrideQuarantinedDescent() {
        let (target, storeRef) = lock.withLock { (activeOverrideTarget, store) }
        guard let target else { return }

        switch target {
        case let .recordedRide(finalized, title, questId, bikeId):
            guard finalized.integrityFlag == .trimmedMotorized else { return }
            do {
                let classification = try nativeCore.classifyTrack(finalized.fixes, elevationProvider: elevationProvider)
                let restoredCells = try nativeCore.trackToCells(
                    finalized.fixes,
                    resolution: 10,
                    confirmedDescent: true,
                    elevationProvider: elevationProvider
                ).sorted()
                let recomputedDistance = LiveWalRideRecorder.computeEligibleDistanceMeters(
                    fixes: finalized.fixes,
                    classification: classification,
                    includeMotorized: true
                )
                let updated = RecoveredWalRide(
                    rideId: finalized.rideId,
                    bikeId: bikeId,
                    fixes: finalized.fixes,
                    unlockedCells: restoredCells,
                    startH3Res8: finalized.startH3Res8,
                    distanceMeters: recomputedDistance,
                    startedAtMs: finalized.startedAtMs,
                    endedAtMs: finalized.endedAtMs,
                    segmentCount: finalized.segmentCount,
                    gapBreakCount: finalized.gapBreakCount,
                    droppedCorruptTail: finalized.droppedCorruptTail,
                    integrityFlag: .userOverriddenDescent,
                    suspectedMotorizedCount: 0,
                    classification: classification
                )
                // INVARIANT: Commit override to main.sqlite BEFORE mutating unlockedCells or disabling retry UI.
                let savedRide = try persistRecoveredRideSync(updated, title: title, questId: questId)
                let (sessionNewCount, capturedElapsedMs) = lock.withLock { () -> (Int, Int64?) in
                    _lastDescentOverrideError = nil
                    let newCount = Set(updated.unlockedCells).subtracting(rideBaselineCells).count
                    let elapsed = lastFinalizedActiveElapsedMs > 0 ? lastFinalizedActiveElapsedMs : nil
                    return (newCount, elapsed)
                }
                Task { @MainActor in
                    storeRef?.applyRecoveredWalRide(
                        updated,
                        recordedBikeId: savedRide.bikeId,
                        sessionNewHexCount: sessionNewCount,
                        activeDurationMs: capturedElapsedMs
                    )
                }
            } catch {
                let message = Self.descentOverrideFailureMessage(for: error)
                lock.withLock {
                    _lastDescentOverrideError = message
                }
                Task { @MainActor in
                    storeRef?.notifyDescentOverrideFailed(message: message)
                }
            }

        case let .importedActivity(imported, rideId, startMs, endMs):
            guard imported.integrityFlag == .trimmedMotorized else { return }
            do {
                guard let first = imported.track.points.first else {
                    throw CocoaError(.fileReadCorruptFile)
                }
                let nativeClassification = try nativeCore.classifyTrack(imported.track.points, elevationProvider: elevationProvider)
                let effectiveClassification = Self.resolvedClassification(
                    nativeClassification: nativeClassification,
                    fallbackSegments: imported.classifiedSegments,
                    fallbackFlag: imported.integrityFlag,
                    pointCount: imported.track.points.count
                )
                let restoredCells = try nativeCore.trackToCells(
                    imported.track.points,
                    resolution: 10,
                    confirmedDescent: true,
                    elevationProvider: elevationProvider
                ).sorted()
                let recomputedDistance = LiveWalRideRecorder.computeEligibleDistanceMeters(
                    fixes: imported.track.points,
                    classification: effectiveClassification,
                    includeMotorized: true
                )
                let startRes8 = try nativeCore.latLngToCell(lat: first.lat, lon: first.lon, resolution: 8)
                guard startRes8 != 0 else {
                    throw CocoaError(.fileReadCorruptFile)
                }
                let res7Parents = try Set(restoredCells.map { try nativeCore.cellToParent($0, resolution: 7) }).sorted()
                let providerName: String
                switch imported.track.format {
                case .fit: providerName = "FILE_IMPORT_FIT"
                case .gpx: providerName = "FILE_IMPORT_GPX"
                case .tcx: providerName = "FILE_IMPORT_TCX"
                }
                let record = AtlasMainRideRecord(
                    rideId: rideId,
                    riderId: riderID,
                    title: nil,
                    startedAtMs: startMs,
                    endedAtMs: endMs,
                    distanceMeters: recomputedDistance,
                    startH3Res8: startRes8,
                    unlockedHexIds: restoredCells,
                    res7FilterHexIds: res7Parents,
                    sourceProvider: providerName,
                    integrityFlag: .userOverriddenDescent,
                    fixes: imported.track.points,
                    classification: effectiveClassification,
                    dropDiscardedFixes: false
                )
                // INVARIANT: Commit override to main.sqlite BEFORE mutating unlockedCells or disabling retry UI.
                try persistence.saveMainRideSync(record: record)
                persistence.requestConfirmedRideProgressRefresh(riderId: riderID)
                let updated = ImportedActivity(
                    track: imported.track,
                    cells: restoredCells,
                    integrityFlag: .userOverriddenDescent,
                    classifiedSegments: imported.classifiedSegments
                )
                lock.withLock {
                    activeOverrideTarget = .importedActivity(updated, rideId: rideId, startedAtMs: startMs, endedAtMs: endMs)
                    unlockedCells.formUnion(updated.cells)
                    _lastDescentOverrideError = nil
                }
                Task { @MainActor in
                    storeRef?.postRide.errorMessage = nil
                    storeRef?.postRide.acceptedDistanceKm = String(format: "%.1f", max(0.0, recomputedDistance) / 1000.0)
                    storeRef?.postRide.integrity = .userOverriddenDescent
                    storeRef?.postRide.quarantinedSegmentCount = 0
                    storeRef?.postRide.canOverrideDescent = false
                    storeRef?.postRide.acceptedHexCount = updated.cells.count
                    storeRef?.refreshTerritory()
                }
            } catch {
                let message = Self.descentOverrideFailureMessage(for: error)
                lock.withLock {
                    _lastDescentOverrideError = message
                }
                Task { @MainActor in
                    storeRef?.notifyDescentOverrideFailed(message: message)
                }
            }
        }
    }

    private static func resolvedClassification(
        nativeClassification: NativeTrackClassification,
        fallbackSegments: [NativeClassifiedSegment],
        fallbackFlag: NativeIntegrityFlag,
        pointCount: Int
    ) -> NativeTrackClassification {
        if !nativeClassification.segments.isEmpty || fallbackSegments.isEmpty {
            return nativeClassification
        }
        let motorizedCount = fallbackSegments.filter { $0.classification == .suspectedMotorized }.count
        let teleportCount = fallbackSegments.filter { $0.classification == .breakTeleport }.count
        let unverifiedCount = fallbackSegments.filter { $0.classification == .unverifiedNoTimestamp }.count
        return NativeTrackClassification(
            integrityFlag: motorizedCount > 0 ? .trimmedMotorized : fallbackFlag,
            segments: fallbackSegments,
            pointDiscarded: [Bool](repeating: false, count: pointCount),
            suspectedMotorizedCount: motorizedCount,
            teleportBreakCount: teleportCount,
            unverifiedNoTimestampCount: unverifiedCount
        )
    }

    private static func descentOverrideFailureMessage(for error: Error) -> String {
        if let cocoa = error as? CocoaError, cocoa.code == .fileWriteOutOfSpace {
            return "Не удалось сохранить подтверждение спуска в main.sqlite: недостаточно места на устройстве. Повторите попытку."
        }
        if let posix = error as? POSIXError, posix.code == .ENOSPC {
            return "Не удалось сохранить подтверждение спуска в main.sqlite: недостаточно места на устройстве. Повторите попытку."
        }
        return "Не удалось сохранить подтверждение спуска в main.sqlite. Повторите попытку."
    }

    // MARK: - Smart Garage 2.2 Persistence (Backed by SQLDelight v4 IosAtlasStorage / main.sqlite)

    public func loadSmartGarageData(
        forBikeId bikeId: String
    ) -> (schedules: [PersistedMaintenanceSchedule], meta: [PersistedMaintenanceScheduleMeta], history: [PersistedMaintenanceHistoryEntry], backupEligibleOdometerMeters: Double) {
        let schedules = (try? persistence.listMaintenanceSchedulesSync(bikeId: bikeId)) ?? []
        let meta = (try? persistence.listMaintenanceScheduleMetaSync(bikeId: bikeId)) ?? []
        let history = (try? persistence.listMaintenanceHistorySync(bikeId: bikeId)) ?? []
        let bikes = (try? persistence.listBikesWithMileageSync()) ?? lock.withLock { cachedBikes }
        let odometerMeters = bikes.first(where: { $0.id == bikeId })?.totalDistanceMeters ?? 0.0
        return (schedules, meta, history, odometerMeters)
    }

    public func loadSmartGarageHealthKitInputs(
        forBikeId bikeId: String
    ) -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        (try? persistence.smartGarageHealthKitMileageInputsSync(bikeId: bikeId)) ?? ([], [])
    }

    @discardableResult
    public func addCustomMaintenanceComponent(
        bikeId: String,
        preset: MaintenanceComponentPreset,
        title: String,
        intervalKm: Int?,
        intervalDays: Int?,
        alreadyUsedKm: Double,
        alreadyElapsedDays: Int,
        notes: String?
    ) -> Bool {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedTitle = trimmed.isEmpty ? preset.fullDefaultTitleRu : trimmed
        let intervalMeters = intervalKm.flatMap { $0 >= 10 ? Double($0) * 1_000.0 : nil }
        let safeDays = intervalDays.flatMap { $0 >= 7 ? $0 : nil }
        guard intervalMeters != nil || safeDays != nil else { return false }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let bikes = (try? persistence.listBikesWithMileageSync()) ?? lock.withLock { cachedBikes }
        let backupEligibleOdo = bikes.first(where: { $0.id == bikeId })?.totalDistanceMeters ?? 0.0
        let safeUsedMeters = alreadyUsedKm.isFinite ? max(0.0, alreadyUsedKm) * 1_000.0 : 0.0
        let lastServicedOdo = backupEligibleOdo - safeUsedMeters
        let lastServicedAtMs = max(0, nowMs - Int64(max(0, alreadyElapsedDays)) * SmartGarage22Evaluator.millisPerDay)

        let schedule = PersistedMaintenanceSchedule(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            componentName: resolvedTitle,
            intervalMeters: intervalMeters,
            intervalDays: safeDays,
            lastServicedAtMs: lastServicedAtMs,
            lastServicedOdometerMeters: lastServicedOdo
        )
        let meta = PersistedMaintenanceScheduleMeta(
            scheduleId: schedule.id,
            presetKind: preset.rawValue,
            notes: notes,
            lastAlertedCycleToken: nil,
            createdAtMs: nowMs
        )
        do {
            try persistence.saveMaintenanceScheduleSync(schedule)
            try persistence.upsertMaintenanceScheduleMetaSync(meta)
            return true
        } catch {
            return false
        }
    }

    public func recordComponentServiced(
        bikeId: String,
        scheduleId: String,
        notes: String? = nil
    ) -> MaintenanceServiceUndoState? {
        guard let schedules = try? persistence.listMaintenanceSchedulesSync(bikeId: bikeId),
              let schedule = schedules.first(where: { $0.id == scheduleId }) else {
            return nil
        }
        let metas = (try? persistence.listMaintenanceScheduleMetaSync(bikeId: bikeId)) ?? []
        let meta = metas.first(where: { $0.scheduleId == scheduleId })
        let preset = meta?.preset ?? MaintenanceComponentPreset.infer(fromComponentName: schedule.componentName)
        let bikes = (try? persistence.listBikesWithMileageSync()) ?? lock.withLock { cachedBikes }
        // INVARIANT: Apple 5.1.3 — persist strictly backup-eligible (non-HealthKit) odometer in main.sqlite & maintenance_history.
        let backupEligibleOdo = bikes.first(where: { $0.id == bikeId })?.totalDistanceMeters ?? 0.0
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let entry = PersistedMaintenanceHistoryEntry(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: bikeId,
            scheduleId: scheduleId,
            componentName: SmartGarage22Evaluator.displayComponentName(schedule.componentName, preset: preset),
            presetKind: preset.rawValue,
            actionLabel: preset.actionVerbRu,
            servicedAtMs: nowMs,
            odometerMeters: backupEligibleOdo,
            notes: notes
        )
        do {
            let saved = try persistence.recordMaintenanceServiceAndHistorySync(entry: entry, newAlertCycleToken: nil)
            let updatedBikes = (try? persistence.listBikesWithMileageSync()) ?? bikes
            lock.withLock { cachedBikes = updatedBikes }
            return MaintenanceServiceUndoState(
                historyEntryId: saved.id,
                bikeId: bikeId,
                scheduleId: scheduleId,
                componentName: saved.componentName,
                previousServicedAtMs: schedule.lastServicedAtMs,
                previousServicedOdometerMeters: schedule.lastServicedOdometerMeters,
                previousAlertCycleToken: meta?.lastAlertedCycleToken
            )
        } catch {
            return nil
        }
    }

    @discardableResult
    public func undoMaintenanceService(_ undoState: MaintenanceServiceUndoState) -> Bool {
        do {
            let undone = try persistence.undoMaintenanceServiceSync(undoState)
            if undone, let updatedBikes = try? persistence.listBikesWithMileageSync() {
                lock.withLock { cachedBikes = updatedBikes }
            }
            return undone
        } catch {
            return false
        }
    }

    @discardableResult
    public func deleteMaintenanceComponent(scheduleId: String) -> Bool {
        (try? persistence.deleteMaintenanceScheduleSync(scheduleId: scheduleId)) ?? false
    }

    @discardableResult
    public func updateMaintenanceHistoryNote(entryId: String, notes: String?) -> Bool {
        (try? persistence.updateMaintenanceHistoryNoteSync(entryId: entryId, notes: notes)) ?? false
    }

    @discardableResult
    public func deleteMaintenanceHistoryEntry(entryId: String) -> Bool {
        (try? persistence.deleteMaintenanceHistoryEntrySync(entryId: entryId)) ?? false
    }

    public func stampMaintenanceAlertCycleTokens(_ tokensByScheduleId: [String: String]) {
        guard !tokensByScheduleId.isEmpty else { return }
        try? persistence.stampMaintenanceAlertCycleTokensSync(tokensByScheduleId)
    }

    public func selectPaywallSku(_ sku: TraVersePaywallSku) {}

    public func purchaseSelectedSku() {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            _ = await storeRef?.performSelectedPaywallPurchase()
        }
    }

    public func continueFree() {}

    private func refreshBillingState(isRideActive: Bool) {
        guard let adapter = billingAdapter else { return }
        let storeRef = lock.withLock { store }
        Task {
            let annualDisplay = await MainActor.run { storeRef?.paywall.annualPriceDisplay }
            let reconciliation = await adapter.refreshAndReconcile(
                isRideActive: isRideActive,
                annualPriceDisplay: annualDisplay
            )
            await MainActor.run {
                guard let storeRef else { return }
                storeRef.paywall.accessTier = Self.mapAccessState(reconciliation.accessState)
                storeRef.paywall.isPurchasePending = (reconciliation.accessState == .pendingUi)
                storeRef.paywall.showOfflineRecheckBanner = reconciliation.showOfflineRecheckBanner
                storeRef.paywall.activeRideDowngradeDeferred = reconciliation.activeRideDowngradeDeferred
                storeRef.paywall.showFoundingLifetimeOffer = reconciliation.showFoundingLifetimeOffer
                if !storeRef.paywall.showFoundingLifetimeOffer && storeRef.paywall.selectedSku == .foundingLifetime {
                    storeRef.paywall.selectedSku = .proAnnual
                }
            }
        }
    }

    private static func mapAccessState(_ state: BillingAccessState) -> TraVerseAccessTier {
        switch state {
        case .free: return .free
        case .proTrial: return .proTrial
        case .proActive: return .proActive
        case .proOfflineGrace: return .proOfflineGrace
        case .proLifetime: return .proLifetime
        case .pendingUi: return .pendingUi
        }
    }
}
