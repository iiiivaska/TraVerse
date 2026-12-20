import Foundation
import TraVerseAppCore
import TraVerseDesignSystem
@testable import TraVerseAppUI
import XCTest

final class OfflineVoiceGuidanceTests: XCTestCase {
    private let baseLat = 55.7558
    private let baseLon = 37.6173

    private func offsetCoord(northMeters: Double, eastMeters: Double) -> RedactedGeoPoint {
        let dLat = northMeters / 111_320.0
        let dLon = eastMeters / (111_320.0 * cos(baseLat * .pi / 180.0))
        return RedactedGeoPoint(latDeg: baseLat + dLat, lonDeg: baseLon + dLon)
    }

    private final class FakeAudioDuckingSession: AudioDuckingSessionControlling, @unchecked Sendable {
        private let lock = NSLock()
        private let logEvent: (String) -> Void
        var grantActivation = true
        private(set) var activateCount = 0
        private(set) var deactivateCount = 0
        private(set) var isActive = false

        init(logEvent: @escaping (String) -> Void) {
            self.logEvent = logEvent
        }

        func activateForVoiceDucking() -> Bool {
            lock.withLock {
                activateCount += 1
                logEvent("audio:activate")
                guard grantActivation else { return false }
                isActive = true
                return true
            }
        }

        func deactivateAndNotifyOthers() {
            lock.withLock {
                deactivateCount += 1
                isActive = false
                logEvent("audio:deactivate")
            }
        }
    }

    private final class FakeOfflineVoiceSpeaker: OfflineVoiceSpeaking, @unchecked Sendable {
        private let lock = NSLock()
        private let logEvent: (String) -> Void
        private weak var _delegate: (any OfflineVoiceSpeakingDelegate)?
        var speakResult = true
        private(set) var requests: [OfflineSpeechRequest] = []
        private var activeIds: [UInt64] = []
        private(set) var stopCount = 0

        var delegate: (any OfflineVoiceSpeakingDelegate)? {
            get { lock.withLock { _delegate } }
            set { lock.withLock { _delegate = newValue } }
        }

        init(logEvent: @escaping (String) -> Void) {
            self.logEvent = logEvent
        }

        func speak(_ request: OfflineSpeechRequest) -> Bool {
            let cancelledIds: [UInt64] = lock.withLock {
                if request.interruptCurrent {
                    let prev = activeIds
                    activeIds.removeAll()
                    return prev
                }
                return []
            }
            for oldId in cancelledIds {
                logEvent("tts:didCancel:\(oldId)")
                delegate?.offlineVoiceSpeaker(didCancelUtteranceId: oldId)
            }
            lock.withLock {
                logEvent("tts:speak:\(request.id)")
                requests.append(request)
                if speakResult {
                    activeIds.append(request.id)
                }
            }
            return speakResult
        }

        func finish(id: UInt64) {
            lock.withLock {
                activeIds.removeAll { $0 == id }
                logEvent("tts:didFinish:\(id)")
            }
            delegate?.offlineVoiceSpeaker(didFinishUtteranceId: id)
        }

        func cancel(id: UInt64) {
            lock.withLock {
                activeIds.removeAll { $0 == id }
                logEvent("tts:didCancel:\(id)")
            }
            delegate?.offlineVoiceSpeaker(didCancelUtteranceId: id)
        }

        func stopImmediately() {
            let cancelledIds: [UInt64] = lock.withLock {
                stopCount += 1
                logEvent("tts:stop")
                let prev = activeIds
                activeIds.removeAll()
                return prev
            }
            for oldId in cancelledIds {
                delegate?.offlineVoiceSpeaker(didCancelUtteranceId: oldId)
            }
        }
    }

