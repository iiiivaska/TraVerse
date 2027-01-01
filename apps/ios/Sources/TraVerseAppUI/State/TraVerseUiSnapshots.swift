import Foundation
import TraVerseAppCore
import TraVerseDesignSystem

public enum TraVerseFogMode: String, CaseIterable, Sendable, Equatable, Hashable {
    case fogOfWar
    case hexGrid
    case cleanMap
}

public enum TraVerseRidePhase: String, CaseIterable, Sendable, Equatable, Hashable {
    case idle
    case recording
    case paused
    case finalizing
    case summary
}

public enum TraVerseIntegrityClassification: String, CaseIterable, Sendable, Equatable, Hashable {
    case clean
    case trimmedMotorized
    case userOverriddenDescent
}

public enum TraVerseBulkImportPhase: String, CaseIterable, Sendable, Equatable, Hashable {
    case idle
    case running
    case completed
    case cancelled
}

public enum TraVerseBuildEntitlementPolicy {
    public static var isCompileTimeDevProUnlockEnabled: Bool {
        #if TRAVERSE_DEV_PRO_UNLOCK
        return true
        #else
        return false
        #endif
    }
}

public enum TraVerseVisualThemeSelection: String, CaseIterable, Codable, Identifiable, Sendable, Equatable, Hashable {
    case auto
    case alabaster
    case alpine
    case obsidian

    // Backward-compatible TraVerse 2.0 aliases (Cube -> Alabaster, Horizon -> Alpine, Vice -> Obsidian)
    public static let cube: TraVerseVisualThemeSelection = .alabaster
    public static let horizon: TraVerseVisualThemeSelection = .alpine
    public static let vice: TraVerseVisualThemeSelection = .obsidian

    public static func fromStorageCode(_ raw: String?) -> TraVerseVisualThemeSelection? {
        guard let normalized = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !normalized.isEmpty else { return nil }
        switch normalized {
        case "auto": return .auto
        case "alabaster", "cube": return .alabaster
        case "alpine", "horizon": return .alpine
        case "obsidian", "vice": return .obsidian
        default: return nil
        }
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        let raw = try container.decode(String.self)
        guard let resolved = TraVerseVisualThemeSelection.fromStorageCode(raw) else {
            throw DecodingError.dataCorruptedError(
                in: container,
                debugDescription: "Unknown TraVerseVisualThemeSelection value: \(raw)"
            )
        }
        self = resolved
    }

    public var id: String { rawValue }

    public var displayNameRu: String {
        switch self {
        case .auto: return "Авто"
        case .alabaster: return "Alabaster"
        case .alpine: return "Alpine"
        case .obsidian: return "Obsidian"
        }
    }
}

public enum TraVerseThemePreference: String, CaseIterable, Identifiable, Sendable, Equatable, Hashable {
    case auto
    case light
    case dark

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .auto: return "Авто"
        case .light: return "День"
        case .dark: return "Ночь"
        }
    }
}

public enum TraVersePrimaryTab: String, CaseIterable, Identifiable, Sendable, Equatable, Hashable {
    case atlas
    case data
    case garage
    case settings

    public static let importBackup: TraVersePrimaryTab = .data

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .atlas: return "Карта"
        case .data: return "Журнал"
        case .garage: return "Гараж"
        case .settings: return "Настройки"
        }
    }

    public var icon: TvIcon {
        switch self {
        case .atlas: return .map
        case .data: return .journal
        case .garage: return .bicycle
        case .settings: return .settings
        }
    }
}

public enum TraVerseAccessTier: String, CaseIterable, Sendable, Equatable, Hashable {
    case free
    case proTrial
    case proActive
    case proOfflineGrace
    case proLifetime
    case pendingUi

    public var hasProAccess: Bool {
        switch self {
        case .proTrial, .proActive, .proOfflineGrace, .proLifetime:
            return true
        case .free, .pendingUi:
            return false
        }
    }
}

public enum TraVersePaywallSku: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case proAnnual = "traverse_pro_annual"
    case proMonthly = "traverse_pro_monthly"
    case foundingLifetime = "traverse_founding_lifetime"

    public var id: String { rawValue }
}

public enum TraVerseGarageTab: String, CaseIterable, Sendable, Equatable, Hashable {
    case maintenance
    case rides
}

public enum RegionPackDisplayNameResolver {
    private static let localizedNames: [String: String] = [
        "ru-mow-moscow": "Москва",
        "ru-mow-moscow-center": "Москва · Центр",
        "ru-spe-saint-petersburg": "Санкт-Петербург",
        "by-hm-minsk": "Минск",
    ]

    private struct InstalledManifestIdentity: Decodable {
        let schema_version: Int
        let pack_id: String
        let pack_version: String
        let graph_epoch_id: String
    }

    private static func verifiedInstalledManifest(
        in directory: URL
    ) -> (data: Data, identity: InstalledManifestIdentity)? {
        let id = directory.lastPathComponent
        let file = directory.appendingPathComponent("manifest.json")
        guard directory.isFileURL, RegionPackPathValidator.isValidPackID(id),
              (try? directory.resourceValues(forKeys: [.isSymbolicLinkKey]).isSymbolicLink) == false,
              let info = try? file.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey]),
              info.isRegularFile == true, info.isSymbolicLink == false, let size = info.fileSize,
              size > 0, size <= RegionPackCatalogClient.maxCatalogBytes,
              let data = try? Data(contentsOf: file), data.count == size,
              let identity = try? JSONDecoder().decode(InstalledManifestIdentity.self, from: data),
              identity.schema_version == 1, identity.pack_id == id else { return nil }
        return (data, identity)
    }

    public static func installedBBox(in directory: URL) -> RegionPackCatalogBBox? {
        struct ManifestBounds: Decodable {
            let bbox: RegionPackCatalogBBox
        }
        guard let manifest = verifiedInstalledManifest(in: directory),
              let bounds = try? JSONDecoder().decode(ManifestBounds.self, from: manifest.data),
              (try? bounds.bbox.validate()) != nil else { return nil }
        return bounds.bbox
    }

    public static func installedTitle(in directory: URL, entry: RegionPackCatalogEntry?) -> String {
        let fallback = "Офлайн-карта"
        guard let (data, identity) = verifiedInstalledManifest(in: directory) else { return fallback }
        let id = identity.pack_id
        if let mapped = localizedNames[id] { return mapped }
        guard let entry, entry.packId == id, entry.epoch == identity.graph_epoch_id,
              entry.manifestPath.split(separator: "/").suffix(3).map(String.init) == [id, identity.pack_version, "manifest.json"],
              AtlasBackupPreconditionValidator.sha256Hex(of: data) == entry.manifestSha256 else { return fallback }
        let title = entry.displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty, title != id, title.rangeOfCharacter(from: .controlCharacters) == nil else { return fallback }
        return title
    }

    public static func localizedName(packId: String, fallback: String? = nil) -> String {
        if let mapped = localizedNames[packId] {
            return mapped
        }
        if let trimmed = fallback?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty {
            return trimmed
        }
        return packId
    }
}

public struct RegionPackManagerItemSnapshot: Sendable, Equatable, Hashable, Identifiable {
    public var id: String { packId }
    public let packId: String
    public let displayName: String
    public let sizeBytes: Int64
    public let hexCount: Int
    public let epoch: String
    public var isDownloaded: Bool
    public var isActive: Bool
    public var isHomePack: Bool
    public var isDownloading: Bool
    public var downloadFraction: Double

    public var sizeMiB: Double {
        Double(max(0, sizeBytes)) / (1024.0 * 1024.0)
    }

    public var sizeLabel: String {
        guard sizeBytes > 0 else { return "—" }
        if sizeMiB >= 10.0 {
            return "\(Int(sizeMiB.rounded())) МБ"
        }
        return String(format: "%.1f МБ", sizeMiB)
    }

    public init(
        packId: String,
        displayName: String,
        sizeBytes: Int64,
        hexCount: Int = 0,
        epoch: String = "v1",
        isDownloaded: Bool = false,
        isActive: Bool = false,
        isHomePack: Bool = false,
        isDownloading: Bool = false,
        downloadFraction: Double = 0.0
    ) {
        self.packId = packId
        self.displayName = RegionPackDisplayNameResolver.localizedName(packId: packId, fallback: displayName)
        self.sizeBytes = max(0, sizeBytes)
        self.hexCount = max(0, hexCount)
        self.epoch = epoch
        self.isDownloaded = isDownloaded
        self.isActive = isActive
        self.isHomePack = isHomePack
        self.isDownloading = isDownloading
        self.downloadFraction = min(max(downloadFraction, 0.0), 1.0)
    }
}

public struct RegionPackManagerSnapshot: Sendable, Equatable {
    public static let freeMaxDownloadedPacks = 1
    public static let homePackSwitchCooldownMs: Int64 = 30 * 24 * 60 * 60 * 1_000
    public static let dayMs: Int64 = 24 * 60 * 60 * 1_000

    public var packs: [RegionPackManagerItemSnapshot]
    public var activePackId: String?
    public var homePackId: String?
    public var downloadingPackId: String?
    public var lastHomePackSwitchEpochMs: Int64?
    public var maxSeenWallClockMs: Int64
    public var homePackCooldownDaysRemaining: Int?
    public var freeLimitBannerMessage: String?
    public var errorMessage: String?

    public var downloadedPackCount: Int {
        packs.filter(\.isDownloaded).count
    }

    public init(
        packs: [RegionPackManagerItemSnapshot] = Self.defaultFallbackPacks,
        activePackId: String? = nil,
        homePackId: String? = nil,
        downloadingPackId: String? = nil,
        lastHomePackSwitchEpochMs: Int64? = nil,
        maxSeenWallClockMs: Int64 = 0,
        homePackCooldownDaysRemaining: Int? = nil,
        freeLimitBannerMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.packs = packs
        self.activePackId = activePackId
        self.homePackId = homePackId
        self.downloadingPackId = downloadingPackId
        self.lastHomePackSwitchEpochMs = lastHomePackSwitchEpochMs
        self.maxSeenWallClockMs = max(0, maxSeenWallClockMs)
        self.homePackCooldownDaysRemaining = homePackCooldownDaysRemaining
        self.freeLimitBannerMessage = freeLimitBannerMessage
        self.errorMessage = errorMessage
    }

