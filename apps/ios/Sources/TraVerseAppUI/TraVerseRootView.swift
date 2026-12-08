import SwiftUI
import TraVerseDesignSystem

public struct TraVerseRootView: View {
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        screenContent
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(store.resolvedTheme.colors.surfaceBase)
            .tvTheme(store.resolvedTheme)
            .task(id: store.appGraph != nil) {
                await store.observeKmpStateStreams()
            }
    }

    @ViewBuilder
    private var screenContent: some View {
        switch store.currentRoute {
        case .onboardingWelcome:
            OnboardingWelcomeZeroLoginView(store: store)
        case .onboardingRegionPack:
            OnboardingRegionPackDownloadingView(store: store)
        case .onboardingImportHealthKit:
            OnboardingImportHealthKitView(store: store)
        case .onboardingTrialSoftSkip:
            OnboardingTrialSoftSkipView(store: store)
        case .mapHomeDefault:
            MapHomeDefaultView(store: store)
        case .mapHomeDark:
            MapHomeDarkView(store: store)
        case .mapHomeOffline:
            MapHomeOfflineView(store: store)
        case .mapHomeColdStartFog:
            MapHomeColdStartFogView(store: store)
        case .mapReliefModeToggle:
            MapReliefModeToggleView(store: store)
        case .rideHudActiveSunlight:
            RideHudActiveSunlightView(store: store)
        case .rideHudGpsLostTunnel:
            RideHudGpsLostTunnelView(store: store)
        case .postRideAntiCheat:
            PostRideAntiCheatView(store: store)
        case .postRideShareCard:
            PostRideShareCardView(store: store)
        case .importLocalBulkZip:
            ImportLocalBulkZipView(store: store)
        case .settingsPrivacyZoneEdit:
            SettingsPrivacyZoneEditView(store: store)
        case .garageBikeDetail:
            GarageBikeDetailView(store: store)
        case .settingsBackupManualZip:
            SettingsBackupManualZipView(store: store)
        case .paywallProOffer:
            PaywallProOfferView(store: store)
        case .paywallProFreeComparison:
            PaywallProFreeComparisonView(store: store)
        }
    }
}
