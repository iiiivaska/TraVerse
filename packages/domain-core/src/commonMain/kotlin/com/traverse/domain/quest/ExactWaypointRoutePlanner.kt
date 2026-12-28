package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
data class PlannedWaypoint(
    val id: UuidV7,
    val coordinate: GeoCoordinate,
    val label: String? = null,
) {
    // INVARIANT: ADR-006 §5.2 — zero raw coordinates in logs or crash breadcrumbs.
    override fun toString(): String = "PlannedWaypoint(<redacted>)"
}

@Serializable
enum class RoadPreference(
    val code: Int,
    val storageCode: String,
    val labelRu: String,
) {
    // INVARIANT: codes 0, 1, 2 match C11 ABI tv_route_road_pref_t in packages/offline-routing-core.
    BIKE_PATHS_QUIET(0, "BIKE_PATHS_QUIET", "Велодорожки и тихие"),
    ROADS_FAST(1, "ROADS_FAST", "Автодороги"),
    MIXED_TRAILS(2, "MIXED_TRAILS", "Парки и грунт"),
    ;

    companion object {
        fun fromCode(code: Int): RoadPreference =
            entries.firstOrNull { it.code == code } ?: BIKE_PATHS_QUIET

        fun fromStorageCode(raw: String?): RoadPreference {
            val normalized = raw?.trim()?.uppercase() ?: return BIKE_PATHS_QUIET
            return entries.firstOrNull { it.storageCode == normalized } ?: BIKE_PATHS_QUIET
        }
    }
}

@Serializable
enum class RouteOptimization(
    val code: Int,
    val storageCode: String,
    val labelRu: String,
) {
    // INVARIANT: codes 0, 1, 2 match C11 ABI tv_route_opt_mode_t in packages/offline-routing-core.
    FASTEST(0, "FASTEST", "Быстрее"),
    FLATTEST(1, "FLATTEST", "Плоский"),
    MORE_FOG(2, "MORE_FOG", "Максимум тумана"),
    ;

    companion object {
        fun fromCode(code: Int): RouteOptimization =
            entries.firstOrNull { it.code == code } ?: FASTEST

        fun fromStorageCode(raw: String?): RouteOptimization {
            val normalized = raw?.trim()?.uppercase() ?: return FASTEST
            return entries.firstOrNull { it.storageCode == normalized } ?: FASTEST
        }
    }
}

@Serializable
data class RoutingPreferences(
    val roadPreference: RoadPreference = RoadPreference.BIKE_PATHS_QUIET,
    val optimization: RouteOptimization = RouteOptimization.FASTEST,
) {
    companion object {
        val DEFAULT: RoutingPreferences = RoutingPreferences()
    }
}

sealed interface WaypointEditOutcome {
    data class Updated(val waypoints: List<PlannedWaypoint>) : WaypointEditOutcome {
        // INVARIANT: ADR-006 §5.2 — never dump nested PlannedWaypoint coordinates via List.toString().
        override fun toString(): String = "WaypointEditOutcome.Updated(count=${waypoints.size})"
    }

    data class LimitReached(val maxWaypoints: Int) : WaypointEditOutcome

    data object OutsideRegionPack : WaypointEditOutcome

    data object InvalidCoordinate : WaypointEditOutcome
}

data class WaypointUndoStack(
    val snapshots: List<List<PlannedWaypoint>> = emptyList(),
) {
    val canUndo: Boolean
        get() = snapshots.isNotEmpty()

    val size: Int
        get() = snapshots.size

    fun push(previousWaypoints: List<PlannedWaypoint>): WaypointUndoStack =
        WaypointUndoStack(ExactWaypointRoutePlanner.pushUndoSnapshot(snapshots, previousWaypoints))

    fun pop(): Pair<List<PlannedWaypoint>?, WaypointUndoStack> {
        val (restored, nextStack) = ExactWaypointRoutePlanner.popUndoSnapshot(snapshots)
        return restored to WaypointUndoStack(nextStack)
    }

    fun clear(): WaypointUndoStack = EMPTY

    // INVARIANT: ADR-006 §5.2 — prevent nested coordinate exposure through snapshots.
    override fun toString(): String = "WaypointUndoStack(depth=${snapshots.size})"

    companion object {
        val EMPTY: WaypointUndoStack = WaypointUndoStack()
    }
}

