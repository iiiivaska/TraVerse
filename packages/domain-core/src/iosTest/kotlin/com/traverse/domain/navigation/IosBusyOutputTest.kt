package com.traverse.domain.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IosBusyOutputTest {
    @Test
    fun busyOnSameVersionStillDeliversStaleClearWithoutReplayingTurn() {
        var current = true
        val frames = mutableListOf<PhoneGuidanceHud>()
        val output = object : PhoneGuidanceOutput {
            override fun updateHud(state: PhoneGuidanceHud) { frames += state }
            override fun updateSystemSummary(state: GuidanceSummary?) = Unit
            override fun showCue(id: GuidanceCueId, text: String) = error("No cue")
            override fun pulse(id: GuidanceCueId) = error("No pulse")
        }
        val effects = IosPhoneGuidanceEffects(Sink(), output) { current }
        val version = GuidanceRouteVersion()
        val turn = UpcomingManeuver(1, RouteManeuverType.TURN_RIGHT, alongRouteMeters = 200.0, distanceMeters = 100.0)
        val frame = PhoneGuidanceHud(GuidanceStatus.GUIDING, version, null, turn)
        effects.updateHud(frame)
        assertEquals(turn, frames.single().nextManeuver)
        current = false
        effects.updateHud(frame.copy(status = GuidanceStatus.STALE_FIX, nextManeuver = null))
        assertEquals(listOf(GuidanceStatus.GUIDING, GuidanceStatus.STALE_FIX), frames.map { it.status })
        assertNull(frames.last().route)
        assertNull(frames.last().nextManeuver)
        current = true
        effects.retryDeferredRoute()
        assertEquals(GuidanceStatus.STALE_FIX, frames.last().status)
    }

    private class Sink : IosPhoneGuidanceEffectSink {
        override fun updateRoute(generation: Long, guiding: Boolean) = Unit
        override fun showCue(generation: Long, sequence: Long, text: String) = error("No cue")
        override fun pulse(generation: Long, sequence: Long) = error("No pulse")
        override fun invalidateCues() = Unit
        override fun hasInstalledRussianVoice() = false
        override fun startSpeech(
            generation: Long, sequence: Long, text: String, interruptCurrent: Boolean,
            completion: IosGuidanceSpeechCompletion,
        ): Boolean = error("No speech")
        override fun cancelSpeech(generation: Long, sequence: Long) = Unit
    }
}
