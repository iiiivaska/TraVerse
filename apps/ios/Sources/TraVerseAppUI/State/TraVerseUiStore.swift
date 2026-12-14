import Foundation
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

// INVARIANT: ADR-001 §2 — Thin UI store holds presentation snapshots and routes every user intent
// to TraVerseAppGraph ports / KMP ViewModels without embedding domain, H3, routing, or billing logic.
@MainActor
public final class TraVerseUiStore: ObservableObject {
    @Published public var currentRoute: TraVerseScreenRoute
    @Published public var themeModeOverride: TvThemeMode?
    @Published public var surfaceGlassPreference: TvSurfaceGlassPreference
    @Published public var overrideReduceTransparency: Bool?

    @Published public var atlasMap: AtlasMapUiSnapshot
    @Published public var activeRide: ActiveRideHudUiSnapshot
    @Published public var postRide: PostRideSummaryUiSnapshot
    @Published public var bulkImport: BulkImportUiSnapshot
    @Published public var privacyZone: PrivacyZoneUiSnapshot
    @Published public var bikeGarage: BikeGarageUiSnapshot
    @Published public var manualBackup: ManualBackupUiSnapshot
    @Published public var paywall: PaywallUiSnapshot
    @Published public var healthKitOnboarding: HealthKitOnboardingUiSnapshot

    @Published public private(set) var lastSharedGpxFileURL: URL?
    @Published public var lastGpxExportStatus: String?
    @Published public var lastGpxExportError: String?
    @Published public var lastHealthKitPromptCount: Int = 0

    public let appGraph: TraVerseAppGraph?
    public let mapViewportProvider: (any TraVerseMapViewportProviding)?
    private let refreshMapCells: (@MainActor () async throws -> Void)?
    private let backupPort: (any TraVerseAtlasBackupPort)?
    private let activityImportPort: (any TraVerseActivityImportPort)?
    private let healthKitImportPort: (any TraVerseHealthKitImportPort)?
    private let routeGpxExportPort: (any TraVerseRouteGpxExportPort)?
    private let regionPackDownloadPort: (any TraVerseRegionPackDownloadPort)?
    private let onRegionPackInstalled: (@MainActor (String) async -> Void)?
    private let billingPort: (any TraVerseBillingPort)?
    private let intentForwarder: (any TraVerseKmpIntentForwarding)?

    public init(
        appGraph: TraVerseAppGraph? = nil,
        initialRoute: TraVerseScreenRoute = .onboardingWelcome,
        themeModeOverride: TvThemeMode? = nil,
        surfaceGlassPreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil,
        mapViewportProvider: (any TraVerseMapViewportProviding)? = nil,
        refreshMapCells: (@MainActor () async throws -> Void)? = nil,
        backupPort: (any TraVerseAtlasBackupPort)? = nil,
        activityImportPort: (any TraVerseActivityImportPort)? = nil,
        healthKitImportPort: (any TraVerseHealthKitImportPort)? = nil,
        routeGpxExportPort: (any TraVerseRouteGpxExportPort)? = nil,
        regionPackDownloadPort: (any TraVerseRegionPackDownloadPort)? = nil,
        onRegionPackInstalled: (@MainActor (String) async -> Void)? = nil,
        billingPort: (any TraVerseBillingPort)? = nil,
        intentForwarder: (any TraVerseKmpIntentForwarding)? = nil,
        atlasMap: AtlasMapUiSnapshot = .previewDefault,
        activeRide: ActiveRideHudUiSnapshot = .previewDefault,
        postRide: PostRideSummaryUiSnapshot = .previewDefault,
        bulkImport: BulkImportUiSnapshot = .previewDefault,
        privacyZone: PrivacyZoneUiSnapshot = .previewDefault,
        bikeGarage: BikeGarageUiSnapshot = .previewDefault,
        manualBackup: ManualBackupUiSnapshot = .previewDefault,
        paywall: PaywallUiSnapshot = .previewDefault,
        healthKitOnboarding: HealthKitOnboardingUiSnapshot = .previewDefault
    ) {
        self.appGraph = appGraph
        self.currentRoute = initialRoute
        self.themeModeOverride = themeModeOverride
        self.surfaceGlassPreference = surfaceGlassPreference
        self.overrideReduceTransparency = overrideReduceTransparency
        self.mapViewportProvider = mapViewportProvider
        self.refreshMapCells = refreshMapCells
        self.backupPort = backupPort
        self.activityImportPort = activityImportPort
        self.healthKitImportPort = healthKitImportPort
        self.routeGpxExportPort = routeGpxExportPort
        self.regionPackDownloadPort = regionPackDownloadPort
        self.onRegionPackInstalled = onRegionPackInstalled
        self.billingPort = billingPort ?? (appGraph?.entitlements as? any TraVerseBillingPort)

        var initialAtlas = atlasMap
        if let graph = appGraph {
            initialAtlas.locationAuthorization = graph.locationSession.authorizationStatus
        }
        self.atlasMap = initialAtlas
        self.activeRide = activeRide
        self.postRide = postRide
        self.bulkImport = bulkImport
        self.privacyZone = privacyZone
        self.bikeGarage = bikeGarage
        self.manualBackup = manualBackup
        self.paywall = paywall
        self.healthKitOnboarding = healthKitOnboarding
        self.intentForwarder = intentForwarder ?? Self.makeKmpIntentForwarder(graph: appGraph)
    }