data class FogCorridorViaDetour(
    val insertAfterWaypointIndex: Int,
    val viaCoordinate: GeoCoordinate,
    val viaHexId: HexId,
    val clusterUnexploredCount: Int,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental coordinate or H3 index leaks in logs/exceptions.
    override fun toString(): String = "FogCorridorViaDetour(<redacted>)"
}

data class ExactWaypointRouteEvaluation(
    val route: Route,
    val metrics: QuestRouteMetrics,
    val predictedNewHexIds: Set<HexId>,
    val preferences: RoutingPreferences,
    val usedFogDetourVia: Boolean = false,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental route/hex leaks in logs/exceptions.
    override fun toString(): String = "ExactWaypointRouteEvaluation(<redacted>)"
}

object ExactWaypointRoutePlanner {
    const val MIN_WAYPOINTS: Int = 1
    const val MAX_WAYPOINTS: Int = 8
    const val MAX_UNDO_SNAPSHOTS: Int = 16
    const val WAYPOINT_DEDUP_METERS: Double = 5.0
    const val MIN_HIT_RADIUS_METERS: Double = 12.0
    const val MAX_HIT_RADIUS_METERS: Double = 90.0
    const val DEFAULT_HIT_RADIUS_METERS: Double = 36.0
    const val FLATTEST_ELEVATION_WEIGHT_KM_PER_METER: Double = 0.05
    const val MORE_FOG_MAX_DETOUR_RATIO: Double = 1.30
    const val MORE_FOG_MIN_LEG_METERS: Double = 1_200.0
    const val MORE_FOG_CORRIDOR_WIDTH_RATIO: Double = 0.28
    const val MAX_TVHX_CORRIDOR_SAMPLES: Int = 4_096
    const val WAIT_FOR_SECOND_PIN_HINT_RU: String = "Поставьте ещё точку на карте"

    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8
    private const val METERS_PER_DEG_LAT: Double = 111_320.0
    private const val MAPLIBRE_512_EQUATOR_METERS_PER_PT: Double = 78_271.51696
    private const val HEX_SAMPLING_STEP_METERS: Double = 50.0
    private const val MORE_FOG_SEMI_MAJOR_RATIO: Double = 0.45
    private const val MORE_FOG_ENDPOINT_EXCLUSION_METERS: Double = 200.0
    private const val CORRIDOR_LON_BINS: Int = 5
    private const val CORRIDOR_LAT_BINS: Int = 4

    fun hitRadiusMetersForZoom(
        zoomLevel: Double,
        latitudeDeg: Double,
        touchRadiusPoints: Double = 24.0,
    ): Double {
        if (!zoomLevel.isFinite() || !latitudeDeg.isFinite() || !touchRadiusPoints.isFinite() || touchRadiusPoints <= 0.0) {
            return DEFAULT_HIT_RADIUS_METERS
        }
        val clampedZoom = zoomLevel.coerceIn(0.0, 22.0)
        val cosLat = cos(latitudeDeg.coerceIn(-85.0, 85.0) * PI / 180.0).coerceAtLeast(0.05)
        val metersPerPoint = (MAPLIBRE_512_EQUATOR_METERS_PER_PT * cosLat) / 2.0.pow(clampedZoom)
        return (metersPerPoint * touchRadiusPoints).coerceIn(MIN_HIT_RADIUS_METERS, MAX_HIT_RADIUS_METERS)
    }

    fun isCoordinateCoveredByPacks(
        coordinate: GeoCoordinate,
        activePackBBox: RegionBBox? = null,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): Boolean {
        val effective = resolveEffectivePackBBoxes(activePackBBox, installedPackBBoxes)
        if (effective.isEmpty()) return true
        return effective.any { it.contains(coordinate) }
    }

    private fun resolveEffectivePackBBoxes(
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox>,
    ): List<RegionBBox> = when {
        installedPackBBoxes.isEmpty() && activePackBBox == null -> emptyList()
        installedPackBBoxes.isEmpty() -> listOf(activePackBBox!!)
        activePackBBox == null -> installedPackBBoxes
        activePackBBox in installedPackBBoxes -> installedPackBBoxes
        else -> installedPackBBoxes + activePackBBox
    }

    fun tapMap(
        latDeg: Double,
        lonDeg: Double,
        current: List<PlannedWaypoint>,
        activePackBBox: RegionBBox?,
        hitRadiusMeters: Double = DEFAULT_HIT_RADIUS_METERS,
        label: String? = null,
        nextId: () -> UuidV7,
    ): WaypointEditOutcome {
        if (!isValidWgs84(latDeg, lonDeg)) return WaypointEditOutcome.InvalidCoordinate
        return tapMap(
            tap = GeoCoordinate(latDeg = latDeg, lonDeg = lonDeg),
            current = current,
            activePackBBox = activePackBBox,
            hitRadiusMeters = hitRadiusMeters,
            label = label,
            nextId = nextId,
        )
    }

