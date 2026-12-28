package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class SelectedRouteHex(
    val hexId: HexId,
    val center: GeoCoordinate,
    val isUnexplored: Boolean,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental coordinate or H3 index leaks in logs/exceptions.
    override fun toString(): String = "SelectedRouteHex(<redacted>)"
}

sealed interface HexTapOutcome {
    data class Updated(val selected: List<SelectedRouteHex>) : HexTapOutcome {
        // INVARIANT: ADR-006 §5.2 — redact nested hex/coordinate selections in logs/exceptions.
        override fun toString(): String = "HexTapOutcome.Updated(<redacted>)"
    }

    data class LimitReached(val maxHexes: Int) : HexTapOutcome

    data object OutsideRegionPack : HexTapOutcome

    data object UnresolvableCoordinate : HexTapOutcome
}

object ManualHexRoutePlanner {
    const val MIN_SELECTED_HEXES: Int = 1
    const val MAX_SELECTED_HEXES: Int = 5
    const val WAYPOINT_DEDUP_METERS: Double = 5.0
    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8

    fun toggleHexAtCoordinate(
        tap: GeoCoordinate,
        current: List<SelectedRouteHex>,
        unlockedHexIds: Set<HexId>,
        activePackBBox: RegionBBox?,
        cellResolver: (GeoCoordinate) -> HexId?,
        centerResolver: (HexId) -> GeoCoordinate?,
    ): HexTapOutcome = toggleHexAtCoordinate(
        tap = tap,
        current = current,
        unlockedHexIds = unlockedHexIds,
        installedPackBBoxes = activePackBBox?.let(::listOf) ?: emptyList(),
        cellResolver = cellResolver,
        centerResolver = centerResolver,
    )

    fun toggleHexAtCoordinate(
        tap: GeoCoordinate,
        current: List<SelectedRouteHex>,
        unlockedHexIds: Set<HexId>,
        installedPackBBoxes: List<RegionBBox>,
        cellResolver: (GeoCoordinate) -> HexId?,
        centerResolver: (HexId) -> GeoCoordinate?,
    ): HexTapOutcome {
        val hexId = cellResolver(tap) ?: return HexTapOutcome.UnresolvableCoordinate
        if (current.any { it.hexId == hexId }) {
            return HexTapOutcome.Updated(current.filterNot { it.hexId == hexId })
        }
        if (installedPackBBoxes.isNotEmpty() && installedPackBBoxes.none { it.contains(tap) }) {
            return HexTapOutcome.OutsideRegionPack
        }
        val center = centerResolver(hexId) ?: return HexTapOutcome.UnresolvableCoordinate
        if (installedPackBBoxes.isNotEmpty() && installedPackBBoxes.none { it.contains(center) }) {
            return HexTapOutcome.OutsideRegionPack
        }
        if (current.size >= MAX_SELECTED_HEXES) {
            return HexTapOutcome.LimitReached(MAX_SELECTED_HEXES)
        }
        val added = SelectedRouteHex(
            hexId = hexId,
            center = center,
            isUnexplored = hexId !in unlockedHexIds,
        )
        return HexTapOutcome.Updated(current + added)
    }

    fun buildValhallaWaypoints(
        selected: List<SelectedRouteHex>,
        riderOrigin: GeoCoordinate?,
        activePackBBox: RegionBBox?,
        returnToOrigin: Boolean = false,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): List<GeoCoordinate> {
        if (selected.isEmpty()) return emptyList()

        val effectiveBBoxes = when {
            installedPackBBoxes.isEmpty() && activePackBBox == null -> emptyList()
            installedPackBBoxes.isEmpty() -> listOf(activePackBBox!!)
            activePackBBox == null -> installedPackBBoxes
            activePackBBox in installedPackBBoxes -> installedPackBBoxes
            else -> installedPackBBoxes + activePackBBox
        }

        val inPackRiderOrigin = riderOrigin?.takeIf { origin ->
            effectiveBBoxes.isEmpty() || effectiveBBoxes.any { it.contains(origin) }
        }

        val effectiveOrigin: GeoCoordinate?
        val rawWaypoints = ArrayList<GeoCoordinate>(selected.size + 2)

        when {
            inPackRiderOrigin != null -> {
                effectiveOrigin = inPackRiderOrigin
                rawWaypoints.add(effectiveOrigin)
                for (hex in selected) {
                    rawWaypoints.add(hex.center)
                }
            }

            selected.size == MIN_SELECTED_HEXES -> {
                val targetCenter = selected[0].center
                val matchedBBox = effectiveBBoxes
                    .filter { it.contains(targetCenter) }
                    .minByOrNull { it.areaDeg2 }
                    ?: activePackBBox
                    ?: effectiveBBoxes.firstOrNull()
                effectiveOrigin = matchedBBox?.center
                if (effectiveOrigin != null) {
                    rawWaypoints.add(effectiveOrigin)
                }
                rawWaypoints.add(targetCenter)
            }

            else -> {
                effectiveOrigin = selected.first().center
                for (hex in selected) {
                    rawWaypoints.add(hex.center)
                }
            }
        }

        val deduped = ArrayList<GeoCoordinate>(rawWaypoints.size + 1)
        for (point in rawWaypoints) {
            val previous = deduped.lastOrNull()
            if (previous == null || haversineMeters(previous, point) >= WAYPOINT_DEDUP_METERS) {
                deduped.add(point)
            }
        }

        if (returnToOrigin && effectiveOrigin != null && deduped.size >= 2) {
            if (haversineMeters(deduped.last(), effectiveOrigin) >= WAYPOINT_DEDUP_METERS) {
                deduped.add(effectiveOrigin)
            }
        }

        return deduped
    }

    fun computeMetrics(
        route: Route,
        selectedHexes: List<SelectedRouteHex>,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((GeoCoordinate) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        regionName: String = "Атлас",
        returnToOrigin: Boolean = false,
    ): QuestRouteMetrics {
        val adaptedCellResolver: ((Double, Double) -> HexId?)? = cellResolver?.let { resolver ->
            { lat, lon -> resolver(GeoCoordinate(latDeg = lat, lonDeg = lon)) }
        }
        return QuestRouteMetricsCalculator.compute(
            route = route,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = adaptedCellResolver,
            elevationResolver = elevationResolver,
            profile = profile,
            regionName = regionName,
            sectorTitle = buildManualSectorTitle(selectedHexes.size, returnToOrigin),
        )
    }

    private fun buildManualSectorTitle(hexCount: Int, returnToOrigin: Boolean): String {
        val prefix = if (returnToOrigin) "Петля" else "Маршрут"
        if (hexCount <= 0) return "Ручной $prefix"
        val noun = when {
            hexCount % 100 in 11..14 -> "гексов"
            hexCount % 10 == 1 -> "гекс"
            hexCount % 10 in 2..4 -> "гекса"
            else -> "гексов"
        }
        return "$prefix · $hexCount $noun"
    }

    internal fun haversineMeters(a: GeoCoordinate, b: GeoCoordinate): Double {
        val dLat = (b.latDeg - a.latDeg) * PI / 180.0
        val dLon = (b.lonDeg - a.lonDeg) * PI / 180.0
        val lat1 = a.latDeg * PI / 180.0
        val lat2 = b.latDeg * PI / 180.0
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h))
    }
}
