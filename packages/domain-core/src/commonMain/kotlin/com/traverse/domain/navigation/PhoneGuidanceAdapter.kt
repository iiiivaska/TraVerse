@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public class PhoneGuidanceAdapter(
    private val clock: () -> Long,
    private val currentGraph: () -> PhoneRoutingGraph?,
    private val output: PhoneGuidanceOutput,
    private val speech: GuidanceOfflineSpeech? = null,
) {
    // The phone runs one driver on its serial dispatcher and closes or cancels it with phone ownership.
    suspend fun run(inputs: ReceiveChannel<PhoneGuidanceInput>): Unit = coroutineScope {
        Driver(this).run(inputs)
    }

    private inner class Driver(private val scope: CoroutineScope) {
        private var graph: PhoneRoutingGraph? = null
        private var graphRevision = 0L
        private var rejectedGraph: PhoneRoutingBinding? = null
        private var selectionRevision: Long? = null
        private var selectionRouteId: UuidV7? = null
        private var installationRevision = 0L
        private var ride: PhoneGuidanceRide? = null
        private var privacy = PhoneGuidanceInput.Privacy(ready = false, revision = Long.MIN_VALUE)
        private var lastHud: PhoneGuidanceHud? = null
        private var lastSummary: GuidanceSummary? = null
        private var lastSummaryPolicyRevision: Long? = null
        private var reroute: Job? = null
        private var playback: Job? = null

        private val session = OfflineGuidanceSession(object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
                error("Guidance requires the admitted routing profile")

            override suspend fun computeRouteWithPreferences(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
                maxAlternates: Int,
            ): ComputedRouteCandidates? {
                val revision = graphRevision
                val version = sessionVersion()
                refreshGraph()
                val bound = graph ?: return null
                if (revision != graphRevision || version !== sessionVersion() || profile != bound.binding.profile) {
                    return null
                }
                render()
                val use = try {
                    bound.actor.use(bound.binding) { engine ->
                        engine.computeRouteWithPreferences(waypoints, profile, preferences, maxAlternates)
                    }
                } finally {
                    refreshGraph()
                }
                if (graphRevision != revision || sessionVersion() !== version) return null
                if (use !is PhoneGraphUse.Completed || use.binding != bound.binding) {
                    rejectedGraph = bound.binding
                    refreshGraph()
                    return null
                }
                return use.result
            }
        })

        suspend fun run(inputs: ReceiveChannel<PhoneGuidanceInput>) {
            try {
                render()
                while (select<Boolean> {
                    inputs.onReceiveCatching { input ->
                        input.exceptionOrNull()?.let { throw it }
                        input.getOrNull()?.let(::receive)
                        !input.isClosed
                    }
                    reroute?.onJoin {
                        reroute = null
                        true
                    }
                }) {
                    if (reroute == null && session.hasPendingReroute) {
                        val policy = privacy
                        reroute = scope.launch {
                            val cue = session.rerouteIfNeeded(clock)
                            refreshGraph()
                            render(cue.takeIf { policy == privacy })
                        }
                    }
                }
            } finally {
                session.stop()
                reroute?.cancel()
                playback?.cancel()
                render()
            }
        }

        private fun receive(input: PhoneGuidanceInput) {
            val previousVersion = session.version
            refreshGraph()
            val cue = when (input) {
                is PhoneGuidanceInput.Start -> {
                    if (ride == null) {
                        ride = input.ride
                        install(input.route, start = true)
                    } else if (ride === input.ride && session.version == null) {
                        install(input.route, start = false)
                    }
                    null
                }
                is PhoneGuidanceInput.Replace -> {
                    if (ride === input.ride) install(input.route, start = false)
                    null
                }
                is PhoneGuidanceInput.Stop -> {
                    if (ride === input.ride) {
                        ride = null
                        selectionRevision = null
                        selectionRouteId = null
                        session.stop()
                    }
                    null
                }
                is PhoneGuidanceInput.Fix -> session.onFix(
                    input.version,
                    GuidanceFix(
                        GeoCoordinate(input.point.latDeg, input.point.lonDeg),
                        input.elapsedMs,
                        input.point.horizontalAccuracyMeters ?: Double.NaN,
                        input.point.speedMps,
                    ),
                    clock(),
                )
                is PhoneGuidanceInput.Privacy -> {
                    if (input.revision > privacy.revision) {
                        privacy = input
                        playback?.cancel()
                        output.invalidateCues()
                    }
                    null
                }
                PhoneGuidanceInput.Refresh -> null
            }
            session.expireFix(clock())
            if (previousVersion !== session.version) reroute?.cancel()
            render(cue)
        }

        private fun install(selection: PhoneGuidanceRoute, start: Boolean) {
            val latest = selectionRevision
            if (latest != null && selection.revision < latest) return
            if (selection.revision == latest &&
                (selection.route.id != selectionRouteId || session.version != null)
            ) return
            selectionRevision = selection.revision
            selectionRouteId = selection.route.id
            val binding = graph?.binding
            val link = (selection.admission as? PhoneRouteAdmission.Verified)?.link
            val verified = link != null && link.binding == binding &&
                link.routeId == selection.route.id && link.routeRevision == selection.revision
            val offer = GuidanceRouteOffer(
                route = selection.route,
                revision = ++installationRevision,
                graphRevision = graphRevision,
                verified = verified,
                waypoints = selection.waypoints,
                profile = binding?.profile ?: BikeValhallaProfile.CITY,
                preferences = binding?.preferences ?: RoutingPreferences.DEFAULT,
            )
            if (start) session.start(offer) else session.replaceRoute(offer)
        }

        private fun refreshGraph() {
            val observed = currentGraph()?.takeUnless { it.binding == rejectedGraph }
            if (observed?.binding == graph?.binding && observed?.actor === graph?.actor) return
            graph = observed
            session.updateGraph(++graphRevision, available = observed != null)
        }

        private fun sessionVersion(): GuidanceRouteVersion? = session.version

        private fun render(cue: GuidanceCue? = null) {
            val hud = PhoneGuidanceHud(session.status, session.version, session.activeRoute, session.nextManeuver)
            val previous = lastHud
            if (previous != hud) {
                lastHud = hud
                output.updateHud(hud)
            }

            val summary = if (hud.status == GuidanceStatus.GUIDING) session.summary(privacy.ready) else null
            if (previous == null || previous.version !== hud.version || lastSummary != summary ||
                lastSummaryPolicyRevision != privacy.revision
            ) {
                lastSummary = summary
                lastSummaryPolicyRevision = privacy.revision
                output.updateSystemSummaryFor(hud.version, privacy.revision, summary)
            }

            if (previous?.version !== hud.version || hud.status != GuidanceStatus.GUIDING) playback?.cancel()
            if (cue == null || !session.isCurrent(cue)) return
            output.showCue(cue.id, cue.visualText)
            if (cue.haptic) output.pulse(cue.id)
            val voice = speech ?: return
            val previousPlayback = playback
            previousPlayback?.cancel()
            playback = scope.launch {
                previousPlayback?.join()
                refreshGraph()
                session.expireFix(clock())
                if (session.isCurrent(cue)) {
                    try {
                        cue.playOffline(voice)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The visual and haptic cues have already been delivered.
                    }
                } else {
                    render()
                }
            }
        }
    }
}
