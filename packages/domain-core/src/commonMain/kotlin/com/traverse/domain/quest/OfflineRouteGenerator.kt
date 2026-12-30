package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.ports.RoutingEnginePort
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

class OfflineRouteGenerator(
    private val routingEngine: RoutingEnginePort,
    private val currentSnapshot: () -> OfflineRouteSnapshot?,
    private val cellResolver: ((GeoCoordinate, Int) -> HexId?)?,
    private val elevationResolver: ((Double, Double) -> Double?)?,
    private val hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
    private val access: (Route) -> RouteAccess = { RouteAccess.UNKNOWN },
) {
    suspend fun generate(request: OfflineRouteRequest): OfflineRouteResult {
        val context = currentCoroutineContext()
        context.ensureActive()
        val snapshot = currentSnapshot() ?: return unavailable(RoutePreviewFailure.NO_GRAPH)
        fun stale(): Boolean {
            context.ensureActive()
            return currentSnapshot() !== snapshot
        }

        if (snapshot.privacy != RoutePreviewPolicy.LOCAL_ONLY) return unavailable(RoutePreviewFailure.PRIVACY)
        if (!request.valid) return unavailable(RoutePreviewFailure.INVALID_REQUEST)
        if (!snapshot.graphUsable) return unavailable(RoutePreviewFailure.NO_GRAPH)
        fun covered(point: GeoCoordinate) = snapshot.coverage.any { it.contains(point) }
        if (!covered(request.start) || request.destination?.let(::covered) == false) {
            return unavailable(RoutePreviewFailure.OUTSIDE_COVERAGE)
        }

        val preferences = RoutingPreferences(
            request.roadPreference,
            if (request.elevation.maximumGainMeters != null && request.elevation.minimumGainMeters == 0.0) {
                RouteOptimization.FLATTEST
            } else {
                RouteOptimization.MORE_FOG
            },
        )
        val search = RouteSearch(request, snapshot, hexCenterResolver?.let { resolve ->
            { id -> if (stale()) null else resolve(id) }
        })
        val scorer = OfflineRouteScorer(request, snapshot, cellResolver, elevationResolver, ::stale)
        val candidates = mutableMapOf<String, OfflineRouteCandidate>()
        val visited = mutableSetOf<List<GeoCoordinate>>()
        var hadRoute = false
        var denied = false
        for (index in 0 until MAX_CALLS) {
            if (stale()) return unavailable(RoutePreviewFailure.STALE)
            val waypoints = search.plan(index) ?: continue
            if (waypoints.size < 2 || !waypoints.all(::covered) || !visited.add(waypoints)) continue
            val alternates = if (waypoints.size == 2) 2 else 0
            if (stale()) return unavailable(RoutePreviewFailure.STALE)
            val routes = if (routingEngine is CheckedBicycleRouting) {
                val checked = routingEngine.computeCheckedRoute(waypoints, request.bikeProfile, preferences)
                if (stale()) return unavailable(RoutePreviewFailure.STALE)
                if (checked == null) continue
                listOf(checked.route to checked.evidence)
            } else {
                val response = routingEngine.computeRouteWithPreferences(
                    waypoints, request.bikeProfile, preferences, alternates,
                )
                if (stale()) return unavailable(RoutePreviewFailure.STALE)
                if (response == null) continue
                (listOf(response.primary) + response.alternates.take(alternates)).map { it to null }
            }
            for ((route, evidence) in routes) {
                if (stale()) return unavailable(RoutePreviewFailure.STALE)
                val verdict = evidence?.verdict ?: access(route)
                if (verdict == RouteAccess.DENIED) {
                    denied = true
                    continue
                }
                val geometry = scorer.validGeometry(route) ?: continue
                if (route === routes.first().first) search.calibrate(route)
                hadRoute = true
                val error = abs(route.distanceMeters - request.targetMeters)
                if (error > request.targetMeters * request.toleranceRatio) continue
                val key = previewShapeKey(geometry)
                val candidate = scorer.score(route, geometry, error, waypoints, verdict, evidence?.reason) ?: continue
                val previous = candidates[key]
                if (previous == null || (RoutePreviewGap.ACCESS in previous.gaps && verdict == RouteAccess.ALLOWED)) {
                    candidates[key] = candidate
                }
            }
        }

        val ranked = candidates.entries.sortedWith(
            compareByDescending<Map.Entry<String, OfflineRouteCandidate>> {
                it.value.gaps.isEmpty()
            }.thenByDescending { RoutePreviewGap.ACCESS !in it.value.gaps }
                .thenByDescending { !request.elevation.constrained || it.value.elevationGainMeters != null }
                .thenByDescending { it.value.estimatedNewHexCount ?: -1 }
                .thenBy { it.value.distanceErrorMeters }
                .thenBy { it.value.gaps.size }
                .thenBy { it.key },
        ).map { it.value }
        if (stale()) return unavailable(RoutePreviewFailure.STALE)
        return when {
            ranked.isEmpty() -> unavailable(
                when {
                    hadRoute -> RoutePreviewFailure.NO_MATCH
                    denied -> RoutePreviewFailure.ACCESS_DENIED
                    else -> RoutePreviewFailure.NO_ROUTABLE_CANDIDATE
                },
            )
            ranked.first().gaps.isEmpty() -> OfflineRouteResult.Ready(snapshot.revision, ranked.takeWhile { it.gaps.isEmpty() })
            else -> OfflineRouteResult.Incomplete(snapshot.revision, ranked)
        }
    }

    private fun unavailable(reason: RoutePreviewFailure) = OfflineRouteResult.Unavailable(reason)

    companion object {
        const val MAX_CALLS = 6
    }
}

