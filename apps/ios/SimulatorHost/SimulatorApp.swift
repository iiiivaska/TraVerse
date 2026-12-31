import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore

@main
struct SimulatorApp: App {
    var body: some Scene { WindowGroup { SimulatorAtlas() } }
}

private struct SimulatorAtlas: View {
    @State private var store: TraVerseUiStore?
    @State private var failed = false

    var body: some View {
        Group {
            if let store { TraVerseRootView(store: store) }
            else if failed { Text("Не удалось открыть тестовый Region Pack Москвы") }
            else { ProgressView() }
        }
        .task {
            do {
                let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
                let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
                let paths = try TraVerseStoragePaths.defaultContainer(baseDirectory: appSupport)
                let sources = ["Москва": documents.appendingPathComponent("ru-mow-moscow-center")]
                let root = paths.regionPacksDirectoryURL
                let installer = LiveRegionPackDownloadAdapter(root: root, sources: sources)
                _ = try await installer.resumeDownload(packName: "Москва")
                let installed = root.appendingPathComponent("ru-mow-moscow-center")
                let core = try DlopenNativeCoreBridge(libraryPath: Bundle.main.privateFrameworksURL!
                    .appendingPathComponent("libtraverse_native_core.dylib").path)
                let demProvider = RegionPackDemProvider(regionPacksDirectory: root, nativeCore: core)
                // INVARIANT: retain demProvider strongly across app lifetime (RegionPackDemProvider.elevationProvider captures weak self).
                let retainedElevationProvider: NativeElevationProvider = { lat, lon in
                    demProvider.elevationMeters(latitude: lat, longitude: lon)
                }
                let walRecorder = LiveWalRideRecorder(
                    walDirectoryURL: paths.walDirectoryURL,
                    nativeCore: core,
                    demProvider: demProvider
                )
                let (points, cells) = try await Task.detached {
                    let points = try core.bicycleRoute(packDirectory: installed, waypoints: [
                        RedactedGeoPoint(latDeg: 55.7472, lonDeg: 37.6056), RedactedGeoPoint(latDeg: 55.7501, lonDeg: 37.6295)
                    ])
                    guard points.count > 2 else { throw NativeCoreBridgeError.unavailable }
                    let track = points.map { NativeTrackPoint(timestampMs: 0, lat: $0.latDeg, lon: $0.lonDeg) }
                    let cells = try core.trackToCells(track, resolution: 10).map { id in
                        let center = try core.cellToLatLng(id)
                        return FogCellInput(cellId: id, parentBucketId: try core.cellToParent(id, resolution: 7),
                            centerLat: center.lat, centerLon: center.lon)
                    }
                    return (points, cells)
                }.value

                let args = ProcessInfo.processInfo.arguments
                let screen = args.compactMap(TraVerseScreenRoute.init(rawValue:)).first ?? .mapHomeDefault
                let forceDark = args.contains("--dark")
                let noRegionalPack = args.contains("--no-regional-pack")
                func argDouble(_ flag: String) -> Double? {
                    guard let idx = args.firstIndex(of: flag), idx + 1 < args.count else { return nil }
                    return Double(args[idx + 1])
                }
                let customCenter: RedactedGeoPoint? = {
                    if let lat = argDouble("--lat"), let lon = argDouble("--lon") {
                        return RedactedGeoPoint(latDeg: lat, lonDeg: lon)
                    }
                    return nil
                }()
                let customZoom = argDouble("--zoom")

                let provider: LiveMapLibreViewportProvider
                if noRegionalPack {
                    provider = LiveMapLibreViewportProvider(
                        regionPacksRoot: root,
                        route: [],
                        cells: [],
                        center: customCenter ?? RedactedGeoPoint(latDeg: 55.75, lonDeg: 37.62)
                    )
                } else {
                    provider = try LiveMapLibreViewportProvider(
                        installedPack: installed,
                        regionPacksRoot: root,
                        route: points,
                        cells: cells,
                        center: customCenter ?? points[points.count / 2]
                    )
                }
                if let customZoom {
                    provider.debugInitialZoomLevel = customZoom
                }
                let runtimeBridge = SimulatorLiveRuntimeBridge(
                    nativeCore: core,
                    walRecorder: walRecorder,
                    demProvider: demProvider,
                    elevationProvider: retainedElevationProvider,
                    baselineCellIDs: cells.map(\.cellId)
                )
                let locationAdapter = LiveCoreLocationAdapter(
                    filter: LiveLocationFixFilter(allowSimulatedLocations: true),
                    walRecorder: walRecorder,
                    onAcceptedFix: { [weak runtimeBridge] point in
                        runtimeBridge?.recordLiveFix(point)
                    },
                    onAuthorizationChange: { [weak runtimeBridge] status, accuracy in
                        runtimeBridge?.notifyAuthorizationChanged(status, accuracy: accuracy)
                    },
                    onUserLocationUpdate: { [weak runtimeBridge] location in
                        runtimeBridge?.notifyUserLocationUpdated(location)
                    }
                )
                let graph = try TraVerseAppGraph(
                    storagePaths: paths,
                    nativeCore: core,
                    locationSession: locationAdapter,
                    healthKit: SimulatorHealthKitPort(),
                    entitlements: SimulatorOfflineEntitlementPort(),
                    redactor: SimulatorRedactorPort(),
                    screens: runtimeBridge.makeScreenBundle()
                )
                let riderID = TraVerseUuidV7Generator.generate()
                let plannedTrackPoints = points.enumerated().map { idx, coord in
                    NativeTrackPoint(timestampMs: Int64(idx) * 1_000, lat: coord.latDeg, lon: coord.lonDeg)
                }
                let result = TraVerseUiStore(
                    liveGraph: graph,
                    riderID: riderID,
                    initialRoute: screen,
                    userDefaults: nil,
                    map: provider,
                    regionPackSources: sources,
                    elevationProvider: retainedElevationProvider,
                    intentForwarder: runtimeBridge,
                    additionalUnlockedCellIDs: { [weak runtimeBridge] in
                        runtimeBridge?.allUnlockedCellIDs() ?? []
                    },
                    persistImportedActivities: { [weak runtimeBridge] activities in
                        runtimeBridge?.recordImportedActivities(activities)
                    },
                    plannedRoute: { plannedTrackPoints },
                    activeZones: { [] }
                )
                runtimeBridge.attach(store: result)
                let previewLock = NSLock()
                let baseline = runtimeBridge.allUnlockedCellIDs()
                result.onPreviewAtlasRoute = { [weak runtimeBridge] input in
                    guard let runtimeBridge else { return .unavailable("Планировщик закрыт.") }
                    return AtlasOfflineRouteBridge.plan(
                        input, pack: noRegionalPack ? nil : installed, core: core, routingLock: previewLock,
                        dem: retainedElevationProvider, provider: demProvider, revision: 1,
                        permitted: {
                            guard runtimeBridge.allUnlockedCellIDs() == baseline else { throw NativeCoreBridgeError.unavailable }
                            return baseline
                        },
                        current: { !Task.isCancelled }
                    )
                }

                result.atlasMap.activePackName = "Москва"
                result.atlasMap.activePackSizeLabel = "20 МБ"
                result.atlasMap.activeDownloadProgress = 1.0
                result.atlasMap.locationTitle = "Москва"
                result.atlasMap.unlockedHexCount = cells.count
                result.configureRegionPackCatalog(
                    entries: [],
                    installedPackIds: noRegionalPack ? [] : ["ru-mow-moscow-center"],
                    activePackId: noRegionalPack ? nil : "ru-mow-moscow-center"
                )
                struct Manifest: Decodable {
                    struct HexIndex: Decodable { let hex_count: Int }
                    struct Artifacts: Decodable { let hex_index_bin_zst: HexIndex }
                    let artifacts: Artifacts
                }
                let manifest = try JSONDecoder().decode(Manifest.self, from: Data(contentsOf: installed.appendingPathComponent("manifest.json")))
                result.atlasMap.unlockedPercent = Int((Double(cells.count) / Double(max(1, manifest.artifacts.hex_index_bin_zst.hex_count)) * 100).rounded())
                let routeMetrics = QuestRouteMetricsCalculator.compute(
                    routePoints: points,
                    alreadyUnlockedCells: Set(cells.map(\.cellId)),
                    nativeCore: core,
                    elevationProvider: retainedElevationProvider,
                    profile: .lightGravel,
                    regionName: "Москва"
                )
                result.setActiveQuestRoute(points, totalDistanceMeters: routeMetrics.distanceMeters)
                result.applyQuestMetrics(routeMetrics, originNotice: "Квест от вашей геопозиции", isUsingUserLocation: true)
                result.applyDatabaseSummary(AtlasDatabaseSummary(
                    rideCount: 12,
                    unlockedHexCount: cells.count,
                    activePrivacyZoneCount: 1,
                    bikeCount: 2,
                    databaseSizeBytes: 1_940_000
                ))
                result.applyGarageBikes([
                    PersistedBikeWithMileage(
                        bike: PersistedBike(
                            id: TraVerseUuidV7Generator.generate(),
                            name: "Canyon Grizl CF 7",
                            valhallaProfile: .lightGravel,
                            chainKmOffset: 1237.0,
                            chainKmLimit: 300.0,
                            padsKmOffset: 862.0,
                            padsKmLimit: 1500.0,
                            isDefault: true
                        ),
                        totalDistanceMeters: 1_482_000.0,
                        rideCount: 12
                    ),
                    PersistedBikeWithMileage(
                        bike: PersistedBike(
                            id: TraVerseUuidV7Generator.generate(),
                            name: "Trek Checkpoint",
                            valhallaProfile: .road,
                            chainKmOffset: 200.0,
                            chainKmLimit: 300.0,
                            padsKmOffset: 100.0,
                            padsKmLimit: 1500.0,
                            isDefault: false
                        ),
                        totalDistanceMeters: 310_000.0,
                        rideCount: 4
                    ),
                ])
                result.activeRide.newHexesFormatted = String(cells.count)
                result.activeRide.avgSpeedKmhFormatted = "26.4"
                result.activeRide.elapsedFormatted = "28:14"
                result.activeRide.distanceKmFormatted = "4.62"
                result.activeRide.maneuverDistanceText = "150 М · НАПРАВО"
                result.activeRide.maneuverInstructionText = "Набережная Академика Туполева"
                if screen == .rideHudActiveSunlight || screen == .rideHudActiveNight {
                    result.activeRide.phase = .recording
                    result.setActiveQuestRoute(points, totalDistanceMeters: routeMetrics.distanceMeters)
                }
                if forceDark {
                    result.setThemePreference(.dark)
                }
                result.navigate(to: screen)

                if let recovered = try? await walRecorder.recoverPendingRides(into: runtimeBridge).last {
                    result.applyRecoveredWalRide(recovered, recordedBikeId: recovered.bikeId)
                }
                store = result
            } catch { failed = true }
        }
    }
}

