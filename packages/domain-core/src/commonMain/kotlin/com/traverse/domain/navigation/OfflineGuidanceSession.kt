@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.traverse.domain.navigation

import kotlin.native.HiddenFromObjC

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

@HiddenFromObjC
public enum class GuidanceStatus {
    STOPPED,
    GRAPH_UNAVAILABLE,
    ROUTE_UNVERIFIED,
    ROUTE_STALE,
    ROUTE_INVALID,
    WAITING_FOR_FIX,
    STALE_FIX,
    GUIDING,
    OFF_ROUTE,
    REROUTING,
    ROUTING_UNAVAILABLE,
    REROUTE_FAILED,
}

internal data class GuidanceRouteOffer(
    val route: Route,
    val revision: Long,
    val graphRevision: Long,
    val verified: Boolean,
    val waypoints: List<GeoCoordinate> = emptyList(),
    val profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    val preferences: RoutingPreferences = RoutingPreferences.DEFAULT,
)

@HiddenFromObjC
public class GuidanceRouteVersion

internal data class GuidanceFix(
    val coordinate: GeoCoordinate,
    val elapsedMs: Long,
    val horizontalAccuracyMeters: Double,
    val speedMps: Double?,
)

@HiddenFromObjC
@ConsistentCopyVisibility
public data class GuidanceSummary internal constructor(val status: GuidanceStatus, val maneuverLabel: String?) {
    public companion object {
        public fun guiding(maneuver: UpcomingManeuver?): GuidanceSummary =
            GuidanceSummary(GuidanceStatus.GUIDING, maneuver?.lockScreenSafeLabel())
    }
}

internal class OfflineGuidanceSession(private val routingEngine: RoutingEnginePort?) {
    private class InstalledRoute(
        val offer: GuidanceRouteOffer,
        val points: List<GeoCoordinate>,
        val maneuvers: List<RouteManeuver>,
        val waypoints: List<GeoCoordinate>,
    ) {
        val version = GuidanceRouteVersion()
        val offRoute = OffRouteAutoRerouteEngine(offer.preferences.optimization).apply { setRoute(waypoints, points) }
        val voice = RideVoiceCueEngine(VoiceLocale.RU)
        var alongMeters: Double? = null
        var cueSequence = 0L
    }

    private var running = false
    private var graphRevision: Long? = null
    private var graphAvailable = false
    private var routeRevision: Long? = null
    private var installed: InstalledRoute? = null
    private var newestFixMs: Long? = null
    private var usableFix: GuidanceFix? = null
    private var demand: OffRouteDecision.TriggerReroute? = null
    private var inFlight: InstalledRoute? = null
    private var currentCue: GuidanceCueId? = null

    val hasPendingReroute: Boolean get() = demand != null

    val version: GuidanceRouteVersion? get() = installed?.version
    val activeRoute: Route? get() = installed?.offer?.route
    var status: GuidanceStatus = GuidanceStatus.STOPPED
        private set
    var nextManeuver: UpcomingManeuver? = null
        private set

    fun start(offer: GuidanceRouteOffer) {
        if (running) return
        running = true
        replaceRoute(offer)
    }

    fun stop() {
        running = false
        installed = null
        routeRevision = null
        newestFixMs = null
        clearPosition()
        status = GuidanceStatus.STOPPED
    }

    // A withdrawn graph epoch cannot be reactivated by a delayed availability callback.
    fun updateGraph(revision: Long, available: Boolean) {
        val previous = graphRevision
        if (previous != null && revision < previous) return
        if (revision == previous && (available || !graphAvailable)) return
        graphRevision = revision
        graphAvailable = available
        if (!running) return
        installed = null
        clearPosition()
        status = if (available) GuidanceStatus.ROUTE_STALE else GuidanceStatus.GRAPH_UNAVAILABLE
    }

    fun replaceRoute(offer: GuidanceRouteOffer) {
        if (!running || routeRevision?.let { offer.revision <= it } == true) return
        routeRevision = offer.revision
        installed = null
        clearPosition()
        status = when {
            !graphAvailable -> GuidanceStatus.GRAPH_UNAVAILABLE
            !offer.verified -> GuidanceStatus.ROUTE_UNVERIFIED
            offer.graphRevision != graphRevision -> GuidanceStatus.ROUTE_STALE
            else -> {
                installed = prepareRoute(offer)
                if (installed == null) GuidanceStatus.ROUTE_INVALID else GuidanceStatus.WAITING_FOR_FIX
            }
        }
    }

    fun onFix(version: GuidanceRouteVersion, fix: GuidanceFix, nowMs: Long): GuidanceCue? {
        val route = installed?.takeIf { it.version === version } ?: return null
        expireFix(nowMs)
        if (!fix.isFresh(nowMs) || newestFixMs?.let { fix.elapsedMs <= it } == true) return null
        newestFixMs = fix.elapsedMs
        if (fix.horizontalAccuracyMeters !in 0.0..MAX_ACCURACY_METERS) {
            clearPosition()
            status = GuidanceStatus.STALE_FIX
            return null
        }
        usableFix = fix
        return applyFix(route, fix, emitCue = true)
    }

    fun expireFix(nowMs: Long) {
        val fix = usableFix ?: return
        if (!fix.isFresh(nowMs)) {
            clearPosition()
            status = GuidanceStatus.STALE_FIX
        }
    }

    fun summary(privacyReady: Boolean): GuidanceSummary? =
        if (running && privacyReady) GuidanceSummary(status, nextManeuver?.lockScreenSafeLabel()) else null

