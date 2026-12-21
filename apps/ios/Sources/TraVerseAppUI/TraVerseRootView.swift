import SwiftUI
import TraVerseDesignSystem

public struct TraVerseRootView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var store: TraVerseUiStore
    private let handlesOpenURL: Bool

    public init(store: TraVerseUiStore, handlesOpenURL: Bool = true) {
        self.store = store
        self.handlesOpenURL = handlesOpenURL
    }

    public var body: some View {
        let targetColorScheme: ColorScheme = store.resolvedTheme.isDarkAppearance ? .dark : .light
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
        .environment(\.colorScheme, targetColorScheme)
        .preferredColorScheme(targetColorScheme)
        .animation(
            TvMotion.resolvedEaseInOut(TvMotion.themeCrossfade, reduceMotion: reduceMotion),
            value: store.resolvedTheme
        )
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
        .onOpenURL { url in
            if handlesOpenURL {
                store.handleDeepLinkURL(url)
            }
        }
        .task(id: store.appGraph != nil) {
            await store.observeKmpStateStreams()
        }
    }

    // WHY / INVARIANT: Erase top-level route branches to AnyView instead of a 25-case
    // @ViewBuilder _ConditionalContent tree so Debug (-Onone) stays well inside iOS's 1 MB stack.
    private var screenContent: AnyView {
        Self.makeScreenView(for: store.currentRoute, store: store)
    }

    public static func makeScreenView(for route: TraVerseScreenRoute, store: TraVerseUiStore) -> AnyView {
        switch route {
        case .onboardingWelcome:
            return AnyView(OnboardingWelcomeView(store: store))
        case .onboardingRegionPack:
            return AnyView(OnboardingRegionPackDownloadingView(store: store))
        case .onboardingImportHealthKit:
            return AnyView(OnboardingImportHealthKitView(store: store))
        case .onboardingTrialSoftSkip:
            return AnyView(OnboardingTrialSoftSkipView(store: store))
        case .mapHomeDefault:
            return AnyView(MapHomeDefaultView(store: store))
        case .mapHomeDark:
            return AnyView(MapHomeDarkView(store: store))
        case .mapHomeOffline:
            return AnyView(MapHomeOfflineView(store: store))
        case .mapHomeColdStartFog:
            return AnyView(MapHomeColdStartFogView(store: store))
        case .mapReliefModeToggle:
            return AnyView(MapReliefModeToggleView(store: store))
        case .rideHudActiveSunlight:
            return AnyView(RideHudActiveSunlightView(store: store))
        case .rideHudActiveNight:
            return AnyView(RideHudActiveNightView(store: store))
        case .rideHudGpsLostTunnel:
            return AnyView(RideHudGpsLostTunnelView(store: store))
        case .postRideAntiCheat:
            return AnyView(PostRideAntiCheatView(store: store))
        case .postRideShareCard:
            return AnyView(PostRideShareCardView(store: store))
        case .dataHub:
            return AnyView(DataHubView(store: store))
        case .dataMilestoneShareCard:
            return AnyView(DataMilestoneShareCardView(store: store))
        case .rideDetail(let rideId):
            return AnyView(RideDetailView(store: store, rideId: rideId))
        case .settingsHub:
            return AnyView(SettingsHubView(store: store))
        case .importLocalBulkZip:
            return AnyView(ImportLocalBulkZipView(store: store))
        case .settingsPrivacyZoneEdit:
            return AnyView(SettingsPrivacyZoneEditView(store: store))
        case .garageBikeDetail:
            return AnyView(GarageBikeDetailView(store: store))
        case .garageEditBike:
            return AnyView(GarageEditBikeView(store: store))
        case .settingsBackupManualZip:
            return AnyView(SettingsBackupManualZipView(store: store))
        case .paywallProOffer:
            return AnyView(PaywallProOfferView(store: store))
        case .paywallProFreeComparison:
            return AnyView(PaywallProFreeComparisonView(store: store))
        }
    }
}