    public static let defaultFallbackPacks: [RegionPackManagerItemSnapshot] = [
        RegionPackManagerItemSnapshot(
            packId: "ru-mow-moscow",
            displayName: "Москва",
            sizeBytes: 94 * 1024 * 1024
        ),
        RegionPackManagerItemSnapshot(
            packId: "ru-mow-moscow-center",
            displayName: "Москва · Центр",
            sizeBytes: 20 * 1024 * 1024
        ),
        RegionPackManagerItemSnapshot(
            packId: "ru-spe-saint-petersburg",
            displayName: "Санкт-Петербург",
            sizeBytes: 98 * 1024 * 1024
        ),
        RegionPackManagerItemSnapshot(
            packId: "by-hm-minsk",
            displayName: "Минск",
            sizeBytes: 61 * 1024 * 1024
        ),
    ]

    public static let defaultCatalog = RegionPackManagerSnapshot()
}

public struct ObservedPrivacyZoneSnapshot: Sendable, Equatable {
    public let id: String
    public let name: String
    public let centerLatDeg: Double
    public let centerLonDeg: Double
    public let radiusMeters: Double

    public init(
        id: String,
        name: String,
        centerLatDeg: Double,
        centerLonDeg: Double,
        radiusMeters: Double
    ) {
        self.id = id
        self.name = name
        self.centerLatDeg = centerLatDeg
        self.centerLonDeg = centerLonDeg
        self.radiusMeters = radiusMeters
    }
}

public struct RegionPackRowSnapshot: Sendable, Equatable, Hashable, Identifiable {
    public let id: String
    public let name: String
    public let subtitle: String
    public let actionLabel: String
    public let state: TvDownloadRowState
    public let progress: Double

    public init(
        id: String,
        name: String,
        subtitle: String,
        actionLabel: String,
        state: TvDownloadRowState,
        progress: Double
    ) {
        self.id = id
        self.name = name
        self.subtitle = subtitle
        self.actionLabel = actionLabel
        self.state = state
        self.progress = progress
    }
}

public enum AtlasExpandedSheetTab: String, CaseIterable, Identifiable, Sendable, Equatable, Hashable {
    case fogQuests = "FOG_QUESTS"
    case savedRoutes = "SAVED_ROUTES"

    public var id: String { rawValue }

    public var labelRu: String {
        switch self {
        case .fogQuests: return "Квесты в туман"
        case .savedRoutes: return "Мои маршруты"
        }
    }
}

public enum HudDistanceSecondaryMetric: Int, CaseIterable, Sendable, Equatable {
    case remainingOrDone = 0
    case avgSpeed = 1
    case elevationGain = 2

    public var next: HudDistanceSecondaryMetric {
        HudDistanceSecondaryMetric(rawValue: (rawValue + 1) % Self.allCases.count) ?? .remainingOrDone
    }
}

public struct AtlasMapUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var locationTitle: String
    public var unlockedPercent: Int
    public var unlockedHexCount: Int
    public var fogMode: TraVerseFogMode
    public var isFogOverlayVisible: Bool
    public var isOffline: Bool
    public var isReliefMode: Bool
    public var isRoutingInProgress: Bool
    public var privacyZoneMasked: Bool
    public var locationAuthorization: LocationAuthorizationStatus
    public var activePackName: String
    public var activePackSizeLabel: String
    public var activePackVersion: String
    public var activeDownloadProgress: Double
    public var hasOfflineDownloadInterruption: Bool
    public var questEyebrowLight: String
    public var questTitleLight: String
    public var questSubtitleLight: String
    public var questPrimaryMetaLight: String
    public var questSecondaryMetaLight: String
    public var questEyebrowDark: String
    public var questTitleDark: String
    public var questSubtitleDark: String
    public var questPrimaryMetaDark: String
    public var questSecondaryMetaDark: String
    public var questEstimatedMinutes: Int
    public var questOriginNotice: String?
    public var isQuestUsingUserLocation: Bool
    public var isUserOutsideInstalledPackBounds: Bool
    public var locationStatusNotice: String?
    public var reliefElevationGainText: String
    public var reliefMaxGradeText: String
    public var reliefPeakLabel: String
    public var reliefSurfaceText: String
    public var reliefElevationSamplesMeters: [Double]
    public var errorMessage: String?
    public var isManualRouteBuilderActive: Bool
    public var manualSelectedHexes: [ManualSelectedRouteHex]
    public var manualRouteReturnToOrigin: Bool
    public var manualRouteDistanceKm: Double
    public var manualRouteEstimatedMinutes: Int
    public var manualRouteNewHexCount: Int
    public var manualRouteElevationGainMeters: Double
    public var manualRouteHasDemData: Bool
    public var manualRouteHasComputedRoute: Bool
    public var manualRouteProfileTag: String
    public var manualRouteTitle: String
    public var manualRouteToastMessage: String?
    public var manualRouteToastIsError: Bool
    public var exactWaypoints: [PlannedWaypoint]
    public var canUndoExactWaypoint: Bool
    public var routingPreferences: TraVerseRoutingPreferences
    public var smartLoopPreset: LoopDistancePreset
    public var smartLoopStrategy: FogLoopStrategy
    public var smartLoopVariantIndex: Int
    public var smartLoopSectorTitle: String?
    public var isCyclewaysLayerVisible: Bool
    public var isContoursLayerVisible: Bool
    public var isBuildings3DLayerVisible: Bool
    public var elevationScrubFraction: Double?
    public var elevationScrubMeters: Double?
    public var elevationScrubDistanceKm: Double?
    public var elevationScrubGradePercent: Double?
    public var cameraTrackingMode: MapCameraTrackingMode
    public var cameraBearingDeg: Double
    public var cameraPitchDeg: Double
    public var shouldShowCompassRose: Bool
    public var animateCamera: Bool
    public var gpsSignalQuality: GpsSignalQuality
    public var gpsHorizontalAccuracyMeters: Double?
    public var offlineCoverage: OfflineCoverageAssessment?
    public var unlockedPercentTenths: Double
    public var activeSheetTab: AtlasExpandedSheetTab
    public var savedRoutes: [SavedRouteRecord]
    public var offlineSearchQuery: String
    public var offlineSearchResults: [GazetteerSearchResult]
    public var isGazetteerReady: Bool
    public var isRouteBuilderElevationExpanded: Bool

    public var formattedUnlockedPercentRu: String {
        let val = unlockedPercentTenths > 0 ? unlockedPercentTenths : Double(unlockedPercent)
        let str = String(format: "%.1f", val).replacingOccurrences(of: ".", with: ",")
        return "\(str)%"
    }

    public init(
        isLoading: Bool = false,
        locationTitle: String = "Москва",
        unlockedPercent: Int = 49,
        unlockedHexCount: Int = 538,
        fogMode: TraVerseFogMode = .fogOfWar,
        isFogOverlayVisible: Bool = true,
        isOffline: Bool = false,
        isReliefMode: Bool = false,
        isRoutingInProgress: Bool = false,
        privacyZoneMasked: Bool = true,
        locationAuthorization: LocationAuthorizationStatus = .authorizedAlways,
        activePackName: String = "Амстердам и окрестности",
        activePackSizeLabel: String = "68 МБ",
        activePackVersion: String = "v2026.12",
        activeDownloadProgress: Double = 0.68,
        hasOfflineDownloadInterruption: Bool = true,
        questEyebrowLight: String = "ВЕЛОКВЕСТ · 20 МИН · ОФЛАЙН ОК",
        questTitleLight: String = "Свежий круг в туман",
        questSubtitleLight: String = "Утренний коридор к кромке тумана",
        questPrimaryMetaLight: String = "15.0 КМ · +18 ГЕКСОВ H3",
        questSecondaryMetaLight: String = "VALHALLA · ГОРОД",
        questEyebrowDark: String = "ВЕЧЕРНИЙ · 30 МИН",
        questTitleDark: String = "Набережная и старый шлюз",
        questSubtitleDark: String = "Освещённые велодорожки в туман",
        questPrimaryMetaDark: String = "15.0 КМ · +18 ГЕКСОВ H3",
        questSecondaryMetaDark: String = "VALHALLA · ГОРОД",
        questEstimatedMinutes: Int = 45,
        questOriginNotice: String? = nil,
        isQuestUsingUserLocation: Bool = false,
        isUserOutsideInstalledPackBounds: Bool = false,
        locationStatusNotice: String? = nil,
        reliefElevationGainText: String = "+110 М",
        reliefMaxGradeText: String = "МАКС 5.4%",
        reliefPeakLabel: String = "148 М · ПИК",
        reliefSurfaceText: String = "+110 М · 82% АСФАЛЬТ",
        reliefElevationSamplesMeters: [Double] = [112, 118, 134, 128, 148, 131, 119],
        errorMessage: String? = nil,
        isManualRouteBuilderActive: Bool = false,
        manualSelectedHexes: [ManualSelectedRouteHex] = [],
        manualRouteReturnToOrigin: Bool = false,
        manualRouteDistanceKm: Double = 0.0,
        manualRouteEstimatedMinutes: Int = 0,
        manualRouteNewHexCount: Int = 0,
        manualRouteElevationGainMeters: Double = 0.0,
        manualRouteHasDemData: Bool = false,
        manualRouteHasComputedRoute: Bool = false,
        manualRouteProfileTag: String = "VALHALLA · ГОРОД",
        manualRouteTitle: String = "Свой маршрут",
        manualRouteToastMessage: String? = nil,
        manualRouteToastIsError: Bool = false,
        exactWaypoints: [PlannedWaypoint] = [],
        canUndoExactWaypoint: Bool = false,
        routingPreferences: TraVerseRoutingPreferences = .default,
        smartLoopPreset: LoopDistancePreset = .short15Km,
        smartLoopStrategy: FogLoopStrategy = .maxNewHexes,
        smartLoopVariantIndex: Int = 0,
        smartLoopSectorTitle: String? = nil,
        isCyclewaysLayerVisible: Bool = true,
        isContoursLayerVisible: Bool = true,
        isBuildings3DLayerVisible: Bool = true,
        elevationScrubFraction: Double? = nil,
        elevationScrubMeters: Double? = nil,
        elevationScrubDistanceKm: Double? = nil,
        elevationScrubGradePercent: Double? = nil,
        cameraTrackingMode: MapCameraTrackingMode = .followNorthUp,
        cameraBearingDeg: Double = 0.0,
        cameraPitchDeg: Double = 0.0,
        shouldShowCompassRose: Bool = false,
        animateCamera: Bool = true,
        gpsSignalQuality: GpsSignalQuality = .good,
        gpsHorizontalAccuracyMeters: Double? = nil,
        offlineCoverage: OfflineCoverageAssessment? = nil,
        unlockedPercentTenths: Double = 18.4,
        activeSheetTab: AtlasExpandedSheetTab = .fogQuests,
        savedRoutes: [SavedRouteRecord] = [],
        offlineSearchQuery: String = "",
        offlineSearchResults: [GazetteerSearchResult] = [],
        isGazetteerReady: Bool = false,
        isRouteBuilderElevationExpanded: Bool = false
    ) {
        self.isLoading = isLoading
        self.locationTitle = locationTitle
        self.unlockedPercent = unlockedPercent
        self.unlockedHexCount = unlockedHexCount
        self.fogMode = fogMode
        self.isFogOverlayVisible = isFogOverlayVisible
        self.isOffline = isOffline
        self.isReliefMode = isReliefMode
        self.isRoutingInProgress = isRoutingInProgress
        self.privacyZoneMasked = privacyZoneMasked
        self.locationAuthorization = locationAuthorization
        self.activePackName = activePackName
        self.activePackSizeLabel = activePackSizeLabel
        self.activePackVersion = activePackVersion
        self.activeDownloadProgress = activeDownloadProgress
        self.hasOfflineDownloadInterruption = hasOfflineDownloadInterruption
        self.questEyebrowLight = questEyebrowLight
        self.questTitleLight = questTitleLight
        self.questSubtitleLight = questSubtitleLight
        self.questPrimaryMetaLight = questPrimaryMetaLight
        self.questSecondaryMetaLight = questSecondaryMetaLight
        self.questEyebrowDark = questEyebrowDark
        self.questTitleDark = questTitleDark
        self.questSubtitleDark = questSubtitleDark
        self.questPrimaryMetaDark = questPrimaryMetaDark
        self.questSecondaryMetaDark = questSecondaryMetaDark
        self.questEstimatedMinutes = max(0, questEstimatedMinutes)
        self.questOriginNotice = questOriginNotice
        self.isQuestUsingUserLocation = isQuestUsingUserLocation
        self.isUserOutsideInstalledPackBounds = isUserOutsideInstalledPackBounds
        self.locationStatusNotice = locationStatusNotice
        self.reliefElevationGainText = reliefElevationGainText
        self.reliefMaxGradeText = reliefMaxGradeText
        self.reliefPeakLabel = reliefPeakLabel
        self.reliefSurfaceText = reliefSurfaceText
        self.reliefElevationSamplesMeters = reliefElevationSamplesMeters
        self.errorMessage = errorMessage
        self.isManualRouteBuilderActive = isManualRouteBuilderActive
        self.manualSelectedHexes = manualSelectedHexes
        self.manualRouteReturnToOrigin = manualRouteReturnToOrigin
        self.manualRouteDistanceKm = max(0.0, manualRouteDistanceKm)
        self.manualRouteEstimatedMinutes = max(0, manualRouteEstimatedMinutes)
        self.manualRouteNewHexCount = max(0, manualRouteNewHexCount)
        self.manualRouteElevationGainMeters = max(0.0, manualRouteElevationGainMeters)
        self.manualRouteHasDemData = manualRouteHasDemData
        self.manualRouteHasComputedRoute = manualRouteHasComputedRoute
        self.manualRouteProfileTag = manualRouteProfileTag
        self.manualRouteTitle = manualRouteTitle
        self.manualRouteToastMessage = manualRouteToastMessage
        self.manualRouteToastIsError = manualRouteToastIsError
        self.exactWaypoints = exactWaypoints
        self.canUndoExactWaypoint = canUndoExactWaypoint
        self.routingPreferences = routingPreferences
        self.smartLoopPreset = smartLoopPreset
        self.smartLoopStrategy = smartLoopStrategy
        self.smartLoopVariantIndex = smartLoopVariantIndex
        self.smartLoopSectorTitle = smartLoopSectorTitle
        self.isCyclewaysLayerVisible = isCyclewaysLayerVisible
        self.isContoursLayerVisible = isContoursLayerVisible
        self.isBuildings3DLayerVisible = isBuildings3DLayerVisible
        self.elevationScrubFraction = elevationScrubFraction
        self.elevationScrubMeters = elevationScrubMeters
        self.elevationScrubDistanceKm = elevationScrubDistanceKm
        self.elevationScrubGradePercent = elevationScrubGradePercent
        self.cameraTrackingMode = cameraTrackingMode
        self.cameraBearingDeg = cameraBearingDeg
        self.cameraPitchDeg = cameraPitchDeg
        self.shouldShowCompassRose = shouldShowCompassRose
        self.animateCamera = animateCamera
        self.gpsSignalQuality = gpsSignalQuality
        self.gpsHorizontalAccuracyMeters = gpsHorizontalAccuracyMeters
        self.offlineCoverage = offlineCoverage
        self.unlockedPercentTenths = max(0.0, min(100.0, unlockedPercentTenths))
        self.activeSheetTab = activeSheetTab
        self.savedRoutes = savedRoutes
        self.offlineSearchQuery = offlineSearchQuery
        self.offlineSearchResults = offlineSearchResults
        self.isGazetteerReady = isGazetteerReady
        self.isRouteBuilderElevationExpanded = isRouteBuilderElevationExpanded
    }

    public static let previewDefault = AtlasMapUiSnapshot()

    public static let liveEmpty = AtlasMapUiSnapshot(
        isLoading: false,
        locationTitle: "Атлас",
        unlockedPercent: 0,
        unlockedHexCount: 0,
        fogMode: .fogOfWar,
        isFogOverlayVisible: true,
        isOffline: false,
        isReliefMode: false,
        isRoutingInProgress: false,
        privacyZoneMasked: false,
        locationAuthorization: .notDetermined,
        activePackName: "Region Pack",
        activePackSizeLabel: "—",
        activePackVersion: "—",
        activeDownloadProgress: 0.0,
        hasOfflineDownloadInterruption: false,
        questEyebrowLight: "ВЕЛОКВЕСТ · ОФЛАЙН",
        questTitleLight: "Свежий круг в туман",
        questSubtitleLight: "Прогулка по новым улицам",
        questPrimaryMetaLight: "15.0 КМ",
        questSecondaryMetaLight: "ГОРОД",
        questEyebrowDark: "ВЕЧЕРНИЙ ВЫЕЗД · ОФЛАЙН",
        questTitleDark: "Свежий круг в туман",
        questSubtitleDark: "Прогулка по новым улицам",
        questPrimaryMetaDark: "15.0 КМ",
        questSecondaryMetaDark: "ГОРОД",
        questEstimatedMinutes: 0,
        reliefElevationGainText: "0 М",
        reliefMaxGradeText: "МАКС 0%",
        reliefPeakLabel: "—",
        reliefSurfaceText: "Нет данных высот",
        reliefElevationSamplesMeters: [],
        errorMessage: nil,
        unlockedPercentTenths: 0.0
    )
}

