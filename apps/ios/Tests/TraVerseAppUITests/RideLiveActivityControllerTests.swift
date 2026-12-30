import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
import TraVerseLiveActivityContract
import XCTest
@testable import TraVerseAppUI

private final class MockRideLiveActivityClient: RideLiveActivityClientPort, @unchecked Sendable {
    struct StartCall: Equatable {
        let id: String
        let state: RideLiveActivityState
        let staleDate: Date
    }

    struct UpdateCall: Equatable {
        let id: String
        let state: RideLiveActivityState
        let staleDate: Date
    }

    struct EndCall: Equatable {
        let id: String
        let finalState: RideLiveActivityState?
        let dismissal: RideLiveActivityDismissalMode
    }

    private let lock = NSLock()
    private var enabled: Bool
    private var nextIdNumber = 1
    private var activeIds: [String]
    private(set) var starts: [StartCall] = []
    private(set) var updates: [UpdateCall] = []
    private(set) var ends: [EndCall] = []

    init(enabled: Bool = true, preExistingIds: [String] = []) {
        self.enabled = enabled
        self.activeIds = preExistingIds
    }

    var areActivitiesEnabled: Bool {
        lock.withLock { enabled }
    }

    func activeActivityIds() -> [String] {
        lock.withLock { activeIds }
    }

    func startActivity(
        initialState: RideLiveActivityState,
        staleDate: Date
    ) throws -> String {
        lock.withLock {
            let id = "live-activity-\(nextIdNumber)"
            nextIdNumber += 1
            activeIds.append(id)
            starts.append(StartCall(id: id, state: initialState, staleDate: staleDate))
            return id
        }
    }

    func updateActivity(
        id: String,
        state: RideLiveActivityState,
        staleDate: Date
    ) async {
        lock.withLock {
            updates.append(UpdateCall(id: id, state: state, staleDate: staleDate))
        }
    }

    func endActivity(
        id: String,
        finalState: RideLiveActivityState?,
        dismissal: RideLiveActivityDismissalMode
    ) async {
        lock.withLock {
            activeIds.removeAll { $0 == id }
            ends.append(EndCall(id: id, finalState: finalState, dismissal: dismissal))
        }
    }

    func snapshotStarts() -> [StartCall] { lock.withLock { starts } }
    func snapshotUpdates() -> [UpdateCall] { lock.withLock { updates } }
    func snapshotEnds() -> [EndCall] { lock.withLock { ends } }
}

private final class MutableClock: @unchecked Sendable {
    private let lock = NSLock()
    private var currentMs: Int64

    init(initialMs: Int64) {
        self.currentMs = initialMs
    }

    var nowMs: Int64 {
        get { lock.withLock { currentMs } }
        set { lock.withLock { currentMs = newValue } }
    }

    func advance(byMs delta: Int64) {
        lock.withLock { currentMs += delta }
    }
}

final class RideLiveActivityControllerTests: XCTestCase {
    @MainActor
    func testLifecycleStartUpdatePauseResumeEndThroughStore() async {
        let client = MockRideLiveActivityClient(enabled: true)
        let clock = MutableClock(initialMs: 1_750_000_000_000)
        let controller = IosRideLiveActivityController(
            client: client,
            clockEpochMs: { clock.nowMs },
            staleIntervalSeconds: 60.0,
            summaryDismissalSeconds: 4.0
        )

        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        store.voiceClockEpochMs = { clock.nowMs }
        store.attachLiveActivityController(controller)

        // Start ride -> starts Live Activity immediately
        store.startQuestRide(questTitle: "Улица Тверская 12 · Пробный круг")
        await controller.flushPendingOperations()

        let starts = client.snapshotStarts()
        XCTAssertEqual(starts.count, 1)
        XCTAssertEqual(starts[0].state.phase, .recording)
        XCTAssertEqual(starts[0].state.newHexCount, 0)
        XCTAssertEqual(starts[0].state.distanceKmText, "0.0")
        XCTAssertEqual(starts[0].state.maneuverInstructionText, "Запись заезда")
        XCTAssertFalse(starts[0].state.maneuverInstructionText.contains("Тверская"))
        XCTAssertEqual(starts[0].staleDate.timeIntervalSince1970, Double(clock.nowMs) / 1_000.0 + 60.0, accuracy: 0.01)

        // Advance 1s with new hex -> instant push despite <5s interval
        clock.advance(byMs: 1_000)
        store.handleLiveWalFixRecorded(distanceMeters: 180.0, elapsedMs: 30_000, newHexCount: 2)
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 1)
        XCTAssertEqual(client.snapshotUpdates()[0].state.newHexCount, 2)
        XCTAssertEqual(client.snapshotUpdates()[0].state.distanceKmText, "0.2")

