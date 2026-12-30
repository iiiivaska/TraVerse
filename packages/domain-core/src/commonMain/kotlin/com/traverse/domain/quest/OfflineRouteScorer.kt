package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.ceil

internal class OfflineRouteScorer(
    private val request: OfflineRouteRequest,
    private val snapshot: OfflineRouteSnapshot,
    private val cell: ((GeoCoordinate, Int) -> HexId?)?,
    private val elevation: ((Double, Double) -> Double?)?,
    private val stale: () -> Boolean,
) {
    fun validGeometry(route: Route): List<GeoCoordinate>? {
        if (route.distanceMeters !in 1.0..500_000.0 || route.encodedPolyline.length > MAX_POLYLINE_CHARS ||
            route.maneuvers.size !in 2..MAX_VERTICES
        ) return null
        val points = QuestRouteMetricsCalculator.decodePolyline(route.encodedPolyline, route.polylinePrecision)
        if (points.size !in 2..MAX_VERTICES ||
            QuestRouteMetricsCalculator.encodePolyline(points, route.polylinePrecision) != route.encodedPolyline
        ) return null
        if (!route.maneuvers.first().type.isStart || !route.maneuvers.last().type.isDestination ||
            route.maneuvers.first().beginShapeIndex != 0 ||
            route.maneuvers.last().endShapeIndex != points.lastIndex ||
            route.maneuvers.any { it.endShapeIndex > points.lastIndex || it.type == OdinManeuverType.STEPS_ENTER }
        ) return null

        val end = request.destination ?: request.start
        if (distance(points.first(), request.start) > MAX_SNAP_METERS ||
            distance(points.last(), end) > MAX_SNAP_METERS ||
            (request.destination == null && distance(points.first(), points.last()) > MAX_LOOP_GAP_METERS)
        ) return null
        var length = 0.0
        for (i in 1..points.lastIndex) length += distance(points[i - 1], points[i])
        if (length <= 0.0 || abs(length - route.distanceMeters) > maxOf(10.0, route.distanceMeters * 0.05)) return null
        return points
    }

    suspend fun score(
        route: Route,
        points: List<GeoCoordinate>,
        error: Double,
        waypoints: List<GeoCoordinate>,
        access: RouteAccess,
        reason: BicycleAccessReason?,
    ): OfflineRouteCandidate? {
        val context = currentCoroutineContext()
        val gaps = mutableSetOf<RoutePreviewGap>()
        when (access) {
            RouteAccess.DENIED -> return null
            RouteAccess.UNKNOWN -> gaps.add(RoutePreviewGap.ACCESS)
            RouteAccess.ALLOWED -> Unit
        }
        if (!snapshot.canPredict || cell == null) gaps.add(RoutePreviewGap.DISCOVERIES)
        if (!snapshot.demAvailable || elevation == null) gaps.add(RoutePreviewGap.DEM)
        val samples = ArrayList<GeoCoordinate>(points.size)
        samples.add(points.first())
        for (i in 1..points.lastIndex) {
            context.ensureActive()
            val a = points[i - 1]
            val b = points[i]
            if (!covered(a, b)) gaps.add(RoutePreviewGap.COVERAGE)
            val intervals = ceil(distance(a, b) / SAMPLE_METERS).toInt()
            for (step in 1 until intervals) {
                val t = step.toDouble() / intervals
                val delta = ((b.lonDeg - a.lonDeg + 540.0) % 360.0) - 180.0
                val lon = ((a.lonDeg + delta * t + 540.0) % 360.0) - 180.0
                samples.add(GeoCoordinate(a.latDeg + (b.latDeg - a.latDeg) * t, lon))
            }
            samples.add(b)
        }

        val firstSamples = linkedMapOf<HexId, GeoCoordinate>()
        val metrics = QuestRouteMetricsCalculator.compute(
            routePoints = samples,
            alreadyUnlockedHexIds = snapshot.unlocked,
            cellResolver = { lat, lon ->
                if (stale() || RoutePreviewGap.COVERAGE in gaps || RoutePreviewGap.DISCOVERIES in gaps) null else {
                    val point = GeoCoordinate(lat, lon)
                    val id = cell?.invoke(point, snapshot.h3Resolution)?.takeIf { it.isDiscoveryHex() }
                    if (id == null) gaps.add(RoutePreviewGap.DISCOVERIES)
                    else if (id !in snapshot.unlocked && id !in firstSamples) firstSamples[id] = point
                    id
                }
            },
            elevationResolver = { lat, lon ->
                if (stale() || RoutePreviewGap.DEM in gaps || RoutePreviewGap.COVERAGE in gaps) null else {
                    val meters = elevation?.invoke(lat, lon)?.takeIf { it in -500.0..9_000.0 }
                    if (meters == null) gaps.add(RoutePreviewGap.DEM)
                    meters
                }
            },
            profile = request.bikeProfile,
        )
        if (stale()) return null
        val gain = metrics.elevationGainMeters.takeIf { RoutePreviewGap.DEM !in gaps && metrics.hasDemData }
        if (gain != null && !request.elevation.accepts(gain)) return null
        return OfflineRouteCandidate(
            route.copy(maneuvers = route.maneuvers.toList()),
            metrics.newHexCount.takeIf { gaps.isEmpty() },
            gain,
            error,
            gaps.toSet(),
            if (gain != null) metrics.elevationProfileMeters else emptyList(),
            waypoints.toList(),
            reason,
            previewDirection(points),
            if (gaps.isEmpty()) firstSamples.values.toList() else emptyList(),
        )
    }

    // Intersect the whole segment with the union of pack boxes. A hole can be narrower than the sampling step.
    private fun covered(a: GeoCoordinate, b: GeoCoordinate): Boolean {
        if (abs(a.lonDeg - b.lonDeg) > 180.0) return false
        if (snapshot.coverage.any { it.contains(a) && it.contains(b) }) return true
        val intervals = snapshot.coverage.mapNotNull { box ->
            var start = 0.0
            var end = 1.0
            fun clip(from: Double, to: Double, low: Double, high: Double): Boolean {
                if (from == to) return from in low..high
                val t1 = (low - from) / (to - from)
                val t2 = (high - from) / (to - from)
                start = maxOf(start, minOf(t1, t2))
                end = minOf(end, maxOf(t1, t2))
                return start <= end
            }
            if (clip(a.latDeg, b.latDeg, box.minLat, box.maxLat) &&
                clip(a.lonDeg, b.lonDeg, box.minLon, box.maxLon)
            ) start to end else null
        }.sortedBy { it.first }
        var reached = 0.0
        for ((start, end) in intervals) {
            if (start > reached) return false
            reached = maxOf(reached, end)
        }
        return reached >= 1.0
    }

    private fun distance(a: GeoCoordinate, b: GeoCoordinate) = ExactWaypointRoutePlanner.haversineMeters(a, b)

    private companion object {
        const val MAX_VERTICES = 16_000
        const val MAX_POLYLINE_CHARS = 192_000
        const val MAX_SNAP_METERS = 500.0
        const val MAX_LOOP_GAP_METERS = 5.0
        const val SAMPLE_METERS = 50.0
    }
}