    fun tapMap(
        latDeg: Double,
        lonDeg: Double,
        current: List<PlannedWaypoint>,
        installedPackBBoxes: List<RegionBBox>,
        hitRadiusMeters: Double = DEFAULT_HIT_RADIUS_METERS,
        label: String? = null,
        nextId: () -> UuidV7,
    ): WaypointEditOutcome {
        if (!isValidWgs84(latDeg, lonDeg)) return WaypointEditOutcome.InvalidCoordinate
        return tapMap(
            tap = GeoCoordinate(latDeg = latDeg, lonDeg = lonDeg),
            current = current,
            installedPackBBoxes = installedPackBBoxes,
            hitRadiusMeters = hitRadiusMeters,
            label = label,
            nextId = nextId,
        )
    }

    fun tapMap(
        tap: GeoCoordinate,
        current: List<PlannedWaypoint>,
        activePackBBox: RegionBBox?,
        hitRadiusMeters: Double = DEFAULT_HIT_RADIUS_METERS,
        label: String? = null,
        nextId: () -> UuidV7,
    ): WaypointEditOutcome = tapMap(
        tap = tap,
        current = current,
        installedPackBBoxes = activePackBBox?.let(::listOf) ?: emptyList(),
        hitRadiusMeters = hitRadiusMeters,
        label = label,
        nextId = nextId,
    )

    fun tapMap(
        tap: GeoCoordinate,
        current: List<PlannedWaypoint>,
        installedPackBBoxes: List<RegionBBox>,
        hitRadiusMeters: Double = DEFAULT_HIT_RADIUS_METERS,
        label: String? = null,
        nextId: () -> UuidV7,
    ): WaypointEditOutcome {
        if (!isValidWgs84(tap.latDeg, tap.lonDeg)) return WaypointEditOutcome.InvalidCoordinate
        if (!isCoordinateCoveredByPacks(tap, activePackBBox = null, installedPackBBoxes = installedPackBBoxes)) {
            return WaypointEditOutcome.OutsideRegionPack
        }

        val effectiveHitRadius = if (hitRadiusMeters.isFinite()) {
            hitRadiusMeters.coerceIn(MIN_HIT_RADIUS_METERS, MAX_HIT_RADIUS_METERS)
        } else {
            DEFAULT_HIT_RADIUS_METERS
        }

        var nearestHitIndex = -1
        var nearestHitDist = Double.POSITIVE_INFINITY
        for (i in current.indices) {
            val dist = haversineMeters(tap, current[i].coordinate)
            if (dist <= effectiveHitRadius && dist < nearestHitDist) {
                nearestHitDist = dist
                nearestHitIndex = i
            }
        }
        if (nearestHitIndex >= 0) {
            val hitId = current[nearestHitIndex].id
            return WaypointEditOutcome.Updated(current.filterNot { it.id == hitId })
        }

        if (current.size >= MAX_WAYPOINTS) {
            return WaypointEditOutcome.LimitReached(MAX_WAYPOINTS)
        }

        val normalizedLabel = label?.trim()?.takeIf { it.isNotEmpty() }
        val added = PlannedWaypoint(
            id = nextId(),
            coordinate = tap,
            label = normalizedLabel,
        )
        return WaypointEditOutcome.Updated(current + added)
    }

    fun moveWaypoint(
        waypointId: UuidV7,
        newLatDeg: Double,
        newLonDeg: Double,
        current: List<PlannedWaypoint>,
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): WaypointEditOutcome {
        if (!isValidWgs84(newLatDeg, newLonDeg)) return WaypointEditOutcome.InvalidCoordinate
        return moveWaypoint(
            waypointId = waypointId,
            newCoordinate = GeoCoordinate(latDeg = newLatDeg, lonDeg = newLonDeg),
            current = current,
            activePackBBox = activePackBBox,
            installedPackBBoxes = installedPackBBoxes,
        )
    }