        // Pause within 500ms -> instant push with PAUSED phase & static timer
        clock.advance(byMs: 500)
        store.toggleRidePause()
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 2)
        XCTAssertEqual(client.snapshotUpdates()[1].state.phase, .paused)
        XCTAssertEqual(client.snapshotUpdates()[1].state.maneuverInstructionText, "Пауза")
        XCTAssertEqual(client.snapshotUpdates()[1].state.elapsedStaticText, "00:30")

        // Resume within 500ms -> instant push back to RECORDING
        clock.advance(byMs: 500)
        store.toggleRidePause()
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 3)
        XCTAssertEqual(client.snapshotUpdates()[2].state.phase, .recording)

        // Finish -> ends Live Activity with summary flash (.after(4.0))
        clock.advance(byMs: 500)
        store.finishActiveRide()
        await controller.flushPendingOperations()

        let ends = client.snapshotEnds()
        XCTAssertEqual(ends.count, 1)
        XCTAssertEqual(ends[0].id, starts[0].id)
        XCTAssertEqual(ends[0].dismissal, .after(4.0))
        XCTAssertEqual(ends[0].finalState?.phase, .finalizing)
        XCTAssertNil(controller.activeActivityId)
    }

    @MainActor
    func testCruiseThrottlingVsInstantPushOnPhaseHexManeuverAndDistance() async {
        let client = MockRideLiveActivityClient(enabled: true)
        let clock = MutableClock(initialMs: 1_750_000_000_000)
        let controller = IosRideLiveActivityController(
            client: client,
            clockEpochMs: { clock.nowMs }
        )

        let session = controller.begin()

        // Initial start
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 0,
            distanceMeters: 0.0,
            speedKmh: 24.0,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotStarts().count, 1)

        // +1s, +15m, same hex/phase/maneuver -> throttled (0 updates)
        clock.advance(byMs: 1_000)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 1_000,
            distanceMeters: 15.0,
            speedKmh: 25.0,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 0)

        // +1.5s total, +60m (<2s distance throttle) -> still throttled!
        clock.advance(byMs: 500)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 1_500,
            distanceMeters: 60.0,
            speedKmh: 25.5,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 0)

        // +2.0s total, +60m (>=50m && >=2s) -> pushes!
        clock.advance(byMs: 500)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 2_000,
            distanceMeters: 60.0,
            speedKmh: 25.5,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 1)

        // +4.9s since last push, +20m -> throttled
        clock.advance(byMs: 4_900)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 6_900,
            distanceMeters: 80.0,
            speedKmh: 26.0,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 1)

        // +5.0s since last push -> cruise push!
        clock.advance(byMs: 100)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 7_000,
            distanceMeters: 85.0,
            speedKmh: 26.0,
            newHexCount: 0
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 2)

        // +200ms with new hex unlocked -> instant push!
        clock.advance(byMs: 200)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 7_200,
            distanceMeters: 90.0,
            speedKmh: 26.0,
            newHexCount: 1
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 3)
        XCTAssertEqual(client.snapshotUpdates()[2].state.newHexCount, 1)

        // +200ms with maneuver change -> instant push!
        clock.advance(byMs: 200)
        let sharpLeft = VerifiedRideActivityGuidance(generation: 1, policy: 1, symbol: .sharpLeft, meters: 145)
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 7_400,
            distanceMeters: 95.0,
            speedKmh: 26.0,
            newHexCount: 1,
            guidance: sharpLeft
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 4)
        XCTAssertEqual(client.snapshotUpdates()[3].state.maneuverSymbol, .sharpLeft)
        XCTAssertEqual(client.snapshotUpdates()[3].state.maneuverDistanceText, "150 м")
        XCTAssertEqual(client.snapshotUpdates()[3].state.maneuverInstructionText, "Резко налево")

        // +200ms with phase change to PAUSED -> instant push!
        clock.advance(byMs: 200)
        controller.startOrUpdate(
            session: session,
            phase: .paused,
            elapsedActiveMs: 7_600,
            distanceMeters: 95.0,
            speedKmh: 0.0,
            newHexCount: 1,
            guidance: sharpLeft
        )
        await controller.flushPendingOperations()
        XCTAssertEqual(client.snapshotUpdates().count, 5)
        XCTAssertEqual(client.snapshotUpdates()[4].state.phase, .paused)
    }

    @MainActor
    func testOrphanReconciliationOnColdLaunchAndImmediateRestartSafety() async {
        let client = MockRideLiveActivityClient(
            enabled: true,
            preExistingIds: ["orphan-1", "orphan-2"]
        )
        let clock = MutableClock(initialMs: 1_750_000_000_000)
        let controller = IosRideLiveActivityController(
            client: client,
            clockEpochMs: { clock.nowMs }
        )

        // Cold launch with no active ride dismisses orphaned Live Activities immediately.
        controller.reconcileOnLaunch(isRideActive: false)

        let session = controller.begin()

        // Immediately starting a new ride must NOT have its fresh activity killed by orphan cleanup!
        controller.startOrUpdate(
            session: session,
            phase: .recording,
            elapsedActiveMs: 0,
            distanceMeters: 0.0,
            speedKmh: 0.0,
            newHexCount: 0
        )
        await controller.flushPendingOperations()

        let endedIds = client.snapshotEnds().map(\.id)
        XCTAssertEqual(endedIds, ["orphan-1", "orphan-2"])
        XCTAssertTrue(client.snapshotEnds().allSatisfy { $0.dismissal == .immediate })
        XCTAssertEqual(controller.activeActivityId, "live-activity-1")
        XCTAssertEqual(client.activeActivityIds(), ["live-activity-1"])

        // Cold launch while ride is active preserves existing activity.
        let resumedController = IosRideLiveActivityController(
            client: client,
            clockEpochMs: { clock.nowMs }
        )
        resumedController.reconcileOnLaunch(isRideActive: true)
        await resumedController.flushPendingOperations()
        XCTAssertEqual(resumedController.activeActivityId, "live-activity-1")
        XCTAssertEqual(client.snapshotEnds().count, 2)
    }

    @MainActor
    func testDiscardedEmptyRideEndsLiveActivityImmediately() async {
        let client = MockRideLiveActivityClient(enabled: true)
        let controller = IosRideLiveActivityController(client: client)
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        store.attachLiveActivityController(controller)

        store.startQuestRide()
        store.notifyRideDiscardedEmpty()
        await controller.flushPendingOperations()

        let ends = client.snapshotEnds()
        XCTAssertEqual(ends.count, 1)
        XCTAssertEqual(ends[0].dismissal, .immediate)
        XCTAssertNil(ends[0].finalState)
        XCTAssertNil(controller.activeActivityId)
    }

    @MainActor
    func testDeepLinkRoutingToRideHudAndIdleSafety() async {
        let client = MockRideLiveActivityClient(enabled: true, preExistingIds: ["orphan-deep-link"])
        let controller = IosRideLiveActivityController(client: client)
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        store.attachLiveActivityController(controller)

        // Unrelated URLs are ignored
        XCTAssertFalse(store.handleDeepLinkURL(URL(string: "https://traverse-bike.pages.dev/privacy")!))
        XCTAssertFalse(store.handleDeepLinkURL(URL(string: "traverse://settings/privacy")!))
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)

        // Deep link while idle reconciles orphaned activity and stays on Atlas (never opens idle HUD)
        XCTAssertTrue(store.handleDeepLinkURL(RideLiveActivityState.deepLinkURL))
        await controller.flushPendingOperations()
        XCTAssertEqual(store.currentRoute, .mapHomeDefault)
        XCTAssertEqual(client.snapshotEnds().map(\.id), ["orphan-deep-link"])

        // Deep link while recording navigates back to active Ride HUD from another screen
        store.startQuestRide()
        store.navigate(to: .settingsHub)
        XCTAssertEqual(store.currentRoute, .settingsHub)

        XCTAssertTrue(store.handleDeepLinkURL(URL(string: "traverse://ride/hud")!))
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)

        // When GPS signal is lost, deep link opens tunnel HUD
        store.activeRide.isGpsSignalLost = true
        store.navigate(to: .mapHomeDefault)
        XCTAssertTrue(store.handleDeepLinkURL(URL(string: "traverse://ride/hud/")!))
        XCTAssertEqual(store.currentRoute, .rideHudGpsLostTunnel)

        // When dark theme is preferred and GPS is ok, deep link opens Night HUD
        store.activeRide.isGpsSignalLost = false
        store.setThemePreference(.dark)
        store.navigate(to: .settingsHub)
        XCTAssertTrue(store.handleDeepLinkURL(RideLiveActivityState.deepLinkURL))
        XCTAssertEqual(store.currentRoute, .rideHudActiveNight)
    }

    func testRedactedPrivacyCanaryAndZeroPiiSchema() throws {
        let state = RideLiveActivityTelemetryFormatter.makeState(
            phase: .recording,
            elapsedActiveMs: 3_725_000,
            nowEpochMs: 1_750_000_000_000,
            distanceMeters: 18_420.0,
            speedKmh: 26.5,
            newHexCount: 24,
            maneuverSymbol: .turnRight,
            distanceToNextManeuverMeters: 140.0
        )

        XCTAssertEqual(state.description, "RideLiveActivityState(<redacted>)")
        XCTAssertEqual(state.debugDescription, "RideLiveActivityState(<redacted>)")
        XCTAssertEqual(String(describing: state), "RideLiveActivityState(<redacted>)")
        XCTAssertEqual(String(reflecting: state), "RideLiveActivityState(<redacted>)")
        XCTAssertFalse(String(describing: state).contains("18.4"))
        XCTAssertFalse(String(describing: state).contains("26.5"))
        XCTAssertFalse(String(describing: state).contains("24"))
        XCTAssertFalse(String(describing: state).contains("Направо"))

        XCTAssertEqual(state.elapsedStaticText, "1:02:05")
        XCTAssertEqual(state.distanceKmText, "18.4")
        XCTAssertEqual(state.speedKmhText, "26.5")
        XCTAssertEqual(state.maneuverDistanceText, "140 м")
        XCTAssertEqual(state.maneuverInstructionText, "Направо")

        let encoded = try JSONEncoder().encode(state)
        let decoded = try JSONDecoder().decode(RideLiveActivityState.self, from: encoded)
        XCTAssertEqual(decoded, state)

        let jsonObject = try XCTUnwrap(JSONSerialization.jsonObject(with: encoded) as? [String: Any])
        XCTAssertEqual(Set(jsonObject.keys), [
            "phase", "elapsedActiveMs", "chronometerBaseDate", "newHexCount", "maneuverSymbol",
            "distanceTenthsKm", "speedTenthsKmh", "roundedManeuverMeters",
        ])
        #if canImport(ActivityKit) && os(iOS)
        let attributes = try JSONEncoder().encode(RideLiveActivityAttributes())
        XCTAssertEqual(try JSONSerialization.jsonObject(with: attributes) as? [String: String], [:])
        #endif
        let lowerKeys = Set(jsonObject.keys.map { $0.lowercased() })
        for forbidden in ["lat", "lon", "latitude", "longitude", "h3", "cell", "street", "road", "health", "hk"] {
            XCTAssertFalse(
                lowerKeys.contains(where: { $0.contains(forbidden) }),
                "Forbidden PII key matching '\(forbidden)' found in RideLiveActivityState JSON: \(lowerKeys)"
            )
        }
    }

    func testLeadingBadgeWcagContrastOnViceDark() throws {
        let theme = TvTheme.viceDark
        let colors = theme.rawColors

        func relativeLuminance(_ c: TvColorRGBA) -> Double {
            func linearize(_ channel: Double) -> Double {
                channel <= 0.03928 ? (channel / 12.92) : pow((channel + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * linearize(c.red) + 0.7152 * linearize(c.green) + 0.0722 * linearize(c.blue)
        }

        func contrastRatio(_ a: TvColorRGBA, _ b: TvColorRGBA) -> Double {
            let l1 = max(relativeLuminance(a), relativeLuminance(b))
            let l2 = min(relativeLuminance(a), relativeLuminance(b))
            return (l1 + 0.05) / (l2 + 0.05)
        }

        // RideLiveActivityLeadingBadge uses surfaceHudCard (#141A26 on viceDark) as pill background,
        // inkPrimary for headline, and accentAmber (maneuver / paused) or accentRecordGreen (free ride) for icon.
        let headlineContrast = contrastRatio(colors.inkPrimary, colors.surfaceHudCard)
        let maneuverAndPausedIconContrast = contrastRatio(colors.accentAmber, colors.surfaceHudCard)
        let freeRideIconContrast = contrastRatio(colors.accentRecordGreen, colors.surfaceHudCard)
        let hexMetricContrast = contrastRatio(colors.hudMetricAccent, colors.surfaceHudCard)

        XCTAssertGreaterThanOrEqual(headlineContrast, 12.0, "Leading badge headline contrast must be >= 12:1 (got \(headlineContrast))")
        XCTAssertGreaterThanOrEqual(maneuverAndPausedIconContrast, 7.0, "Leading badge maneuver/pause icon contrast must be >= 7:1 (got \(maneuverAndPausedIconContrast))")
        XCTAssertGreaterThanOrEqual(freeRideIconContrast, 7.0, "Leading badge free-ride icon contrast must be >= 7:1 (got \(freeRideIconContrast))")
        XCTAssertGreaterThanOrEqual(hexMetricContrast, 7.0, "Metric triad hex accent contrast must be >= 7:1 (got \(hexMetricContrast))")

        // Guard against regressing widget theme back to atlasDark (where hudManeuverBg is bright amber).
        let widgetPath = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Sources/TraVerseLiveActivityWidget/TraVerseRideLiveActivityWidget.swift")
        let widgetSource = try String(contentsOf: widgetPath, encoding: .utf8)
        XCTAssertTrue(widgetSource.contains("TvTheme.viceDark"), "TraVerseRideLiveActivityWidget must use TvTheme.viceDark for high-contrast badge readability")
        XCTAssertFalse(widgetSource.contains("TvTheme.atlasDark"), "TraVerseRideLiveActivityWidget must not use TvTheme.atlasDark (amber-on-amber collision)")
    }

    @MainActor
    func testBusyAtDeliveryStripsQueuedTurnButPreservesRideTelemetry() async {
        let client = MockRideLiveActivityClient()
        let controller = IosRideLiveActivityController(client: client)
        let session = controller.begin()
        let turn = VerifiedRideActivityGuidance(generation: 1, policy: 1, symbol: .turnRight, meters: 120)
        controller.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_000,
                                 distanceMeters: 80, speedKmh: 14, newHexCount: 2)
        controller.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_500,
                                 distanceMeters: 90, speedKmh: 14, newHexCount: 3, guidance: turn)
        controller.canDeliverGuidance = { false }
        await controller.flushPendingOperations()
        let sent = client.snapshotUpdates()
        XCTAssertEqual(sent.map(\.state.maneuverSymbol), [.freeRide])
        XCTAssertEqual(sent.first?.state.maneuverDistanceText, "")
        XCTAssertEqual(sent.first?.state.phase, .recording)
        XCTAssertEqual(sent.first?.state.newHexCount, 3)
    }

    @MainActor
    func testRevocationSkipsQueuedManeuverAndKeepsRideMetrics() async {
        let client = MockRideLiveActivityClient()
        let controller = IosRideLiveActivityController(client: client)
        let session = controller.begin()
        let turn = VerifiedRideActivityGuidance(generation: 1, policy: 1, symbol: .turnRight, meters: 123)
        controller.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_000,
                                 distanceMeters: 80, speedKmh: 14, newHexCount: 2)
        controller.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_500,
                                 distanceMeters: 80, speedKmh: 14, newHexCount: 2, guidance: turn)
        controller.startOrUpdate(session: session, phase: .recording, elapsedActiveMs: 1_501,
                                 distanceMeters: 80, speedKmh: 14, newHexCount: 2)
        await controller.flushPendingOperations()

        let updates = client.snapshotUpdates()
        XCTAssertEqual(updates.map(\.state.maneuverSymbol), [.freeRide])
        XCTAssertEqual(updates.first?.state.maneuverDistanceText, "")
        XCTAssertEqual(updates.first?.state.newHexCount, 2)
        XCTAssertEqual(updates.first?.state.phase, .recording)
    }

    @MainActor
    func testLateUpdateCannotReopenAnEndedActivityOrReplaceANewerRide() async {
        let client = MockRideLiveActivityClient()
        let controller = IosRideLiveActivityController(client: client)
        let first = controller.begin()
        let oldTurn = VerifiedRideActivityGuidance(generation: 1, policy: 1, symbol: .turnLeft, meters: 110)
        controller.startOrUpdate(session: first, phase: .recording, elapsedActiveMs: 1,
                                 distanceMeters: 0, speedKmh: 0, newHexCount: 0, guidance: oldTurn)
        controller.end()
        controller.startOrUpdate(session: first, phase: .recording, elapsedActiveMs: 1_000,
                                 distanceMeters: 200, speedKmh: 0, newHexCount: 0, guidance: oldTurn)
        let second = controller.begin()
        controller.startOrUpdate(session: second, phase: .recording, elapsedActiveMs: 0,
                                 distanceMeters: 0, speedKmh: 0, newHexCount: 0)
        controller.startOrUpdate(session: first, phase: .recording, elapsedActiveMs: 3_000,
                                 distanceMeters: 300, speedKmh: 0, newHexCount: 0, guidance: oldTurn)
        await controller.flushPendingOperations()

        XCTAssertEqual(client.snapshotStarts().map(\.state.maneuverSymbol), [.turnLeft, .freeRide])
        XCTAssertEqual(client.snapshotEnds().count, 1)
        XCTAssertTrue(client.snapshotUpdates().isEmpty)
    }

    @MainActor
    func testDisabledActivityDoesNotBlockRecordingOrPause() async {
        let client = MockRideLiveActivityClient(enabled: false)
        let controller = IosRideLiveActivityController(client: client)
        let store = TraVerseUiStore(initialRoute: .mapHomeDefault, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        store.attachLiveActivityController(controller)
        store.startQuestRide()
        XCTAssertEqual(store.activeRide.phase, .recording)
        store.toggleRidePause()
        XCTAssertEqual(store.activeRide.phase, .paused)
        await controller.flushPendingOperations()
        XCTAssertTrue(client.snapshotStarts().isEmpty)
        XCTAssertTrue(client.snapshotUpdates().isEmpty)
    }

    func testLegacyFreeTextIsDiscardedOnDecode() throws {
        let data = Data(#"{"phase":"RECORDING","elapsedActiveMs":1000,"chronometerBaseDate":0,"newHexCount":2,"distanceKmText":"1.2","speedKmhText":"PRIVATE STREET","maneuverSymbol":"TURN_RIGHT","maneuverDistanceText":"47.19,-70.11","maneuverInstructionText":"PRIVATE PLACE"}"#.utf8)
        let state = try JSONDecoder().decode(RideLiveActivityState.self, from: data)
        XCTAssertEqual(state.distanceKmText, "1.2")
        XCTAssertEqual(state.speedKmhText, "0.0")
        XCTAssertEqual(state.maneuverSymbol, .freeRide)
        XCTAssertEqual(state.maneuverDistanceText, "")
        let serialized = String(decoding: try JSONEncoder().encode(state), as: UTF8.self)
        XCTAssertFalse(serialized.contains("PRIVATE"))
        XCTAssertFalse(serialized.contains("47.19"))
    }

    @MainActor
    func testColdStartDeepLinkBufferQueuesBeforeStoreReadyAndFlushesOnBootstrap() {
        let buffer = ColdStartDeepLinkBuffer()
        XCTAssertNil(buffer.pendingDeepLinkURL)

        // Incoming widgetURL before bootstrap completes (store == nil) is buffered, not dropped.
        buffer.receive(RideLiveActivityState.deepLinkURL, store: nil)
        XCTAssertEqual(buffer.pendingDeepLinkURL, RideLiveActivityState.deepLinkURL)

        // Once store is ready with an active ride, flushing routes directly to active Ride HUD and clears buffer.
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty
        )
        store.startQuestRide()
        store.navigate(to: .settingsHub)
        XCTAssertEqual(store.currentRoute, .settingsHub)

        let handled = buffer.flushIfNeeded(into: store)
        XCTAssertTrue(handled)
        XCTAssertNil(buffer.pendingDeepLinkURL)
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)

        // Subsequent flush is a no-op.
        XCTAssertFalse(buffer.flushIfNeeded(into: store))

        // Once store is ready, receiving a URL dispatches immediately without buffering.
        store.navigate(to: .settingsHub)
        buffer.receive(RideLiveActivityState.deepLinkURL, store: store)
        XCTAssertNil(buffer.pendingDeepLinkURL)
        XCTAssertEqual(store.currentRoute, .rideHudActiveSunlight)
    }
}
