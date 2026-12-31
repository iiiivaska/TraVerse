import Foundation
import TraVerseDesignSystem
#if canImport(AVFoundation)
import AVFoundation
#endif

struct IosGuidanceVoice: Equatable {
    let identifier: String
    let language: String
    let compact: Bool

    static func installedRussian(
        in advertised: [Self],
        resolve: (String) -> Self?
    ) -> Self? {
        // AVSpeechSynthesisProvider voices are advertised as enhanced, even when an extension supplies any identifier.
        advertised.first { voice in
            voice.compact &&
                (voice.identifier.hasPrefix("com.apple.voice.compact.") ||
                    voice.identifier == "com.apple.voice.super-compact.ru-RU.Milena") &&
                voice.language.caseInsensitiveCompare("ru-RU") == .orderedSame &&
                resolve(voice.identifier) == voice
        }
    }
}

@MainActor
final class IosPhoneGuidanceEffects {
    private struct Cue: Equatable {
        let generation: Int64
        let sequence: Int64
    }

    @MainActor
    private final class Speech {
        let cue: Cue
        let complete: @MainActor (Bool) -> Void
        nonisolated let timeout: Task<Void, Never>

        init(cue: Cue, complete: @escaping @MainActor (Bool) -> Void, timeout: Task<Void, Never>) {
            self.cue = cue
            self.complete = complete
            self.timeout = timeout
        }
    }

    private final class InterruptionObservation {
        let token: NSObjectProtocol
        init(_ token: NSObjectProtocol) { self.token = token }
        deinit { NotificationCenter.default.removeObserver(token) }
    }

    private let announcer: IosOfflineVoiceAnnouncer
    private let installedVoice: () -> Bool
    private let voiceEnabled: () -> Bool
    private let visual: (String) -> Void
    private let haptic: () -> Void
    private var generation: Int64 = 0
    private var guiding = false
    private var currentCue: Cue?
    private var lastVisual: Int64 = 0
    private var lastHaptic: Int64 = 0
    private var lastSpeech: Int64 = 0
    private var speech: Speech?
    private var closed = false
    private var interrupted = false
    private var interruptionObservation: InterruptionObservation?

    init(
        announcer: IosOfflineVoiceAnnouncer,
        installedVoice: @escaping () -> Bool,
        voiceEnabled: @escaping () -> Bool = { true },
        visual: @escaping (String) -> Void,
        haptic: @escaping () -> Void
    ) {
        self.announcer = announcer
        self.installedVoice = installedVoice
        self.voiceEnabled = voiceEnabled
        self.visual = visual
        self.haptic = haptic
    }

    #if os(iOS) && canImport(AVFoundation)
    static func live(
        voiceEnabled: @escaping () -> Bool,
        visual: @escaping (String) -> Void
    ) -> IosPhoneGuidanceEffects {
        let audioSession = AVAudioSession.sharedInstance()
        let effects = Self(
            announcer: IosOfflineVoiceAnnouncer(
                speaker: LiveAVSpeechOfflineSpeaker(installedRussianOnly: true),
                audioSession: LiveIosAudioDuckingSessionController()
            ),
            installedVoice: { LiveAVSpeechOfflineSpeaker.installedRussianVoice() != nil },
            voiceEnabled: voiceEnabled,
            visual: visual,
            haptic: { TvHaptics.triggerNow(.lightImpact) }
        )
        effects.interruptionObservation = InterruptionObservation(
            NotificationCenter.default.addObserver(
                forName: AVAudioSession.interruptionNotification,
                object: audioSession,
                queue: .main
            ) { [weak effects] notification in
                guard let raw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                      let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
                MainActor.assumeIsolated {
                    effects?.setInterrupted(type == .began)
                }
            }
        )
        return effects
    }
    #endif

    deinit {
        guard let speech else { return }
        speech.timeout.cancel()
        let announcer = announcer
        Task { @MainActor in
            announcer.stopAndDeactivateSession()
            speech.complete(false)
        }
    }

    func updateRoute(generation: Int64, guiding: Bool) {
        guard !closed, generation >= self.generation else { return }
        if generation != self.generation {
            invalidateCues()
            self.generation = generation
            lastVisual = 0
            lastHaptic = 0
            lastSpeech = 0
        }
        self.guiding = guiding
        if !guiding { invalidateCues() }
    }

    func showCue(generation: Int64, sequence: Int64, text: String) {
        guard !closed, guiding, generation == self.generation, sequence > lastVisual else { return }
        cancelActiveSpeech()
        currentCue = Cue(generation: generation, sequence: sequence)
        lastVisual = sequence
        visual(text)
    }

    func pulse(generation: Int64, sequence: Int64) {
        let cue = Cue(generation: generation, sequence: sequence)
        guard !closed, cue == currentCue, sequence > lastHaptic else { return }
        lastHaptic = sequence
        haptic()
    }

    func invalidateCues() {
        currentCue = nil
        cancelActiveSpeech()
    }

    func hasInstalledRussianVoice() -> Bool {
        !closed && guiding && !interrupted && voiceEnabled() && installedVoice()
    }

    func startSpeech(
        generation: Int64,
        sequence: Int64,
        text: String,
        interruptCurrent: Bool,
        completion: @escaping @MainActor (Bool) -> Void
    ) -> Bool {
        let cue = Cue(generation: generation, sequence: sequence)
        guard currentCue == cue, sequence > lastSpeech, hasInstalledRussianVoice() else { return false }
        lastSpeech = sequence
        let timeout = Task { [weak self] in
            do {
                try await Task.sleep(nanoseconds: 20_000_000_000)
            } catch {
                return
            }
            self?.cancelSpeech(generation: generation, sequence: sequence)
        }
        speech = Speech(cue: cue, complete: completion, timeout: timeout)
        announcer.speak(RideVoiceUtterance(text: text, interruptCurrent: interruptCurrent), locale: .ru) { [weak self] success in
            Task { @MainActor in
                self?.finish(cue, success: success)
            }
        }
        return true
    }

    func cancelSpeech(generation: Int64, sequence: Int64) {
        guard speech?.cue == Cue(generation: generation, sequence: sequence) else { return }
        cancelActiveSpeech()
    }

    func setInterrupted(_ interrupted: Bool) {
        self.interrupted = interrupted
        if interrupted { cancelActiveSpeech() }
    }

    func shutdown() {
        guard !closed else { return }
        closed = true
        interruptionObservation = nil
        invalidateCues()
    }

    private func finish(_ cue: Cue, success: Bool) {
        guard let speech, speech.cue == cue else { return }
        self.speech = nil
        speech.timeout.cancel()
        speech.complete(success)
    }

    private func cancelActiveSpeech() {
        guard let speech else { return }
        self.speech = nil
        speech.timeout.cancel()
        announcer.stopAndDeactivateSession()
        speech.complete(false)
    }
}