public struct ActiveRideHudUiSnapshot: Sendable, Equatable {
    public var phase: TraVerseRidePhase
    public var elapsedFormatted: String
    public var distanceKmFormatted: String
    public var avgSpeedKmhFormatted: String
    public var liveSpeedKmhFormatted: String
    public var newHexesFormatted: String
    public var toQuestGoalKmFormatted: String
    public var progressFraction: Double
    public var targetDurationLabel: String
    public var maneuverDistanceText: String?
    public var maneuverInstructionText: String?
    public var maneuverIcon: TvIcon
    public var isScreenLocked: Bool
    public var isVoiceGuidanceEnabled: Bool
    public var isGpsSignalLost: Bool
    public var tunnelElapsedFormatted: String
    public var tunnelDistanceKmFormatted: String
    public var tunnelLengthMeters: Int
    public var filteredDriftMetersText: String
    public var walSavedPointsCount: Int
    public var isMidRideEntitlementProtected: Bool
    public var completedRideId: String?
    public var errorMessage: String?
    public var gpsLostSeconds: Int
    public var currentGradePercent: Double?
    public var climbRemainingMeters: Int?
    public var isMiniMapVisible: Bool
    public var cameraAutoRecenterSeconds: Int?
    public var isPendingFinishUndoActive: Bool
    public var pendingFinishUndoSecondsRemaining: Int
    public var hasActivePlannedRoute: Bool
    public var roundaboutExitCount: Int
    public var thenManeuverText: String?
    public var thenManeuverIcon: TvIcon?
    public var isRerouting: Bool
    public var isAutoPaused: Bool
    public var isAutoPauseEnabled: Bool
    public var elevationGainMeters: Double
    public var distanceCardSecondaryMetric: HudDistanceSecondaryMetric

    public var isRideActive: Bool {
        phase == .recording || phase == .paused || phase == .finalizing
    }

    public var showsWeakGpsWarning: Bool {
        isGpsSignalLost || gpsLostSeconds > 5
    }

    public var showsClimbCard: Bool {
        guard let grade = currentGradePercent, grade.isFinite else { return false }
        return grade >= 3.0
    }