private struct SimulatorHealthKitPort: HealthKitPort {
    func purgeAllHealthKitData() {}
}

private struct SimulatorOfflineEntitlementPort: RevenueCatEntitlementPort {
    func fetchRemoteCustomerIdIfOnline() async -> String? { nil }
}

private struct SimulatorRedactorPort: RedactorPort {
    func redactMessage(_ raw: String) -> String {
        var result = raw
        if let coordRegex = try? NSRegularExpression(pattern: #"-?\d{1,3}\.\d{3,}"#) {
            result = coordRegex.stringByReplacingMatches(
                in: result,
                range: NSRange(result.startIndex..., in: result),
                withTemplate: "[REDACTED_GEO]"
            )
        }
        if let pathRegex = try? NSRegularExpression(pattern: #"/(?:Users|var/mobile|private/var)/[^\s"']+"#) {
            result = pathRegex.stringByReplacingMatches(
                in: result,
                range: NSRange(result.startIndex..., in: result),
                withTemplate: "[REDACTED_PATH]"
            )
        }
        return result.replacingOccurrences(of: "hk.sqlite", with: "[REDACTED_HEALTHKIT_PHI]")
    }
}

private final class SimulatorScreenStubPort: AtlasMapScreenPort, ActiveRideHudScreenPort, PostRideSummaryScreenPort,
    BulkImportScreenPort, PrivacyZoneScreenPort, BikeGarageScreenPort, PaywallScreenPort, @unchecked Sendable {
    let screenIdentifier: String
    private let lock = NSLock()
    private var cleared = false
    private let onFinishRide: (@Sendable () -> Void)?

    init(id: String, onFinishRide: (@Sendable () -> Void)? = nil) {
        self.screenIdentifier = id
        self.onFinishRide = onFinishRide
    }

    var isCleared: Bool { lock.withLock { cleared } }
    func clear() { lock.withLock { cleared = true } }
    func loadAtlas() {}
    func refreshTerritory() {}
    func clearRoute() {}
    func pauseRide() {}
    func resumeRide() {}
    func finishRide() { onFinishRide?() }
    func confirmExport() {}
    func clearExportPreview() {}
    func cancelImport() {}
    func reset() {}
    func loadZones() {}
    func loadGarage() {}
    func recalculateMileage() {}
    func load(isRideActive: Bool) {}
    func refreshEntitlement(isRideActive: Bool) {}
    func restorePurchases() {}
}

