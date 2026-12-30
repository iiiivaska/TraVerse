@file:OptIn(kotlin.experimental.ExperimentalObjCName::class)

package com.traverse.domain.navigation

import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

@ObjCName(swiftName = "IosGuidanceSpeechCompletion")
public interface IosGuidanceSpeechCompletion {
    public fun finish(success: Boolean)
}

@ObjCName(swiftName = "IosPhoneGuidanceEffectSink")
public interface IosPhoneGuidanceEffectSink {
    public fun updateRoute(generation: Long, guiding: Boolean)
    public fun showCue(generation: Long, sequence: Long, text: String)
    public fun pulse(generation: Long, sequence: Long)
    public fun invalidateCues()
    public fun hasInstalledRussianVoice(): Boolean
    public fun startSpeech(
        generation: Long,
        sequence: Long,
        text: String,
        interruptCurrent: Boolean,
        completion: IosGuidanceSpeechCompletion,
    ): Boolean
    public fun cancelSpeech(generation: Long, sequence: Long)
}

// Calls and Swift terminal callbacks are confined to the phone's main dispatcher.
internal class IosPhoneGuidanceEffects(
    private val sink: IosPhoneGuidanceEffectSink,
    private val hud: PhoneGuidanceOutput,
    private val allow: (GuidanceRouteVersion) -> Boolean = { true },
) : GuidanceOfflineSpeech, PhoneGuidanceOutput {
    private var version: GuidanceRouteVersion? = null
    private var generation = 0L
    private var guiding = false
    private var deferredRoute: PhoneGuidanceHud? = null

    fun discardDeferredRoute() { deferredRoute = null }

    fun retryDeferredRoute() {
        deferredRoute?.let { updateHud(it) }
    }

    override fun updateHud(state: PhoneGuidanceHud) {
        deferredRoute = null
        if (state.version?.let { !allow(it) } == true) {
            // The driver deduplicates HUD frames. Recover the version for future fixes, never replay a cue.
            if (version !== state.version) {
                deferredRoute = state.copy(status = GuidanceStatus.WAITING_FOR_FIX, nextManeuver = null)
            }
            guiding = false
            sink.invalidateCues()
            // The common driver has already deduplicated this frame. A clear must survive denied output.
            if (version === state.version) {
                val status = if (state.status == GuidanceStatus.STALE_FIX) state.status else GuidanceStatus.WAITING_FOR_FIX
                hud.updateHud(state.copy(status = status, route = null, nextManeuver = null))
            }
            return
        }
        if (version !== state.version) {
            version = state.version
            generation++
        }
        guiding = version != null && state.status == GuidanceStatus.GUIDING
        sink.updateRoute(generation, guiding)
        hud.updateHud(state)
    }

    override fun updateSystemSummary(state: GuidanceSummary?) = hud.updateSystemSummary(state)

    override fun updateSystemSummaryFor(version: GuidanceRouteVersion?, policyRevision: Long, state: GuidanceSummary?) {
        val safe = state.takeIf { version != null && version === this.version && guiding && allow(version) }
        hud.updateSystemSummaryFor(version, policyRevision, safe)
    }

    override fun showCue(id: GuidanceCueId, text: String) {
        if (isCurrent(id)) sink.showCue(generation, id.sequence, text)
    }

    override fun pulse(id: GuidanceCueId) {
        if (isCurrent(id)) sink.pulse(generation, id.sequence)
    }

    override fun invalidateCues() {
        sink.invalidateCues()
        hud.invalidateCues()
    }

    override fun hasInstalledVoice(localeTag: String): Boolean =
        localeTag == "ru-RU" && guiding && sink.hasInstalledRussianVoice()

    override fun duck(id: GuidanceCueId): () -> Unit {
        val routeGeneration = generation
        return { sink.cancelSpeech(routeGeneration, id.sequence) }
    }

    override suspend fun speakWithInstalledVoice(
        id: GuidanceCueId,
        localeTag: String,
        utterance: RideVoiceUtterance,
    ): Boolean {
        if (!isCurrent(id) || localeTag != "ru-RU") return false
        return suspendCancellableCoroutine { continuation ->
            if (!continuation.isActive) return@suspendCancellableCoroutine
            val completion = object : IosGuidanceSpeechCompletion {
                private var finished = false

                override fun finish(success: Boolean) {
                    if (finished) return
                    finished = true
                    continuation.resume(success)
                }
            }
            if (!sink.startSpeech(generation, id.sequence, utterance.text, utterance.interruptCurrent, completion)) {
                completion.finish(false)
            }
        }
    }

    private fun isCurrent(id: GuidanceCueId): Boolean = guiding && id.version === version && allow(id.version)
}
