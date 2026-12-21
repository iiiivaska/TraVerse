import Foundation
import TraVerseDesignSystem

public enum TraVerseFlow: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case onboarding = "flow-1-onboarding"
    case atlasMap = "flow-2-atlas-map"
    case activeRide = "flow-3-active-ride"
    case importPrivacyGarageBackup = "flow-4-import-privacy-garage-backup"
    case paywall = "flow-5-paywall"

    public var id: String { rawValue }

    public var figmaSectionId: String {
        switch self {
        case .onboarding: return "18:126"
        case .atlasMap: return "88:226"
        case .activeRide: return "88:611"
        case .importPrivacyGarageBackup: return "88:890"
        case .paywall: return "88:1172"
        }
    }
}

public enum TraVerseScreenRoute: CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case onboardingWelcome
    case onboardingRegionPack
    case onboardingImportHealthKit
    case onboardingTrialSoftSkip

    case mapHomeDefault
    case mapHomeDark
    case mapHomeOffline
    case mapHomeColdStartFog
    case mapReliefModeToggle

    case rideHudActiveSunlight
    case rideHudActiveNight
    case rideHudGpsLostTunnel
    case postRideAntiCheat
    case postRideShareCard

    case dataHub
    case dataMilestoneShareCard
    case atlasTimeLapse
    case rideDetail(rideId: String)
    case settingsHub
    case importLocalBulkZip
    case settingsPrivacyZoneEdit
    case garageBikeDetail
    case garageEditBike
    case settingsBackupManualZip

    case paywallProOffer
    case paywallProFreeComparison

    public static let allCases: [TraVerseScreenRoute] = [
        .onboardingWelcome,
        .onboardingRegionPack,
        .onboardingImportHealthKit,
        .onboardingTrialSoftSkip,
        .mapHomeDefault,
        .mapHomeDark,
        .mapHomeOffline,
        .mapHomeColdStartFog,
        .mapReliefModeToggle,
        .rideHudActiveSunlight,
        .rideHudActiveNight,
        .rideHudGpsLostTunnel,
        .postRideAntiCheat,
        .postRideShareCard,
        .dataHub,
        .dataMilestoneShareCard,
        .atlasTimeLapse,
        .settingsHub,
        .importLocalBulkZip,
        .settingsPrivacyZoneEdit,
        .garageBikeDetail,
        .garageEditBike,
        .settingsBackupManualZip,
        .paywallProOffer,
        .paywallProFreeComparison,
    ]

    public var rawValue: String {
        switch self {
        case .onboardingWelcome: return "Onboarding/Welcome/ZeroLogin"
        case .onboardingRegionPack: return "Onboarding/RegionPack/Downloading"
        case .onboardingImportHealthKit: return "Onboarding/Import/HealthKitOneTap"
        case .onboardingTrialSoftSkip: return "Onboarding/Trial/SoftSkip"
        case .mapHomeDefault: return "Map/Home/Default"
        case .mapHomeDark: return "Map/Home/Dark"
        case .mapHomeOffline: return "Map/Home/Offline"
        case .mapHomeColdStartFog: return "Map/Home/ColdStartFog"
        case .mapReliefModeToggle: return "Map/ReliefMode/Toggle"
        case .rideHudActiveSunlight: return "RideHUD/Active/SunlightHighContrast"
        case .rideHudActiveNight: return "RideHUD/Active/NightHybrid"
        case .rideHudGpsLostTunnel: return "RideHUD/Anomaly/GpsLostTunnel"
        case .postRideAntiCheat: return "PostRide/AntiCheat/SuspectedMotorized"
        case .postRideShareCard: return "PostRide/ShareCard/PrivacyZone"
        case .dataHub: return "Data/Hub/Light"
        case .dataMilestoneShareCard: return "Data/MilestoneShareCard/9x16"
        case .atlasTimeLapse: return "Data/TimeLapse/Atlas"
        case .rideDetail(let rideId): return "Data/RideDetail/\(rideId)"
        case .settingsHub: return "Settings/Hub/Light"
        case .importLocalBulkZip: return "Import/Local/BulkZip"
        case .settingsPrivacyZoneEdit: return "Settings/PrivacyZone/Edit"
        case .garageBikeDetail: return "Garage/BikeDetail/Default"
        case .garageEditBike: return "Garage/EditBike/SecondaryBack"
        case .settingsBackupManualZip: return "Settings/Backup/ManualZip"
        case .paywallProOffer: return "Paywall/Pro/Offer"
        case .paywallProFreeComparison: return "Paywall/Pro/FreeComparison"
        }
    }

    public init?(rawValue: String) {
        if rawValue.hasPrefix("Data/RideDetail/") {
            let rideId = String(rawValue.dropFirst("Data/RideDetail/".count))
            guard !rideId.isEmpty else { return nil }
            self = .rideDetail(rideId: rideId)
            return
        }
        guard let matched = Self.allCases.first(where: { $0.rawValue == rawValue }) else {
            return nil
        }
        self = matched
    }

    public var id: String { rawValue }

    public var flow: TraVerseFlow {
        switch self {
        case .onboardingWelcome, .onboardingRegionPack, .onboardingImportHealthKit, .onboardingTrialSoftSkip:
            return .onboarding
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            return .atlasMap
        case .rideHudActiveSunlight, .rideHudActiveNight, .rideHudGpsLostTunnel, .postRideAntiCheat, .postRideShareCard:
            return .activeRide
        case .dataHub, .dataMilestoneShareCard, .atlasTimeLapse, .rideDetail, .settingsHub, .importLocalBulkZip, .settingsPrivacyZoneEdit, .garageBikeDetail, .garageEditBike, .settingsBackupManualZip:
            return .importPrivacyGarageBackup
        case .paywallProOffer, .paywallProFreeComparison:
            return .paywall
        }
    }

    public var figmaNodeId: String {
        switch self {
        case .onboardingWelcome: return "88:9"
        case .onboardingRegionPack: return "88:63"
        case .onboardingImportHealthKit: return "88:118"
        case .onboardingTrialSoftSkip: return "88:161"
        case .mapHomeDefault: return "180:959"
        case .mapHomeDark: return "180:1036"
        case .mapHomeOffline: return "88:402"
        case .mapHomeColdStartFog: return "88:481"
        case .mapReliefModeToggle: return "88:538"
        case .rideHudActiveSunlight: return "180:1113"
        case .rideHudActiveNight: return "180:1176"
        case .rideHudGpsLostTunnel: return "88:711"
        case .postRideAntiCheat: return "88:772"
        case .postRideShareCard: return "88:839"
        case .dataHub: return "179:1135"
        case .dataMilestoneShareCard: return "179:1136"
        case .atlasTimeLapse: return "179:1137"
        case .rideDetail: return "179:1135"
        case .settingsHub: return "179:1208"
        case .importLocalBulkZip: return "88:898"
        case .settingsPrivacyZoneEdit: return "88:958"
        case .garageBikeDetail: return "179:867"
        case .garageEditBike: return "179:1087"
        case .settingsBackupManualZip: return "88:1122"
        case .paywallProOffer: return "88:1180"
        case .paywallProFreeComparison: return "88:1242"
        }
    }

    public var defaultThemeMode: TvThemeMode {
        switch self {
        case .mapHomeDark, .rideHudActiveNight, .postRideShareCard:
            return .atlasDark
        case .rideHudActiveSunlight, .rideHudGpsLostTunnel:
            return .sunlightHud
        default:
            return .atlasLight
        }
    }
}
