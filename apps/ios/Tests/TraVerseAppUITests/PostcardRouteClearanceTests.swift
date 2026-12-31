import Foundation
import MapFogEngine
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class PostcardRouteClearanceTests: XCTestCase {
    private let home = NativeCircle(lat: 55.74996192057656, lon: 37.61754460785119, radiusMeters: 500)

    private func point(_ east: Double, _ north: Double) -> RedactedGeoPoint {
        .init(latDeg: home.lat + north / 111_195, lonDeg: home.lon + east / (111_195 * cos(home.lat * .pi / 180)))
    }

    private var line: [RedactedGeoPoint] {
        [point(11_500, -11_000), point(2_100, -1_800), point(100, -850),
         point(100, 850), point(2_100, 1_800), point(11_500, 11_000)]
    }

    private func nearestCenterline(_ parts: [[RedactedGeoPoint]], zoom: Double) -> Double {
        let world = 512 * exp2(zoom)
        func project(_ p: RedactedGeoPoint) -> (Double, Double) {
            let y = log(tan(.pi / 4 + p.latDeg * .pi / 360)) - log(tan(.pi / 4 + home.lat * .pi / 360))
            return ((p.lonDeg - home.lon) * world / 360, y * world / (2 * .pi))
        }
        var nearest = Double.infinity
        for part in parts {
            for (p, q) in zip(part, part.dropFirst()) {
                let (x, y) = project(p)
                let (u, v) = project(q)
                let dx = u - x, dy = v - y
                let t = min(1, max(0, -(x * dx + y * dy) / max(dx * dx + dy * dy, 1e-20)))
                nearest = min(nearest, hypot(x + t * dx, y + t * dy))
            }
        }
        return nearest
    }

    @MainActor
    func testFinishFixtureProtectsEveryRoutePassBeforeCropping() throws {
        for trim in [50.0, 100, 150] {
            let old = LiveMapLibreViewportProvider.filterRouteSegments(line, excluding: [home], extraTrimMeters: trim)
            XCTAssertLessThan(nearestCenterline(old, zoom: 7), 4.5 / 2)
            for zoom in [4.5, 7, 10, 13, 16.5, 7] {
                let parts = try XCTUnwrap(PostcardRouteMask.segments(line, zones: [home], trim: trim, zoom: zoom))
                XCTAssertEqual(parts.count, 2)
                XCTAssertEqual(parts.first?.first, line.first)
                XCTAssertEqual(parts.last?.last, line.last)
                let radius = (500 + trim) * 512 * exp2(zoom) / (40_030_174 * cos(home.lat * .pi / 180))
                let nearest = nearestCenterline(parts, zoom: zoom)
                for width in [4.5, 7.5] {
                    XCTAssertGreaterThan(nearest - width / 2, radius + 1.99, "z\(zoom) trim \(trim)")
                }
            }
        }
    }

    func testZoomChangeReclipsGrazingStrokeAndInvalidatesPreviousProjection() throws {
        let near = [point(-400, 720), point(400, 720)]
        let casingOnly = [point(-400, 1_600), point(400, 1_600)]
        let far = [point(4_000, 0), point(7_000, 0)]
        let gap = nearestCenterline([casingOnly], zoom: 7) - 600 * 65_536 / (40_030_174 * cos(home.lat * .pi / 180))
        XCTAssertGreaterThan(gap, 4.5 / 2)
        XCTAssertLessThan(gap, 7.5 / 2)
        XCTAssertEqual(PostcardRouteMask.segments(casingOnly, zones: [home], trim: 100, zoom: 7), [])
        XCTAssertEqual(PostcardRouteMask.segments(near, zones: [home], trim: 100, zoom: 7), [])
        XCTAssertEqual(PostcardRouteMask.segments(near, zones: [home], trim: 100, zoom: 16.5), [near])
        XCTAssertEqual(PostcardRouteMask.segments(far, zones: [home], trim: 100, zoom: 7), [far])
        XCTAssertEqual(PostcardRouteMask.segments(line, zones: [], trim: 0, zoom: 7), [line])
        XCTAssertNil(PostcardRouteMask.segments(line, zones: [home], trim: 100, zoom: .nan))
        XCTAssertNil(PostcardRouteMask.segments(line, zones: [home], trim: 0, zoom: 7))
        let frame = PostcardFrame(map: NSObject(), revision: 4, masked: true, fogVisible: true, routeZoom: 13)
        XCTAssertTrue(frame.matchesProjection(zoom: 13, pitch: 0))
        XCTAssertFalse(frame.matchesProjection(zoom: 7, pitch: 0))
        XCTAssertFalse(frame.matchesProjection(zoom: 13, pitch: 20))
    }

    func testWrappedSegmentDoesNotReconnectAcrossTheMask() throws {
        let seam = NativeCircle(lat: 0, lon: 180, radiusMeters: 500)
        let path = [RedactedGeoPoint(latDeg: 0, lonDeg: 179.8), RedactedGeoPoint(latDeg: 0, lonDeg: -179.8)]
        let parts = try XCTUnwrap(PostcardRouteMask.segments(path, zones: [seam, seam], trim: 150, zoom: 7))
        XCTAssertEqual(parts.count, 2)
        XCTAssertGreaterThan(try XCTUnwrap(parts.first?.last).lonDeg, 179)
        XCTAssertLessThan(try XCTUnwrap(parts.last?.first).lonDeg, -179)
    }

    @MainActor
    func testStrokePaddingDoesNotEnlargeTheTerritoryMask() throws {
        let id: UInt64 = 0x8a11aa7abd1ffff
        let neighbor = try XCTUnwrap(H3CellGeometry.cellToLatLng(id))
        let boundary = try XCTUnwrap(H3CellGeometry.cellToBoundary(id))
        let cell = FogCellInput(cellId: id, parentBucketId: 1, centerLat: neighbor.latDeg, centerLon: neighbor.lonDeg)
        let east = try XCTUnwrap(H3CellGeometry.latLngToCell(lat: home.lat, lon: home.lon + 0.3))
        let distant = try XCTUnwrap(H3CellGeometry.cellToLatLng(east))
        let far = FogCellInput(cellId: east, parentBucketId: 2, centerLat: distant.latDeg, centerLon: distant.lonDeg)
        let provider = LiveMapLibreViewportProvider(
            regionPacksRoot: FileManager.default.temporaryDirectory, route: line, cells: [cell, far]
        )
        XCTAssertEqual(neighbor.latDeg, home.lat + 713 / 111_195, accuracy: 1e-8)
        XCTAssertEqual(boundary.count, 6)
        let partial = FogUnionContourBuilder.build(cells: [far])
        for trim in [100.0, 150.0] {
            provider.updateMaskedPrivacyZones([])
            provider.updateMaskedPrivacyZones([home], extraTrimMeters: trim)
            XCTAssertEqual(provider.privacyTrimMeters, trim)
            XCTAssertEqual(provider.maskedPrivacyZones.first?.radiusMeters, 500)
            for zoom in [7.0, 13, 7] {
                let geometry = provider.postcardFog(partial, viewport: nil, zoom: zoom)
                XCTAssertEqual(FogUnionContourBuilder.contains(neighbor, in: geometry), trim == 100)
                XCTAssertTrue(FogUnionContourBuilder.contains(distant, in: geometry))
                XCTAssertFalse(FogUnionContourBuilder.contains(point(0, 0), in: geometry))
                if trim == 100 {
                    let vertices = geometry.revealedHoles.flatMap { $0 }
                    for vertex in boundary {
                        XCTAssertTrue(vertices.contains {
                            abs($0.latDeg - vertex.latDeg) < 1e-8 && abs($0.lonDeg - vertex.lonDeg) < 1e-8
                        })
                    }
                }
            }
        }
    }
}