    public var resolvedThemeMode: TvThemeMode {
        themeModeOverride ?? currentRoute.defaultThemeMode
    }

    public var resolvedTheme: TvTheme {
        TvTheme.resolve(resolvedThemeMode)
    }

    public func makeMapViewportContext(for style: TraVerseMapBackdropStyle) -> TraVerseMapViewportContext {
        TraVerseMapViewportContext(
            style: style,
            regionPackName: atlasMap.activePackName,
            unlockedPercent: atlasMap.unlockedPercent,
            unlockedHexCount: atlasMap.unlockedHexCount,
            isFogOverlayVisible: atlasMap.isFogOverlayVisible,
            isOffline: atlasMap.isOffline,
            isReliefMode: atlasMap.isReliefMode,
            privacyZoneMasked: atlasMap.privacyZoneMasked,
            privacyRadiusMeters: privacyZone.radiusMeters,
            privacyRadiusFraction: privacyZone.normalizedRadius,
            isGpsSignalLost: activeRide.isGpsSignalLost,
            mapFogTokens: resolvedTheme.mapFog
        )
    }

    public func navigate(to route: TraVerseScreenRoute) {
        currentRoute = route
        switch route {
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            atlasMap.isOffline = (route == .mapHomeOffline)
            atlasMap.isReliefMode = (route == .mapReliefModeToggle)
            appGraph?.atlasMap.loadAtlas()
        case .postRideShareCard:
            preparePostcardExportPreview()
        case .settingsPrivacyZoneEdit:
            appGraph?.privacyZone.loadZones()
        case .garageBikeDetail:
            appGraph?.bikeGarage.loadGarage()
        case .paywallProOffer, .paywallProFreeComparison:
            appGraph?.paywall.load(isRideActive: activeRide.isRideActive)
            if billingPort != nil {
                Task { await loadPaywallState() }
            }
        default:
            break
        }
    }

    public func refreshTerritory() {
        appGraph?.atlasMap.refreshTerritory()
        if refreshMapCells != nil { Task { await reloadMapCells() } }
    }

    private func reloadMapCells() async {
        do { try await refreshMapCells?() }
        catch { atlasMap.errorMessage = "Не удалось обновить открытые гексы на карте." }
    }

    public func retryRegionPackDownload() async {
        atlasMap.errorMessage = nil
        if let downloadPort = regionPackDownloadPort {
            do {
                let result = try await downloadPort.resumeDownload(packName: atlasMap.activePackName)
                atlasMap.activeDownloadProgress = result.progressFraction
                atlasMap.hasOfflineDownloadInterruption = false
                if result.isComplete {
                    if let onRegionPackInstalled {
                        await onRegionPackInstalled(atlasMap.activePackName)
                    }
                    appGraph?.atlasMap.loadAtlas()
                }
            } catch let error as POSIXError where error.code == .ENOSPC {
                atlasMap.hasOfflineDownloadInterruption = true
                atlasMap.errorMessage = "Недостаточно места для Region Pack. Освободите место и повторите загрузку."
            } catch {
                atlasMap.hasOfflineDownloadInterruption = true
                atlasMap.errorMessage = "Не удалось возобновить загрузку Region Pack — проверьте сеть и повторите."
            }
            return
        }

        if appGraph != nil {
            atlasMap.hasOfflineDownloadInterruption = true
            atlasMap.errorMessage = "Загрузчик Region Pack не подключён — докачку можно выполнить позже по Wi-Fi."
            return
        }

        atlasMap.hasOfflineDownloadInterruption = false
    }

    public func requestHealthKitImport() async {
        lastHealthKitPromptCount += 1
        healthKitOnboarding.errorMessage = nil
        healthKitOnboarding.statusMessage = nil

        if let importPort = healthKitImportPort {
            healthKitOnboarding.isImporting = true
            defer { healthKitOnboarding.isImporting = false }
            do {
                let result = try await importPort.requestAuthorizationAndImportRides()
                await reloadMapCells()
                healthKitOnboarding.importedRideCount = result.importedRideCount
                healthKitOnboarding.unlockedHexCount = result.unlockedHexCount
                healthKitOnboarding.statusMessage = "Импортировано \(result.importedRideCount) Ride · +\(result.unlockedHexCount) гексов (hk.sqlite)"
                navigate(to: .onboardingTrialSoftSkip)
            } catch TraVerseHealthKitImportError.authorizationDenied {
                healthKitOnboarding.errorMessage = "Доступ к Apple Health отклонён — вы можете начать с Первого квеста или импорта .zip."
            } catch {
                healthKitOnboarding.errorMessage = "Не удалось прочитать тренировки Apple HealthKit (hk.sqlite)."
            }
            return
        }

        if appGraph != nil {
            healthKitOnboarding.errorMessage = "Модуль чтения Apple HealthKit (hk.sqlite) не подключён — продолжите с Первого квеста или импорта .zip."
            return
        }

        navigate(to: .onboardingTrialSoftSkip)
    }