    fun isCurrent(cue: GuidanceCue): Boolean =
        status == GuidanceStatus.GUIDING && cue.id == currentCue

    // The phone serializes calls on its session dispatcher and owns cancellation of this suspend call.
    suspend fun rerouteIfNeeded(nowMs: () -> Long): GuidanceCue? {
        expireFix(nowMs())
        if (inFlight != null) return null
        val route = installed ?: return null
        val request = demand ?: return null
        val engine = routingEngine ?: return null
        demand = null
        inFlight = route
        route.offRoute.markRerouteStarted()
        status = GuidanceStatus.REROUTING
        currentCue = null
        var completed = false
        try {
            val result = try {
                engine.computeRouteWithPreferences(
                    waypoints = request.remainingWaypoints,
                    profile = route.offer.profile,
                    preferences = route.offer.preferences.copy(optimization = request.preferredOptimization),
                )?.primary
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (installed !== route) return null
            val finishedMs = nowMs()
            expireFix(finishedMs)
            if (status == GuidanceStatus.GUIDING) {
                route.offRoute.markRerouteSucceeded(finishedMs)
                completed = true
                return null
            }
            val replacement = result?.let {
                prepareRoute(route.offer.copy(route = it, waypoints = request.remainingWaypoints))
            }
            if (replacement == null) return null
            val fix = usableFix
            demand = null
            installed = replacement
            replacement.offRoute.markRerouteSucceeded(finishedMs)
            status = if (fix == null) GuidanceStatus.STALE_FIX else GuidanceStatus.WAITING_FOR_FIX
            if (fix != null) applyFix(replacement, fix, emitCue = false)
            completed = true
            return if (status == GuidanceStatus.GUIDING) {
                emit(replacement, replacement.voice.onRouteRecalculated())
            } else {
                null
            }
        } finally {
            inFlight = null
            if (!completed && installed === route) {
                demand = null
                route.offRoute.markRerouteFailed(nowMs())
                status = GuidanceStatus.REROUTE_FAILED
            }
        }
    }

    private fun applyFix(route: InstalledRoute, fix: GuidanceFix, emitCue: Boolean): GuidanceCue? {
        val progress = RouteManeuverExtractor.computeProgress(
            fix.coordinate, route.points, route.maneuvers, route.alongMeters,
        ) ?: return null
        val decision = route.offRoute.evaluate(
            riderCoordinate = fix.coordinate,
            crossTrackMeters = progress.crossTrackMeters,
            alongRouteMeters = progress.alongRouteMeters,
            horizontalAccuracyMeters = fix.horizontalAccuracyMeters,
            speedMps = fix.speedMps,
            nowMs = fix.elapsedMs,
        )
        val onRoute = progress.crossTrackMeters <= OffRouteAutoRerouteEngine.BASE_OFF_ROUTE_METERS &&
            decision == OffRouteDecision.StayOnRoute
        nextManeuver = if (onRoute) progress.nextUpcomingManeuver else null
        if (onRoute) {
            demand = null
            route.alongMeters = progress.alongRouteMeters
            status = GuidanceStatus.GUIDING
            if (!emitCue) return null
            return route.voice.evaluateTick(
                progress.alongRouteMeters, progress.crossTrackMeters, route.maneuvers, 0, fix.elapsedMs,
            )?.let { emit(route, it) }
        }

        currentCue = null
        demand = decision as? OffRouteDecision.TriggerReroute
        status = when {
            inFlight === route -> GuidanceStatus.REROUTING
            demand != null && routingEngine == null -> GuidanceStatus.ROUTING_UNAVAILABLE
            status == GuidanceStatus.REROUTE_FAILED && decision is OffRouteDecision.CoolingDown -> status
            else -> GuidanceStatus.OFF_ROUTE
        }
        return null
    }

    private fun clearPosition() {
        currentCue = null
        usableFix = null
        nextManeuver = null
        demand = null
    }

    private fun emit(route: InstalledRoute, utterance: RideVoiceUtterance): GuidanceCue {
        val id = GuidanceCueId(route.version, ++route.cueSequence)
        currentCue = id
        return GuidanceCue(id, utterance)
    }

    private companion object {
        const val MAX_ACCURACY_METERS = OffRouteAutoRerouteEngine.BASE_OFF_ROUTE_METERS
        const val MAX_FIX_AGE_MS = 10_000L

        fun GuidanceFix.isFresh(nowMs: Long): Boolean =
            elapsedMs in 0L..nowMs && nowMs - elapsedMs <= MAX_FIX_AGE_MS

        fun prepareRoute(offer: GuidanceRouteOffer): InstalledRoute? {
            val route = offer.route
            val points = QuestRouteMetricsCalculator.decodePolyline(route.encodedPolyline, route.polylinePrecision)
            if (route.distanceMeters <= 0.0 || points.size < 2 || points.all { it == points.first() } ||
                QuestRouteMetricsCalculator.encodePolyline(points, route.polylinePrecision) != route.encodedPolyline
            ) return null
            val maneuvers = if (route.maneuvers.isEmpty()) {
                RouteManeuverExtractor.extractFromPoints(points)
            } else {
                RouteManeuverExtractor.extractFromOdin(route.maneuvers, points)
                    .ifEmpty { RouteManeuverExtractor.extractFromPoints(points) }
            }
            if (maneuvers.isEmpty()) return null
            val waypoints = offer.waypoints.takeIf { it.size >= 2 }?.toList() ?: listOf(points.first(), points.last())
            return InstalledRoute(offer.copy(waypoints = waypoints), points, maneuvers, waypoints)
        }
    }
}
