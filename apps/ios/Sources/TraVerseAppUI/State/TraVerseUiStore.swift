import Foundation
import MapFogEngine
import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem
import TraVerseLiveActivityContract
#if canImport(UIKit)
import UIKit
#endif

// INVARIANT: ADR-001 §2 — Thin UI store holds presentation snapshots and routes every user intent
// to TraVerseAppGraph ports / KMP ViewModels without embedding domain, H3, routing, or billing logic.
@MainActor
public final class TraVerseUiStore: ObservableObject {
    public static let themePreferenceDefaultsKey = "traverse.ui.theme_preference.v1"
    public static let visualThemeSelectionDefaultsKey = "traverse.ui.visual_theme_selection.v2"
    public static let routingPreferencesDefaultsKey = "traverse.routing.preferences.v2"
    public static let onboardingRidingStyleDefaultsKey = "traverse.ui.onboarding_riding_style.v1"
    public static let voiceGuidanceEnabledDefaultsKey = "traverse.hud.voice_enabled.v1"
    public static let healthKitWriteBackEnabledDefaultsKey = IosHealthKitWriteBackAdapter.writeBackEnabledDefaultsKey
    public static let homePackQuotaIdDefaultsKey = "traverse.quota.home_region_pack_id.v1"
    public static let homePackSwitchEpochDefaultsKey = "traverse.quota.last_home_pack_switch_epoch_ms.v1"
    public static let homePackMaxWallClockDefaultsKey = "traverse.quota.max_seen_wall_clock_ms.v1"

    @Published public var currentRoute: TraVerseScreenRoute
    @Published public private(set) var navigationRootRoute: TraVerseScreenRoute
    @Published public var navigationStackPath: [TraVerseScreenRoute] = []
    @Published public var journalSegment: TraVerseJournalSegment = .rides
    var onReadConfirmedRideProgress: ((String?) -> ConfirmedRideProgressSummary?)?
    public var onReadVerifiedPostcardAtlasCoverage: ((String) -> (opened: Int, total: Int)?)?
    @Published private var postcardAtlasCoverage: PostcardAtlasCoverage?

    private struct PostcardAtlasCoverage: Equatable {
        let packId: String
        let percent: String
    }

    var postcardAtlasRegionCaption: String {
        guard let coverage = postcardAtlasCoverage,
              coverage.packId == regionPackManager.activePackId,
              postRide.activePrivacyZoneCount == 0,
              !atlasMap.privacyZoneMasked else { return atlasMap.locationTitle }
        return "\(atlasMap.locationTitle) · открыто \(coverage.percent)"
    }

    func refreshPostcardAtlasCoverage() {
        let coverage = regionPackManager.activePackId.flatMap { packId -> PostcardAtlasCoverage? in
            guard postRide.activePrivacyZoneCount == 0, !atlasMap.privacyZoneMasked,
                  let counts = onReadVerifiedPostcardAtlasCoverage?(packId),
                  counts.total > 0, (0...counts.total).contains(counts.opened) else { return nil }
            let percent = Double(counts.opened) / Double(counts.total) * 100
            let text: String
            if counts.opened > 0 && percent < 0.05 {
                text = "<0,1%"
            } else if counts.opened < counts.total && percent >= 99.95 {
                text = "<100%"
            } else {
                text = String(format: "%.1f%%", percent).replacingOccurrences(of: ".", with: ",")
            }
            return PostcardAtlasCoverage(packId: packId, percent: text)
        }
        if postcardAtlasCoverage != coverage { postcardAtlasCoverage = coverage }
    }

    func confirmedRideProgress(rideId: String?) -> ConfirmedRideProgressSummary? {
        guard let progress = onReadConfirmedRideProgress?(rideId), progress.rideId == rideId else { return nil }
        return progress
    }

    func confirmedPostcardOpenings(rideId: String, expected: ConfirmedRideProgressSummary?) -> Int? {
        guard let expected, expected.rideId == rideId, confirmedRideProgress(rideId: rideId) == expected else {
            return nil
        }
        return expected.confirmedExportNewHexCount
    }

    public var postRidePresentationRegionTitle: String? {
        postRide.activePrivacyZoneCount == 0 ? postRide.regionTitle : nil
    }

    var confirmedPostRideProgress: ConfirmedRideProgressSummary? {
        guard let rideId = postRide.completedRideId,
              activeRide.completedRideId == rideId else { return nil }
        return confirmedRideProgress(rideId: rideId)
    }
    @Published public var timeLapse: AtlasTimeLapseUiSnapshot = .empty
    @Published public var themeModeOverride: TvThemeMode?
    @Published public var themePreference: TraVerseThemePreference = .auto
    @Published public var visualThemeSelection: TraVerseVisualThemeSelection = .auto
    @Published public var selectedOnboardingRidingStyle: BikeValhallaProfile = .city
    @Published public var systemColorScheme: ColorScheme? {
        didSet {
            guard oldValue != systemColorScheme else { return }
            syncAutoThemeWithSystemColorScheme()
        }
    }
    @Published public var surfaceGlassPreference: TvSurfaceGlassPreference
    @Published public var overrideReduceTransparency: Bool?
    @Published public private(set) var navigationHistory: [TraVerseScreenRoute] = []
    @Published public private(set) var preferredAtlasRoute: TraVerseScreenRoute = .mapHomeDefault
    @Published public private(set) var latestUserLocation: RedactedGeoPoint?

    @Published public var atlasMap: AtlasMapUiSnapshot
    @Published public var activeRide: ActiveRideHudUiSnapshot {
        didSet { if activeRide.isRideActive && !oldValue.isRideActive { invalidateRelease() } }
    }
    @Published public var postRide: PostRideSummaryUiSnapshot
    @Published public var bulkImport: BulkImportUiSnapshot
    @Published public var privacyZone: PrivacyZoneUiSnapshot
    @Published public var bikeGarage: BikeGarageUiSnapshot
    @Published public var manualBackup: ManualBackupUiSnapshot
    @Published public var paywall: PaywallUiSnapshot
    @Published public var healthKitOnboarding: HealthKitOnboardingUiSnapshot
    @Published public var healthKitWriteBack: HealthKitWriteBackUiSnapshot
    @Published public var regionPackManager: RegionPackManagerSnapshot = .defaultCatalog {
        didSet { if regionPackManager.activePackId != oldValue.activePackId { invalidateRelease() } }
    }
    @Published private(set) var releaseOffer: RegionPackUpdateOffer?
    private var releaseRefresh = UUID()
    private var releasePermit: PackUpdatePermit?
    var onManagedReleaseInstalled: (@MainActor (RegionPackCatalogEntry) async -> Void)?
    @Published public var territoryDashboard: TerritoryDashboardSnapshot = .empty
    @Published public var rideHistory: RideHistoryUiSnapshot = .previewDefault
    @Published public var rideDetail: RideDetailUiSnapshot = .empty
    @Published public var milestonePostcardSpec: MilestonePostcardSpec?
    @Published public var includeHealthKitInMilestonePostcard: Bool = false
    @Published public var milestoneShareStatusMessage: String?
    @Published public var milestoneShareErrorMessage: String?

    @Published public private(set) var lastSharedGpxFileURL: URL?
    @Published public var lastGpxExportStatus: String?
    @Published public var lastGpxExportError: String?
    @Published public var lastHealthKitPromptCount: Int = 0
    @Published public var activePackTotalBytes: Int64?
    @Published public var activePackDownloadedBytes: Int64?
    @Published public var activeRegionPackTotalHexCount: Int?
    @Published public private(set) var isRegionPackDownloading: Bool = false
    @Published public private(set) var recenterRequestID: UInt64 = 0