    public func toggleAtlasRelief(selection: TvPillSelection) {
        switch selection {
        case .left:
            atlasMap.isReliefMode = false
            navigate(to: resolvedThemeMode == .atlasDark ? .mapHomeDark : .mapHomeDefault)
        case .right:
            atlasMap.isReliefMode = true
            navigate(to: .mapReliefModeToggle)
        }
    }

    // INVARIANT: ADR-001 §2 — Never enter active recording HUD without dispatching StartRide and starting background GPS session when appGraph is wired.
    public func startQuestRide(questTitle: String? = nil) {
        atlasMap.errorMessage = nil
        activeRide.errorMessage = nil

        if let graph = appGraph {
            let rideId = TraVerseUuidV7Generator.generate()
            do {
                try graph.locationSession.startBackgroundSession(rideId: rideId)
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
            } catch LiveCoreLocationError.permissionNotDetermined {
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                atlasMap.errorMessage = "Разрешите доступ к геолокации, чтобы начать офлайн-запись 1 Гц."
                return
            } catch LiveCoreLocationError.permissionDenied, LiveCoreLocationError.permissionRestricted {
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                atlasMap.errorMessage = "Доступ к GPS отключён — включите геолокацию в Настройках для записи заезда."
                return
            } catch {
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                atlasMap.errorMessage = "Не удалось запустить фоновую запись GPS: проверьте разрешение геолокации."
                return
            }

            if let forwarder = intentForwarder {
                let dispatched = forwarder.startRide(title: questTitle ?? atlasMap.questTitleLight)
                guard dispatched else {
                    graph.locationSession.stopBackgroundSession()
                    atlasMap.errorMessage = "Не удалось запустить WAL-запись заезда в ядре."
                    return
                }
            }
            activeRide.completedRideId = nil
            activeRide.isScreenLocked = false
            activeRide.maneuverDistanceText = nil
            activeRide.maneuverInstructionText = nil
            activeRide.toQuestGoalKmFormatted = "--"
            activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: 0)
            activeRide.distanceKmFormatted = "0.00"
            activeRide.avgSpeedKmhFormatted = "0.0"
            activeRide.newHexesFormatted = "000"
            activeRide.walSavedPointsCount = 0
        }

