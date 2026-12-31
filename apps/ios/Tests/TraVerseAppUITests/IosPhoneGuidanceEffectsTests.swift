import Foundation
@testable import TraVerseAppUI
import XCTest

final class IosPhoneGuidanceEffectsTests: XCTestCase {
    func testBundledMilenaStillRequiresExactInstalledSystemVoice() {
        let id = "com.apple.voice.super-compact.ru-RU.Milena"
        let voice = IosGuidanceVoice(identifier: id, language: "ru-RU", compact: true)
        XCTAssertEqual(IosGuidanceVoice.installedRussian(in: [voice]) { _ in voice }, voice)
        XCTAssertNil(IosGuidanceVoice.installedRussian(in: [voice]) { _ in nil })
        for invalid in [IosGuidanceVoice(identifier: id, language: "ru-RU", compact: false),
                        IosGuidanceVoice(identifier: id, language: "ru", compact: true),
                        IosGuidanceVoice(identifier: id + ".other", language: "ru-RU", compact: true)] {
            XCTAssertNil(IosGuidanceVoice.installedRussian(in: [invalid]) { _ in invalid })
            XCTAssertNil(IosGuidanceVoice.installedRussian(in: [voice]) { _ in invalid })
        }
    }

    func testInstalledCompactRussianVoiceRequiresExactResolution() {
        let local = IosGuidanceVoice(identifier: "com.apple.voice.compact.ru-RU.fixture", language: "ru-RU", compact: true)
        let provider = IosGuidanceVoice(identifier: local.identifier, language: "ru-RU", compact: false)
        let indeterminate = IosGuidanceVoice(identifier: "provider.ru", language: "ru-RU", compact: true)
        let otherLocale = IosGuidanceVoice(identifier: local.identifier, language: "ru", compact: true)
        XCTAssertEqual(
            IosGuidanceVoice.installedRussian(in: [provider, indeterminate, otherLocale, local]) { _ in local },
            local
        )
        XCTAssertNil(IosGuidanceVoice.installedRussian(in: [local]) { _ in nil })
        XCTAssertNil(IosGuidanceVoice.installedRussian(in: [local]) { _ in provider })
        XCTAssertNil(IosGuidanceVoice.installedRussian(in: [provider, indeterminate, otherLocale]) { _ in local })
    }

    @MainActor
    func testUnavailableVoicePreservesOneVisualAndHaptic() async {
        let f = Fixture(available: false)
        f.emit(1)
        f.emit(1)
        XCTAssertFalse(f.start(1))
        XCTAssertEqual(f.visual, ["Направо"])
        XCTAssertEqual(f.pulses, 1)
        XCTAssertEqual(f.audio.acquires, 0)
        XCTAssertTrue(f.speaker.requests.isEmpty)
    }

    @MainActor
    func testFinishAndDuplicateCallbacksReleaseDuckingOnce() async {
        let f = Fixture()
        f.emit(1)
        let complete = expectation(description: "voice completes")
        XCTAssertTrue(f.start(1) { success in
            XCTAssertTrue(success)
            complete.fulfill()
        })
        let id = f.speaker.requests[0].id
        f.speaker.delegate?.offlineVoiceSpeaker(didFinishUtteranceId: id)
        f.speaker.delegate?.offlineVoiceSpeaker(didCancelUtteranceId: id)
        await fulfillment(of: [complete], timeout: 1)
        XCTAssertFalse(f.start(1))
        f.effects.shutdown()
        XCTAssertEqual(f.audio.acquires, 1)
        XCTAssertEqual(f.audio.releases, 1)
    }

    @MainActor
    func testCancellationAndPolicyChangeInvalidateTheOldCue() async {
        let f = Fixture()
        f.emit(1)
        XCTAssertTrue(f.start(1) { XCTAssertFalse($0) })
        let oldId = f.speaker.requests[0].id
        f.effects.invalidateCues()
        f.emit(1)
        XCTAssertFalse(f.start(1))
        XCTAssertEqual(f.pulses, 1)
        f.emit(2)
        XCTAssertTrue(f.start(2))
        f.effects.cancelSpeech(generation: 1, sequence: 1)
        f.speaker.delegate?.offlineVoiceSpeaker(didFinishUtteranceId: oldId)
        XCTAssertEqual(f.audio.releases, 1)
        f.effects.updateRoute(generation: 2, guiding: false)
        f.emit(3)
        f.effects.updateRoute(generation: 1, guiding: true)
        f.emit(3)
        XCTAssertFalse(f.start(3))
        XCTAssertEqual(f.pulses, 2)
        XCTAssertEqual(f.audio.releases, 2)
    }