    public let isDevProUnlockActive: Bool
    public let appGraph: TraVerseAppGraph?
    public let mapViewportProvider: (any TraVerseMapViewportProviding)?
    public let voiceGuidance: IosRideVoiceGuidanceController
    private var phoneGuidance: IosPhoneGuidanceOwner?
    private var phoneGuidanceRideId: String?
    internal var isPhoneGuidanceRide: Bool { phoneGuidanceRideId != nil }
    internal var onPhoneGuidanceOwnershipChanged: ((Bool) -> Void)?
    public private(set) var liveActivityController: IosRideLiveActivityController
    public var onRefreshTerritoryStats: (@MainActor () async -> Void)?
    public var onRefreshDatabaseSummary: (@MainActor () async -> Void)?
    public var onRegenerateQuest: (@MainActor () async -> Void)?
    public var onOnboardingRidingStyleChanged: ((BikeValhallaProfile) -> Void)?
    public var onOpenAppSettings: (@MainActor () -> Void)?
    public var onUserLocationUpdated: (@MainActor (RedactedGeoPoint) -> Void)?
    public var onDownloadManagedRegionPack: (@MainActor (String, @escaping @MainActor (Double) -> Void) async throws -> Bool)?
    public var onCancelManagedRegionPackDownload: (@MainActor (String) -> Void)?
    public var onActivateManagedRegionPack: (@MainActor (String) async -> Bool)?
    public var onDeleteManagedRegionPack: (@MainActor (String) async -> Bool)?
    public var onComputeManualRoute: (@MainActor (_ waypoints: [RedactedGeoPoint], _ selectedHexes: [ManualSelectedRouteHex], _ returnToOrigin: Bool, _ profile: BikeValhallaProfile) async -> ManualComputedRouteResult?)?
    public var onComputeExactWaypointRoute: (@MainActor (_ waypoints: [PlannedWaypoint], _ riderOrigin: RedactedGeoPoint?, _ returnToOrigin: Bool, _ profile: BikeValhallaProfile, _ preferences: TraVerseRoutingPreferences) async -> ExactWaypointComputedRoute?)?
    var onPreviewAtlasRoute: (@Sendable (AtlasRouteInput) -> AtlasPreviewResult)?
    var onClearAtlasRoute: (() -> Void)?
    public var onComputeSmartFogLoop: (@MainActor (_ preset: LoopDistancePreset, _ strategy: FogLoopStrategy, _ variantIndex: Int, _ profile: BikeValhallaProfile, _ preferences: TraVerseRoutingPreferences) async -> SmartFogLoopResult?)?
    public var onRestoreAutoQuest: (@MainActor () async -> Void)?
    public var onResolveH3Cell: ((RedactedGeoPoint) -> UInt64?)?
    public var onResolveH3Center: ((UInt64) -> RedactedGeoPoint?)?
    public var onResolveElevationMeters: NativeElevationProvider?
    public var onResolveElevationMetersBatch: (@Sendable ([(lat: Double, lng: Double)]) -> [Double?])?
    public var onActivePackBBox: (() -> RegionPackCatalogBBox?)?
    public var onUnlockedHexIds: (() -> Set<UInt64>)?
    public var onShareableUnlockedHexIds: (() -> Set<UInt64>)?
    public var onResolveH3Neighbors: ((UInt64) -> [UInt64])?
    public var onActivePrivacyZones: (() -> [PersistedPrivacyZone])?
    public var onCompletedQuestsCount: (() -> Int)?
    public var onCountHexesInPack: ((String, Set<UInt64>) -> Int?)?
    public var onInstalledRegionPacks: (() -> [InstalledRegionPackDescriptor])?
    public var onLoadRideSummaries: (@MainActor () async throws -> [PersistedRideSummary])?
    public var onLoadRideDetail: (@MainActor (String) async throws -> PersistedRideDetail?)?
    public var onUpdateRideMetadata: (@MainActor (_ rideId: String, _ title: String?, _ bikeId: String?) async throws -> Bool)?
    public var onDeleteRide: (@MainActor (String) async throws -> Bool)?
    public var onExportRideGpx: (@MainActor (_ rideId: String, _ title: String, _ maskedSegments: [PersistedTrackSegment]) async throws -> URL)?
    public var onLoadShareSafeHexUnlockTimeline: (@MainActor () async throws -> [PersistedTimedHexUnlock])?
    public var onLoadPersonalHexUnlockTimeline: (@MainActor () async throws -> [PersistedTimedHexUnlock])?
    public var onDeletePrivacyZone: (@MainActor (String) -> Bool)?
    public var onSearchOfflineGazetteer: ((_ query: String, _ cameraCenter: RedactedGeoPoint?) -> [GazetteerSearchResult])?
    public var onEnsureGazetteerReady: (@Sendable () async -> Bool)?
    public var onLoadGazetteerMacroEntries: (() -> [GazetteerEntry])?
    private var gazetteerLoadGeneration: UInt64 = 0
    private var isOfflineSearchActive: Bool = false
    public private(set) var isReplayingOfflineSearchAfterWarmup: Bool = false
    public var onSaveSavedRoute: ((_ record: SavedRouteRecord, _ originSource: String) throws -> Void)?
    public var onListSavedRoutes: ((_ regionPackId: String?) throws -> [SavedRouteRecord])?
    public var onSetSavedRouteFavorite: ((_ id: String, _ isFavorite: Bool) throws -> Bool)?
    public var onTouchSavedRouteUsed: ((_ id: String) throws -> Bool)?
    public var onRenameSavedRoute: ((_ id: String, _ title: String) throws -> Bool)?
    public var onDeleteSavedRoute: ((_ id: String) throws -> Bool)?
    public var onApplyExternalPlannedRoute: ((_ points: [RedactedGeoPoint], _ waypoints: [RedactedGeoPoint], _ odinManeuvers: [NativeOdinManeuver], _ preferences: TraVerseRoutingPreferences) -> Void)?
    public var onPlannedRouteManeuvers: (() -> [NativeOdinManeuver])?
    public var onLoadRideSilhouettes: (@Sendable () async throws -> [String: [NormalizedSilhouettePoint]])?
    public var onSetAutoPauseEnabled: ((_ enabled: Bool) -> Void)?
    public var onSelectActiveGarageBike: ((_ bikeId: String?) -> Void)?
    public var onLoadSmartGarageForBike: ((_ bikeId: String) -> (schedules: [PersistedMaintenanceSchedule], meta: [PersistedMaintenanceScheduleMeta], history: [PersistedMaintenanceHistoryEntry], backupEligibleOdometerMeters: Double))?
    public var onLoadSmartGarageHealthKitInputs: ((_ bikeId: String) -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]))?
    public var onAddCustomMaintenanceComponent: ((_ bikeId: String, _ preset: MaintenanceComponentPreset, _ title: String, _ intervalKm: Int?, _ intervalDays: Int?, _ alreadyUsedKm: Double, _ alreadyElapsedDays: Int, _ notes: String?) -> Bool)?
    public var onRecordComponentServiced: ((_ bikeId: String, _ scheduleId: String, _ notes: String?) -> MaintenanceServiceUndoState?)?
    public var onUndoMaintenanceService: ((_ undoState: MaintenanceServiceUndoState) -> Bool)?
    public var onDeleteMaintenanceComponent: ((_ scheduleId: String) -> Bool)?
    public var onUpdateMaintenanceHistoryNote: ((_ entryId: String, _ notes: String?) -> Bool)?
    public var onDeleteMaintenanceHistoryEntry: ((_ entryId: String) -> Bool)?
    public var onStampMaintenanceAlertCycleTokens: ((_ tokensByScheduleId: [String: String]) -> Void)?
    @Published public var rideTrackSilhouettes: [String: [NormalizedSilhouettePoint]] = [:]
    private struct RideDetailSegmentScrubberEntry: Sendable {
        let scrubber: ElevationProfileScrubber
        let points: [RedactedGeoPoint]
        let distanceMeters: Double
        let cumulativeStartMeters: Double
        let cumulativeEndMeters: Double
    }
    private struct PreparedRideDetailPayload: Sendable {
        let ride: PersistedRideDetail
        let enrichedTrack: PersistedTrack?
        let activeZones: [PersistedPrivacyZone]
        let activeRadius: Int?
        let profile: RideElevationProfileSnapshot
        let displaySegments: [PersistedTrackSegment]
        let mapDisplaySegments: [PersistedTrackSegment]
        let scrubberEntries: [RideDetailSegmentScrubberEntry]
        let scrubberTotalMeters: Double
    }
    private struct UncheckedSendableClosure<T>: @unchecked Sendable {
        let value: T
    }
    private var activeElevationScrubber: ElevationProfileScrubber = .empty
    private var rideDetailEnrichedTrack: PersistedTrack?
    private var rideDetailSegmentScrubbers: [RideDetailSegmentScrubberEntry] = []
    private var rideDetailSegmentScrubberTotalMeters: Double = 0.0
    private var rideStartCityPercentTenths: Double = 0.0
    private static let autoPauseEnabledDefaultsKey = "traverse.ride.auto_pause_enabled.v1"
    private let refreshMapCells: (@MainActor () async throws -> Void)?
    private let backupPort: (any TraVerseAtlasBackupPort)?
    private let activityImportPort: (any TraVerseActivityImportPort)?
    private let healthKitImportPort: (any TraVerseHealthKitImportPort)?
    private var healthKitWriteBackPort: (any TraVerseHealthKitWriteBackPort)?
    private let routeGpxExportPort: (any TraVerseRouteGpxExportPort)?
    private let regionPackDownloadPort: (any TraVerseRegionPackDownloadPort)?
    private let onRegionPackInstalled: (@MainActor (String) async -> Void)?
    private let billingPort: (any TraVerseBillingPort)?
    private let intentForwarder: (any TraVerseKmpIntentForwarding)?
    private let userDefaults: UserDefaults?
    private let quotaStore: IosKeychainQuotaStore?
    private var regionQuotaRestored = false
    private var attemptedInitialHome = false
    private static let regionQuotaError = "Не удалось подтвердить домашний регион. Попробуйте ещё раз."

    private var activeQuestRoutePoints: [RedactedGeoPoint] = []
    private var activeQuestTotalDistanceMeters: Double = 0.0
    private var activeQuestId: String?
    private var activeRideTitleForBanner: String?
    private var hasActiveVoiceRideSession: Bool = false
    private var lastActiveRideDistanceMeters: Double = 0.0
    private var lastActiveRideNewHexCount: Int = 0
    private var liveActivitySession: UInt64?
    private var recordingRideId: String?
    private var verifiedLiveGuidance: VerifiedRideActivityGuidance?
    private var liveGuidanceGeneration: Int64 = -1
    private var liveGuidancePolicy: Int64 = -1
    private var retiredLiveGuidanceGeneration: Int64 = -1
    private var hasPendingQuestStart: Bool = false
    private var pendingQuestTitle: String?
    private var isAwaitingCreatedPrivacyZoneSync: Bool = false
    private var knownPrivacyZoneIds: Set<String> = []
    private var knownPrivacyZoneIdsBeforeCreate: Set<String> = []
    private var pendingCreatedPrivacyZoneName: String?
    private var managedPackDownloadTask: Task<Void, Never>?
    private var manualRouteTask: Task<Void, Never>?
    private var exactRouteDebounceTask: Task<Void, Never>?
    private var smartLoopTask: Task<Void, Never>?
    private var finishUndoTask: Task<Void, Never>?
    private var manualRouteGeneration: UInt64 = 0
    private var manualRoutePoints: [RedactedGeoPoint] = []
    private var exactWaypointUndoStack = ExactWaypointUndoStack()
    private let cameraTrackingEngine = MapCameraTrackingEngine()
    private var lastLiveSpeedMps: Double?
    private var lastLiveFixEpochMs: Int64?
    private var lastElevationScrubWasSteep: Bool = false
    private var wasRecordingBeforeFinishUndo: Bool = false
    private var rideElapsedTimerTask: Task<Void, Never>?
    private var rideHistoryRefreshTask: Task<Void, Never>?
    private var rideDetailLoadTask: Task<Void, Never>?
    private var rideHistoryGeneration: UInt64 = 0
    private var rideDetailGeneration: UInt64 = 0
    private var chainWearCommitTask: Task<Void, Never>?
    private var padsWearCommitTask: Task<Void, Never>?
    private var maintenanceUndoTask: Task<Void, Never>?
    private var lastMaintenanceUndoSnapshot: (bikeId: String, component: BikeMaintenanceFocus, previousOffset: Double)?
    private var timeLapseLoadTask: Task<Void, Never>?
    private var timeLapseLoadGeneration: UInt64 = 0
    private var timeLapsePlaybackTask: Task<Void, Never>?
    private var timeLapseVideoExportTask: Task<Void, Never>?
    private var timeLapseVideoEncodingTask: Task<URL, Error>?
    private var videoExportGeneration: UInt64 = 0
    internal var maintenanceUndoDurationNanoseconds: UInt64 = 5_000_000_000
    internal var timeLapseMp4ExportRunner: (
        @Sendable (
            TimeLapseVideoExportPlan,
            TvTheme,
            CGImage?,
            [GazetteerEntry],
            (any NativeCoreBridging)?,
            @escaping @Sendable (Int) -> Void
        ) async throws -> URL
    )?
    private var timeLapseFocusRideId: String?
    private var timeLapseFocusRide: PersistedRideDetail?
    private var cachedShareSafeHexTimeline: [PersistedTimedHexUnlock] = []
    private var cachedPersonalHexTimeline: [PersistedTimedHexUnlock] = []
    private var cachedTimeLapseActivePrivacyZones: [PersistedPrivacyZone] = []
    private var rideAccumulatedActiveMs: Int64 = 0
    private var rideActiveSegmentStartUptimeNs: UInt64?
    private var lastCompletedRideActiveElapsedMs: Int64?
    private var lastCompletedRideSessionNewHexCount: Int?
    internal var rideTimerTickNanoseconds: UInt64 = 1_000_000_000
    internal var monotonicUptimeNs: () -> UInt64 = { DispatchTime.now().uptimeNanoseconds }
    internal var voiceClockEpochMs: () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1_000.0) }

    internal var isRideElapsedTimerActive: Bool {
        rideElapsedTimerTask != nil
    }

    internal var hasPendingDeferredQuestStart: Bool {
        hasPendingQuestStart
    }

    deinit {
        rideElapsedTimerTask?.cancel()
        rideHistoryRefreshTask?.cancel()
        rideDetailLoadTask?.cancel()
        chainWearCommitTask?.cancel()
        padsWearCommitTask?.cancel()
        maintenanceUndoTask?.cancel()
        timeLapseLoadTask?.cancel()
        timeLapsePlaybackTask?.cancel()
        timeLapseVideoExportTask?.cancel()
        timeLapseVideoEncodingTask?.cancel()
        managedPackDownloadTask?.cancel()
        manualRouteTask?.cancel()
        exactRouteDebounceTask?.cancel()
        smartLoopTask?.cancel()
        finishUndoTask?.cancel()
    }

    public init(
        appGraph: TraVerseAppGraph? = nil,
        initialRoute: TraVerseScreenRoute = .onboardingWelcome,
        themeModeOverride: TvThemeMode? = nil,
        surfaceGlassPreference: TvSurfaceGlassPreference = .ios26Glass,
        overrideReduceTransparency: Bool? = nil,
        isDevProUnlockActive: Bool = TraVerseBuildEntitlementPolicy.isCompileTimeDevProUnlockEnabled,
        userDefaults: UserDefaults? = nil,
        quotaStore: IosKeychainQuotaStore? = nil,
        mapViewportProvider: (any TraVerseMapViewportProviding)? = nil,
        refreshMapCells: (@MainActor () async throws -> Void)? = nil,
        backupPort: (any TraVerseAtlasBackupPort)? = nil,
        activityImportPort: (any TraVerseActivityImportPort)? = nil,
        healthKitImportPort: (any TraVerseHealthKitImportPort)? = nil,
        healthKitWriteBackPort: (any TraVerseHealthKitWriteBackPort)? = nil,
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
        healthKitOnboarding: HealthKitOnboardingUiSnapshot = .previewDefault,
        healthKitWriteBack: HealthKitWriteBackUiSnapshot? = nil,
        voiceAnnouncer: any RideVoiceAnnouncing = NoOpIosVoiceAnnouncer(),
        voiceLocaleProvider: @escaping @Sendable () -> VoiceLocale = { VoiceLocale.currentSystemDefault() }
    ) {
        self.appGraph = appGraph
        self.userDefaults = userDefaults
        self.quotaStore = quotaStore
        let restoredThemePreference: TraVerseThemePreference = {
            if let raw = userDefaults?.string(forKey: Self.themePreferenceDefaultsKey),
               let parsed = TraVerseThemePreference(rawValue: raw) {
                return parsed
            }
            return .auto
        }()
        let restoredVisualSelection: TraVerseVisualThemeSelection = {
            if let raw = userDefaults?.string(forKey: Self.visualThemeSelectionDefaultsKey),
               let parsed = TraVerseVisualThemeSelection.fromStorageCode(raw) {
                return parsed
            }
            return .auto
        }()
        self.themePreference = restoredThemePreference
        self.visualThemeSelection = restoredVisualSelection
        let resolvedInitialRoute: TraVerseScreenRoute = {
            guard themeModeOverride == nil else { return initialRoute }
            if initialRoute == .mapHomeDefault || initialRoute == .mapHomeDark {
                if restoredVisualSelection == .obsidian { return .mapHomeDark }
                if restoredVisualSelection == .alabaster || restoredVisualSelection == .alpine { return .mapHomeDefault }
                switch restoredThemePreference {
                case .dark: return .mapHomeDark
                case .light: return .mapHomeDefault
                case .auto: return initialRoute
                }
            }
            return initialRoute
        }()
        self.currentRoute = resolvedInitialRoute
        self.navigationRootRoute = resolvedInitialRoute
        if restoredVisualSelection == .obsidian {
            self.preferredAtlasRoute = .mapHomeDark
        } else if restoredVisualSelection == .alabaster || restoredVisualSelection == .alpine {
            self.preferredAtlasRoute = .mapHomeDefault
        } else {
            switch restoredThemePreference {
            case .dark:
                self.preferredAtlasRoute = .mapHomeDark
            case .light:
                self.preferredAtlasRoute = .mapHomeDefault
            case .auto:
                self.preferredAtlasRoute = (resolvedInitialRoute == .mapHomeDark) ? .mapHomeDark : .mapHomeDefault
            }
        }
        self.themeModeOverride = themeModeOverride
        self.surfaceGlassPreference = surfaceGlassPreference
        self.overrideReduceTransparency = overrideReduceTransparency
        self.isDevProUnlockActive = isDevProUnlockActive
        self.mapViewportProvider = mapViewportProvider
        self.refreshMapCells = refreshMapCells
        self.backupPort = backupPort
        self.activityImportPort = activityImportPort
        self.healthKitImportPort = healthKitImportPort
        self.healthKitWriteBackPort = healthKitWriteBackPort
        self.routeGpxExportPort = routeGpxExportPort
        self.regionPackDownloadPort = regionPackDownloadPort
        self.onRegionPackInstalled = onRegionPackInstalled
        self.billingPort = billingPort ?? (appGraph?.entitlements as? any TraVerseBillingPort)

        var initialAtlas = atlasMap
        if let graph = appGraph {
            initialAtlas.locationAuthorization = graph.locationSession.authorizationStatus
        }
        if let prefsData = userDefaults?.data(forKey: Self.routingPreferencesDefaultsKey),
           let decodedPrefs = try? JSONDecoder().decode(TraVerseRoutingPreferences.self, from: prefsData) {
            initialAtlas.routingPreferences = decodedPrefs
        }
        let restoredVoiceEnabled: Bool = {
            if let userDefaults, userDefaults.object(forKey: Self.voiceGuidanceEnabledDefaultsKey) != nil {
                return userDefaults.bool(forKey: Self.voiceGuidanceEnabledDefaultsKey)
            }
            return activeRide.isVoiceGuidanceEnabled
        }()
        let restoredAutoPauseEnabled: Bool = {
            if let userDefaults, userDefaults.object(forKey: Self.autoPauseEnabledDefaultsKey) != nil {
                return userDefaults.bool(forKey: Self.autoPauseEnabledDefaultsKey)
            }
            return activeRide.isAutoPauseEnabled
        }()
        var initialActiveRide = activeRide
        initialActiveRide.isVoiceGuidanceEnabled = restoredVoiceEnabled
        initialActiveRide.isAutoPauseEnabled = restoredAutoPauseEnabled
        self.atlasMap = initialAtlas
        self.activeRide = initialActiveRide
        self.voiceGuidance = IosRideVoiceGuidanceController(
            announcer: voiceAnnouncer,
            isVoiceEnabled: restoredVoiceEnabled,
            localeProvider: voiceLocaleProvider
        )
        self.liveActivityController = IosRideLiveActivityController(
            client: NoOpRideLiveActivityClient()
        )
        self.postRide = postRide
        self.bulkImport = bulkImport
        self.privacyZone = privacyZone
        let restoredRidingStyle: BikeValhallaProfile = {
            guard let raw = userDefaults?.string(forKey: Self.onboardingRidingStyleDefaultsKey),
                  let parsed = BikeValhallaProfile(rawValue: raw) else {
                return .city
            }
            return parsed
        }()
        self.selectedOnboardingRidingStyle = restoredRidingStyle
        var initialBikeGarage = bikeGarage
        if initialBikeGarage.bikes.isEmpty && userDefaults?.string(forKey: Self.onboardingRidingStyleDefaultsKey) != nil {
            initialBikeGarage.valhallaProfile = restoredRidingStyle
            initialBikeGarage.valhallaProfileSubtitle = "Valhalla: \(restoredRidingStyle.displayName) · По умолч."
            initialBikeGarage.valhallaProfileTag = restoredRidingStyle.upperTag
        }
        self.bikeGarage = initialBikeGarage
        self.manualBackup = manualBackup
        self.paywall = paywall
        self.healthKitOnboarding = healthKitOnboarding
        if let healthKitWriteBack {
            self.healthKitWriteBack = healthKitWriteBack
        } else {
            let restoredWriteBackEnabled: Bool = {
                if let healthKitWriteBackPort {
                    return healthKitWriteBackPort.isWriteBackEnabled
                }
                if let userDefaults, userDefaults.object(forKey: Self.healthKitWriteBackEnabledDefaultsKey) != nil {
                    return userDefaults.bool(forKey: Self.healthKitWriteBackEnabledDefaultsKey)
                }
                return false
            }()
            self.healthKitWriteBack = HealthKitWriteBackUiSnapshot(isEnabled: restoredWriteBackEnabled)
        }
        self.intentForwarder = intentForwarder ?? Self.makeKmpIntentForwarder(graph: appGraph)
        restoreRegionPackQuotaWithKeychainMigration()
        applyDevProEntitlementOverrideIfNeeded()
        bindLiveMapViewportCallbacksIfAvailable()
    }

    private func bindLiveMapViewportCallbacksIfAvailable() {
        guard let liveMap = mapViewportProvider as? LiveMapLibreViewportProvider else { return }
        liveMap.onRouteBuilderTapWithHitRadius = { [weak self] coord, hitMeters in
            self?.handleExactRouteMapTap(at: coord, hitRadiusMeters: hitMeters)
        }
        liveMap.onDragExactWaypoint = { [weak self] waypointId, coord, isEnded in
            self?.moveExactWaypoint(id: waypointId, to: coord, isEnded: isEnded)
        }
        liveMap.onUserCameraGesture = { [weak self] bearingDeg in
            self?.handleUserMapCameraGesture(bearingDeg: bearingDeg)
        }
        liveMap.onPrivacyZoneCameraCenterChanged = { [weak self] coord in
            self?.handlePrivacyZoneCameraCenterChanged(coord)
        }
    }

    public var effectiveHasProAccess: Bool {
        isDevProUnlockActive || paywall.accessTier.hasProAccess
    }

    public var canCreateAdditionalGarageBike: Bool {
        effectiveHasProAccess || (bikeGarage.bikes.isEmpty && bikeGarage.bikeCount == 0)
    }

    public var canCreateAdditionalPrivacyZone: Bool {
        effectiveHasProAccess || privacyZone.activeZoneCount == 0 || privacyZone.isExistingZoneCenterLocked
    }

    internal func applyDevProEntitlementOverrideIfNeeded() {
        guard isDevProUnlockActive else { return }
        paywall.accessTier = .proActive
        paywall.isPurchasePending = false
        paywall.showOfflineRecheckBanner = false
        bikeGarage.accessTier = .proActive
        privacyZone.accessTier = .proActive
        privacyZone.canCreateMore = true
    }

    public var resolvedVisualPreset: TvVisualPreset {
        switch visualThemeSelection {
        case .alabaster:
            return .alabaster
        case .alpine:
            return .alpine
        case .obsidian:
            return .obsidian
        case .auto:
            return resolvedThemeMode == .atlasDark ? .obsidian : .alabaster
        }
    }

    public var resolvedThemeMode: TvThemeMode {
        if let themeModeOverride {
            return themeModeOverride
        }
        switch currentRoute {
        case .rideHudActiveSunlight, .rideHudGpsLostTunnel:
            return .sunlightHud
        case .rideHudActiveNight, .postRideShareCard:
            return .atlasDark
        default:
            switch visualThemeSelection {
            case .alabaster, .alpine:
                return .atlasLight
            case .obsidian:
                return .atlasDark
            case .auto:
                switch themePreference {
                case .dark:
                    return .atlasDark
                case .light:
                    return .atlasLight
                case .auto:
                    if let systemColorScheme {
                        return systemColorScheme == .dark ? .atlasDark : .atlasLight
                    }
                    if currentRoute == .mapHomeDark || preferredAtlasRoute == .mapHomeDark {
                        return .atlasDark
                    }
                    return currentRoute.defaultThemeMode
                }
            }
        }
    }

    public func updateSystemColorScheme(_ colorScheme: ColorScheme) {
        if systemColorScheme != colorScheme {
            systemColorScheme = colorScheme
        } else {
            syncAutoThemeWithSystemColorScheme()
        }
    }

    private func syncAutoThemeWithSystemColorScheme() {
        guard themeModeOverride == nil,
              visualThemeSelection == .auto,
              themePreference == .auto,
              let systemColorScheme else { return }
        let targetAtlas: TraVerseScreenRoute = (systemColorScheme == .dark) ? .mapHomeDark : .mapHomeDefault
        if preferredAtlasRoute != targetAtlas {
            preferredAtlasRoute = targetAtlas
        }
        if (currentRoute == .mapHomeDefault || currentRoute == .mapHomeDark) && currentRoute != targetAtlas {
            currentRoute = targetAtlas
        }
    }

    public func setThemePreference(_ preference: TraVerseThemePreference) {
        themePreference = preference
        userDefaults?.set(preference.rawValue, forKey: Self.themePreferenceDefaultsKey)
        if visualThemeSelection != .auto {
            visualThemeSelection = .auto
            userDefaults?.set(TraVerseVisualThemeSelection.auto.rawValue, forKey: Self.visualThemeSelectionDefaultsKey)
        }
        switch preference {
        case .dark:
            preferredAtlasRoute = .mapHomeDark
        case .light:
            preferredAtlasRoute = .mapHomeDefault
        case .auto:
            preferredAtlasRoute = (systemColorScheme == .dark) ? .mapHomeDark : .mapHomeDefault
        }
        if themeModeOverride == nil && (currentRoute == .mapHomeDefault || currentRoute == .mapHomeDark) {
            currentRoute = preferredAtlasRoute
        }
    }

    public func setVisualThemeSelection(_ selection: TraVerseVisualThemeSelection) {
        visualThemeSelection = selection
        userDefaults?.set(selection.rawValue, forKey: Self.visualThemeSelectionDefaultsKey)
        switch selection {
        case .auto:
            themePreference = .auto
            userDefaults?.set(TraVerseThemePreference.auto.rawValue, forKey: Self.themePreferenceDefaultsKey)
            preferredAtlasRoute = (systemColorScheme == .dark) ? .mapHomeDark : .mapHomeDefault
        case .alabaster, .alpine:
            themePreference = .light
            userDefaults?.set(TraVerseThemePreference.light.rawValue, forKey: Self.themePreferenceDefaultsKey)
            preferredAtlasRoute = .mapHomeDefault
        case .obsidian:
            themePreference = .dark
            userDefaults?.set(TraVerseThemePreference.dark.rawValue, forKey: Self.themePreferenceDefaultsKey)
            preferredAtlasRoute = .mapHomeDark
        }
        if themeModeOverride == nil && (currentRoute == .mapHomeDefault || currentRoute == .mapHomeDark) {
            currentRoute = preferredAtlasRoute
        }
    }

    public var resolvedTheme: TvTheme {
        TvTheme.resolve(preset: resolvedVisualPreset, mode: resolvedThemeMode)
    }

    public var activePrimaryTab: TraVersePrimaryTab {
        switch currentRoute {
        case .garageBikeDetail, .garageEditBike:
            return .garage
        case .dataHub, .dataMilestoneShareCard, .atlasTimeLapse, .rideDetail:
            return .data
        case .settingsHub, .settingsPrivacyZoneEdit, .mapHomeOffline, .importLocalBulkZip, .settingsBackupManualZip, .paywallProOffer, .paywallProFreeComparison:
            return .settings
        default:
            return .atlas
        }
    }

    public var showsBottomTabBar: Bool {
        switch currentRoute {
        case .mapHomeDefault, .mapHomeDark:
            return !atlasMap.isManualRouteBuilderActive
        case .garageBikeDetail, .dataHub, .settingsHub:
            return true
        default:
            return false
        }
    }

    public var showsBackButton: Bool {
        switch currentRoute {
        case .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle,
             .paywallProOffer, .paywallProFreeComparison, .settingsBackupManualZip,
             .importLocalBulkZip, .settingsPrivacyZoneEdit, .garageEditBike,
             .postRideShareCard, .dataMilestoneShareCard, .atlasTimeLapse, .rideDetail:
            return true
        default:
            return false
        }
    }

    public var backParentTitle: String {
        if let previous = navigationHistory.last {
            return Self.parentLabel(for: previous)
        }
        switch currentRoute {
        case .garageEditBike:
            return "Гараж"
        case .dataMilestoneShareCard, .atlasTimeLapse, .rideDetail:
            return "Журнал"
        case .settingsPrivacyZoneEdit, .mapHomeOffline, .importLocalBulkZip, .settingsBackupManualZip, .paywallProOffer, .paywallProFreeComparison:
            return "Настройки"
        default:
            return "Карта"
        }
    }

    private static func parentLabel(for route: TraVerseScreenRoute) -> String {
        switch route {
        case .garageBikeDetail, .garageEditBike:
            return "Гараж"
        case .dataHub, .rideDetail, .atlasTimeLapse:
            return "Журнал"
        case .settingsHub, .settingsPrivacyZoneEdit, .mapHomeOffline, .importLocalBulkZip, .settingsBackupManualZip:
            return "Настройки"
        case .paywallProOffer:
            return "TraVerse Pro"
        case .postRideAntiCheat:
            return "Финиш"
        default:
            return "Карта"
        }
    }

    public static func isNativePushDetailRoute(_ route: TraVerseScreenRoute) -> Bool {
        switch route {
        case .rideDetail, .atlasTimeLapse, .garageEditBike, .mapHomeOffline, .settingsPrivacyZoneEdit,
             .importLocalBulkZip, .settingsBackupManualZip, .paywallProOffer,
             .paywallProFreeComparison, .dataMilestoneShareCard, .postRideShareCard,
             .mapReliefModeToggle, .mapHomeColdStartFog:
            return true
        default:
            return false
        }
    }

    public func syncNavigationStackPath(_ newPath: [TraVerseScreenRoute]) {
        guard newPath != navigationStackPath else { return }
        if newPath.count < navigationStackPath.count {
            navigationStackPath = newPath
            if let top = newPath.last {
                navigationHistory = [navigationRootRoute] + Array(newPath.dropLast())
                currentRoute = top
            } else {
                navigationHistory.removeAll()
                currentRoute = navigationRootRoute
            }
            handleSideEffectsForRoute(currentRoute)
        } else {
            navigationStackPath = newPath
            if let top = newPath.last {
                currentRoute = top
            }
        }
    }

    public func selectTab(_ tab: TraVersePrimaryTab) {
        if tab == .atlas && (currentRoute == .mapHomeDefault || currentRoute == .mapHomeDark) {
            recenterMap()
            return
        }
        navigationHistory.removeAll()
        switch tab {
        case .atlas:
            navigate(to: preferredAtlasRoute, recordHistory: false)
        case .garage:
            navigate(to: .garageBikeDetail, recordHistory: false)
        case .data:
            navigate(to: .dataHub, recordHistory: false)
        case .settings:
            navigate(to: .settingsHub, recordHistory: false)
        }
    }

    public func navigateBack() {
        if let previous = navigationHistory.popLast() {
            navigate(to: previous, recordHistory: false)
        } else {
            navigate(to: preferredAtlasRoute, recordHistory: false)
        }
    }

    public func openAppSettings() {
        if let onOpenAppSettings {
            onOpenAppSettings()
            return
        }
        #if canImport(UIKit)
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
        #endif
    }

    public func requestLocationAuthorizationAndStartForegroundTrackingIfNeeded() {
        // INVARIANT: #166/#173 — Never trigger the iOS GPS permission prompt during Onboarding/Welcome.
        guard currentRoute.flow != .onboarding else { return }
        guard let session = appGraph?.locationSession else { return }
        let currentStatus = session.authorizationStatus
        atlasMap.locationAuthorization = currentStatus
        if let foregroundSession = session as? any ForegroundLocationSessionPort {
            foregroundSession.startForegroundLocationMonitoring()
            atlasMap.locationAuthorization = session.authorizationStatus
            if let existing = foregroundSession.latestUserLocation {
                handleLiveUserLocationUpdate(existing)
            }
        }
    }

    public func stopForegroundLocationTrackingIfIdle() {
        guard !activeRide.isRideActive else { return }
        guard let foregroundSession = appGraph?.locationSession as? any ForegroundLocationSessionPort else { return }
        foregroundSession.stopForegroundLocationMonitoring()
    }

    public func handleAppDidEnterBackground() {
        guard !activeRide.isRideActive else { return }
        stopForegroundLocationTrackingIfIdle()
    }

    public func handleAppDidBecomeActive() {
        if let writeBackPort = healthKitWriteBackPort {
            Task(priority: .utility) {
                _ = await writeBackPort.flushPendingWriteBacks()
            }
        }
        guard !activeRide.isRideActive else { return }
        if Self.routeNeedsPassiveForegroundLocation(currentRoute) {
            requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        }
    }

    public static func routeNeedsPassiveForegroundLocation(_ route: TraVerseScreenRoute) -> Bool {
        route.flow == .atlasMap || route == .settingsPrivacyZoneEdit
    }

    public func handleLiveUserLocationUpdate(_ point: RedactedGeoPoint) {
        guard point.latDeg.isFinite, point.lonDeg.isFinite,
              (-90.0...90.0).contains(point.latDeg),
              (-180.0...180.0).contains(point.lonDeg),
              !(point.latDeg == 0 && point.lonDeg == 0) else {
            return
        }
        latestUserLocation = point
        atlasMap.locationStatusNotice = nil
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateUserLocation(point)
        if activeRide.isRideActive {
            updateRemainingQuestGoalDistance(currentLocation: point)
        }
        onUserLocationUpdated?(point)
    }

    public func attachVoiceAnnouncer(_ announcer: any RideVoiceAnnouncing) {
        voiceGuidance.replaceAnnouncer(announcer)
    }

    public func attachLiveActivityController(_ controller: IosRideLiveActivityController) {
        controller.canDeliverGuidance = { [weak self] in self?.phoneGuidance?.canPublishSystemGuidance == true }
        liveActivityController = controller
    }

    @discardableResult
    public func handleDeepLinkURL(_ url: URL) -> Bool {
        guard url.scheme?.lowercased() == "traverse",
              url.host?.lowercased() == "ride" else {
            return false
        }
        let normalizedPath = url.path
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            .lowercased()
        guard normalizedPath == "hud" else {
            return false
        }
        if activeRide.isRideActive {
            switch currentRoute {
            case .rideHudActiveSunlight, .rideHudActiveNight, .rideHudGpsLostTunnel:
                break
            default:
                if activeRide.isGpsSignalLost {
                    navigate(to: .rideHudGpsLostTunnel)
                } else {
                    let preferNightHud = (preferredAtlasRoute == .mapHomeDark || resolvedThemeMode == .atlasDark)
                    navigate(to: preferNightHud ? .rideHudActiveNight : .rideHudActiveSunlight)
                }
            }
        } else {
            liveActivityController.reconcileOnLaunch(isRideActive: false)
            if currentRoute.flow != .onboarding {
                navigate(to: preferredAtlasRoute)
            }
        }
        return true
    }

    public func attachHealthKitWriteBack(_ port: any TraVerseHealthKitWriteBackPort) {
        healthKitWriteBackPort = port
        healthKitWriteBack.isEnabled = port.isWriteBackEnabled
    }

    public func setHealthKitWriteBackEnabled(_ enabled: Bool) async {
        healthKitWriteBack.errorMessage = nil
        healthKitWriteBack.statusMessage = nil

        guard enabled else {
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            if let port = healthKitWriteBackPort {
                _ = await port.setWriteBackEnabled(false)
            }
            healthKitWriteBack.isEnabled = false
            return
        }

        guard !healthKitWriteBack.isUpdatingAuthorization else { return }
        healthKitWriteBack.isUpdatingAuthorization = true
        defer { healthKitWriteBack.isUpdatingAuthorization = false }

        guard let port = healthKitWriteBackPort else {
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = false
            healthKitWriteBack.statusMessage = "Apple Health недоступен на этом устройстве — запись отключена."
            return
        }

        let result = await port.setWriteBackEnabled(true)
        switch result {
        case .enabled:
            userDefaults?.set(true, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = true
            healthKitWriteBack.statusMessage = "Запись живых GPS-заездов в Apple Health включена."
        case .disabled:
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = false
        case .revertedUnavailable:
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = false
            healthKitWriteBack.statusMessage = "Apple Health недоступен на этом устройстве — запись отключена."
        case .revertedDenied:
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = false
            healthKitWriteBack.statusMessage = "Доступ на запись в Apple Health не предоставлен — проверьте «Здоровье» → «Доступ» → TraVerse."
        case .revertedError:
            userDefaults?.set(false, forKey: Self.healthKitWriteBackEnabledDefaultsKey)
            healthKitWriteBack.isEnabled = false
            healthKitWriteBack.statusMessage = "Не удалось запросить доступ к Apple Health — запись отключена."
        }
    }

    public func setActiveQuestRoute(
        _ points: [RedactedGeoPoint],
        totalDistanceMeters: Double? = nil,
        questId: String? = nil,
        odinManeuvers: [NativeOdinManeuver]? = nil
    ) {
        activeRide.isRerouting = false
        activeQuestRoutePoints = points
        let resolvedManeuvers = odinManeuvers ?? onPlannedRouteManeuvers?() ?? []
        voiceGuidance.updatePlannedRoute(points, odinManeuvers: resolvedManeuvers)
        rebuildActiveElevationScrubber(for: points)
        if points.count >= 2 {
            let trimmedQuestId = questId?.trimmingCharacters(in: .whitespacesAndNewlines)
            if let trimmedQuestId, !trimmedQuestId.isEmpty {
                activeQuestId = trimmedQuestId
            } else {
                activeQuestId = TraVerseUuidV7Generator.generate()
            }
        } else {
            activeQuestId = nil
        }
        if let totalDistanceMeters, totalDistanceMeters.isFinite, totalDistanceMeters >= 0 {
            activeQuestTotalDistanceMeters = totalDistanceMeters
        } else {
            activeQuestTotalDistanceMeters = QuestRouteMetricsCalculator.remainingDistanceMeters(
                from: nil,
                along: points,
                fallbackTotalMeters: 0.0
            ) ?? 0.0
        }
        if activeRide.isRideActive {
            if let progress = voiceGuidance.currentRouteProgress(for: latestUserLocation) {
                applyRouteProgressToHud(progress)
            } else {
                updateRemainingQuestGoalDistance(currentLocation: latestUserLocation)
            }
        }
    }

    private func rebuildActiveElevationScrubber(for points: [RedactedGeoPoint]) {
        guard points.count >= 2 else {
            activeElevationScrubber = .empty
            return
        }
        if let resolver = onResolveElevationMeters {
            let built = ElevationProfileScrubber.build(routePoints: points, elevationResolver: resolver)
            if !built.isEmpty {
                activeElevationScrubber = built
                return
            }
        }
        if atlasMap.reliefElevationSamplesMeters.count >= 2 {
            let samples = atlasMap.reliefElevationSamplesMeters
            let interpolated: [Double?] = points.indices.map { idx in
                let frac = Double(idx) / Double(max(1, points.count - 1))
                let scaled = frac * Double(samples.count - 1)
                let lo = Int(floor(scaled))
                let hi = min(samples.count - 1, lo + 1)
                let t = scaled - Double(lo)
                return samples[lo] + (samples[hi] - samples[lo]) * t
            }
            activeElevationScrubber = ElevationProfileScrubber.build(
                routePoints: points,
                elevationSamplesMeters: interpolated
            )
        } else {
            activeElevationScrubber = .empty
        }
    }

    private func applyRouteProgressToHud(_ progress: RouteProgress) {
        let banner = RouteManeuverExtractor.formatHudBanner(
            progress: progress,
            questTitle: activeRideTitleForBanner ?? atlasMap.questTitleLight
        )
        activeRide.maneuverDistanceText = banner.distanceText
        activeRide.maneuverInstructionText = banner.instructionText
        activeRide.maneuverIcon = banner.icon
        activeRide.roundaboutExitCount = banner.roundaboutExitCount
        activeRide.thenManeuverText = banner.thenManeuverText
        activeRide.thenManeuverIcon = banner.thenManeuverIcon

        let offRoutePenalty = progress.crossTrackMeters > RideVoiceCueEngine.maxOnRouteCrossTrackMeters
            ? progress.crossTrackMeters
            : 0.0
        let remainingMeters = max(0.0, progress.remainingRouteMeters + offRoutePenalty)
        activeRide.toQuestGoalKmFormatted = String(format: "%.1f", remainingMeters / 1000.0)
        let totalMeters = max(activeQuestTotalDistanceMeters, progress.totalRouteMeters)
        if totalMeters > 1.0 {
            let covered = max(0.0, totalMeters - remainingMeters)
            activeRide.progressFraction = min(max(covered / totalMeters, 0.0), 1.0)
            applyLiveClimbFromElevationProfile(totalRouteMeters: totalMeters)
        }
    }

    private func updateRemainingQuestGoalDistance(currentLocation: RedactedGeoPoint?) {
        guard phoneGuidanceRideId == nil else { return }
        if activeQuestRoutePoints.count >= 2,
           let progress = voiceGuidance.currentRouteProgress(for: currentLocation) {
            applyRouteProgressToHud(progress)
            return
        }
        guard let remainingMeters = QuestRouteMetricsCalculator.remainingDistanceMeters(
            from: currentLocation,
            along: activeQuestRoutePoints,
            fallbackTotalMeters: activeQuestTotalDistanceMeters
        ) else {
            activeRide.toQuestGoalKmFormatted = "--"
            return
        }
        let remainingKm = max(0.0, remainingMeters) / 1000.0
        activeRide.toQuestGoalKmFormatted = String(format: "%.1f", remainingKm)
        if activeQuestTotalDistanceMeters > 1.0 {
            let covered = max(0.0, activeQuestTotalDistanceMeters - remainingMeters)
            activeRide.progressFraction = min(max(covered / activeQuestTotalDistanceMeters, 0.0), 1.0)
            applyLiveClimbFromElevationProfile(totalRouteMeters: activeQuestTotalDistanceMeters)
        }
    }

    private func applyLiveClimbFromElevationProfile(totalRouteMeters: Double) {
        let profile = atlasMap.reliefElevationSamplesMeters
        guard profile.count >= 2 else {
            activeRide.currentGradePercent = nil
            activeRide.climbRemainingMeters = nil
            return
        }
        let climb = Self.computeActiveClimb(
            elevationProfileMeters: profile,
            totalRouteMeters: totalRouteMeters,
            progressFraction: activeRide.progressFraction
        )
        activeRide.currentGradePercent = climb.gradePercent
        activeRide.climbRemainingMeters = climb.remainingMeters
    }

    public nonisolated static func computeActiveClimb(
        elevationProfileMeters: [Double],
        totalRouteMeters: Double,
        progressFraction: Double
    ) -> (gradePercent: Double?, remainingMeters: Int?) {
        let count = elevationProfileMeters.count
        guard count >= 2, totalRouteMeters.isFinite, totalRouteMeters >= 50.0 else {
            return (nil, nil)
        }
        let clampedProgress = min(max(progressFraction.isFinite ? progressFraction : 0.0, 0.0), 1.0)
        let segmentMeters = totalRouteMeters / Double(count - 1)
        guard segmentMeters > 1.0 else { return (nil, nil) }

        let startIndex = min(count - 2, max(0, Int((clampedProgress * Double(count - 1)).rounded(.down))))
        let windowSteps = max(1, Int((120.0 / segmentMeters).rounded(.up)))
        let windowEnd = min(count - 1, startIndex + windowSteps)
        let windowDist = Double(windowEnd - startIndex) * segmentMeters
        guard windowDist > 1.0 else { return (nil, nil) }

        let elevStart = elevationProfileMeters[startIndex]
        let elevEnd = elevationProfileMeters[windowEnd]
        guard elevStart.isFinite, elevEnd.isFinite else { return (nil, nil) }
        let gradePercent = ((elevEnd - elevStart) / windowDist) * 100.0
        guard gradePercent >= 3.0 else {
            return (nil, nil)
        }

        var climbEndIndex = windowEnd
        while climbEndIndex < count - 1 {
            let cur = elevationProfileMeters[climbEndIndex]
            let next = elevationProfileMeters[climbEndIndex + 1]
            guard cur.isFinite, next.isFinite else { break }
            let segGrade = ((next - cur) / segmentMeters) * 100.0
            if segGrade < 1.5 {
                break
            }
            climbEndIndex += 1
        }
        let remainingMeters = max(10, Int((Double(climbEndIndex - startIndex) * segmentMeters).rounded()))
        let roundedGrade = (gradePercent * 10.0).rounded() / 10.0
        return (roundedGrade, remainingMeters)
    }

    public func makeMapViewportContext(
        for style: TraVerseMapBackdropStyle,
        bottomInsetOverride: Double? = nil
    ) -> TraVerseMapViewportContext {
        let isLocationAuthorized = atlasMap.locationAuthorization == .authorizedWhenInUse
            || atlasMap.locationAuthorization == .authorizedAlways
        let effectivePrivacyZoneMasked: Bool = (style == .postRideCelebration)
            ? (atlasMap.privacyZoneMasked && postRide.activePrivacyZoneCount > 0)
            : atlasMap.privacyZoneMasked
        let protectedPostcard = style == .sharePostcard && effectivePrivacyZoneMasked && postRide.activePrivacyZoneCount > 0
        return TraVerseMapViewportContext(
            style: style,
            regionPackName: atlasMap.activePackName,
            unlockedPercent: atlasMap.unlockedPercent,
            unlockedHexCount: atlasMap.unlockedHexCount,
            isFogOverlayVisible: protectedPostcard || atlasMap.isFogOverlayVisible,
            isOffline: atlasMap.isOffline,
            isReliefMode: atlasMap.isReliefMode,
            privacyZoneMasked: effectivePrivacyZoneMasked,
            privacyRadiusMeters: privacyZone.radiusMeters,
            privacyRadiusFraction: privacyZone.normalizedRadius,
            isPrivacyZoneCenterLocked: privacyZone.isExistingZoneCenterLocked,
            isGpsSignalLost: activeRide.isGpsSignalLost,
            isLocationAuthorized: isLocationAuthorized,
            mapFogTokens: resolvedTheme.mapFog,
            isCyclewaysVisible: atlasMap.isCyclewaysLayerVisible,
            isContoursVisible: atlasMap.isContoursLayerVisible,
            isBuildings3DVisible: atlasMap.isBuildings3DLayerVisible,
            isRouteBuilderActive: atlasMap.isManualRouteBuilderActive,
            isRouteBuilderElevationExpanded: atlasMap.isRouteBuilderElevationExpanded,
            cameraTrackingMode: atlasMap.cameraTrackingMode,
            cameraBearingDeg: atlasMap.cameraBearingDeg,
            cameraPitchDeg: atlasMap.cameraPitchDeg,
            animateCamera: atlasMap.animateCamera,
            bottomInsetOverride: bottomInsetOverride
        )
    }

    public func navigate(to route: TraVerseScreenRoute) {
        navigate(to: route, recordHistory: true)
    }

    private func navigate(to route: TraVerseScreenRoute, recordHistory: Bool) {
        let previous = currentRoute
        let isSecondaryPush: Bool = {
            switch route {
            case .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle,
                 .paywallProOffer, .paywallProFreeComparison, .settingsBackupManualZip,
                 .importLocalBulkZip, .settingsPrivacyZoneEdit, .garageEditBike,
                 .postRideShareCard, .dataMilestoneShareCard, .atlasTimeLapse, .rideDetail:
                return true
            default:
                return false
            }
        }()

        if recordHistory && previous != route {
            if isSecondaryPush {
                if navigationHistory.last != previous {
                    navigationHistory.append(previous)
                }
            } else {
                navigationHistory.removeAll()
            }
        }

        let effectiveRoute: TraVerseScreenRoute = {
            guard themeModeOverride == nil, route == .mapHomeDefault || route == .mapHomeDark else {
                return route
            }
            switch themePreference {
            case .dark:
                return .mapHomeDark
            case .light:
                return .mapHomeDefault
            case .auto:
                if let systemColorScheme {
                    return systemColorScheme == .dark ? .mapHomeDark : .mapHomeDefault
                }
                return route
            }
        }()

        if !recordHistory && previous != effectiveRoute {
            if navigationStackPath.contains(effectiveRoute) {
                while let last = navigationStackPath.last, last != effectiveRoute {
                    navigationStackPath.removeLast()
                }
            } else if effectiveRoute == navigationRootRoute {
                navigationStackPath.removeAll()
            } else if !Self.isNativePushDetailRoute(effectiveRoute) {
                navigationRootRoute = effectiveRoute
                navigationStackPath.removeAll()
            } else if let idx = navigationStackPath.lastIndex(of: effectiveRoute) {
                navigationStackPath = Array(navigationStackPath.prefix(idx + 1))
            } else {
                navigationRootRoute = effectiveRoute
                navigationStackPath.removeAll()
            }
        } else if previous != effectiveRoute {
            if Self.isNativePushDetailRoute(effectiveRoute) && !Self.isNativePushDetailRoute(navigationRootRoute) && navigationRootRoute != .atlasTimeLapse {
                if navigationStackPath.last != effectiveRoute {
                    navigationStackPath.append(effectiveRoute)
                }
            } else {
                navigationRootRoute = effectiveRoute
                navigationStackPath.removeAll()
            }
        } else if navigationStackPath.isEmpty && navigationRootRoute != effectiveRoute {
            navigationRootRoute = effectiveRoute
        }

        if previous == .garageEditBike && effectiveRoute != .garageEditBike {
            clearGarageBikeEditDraft()
        }

        currentRoute = effectiveRoute
        handleSideEffectsForRoute(effectiveRoute, requestedRoute: route)
    }

    private func handleSideEffectsForRoute(_ effectiveRoute: TraVerseScreenRoute, requestedRoute: TraVerseScreenRoute? = nil) {
        let route = requestedRoute ?? effectiveRoute
        switch effectiveRoute {
        case .mapHomeDefault, .mapHomeDark:
            preferredAtlasRoute = effectiveRoute
            atlasMap.isOffline = false
            atlasMap.isReliefMode = false
            appGraph?.atlasMap.loadAtlas()
            requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        case .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            atlasMap.isOffline = (route == .mapHomeOffline)
            atlasMap.isReliefMode = (route == .mapReliefModeToggle)
            appGraph?.atlasMap.loadAtlas()
            requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        case .postRideShareCard:
            stopForegroundLocationTrackingIfIdle()
            preparePostcardExportPreview()
        case .settingsPrivacyZoneEdit:
            privacyZone.statusMessage = nil
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.setPrivacyZonePreviewCenter(privacyZone.selectedCenter)
            appGraph?.privacyZone.loadZones()
            refreshDatabaseSummary()
            requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
        case .garageBikeDetail:
            stopForegroundLocationTrackingIfIdle()
            bikeGarage.statusMessage = nil
            appGraph?.bikeGarage.loadGarage()
        case .garageEditBike:
            stopForegroundLocationTrackingIfIdle()
            bikeGarage.errorMessage = nil
        case .dataHub, .settingsHub, .settingsBackupManualZip:
            stopForegroundLocationTrackingIfIdle()
            refreshDatabaseSummary()
            if effectiveRoute == .dataHub {
                refreshTerritoryDashboard()
                refreshRideHistory()
            }
        case .rideDetail(let rideId):
            stopForegroundLocationTrackingIfIdle()
            loadRideDetail(rideId: rideId)
        case .atlasTimeLapse:
            stopForegroundLocationTrackingIfIdle()
        case .dataMilestoneShareCard:
            stopForegroundLocationTrackingIfIdle()
            milestoneShareStatusMessage = nil
            milestoneShareErrorMessage = nil
            refreshTerritoryDashboard()
            prepareMilestonePostcard()
        case .paywallProOffer, .paywallProFreeComparison:
            stopForegroundLocationTrackingIfIdle()
            appGraph?.paywall.load(isRideActive: activeRide.isRideActive)
            if billingPort != nil {
                Task { await loadPaywallState() }
            }
        default:
            if !Self.routeNeedsPassiveForegroundLocation(route) {
                stopForegroundLocationTrackingIfIdle()
            }
        }
    }

    public func recenterMap() {
        recenterRequestID &+= 1
        if currentRoute.flow != .onboarding, let session = appGraph?.locationSession {
            atlasMap.locationAuthorization = session.authorizationStatus
            switch session.authorizationStatus {
            case .notDetermined:
                atlasMap.errorMessage = nil
                atlasMap.locationStatusNotice = "Запрашиваем доступ к геопозиции…"
                requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
            case .denied, .restricted:
                atlasMap.locationStatusNotice = nil
                atlasMap.errorMessage = "Доступ к GPS отключён — откройте Настройки, чтобы увидеть вашу позицию."
            case .authorizedWhenInUse, .authorizedAlways:
                atlasMap.errorMessage = nil
                requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
                atlasMap.locationStatusNotice = latestUserLocation == nil ? "Определяем вашу геопозицию…" : nil
            }
        }
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestRecenter()
        refreshTerritoryCellsOnly()
    }

    public func reloadTerritoryCells() {
        refreshTerritoryCellsOnly()
    }

    public func refreshTerritory() {
        recenterMap()
    }

    private func refreshTerritoryCellsOnly() {
        appGraph?.atlasMap.refreshTerritory()
        if refreshMapCells != nil || onRefreshTerritoryStats != nil {
            Task { await reloadMapCells() }
        }
    }

    public func updateUnlockedTerritoryStats(unlockedHexCount: Int, totalHexCount: Int? = nil) {
        if let totalHexCount, totalHexCount > 0 {
            activeRegionPackTotalHexCount = totalHexCount
        }
        let clampedUnlocked = max(0, unlockedHexCount)
        atlasMap.unlockedHexCount = clampedUnlocked
        if let knownTotal = activeRegionPackTotalHexCount, knownTotal > 0 {
            let exactPct = min(100.0, (Double(clampedUnlocked) / Double(knownTotal)) * 100.0)
            atlasMap.unlockedPercentTenths = (exactPct * 10.0).rounded() / 10.0
            atlasMap.unlockedPercent = min(100, Int(exactPct.rounded()))
        } else if clampedUnlocked == 0 {
            atlasMap.unlockedPercentTenths = 0.0
            atlasMap.unlockedPercent = 0
        }
    }

    private func reloadMapCells() async {
        if let refreshMapCells {
            do {
                try await refreshMapCells()
                if let liveMap = mapViewportProvider as? LiveMapLibreViewportProvider {
                    updateUnlockedTerritoryStats(unlockedHexCount: liveMap.cells.count)
                }
            } catch {
                atlasMap.errorMessage = "Не удалось обновить открытые гексы на карте."
            }
        }
        if let onRefreshTerritoryStats {
            await onRefreshTerritoryStats()
        }
        if postRide.completedRideId != nil {
            let refreshedPct = atlasMap.unlockedPercentTenths > 0
                ? atlasMap.unlockedPercentTenths
                : Double(atlasMap.unlockedPercent)
            postRide.cityPercentAfterTenths = max(postRide.cityPercentBeforeTenths, refreshedPct)
            postRide.districtSummaryTitle = "\(atlasMap.locationTitle) · Открыто \(atlasMap.formattedUnlockedPercentRu)"
        }
        if let onRefreshDatabaseSummary {
            await onRefreshDatabaseSummary()
        }
    }

    public func refreshDatabaseSummary() {
        guard let onRefreshDatabaseSummary else { return }
        Task { @MainActor in
            await onRefreshDatabaseSummary()
        }
    }

    public func applyDatabaseSummary(_ summary: AtlasDatabaseSummary) {
        let sizeText = Self.formatDatabaseSize(summary.databaseSizeBytes)
        manualBackup.rideCount = summary.rideCount
        manualBackup.unlockedHexCount = summary.unlockedHexCount
        manualBackup.bikeCount = summary.bikeCount
        manualBackup.activePrivacyZoneCount = summary.activePrivacyZoneCount
        manualBackup.mainSqliteRidesSummary = "\(summary.rideCount) RIDE · \(sizeText)"
        manualBackup.unlockedHexSummary = "\(Self.formatGroupedInt(summary.unlockedHexCount)) \(Self.russianHexWordUpper(summary.unlockedHexCount))"
        manualBackup.garageAndPrivacySummary = "\(summary.bikeCount) BIKE · \(Self.formatZoneCountUpper(summary.activePrivacyZoneCount))"
        atlasMap.privacyZoneMasked = summary.activePrivacyZoneCount > 0
        privacyZone.activeZoneCount = summary.activePrivacyZoneCount
        postRide.activePrivacyZoneCount = summary.activePrivacyZoneCount
    }

    public func applyQuestMetrics(
        _ metrics: QuestRouteMetrics,
        originNotice: String? = nil,
        isUsingUserLocation: Bool? = nil,
        isOutsideInstalledPackBounds: Bool? = nil
    ) {
        atlasMap.isRoutingInProgress = false
        atlasMap.questEstimatedMinutes = metrics.estimatedMinutes
        activeQuestTotalDistanceMeters = metrics.distanceMeters
        if let originNotice {
            atlasMap.questOriginNotice = originNotice
        }
        if let isUsingUserLocation {
            atlasMap.isQuestUsingUserLocation = isUsingUserLocation
        }
        if let isOutsideInstalledPackBounds {
            atlasMap.isUserOutsideInstalledPackBounds = isOutsideInstalledPackBounds
        }
        let distText = String(format: "%.1f", metrics.distanceKm)
        let hexLabel = Self.russianHexWordUpper(metrics.newHexCount)
        let primaryMeta = "\(distText) КМ · +\(metrics.newHexCount) \(hexLabel) H3"
        let secondaryMeta = "VALHALLA · \(metrics.profile.upperTag)"

        if metrics.distanceMeters > 0 {
            atlasMap.questEyebrowLight = "ВЕЛОКВЕСТ · \(metrics.estimatedMinutes) МИН · ОФЛАЙН ОК"
            atlasMap.questEyebrowDark = "ВЕЧЕРНИЙ · \(metrics.estimatedMinutes) МИН · ОФЛАЙН"
        } else {
            atlasMap.questEyebrowLight = "ВЕЛОКВЕСТ · ОФЛАЙН"
            atlasMap.questEyebrowDark = "ВЕЧЕРНИЙ ВЫЕЗД · ОФЛАЙН"
        }
        atlasMap.questTitleLight = metrics.questTitle
        atlasMap.questSubtitleLight = metrics.questSubtitle
        atlasMap.questPrimaryMetaLight = primaryMeta
        atlasMap.questSecondaryMetaLight = secondaryMeta

        atlasMap.questTitleDark = metrics.questTitle
        atlasMap.questSubtitleDark = metrics.questSubtitle
        atlasMap.questPrimaryMetaDark = primaryMeta
        atlasMap.questSecondaryMetaDark = secondaryMeta

        if metrics.hasDemData {
            let gainInt = Int(metrics.elevationGainMeters.rounded())
            atlasMap.reliefElevationGainText = "+\(gainInt) М"
            atlasMap.reliefMaxGradeText = String(format: "МАКС %.1f%%", metrics.maxGradePercent)
            if let peak = metrics.peakElevationMeters {
                atlasMap.reliefPeakLabel = "\(Int(peak.rounded())) М · ПИК"
            } else {
                atlasMap.reliefPeakLabel = "—"
            }
            atlasMap.reliefSurfaceText = "+\(gainInt) М · DEM \(metrics.profile.upperTag)"
            atlasMap.reliefElevationSamplesMeters = metrics.elevationProfileMeters
        } else {
            atlasMap.reliefElevationGainText = "0 М"
            atlasMap.reliefMaxGradeText = "МАКС 0.0%"
            atlasMap.reliefPeakLabel = "НЕТ DEM"
            atlasMap.reliefSurfaceText = "НЕТ ДАННЫХ РЕЛЬЕФА"
            atlasMap.reliefElevationSamplesMeters = []
        }
    }

    public func regenerateQuest() {
        guard let onRegenerateQuest else { return }
        if atlasMap.isManualRouteBuilderActive || !atlasMap.manualSelectedHexes.isEmpty {
            clearManualRoute(restoreAutoQuest: false)
            atlasMap.isManualRouteBuilderActive = false
        }
        atlasMap.errorMessage = nil
        atlasMap.isRoutingInProgress = true
        Task { @MainActor in
            await onRegenerateQuest()
        }
    }

    public func toggleManualRouteBuilder() {
        setManualRouteBuilderActive(!atlasMap.isManualRouteBuilderActive)
    }

    public func setManualRouteBuilderActive(_ active: Bool) {
        if active {
            atlasMap.isManualRouteBuilderActive = true
            atlasMap.manualRouteToastMessage = nil
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteProfileTag = "VALHALLA · \(bikeGarage.valhallaProfile.upperTag)"
            atlasMap.errorMessage = nil
        } else {
            atlasMap.isManualRouteBuilderActive = false
            clearExactRoute(restoreAutoQuest: false)
            clearManualRoute(restoreAutoQuest: true)
        }
    }

    // MARK: - TraVerse 2.0 Exact 1..8 Waypoints, Valhalla RoutingPreferences & Smart Fog Loops

    public func setRoadPreference(_ roadPreference: TraVerseRoadPreference) {
        guard atlasMap.routingPreferences.roadPreference != roadPreference else { return }
        atlasMap.routingPreferences.roadPreference = roadPreference
        persistRoutingPreferences()
        recomputeActiveRouteForPreferencesChange()
    }

    public func setRouteOptimization(_ optimization: TraVerseRouteOptimization) {
        guard atlasMap.routingPreferences.optimization != optimization else { return }
        atlasMap.routingPreferences.optimization = optimization
        persistRoutingPreferences()
        recomputeActiveRouteForPreferencesChange()
    }

    private func persistRoutingPreferences() {
        if let data = try? JSONEncoder().encode(atlasMap.routingPreferences) {
            userDefaults?.set(data, forKey: Self.routingPreferencesDefaultsKey)
        }
    }

    private func recomputeActiveRouteForPreferencesChange() {
        if !atlasMap.exactWaypoints.isEmpty {
            launchExactRouteComputation(
                waypoints: atlasMap.exactWaypoints,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        } else if atlasMap.smartLoopSectorTitle != nil {
            generateSmartFogLoop(preset: atlasMap.smartLoopPreset, variantIndex: atlasMap.smartLoopVariantIndex)
        }
    }

    public func handleExactRouteMapTap(
        at coordinate: RedactedGeoPoint,
        hitRadiusMeters: Double = ExactWaypointRouteBuilder.defaultHitRadiusMeters
    ) {
        guard atlasMap.isManualRouteBuilderActive else { return }
        let bbox = onActivePackBBox?() ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.packBBox
        let previous = atlasMap.exactWaypoints
        let outcome = ExactWaypointRouteBuilder.tapMap(
            tap: coordinate,
            current: previous,
            activePackBBox: bbox,
            hitRadiusMeters: hitRadiusMeters
        )
        switch outcome {
        case .updated(let updated):
            exactWaypointUndoStack.push(previous)
            atlasMap.exactWaypoints = updated
            atlasMap.canUndoExactWaypoint = exactWaypointUndoStack.canUndo
            atlasMap.manualRouteToastMessage = nil
            atlasMap.manualRouteToastIsError = false
            atlasMap.smartLoopSectorTitle = nil
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateExactWaypoints(updated)
            TvHaptics.trigger(.lightImpact)
            if updated.isEmpty {
                cancelManualRouteComputation(clearMapRoute: true)
            } else {
                launchExactRouteComputation(
                    waypoints: updated,
                    returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                    debounceNanoseconds: 0
                )
            }
        case .limitReached(let maxWaypoints):
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Максимум \(maxWaypoints) точек на маршруте"
        case .outsideRegionPack:
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Точка вне границ загруженной карты"
        case .invalidCoordinate:
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось определить точку на карте"
        }
    }

    public func moveExactWaypoint(id: String, to coordinate: RedactedGeoPoint, isEnded: Bool) {
        guard atlasMap.isManualRouteBuilderActive else { return }
        let bbox = onActivePackBBox?() ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.packBBox
        let outcome = ExactWaypointRouteBuilder.moveWaypoint(
            id: id,
            to: coordinate,
            current: atlasMap.exactWaypoints,
            activePackBBox: bbox
        )
        guard case .updated(let updated) = outcome else { return }
        atlasMap.exactWaypoints = updated
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateExactWaypoints(updated)
        launchExactRouteComputation(
            waypoints: updated,
            returnToOrigin: atlasMap.manualRouteReturnToOrigin,
            debounceNanoseconds: isEnded ? 0 : 120_000_000
        )
    }

    public func removeExactWaypoint(id: String) {
        let previous = atlasMap.exactWaypoints
        let updated = ExactWaypointRouteBuilder.removeWaypoint(id: id, current: previous)
        guard updated.count != previous.count else { return }
        exactWaypointUndoStack.push(previous)
        atlasMap.exactWaypoints = updated
        atlasMap.canUndoExactWaypoint = exactWaypointUndoStack.canUndo
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateExactWaypoints(updated)
        if updated.isEmpty {
            cancelManualRouteComputation(clearMapRoute: true)
        } else {
            launchExactRouteComputation(
                waypoints: updated,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        }
    }

    public func undoExactWaypoint() {
        guard let restored = exactWaypointUndoStack.pop() else { return }
        atlasMap.exactWaypoints = restored
        atlasMap.canUndoExactWaypoint = exactWaypointUndoStack.canUndo
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateExactWaypoints(restored)
        if restored.isEmpty {
            cancelManualRouteComputation(clearMapRoute: true)
        } else {
            launchExactRouteComputation(
                waypoints: restored,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        }
    }

    public func toggleExactRouteLoop() {
        atlasMap.manualRouteReturnToOrigin.toggle()
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        if !atlasMap.exactWaypoints.isEmpty {
            launchExactRouteComputation(
                waypoints: atlasMap.exactWaypoints,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        } else if !atlasMap.manualSelectedHexes.isEmpty {
            launchManualRouteComputation(
                selected: atlasMap.manualSelectedHexes,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin
            )
        }
    }

    public func clearExactRoute(restoreAutoQuest: Bool = false) {
        exactRouteDebounceTask?.cancel()
        exactRouteDebounceTask = nil
        smartLoopTask?.cancel()
        smartLoopTask = nil
        cancelManualRouteComputation(clearMapRoute: !restoreAutoQuest)
        exactWaypointUndoStack.clear()
        atlasMap.exactWaypoints = []
        atlasMap.canUndoExactWaypoint = false
        atlasMap.manualRouteReturnToOrigin = false
        atlasMap.smartLoopSectorTitle = nil
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        scrubElevationProfile(fraction: nil)
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateExactWaypoints([])
        if restoreAutoQuest, let onRestoreAutoQuest {
            Task { @MainActor in
                await onRestoreAutoQuest()
            }
        }
    }

    public func selectSmartLoopPreset(_ preset: LoopDistancePreset) {
        atlasMap.smartLoopPreset = preset
        generateSmartFogLoop(preset: preset, variantIndex: atlasMap.smartLoopVariantIndex)
    }

    public func setSmartLoopStrategy(_ strategy: FogLoopStrategy) {
        guard atlasMap.smartLoopStrategy != strategy else { return }
        atlasMap.smartLoopStrategy = strategy
        generateSmartFogLoop(preset: atlasMap.smartLoopPreset, variantIndex: atlasMap.smartLoopVariantIndex)
    }

    public func cycleSmartLoopSector() {
        let nextVariant = atlasMap.smartLoopVariantIndex + 1
        atlasMap.smartLoopVariantIndex = nextVariant
        generateSmartFogLoop(preset: atlasMap.smartLoopPreset, variantIndex: nextVariant)
    }

    func previewAtlasRoute(_ input: AtlasRouteInput) async -> AtlasPreviewResult {
        guard let compute = onPreviewAtlasRoute else { return .unavailable("Планировщик недоступен.") }
        if let quotaStore {
            let decision = quotaStore.canGenerateQuest(
                accessState: effectiveHasProAccess ? .proActive : .free,
                targetRegionPackId: regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId
            )
            guard case .allowed = decision else {
                return .unavailable("Проверьте домашний регион и лимит квестов.")
            }
        }
        let job = Task.detached(priority: .userInitiated) { compute(input) }
        let result = await withTaskCancellationHandler(operation: { await job.value }, onCancel: { job.cancel() })
        guard !Task.isCancelled else { return .unavailable("Расчёт отменён.") }
        if case .preview(let options) = result, options.first?.stillCurrent() != true {
            return .unavailable("Данные изменились. Постройте маршрут заново.")
        }
        if case .preview(let options) = result, options.first?.gaps.isEmpty == true, !effectiveHasProAccess {
            _ = try? quotaStore?.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: true)
        }
        return result
    }

    @Published private(set) var hasAtlasPreview = false
    @Published private(set) var atlasPreviewSelection: UInt64 = 0

    func showAtlasPreview(_ option: AtlasPreviewOption?) {
        hasAtlasPreview = option != nil
        if option != nil { atlasPreviewSelection &+= 1 }
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updatePlannerPreview(
            option?.route.points ?? [], markers: option?.forecastMarkers ?? [],
            loop: option?.waypoints.first == option?.waypoints.last
        )
    }

    func restoreAtlasRoute() {
        hasAtlasPreview = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updatePlannerPreview(nil)
    }

    func startAtlasRoute(_ option: AtlasPreviewOption, input: AtlasRouteInput) -> Bool {
        guard option.gaps.isEmpty, option.stillCurrent(), let admission = option.guidance else { return false }
        let started = startVerifiedPhoneRide(admission, title: "Квест в туман")
        if started { restoreAtlasRoute() }
        return started
    }

    func startUnplannedRide() {
        onClearAtlasRoute?()
        setActiveQuestRoute([], odinManeuvers: [])
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute([])
        startQuestRide(questTitle: "Свободный заезд")
    }

    public func generateSmartFogLoop(
        preset: LoopDistancePreset? = nil,
        variantIndex: Int? = nil
    ) {
        let resolvedPreset = preset ?? atlasMap.smartLoopPreset
        let resolvedVariant = variantIndex ?? atlasMap.smartLoopVariantIndex
        atlasMap.smartLoopPreset = resolvedPreset
        atlasMap.smartLoopVariantIndex = resolvedVariant
        let strategy = atlasMap.smartLoopStrategy

        // B3: Enforce IosKeychainQuotaStore Free monthly Smart Quest quota & Paywall presentation.
        if let quotaStore {
            let targetPackId = regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId
            let accessState: BillingAccessState = effectiveHasProAccess ? .proActive : .free
            let decision = quotaStore.canGenerateQuest(
                accessState: accessState,
                targetRegionPackId: targetPackId,
                isOnboardingFirstQuest: false
            )
            switch decision {
            case .allowed:
                break
            case .deniedMonthlyLimitExceeded:
                atlasMap.isRoutingInProgress = false
                atlasMap.manualRouteToastIsError = true
                atlasMap.manualRouteToastMessage = "Бесплатный лимит умных петель (3/мес) исчерпан — откройте Pro"
                navigate(to: .paywallProOffer)
                return
            case .deniedOutsideHomePack:
                atlasMap.isRoutingInProgress = false
                atlasMap.manualRouteToastIsError = true
                atlasMap.manualRouteToastMessage = "Умные петли вне домашнего города доступны в Pro"
                navigate(to: .paywallProOffer)
                return
            }
        }

        manualRouteGeneration &+= 1
        let generation = manualRouteGeneration
        smartLoopTask?.cancel()
        exactRouteDebounceTask?.cancel()
        manualRouteTask?.cancel()
        atlasMap.isRoutingInProgress = true
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false

        guard let computeLoop = onComputeSmartFogLoop else {
            atlasMap.isRoutingInProgress = false
            return
        }
        let activeProfile = bikeGarage.valhallaProfile
        let prefs = atlasMap.routingPreferences

        smartLoopTask = Task { @MainActor [weak self] in
            let result = await computeLoop(resolvedPreset, strategy, resolvedVariant, activeProfile, prefs)
            guard !Task.isCancelled, let self, self.manualRouteGeneration == generation else { return }
            self.atlasMap.isRoutingInProgress = false
            guard let result, result.routePoints.count >= 2 else {
                self.atlasMap.manualRouteToastIsError = true
                self.atlasMap.manualRouteToastMessage = "Не удалось подобрать петлю — попробуйте другой сектор"
                return
            }
            if let quotaStore = self.quotaStore, !self.effectiveHasProAccess {
                _ = try? quotaStore.recordQuestGenerationResult(isOnboardingFirstQuest: false, succeeded: true)
            }
            let loopPins: [PlannedWaypoint] = Array(result.candidate.waypoints.dropLast()).prefix(ExactWaypointRouteBuilder.maxWaypoints).map {
                PlannedWaypoint(coordinate: $0)
            }
            self.manualRoutePoints = result.routePoints
            self.atlasMap.exactWaypoints = loopPins
            self.atlasMap.manualRouteReturnToOrigin = true
            self.atlasMap.manualRouteHasComputedRoute = true
            self.atlasMap.manualRouteDistanceKm = result.metrics.distanceKm
            self.atlasMap.manualRouteEstimatedMinutes = result.metrics.estimatedMinutes
            self.atlasMap.manualRouteNewHexCount = result.metrics.newHexCount
            self.atlasMap.manualRouteElevationGainMeters = result.metrics.elevationGainMeters
            self.atlasMap.manualRouteHasDemData = result.metrics.hasDemData
            self.atlasMap.manualRouteTitle = result.candidate.sectorTitleRu
            self.atlasMap.smartLoopSectorTitle = result.candidate.sectorTitleRu
            self.applyQuestMetrics(result.metrics)
            self.setActiveQuestRoute(result.routePoints, totalDistanceMeters: result.metrics.distanceMeters)
            let liveMap = self.mapViewportProvider as? LiveMapLibreViewportProvider
            liveMap?.updateExactWaypoints(self.atlasMap.isManualRouteBuilderActive ? loopPins : [])
            liveMap?.updateRoute(result.routePoints)
        }
    }

    private func launchExactRouteComputation(
        waypoints: [PlannedWaypoint],
        returnToOrigin: Bool,
        debounceNanoseconds: UInt64
    ) {
        let bbox = onActivePackBBox?() ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.packBBox
        let valhallaWaypoints = ExactWaypointRouteBuilder.buildValhallaWaypoints(
            waypoints: waypoints,
            riderOrigin: latestUserLocation,
            activePackBBox: bbox,
            returnToOrigin: returnToOrigin
        )
        guard valhallaWaypoints.count >= 2 else {
            cancelManualRouteComputation(clearMapRoute: true)
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Поставьте ещё точку на карте"
            return
        }

        manualRouteGeneration &+= 1
        let generation = manualRouteGeneration
        exactRouteDebounceTask?.cancel()
        manualRouteTask?.cancel()
        atlasMap.isRoutingInProgress = true
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        let activeProfile = bikeGarage.valhallaProfile
        let prefs = atlasMap.routingPreferences
        let originSnapshot = latestUserLocation

        exactRouteDebounceTask = Task { @MainActor [weak self] in
            if debounceNanoseconds > 0 {
                try? await Task.sleep(nanoseconds: debounceNanoseconds)
            }
            guard !Task.isCancelled, let self, self.manualRouteGeneration == generation else { return }

            let computed: ExactWaypointComputedRoute?
            if let exactHandler = self.onComputeExactWaypointRoute {
                computed = await exactHandler(waypoints, originSnapshot, returnToOrigin, activeProfile, prefs)
            } else if let legacyHandler = self.onComputeManualRoute {
                let legacyHexes = waypoints.enumerated().map { idx, pin in
                    ManualSelectedRouteHex(hexId: UInt64(idx + 1), center: pin.coordinate, isUnexplored: true)
                }
                if let res = await legacyHandler(valhallaWaypoints, legacyHexes, returnToOrigin, activeProfile) {
                    computed = ExactWaypointComputedRoute(routePoints: res.routePoints, metrics: res.metrics, preferences: prefs)
                } else {
                    computed = nil
                }
            } else {
                computed = nil
            }

            guard !Task.isCancelled, self.manualRouteGeneration == generation else { return }
            self.atlasMap.isRoutingInProgress = false
            guard let computed, computed.routePoints.count >= 2 else {
                self.manualRoutePoints = []
                self.atlasMap.manualRouteHasComputedRoute = false
                self.atlasMap.manualRouteToastIsError = true
                self.atlasMap.manualRouteToastMessage = "Не удалось проложить веломаршрут между этими точками"
                (self.mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute([])
                return
            }

            self.manualRoutePoints = computed.routePoints
            self.atlasMap.manualRouteHasComputedRoute = true
            self.atlasMap.manualRouteDistanceKm = computed.metrics.distanceKm
            self.atlasMap.manualRouteEstimatedMinutes = computed.metrics.estimatedMinutes
            self.atlasMap.manualRouteNewHexCount = computed.metrics.newHexCount
            self.atlasMap.manualRouteElevationGainMeters = computed.metrics.elevationGainMeters
            self.atlasMap.manualRouteHasDemData = computed.metrics.hasDemData
            self.atlasMap.manualRouteTitle = computed.metrics.questTitle
            self.atlasMap.reliefElevationSamplesMeters = computed.metrics.elevationProfileMeters
            if computed.metrics.hasDemData {
                let gainInt = Int(computed.metrics.elevationGainMeters.rounded())
                self.atlasMap.reliefElevationGainText = "+\(gainInt) м"
                let sampleMax = computed.metrics.elevationProfileMeters.filter(\.isFinite).max()
                let resolvedPeak = [computed.metrics.peakElevationMeters, sampleMax].compactMap { $0 }.max()
                if let peak = resolvedPeak {
                    self.atlasMap.reliefPeakLabel = "\(Int(peak.rounded())) м"
                }
            }
            self.setActiveQuestRoute(computed.routePoints, totalDistanceMeters: computed.metrics.distanceMeters)
            (self.mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute(computed.routePoints)
            if let activeScrub = self.atlasMap.elevationScrubFraction {
                self.scrubElevationProfile(fraction: activeScrub)
            }
        }
    }

    @discardableResult
    public func exportExactRouteGpx() async -> URL? {
        let points = !manualRoutePoints.isEmpty ? manualRoutePoints : activeQuestRoutePoints
        guard points.count >= 2 else {
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Сначала постройте маршрут для экспорта в GPX"
            return nil
        }
        do {
            let xml = try ExactWaypointRouteBuilder.serializePlannedRouteGpx(
                routeName: atlasMap.manualRouteTitle,
                routePoints: points,
                waypoints: atlasMap.exactWaypoints,
                metadataDescription: "TraVerse · \(atlasMap.manualRouteTitle)",
                elevationProvider: onResolveElevationMeters
            )
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent("traverse-route.gpx")
            try Data(xml.utf8).write(to: url, options: .atomic)
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Маршрут готов к отправке в GPX"
            return url
        } catch {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось сохранить GPX"
            return nil
        }
    }

    // MARK: - Elevation Profile Scrubbing (0ms Direct Map Marker Tracking)

    public func scrubElevationProfile(fraction: Double?) {
        guard let fraction, fraction.isFinite else {
            atlasMap.elevationScrubFraction = nil
            atlasMap.elevationScrubMeters = nil
            atlasMap.elevationScrubDistanceKm = nil
            atlasMap.elevationScrubGradePercent = nil
            lastElevationScrubWasSteep = false
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateElevationScrubCoordinate(nil)
            return
        }
        let clamped = min(max(fraction, 0.0), 1.0)
        atlasMap.elevationScrubFraction = clamped
        let routePts = !manualRoutePoints.isEmpty ? manualRoutePoints : activeQuestRoutePoints
        if activeElevationScrubber.isEmpty && routePts.count >= 2 {
            rebuildActiveElevationScrubber(for: routePts)
        }
        // B5: O(log N) ElevationProfileScrubber lookup along real polyline -> isolated "elevation-scrub-cursor" (<0.3ms, 0 fog rebuilds).
        if let sample = activeElevationScrubber.sampleAt(fraction: clamped) {
            atlasMap.elevationScrubDistanceKm = sample.distanceKm
            atlasMap.elevationScrubMeters = sample.elevationMeters
            atlasMap.elevationScrubGradePercent = sample.gradePercent
            let isSteep = abs(sample.gradePercent) >= 6.0
            if isSteep && !lastElevationScrubWasSteep {
                TvHaptics.trigger(.selection)
            }
            lastElevationScrubWasSteep = isSteep
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateElevationScrubCoordinate(sample.coordinate)
            return
        }

        let samples = atlasMap.reliefElevationSamplesMeters
        let totalKm = atlasMap.manualRouteHasComputedRoute
            ? atlasMap.manualRouteDistanceKm
            : (activeQuestTotalDistanceMeters / 1_000.0)
        atlasMap.elevationScrubDistanceKm = totalKm * clamped
        if samples.count >= 2 {
            let scaled = clamped * Double(samples.count - 1)
            let lo = Int(floor(scaled))
            let hi = min(samples.count - 1, lo + 1)
            let t = scaled - Double(lo)
            atlasMap.elevationScrubMeters = samples[lo] + (samples[hi] - samples[lo]) * t
            let segMeters = max(10.0, (totalKm * 1_000.0) / Double(samples.count - 1))
            let grade = ((samples[hi] - samples[lo]) / segMeters) * 100.0
            atlasMap.elevationScrubGradePercent = grade
        }
        if routePts.count >= 2 {
            let idx = min(routePts.count - 1, max(0, Int((clamped * Double(routePts.count - 1)).rounded())))
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateElevationScrubCoordinate(routePts[idx])
        }
    }

    // MARK: - Map Layers Sheet Toggles & Dynamic Sheet Bottom Inset

    public func setFogOverlayVisible(_ visible: Bool) {
        atlasMap.isFogOverlayVisible = visible
    }

    public func setCyclewaysLayerVisible(_ visible: Bool) {
        atlasMap.isCyclewaysLayerVisible = visible
    }

    public func setContoursLayerVisible(_ visible: Bool) {
        // B8: Contours are no longer coupled to dead isReliefMode pitch override.
        atlasMap.isContoursLayerVisible = visible
    }

    public func setBuildings3DLayerVisible(_ visible: Bool) {
        // B8: Independent 3D buildings layer toggle.
        atlasMap.isBuildings3DLayerVisible = visible
    }

    public func setReliefModeEnabled(_ enabled: Bool) {
        #if DEBUG
        if enabled && !atlasMap.isReliefMode { DemTiming.mark("relief-on") }
        #endif
        atlasMap.isReliefMode = enabled
        atlasMap.isContoursLayerVisible = enabled
    }

    public func toggleMap3DPitch() {
        let snap = cameraTrackingEngine.toggle3DPitch(
            nowMs: voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
        if snap.cameraPitchDeg > 0.0 {
            atlasMap.isBuildings3DLayerVisible = true
        }
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestCameraTrackingSync()
    }

    // MARK: - v2.1.0 Offline Search, Saved Routes, GPX-to-Navigate & Bike Switcher

    public func setOfflineSearchActive(_ active: Bool) {
        isOfflineSearchActive = active
    }

    public func ensureOfflineGazetteerLoaded() {
        guard let loader = onEnsureGazetteerReady else { return }
        gazetteerLoadGeneration &+= 1
        let expectedGeneration = gazetteerLoadGeneration
        Task { @MainActor [weak self] in
            let ready = await loader()
            guard let self, self.gazetteerLoadGeneration == expectedGeneration else { return }
            self.handleGazetteerWarmupCompleted(isReady: ready)
        }
    }

    public func handleGazetteerWarmupCompleted(isReady: Bool) {
        atlasMap.isGazetteerReady = isReady
        guard isReady, isOfflineSearchActive else { return }
        let trimmed = atlasMap.offlineSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        guard let searcher = onSearchOfflineGazetteer else {
            atlasMap.offlineSearchResults = []
            return
        }
        let cameraCenter = latestUserLocation ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.center
        isReplayingOfflineSearchAfterWarmup = true
        defer { isReplayingOfflineSearchAfterWarmup = false }
        atlasMap.offlineSearchResults = searcher(trimmed, cameraCenter)
    }

    public func performOfflineSearch(query: String) {
        atlasMap.offlineSearchQuery = query
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            isOfflineSearchActive = false
            atlasMap.offlineSearchResults = []
            return
        }
        isOfflineSearchActive = true
        let cameraCenter = latestUserLocation ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.center
        if let searcher = onSearchOfflineGazetteer {
            atlasMap.offlineSearchResults = searcher(trimmed, cameraCenter)
        } else {
            atlasMap.offlineSearchResults = []
        }
    }

    public func flyToSearchResult(_ result: GazetteerSearchResult) {
        let zoom: Double = {
            switch result.entry.kind {
            case .placeCity: return 11.8
            case .placeDistrict: return 13.5
            case .park, .water: return 14.5
            case .street: return 15.6
            }
        }()
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestFlyTo(
            coordinate: result.entry.coordinate,
            zoom: zoom
        )
    }

    public func addSearchResultAsWaypoint(_ result: GazetteerSearchResult) {
        if !atlasMap.isManualRouteBuilderActive {
            setManualRouteBuilderActive(true)
        }
        handleExactRouteMapTap(at: result.entry.coordinate)
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestFlyTo(
            coordinate: result.entry.coordinate,
            zoom: 14.8
        )
    }

    public func selectActiveSheetTab(_ tab: AtlasExpandedSheetTab) {
        atlasMap.activeSheetTab = tab
        if tab == .savedRoutes {
            refreshSavedRoutes()
        }
    }

    public func refreshSavedRoutes() {
        let packId = regionPackManager.activePackId
        if let loader = onListSavedRoutes, let loaded = try? loader(packId) {
            atlasMap.savedRoutes = loaded
        }
    }

    internal static func normalizedNavigationWaypoints(
        _ rawWaypoints: [RedactedGeoPoint],
        routePoints: [RedactedGeoPoint],
        isLoop: Bool
    ) -> [RedactedGeoPoint] {
        var base = !rawWaypoints.isEmpty
            ? rawWaypoints
            : (routePoints.count >= 2 ? [routePoints[0], routePoints[routePoints.count - 1]] : routePoints)
        guard isLoop, base.count >= 2, let first = base.first, let last = base.last else {
            return base
        }
        let closingDistance = LiveLocationFixFilter.haversineMeters(
            lat1: first.latDeg,
            lon1: first.lonDeg,
            lat2: last.latDeg,
            lon2: last.lonDeg
        )
        if closingDistance > 15.0 {
            base.append(first)
        }
        return base
    }

    @discardableResult
    public func saveCurrentRouteToLibrary(customTitle: String? = nil) -> Bool {
        let points = !manualRoutePoints.isEmpty ? manualRoutePoints : activeQuestRoutePoints
        guard points.count >= 2 else {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Сначала постройте маршрут"
            return false
        }
        let packId = regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId
        let rawTitle = (customTitle?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false)
            ? customTitle!.trimmingCharacters(in: .whitespacesAndNewlines)
            : (atlasMap.smartLoopSectorTitle ?? atlasMap.manualRouteTitle)
        let title = rawTitle.isEmpty ? "Мой маршрут" : rawTitle
        let isLoop = atlasMap.manualRouteReturnToOrigin || atlasMap.smartLoopSectorTitle != nil
        let rawWaypoints = !atlasMap.exactWaypoints.isEmpty
            ? atlasMap.exactWaypoints.map(\.coordinate)
            : [points[0], points[points.count - 1]]
        let waypoints = Self.normalizedNavigationWaypoints(rawWaypoints, routePoints: points, isLoop: isLoop)
        let distanceM = atlasMap.manualRouteHasComputedRoute
            ? atlasMap.manualRouteDistanceKm * 1_000.0
            : max(activeQuestTotalDistanceMeters, QuestRouteMetricsCalculator.remainingDistanceMeters(from: nil, along: points, fallbackTotalMeters: 0.0) ?? 0.0)
        let gainM = atlasMap.manualRouteHasComputedRoute ? atlasMap.manualRouteElevationGainMeters : 0.0
        let mins = atlasMap.manualRouteHasComputedRoute
            ? max(1, atlasMap.manualRouteEstimatedMinutes)
            : max(1, atlasMap.questEstimatedMinutes)
        let sourceKind = atlasMap.smartLoopSectorTitle != nil
            ? SavedRouteRecord.sourceSmartLoop
            : SavedRouteRecord.sourceUserPlanned
        guard let record = try? SavedRouteRecord(
            title: title,
            regionPackId: packId,
            encodedPolyline6: Polyline6Codec.encode(points),
            waypointsJson: SavedRouteRecord.encodeWaypointsJson(waypoints),
            distanceMeters: distanceM,
            elevationGainMeters: gainM,
            estimatedMinutes: mins,
            bikeProfile: bikeGarage.valhallaProfile.rawValue,
            roadPreference: atlasMap.routingPreferences.roadPreference.rawValue,
            routeOptimization: atlasMap.routingPreferences.optimization.rawValue,
            isLoop: isLoop,
            sourceKind: sourceKind
        ) else {
            return false
        }
        do {
            try onSaveSavedRoute?(record, "NATIVE_GPS")
            if !atlasMap.savedRoutes.contains(where: { $0.id == record.id }) {
                atlasMap.savedRoutes.insert(record, at: 0)
            }
            refreshSavedRoutes()
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Маршрут «\(title)» сохранён"
            TvHaptics.trigger(.success)
            return true
        } catch {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось сохранить маршрут"
            return false
        }
    }

    public func toggleSavedRouteFavorite(id: String) {
        guard let current = atlasMap.savedRoutes.first(where: { $0.id == id }) else { return }
        let nextFav = !current.isFavorite
        _ = try? onSetSavedRouteFavorite?(id, nextFav)
        refreshSavedRoutes()
    }

    public func renameSavedRoute(id: String, title: String) {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        _ = try? onRenameSavedRoute?(id, trimmed)
        refreshSavedRoutes()
    }

    public func deleteSavedRoute(id: String) {
        _ = try? onDeleteSavedRoute?(id)
        atlasMap.savedRoutes.removeAll(where: { $0.id == id })
        refreshSavedRoutes()
    }

    private func cancelPendingRouteCalculations() {
        manualRouteGeneration &+= 1
        smartLoopTask?.cancel()
        smartLoopTask = nil
        exactRouteDebounceTask?.cancel()
        exactRouteDebounceTask = nil
        manualRouteTask?.cancel()
        manualRouteTask = nil
        atlasMap.isRoutingInProgress = false
        activeRide.isRerouting = false
    }

    public func loadSavedRouteForNavigation(_ route: SavedRouteRecord, startImmediately: Bool = false) {
        cancelPendingRouteCalculations()
        let points = route.decodedRoutePoints()
        guard points.count >= 2 else { return }
        let rawWaypoints = route.decodedWaypoints()
        let navWaypoints = Self.normalizedNavigationWaypoints(rawWaypoints, routePoints: points, isLoop: route.isLoop)
        let editableWaypoints: [RedactedGeoPoint] = {
            guard route.isLoop, navWaypoints.count >= 3,
                  let first = navWaypoints.first, let last = navWaypoints.last,
                  LiveLocationFixFilter.haversineMeters(
                      lat1: first.latDeg,
                      lon1: first.lonDeg,
                      lat2: last.latDeg,
                      lon2: last.lonDeg
                  ) <= 15.0 else {
                return navWaypoints
            }
            return Array(navWaypoints.dropLast())
        }()
        let pins = editableWaypoints.prefix(ExactWaypointRouteBuilder.maxWaypoints).map { PlannedWaypoint(coordinate: $0) }
        manualRoutePoints = points
        atlasMap.exactWaypoints = pins
        atlasMap.manualRouteReturnToOrigin = route.isLoop
        atlasMap.manualRouteHasComputedRoute = true
        atlasMap.manualRouteDistanceKm = route.distanceKm
        atlasMap.manualRouteEstimatedMinutes = route.estimatedMinutes
        atlasMap.manualRouteElevationGainMeters = route.elevationGainMeters
        atlasMap.manualRouteHasDemData = route.elevationGainMeters > 0
        atlasMap.manualRouteTitle = route.title
        atlasMap.questTitleLight = route.title
        atlasMap.smartLoopSectorTitle = route.isLoop ? route.title : nil
        onApplyExternalPlannedRoute?(points, navWaypoints, [], atlasMap.routingPreferences)
        setActiveQuestRoute(points, totalDistanceMeters: route.distanceMeters, odinManeuvers: [])
        let liveMap = mapViewportProvider as? LiveMapLibreViewportProvider
        liveMap?.updateRoute(points)
        liveMap?.updateExactWaypoints(atlasMap.isManualRouteBuilderActive ? pins : [])
        if let first = points.first {
            liveMap?.requestFlyTo(coordinate: first, zoom: 13.8)
        }
        _ = try? onTouchSavedRouteUsed?(route.id)
        refreshSavedRoutes()
        if startImmediately {
            startQuestRide(questTitle: route.title)
        }
    }

    // INVARIANT: GPX-to-Navigate imports strictly as a planned route into saved_routes — NEVER pollutes Logbook or Fog of War.
    @discardableResult
    public func importGpxRouteForNavigation(data: Data) -> SavedRouteRecord? {
        cancelPendingRouteCalculations()
        do {
            let draft = try GpxRouteImporter.parse(data: data)
            let packId = regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId
            let record = try SavedRouteRecord(
                title: draft.title,
                regionPackId: packId,
                encodedPolyline6: draft.encodedPolyline6,
                waypointsJson: SavedRouteRecord.encodeWaypointsJson(draft.waypoints),
                distanceMeters: draft.distanceMeters,
                elevationGainMeters: draft.elevationGainMeters,
                estimatedMinutes: draft.estimatedMinutes,
                bikeProfile: bikeGarage.valhallaProfile.rawValue,
                roadPreference: atlasMap.routingPreferences.roadPreference.rawValue,
                routeOptimization: atlasMap.routingPreferences.optimization.rawValue,
                isLoop: draft.isLoop,
                sourceKind: SavedRouteRecord.sourceGpxImport
            )
            try onSaveSavedRoute?(record, SavedRouteRecord.sourceGpxImport)
            refreshSavedRoutes()
            if !atlasMap.savedRoutes.contains(where: { $0.id == record.id }) {
                atlasMap.savedRoutes.insert(record, at: 0)
            }
            loadSavedRouteForNavigation(record, startImmediately: false)
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "GPX-маршрут «\(draft.title)» готов к навигации"
            return record
        } catch {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось прочитать GPX-маршрут"
            return nil
        }
    }

    internal static func extractRepresentativeWaypointsByDistance(
        from points: [RedactedGeoPoint],
        maxCount: Int = GpxRouteImporter.maxRepresentativeWaypoints
    ) -> (distanceMeters: Double, waypoints: [RedactedGeoPoint]) {
        guard points.count >= 2 else { return (0.0, points) }
        var cumDist = [Double](repeating: 0.0, count: points.count)
        for idx in 1..<points.count {
            let seg = LiveLocationFixFilter.haversineMeters(
                lat1: points[idx - 1].latDeg,
                lon1: points[idx - 1].lonDeg,
                lat2: points[idx].latDeg,
                lon2: points[idx].lonDeg
            )
            cumDist[idx] = cumDist[idx - 1] + (seg.isFinite && seg > 0 ? seg : 0.0)
        }
        let totalDistance = cumDist.last ?? 0.0
        let targetMax = max(2, maxCount)
        if points.count <= targetMax {
            var deduped: [RedactedGeoPoint] = []
            deduped.reserveCapacity(points.count)
            for idx in points.indices {
                let pt = points[idx]
                if idx > 0, idx < points.count - 1, let last = deduped.last,
                   LiveLocationFixFilter.haversineMeters(
                       lat1: last.latDeg,
                       lon1: last.lonDeg,
                       lat2: pt.latDeg,
                       lon2: pt.lonDeg
                   ) < 5.0 {
                    continue
                }
                deduped.append(pt)
            }
            return (totalDistance, deduped)
        }
        guard totalDistance > 1e-6 else {
            return (0.0, [points[0], points[points.count - 1]])
        }
        var result: [RedactedGeoPoint] = []
        result.reserveCapacity(targetMax)
        for slot in 0..<targetMax {
            let candidate: RedactedGeoPoint
            if slot == 0 {
                candidate = points[0]
            } else if slot == targetMax - 1 {
                candidate = points[points.count - 1]
            } else {
                let targetDist = totalDistance * Double(slot) / Double(targetMax - 1)
                var lo = 0
                var hi = points.count - 1
                while lo + 1 < hi {
                    let mid = (lo + hi) >> 1
                    if cumDist[mid] <= targetDist {
                        lo = mid
                    } else {
                        hi = mid
                    }
                }
                let bestIdx = abs(cumDist[lo] - targetDist) <= abs(cumDist[hi] - targetDist) ? lo : hi
                candidate = points[bestIdx]
            }
            if slot > 0, slot < targetMax - 1, let last = result.last,
               LiveLocationFixFilter.haversineMeters(
                   lat1: last.latDeg,
                   lon1: last.lonDeg,
                   lat2: candidate.latDeg,
                   lon2: candidate.lonDeg
               ) < 5.0 {
                continue
            }
            result.append(candidate)
        }
        return (totalDistance, result)
    }

    // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT rides MUST NEVER be converted to or saved as reusable routes.
    @discardableResult
    public func repeatRideAsRoute(_ ride: PersistedRideDetail, saveToLibrary: Bool = true) -> Bool {
        if ride.provenance.sourceProvider.isHealthKit {
            rideDetail.errorMessage = "Поездки из Apple Health нельзя использовать для повторных маршрутов (Apple 5.1.3)."
            return false
        }
        let points = (ride.track?.segments ?? []).flatMap(\.points)
            .filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
            .map { RedactedGeoPoint(latDeg: $0.latDeg, lonDeg: $0.lonDeg) }
        guard points.count >= 2 else {
            rideDetail.errorMessage = "У этой поездки недостаточно GPS-точек для повтора."
            return false
        }
        cancelPendingRouteCalculations()
        let title = RideHistoryUiFormatter.formatRideTitle(title: ride.title, startedAtMs: ride.startedAtMs)
        let extracted = Self.extractRepresentativeWaypointsByDistance(from: points)
        let effectiveDistanceMeters = extracted.distanceMeters > 0 ? extracted.distanceMeters : ride.distanceMeters
        let startToEnd = LiveLocationFixFilter.haversineMeters(
            lat1: points[0].latDeg,
            lon1: points[0].lonDeg,
            lat2: points[points.count - 1].latDeg,
            lon2: points[points.count - 1].lonDeg
        )
        let isLoop = effectiveDistanceMeters >= GpxRouteImporter.minLoopDistanceMeters
            && startToEnd <= GpxRouteImporter.loopClosureThresholdMeters
        let navWaypoints = Self.normalizedNavigationWaypoints(
            extracted.waypoints,
            routePoints: points,
            isLoop: isLoop
        )
        let editableWaypoints: [RedactedGeoPoint] = {
            guard isLoop, navWaypoints.count >= 3,
                  let first = navWaypoints.first, let last = navWaypoints.last,
                  LiveLocationFixFilter.haversineMeters(
                      lat1: first.latDeg,
                      lon1: first.lonDeg,
                      lat2: last.latDeg,
                      lon2: last.lonDeg
                  ) <= 15.0 else {
                return navWaypoints
            }
            return Array(navWaypoints.dropLast())
        }()
        let pins = editableWaypoints.prefix(ExactWaypointRouteBuilder.maxWaypoints).map { PlannedWaypoint(coordinate: $0) }
        let routeDistanceMeters = ride.distanceMeters > 0 ? ride.distanceMeters : effectiveDistanceMeters
        let estimatedMinutes = max(1, Int(ride.durationMs / 60_000))
        let gainMeters = rideDetail.elevationProfile.elevationGainMeters
        if saveToLibrary {
            let packId = regionPackManager.activePackId ?? RegionPackCatalogSelector.preferredFullMoscowPackId
            if let record = try? SavedRouteRecord(
                title: title,
                regionPackId: packId,
                encodedPolyline6: Polyline6Codec.encode(points),
                waypointsJson: SavedRouteRecord.encodeWaypointsJson(navWaypoints),
                distanceMeters: routeDistanceMeters,
                elevationGainMeters: gainMeters,
                estimatedMinutes: estimatedMinutes,
                bikeProfile: bikeGarage.valhallaProfile.rawValue,
                roadPreference: atlasMap.routingPreferences.roadPreference.rawValue,
                routeOptimization: atlasMap.routingPreferences.optimization.rawValue,
                isLoop: isLoop,
                sourceKind: SavedRouteRecord.sourceRideRepeat
            ) {
                try? onSaveSavedRoute?(record, ride.provenance.sourceProvider.rawValue)
                refreshSavedRoutes()
            }
        }
        manualRoutePoints = points
        atlasMap.exactWaypoints = pins
        atlasMap.manualRouteReturnToOrigin = isLoop
        atlasMap.manualRouteHasComputedRoute = true
        atlasMap.manualRouteDistanceKm = routeDistanceMeters / 1_000.0
        atlasMap.manualRouteEstimatedMinutes = estimatedMinutes
        atlasMap.manualRouteElevationGainMeters = gainMeters
        atlasMap.manualRouteHasDemData = gainMeters > 0
        atlasMap.manualRouteTitle = title
        atlasMap.questTitleLight = title
        atlasMap.smartLoopSectorTitle = isLoop ? title : nil
        onApplyExternalPlannedRoute?(points, navWaypoints, [], atlasMap.routingPreferences)
        setActiveQuestRoute(points, totalDistanceMeters: routeDistanceMeters, odinManeuvers: [])
        let liveMap = mapViewportProvider as? LiveMapLibreViewportProvider
        liveMap?.updateRoute(points)
        liveMap?.updateExactWaypoints(atlasMap.isManualRouteBuilderActive ? pins : [])
        navigate(to: preferredAtlasRoute)
        return true
    }

    public func selectActiveGarageBike(bikeId: String) {
        guard let target = bikeGarage.bikes.first(where: { $0.id == bikeId }) else { return }
        bikeGarage.selectedBikeId = bikeId
        bikeGarage.valhallaProfile = target.bike.valhallaProfile
        bikeGarage.bikeName = target.bike.name
        onSelectActiveGarageBike?(bikeId)
        TvHaptics.trigger(.selection)
        if atlasMap.isManualRouteBuilderActive && !atlasMap.exactWaypoints.isEmpty {
            launchExactRouteComputation(
                waypoints: atlasMap.exactWaypoints,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        }
    }

    public func setAutoPauseEnabled(_ enabled: Bool) {
        activeRide.isAutoPauseEnabled = enabled
        userDefaults?.set(enabled, forKey: Self.autoPauseEnabledDefaultsKey)
        onSetAutoPauseEnabled?(enabled)
    }

    public func cycleHudDistanceSecondaryMetric() {
        activeRide.distanceCardSecondaryMetric = activeRide.distanceCardSecondaryMetric.next
        TvHaptics.trigger(.selection)
    }

    public func handleAutoRerouteStarted() {
        guard activeRide.isRideActive else { return }
        activeRide.isRerouting = true
        TvHaptics.trigger(.warning)
    }

    public func handleAutoRerouteSucceeded(
        routePoints: [RedactedGeoPoint],
        odinManeuvers: [NativeOdinManeuver],
        totalDistanceMeters: Double
    ) {
        activeRide.isRerouting = false
        // INVARIANT: Never speak reroute cues or revive a zombie Live Activity after ride completion/discard.
        guard activeRide.isRideActive else { return }
        setActiveQuestRoute(routePoints, totalDistanceMeters: totalDistanceMeters, odinManeuvers: odinManeuvers)
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute(routePoints)
        voiceGuidance.onRouteRerouted()
        if let progress = voiceGuidance.currentRouteProgress(for: latestUserLocation) {
            applyRouteProgressToHud(progress)
        }
        let livePhase: RideLiveActivityPhase = (activeRide.phase == .paused || activeRide.isAutoPaused) ? .paused : .recording
        syncLiveActivity(phase: livePhase)
    }

    public func handleAutoRerouteFailed() {
        activeRide.isRerouting = false
    }

    public func setPostRidePostcardThemePreset(_ preset: TvVisualPreset) {
        postRide.postcardThemePreset = preset
    }

    @discardableResult
    public func savePostRideCelebrationMetadata(title: String, bikeId: String?) async -> Bool {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        postRide.rideTitle = trimmed
        postRide.selectedBikeId = bikeId
        guard let rideId = postRide.completedRideId ?? activeRide.completedRideId,
              let updater = onUpdateRideMetadata else {
            return true
        }
        let safeBikeId = RideHistoryUiFormatter.resolveEditableBikeId(
            rideBikeId: bikeId,
            availableBikes: bikeGarage.bikes
        )
        let ok = (try? await updater(rideId, trimmed.isEmpty ? nil : trimmed, safeBikeId)) ?? false
        if ok {
            refreshRideHistory()
        }
        return ok
    }

    public func updateMapSheetBottomPadding(_ padding: Double) {
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.setDynamicBottomInset(padding)
    }

    // MARK: - v1.3-J Camera Tracking, Heading-Up, Compass, GPS Accuracy & Offline Coverage

    public func updateReduceMotion(_ enabled: Bool) {
        let snap = cameraTrackingEngine.setReduceMotion(
            enabled,
            nowMs: voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
    }

    public func handleLiveHeadingUpdate(_ sample: LiveHeadingSample) {
        let snap = cameraTrackingEngine.onCompassUpdate(
            compassHeadingDeg: sample.headingDeg,
            compassAccuracyDeg: sample.accuracyDeg,
            speedMps: lastLiveSpeedMps,
            nowMs: sample.timestampMs > 0 ? sample.timestampMs : voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
    }

    public func handleLiveLocationTelemetryUpdate(_ telemetry: LiveLocationTelemetry) {
        lastLiveSpeedMps = telemetry.speedMps
        lastLiveFixEpochMs = telemetry.timestampMs > 0 ? telemetry.timestampMs : voiceClockEpochMs()
        if activeRide.phase == .recording {
            if let speedMps = telemetry.speedMps, speedMps.isFinite, speedMps >= 0 {
                activeRide.liveSpeedKmhFormatted = String(format: "%.1f", max(0.0, speedMps * 3.6))
            } else {
                activeRide.liveSpeedKmhFormatted = "0.0"
            }
        } else if activeRide.phase == .paused {
            activeRide.liveSpeedKmhFormatted = "0.0"
        }
        atlasMap.gpsHorizontalAccuracyMeters = telemetry.horizontalAccuracyMeters
        let isAuthorized = atlasMap.locationAuthorization == .authorizedWhenInUse || atlasMap.locationAuthorization == .authorizedAlways
        atlasMap.gpsSignalQuality = MapCameraTrackingEngine.classifyGpsSignal(
            hasLocationPermission: isAuthorized,
            horizontalAccuracyMeters: telemetry.horizontalAccuracyMeters,
            fixAgeMs: 0
        )
        activeRide.gpsLostSeconds = 0
        let snap = cameraTrackingEngine.onLocationUpdate(
            fix: telemetry.point,
            speedMps: telemetry.speedMps,
            gpsCourseDeg: telemetry.courseDeg,
            nowMs: telemetry.timestampMs > 0 ? telemetry.timestampMs : voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
        refreshOfflineCoverage(for: telemetry.point)
    }

    public func handleUserMapCameraGesture(bearingDeg: Double) {
        let snap = cameraTrackingEngine.onUserPanOrRotateGesture(
            nowMs: voiceClockEpochMs(),
            currentCameraBearingDeg: bearingDeg,
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
    }

    public func cycleMapCameraTrackingMode() {
        let snap = cameraTrackingEngine.onCycleTrackingButtonTapped(
            nowMs: voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
        recenterMap()
    }

    public func resetMapCompassNorth() {
        let snap = cameraTrackingEngine.onCompassRoseTapped(
            nowMs: voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestCameraTrackingSync()
    }

    public func recenterHudCameraNow() {
        let snap = cameraTrackingEngine.onManualRecenterInHud(
            nowMs: voiceClockEpochMs(),
            isActiveRideRecording: activeRide.phase == .recording
        )
        applyCameraTrackingSnapshot(snap)
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.requestRecenter()
    }

    public func refreshOfflineCoverage(for coordinate: RedactedGeoPoint? = nil) {
        let target = coordinate ?? latestUserLocation
        let installedDescriptors = onInstalledRegionPacks?() ?? []
        let candidates: [PackCoverageCandidate] = installedDescriptors.compactMap { desc in
            guard let bbox = desc.bbox else { return nil }
            let name = RegionPackDisplayNameResolver.localizedName(packId: desc.packId)
            return PackCoverageCandidate(packId: desc.packId, name: name, bbox: bbox, isDownloaded: true)
        }
        guard !candidates.isEmpty else {
            atlasMap.offlineCoverage = OfflineCoverageAssessment(
                status: .noPackInstalled,
                badgeTextRu: "Обзор мира · скачать карту"
            )
            return
        }
        atlasMap.offlineCoverage = MapCameraTrackingEngine.classifyOfflineCoverage(
            targetCoordinate: target,
            activePackId: regionPackManager.activePackId,
            packs: candidates
        )
    }

    private func applyCameraTrackingSnapshot(_ snap: CameraTrackingSnapshot) {
        atlasMap.cameraTrackingMode = snap.mode
        atlasMap.cameraBearingDeg = snap.cameraBearingDeg
        atlasMap.cameraPitchDeg = snap.cameraPitchDeg
        atlasMap.shouldShowCompassRose = snap.shouldShowCompassRose
        atlasMap.animateCamera = snap.animateCamera
        activeRide.cameraAutoRecenterSeconds = snap.autoRecenterRemainingSeconds
    }

    // MARK: - HUD Rain Lock, Mini-Map, 5s Finish Undo & 2-Step Onboarding

    public func setRideScreenLocked(_ locked: Bool) {
        activeRide.isScreenLocked = locked
        TvHaptics.trigger(locked ? .mediumImpact : .success)
    }

    public func toggleHudMiniMap() {
        guard !activeRide.isScreenLocked else { return }
        activeRide.isMiniMapVisible.toggle()
        TvHaptics.trigger(.selection)
    }

    public func finishActiveRideWithUndoWindow(undoDurationSeconds: Int = 5) {
        guard !activeRide.isScreenLocked,
              activeRide.phase == .recording || activeRide.phase == .paused else { return }
        wasRecordingBeforeFinishUndo = (activeRide.phase == .recording)
        if activeRide.phase == .recording {
            pauseRideElapsedTimer()
            activeRide.phase = .paused
            appGraph?.activeRideHud.pauseRide()
        }
        activeRide.isPendingFinishUndoActive = true
        activeRide.pendingFinishUndoSecondsRemaining = max(1, undoDurationSeconds)
        finishUndoTask?.cancel()
        finishUndoTask = Task { @MainActor [weak self] in
            guard let self else { return }
            for remaining in stride(from: max(1, undoDurationSeconds), through: 1, by: -1) {
                self.activeRide.pendingFinishUndoSecondsRemaining = remaining
                do {
                    try await Task.sleep(nanoseconds: 1_000_000_000)
                } catch {
                    return
                }
                guard !Task.isCancelled, self.activeRide.isPendingFinishUndoActive else { return }
            }
            self.activeRide.isPendingFinishUndoActive = false
            self.activeRide.pendingFinishUndoSecondsRemaining = 0
            self.finishActiveRide()
        }
    }

    public func cancelPendingRideFinishUndo() {
        guard activeRide.isPendingFinishUndoActive else { return }
        finishUndoTask?.cancel()
        finishUndoTask = nil
        activeRide.isPendingFinishUndoActive = false
        activeRide.pendingFinishUndoSecondsRemaining = 0
        if wasRecordingBeforeFinishUndo && activeRide.phase == .paused {
            toggleRidePause()
        }
        TvHaptics.trigger(.lightImpact)
    }

    public func selectOnboardingRidingStyle(_ profile: BikeValhallaProfile) {
        selectedOnboardingRidingStyle = profile
        userDefaults?.set(profile.rawValue, forKey: Self.onboardingRidingStyleDefaultsKey)
        bikeGarage.valhallaProfile = profile
        bikeGarage.valhallaProfileSubtitle = "Valhalla: \(profile.displayName) · По умолч."
        bikeGarage.valhallaProfileTag = profile.upperTag
        onOnboardingRidingStyleChanged?(profile)
        TvHaptics.trigger(.selection)
    }

    public func completeOnboardingToAtlas() {
        let chosen = selectedOnboardingRidingStyle
        userDefaults?.set(chosen.rawValue, forKey: Self.onboardingRidingStyleDefaultsKey)
        onOnboardingRidingStyleChanged?(chosen)
        let saved = applyRidingStyleSelection(chosen, forceRecompute: true)
        if saved
            && !atlasMap.isManualRouteBuilderActive
            && atlasMap.manualSelectedHexes.isEmpty
            && atlasMap.exactWaypoints.isEmpty
            && atlasMap.smartLoopSectorTitle == nil {
            regenerateQuest()
        }
        navigate(to: preferredAtlasRoute)
    }

    public func handleManualRouteMapTap(at coordinate: RedactedGeoPoint) {
        guard atlasMap.isManualRouteBuilderActive else { return }
        let cellResolver: (RedactedGeoPoint) -> UInt64? = onResolveH3Cell ?? { [weak appGraph] pt in
            try? appGraph?.nativeCore.latLngToCell(lat: pt.latDeg, lon: pt.lonDeg, resolution: 10)
        }
        let centerResolver: (UInt64) -> RedactedGeoPoint? = onResolveH3Center ?? { [weak appGraph] cell in
            guard let pair = try? appGraph?.nativeCore.cellToLatLng(cell) else { return nil }
            return RedactedGeoPoint(latDeg: pair.lat, lonDeg: pair.lon)
        }
        let bbox = onActivePackBBox?() ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.packBBox
        let unlocked = onUnlockedHexIds?() ?? []

        let outcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap: coordinate,
            current: atlasMap.manualSelectedHexes,
            unlockedHexIds: unlocked,
            activePackBBox: bbox,
            cellResolver: cellResolver,
            centerResolver: centerResolver
        )
        switch outcome {
        case .updated(let selected):
            atlasMap.manualSelectedHexes = selected
            atlasMap.manualRouteToastMessage = nil
            atlasMap.manualRouteToastIsError = false
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateManualSelectedHexes(selected)
            if selected.isEmpty {
                cancelManualRouteComputation(clearMapRoute: true)
            } else {
                launchManualRouteComputation(
                    selected: selected,
                    returnToOrigin: atlasMap.manualRouteReturnToOrigin
                )
            }
        case .limitReached(let maxHexes):
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Максимум \(maxHexes) \(Self.russianHexWord(for: maxHexes)) в маршруте"
        case .outsideRegionPack:
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Точка вне границ активного пака"
        case .unresolvableCoordinate:
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось определить гекс по координате"
        }
    }

    public func removeManualRouteHex(hexId: UInt64) {
        let updated = atlasMap.manualSelectedHexes.filter { $0.hexId != hexId }
        guard updated.count != atlasMap.manualSelectedHexes.count else { return }
        atlasMap.manualSelectedHexes = updated
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateManualSelectedHexes(updated)
        if updated.isEmpty {
            cancelManualRouteComputation(clearMapRoute: true)
        } else {
            launchManualRouteComputation(
                selected: updated,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin
            )
        }
    }

    public func toggleManualRouteLoop() {
        atlasMap.manualRouteReturnToOrigin.toggle()
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        if !atlasMap.manualSelectedHexes.isEmpty {
            launchManualRouteComputation(
                selected: atlasMap.manualSelectedHexes,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin
            )
        }
    }

    public func clearManualRoute(restoreAutoQuest: Bool = false) {
        cancelManualRouteComputation(clearMapRoute: !restoreAutoQuest)
        atlasMap.manualSelectedHexes = []
        atlasMap.manualRouteReturnToOrigin = false
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateManualSelectedHexes([])
        if restoreAutoQuest, let onRestoreAutoQuest {
            Task { @MainActor in
                await onRestoreAutoQuest()
            }
        }
    }

    public func startManualRouteRide() {
        guard atlasMap.manualRouteHasComputedRoute, manualRoutePoints.count >= 2 else { return }
        setActiveQuestRoute(manualRoutePoints, totalDistanceMeters: atlasMap.manualRouteDistanceKm * 1000.0)
        startQuestRide(questTitle: atlasMap.manualRouteTitle)
        if !activeRide.isRideActive, let rideError = atlasMap.errorMessage, !rideError.isEmpty {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = rideError
        }
    }

    @discardableResult
    public func exportManualRouteGpx() async -> URL? {
        guard manualRoutePoints.count >= 2 else {
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Сначала постройте маршрут для экспорта в .GPX"
            return nil
        }
        do {
            let xml = try ManualHexRoutePlanner.serializePlannedRouteGpx(
                routeName: atlasMap.manualRouteTitle,
                routePoints: manualRoutePoints,
                selectedHexes: atlasMap.manualSelectedHexes,
                metadataDescription: "TraVerse · Ручной маршрут (\(atlasMap.manualSelectedHexes.count) \(Self.russianHexWord(for: atlasMap.manualSelectedHexes.count)))",
                elevationProvider: onResolveElevationMeters
            )
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent("traverse-manual-route.gpx")
            try Data(xml.utf8).write(to: url, options: .atomic)
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Маршрут экспортирован в .gpx для Garmin / Wahoo"
            return url
        } catch {
            atlasMap.manualRouteToastIsError = true
            atlasMap.manualRouteToastMessage = "Не удалось сформировать .GPX"
            return nil
        }
    }

    private func cancelManualRouteComputation(clearMapRoute: Bool) {
        manualRouteGeneration &+= 1
        manualRouteTask?.cancel()
        manualRouteTask = nil
        manualRoutePoints = []
        atlasMap.isRoutingInProgress = false
        atlasMap.manualRouteHasComputedRoute = false
        atlasMap.manualRouteDistanceKm = 0.0
        atlasMap.manualRouteEstimatedMinutes = 0
        atlasMap.manualRouteNewHexCount = 0
        atlasMap.manualRouteElevationGainMeters = 0.0
        atlasMap.manualRouteHasDemData = false
        if clearMapRoute {
            (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute([])
        }
    }

    private func launchManualRouteComputation(
        selected: [ManualSelectedRouteHex],
        returnToOrigin: Bool
    ) {
        let bbox = onActivePackBBox?() ?? (mapViewportProvider as? LiveMapLibreViewportProvider)?.packBBox
        let waypoints = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected: selected,
            riderOrigin: latestUserLocation,
            activePackBBox: bbox,
            returnToOrigin: returnToOrigin
        )
        guard waypoints.count >= 2 else {
            cancelManualRouteComputation(clearMapRoute: true)
            atlasMap.manualRouteToastIsError = false
            atlasMap.manualRouteToastMessage = "Выберите ещё гекс для построения маршрута"
            return
        }

        manualRouteGeneration &+= 1
        let generation = manualRouteGeneration
        manualRouteTask?.cancel()
        manualRoutePoints = []
        atlasMap.isRoutingInProgress = true
        atlasMap.manualRouteHasComputedRoute = false
        atlasMap.manualRouteToastMessage = nil
        atlasMap.manualRouteToastIsError = false
        let activeProfile = bikeGarage.valhallaProfile
        atlasMap.manualRouteProfileTag = "VALHALLA · \(activeProfile.upperTag)"

        guard let compute = onComputeManualRoute else {
            atlasMap.isRoutingInProgress = false
            return
        }

        manualRouteTask = Task { @MainActor [weak self] in
            let computed = await compute(waypoints, selected, returnToOrigin, activeProfile)
            guard !Task.isCancelled, let self, self.manualRouteGeneration == generation else { return }
            self.atlasMap.isRoutingInProgress = false
            guard let computed, computed.routePoints.count >= 2 else {
                self.manualRoutePoints = []
                self.atlasMap.manualRouteHasComputedRoute = false
                self.atlasMap.manualRouteToastIsError = true
                self.atlasMap.manualRouteToastMessage = "Офлайн-маршрут Valhalla недоступен для этих точек"
                (self.mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute([])
                return
            }
            self.manualRoutePoints = computed.routePoints
            self.atlasMap.manualRouteHasComputedRoute = true
            self.atlasMap.manualRouteDistanceKm = computed.metrics.distanceKm
            self.atlasMap.manualRouteEstimatedMinutes = computed.metrics.estimatedMinutes
            self.atlasMap.manualRouteNewHexCount = computed.metrics.newHexCount
            self.atlasMap.manualRouteElevationGainMeters = computed.metrics.elevationGainMeters
            self.atlasMap.manualRouteHasDemData = computed.metrics.hasDemData
            self.atlasMap.manualRouteProfileTag = "VALHALLA · \(computed.metrics.profile.upperTag)"
            self.atlasMap.manualRouteTitle = computed.metrics.questTitle
            self.setActiveQuestRoute(computed.routePoints, totalDistanceMeters: computed.metrics.distanceMeters)
            (self.mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute(computed.routePoints)
        }
    }

    public func retryRegionPackDownload() async {
        guard !isRegionPackDownloading,
              !regionPackManager.packs.contains(where: {
                  $0.isDownloaded && ($0.packId == atlasMap.activePackName || $0.displayName == atlasMap.activePackName)
              }) else { return }
        isRegionPackDownloading = true
        defer { isRegionPackDownloading = false }

        atlasMap.errorMessage = nil
        atlasMap.hasOfflineDownloadInterruption = false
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
                healthKitOnboarding.statusMessage = "Импортировано \(result.importedRideCount) Ride · +\(result.unlockedHexCount) \(Self.russianHexWord(for: result.unlockedHexCount)) (hk.sqlite)"
                refreshRideHistory()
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
        startQuestRide(questTitle: questTitle, verifiedGuidance: nil)
    }

    private func startQuestRide(questTitle: String?, verifiedGuidance: IosVerifiedGuidanceRoute?) {
        if let verifiedGuidance {
            guard appGraph != nil, !activeRide.isRideActive, preparePhoneGuidance(),
                  verifiedGuidance.stillCurrent() else { return }
        }
        atlasMap.errorMessage = nil
        activeRide.errorMessage = nil

        if let graph = appGraph {
            let rideId = TraVerseUuidV7Generator.generate()
            do {
                try graph.locationSession.startBackgroundSession(rideId: rideId)
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
            } catch LiveCoreLocationError.permissionNotDetermined {
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                hasPendingQuestStart = verifiedGuidance == nil
                pendingQuestTitle = verifiedGuidance == nil ? questTitle : nil
                return
            } catch LiveCoreLocationError.permissionDenied, LiveCoreLocationError.permissionRestricted {
                hasPendingQuestStart = false
                pendingQuestTitle = nil
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                atlasMap.errorMessage = "Доступ к GPS отключён — включите геолокацию в Настройках для записи заезда."
                return
            } catch {
                hasPendingQuestStart = false
                pendingQuestTitle = nil
                atlasMap.locationAuthorization = graph.locationSession.authorizationStatus
                atlasMap.errorMessage = "Не удалось запустить фоновую запись GPS: проверьте разрешение геолокации."
                return
            }

            hasPendingQuestStart = false
            pendingQuestTitle = nil

            if let verifiedGuidance {
                guard verifiedGuidance.stillCurrent() else {
                    graph.locationSession.stopBackgroundSession()
                    return
                }
                voiceGuidance.onRideDiscarded()
                onPhoneGuidanceOwnershipChanged?(true)
            }
            if let forwarder = intentForwarder {
                let effectiveQuestId: String? = activeQuestRoutePoints.count >= 2
                    ? (activeQuestId ?? TraVerseUuidV7Generator.generate())
                    : nil
                let dispatched = forwarder.startRide(
                    title: questTitle ?? atlasMap.questTitleLight,
                    questId: effectiveQuestId
                )
                guard dispatched else {
                    if verifiedGuidance != nil { onPhoneGuidanceOwnershipChanged?(false) }
                    graph.locationSession.stopBackgroundSession()
                    requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
                    atlasMap.errorMessage = "Не удалось запустить WAL-запись заезда в ядре."
                    return
                }
            }
            recordingRideId = rideId
            if verifiedGuidance != nil { phoneGuidanceRideId = rideId }
            activeRide.completedRideId = nil
            activeRide.isScreenLocked = false
            activeRide.currentGradePercent = nil
            activeRide.climbRemainingMeters = nil
            activeRide.maneuverDistanceText = nil
            activeRide.maneuverInstructionText = nil
            activeRide.maneuverIcon = .straight
            activeRide.roundaboutExitCount = 0
            activeRide.thenManeuverText = nil
            activeRide.thenManeuverIcon = nil
            activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: 0)
            activeRide.distanceKmFormatted = "0.00"
            activeRide.avgSpeedKmhFormatted = "0.0"
            activeRide.liveSpeedKmhFormatted = "0.0"
            activeRide.newHexesFormatted = "000"
            activeRide.walSavedPointsCount = 0
            activeRideTitleForBanner = questTitle ?? atlasMap.questTitleLight
            updateRemainingQuestGoalDistance(currentLocation: latestUserLocation)
        } else {
            hasPendingQuestStart = false
            pendingQuestTitle = nil
            activeRideTitleForBanner = questTitle ?? atlasMap.questTitleLight
            if !activeQuestRoutePoints.isEmpty || activeQuestTotalDistanceMeters > 0 {
                updateRemainingQuestGoalDistance(currentLocation: latestUserLocation)
            }
        }

        rideAccumulatedActiveMs = 0
        lastCompletedRideActiveElapsedMs = nil
        lastCompletedRideSessionNewHexCount = nil
        lastActiveRideDistanceMeters = 0.0
        lastActiveRideNewHexCount = 0
        rideStartCityPercentTenths = atlasMap.unlockedPercentTenths > 0 ? atlasMap.unlockedPercentTenths : Double(atlasMap.unlockedPercent)
        hasActiveVoiceRideSession = phoneGuidanceRideId == nil
        activeRide.hasActivePlannedRoute = activeQuestRoutePoints.count >= 2
        activeRide.isRerouting = false
        activeRide.isAutoPaused = false
        activeRide.elevationGainMeters = 0.0
        if !activeRide.hasActivePlannedRoute {
            activeRide.roundaboutExitCount = 0
            activeRide.thenManeuverText = nil
            activeRide.thenManeuverIcon = nil
        }
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.clearLiveRideOverlay()
        if !activeRide.hasActivePlannedRoute || atlasMap.reliefElevationSamplesMeters.count < 2 {
            activeRide.currentGradePercent = nil
            activeRide.climbRemainingMeters = nil
        }
        activeRide.isMiniMapVisible = false
        activeRide.isPendingFinishUndoActive = false
        activeRide.pendingFinishUndoSecondsRemaining = 0
        activeRide.gpsLostSeconds = 0
        activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: 0)
        activeRide.liveSpeedKmhFormatted = "0.0"
        activeRide.phase = .recording
        verifiedLiveGuidance = nil
        liveActivitySession = liveActivityController.begin()
        activeRide.isGpsSignalLost = false
        let hudCam = cameraTrackingEngine.setMode(.followHeadingUp, nowMs: voiceClockEpochMs(), isActiveRideRecording: true)
        applyCameraTrackingSnapshot(hudCam)
        if let verifiedGuidance, let rideId = phoneGuidanceRideId {
            if phoneGuidance?.start(rideId: rideId, verified: verifiedGuidance) != true {
                applyPhoneGuidanceHud(.cleared)
            }
        } else {
            voiceGuidance.onRideStarted()
        }
        startRideElapsedTimer()
        syncLiveActivity(phase: .recording, distanceMeters: 0.0, elapsedMs: 0, newHexCount: 0)
        let startNightHud = (currentRoute == .mapHomeDark || resolvedThemeMode == .atlasDark)
        navigate(to: startNightHud ? .rideHudActiveNight : .rideHudActiveSunlight)
    }

    @discardableResult
    internal func startVerifiedPhoneRide(_ route: IosVerifiedGuidanceRoute, title: String) -> Bool {
        guard phoneGuidanceRideId == nil else { return false }
        startQuestRide(questTitle: title, verifiedGuidance: route)
        return phoneGuidanceRideId != nil
    }

    private func preparePhoneGuidance() -> Bool {
        #if os(iOS) && canImport(TraVerseStorage)
        if phoneGuidance == nil {
            let driver = KmpIosPhoneGuidanceDriver(
                voiceEnabled: { [weak self] in self?.activeRide.isVoiceGuidanceEnabled == true },
                publicGuidance: { [weak self] generation, policy, guidance in
                    self?.applyVerifiedLiveGuidance(generation: generation, policy: policy, guidance: guidance)
                },
                display: { [weak self] in self?.applyPhoneGuidanceHud($0) }
            )
            phoneGuidance = IosPhoneGuidanceOwner(driver: driver) { [weak self] in
                self?.applyPhoneGuidanceHud(.cleared)
            }
            phoneGuidance?.suspendCommand = { [weak self] in
                guard let self else { return }
                self.activeRide.hasActivePlannedRoute = false
                self.activeRide.maneuverDistanceText = nil
                self.activeRide.maneuverInstructionText = nil
                self.activeRide.roundaboutExitCount = 0
                self.activeRide.thenManeuverText = nil
                self.activeRide.thenManeuverIcon = nil
                self.clearVerifiedLiveGuidance()
            }
        }
        #endif
        return phoneGuidance != nil
    }

    internal func acceptPhoneGuidanceFix(
        rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double
    ) {
        guard phoneGuidanceRideId == rideId, activeRide.phase == .recording, !activeRide.isAutoPaused,
              atlasMap.locationAuthorization == .authorizedAlways ||
                  atlasMap.locationAuthorization == .authorizedWhenInUse else { return }
        phoneGuidance?.fix(rideId: rideId, point: point, sampleMs: sampleMs, accuracy: accuracy, speed: speed)
    }

    internal func revokePhoneGuidance() {
        guard phoneGuidanceRideId != nil else { return }
        retireLiveGuidance()
        phoneGuidance?.revoke()
        applyPhoneGuidanceHud(.cleared)
    }

    private func stopPhoneGuidance() {
        guard phoneGuidanceRideId != nil else { return }
        phoneGuidance?.stop()
        phoneGuidanceRideId = nil
        onPhoneGuidanceOwnershipChanged?(false)
    }

    private func applyPhoneGuidanceHud(_ state: IosPhoneGuidanceHudState) {
        guard phoneGuidanceRideId != nil else { return }
        let visible = activeRide.phase == .recording && !activeRide.isAutoPaused
        let route = visible ? state.route : []
        let next = visible && state.status == "GUIDING" ? state.direction : nil
        activeRide.hasActivePlannedRoute = next != nil
        activeRide.isRerouting = visible && state.status == "REROUTING"
        activeRide.maneuverDistanceText = next != nil ? state.distance : nil
        activeRide.roundaboutExitCount = next != nil ? state.roundaboutExit : 0
        activeRide.thenManeuverText = nil
        activeRide.thenManeuverIcon = nil
        activeRide.maneuverIcon = switch next {
        case "TURN_LEFT", "KEEP_LEFT": .turnLeft
        case "TURN_RIGHT", "KEEP_RIGHT": .turnRight
        case "U_TURN": .undo
        case "ARRIVE_GOAL": .finishFlag
        default: .straight
        }
        if next != nil {
            activeRide.maneuverInstructionText = state.instruction
        } else {
            activeRide.maneuverInstructionText = switch state.status {
            case "WAITING_FOR_FIX", "STALE_FIX": "Ожидаем точный GPS"
            case "OFF_ROUTE": "Вы вне маршрута"
            case "REROUTE_FAILED": "Не удалось перестроить маршрут"
            case "ROUTE_STALE", "GRAPH_UNAVAILABLE", "ROUTING_UNAVAILABLE": "Ведение недоступно"
            case "STOPPED" where visible: "Ведение недоступно"
            default: nil
            }
        }
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.updateRoute(route)
        if !visible || ["STOPPED", "GRAPH_UNAVAILABLE", "ROUTE_STALE", "ROUTE_UNVERIFIED"].contains(state.status) {
            retireLiveGuidance()
        } else if state.status != "GUIDING" {
            clearVerifiedLiveGuidance()
        }
    }

    private func retireLiveGuidance() {
        retiredLiveGuidanceGeneration = max(retiredLiveGuidanceGeneration, liveGuidanceGeneration)
        clearVerifiedLiveGuidance()
    }

    private func applyVerifiedLiveGuidance(
        generation: Int64, policy: Int64, guidance: VerifiedRideActivityGuidance?
    ) {
        guard generation >= liveGuidanceGeneration, policy >= liveGuidancePolicy else { return }
        liveGuidanceGeneration = generation
        liveGuidancePolicy = policy
        guard phoneGuidanceRideId != nil, phoneGuidance?.canPublishSystemGuidance == true,
              activeRide.phase == .recording, !activeRide.isAutoPaused else {
            clearVerifiedLiveGuidance()
            return
        }
        if guidance != nil && generation <= retiredLiveGuidanceGeneration { return }
        guard verifiedLiveGuidance != guidance else { return }
        verifiedLiveGuidance = guidance
        syncLiveActivity(phase: .recording)
    }

    private func clearVerifiedLiveGuidance() {
        guard verifiedLiveGuidance != nil else { return }
        verifiedLiveGuidance = nil
        if activeRide.phase == .recording {
            syncLiveActivity(phase: activeRide.isAutoPaused ? .paused : .recording)
        }
    }

    public func toggleRideHudTheme() {
        guard currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudActiveNight else { return }
        currentRoute = (currentRoute == .rideHudActiveNight) ? .rideHudActiveSunlight : .rideHudActiveNight
    }

    public func handleLiveLocationAuthorizationChange(
        _ status: LocationAuthorizationStatus,
        accuracy: LocationAccuracyLevel
    ) {
        atlasMap.locationAuthorization = status

        if status == .authorizedWhenInUse || status == .authorizedAlways {
            if atlasMap.errorMessage?.contains("GPS") == true {
                atlasMap.errorMessage = nil
            }
            if atlasMap.locationStatusNotice == "Запрашиваем доступ к геопозиции…" {
                atlasMap.locationStatusNotice = latestUserLocation == nil ? "Определяем вашу геопозицию…" : nil
            }
            if hasPendingQuestStart {
                let deferredTitle = pendingQuestTitle
                hasPendingQuestStart = false
                pendingQuestTitle = nil
                startQuestRide(questTitle: deferredTitle)
                if accuracy == .reduced && activeRide.phase == .recording {
                    activeRide.errorMessage = "Включена приблизительная геолокация — для точного открытия гексов включите точную позицию."
                }
                return
            }
            if currentRoute.flow == .atlasMap {
                requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
            }
            return
        }

        if status == .denied || status == .restricted {
            revokePhoneGuidance()
            atlasMap.locationStatusNotice = nil
            if hasPendingQuestStart {
                hasPendingQuestStart = false
                pendingQuestTitle = nil
                atlasMap.errorMessage = "Доступ к GPS отключён — включите геолокацию в Настройках для записи заезда."
            }
            if activeRide.phase == .recording {
                pauseRideElapsedTimer()
                activeRide.phase = .paused
                activeRide.errorMessage = "Доступ к GPS отозван — WAL сохранён, запись на паузе."
                syncLiveActivity(phase: .paused)
            }
        } else if accuracy == .reduced && activeRide.phase == .recording {
            activeRide.errorMessage = "Включена приблизительная геолокация — для точного открытия гексов включите точную позицию."
        }
    }

    public func handleLiveWalFixRecorded(
        distanceMeters: Double,
        elapsedMs: Int64,
        newHexCount: Int,
        currentLocation: RedactedGeoPoint? = nil,
        currentSpeedMps: Double? = nil,
        isAutoPaused: Bool = false,
        elevationGainMeters: Double? = nil,
        liveSessionCells: [FogCellInput]? = nil,
        liveTrackPoints: [RedactedGeoPoint]? = nil,
        sourceRideId: String? = nil
    ) {
        if let sourceRideId, let recordingRideId, sourceRideId != recordingRideId { return }
        if let currentSpeedMps, currentSpeedMps.isFinite, currentSpeedMps >= 0 {
            lastLiveSpeedMps = currentSpeedMps
        }
        let wasAutoPaused = activeRide.isAutoPaused
        activeRide.isAutoPaused = isAutoPaused
        phoneGuidance?.update(recording: activeRide.phase == .recording && !isAutoPaused)
        if isAutoPaused {
            freezeActiveRideMonotonicSegment()
        } else if wasAutoPaused && activeRide.phase == .recording && rideActiveSegmentStartUptimeNs == nil {
            rideActiveSegmentStartUptimeNs = monotonicUptimeNs()
        }
        if let elevationGainMeters, elevationGainMeters.isFinite {
            activeRide.elevationGainMeters = max(0.0, elevationGainMeters)
        }
        if isAutoPaused {
            activeRide.liveSpeedKmhFormatted = "0.0"
        } else if let currentSpeedMps, currentSpeedMps.isFinite, currentSpeedMps >= 0 {
            activeRide.liveSpeedKmhFormatted = String(format: "%.1f", currentSpeedMps * 3.6)
        }

        let effectiveElapsedMs: Int64
        if isAutoPaused {
            if elapsedMs > rideAccumulatedActiveMs {
                rideAccumulatedActiveMs = elapsedMs
            }
            effectiveElapsedMs = rideAccumulatedActiveMs
        } else {
            let timerElapsedMs = currentActiveRideElapsedMs()
            effectiveElapsedMs = max(elapsedMs, timerElapsedMs)
            if elapsedMs > timerElapsedMs {
                rideAccumulatedActiveMs = elapsedMs
                if activeRide.phase == .recording {
                    rideActiveSegmentStartUptimeNs = monotonicUptimeNs()
                }
            }
        }
        let clampedDistance = max(0.0, distanceMeters)
        let clampedNewHexes = max(0, newHexCount)
        lastActiveRideDistanceMeters = clampedDistance
        lastActiveRideNewHexCount = clampedNewHexes
        activeRide.walSavedPointsCount += 1
        activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: effectiveElapsedMs)
        activeRide.distanceKmFormatted = String(format: "%.2f", clampedDistance / 1000.0)
        activeRide.avgSpeedKmhFormatted = TraVerseUiFormatters.formatAverageSpeedKmh(
            distanceMeters: distanceMeters,
            elapsedActiveMs: elapsedMs > 0 ? elapsedMs : effectiveElapsedMs
        )
        activeRide.newHexesFormatted = String(format: "%03d", clampedNewHexes)
        activeRide.isGpsSignalLost = false
        let resolvedLocation = currentLocation ?? latestUserLocation
        if let currentLocation {
            handleLiveUserLocationUpdate(currentLocation)
        }
        if let liveMap = mapViewportProvider as? LiveMapLibreViewportProvider,
           (liveSessionCells != nil || liveTrackPoints != nil) {
            liveMap.updateLiveRideOverlay(
                sessionCells: liveSessionCells ?? liveMap.liveSessionCells,
                liveTrack: liveTrackPoints ?? liveMap.liveSessionTrack
            )
        }
        if phoneGuidanceRideId == nil, let progress = voiceGuidance.evaluateLiveFix(
            location: resolvedLocation,
            newHexCount: clampedNewHexes,
            nowMs: voiceClockEpochMs()
        ) {
            applyRouteProgressToHud(progress)
        } else if currentLocation == nil {
            updateRemainingQuestGoalDistance(currentLocation: latestUserLocation)
        }
        let liveActivityPhase: RideLiveActivityPhase = (activeRide.phase == .paused || isAutoPaused) ? .paused : .recording
        syncLiveActivity(
            phase: liveActivityPhase,
            distanceMeters: clampedDistance,
            elapsedMs: effectiveElapsedMs,
            newHexCount: clampedNewHexes,
            liveSpeedMps: isAutoPaused ? 0.0 : (currentSpeedMps ?? lastLiveSpeedMps)
        )
    }

    private func startRideElapsedTimer() {
        rideElapsedTimerTask?.cancel()
        rideActiveSegmentStartUptimeNs = activeRide.isAutoPaused ? nil : monotonicUptimeNs()
        let tickNs = max(1_000_000, rideTimerTickNanoseconds)
        rideElapsedTimerTask = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                do {
                    try await Task.sleep(nanoseconds: tickNs)
                } catch {
                    break
                }
                guard !Task.isCancelled, let self, self.activeRide.phase == .recording else {
                    break
                }
                self.performRideElapsedTimerTick()
            }
        }
    }

    internal func performRideElapsedTimerTick() {
        guard activeRide.phase == .recording else { return }
        phoneGuidance?.refresh()
        if !activeRide.isAutoPaused {
            let elapsedMs = currentActiveRideElapsedMs()
            activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: elapsedMs)
        }
        let nowMs = voiceClockEpochMs()
        if let lastFixMs = lastLiveFixEpochMs, nowMs > lastFixMs {
            let silentSec = Int((nowMs - lastFixMs) / 1_000)
            activeRide.gpsLostSeconds = silentSec > 5 ? silentSec : 0
        }
        let cameraSnap = cameraTrackingEngine.onTick(
            nowMs: nowMs,
            isActiveRideRecording: true
        )
        applyCameraTrackingSnapshot(cameraSnap)
    }

    internal var activeRideElapsedMsForTesting: Int64 {
        currentActiveRideElapsedMs()
    }

    private func freezeActiveRideMonotonicSegment() {
        if let startNs = rideActiveSegmentStartUptimeNs {
            let nowNs = monotonicUptimeNs()
            let deltaNs = nowNs >= startNs ? (nowNs - startNs) : 0
            rideAccumulatedActiveMs += Int64(deltaNs / 1_000_000)
            rideActiveSegmentStartUptimeNs = nil
        }
    }

    private func currentActiveRideElapsedMs() -> Int64 {
        guard let startNs = rideActiveSegmentStartUptimeNs else {
            return rideAccumulatedActiveMs
        }
        let nowNs = monotonicUptimeNs()
        let deltaNs = nowNs >= startNs ? (nowNs - startNs) : 0
        return rideAccumulatedActiveMs + Int64(deltaNs / 1_000_000)
    }

    private func pauseRideElapsedTimer() {
        freezeActiveRideMonotonicSegment()
        rideElapsedTimerTask?.cancel()
        rideElapsedTimerTask = nil
        activeRide.elapsedFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: rideAccumulatedActiveMs)
    }

    private func stopAndResetRideElapsedTimer() {
        rideElapsedTimerTask?.cancel()
        rideElapsedTimerTask = nil
        rideActiveSegmentStartUptimeNs = nil
        rideAccumulatedActiveMs = 0
    }

    private func regionTitle(for ride: RecoveredWalRide) -> String? {
        guard postRide.activePrivacyZoneCount == 0 else { return nil }
        let cellIDs = Set(ride.unlockedCells)
        guard !ride.fixes.isEmpty, !cellIDs.isEmpty else { return nil }
        let packs = onInstalledRegionPacks?() ?? []
        let titles = Set(packs.compactMap { pack -> String? in
            guard let bbox = pack.installedBBox, (try? bbox.validate()) != nil,
                  onCountHexesInPack?(pack.packId, cellIDs) == cellIDs.count,
                  ride.fixes.allSatisfy({ fix in
                      RegionPackCatalogSelector.contains(
                          point: RedactedGeoPoint(latDeg: fix.lat, lonDeg: fix.lon), bbox: bbox
                      )
                  }) else { return nil }
            let title = pack.displayName ?? RegionPackDisplayNameResolver.localizedName(packId: pack.packId)
            return title == pack.packId || title == "Офлайн-карта" ? nil : title
        })
        return titles.count == 1 ? titles.first : nil
    }

    public func applyRecoveredWalRide(
        _ recovered: RecoveredWalRide,
        recordedBikeId: String? = nil,
        sessionNewHexCount: Int? = nil,
        activeDurationMs: Int64? = nil
    ) {
        activeRide.completedRideId = recovered.rideId
        postRide.completedRideId = recovered.rideId
        postRide.regionTitle = regionTitle(for: recovered)
        postRide.errorMessage = nil
        postRide.acceptedDistanceKm = String(format: "%.1f", max(0.0, recovered.distanceMeters) / 1000.0)
        let hasLiveSessionNewCount = (sessionNewHexCount != nil || lastCompletedRideSessionNewHexCount != nil)
        let resolvedNewHexCount = max(0, sessionNewHexCount ?? lastCompletedRideSessionNewHexCount ?? recovered.unlockedCells.count)
        let wallElapsedMs = max(0, recovered.endedAtMs - recovered.startedAtMs)
        let resolvedDurationMs: Int64 = {
            if let activeDurationMs {
                return max(0, activeDurationMs)
            }
            if let captured = lastCompletedRideActiveElapsedMs {
                return max(0, captured)
            }
            return wallElapsedMs
        }()
        lastCompletedRideActiveElapsedMs = nil
        lastCompletedRideSessionNewHexCount = nil
        postRide.acceptedHexCount = resolvedNewHexCount
        postRide.postcardHeroHexes = resolvedNewHexCount
        postRide.durationFormatted = TraVerseUiFormatters.formatElapsed(milliseconds: resolvedDurationMs)
        postRide.elevationGainMeters = activeRide.elevationGainMeters
        postRide.rideTitle = activeRideTitleForBanner ?? atlasMap.questTitleLight
        postRide.selectedBikeId = recordedBikeId
            ?? bikeGarage.selectedBikeId
            ?? bikeGarage.bikes.first(where: { $0.bike.isDefault })?.id
            ?? bikeGarage.bikes.first?.id
        postRide.cityPercentBeforeTenths = rideStartCityPercentTenths
        postRide.postcardThemePreset = resolvedTheme.preset
        if let selectedBikeId = postRide.selectedBikeId {
            postRide.overdueMaintenanceMessage = evaluateProactiveMaintenanceAlertIfAllowed(
                forBikeId: selectedBikeId,
                stampTokens: true
            )
        } else {
            postRide.overdueMaintenanceMessage = nil
        }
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
        if hasLiveSessionNewCount {
            if resolvedNewHexCount > 0 {
                updateUnlockedTerritoryStats(unlockedHexCount: atlasMap.unlockedHexCount + resolvedNewHexCount)
            }
        } else if refreshMapCells == nil && onRefreshTerritoryStats == nil {
            updateUnlockedTerritoryStats(unlockedHexCount: max(atlasMap.unlockedHexCount, recovered.unlockedCells.count))
        }
        postRide.cityPercentAfterTenths = max(
            postRide.cityPercentBeforeTenths,
            atlasMap.unlockedPercentTenths > 0 ? atlasMap.unlockedPercentTenths : Double(atlasMap.unlockedPercent)
        )
        postRide.districtSummaryTitle = "\(atlasMap.locationTitle) · Открыто \(atlasMap.formattedUnlockedPercentRu)"
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.clearLiveRideOverlay()
        refreshTerritoryCellsOnly()
        refreshDatabaseSummary()
        refreshTerritoryDashboard()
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
            activeRide.isAutoPaused = false
            activeRide.phase = .recording
            startRideElapsedTimer()
            if phoneGuidanceRideId == nil { voiceGuidance.onRideResumed() }
            else { phoneGuidance?.update(recording: true) }
            syncLiveActivity(phase: .recording)
            appGraph?.activeRideHud.resumeRide()
        case .recording:
            pauseRideElapsedTimer()
            activeRide.isAutoPaused = false
            activeRide.phase = .paused
            activeRide.liveSpeedKmhFormatted = "0.0"
            if phoneGuidanceRideId == nil { voiceGuidance.onRidePaused() }
            else { phoneGuidance?.update(recording: false) }
            syncLiveActivity(phase: .paused)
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
        setRideVoiceGuidanceEnabled(!activeRide.isVoiceGuidanceEnabled)
    }

    public func setRideVoiceGuidanceEnabled(_ enabled: Bool) {
        activeRide.isVoiceGuidanceEnabled = enabled
        userDefaults?.set(enabled, forKey: Self.voiceGuidanceEnabledDefaultsKey)
        voiceGuidance.setVoiceEnabled(enabled)
        if !enabled { phoneGuidance?.silence() }
    }

    public func updateRideProgressScrubber(_ normalizedValue: Double) {
        guard !activeRide.isScreenLocked else { return }
        activeRide.progressFraction = min(max(normalizedValue, 0.0), 1.0)
    }

    public func finishActiveRide() {
        guard !activeRide.isScreenLocked,
              activeRide.phase == .recording || activeRide.phase == .paused else { return }
        pauseRideElapsedTimer()
        activeRide.isRerouting = false
        activeRide.errorMessage = nil
        activeRide.phase = .finalizing
        phoneGuidance?.update(recording: false)
        syncLiveActivity(phase: .finalizing)
        appGraph?.activeRideHud.finishRide()

        if appGraph != nil {
            if let completedId = activeRide.completedRideId {
                let finalElapsedMs = currentActiveRideElapsedMs()
                stopAndResetRideElapsedTimer()
                announceRideFinishedIfActive(distanceMeters: lastActiveRideDistanceMeters, newHexCount: lastActiveRideNewHexCount)
                endLiveActivity(
                    showSummaryFlash: true,
                    distanceMeters: lastActiveRideDistanceMeters,
                    elapsedMs: finalElapsedMs,
                    newHexCount: lastActiveRideNewHexCount
                )
                appGraph?.locationSession.stopBackgroundSession()
                intentForwarder?.loadPostRideSummary(rideId: completedId)
                activeRide.currentGradePercent = nil
                activeRide.climbRemainingMeters = nil
                activeRide.phase = .summary
                navigate(to: .postRideAntiCheat)
            }
            return
        }

        let finalElapsedMs = currentActiveRideElapsedMs()
        stopAndResetRideElapsedTimer()
        announceRideFinishedIfActive(distanceMeters: lastActiveRideDistanceMeters, newHexCount: lastActiveRideNewHexCount)
        endLiveActivity(
            showSummaryFlash: true,
            distanceMeters: lastActiveRideDistanceMeters,
            elapsedMs: finalElapsedMs,
            newHexCount: lastActiveRideNewHexCount
        )
        activeRide.currentGradePercent = nil
        activeRide.climbRemainingMeters = nil
        activeRide.phase = .summary
        navigate(to: .postRideAntiCheat)
    }

    private func syncLiveActivity(
        phase: RideLiveActivityPhase,
        distanceMeters: Double? = nil,
        elapsedMs: Int64? = nil,
        newHexCount: Int? = nil,
        liveSpeedMps: Double? = nil
    ) {
        guard let session = liveActivitySession else { return }
        if phase != .recording || (verifiedLiveGuidance != nil && phoneGuidance?.canPublishSystemGuidance != true) {
            verifiedLiveGuidance = nil
        }
        let resolvedDistance = distanceMeters ?? lastActiveRideDistanceMeters
        let resolvedElapsedMs = elapsedMs ?? currentActiveRideElapsedMs()
        let resolvedHexCount = newHexCount ?? lastActiveRideNewHexCount
        // B4: Always pass real live speed (currentSpeedMps * 3.6) to Live Activity, 0.0 when paused/auto-paused.
        let speedKmh: Double = {
            if phase != .recording { return 0.0 }
            if let live = liveSpeedMps ?? lastLiveSpeedMps, live.isFinite, live >= 0.0 {
                return live * 3.6
            }
            return 0.0
        }()
        liveActivityController.startOrUpdate(
            session: session,
            phase: phase,
            elapsedActiveMs: resolvedElapsedMs,
            distanceMeters: resolvedDistance,
            speedKmh: speedKmh,
            newHexCount: resolvedHexCount,
            guidance: verifiedLiveGuidance
        )
    }

    private func endLiveActivity(
        showSummaryFlash: Bool,
        distanceMeters: Double? = nil,
        elapsedMs: Int64? = nil,
        newHexCount: Int? = nil
    ) {
        let finalState: RideLiveActivityState?
        if showSummaryFlash {
            let resolvedDistance = distanceMeters ?? lastActiveRideDistanceMeters
            let resolvedElapsedMs = elapsedMs ?? currentActiveRideElapsedMs()
            let resolvedHexCount = newHexCount ?? lastActiveRideNewHexCount
            let speedKmh: Double = resolvedElapsedMs > 0
                ? (max(0.0, resolvedDistance) / 1_000.0) / (Double(resolvedElapsedMs) / 3_600_000.0)
                : 0.0
            finalState = RideLiveActivityTelemetryFormatter.makeState(
                phase: .finalizing,
                elapsedActiveMs: resolvedElapsedMs,
                nowEpochMs: voiceClockEpochMs(),
                distanceMeters: resolvedDistance,
                speedKmh: speedKmh,
                newHexCount: resolvedHexCount,
                maneuverSymbol: .arrive
            )
        } else {
            finalState = nil
        }
        liveActivitySession = nil
        verifiedLiveGuidance = nil
        recordingRideId = nil
        liveActivityController.end(finalState: finalState, showSummaryFlash: showSummaryFlash)
    }

    private func announceRideFinishedIfActive(distanceMeters: Double, newHexCount: Int) {
        guard hasActiveVoiceRideSession else { return }
        hasActiveVoiceRideSession = false
        voiceGuidance.onRideFinished(distanceMeters: distanceMeters, newHexCount: newHexCount)
    }

    public func notifyCompletedRideAvailable(
        rideId: String,
        distanceMeters: Double? = nil,
        newHexCount: Int? = nil
    ) {
        guard activeRide.completedRideId != rideId else { return }
        if let recordingRideId, recordingRideId != rideId { return }
        stopPhoneGuidance()
        let finalElapsedMs = currentActiveRideElapsedMs()
        lastCompletedRideActiveElapsedMs = finalElapsedMs
        lastCompletedRideSessionNewHexCount = newHexCount ?? lastActiveRideNewHexCount
        stopAndResetRideElapsedTimer()
        let finalDistance = distanceMeters ?? lastActiveRideDistanceMeters
        let finalHexes = newHexCount ?? lastActiveRideNewHexCount
        announceRideFinishedIfActive(
            distanceMeters: finalDistance,
            newHexCount: finalHexes
        )
        endLiveActivity(
            showSummaryFlash: true,
            distanceMeters: finalDistance,
            elapsedMs: finalElapsedMs,
            newHexCount: finalHexes
        )
        activeRide.completedRideId = rideId
        activeRide.phase = .summary
        activeRide.isRerouting = false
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
        refreshTerritoryDashboard()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudActiveNight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: .postRideAntiCheat)
        }
    }

    public func notifyRideDiscardedEmpty(rideId: String? = nil) {
        if let managed = phoneGuidanceRideId, let rideId, managed != rideId { return }
        stopPhoneGuidance()
        stopAndResetRideElapsedTimer()
        lastCompletedRideActiveElapsedMs = nil
        lastCompletedRideSessionNewHexCount = nil
        hasActiveVoiceRideSession = false
        voiceGuidance.onRideDiscarded()
        endLiveActivity(showSummaryFlash: false)
        activeRide.phase = .idle
        activeRide.isRerouting = false
        activeRide.completedRideId = nil
        activeRide.errorMessage = nil
        appGraph?.locationSession.stopBackgroundSession()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudActiveNight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: preferredAtlasRoute)
        }
    }

    public func notifyRideStartFailed(message: String) {
        stopPhoneGuidance()
        stopAndResetRideElapsedTimer()
        hasActiveVoiceRideSession = false
        voiceGuidance.onRideDiscarded()
        endLiveActivity(showSummaryFlash: false)
        activeRide.phase = .idle
        activeRide.isRerouting = false
        activeRide.completedRideId = nil
        activeRide.errorMessage = message
        appGraph?.locationSession.stopBackgroundSession()
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudActiveNight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: preferredAtlasRoute)
        }
        atlasMap.errorMessage = message
    }

    public func notifyRideFinalizationFailed(
        message: String,
        rideId: String? = nil,
        locationAlreadyStopped: Bool = false
    ) {
        if let managed = phoneGuidanceRideId, let rideId, managed != rideId { return }
        stopPhoneGuidance()
        stopAndResetRideElapsedTimer()
        hasActiveVoiceRideSession = false
        voiceGuidance.onRideDiscarded()
        endLiveActivity(showSummaryFlash: false)
        activeRide.phase = .idle
        activeRide.isRerouting = false
        activeRide.completedRideId = nil
        activeRide.errorMessage = message
        if !locationAlreadyStopped {
            appGraph?.locationSession.stopBackgroundSession()
        }
        if currentRoute == .rideHudActiveSunlight || currentRoute == .rideHudActiveNight || currentRoute == .rideHudGpsLostTunnel {
            navigate(to: preferredAtlasRoute)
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
        refreshPostcardAtlasCoverage()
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
        navigate(to: preferredAtlasRoute)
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
                    refreshTerritoryDashboard()
                    refreshRideHistory()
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
        privacyZone.statusMessage = nil
    }

    public func selectPrivacyZoneCenter(_ center: RedactedGeoPoint) {
        if privacyZone.isExistingZoneCenterLocked {
            privacyZone.errorMessage = "Центр сохранённой зоны зафиксирован для защиты адреса. Можно изменить радиус или удалить и создать зону заново."
            return
        }
        privacyZone.selectedCenter = center
        privacyZone.errorMessage = nil
        privacyZone.statusMessage = nil
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.setPrivacyZonePreviewCenter(center)
    }

    public func handlePrivacyZoneCameraCenterChanged(_ center: RedactedGeoPoint) {
        guard !privacyZone.isExistingZoneCenterLocked else { return }
        privacyZone.selectedCenter = center
        privacyZone.errorMessage = nil
    }

    @discardableResult
    public func deleteActivePrivacyZone() -> Bool {
        guard let zoneId = privacyZone.editingZoneId else { return false }
        revokePhoneGuidance()
        let deleted: Bool
        if let onDeletePrivacyZone {
            deleted = onDeletePrivacyZone(zoneId)
        } else if let forwarder = intentForwarder {
            deleted = forwarder.deletePrivacyZone(zoneId: zoneId)
        } else {
            deleted = true
        }
        guard deleted else {
            privacyZone.errorMessage = "Не удалось удалить зону приватности."
            return false
        }
        privacyZone.editingZoneId = nil
        privacyZone.isExistingZoneCenterLocked = false
        privacyZone.selectedCenter = nil
        privacyZone.activeZoneCount = max(0, privacyZone.activeZoneCount - 1)
        atlasMap.privacyZoneMasked = privacyZone.activeZoneCount > 0
        postRide.activePrivacyZoneCount = privacyZone.activeZoneCount
        if privacyZone.activeZoneCount == 0 {
            postRide.privacyZoneRadiusMeters = nil
        }
        privacyZone.errorMessage = nil
        privacyZone.statusMessage = "Зона удалена — выберите новое место на карте"
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.setPrivacyZonePreviewCenter(nil)
        refreshDatabaseSummary()
        return true
    }

    public func beginAddingNewPrivacyZone() {
        if !effectiveHasProAccess && privacyZone.activeZoneCount >= 1 {
            privacyZone.errorMessage = nil
            privacyZone.statusMessage = nil
            navigate(to: .paywallProOffer)
            return
        }
        privacyZone.editingZoneId = nil
        privacyZone.isExistingZoneCenterLocked = false
        privacyZone.selectedCenter = nil
        privacyZone.errorMessage = nil
        privacyZone.statusMessage = nil
        (mapViewportProvider as? LiveMapLibreViewportProvider)?.setPrivacyZonePreviewCenter(nil)
    }

    public func savePrivacyZone() {
        // INVARIANT: ADR-004 — Free tier allows 1 Privacy Zone (editing that existing zone remains allowed); adding a 2nd+ zone requires Pro.
        if !effectiveHasProAccess && privacyZone.activeZoneCount >= 1 && !privacyZone.isExistingZoneCenterLocked {
            privacyZone.errorMessage = nil
            privacyZone.statusMessage = nil
            navigate(to: .paywallProOffer)
            return
        }

        privacyZone.errorMessage = nil
        privacyZone.statusMessage = nil
        revokePhoneGuidance()
        privacyZone.isSaving = true
        defer { privacyZone.isSaving = false }

        let isUpdatingExisting = privacyZone.isExistingZoneCenterLocked && privacyZone.activeZoneCount >= 1
        let targetZoneId = isUpdatingExisting ? privacyZone.editingZoneId : nil

        if let forwarder = intentForwarder {
            let saveResult = forwarder.savePrivacyZoneReturningId(
                name: privacyZone.zoneName,
                radiusMeters: Double(privacyZone.radiusMeters),
                center: privacyZone.selectedCenter,
                updateExisting: isUpdatingExisting,
                targetZoneId: targetZoneId
            )
            guard saveResult.saved else {
                privacyZone.errorMessage = privacyZone.selectedCenter == nil
                    ? "Выберите центр Privacy Zone на карте перед сохранением."
                    : "Не удалось сохранить Privacy Zone."
                return
            }
            if !isUpdatingExisting {
                privacyZone.activeZoneCount += 1
            }
            if let savedZoneId = saveResult.zoneId {
                privacyZone.editingZoneId = savedZoneId
                isAwaitingCreatedPrivacyZoneSync = false
                pendingCreatedPrivacyZoneName = nil
                knownPrivacyZoneIds.insert(savedZoneId)
            } else if !isUpdatingExisting {
                // INVARIANT: CreateZone completes asynchronously in KMP; wait for the next emitted zones snapshot instead of binding to a stale zone ID.
                privacyZone.editingZoneId = nil
                isAwaitingCreatedPrivacyZoneSync = true
                knownPrivacyZoneIdsBeforeCreate = knownPrivacyZoneIds
                pendingCreatedPrivacyZoneName = privacyZone.zoneName
            }
            privacyZone.isExistingZoneCenterLocked = true
            atlasMap.privacyZoneMasked = true
            postRide.activePrivacyZoneCount = privacyZone.activeZoneCount
            postRide.privacyZoneRadiusMeters = privacyZone.radiusMeters
            privacyZone.statusMessage = "Зона «\(privacyZone.zoneName)» сохранена (\(privacyZone.formattedRadiusLower))"
            refreshDatabaseSummary()
            return
        }

        if appGraph != nil {
            privacyZone.errorMessage = "Адаптер сохранения зоны приватности не подключён."
            return
        }

        if !isUpdatingExisting {
            privacyZone.activeZoneCount += 1
        }
        privacyZone.isExistingZoneCenterLocked = true
        atlasMap.privacyZoneMasked = true
        postRide.activePrivacyZoneCount = privacyZone.activeZoneCount
        postRide.privacyZoneRadiusMeters = privacyZone.radiusMeters
        privacyZone.statusMessage = "Зона «\(privacyZone.zoneName)» сохранена (\(privacyZone.formattedRadiusLower))"
    }

    public func savePrivacyZoneAndOpenGarage() {
        savePrivacyZone()
    }

    public func applyObservedPrivacyZones(
        _ zones: [ObservedPrivacyZoneSnapshot],
        canCreateMore: Bool,
        isLoading: Bool = false,
        isSaving: Bool = false,
        errorMessage: String? = nil
    ) {
        privacyZone.isLoading = isLoading
        privacyZone.isSaving = isSaving
        privacyZone.activeZoneCount = zones.count
        privacyZone.canCreateMore = canCreateMore

        let selected: ObservedPrivacyZoneSnapshot? = {
            if isAwaitingCreatedPrivacyZoneSync {
                let newlyAdded = zones.filter { !knownPrivacyZoneIdsBeforeCreate.contains($0.id) }
                if let exactByName = newlyAdded.last(where: { $0.name == pendingCreatedPrivacyZoneName }) {
                    return exactByName
                }
                if let lastNew = newlyAdded.last {
                    return lastNew
                }
                return nil
            }
            if let editingId = privacyZone.editingZoneId,
               let match = zones.first(where: { $0.id == editingId }) {
                return match
            }
            if !privacyZone.isExistingZoneCenterLocked && privacyZone.selectedCenter != nil {
                return nil
            }
            return zones.first
        }()

        knownPrivacyZoneIds = Set(zones.map(\.id))

        if let selected {
            isAwaitingCreatedPrivacyZoneSync = false
            pendingCreatedPrivacyZoneName = nil
            privacyZone.editingZoneId = selected.id
            privacyZone.isExistingZoneCenterLocked = true
            privacyZone.zoneName = selected.name
            privacyZone.radiusMeters = max(
                PrivacyZoneUiSnapshot.minHomeRadiusMeters,
                min(PrivacyZoneUiSnapshot.maxRadiusMeters, Int(selected.radiusMeters.rounded()))
            )
            postRide.privacyZoneRadiusMeters = privacyZone.radiusMeters
            privacyZone.selectedCenter = RedactedGeoPoint(
                latDeg: selected.centerLatDeg,
                lonDeg: selected.centerLonDeg
            )
        } else if zones.isEmpty && !isAwaitingCreatedPrivacyZoneSync {
            privacyZone.editingZoneId = nil
            privacyZone.isExistingZoneCenterLocked = false
            postRide.privacyZoneRadiusMeters = nil
        }
        privacyZone.errorMessage = errorMessage
    }

    // MARK: - Multi-Pack Region Manager (v1.1-A)

    public func configureRegionPackCatalog(
        entries: [RegionPackCatalogEntry],
        installedPackIds: Set<String>,
        activePackId: String?,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) {
        let baseItems: [RegionPackManagerItemSnapshot]
        if entries.isEmpty {
            baseItems = RegionPackManagerSnapshot.defaultFallbackPacks
        } else {
            var seen = Set<String>()
            var merged: [RegionPackManagerItemSnapshot] = []
            for entry in entries where seen.insert(entry.packId).inserted {
                merged.append(
                    RegionPackManagerItemSnapshot(
                        packId: entry.packId,
                        displayName: entry.displayName,
                        sizeBytes: entry.totalBytes,
                        hexCount: entry.hexCount,
                        epoch: entry.epoch
                    )
                )
            }
            for fallback in RegionPackManagerSnapshot.defaultFallbackPacks where seen.insert(fallback.packId).inserted {
                merged.append(fallback)
            }
            baseItems = merged
        }

        let resolvedActiveId = activePackId.flatMap { installedPackIds.contains($0) ? $0 : nil }
            ?? installedPackIds.sorted().first
        // An activation also refreshes this catalog. Never retry a failed initial assignment on “Select”.
        if !attemptedInitialHome, let resolvedActiveId, regionPackManager.downloadingPackId == nil {
            attemptedInitialHome = true
            if regionPackManager.homePackId == nil, regionQuotaRestored, quotaStore != nil,
               let map = mapViewportProvider as? LiveMapLibreViewportProvider,
               map.isUsableInstalledPack(resolvedActiveId) {
                persistRegionPackQuota(homeId: resolvedActiveId,
                                       switchMs: regionPackManager.lastHomePackSwitchEpochMs,
                                       maxClock: regionPackManager.maxSeenWallClockMs)
            }
        }
        let homeId = regionPackManager.homePackId
        let downloadingId = regionPackManager.downloadingPackId
        let existingProgress = Dictionary(
            uniqueKeysWithValues: regionPackManager.packs.map { ($0.packId, $0.downloadFraction) }
        )

        regionPackManager.activePackId = resolvedActiveId
        regionPackManager.packs = baseItems.map { item in
            let isDownloaded = installedPackIds.contains(item.packId)
            let isDownloading = downloadingId == item.packId
            return RegionPackManagerItemSnapshot(
                packId: item.packId,
                displayName: item.displayName,
                sizeBytes: item.sizeBytes,
                hexCount: item.hexCount,
                epoch: item.epoch,
                isDownloaded: isDownloaded,
                isActive: isDownloaded && item.packId == resolvedActiveId,
                isHomePack: item.packId == homeId,
                isDownloading: isDownloading,
                downloadFraction: isDownloading ? (existingProgress[item.packId] ?? 0.0) : (isDownloaded ? 1.0 : 0.0)
            )
        }
        refreshRegionPackQuotaBanner(nowEpochMs: nowEpochMs)
    }

    private func invalidateRelease() {
        releaseRefresh = UUID()
        releaseOffer = nil
        releasePermit?.cancel()
    }

    func refreshManagedRelease() async {
        guard releasePermit == nil else { return }
        invalidateRelease()
        let request = releaseRefresh
        guard !activeRide.isRideActive, let id = regionPackManager.activePackId,
              regionPackManager.downloadingPackId == nil,
              let loader = regionPackDownloadPort as? LiveRegionPackDownloadAdapter else { return }
        let offer = try? await loader.updateOffer(for: id)
        guard !Task.isCancelled, request == releaseRefresh, regionPackManager.activePackId == id,
              regionPackManager.downloadingPackId == nil, !activeRide.isRideActive else { return }
        releaseOffer = offer
    }

    func confirmManagedRelease(_ offer: RegionPackUpdateOffer) async {
        let id = offer.target.entry.packId
        guard releaseOffer == offer, releasePermit == nil, regionPackManager.downloadingPackId == nil,
              !activeRide.isRideActive, regionPackManager.activePackId == id,
              let loader = regionPackDownloadPort as? LiveRegionPackDownloadAdapter else { return }
        let permit = PackUpdatePermit(offer)
        releaseOffer = nil
        releasePermit = permit
        regionPackManager.errorMessage = nil
        regionPackManager.downloadingPackId = id
        updateManagedPackItem(packId: id) { $0.isDownloading = true; $0.downloadFraction = 0 }
        defer {
            releasePermit = nil
            regionPackManager.downloadingPackId = nil
            updateManagedPackItem(packId: id) { $0.isDownloading = false; $0.downloadFraction = 1 }
        }
        do {
            try await withTaskCancellationHandler {
                try await loader.replace(permit) { [weak self] value in
                    Task { @MainActor in
                        guard let self, self.releasePermit === permit else { return }
                        self.updateManagedPackItem(packId: id) { $0.downloadFraction = value }
                    }
                }
            } onCancel: { permit.cancel() }
            if regionPackManager.activePackId == id {
                await onManagedReleaseInstalled?(offer.target.entry)
            }
        } catch {
            if !(error is CancellationError) {
                regionPackManager.errorMessage = "Не удалось обновить карту. Проверьте доступную версию."
            }
        }
    }

    public func downloadManagedRegionPack(
        packId: String,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) async {
        // A delayed download tap must not override a subsequent explicit selection.
        guard !regionPackManager.packs.contains(where: { $0.packId == packId && $0.isDownloaded }) else { return }
        regionPackManager.errorMessage = nil
        guard regionPackManager.downloadingPackId == nil else {
            if regionPackManager.downloadingPackId != packId {
                regionPackManager.errorMessage = "Дождитесь завершения текущей загрузки или отмените её."
            }
            return
        }
        if quotaStore != nil {
            restoreRegionPackQuotaWithKeychainMigration(recordClock: nowEpochMs)
            guard regionQuotaRestored else { return }
        } else {
            guard persistRegionPackQuota(homeId: regionPackManager.homePackId,
                                         switchMs: regionPackManager.lastHomePackSwitchEpochMs,
                                         maxClock: max(nowEpochMs, regionPackManager.maxSeenWallClockMs)) else { return }
        }
        let effectiveNow = regionPackManager.maxSeenWallClockMs

        let hasPro = effectiveHasProAccess
        if !hasPro && regionPackManager.downloadedPackCount >= RegionPackManagerSnapshot.freeMaxDownloadedPacks {
            refreshRegionPackQuotaBanner(nowEpochMs: effectiveNow)
            navigate(to: .paywallProOffer)
            return
        }

        var pendingHomeId = regionPackManager.homePackId
        var pendingSwitchEpochMs = regionPackManager.lastHomePackSwitchEpochMs
        if !hasPro {
            if let currentHome = regionPackManager.homePackId, currentHome != packId {
                if let lastSwitch = regionPackManager.lastHomePackSwitchEpochMs {
                    let elapsed = effectiveNow - lastSwitch
                    if elapsed < RegionPackManagerSnapshot.homePackSwitchCooldownMs {
                        let remainingMs = RegionPackManagerSnapshot.homePackSwitchCooldownMs - elapsed
                        let days = Int(max(1, (remainingMs + RegionPackManagerSnapshot.dayMs - 1) / RegionPackManagerSnapshot.dayMs))
                        regionPackManager.homePackCooldownDaysRemaining = days
                        regionPackManager.freeLimitBannerMessage =
                            "Смена домашнего региона на Free доступна через \(days) дн. Свой домашний пак можно перекачать бесплатно, или откройте безлимит в TraVerse Pro."
                        navigate(to: .paywallProOffer)
                        return
                    }
                }
                pendingHomeId = packId
                pendingSwitchEpochMs = effectiveNow
            } else if regionPackManager.homePackId == nil {
                pendingHomeId = packId
            }
        } else if regionPackManager.homePackId == nil {
            pendingHomeId = packId
        }

        regionPackManager.downloadingPackId = packId
        updateManagedPackItem(packId: packId) { item in
            item.isDownloading = true
            item.downloadFraction = 0.0
        }

        let task = Task<Void, Never> { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.regionPackManager.downloadingPackId == packId {
                    self.regionPackManager.downloadingPackId = nil
                }
                self.updateManagedPackItem(packId: packId) { item in
                    item.isDownloading = false
                }
            }

            do {
                let completed: Bool
                if let handler = self.onDownloadManagedRegionPack {
                    completed = try await handler(packId) { [weak self] fraction in
                        self?.updateManagedPackItem(packId: packId) { item in
                            item.isDownloading = true
                            item.downloadFraction = min(max(fraction, 0.0), 1.0)
                        }
                    }
                } else if let downloadPort = self.regionPackDownloadPort {
                    let res = try await downloadPort.resumeDownload(packName: packId)
                    completed = res.isComplete
                    if completed, let onInstalled = self.onRegionPackInstalled {
                        await onInstalled(packId)
                    }
                } else {
                    completed = true
                }

                guard !Task.isCancelled else { return }
                if completed {
                    // A later manual activation must not retry a failed Home write during catalog sync.
                    self.attemptedInitialHome = true
                    self.persistRegionPackQuota(homeId: pendingHomeId,
                                                switchMs: pendingSwitchEpochMs,
                                                maxClock: effectiveNow)
                    self.regionPackManager.activePackId = packId
                    self.regionPackManager.packs = self.regionPackManager.packs.map { item in
                        var copy = item
                        if copy.packId == packId {
                            copy.isDownloaded = true
                            copy.downloadFraction = 1.0
                        }
                        copy.isActive = copy.isDownloaded && copy.packId == packId
                        copy.isHomePack = copy.packId == self.regionPackManager.homePackId
                        return copy
                    }
                    if let installedItem = self.regionPackManager.packs.first(where: { $0.packId == packId }) {
                        self.atlasMap.activePackName = installedItem.displayName
                        self.atlasMap.activePackSizeLabel = installedItem.sizeLabel
                        self.atlasMap.activeDownloadProgress = 1.0
                    }
                    self.refreshRegionPackQuotaBanner(nowEpochMs: effectiveNow)
                }
            } catch is CancellationError {
                return
            } catch {
                self.regionPackManager.errorMessage = "Не удалось скачать регион. Проверьте сеть и повторите попытку."
            }
        }
        managedPackDownloadTask = task
        await task.value
    }

    public func cancelManagedRegionPackDownload(packId: String) {
        guard regionPackManager.downloadingPackId == packId else { return }
        if let releasePermit {
            releasePermit.cancel()
            return
        }
        onCancelManagedRegionPackDownload?(packId)
        managedPackDownloadTask?.cancel()
        managedPackDownloadTask = nil
        regionPackManager.downloadingPackId = nil
        updateManagedPackItem(packId: packId) { item in
            item.isDownloading = false
            item.downloadFraction = 0.0
        }
    }

    public func setManagedHomeRegionPack(packId: String) {
        regionPackManager.errorMessage = nil
        guard regionPackManager.downloadingPackId == nil,
              regionPackManager.packs.contains(where: { $0.packId == packId && $0.isDownloaded && !$0.isDownloading }),
              let map = mapViewportProvider as? LiveMapLibreViewportProvider,
              map.isUsableInstalledPack(packId) else {
            regionPackManager.errorMessage = "Выберите доступный скачанный регион."
            return
        }
        if !regionQuotaRestored { restoreRegionPackQuotaWithKeychainMigration() }
        guard regionQuotaRestored, let quotaStore else {
            regionPackManager.errorMessage = Self.regionQuotaError
            return
        }
        do {
            let outcome = try quotaStore.switchHomeRegionPack(
                accessState: effectiveHasProAccess ? .proActive : .free,
                newPackId: packId,
                expectedCurrentPackId: regionPackManager.homePackId
            )
            switch outcome {
            case .switched(let state):
                applyConfirmedRegionQuota(state)
            case .cooldownActive(let state, _):
                applyConfirmedRegionQuota(state)
                regionPackManager.errorMessage = "На Free домашний регион можно менять раз в 30 дней."
            }
        } catch {
            regionQuotaRestored = false
            regionPackManager.errorMessage = Self.regionQuotaError
        }
    }

    public func activateManagedRegionPack(packId: String) async {
        guard let target = regionPackManager.packs.first(where: { $0.packId == packId }),
              target.isDownloaded else {
            regionPackManager.errorMessage = "Регион ещё не скачан на устройство."
            return
        }
        let handler = onActivateManagedRegionPack
        if let handler {
            let ok = await handler(packId)
            guard ok else {
                regionPackManager.errorMessage = "Не удалось переключить активный регион."
                return
            }
        }
        regionPackManager.activePackId = packId
        regionPackManager.packs = regionPackManager.packs.map { item in
            var copy = item
            copy.isActive = copy.isDownloaded && copy.packId == packId
            return copy
        }
        atlasMap.activePackName = target.displayName
        atlasMap.activePackSizeLabel = target.sizeLabel
        // The live handler validates the title against the mounted manifest, unlike the catalog row.
        if handler == nil { atlasMap.locationTitle = target.displayName }
        atlasMap.activeDownloadProgress = 1.0
    }

    public func deleteManagedRegionPack(
        packId: String,
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) async {
        // INVARIANT: capture active state BEFORE awaiting onDeleteManagedRegionPack because the handler may resync regionPackManager.activePackId before mounting a fallback pack.
        let wasDeletingActive = (regionPackManager.activePackId == packId)
        if regionPackManager.downloadingPackId == packId {
            cancelManagedRegionPackDownload(packId: packId)
        }
        if let handler = onDeleteManagedRegionPack {
            let deleted = await handler(packId)
            guard deleted else {
                regionPackManager.errorMessage = "Не удалось удалить файлы региона с диска."
                return
            }
        }

        // INVARIANT: ADR-004 §2.3 anti-abuse — deleting pack files clears isDownloaded only;
        // homePackId and lastHomePackSwitchEpochMs MUST remain preserved.
        regionPackManager.packs = regionPackManager.packs.map { item in
            var copy = item
            if copy.packId == packId {
                copy.isDownloaded = false
                copy.isActive = false
                copy.downloadFraction = 0.0
            }
            return copy
        }

        if wasDeletingActive || regionPackManager.activePackId == packId {
            if let fallback = regionPackManager.packs.first(where: \.isDownloaded) {
                let mountedFallbackId = (mapViewportProvider as? LiveMapLibreViewportProvider)?
                    .basemap?
                    .deletingLastPathComponent()
                    .lastPathComponent
                let alreadyMountedOnViewport = (mountedFallbackId == fallback.packId)
                if !alreadyMountedOnViewport {
                    await activateManagedRegionPack(packId: fallback.packId)
                } else {
                    regionPackManager.activePackId = fallback.packId
                    regionPackManager.packs = regionPackManager.packs.map { item in
                        var copy = item
                        copy.isActive = copy.isDownloaded && copy.packId == fallback.packId
                        return copy
                    }
                }
            } else {
                regionPackManager.activePackId = nil
                atlasMap.activePackName = "Глобальная карта z0–z6"
                atlasMap.locationTitle = "Атлас"
                atlasMap.activePackSizeLabel = "2.2 МБ"
                atlasMap.activeDownloadProgress = 0.0
                (mapViewportProvider as? LiveMapLibreViewportProvider)?.unmountInstalledPack()
            }
        }
        refreshRegionPackQuotaBanner(nowEpochMs: nowEpochMs)
    }

    public func refreshRegionPackQuotaBanner(
        nowEpochMs: Int64 = Int64(Date().timeIntervalSince1970 * 1_000.0)
    ) {
        if effectiveHasProAccess {
            regionPackManager.homePackCooldownDaysRemaining = nil
            regionPackManager.freeLimitBannerMessage = nil
            return
        }
        let effectiveNow = max(max(0, nowEpochMs), regionPackManager.maxSeenWallClockMs)
        var cooldownDays: Int?
        if let lastSwitch = regionPackManager.lastHomePackSwitchEpochMs {
            let elapsed = effectiveNow - lastSwitch
            if elapsed < RegionPackManagerSnapshot.homePackSwitchCooldownMs {
                let remainingMs = RegionPackManagerSnapshot.homePackSwitchCooldownMs - elapsed
                cooldownDays = Int(max(1, (remainingMs + RegionPackManagerSnapshot.dayMs - 1) / RegionPackManagerSnapshot.dayMs))
            }
        }
        regionPackManager.homePackCooldownDaysRemaining = cooldownDays
        if let cooldownDays {
            regionPackManager.freeLimitBannerMessage =
                "Смена домашнего региона на Free доступна через \(cooldownDays) дн. Свой домашний пак можно перекачать бесплатно, или откройте безлимит в TraVerse Pro."
        } else if regionPackManager.downloadedPackCount >= RegionPackManagerSnapshot.freeMaxDownloadedPacks {
            regionPackManager.freeLimitBannerMessage =
                "Free: 1 скачанный регион одновременно. Удалите текущий (смена раз в 30 дн.) или откройте безлимит в TraVerse Pro."
        } else {
            regionPackManager.freeLimitBannerMessage = nil
        }
    }

    private func updateManagedPackItem(packId: String, mutate: (inout RegionPackManagerItemSnapshot) -> Void) {
        regionPackManager.packs = regionPackManager.packs.map { item in
            guard item.packId == packId else { return item }
            var copy = item
            mutate(&copy)
            return copy
        }
    }

    private func applyConfirmedRegionQuota(_ state: KeychainQuotaState) {
        regionPackManager.homePackId = state.homeRegionPackId
        regionPackManager.lastHomePackSwitchEpochMs = state.lastHomePackSwitchEpochMs
        regionPackManager.maxSeenWallClockMs = state.maxSeenWallClockMs
        regionPackManager.packs = regionPackManager.packs.map { item in
            var copy = item
            copy.isHomePack = copy.packId == state.homeRegionPackId
            return copy
        }
        let now = quotaStore?.effectiveNow(maxSeenWallClockMs: state.maxSeenWallClockMs) ?? state.maxSeenWallClockMs
        refreshRegionPackQuotaBanner(nowEpochMs: now)
    }

    private func restoreRegionPackQuotaWithKeychainMigration(recordClock: Int64? = nil) {
        do {
            let legacyHomeId = userDefaults?.string(forKey: Self.homePackQuotaIdDefaultsKey)
            let legacySwitch = (userDefaults?.object(forKey: Self.homePackSwitchEpochDefaultsKey) as? NSNumber)?.int64Value
            let legacyClock = (userDefaults?.object(forKey: Self.homePackMaxWallClockDefaultsKey) as? NSNumber)?.int64Value ?? 0
            var state = KeychainQuotaState(homeRegionPackId: legacyHomeId, lastHomePackSwitchEpochMs: legacySwitch,
                                           maxSeenWallClockMs: legacyClock)
            if let quotaStore {
                let hasLegacy = legacyHomeId != nil || legacySwitch != nil || legacyClock > 0
                let knownHome = regionPackManager.homePackId
                let clockFloor = max(regionPackManager.maxSeenWallClockMs, legacyClock, recordClock ?? 0)
                if hasLegacy || recordClock != nil {
                    state = try quotaStore.updateQuotaState { current in
                        guard knownHome == nil || current.homeRegionPackId != nil else {
                            throw KeychainBackingError.staleHome
                        }
                        current.homeRegionPackId = current.homeRegionPackId ?? legacyHomeId
                        current.lastHomePackSwitchEpochMs = current.lastHomePackSwitchEpochMs ?? legacySwitch
                        current.maxSeenWallClockMs = max(current.maxSeenWallClockMs, clockFloor)
                    }
                    if hasLegacy {
                        userDefaults?.removeObject(forKey: Self.homePackQuotaIdDefaultsKey)
                        userDefaults?.removeObject(forKey: Self.homePackSwitchEpochDefaultsKey)
                        userDefaults?.removeObject(forKey: Self.homePackMaxWallClockDefaultsKey)
                    }
                } else {
                    state = try quotaStore.readQuotaState() ?? KeychainQuotaState()
                    guard knownHome == nil || state.homeRegionPackId != nil else { throw KeychainBackingError.staleHome }
                }
            }
            applyConfirmedRegionQuota(state)
            regionQuotaRestored = true
        } catch {
            regionQuotaRestored = false
            regionPackManager.errorMessage = Self.regionQuotaError
        }
    }

    @discardableResult
    private func persistRegionPackQuota(homeId: String?, switchMs: Int64?, maxClock: Int64) -> Bool {
        guard regionQuotaRestored else {
            regionPackManager.errorMessage = Self.regionQuotaError
            return false
        }
        var highWater = maxClock
        if let quotaStore {
            do {
                let expectedHome = regionPackManager.homePackId
                let saved = try quotaStore.updateQuotaState { state in
                    guard state.homeRegionPackId == expectedHome else { throw KeychainBackingError.staleHome }
                    state.homeRegionPackId = homeId
                    state.lastHomePackSwitchEpochMs = switchMs
                    state.maxSeenWallClockMs = maxClock
                }
                highWater = saved.maxSeenWallClockMs
            } catch {
                regionQuotaRestored = false
                regionPackManager.errorMessage = Self.regionQuotaError
                return false
            }
        } else if let defaults = userDefaults {
            if let homeId { defaults.set(homeId, forKey: Self.homePackQuotaIdDefaultsKey) }
            if let switchMs { defaults.set(NSNumber(value: switchMs), forKey: Self.homePackSwitchEpochDefaultsKey) }
            defaults.set(NSNumber(value: highWater), forKey: Self.homePackMaxWallClockDefaultsKey)
        }
        regionPackManager.homePackId = homeId
        regionPackManager.lastHomePackSwitchEpochMs = switchMs
        regionPackManager.maxSeenWallClockMs = highWater
        return true
    }

    public func selectGarageTab(_ selection: TvPillSelection) {
        bikeGarage.selectedTab = (selection == .left) ? .maintenance : .rides
    }

    public func applyGarageBikes(_ items: [PersistedBikeWithMileage]) {
        bikeGarage.bikes = items
        bikeGarage.bikeCount = items.count
        if let activeBikeFilterId = rideHistory.bikeFilterId,
           !items.contains(where: { $0.id == activeBikeFilterId }) {
            rideHistory.bikeFilterId = nil
            rideHistory.recomputeFilteredTotals()
        }
        guard !items.isEmpty else {
            let fallbackProfile = selectedOnboardingRidingStyle
            bikeGarage.selectedBikeId = nil
            onSelectActiveGarageBike?(nil)
            bikeGarage.bikeName = "Мой велосипед"
            bikeGarage.valhallaProfile = fallbackProfile
            bikeGarage.valhallaProfileSubtitle = "Valhalla: \(fallbackProfile.displayName) · По умолч."
            bikeGarage.valhallaProfileTag = fallbackProfile.upperTag
            bikeGarage.totalDistanceLabel = "0 КМ"
            bikeGarage.rideCount = 0
            bikeGarage.chainKmCurrent = 0
            bikeGarage.chainKmLimit = 300
            bikeGarage.padsKmCurrent = 0
            bikeGarage.padsKmLimit = 1500
            return
        }
        let active: PersistedBikeWithMileage
        if let selectedId = bikeGarage.selectedBikeId,
           let matched = items.first(where: { $0.id == selectedId }) {
            active = matched
        } else {
            active = items.first(where: { $0.bike.isDefault }) ?? items[0]
        }
        applySelectedGarageBike(active)
    }

    public func selectGarageBike(id: String) {
        guard let matched = bikeGarage.bikes.first(where: { $0.id == id }) else { return }
        applySelectedGarageBike(matched)
    }

    public func openCreateBikeScreen() {
        guard canCreateAdditionalGarageBike else {
            navigate(to: .paywallProOffer)
            return
        }
        bikeGarage.editingBikeId = nil
        bikeGarage.editingBikeIsCreating = true
        navigate(to: .garageEditBike)
    }

    public func openEditBikeScreen() {
        guard bikeGarage.bikeCount > 0 || !bikeGarage.bikes.isEmpty else {
            openCreateBikeScreen()
            return
        }
        let currentBikeId = bikeGarage.bikes.first(where: { $0.id == bikeGarage.selectedBikeId })?.id ?? bikeGarage.selectedBikeId
        bikeGarage.editingBikeId = currentBikeId
        bikeGarage.editingBikeIsCreating = false
        navigate(to: .garageEditBike)
    }

    @discardableResult
    public func switchActiveBikeValhallaProfile(_ profile: BikeValhallaProfile) -> Bool {
        let previousProfile = bikeGarage.valhallaProfile
        guard previousProfile != profile else { return true }
        let saved = applyRidingStyleSelection(profile, forceRecompute: false)
        if saved
            && !atlasMap.isManualRouteBuilderActive
            && atlasMap.manualSelectedHexes.isEmpty
            && atlasMap.exactWaypoints.isEmpty
            && atlasMap.smartLoopSectorTitle == nil {
            regenerateQuest()
        }
        return saved
    }

    @discardableResult
    private func applyRidingStyleSelection(_ profile: BikeValhallaProfile, forceRecompute: Bool) -> Bool {
        let previousProfile = bikeGarage.valhallaProfile
        selectedOnboardingRidingStyle = profile
        userDefaults?.set(profile.rawValue, forKey: Self.onboardingRidingStyleDefaultsKey)
        onOnboardingRidingStyleChanged?(profile)
        let currentItem = bikeGarage.bikes.first(where: { $0.id == bikeGarage.selectedBikeId })
            ?? bikeGarage.bikes.first(where: { $0.bike.isDefault })
            ?? bikeGarage.bikes.first
        if let currentItem {
            return saveGarageBike(
                id: currentItem.id,
                name: currentItem.bike.name,
                profile: profile,
                isDefault: currentItem.bike.isDefault
            )
        }
        bikeGarage.valhallaProfile = profile
        bikeGarage.valhallaProfileSubtitle = "Valhalla: \(profile.displayName) · По умолч."
        bikeGarage.valhallaProfileTag = profile.upperTag
        if forceRecompute || previousProfile != profile {
            syncManualRouteWithActiveBikeProfile(previousProfile: forceRecompute ? (profile == .city ? .road : .city) : previousProfile)
        }
        return true
    }

    public func clearGarageBikeEditDraft() {
        bikeGarage.editingBikeId = nil
        bikeGarage.editingBikeIsCreating = false
        bikeGarage.errorMessage = nil
    }

    public func focusGarageMaintenanceComponent(_ component: BikeMaintenanceFocus?) {
        bikeGarage.focusedMaintenanceComponent = component
    }

    @discardableResult
    public func saveGarageBike(
        id: String? = nil,
        name: String,
        profile: BikeValhallaProfile,
        isDefault: Bool = true,
        chainKmLimit: Double? = nil,
        padsKmLimit: Double? = nil,
        currentChainKm: Int? = nil,
        initialPadsKm: Int? = nil
    ) -> Bool {
        // INVARIANT: ADR-004 — Free tier allows 1 bike in Garage (editing that existing bike remains allowed); adding a 2nd+ bike requires Pro.
        if id == nil && !effectiveHasProAccess && (!bikeGarage.bikes.isEmpty || bikeGarage.bikeCount >= 1) {
            clearGarageBikeEditDraft()
            bikeGarage.statusMessage = nil
            navigate(to: .paywallProOffer)
            return false
        }

        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            bikeGarage.errorMessage = "Введите название велосипеда."
            return false
        }
        bikeGarage.errorMessage = nil
        bikeGarage.statusMessage = nil
        bikeGarage.isSaving = true
        defer { bikeGarage.isSaving = false }

        let existing = id.flatMap { targetId in bikeGarage.bikes.first(where: { $0.id == targetId }) }
        // INVARIANT: Only send explicit wear offsets when the caller is editing wear (currentChainKm / initialPadsKm);
        // metadata/profile edits pass nil so storage preserves authoritative post-service / post-undo schedule odometers.
        let resolvedChainOffset: Double? = {
            if let currentChainKm {
                let totalKm = existing?.totalDistanceKm ?? 0.0
                return totalKm - Double(max(0, currentChainKm))
            }
            return nil
        }()
        let resolvedPadsOffset: Double? = {
            if let initialPadsKm {
                let totalKm = existing?.totalDistanceKm ?? 0.0
                return totalKm - Double(max(0, initialPadsKm))
            }
            return nil
        }()
        let resolvedChainLimit = chainKmLimit ?? existing?.bike.chainKmLimit ?? 300.0
        let resolvedPadsLimit = padsKmLimit ?? existing?.bike.padsKmLimit ?? 1500.0
        // INVARIANT: P1-3 — Pass initialChainKm / initialPadsKm explicitly so SQLite applies wear offsets AFTER assigning unowned rides to the 1st bike.
        let desiredInitialChainKm: Double? = currentChainKm.map { Double(max(0, $0)) }
        let desiredInitialPadsKm: Double? = initialPadsKm.map { Double(max(0, $0)) }

        if let forwarder = intentForwarder {
            let previousProfile = bikeGarage.valhallaProfile
            let saved = forwarder.saveBike(
                id: id,
                name: trimmed,
                profile: profile,
                chainKmOffset: resolvedChainOffset,
                chainKmLimit: resolvedChainLimit,
                padsKmOffset: resolvedPadsOffset,
                padsKmLimit: resolvedPadsLimit,
                isDefault: isDefault,
                initialChainKm: desiredInitialChainKm,
                initialPadsKm: desiredInitialPadsKm
            )
            guard saved else {
                bikeGarage.errorMessage = "Не удалось сохранить велосипед."
                return false
            }
            if id == nil || id == bikeGarage.selectedBikeId || isDefault {
                bikeGarage.valhallaProfile = profile
                let defaultSuffix = isDefault ? " · По умолч." : ""
                bikeGarage.valhallaProfileSubtitle = "Valhalla: \(profile.displayName)\(defaultSuffix)"
                bikeGarage.valhallaProfileTag = profile.upperTag
                syncManualRouteWithActiveBikeProfile(previousProfile: previousProfile)
            }
            if let currentChainKm {
                bikeGarage.chainKmCurrent = max(0, currentChainKm)
            }
            if let initialPadsKm {
                bikeGarage.padsKmCurrent = max(0, initialPadsKm)
            }
            clearGarageBikeEditDraft()
            bikeGarage.statusMessage = "Велосипед «\(trimmed)» сохранён (\(profile.displayName))"
            refreshDatabaseSummary()
            return true
        }

        let bikeId = id ?? TraVerseUuidV7Generator.generate()
        let persisted = PersistedBike(
            id: bikeId,
            name: trimmed,
            valhallaProfile: profile,
            chainKmOffset: resolvedChainOffset ?? existing?.bike.chainKmOffset ?? 0.0,
            chainKmLimit: resolvedChainLimit,
            padsKmOffset: resolvedPadsOffset ?? existing?.bike.padsKmOffset ?? 0.0,
            padsKmLimit: resolvedPadsLimit,
            isDefault: isDefault,
            createdAtMs: existing?.bike.createdAtMs ?? Int64(Date().timeIntervalSince1970 * 1_000.0)
        )
        var updated = bikeGarage.bikes.filter { $0.id != bikeId }
        if isDefault {
            updated = updated.map { item in
                PersistedBikeWithMileage(
                    bike: PersistedBike(
                        id: item.bike.id,
                        name: item.bike.name,
                        valhallaProfile: item.bike.valhallaProfile,
                        chainKmOffset: item.bike.chainKmOffset,
                        chainKmLimit: item.bike.chainKmLimit,
                        padsKmOffset: item.bike.padsKmOffset,
                        padsKmLimit: item.bike.padsKmLimit,
                        isDefault: false,
                        createdAtMs: item.bike.createdAtMs
                    ),
                    totalDistanceMeters: item.totalDistanceMeters,
                    rideCount: item.rideCount
                )
            }
        }
        let wrapped = PersistedBikeWithMileage(
            bike: persisted,
            totalDistanceMeters: existing?.totalDistanceMeters ?? 0.0,
            rideCount: existing?.rideCount ?? 0
        )
        updated.insert(wrapped, at: 0)
        bikeGarage.selectedBikeId = bikeId
        applyGarageBikes(updated)
        clearGarageBikeEditDraft()
        bikeGarage.statusMessage = "Велосипед «\(trimmed)» сохранён (\(profile.displayName))"
        return true
    }

    @discardableResult
    public func deleteGarageBike(id: String) -> Bool {
        bikeGarage.errorMessage = nil
        bikeGarage.statusMessage = nil
        if let forwarder = intentForwarder {
            let deleted = forwarder.deleteBike(id: id)
            guard deleted else {
                bikeGarage.errorMessage = "Не удалось удалить велосипед."
                return false
            }
            if bikeGarage.selectedBikeId == id {
                bikeGarage.selectedBikeId = nil
            }
            bikeGarage.statusMessage = "Велосипед удалён · история заездов сохранена"
            refreshDatabaseSummary()
            return true
        }
        let remaining = bikeGarage.bikes.filter { $0.id != id }
        if bikeGarage.selectedBikeId == id {
            bikeGarage.selectedBikeId = nil
        }
        applyGarageBikes(remaining)
        bikeGarage.statusMessage = "Велосипед удалён · история заездов сохранена"
        return true
    }

    private func applySelectedGarageBike(_ item: PersistedBikeWithMileage) {
        let previousProfile = bikeGarage.valhallaProfile
        if bikeGarage.selectedBikeId != item.id {
            bikeGarage.focusedMaintenanceComponent = nil
        }
        bikeGarage.selectedBikeId = item.id
        bikeGarage.bikeName = item.bike.name
        bikeGarage.valhallaProfile = item.bike.valhallaProfile
        onSelectActiveGarageBike?(item.id)
        let defaultSuffix = item.bike.isDefault ? " · По умолч." : ""
        bikeGarage.valhallaProfileSubtitle = "Valhalla: \(item.bike.valhallaProfile.displayName)\(defaultSuffix)"
        bikeGarage.valhallaProfileTag = item.bike.valhallaProfile.upperTag
        bikeGarage.totalDistanceLabel = Self.formatGarageDistanceKm(item.totalDistanceKm)
        bikeGarage.rideCount = item.rideCount
        bikeGarage.chainKmCurrent = item.chainKmCurrent
        bikeGarage.chainKmLimit = max(1, Int(item.bike.chainKmLimit.rounded()))
        bikeGarage.padsKmCurrent = item.padsKmCurrent
        bikeGarage.padsKmLimit = max(1, Int(item.bike.padsKmLimit.rounded()))
        refreshSelectedBikeSmartGarage()
        syncManualRouteWithActiveBikeProfile(previousProfile: previousProfile)
    }

    // MARK: - Smart Garage 2.2 (7 Presets, Remaining-Life Scale 100% -> 0%, History, 5s Undo, Proactive Post-Ride Alert)

    private func resolveInMemoryHealthKitInputs(
        forBikeId bikeId: String
    ) -> (hkRides: [PersistedRideSummary], supersededMainRides: [PersistedRideSummary]) {
        if let loader = onLoadSmartGarageHealthKitInputs {
            return loader(bikeId)
        }
        let defaultBikeId = bikeGarage.bikes.first(where: { $0.bike.isDefault })?.id ?? bikeGarage.bikes.first?.id
        let isDefault = (defaultBikeId == bikeId)
        let hkRides = rideHistory.allSummaries.filter { ride in
            guard ride.provenance.sourceProvider.isHealthKit else { return false }
            if let assigned = ride.bikeId, !assigned.isEmpty {
                return assigned == bikeId
            }
            return isDefault
        }
        return (hkRides, [])
    }

    public func refreshSelectedBikeSmartGarage() {
        guard let selectedId = bikeGarage.selectedBikeId,
              let item = bikeGarage.bikes.first(where: { $0.id == selectedId }) else {
            bikeGarage.componentStatuses = []
            bikeGarage.maintenanceHistory = []
            return
        }
        let hkInputs = resolveInMemoryHealthKitInputs(forBikeId: selectedId)
        if let loader = onLoadSmartGarageForBike {
            let data = loader(selectedId)
            let metaBySchedule = Dictionary(uniqueKeysWithValues: data.meta.map { ($0.scheduleId, $0) })
            let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
            let evaluated = data.schedules.map { sched in
                let meta = metaBySchedule[sched.id]
                let localHkMeters = SmartGarage22Evaluator.computeDeduplicatedHealthKitDistanceAfterServiceMeters(
                    schedule: sched,
                    meta: meta,
                    bikeHkRides: hkInputs.hkRides,
                    supersededMainRides: hkInputs.supersededMainRides
                )
                return SmartGarage22Evaluator.evaluateComponent(
                    schedule: sched,
                    meta: meta,
                    backupEligibleBikeOdometerMeters: data.backupEligibleOdometerMeters,
                    localHealthKitDistanceAfterLastServiceMeters: localHkMeters,
                    nowEpochMs: nowMs
                )
            }
            bikeGarage.componentStatuses = evaluated
            bikeGarage.maintenanceHistory = data.history
            syncSelectedBikeOffsetsFromStatuses(evaluated, bikeId: selectedId)
            sync3DHighlightWearFromStatuses(evaluated)
        } else {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
            let chainSched = PersistedMaintenanceSchedule(
                id: "\(selectedId)-chain",
                bikeId: selectedId,
                componentName: PersistedMaintenanceSchedule.chainComponentName,
                intervalMeters: item.bike.chainKmLimit * 1_000.0,
                lastServicedAtMs: nowMs,
                lastServicedOdometerMeters: item.bike.chainKmOffset * 1_000.0
            )
            let padsSched = PersistedMaintenanceSchedule(
                id: "\(selectedId)-pads",
                bikeId: selectedId,
                componentName: PersistedMaintenanceSchedule.padsComponentName,
                intervalMeters: item.bike.padsKmLimit * 1_000.0,
                lastServicedAtMs: nowMs,
                lastServicedOdometerMeters: item.bike.padsKmOffset * 1_000.0
            )
            let chainStatus = SmartGarage22Evaluator.evaluateComponent(
                schedule: chainSched,
                meta: PersistedMaintenanceScheduleMeta(scheduleId: chainSched.id, presetKind: MaintenanceComponentPreset.chain.rawValue),
                backupEligibleBikeOdometerMeters: item.totalDistanceMeters,
                nowEpochMs: nowMs
            )
            let padsStatus = SmartGarage22Evaluator.evaluateComponent(
                schedule: padsSched,
                meta: PersistedMaintenanceScheduleMeta(scheduleId: padsSched.id, presetKind: MaintenanceComponentPreset.brakePads.rawValue),
                backupEligibleBikeOdometerMeters: item.totalDistanceMeters,
                nowEpochMs: nowMs
            )
            let customExisting = bikeGarage.componentStatuses.filter {
                $0.schedule.bikeId == selectedId && $0.schedule.id != chainSched.id && $0.schedule.id != padsSched.id
            }
            bikeGarage.componentStatuses = [chainStatus, padsStatus] + customExisting
        }
    }

    private func syncSelectedBikeOffsetsFromStatuses(_ statuses: [SmartGarageComponentStatus], bikeId: String) {
        guard let bikeIdx = bikeGarage.bikes.firstIndex(where: { $0.id == bikeId }) else { return }
        let curItem = bikeGarage.bikes[bikeIdx]
        let chainStatus = statuses.first(where: { $0.preset == .chain })
        let padsStatus = statuses.first(where: { $0.preset == .brakePads })
        let newChainOffset = chainStatus.map { $0.schedule.lastServicedOdometerMeters / 1_000.0 } ?? curItem.bike.chainKmOffset
        let newPadsOffset = padsStatus.map { $0.schedule.lastServicedOdometerMeters / 1_000.0 } ?? curItem.bike.padsKmOffset
        let updatedBike = PersistedBike(
            id: curItem.bike.id,
            name: curItem.bike.name,
            valhallaProfile: curItem.bike.valhallaProfile,
            chainKmOffset: newChainOffset,
            chainKmLimit: curItem.bike.chainKmLimit,
            padsKmOffset: newPadsOffset,
            padsKmLimit: curItem.bike.padsKmLimit,
            isDefault: curItem.bike.isDefault,
            createdAtMs: curItem.bike.createdAtMs
        )
        let updatedItem = PersistedBikeWithMileage(
            bike: updatedBike,
            totalDistanceMeters: curItem.totalDistanceMeters,
            rideCount: curItem.rideCount
        )
        bikeGarage.bikes[bikeIdx] = updatedItem
        if bikeGarage.selectedBikeId == bikeId {
            bikeGarage.chainKmCurrent = updatedItem.chainKmCurrent
            bikeGarage.padsKmCurrent = updatedItem.padsKmCurrent
        }
    }

    private func sync3DHighlightWearFromStatuses(_ statuses: [SmartGarageComponentStatus]) {
        if let chain = statuses.first(where: { $0.preset == .chain }) {
            let limitKm = max(1, Int(((chain.schedule.intervalMeters ?? 300_000.0) / 1_000.0).rounded()))
            bikeGarage.chainKmLimit = limitKm
            bikeGarage.chainKmCurrent = max(0, Int((chain.effectiveDistanceSinceServiceMeters / 1_000.0).rounded()))
        }
        if let pads = statuses.first(where: { $0.preset == .brakePads }) {
            let limitKm = max(1, Int(((pads.schedule.intervalMeters ?? 1_500_000.0) / 1_000.0).rounded()))
            bikeGarage.padsKmLimit = limitKm
            bikeGarage.padsKmCurrent = max(0, Int((pads.effectiveDistanceSinceServiceMeters / 1_000.0).rounded()))
        }
    }

    @discardableResult
    public func addCustomMaintenanceComponent(
        preset: MaintenanceComponentPreset,
        title: String,
        intervalKm: Int?,
        intervalDays: Int?,
        alreadyUsedKm: Double = 0.0,
        alreadyElapsedDays: Int = 0,
        notes: String? = nil
    ) -> Bool {
        guard let selectedId = bikeGarage.selectedBikeId else { return false }
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedTitle = trimmed.isEmpty ? preset.fullDefaultTitleRu : trimmed
        if let saver = onAddCustomMaintenanceComponent {
            let ok = saver(selectedId, preset, resolvedTitle, intervalKm, intervalDays, alreadyUsedKm, alreadyElapsedDays, notes)
            if ok {
                refreshSelectedBikeSmartGarage()
            }
            return ok
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let odo = bikeGarage.bikes.first(where: { $0.id == selectedId })?.totalDistanceMeters ?? 0.0
        let sched = PersistedMaintenanceSchedule(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: selectedId,
            componentName: resolvedTitle,
            intervalMeters: intervalKm.map { Double($0) * 1_000.0 },
            intervalDays: intervalDays,
            lastServicedAtMs: max(0, nowMs - Int64(max(0, alreadyElapsedDays)) * SmartGarage22Evaluator.millisPerDay),
            lastServicedOdometerMeters: odo - max(0.0, alreadyUsedKm) * 1_000.0
        )
        let meta = PersistedMaintenanceScheduleMeta(scheduleId: sched.id, presetKind: preset.rawValue, notes: notes, createdAtMs: nowMs)
        let status = SmartGarage22Evaluator.evaluateComponent(schedule: sched, meta: meta, backupEligibleBikeOdometerMeters: odo, nowEpochMs: nowMs)
        bikeGarage.componentStatuses.append(status)
        return true
    }

    public func recordComponentServiced(scheduleId: String, notes: String? = nil) {
        guard let selectedId = bikeGarage.selectedBikeId else { return }
        if let recorder = onRecordComponentServiced {
            guard let undoState = recorder(selectedId, scheduleId, notes) else {
                bikeGarage.errorMessage = "Не удалось сохранить обслуживание компонента."
                return
            }
            bikeGarage.errorMessage = nil
            refreshSelectedBikeSmartGarage()
            armSmartGarageUndo(undoState)
            TvHaptics.trigger(.success)
            return
        }
        guard let idx = bikeGarage.componentStatuses.firstIndex(where: { $0.schedule.id == scheduleId }) else { return }
        let existing = bikeGarage.componentStatuses[idx]
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let odo = bikeGarage.bikes.first(where: { $0.id == selectedId })?.totalDistanceMeters ?? 0.0
        let entry = PersistedMaintenanceHistoryEntry(
            id: TraVerseUuidV7Generator.generate(),
            bikeId: selectedId,
            scheduleId: scheduleId,
            componentName: SmartGarage22Evaluator.displayComponentName(existing.schedule.componentName, preset: existing.preset),
            presetKind: existing.preset.rawValue,
            actionLabel: existing.actionVerbRu,
            servicedAtMs: nowMs,
            odometerMeters: odo,
            notes: notes
        )
        let resetSched = PersistedMaintenanceSchedule(
            id: existing.schedule.id,
            bikeId: existing.schedule.bikeId,
            componentName: existing.schedule.componentName,
            intervalMeters: existing.schedule.intervalMeters,
            intervalDays: existing.schedule.intervalDays,
            lastServicedAtMs: nowMs,
            lastServicedOdometerMeters: odo
        )
        let resetStatus = SmartGarage22Evaluator.evaluateComponent(
            schedule: resetSched,
            meta: PersistedMaintenanceScheduleMeta(scheduleId: resetSched.id, presetKind: existing.preset.rawValue, notes: existing.notes),
            backupEligibleBikeOdometerMeters: odo,
            nowEpochMs: nowMs
        )
        bikeGarage.componentStatuses[idx] = resetStatus
        bikeGarage.maintenanceHistory.insert(entry, at: 0)
        syncSelectedBikeOffsetsFromStatuses(bikeGarage.componentStatuses, bikeId: selectedId)
        sync3DHighlightWearFromStatuses(bikeGarage.componentStatuses)
        armSmartGarageUndo(
            MaintenanceServiceUndoState(
                historyEntryId: entry.id,
                bikeId: selectedId,
                scheduleId: scheduleId,
                componentName: entry.componentName,
                previousServicedAtMs: existing.schedule.lastServicedAtMs,
                previousServicedOdometerMeters: existing.schedule.lastServicedOdometerMeters,
                previousAlertCycleToken: existing.lastAlertedCycleToken
            )
        )
        TvHaptics.trigger(.success)
    }

    private func armSmartGarageUndo(_ undoState: MaintenanceServiceUndoState) {
        lastMaintenanceUndoSnapshot = nil
        bikeGarage.pendingUndoState = undoState
        bikeGarage.pendingMaintenanceUndoMessage = undoState.messageRu
        maintenanceUndoTask?.cancel()
        let timeoutNs = maintenanceUndoDurationNanoseconds
        maintenanceUndoTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: timeoutNs)
            guard !Task.isCancelled, let self else { return }
            self.bikeGarage.pendingUndoState = nil
            self.bikeGarage.pendingMaintenanceUndoMessage = nil
        }
    }

    public func openNoteEditorForPendingUndo() {
        guard let undoState = bikeGarage.pendingUndoState,
              let entry = bikeGarage.maintenanceHistory.first(where: { $0.id == undoState.historyEntryId }) else {
            return
        }
        maintenanceUndoTask?.cancel()
        bikeGarage.editingHistoryEntryForNote = entry
    }

    public func resumeSmartGarageUndoTimerIfNeeded() {
        guard let undoState = bikeGarage.pendingUndoState else { return }
        armSmartGarageUndo(undoState)
    }

    public func dismissMaintenanceHistoryNoteEditor() {
        bikeGarage.editingHistoryEntryForNote = nil
        resumeSmartGarageUndoTimerIfNeeded()
    }

    @discardableResult
    public func deleteMaintenanceComponent(scheduleId: String) -> Bool {
        if let deleter = onDeleteMaintenanceComponent {
            let deleted = deleter(scheduleId)
            if deleted {
                refreshSelectedBikeSmartGarage()
            }
            return deleted
        }
        let before = bikeGarage.componentStatuses.count
        bikeGarage.componentStatuses.removeAll { $0.schedule.id == scheduleId }
        return bikeGarage.componentStatuses.count < before
    }

    @discardableResult
    public func updateMaintenanceHistoryNote(entryId: String, notes: String?) -> Bool {
        let cleaned = notes?.trimmingCharacters(in: .whitespacesAndNewlines)
        let effective = (cleaned?.isEmpty == true) ? nil : cleaned
        if let updater = onUpdateMaintenanceHistoryNote {
            let ok = updater(entryId, effective)
            if ok {
                refreshSelectedBikeSmartGarage()
            }
            return ok
        }
        guard let idx = bikeGarage.maintenanceHistory.firstIndex(where: { $0.id == entryId }) else { return false }
        let cur = bikeGarage.maintenanceHistory[idx]
        bikeGarage.maintenanceHistory[idx] = PersistedMaintenanceHistoryEntry(
            id: cur.id,
            bikeId: cur.bikeId,
            scheduleId: cur.scheduleId,
            componentName: cur.componentName,
            presetKind: cur.presetKind,
            actionLabel: cur.actionLabel,
            servicedAtMs: cur.servicedAtMs,
            odometerMeters: cur.odometerMeters,
            notes: effective
        )
        return true
    }

    @discardableResult
    public func deleteMaintenanceHistoryEntry(entryId: String) -> Bool {
        let deleted: Bool
        if let deleter = onDeleteMaintenanceHistoryEntry {
            deleted = deleter(entryId)
            if deleted {
                refreshSelectedBikeSmartGarage()
            }
        } else {
            let before = bikeGarage.maintenanceHistory.count
            bikeGarage.maintenanceHistory.removeAll { $0.id == entryId }
            deleted = bikeGarage.maintenanceHistory.count < before
        }
        if deleted, bikeGarage.pendingUndoState?.historyEntryId == entryId {
            maintenanceUndoTask?.cancel()
            maintenanceUndoTask = nil
            bikeGarage.pendingUndoState = nil
            bikeGarage.pendingMaintenanceUndoMessage = nil
        }
        return deleted
    }

    /// Evaluates proactive maintenance alert strictly OFF during active rides, `remainingPercent <= 15%`,
    /// deduplicated by `cycleToken`.
    public func evaluateProactiveMaintenanceAlertIfAllowed(
        forBikeId bikeId: String,
        stampTokens: Bool = true
    ) -> String? {
        guard !activeRide.isRideActive else { return nil }
        let statuses: [SmartGarageComponentStatus]
        if let loader = onLoadSmartGarageForBike {
            let data = loader(bikeId)
            let hkInputs = resolveInMemoryHealthKitInputs(forBikeId: bikeId)
            let metaBySchedule = Dictionary(uniqueKeysWithValues: data.meta.map { ($0.scheduleId, $0) })
            let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
            statuses = data.schedules.map { sched in
                let meta = metaBySchedule[sched.id]
                let localHkMeters = SmartGarage22Evaluator.computeDeduplicatedHealthKitDistanceAfterServiceMeters(
                    schedule: sched,
                    meta: meta,
                    bikeHkRides: hkInputs.hkRides,
                    supersededMainRides: hkInputs.supersededMainRides
                )
                return SmartGarage22Evaluator.evaluateComponent(
                    schedule: sched,
                    meta: meta,
                    backupEligibleBikeOdometerMeters: data.backupEligibleOdometerMeters,
                    localHealthKitDistanceAfterLastServiceMeters: localHkMeters,
                    nowEpochMs: nowMs
                )
            }
        } else if bikeGarage.selectedBikeId == bikeId && !bikeGarage.componentStatuses.isEmpty {
            statuses = bikeGarage.componentStatuses
        } else if let activeBike = bikeGarage.bikes.first(where: { $0.id == bikeId }) {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
            let chainSched = PersistedMaintenanceSchedule(
                id: "\(bikeId)-chain",
                bikeId: bikeId,
                componentName: PersistedMaintenanceSchedule.chainComponentName,
                intervalMeters: activeBike.bike.chainKmLimit * 1_000.0,
                lastServicedAtMs: nowMs,
                lastServicedOdometerMeters: activeBike.bike.chainKmOffset * 1_000.0
            )
            let padsSched = PersistedMaintenanceSchedule(
                id: "\(bikeId)-pads",
                bikeId: bikeId,
                componentName: PersistedMaintenanceSchedule.padsComponentName,
                intervalMeters: activeBike.bike.padsKmLimit * 1_000.0,
                lastServicedAtMs: nowMs,
                lastServicedOdometerMeters: activeBike.bike.padsKmOffset * 1_000.0
            )
            statuses = [
                SmartGarage22Evaluator.evaluateComponent(
                    schedule: chainSched,
                    meta: PersistedMaintenanceScheduleMeta(scheduleId: chainSched.id, presetKind: MaintenanceComponentPreset.chain.rawValue),
                    backupEligibleBikeOdometerMeters: activeBike.totalDistanceMeters,
                    nowEpochMs: nowMs
                ),
                SmartGarage22Evaluator.evaluateComponent(
                    schedule: padsSched,
                    meta: PersistedMaintenanceScheduleMeta(scheduleId: padsSched.id, presetKind: MaintenanceComponentPreset.brakePads.rawValue),
                    backupEligibleBikeOdometerMeters: activeBike.totalDistanceMeters,
                    nowEpochMs: nowMs
                ),
            ]
        } else {
            statuses = []
        }

        guard let eval = SmartGarage22Evaluator.evaluateProactiveAlert(
            statuses: statuses,
            isActiveRideInProgress: activeRide.isRideActive,
            respectCycleTokenDedup: true
        ) else {
            return nil
        }
        if stampTokens {
            onStampMaintenanceAlertCycleTokens?(eval.cycleTokensToStamp)
        }
        return eval.bannerMessageRu
    }

    private func syncManualRouteWithActiveBikeProfile(previousProfile: BikeValhallaProfile) {
        let nextProfile = bikeGarage.valhallaProfile
        if atlasMap.isManualRouteBuilderActive || !atlasMap.manualSelectedHexes.isEmpty || !atlasMap.exactWaypoints.isEmpty {
            atlasMap.manualRouteProfileTag = "VALHALLA · \(nextProfile.upperTag)"
        }
        guard previousProfile != nextProfile else { return }
        if atlasMap.smartLoopSectorTitle != nil {
            generateSmartFogLoop(preset: atlasMap.smartLoopPreset, variantIndex: atlasMap.smartLoopVariantIndex)
        } else if !atlasMap.exactWaypoints.isEmpty {
            launchExactRouteComputation(
                waypoints: atlasMap.exactWaypoints,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin,
                debounceNanoseconds: 0
            )
        } else if !atlasMap.manualSelectedHexes.isEmpty {
            launchManualRouteComputation(
                selected: atlasMap.manualSelectedHexes,
                returnToOrigin: atlasMap.manualRouteReturnToOrigin
            )
        }
    }

    public func updateChainWearScrubber(_ normalizedValue: Double) {
        let clamped = min(max(normalizedValue, 0.0), 1.0)
        bikeGarage.chainKmCurrent = Int((Double(bikeGarage.chainKmLimit) * clamped).rounded())
    }

    public func commitChainWearScrubber(_ normalizedValue: Double? = nil) {
        if let normalizedValue {
            updateChainWearScrubber(normalizedValue)
        }
        guard let selectedId = bikeGarage.selectedBikeId,
              let idx = bikeGarage.bikes.firstIndex(where: { $0.id == selectedId }) else {
            return
        }
        let item = bikeGarage.bikes[idx]
        let bikeId = item.id
        let bikeName = item.bike.name
        let profile = item.bike.valhallaProfile
        let isDefault = item.bike.isDefault
        let desiredOffset = item.totalDistanceKm - Double(bikeGarage.chainKmCurrent)

        // Synchronously update local snapshot on @MainActor so concurrent edits never read stale offsets.
        bikeGarage.bikes[idx] = PersistedBikeWithMileage(
            bike: PersistedBike(
                id: item.bike.id,
                name: item.bike.name,
                valhallaProfile: item.bike.valhallaProfile,
                chainKmOffset: desiredOffset,
                chainKmLimit: item.bike.chainKmLimit,
                padsKmOffset: item.bike.padsKmOffset,
                padsKmLimit: item.bike.padsKmLimit,
                isDefault: item.bike.isDefault,
                createdAtMs: item.bike.createdAtMs
            ),
            totalDistanceMeters: item.totalDistanceMeters,
            rideCount: item.rideCount
        )

        guard let forwarder = intentForwarder else { return }
        let pendingPadsTask = padsWearCommitTask
        chainWearCommitTask?.cancel()
        chainWearCommitTask = Task.detached(priority: .utility) {
            await pendingPadsTask?.value
            guard !Task.isCancelled else { return }
            _ = forwarder.saveBike(
                id: bikeId,
                name: bikeName,
                profile: profile,
                chainKmOffset: desiredOffset,
                chainKmLimit: nil,
                padsKmOffset: nil,
                padsKmLimit: nil,
                isDefault: isDefault
            )
        }
    }

    internal func waitForPendingChainWearCommit() async {
        await chainWearCommitTask?.value
    }

    public func updatePadsWearScrubber(_ normalizedValue: Double) {
        let clamped = min(max(normalizedValue, 0.0), 1.0)
        bikeGarage.padsKmCurrent = Int((Double(bikeGarage.padsKmLimit) * clamped).rounded())
    }

    public func commitPadsWearScrubber(_ normalizedValue: Double? = nil) {
        if let normalizedValue {
            updatePadsWearScrubber(normalizedValue)
        }
        guard let selectedId = bikeGarage.selectedBikeId,
              let idx = bikeGarage.bikes.firstIndex(where: { $0.id == selectedId }) else {
            return
        }
        let item = bikeGarage.bikes[idx]
        let bikeId = item.id
        let bikeName = item.bike.name
        let profile = item.bike.valhallaProfile
        let isDefault = item.bike.isDefault
        let desiredPadsOffset = item.totalDistanceKm - Double(bikeGarage.padsKmCurrent)

        // Synchronously update local snapshot on @MainActor and pass nil for chain fields so rapid Chain -> Pads drags never overwrite chainKmOffset.
        bikeGarage.bikes[idx] = PersistedBikeWithMileage(
            bike: PersistedBike(
                id: item.bike.id,
                name: item.bike.name,
                valhallaProfile: item.bike.valhallaProfile,
                chainKmOffset: item.bike.chainKmOffset,
                chainKmLimit: item.bike.chainKmLimit,
                padsKmOffset: desiredPadsOffset,
                padsKmLimit: item.bike.padsKmLimit,
                isDefault: item.bike.isDefault,
                createdAtMs: item.bike.createdAtMs
            ),
            totalDistanceMeters: item.totalDistanceMeters,
            rideCount: item.rideCount
        )

        guard let forwarder = intentForwarder else { return }
        let pendingChainTask = chainWearCommitTask
        padsWearCommitTask?.cancel()
        padsWearCommitTask = Task.detached(priority: .utility) {
            await pendingChainTask?.value
            guard !Task.isCancelled else { return }
            _ = forwarder.saveBike(
                id: bikeId,
                name: bikeName,
                profile: profile,
                chainKmOffset: nil,
                chainKmLimit: nil,
                padsKmOffset: desiredPadsOffset,
                padsKmLimit: nil,
                isDefault: isDefault
            )
        }
    }

    internal func waitForPendingPadsWearCommit() async {
        await padsWearCommitTask?.value
    }

    public func resetChainLubrication() {
        if let selectedId = bikeGarage.selectedBikeId,
           let item = bikeGarage.bikes.first(where: { $0.id == selectedId }) {
            armMaintenanceUndo(bikeId: selectedId, component: .chain, previousOffset: item.bike.chainKmOffset, message: "Счётчик цепи сброшен")
        }
        commitChainWearScrubber(0.0)
        TvHaptics.trigger(.success)
        bikeGarage.statusMessage = "Смазка цепи сброшена в 0 км"
    }

    public func resetBrakePads() {
        if let selectedId = bikeGarage.selectedBikeId,
           let item = bikeGarage.bikes.first(where: { $0.id == selectedId }) {
            armMaintenanceUndo(bikeId: selectedId, component: .pads, previousOffset: item.bike.padsKmOffset, message: "Счётчик колодок сброшен")
        }
        commitPadsWearScrubber(0.0)
        TvHaptics.trigger(.success)
        bikeGarage.statusMessage = "Износ тормозных колодок сброшен в 0 км"
    }

    private func armMaintenanceUndo(
        bikeId: String,
        component: BikeMaintenanceFocus,
        previousOffset: Double,
        message: String
    ) {
        lastMaintenanceUndoSnapshot = (bikeId: bikeId, component: component, previousOffset: previousOffset)
        bikeGarage.pendingMaintenanceUndoMessage = message
        maintenanceUndoTask?.cancel()
        maintenanceUndoTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            guard !Task.isCancelled, let self else { return }
            self.lastMaintenanceUndoSnapshot = nil
            self.bikeGarage.pendingMaintenanceUndoMessage = nil
        }
    }

    public func undoLastMaintenanceReset() {
        if let undoState = bikeGarage.pendingUndoState {
            maintenanceUndoTask?.cancel()
            maintenanceUndoTask = nil
            bikeGarage.pendingUndoState = nil
            bikeGarage.pendingMaintenanceUndoMessage = nil
            if let undoer = onUndoMaintenanceService {
                _ = undoer(undoState)
                refreshSelectedBikeSmartGarage()
            } else {
                bikeGarage.maintenanceHistory.removeAll { $0.id == undoState.historyEntryId }
                if let idx = bikeGarage.componentStatuses.firstIndex(where: { $0.schedule.id == undoState.scheduleId }) {
                    let cur = bikeGarage.componentStatuses[idx]
                    let odo = bikeGarage.bikes.first(where: { $0.id == undoState.bikeId })?.totalDistanceMeters ?? 0.0
                    let restoredSched = PersistedMaintenanceSchedule(
                        id: cur.schedule.id,
                        bikeId: cur.schedule.bikeId,
                        componentName: cur.schedule.componentName,
                        intervalMeters: cur.schedule.intervalMeters,
                        intervalDays: cur.schedule.intervalDays,
                        lastServicedAtMs: undoState.previousServicedAtMs,
                        lastServicedOdometerMeters: undoState.previousServicedOdometerMeters
                    )
                    bikeGarage.componentStatuses[idx] = SmartGarage22Evaluator.evaluateComponent(
                        schedule: restoredSched,
                        meta: PersistedMaintenanceScheduleMeta(
                            scheduleId: restoredSched.id,
                            presetKind: cur.preset.rawValue,
                            notes: cur.notes,
                            lastAlertedCycleToken: undoState.previousAlertCycleToken
                        ),
                        backupEligibleBikeOdometerMeters: odo
                    )
                    syncSelectedBikeOffsetsFromStatuses(bikeGarage.componentStatuses, bikeId: undoState.bikeId)
                    sync3DHighlightWearFromStatuses(bikeGarage.componentStatuses)
                }
            }
            bikeGarage.statusMessage = nil
            TvHaptics.trigger(.lightImpact)
            return
        }
        guard let snap = lastMaintenanceUndoSnapshot else { return }
        maintenanceUndoTask?.cancel()
        maintenanceUndoTask = nil
        lastMaintenanceUndoSnapshot = nil
        bikeGarage.pendingMaintenanceUndoMessage = nil
        guard let idx = bikeGarage.bikes.firstIndex(where: { $0.id == snap.bikeId }) else { return }
        let item = bikeGarage.bikes[idx]
        let restoredBike = PersistedBike(
            id: item.bike.id,
            name: item.bike.name,
            valhallaProfile: item.bike.valhallaProfile,
            chainKmOffset: snap.component == .chain ? snap.previousOffset : item.bike.chainKmOffset,
            chainKmLimit: item.bike.chainKmLimit,
            padsKmOffset: snap.component == .pads ? snap.previousOffset : item.bike.padsKmOffset,
            padsKmLimit: item.bike.padsKmLimit,
            isDefault: item.bike.isDefault,
            createdAtMs: item.bike.createdAtMs
        )
        let restoredItem = PersistedBikeWithMileage(
            bike: restoredBike,
            totalDistanceMeters: item.totalDistanceMeters,
            rideCount: item.rideCount
        )
        bikeGarage.bikes[idx] = restoredItem
        if bikeGarage.selectedBikeId == snap.bikeId {
            bikeGarage.chainKmCurrent = restoredItem.chainKmCurrent
            bikeGarage.padsKmCurrent = restoredItem.padsKmCurrent
        }
        if let forwarder = intentForwarder {
            _ = forwarder.saveBike(
                id: restoredBike.id,
                name: restoredBike.name,
                profile: restoredBike.valhallaProfile,
                chainKmOffset: snap.component == .chain ? snap.previousOffset : nil,
                chainKmLimit: nil,
                padsKmOffset: snap.component == .pads ? snap.previousOffset : nil,
                padsKmLimit: nil,
                isDefault: restoredBike.isDefault
            )
        }
        bikeGarage.statusMessage = nil
        TvHaptics.trigger(.lightImpact)
    }

    // MARK: - v1.3-K Interactive Atlas Time-Lapse (Apple 5.1.3 Strict Share Isolation)

    public func openAtlasTimeLapse(focusRideId: String? = nil) {
        stopTimeLapsePlayback()
        timeLapseFocusRideId = focusRideId
        // INVARIANT: Personal Time-Lapse ALWAYS opens in .personalAllSources + .allTime so neither HK nor global history opens trapped in a stale empty filter.
        timeLapse.scope = .personalAllSources
        timeLapse.periodFilter = .allTime
        // INVARIANT: Apple 5.1.3 Option B — HealthKit on-device visual export opt-in resets to OFF on every session.
        timeLapse.includeHealthKitVisualsOnDevice = false
        timeLapse.errorMessage = nil
        timeLapse.statusMessage = nil
        // INVARIANT: Never reuse a Frame-1 summary preview stub (isLoading == true or track == nil) as a hydrated focused ride,
        // and only reuse rideDetail display segments when privacy mask toggles match.
        if let focusRideId,
           !rideDetail.isLoading,
           let detail = rideDetail.ride,
           detail.id == focusRideId,
           detail.track != nil {
            timeLapseFocusRide = detail
            timeLapse.focusRideTitle = RideHistoryUiFormatter.formatRideTitle(
                title: detail.title,
                startedAtMs: detail.startedAtMs
            )
            if rideDetail.isMaskPrivacyZonesOnPreview == timeLapse.isMaskPrivacyZonesEnabled {
                timeLapse.focusTrackSegments = rideDetail.mapDisplaySegments.isEmpty
                    ? rideDetail.displaySegments
                    : rideDetail.mapDisplaySegments
            } else {
                timeLapse.focusTrackSegments = []
            }
        } else {
            timeLapseFocusRide = nil
            timeLapse.focusRideTitle = nil
            timeLapse.focusTrackSegments = []
        }
        navigate(to: .atlasTimeLapse)
    }

    private nonisolated static func isFocusRideEligibleForScope(
        _ focusRide: PersistedRideDetail?,
        scope: TimeLapseScope
    ) -> Bool {
        guard let focusRide else { return false }
        if scope == .shareSafeNonHealthKit {
            return !focusRide.provenance.sourceProvider.isHealthKit && focusRide.provenance.socialVisibilityEligible
        }
        return true
    }

    public func loadAtlasTimeLapse(reduceMotion: Bool) {
        timeLapseLoadGeneration &+= 1
        let generation = timeLapseLoadGeneration
        timeLapseLoadTask?.cancel()
        stopTimeLapsePlayback()
        timeLapse.isLoading = true
        timeLapse.errorMessage = nil

        let zonesProviderBox = UncheckedSendableClosure(value: onActivePrivacyZones)
        let centerResolverBox = UncheckedSendableClosure(value: onResolveH3Center)
        let shareSafeLoader = onLoadShareSafeHexUnlockTimeline
        let personalLoader = onLoadPersonalHexUnlockTimeline
        let summariesLoader = onLoadRideSummaries
        let detailLoader = onLoadRideDetail
        let focusRideId = timeLapseFocusRideId
        let existingFocusRide = timeLapseFocusRide
        let needsSummaries = rideHistory.allSummaries.isEmpty
        let existingSummaries = rideHistory.allSummaries
        let existingShareableFallback = onShareableUnlockedHexIds
        let initialScope = timeLapse.scope
        let initialPeriodFilter = timeLapse.periodFilter
        let initialMaskEnabled = timeLapse.isMaskPrivacyZonesEnabled
        let nowMs = voiceClockEpochMs()

        timeLapseLoadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.timeLapseLoadGeneration == generation {
                    self.timeLapse.isLoading = false
                }
            }
            do {
                async let shareSafeTask: [PersistedTimedHexUnlock] = {
                    if let shareSafeLoader {
                        return try await shareSafeLoader()
                    }
                    return (existingShareableFallback?() ?? [])
                        .sorted()
                        .map { PersistedTimedHexUnlock(hexId: $0, unlockedAtMs: 0, isSocialAndBackupEligible: true) }
                }()
                async let personalTask: [PersistedTimedHexUnlock]? = {
                    if let personalLoader {
                        return try await personalLoader()
                    }
                    return nil
                }()
                async let summariesTask: [PersistedRideSummary]? = {
                    guard needsSummaries, let summariesLoader else { return nil }
                    return try? await summariesLoader()
                }()
                async let focusRideTask: PersistedRideDetail? = {
                    guard let focusRideId else { return nil }
                    if let existingFocusRide, existingFocusRide.id == focusRideId, existingFocusRide.track != nil {
                        return existingFocusRide
                    }
                    return try? await detailLoader?(focusRideId)
                }()

                let shareSafeHexes = try await shareSafeTask
                let personalHexes = (try await personalTask) ?? shareSafeHexes
                let loadedSummaries = await summariesTask
                let resolvedFocusRide = await focusRideTask
                guard !Task.isCancelled, self.timeLapseLoadGeneration == generation else { return }

                let allSummaries: [PersistedRideSummary]
                if let loadedSummaries {
                    self.rideHistory.allSummaries = loadedSummaries
                    self.rideHistory.recomputeFilteredTotals()
                    allSummaries = loadedSummaries
                } else {
                    allSummaries = existingSummaries
                }

                self.cachedShareSafeHexTimeline = shareSafeHexes
                self.cachedPersonalHexTimeline = personalHexes
                self.timeLapseFocusRide = resolvedFocusRide

                let hasHkRides = allSummaries.contains { $0.provenance.sourceProvider.isHealthKit }
                    || (resolvedFocusRide?.provenance.sourceProvider.isHealthKit == true)
                let hasHkHexes = personalHexes.contains { !$0.isSocialAndBackupEligible }
                self.timeLapse.hasHealthKitData = hasHkRides || hasHkHexes
                self.timeLapse.hasAnyPersonalData = !personalHexes.isEmpty || !allSummaries.isEmpty || resolvedFocusRide != nil

                // Capture live user selections in case user toggled scope/period/privacy while loaders were in flight.
                let effectiveScope = self.timeLapse.scope
                let effectivePeriodFilter = self.timeLapse.periodFilter
                let effectiveMaskEnabled = self.timeLapse.isMaskPrivacyZonesEnabled
                let sourceHexes = (effectiveScope == .shareSafeNonHealthKit) ? shareSafeHexes : personalHexes
                let focusEligibleForScope = Self.isFocusRideEligibleForScope(resolvedFocusRide, scope: effectiveScope)
                let existingFocusSegments: [PersistedTrackSegment] = (focusEligibleForScope && effectiveMaskEnabled == initialMaskEnabled)
                    ? self.timeLapse.focusTrackSegments
                    : []

                let built = await Task.detached(priority: .userInitiated) { () -> (
                    zones: [PersistedPrivacyZone],
                    focusSegments: [PersistedTrackSegment],
                    timeline: AtlasTimeLapseTimeline
                ) in
                    let activeZones = (zonesProviderBox.value?() ?? []).filter(\.active)
                    let maskActive = effectiveMaskEnabled && !activeZones.isEmpty
                    let focusSegments: [PersistedTrackSegment]
                    if !focusEligibleForScope {
                        focusSegments = []
                    } else if !existingFocusSegments.isEmpty {
                        focusSegments = existingFocusSegments
                    } else if let focusTrack = resolvedFocusRide?.track {
                        let rawMasked = RideDetailTrackGeometry.computeDisplaySegments(
                            track: focusTrack,
                            activePrivacyZones: activeZones,
                            maskPrivacyZones: maskActive
                        )
                        focusSegments = RideDetailTrackGeometry.simplifyForMapDisplay(
                            rawMasked,
                            maxVertices: RideDetailTrackGeometry.maxMapDisplayVertices,
                            activePrivacyZones: activeZones,
                            maskPrivacyZones: maskActive
                        )
                    } else {
                        focusSegments = []
                    }
                    let hasTrackVertices = focusSegments.contains { $0.points.count >= 2 }
                    let timeline = AtlasTimeLapseEngine.buildTimeline(
                        unlockedHexes: sourceHexes,
                        rideSummaries: allSummaries,
                        scope: effectiveScope,
                        periodFilter: effectivePeriodFilter,
                        nowEpochMs: nowMs,
                        activePrivacyZones: activeZones,
                        maskPrivacyZones: maskActive,
                        hexCenterResolver: centerResolverBox.value,
                        privacyTrimSeed: 42,
                        forExternalShare: false,
                        focusRide: resolvedFocusRide,
                        hasFocusTrackVertices: hasTrackVertices
                    )
                    return (activeZones, focusSegments, timeline)
                }.value

                guard !Task.isCancelled, self.timeLapseLoadGeneration == generation else { return }
                self.cachedTimeLapseActivePrivacyZones = built.zones
                self.timeLapse.activePrivacyZoneCount = built.zones.count
                self.timeLapse.activePrivacyRadiusMeters = built.zones.map { Int($0.radiusMeters.rounded()) }.max()
                if let resolvedFocusRide {
                    self.timeLapse.focusRideTitle = RideHistoryUiFormatter.formatRideTitle(
                        title: resolvedFocusRide.title,
                        startedAtMs: resolvedFocusRide.startedAtMs
                    )
                }

                // If user changed scope/period/privacy while detached timeline build was running, honor live state cleanly.
                if self.timeLapse.scope != effectiveScope
                    || self.timeLapse.periodFilter != effectivePeriodFilter
                    || self.timeLapse.isMaskPrivacyZonesEnabled != effectiveMaskEnabled {
                    self.rebuildTimeLapseTimeline(reduceMotion: reduceMotion, autoStartIfAllowed: false)
                    return
                }

                if resolvedFocusRide != nil {
                    self.timeLapse.focusTrackSegments = (focusEligibleForScope && !built.timeline.isEmpty) ? built.focusSegments : []
                }
                self.timeLapse.timeline = built.timeline
                self.timeLapse.currentKeyframeIndex = built.timeline.initialKeyframeIndex(reduceMotion: reduceMotion)
                let userToggledDuringLoad = (self.timeLapse.scope != initialScope
                    || self.timeLapse.periodFilter != initialPeriodFilter
                    || self.timeLapse.isMaskPrivacyZonesEnabled != initialMaskEnabled)
                if !userToggledDuringLoad && built.timeline.shouldAutoPlayOnOpen(reduceMotion: reduceMotion) {
                    self.startTimeLapsePlayback(reduceMotion: reduceMotion)
                } else {
                    self.timeLapse.isPlaying = false
                }
            } catch is CancellationError {
                return
            } catch {
                guard self.timeLapseLoadGeneration == generation else { return }
                self.timeLapse.errorMessage = "Не удалось загрузить историю для таймлапса."
            }
        }
    }

    public func waitForTimeLapseLoad() async {
        await timeLapseLoadTask?.value
    }

    public func setTimeLapseScope(_ scope: TimeLapseScope, reduceMotion: Bool) {
        guard timeLapse.scope != scope else { return }
        stopTimeLapsePlayback()
        timeLapse.scope = scope
        rebuildTimeLapseTimeline(reduceMotion: reduceMotion, autoStartIfAllowed: false)
    }

    public func setTimeLapsePeriodFilter(_ period: TimeLapsePeriodFilter, reduceMotion: Bool) {
        guard timeLapse.periodFilter != period else { return }
        stopTimeLapsePlayback()
        timeLapse.periodFilter = period
        rebuildTimeLapseTimeline(reduceMotion: reduceMotion, autoStartIfAllowed: false)
    }

    public func setTimeLapseMaskPrivacyZones(_ enabled: Bool, reduceMotion: Bool) {
        guard timeLapse.isMaskPrivacyZonesEnabled != enabled else { return }
        stopTimeLapsePlayback()
        timeLapse.isMaskPrivacyZonesEnabled = enabled
        rebuildTimeLapseTimeline(reduceMotion: reduceMotion, autoStartIfAllowed: false)
    }

    public func setTimeLapseIncludeHealthKitVisualsOnDevice(_ enabled: Bool) {
        timeLapse.includeHealthKitVisualsOnDevice = enabled
        if enabled {
            timeLapse.errorMessage = nil
        }
    }

    public var requiresHealthKitOptInForTimeLapseExport: Bool {
        guard !timeLapse.includeHealthKitVisualsOnDevice, timeLapse.hasHealthKitData else { return false }
        let cutoffMs = timeLapse.periodFilter.cutoffEpochMs(nowEpochMs: voiceClockEpochMs())
        let hasShareSafeInPeriod = cachedShareSafeHexTimeline.contains { item in
            guard item.isSocialAndBackupEligible else { return false }
            if let cutoffMs, item.unlockedAtMs > 0, item.unlockedAtMs < cutoffMs { return false }
            return true
        }
        return !hasShareSafeInPeriod
    }

    public func scrubTimeLapse(progress: Double) {
        stopTimeLapsePlayback()
        guard let kf = timeLapse.timeline.keyframeAtProgress(progress) else { return }
        timeLapse.currentKeyframeIndex = kf.index
    }

    public func cycleTimeLapseSpeed() {
        timeLapse.speed = timeLapse.speed.nextSpeed
    }

    public func restartTimeLapse(reduceMotion: Bool) {
        stopTimeLapsePlayback()
        guard !timeLapse.timeline.keyframes.isEmpty else { return }
        timeLapse.currentKeyframeIndex = 0
        startTimeLapsePlayback(reduceMotion: reduceMotion)
    }

    public func toggleTimeLapsePlayback(reduceMotion: Bool) {
        if timeLapse.isPlaying {
            stopTimeLapsePlayback()
        } else {
            if timeLapse.currentKeyframeIndex >= max(0, timeLapse.timeline.keyframes.count - 1) {
                timeLapse.currentKeyframeIndex = 0
            }
            startTimeLapsePlayback(reduceMotion: reduceMotion)
        }
    }

    public func stopTimeLapsePlayback() {
        timeLapsePlaybackTask?.cancel()
        timeLapsePlaybackTask = nil
        timeLapse.isPlaying = false
    }

    public func startTimeLapseVideoExport(
        theme: TvTheme,
        resolution: TimeLapseVideoResolutionPreset = .hd1080p,
        includeHealthKitVisualsOnDevice: Bool = false
    ) {
        guard !timeLapse.videoExportState.isInProgress else { return }
        stopTimeLapsePlayback()
        timeLapse.errorMessage = nil
        timeLapse.statusMessage = nil
        timeLapse.videoExportState = .preparing

        let activeZones = (onActivePrivacyZones?() ?? []).filter(\.active)
        let centerResolver: (UInt64) -> RedactedGeoPoint? = { [weak self] hexId in
            self?.onResolveH3Center?(hexId) ?? H3CellGeometry.cellToLatLng(hexId)
        }
        let cityName = RegionPackDisplayNameResolver.localizedName(
            packId: atlasMap.activePackName,
            fallback: atlasMap.locationTitle
        )
        let sourceHexes = includeHealthKitVisualsOnDevice
            ? (!cachedPersonalHexTimeline.isEmpty ? cachedPersonalHexTimeline : cachedShareSafeHexTimeline)
            : cachedShareSafeHexTimeline
        let planResult = TimeLapseVideoExportPlanner.buildPlan(
            shareSafeUnlockedHexes: sourceHexes,
            rideSummaries: rideHistory.allSummaries,
            activePrivacyZones: activeZones,
            periodFilter: timeLapse.periodFilter,
            nowEpochMs: voiceClockEpochMs(),
            hexCenterResolver: centerResolver,
            resolution: resolution,
            totalRideableHexCount: activeRegionPackTotalHexCount,
            cityNameRu: cityName,
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice
        )

        let plan: TimeLapseVideoExportPlan
        switch planResult {
        case .rejected(let messageRu, _, _):
            timeLapse.videoExportState = .error(message: messageRu)
            timeLapse.errorMessage = messageRu
            return
        case .ready(let readyPlan):
            plan = readyPlan
        }

        let mapProvider = mapViewportProvider as? LiveMapLibreViewportProvider
        let nativeCore = mapProvider?.attachedNativeCore
        let gazetteerEntries = onLoadGazetteerMacroEntries?() ?? []
        let customRunner = timeLapseMp4ExportRunner

        videoExportGeneration &+= 1
        let generation = videoExportGeneration
        timeLapseVideoExportTask?.cancel()
        timeLapseVideoEncodingTask?.cancel()
        timeLapseVideoEncodingTask = nil

        timeLapseVideoExportTask = Task { @MainActor [weak self] in
            guard let self, self.videoExportGeneration == generation else { return }
            #if canImport(MapLibre) && canImport(UIKit)
            let baseMapImage: CGImage? = await mapProvider?.captureCleanTimeLapseBaseSnapshotAsync(
                theme: theme,
                cameraFrame: plan.cameraFrame
            )
            #else
            let baseMapImage: CGImage? = nil
            #endif
            guard self.videoExportGeneration == generation else { return }
            guard !Task.isCancelled else {
                self.timeLapse.videoExportState = .idle
                self.timeLapseVideoExportTask = nil
                return
            }
            self.timeLapse.videoExportState = .encoding(progressPercent: 1)

            let progressHandler: @Sendable (Int) -> Void = { [weak self] pct in
                Task { @MainActor [weak self] in
                    guard let self,
                          self.videoExportGeneration == generation,
                          self.timeLapse.videoExportState.isInProgress else { return }
                    self.timeLapse.videoExportState = .encoding(progressPercent: pct)
                }
            }
            let encodingTask = Task.detached(priority: .userInitiated) { () async throws -> URL in
                if let customRunner {
                    return try await customRunner(plan, theme, baseMapImage, gazetteerEntries, nativeCore, progressHandler)
                }
                let exporter = TimeLapseMp4Exporter()
                return try await exporter.exportMp4(
                    plan: plan,
                    theme: theme,
                    baseMapImage: baseMapImage,
                    gazetteerEntries: gazetteerEntries,
                    nativeCore: nativeCore,
                    onProgressPercent: progressHandler
                )
            }
            self.timeLapseVideoEncodingTask = encodingTask
            do {
                let outputURL = try await withTaskCancellationHandler {
                    try await encodingTask.value
                } onCancel: {
                    encodingTask.cancel()
                }
                guard self.videoExportGeneration == generation, !Task.isCancelled else {
                    try? FileManager.default.removeItem(at: outputURL)
                    if self.videoExportGeneration == generation {
                        self.timeLapse.videoExportState = .idle
                        self.timeLapseVideoEncodingTask = nil
                        self.timeLapseVideoExportTask = nil
                    }
                    return
                }
                self.timeLapse.errorMessage = nil
                self.timeLapse.statusMessage = "Видео 9:16 готово к отправке"
                self.timeLapse.videoExportState = .ready(outputURL: outputURL)
            } catch TimeLapseMp4ExportError.cancelled {
                if self.videoExportGeneration == generation {
                    self.timeLapse.videoExportState = .idle
                }
            } catch is CancellationError {
                if self.videoExportGeneration == generation {
                    self.timeLapse.videoExportState = .idle
                }
            } catch {
                if self.videoExportGeneration == generation {
                    let msg = "Не удалось подготовить видео 9:16."
                    self.timeLapse.videoExportState = .error(message: msg)
                    self.timeLapse.errorMessage = msg
                }
            }
            if self.videoExportGeneration == generation {
                self.timeLapseVideoEncodingTask = nil
                self.timeLapseVideoExportTask = nil
            }
        }
    }

    public func cancelTimeLapseVideoExport() {
        videoExportGeneration &+= 1
        timeLapseVideoExportTask?.cancel()
        timeLapseVideoExportTask = nil
        timeLapseVideoEncodingTask?.cancel()
        timeLapseVideoEncodingTask = nil
        switch timeLapse.videoExportState {
        case .ready(let outputURL):
            TraVerseShareTempStorage.cleanupExportedFile(at: outputURL)
            timeLapse.videoExportState = .idle
        case .preparing, .encoding:
            timeLapse.videoExportState = .idle
        case .idle, .error:
            break
        }
    }

    public func consumeReadyTimeLapseVideoExport() {
        if case .ready = timeLapse.videoExportState {
            timeLapse.videoExportState = .idle
        }
    }

    // INVARIANT: Apple 5.1.3 strict share lock — default path ALWAYS reads cachedShareSafeHexTimeline (main.sqlite ONLY) + enforces PrivacyZone masking.
    public func buildShareSafeTimeLapseTimelineForExport() -> AtlasTimeLapseTimeline? {
        buildTimeLapseTimelineForExport(includeHealthKitVisualsOnDevice: false)
    }

    // INVARIANT: Apple 5.1.3 Option B — personal HK hexes are allowed ONLY when includeHealthKitVisualsOnDevice == true
    // after explicit user opt-in, with mandatory PrivacyZone masking and 100% on-device rendering (zero biometrics).
    public func buildTimeLapseTimelineForExport(
        includeHealthKitVisualsOnDevice: Bool = false
    ) -> AtlasTimeLapseTimeline? {
        let activeZones = (onActivePrivacyZones?() ?? []).filter(\.active)
        let sourceHexes = includeHealthKitVisualsOnDevice
            ? (!cachedPersonalHexTimeline.isEmpty ? cachedPersonalHexTimeline : cachedShareSafeHexTimeline)
            : cachedShareSafeHexTimeline
        let timeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: sourceHexes,
            rideSummaries: rideHistory.allSummaries,
            scope: includeHealthKitVisualsOnDevice ? .personalAllSources : .shareSafeNonHealthKit,
            periodFilter: timeLapse.periodFilter,
            nowEpochMs: voiceClockEpochMs(),
            activePrivacyZones: activeZones,
            maskPrivacyZones: true,
            hexCenterResolver: onResolveH3Center,
            privacyTrimSeed: UInt64(bitPattern: Int64(Date().timeIntervalSince1970 * 1_000.0)),
            forExternalShare: true,
            allowOnDeviceHealthVisualExport: includeHealthKitVisualsOnDevice
        )
        return timeline.isEmpty ? nil : timeline
    }

    private func rebuildTimeLapseTimeline(reduceMotion: Bool, autoStartIfAllowed: Bool) {
        let activeZones = cachedTimeLapseActivePrivacyZones.isEmpty
            ? (onActivePrivacyZones?() ?? []).filter(\.active)
            : cachedTimeLapseActivePrivacyZones
        timeLapse.activePrivacyZoneCount = activeZones.count
        timeLapse.activePrivacyRadiusMeters = activeZones.map { Int($0.radiusMeters.rounded()) }.max()
        let sourceHexes = (timeLapse.scope == .shareSafeNonHealthKit)
            ? cachedShareSafeHexTimeline
            : cachedPersonalHexTimeline
        let maskActive = timeLapse.isMaskPrivacyZonesEnabled && !activeZones.isEmpty
        let focusEligibleForScope = Self.isFocusRideEligibleForScope(timeLapseFocusRide, scope: timeLapse.scope)
        var candidateFocusSegments: [PersistedTrackSegment] = []
        if !focusEligibleForScope {
            candidateFocusSegments = []
        } else if let focusTrack = timeLapseFocusRide?.track {
            let masked = RideDetailTrackGeometry.computeDisplaySegments(
                track: focusTrack,
                activePrivacyZones: activeZones,
                maskPrivacyZones: maskActive
            )
            candidateFocusSegments = RideDetailTrackGeometry.simplifyForMapDisplay(
                masked,
                maxVertices: RideDetailTrackGeometry.maxMapDisplayVertices,
                activePrivacyZones: activeZones,
                maskPrivacyZones: maskActive
            )
        } else {
            candidateFocusSegments = timeLapse.focusTrackSegments
        }
        let hasTrackVertices = candidateFocusSegments.contains { $0.points.count >= 2 }
        let timeline = AtlasTimeLapseEngine.buildTimeline(
            unlockedHexes: sourceHexes,
            rideSummaries: rideHistory.allSummaries,
            scope: timeLapse.scope,
            periodFilter: timeLapse.periodFilter,
            nowEpochMs: voiceClockEpochMs(),
            activePrivacyZones: activeZones,
            maskPrivacyZones: maskActive,
            hexCenterResolver: onResolveH3Center,
            privacyTrimSeed: 42,
            forExternalShare: false,
            focusRide: timeLapseFocusRide,
            hasFocusTrackVertices: hasTrackVertices
        )
        timeLapse.focusTrackSegments = (focusEligibleForScope && !timeline.isEmpty) ? candidateFocusSegments : []
        timeLapse.timeline = timeline
        timeLapse.currentKeyframeIndex = timeline.initialKeyframeIndex(reduceMotion: reduceMotion)
        if autoStartIfAllowed && timeline.shouldAutoPlayOnOpen(reduceMotion: reduceMotion) {
            startTimeLapsePlayback(reduceMotion: reduceMotion)
        } else {
            timeLapse.isPlaying = false
        }
    }

    private func startTimeLapsePlayback(reduceMotion: Bool) {
        let count = timeLapse.timeline.keyframes.count
        guard count > 1 else {
            timeLapse.isPlaying = false
            return
        }
        timeLapsePlaybackTask?.cancel()
        timeLapse.isPlaying = true
        timeLapsePlaybackTask = Task { @MainActor [weak self] in
            guard let self else { return }
            while !Task.isCancelled && self.timeLapse.isPlaying {
                let delayMs = AtlasTimeLapseEngine.frameDelayMs(
                    keyframeCount: self.timeLapse.timeline.keyframes.count,
                    speed: self.timeLapse.speed,
                    reduceMotion: reduceMotion
                )
                try? await Task.sleep(nanoseconds: delayMs * 1_000_000)
                guard !Task.isCancelled && self.timeLapse.isPlaying else { break }
                let lastIdx = max(0, self.timeLapse.timeline.keyframes.count - 1)
                if self.timeLapse.currentKeyframeIndex >= lastIdx {
                    self.timeLapse.isPlaying = false
                    break
                }
                self.timeLapse.currentKeyframeIndex += 1
            }
        }
    }

    // INVARIANT: Zero-PII diagnostic export (no coordinates, no H3 cell IDs, no personal paths).
    public func exportDiagnosticsReport() -> URL? {
        let payload: [String: Any] = [
            "app": "TraVerse",
            "version": "2.0",
            "theme": visualThemeSelection.rawValue,
            "rideCount": manualBackup.rideCount,
            "bikeCount": bikeGarage.bikeCount,
            "privacyZoneCount": privacyZone.activeZoneCount,
            "downloadedPackCount": regionPackManager.downloadedPackCount,
            "hasProAccess": effectiveHasProAccess,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys]) else {
            return nil
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("traverse-diagnostics.json")
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    public func recalculateGarageMileage() {
        appGraph?.bikeGarage.recalculateMileage()
    }

    public var hasHealthKitHexesForMilestonePostcard: Bool {
        if let allIds = onUnlockedHexIds?(), let shareIds = onShareableUnlockedHexIds?(),
           !allIds.subtracting(shareIds).isEmpty {
            return true
        }
        return rideHistory.allSummaries.contains { $0.provenance.sourceProvider.isHealthKit }
    }

    private func evaluateTerritoryDashboardSnapshot(forHexIds hexIds: Set<UInt64>) -> TerritoryDashboardSnapshot {
        let regionName = atlasMap.activePackName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? atlasMap.locationTitle
            : atlasMap.activePackName
        let totalRideable = activeRegionPackTotalHexCount ?? 0
        let completedQuests = onCompletedQuestsCount?() ?? 0
        let neighborsProvider = onResolveH3Neighbors ?? { [$0] }
        let activePackId = regionPackManager.activePackId
            ?? regionPackManager.packs.first(where: \.isActive)?.packId

        let installedPacks: [InstalledRegionPackDescriptor]
        if let providedPacks = onInstalledRegionPacks?() {
            installedPacks = providedPacks
        } else {
            installedPacks = regionPackManager.packs
                .filter(\.isDownloaded)
                .map { item in
                    InstalledRegionPackDescriptor(
                        packId: item.packId,
                        totalRideableHexCount: item.hexCount > 0 ? item.hexCount : (item.isActive ? totalRideable : 0),
                        bbox: item.isActive ? onActivePackBBox?() : nil
                    )
                }
        }

        if !installedPacks.isEmpty {
            let packProgress = TerritoryMilestoneEvaluator.buildRegionPackExplorationProgress(
                installedPacks: installedPacks,
                activePackId: activePackId,
                shareableHexIds: hexIds,
                countInPackHexIndex: { [weak self] packId, ids in
                    self?.onCountHexesInPack?(packId, ids)
                },
                hexCenterResolver: { [weak self] cellId in
                    self?.onResolveH3Center?(cellId)
                }
            )
            return TerritoryMilestoneEvaluator.evaluateDashboard(
                shareableHexIds: hexIds,
                regionName: regionName,
                activePackTotalRideableHexCount: totalRideable,
                regionPacks: packProgress,
                completedQuestsCount: completedQuests,
                neighborsOf: neighborsProvider
            )
        }

        let activeInPackCount: Int?
        let exploredPacks: Int
        if let bbox = onActivePackBBox?(), let centerResolver = onResolveH3Center {
            let matched = hexIds.reduce(into: 0) { count, cellId in
                guard let center = centerResolver(cellId) else { return }
                if center.lonDeg >= bbox.minLon, center.lonDeg <= bbox.maxLon,
                   center.latDeg >= bbox.minLat, center.latDeg <= bbox.maxLat {
                    count += 1
                }
            }
            activeInPackCount = matched
            exploredPacks = matched > 0 ? 1 : 0
        } else {
            activeInPackCount = nil
            exploredPacks = hexIds.isEmpty ? 0 : 1
        }

        return TerritoryMilestoneEvaluator.evaluateDashboard(
            shareableHexIds: hexIds,
            regionName: regionName,
            activePackTotalRideableHexCount: totalRideable,
            activePackUnlockedShareableHexCount: activeInPackCount,
            exploredPackCount: exploredPacks,
            completedQuestsCount: completedQuests,
            neighborsOf: neighborsProvider
        )
    }

    public func refreshTerritoryDashboard() {
        // INVARIANT: Apple 5.1.3 — strictly use shareable (non-APPLE_HEALTHKIT) hexes from main.sqlite.
        let shareableIds = onShareableUnlockedHexIds?() ?? []
        territoryDashboard = evaluateTerritoryDashboardSnapshot(forHexIds: shareableIds)
        if currentRoute == .postRideShareCard { refreshPostcardAtlasCoverage() }
    }

    public func buildLiveMilestonePostcardSpec(
        includeHealthKitVisualsOnDevice: Bool = false,
        maskPrivacyZones: Bool = true
    ) -> MilestonePostcardSpec {
        let hexIds: Set<UInt64>
        let effectiveDashboard: TerritoryDashboardSnapshot
        if includeHealthKitVisualsOnDevice {
            let personalIds = onUnlockedHexIds?() ?? onShareableUnlockedHexIds?() ?? []
            hexIds = personalIds
            effectiveDashboard = evaluateTerritoryDashboardSnapshot(forHexIds: personalIds)
        } else {
            hexIds = onShareableUnlockedHexIds?() ?? []
            effectiveDashboard = territoryDashboard
        }
        let activeZones = (onActivePrivacyZones?() ?? []).filter(\.active)
        // INVARIANT: Apple 5.1.3 Option B — Privacy Zone masking is ALWAYS forced when HealthKit hexes are included.
        let effectiveZones = (maskPrivacyZones || includeHealthKitVisualsOnDevice) ? activeZones : []
        let centerResolver = onResolveH3Center ?? { _ in nil }
        let neighborsProvider = onResolveH3Neighbors ?? { [$0] }
        return TerritoryMilestoneEvaluator.buildMilestonePostcardSpec(
            dashboard: effectiveDashboard,
            shareableHexIds: hexIds,
            activePrivacyZones: effectiveZones,
            hexCenterResolver: centerResolver,
            neighborsOf: neighborsProvider,
            includesHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice
        )
    }

    @discardableResult
    public func prepareMilestonePostcard(
        includeHealthKitVisualsOnDevice: Bool = false
    ) -> MilestonePostcardSpec {
        let spec = buildLiveMilestonePostcardSpec(
            includeHealthKitVisualsOnDevice: includeHealthKitVisualsOnDevice,
            maskPrivacyZones: true
        )
        milestonePostcardSpec = spec
        return spec
    }

    public func openMilestonePostcard() {
        milestoneShareStatusMessage = nil
        milestoneShareErrorMessage = nil
        includeHealthKitInMilestonePostcard = false
        refreshTerritoryDashboard()
        _ = prepareMilestonePostcard(includeHealthKitVisualsOnDevice: false)
        navigate(to: .dataMilestoneShareCard)
    }

    // MARK: - Ride History & Ride Detail (v1.2-D)

    public func refreshRideHistory() {
        guard let loader = onLoadRideSummaries else {
            rideHistory.recomputeFilteredTotals()
            return
        }
        rideHistoryGeneration &+= 1
        let generation = rideHistoryGeneration
        rideHistoryRefreshTask?.cancel()
        rideHistory.isLoading = true
        rideHistory.errorMessage = nil
        rideHistoryRefreshTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.rideHistoryGeneration == generation {
                    self.rideHistory.isLoading = false
                }
            }
            do {
                let summaries = try await loader()
                guard !Task.isCancelled, self.rideHistoryGeneration == generation else { return }
                self.rideHistory.allSummaries = summaries
                self.rideHistory.errorMessage = nil
                self.rideHistory.recomputeFilteredTotals()
                if let loadSilhouettes = self.onLoadRideSilhouettes,
                   let silhouettes = try? await loadSilhouettes(),
                   !Task.isCancelled,
                   self.rideHistoryGeneration == generation {
                    self.rideTrackSilhouettes = silhouettes
                }
            } catch is CancellationError {
                return
            } catch {
                guard self.rideHistoryGeneration == generation else { return }
                self.rideHistory.errorMessage = "Не удалось загрузить историю заездов."
            }
        }
    }

    public func waitForRideHistoryRefresh() async {
        await rideHistoryRefreshTask?.value
    }

    public func setRideHistorySourceFilter(_ filter: RideHistorySourceFilter) {
        rideHistory.sourceFilter = filter
        rideHistory.recomputeFilteredTotals()
    }

    public func setRideHistoryBikeFilter(_ bikeId: String?) {
        rideHistory.bikeFilterId = bikeId
        rideHistory.recomputeFilteredTotals()
    }

    public func resetRideHistoryFilters() {
        rideHistory.sourceFilter = .all
        rideHistory.bikeFilterId = nil
        rideHistory.recomputeFilteredTotals()
    }

    public func openRideDetail(rideId: String) {
        navigate(to: .rideDetail(rideId: rideId))
    }

    public func loadRideDetail(rideId: String) {
        rideDetailGeneration &+= 1
        let generation = rideDetailGeneration
        rideDetailLoadTask?.cancel()
        rideDetailEnrichedTrack = nil
        rideDetailSegmentScrubbers = []
        rideDetailSegmentScrubberTotalMeters = 0.0

        // INVARIANT: Clear previous ride synchronously before loading so edit/export/delete cannot act on stale data,
        // while immediately hydrating Frame-1 summary header/metrics (< 16 ms) from cached rideHistory.allSummaries when available.
        let preserveMask = rideDetail.isMaskPrivacyZonesOnPreview
        if let summary = rideHistory.allSummaries.first(where: { $0.id == rideId }) {
            let previewRide = PersistedRideDetail(
                id: summary.id,
                riderId: summary.riderId,
                bikeId: summary.bikeId,
                questId: summary.questId,
                title: summary.title,
                startedAtMs: summary.startedAtMs,
                endedAtMs: summary.endedAtMs,
                distanceMeters: summary.distanceMeters,
                unlockedHexIds: [],
                track: nil,
                provenance: summary.provenance
            )
            let shareAllowed = previewRide.isExternalShareAllowed
            rideDetail = RideDetailUiSnapshot(
                isLoading: true,
                requestedRideId: rideId,
                ride: previewRide,
                summaryUnlockedHexCount: summary.unlockedHexCount,
                displaySegments: [],
                mapDisplaySegments: [],
                activePrivacyZones: [],
                isMaskPrivacyZonesOnPreview: preserveMask,
                isExternalShareAllowed: shareAllowed,
                shareBlockedReason: shareAllowed ? nil : RideDetailUiSnapshot.healthKitShareBlockedMessageRu
            )
        } else {
            rideDetail = RideDetailUiSnapshot(
                isLoading: true,
                requestedRideId: rideId,
                isMaskPrivacyZonesOnPreview: preserveMask
            )
        }

        guard let loader = onLoadRideDetail else {
            rideDetail.isLoading = false
            rideDetail.errorMessage = "Заезд не найден"
            return
        }

        let zonesProviderBox = UncheckedSendableClosure(value: onActivePrivacyZones)
        let elevationResolver = onResolveElevationMeters
        let batchElevationResolver = onResolveElevationMetersBatch

        rideDetailLoadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.rideDetailGeneration == generation && self.rideDetail.requestedRideId == rideId {
                    self.rideDetail.isLoading = false
                }
            }
            do {
                let loaded = try await loader(rideId)
                guard !Task.isCancelled,
                      self.rideDetailGeneration == generation,
                      self.rideDetail.requestedRideId == rideId else { return }
                guard let loaded else {
                    self.rideDetail.ride = nil
                    self.rideDetail.summaryUnlockedHexCount = nil
                    self.rideDetail.displaySegments = []
                    self.rideDetail.mapDisplaySegments = []
                    self.rideDetail.activePrivacyZones = []
                    self.rideDetail.errorMessage = "Заезд не найден"
                    return
                }
                let maskOnPreview = self.rideDetail.isMaskPrivacyZonesOnPreview
                let prepared = await Task.detached(priority: .userInitiated) { () -> PreparedRideDetailPayload in
                    Self.prepareRideDetailPayloadOffMain(
                        loaded: loaded,
                        maskOnPreview: maskOnPreview,
                        zonesProvider: zonesProviderBox.value,
                        elevationResolver: elevationResolver,
                        batchElevationResolver: batchElevationResolver
                    )
                }.value
                guard !Task.isCancelled,
                      self.rideDetailGeneration == generation,
                      self.rideDetail.requestedRideId == rideId else { return }
                self.commitPreparedRideDetailPayload(prepared, maskOnPreview: maskOnPreview)
            } catch is CancellationError {
                return
            } catch {
                guard self.rideDetailGeneration == generation,
                      self.rideDetail.requestedRideId == rideId else { return }
                self.rideDetail.errorMessage = "Не удалось загрузить детали заезда."
            }
        }
    }

    public func waitForRideDetailLoad() async {
        await rideDetailLoadTask?.value
    }

    public func applyLoadedRideDetail(_ loaded: PersistedRideDetail) {
        let maskOnPreview = rideDetail.isMaskPrivacyZonesOnPreview
        let prepared = Self.prepareRideDetailPayloadOffMain(
            loaded: loaded,
            maskOnPreview: maskOnPreview,
            zonesProvider: onActivePrivacyZones,
            elevationResolver: onResolveElevationMeters,
            batchElevationResolver: onResolveElevationMetersBatch
        )
        commitPreparedRideDetailPayload(prepared, maskOnPreview: maskOnPreview)
    }

    private func commitPreparedRideDetailPayload(
        _ prepared: PreparedRideDetailPayload,
        maskOnPreview: Bool
    ) {
        let shareAllowed = prepared.ride.isExternalShareAllowed
        rideDetailEnrichedTrack = prepared.enrichedTrack
        rideDetailSegmentScrubbers = prepared.scrubberEntries
        rideDetailSegmentScrubberTotalMeters = prepared.scrubberTotalMeters
        rideDetail = RideDetailUiSnapshot(
            isLoading: false,
            isSavingMetadata: false,
            isPreparingExport: false,
            isDeleting: false,
            requestedRideId: prepared.ride.id,
            ride: prepared.ride,
            summaryUnlockedHexCount: prepared.ride.unlockedHexIds.count,
            displaySegments: prepared.displaySegments,
            mapDisplaySegments: prepared.mapDisplaySegments,
            activePrivacyZones: prepared.activeZones,
            isMaskPrivacyZonesOnPreview: maskOnPreview,
            activePrivacyZoneCount: prepared.activeZones.count,
            activePrivacyRadiusMeters: prepared.activeRadius,
            isExternalShareAllowed: shareAllowed,
            shareBlockedReason: shareAllowed ? nil : RideDetailUiSnapshot.healthKitShareBlockedMessageRu,
            elevationProfile: prepared.profile,
            elevationScrubFraction: nil,
            statusMessage: nil,
            errorMessage: nil
        )
    }

    private nonisolated static func prepareRideDetailPayloadOffMain(
        loaded: PersistedRideDetail,
        maskOnPreview: Bool,
        zonesProvider: (() -> [PersistedPrivacyZone])?,
        elevationResolver: NativeElevationProvider?,
        batchElevationResolver: (@Sendable ([(lat: Double, lng: Double)]) -> [Double?])?
    ) -> PreparedRideDetailPayload {
        let activeZones = (zonesProvider?() ?? []).filter(\.active)
        let activeRadius = activeZones.map { Int($0.radiusMeters.rounded()) }.max()
        // Single-pass anchor-sampled DEM enrichment (<= 128 anchors + linear interpolation) shared by profile & scrubber.
        let enrichedTrack = RideElevationProfileSnapshot.enrichTrackWithAnchorDemElevations(
            track: loaded.track,
            elevationResolver: elevationResolver,
            batchElevationResolver: batchElevationResolver
        )
        let profile = RideElevationProfileSnapshot.computeFromPreResolvedTrack(enrichedTrack)
        let displaySegments = RideDetailTrackGeometry.computeDisplaySegments(
            track: enrichedTrack,
            activePrivacyZones: activeZones,
            maskPrivacyZones: maskOnPreview
        )
        let mapDisplaySegments = RideDetailTrackGeometry.simplifyForMapDisplay(
            displaySegments,
            maxVertices: RideDetailTrackGeometry.maxMapDisplayVertices,
            activePrivacyZones: activeZones,
            maskPrivacyZones: maskOnPreview
        )
        let (scrubberEntries, scrubberTotalMeters) = buildRideDetailElevationScrubberEntries(from: displaySegments)
        return PreparedRideDetailPayload(
            ride: loaded,
            enrichedTrack: enrichedTrack,
            activeZones: activeZones,
            activeRadius: activeRadius,
            profile: profile,
            displaySegments: displaySegments,
            mapDisplaySegments: mapDisplaySegments,
            scrubberEntries: scrubberEntries,
            scrubberTotalMeters: scrubberTotalMeters
        )
    }

    public func toggleRideDetailPrivacyPreview() {
        let nextMask = !rideDetail.isMaskPrivacyZonesOnPreview
        let activeZones = (onActivePrivacyZones?() ?? []).filter(\.active)
        rideDetail.isMaskPrivacyZonesOnPreview = nextMask
        rideDetail.activePrivacyZones = activeZones
        rideDetail.activePrivacyZoneCount = activeZones.count
        rideDetail.activePrivacyRadiusMeters = activeZones.map { Int($0.radiusMeters.rounded()) }.max()
        let sourceTrack = rideDetailEnrichedTrack ?? rideDetail.ride?.track
        let updatedSegments = RideDetailTrackGeometry.computeDisplaySegments(
            track: sourceTrack,
            activePrivacyZones: activeZones,
            maskPrivacyZones: nextMask
        )
        rideDetail.displaySegments = updatedSegments
        rideDetail.mapDisplaySegments = RideDetailTrackGeometry.simplifyForMapDisplay(
            updatedSegments,
            maxVertices: RideDetailTrackGeometry.maxMapDisplayVertices,
            activePrivacyZones: activeZones,
            maskPrivacyZones: nextMask
        )
        rebuildRideDetailElevationScrubber(from: updatedSegments)
        rideDetail.elevationScrubFraction = nil
    }

    public func scrubRideDetailElevation(fraction: Double?) {
        rideDetail.elevationScrubFraction = fraction.flatMap { $0.isFinite ? min(max($0, 0.0), 1.0) : nil }
    }

    public func rideDetailScrubCoordinate(for fraction: Double?) -> RedactedGeoPoint? {
        guard let fraction, fraction.isFinite else { return nil }
        guard !rideDetailSegmentScrubbers.isEmpty else { return nil }
        let clamped = min(max(fraction, 0.0), 1.0)
        let candidate: RedactedGeoPoint?
        if rideDetailSegmentScrubberTotalMeters > 1e-6 {
            let targetDist = clamped * rideDetailSegmentScrubberTotalMeters
            let entry = rideDetailSegmentScrubbers.first(where: { targetDist <= $0.cumulativeEndMeters })
                ?? rideDetailSegmentScrubbers[rideDetailSegmentScrubbers.count - 1]
            let localFraction: Double = entry.distanceMeters > 1e-9
                ? min(max((targetDist - entry.cumulativeStartMeters) / entry.distanceMeters, 0.0), 1.0)
                : 0.0
            if let sample = entry.scrubber.sampleAt(fraction: localFraction) {
                candidate = sample.coordinate
            } else {
                candidate = Self.interpolateWithinSegment(entry.points, fraction: localFraction)
            }
        } else {
            let idx = min(
                max(Int((clamped * Double(rideDetailSegmentScrubbers.count - 1)).rounded()), 0),
                rideDetailSegmentScrubbers.count - 1
            )
            candidate = rideDetailSegmentScrubbers[idx].points.first
        }
        guard let candidate else { return nil }
        // INVARIANT: ADR-003/006 — never expose a scrub marker coordinate inside an active Privacy Zone while privacy preview is enabled;
        // read from cached `rideDetail.activePrivacyZones` with ZERO SQLite calls during 60 Hz chart scrubbing.
        if rideDetail.isMaskPrivacyZonesOnPreview {
            if Self.isCoordinateInsideAnyPrivacyZone(candidate, zones: rideDetail.activePrivacyZones) {
                return nil
            }
        }
        return candidate
    }

    // INVARIANT: Build per-segment scrubbers strictly over individual displaySegments so scrubbing NEVER interpolates a chord across a Privacy Zone or pause gap.
    private func rebuildRideDetailElevationScrubber(from segments: [PersistedTrackSegment]) {
        let (entries, totalMeters) = Self.buildRideDetailElevationScrubberEntries(from: segments)
        rideDetailSegmentScrubbers = entries
        rideDetailSegmentScrubberTotalMeters = totalMeters
    }

    private nonisolated static func buildRideDetailElevationScrubberEntries(
        from segments: [PersistedTrackSegment]
    ) -> ([RideDetailSegmentScrubberEntry], Double) {
        var entries: [RideDetailSegmentScrubberEntry] = []
        entries.reserveCapacity(segments.count)
        var runningMeters = 0.0
        for segment in segments {
            let validPts = segment.points.filter { $0.latDeg.isFinite && $0.lonDeg.isFinite }
            guard !validPts.isEmpty else { continue }
            let geoPts = validPts.map { RedactedGeoPoint(latDeg: $0.latDeg, lonDeg: $0.lonDeg) }
            let elevSamples: [Double?] = validPts.map { $0.altitudeMeters }
            let scrubber = ElevationProfileScrubber.build(
                routePoints: geoPts,
                elevationSamplesMeters: elevSamples
            )
            let segMeters: Double
            if !scrubber.isEmpty {
                segMeters = scrubber.totalDistanceKm * 1_000.0
            } else {
                var acc = 0.0
                if geoPts.count >= 2 {
                    for i in 1..<geoPts.count {
                        let d = LiveLocationFixFilter.haversineMeters(
                            lat1: geoPts[i - 1].latDeg,
                            lon1: geoPts[i - 1].lonDeg,
                            lat2: geoPts[i].latDeg,
                            lon2: geoPts[i].lonDeg
                        )
                        if d.isFinite && d > 0 { acc += d }
                    }
                }
                segMeters = acc
            }
            entries.append(
                RideDetailSegmentScrubberEntry(
                    scrubber: scrubber,
                    points: geoPts,
                    distanceMeters: segMeters,
                    cumulativeStartMeters: runningMeters,
                    cumulativeEndMeters: runningMeters + segMeters
                )
            )
            runningMeters += segMeters
        }
        return (entries, runningMeters)
    }

    private static func interpolateWithinSegment(
        _ points: [RedactedGeoPoint],
        fraction: Double
    ) -> RedactedGeoPoint? {
        guard !points.isEmpty else { return nil }
        if points.count == 1 { return points[0] }
        let clamped = min(max(fraction, 0.0), 1.0)
        var cumDist = [Double](repeating: 0.0, count: points.count)
        for i in 1..<points.count {
            let seg = LiveLocationFixFilter.haversineMeters(
                lat1: points[i - 1].latDeg,
                lon1: points[i - 1].lonDeg,
                lat2: points[i].latDeg,
                lon2: points[i].lonDeg
            )
            cumDist[i] = cumDist[i - 1] + (seg.isFinite && seg > 0 ? seg : 0.0)
        }
        let total = cumDist[points.count - 1]
        guard total > 1e-9 else { return points[0] }
        let target = clamped * total
        var lo = 0
        var hi = points.count - 1
        while lo + 1 < hi {
            let mid = (lo + hi) >> 1
            if cumDist[mid] <= target { lo = mid } else { hi = mid }
        }
        let segLen = cumDist[hi] - cumDist[lo]
        let t = segLen > 1e-9 ? min(max((target - cumDist[lo]) / segLen, 0.0), 1.0) : 0.0
        let lat = points[lo].latDeg + (points[hi].latDeg - points[lo].latDeg) * t
        var dLon = points[hi].lonDeg - points[lo].lonDeg
        if dLon > 180.0 { dLon -= 360.0 } else if dLon < -180.0 { dLon += 360.0 }
        var lon = points[lo].lonDeg + dLon * t
        if lon > 180.0 { lon -= 360.0 } else if lon < -180.0 { lon += 360.0 }
        return RedactedGeoPoint(latDeg: lat, lonDeg: lon)
    }

    private static func isCoordinateInsideAnyPrivacyZone(
        _ point: RedactedGeoPoint,
        zones: [PersistedPrivacyZone]
    ) -> Bool {
        for zone in zones where zone.active && zone.radiusMeters.isFinite && zone.radiusMeters > 0 {
            let distReal = LiveLocationFixFilter.haversineMeters(
                lat1: point.latDeg,
                lon1: point.lonDeg,
                lat2: zone.centerLatDeg,
                lon2: zone.centerLonDeg
            )
            if distReal <= zone.radiusMeters {
                return true
            }
            // INVARIANT: PersistedPrivacyZone.jitterLatDeg/jitterLonDeg are angular deltas; effectiveCenter* holds the masked circle center.
            let distEffective = LiveLocationFixFilter.haversineMeters(
                lat1: point.latDeg,
                lon1: point.lonDeg,
                lat2: zone.effectiveCenterLatDeg,
                lon2: zone.effectiveCenterLonDeg
            )
            if distEffective <= zone.radiusMeters {
                return true
            }
        }
        return false
    }

    @discardableResult
    public func saveRideDetailMetadata(title: String?, bikeId: String?) async -> Bool {
        guard !rideDetail.isLoading, !rideDetail.isSavingMetadata, !rideDetail.isDeleting,
              let currentRide = rideDetail.ride else {
            return false
        }
        guard let updater = onUpdateRideMetadata else {
            rideDetail.errorMessage = "Сервис редактирования заезда не подключён."
            return false
        }

        let trimmedTitle = title?.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedTitle = (trimmedTitle?.isEmpty == false) ? trimmedTitle : nil
        // INVARIANT: Safe deleted-bike fallback — coerce unknown bikeId to nil so pure title renaming never fails.
        let safeBikeId = RideHistoryUiFormatter.resolveEditableBikeId(
            rideBikeId: bikeId,
            availableBikes: bikeGarage.bikes
        )

        rideDetail.isSavingMetadata = true
        rideDetail.errorMessage = nil
        rideDetail.statusMessage = nil
        defer { rideDetail.isSavingMetadata = false }

        do {
            let updated = try await updater(currentRide.id, normalizedTitle, safeBikeId)
            guard updated else {
                rideDetail.errorMessage = "Не удалось обновить данные заезда."
                return false
            }
            if let reloaded = try? await onLoadRideDetail?(currentRide.id) {
                applyLoadedRideDetail(reloaded)
            } else {
                let fallbackUpdated = PersistedRideDetail(
                    id: currentRide.id,
                    riderId: currentRide.riderId,
                    bikeId: safeBikeId,
                    questId: currentRide.questId,
                    title: normalizedTitle,
                    startedAtMs: currentRide.startedAtMs,
                    endedAtMs: currentRide.endedAtMs,
                    distanceMeters: currentRide.distanceMeters,
                    unlockedHexIds: currentRide.unlockedHexIds,
                    track: currentRide.track,
                    provenance: currentRide.provenance
                )
                applyLoadedRideDetail(fallbackUpdated)
            }
            rideDetail.statusMessage = "Изменения сохранены"
            appGraph?.bikeGarage.loadGarage()
            refreshDatabaseSummary()
            refreshRideHistory()
            return true
        } catch {
            rideDetail.errorMessage = "Не удалось сохранить изменения заезда."
            return false
        }
    }

    public func prepareMaskedSegmentsForExternalRideExport(
        includeHealthKitVisualsOnDevice: Bool = false
    ) -> [PersistedTrackSegment]? {
        guard let ride = rideDetail.ride else {
            rideDetail.errorMessage = "Сначала загрузите заезд для экспорта."
            return nil
        }
        // INVARIANT: Apple 5.1.3(i) — default external share & raw .gpx export strictly reject APPLE_HEALTHKIT rides.
        // Only explicit opt-in on-device visual postcard rendering (includeHealthKitVisualsOnDevice == true) is allowed,
        // with mandatory PrivacyZone masking and zero biometrics.
        let isHealthKitAllowedOnDevice = includeHealthKitVisualsOnDevice && ride.provenance.sourceProvider.isHealthKit
        if !isHealthKitAllowedOnDevice && (ride.provenance.sourceProvider.isHealthKit || !ride.isExternalShareAllowed) {
            rideDetail.isExternalShareAllowed = false
            rideDetail.shareBlockedReason = RideDetailUiSnapshot.healthKitShareBlockedMessageRu
            rideDetail.errorMessage = RideDetailUiSnapshot.healthKitShareBlockedMessageRu
            return nil
        }
        let activeZones = (onActivePrivacyZones?() ?? []).filter(\.active)
        // INVARIANT: External exports ALWAYS mask active Privacy Zones regardless of local on-device preview toggle.
        let masked = RideDetailTrackGeometry.computeDisplaySegments(
            track: ride.track,
            activePrivacyZones: activeZones,
            maskPrivacyZones: true
        )
        return masked
    }

    public func exportRideDetailGpx() async -> URL? {
        guard !rideDetail.isPreparingExport else { return nil }
        rideDetail.errorMessage = nil
        rideDetail.statusMessage = nil

        // INVARIANT: Apple 5.1.3(ii) — raw .gpx export of APPLE_HEALTHKIT rides MUST stay strictly blocked.
        guard let ride = rideDetail.ride,
              let maskedSegments = prepareMaskedSegmentsForExternalRideExport(includeHealthKitVisualsOnDevice: false) else {
            return nil
        }
        let nonEmptyPoints = maskedSegments.flatMap(\.points)
        guard !nonEmptyPoints.isEmpty else {
            rideDetail.errorMessage = "После маскирования Privacy Zone не осталось точек трека для .GPX."
            return nil
        }

        rideDetail.isPreparingExport = true
        defer { rideDetail.isPreparingExport = false }

        let displayTitle = RideHistoryUiFormatter.formatRideTitle(
            title: ride.title,
            startedAtMs: ride.startedAtMs
        )
        do {
            let fileURL: URL
            if let customExporter = onExportRideGpx {
                fileURL = try await customExporter(ride.id, displayTitle, maskedSegments)
            } else {
                fileURL = try RideDetailTrackGeometry.writeMaskedGpxFile(
                    rideId: ride.id,
                    title: displayTitle,
                    maskedSegments: maskedSegments
                )
            }
            lastSharedGpxFileURL = fileURL
            rideDetail.statusMessage = "Файл .GPX 1.1 (Privacy-safe) готов к отправке"
            return fileURL
        } catch {
            rideDetail.errorMessage = "Не удалось подготовить .GPX 1.1 файл."
            return nil
        }
    }

    @discardableResult
    public func deleteCurrentRideDetail() async -> Bool {
        guard !rideDetail.isLoading, !rideDetail.isDeleting, !rideDetail.isSavingMetadata,
              let currentRide = rideDetail.ride else {
            return false
        }
        guard let deleter = onDeleteRide else {
            rideDetail.errorMessage = "Сервис удаления заезда не подключён."
            return false
        }

        rideDetail.isDeleting = true
        rideDetail.errorMessage = nil
        defer { rideDetail.isDeleting = false }

        do {
            let deleted = try await deleter(currentRide.id)
            guard deleted else {
                rideDetail.errorMessage = "Заезд уже удалён или не найден."
                return false
            }
            rideDetail = .empty
            if case .rideDetail = currentRoute {
                if let previous = navigationHistory.popLast() {
                    navigate(to: previous, recordHistory: false)
                } else {
                    navigate(to: .dataHub, recordHistory: false)
                }
            }
            await reloadMapCells()
            appGraph?.bikeGarage.loadGarage()
            refreshDatabaseSummary()
            refreshTerritoryDashboard()
            refreshRideHistory()
            return true
        } catch {
            rideDetail.errorMessage = "Не удалось удалить заезд."
            return false
        }
    }

    public static func formatGarageDistanceKm(_ distanceKm: Double) -> String {
        guard distanceKm.isFinite, distanceKm > 0.0 else { return "0 КМ" }
        if distanceKm < 10.0 {
            return String(format: "%.1f КМ", max(0.1, distanceKm))
        }
        return "\(formatGroupedInt(Int(distanceKm.rounded()))) КМ"
    }

    public static func formatDatabaseSize(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "0 МБ" }
        if bytes < 1_048_576 {
            let kb = max(1, Int((Double(bytes) / 1024.0).rounded()))
            return "\(kb) КБ"
        }
        return String(format: "%.1f МБ", Double(bytes) / (1024.0 * 1024.0))
    }

    public static func formatGroupedInt(_ value: Int) -> String {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.groupingSeparator = " "
        return formatter.string(from: NSNumber(value: max(0, value))) ?? "\(max(0, value))"
    }

    public nonisolated static func russianHexWord(for count: Int) -> String {
        let n = abs(count) % 100
        let rem10 = n % 10
        if n >= 11 && n <= 14 { return "гексов" }
        if rem10 == 1 { return "гекс" }
        if rem10 >= 2 && rem10 <= 4 { return "гекса" }
        return "гексов"
    }

    public nonisolated static func russianNewHexPhrase(for count: Int) -> String {
        let n = abs(count) % 100
        let rem10 = n % 10
        if n >= 11 && n <= 14 { return "новых гексов" }
        if rem10 == 1 { return "новый гекс" }
        if rem10 >= 2 && rem10 <= 4 { return "новых гекса" }
        return "новых гексов"
    }

    public static func russianHexWordUpper(_ count: Int) -> String {
        let absCount = abs(count)
        let mod100 = absCount % 100
        let mod10 = absCount % 10
        if mod10 == 1 && mod100 != 11 { return "ГЕКС" }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) { return "ГЕКСА" }
        return "ГЕКСОВ"
    }

    public static func formatZoneCountUpper(_ count: Int) -> String {
        let absCount = abs(count)
        let mod100 = absCount % 100
        let mod10 = absCount % 10
        if mod10 == 1 && mod100 != 11 { return "\(count) ЗОНА" }
        if (2...4).contains(mod10) && !(12...14).contains(mod100) { return "\(count) ЗОНЫ" }
        return "\(count) ЗОН"
    }

    public func exportManualAtlasZip(destinationDirectoryURL: URL? = nil) async {
        manualBackup.errorMessage = nil
        guard let backupPort, let storagePaths = appGraph?.storagePaths else {
            manualBackup.errorMessage = "Не удалось создать резервную копию — сервис недоступен. Ваши поездки не изменены."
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
            manualBackup.errorMessage = "Не удалось создать резервную копию. Попробуйте ещё раз."
        }
    }

    public func restoreManualAtlasZip(from archiveURL: URL) async {
        manualBackup.errorMessage = nil
        guard let backupPort, let storagePaths = appGraph?.storagePaths else {
            manualBackup.errorMessage = "Не удалось восстановить резервную копию — сервис недоступен. Ваши поездки не изменены."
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
            appGraph?.bikeGarage.loadGarage()
            refreshTerritoryDashboard()
            refreshRideHistory()
            let shortHash = String(result.sha256Hex.prefix(12)).uppercased()
            let digestStatus = result.sidecarVerified ? "подтверждён" : "вычислен"
            manualBackup.checksumVerifiedMessage = "SHA-256 \(shortHash) \(digestStatus) · восстановлено \(result.restoredRideCount) Ride"
        } catch {
            manualBackup.errorMessage = "Файл резервной копии повреждён или неполный — ваши поездки не изменены."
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
        navigate(to: preferredAtlasRoute)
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
        applyDevProEntitlementOverrideIfNeeded()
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

public struct TraVersePrivacyZoneSaveResult: Sendable, Equatable {
    public let saved: Bool
    public let zoneId: String?

    public init(saved: Bool, zoneId: String? = nil) {
        self.saved = saved
        self.zoneId = zoneId
    }
}

public protocol TraVerseKmpIntentForwarding: AnyObject, Sendable {
    func startRide(title: String?) -> Bool
    func startRide(title: String?, questId: String?) -> Bool
    func loadPostRideSummary(rideId: String)
    func loadCompletedRideSummaryIfAvailable()
    func prepareExportPreview(seed: Int64, forSocialShare: Bool)
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?) -> Bool
    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?, updateExisting: Bool) -> Bool
    func savePrivacyZoneReturningId(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool,
        targetZoneId: String?
    ) -> TraVersePrivacyZoneSaveResult
    func startActivityImport(fileURLs: [URL]) -> Bool
    func overrideQuarantinedDescent()
    func selectPaywallSku(_ sku: TraVersePaywallSku)
    func purchaseSelectedSku()
    func continueFree()
    func saveBike(id: String?, name: String, profile: BikeValhallaProfile, chainKmOffset: Double?, isDefault: Bool) -> Bool
    func saveBike(
        id: String?,
        name: String,
        profile: BikeValhallaProfile,
        chainKmOffset: Double?,
        chainKmLimit: Double?,
        padsKmOffset: Double?,
        padsKmLimit: Double?,
        isDefault: Bool
    ) -> Bool
    func saveBike(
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
    ) -> Bool
    func deleteBike(id: String) -> Bool
    func deletePrivacyZone(zoneId: String) -> Bool
}