private final class SimulatorLiveRuntimeBridge: TraVerseKmpIntentForwarding, RecoveredWalRidePersisting, @unchecked Sendable {
    private let lock = NSLock()
    private let nativeCore: any NativeCoreBridging
    private let walRecorder: LiveWalRideRecorder
    private let demProvider: RegionPackDemProvider
    private let elevationProvider: NativeElevationProvider
    private weak var store: TraVerseUiStore?

    private var activeStartedAtMs: Int64?
    private var lastFix: NativeTrackPoint?
    private var activeDistanceMeters: Double = 0
    private var activeCells = Set<UInt64>()
    private var unlockedCells: Set<UInt64>
    private var persistedRides: [String: RecoveredWalRide] = [:]
    private var lastFinalizedRide: RecoveredWalRide?
    private var lastImportedActivity: ImportedActivity?

    init(
        nativeCore: any NativeCoreBridging,
        walRecorder: LiveWalRideRecorder,
        demProvider: RegionPackDemProvider,
        elevationProvider: @escaping NativeElevationProvider,
        baselineCellIDs: [UInt64] = []
    ) {
        self.nativeCore = nativeCore
        self.walRecorder = walRecorder
        self.demProvider = demProvider
        self.elevationProvider = elevationProvider
        self.unlockedCells = Set(baselineCellIDs)
    }

