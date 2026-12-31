@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.traverse.domain.navigation

import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public data class GuidanceCueId(val version: GuidanceRouteVersion, val sequence: Long)

internal class GuidanceCue(val id: GuidanceCueId, private val utterance: RideVoiceUtterance) {
    val visualText: String get() = utterance.text
    val haptic: Boolean get() = true

    suspend fun playOffline(output: GuidanceOfflineSpeech): Boolean {
        if (!output.hasInstalledVoice(LOCALE_TAG)) return false
        val restore = output.duck(id)
        return try {
            output.speakWithInstalledVoice(id, LOCALE_TAG, utterance)
        } finally {
            restore()
        }
    }

    private companion object {
        const val LOCALE_TAG = "ru-RU"
    }
}

@HiddenFromObjC
public interface GuidanceOfflineSpeech {
    fun hasInstalledVoice(localeTag: String): Boolean

    // Each lease restores only its own ducking when playback completes, fails, or is cancelled.
    fun duck(id: GuidanceCueId): () -> Unit

    // The adapter must keep synthesis on-device even if the installed voice disappears mid-call.
    suspend fun speakWithInstalledVoice(id: GuidanceCueId, localeTag: String, utterance: RideVoiceUtterance): Boolean
}