        activeRide.phase = .recording
        activeRide.isGpsSignalLost = false
        navigate(to: .rideHudActiveSunlight)
    }

    public func handleLiveLocationAuthorizationChange(
        _ status: LocationAuthorizationStatus,
        accuracy: LocationAccuracyLevel
    ) {
        atlasMap.locationAuthorization = status
        if (status == .denied || status == .restricted) && activeRide.phase == .recording {
            activeRide.phase = .paused
            activeRide.errorMessage = "Доступ к GPS отозван — WAL сохранён, запись на паузе."
        } else if accuracy == .reduced && activeRide.phase == .recording {
            activeRide.errorMessage = "Включена приблизительная геолокация — для точного открытия гексов включите точную позицию."
        }
    }

    public func handleLiveWalFixRecorded(
        distanceMeters: Double,
        elapsedMs: Int64,
        newHexCount: Int
    ) {
        activeRide.walSavedPointsCount += 1
        activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: elapsedMs)
        activeRide.distanceKmFormatted = String(format: "%.2f", max(0.0, distanceMeters) / 1000.0)
        activeRide.avgSpeedKmhFormatted = TraVerseUiFormatters.formatAverageSpeedKmh(
            distanceMeters: distanceMeters,
            elapsedActiveMs: elapsedMs
        )
        activeRide.newHexesFormatted = String(format: "%03d", max(0, newHexCount))
        activeRide.isGpsSignalLost = false
    }

    public func applyRecoveredWalRide(_ recovered: RecoveredWalRide) {
        activeRide.completedRideId = recovered.rideId
        postRide.errorMessage = nil
        postRide.acceptedDistanceKm = String(format: "%.1f", max(0.0, recovered.distanceMeters) / 1000.0)
        postRide.acceptedHexCount = recovered.unlockedCells.count
        switch recovered.integrityFlag {
        case .clean:
            postRide.integrity = .clean
            postRide.quarantinedSegmentCount = 0
            postRide.canOverrideDescent = false
        case .trimmedMotorized:
            postRide.integrity = .trimmedMotorized
            postRide.quarantinedSegmentCount = max(1, recovered.suspectedMotorizedCount)
            postRide.canOverrideDescent = true
        case .userOverriddenDescent:
            postRide.integrity = .userOverriddenDescent
            postRide.quarantinedSegmentCount = 0
            postRide.canOverrideDescent = false
        }
        refreshTerritory()
    }

    @discardableResult
    public func exportQuestGpx(forSharing: Bool = false) async -> URL? {
        lastSharedGpxFileURL = nil
        lastGpxExportError = nil
        lastGpxExportStatus = nil
        guard let exportPort = routeGpxExportPort else {
            lastGpxExportError = "Экспорт маршрута .gpx недоступен: сервис маршрута не подключён."
            return nil
        }
        do {
            let result: RouteGpxExportResult
            if forSharing {
                result = try await exportPort.exportSharedGpx(title: atlasMap.questTitleLight, source: .plannedRoute)
                lastSharedGpxFileURL = result.fileURL
            } else {
                result = try await exportPort.exportPlannedRouteGpx(routeTitle: atlasMap.questTitleLight)
            }
            lastGpxExportStatus = "Маршрут экспортирован: \(result.fileURL.lastPathComponent) (\(result.byteCount) Б)"
            return result.fileURL
        } catch {
            lastGpxExportError = "Не удалось экспортировать маршрут .gpx."
            return nil
        }
    }

    public func toggleRidePause() {
        guard !activeRide.isScreenLocked else { return }
        switch activeRide.phase {
        case .paused:
            activeRide.phase = .recording
            appGraph?.activeRideHud.resumeRide()
        case .recording:
            activeRide.phase = .paused
            appGraph?.activeRideHud.pauseRide()
        case .idle, .finalizing, .summary:
            return
        }
    }

    public func toggleRideScreenLock() {
        activeRide.isScreenLocked.toggle()
    }

    public func toggleRideVoiceGuidance() {
        guard !activeRide.isScreenLocked else { return }
        activeRide.isVoiceGuidanceEnabled.toggle()
    }

    public func updateRideProgressScrubber(_ normalizedValue: Double) {
        guard !activeRide.isScreenLocked else { return }
        activeRide.progressFraction = min(max(normalizedValue, 0.0), 1.0)
    }

    public func finishActiveRide() {
        guard !activeRide.isScreenLocked,
              activeRide.phase == .recording || activeRide.phase == .paused else { return }
        activeRide.errorMessage = nil
        activeRide.phase = .finalizing
        appGraph?.activeRideHud.finishRide()

        if appGraph != nil {
            if let completedId = activeRide.completedRideId {
                appGraph?.locationSession.stopBackgroundSession()
                intentForwarder?.loadPostRideSummary(rideId: completedId)
                activeRide.phase = .summary
                navigate(to: .postRideAntiCheat)
            }
            return
        }

        activeRide.phase = .summary
        navigate(to: .postRideAntiCheat)
    }

    public func notifyCompletedRideAvailable(rideId: String) {
        activeRide.completedRideId = rideId
        activeRide.phase = .summary
        activeRide.errorMessage = nil
        if appGraph != nil {
            postRide.quarantinedSegmentCount = 0
            postRide.canOverrideDescent = false
            postRide.quarantinedTailKm = nil
            postRide.quarantinedSpeedKmh = nil
            postRide.integrity = .clean
        }
        appGraph?.locationSession.stopBackgroundSession()
        intentForwarder?.loadPostRideSummary(rideId: rideId)
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: .postRideAntiCheat)
        }
    }

    public func notifyRideDiscardedEmpty() {
        activeRide.phase = .idle
        activeRide.completedRideId = nil
        activeRide.errorMessage = nil
        appGraph?.locationSession.stopBackgroundSession()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: .mapHomeDefault)
        }
    }

    public func notifyRideStartFailed(message: String) {
        activeRide.phase = .idle
        activeRide.completedRideId = nil
        activeRide.errorMessage = message
        appGraph?.locationSession.stopBackgroundSession()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: .mapHomeDefault)
        }
        atlasMap.errorMessage = message
    }

    public func notifyRideFinalizationFailed(message: String) {
        activeRide.phase = .idle
        activeRide.completedRideId = nil
        activeRide.errorMessage = message
        appGraph?.locationSession.stopBackgroundSession()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: .mapHomeDefault)
        }
        atlasMap.errorMessage = message
    }

    public func keepQuarantinedTrim() {
        postRide.integrity = .trimmedMotorized
        navigate(to: .postRideShareCard)
    }

    public func notifyDescentOverrideFailed(message: String) {
        postRide.integrity = .trimmedMotorized
        postRide.canOverrideDescent = true
        postRide.quarantinedSegmentCount = max(1, postRide.quarantinedSegmentCount)
        postRide.errorMessage = message
    }

    public func overrideQuarantinedDescent() {
        postRide.errorMessage = nil
        if let forwarder = intentForwarder {
            if !(forwarder is TraVerseLiveRuntimeBridge) {
                postRide.integrity = .userOverriddenDescent
                if appGraph == nil {
                    postRide.quarantinedSegmentCount = 0
                    postRide.canOverrideDescent = false
                }
            }
            forwarder.overrideQuarantinedDescent()
            return
        }
        postRide.integrity = .userOverriddenDescent
        postRide.quarantinedSegmentCount = 0
        postRide.canOverrideDescent = false
    }

    public func preparePostcardExportPreview() {
        guard postRide.isSocialShareEligible else { return }
        postRide.errorMessage = nil
        postRide.exportConfirmed = false
        if let forwarder = intentForwarder {
            postRide.isPreparingExport = true
            let seed = Int64.random(in: 1...Int64.max)
            forwarder.prepareExportPreview(seed: seed, forSocialShare: true)
            return
        }
        if appGraph == nil {
            postRide.isExportPreviewReady = true
        }
    }

    public func notifyExportPreviewReady() {
        postRide.isPreparingExport = false
        postRide.isExportPreviewReady = true
        postRide.errorMessage = nil
    }

    public func confirmPostcardShare() {
        guard postRide.isSocialShareEligible else { return }
        postRide.errorMessage = nil

        if appGraph != nil && !postRide.isExportPreviewReady {
            preparePostcardExportPreview()
            postRide.errorMessage = "Готовим предпросмотр с маскировкой Privacy Zone перед экспортом."
            return
        }

        appGraph?.postRideSummary.confirmExport()
        if appGraph == nil || postRide.isExportPreviewReady {
            postRide.exportConfirmed = true
        }
    }

    public func dismissPostcardToAtlas() {
        postRide.isExportPreviewReady = false
        postRide.exportConfirmed = false
        appGraph?.postRideSummary.clearExportPreview()
        navigate(to: .mapHomeDefault)
    }

    public func handleImportedActivityFiles(_ urls: [URL]) async {
        bulkImport.errorMessage = nil
        guard !urls.isEmpty else {
            bulkImport.errorMessage = "Не выбран файл .fit, .gpx, .tcx или .zip."
            return
        }

        if let importPort = activityImportPort {
            do {
                let result = try await importPort.startImport(fileURLs: urls)
                bulkImport.archiveName = result.archiveName
                bulkImport.totalCount = max(1, result.queuedFileCount)
                if let opened = result.completedHexCount {
                    bulkImport.processedCount = result.queuedFileCount
                    bulkImport.unlockedHexCount = opened
                    bulkImport.phase = .completed
                    await reloadMapCells()
                } else {
                    bulkImport.processedCount = 0
                    bulkImport.phase = .running
                }
                return
            } catch {
                bulkImport.errorMessage = "Не удалось запустить импорт выбранных файлов."
                return
            }
        }

        if let forwarder = intentForwarder {
            let dispatched = forwarder.startActivityImport(fileURLs: urls)
            if dispatched {
                bulkImport.archiveName = urls.first?.lastPathComponent ?? bulkImport.archiveName
                bulkImport.totalCount = urls.count
                bulkImport.processedCount = 0
                bulkImport.phase = .running
            } else {
                bulkImport.errorMessage = "Модуль локального парсера треков не подключён — импорт не запущен."
            }
            return
        }

        if appGraph != nil {
            bulkImport.errorMessage = "Модуль локального импорта не подключён к графу."
            return
        }

        bulkImport.archiveName = urls.first?.lastPathComponent ?? bulkImport.archiveName
        bulkImport.totalCount = urls.count
        bulkImport.processedCount = 0
        bulkImport.phase = .running
    }

    public func cancelBulkImport() {
        appGraph?.bulkImport.cancelImport()
        bulkImport.phase = .cancelled
    }

    public func updatePrivacyZoneRadius(normalizedValue: Double) {
        let clamped = min(max(normalizedValue, 0.0), 1.0)
        let span = Double(PrivacyZoneUiSnapshot.maxRadiusMeters - PrivacyZoneUiSnapshot.minHomeRadiusMeters)
        let raw = Double(PrivacyZoneUiSnapshot.minHomeRadiusMeters) + span * clamped
        let stepped = Int((raw / 50.0).rounded() * 50.0)
        privacyZone.radiusMeters = max(
            PrivacyZoneUiSnapshot.minHomeRadiusMeters,
            min(stepped, PrivacyZoneUiSnapshot.maxRadiusMeters)
        )
    }

    public func selectPrivacyZoneCenter(_ center: RedactedGeoPoint) {
        if privacyZone.isExistingZoneCenterLocked {
            privacyZone.errorMessage = "Центр существующей Privacy Zone зафиксирован для сохранения persisted jitter. Для смены адреса создайте новую зону."
            return
        }
        privacyZone.selectedCenter = center
        privacyZone.errorMessage = nil
    }

    public func savePrivacyZoneAndOpenGarage() {
        privacyZone.errorMessage = nil
        privacyZone.isSaving = true
        defer { privacyZone.isSaving = false }

        if let forwarder = intentForwarder {
            let saved = forwarder.savePrivacyZone(
                name: privacyZone.zoneName,
                radiusMeters: Double(privacyZone.radiusMeters),
                center: privacyZone.selectedCenter
            )
            guard saved else {
                privacyZone.errorMessage = privacyZone.selectedCenter == nil
                    ? "Выберите центр Privacy Zone на карте перед сохранением."
                    : "Не удалось сохранить Privacy Zone."
                return
            }
            navigate(to: .garageBikeDetail)
            return
        }

        if appGraph != nil {
            privacyZone.errorMessage = "Адаптер сохранения Privacy Zone не подключён."
            return
        }

        navigate(to: .garageBikeDetail)
    }

    public func selectGarageTab(_ selection: TvPillSelection) {
        bikeGarage.selectedTab = (selection == .left) ? .maintenance : .rides
    }

    public func updateChainWearScrubber(_ normalizedValue: Double) {
        let clamped = min(max(normalizedValue, 0.0), 1.0)
        bikeGarage.chainKmCurrent = Int((Double(bikeGarage.chainKmLimit) * clamped).rounded())
    }

    public func recalculateGarageMileage() {
        appGraph?.bikeGarage.recalculateMileage()
    }

    public func exportManualAtlasZip(destinationDirectoryURL: URL? = nil) async {
        manualBackup.errorMessage = nil
        guard let backupPort, let storagePaths = appGraph?.storagePaths else {
            manualBackup.errorMessage = "Сервис бэкапа AtlasBackupService не подключён — база main.sqlite не изменена."
            return
        }

        manualBackup.isExporting = true
        defer { manualBackup.isExporting = false }

        let targetDir = destinationDirectoryURL ?? storagePaths.mainSqliteURL.deletingLastPathComponent().appendingPathComponent("exports", isDirectory: true)
        do {
            try AtlasBackupPreconditionValidator.assertNotHealthKitPath(storagePaths.mainSqliteURL)
            let result = try await backupPort.exportAtlasZip(
                mainSqliteURL: storagePaths.mainSqliteURL,
                destinationDirectoryURL: targetDir
            )
            let shortHash = String(result.sha256Hex.prefix(12)).uppercased()
            manualBackup.lastExportedArchiveURL = result.archiveURL
            manualBackup.lastSnapshotTimestamp = "SHA-256 \(shortHash)"
            manualBackup.checksumVerifiedMessage = "Архив создан (\(result.byteCount) Б) · SHA-256 \(shortHash)"
        } catch {
            manualBackup.errorMessage = "Не удалось создать .zip бэкап main.sqlite."
        }
    }

    public func restoreManualAtlasZip(from archiveURL: URL) async {
        manualBackup.errorMessage = nil
        guard let backupPort, let storagePaths = appGraph?.storagePaths else {
            manualBackup.errorMessage = "Сервис восстановления AtlasBackupService не подключён — база main.sqlite не изменена."
            return
        }

        manualBackup.isRestoring = true
        defer { manualBackup.isRestoring = false }

        do {
            _ = try await Task.detached(priority: .userInitiated) {
                try AtlasBackupPreconditionValidator.validateZipArchiveForRestore(at: archiveURL, mainSqliteURL: storagePaths.mainSqliteURL)
            }.value
            let result = try await backupPort.restoreAtlasZip(
                archiveURL: archiveURL,
                mainSqliteURL: storagePaths.mainSqliteURL
            )
            await reloadMapCells()
            let shortHash = String(result.sha256Hex.prefix(12)).uppercased()
            let digestStatus = result.sidecarVerified ? "подтверждён" : "вычислен"
            manualBackup.checksumVerifiedMessage = "SHA-256 \(shortHash) \(digestStatus) · восстановлено \(result.restoredRideCount) Ride"
        } catch {
            manualBackup.errorMessage = "Некорректный .zip архив или ошибка SHA-256 — база main.sqlite не изменена."
        }
    }

    public func selectPaywallSku(_ sku: TraVersePaywallSku) {
        if sku == .foundingLifetime && !paywall.showFoundingLifetimeOffer {
            paywall.errorMessage = "Founding Lifetime offer is currently unavailable"
            return
        }
        paywall.selectedSku = sku
        paywall.errorMessage = nil
        intentForwarder?.selectPaywallSku(sku)
    }

    public func loadPaywallState() async {
        guard let billingPort else { return }
        if intentForwarder == nil {
            paywall.isLoading = true
            defer { paywall.isLoading = false }
            let reconciliation = await billingPort.refreshAndReconcile(
                isRideActive: activeRide.isRideActive,
                annualPriceDisplay: paywall.annualPriceDisplay
            )
            applyBillingReconciliation(reconciliation)
        }
        await refreshPaywallStorefront()
    }

    public func refreshPaywallStorefront() async {
        guard let billingPort else { return }
        let storefront = await billingPort.fetchStorefront()
        paywall.annualPriceDisplay = storefront.formattedPrice(for: .proAnnual, fallback: "$29.99")
        paywall.monthlyPriceDisplay = storefront.formattedPrice(for: .proMonthly, fallback: "$4.99")
        paywall.lifetimePriceDisplay = storefront.formattedPrice(for: .foundingLifetime, fallback: "$79.99")
        // INVARIANT: ADR-004 §2.1 — never let a potentially cached storefront re-enable Founding Lifetime; when KMP PaywallViewModel owns entitlement state, only close offline.
        if intentForwarder == nil {
            paywall.showFoundingLifetimeOffer = storefront.effectiveFoundingLifetimeOfferEnabled
        } else if !storefront.isFromOnlineOfferings {
            paywall.showFoundingLifetimeOffer = false
        }
        if !paywall.showFoundingLifetimeOffer && paywall.selectedSku == .foundingLifetime {
            paywall.selectedSku = .proAnnual
        }
    }

    public func startSelectedPaywallPurchase() {
        if let billingPort, intentForwarder == nil {
            guard !paywall.isPurchaseInProgress && !paywall.isRestoreInProgress else { return }
            paywall.isPurchaseInProgress = true
            paywall.errorMessage = nil
            Task { await performSelectedPaywallPurchase(using: billingPort) }
            return
        }

        if let forwarder = intentForwarder {
            paywall.errorMessage = nil
            forwarder.purchaseSelectedSku()
            // WHY: Preserve legacy non-KMP test spy behavior without calling synchronous refreshEntitlement over an active live KMP/RevenueCat purchase.
            if billingPort == nil && !isLiveKmpPaywallAdapterBound() {
                paywall.isPurchaseInProgress = true
                appGraph?.paywall.refreshEntitlement(isRideActive: activeRide.isRideActive)
                paywall.isPurchaseInProgress = false
            }
            return
        }

        paywall.isPurchaseInProgress = true
        appGraph?.paywall.refreshEntitlement(isRideActive: activeRide.isRideActive)
        paywall.isPurchaseInProgress = false
    }

    @discardableResult
    public func performSelectedPaywallPurchase() async -> BillingPurchaseResult? {
        guard let billingPort else { return nil }
        guard !paywall.isRestoreInProgress else { return nil }
        paywall.isPurchaseInProgress = true
        paywall.errorMessage = nil
        return await performSelectedPaywallPurchase(using: billingPort)
    }

    public func restorePaywallPurchases() {
        if let billingPort, intentForwarder == nil {
            guard !paywall.isPurchaseInProgress && !paywall.isRestoreInProgress else { return }
            paywall.isRestoreInProgress = true
            paywall.errorMessage = nil
            Task { await performRestorePaywallPurchases(using: billingPort) }
            return
        }

        if isLiveKmpPaywallAdapterBound() {
            appGraph?.paywall.restorePurchases()
            return
        }

        paywall.isRestoreInProgress = true
        appGraph?.paywall.restorePurchases()
        paywall.isRestoreInProgress = false
    }

    @discardableResult
    public func performRestorePaywallPurchases() async -> BillingPurchaseResult? {
        guard let billingPort else { return nil }
        guard !paywall.isPurchaseInProgress else { return nil }
        paywall.isRestoreInProgress = true
        paywall.errorMessage = nil
        return await performRestorePaywallPurchases(using: billingPort)
    }

    public func continueFreeFromPaywall() {
        intentForwarder?.continueFree()
        navigate(to: .mapHomeDefault)
    }

    internal func syncBillingTrialReminderFromKmp(
        accessTier: TraVerseAccessTier,
        trialReminderAtEpochMs: Int64?
    ) {
        guard let billingPort else { return }
        let billingState = mapToBillingAccessState(accessTier)
        let priceDisplay = paywall.annualPriceDisplay
        Task {
            await billingPort.syncTrialReminder(
                accessState: billingState,
                trialReminderAtEpochMs: trialReminderAtEpochMs,
                annualPriceDisplay: priceDisplay
            )
        }
    }

    @discardableResult
    private func performSelectedPaywallPurchase(using billingPort: any TraVerseBillingPort) async -> BillingPurchaseResult {
        defer { paywall.isPurchaseInProgress = false }
        let sku = mapToBillingSku(paywall.selectedSku)
        if sku == .foundingLifetime && !paywall.showFoundingLifetimeOffer {
            let msg = "Founding Lifetime offer is currently unavailable"
            paywall.errorMessage = msg
            return .failed(msg)
        }
        let result = await billingPort.purchase(sku: sku)
        await applyBillingPurchaseOutcome(result, using: billingPort)
        return result
    }

    @discardableResult
    private func performRestorePaywallPurchases(using billingPort: any TraVerseBillingPort) async -> BillingPurchaseResult {
        defer { paywall.isRestoreInProgress = false }
        let result = await billingPort.restorePurchases()
        await applyBillingPurchaseOutcome(result, using: billingPort)
        return result
    }

    private func applyBillingPurchaseOutcome(
        _ outcome: BillingPurchaseResult,
        using billingPort: any TraVerseBillingPort
    ) async {
        switch outcome {
        case .purchased(let snapshot):
            paywall.errorMessage = nil
            paywall.isPurchasePending = snapshot.isPending
            paywall.accessTier = mapSnapshotToAccessTier(snapshot)
            paywall.showFoundingLifetimeOffer = snapshot.isOnlineVerification && snapshot.foundingLifetimeOfferEnabled
            paywall.showOfflineRecheckBanner = false
            let reminderAt: Int64?
            if snapshot.planType == .proTrialAnnual, let trialEnd = snapshot.trialEndsAtEpochMs ?? snapshot.paidThroughEpochMs {
                reminderAt = max(0, trialEnd - IosEntitlementGraceEvaluator.trialReminderLeadMs)
            } else {
                reminderAt = nil
            }
            await billingPort.syncTrialReminder(
                accessState: mapToBillingAccessState(paywall.accessTier),
                trialReminderAtEpochMs: reminderAt,
                annualPriceDisplay: paywall.annualPriceDisplay
            )
        case .pending:
            paywall.errorMessage = nil
            paywall.isPurchasePending = true
            if !paywall.accessTier.hasProAccess {
                paywall.accessTier = .pendingUi
            }
        case .cancelled:
            break
        case .failed(let message):
            paywall.errorMessage = message
        }
    }

    private func applyBillingReconciliation(_ reconciliation: BillingEntitlementReconciliation) {
        paywall.accessTier = mapFromBillingAccessState(reconciliation.accessState)
        paywall.isPurchasePending = (reconciliation.accessState == .pendingUi)
        paywall.showOfflineRecheckBanner = reconciliation.showOfflineRecheckBanner
        paywall.activeRideDowngradeDeferred = reconciliation.activeRideDowngradeDeferred
        paywall.showFoundingLifetimeOffer = reconciliation.showFoundingLifetimeOffer
        if !paywall.showFoundingLifetimeOffer && paywall.selectedSku == .foundingLifetime {
            paywall.selectedSku = .proAnnual
        }
    }

    private func mapToBillingSku(_ sku: TraVersePaywallSku) -> BillingSkuId {
        switch sku {
        case .proAnnual: return .proAnnual
        case .proMonthly: return .proMonthly
        case .foundingLifetime: return .foundingLifetime
        }
    }

    private func mapSnapshotToAccessTier(_ snapshot: BillingRemoteSnapshot) -> TraVerseAccessTier {
        if snapshot.isRevokedOrRefunded { return .free }
        if snapshot.isPending { return .pendingUi }
        switch snapshot.planType {
        case .foundingLifetime: return .proLifetime
        case .proTrialAnnual: return .proTrial
        case .proAnnual, .proMonthly: return .proActive
        case .none: return .free
        }
    }

    private func mapFromBillingAccessState(_ state: BillingAccessState) -> TraVerseAccessTier {
        switch state {
        case .free: return .free
        case .proTrial: return .proTrial
        case .proActive: return .proActive
        case .proOfflineGrace: return .proOfflineGrace
        case .proLifetime: return .proLifetime
        case .pendingUi: return .pendingUi
        }
    }

    private func mapToBillingAccessState(_ tier: TraVerseAccessTier) -> BillingAccessState {
        switch tier {
        case .free: return .free
        case .proTrial: return .proTrial
        case .proActive: return .proActive
        case .proOfflineGrace: return .proOfflineGrace
        case .proLifetime: return .proLifetime
        case .pendingUi: return .pendingUi
        }
    }

    public func observeKmpStateStreams() async {
        await runKmpStateObservationIfAvailable()
    }
}

public protocol TraVerseKmpIntentForwarding: AnyObject, Sendable {
    func startRide(title: String?) -> Bool
    func loadPostRideSummary(rideId: String)
    func loadCompletedRideSummaryIfAvailable()
    func prepareExportPreview(seed: Int64, forSocialShare: Bool)
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool
    func startActivityImport(fileURLs: [URL]) -> Bool
    func overrideQuarantinedDescent()
    func selectPaywallSku(_ sku: TraVersePaywallSku)
    func purchaseSelectedSku()
    func continueFree()
}
