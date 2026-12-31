package com.traverse.app.ui

import com.traverse.app.ui.io.AndroidPhoneGuidanceEffects
import com.traverse.app.ui.io.OfflineSpeechListener
import com.traverse.app.ui.io.OfflineSpeechQueueMode
import com.traverse.app.ui.io.OfflineTtsEngine
import com.traverse.app.ui.io.isInstalledRussianGuidanceVoice
import com.traverse.domain.navigation.GuidanceCueId
import com.traverse.domain.navigation.GuidanceRouteVersion
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.GuidanceSummary
import com.traverse.domain.navigation.PhoneGuidanceHud
import com.traverse.domain.navigation.PhoneGuidanceOutput
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.VoiceLocale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidPhoneGuidanceEffectsTest {
    @Test
    fun voiceMetadataMustProveInstalledOfflineRussian() {
        assertTrue(isInstalledRussianGuidanceVoice(Locale("ru", "RU"), false, emptySet()))
        assertFalse(isInstalledRussianGuidanceVoice(Locale("ru", "RU"), true, emptySet()))
        assertFalse(isInstalledRussianGuidanceVoice(Locale("ru", "RU"), false, setOf("notInstalled")))
        assertFalse(isInstalledRussianGuidanceVoice(Locale("ru", "RU"), false, null))
        assertFalse(isInstalledRussianGuidanceVoice(Locale("ru"), false, emptySet()))
        assertFalse(isInstalledRussianGuidanceVoice(Locale.US, false, emptySet()))
    }

    @Test
    fun missingVoiceKeepsVisualAndHapticExactlyOnce() = runTest {
        val f = Fixture()
        f.tts.installed = false
        val cue = f.cue()
        repeat(2) { f.emit(cue) }
        assertFalse(f.play(cue))
        assertEquals(listOf(cue), f.visual)
        assertEquals(1, f.pulses)
        assertEquals(0, f.acquisitions)
        f.effects.close()
    }

    @Test
    fun completionFailureAndDuplicateCallbacksReleaseEachLeaseOnce() = runTest {
        val f = Fixture()
        val first = f.cue()
        f.emit(first)
        val played = async { f.play(first) }
        runCurrent()
        val firstUtterance = f.tts.ids.single()
        f.tts.callback.onDone(firstUtterance)
        f.tts.callback.onError(firstUtterance)
        assertTrue(played.await())
        assertFalse(f.play(first))
        assertEquals(1, f.abandons)

        val second = f.cue(2)
        f.emit(second)
        val failed = async { f.play(second) }
        runCurrent()
        f.tts.callback.onDone(firstUtterance)
        assertFalse(failed.isCompleted)
        f.tts.callback.onError(f.tts.ids.last())
        assertFalse(failed.await())
        assertEquals(2, f.abandons)
        f.effects.close()
        assertEquals(2, f.abandons)
    }

    @Test
    fun lossCancellationAndShutdownStopOnlyTheirOwnUtterance() = runTest {
        val f = Fixture()
        val first = f.cue()
        f.emit(first)
        val cancelled = async { f.play(first) }
        runCurrent()
        cancelled.cancelAndJoin()
        assertEquals(1, f.tts.stops)
        assertEquals(1, f.abandons)

        val second = f.cue(2)
        f.emit(second)
        val interrupted = async { f.play(second) }
        runCurrent()
        f.losses.first().invoke()
        assertFalse(interrupted.isCompleted)
        f.losses.last().invoke()
        assertFalse(interrupted.await())
        assertEquals(2, f.tts.stops)
        assertEquals(2, f.abandons)

        val third = f.cue(3)
        f.emit(third)
        val destroyed = async { f.play(third) }
        runCurrent()
        repeat(2) { f.effects.close() }
        assertFalse(destroyed.await())
        assertEquals(3, f.tts.stops)
        assertEquals(3, f.abandons)
        assertEquals(1, f.tts.shutdowns)
    }

    @Test
    fun routePolicyAndStopDropStaleCuesWithoutSuppressingNewValidCues() = runTest {
        val f = Fixture()
        val old = f.cue()
        f.emit(old)
        val playing = async { f.play(old) }
        runCurrent()
        f.effects.invalidateCues()
        f.emit(old)
        assertFalse(playing.await())
        assertFalse(f.play(old))
        assertEquals(1, f.pulses)

        val current = f.cue(2)
        f.emit(current)
        assertEquals(2, f.pulses)
        f.route(GuidanceRouteVersion())
        f.emit(current)
        assertFalse(f.play(current))
        val next = f.cue()
        f.effects.updateHud(PhoneGuidanceHud(GuidanceStatus.STOPPED, null, null, null))
        f.emit(next)
        assertFalse(f.play(next))
        assertEquals(listOf(old, current), f.visual)
        assertEquals(2, f.pulses)
        f.effects.close()
    }

    @Test
    fun focusDenialAndVoiceDisappearanceDoNotPlayFallbackSpeech() = runTest {
        val f = Fixture()
        f.focusGranted = false
        val denied = f.cue()
        f.emit(denied)
        assertFalse(f.play(denied))
        assertEquals(0, f.abandons)
        assertTrue(f.tts.ids.isEmpty())

        f.focusGranted = true
        f.tts.installed = true
        val disappeared = f.cue(2)
        f.emit(disappeared)
        assertTrue(f.effects.hasInstalledVoice("ru-RU"))
        val lease = f.effects.duck(disappeared)
        f.tts.installed = false
        assertFalse(f.effects.speakWithInstalledVoice(disappeared, "ru-RU", RideVoiceUtterance("Направо", true)))
        repeat(2) { lease() }
        assertTrue(f.tts.ids.isEmpty())
        assertEquals(1, f.abandons)
        assertEquals(2, f.pulses)
        f.effects.close()
    }

    @Test
    fun lostTerminalCallbackTimesOutAndReleasesFocus() = runTest {
        val f = Fixture()
        val cue = f.cue()
        f.emit(cue)
        val playback = async { f.play(cue) }
        runCurrent()
        advanceTimeBy(20_001)
        assertFalse(playback.await())
        assertEquals(1, f.tts.stops)
        assertEquals(1, f.abandons)
        f.tts.callback.onDone(f.tts.ids.single())
        assertEquals(1, f.abandons)
        f.effects.close()
    }

    private class Fixture {
        val tts = Tts()
        val losses = mutableListOf<() -> Unit>()
        var acquisitions = 0
        var abandons = 0
        var pulses = 0
        var focusGranted = true
        val visual = mutableListOf<GuidanceCueId>()
        var version = GuidanceRouteVersion()
        val effects = AndroidPhoneGuidanceEffects(
            tts = tts,
            acquireFocus = { loss ->
                acquisitions++
                if (focusGranted) {
                    losses.add(loss)
                    val release: () -> Unit = { abandons++ }
                    release
                } else {
                    null
                }
            },
            post = { it() },
            haptic = { pulses++ },
            output = object : PhoneGuidanceOutput {
                override fun updateHud(state: PhoneGuidanceHud) = Unit
                override fun updateSystemSummary(state: GuidanceSummary?) = Unit
                override fun showCue(id: GuidanceCueId, text: String) { visual.add(id) }
                override fun pulse(id: GuidanceCueId) = Unit
            },
        )

        init { route(version) }

        fun route(version: GuidanceRouteVersion) {
            this.version = version
            effects.updateHud(PhoneGuidanceHud(GuidanceStatus.GUIDING, version, null, null))
        }

        fun cue(sequence: Long = 1) = GuidanceCueId(version, sequence)

        fun emit(id: GuidanceCueId) {
            effects.showCue(id, "Направо")
            effects.pulse(id)
        }

        suspend fun play(id: GuidanceCueId): Boolean {
            if (!effects.hasInstalledVoice("ru-RU")) return false
            val restore = effects.duck(id)
            return try {
                effects.speakWithInstalledVoice(id, "ru-RU", RideVoiceUtterance("Направо", true))
            } finally {
                restore()
            }
        }
    }

    private class Tts : OfflineTtsEngine {
        override val isReady = true
        var installed = true
        lateinit var callback: OfflineSpeechListener
        val ids = mutableListOf<String>()
        var stops = 0
        var shutdowns = 0

        override fun setListener(listener: OfflineSpeechListener) { callback = listener }
        override fun setLocale(locale: VoiceLocale): Boolean = installed && locale == VoiceLocale.RU

        override fun speak(
            text: String,
            queueMode: OfflineSpeechQueueMode,
            utteranceId: String,
            networkSynthesisDisabled: Boolean,
        ): Boolean {
            assertTrue(networkSynthesisDisabled)
            ids.add(utteranceId)
            return true
        }

        override fun stop() { stops++ }
        override fun shutdown() { shutdowns++ }
    }
}