    public init(
        phase: TraVerseRidePhase = .recording,
        elapsedFormatted: String = "00:42:18",
        distanceKmFormatted: String = "18.4",
        avgSpeedKmhFormatted: String = "28.4",
        liveSpeedKmhFormatted: String? = nil,
        newHexesFormatted: String = "14",
        toQuestGoalKmFormatted: String = "6.2",
        progressFraction: Double = 0.63,
        targetDurationLabel: String = "60 МИН",
        maneuverDistanceText: String? = "Через 220 м",
        maneuverInstructionText: String? = "Направо · Фрунзенская набережная",
        maneuverIcon: TvIcon = .turnRight,
        isScreenLocked: Bool = false,
        isVoiceGuidanceEnabled: Bool = true,
        isGpsSignalLost: Bool = false,
        tunnelElapsedFormatted: String = "39:18",
        tunnelDistanceKmFormatted: String = "14.48",
        tunnelLengthMeters: Int = 140,
        filteredDriftMetersText: String = ">40",
        walSavedPointsCount: Int = 2358,
        isMidRideEntitlementProtected: Bool = false,
        completedRideId: String? = nil,
        errorMessage: String? = nil,
        gpsLostSeconds: Int = 0,
        currentGradePercent: Double? = nil,
        climbRemainingMeters: Int? = nil,
        isMiniMapVisible: Bool = false,
        cameraAutoRecenterSeconds: Int? = nil,
        isPendingFinishUndoActive: Bool = false,
        pendingFinishUndoSecondsRemaining: Int = 0,
        hasActivePlannedRoute: Bool = true,
        roundaboutExitCount: Int = 0,
        thenManeuverText: String? = nil,
        thenManeuverIcon: TvIcon? = nil,
        isRerouting: Bool = false,
        isAutoPaused: Bool = false,
        isAutoPauseEnabled: Bool = true,
        elevationGainMeters: Double = 0.0,
        distanceCardSecondaryMetric: HudDistanceSecondaryMetric = .remainingOrDone
    ) {
        self.phase = phase
        self.elapsedFormatted = elapsedFormatted
        self.distanceKmFormatted = distanceKmFormatted
        self.avgSpeedKmhFormatted = avgSpeedKmhFormatted
        self.liveSpeedKmhFormatted = liveSpeedKmhFormatted ?? avgSpeedKmhFormatted
        self.newHexesFormatted = newHexesFormatted
        self.toQuestGoalKmFormatted = toQuestGoalKmFormatted
        self.progressFraction = progressFraction
        self.targetDurationLabel = targetDurationLabel
        self.maneuverDistanceText = maneuverDistanceText
        self.maneuverInstructionText = maneuverInstructionText
        self.maneuverIcon = maneuverIcon
        self.isScreenLocked = isScreenLocked
        self.isVoiceGuidanceEnabled = isVoiceGuidanceEnabled
        self.isGpsSignalLost = isGpsSignalLost
        self.tunnelElapsedFormatted = tunnelElapsedFormatted
        self.tunnelDistanceKmFormatted = tunnelDistanceKmFormatted
        self.tunnelLengthMeters = tunnelLengthMeters
        self.filteredDriftMetersText = filteredDriftMetersText
        self.walSavedPointsCount = walSavedPointsCount
        self.isMidRideEntitlementProtected = isMidRideEntitlementProtected
        self.completedRideId = completedRideId
        self.errorMessage = errorMessage
        self.gpsLostSeconds = max(0, gpsLostSeconds)
        self.currentGradePercent = currentGradePercent
        self.climbRemainingMeters = climbRemainingMeters
        self.isMiniMapVisible = isMiniMapVisible
        self.cameraAutoRecenterSeconds = cameraAutoRecenterSeconds
        self.isPendingFinishUndoActive = isPendingFinishUndoActive
        self.pendingFinishUndoSecondsRemaining = max(0, pendingFinishUndoSecondsRemaining)
        self.hasActivePlannedRoute = hasActivePlannedRoute
        self.roundaboutExitCount = max(0, roundaboutExitCount)
        self.thenManeuverText = thenManeuverText
        self.thenManeuverIcon = thenManeuverIcon
        self.isRerouting = isRerouting
        self.isAutoPaused = isAutoPaused
        self.isAutoPauseEnabled = isAutoPauseEnabled
        self.elevationGainMeters = elevationGainMeters.isFinite ? max(0.0, elevationGainMeters) : 0.0
        self.distanceCardSecondaryMetric = distanceCardSecondaryMetric
    }

    public static let previewDefault = ActiveRideHudUiSnapshot()

    public static let liveEmpty = ActiveRideHudUiSnapshot(
        phase: .idle,
        elapsedFormatted: "00:00",
        distanceKmFormatted: "0.00",
        avgSpeedKmhFormatted: "0.0",
        liveSpeedKmhFormatted: "0.0",
        newHexesFormatted: "000",
        toQuestGoalKmFormatted: "--",
        progressFraction: 0.0,
        targetDurationLabel: "—",
        maneuverDistanceText: nil,
        maneuverInstructionText: nil,
        maneuverIcon: .straight,
        isScreenLocked: false,
        isVoiceGuidanceEnabled: true,
        isGpsSignalLost: false,
        tunnelElapsedFormatted: "00:00",
        tunnelDistanceKmFormatted: "0.00",
        tunnelLengthMeters: 0,
        filteredDriftMetersText: "0",
        walSavedPointsCount: 0,
        isMidRideEntitlementProtected: false,
        completedRideId: nil,
        errorMessage: nil,
        gpsLostSeconds: 0,
        currentGradePercent: nil,
        climbRemainingMeters: nil,
        isMiniMapVisible: false,
        cameraAutoRecenterSeconds: nil,
        isPendingFinishUndoActive: false,
        pendingFinishUndoSecondsRemaining: 0,
        hasActivePlannedRoute: false
    )
}

public struct PostRideSummaryUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var isPreparingExport: Bool
    public var isExportPreviewReady: Bool
    public var acceptedDistanceKm: String
    public var acceptedHexCount: Int
    public var quarantinedSegmentCount: Int
    public var canOverrideDescent: Bool
    public var quarantinedTailKm: String?
    public var quarantinedSpeedKmh: Int?
    public var integrity: TraVerseIntegrityClassification
    public var isSocialShareEligible: Bool
    public var activePrivacyZoneCount: Int
    public var districtSummaryTitle: String
    public var postcardHeroHexes: Int
    public var privacyZoneName: String
    public var privacyZoneRadiusMeters: Int?
    public var exportConfirmed: Bool
    public var errorMessage: String?
    public var completedRideId: String?
    public var rideTitle: String
    public var regionTitle: String? = nil
    public var selectedBikeId: String?
    public var durationFormatted: String
    public var elevationGainMeters: Double
    public var cityPercentBeforeTenths: Double
    public var cityPercentAfterTenths: Double
    public var overdueMaintenanceMessage: String?
    public var postcardThemePreset: TvVisualPreset

    public var hasQuarantinedSegments: Bool {
        quarantinedSegmentCount > 0 || canOverrideDescent
    }

    public init(
        isLoading: Bool = false,
        isPreparingExport: Bool = false,
        isExportPreviewReady: Bool = false,
        acceptedDistanceKm: String = "18.4",
        acceptedHexCount: Int = 21,
        quarantinedSegmentCount: Int = 1,
        canOverrideDescent: Bool = true,
        quarantinedTailKm: String? = "4.2",
        quarantinedSpeedKmh: Int? = 64,
        integrity: TraVerseIntegrityClassification = .trimmedMotorized,
        isSocialShareEligible: Bool = true,
        activePrivacyZoneCount: Int = 1,
        districtSummaryTitle: String = "Ботанический квартал · Район открыт на 52%",
        postcardHeroHexes: Int = 24,
        privacyZoneName: String = "Дом",
        privacyZoneRadiusMeters: Int? = 500,
        exportConfirmed: Bool = false,
        errorMessage: String? = nil,
        completedRideId: String? = nil,
        rideTitle: String = "",
        selectedBikeId: String? = nil,
        durationFormatted: String = "00:42",
        elevationGainMeters: Double = 145.0,
        cityPercentBeforeTenths: Double = 18.9,
        cityPercentAfterTenths: Double = 19.2,
        overdueMaintenanceMessage: String? = nil,
        postcardThemePreset: TvVisualPreset = .alabaster
    ) {
        self.isLoading = isLoading
        self.isPreparingExport = isPreparingExport
        self.isExportPreviewReady = isExportPreviewReady
        self.acceptedDistanceKm = acceptedDistanceKm
        self.acceptedHexCount = acceptedHexCount
        self.quarantinedSegmentCount = max(0, quarantinedSegmentCount)
        self.canOverrideDescent = canOverrideDescent
        self.quarantinedTailKm = quarantinedTailKm
        self.quarantinedSpeedKmh = quarantinedSpeedKmh
        self.integrity = integrity
        self.isSocialShareEligible = isSocialShareEligible
        self.activePrivacyZoneCount = activePrivacyZoneCount
        self.districtSummaryTitle = districtSummaryTitle
        self.postcardHeroHexes = postcardHeroHexes
        self.privacyZoneName = privacyZoneName
        self.privacyZoneRadiusMeters = privacyZoneRadiusMeters
        self.exportConfirmed = exportConfirmed
        self.errorMessage = errorMessage
        self.completedRideId = completedRideId
        self.rideTitle = rideTitle
        self.selectedBikeId = selectedBikeId
        self.durationFormatted = durationFormatted
        self.elevationGainMeters = elevationGainMeters.isFinite ? max(0.0, elevationGainMeters) : 0.0
        self.cityPercentBeforeTenths = max(0.0, min(100.0, cityPercentBeforeTenths))
        self.cityPercentAfterTenths = max(0.0, min(100.0, cityPercentAfterTenths))
        self.overdueMaintenanceMessage = overdueMaintenanceMessage
        self.postcardThemePreset = postcardThemePreset
    }

    public static let previewDefault = PostRideSummaryUiSnapshot()

    public static let liveEmpty = PostRideSummaryUiSnapshot(
        isLoading: false,
        isPreparingExport: false,
        isExportPreviewReady: false,
        acceptedDistanceKm: "0.0",
        acceptedHexCount: 0,
        quarantinedSegmentCount: 0,
        canOverrideDescent: false,
        quarantinedTailKm: nil,
        quarantinedSpeedKmh: nil,
        integrity: .clean,
        isSocialShareEligible: true,
        activePrivacyZoneCount: 0,
        districtSummaryTitle: "Заезд завершён",
        postcardHeroHexes: 0,
        privacyZoneName: "Дом",
        privacyZoneRadiusMeters: nil,
        exportConfirmed: false,
        errorMessage: nil
    )
}

public struct HealthKitOnboardingUiSnapshot: Sendable, Equatable {
    public var isImporting: Bool
    public var importedRideCount: Int?
    public var unlockedHexCount: Int?
    public var statusMessage: String?
    public var errorMessage: String?

    public init(
        isImporting: Bool = false,
        importedRideCount: Int? = nil,
        unlockedHexCount: Int? = nil,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isImporting = isImporting
        self.importedRideCount = importedRideCount
        self.unlockedHexCount = unlockedHexCount
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let previewDefault = HealthKitOnboardingUiSnapshot()

    public static let liveEmpty = HealthKitOnboardingUiSnapshot()
}

public struct HealthKitWriteBackUiSnapshot: Sendable, Equatable {
    public var isEnabled: Bool
    public var isUpdatingAuthorization: Bool
    public var statusMessage: String?
    public var errorMessage: String?

    public init(
        isEnabled: Bool = false,
        isUpdatingAuthorization: Bool = false,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isEnabled = isEnabled
        self.isUpdatingAuthorization = isUpdatingAuthorization
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let previewDefault = HealthKitWriteBackUiSnapshot()

    public static let liveEmpty = HealthKitWriteBackUiSnapshot()
}

public struct BulkImportUiSnapshot: Sendable, Equatable {
    public var phase: TraVerseBulkImportPhase
    public var archiveName: String
    public var processedCount: Int
    public var totalCount: Int
    public var duplicateCount: Int
    public var unlockedHexCount: Int
    public var matchedBikeName: String
    public var quarantinedTrackCount: Int
    public var storageFootprintLabel: String
    public var errorMessage: String?

