import Foundation
import TraVerseAppCore
@testable import TraVerseAppUI
import XCTest

final class IosPhoneGuidanceOwnerTests: XCTestCase {
    @MainActor
    func testCanonicalRideOwnsFixPauseResumeAndFinish() async {
        let fx = Fixture()
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified()))
        fx.fix(rideId: "other")
        fx.fix()
        fx.owner.update(recording: false)
        fx.fix()
        fx.owner.update(recording: true)
        fx.fix()
        fx.owner.stop()
        fx.fix()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "fix:ride-A", "pause:ride-A", "resume:ride-A", "fix:ride-A", "stop:ride-A"])
        XCTAssertEqual(fx.clears, 2)
        XCTAssertNil(fx.owner.rideId)
    }

    @MainActor
    func testStaleActorRejectsStartAndRevokesAnActiveRoute() async {
        let fx = Fixture()
        fx.authority.current = false
        XCTAssertFalse(fx.owner.start(rideId: "ride-A", verified: fx.verified()))
        fx.authority.current = true
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified()))
        fx.authority.current = false
        fx.owner.refresh()
        fx.authority.current = true
        fx.fix()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "revoke:ride-A"])
        XCTAssertEqual(fx.clears, 1)
        XCTAssertEqual(fx.owner.rideId, "ride-A")
    }

    @MainActor
    func testPolicyRevocationKeepsBaseRecordingWithoutRestartingGuidance() async {
        let fx = Fixture()
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified()))
        fx.owner.revoke()
        fx.owner.update(recording: false)
        fx.owner.update(recording: true)
        fx.fix()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "revoke:ride-A", "pause:ride-A"])
        XCTAssertEqual(fx.owner.rideId, "ride-A")
        fx.owner.stop()
        XCTAssertNil(fx.owner.rideId)
    }

    func testFixtureTimestampsAreBoundedAgainstMonotonicReceipt() {
        XCTAssertEqual(IosPhoneGuidanceOwner.sampleTime(timestampMs: 99_700, receivedWallMs: 100_000, receivedUptimeMs: 45_000), 44_700)
        XCTAssertNil(IosPhoneGuidanceOwner.sampleTime(timestampMs: 80_000, receivedWallMs: 100_000, receivedUptimeMs: 45_000))
        XCTAssertNil(IosPhoneGuidanceOwner.sampleTime(timestampMs: 100_001, receivedWallMs: 100_000, receivedUptimeMs: 45_000))
        XCTAssertNil(IosPhoneGuidanceOwner.sampleTime(timestampMs: 99_700, receivedWallMs: 100_000, receivedUptimeMs: 200))
    }

    #if os(iOS) && canImport(TraVerseStorage)
    @MainActor
    func testRealKmpDriverProjectsASyntheticFixAndClearsOnPause() async {
        let waiting = expectation(description: "KMP waits for fix")
        let guiding = expectation(description: "KMP shows maneuver")
        let cleared = expectation(description: "KMP route revoked on pause")
        let publicTurn = expectation(description: "KMP emits verified system maneuver")
        var didPublic = false
        var didWait = false
        var didGuide = false
        var didClear = false
        let driver = KmpIosPhoneGuidanceDriver(voiceEnabled: { false }, publicGuidance: { _, _, state in
            guard let state, !didPublic else { return }
            XCTAssertEqual(state.symbol, .turnRight)
            XCTAssertTrue((110...112).contains(state.meters))
            didPublic = true
            publicTurn.fulfill()
        }) { state in
            if state.status == "WAITING_FOR_FIX", !didWait {
                didWait = true
                waiting.fulfill()
            } else if state.status == "GUIDING", !didGuide {
                XCTAssertNotNil(state.distance)
                XCTAssertEqual(state.direction, "TURN_RIGHT")
                didGuide = true
                guiding.fulfill()
            } else if state.status == "STOPPED", didGuide && !didClear {
                XCTAssertTrue(state.route.isEmpty)
                didClear = true
                cleared.fulfill()
            }
        }
        let points = [
            RedactedGeoPoint(latDeg: 0, lonDeg: 0),
            RedactedGeoPoint(latDeg: 0.002, lonDeg: 0),
            RedactedGeoPoint(latDeg: 0.002, lonDeg: 0.003),
        ]
        let plan = IosVerifiedGuidanceRoute(
            routeId: TraVerseUuidV7Generator.generate(),
            path: NativeRouteResult(points: points, distanceMeters: 550), waypoints: [points[0], points[2]],
            revision: 1, archive: "fixture", epoch: "fixture", actorGeneration: 1, profile: "CITY",
            road: "BIKE_PATHS_QUIET", flat: false, stillCurrent: { true }, reroute: { _, _ in nil }
        )
        XCTAssertTrue(driver.start(rideId: "fixture-ride", verified: plan))
        await fulfillment(of: [waiting], timeout: 2)
        driver.fix(
            rideId: "fixture-ride", point: RedactedGeoPoint(latDeg: 0.001, lonDeg: 0),
            sampleMs: Int64(ProcessInfo.processInfo.systemUptime * 1_000), accuracy: 3, speed: 4
        )
        await fulfillment(of: [guiding, publicTurn], timeout: 2)
        driver.pause(rideId: "fixture-ride")
        await fulfillment(of: [cleared], timeout: 2)
        driver.stop(rideId: "fixture-ride")
    }
    #endif

    @MainActor
    private final class Fixture {
        let driver = Driver()
        let authority = GraphAuthority()
        var clears = 0
        lazy var owner = IosPhoneGuidanceOwner(driver: driver) { [weak self] in self?.clears += 1 }

        func verified() -> IosVerifiedGuidanceRoute {
            IosVerifiedGuidanceRoute(
                routeId: "synthetic", path: NativeRouteResult(points: []), waypoints: [], revision: 1,
                archive: "fixture", epoch: "fixture", actorGeneration: 1, profile: "CITY", road: "BIKE_PATHS_QUIET",
                flat: false, stillCurrent: { [authority] in authority.current }, reroute: { _, _ in nil }
            )
        }

        func fix(rideId: String = "ride-A") {
            owner.fix(rideId: rideId, point: RedactedGeoPoint(latDeg: 0.001, lonDeg: 0.001), sampleMs: 10, accuracy: 3, speed: 4)
        }
    }

    private final class GraphAuthority: @unchecked Sendable {
        private let lock = NSLock()
        private var value = true
        var current: Bool {
            get { lock.withLock { value } }
            set { lock.withLock { value = newValue } }
        }
    }

    @MainActor
    private final class Driver: IosPhoneGuidanceDriving {
        var events: [String] = []
        func start(rideId: String, verified: IosVerifiedGuidanceRoute) -> Bool { events.append("start:\(rideId)"); return true }
        func pause(rideId: String) { events.append("pause:\(rideId)") }
        func resume(rideId: String) { events.append("resume:\(rideId)") }
        func revoke(rideId: String) { events.append("revoke:\(rideId)") }
        func stop(rideId: String) { events.append("stop:\(rideId)") }
        func fix(rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double) { events.append("fix:\(rideId)") }
        func refresh() { events.append("refresh") }
        func silence() {}
    }
}