    fun moveWaypoint(
        waypointId: UuidV7,
        newCoordinate: GeoCoordinate,
        current: List<PlannedWaypoint>,
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): WaypointEditOutcome {
        if (!isValidWgs84(newCoordinate.latDeg, newCoordinate.lonDeg)) {
            return WaypointEditOutcome.InvalidCoordinate
        }
        if (!isCoordinateCoveredByPacks(newCoordinate, activePackBBox, installedPackBBoxes)) {
            return WaypointEditOutcome.OutsideRegionPack
        }
        var found = false
        val updated = current.map { pin ->
            if (pin.id == waypointId) {
                found = true
                pin.copy(coordinate = newCoordinate)
            } else {
                pin
            }
        }
        return WaypointEditOutcome.Updated(if (found) updated else current)
    }

    fun removeWaypoint(
        waypointId: UuidV7,
        current: List<PlannedWaypoint>,
    ): WaypointEditOutcome.Updated =
        WaypointEditOutcome.Updated(current.filterNot { it.id == waypointId })

    fun pushUndoSnapshot(
        undoStack: List<List<PlannedWaypoint>>,
        snapshot: List<PlannedWaypoint>,
    ): List<List<PlannedWaypoint>> {
        val next = ArrayList<List<PlannedWaypoint>>(minOf(undoStack.size + 1, MAX_UNDO_SNAPSHOTS))
        val dropCount = (undoStack.size + 1 - MAX_UNDO_SNAPSHOTS).coerceAtLeast(0)
        for (i in dropCount until undoStack.size) {
            next.add(undoStack[i])
        }
        next.add(snapshot.toList())
        return next
    }

    fun popUndoSnapshot(
        undoStack: List<List<PlannedWaypoint>>,
    ): Pair<List<PlannedWaypoint>?, List<List<PlannedWaypoint>>> {
        if (undoStack.isEmpty()) return null to undoStack
        return undoStack.last() to undoStack.dropLast(1)
    }

    fun buildValhallaWaypoints(
        waypoints: List<PlannedWaypoint>,
        riderOrigin: GeoCoordinate? = null,
        activePackBBox: RegionBBox? = null,
        returnToOrigin: Boolean = false,
        viewportOrigin: GeoCoordinate? = null,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): List<GeoCoordinate> {
        if (waypoints.isEmpty()) return emptyList()

        val inPackRiderOrigin = riderOrigin?.takeIf { origin ->
            isValidWgs84(origin.latDeg, origin.lonDeg) &&
                isCoordinateCoveredByPacks(origin, activePackBBox, installedPackBBoxes)
        }
        val inPackViewportOrigin = viewportOrigin?.takeIf { origin ->
            isValidWgs84(origin.latDeg, origin.lonDeg) &&
                isCoordinateCoveredByPacks(origin, activePackBBox, installedPackBBoxes)
        }

        val effectiveOrigin: GeoCoordinate
        val rawWaypoints = ArrayList<GeoCoordinate>(waypoints.size + 2)

        when {
            inPackRiderOrigin != null -> {
                effectiveOrigin = inPackRiderOrigin
                rawWaypoints.add(effectiveOrigin)
                for (pin in waypoints) {
                    rawWaypoints.add(pin.coordinate)
                }
            }

            waypoints.size >= 2 -> {
                // INVARIANT: Pin 1 is Start when riderOrigin is absent/out-of-pack; NEVER force activePackBBox.center.
                effectiveOrigin = waypoints.first().coordinate
                for (pin in waypoints) {
                    rawWaypoints.add(pin.coordinate)
                }
            }

            inPackViewportOrigin != null -> {
                effectiveOrigin = inPackViewportOrigin
                rawWaypoints.add(effectiveOrigin)
                rawWaypoints.add(waypoints[0].coordinate)
            }

            else -> return emptyList()
        }

        val deduped = ArrayList<GeoCoordinate>(rawWaypoints.size + 1)
        for (point in rawWaypoints) {
            val previous = deduped.lastOrNull()
            if (previous == null || haversineMeters(previous, point) >= WAYPOINT_DEDUP_METERS) {
                deduped.add(point)
            }
        }
        if (deduped.size < 2) return emptyList()

        if (returnToOrigin && haversineMeters(deduped.last(), effectiveOrigin) >= WAYPOINT_DEDUP_METERS) {
            deduped.add(effectiveOrigin)
        }
        return deduped
    }

    fun predictNewHexIds(
        route: Route,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
    ): Set<HexId> {
        if (cellResolver == null) return emptySet()
        val decoded = QuestRouteMetricsCalculator.decodePolyline(route.encodedPolyline, route.polylinePrecision)
        return predictNewHexIds(
            routePoints = decoded,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
        )
    }