    public var progressFraction: Double {
        guard totalCount > 0 else { return 0.0 }
        return min(max(Double(processedCount) / Double(totalCount), 0.0), 1.0)
    }

    public init(
        phase: TraVerseBulkImportPhase = .running,
        archiveName: String = "export_strava_2026.zip (activities/*)",
        processedCount: Int = 142,
        totalCount: Int = 210,
        duplicateCount: Int = 14,
        unlockedHexCount: Int = 1284,
        matchedBikeName: String = "Canyon Grizl CF 7",
        quarantinedTrackCount: Int = 2,
        storageFootprintLabel: String = "5.2 МБ (ИСХОДНИК УДАЛЁН)",
        errorMessage: String? = nil
    ) {
        self.phase = phase
        self.archiveName = archiveName
        self.processedCount = processedCount
        self.totalCount = totalCount
        self.duplicateCount = duplicateCount
        self.unlockedHexCount = unlockedHexCount
        self.matchedBikeName = matchedBikeName
        self.quarantinedTrackCount = quarantinedTrackCount
        self.storageFootprintLabel = storageFootprintLabel
        self.errorMessage = errorMessage
    }

    public static let previewDefault = BulkImportUiSnapshot()

    public static let liveEmpty = BulkImportUiSnapshot(
        phase: .idle,
        archiveName: "",
        processedCount: 0,
        totalCount: 0,
        duplicateCount: 0,
        unlockedHexCount: 0,
        matchedBikeName: "Не привязан",
        quarantinedTrackCount: 0,
        storageFootprintLabel: "0 МБ",
        errorMessage: nil
    )
}

public struct PrivacyZoneUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var isSaving: Bool
    public var zoneName: String
    public var radiusMeters: Int
    public var selectedCenter: RedactedGeoPoint?
    public var editingZoneId: String?
    public var isExistingZoneCenterLocked: Bool
    public var activeZoneCount: Int
    public var accessTier: TraVerseAccessTier
    public var canCreateMore: Bool
    public var statusMessage: String?
    public var errorMessage: String?

    public static let minHomeRadiusMeters: Int = 500
    public static let maxRadiusMeters: Int = 3000

    public var normalizedRadius: Double {
        let span = Double(Self.maxRadiusMeters - Self.minHomeRadiusMeters)
        guard span > 0 else { return 0 }
        return min(max(Double(radiusMeters - Self.minHomeRadiusMeters) / span, 0.0), 1.0)
    }

    public static func formatRadiusRu(_ meters: Double) -> String {
        let clamped = max(0, Int(meters.rounded()))
        if clamped >= 1000 {
            if clamped % 1000 == 0 {
                return "\(clamped / 1000) км"
            }
            let km = Double(clamped) / 1000.0
            return String(format: "%.1f км", km).replacingOccurrences(of: ".", with: ",")
        }
        return "\(clamped) м"
    }

    public var formattedRadiusLower: String {
        Self.formatRadiusRu(Double(radiusMeters))
    }

    public var formattedRadiusUpper: String {
        formattedRadiusLower.uppercased()
    }

    public init(
        isLoading: Bool = false,
        isSaving: Bool = false,
        zoneName: String = "Дом",
        radiusMeters: Int = 500,
        selectedCenter: RedactedGeoPoint? = nil,
        editingZoneId: String? = nil,
        isExistingZoneCenterLocked: Bool = false,
        activeZoneCount: Int = 1,
        accessTier: TraVerseAccessTier = .free,
        canCreateMore: Bool = false,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.isSaving = isSaving
        self.zoneName = zoneName
        self.radiusMeters = max(Self.minHomeRadiusMeters, min(radiusMeters, Self.maxRadiusMeters))
        self.selectedCenter = selectedCenter
        self.editingZoneId = editingZoneId
        self.isExistingZoneCenterLocked = isExistingZoneCenterLocked
        self.activeZoneCount = activeZoneCount
        self.accessTier = accessTier
        self.canCreateMore = canCreateMore
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let previewDefault = PrivacyZoneUiSnapshot()

    public static let liveEmpty = PrivacyZoneUiSnapshot(
        isLoading: false,
        isSaving: false,
        zoneName: "Дом",
        radiusMeters: 500,
        selectedCenter: nil,
        editingZoneId: nil,
        isExistingZoneCenterLocked: false,
        activeZoneCount: 0,
        accessTier: .free,
        canCreateMore: false,
        statusMessage: nil,
        errorMessage: nil
    )
}

public struct BikeGarageUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var isSaving: Bool
    public var selectedTab: TraVerseGarageTab
    public var selectedBikeId: String?
    public var bikeName: String
    public var valhallaProfile: BikeValhallaProfile
    public var valhallaProfileSubtitle: String
    public var valhallaProfileTag: String
    public var totalDistanceLabel: String
    public var rideCount: Int
    public var chainKmCurrent: Int
    public var chainKmLimit: Int
    public var padsKmCurrent: Int
    public var padsKmLimit: Int
    public var bikeCount: Int
    public var bikes: [PersistedBikeWithMileage]
    public var accessTier: TraVerseAccessTier
    public var statusMessage: String?
    public var errorMessage: String?

    public var chainWearFraction: Double {
        guard chainKmLimit > 0 else { return 0 }
        return min(max(Double(chainKmCurrent) / Double(chainKmLimit), 0.0), 1.0)
    }

    public var padsWearFraction: Double {
        guard padsKmLimit > 0 else { return 0 }
        return min(max(Double(padsKmCurrent) / Double(padsKmLimit), 0.0), 1.0)
    }

    public var chainRemainingKm: Int {
        max(0, chainKmLimit - chainKmCurrent)
    }

    public var padsRemainingKm: Int {
        max(0, padsKmLimit - padsKmCurrent)
    }

    public var editingBikeId: String?
    public var editingBikeIsCreating: Bool = false
    public var focusedMaintenanceComponent: BikeMaintenanceFocus? = nil
    #if DEBUG
    public var turntableInitialAngleDeg: Double? = nil
    public var scrollToMaintenanceOnAppear: Bool = false
    #endif
    public var pendingMaintenanceUndoMessage: String? = nil
    public var componentStatuses: [SmartGarageComponentStatus] = []
    public var maintenanceHistory: [PersistedMaintenanceHistoryEntry] = []
    public var pendingUndoState: MaintenanceServiceUndoState? = nil
    public var isAddComponentSheetPresented: Bool = false
    public var isHistorySheetPresented: Bool = false
    public var editingHistoryEntryForNote: PersistedMaintenanceHistoryEntry? = nil

    public var chainRemainingPercent: Int {
        max(0, min(100, Int(((1.0 - chainWearFraction) * 100.0).rounded())))
    }

    public var padsRemainingPercent: Int {
        max(0, min(100, Int(((1.0 - padsWearFraction) * 100.0).rounded())))
    }

    public init(
        isLoading: Bool = false,
        isSaving: Bool = false,
        selectedTab: TraVerseGarageTab = .maintenance,
        selectedBikeId: String? = nil,
        bikeName: String = "Canyon Grizl CF 7",
        valhallaProfile: BikeValhallaProfile = .lightGravel,
        valhallaProfileSubtitle: String = "Valhalla: Лёгкий гревел · По умолч.",
        valhallaProfileTag: String = "ЛЁГКИЙ ГРЕВЕЛ",
        totalDistanceLabel: String = "1 428 КМ",
        rideCount: Int = 34,
        chainKmCurrent: Int = 240,
        chainKmLimit: Int = 300,
        padsKmCurrent: Int = 1100,
        padsKmLimit: Int = 1500,
        bikeCount: Int = 1,
        bikes: [PersistedBikeWithMileage] = [],
        accessTier: TraVerseAccessTier = .free,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.isSaving = isSaving
        self.selectedTab = selectedTab
        self.selectedBikeId = selectedBikeId
        self.bikeName = bikeName
        self.valhallaProfile = valhallaProfile
        self.valhallaProfileSubtitle = valhallaProfileSubtitle
        self.valhallaProfileTag = valhallaProfileTag
        self.totalDistanceLabel = totalDistanceLabel
        self.rideCount = rideCount
        self.chainKmCurrent = chainKmCurrent
        self.chainKmLimit = chainKmLimit
        self.padsKmCurrent = padsKmCurrent
        self.padsKmLimit = padsKmLimit
        self.bikeCount = bikeCount
        self.bikes = bikes
        self.accessTier = accessTier
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let previewDefault = BikeGarageUiSnapshot()

    public static let liveEmpty = BikeGarageUiSnapshot(
        isLoading: false,
        isSaving: false,
        selectedTab: .maintenance,
        selectedBikeId: nil,
        bikeName: "Мой велосипед",
        valhallaProfile: .city,
        valhallaProfileSubtitle: "Valhalla: Город · По умолч.",
        valhallaProfileTag: "ГОРОД",
        totalDistanceLabel: "0 КМ",
        rideCount: 0,
        chainKmCurrent: 0,
        chainKmLimit: 300,
        padsKmCurrent: 0,
        padsKmLimit: 1500,
        bikeCount: 0,
        bikes: [],
        accessTier: .free,
        statusMessage: nil,
        errorMessage: nil
    )
}

public struct ManualBackupUiSnapshot: Sendable, Equatable {
    public var rideCount: Int
    public var unlockedHexCount: Int
    public var bikeCount: Int
    public var activePrivacyZoneCount: Int
    public var mainSqliteRidesSummary: String
    public var unlockedHexSummary: String
    public var garageAndPrivacySummary: String
    public var lastSnapshotTimestamp: String
    public var checksumVerifiedMessage: String
    public var isExporting: Bool
    public var isRestoring: Bool
    public var lastExportedArchiveURL: URL?
    public var errorMessage: String?

    public init(
        rideCount: Int = 48,
        unlockedHexCount: Int = 1822,
        bikeCount: Int = 1,
        activePrivacyZoneCount: Int = 1,
        mainSqliteRidesSummary: String = "48 RIDE · 1.9 МБ",
        unlockedHexSummary: String = "1 822 ГЕКСА",
        garageAndPrivacySummary: String = "1 BIKE · 1 ЗОНА",
        lastSnapshotTimestamp: String = "СЕГОДНЯ · 00:42",
        checksumVerifiedMessage: String = "SHA-256 чексумма архива проверяется при восстановлении",
        isExporting: Bool = false,
        isRestoring: Bool = false,
        lastExportedArchiveURL: URL? = nil,
        errorMessage: String? = nil
    ) {
        self.rideCount = max(0, rideCount)
        self.unlockedHexCount = max(0, unlockedHexCount)
        self.bikeCount = max(0, bikeCount)
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.mainSqliteRidesSummary = mainSqliteRidesSummary
        self.unlockedHexSummary = unlockedHexSummary
        self.garageAndPrivacySummary = garageAndPrivacySummary
        self.lastSnapshotTimestamp = lastSnapshotTimestamp
        self.checksumVerifiedMessage = checksumVerifiedMessage
        self.isExporting = isExporting
        self.isRestoring = isRestoring
        self.lastExportedArchiveURL = lastExportedArchiveURL
        self.errorMessage = errorMessage
    }