private class RouteSearch(
    private val request: OfflineRouteRequest,
    private val snapshot: OfflineRouteSnapshot,
    private val center: ((HexId) -> GeoCoordinate?)?,
) {
    private val seeds = if (center != null) snapshot.seeds else RideableHexSnapshot.EMPTY
    private val knownSeeds: Set<HexId> = if (snapshot.canPredict) {
        seeds.sortedH3Ids.filter { it != 0L }.map(::HexId).filterTo(linkedSetOf()) { it in snapshot.unlocked }
    } else {
        emptySet()
    }
    private var scale = 1.0

    fun calibrate(route: Route) {
        if (request.destination != null || route.distanceMeters <= 0.0) return
        val error = abs(route.distanceMeters - request.targetMeters)
        if (error > request.targetMeters * request.toleranceRatio) {
            scale = (scale * request.targetMeters / route.distanceMeters).coerceIn(
                SmartFogLoopGenerator.CALIBRATION_MIN_SCALE, SmartFogLoopGenerator.CALIBRATION_MAX_SCALE,
            )
        }
    }

    fun plan(index: Int): List<GeoCoordinate>? {
        val start = request.start
        val end = request.destination
        if (end == null) {
            val preset = LoopDistancePreset.entries.minBy { abs(it.targetMeters - request.targetMeters) }
            return SmartFogLoopGenerator.planCandidate(
                riderOrigin = start,
                activePackBBox = null,
                preset = preset,
                strategy = FogLoopStrategy.MAX_NEW_HEXES,
                rideableSnapshot = seeds,
                unlockedHexIds = knownSeeds,
                hexCenterResolver = center ?: { null },
                variantIndex = if (seeds.isEmpty) index * 2 else index,
                radiusScale = scale * request.targetMeters / preset.targetMeters,
            )?.waypoints?.takeIf { it.size >= 3 }
        }
        if (index == 0) return listOf(start, end)
        if (index == 5) {
            if (center == null || seeds.isEmpty) return null
            val detour = ExactWaypointRoutePlanner.findMoreFogViaWaypoint(
                listOf(start, end), seeds, knownSeeds, center, installedPackBBoxes = snapshot.coverage,
            ) ?: return null
            return listOf(start, detour.viaCoordinate, end)
        }
        return listOf(start, viaPoint(start, end, index) ?: return null, end)
    }

    // Two pairs of mirrored guesses on the perpendicular bisector. Only Valhalla determines feasibility.
    private fun viaPoint(a: GeoCoordinate, b: GeoCoordinate, index: Int): GeoCoordinate? {
        val distance = ExactWaypointRoutePlanner.haversineMeters(a, b)
        val midLat = (a.latDeg + b.latDeg) / 2.0
        val deltaLon = wrap(b.lonDeg - a.lonDeg)
        val lonScale = cos(midLat * PI / 180.0).coerceAtLeast(1e-4)
        val ideal = request.targetMeters / 1.2
        val height = sqrt(maxOf(0.0, ideal * ideal - distance * distance)) / 2.0
        val offset = maxOf(height, distance * 0.1) * when (index) {
            1 -> 1.0
            2 -> -1.0
            3 -> 0.55
            else -> -0.55
        }
        val lat = midLat + deltaLon * lonScale * offset / distance
        if (lat !in -90.0..90.0) return null
        return GeoCoordinate(lat, wrap(a.lonDeg + deltaLon / 2.0 - (b.latDeg - a.latDeg) * offset / (distance * lonScale)))
    }

    private fun wrap(value: Double) = ((value + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
}
