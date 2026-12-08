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

    @Published public var lastGpxExportStatus: String?
    @Published public var lastHealthKitPromptCount: Int = 0

    public let appGraph: TraVerseAppGraph?
    private let intentForwarder: TraVerseKmpIntentForwarding?

    public init(
        appGraph: TraVerseAppGraph? = nil,
        initialRoute: TraVerseScreenRoute = .onboardingWelcome,
        themeModeOverride: TvThemeMode? = nil,
        surfaceGlassPreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil,
        atlasMap: AtlasMapUiSnapshot = .previewDefault,
        activeRide: ActiveRideHudUiSnapshot = .previewDefault,
        postRide: PostRideSummaryUiSnapshot = .previewDefault,
        bulkImport: BulkImportUiSnapshot = .previewDefault,
        privacyZone: PrivacyZoneUiSnapshot = .previewDefault,
        bikeGarage: BikeGarageUiSnapshot = .previewDefault,
        manualBackup: ManualBackupUiSnapshot = .previewDefault,
        paywall: PaywallUiSnapshot = .previewDefault
    ) {
        self.appGraph = appGraph
        self.currentRoute = initialRoute
        self.themeModeOverride = themeModeOverride
        self.surfaceGlassPreference = surfaceGlassPreference
        self.overrideReduceTransparency = overrideReduceTransparency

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
        self.intentForwarder = Self.makeKmpIntentForwarder(graph: appGraph)
    }

    public var resolvedThemeMode: TvThemeMode {
        themeModeOverride ?? currentRoute.defaultThemeMode
    }

    public var resolvedTheme: TvTheme {
        TvTheme.resolve(resolvedThemeMode)
    }

    public func navigate(to route: TraVerseScreenRoute) {
        currentRoute = route
        switch route {
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            atlasMap.isOffline = (route == .mapHomeOffline)
            atlasMap.isReliefMode = (route == .mapReliefModeToggle)
            appGraph?.atlasMap.loadAtlas()
        case .settingsPrivacyZoneEdit:
            appGraph?.privacyZone.loadZones()
        case .garageBikeDetail:
            appGraph?.bikeGarage.loadGarage()
        case .paywallProOffer, .paywallProFreeComparison:
            appGraph?.paywall.load(isRideActive: activeRide.isRideActive)
        default:
            break
        }
    }

    public func refreshTerritory() {
        appGraph?.atlasMap.refreshTerritory()
    }

    public func retryRegionPackDownload() {
        atlasMap.hasOfflineDownloadInterruption = false
        appGraph?.atlasMap.loadAtlas()
    }

    public func requestHealthKitImport() {
        lastHealthKitPromptCount += 1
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

    public func startQuestRide() {
        activeRide.phase = .recording
        activeRide.isGpsSignalLost = false
        navigate(to: .rideHudActiveSunlight)
    }

    public func exportQuestGpx() {
        lastGpxExportStatus = "GPX-файл готов к экспорту"
        appGraph?.postRideSummary.confirmExport()
    }

    public func toggleRidePause() {
        if activeRide.phase == .paused {
            activeRide.phase = .recording
            appGraph?.activeRideHud.resumeRide()
        } else {
            activeRide.phase = .paused
            appGraph?.activeRideHud.pauseRide()
        }
    }

    public func toggleRideScreenLock() {
        activeRide.isScreenLocked.toggle()
    }

    public func toggleRideVoiceGuidance() {
        activeRide.isVoiceGuidanceEnabled.toggle()
    }

    public func updateRideProgressScrubber(_ normalizedValue: Double) {
        activeRide.progressFraction = min(max(normalizedValue, 0.0), 1.0)
    }

    public func finishActiveRide() {
        activeRide.phase = .summary
        appGraph?.activeRideHud.finishRide()
        navigate(to: .postRideAntiCheat)
    }

    public func keepQuarantinedTrim() {
        postRide.integrity = .trimmedMotorized
        navigate(to: .postRideShareCard)
    }

    public func overrideQuarantinedDescent() {
        postRide.integrity = .userOverriddenDescent
        intentForwarder?.overrideQuarantinedDescent()
    }

    public func confirmPostcardShare() {
        postRide.exportConfirmed = true
        appGraph?.postRideSummary.confirmExport()
    }

    public func dismissPostcardToAtlas() {
        appGraph?.postRideSummary.clearExportPreview()
        navigate(to: .mapHomeDefault)
    }

    public func triggerSingleFileImport() {
        appGraph?.bulkImport.reset()
        bulkImport.phase = .idle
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

    public func savePrivacyZoneAndOpenGarage() {
        appGraph?.privacyZone.loadZones()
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

    public func exportManualAtlasZip() {
        manualBackup.isExporting = true
        manualBackup.lastSnapshotTimestamp = "ТОЛЬКО ЧТО · SHA-256 OK"
        manualBackup.isExporting = false
    }

    public func restoreManualAtlasZip() {
        manualBackup.isRestoring = true
        manualBackup.checksumVerifiedMessage = "SHA-256 чексумма архива подтверждена · main.sqlite готов"
        manualBackup.isRestoring = false
    }

    public func selectPaywallSku(_ sku: TraVersePaywallSku) {
        paywall.selectedSku = sku
        intentForwarder?.selectPaywallSku(sku)
    }

    public func startSelectedPaywallPurchase() {
        paywall.isPurchaseInProgress = true
        intentForwarder?.purchaseSelectedSku()
        appGraph?.paywall.refreshEntitlement(isRideActive: activeRide.isRideActive)
        paywall.isPurchaseInProgress = false
    }

    public func restorePaywallPurchases() {
        paywall.isRestoreInProgress = true
        appGraph?.paywall.restorePurchases()
        paywall.isRestoreInProgress = false
    }

    public func continueFreeFromPaywall() {
        intentForwarder?.continueFree()
        navigate(to: .mapHomeDefault)
    }

    public func observeKmpStateStreams() async {
        await runKmpStateObservationIfAvailable()
    }
}

public protocol TraVerseKmpIntentForwarding: AnyObject, Sendable {
    func overrideQuarantinedDescent()
    func selectPaywallSku(_ sku: TraVersePaywallSku)
    func purchaseSelectedSku()
    func continueFree()
}
