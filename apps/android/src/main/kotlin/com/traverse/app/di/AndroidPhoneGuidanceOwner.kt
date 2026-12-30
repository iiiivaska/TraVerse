package com.traverse.app.di

import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.app.ui.io.RideVoiceAnnouncing
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.GuidanceCueId
import com.traverse.domain.navigation.GuidanceOfflineSpeech
import com.traverse.domain.navigation.GuidanceRouteVersion
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.GuidanceSummary
import com.traverse.domain.navigation.PhoneGuidanceAdapter
import com.traverse.domain.navigation.PhoneGuidanceHud
import com.traverse.domain.navigation.PhoneGuidanceInput
import com.traverse.domain.navigation.PhoneGuidanceOutput
import com.traverse.domain.navigation.PhoneGuidanceRide
import com.traverse.domain.navigation.PhoneGuidanceRoute
import com.traverse.domain.navigation.PhoneRouteAdmission
import com.traverse.domain.navigation.PhoneRoutingGraph
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal class AndroidVerifiedGuidanceRoute(
    val selection: PhoneGuidanceRoute,
    val graph: PhoneRoutingGraph,
    val state: () -> IndexedGraphState,
    val awaitCurrent: suspend () -> Boolean,
) {
    fun stillCurrent(): Boolean = state() == IndexedGraphState.CURRENT
}

internal data class AndroidGuidanceHud(val rideId: UuidV7, val guidance: PhoneGuidanceHud?) {
    override fun toString(): String = "AndroidGuidanceHud(status=${guidance?.status})"
}

internal data class AndroidGuidanceSummaryKey(
    val rideId: UuidV7,
    val version: GuidanceRouteVersion,
    val actorGeneration: Long,
    val policyEpoch: Long,
) {
    override fun toString(): String = "AndroidGuidanceSummaryKey(<redacted>)"
}

internal data class AndroidRideGuidanceSummary(
    val key: AndroidGuidanceSummaryKey,
    val guidance: GuidanceSummary,
) {
    override fun toString(): String = "AndroidRideGuidanceSummary(<redacted>)"
}

internal class AndroidRideVoiceOwnership(private val legacy: RideVoiceAnnouncing) : RideVoiceAnnouncing {
    @Volatile
    var phoneOwnsVoice = false
        private set

    @Synchronized
    fun claimForPhone() {
        if (phoneOwnsVoice) return
        phoneOwnsVoice = true
        legacy.stopAndAbandonFocus()
    }

    @Synchronized
    fun releasePhone() { phoneOwnsVoice = false }

    @Synchronized
    override fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale) {
        if (!phoneOwnsVoice) legacy.speak(utterance, locale)
    }

    @Synchronized
    override fun stopAndAbandonFocus() = legacy.stopAndAbandonFocus()

    @Synchronized
    override fun shutdown() = legacy.shutdown()
}

