@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalObjCName::class)

package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSProcessInfo

@ObjCName(swiftName = "IosGuidancePoint")
public data class IosGuidancePoint(val lat: Double, val lon: Double) {
    override fun toString(): String = "IosGuidancePoint(<redacted>)"
}
@ObjCName(swiftName = "IosGuidanceTurn")
public data class IosGuidanceTurn(
    val code: Int, val begin: Int, val end: Int, val exit: Int, val street: String?,
) {
    override fun toString(): String = "IosGuidanceTurn(<redacted>)"
}

@ObjCName(swiftName = "IosGuidancePath")
public class IosGuidancePath(
    public val id: String,
    public val points: List<IosGuidancePoint>,
    public val turns: List<IosGuidanceTurn>,
    public val meters: Double,
) {
    override fun toString(): String = "IosGuidancePath(<redacted>)"

    internal fun toRoute(): Route? {
        if (points.size < 2 || !meters.isFinite() || meters <= 0 ||
            turns.any { it.begin !in points.indices || it.end !in it.begin..points.lastIndex || it.exit < 0 }
        ) return null
        return runCatching {
            Route(
                UuidV7(id), "Веломаршрут", QuestRouteMetricsCalculator.encodePolyline(points.map { GeoCoordinate(it.lat, it.lon) }),
                distanceMeters = meters, createdAtMs = 0,
                maneuvers = turns.map {
                    RouteManeuver(OdinManeuverType.fromValhallaCode(it.code), it.begin, it.end, it.exit, streetName = it.street)
                },
            )
        }.getOrNull()
    }
}

@ObjCName(swiftName = "IosGuidanceIndexedGraph")
public interface IosGuidanceIndexedGraph {
    public fun isCurrent(): Boolean
    public fun canRetain(): Boolean
    public fun awaitCurrent(): Boolean
    public fun reroute(waypoints: List<IosGuidancePoint>, flat: Boolean): IosGuidancePath?
}

@ObjCName(swiftName = "IosGuidanceHudSink")
public interface IosGuidanceHudSink {
    public fun updateHud(
        generation: Long, status: String, route: List<IosGuidancePoint>,
        direction: String?, distance: String?, instruction: String?, exit: Int,
    )
    public fun updatePublicGuidance(generation: Long, policy: Long, direction: String?, meters: Double)
}

