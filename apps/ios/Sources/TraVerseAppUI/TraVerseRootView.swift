import SwiftUI
import TraVerseDesignSystem
#if canImport(UIKit)
import UIKit
#endif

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
        NavigationStack(
            path: Binding(
                get: { store.navigationStackPath },
                set: { store.syncNavigationStackPath($0) }
            )
        ) {
            rootScreenContent
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .tvHideNavigationBarOnIOS()
                .navigationDestination(for: TraVerseScreenRoute.self) { pushedRoute in
                    Self.makeScreenView(for: pushedRoute, store: store)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .tvHideNavigationBarOnIOS()
                        .background(InteractivePopGestureEnabler())
                }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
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
        .onOpenURL { url in
            if handlesOpenURL {
                store.handleDeepLinkURL(url)
            }
        }
        .task(id: store.appGraph != nil) {
            await store.observeKmpStateStreams()
        }
    }

    // WHY / INVARIANT: Erase top-level route branches to AnyView instead of a 26-case
    // @ViewBuilder _ConditionalContent tree so Debug (-Onone) stays well inside iOS's 1 MB stack.
    private var rootScreenContent: AnyView {
        let effectiveRoot = store.navigationStackPath.isEmpty ? store.currentRoute : store.navigationRootRoute
        return Self.makeScreenView(for: effectiveRoot, store: store)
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
        case .atlasTimeLapse:
            return AnyView(AtlasTimeLapseView(store: store))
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

private extension View {
    @ViewBuilder
    func tvHideNavigationBarOnIOS() -> some View {
        #if os(iOS)
        self.toolbar(.hidden, for: .navigationBar)
        #else
        self
        #endif
    }
}

public enum TraVerseInteractivePopPolicy {
    public static func shouldBeginInteractivePop(
        viewControllerCount: Int,
        hasActiveTransition: Bool
    ) -> Bool {
        viewControllerCount > 1 && !hasActiveTransition
    }
}

private struct InteractivePopGestureEnabler: View {
    var body: some View {
        #if canImport(UIKit)
        InteractivePopGestureEnablerRepresentable()
        #else
        Color.clear
        #endif
    }
}

#if canImport(UIKit)
private struct InteractivePopGestureEnablerRepresentable: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> PopEnablerController {
        PopEnablerController()
    }

    func updateUIViewController(_ uiViewController: PopEnablerController, context: Context) {}

    final class PopEnablerController: UIViewController, UIGestureRecognizerDelegate {
        private weak var managedNavigationController: UINavigationController?
        private weak var previousDelegate: (any UIGestureRecognizerDelegate)?

        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            guard parent != nil, let nav = navigationController else {
                restorePreviousDelegateIfNeeded()
                return
            }
            if managedNavigationController !== nav {
                restorePreviousDelegateIfNeeded()
                managedNavigationController = nav
                if let current = nav.interactivePopGestureRecognizer?.delegate, current !== self {
                    previousDelegate = current
                }
            }
            nav.interactivePopGestureRecognizer?.isEnabled = true
            nav.interactivePopGestureRecognizer?.delegate = self
        }

        override func willMove(toParent parent: UIViewController?) {
            super.willMove(toParent: parent)
            if parent == nil {
                restorePreviousDelegateIfNeeded()
            }
        }

        deinit {
            if let recognizer = managedNavigationController?.interactivePopGestureRecognizer,
               recognizer.delegate === self {
                recognizer.delegate = previousDelegate
            }
        }

        private func restorePreviousDelegateIfNeeded() {
            guard let recognizer = managedNavigationController?.interactivePopGestureRecognizer else { return }
            if recognizer.delegate === self {
                recognizer.delegate = previousDelegate
            }
            managedNavigationController = nil
            previousDelegate = nil
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard let nav = managedNavigationController ?? navigationController else { return false }
            return TraVerseInteractivePopPolicy.shouldBeginInteractivePop(
                viewControllerCount: nav.viewControllers.count,
                hasActiveTransition: nav.transitionCoordinator != nil
            )
        }
    }
}
#endif
