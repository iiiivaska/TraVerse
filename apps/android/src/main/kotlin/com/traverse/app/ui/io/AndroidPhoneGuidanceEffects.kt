package com.traverse.app.ui.io

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.domain.navigation.GuidanceCueId
import com.traverse.domain.navigation.GuidanceOfflineSpeech
import com.traverse.domain.navigation.GuidanceRouteVersion
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.GuidanceSummary
import com.traverse.domain.navigation.PhoneGuidanceHud
import com.traverse.domain.navigation.PhoneGuidanceOutput
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.VoiceLocale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

// The phone driver, effect callbacks and lifecycle owner share the main dispatcher.
internal class AndroidPhoneGuidanceEffects(
    private val tts: OfflineTtsEngine,
    private val acquireFocus: (() -> Unit) -> (() -> Unit)?,
    private val post: (() -> Unit) -> Unit,
    private val haptic: () -> Unit,
    private val output: PhoneGuidanceOutput,
    private val voiceEnabled: () -> Boolean = { true },
    private val lifecycle: Lifecycle? = null,
) : GuidanceOfflineSpeech, PhoneGuidanceOutput, OfflineSpeechListener, DefaultLifecycleObserver, AutoCloseable {
    private class Playback(val cue: GuidanceCueId, val utteranceId: String) {
        val result = CompletableDeferred<Boolean>()
        var abandon: (() -> Unit)? = null
        var started = false
    }

    private var version: GuidanceRouteVersion? = null
    private var guiding = false
    private var currentCue: GuidanceCueId? = null
    private var visualSequence = 0L
    private var hapticSequence = 0L
    private var speechSequence = 0L
    private var utteranceSequence = 0L
    private var active: Playback? = null
    private var closed = false

    init {
        tts.setListener(this)
        if (lifecycle?.currentState == Lifecycle.State.DESTROYED) close()
        else lifecycle?.addObserver(this)
    }

    override fun updateHud(state: PhoneGuidanceHud) {
        if (closed) return
        if (version !== state.version) {
            invalidateCues()
            version = state.version
            visualSequence = 0L
            hapticSequence = 0L
            speechSequence = 0L
        }
        guiding = state.status == GuidanceStatus.GUIDING
        if (!guiding && currentCue != null) invalidateCues()
        output.updateHud(state)
    }

    override fun updateSystemSummary(state: GuidanceSummary?) {
        if (!closed) output.updateSystemSummary(state)
    }

    override fun updateSystemSummaryFor(version: GuidanceRouteVersion?, policyRevision: Long, state: GuidanceSummary?) {
        if (!closed) output.updateSystemSummaryFor(version, policyRevision, state)
    }

    override fun showCue(id: GuidanceCueId, text: String) {
        if (closed || !guiding || id.version !== version || id.sequence <= visualSequence) return
        active?.let { finish(it, success = false, stop = true) }
        visualSequence = id.sequence
        currentCue = id
        output.showCue(id, text)
    }

    override fun pulse(id: GuidanceCueId) {
        if (!isCurrent(id) || id.sequence <= hapticSequence) return
        hapticSequence = id.sequence
        haptic()
    }

    override fun invalidateCues() {
        currentCue = null
        active?.let { finish(it, success = false, stop = true) }
        output.invalidateCues()
    }

    override fun hasInstalledVoice(localeTag: String): Boolean =
        localeTag == RUSSIAN && !closed && voiceEnabled() && tts.isReady && tts.setLocale(VoiceLocale.RU)

    override fun duck(id: GuidanceCueId): () -> Unit {
        if (!isCurrent(id) || id.sequence <= speechSequence || !voiceEnabled() || active != null) return {}
        speechSequence = id.sequence
        val playback = Playback(id, "tv_guidance_${++utteranceSequence}")
        active = playback
        val abandon = try {
            acquireFocus { post { finish(playback, success = false, stop = true) } }
        } catch (_: Exception) {
            null
        }
        if (abandon == null) {
            finish(playback, success = false, stop = false)
        } else if (active === playback) {
            playback.abandon = abandon
        } else {
            abandon()
        }
        return { finish(playback, success = false, stop = true) }
    }

    override suspend fun speakWithInstalledVoice(
        id: GuidanceCueId,
        localeTag: String,
        utterance: RideVoiceUtterance,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val playback = active ?: return false
        if (playback.cue != id || playback.abandon == null || playback.started ||
            !isCurrent(id) || !hasInstalledVoice(localeTag)
        ) return false
        try {
            playback.started = true
            val started = tts.speak(
                utterance.text,
                if (utterance.interruptCurrent) OfflineSpeechQueueMode.FLUSH else OfflineSpeechQueueMode.ADD,
                playback.utteranceId,
                networkSynthesisDisabled = true,
            )
            if (!started) return false
            return withTimeoutOrNull(UTTERANCE_TIMEOUT_MS) { playback.result.await() } ?: false
        } finally {
            finish(playback, success = false, stop = true)
        }
    }

    override fun onEngineReady() = Unit
    override fun onStart(utteranceId: String) = Unit
    override fun onDone(utteranceId: String) = complete(utteranceId, success = true)
    override fun onError(utteranceId: String) = complete(utteranceId, success = false)
    override fun onStop(utteranceId: String, interrupted: Boolean) = complete(utteranceId, success = false)

    override fun onDestroy(owner: LifecycleOwner) = close()

    override fun close() {
        if (closed) return
        closed = true
        lifecycle?.removeObserver(this)
        try {
            invalidateCues()
        } finally {
            tts.shutdown()
        }
    }

    private fun isCurrent(id: GuidanceCueId): Boolean =
        !closed && guiding && id.version === version && id == currentCue

    private fun complete(utteranceId: String, success: Boolean) {
        post {
            val playback = active
            if (playback != null && playback.utteranceId == utteranceId) {
                finish(playback, success = success, stop = false)
            }
        }
    }

    private fun finish(playback: Playback, success: Boolean, stop: Boolean) {
        if (active !== playback) return
        active = null
        try {
            if (stop && playback.started) tts.stop()
        } finally {
            try {
                playback.abandon?.invoke()
            } finally {
                playback.result.complete(success)
            }
        }
    }

    companion object {
        private const val RUSSIAN = "ru-RU"
        private const val UTTERANCE_TIMEOUT_MS = 20_000L

        fun create(
            context: Context,
            lifecycle: Lifecycle?,
            output: PhoneGuidanceOutput,
            hapticView: () -> View?,
            voiceEnabled: () -> Boolean,
        ): AndroidPhoneGuidanceEffects {
            val handler = Handler(Looper.getMainLooper())
            return AndroidPhoneGuidanceEffects(
                tts = AndroidTextToSpeechEngine(context, installedRussianOnly = true),
                acquireFocus = { onLoss ->
                    val focus = AndroidAudioManagerDuckFocusController(context.applicationContext, onLoss)
                    if (focus.requestTransientDuckFocus()) focus::abandonTransientDuckFocus else null
                },
                post = { action -> handler.post { action() } },
                haptic = { TvHaptics.perform(hapticView(), TvHapticCue.LightImpact) },
                output = output,
                voiceEnabled = voiceEnabled,
                lifecycle = lifecycle,
            )
        }
    }
}