    func allUnlockedCellIDs() -> [UInt64] {
        lock.withLock { Array(unlockedCells).sorted() }
    }

    @MainActor
    func attach(store: TraVerseUiStore) {
        lock.withLock { self.store = store }
    }

    func makeScreenBundle() -> PresentationScreenBundle {
        PresentationScreenBundle(
            atlasMap: SimulatorScreenStubPort(id: "AtlasMapViewModel"),
            activeRideHud: SimulatorScreenStubPort(id: "ActiveRideHudViewModel") { [weak self] in
                self?.finalizeActiveRideFromWal()
            },
            postRideSummary: SimulatorScreenStubPort(id: "PostRideSummaryViewModel"),
            bulkImport: SimulatorScreenStubPort(id: "BulkImportViewModel"),
            privacyZone: SimulatorScreenStubPort(id: "PrivacyZoneViewModel"),
            bikeGarage: SimulatorScreenStubPort(id: "BikeGarageViewModel"),
            paywall: SimulatorScreenStubPort(id: "PaywallViewModel")
        )
    }

    func hasPersistedRide(rideId: String) async throws -> Bool {
        lock.withLock { persistedRides[rideId] != nil }
    }

    func persistRecoveredRide(_ ride: RecoveredWalRide) async throws {
        lock.withLock {
            persistedRides[ride.rideId] = ride
            lastFinalizedRide = ride
            unlockedCells.formUnion(ride.unlockedCells)
        }
    }

    func recordImportedActivities(_ activities: [ImportedActivity]) {
        guard let last = activities.last else { return }
        lock.withLock {
            lastImportedActivity = last
            for act in activities {
                unlockedCells.formUnion(act.cells)
            }
        }
        if last.integrityFlag == .trimmedMotorized {
            let storeRef = lock.withLock { store }
            Task { @MainActor in
                storeRef?.postRide.integrity = .trimmedMotorized
                storeRef?.postRide.canOverrideDescent = true
                storeRef?.postRide.quarantinedSegmentCount = max(1, last.classifiedSegments.filter { $0.classification == .suspectedMotorized }.count)
                storeRef?.postRide.acceptedHexCount = last.cells.count
            }
        }
    }

    func recordLiveFix(_ point: NativeTrackPoint) {
        let cell = try? nativeCore.latLngToCell(lat: point.lat, lon: point.lon, resolution: 10)
        let (distance, elapsedMs, hexCount, storeRef): (Double, Int64, Int, TraVerseUiStore?) = lock.withLock {
            if activeStartedAtMs == nil {
                activeStartedAtMs = point.timestampMs
            }
            if let prev = lastFix {
                activeDistanceMeters += LiveLocationFixFilter.haversineMeters(
                    lat1: prev.lat, lon1: prev.lon,
                    lat2: point.lat, lon2: point.lon
                )
            }
            lastFix = point
            if let cell {
                activeCells.insert(cell)
            }
            let elapsed = max(0, point.timestampMs - (activeStartedAtMs ?? point.timestampMs))
            return (activeDistanceMeters, elapsed, activeCells.count, store)
        }
        let currentLocation = RedactedGeoPoint(latDeg: point.lat, lonDeg: point.lon)
        Task { @MainActor in
            storeRef?.handleLiveWalFixRecorded(
                distanceMeters: distance,
                elapsedMs: elapsedMs,
                newHexCount: hexCount,
                currentLocation: currentLocation
            )
        }
    }

