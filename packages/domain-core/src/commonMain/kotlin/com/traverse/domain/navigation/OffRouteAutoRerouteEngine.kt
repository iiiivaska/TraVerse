package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RouteOptimization
import kotlin.math.PI
import kotlin.math.cos

sealed interface OffRouteDecision {
    data object StayOnRoute : OffRouteDecision

    data class PendingOffRoute(val consecutiveCount: Int) : OffRouteDecision

    data class TriggerReroute(
        val remainingWaypoints: List<GeoCoordinate>,
        val preferredOptimization: RouteOptimization,
    ) : OffRouteDecision {
        // INVARIANT: ADR-006 §5.2 — never leak GPS waypoint coordinates in logs or breadcrumbs.
        override fun toString(): String =
            "OffRouteDecision.TriggerReroute(waypoints=${remainingWaypoints.size}, optimization=$preferredOptimization)"
    }

    data class CoolingDown(
        val remainingMs: Long,
        val inFlight: Boolean = false,
    ) : OffRouteDecision
}

/**
 * Deterministic accuracy-aware off-route detector & reroute gate.
 *
 * Prunes already-visited intermediate waypoints so rerouting on a loop or multi-pin route
 * guides the rider to the next unvisited pin instead of collapsing the route straight to finish.
 */
class OffRouteAutoRerouteEngine(
    preferredOptimization: RouteOptimization = RouteOptimization.FASTEST,
) {
    private var preferredOptimization: RouteOptimization = resolveRerouteOptimization(preferredOptimization)
    private var routeWaypoints: List<GeoCoordinate> = emptyList()
    private var waypointAlongRouteMeters: List<Double?> = emptyList()
    private var highestVisitedWaypointIndex: Int = -1

    private var consecutiveOffRouteCount: Int = 0
    private var lastOffRouteAnchor: GeoCoordinate? = null
    private var isRerouteInFlight: Boolean = false
    private var cooldownUntilMs: Long = 0L
    private var consecutiveFailures: Int = 0

    val visitedWaypointIndex: Int
        get() = highestVisitedWaypointIndex

    val inFlight: Boolean
        get() = isRerouteInFlight

    fun setRoute(
        waypoints: List<GeoCoordinate>,
        routePoints: List<GeoCoordinate> = emptyList(),
        preferredOptimization: RouteOptimization? = null,
    ) {
        if (preferredOptimization != null) {
            this.preferredOptimization = resolveRerouteOptimization(preferredOptimization)
        }
        routeWaypoints = waypoints.toList()
        // Origin waypoint (index 0) is already the starting point when a route has >= 2 pins.
        highestVisitedWaypointIndex = if (routeWaypoints.size >= 2) 0 else -1
        waypointAlongRouteMeters = computeMonotonicWaypointAlongMeters(routeWaypoints, routePoints)
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = null
    }

    fun setPreferredOptimization(optimization: RouteOptimization) {
        preferredOptimization = resolveRerouteOptimization(optimization)
    }

    fun reset() {
        routeWaypoints = emptyList()
        waypointAlongRouteMeters = emptyList()
        highestVisitedWaypointIndex = -1
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = null
        isRerouteInFlight = false
        cooldownUntilMs = 0L
        consecutiveFailures = 0
    }

    fun markRerouteStarted() {
        isRerouteInFlight = true
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = null
    }

    fun markRerouteSucceeded(
        nowMs: Long,
        newWaypoints: List<GeoCoordinate>? = null,
        newRoutePoints: List<GeoCoordinate> = emptyList(),
    ) {
        isRerouteInFlight = false
        consecutiveFailures = 0
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = null
        cooldownUntilMs = nowMs + SUCCESS_COOLDOWN_MS
        if (newWaypoints != null) {
            setRoute(waypoints = newWaypoints, routePoints = newRoutePoints)
        }
    }

    fun markRerouteFailed(nowMs: Long) {
        isRerouteInFlight = false
        consecutiveFailures += 1
        consecutiveOffRouteCount = 0
        lastOffRouteAnchor = null
        val backoffMs = if (consecutiveFailures <= 1) INITIAL_FAILURE_BACKOFF_MS else MAX_FAILURE_BACKOFF_MS
        cooldownUntilMs = nowMs + backoffMs
    }

    fun evaluate(
        riderCoordinate: GeoCoordinate,
        crossTrackMeters: Double,
        alongRouteMeters: Double? = null,
        horizontalAccuracyMeters: Double? = null,
        speedMps: Double? = null,
        nowMs: Long,
    ): OffRouteDecision {
        if (!crossTrackMeters.isFinite() || crossTrackMeters < 0.0) {
            return OffRouteDecision.StayOnRoute
        }

        val safeAccuracy = horizontalAccuracyMeters?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val offRouteThreshold = maxOf(BASE_OFF_ROUTE_METERS, ACCURACY_MULTIPLIER * safeAccuracy)

        updateVisitedWaypoints(
            riderCoordinate = riderCoordinate,
            alongRouteMeters = alongRouteMeters,
            isOnRoute = crossTrackMeters <= offRouteThreshold,
        )

        // Return hysteresis immediately clears off-route state once back within 22 m.
        if (crossTrackMeters <= RETURN_HYSTERESIS_METERS) {
            consecutiveOffRouteCount = 0
            lastOffRouteAnchor = null
            return OffRouteDecision.StayOnRoute
        }

        if (isRerouteInFlight) {
            return OffRouteDecision.CoolingDown(remainingMs = 0L, inFlight = true)
        }

        // Hysteresis deadband (22 m .. threshold]: hold pending count without incrementing.
        if (crossTrackMeters <= offRouteThreshold) {
            return if (consecutiveOffRouteCount > 0) {
                OffRouteDecision.PendingOffRoute(consecutiveOffRouteCount)
            } else {
                OffRouteDecision.StayOnRoute
            }
        }

        if (nowMs < cooldownUntilMs) {
            return OffRouteDecision.CoolingDown(remainingMs = cooldownUntilMs - nowMs, inFlight = false)
        }

        val isMoving = speedMps != null && speedMps.isFinite() && speedMps >= MIN_MOVING_SPEED_MPS
        if (!isMoving) {
            return if (consecutiveOffRouteCount > 0) {
                OffRouteDecision.PendingOffRoute(consecutiveOffRouteCount)
            } else {
                OffRouteDecision.StayOnRoute
            }
        }

        if (consecutiveOffRouteCount == 0) {
            consecutiveOffRouteCount = 1
            lastOffRouteAnchor = riderCoordinate
        } else {
            val anchor = lastOffRouteAnchor
            val displacement = if (anchor != null) {
                RouteManeuverExtractor.haversineMeters(
                    anchor.latDeg,
                    anchor.lonDeg,
                    riderCoordinate.latDeg,
                    riderCoordinate.lonDeg,
                )
            } else {
                Double.POSITIVE_INFINITY
            }
            if (displacement >= MIN_FIX_DISPLACEMENT_METERS) {
                consecutiveOffRouteCount += 1
                lastOffRouteAnchor = riderCoordinate
            }
        }

        if (consecutiveOffRouteCount < REQUIRED_CONSECUTIVE_FIXES) {
            return OffRouteDecision.PendingOffRoute(consecutiveOffRouteCount)
        }

        val remaining = buildRemainingWaypoints(riderCoordinate)
        if (remaining.size < 2) {
            return OffRouteDecision.StayOnRoute
        }
        return OffRouteDecision.TriggerReroute(
            remainingWaypoints = remaining,
            preferredOptimization = preferredOptimization,
        )
    }

    fun buildRemainingWaypoints(riderCoordinate: GeoCoordinate): List<GeoCoordinate> {
        if (routeWaypoints.isEmpty()) return emptyList()
        val firstUnvisited = (highestVisitedWaypointIndex + 1).coerceAtMost(routeWaypoints.lastIndex)
        val result = ArrayList<GeoCoordinate>(1 + (routeWaypoints.size - firstUnvisited))
        result.add(riderCoordinate)
        for (idx in firstUnvisited until routeWaypoints.size) {
            val wp = routeWaypoints[idx]
            val prev = result.last()
            val dist = RouteManeuverExtractor.haversineMeters(
                prev.latDeg,
                prev.lonDeg,
                wp.latDeg,
                wp.lonDeg,
            )
            // Keep final destination even if close; deduplicate only overlapping intermediate pins.
            if (dist >= WAYPOINT_DEDUP_METERS || idx == routeWaypoints.lastIndex) {
                result.add(wp)
            }
        }
        return result
    }

    private fun updateVisitedWaypoints(
        riderCoordinate: GeoCoordinate,
        alongRouteMeters: Double?,
        isOnRoute: Boolean,
    ) {
        if (routeWaypoints.size < 2) return
        // Never prune the final destination (lastIndex) so rerouting always keeps a valid target.
        val lastIntermediateIndex = routeWaypoints.lastIndex - 1
        if (highestVisitedWaypointIndex >= lastIntermediateIndex) return

        for (idx in (highestVisitedWaypointIndex + 1)..lastIntermediateIndex) {
            val wp = routeWaypoints[idx]
            val distToPin = RouteManeuverExtractor.haversineMeters(
                riderCoordinate.latDeg,
                riderCoordinate.lonDeg,
                wp.latDeg,
                wp.lonDeg,
            )
            val wpAlong = waypointAlongRouteMeters.getOrNull(idx)
            val hasAlongProgress = alongRouteMeters != null && alongRouteMeters.isFinite() && wpAlong != null
            val passedByAlong = isOnRoute && hasAlongProgress && alongRouteMeters!! >= wpAlong!!
            // Require consistent along-route progress when available so converging loop/out-and-back
            // branches near the start never prematurely visit a future return-leg waypoint.
            val alongConsistent = !hasAlongProgress ||
                alongRouteMeters!! >= (wpAlong!! - WAYPOINT_VISIT_RADIUS_METERS)
            val visitedByProximity = distToPin <= WAYPOINT_VISIT_RADIUS_METERS && alongConsistent

            if (visitedByProximity || passedByAlong) {
                highestVisitedWaypointIndex = idx
            } else {
                // Strictly advance the visited prefix sequentially without skipping unvisited pins.
                break
            }
        }
    }

    private fun computeMonotonicWaypointAlongMeters(
        waypoints: List<GeoCoordinate>,
        routePoints: List<GeoCoordinate>,
    ): List<Double?> {
        if (waypoints.isEmpty() || routePoints.size < 2) {
            return List(waypoints.size) { null }
        }
        val cumDist = DoubleArray(routePoints.size)
        var acc = 0.0
        for (i in 1 until routePoints.size) {
            val seg = RouteManeuverExtractor.haversineMeters(
                routePoints[i - 1].latDeg,
                routePoints[i - 1].lonDeg,
                routePoints[i].latDeg,
                routePoints[i].lonDeg,
            )
            acc += if (seg.isFinite() && seg > 0.0) seg else 0.0
            cumDist[i] = acc
        }

        val result = ArrayList<Double?>(waypoints.size)
        var minAllowedAlong = 0.0
        for (wpIndex in waypoints.indices) {
            val wp = waypoints[wpIndex]
            if (wpIndex == 0) {
                result.add(0.0)
                continue
            }
            if (wpIndex == waypoints.lastIndex) {
                result.add(cumDist.last())
                continue
            }
            val projected = projectMonotonicAlong(
                target = wp,
                routePoints = routePoints,
                cumDist = cumDist,
                minAlongMeters = minAllowedAlong,
            )
            if (projected != null) {
                minAllowedAlong = projected
            }
            result.add(projected)
        }
        return result
    }

    private fun projectMonotonicAlong(
        target: GeoCoordinate,
        routePoints: List<GeoCoordinate>,
        cumDist: DoubleArray,
        minAlongMeters: Double,
    ): Double? {
        val cosLat = cos(target.latDeg * PI / 180.0).coerceAtLeast(1e-6)
        val metersPerDegLon = METERS_PER_DEG_LAT * cosLat
        var bestCross = Double.POSITIVE_INFINITY
        var bestAlong = -1.0

        for (i in 0 until routePoints.lastIndex) {
            val segStart = cumDist[i]
            val segEnd = cumDist[i + 1]
            if (segEnd < minAlongMeters) continue
            val segMeters = segEnd - segStart
            val a = routePoints[i]
            val b = routePoints[i + 1]

            val ax = normalizeDeltaLonDeg(a.lonDeg - target.lonDeg) * metersPerDegLon
            val ay = (a.latDeg - target.latDeg) * METERS_PER_DEG_LAT
            val bx = normalizeDeltaLonDeg(b.lonDeg - target.lonDeg) * metersPerDegLon
            val by = (b.latDeg - target.latDeg) * METERS_PER_DEG_LAT
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            val rawT = if (lenSq > 1e-9) (((-ax) * dx + (-ay) * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val tMin = if (segMeters > 1e-9) ((minAlongMeters - segStart) / segMeters).coerceIn(0.0, 1.0) else 0.0
            val t = rawT.coerceIn(tMin, 1.0)

            val projLat = a.latDeg + (b.latDeg - a.latDeg) * t
            val projLon = normalizeDeltaLonDeg(a.lonDeg + normalizeDeltaLonDeg(b.lonDeg - a.lonDeg) * t)
            val cross = RouteManeuverExtractor.haversineMeters(target.latDeg, target.lonDeg, projLat, projLon)
            if (cross < bestCross) {
                bestCross = cross
                bestAlong = segStart + segMeters * t
            }
        }
        return if (bestAlong >= 0.0) bestAlong else null
    }

    private fun normalizeDeltaLonDeg(deltaLon: Double): Double {
        var d = deltaLon
        if (d > 180.0) d -= 360.0 else if (d < -180.0) d += 360.0
        return d
    }

    companion object {
        const val BASE_OFF_ROUTE_METERS: Double = 35.0
        const val ACCURACY_MULTIPLIER: Double = 1.5
        const val RETURN_HYSTERESIS_METERS: Double = 22.0
        const val REQUIRED_CONSECUTIVE_FIXES: Int = 3
        const val MIN_MOVING_SPEED_MPS: Double = 1.8
        const val MIN_FIX_DISPLACEMENT_METERS: Double = 12.0
        const val WAYPOINT_VISIT_RADIUS_METERS: Double = 60.0
        const val SUCCESS_COOLDOWN_MS: Long = 15_000L
        const val INITIAL_FAILURE_BACKOFF_MS: Long = 30_000L
        const val MAX_FAILURE_BACKOFF_MS: Long = 60_000L

        private const val WAYPOINT_DEDUP_METERS: Double = 5.0
        private const val METERS_PER_DEG_LAT: Double = 111_320.0

        fun resolveRerouteOptimization(optimization: RouteOptimization): RouteOptimization =
            when (optimization) {
                RouteOptimization.FLATTEST -> RouteOptimization.FLATTEST
                RouteOptimization.FASTEST,
                RouteOptimization.MORE_FOG,
                -> RouteOptimization.FASTEST
            }
    }
}
