#if canImport(TraVerseStorage) || canImport(TraVersePresentationCore)
import Foundation
#if canImport(TraVerseStorage)
import TraVerseStorage
typealias IosPhoneGuidanceEffectSink = Domain_coreIosPhoneGuidanceEffectSink
typealias IosGuidanceSpeechCompletion = Domain_coreIosGuidanceSpeechCompletion
#else
import TraVersePresentationCore
#endif

final class IosPhoneGuidanceKmpSink: NSObject, IosPhoneGuidanceEffectSink {
    private let effects: IosPhoneGuidanceEffects

    @MainActor
    init(effects: IosPhoneGuidanceEffects) {
        self.effects = effects
    }

    func updateRoute(generation: Int64, guiding: Bool) {
        MainActor.assumeIsolated { effects.updateRoute(generation: generation, guiding: guiding) }
    }

    func showCue(generation: Int64, sequence: Int64, text: String) {
        MainActor.assumeIsolated { effects.showCue(generation: generation, sequence: sequence, text: text) }
    }

    func pulse(generation: Int64, sequence: Int64) {
        MainActor.assumeIsolated { effects.pulse(generation: generation, sequence: sequence) }
    }

    func invalidateCues() {
        MainActor.assumeIsolated { effects.invalidateCues() }
    }

    func hasInstalledRussianVoice() -> Bool {
        MainActor.assumeIsolated { effects.hasInstalledRussianVoice() }
    }

    func startSpeech(
        generation: Int64,
        sequence: Int64,
        text: String,
        interruptCurrent: Bool,
        completion: any IosGuidanceSpeechCompletion
    ) -> Bool {
        MainActor.assumeIsolated {
            effects.startSpeech(generation: generation, sequence: sequence, text: text, interruptCurrent: interruptCurrent) {
                completion.finish(success: $0)
            }
        }
    }

    func cancelSpeech(generation: Int64, sequence: Int64) {
        MainActor.assumeIsolated { effects.cancelSpeech(generation: generation, sequence: sequence) }
    }
}
#endif
