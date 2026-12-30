import SwiftUI
import TraVerseDesignSystem
import XCTest
@testable import TraVerseAppUI

final class TraVerseRootViewStackSafetyTests: XCTestCase {
    @MainActor
    func testRootViewErasesEveryRouteToAnyViewAndConstructsCleanly() {
        let store = TraVerseUiStore()
        let allRoutes = TraVerseScreenRoute.allCases + [.rideDetail(rideId: "01900000-0000-7000-8000-000000000001")]
        XCTAssertEqual(allRoutes.count, 26)

        for route in allRoutes {
            store.navigate(to: route)
            let screenView = TraVerseRootView.makeScreenView(for: route, store: store)
            XCTAssertTrue(type(of: screenView) == AnyView.self, "Route \(route.rawValue) must erase to AnyView")
            let root = TraVerseRootView(store: store)
            _ = root.body
        }
    }

    func testRootAndScreenViewStructsStayCompactForIosMainThreadStackSafety() {
        let pointerSize = MemoryLayout<AnyObject>.size
        XCTAssertEqual(MemoryLayout<TvTheme>.size, pointerSize)
        XCTAssertLessThanOrEqual(MemoryLayout<TraVerseRootView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<TraVerseRootView.Body>.size, 2048)
        XCTAssertLessThanOrEqual(MemoryLayout<MapHomeOfflineView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<OnboardingTrialSoftSkipView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<PaywallProOfferView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<DataHubView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<AtlasTimeLapseView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<RideDetailView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<SettingsHubView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageBikeDetailView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<RideHudActiveSunlightView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<RideHudActiveNightView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<PostRideAntiCheatView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<PostRideShareCardView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<MapHomeDefaultView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<MapHomeDarkView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<OnboardingWelcomeView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<OnboardingRegionPackDownloadingView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<TraVerseBottomTabBar>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<TraVerseDevProBadge>.size, 256)
        // v2.2 compact views & sheets
        XCTAssertLessThanOrEqual(MemoryLayout<TimeLapseVideoExportBarView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageComponentRowView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageMaintenanceUndoBannerView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageAddComponentSheetView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageMaintenanceHistorySheetView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<GarageHistoryNoteEditSheetView>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<HealthKitVisualExportConsentSheet>.size, 256)
        XCTAssertLessThanOrEqual(MemoryLayout<StudioBike3DTurntableView>.size, 256)
    }
}