internal class AndroidPhoneGuidanceOwner(
    private val rides: StateFlow<ActiveRideHudUiState>,
    private val privacyStates: StateFlow<PrivacyZoneUiState>,
    private val clock: () -> Long,
    private val voiceOwnership: AndroidRideVoiceOwnership,
) {
    private class ManagedRide(
        val id: UuidV7,
        var proof: AndroidVerifiedGuidanceRoute,
        var privacyEpoch: Long,
    ) {
        var session: PhoneGuidanceRide? = null
        var cancelled = false
        var pendingHud: PhoneGuidanceHud? = null
    }

    private val rechecks = Channel<ManagedRide>(Channel.CONFLATED)
    private val inputs = Channel<PhoneGuidanceInput>(Channel.UNLIMITED)
    private val display = MutableStateFlow<AndroidGuidanceHud?>(null)
    private val systemDisplay = MutableStateFlow<AndroidRideGuidanceSummary?>(null)
    private val closed = AtomicBoolean(false)
    private var held: ManagedRide? = null
    private var starting = false
    private var policy = privacyStates.value
    private var policyEpoch = 0L
    private var versionSinceMs = 0L
    private var running = false
    private var revokeEffects: () -> Unit = {}

    val hud: StateFlow<AndroidGuidanceHud?> = display
    val systemSummary: StateFlow<AndroidRideGuidanceSummary?> = systemDisplay

    fun currentSystemSummary(): AndroidRideGuidanceSummary? =
        systemDisplay.value?.takeIf { it.key == currentSystemKey() }

    // The FGS location callback, Compose actions and driver are serialized on Main.
    fun start(scope: CoroutineScope, bindEffects: (PhoneGuidanceOutput) -> AndroidPhoneGuidanceEffectsBinding) {
        if (running || closed.get()) return
        running = true
        inputs.trySend(PhoneGuidanceInput.Privacy(policyReady(), ++policyEpoch))
        scope.launch {
            val effects = bindEffects(object : PhoneGuidanceOutput {
                override fun updateHud(state: PhoneGuidanceHud) {
                    val ride = held ?: return
                    ride.pendingHud = null
                    if (state.route != null) {
                        when (availability(ride)) {
                            IndexedGraphState.CHANGED -> return withdrawRoute(ride)
                            IndexedGraphState.BUSY -> {
                                ride.pendingHud = state
                                revokeOutput()
                                return
                            }
                            IndexedGraphState.CURRENT -> Unit
                        }
                    }
                    if (display.value?.guidance?.version !== state.version) versionSinceMs = clock()
                    if (systemDisplay.value?.key?.version !== state.version || state.status != GuidanceStatus.GUIDING) {
                        systemDisplay.value = null
                    }
                    display.value = AndroidGuidanceHud(ride.id, state)
                }

                override fun updateSystemSummary(state: GuidanceSummary?) {
                    if (state == null) systemDisplay.value = null
                }

                override fun updateSystemSummaryFor(
                    version: GuidanceRouteVersion?,
                    policyRevision: Long,
                    state: GuidanceSummary?,
                ) {
                    if (policyRevision != policyEpoch || version == null ||
                        version !== display.value?.guidance?.version
                    ) return
                    val key = currentSystemKey()
                    systemDisplay.value = if (key != null && state?.status == GuidanceStatus.GUIDING) {
                        AndroidRideGuidanceSummary(key, state)
                    } else {
                        null
                    }
                }
                override fun showCue(id: GuidanceCueId, text: String) {
                    val ride = held ?: return
                    when (availability(ride)) {
                        IndexedGraphState.BUSY -> revokeOutput()
                        IndexedGraphState.CHANGED -> withdrawRoute(ride)
                        IndexedGraphState.CURRENT -> Unit
                    }
                }
                override fun pulse(id: GuidanceCueId) = Unit
            })
            revokeEffects = effects.output::invalidateCues
            val recheck = launch {
                for (ride in rechecks) {
                    if (held !== ride) continue
                    val proof = ride.proof
                    val session = ride.session ?: continue
                    val current = proof.awaitCurrent()
                    if (held !== ride || ride.session !== session || ride.proof !== proof) continue
                    if (!current) {
                        withdrawRoute(ride)
                    } else {
                        ride.pendingHud?.let(effects.output::updateHud)
                        inputs.trySend(PhoneGuidanceInput.Refresh)
                    }
                }
            }
            val lifecycle = launch {
                combine(rides, privacyStates) { _, _ -> Unit }.collect { synchronize() }
            }
            val refresh = launch {
                while (true) {
                    delay(1_000)
                    if (held != null) {
                        synchronize()
                        inputs.trySend(PhoneGuidanceInput.Refresh)
                    }
                }
            }
            try {
                PhoneGuidanceAdapter(clock, ::retainedGraph, effects.output, effects.speech).run(inputs)
            } finally {
                recheck.cancel()
                lifecycle.cancel()
                refresh.cancel()
                effects.close()
                revokeEffects = {}
                display.value = null
                systemDisplay.value = null
                voiceOwnership.releasePhone()
                running = false
            }
        }
    }

    suspend fun startVerified(proof: AndroidVerifiedGuidanceRoute, startRecording: suspend () -> Boolean): Boolean {
        synchronize()
        if (closed.get() || !running || starting || held != null || !policyReady() || !verified(proof)) return false
        val epoch = policyEpoch
        val previousRideId = rides.value.activeRideId
        starting = true
        voiceOwnership.claimForPhone()
        try {
            if (!startRecording()) return false
            val state = rides.value
            val rideId = state.activeRideId ?: return false
            if (state.activeRoute?.id != proof.selection.route.id || !state.isRideActive) return false
            held = ManagedRide(rideId, proof, epoch)
            display.value = AndroidGuidanceHud(rideId, null)
            synchronize()
            return true
        } finally {
            starting = false
            if (held == null) {
                val state = rides.value
                val id = state.activeRideId
                if (id != null && id != previousRideId && state.isRideActive && state.activeRoute?.id == proof.selection.route.id) {
                    held = ManagedRide(id, proof, epoch).apply { cancelled = true }
                    display.value = AndroidGuidanceHud(id, null)
                } else {
                    voiceOwnership.releasePhone()
                }
            }
        }
    }

    fun replaceVerified(rideId: UuidV7, proof: AndroidVerifiedGuidanceRoute): Boolean {
        synchronize()
        val ride = held?.takeIf { it.id == rideId } ?: return false
        if (closed.get() || !policyReady() || !verified(proof) || proof.selection.revision <= ride.proof.selection.revision) {
            return false
        }
        revokeOutput()
        ride.pendingHud = null
        ride.proof = proof
        ride.privacyEpoch = policyEpoch
        ride.cancelled = false
        display.value = AndroidGuidanceHud(ride.id, null)
        val session = ride.session
        if (session != null) inputs.trySend(PhoneGuidanceInput.Replace(session, proof.selection))
        else synchronize()
        return true
    }

    fun acceptFix(rideId: UuidV7, point: TrackPoint, elapsedMs: Long) {
        synchronize()
        val ride = held?.takeIf { it.id == rideId && it.session != null } ?: return
        if (availability(ride) != IndexedGraphState.CURRENT || elapsedMs < versionSinceMs) return
        val version = display.value?.takeIf { it.rideId == ride.id }?.guidance?.version ?: return
        inputs.trySend(PhoneGuidanceInput.Fix(version, point, elapsedMs))
    }

    fun close() {
        closed.set(true)
        systemDisplay.value = null
        inputs.close()
    }

    private fun currentSystemKey(): AndroidGuidanceSummaryKey? {
        val ride = held?.takeIf { it.session != null } ?: return null
        val published = display.value?.takeIf { it.rideId == ride.id }?.guidance ?: return null
        val version = published.version?.takeIf { published.status == GuidanceStatus.GUIDING } ?: return null
        if (availability(ride) != IndexedGraphState.CURRENT) return null
        val binding = ride.proof.graph.binding
        return AndroidGuidanceSummaryKey(ride.id, version, binding.actorGeneration, policyEpoch)
    }

    private fun revokeOutput() {
        systemDisplay.value = null
        revokeEffects()
    }

    private fun synchronize() {
        val livePolicy = privacyStates.value
        if (policy.zones != livePolicy.zones || policyReady(policy) != policyReady(livePolicy)) {
            policy = livePolicy
            revokeOutput()
            inputs.trySend(PhoneGuidanceInput.Privacy(policyReady(), ++policyEpoch))
        }
        val ride = held ?: return
        val state = rides.value
        if (state.activeRideId != ride.id || !state.isRideActive) {
            stop(ride)
            held = null
            display.value = null
            voiceOwnership.releasePhone()
            return
        }
        if (state.phase != RideRecordingPhase.RECORDING || state.isAutoPaused ||
            ride.cancelled || !policyReady() || ride.privacyEpoch != policyEpoch
        ) {
            stop(ride)
            return
        }
        if (ride.session == null) {
            val session = PhoneGuidanceRide()
            ride.session = session
            inputs.trySend(PhoneGuidanceInput.Start(session, ride.proof.selection))
        } else if (availability(ride) == IndexedGraphState.CHANGED) {
            withdrawRoute(ride)
        }
    }

    private fun withdrawRoute(ride: ManagedRide) {
        ride.pendingHud = null
        revokeOutput()
        // Keep ownership until the recording ends, otherwise the HUD can fall back to the legacy route.
        if (display.value?.guidance?.route != null) display.value = AndroidGuidanceHud(ride.id, null)
        inputs.trySend(PhoneGuidanceInput.Refresh)
    }

    private fun stop(ride: ManagedRide) {
        val session = ride.session ?: return
        ride.session = null
        ride.pendingHud = null
        revokeOutput()
        display.value = AndroidGuidanceHud(ride.id, null)
        inputs.trySend(PhoneGuidanceInput.Stop(session))
    }

    // A busy mutex preserves the existing session only. Fixes, cues and new routes require CURRENT.
    private fun retainedGraph(): PhoneRoutingGraph? {
        val ride = held ?: return null
        return ride.proof.graph.takeUnless { availability(ride) == IndexedGraphState.CHANGED }
    }

    private fun availability(ride: ManagedRide): IndexedGraphState {
        val state = rides.value
        val privacy = privacyStates.value
        if (closed.get() || held !== ride || state.activeRideId != ride.id ||
            state.phase != RideRecordingPhase.RECORDING || state.isAutoPaused || ride.cancelled ||
            privacy.zones != policy.zones || !policyReady(privacy) || ride.privacyEpoch != policyEpoch
        ) return IndexedGraphState.CHANGED
        return ride.proof.state().also {
            if (it == IndexedGraphState.BUSY) rechecks.trySend(ride)
        }
    }

    private fun policyReady(state: PrivacyZoneUiState = policy): Boolean =
        state.hasLoaded && !state.isLoading && !state.isSaving && state.errorMessage == null

    private fun verified(proof: AndroidVerifiedGuidanceRoute): Boolean {
        val link = (proof.selection.admission as? PhoneRouteAdmission.Verified)?.link ?: return false
        return link.routeId == proof.selection.route.id && link.routeRevision == proof.selection.revision &&
            link.binding == proof.graph.binding && proof.stillCurrent()
    }
}

internal class AndroidPhoneGuidanceEffectsBinding(
    val output: PhoneGuidanceOutput,
    val speech: GuidanceOfflineSpeech?,
    val close: () -> Unit,
)