    func notifyAuthorizationChanged(_ status: LocationAuthorizationStatus, accuracy: LocationAccuracyLevel) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveLocationAuthorizationChange(status, accuracy: accuracy)
        }
    }

    func notifyUserLocationUpdated(_ location: RedactedGeoPoint) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in
            storeRef?.handleLiveUserLocationUpdate(location)
        }
    }

    func startRide(title: String?) -> Bool {
        lock.withLock {
            activeStartedAtMs = nil
            lastFix = nil
            activeDistanceMeters = 0
            activeCells.removeAll()
        }
        return true
    }

    private func finalizeActiveRideFromWal() {
        let storeRef = lock.withLock { store }
        guard let recovered = try? walRecorder.finalizeActiveRide(confirmedDescent: false, removeWalAfterRecovery: true) else {
            Task { @MainActor in storeRef?.notifyRideDiscardedEmpty() }
            return
        }
        lock.withLock {
            persistedRides[recovered.rideId] = recovered
            lastFinalizedRide = recovered
            unlockedCells.formUnion(recovered.unlockedCells)
        }
        Task { @MainActor in
            storeRef?.notifyCompletedRideAvailable(rideId: recovered.rideId)
            storeRef?.applyRecoveredWalRide(recovered, recordedBikeId: recovered.bikeId)
        }
    }

    func loadPostRideSummary(rideId: String) {}
    func loadCompletedRideSummaryIfAvailable() {}
    func prepareExportPreview(seed: Int64, forSocialShare: Bool) {
        let storeRef = lock.withLock { store }
        Task { @MainActor in storeRef?.notifyExportPreviewReady() }
    }
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool { center != nil }
    func startActivityImport(fileURLs: [URL]) -> Bool { false }

    func overrideQuarantinedDescent() {
        let (finalized, imported, storeRef) = lock.withLock { (lastFinalizedRide, lastImportedActivity, store) }
        if let finalized, finalized.integrityFlag == .trimmedMotorized,
           let restoredCells = try? nativeCore.trackToCells(
            finalized.fixes,
            resolution: 10,
            confirmedDescent: true,
            elevationProvider: elevationProvider
           ) {
            let updated = RecoveredWalRide(
                rideId: finalized.rideId,
                bikeId: finalized.bikeId,
                fixes: finalized.fixes,
                unlockedCells: restoredCells.sorted(),
                startH3Res8: finalized.startH3Res8,
                distanceMeters: finalized.distanceMeters,
                startedAtMs: finalized.startedAtMs,
                endedAtMs: finalized.endedAtMs,
                segmentCount: finalized.segmentCount,
                gapBreakCount: finalized.gapBreakCount,
                droppedCorruptTail: finalized.droppedCorruptTail,
                integrityFlag: .userOverriddenDescent
            )
            lock.withLock {
                persistedRides[updated.rideId] = updated
                lastFinalizedRide = updated
                unlockedCells.formUnion(updated.unlockedCells)
            }
            Task { @MainActor in storeRef?.applyRecoveredWalRide(updated, recordedBikeId: updated.bikeId) }
        } else if let imported, imported.integrityFlag == .trimmedMotorized,
                  let restoredCells = try? nativeCore.trackToCells(
                    imported.track.points,
                    resolution: 10,
                    confirmedDescent: true,
                    elevationProvider: elevationProvider
                  ) {
            let updated = ImportedActivity(
                track: imported.track,
                cells: restoredCells.sorted(),
                integrityFlag: .userOverriddenDescent,
                classifiedSegments: imported.classifiedSegments
            )
            lock.withLock {
                lastImportedActivity = updated
                unlockedCells.formUnion(updated.cells)
            }
            Task { @MainActor in
                storeRef?.postRide.integrity = .userOverriddenDescent
                storeRef?.postRide.quarantinedSegmentCount = 0
                storeRef?.postRide.canOverrideDescent = false
                storeRef?.postRide.acceptedHexCount = updated.cells.count
                storeRef?.refreshTerritory()
            }
        }
    }

    func selectPaywallSku(_ sku: TraVersePaywallSku) {}
    func purchaseSelectedSku() {}
    func continueFree() {}
}
