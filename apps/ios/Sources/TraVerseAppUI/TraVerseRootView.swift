import SwiftUI
import TraVerseDesignSystem

public struct TraVerseRootView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var store: TraVerseUiStore

    public init(store: TraVerseUiStore) {
        self.store = store
    }

    public var body: some View {
        VStack(spacing: 0) {
            screenContent
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            if store.showsBottomTabBar {
                TraVerseBottomTabBar(store: store)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(store.resolvedTheme.colors.surfaceBase)
        .tvTheme(store.resolvedTheme)
        .onAppear {
            store.updateSystemColorScheme(colorScheme)
        }
        .onChange(of: colorScheme) { newScheme in
            store.updateSystemColorScheme(newScheme)
        }
        .onChange(of: scenePhase) { newPhase in
            switch newPhase {
            case .background:
                store.handleAppDidEnterBackground()
            case .active:
                store.handleAppDidBecomeActive()
            case .inactive:
                break
            @unknown default:
                break
            }
        }
        .simultaneousGesture(
            DragGesture(minimumDistance: 24, coordinateSpace: .local)
                .onEnded { value in
                    guard store.showsBackButton else { return }
                    let startedNearLeftEdge = value.startLocation.x <= 32
                    let swipedRight = value.translation.width > 72 && abs(value.translation.height) < 56
                    if startedNearLeftEdge && swipedRight {
                        store.navigateBack()
                    }
                }
        )
        .task(id: store.appGraph != nil) {
            await store.observeKmpStateStreams()
        }
    }

    @ViewBuilder
    private var screenContent: some View {
        switch store.currentRoute {
        case .onboardingWelcome:
            OnboardingWelcomeView(store: store)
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
        case .rideHudActiveNight:
            RideHudActiveNightView(store: store)
        case .rideHudGpsLostTunnel:
            RideHudGpsLostTunnelView(store: store)
        case .postRideAntiCheat:
            PostRideAntiCheatView(store: store)
        case .postRideShareCard:
            PostRideShareCardView(store: store)
        case .dataHub:
            DataHubView(store: store)
        case .dataMilestoneShareCard:
            DataMilestoneShareCardView(store: store)
        case .settingsHub:
            SettingsHubView(store: store)
        case .importLocalBulkZip:
            ImportLocalBulkZipView(store: store)
        case .settingsPrivacyZoneEdit:
            SettingsPrivacyZoneEditView(store: store)
        case .garageBikeDetail:
            GarageBikeDetailView(store: store)
        case .garageEditBike:
            GarageEditBikeView(store: store)
        case .settingsBackupManualZip:
            SettingsBackupManualZipView(store: store)
        case .paywallProOffer:
            PaywallProOfferView(store: store)
        case .paywallProFreeComparison:
            PaywallProFreeComparisonView(store: store)
        }
    }
}