    public static let previewDefault = ManualBackupUiSnapshot()

    public static let liveEmpty = ManualBackupUiSnapshot(
        rideCount: 0,
        unlockedHexCount: 0,
        bikeCount: 0,
        activePrivacyZoneCount: 0,
        mainSqliteRidesSummary: "0 RIDE · 0 МБ",
        unlockedHexSummary: "0 ГЕКСОВ",
        garageAndPrivacySummary: "0 BIKE · 0 ЗОН",
        lastSnapshotTimestamp: "НЕТ СНИМКОВ",
        checksumVerifiedMessage: "SHA-256 чексумма архива проверяется при восстановлении",
        isExporting: false,
        isRestoring: false,
        lastExportedArchiveURL: nil,
        errorMessage: nil
    )
}

public struct PaywallUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var isPurchaseInProgress: Bool
    public var isRestoreInProgress: Bool
    public var isPurchasePending: Bool
    public var accessTier: TraVerseAccessTier
    public var selectedSku: TraVersePaywallSku
    public var showFoundingLifetimeOffer: Bool
    public var showOfflineRecheckBanner: Bool
    public var activeRideDowngradeDeferred: Bool
    public var remainingFreeSmartQuests: Int
    public var zeroDataLockInGuaranteed: Bool
    public var annualPriceDisplay: String
    public var monthlyPriceDisplay: String
    public var lifetimePriceDisplay: String
    public var errorMessage: String?

    public var primaryCtaTitle: String {
        if accessTier.hasProAccess {
            return "TRAVERSE PRO АКТИВЕН"
        }
        if isPurchasePending {
            return "ОЖИДАНИЕ ПОДТВЕРЖДЕНИЯ…"
        }
        switch selectedSku {
        case .proAnnual:
            return "14 ДНЕЙ БЕСПЛАТНО · \(annualPriceDisplay)/ГОД"
        case .proMonthly:
            return "ОФОРМИТЬ PRO · \(monthlyPriceDisplay)/МЕС"
        case .foundingLifetime:
            return "КУПИТЬ FOUNDING LIFETIME · \(lifetimePriceDisplay)"
        }
    }

    public init(
        isLoading: Bool = false,
        isPurchaseInProgress: Bool = false,
        isRestoreInProgress: Bool = false,
        isPurchasePending: Bool = false,
        accessTier: TraVerseAccessTier = .free,
        selectedSku: TraVersePaywallSku = .proAnnual,
        showFoundingLifetimeOffer: Bool = true,
        showOfflineRecheckBanner: Bool = false,
        activeRideDowngradeDeferred: Bool = false,
        remainingFreeSmartQuests: Int = 3,
        zeroDataLockInGuaranteed: Bool = true,
        annualPriceDisplay: String = "$29.99",
        monthlyPriceDisplay: String = "$4.99",
        lifetimePriceDisplay: String = "$79.99",
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.isPurchaseInProgress = isPurchaseInProgress
        self.isRestoreInProgress = isRestoreInProgress
        self.isPurchasePending = isPurchasePending
        self.accessTier = accessTier
        self.selectedSku = selectedSku
        self.showFoundingLifetimeOffer = showFoundingLifetimeOffer
        self.showOfflineRecheckBanner = showOfflineRecheckBanner
        self.activeRideDowngradeDeferred = activeRideDowngradeDeferred
        self.remainingFreeSmartQuests = remainingFreeSmartQuests
        self.zeroDataLockInGuaranteed = zeroDataLockInGuaranteed
        self.annualPriceDisplay = annualPriceDisplay
        self.monthlyPriceDisplay = monthlyPriceDisplay
        self.lifetimePriceDisplay = lifetimePriceDisplay
        self.errorMessage = errorMessage
    }

    public static let previewDefault = PaywallUiSnapshot()

    public static let liveEmpty = PaywallUiSnapshot(
        isLoading: false,
        isPurchaseInProgress: false,
        isRestoreInProgress: false,
        isPurchasePending: false,
        accessTier: .free,
        selectedSku: .proAnnual,
        showFoundingLifetimeOffer: false,
        showOfflineRecheckBanner: false,
        activeRideDowngradeDeferred: false,
        remainingFreeSmartQuests: 3,
        zeroDataLockInGuaranteed: true,
        annualPriceDisplay: "$29.99",
        monthlyPriceDisplay: "$4.99",
        lifetimePriceDisplay: "$79.99",
        errorMessage: nil
    )
}

public enum RideHistorySourceFilter: String, CaseIterable, Identifiable, Sendable, Equatable, Hashable {
    case all
    case nativeGps
    case fileImport
    case appleHealthKit

    public var id: String { rawValue }

    public var titleRu: String {
        switch self {
        case .all: return "Все"
        case .nativeGps: return "GPS"
        case .fileImport: return "Импорт"
        case .appleHealthKit: return "Apple Health"
        }
    }

    public func matches(_ provider: PersistedSourceProvider) -> Bool {
        switch self {
        case .all: return true
        case .nativeGps: return provider == .nativeGps
        case .fileImport: return provider.isFileImport
        case .appleHealthKit: return provider == .appleHealthKit
        }
    }
}

public struct RideHistoryUiSnapshot: Sendable, Equatable {
    public var isLoading: Bool
    public var allSummaries: [PersistedRideSummary]
    public var filteredSummaries: [PersistedRideSummary]
    public var sourceFilter: RideHistorySourceFilter
    public var bikeFilterId: String?
    public var totalRidesCount: Int
    public var totalDistanceKm: Double
    public var totalDurationMs: Int64
    public var totalUnlockedHexes: Int
    public var errorMessage: String?

    public init(
        isLoading: Bool = false,
        allSummaries: [PersistedRideSummary] = [],
        sourceFilter: RideHistorySourceFilter = .all,
        bikeFilterId: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.allSummaries = allSummaries
        self.sourceFilter = sourceFilter
        self.bikeFilterId = bikeFilterId
        self.filteredSummaries = []
        self.totalRidesCount = 0
        self.totalDistanceKm = 0.0
        self.totalDurationMs = 0
        self.totalUnlockedHexes = 0
        self.errorMessage = errorMessage
        self.recomputeFilteredTotals()
    }

    public mutating func recomputeFilteredTotals() {
        let filtered = allSummaries.filter { summary in
            sourceFilter.matches(summary.provenance.sourceProvider)
                && (bikeFilterId == nil || summary.bikeId == bikeFilterId)
        }
        filteredSummaries = filtered
        totalRidesCount = filtered.count
        totalDistanceKm = filtered.reduce(0.0) { $0 + $1.distanceMeters } / 1_000.0
        totalDurationMs = filtered.reduce(0) { $0 + $1.durationMs }
        totalUnlockedHexes = filtered.reduce(0) { $0 + $1.unlockedHexCount }
    }

    public static let previewDefault = RideHistoryUiSnapshot()
    public static let liveEmpty = RideHistoryUiSnapshot()
}

public struct RideElevationProfileSnapshot: Sendable, Equatable {
    public static let maxProfilePoints: Int = 48
    private static let minGradeWindowMeters: Double = 15.0
    private static let minFallbackGradeDistanceMeters: Double = 1.0
    private static let maxPlausibleGradePct: Double = 45.0

    public var elevationGainMeters: Double
    public var maxGradePercent: Double
    public var peakElevationMeters: Double?
    public var elevationProfileMeters: [Double]

    public var hasElevationData: Bool {
        !elevationProfileMeters.isEmpty
    }

    public static let maxDemAnchorSamples: Int = 128
    public static let internalDemDropoutThresholdMeters: Double = 150.0

    public init(
        elevationGainMeters: Double = 0.0,
        maxGradePercent: Double = 0.0,
        peakElevationMeters: Double? = nil,
        elevationProfileMeters: [Double] = []
    ) {
        self.elevationGainMeters = elevationGainMeters.isFinite ? max(0.0, elevationGainMeters) : 0.0
        self.maxGradePercent = maxGradePercent.isFinite ? max(0.0, maxGradePercent) : 0.0
        self.peakElevationMeters = peakElevationMeters.flatMap { $0.isFinite ? $0 : nil }
        self.elevationProfileMeters = elevationProfileMeters.filter(\.isFinite)
    }