    @MainActor
    func testInterruptionKeepsHapticsAndTeardownReleasesNextLease() async {
        let f = Fixture()
        f.emit(1)
        XCTAssertTrue(f.start(1) { XCTAssertFalse($0) })
        f.effects.setInterrupted(true)
        f.emit(2)
        XCTAssertFalse(f.start(2))
        XCTAssertEqual(f.pulses, 2)
        XCTAssertEqual(f.audio.releases, 1)
        f.effects.setInterrupted(false)
        f.emit(3)
        XCTAssertTrue(f.start(3) { XCTAssertFalse($0) })
        f.effects.shutdown()
        f.effects.shutdown()
        f.emit(4)
        XCTAssertFalse(f.start(4))
        XCTAssertEqual(f.visual.count, 3)
        XCTAssertEqual(f.audio.releases, 2)
    }

    @MainActor
    func testSpeechRejectionRestoresDuckingWithoutSuppressingVisualAndHaptic() async {
        let f = Fixture()
        f.speaker.accept = false
        f.emit(1)
        let complete = expectation(description: "failed enqueue completes")
        XCTAssertTrue(f.start(1) { success in
            XCTAssertFalse(success)
            complete.fulfill()
        })
        await fulfillment(of: [complete], timeout: 1)
        XCTAssertEqual(f.audio.acquires, 1)
        XCTAssertEqual(f.audio.releases, 1)
        XCTAssertEqual(f.visual.count, 1)
        XCTAssertEqual(f.pulses, 1)
    }

    @MainActor
    func testOwnerDeinitCancelsSpeechAndReturnsTheLease() async {
        let audio = Audio()
        let speaker = Speaker()
        var effects: IosPhoneGuidanceEffects? = IosPhoneGuidanceEffects(
            announcer: IosOfflineVoiceAnnouncer(speaker: speaker, audioSession: audio),
            installedVoice: { true },
            visual: { _ in },
            haptic: {}
        )
        effects?.updateRoute(generation: 1, guiding: true)
        effects?.showCue(generation: 1, sequence: 1, text: "Направо")
        let complete = expectation(description: "owner deinitializes")
        XCTAssertTrue(effects?.startSpeech(generation: 1, sequence: 1, text: "Направо", interruptCurrent: true) {
            XCTAssertFalse($0)
            complete.fulfill()
        } == true)
        effects = nil
        await fulfillment(of: [complete], timeout: 1)
        XCTAssertEqual(audio.releases, 1)
    }

    @MainActor
    private final class Fixture {
        let speaker = Speaker()
        let audio = Audio()
        let available: Bool
        var visual: [String] = []
        var pulses = 0

        lazy var effects = IosPhoneGuidanceEffects(
            announcer: IosOfflineVoiceAnnouncer(speaker: speaker, audioSession: audio),
            installedVoice: { [weak self] in self?.available == true },
            visual: { [weak self] in self?.visual.append($0) },
            haptic: { [weak self] in self?.pulses += 1 }
        )

        init(available: Bool = true) {
            self.available = available
            effects.updateRoute(generation: 1, guiding: true)
        }

        func emit(_ sequence: Int64) {
            effects.showCue(generation: 1, sequence: sequence, text: "Направо")
            effects.pulse(generation: 1, sequence: sequence)
        }

        func start(_ sequence: Int64, completion: @escaping @MainActor (Bool) -> Void = { _ in }) -> Bool {
            effects.startSpeech(
                generation: 1, sequence: sequence, text: "Направо", interruptCurrent: true, completion: completion
            )
        }
    }

    // The test drives these protocol fakes only from its main-actor fixture.
    private final class Speaker: OfflineVoiceSpeaking, @unchecked Sendable {
        weak var delegate: (any OfflineVoiceSpeakingDelegate)?
        var requests: [OfflineSpeechRequest] = []
        var accept = true

        func speak(_ request: OfflineSpeechRequest) -> Bool {
            requests.append(request)
            return accept
        }

        func stopImmediately() {}
    }

    private final class Audio: AudioDuckingSessionControlling, @unchecked Sendable {
        var acquires = 0
        var releases = 0

        func activateForVoiceDucking() -> Bool {
            acquires += 1
            return true
        }

        func deactivateAndNotifyOthers() { releases += 1 }
    }
}