    fun predictNewHexIds(
        routePoints: List<GeoCoordinate>,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
    ): Set<HexId> {
        if (cellResolver == null) return emptySet()
        val validPoints = routePoints.filter { isValidWgs84(it.latDeg, it.lonDeg) }
        if (validPoints.size < 2) return emptySet()

        val predicted = LinkedHashSet<HexId>()
        for (idx in validPoints.indices) {
            val pt = validPoints[idx]
            cellResolver(pt.latDeg, pt.lonDeg)?.let { hexId ->
                if (hexId !in alreadyUnlockedHexIds) predicted.add(hexId)
            }
            if (idx + 1 < validPoints.size) {
                val next = validPoints[idx + 1]
                val segDist = haversineMeters(pt, next)
                if (segDist.isFinite() && segDist > HEX_SAMPLING_STEP_METERS) {
                    val steps = minOf(200, floor(segDist / HEX_SAMPLING_STEP_METERS).toInt())
                    for (step in 1..steps) {
                        val t = step.toDouble() / (steps + 1).toDouble()
                        val lat = pt.latDeg + (next.latDeg - pt.latDeg) * t
                        val lon = pt.lonDeg + (next.lonDeg - pt.lonDeg) * t
                        cellResolver(lat, lon)?.let { hexId ->
                            if (hexId !in alreadyUnlockedHexIds) predicted.add(hexId)
                        }
                    }
                }
            }
        }
        return predicted
    }

    fun flattestScore(distanceKm: Double, elevationGainMeters: Double): Double {
        val safeDist = if (distanceKm.isFinite() && distanceKm >= 0.0) distanceKm else 0.0
        val safeGain = if (elevationGainMeters.isFinite() && elevationGainMeters >= 0.0) elevationGainMeters else 0.0
        return safeDist + FLATTEST_ELEVATION_WEIGHT_KM_PER_METER * safeGain
    }