    func testTransientAudioDuckingActivatesBeforeSpeakDeactivatesOnFinishAndCancelAndSurvivesInterrupt() {
        var events: [String] = []
        let eventLock = NSLock()
        let log: (String) -> Void = { entry in
            eventLock.withLock { events.append(entry) }
        }
        let session = FakeAudioDuckingSession(logEvent: log)
        let speaker = FakeOfflineVoiceSpeaker(logEvent: log)
        let announcer = IosOfflineVoiceAnnouncer(speaker: speaker, audioSession: session)

        // 1. Audio session activates strictly right before speaker.speak(...)
        announcer.speak(RideVoiceUtterance(text: "Через 150 метров поверните налево", interruptCurrent: false), locale: .ru)
        XCTAssertEqual(speaker.requests.count, 1)
        let first = speaker.requests[0]
        XCTAssertEqual(first.languageCode, "ru-RU")
        XCTAssertFalse(first.interruptCurrent)
        XCTAssertEqual(events, ["audio:activate", "tts:speak:\(first.id)"])
        XCTAssertTrue(session.isActive)

        // 2. Interrupting utterance cancels old phrase synchronously — audio session MUST stay active (no deadlock, no premature deactivation).
        announcer.speak(RideVoiceUtterance(text: "Поверните налево", interruptCurrent: true), locale: .ru)
        XCTAssertEqual(speaker.requests.count, 2)
        let second = speaker.requests[1]
        XCTAssertTrue(second.interruptCurrent)
        XCTAssertTrue(session.isActive, "Audio ducking session must stay active for replacement utterance")
        XCTAssertEqual(session.deactivateCount, 0)

        // 3. Finishing replacement utterance immediately deactivates session with notifyOthersOnDeactivation.
        speaker.finish(id: second.id)
        XCTAssertFalse(session.isActive)
        XCTAssertEqual(session.deactivateCount, 1)

        // 4. External cancel also deactivates session immediately.
        announcer.speak(RideVoiceUtterance(text: "Ride paused.", interruptCurrent: false), locale: .en)
        let third = speaker.requests[2]
        XCTAssertEqual(third.languageCode, "en-US")
        XCTAssertTrue(session.isActive)
        speaker.cancel(id: third.id)
        XCTAssertFalse(session.isActive)
        XCTAssertEqual(session.deactivateCount, 2)

        // 5. Failed activation suppresses speech cleanly without leaking session state.
        session.grantActivation = false
        announcer.speak(RideVoiceUtterance(text: "Turn right now", interruptCurrent: true), locale: .en)
        XCTAssertEqual(speaker.requests.count, 3)
        XCTAssertFalse(session.isActive)
    }

    @MainActor
    func testLiveHudBannerAndVoiceGuidanceEndToEndAcrossClosedLoopAndMilestones() {
        var events: [String] = []
        let session = FakeAudioDuckingSession { events.append($0) }
        let speaker = FakeOfflineVoiceSpeaker { events.append($0) }
        let announcer = IosOfflineVoiceAnnouncer(speaker: speaker, audioSession: session)

        let suiteName = "traverse.tests.voice.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        var nowMs: Int64 = 1_000
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            userDefaults: defaults,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            voiceAnnouncer: announcer,
            voiceLocaleProvider: { .ru }
        )
        store.voiceClockEpochMs = { nowMs }

        let loopRoute = [
            offsetCoord(northMeters: 0, eastMeters: 0),
            offsetCoord(northMeters: 500, eastMeters: 0),
            offsetCoord(northMeters: 500, eastMeters: 500),
            offsetCoord(northMeters: 0, eastMeters: 500),
            offsetCoord(northMeters: 0, eastMeters: 0),
        ]
        store.setActiveQuestRoute(loopRoute, totalDistanceMeters: 2_000.0)
        store.startQuestRide(questTitle: "Петля парка · Москва")

        XCTAssertEqual(speaker.requests.last?.text, "Поездка начата. Хорошей дороги.")
        speaker.finish(id: speaker.requests.last!.id)
        XCTAssertFalse(session.isActive)

