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

public enum TraVerseScreenRoute: String, CaseIterable, Sendable, Equatable, Hashable, Identifiable {
    case onboardingWelcome = "Onboarding/Welcome/ZeroLogin"
    case onboardingRegionPack = "Onboarding/RegionPack/Downloading"
    case onboardingImportHealthKit = "Onboarding/Import/HealthKitOneTap"
    case onboardingTrialSoftSkip = "Onboarding/Trial/SoftSkip"

    case mapHomeDefault = "Map/Home/Default"
    case mapHomeDark = "Map/Home/Dark"
    case mapHomeOffline = "Map/Home/Offline"
    case mapHomeColdStartFog = "Map/Home/ColdStartFog"
    case mapReliefModeToggle = "Map/ReliefMode/Toggle"

    case rideHudActiveSunlight = "RideHUD/Active/SunlightHighContrast"
    case rideHudGpsLostTunnel = "RideHUD/Anomaly/GpsLostTunnel"
    case postRideAntiCheat = "PostRide/AntiCheat/SuspectedMotorized"
    case postRideShareCard = "PostRide/ShareCard/PrivacyZone"

    case importLocalBulkZip = "Import/Local/BulkZip"
    case settingsPrivacyZoneEdit = "Settings/PrivacyZone/Edit"
    case garageBikeDetail = "Garage/BikeDetail/Default"
    case settingsBackupManualZip = "Settings/Backup/ManualZip"

    case paywallProOffer = "Paywall/Pro/Offer"
    case paywallProFreeComparison = "Paywall/Pro/FreeComparison"

    public var id: String { rawValue }

    public var flow: TraVerseFlow {
        switch self {
        case .onboardingWelcome, .onboardingRegionPack, .onboardingImportHealthKit, .onboardingTrialSoftSkip:
            return .onboarding
        case .mapHomeDefault, .mapHomeDark, .mapHomeOffline, .mapHomeColdStartFog, .mapReliefModeToggle:
            return .atlasMap
        case .rideHudActiveSunlight, .rideHudGpsLostTunnel, .postRideAntiCheat, .postRideShareCard:
            return .activeRide
        case .importLocalBulkZip, .settingsPrivacyZoneEdit, .garageBikeDetail, .settingsBackupManualZip:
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
        case .mapHomeDefault: return "88:234"
        case .mapHomeDark: return "88:318"
        case .mapHomeOffline: return "88:402"
        case .mapHomeColdStartFog: return "88:481"
        case .mapReliefModeToggle: return "88:538"
        case .rideHudActiveSunlight: return "88:619"
        case .rideHudGpsLostTunnel: return "88:711"
        case .postRideAntiCheat: return "88:772"
        case .postRideShareCard: return "88:839"
        case .importLocalBulkZip: return "88:898"
        case .settingsPrivacyZoneEdit: return "88:958"
        case .garageBikeDetail: return "88:1037"
        case .settingsBackupManualZip: return "88:1122"
        case .paywallProOffer: return "88:1180"
        case .paywallProFreeComparison: return "88:1242"
        }
    }

    public var defaultThemeMode: TvThemeMode {
        switch self {
        case .mapHomeDark, .postRideShareCard:
            return .atlasDark
        case .rideHudActiveSunlight, .rideHudGpsLostTunnel:
            return .sunlightHud
        default:
            return .atlasLight
        }
    }
}