    /// Resolves missing `altitudeMeters` across a track in a single batched pass by treating every finite GPS
    /// `altitudeMeters` as a known anchor, querying DEM only for open segment boundaries, pure-nil segments, and
    /// long internal nil-runs (`> 150 m`), then merging GPS + DEM anchors into one sorted timeline per segment
    /// for cumulative-distance linear interpolation (zero sawtooth on mixed GPS/nil tracks).
    /// Does not mutate the persisted track; returns an ephemeral enriched copy for profile/scrubber computation.
    public static func enrichTrackWithAnchorDemElevations(
        track: PersistedTrack?,
        elevationResolver: NativeElevationProvider?,
        batchElevationResolver: (@Sendable ([(lat: Double, lng: Double)]) -> [Double?])? = nil,
        maxDemAnchors: Int = maxDemAnchorSamples
    ) -> PersistedTrack? {
        guard let track, !track.segments.isEmpty else { return track }
        guard elevationResolver != nil || batchElevationResolver != nil else { return track }

        struct SegPoint {
            let pointIndex: Int
            let lat: Double
            let lon: Double
            let cumDistMeters: Double
            let gpsAltitudeMeters: Double?
        }

        struct DemRunRequest {
            let groupIdx: Int
            let runStart: Int
            let runEnd: Int
            let mandatoryPositions: [Int]
            let interiorRangeStart: Int
            let interiorRangeEnd: Int // inclusive; invalid when < interiorRangeStart
            let anchorSpanStartDist: Double
            let anchorSpanEndDist: Double

            var interiorCount: Int {
                max(0, interiorRangeEnd - interiorRangeStart + 1)
            }
        }

        struct SegmentGroup {
            let segmentIndex: Int
            let points: [SegPoint]
        }

        var segmentGroups: [SegmentGroup] = []
        segmentGroups.reserveCapacity(track.segments.count)
        var demRuns: [DemRunRequest] = []
        var anyMissingAcrossTrack = false

        for (sIdx, segment) in track.segments.enumerated() {
            var segPoints: [SegPoint] = []
            segPoints.reserveCapacity(segment.points.count)
            var cumulativeDistance = 0.0
            var previousFinitePoint: PersistedTrackPoint?
            var hasMissing = false

            for (pIdx, pt) in segment.points.enumerated() {
                guard pt.latDeg.isFinite, pt.lonDeg.isFinite else { continue }
                if let prev = previousFinitePoint {
                    let step = LiveLocationFixFilter.haversineMeters(
                        lat1: prev.latDeg, lon1: prev.lonDeg,
                        lat2: pt.latDeg, lon2: pt.lonDeg
                    )
                    if step.isFinite && step > 0.0 {
                        cumulativeDistance += step
                    }
                }
                previousFinitePoint = pt
                let gpsAlt: Double? = (pt.altitudeMeters?.isFinite == true) ? pt.altitudeMeters : nil
                if gpsAlt == nil { hasMissing = true }
                segPoints.append(
                    SegPoint(
                        pointIndex: pIdx,
                        lat: pt.latDeg,
                        lon: pt.lonDeg,
                        cumDistMeters: cumulativeDistance,
                        gpsAltitudeMeters: gpsAlt
                    )
                )
            }

            guard hasMissing, !segPoints.isEmpty else { continue }
            anyMissingAcrossTrack = true
            let groupIdx = segmentGroups.count
            segmentGroups.append(SegmentGroup(segmentIndex: sIdx, points: segPoints))

            // Partition nil points into maximal contiguous runs within segPoints.
            let segCount = segPoints.count
            var idx = 0
            while idx < segCount {
                if segPoints[idx].gpsAltitudeMeters != nil {
                    idx += 1
                    continue
                }
                let runStart = idx
                while idx + 1 < segCount && segPoints[idx + 1].gpsAltitudeMeters == nil {
                    idx += 1
                }
                let runEnd = idx
                idx += 1

                let isOpenLeft = (runStart == 0)
                let isOpenRight = (runEnd == segCount - 1)
                if isOpenLeft && isOpenRight {
                    // Pure-nil segment: guarantee both start & end boundary anchors.
                    let mandatory = (runStart == runEnd) ? [runStart] : [runStart, runEnd]
                    demRuns.append(
                        DemRunRequest(
                            groupIdx: groupIdx,
                            runStart: runStart,
                            runEnd: runEnd,
                            mandatoryPositions: mandatory,
                            interiorRangeStart: runStart + 1,
                            interiorRangeEnd: runEnd - 1,
                            anchorSpanStartDist: segPoints[runStart].cumDistMeters,
                            anchorSpanEndDist: segPoints[runEnd].cumDistMeters
                        )
                    )
                } else if isOpenLeft {
                    // Leading open nil-run before first GPS anchor at runEnd + 1.
                    demRuns.append(
                        DemRunRequest(
                            groupIdx: groupIdx,
                            runStart: runStart,
                            runEnd: runEnd,
                            mandatoryPositions: [runStart],
                            interiorRangeStart: runStart + 1,
                            interiorRangeEnd: runEnd,
                            anchorSpanStartDist: segPoints[runStart].cumDistMeters,
                            anchorSpanEndDist: segPoints[runEnd + 1].cumDistMeters
                        )
                    )
                } else if isOpenRight {
                    // Trailing open nil-run after last GPS anchor at runStart - 1.
                    demRuns.append(
                        DemRunRequest(
                            groupIdx: groupIdx,
                            runStart: runStart,
                            runEnd: runEnd,
                            mandatoryPositions: [runEnd],
                            interiorRangeStart: runStart,
                            interiorRangeEnd: runEnd - 1,
                            anchorSpanStartDist: segPoints[runStart - 1].cumDistMeters,
                            anchorSpanEndDist: segPoints[runEnd].cumDistMeters
                        )
                    )
                } else {
                    // Internal nil-run bracketed by GPS anchors at runStart - 1 and runEnd + 1.
                    let runDist = segPoints[runEnd + 1].cumDistMeters - segPoints[runStart - 1].cumDistMeters
                    if runDist > internalDemDropoutThresholdMeters {
                        demRuns.append(
                            DemRunRequest(
                                groupIdx: groupIdx,
                                runStart: runStart,
                                runEnd: runEnd,
                                mandatoryPositions: [],
                                interiorRangeStart: runStart,
                                interiorRangeEnd: runEnd,
                                anchorSpanStartDist: segPoints[runStart - 1].cumDistMeters,
                                anchorSpanEndDist: segPoints[runEnd + 1].cumDistMeters
                            )
                        )
                    }
                }
            }
        }
        guard anyMissingAcrossTrack else { return track }

        let anchorLimit = max(2, maxDemAnchors)
        let mandatoryCount = demRuns.reduce(0) { $0 + $1.mandatoryPositions.count }
        let extraInteriorBudget = max(0, anchorLimit - mandatoryCount)
        let totalInteriorPoints = demRuns.reduce(0) { $0 + $1.interiorCount }

        var selectedPositionsPerGroup = [[Int]](repeating: [], count: segmentGroups.count)
        var remainingInteriorBudget = extraInteriorBudget
        var remainingInteriorPoints = totalInteriorPoints

        for run in demRuns {
            let segPoints = segmentGroups[run.groupIdx].points
            var runSelected = run.mandatoryPositions
            let interiorCount = run.interiorCount
            if interiorCount > 0 {
                if totalInteriorPoints <= extraInteriorBudget {
                    runSelected.append(contentsOf: run.interiorRangeStart...run.interiorRangeEnd)
                } else if remainingInteriorBudget > 0 && remainingInteriorPoints > 0 {
                    let proportional = Int((Double(interiorCount) / Double(remainingInteriorPoints) * Double(remainingInteriorBudget)).rounded())
                    let budget = min(interiorCount, min(remainingInteriorBudget, max(0, proportional)))
                    remainingInteriorBudget = max(0, remainingInteriorBudget - budget)
                    remainingInteriorPoints = max(0, remainingInteriorPoints - interiorCount)

                    if budget > 0 {
                        let spanDist = run.anchorSpanEndDist - run.anchorSpanStartDist
                        if spanDist > 1e-6 {
                            var cursor = run.interiorRangeStart
                            for slot in 1...budget {
                                let targetDist = run.anchorSpanStartDist + spanDist * (Double(slot) / Double(budget + 1))
                                while cursor < run.interiorRangeEnd && segPoints[cursor].cumDistMeters < targetDist {
                                    cursor += 1
                                }
                                runSelected.append(min(max(cursor, run.interiorRangeStart), run.interiorRangeEnd))
                            }
                        } else {
                            let idxSpan = Double(run.interiorRangeEnd - run.interiorRangeStart)
                            for slot in 1...budget {
                                let offset = Int((Double(slot) / Double(budget + 1) * idxSpan).rounded())
                                runSelected.append(min(max(run.interiorRangeStart + offset, run.interiorRangeStart), run.interiorRangeEnd))
                            }
                        }
                    }
                } else {
                    remainingInteriorPoints = max(0, remainingInteriorPoints - interiorCount)
                }
            }
            selectedPositionsPerGroup[run.groupIdx].append(contentsOf: runSelected)
        }

        // Deduplicate & sort selected DEM anchor positions per segment and batch into one single DEM query.
        var anchorCoords: [(lat: Double, lng: Double)] = []
        for groupIdx in 0..<segmentGroups.count {
            let sortedUnique = Array(Set(selectedPositionsPerGroup[groupIdx])).sorted()
            selectedPositionsPerGroup[groupIdx] = sortedUnique
            let segPoints = segmentGroups[groupIdx].points
            for pos in sortedUnique {
                anchorCoords.append((lat: segPoints[pos].lat, lng: segPoints[pos].lon))
            }
        }

        let anchorValues: [Double?]
        if anchorCoords.isEmpty {
            anchorValues = []
        } else if let batchResolver = batchElevationResolver {
            let batch = batchResolver(anchorCoords)
            anchorValues = (0..<anchorCoords.count).map { idx in
                guard idx < batch.count, let v = batch[idx], v.isFinite else { return nil }
                return v
            }
        } else if let pointResolver = elevationResolver {
            anchorValues = anchorCoords.map { pt in
                guard let v = pointResolver(pt.lat, pt.lng), v.isFinite else { return nil }
                return v
            }
        } else {
            return track
        }

        var enrichedPointArrays: [[PersistedTrackPoint]] = track.segments.map(\.points)
        var flatAnchorCursor = 0

        for (groupIdx, group) in segmentGroups.enumerated() {
            let segPoints = group.points
            let segCount = segPoints.count
            var resolvedElev = [Double?](repeating: nil, count: segCount)

            for pos in selectedPositionsPerGroup[groupIdx] {
                let value = anchorValues[flatAnchorCursor]
                flatAnchorCursor += 1
                if let elev = value, elev.isFinite {
                    resolvedElev[pos] = elev
                }
            }

            // Build unified sorted knownAnchors combining existing finite GPS altitudes AND resolved DEM anchors.
            var knownAnchors: [(pos: Int, cumDist: Double, elev: Double)] = []
            knownAnchors.reserveCapacity(segCount)
            for pos in 0..<segCount {
                if let gpsAlt = segPoints[pos].gpsAltitudeMeters {
                    knownAnchors.append((pos: pos, cumDist: segPoints[pos].cumDistMeters, elev: gpsAlt))
                } else if let demAlt = resolvedElev[pos] {
                    knownAnchors.append((pos: pos, cumDist: segPoints[pos].cumDistMeters, elev: demAlt))
                }
            }

            // INVARIANT: Interpolate every remaining nil point strictly by cumulative Haversine distance between its
            // immediately adjacent left & right knownAnchors (holding left.elev on zero-distance stationary clusters).
            if knownAnchors.count >= 2 {
                for idx in 0..<(knownAnchors.count - 1) {
                    let left = knownAnchors[idx]
                    let right = knownAnchors[idx + 1]
                    guard right.pos > left.pos + 1 else { continue }
                    let spanDist = right.cumDist - left.cumDist
                    for p in (left.pos + 1)..<right.pos where segPoints[p].gpsAltitudeMeters == nil {
                        if spanDist <= 1e-6 {
                            resolvedElev[p] = left.elev
                        } else {
                            let distFromLeft = max(0.0, segPoints[p].cumDistMeters - left.cumDist)
                            let t = min(max(distFromLeft / spanDist, 0.0), 1.0)
                            resolvedElev[p] = left.elev + (right.elev - left.elev) * t
                        }
                    }
                }
            }

            for pos in 0..<segCount where segPoints[pos].gpsAltitudeMeters == nil {
                if let elev = resolvedElev[pos], elev.isFinite {
                    let pointIdx = segPoints[pos].pointIndex
                    let orig = enrichedPointArrays[group.segmentIndex][pointIdx]
                    enrichedPointArrays[group.segmentIndex][pointIdx] = PersistedTrackPoint(
                        latDeg: orig.latDeg,
                        lonDeg: orig.lonDeg,
                        timestampMs: orig.timestampMs,
                        altitudeMeters: elev,
                        horizontalAccuracyMeters: orig.horizontalAccuracyMeters,
                        speedMps: orig.speedMps
                    )
                }
            }
        }

        let enrichedSegments = track.segments.enumerated().map { idx, seg in
            PersistedTrackSegment(
                index: seg.index,
                points: enrichedPointArrays[idx],
                suspectedMotorized: seg.suspectedMotorized
            )
        }
        return PersistedTrack(
            id: track.id,
            rideId: track.rideId,
            formatVersion: track.formatVersion,
            segments: enrichedSegments
        )
    }

