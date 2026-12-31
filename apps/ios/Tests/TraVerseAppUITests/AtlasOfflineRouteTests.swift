import XCTest
import TraVerseAppCore
@testable import TraVerseAppUI

final class AtlasOfflineRouteTests: XCTestCase {
    func testModeSwitchPreservesExplicitEndpointsAndUsesMeters() throws {
        var draft = AtlasPlannerDraft(loop: false, start: "0 0", finish: "0 0,01", km: "1,3", gain: 1, bike: .road)
        let ab = try XCTUnwrap(draft.input(bike: .city, road: .mixedTrails))
        XCTAssertEqual(ab.meters, 1300)
        XCTAssertEqual(ab.finish, RedactedGeoPoint(latDeg: 0, lonDeg: 0.01))
        XCTAssertEqual(ab.bike, .road)
        XCTAssertEqual(ab.road, .mixedTrails)
        draft.loop = true
        XCTAssertNil(try XCTUnwrap(draft.input(bike: .city, road: .mixedTrails)).finish)
        draft.loop = false
        XCTAssertEqual(draft.input(bike: .city, road: .mixedTrails), ab)
        XCTAssertFalse(draft.description.contains("0,01"))
    }

    func testPickedCoordinateKeepsItsUnroundedValueUntilEdited() throws {
        var draft = AtlasPlannerDraft(loop: false)
        let start = RedactedGeoPoint(latDeg: 55.76000000000005, lonDeg: 37.48620000000025)
        let finish = RedactedGeoPoint(latDeg: 55.7612345678, lonDeg: 37.51512345678)
        draft.pick(start, start: true)
        draft.pick(finish, start: false)
        XCTAssertEqual(draft.start, "55.760000 37.486200")
        let input = try XCTUnwrap(draft.input(bike: .city, road: .mixedTrails))
        XCTAssertEqual(input.start, start)
        XCTAssertEqual(input.finish, finish)
        draft.finish = "55.77 37.52"
        XCTAssertEqual(draft.input(bike: .city, road: .mixedTrails)?.finish, RedactedGeoPoint(latDeg: 55.77, lonDeg: 37.52))
    }

    func testNoImplicitOriginOrInvalidNumbers() {
        var draft = AtlasPlannerDraft()
        XCTAssertNil(draft.input(bike: .city, road: .bikePathsQuiet))
        for value in ["NaN 5", "91 0", "0 181", "0"] {
            draft.start = value
            XCTAssertNil(draft.input(bike: .city, road: .bikePathsQuiet))
        }
        draft.start = "0 0"
        draft.km = "inf"
        XCTAssertNil(draft.input(bike: .city, road: .bikePathsQuiet))
    }

    @MainActor
    func testAnIncompletePreviewNeverReplacesTheNavigationRoute() {
        let map = LiveMapLibreViewportProvider(regionPacksRoot: FileManager.default.temporaryDirectory)
        let active = [RedactedGeoPoint(latDeg: 0, lonDeg: 0), RedactedGeoPoint(latDeg: 0, lonDeg: 0.01)]
        map.updateRoute(active)
        map.updatePlannerPreview(Array(active.reversed()))
        XCTAssertEqual(map.route, active)
        map.updatePlannerPreview(nil)
        XCTAssertEqual(map.route, active)
    }
}
