import Combine
import SwiftUI
import TraVerseAppCore
import UIKit
import XCTest
@testable import AtlasSimulator

final class FinishPostcardFrameTests: XCTestCase {
    @MainActor
    func testFinishPostcardWaitsForMovedMaskAndRecoversAfterRemoval() async throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let store = TraVerseUiStore(
            initialRoute: .postRideShareCard, mapViewportProvider: provider, atlasMap: .liveEmpty, postRide: .liveEmpty
        )
        store.atlasMap.locationAuthorization = .denied
        store.atlasMap.isFogOverlayVisible = true
        store.atlasMap.privacyZoneMasked = true
        store.postRide.activePrivacyZoneCount = 1
        store.postRide.isSocialShareEligible = true
        store.notifyExportPreviewReady()
        func zone(_ latitude: Double) -> PersistedPrivacyZone {
            PersistedPrivacyZone(
                id: "home", name: "Synthetic", kind: "HOME", centerLatDeg: latitude, centerLonDeg: 37.62,
                radiusMeters: 500, jitterLatDeg: 0.001, jitterLonDeg: 0, createdAtMs: 1
            )
        }
        var stored = [zone(55.80)]
        provider.onReadPostcardPrivacyZones = { stored }
        provider.updateMaskedPrivacyZones(stored.map { $0.toNativeCircle() })
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previous = scene.keyWindow
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: PostRideShareCardView(store: store))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previous?.makeKey()
        }

        func waitForFrame() async throws -> PostcardFrame {
            let idle = expectation(description: "Complete postcard frame followed by idle")
            let observer = provider.postcardFrames.compactMap { $0 }.first().sink { _ in idle.fulfill() }
            defer { observer.cancel() }
            await fulfillment(of: [idle], timeout: 15)
            return try XCTUnwrap(provider.currentPostcardFrame)
        }
        func checkExport(_ frame: PostcardFrame) throws {
            let url = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: frame))
            defer { try? FileManager.default.removeItem(at: url) }
            let image = try XCTUnwrap(UIImage(contentsOfFile: url.path)?.cgImage)
            XCTAssertEqual(image.width, 1080)
            XCTAssertEqual(image.height, 1920)
        }

        let original = try await waitForFrame()
        stored = [zone(55.75)]
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        XCTAssertNil(provider.currentPostcardFrame)
        provider.updateMaskedPrivacyZones(stored.map { $0.toNativeCircle() })
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        let moved = try await waitForFrame()
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: original))
        try checkExport(moved)

        // A write can commit after the capture check but before the URL is handed off.
        provider.onReadPostcardPrivacyZones = {
            let result = stored
            stored = [zone(55.80)]
            return result
        }
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: moved))
        XCTAssertNil(provider.currentPostcardFrame)
        provider.onReadPostcardPrivacyZones = { stored }
        stored = []
        store.atlasMap.privacyZoneMasked = false
        store.postRide.activePrivacyZoneCount = 0
        provider.updateMaskedPrivacyZones([])
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        let unmasked = try await waitForFrame()
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: moved))
        try checkExport(unmasked)
    }
}