    public static func compute(
        track: PersistedTrack?,
        elevationResolver: NativeElevationProvider?,
        batchElevationResolver: (@Sendable ([(lat: Double, lng: Double)]) -> [Double?])? = nil
    ) -> RideElevationProfileSnapshot {
        let resolvedTrack = enrichTrackWithAnchorDemElevations(
            track: track,
            elevationResolver: elevationResolver,
            batchElevationResolver: batchElevationResolver
        )
        return computeFromPreResolvedTrack(resolvedTrack)
    }

    public static func computeFromPreResolvedTrack(_ track: PersistedTrack?) -> RideElevationProfileSnapshot {
        guard let track, !track.segments.isEmpty else { return RideElevationProfileSnapshot() }

        var allElevations: [Double] = []
        var elevationGainMeters = 0.0
        var maxGradePercent = 0.0

        for segment in track.segments where !segment.suspectedMotorized && !segment.points.isEmpty {
            var segDistances: [Double] = []
            var segElevations: [Double] = []
            var cumulativeDistance = 0.0
            var previousPoint: PersistedTrackPoint?

            for point in segment.points {
                if let prev = previousPoint {
                    let step = LiveLocationFixFilter.haversineMeters(
                        lat1: prev.latDeg, lon1: prev.lonDeg,
                        lat2: point.latDeg, lon2: point.lonDeg
                    )
                    if step.isFinite && step > 0.0 {
                        cumulativeDistance += step
                    }
                }
                previousPoint = point

                if let alt = point.altitudeMeters, alt.isFinite {
                    segDistances.append(cumulativeDistance)
                    segElevations.append(alt)
                    allElevations.append(alt)
                }
            }

            if segElevations.count >= 2 {
                var windowStartDist = segDistances[0]
                var windowStartElev = segElevations[0]
                var segMaxGrade = 0.0

                for idx in 1..<segElevations.count {
                    let deltaElev = segElevations[idx] - segElevations[idx - 1]
                    if deltaElev.isFinite && deltaElev > 0.0 {
                        elevationGainMeters += deltaElev
                    }
                    let windowDist = segDistances[idx] - windowStartDist
                    if windowDist >= minGradeWindowMeters {
                        let grade = abs(segElevations[idx] - windowStartElev) / windowDist * 100.0
                        if grade.isFinite {
                            segMaxGrade = max(segMaxGrade, min(maxPlausibleGradePct, grade))
                        }
                        windowStartDist = segDistances[idx]
                        windowStartElev = segElevations[idx]
                    }
                }

                if segMaxGrade == 0.0,
                   let firstDist = segDistances.first,
                   let lastDist = segDistances.last,
                   let firstElev = segElevations.first,
                   let lastElev = segElevations.last {
                    let overallDist = lastDist - firstDist
                    if overallDist >= minFallbackGradeDistanceMeters {
                        let grade = abs(lastElev - firstElev) / overallDist * 100.0
                        if grade.isFinite {
                            segMaxGrade = min(maxPlausibleGradePct, grade)
                        }
                    }
                }
                maxGradePercent = max(maxGradePercent, segMaxGrade)
            }
        }

        guard !allElevations.isEmpty else { return RideElevationProfileSnapshot() }
        return RideElevationProfileSnapshot(
            elevationGainMeters: elevationGainMeters,
            maxGradePercent: maxGradePercent,
            peakElevationMeters: allElevations.max(),
            elevationProfileMeters: downsamplePreservingPeak(allElevations, maxCount: maxProfilePoints)
        )
    }

    private static func downsamplePreservingPeak(_ values: [Double], maxCount: Int) -> [Double] {
        guard values.count > maxCount, maxCount >= 3 else { return values }
        var peakIndex = 0
        var peakValue = values[0]
        for idx in 1..<values.count where values[idx] > peakValue {
            peakValue = values[idx]
            peakIndex = idx
        }
        var result: [Double] = []
        result.reserveCapacity(maxCount)
        let lastIndex = values.count - 1
        var includedPeak = false
        for i in 0..<maxCount {
            let srcIdx = min(
                max(Int((Double(i) / Double(maxCount - 1) * Double(lastIndex)).rounded()), 0),
                lastIndex
            )
            if srcIdx == peakIndex {
                includedPeak = true
            }
            result.append(values[srcIdx])
        }
        if !includedPeak {
            let targetSlot = min(
                max(Int((Double(peakIndex) / Double(lastIndex) * Double(maxCount - 1)).rounded()), 1),
                maxCount - 2
            )
            result[targetSlot] = peakValue
        }
        return result
    }
}

public enum TraVerseJournalSegment: String, CaseIterable, Identifiable, Sendable, Equatable, Hashable {
    case rides
    case progress

    public var id: String { rawValue }

    public var titleRu: String {
        switch self {
        case .rides: return "Поездки"
        case .progress: return "Прогресс"
        }
    }
}

public enum BikeMaintenanceFocus: String, CaseIterable, Sendable, Equatable, Hashable {
    case chain
    case pads
    case tires
    case cassette
    case forkService
}

public struct RideDetailUiSnapshot: Sendable, Equatable {
    public static let healthKitShareBlockedMessageRu =
        "Данные Apple Health хранятся только локально (Apple 5.1.3)"
    public static let healthKitGpxAndRepeatBlockedNoteRu =
        healthKitGpxAndRepeatBlockedNoteRu(hasActivePrivacyZone: true)

    public static func healthKitGpxAndRepeatBlockedNoteRu(hasActivePrivacyZone: Bool) -> String {
        if hasActivePrivacyZone {
            return "Открытка 9:16 создаётся локально без биометрии (зона «Дом» скрыта). Экспорт GPX и «Повторить маршрут» отключены для поездок Apple Health."
        }
        return "Открытка 9:16 создаётся локально без биометрии. Зона «Дом» не настроена — можно добавить в Настройках. Экспорт GPX и «Повторить маршрут» отключены для поездок Apple Health."
    }

    public var isLoading: Bool
    public var isSavingMetadata: Bool
    public var isPreparingExport: Bool
    public var isDeleting: Bool
    public var requestedRideId: String?
    public var ride: PersistedRideDetail?
    public var summaryUnlockedHexCount: Int?
    public var displaySegments: [PersistedTrackSegment]
    public var mapDisplaySegments: [PersistedTrackSegment]
    public var activePrivacyZones: [PersistedPrivacyZone]
    public var isMaskPrivacyZonesOnPreview: Bool
    public var activePrivacyZoneCount: Int
    public var activePrivacyRadiusMeters: Int?
    public var isExternalShareAllowed: Bool
    public var shareBlockedReason: String?
    public var elevationProfile: RideElevationProfileSnapshot
    public var elevationScrubFraction: Double?
    public var statusMessage: String?
    public var errorMessage: String?

    public var isOnDeviceVisualPostcardAllowed: Bool {
        ride != nil
    }

    public var requiresHealthKitVisualConsent: Bool {
        ride?.provenance.sourceProvider.isHealthKit == true
    }

    public var displayedUnlockedHexCount: Int {
        if let ride, !ride.unlockedHexIds.isEmpty {
            return ride.unlockedHexIds.count
        }
        return summaryUnlockedHexCount ?? ride?.unlockedHexIds.count ?? 0
    }

    public init(
        isLoading: Bool = false,
        isSavingMetadata: Bool = false,
        isPreparingExport: Bool = false,
        isDeleting: Bool = false,
        requestedRideId: String? = nil,
        ride: PersistedRideDetail? = nil,
        summaryUnlockedHexCount: Int? = nil,
        displaySegments: [PersistedTrackSegment] = [],
        mapDisplaySegments: [PersistedTrackSegment]? = nil,
        activePrivacyZones: [PersistedPrivacyZone] = [],
        isMaskPrivacyZonesOnPreview: Bool = true,
        activePrivacyZoneCount: Int = 0,
        activePrivacyRadiusMeters: Int? = nil,
        isExternalShareAllowed: Bool = false,
        shareBlockedReason: String? = nil,
        elevationProfile: RideElevationProfileSnapshot = RideElevationProfileSnapshot(),
        elevationScrubFraction: Double? = nil,
        statusMessage: String? = nil,
        errorMessage: String? = nil
    ) {
        self.isLoading = isLoading
        self.isSavingMetadata = isSavingMetadata
        self.isPreparingExport = isPreparingExport
        self.isDeleting = isDeleting
        self.requestedRideId = requestedRideId
        self.ride = ride
        self.summaryUnlockedHexCount = summaryUnlockedHexCount
        self.displaySegments = displaySegments
        self.mapDisplaySegments = mapDisplaySegments ?? displaySegments
        self.activePrivacyZones = activePrivacyZones
        self.isMaskPrivacyZonesOnPreview = isMaskPrivacyZonesOnPreview
        self.activePrivacyZoneCount = max(0, activePrivacyZoneCount)
        self.activePrivacyRadiusMeters = activePrivacyRadiusMeters
        self.isExternalShareAllowed = isExternalShareAllowed
        self.shareBlockedReason = shareBlockedReason
        self.elevationProfile = elevationProfile
        self.elevationScrubFraction = elevationScrubFraction
        self.statusMessage = statusMessage
        self.errorMessage = errorMessage
    }

    public static let empty = RideDetailUiSnapshot()
}