    fun findMoreFogViaWaypoint(
        valhallaWaypoints: List<GeoCoordinate>,
        rideableSnapshot: RideableHexSnapshot,
        alreadyUnlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        activePackBBox: RegionBBox? = null,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): FogCorridorViaDetour? {
        if (valhallaWaypoints.size < 2 || rideableSnapshot.isEmpty) return null

        var longestIdx = -1
        var longestMeters = 0.0
        for (i in 0 until valhallaWaypoints.lastIndex) {
            val d = haversineMeters(valhallaWaypoints[i], valhallaWaypoints[i + 1])
            if (d > longestMeters) {
                longestMeters = d
                longestIdx = i
            }
        }
        if (longestIdx < 0 || longestMeters < MORE_FOG_MIN_LEG_METERS) return null

        val legStart = valhallaWaypoints[longestIdx]
        val legEnd = valhallaWaypoints[longestIdx + 1]
        val midLat = (legStart.latDeg + legEnd.latDeg) * 0.5
        val dLonLeg = normalizeDeltaLon(legEnd.lonDeg - legStart.lonDeg)
        val midLon = normalizeLon(legStart.lonDeg + dLonLeg * 0.5)
        val cosMidLat = cos(midLat * PI / 180.0).coerceAtLeast(1e-4)

        val ax = normalizeDeltaLon(legStart.lonDeg - midLon) * cosMidLat * METERS_PER_DEG_LAT
        val ay = (legStart.latDeg - midLat) * METERS_PER_DEG_LAT
        val bx = normalizeDeltaLon(legEnd.lonDeg - midLon) * cosMidLat * METERS_PER_DEG_LAT
        val by = (legEnd.latDeg - midLat) * METERS_PER_DEG_LAT
        val vx = bx - ax
        val vy = by - ay
        val planarLen = sqrt(vx * vx + vy * vy)
        if (!planarLen.isFinite() || planarLen < MORE_FOG_MIN_LEG_METERS * 0.5) return null

        val ux = vx / planarLen
        val uy = vy / planarLen
        val px = -uy
        val py = ux

        val semiMajor = longestMeters * MORE_FOG_SEMI_MAJOR_RATIO
        val semiMinor = longestMeters * MORE_FOG_CORRIDOR_WIDTH_RATIO
        val totalBins = CORRIDOR_LON_BINS * CORRIDOR_LAT_BINS

        val binCounts = IntArray(totalBins)
        val binSumS = DoubleArray(totalBins)
        val binSumT = DoubleArray(totalBins)

        data class CorridorCell(
            val hexId: HexId,
            val center: GeoCoordinate,
            val s: Double,
            val t: Double,
            val binIndex: Int,
        )

        val corridorCells = ArrayList<CorridorCell>()
        val count = rideableSnapshot.size
        val stride = maxOf(1, (count + MAX_TVHX_CORRIDOR_SAMPLES - 1) / MAX_TVHX_CORRIDOR_SAMPLES)

        var idx = 0
        while (idx < count) {
            val raw = rideableSnapshot.sortedH3Ids[idx]
            if (raw != 0L) {
                val hexId = HexId(raw)
                if (hexId !in alreadyUnlockedHexIds) {
                    val center = hexCenterResolver(hexId)
                    if (center != null && isCoordinateCoveredByPacks(center, activePackBBox, installedPackBBoxes)) {
                        val cx = normalizeDeltaLon(center.lonDeg - midLon) * cosMidLat * METERS_PER_DEG_LAT
                        val cy = (center.latDeg - midLat) * METERS_PER_DEG_LAT
                        val s = cx * ux + cy * uy
                        val t = cx * px + cy * py
                        val ellipseValue = (s / semiMajor) * (s / semiMajor) + (t / semiMinor) * (t / semiMinor)
                        if (ellipseValue <= 1.0 &&
                            haversineMeters(center, legStart) >= MORE_FOG_ENDPOINT_EXCLUSION_METERS &&
                            haversineMeters(center, legEnd) >= MORE_FOG_ENDPOINT_EXCLUSION_METERS
                        ) {
                            val lonBin = (((s + semiMajor) / (2.0 * semiMajor)) * CORRIDOR_LON_BINS)
                                .toInt()
                                .coerceIn(0, CORRIDOR_LON_BINS - 1)
                            val latBin = (((t + semiMinor) / (2.0 * semiMinor)) * CORRIDOR_LAT_BINS)
                                .toInt()
                                .coerceIn(0, CORRIDOR_LAT_BINS - 1)
                            val binIdx = lonBin * CORRIDOR_LAT_BINS + latBin
                            binCounts[binIdx] += 1
                            binSumS[binIdx] += s
                            binSumT[binIdx] += t
                            corridorCells.add(CorridorCell(hexId, center, s, t, binIdx))
                        }
                    }
                }
            }
            idx += stride
        }

        if (corridorCells.isEmpty()) return null

        var bestBin = -1
        var bestCount = 0
        var bestAbsT = -1.0
        for (bin in 0 until totalBins) {
            val c = binCounts[bin]
            if (c <= 0) continue
            val meanAbsT = abs(binSumT[bin] / c.toDouble())
            if (c > bestCount || (c == bestCount && meanAbsT > bestAbsT)) {
                bestCount = c
                bestAbsT = meanAbsT
                bestBin = bin
            }
        }
        if (bestBin < 0) return null

        val targetS = binSumS[bestBin] / bestCount.toDouble()
        val targetT = binSumT[bestBin] / bestCount.toDouble()
        var chosen: CorridorCell? = null
        var bestDistSq = Double.POSITIVE_INFINITY
        for (cell in corridorCells) {
            if (cell.binIndex != bestBin) continue
            val ds = cell.s - targetS
            val dt = cell.t - targetT
            val dSq = ds * ds + dt * dt
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                chosen = cell
            }
        }
        val winner = chosen ?: return null
        return FogCorridorViaDetour(
            insertAfterWaypointIndex = longestIdx,
            viaCoordinate = winner.center,
            viaHexId = winner.hexId,
            clusterUnexploredCount = bestCount,
        )
    }

    fun evaluateRoute(
        route: Route,
        preferences: RoutingPreferences = RoutingPreferences.DEFAULT,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        regionName: String = "Атлас",
        waypointCount: Int = 0,
        returnToOrigin: Boolean = false,
        usedFogDetourVia: Boolean = false,
    ): ExactWaypointRouteEvaluation {
        val decodedPoints = QuestRouteMetricsCalculator.decodePolyline(
            encoded = route.encodedPolyline,
            precision = route.polylinePrecision,
        )
        val metrics = QuestRouteMetricsCalculator.compute(
            routePoints = decodedPoints,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = profile,
            regionName = regionName,
            sectorTitle = buildWaypointSectorTitle(waypointCount, returnToOrigin),
        )
        val predictedNewHexIds = predictNewHexIds(
            routePoints = decodedPoints,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
        )
        return ExactWaypointRouteEvaluation(
            route = route,
            metrics = metrics,
            predictedNewHexIds = predictedNewHexIds,
            preferences = preferences,
            usedFogDetourVia = usedFogDetourVia,
        )
    }

    fun selectBestCandidate(
        candidates: ComputedRouteCandidates,
        preferences: RoutingPreferences,
        detourCandidate: Route? = null,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        regionName: String = "Атлас",
        waypointCount: Int = 0,
        returnToOrigin: Boolean = false,
    ): ExactWaypointRouteEvaluation {
        val primaryEval = evaluateRoute(
            route = candidates.primary,
            preferences = preferences,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = profile,
            regionName = regionName,
            waypointCount = waypointCount,
            returnToOrigin = returnToOrigin,
            usedFogDetourVia = false,
        )

        return when (preferences.optimization) {
            RouteOptimization.FASTEST -> primaryEval

            RouteOptimization.FLATTEST -> {
                val primaryDistMeters = effectiveDistanceMeters(primaryEval)
                var best = primaryEval
                var bestScore = flattestScore(
                    distanceKm = effectiveDistanceKm(primaryEval),
                    elevationGainMeters = primaryEval.metrics.elevationGainMeters,
                )
                for (alt in candidates.alternates) {
                    val eval = evaluateRoute(
                        route = alt,
                        preferences = preferences,
                        alreadyUnlockedHexIds = alreadyUnlockedHexIds,
                        cellResolver = cellResolver,
                        elevationResolver = elevationResolver,
                        profile = profile,
                        regionName = regionName,
                        waypointCount = waypointCount,
                        returnToOrigin = returnToOrigin,
                        usedFogDetourVia = false,
                    )
                    if (primaryDistMeters > 0.0 && effectiveDistanceMeters(eval) <= 0.0) continue
                    val score = flattestScore(
                        distanceKm = effectiveDistanceKm(eval),
                        elevationGainMeters = eval.metrics.elevationGainMeters,
                    )
                    if (score < bestScore) {
                        bestScore = score
                        best = eval
                    }
                }
                best
            }

            RouteOptimization.MORE_FOG -> {
                val primaryDistMeters = effectiveDistanceMeters(primaryEval)
                val maxAllowedDistMeters = if (primaryDistMeters > 0.0) {
                    primaryDistMeters * MORE_FOG_MAX_DETOUR_RATIO
                } else {
                    Double.POSITIVE_INFINITY
                }

                val pool = ArrayList<ExactWaypointRouteEvaluation>(1 + candidates.alternates.size + 1)
                pool.add(primaryEval)
                for (alt in candidates.alternates) {
                    pool.add(
                        evaluateRoute(
                            route = alt,
                            preferences = preferences,
                            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
                            cellResolver = cellResolver,
                            elevationResolver = elevationResolver,
                            profile = profile,
                            regionName = regionName,
                            waypointCount = waypointCount,
                            returnToOrigin = returnToOrigin,
                            usedFogDetourVia = false,
                        ),
                    )
                }
                if (detourCandidate != null) {
                    pool.add(
                        evaluateRoute(
                            route = detourCandidate,
                            preferences = preferences,
                            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
                            cellResolver = cellResolver,
                            elevationResolver = elevationResolver,
                            profile = profile,
                            regionName = regionName,
                            waypointCount = waypointCount,
                            returnToOrigin = returnToOrigin,
                            usedFogDetourVia = true,
                        ),
                    )
                }

                var best = primaryEval
                var bestNewHexCount = primaryEval.metrics.newHexCount
                var bestDistMeters = primaryDistMeters
                for (i in 1 until pool.size) {
                    val eval = pool[i]
                    val distMeters = effectiveDistanceMeters(eval)
                    if ((primaryDistMeters > 0.0 && distMeters <= 0.0) || distMeters > maxAllowedDistMeters) {
                        continue
                    }
                    val hexCount = eval.metrics.newHexCount
                    if (hexCount > bestNewHexCount ||
                        (hexCount == bestNewHexCount && distMeters < bestDistMeters)
                    ) {
                        best = eval
                        bestNewHexCount = hexCount
                        bestDistMeters = distMeters
                    }
                }
                best
            }
        }
    }

    suspend fun planRoute(
        waypoints: List<PlannedWaypoint>,
        routingEngine: RoutingEnginePort,
        riderOrigin: GeoCoordinate? = null,
        viewportOrigin: GeoCoordinate? = null,
        activePackBBox: RegionBBox? = null,
        returnToOrigin: Boolean = false,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        preferences: RoutingPreferences = RoutingPreferences.DEFAULT,
        regionName: String = "Атлас",
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        rideableSnapshot: RideableHexSnapshot? = null,
        hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
        cellResolver: ((Double, Double) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): ExactWaypointRouteEvaluation? {
        val valhallaWaypoints = buildValhallaWaypoints(
            waypoints = waypoints,
            riderOrigin = riderOrigin,
            activePackBBox = activePackBBox,
            returnToOrigin = returnToOrigin,
            viewportOrigin = viewportOrigin,
            installedPackBBoxes = installedPackBBoxes,
        )
        if (valhallaWaypoints.size < 2) return null

        val maxAlternates = when (preferences.optimization) {
            RouteOptimization.FASTEST -> 0
            RouteOptimization.FLATTEST, RouteOptimization.MORE_FOG ->
                if (valhallaWaypoints.size == 2) 2 else 0
        }

        val candidates = routingEngine.computeRouteWithPreferences(
            waypoints = valhallaWaypoints,
            profile = profile,
            preferences = preferences,
            maxAlternates = maxAlternates,
        ) ?: return null

        val detourRoute = if (preferences.optimization == RouteOptimization.MORE_FOG &&
            rideableSnapshot != null &&
            !rideableSnapshot.isEmpty &&
            hexCenterResolver != null
        ) {
            val detour = findMoreFogViaWaypoint(
                valhallaWaypoints = valhallaWaypoints,
                rideableSnapshot = rideableSnapshot,
                alreadyUnlockedHexIds = alreadyUnlockedHexIds,
                hexCenterResolver = hexCenterResolver,
                activePackBBox = activePackBBox,
                installedPackBBoxes = installedPackBBoxes,
            )
            if (detour != null) {
                val detourWaypoints = ArrayList<GeoCoordinate>(valhallaWaypoints.size + 1)
                for (i in valhallaWaypoints.indices) {
                    detourWaypoints.add(valhallaWaypoints[i])
                    if (i == detour.insertAfterWaypointIndex) {
                        detourWaypoints.add(detour.viaCoordinate)
                    }
                }
                routingEngine.computeRouteWithPreferences(
                    waypoints = detourWaypoints,
                    profile = profile,
                    preferences = preferences,
                    maxAlternates = 0,
                )?.primary
            } else {
                null
            }
        } else {
            null
        }

        return selectBestCandidate(
            candidates = candidates,
            preferences = preferences,
            detourCandidate = detourRoute,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = profile,
            regionName = regionName,
            waypointCount = waypoints.size,
            returnToOrigin = returnToOrigin,
        )
    }

    private fun effectiveDistanceMeters(eval: ExactWaypointRouteEvaluation): Double =
        if (eval.metrics.distanceMeters > 0.0) eval.metrics.distanceMeters else eval.route.distanceMeters

    private fun effectiveDistanceKm(eval: ExactWaypointRouteEvaluation): Double =
        effectiveDistanceMeters(eval) / 1_000.0

    private fun buildWaypointSectorTitle(waypointCount: Int, returnToOrigin: Boolean): String {
        val prefix = if (returnToOrigin) "Петля" else "Маршрут"
        if (waypointCount <= 0) return "Свой $prefix"
        val noun = when {
            waypointCount % 100 in 11..14 -> "точек"
            waypointCount % 10 == 1 -> "точка"
            waypointCount % 10 in 2..4 -> "точки"
            else -> "точек"
        }
        return "$prefix · $waypointCount $noun"
    }

    private fun isValidWgs84(latDeg: Double, lonDeg: Double): Boolean =
        latDeg.isFinite() && lonDeg.isFinite() && latDeg in -90.0..90.0 && lonDeg in -180.0..180.0

    private fun normalizeDeltaLon(deltaLon: Double): Double {
        var d = deltaLon
        while (d > 180.0) d -= 360.0
        while (d < -180.0) d += 360.0
        return d
    }

    private fun normalizeLon(lon: Double): Double =
        ((lon + 540.0) % 360.0) - 180.0

    internal fun haversineMeters(a: GeoCoordinate, b: GeoCoordinate): Double {
        val dLat = (b.latDeg - a.latDeg) * PI / 180.0
        val dLon = (b.lonDeg - a.lonDeg) * PI / 180.0
        val lat1 = a.latDeg * PI / 180.0
        val lat2 = b.latDeg * PI / 180.0
        val sinLat = sin(dLat * 0.5)
        val sinLon = sin(dLon * 0.5)
        val h = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h))
    }
}