public extension TraVerseKmpIntentForwarding {
    func startRide(title: String?, questId: String?) -> Bool {
        startRide(title: title)
    }

    func savePrivacyZone(name: String, radiusMeters: Double, center: RedactedGeoPoint?, updateExisting: Bool) -> Bool {
        savePrivacyZone(name: name, radiusMeters: radiusMeters, center: center)
    }

    func savePrivacyZoneReturningId(
        name: String,
        radiusMeters: Double,
        center: RedactedGeoPoint?,
        updateExisting: Bool,
        targetZoneId: String?
    ) -> TraVersePrivacyZoneSaveResult {
        let ok = savePrivacyZone(
            name: name,
            radiusMeters: radiusMeters,
            center: center,
            updateExisting: updateExisting
        )
        return TraVersePrivacyZoneSaveResult(saved: ok, zoneId: ok ? targetZoneId : nil)
    }

    func saveBike(id: String?, name: String, profile: BikeValhallaProfile, chainKmOffset: Double?, isDefault: Bool) -> Bool {
        false
    }

    func saveBike(
        id: String?,
        name: String,
        profile: BikeValhallaProfile,
        chainKmOffset: Double?,
        chainKmLimit: Double?,
        padsKmOffset: Double?,
        padsKmLimit: Double?,
        isDefault: Bool
    ) -> Bool {
        saveBike(id: id, name: name, profile: profile, chainKmOffset: chainKmOffset, isDefault: isDefault)
    }

    func saveBike(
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
        saveBike(
            id: id,
            name: name,
            profile: profile,
            chainKmOffset: chainKmOffset,
            chainKmLimit: chainKmLimit,
            padsKmOffset: padsKmOffset,
            padsKmLimit: padsKmLimit,
            isDefault: isDefault
        )
    }

    func deleteBike(id: String) -> Bool {
        false
    }

    func deletePrivacyZone(zoneId: String) -> Bool {
        false
    }
}
