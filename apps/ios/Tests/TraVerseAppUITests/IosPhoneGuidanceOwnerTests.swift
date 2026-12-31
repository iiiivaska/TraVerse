import Foundation
import TraVerseLiveActivityContract
@testable import TraVerseAppCore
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

    @MainActor
    func testBusyActorHoldsFixAndRefreshUntilOriginalBindingIsVerified() async throws {
        let fx = Fixture()
        let actor = try HeldActor()
        let route = fx.verified(check: { actor.check($0) })
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: route))
        let entered = expectation(description: "solve owns cache")
        let refreshed = expectation(description: "one coalesced refresh")
        var suspended = 0
        fx.owner.suspendCommand = { suspended += 1 }
        fx.driver.didRefresh = { refreshed.fulfill() }
        actor.hold(entered: entered)
        defer { actor.release.signal() }
        await fulfillment(of: [entered], timeout: 2)
        XCTAssertEqual(actor.check(false), .busy)
        XCTAssertFalse(route.stillCurrent())
        fx.fix()
        fx.owner.refresh()
        fx.owner.refresh()
        XCTAssertFalse(fx.owner.canPublishSystemGuidance)
        XCTAssertEqual(suspended, 1)
        XCTAssertEqual(fx.driver.events, ["start:ride-A"])
        XCTAssertEqual(fx.clears, 0)
        actor.release.signal()
        await fulfillment(of: [refreshed], timeout: 2)
        fx.fix()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "refresh", "fix:ride-A"])
        XCTAssertTrue(fx.owner.canPublishSystemGuidance)
        XCTAssertEqual(fx.owner.rideId, "ride-A")
    }

    @MainActor
    func testSecondBusyClearsReissuedTurnWhileFirstCheckIsPending() async throws {
        let fx = Fixture()
        let actor = try HeldActor()
        let checked = expectation(description: "first worker checked the original actor")
        let deliver = DispatchSemaphore(value: 0)
        defer { deliver.signal(); actor.release.signal() }
        let proof = fx.verified(check: { wait in
            let state = actor.check(wait)
            if wait {
                checked.fulfill()
                XCTAssertEqual(deliver.wait(timeout: .now() + 5), .success)
            }
            return state
        })
        let client = MockRideLiveActivityClient()
        let activity = IosRideLiveActivityController(client: client)
        let session = activity.begin()
        let line = [RedactedGeoPoint(latDeg: 0, lonDeg: 0), RedactedGeoPoint(latDeg: 0.001, lonDeg: 0.001)]
        var hud = IosPhoneGuidanceHudState.cleared
        var next = "TURN_LEFT"
        @MainActor func display(_ status: String, _ direction: String?) {
            hud = IosPhoneGuidanceHudState(
                route: status == "STALE_FIX" ? [] : line, direction: direction,
                distance: direction == nil ? nil : "100 м", instruction: direction, roundaboutExit: 0, status: status
            )
            let turn = direction.map {
                VerifiedRideActivityGuidance(generation: 1, policy: 1,
                                             symbol: $0 == "TURN_LEFT" ? .turnLeft : .turnRight, meters: 100)
            }
            activity.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_000,
                                   distanceMeters: 80, speedKmh: 14, newHexCount: 2, guidance: turn)
        }
        activity.canDeliverGuidance = { [weak owner = fx.owner] in owner?.canPublishSystemGuidance == true }
        fx.driver.didFix = { display("GUIDING", next) }
        fx.driver.didRefresh = { display("STALE_FIX", nil) }
        fx.owner.suspendCommand = { display("WAITING_FOR_FIX", nil) }
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: proof))
        fx.fix()
        XCTAssertEqual(hud.route.count, 2)
        XCTAssertEqual(hud.direction, "TURN_LEFT")
        XCTAssertEqual(client.snapshotStarts().first?.state.maneuverSymbol, .turnLeft)

        let first = expectation(description: "first busy")
        actor.hold(entered: first)
        await fulfillment(of: [first], timeout: 2)
        fx.owner.refresh()
        let pending = try XCTUnwrap(fx.owner.pendingCheck)
        actor.release.signal()
        await fulfillment(of: [checked], timeout: 2)
        await activity.flushPendingOperations()
        XCTAssertNil(hud.direction)
        XCTAssertEqual(client.snapshotUpdates().last?.state.maneuverSymbol, .freeRide)

        next = "TURN_RIGHT"
        fx.fix()
        await activity.flushPendingOperations()
        XCTAssertEqual(hud.route.count, 2)
        XCTAssertEqual(hud.direction, "TURN_RIGHT")
        XCTAssertEqual(client.snapshotUpdates().last?.state.maneuverSymbol, .turnRight)
        let second = expectation(description: "second busy")
        actor.hold(entered: second)
        await fulfillment(of: [second], timeout: 2)
        fx.owner.refresh()
        fx.owner.refresh()
        await activity.flushPendingOperations()
        XCTAssertEqual(fx.owner.pendingCheck, pending)
        XCTAssertEqual(fx.driver.silences, 2)
        XCTAssertNil(hud.direction)
        XCTAssertNil(hud.distance)
        XCTAssertEqual(client.snapshotUpdates().map(\.state.maneuverSymbol), [.freeRide, .turnRight, .freeRide])
        XCTAssertFalse(fx.owner.canPublishSystemGuidance)
        actor.release.signal()
        let unlocked = await Task.detached { actor.check(true) }.value
        XCTAssertEqual(unlocked, .current)
        deliver.signal()
        await pending.value
        await activity.flushPendingOperations()
        XCTAssertEqual(hud.status, "STALE_FIX")
        XCTAssertTrue(hud.route.isEmpty)
        XCTAssertNil(hud.direction)
        XCTAssertEqual(client.snapshotUpdates().last?.state.maneuverSymbol, .freeRide)
        XCTAssertEqual(client.snapshotUpdates().last?.state.phase, .recording)
        XCTAssertEqual(fx.owner.rideId, "ride-A")
        XCTAssertNil(fx.owner.pendingCheck)
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "fix:ride-A", "fix:ride-A", "refresh"])
    }

    @MainActor
    func testBusyActorChangedEpochRevokesOnlyGuidance() async throws {
        let fx = Fixture()
        let actor = try HeldActor()
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified(check: { actor.check($0) })))
        let entered = expectation(description: "replacement actor owns cache")
        let revoked = expectation(description: "old epoch rejected")
        fx.driver.didRevoke = { revoked.fulfill() }
        actor.hold(changingEpoch: true, entered: entered)
        defer { actor.release.signal() }
        await fulfillment(of: [entered], timeout: 2)
        fx.owner.refresh()
        XCTAssertEqual(fx.clears, 0)
        actor.release.signal()
        await fulfillment(of: [revoked], timeout: 2)
        fx.fix()
        fx.owner.refresh()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "revoke:ride-A"])
        XCTAssertEqual(fx.owner.rideId, "ride-A")
        XCTAssertFalse(fx.owner.canPublishSystemGuidance)
        XCTAssertEqual(fx.clears, 1)
    }

    @MainActor
    func testStopCancelsBusyCheckEvenWhenNextRideReusesTheId() async throws {
        let fx = Fixture()
        let waiting = expectation(description: "off-main verification began")
        let actor = try HeldActor(waiting: waiting)
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified(check: { actor.check($0) })))
        let entered = expectation(description: "cache held")
        actor.hold(changingEpoch: true, entered: entered)
        defer { actor.release.signal() }
        await fulfillment(of: [entered], timeout: 2)
        fx.owner.refresh()
        await fulfillment(of: [waiting], timeout: 2)
        let old = try XCTUnwrap(fx.owner.pendingCheck)
        fx.owner.stop()
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: fx.verified()))
        actor.release.signal()
        await old.value
        fx.fix()
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "stop:ride-A", "start:ride-A", "fix:ride-A"])
    }

    @MainActor
    func testBusyActorDoesNotPublishLateSolveAfterReplacementOrCancellation() async throws {
        for cancel in [false, true] {
            let fx = Fixture()
            let actor = try HeldActor()
            let entered = expectation(description: "checked result awaiting publication")
            let release = DispatchSemaphore(value: 0)
            let proof = fx.verified(check: { actor.check($0) }) { _, _ in
                entered.fulfill()
                guard release.wait(timeout: .now() + 5) == .success else { return nil }
                return NativeRouteResult(points: [], distanceMeters: 123)
            }
            let work = Task.detached { proof.reroute([], false) }
            await fulfillment(of: [entered], timeout: 2)
            if cancel {
                work.cancel()
            } else {
                let changed = expectation(description: "new epoch mounted")
                actor.hold(changingEpoch: true, entered: changed)
                await fulfillment(of: [changed], timeout: 2)
                actor.release.signal()
            }
            release.signal()
            let late = await work.value
            XCTAssertNil(late)
        }
    }

    @MainActor
    func testBusyActorResumeWaitsForProofAndUnchangedSolveSucceeds() async throws {
        let fx = Fixture()
        let actor = try HeldActor()
        let proof = fx.verified(check: { actor.check($0) }) { _, _ in
            NativeRouteResult(points: [], distanceMeters: 123)
        }
        XCTAssertTrue(fx.owner.start(rideId: "ride-A", verified: proof))
        fx.owner.update(recording: false)
        let entered = expectation(description: "actor held until resume")
        actor.hold(entered: entered)
        defer { actor.release.signal() }
        await fulfillment(of: [entered], timeout: 2)
        fx.owner.update(recording: true)
        let pending = try XCTUnwrap(fx.owner.pendingCheck)
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "pause:ride-A"])
        actor.release.signal()
        await pending.value
        XCTAssertEqual(fx.driver.events, ["start:ride-A", "pause:ride-A", "resume:ride-A", "refresh"])
        let result = await Task.detached { proof.reroute([], false) }.value
        XCTAssertEqual(result?.distanceMeters, 123)
    }

    private final class HeldActor: @unchecked Sendable {
        private let cache = RoutingActorCache<Int>()
        private let key: RoutingActorCacheKey
        private let directory: URL
        let release = DispatchSemaphore(value: 0)
        private let waiting: XCTestExpectation?

        init(waiting: XCTestExpectation? = nil) throws {
            self.waiting = waiting
            directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try Data([1]).write(to: directory.appendingPathComponent("routing.tar"))
            key = try RoutingActorCacheKey.make(packDirectory: directory, graphEpochId: "fixture")
            _ = try cache.withActor(key: key, open: { 7 }, close: { _ in }, body: { $0 })
        }

        deinit { try? FileManager.default.removeItem(at: directory) }

        func check(_ wait: Bool) -> IndexedRouteState {
            if wait {
                XCTAssertFalse(Thread.isMainThread)
                waiting?.fulfill()
            }
            return cache.checkCurrentActor(key: key, revision: 1, waitForActor: wait) { $0 == 7 }
        }

        func hold(changingEpoch: Bool = false, entered: XCTestExpectation) {
            DispatchQueue.global().async { [self] in
                do {
                    let next = try RoutingActorCacheKey.make(
                        packDirectory: directory, graphEpochId: changingEpoch ? "replacement" : "fixture"
                    )
                    try cache.withActorRevision(key: next, open: { 7 }, close: { _ in }) { _, _ in
                        entered.fulfill()
                        XCTAssertEqual(release.wait(timeout: .now() + 5), .success)
                    }
                } catch { XCTFail("Unable to hold fixture actor: \(error)") }
            }
        }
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
            road: "BIKE_PATHS_QUIET", flat: false, check: { _ in .current }, solve: { _, _ in nil }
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

        func verified(
            check: (@Sendable (Bool) -> IndexedRouteState)? = nil,
            solve: @escaping @Sendable ([RedactedGeoPoint], Bool) -> NativeRouteResult? = { _, _ in nil }
        ) -> IosVerifiedGuidanceRoute {
            IosVerifiedGuidanceRoute(
                routeId: "synthetic", path: NativeRouteResult(points: []), waypoints: [], revision: 1,
                archive: "fixture", epoch: "fixture", actorGeneration: 1, profile: "CITY", road: "BIKE_PATHS_QUIET",
                flat: false,
                check: check ?? { [authority] _ in authority.current ? .current : .changed }, solve: solve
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
        var silences = 0
        var didFix: (() -> Void)?
        var didRefresh: (() -> Void)?
        var didRevoke: (() -> Void)?
        func start(rideId: String, verified: IosVerifiedGuidanceRoute) -> Bool { events.append("start:\(rideId)"); return true }
        func pause(rideId: String) { events.append("pause:\(rideId)") }
        func resume(rideId: String) { events.append("resume:\(rideId)") }
        func revoke(rideId: String) { events.append("revoke:\(rideId)"); didRevoke?() }
        func stop(rideId: String) { events.append("stop:\(rideId)") }
        func fix(rideId: String, point: RedactedGeoPoint, sampleMs: Int64, accuracy: Double, speed: Double) {
            events.append("fix:\(rideId)")
            didFix?()
        }
        func refresh() { events.append("refresh"); didRefresh?() }
        func silence() { silences += 1 }
    }
}
