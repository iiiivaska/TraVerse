import Combine
import CoreLocation
import Darwin
import MapLibre
import SwiftUI
import TraVerseAppCore
import UIKit
import XCTest
@testable import AtlasSimulator

final class FinishPostcardFrameTests: XCTestCase {
    @MainActor
    func testFinishPostcardWaitsForMovedMaskAndRecoversAfterRemoval() async throws {
        let provider = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        provider.debugInitialZoomLevel = 7
        provider.updateRoute([
            .init(latDeg: 55.60, lonDeg: 37.62),
            .init(latDeg: 55.90, lonDeg: 37.62)
        ])
        let store = TraVerseUiStore(
            initialRoute: .postRideShareCard, mapViewportProvider: provider, atlasMap: .liveEmpty, postRide: .liveEmpty
        )
        store.atlasMap.locationAuthorization = .denied
        store.setFogOverlayVisible(false)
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

        func projection() throws -> [CGPoint] {
            let map = try XCTUnwrap(provider.latestPostcardMapView)
            XCTAssertEqual(map.zoomLevel, 7, accuracy: 0.000001)
            let anchors = [
                CLLocationCoordinate2D(latitude: 55.751, longitude: 37.62),
                CLLocationCoordinate2D(latitude: 55.801, longitude: 37.62),
                CLLocationCoordinate2D(latitude: 55.751, longitude: 37.90)
            ]
            return [map.bounds.origin, CGPoint(x: map.bounds.maxX, y: map.bounds.maxY)]
                + anchors.map { map.convert($0, toPointTo: map) }
        }

        let original = try await waitForFrame()
        XCTAssertTrue(original.masked && original.fogVisible)
        XCTAssertFalse(store.atlasMap.isFogOverlayVisible)
        let before = try projection()
        store.confirmPostcardShare()
        let url = try XCTUnwrap(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: original))
        defer { try? FileManager.default.removeItem(at: url) }
        let pending = PostcardShareItem(fileURL: url, frame: original, store: store)
        let sheet = UIActivityViewController(activityItems: [pending], applicationActivities: nil)
        XCTAssertEqual(pending.activityViewControllerPlaceholderItem(sheet) as? Data, Data())
        XCTAssertEqual(pending.validatedURL(), url)
        let originalPNG = try Data(contentsOf: url)
        let early = try XCTUnwrap(pending.activityViewController(sheet, itemForActivityType: .copyToPasteboard) as? Data)
        var attributes = stat()
        XCTAssertEqual(lstat(url.path, &attributes), 0)
        stored = [zone(55.75)]
        XCTAssertNil(pending.activityViewController(sheet, itemForActivityType: nil))
        let status = lstat(url.path, &attributes)
        let code = errno
        XCTAssertEqual(status, -1)
        XCTAssertEqual(code, ENOENT)
        XCTAssertNil(pending.activityViewController(sheet, itemForActivityType: .copyToPasteboard))
        XCTAssertEqual(early, originalPNG)
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        XCTAssertNil(provider.currentPostcardFrame)
        provider.updateMaskedPrivacyZones(stored.map { $0.toNativeCircle() })
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store))
        var moved = try await waitForFrame()
        XCTAssertTrue(moved.masked && moved.fogVisible)
        XCTAssertFalse(store.atlasMap.isFogOverlayVisible)
        for (lhs, rhs) in zip(before, try projection()) {
            XCTAssertEqual(lhs.x, rhs.x, accuracy: 0.01)
            XCTAssertEqual(lhs.y, rhs.y, accuracy: 0.01)
        }
        XCTAssertNil(pending.validatedURL())
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: original))
        try checkExport(moved)
        store.setFogOverlayVisible(true)
        XCTAssertEqual(provider.currentPostcardFrame, moved)
        try checkExport(moved)
        store.setFogOverlayVisible(false)

        let map = try XCTUnwrap(provider.latestPostcardMapView)
        for zoom in [10.0, 7.0] {
            let previousFrame = moved
            map.zoomLevel = zoom
            XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: previousFrame))
            moved = try await waitForFrame()
            XCTAssertEqual(try XCTUnwrap(moved.routeZoom), zoom, accuracy: 1e-6)
            XCTAssertNotEqual(moved, previousFrame)
            let style = try XCTUnwrap(map.style)
            let source = try XCTUnwrap(style.source(withIdentifier: "planned-route") as? MLNShapeSource)
            let pieces = try XCTUnwrap(source.shape as? MLNMultiPolyline)
            XCTAssertEqual(pieces.polylines.count, 2)
            let center = map.convert(CLLocationCoordinate2D(latitude: 55.751, longitude: 37.62), toPointTo: map)
            let radius = (500 + provider.privacyTrimMeters) * 512 * exp2(zoom) / (40_030_174 * cos(55.751 * .pi / 180))
            for piece in pieces.polylines {
                for i in 0..<Int(piece.pointCount) {
                    let p = map.convert(piece.coordinates[i], toPointTo: map)
                    XCTAssertGreaterThan(Double(hypot(p.x - center.x, p.y - center.y)), radius + 7.5 / 2 + 1.9)
                }
            }
        }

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
        XCTAssertFalse(unmasked.masked)
        XCTAssertFalse(unmasked.fogVisible)
        XCTAssertNil(PostRideShareCardView.renderPostcardPng(store: store, expectedFrame: moved))
        try checkExport(unmasked)
    }
}