// A single Swift ride owner calls the bridge on main and closes it with its UI runtime.
@ObjCName(swiftName = "IosPhoneGuidanceRuntime")
public class IosPhoneGuidanceRuntime(
    effects: IosPhoneGuidanceEffectSink,
    private val hud: IosGuidanceHudSink,
) {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)
    private val inputs = Channel<PhoneGuidanceInput>(Channel.UNLIMITED)
    private var selected: PhoneGuidanceRoute? = null
    private var graph: PhoneRoutingGraph? = null
    private var source: IosGuidanceIndexedGraph? = null
    private var ride: PhoneGuidanceRide? = null
    private var rideId: String? = null
    private var version: GuidanceRouteVersion? = null
    private var retiredVersion: GuidanceRouteVersion? = null
    private var versionSince = 0L
    private var generation = 0L
    private var renderedRoute: Route? = null
    private var renderedManeuver: UpcomingManeuver? = null
    private var renderedPoints: List<IosGuidancePoint> = emptyList()
    private var policyRevision = 0L

    private val output = IosPhoneGuidanceEffects(effects, object : PhoneGuidanceOutput {
        override fun updateHud(state: PhoneGuidanceHud) {
            if (version !== state.version) {
                version = state.version
                versionSince = elapsedNow()
                generation++
            }
            if (renderedRoute !== state.route) {
                renderedRoute = state.route
                renderedPoints = state.route?.let {
                    QuestRouteMetricsCalculator.decodePolyline(it.encodedPolyline, it.polylinePrecision)
                        .map { point -> IosGuidancePoint(point.latDeg, point.lonDeg) }
                }.orEmpty()
            }
            val next = state.nextManeuver
            renderedManeuver = next
            hud.updateHud(
                generation, state.status.name, renderedPoints, next?.type?.name,
                next?.let { RideLiveTelemetryFormatter.formatManeuverDistanceRu(it.distanceMeters) },
                next?.lockScreenSafeLabel()?.substringAfter(" · "),
                next?.roundaboutExitCount ?: 0,
            )
        }

        override fun updateSystemSummary(state: GuidanceSummary?) = Unit

        override fun updateSystemSummaryFor(version: GuidanceRouteVersion?, policyRevision: Long, state: GuidanceSummary?) {
            if (version !== this@IosPhoneGuidanceRuntime.version || policyRevision != this@IosPhoneGuidanceRuntime.policyRevision) return
            val next = renderedManeuver.takeIf {
                state?.status == GuidanceStatus.GUIDING && version != null && ride != null && sourceIsCurrent()
            }
            val direction = when {
                next == null -> null
                next.roundaboutExitCount > 0 || next.odinType == OdinManeuverType.ROUNDABOUT_ENTER -> "ROUNDABOUT"
                else -> next.type.name
            }
            hud.updatePublicGuidance(generation, policyRevision, direction, next?.distanceMeters ?: 0.0)
        }
        override fun showCue(id: GuidanceCueId, text: String) = Unit
        override fun pulse(id: GuidanceCueId) = Unit
    }, allow = { job.isActive && it !== retiredVersion && sourceIsCurrent() })

    public fun start(
        rideId: String, path: IosGuidancePath, waypoints: List<IosGuidancePoint>, revision: Long, archive: String,
        epoch: String, actorGeneration: Long, profile: String, road: String, flat: Boolean, source: IosGuidanceIndexedGraph,
    ): Boolean {
        if (!job.isActive || this.rideId != null || !source.isCurrent()) return false
        val route = path.toRoute() ?: return false
        val bike = BikeValhallaProfile.entries.firstOrNull { it.storageCode.equals(profile, ignoreCase = true) } ?: return false
        val roadPreference = RoadPreference.entries.firstOrNull { it.storageCode == road } ?: return false
        val binding = PhoneRoutingBinding(
            archive, epoch, actorGeneration, bike,
            RoutingPreferences(roadPreference, if (flat) RouteOptimization.FLATTEST else RouteOptimization.FASTEST),
        )
        val port = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null
            override suspend fun computeRouteWithPreferences(
                waypoints: List<GeoCoordinate>, profile: BikeValhallaProfile, preferences: RoutingPreferences, maxAlternates: Int,
            ): ComputedRouteCandidates? = withContext(Dispatchers.Default) {
                source.reroute(
                    waypoints.map { IosGuidancePoint(it.latDeg, it.lonDeg) },
                    preferences.optimization == RouteOptimization.FLATTEST,
                )?.toRoute()?.let { ComputedRouteCandidates(it) }
            }
        }
        graph = PhoneRoutingGraph(binding) { expected, compute ->
            val session = ride
            suspend fun verified(): Boolean {
                while (session != null && this@IosPhoneGuidanceRuntime.source === source && ride === session) {
                    if (source.isCurrent()) return true
                    if (!source.canRetain() || !withContext(Dispatchers.Default) { source.awaitCurrent() }) return false
                }
                return false
            }
            if (expected != binding || !verified()) PhoneGraphUse.Unknown
            else {
                val result = compute(port)
                if (verified()) PhoneGraphUse.Completed(binding, result) else PhoneGraphUse.Unknown
            }
        }
        selected = PhoneGuidanceRoute(
            route, revision, PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, revision, binding)),
            waypoints.map { GeoCoordinate(it.lat, it.lon) },
        )
        this.rideId = rideId
        this.source = source
        if (policyRevision == 0L) scope.launch {
            // Only retain the session on contention. Admission and every output still require isCurrent.
            PhoneGuidanceAdapter(::elapsedNow, {
                graph.takeIf { ride != null && this@IosPhoneGuidanceRuntime.source?.canRetain() == true }
            }, output, output).run(inputs)
        }
        inputs.trySend(PhoneGuidanceInput.Privacy(true, ++policyRevision))
        resume(rideId)
        return true
    }

    public fun resume(rideId: String) {
        if (this.rideId != rideId || ride != null || source?.canRetain() != true) return
        val route = selected ?: return
        val session = PhoneGuidanceRide()
        ride = session
        inputs.trySend(PhoneGuidanceInput.Start(session, route))
    }

    public fun pause(rideId: String) {
        if (this.rideId != rideId) return
        output.discardDeferredRoute()
        output.invalidateCues()
        val session = ride ?: return
        ride = null
        retiredVersion = version ?: retiredVersion
        version = null
        inputs.trySend(PhoneGuidanceInput.Stop(session))
    }

    public fun revoke(rideId: String) {
        if (this.rideId != rideId) return
        source = null
        pause(rideId)
        inputs.trySend(PhoneGuidanceInput.Privacy(false, ++policyRevision))
    }

    public fun stop(rideId: String) {
        if (this.rideId != rideId) return
        revoke(rideId)
        this.rideId = null
        graph = null
        selected = null
    }

    public fun fix(rideId: String, point: IosGuidancePoint, sampleMs: Long, accuracy: Double, speed: Double) {
        if (this.rideId != rideId || ride == null || sampleMs < versionSince) return
        val current = version ?: return
        inputs.trySend(PhoneGuidanceInput.Fix(current, TrackPoint(
            point.lat, point.lon, sampleMs,
            horizontalAccuracyMeters = accuracy.takeIf { it.isFinite() && it >= 0 },
            speedMps = speed.takeIf { it.isFinite() && it >= 0 },
        ), sampleMs))
    }

    public fun silence() { output.invalidateCues() }

    public fun refresh() {
        output.retryDeferredRoute()
        inputs.trySend(PhoneGuidanceInput.Refresh)
    }

    public fun close() {
        inputs.close()
        scope.cancel()
    }

    private fun elapsedNow(): Long = (NSProcessInfo.processInfo.systemUptime * 1_000.0).toLong()

    private fun sourceIsCurrent(): Boolean = ride != null && source?.isCurrent() == true
}