        // Start GPS jitter near closing leg must NOT trigger ARRIVE_GOAL at start.
        nowMs += 2_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 2.0,
            elapsedMs: 2_000,
            newHexCount: 0,
            currentLocation: offsetCoord(northMeters: -1, eastMeters: 2)
        )
        XCTAssertEqual(speaker.requests.count, 1)
        XCTAssertEqual(store.activeRide.maneuverIcon, .turnRight)
        XCTAssertTrue(store.activeRide.maneuverInstructionText?.contains("НАПРАВО") == true)

        // 150 m before first right turn (at 350 m N) -> pre-turn cue fires once.
        nowMs += 5_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 350.0,
            elapsedMs: 7_000,
            newHexCount: 3,
            currentLocation: offsetCoord(northMeters: 350, eastMeters: 0)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Через 150 метров поверните направо")
        XCTAssertEqual(speaker.requests.last?.interruptCurrent, false)

        // <= 35 m before first right turn (at 475 m N) -> turn-now cue interrupts active speech.
        nowMs += 5_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 475.0,
            elapsedMs: 12_000,
            newHexCount: 9,
            currentLocation: offsetCoord(northMeters: 475, eastMeters: 0)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Поверните направо")
        XCTAssertEqual(speaker.requests.last?.interruptCurrent, true)
        XCTAssertTrue(session.isActive)
        speaker.finish(id: speaker.requests.last!.id)
        XCTAssertFalse(session.isActive)

        // +10 hex milestone within 6s cooldown (at 500 m N, 50 m E — 450 m before next turn) -> deferred!
        nowMs += 2_000
        let countBeforeDeferred = speaker.requests.count
        store.handleLiveWalFixRecorded(
            distanceMeters: 550.0,
            elapsedMs: 14_000,
            newHexCount: 10,
            currentLocation: offsetCoord(northMeters: 500, eastMeters: 50)
        )
        XCTAssertEqual(speaker.requests.count, countBeforeDeferred)

        // After 6s cooldown (at 500 m N, 100 m E — 400 m before next turn) -> +10 milestone fires!
        nowMs += 5_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 600.0,
            elapsedMs: 19_000,
            newHexCount: 10,
            currentLocation: offsetCoord(northMeters: 500, eastMeters: 100)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Открыто 10 новых гексов")
        speaker.finish(id: speaker.requests.last!.id)

        // +25, +50, +100 hex milestones on mid-leg points well outside pre-turn windows.
        nowMs += 10_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 750.0,
            elapsedMs: 29_000,
            newHexCount: 25,
            currentLocation: offsetCoord(northMeters: 500, eastMeters: 250)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Открыто 25 новых гексов")
        speaker.finish(id: speaker.requests.last!.id)

        nowMs += 10_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_200.0,
            elapsedMs: 39_000,
            newHexCount: 50,
            currentLocation: offsetCoord(northMeters: 300, eastMeters: 500)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Открыто 50 новых гексов")
        speaker.finish(id: speaker.requests.last!.id)

        nowMs += 10_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_800.0,
            elapsedMs: 49_000,
            newHexCount: 100,
            currentLocation: offsetCoord(northMeters: 0, eastMeters: 200)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Открыто 100 новых гексов")
        speaker.finish(id: speaker.requests.last!.id)

        // Closing leg ~20 m before goal (180 m forward within local search window) -> ARRIVE_GOAL fires cleanly + banner updates!
        nowMs += 10_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 1_980.0,
            elapsedMs: 59_000,
            newHexCount: 100,
            currentLocation: offsetCoord(northMeters: 0, eastMeters: 20)
        )
        XCTAssertEqual(speaker.requests.last?.text, "Вы прибыли к финишу маршрута")
        XCTAssertEqual(speaker.requests.last?.interruptCurrent, true)
        XCTAssertEqual(store.activeRide.maneuverInstructionText, "К ФИНИШУ КВЕСТА")
        XCTAssertEqual(store.activeRide.maneuverIcon, .straight)
        speaker.finish(id: speaker.requests.last!.id)

        // Pause -> Resume -> Finish lifecycle cues.
        store.toggleRidePause()
        XCTAssertEqual(speaker.requests.last?.text, "Запись на паузе.")
        speaker.finish(id: speaker.requests.last!.id)

        store.toggleRidePause()
        XCTAssertEqual(speaker.requests.last?.text, "Запись продолжена.")
        speaker.finish(id: speaker.requests.last!.id)

        store.finishActiveRide()
        XCTAssertEqual(speaker.requests.last?.text, "Поездка завершена. Дистанция 2,0 км. Открыто 100 новых гексов.")
        speaker.finish(id: speaker.requests.last!.id)
        XCTAssertFalse(session.isActive)

        // Verify redaction invariant on RouteManeuver and zero coordinates in spoken text.
        let maneuvers = RouteManeuverExtractor.extractFromPoints(loopRoute)
        XCTAssertEqual("\(maneuvers.first!)", "RouteManeuver(<redacted>)")
        for req in speaker.requests {
            XCTAssertFalse(req.text.contains("55.75"))
            XCTAssertFalse(req.text.contains("37.61"))
        }
    }

    @MainActor
    func testMuteTogglePersistsInUserDefaultsCancelsActiveSpeechAndPreservesLiveHudBanner() {
        let suiteName = "traverse.tests.voice.mute.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let session = FakeAudioDuckingSession { _ in }
        let speaker = FakeOfflineVoiceSpeaker { _ in }
        let announcer = IosOfflineVoiceAnnouncer(speaker: speaker, audioSession: session)

        var nowMs: Int64 = 10_000
        let store = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            userDefaults: defaults,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            voiceAnnouncer: announcer,
            voiceLocaleProvider: { .ru }
        )
        store.voiceClockEpochMs = { nowMs }
        XCTAssertTrue(store.activeRide.isVoiceGuidanceEnabled, "Voice guidance must default to ON")

        let route = [
            offsetCoord(northMeters: 0, eastMeters: 0),
            offsetCoord(northMeters: 200, eastMeters: 0),
            offsetCoord(northMeters: 200, eastMeters: 200),
        ]
        store.setActiveQuestRoute(route, totalDistanceMeters: 400.0)
        store.startQuestRide(questTitle: "Набережная · Москва")
        XCTAssertTrue(session.isActive)
        XCTAssertEqual(speaker.requests.count, 1)

        // Mute while speech is active -> stops speech immediately, deactivates audio session, persists false.
        store.toggleRideVoiceGuidance()
        XCTAssertFalse(store.activeRide.isVoiceGuidanceEnabled)
        XCTAssertEqual(defaults.object(forKey: TraVerseUiStore.voiceGuidanceEnabledDefaultsKey) as? Bool, false)
        XCTAssertEqual(speaker.stopCount, 1)
        XCTAssertFalse(session.isActive, "Audio ducking session must deactivate immediately on mute")

        // Further GPS fixes suppress voice cues while keeping live HUD maneuver banner updated.
        nowMs += 10_000
        store.handleLiveWalFixRecorded(
            distanceMeters: 175.0,
            elapsedMs: 10_000,
            newHexCount: 10,
            currentLocation: offsetCoord(northMeters: 175, eastMeters: 0)
        )
        XCTAssertEqual(speaker.requests.count, 1, "No TTS utterances may be spoken while muted")
        XCTAssertFalse(session.isActive)
        XCTAssertEqual(store.activeRide.maneuverIcon, .turnRight)
        XCTAssertEqual(store.activeRide.maneuverDistanceText, "25 М")
        XCTAssertTrue(store.activeRide.maneuverInstructionText?.contains("НАПРАВО") == true)

        // Re-launching TraVerseUiStore with same UserDefaults restores muted state = false.
        let restoredStore = TraVerseUiStore(
            initialRoute: .mapHomeDefault,
            userDefaults: defaults,
            atlasMap: .liveEmpty,
            activeRide: .liveEmpty,
            voiceAnnouncer: announcer,
            voiceLocaleProvider: { .ru }
        )
        XCTAssertFalse(restoredStore.activeRide.isVoiceGuidanceEnabled)
    }

    func testFigureEightSelfIntersectingRouteMaintainsLapContinuity() {
        let figureEight = [
            offsetCoord(northMeters: -150, eastMeters: 0),
            offsetCoord(northMeters: 150, eastMeters: 0),
            offsetCoord(northMeters: 150, eastMeters: 150),
            offsetCoord(northMeters: 0, eastMeters: 150),
            offsetCoord(northMeters: 0, eastMeters: -150),
            offsetCoord(northMeters: -150, eastMeters: -150),
            offsetCoord(northMeters: -150, eastMeters: 0),
        ]
        let maneuvers = RouteManeuverExtractor.extractFromPoints(figureEight)
        let jitteredCrossing = offsetCoord(northMeters: 0, eastMeters: 2)

        let lap1 = RouteManeuverExtractor.computeProgress(
            location: jitteredCrossing,
            routePoints: figureEight,
            maneuvers: maneuvers,
            previousAlongRouteMeters: 140.0
        )
        XCTAssertNotNil(lap1)
        XCTAssertLessThan(abs(lap1!.alongRouteMeters - 150.0), 5.0)

        let lap2 = RouteManeuverExtractor.computeProgress(
            location: jitteredCrossing,
            routePoints: figureEight,
            maneuvers: maneuvers,
            previousAlongRouteMeters: 740.0
        )
        XCTAssertNotNil(lap2)
        XCTAssertLessThan(abs(lap2!.alongRouteMeters - 748.0), 5.0)
    }
}
