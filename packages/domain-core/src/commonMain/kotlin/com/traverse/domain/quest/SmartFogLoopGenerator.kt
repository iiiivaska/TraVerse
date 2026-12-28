package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.territory.HexNeighborResolver
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
enum class LoopDistancePreset(
    val targetKm: Int,
    val targetMeters: Double,
    val chipLabelRu: String,
) {
    SHORT_15_KM(targetKm = 15, targetMeters = 15_000.0, chipLabelRu = "15 КМ"),
    MEDIUM_30_KM(targetKm = 30, targetMeters = 30_000.0, chipLabelRu = "30 КМ"),
    LONG_50_KM(targetKm = 50, targetMeters = 50_000.0, chipLabelRu = "50 КМ"),
}

@Serializable
enum class FogLoopStrategy(
    val labelRu: String,
    val shortTagRu: String,
) {
    MAX_NEW_HEXES(labelRu = "Максимум гексов", shortTagRu = "МАКС. ТУМАН"),
    FAST_RECON(labelRu = "Быстрая разведка", shortTagRu = "РАЗВЕДКА"),
}

/** Read-only snapshot of rideable H3 Res 10 cells from an installed Region Pack's TVHX index. */
class RideableHexSnapshot(
    val sortedH3Ids: LongArray,
    val elevationsMeters: ShortArray,
) {
    init {
        require(sortedH3Ids.size == elevationsMeters.size) {
            "sortedH3Ids (${sortedH3Ids.size}) and elevationsMeters (${elevationsMeters.size}) must match"
        }
    }

    val size: Int
        get() = sortedH3Ids.size

    val isEmpty: Boolean
        get() = sortedH3Ids.isEmpty()

    fun containsCell(rawH3: Long): Boolean = binarySearchIndex(rawH3) >= 0

    fun elevationOrNull(rawH3: Long): Int? {
        val idx = binarySearchIndex(rawH3)
        if (idx < 0) return null
        val raw = elevationsMeters[idx].toInt()
        return if (isValidElevationMeters(raw)) raw else null
    }

    private fun binarySearchIndex(rawH3: Long): Int {
        val target = rawH3.toULong()
        var lo = 0
        var hi = sortedH3Ids.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val midVal = sortedH3Ids[mid].toULong()
            when {
                midVal < target -> lo = mid + 1
                midVal > target -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    override fun toString(): String = "RideableHexSnapshot(count=${sortedH3Ids.size})"

    companion object {
        const val SRTM_VOID_ELEVATION_M: Int = -32768
        private const val MIN_VALID_ELEVATION_M: Int = -500
        private const val MAX_VALID_ELEVATION_M: Int = 9_000

        val EMPTY: RideableHexSnapshot = RideableHexSnapshot(LongArray(0), ShortArray(0))

        internal fun isValidElevationMeters(elevationMeters: Int): Boolean =
            elevationMeters != SRTM_VOID_ELEVATION_M &&
                elevationMeters in MIN_VALID_ELEVATION_M..MAX_VALID_ELEVATION_M
    }
}

data class SmartFogLoopCandidate(
    val waypoints: List<GeoCoordinate>,
    val anchorHexIds: List<HexId>,
    val sectorIndex: Int,
    val sectorTitleRu: String,
    val preset: LoopDistancePreset,
    val strategy: FogLoopStrategy,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental waypoint or H3 index leaks in logs/exceptions.
    override fun toString(): String = "SmartFogLoopCandidate(<redacted>)"
}

data class SmartFogLoopResult(
    val route: Route,
    val metrics: QuestRouteMetrics,
    val candidate: SmartFogLoopCandidate,
    val distanceErrorRatio: Double,
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental route/coordinate leaks in logs/exceptions.
    override fun toString(): String = "SmartFogLoopResult(<redacted>)"
}

data class SectorFogScore(
    val sectorIndex: Int,
    val centerBearingDeg: Double,
    val sectorTitleRu: String,
    val score: Double,
    val unexploredSampleCount: Int,
    val frontierSampleCount: Int,
)

object SmartFogLoopGenerator {
    const val SECTOR_COUNT: Int = 12
    const val MAX_SCORING_SAMPLES: Int = 4_096
    const val FRONTIER_EXPANSION_BONUS: Double = 0.75
    const val FRONTIER_PROXIMITY_METERS: Double = 1_200.0
    const val FAST_RECON_SLOPE_PENALTY_PER_METER: Double = 0.015
    const val PRIMARY_SNAP_RADIUS_METERS: Double = 900.0
    const val FALLBACK_SNAP_RADIUS_METERS: Double = 1_200.0
    const val WAYPOINT_DEDUP_METERS: Double = 250.0
    const val CALIBRATION_ERROR_THRESHOLD: Double = 0.18
    const val CALIBRATION_MIN_SCALE: Double = 0.55
    const val CALIBRATION_MAX_SCALE: Double = 1.65

    private const val CIRCUITY_MAX_NEW_HEXES: Double = 1.36
    private const val CIRCUITY_FAST_RECON: Double = 1.28
    private const val PETAL_3_PERIMETER_UNIT: Double = 3.15
    private const val TEARDROP_2_PERIMETER_UNIT: Double = 2.84
    private const val CLOVER_4_PERIMETER_UNIT: Double = 4.60
    private const val BBOX_SAFETY_MARGIN_FRACTION: Double = 0.08
    private const val MAX_BBOX_SAFETY_MARGIN_METERS: Double = 400.0
    private const val DEFLECTION_STEP_DEG: Double = 15.0
    private const val MIN_WING_CLEARANCE_FRACTION: Double = 0.65
    private const val MIN_ANCHOR_CLEARANCE_FRACTION: Double = 0.45
    private const val RADIAL_BAND_MIN_FACTOR: Double = 0.35
    private const val RADIAL_BAND_MAX_FACTOR: Double = 1.30
    private const val MIN_CELL_WEIGHT: Double = 0.05
    private const val MAX_UNLOCKED_PROXIMITY_SAMPLES: Int = 256
    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8
    private const val METERS_PER_DEG_LAT: Double = 111_320.0

    private val sectorTitlesRu: List<String> = listOf(
        "Северная петля",
        "Северо-северо-восточная петля",
        "Восточно-северо-восточная петля",
        "Восточная петля",
        "Восточно-юго-восточная петля",
        "Юго-юго-восточная петля",
        "Южная петля",
        "Юго-юго-западная петля",
        "Западно-юго-западная петля",
        "Западная петля",
        "Западно-северо-западная петля",
        "Северо-северо-западная петля",
    )

    private data class SampledRideableCell(
        val rawH3: Long,
        val hexId: HexId,
        val center: GeoCoordinate,
        val elevationMeters: Int?,
        val isUnlocked: Boolean,
    )

    private data class SafeBBoxBounds(
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
    ) {
        val center: GeoCoordinate
            get() = GeoCoordinate(
                latDeg = (minLat + maxLat) * 0.5,
                lonDeg = (minLon + maxLon) * 0.5,
            )

        fun clamp(coord: GeoCoordinate): GeoCoordinate = GeoCoordinate(
            latDeg = coord.latDeg.coerceIn(minLat, maxLat),
            lonDeg = coord.lonDeg.coerceIn(minLon, maxLon),
        )
    }

    private data class LoopGeometryPlan(
        val sectorCenterDeg: Double,
        val anchorAnglesDeg: List<Double>,
        val anchorRadiiMeters: List<Double>,
        val promotedToClover: Boolean,
    )

    private fun resolveEffectiveBBoxes(
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox>,
    ): List<RegionBBox> = when {
        installedPackBBoxes.isEmpty() && activePackBBox == null -> emptyList()
        installedPackBBoxes.isEmpty() -> listOf(activePackBBox!!)
        activePackBBox == null -> installedPackBBoxes
        activePackBBox in installedPackBBoxes -> installedPackBBoxes
        else -> installedPackBBoxes + activePackBBox
    }

    private fun resolveBBoxForOrigin(
        origin: GeoCoordinate,
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox>,
    ): RegionBBox? {
        val effective = resolveEffectiveBBoxes(activePackBBox, installedPackBBoxes)
        if (effective.isEmpty()) return null
        val containing = effective.filter { it.contains(origin) }
        if (containing.isNotEmpty()) {
            // Prefer the largest containing pack (e.g. oblast over nested city) so 15/30/50 km loops aren't artificially clipped.
            return containing.maxByOrNull { it.areaDeg2 }
        }
        return effective.minWithOrNull(
            compareBy<RegionBBox> { haversineMeters(origin, it.clamp(origin)) }
                .thenBy { haversineMeters(origin, it.center) },
        )
    }

    fun resolveOrigin(
        riderOrigin: GeoCoordinate?,
        activePackBBox: RegionBBox?,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): GeoCoordinate? {
        val effective = resolveEffectiveBBoxes(activePackBBox, installedPackBBoxes)
        if (riderOrigin == null) return (activePackBBox ?: effective.firstOrNull())?.center
        if (effective.isEmpty()) return riderOrigin
        if (effective.any { it.contains(riderOrigin) }) return riderOrigin
        val nearest = effective.minWith(
            compareBy<RegionBBox> { haversineMeters(riderOrigin, it.clamp(riderOrigin)) }
                .thenBy { haversineMeters(riderOrigin, it.center) },
        )
        return safeBoundsFor(nearest).clamp(riderOrigin)
    }

    fun rankSectors(
        origin: GeoCoordinate,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        rideableSnapshot: RideableHexSnapshot,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)? = null,
        neighborResolver: HexNeighborResolver? = null,
        activePackBBox: RegionBBox? = null,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): List<SectorFogScore> {
        val resolvedBBox = resolveBBoxForOrigin(origin, activePackBBox, installedPackBBoxes)
        val sampledCells = sampleRideableCells(
            rideableSnapshot = rideableSnapshot,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
        )
        return scoreSectors(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            neighborResolver = neighborResolver,
        )
    }

    fun planCandidate(
        riderOrigin: GeoCoordinate?,
        activePackBBox: RegionBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        rideableSnapshot: RideableHexSnapshot,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)? = null,
        neighborResolver: HexNeighborResolver? = null,
        variantIndex: Int = 0,
        radiusScale: Double = 1.0,
        rankedSectorOffset: Int = 0,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): SmartFogLoopCandidate? {
        val origin = resolveOrigin(riderOrigin, activePackBBox, installedPackBBoxes) ?: return null
        val resolvedBBox = resolveBBoxForOrigin(origin, activePackBBox, installedPackBBoxes)
        val sampledCells = sampleRideableCells(
            rideableSnapshot = rideableSnapshot,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
        )
        val ranked = scoreSectors(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            neighborResolver = neighborResolver,
        )
        val chosenIndex = positiveMod(variantIndex + rankedSectorOffset, ranked.size)
        val chosenSector = ranked[chosenIndex]
        return buildCandidateForSector(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            sector = chosenSector,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            radiusScale = radiusScale,
        )
    }

    suspend fun generateLoop(
        riderOrigin: GeoCoordinate?,
        activePackBBox: RegionBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        bikeProfile: BikeValhallaProfile,
        regionName: String,
        rideableSnapshot: RideableHexSnapshot,
        unlockedHexIds: Set<HexId>,
        routingEngine: RoutingEnginePort,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)? = null,
        neighborResolver: HexNeighborResolver? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        variantIndex: Int = 0,
        installedPackBBoxes: List<RegionBBox> = emptyList(),
    ): SmartFogLoopResult? {
        val origin = resolveOrigin(riderOrigin, activePackBBox, installedPackBBoxes) ?: return null
        val resolvedBBox = resolveBBoxForOrigin(origin, activePackBBox, installedPackBBoxes)
        val sampledCells = sampleRideableCells(
            rideableSnapshot = rideableSnapshot,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
        )
        val ranked = scoreSectors(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            neighborResolver = neighborResolver,
        )

        var activeSector = ranked[positiveMod(variantIndex, ranked.size)]
        var pass1Candidate = buildCandidateForSector(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            sector = activeSector,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            radiusScale = 1.0,
        )
        var pass1Route = routingEngine.computeRouteForProfile(pass1Candidate.waypoints, bikeProfile)

        if (pass1Route == null) {
            activeSector = ranked[positiveMod(variantIndex + 1, ranked.size)]
            pass1Candidate = buildCandidateForSector(
                origin = origin,
                activePackBBox = resolvedBBox,
                preset = preset,
                strategy = strategy,
                sector = activeSector,
                rideableSnapshot = rideableSnapshot,
                sampledCells = sampledCells,
                unlockedHexIds = unlockedHexIds,
                hexCenterResolver = hexCenterResolver,
                cellResolver = cellResolver,
                radiusScale = 1.0,
            )
            pass1Route = routingEngine.computeRouteForProfile(pass1Candidate.waypoints, bikeProfile)
                ?: return null
        }

        val pass1Result = evaluateRoutedCandidate(
            route = pass1Route,
            candidate = pass1Candidate,
            preset = preset,
            bikeProfile = bikeProfile,
            regionName = regionName,
            unlockedHexIds = unlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
        )

        val actualDistance1 = effectiveRouteDistanceMeters(pass1Route, pass1Result.metrics)
        if (pass1Result.distanceErrorRatio <= CALIBRATION_ERROR_THRESHOLD || actualDistance1 <= 0.0) {
            return pass1Result
        }

        val scale = (preset.targetMeters / actualDistance1).coerceIn(CALIBRATION_MIN_SCALE, CALIBRATION_MAX_SCALE)
        val pass2Candidate = buildCandidateForSector(
            origin = origin,
            activePackBBox = resolvedBBox,
            preset = preset,
            strategy = strategy,
            sector = activeSector,
            rideableSnapshot = rideableSnapshot,
            sampledCells = sampledCells,
            unlockedHexIds = unlockedHexIds,
            hexCenterResolver = hexCenterResolver,
            cellResolver = cellResolver,
            radiusScale = scale,
        )
        val pass2Route = routingEngine.computeRouteForProfile(pass2Candidate.waypoints, bikeProfile)
            ?: return pass1Result

        val pass2Result = evaluateRoutedCandidate(
            route = pass2Route,
            candidate = pass2Candidate,
            preset = preset,
            bikeProfile = bikeProfile,
            regionName = regionName,
            unlockedHexIds = unlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
        )

        val utility1 = computeLoopUtility(pass1Result)
        val utility2 = computeLoopUtility(pass2Result)
        return if (utility2 > utility1 || (utility2 == utility1 && pass2Result.distanceErrorRatio < pass1Result.distanceErrorRatio)) {
            pass2Result
        } else {
            pass1Result
        }
    }

    internal fun computeLoopUtility(result: SmartFogLoopResult): Double {
        val distanceKm = maxOf(1.0, result.metrics.distanceKm)
        return 2.0 * (result.metrics.newHexCount.toDouble() / distanceKm) - 3.5 * result.distanceErrorRatio
    }

    private fun evaluateRoutedCandidate(
        route: Route,
        candidate: SmartFogLoopCandidate,
        preset: LoopDistancePreset,
        bikeProfile: BikeValhallaProfile,
        regionName: String,
        unlockedHexIds: Set<HexId>,
        cellResolver: ((Double, Double) -> HexId?)?,
        elevationResolver: ((Double, Double) -> Double?)?,
    ): SmartFogLoopResult {
        val metrics = QuestRouteMetricsCalculator.compute(
            route = route,
            alreadyUnlockedHexIds = unlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = bikeProfile,
            regionName = regionName,
            sectorTitle = candidate.sectorTitleRu,
        )
        val actualMeters = effectiveRouteDistanceMeters(route, metrics)
        val errorRatio = abs(actualMeters - preset.targetMeters) / preset.targetMeters
        return SmartFogLoopResult(
            route = route,
            metrics = metrics,
            candidate = candidate,
            distanceErrorRatio = errorRatio,
        )
    }

    private fun effectiveRouteDistanceMeters(route: Route, metrics: QuestRouteMetrics): Double =
        if (metrics.distanceMeters > 0.0) metrics.distanceMeters else route.distanceMeters

    private fun sampleRideableCells(
        rideableSnapshot: RideableHexSnapshot,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
    ): List<SampledRideableCell> {
        val count = rideableSnapshot.size
        if (count == 0) return emptyList()
        val stride = maxOf(1, (count + MAX_SCORING_SAMPLES - 1) / MAX_SCORING_SAMPLES)
        val estimatedSize = (count + stride - 1) / stride
        val result = ArrayList<SampledRideableCell>(estimatedSize)
        var idx = 0
        while (idx < count) {
            val raw = rideableSnapshot.sortedH3Ids[idx]
            if (raw != 0L) {
                val hexId = HexId(raw)
                val center = hexCenterResolver(hexId)
                if (center != null) {
                    val rawElev = rideableSnapshot.elevationsMeters[idx].toInt()
                    val elev = if (RideableHexSnapshot.isValidElevationMeters(rawElev)) rawElev else null
                    result.add(
                        SampledRideableCell(
                            rawH3 = raw,
                            hexId = hexId,
                            center = center,
                            elevationMeters = elev,
                            isUnlocked = hexId in unlockedHexIds,
                        ),
                    )
                }
            }
            idx += stride
        }
        return result
    }

    private fun scoreSectors(
        origin: GeoCoordinate,
        activePackBBox: RegionBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        rideableSnapshot: RideableHexSnapshot,
        sampledCells: List<SampledRideableCell>,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)?,
        neighborResolver: HexNeighborResolver?,
    ): List<SectorFogScore> {
        val baseRadius = baseIdealRadiusMeters(preset, strategy)
        val effectiveRadius = if (activePackBBox != null) {
            val safeBounds = safeBoundsFor(activePackBBox)
            val anchorOrigin = safeBounds.clamp(origin)
            var maxClearance = 0.0
            for (s in 0 until SECTOR_COUNT) {
                maxClearance = maxOf(maxClearance, directionalClearanceMeters(anchorOrigin, s * 30.0, safeBounds))
            }
            if (maxClearance > 0.0) minOf(baseRadius, maxClearance) else baseRadius
        } else {
            baseRadius
        }
        val minBand = effectiveRadius * RADIAL_BAND_MIN_FACTOR
        val maxBand = effectiveRadius * RADIAL_BAND_MAX_FACTOR

        val scores = DoubleArray(SECTOR_COUNT)
        val unexploredCounts = IntArray(SECTOR_COUNT)
        val frontierCounts = IntArray(SECTOR_COUNT)

        if (sampledCells.isNotEmpty()) {
            val originElevation = resolveOriginElevation(
                origin = origin,
                rideableSnapshot = rideableSnapshot,
                sampledCells = sampledCells,
                cellResolver = cellResolver,
            )
            val unlockedCenters = if (unlockedHexIds.isNotEmpty()) {
                sampleUnlockedCenters(unlockedHexIds, hexCenterResolver)
            } else {
                emptyList()
            }
            val proximityLatDeg = FRONTIER_PROXIMITY_METERS / METERS_PER_DEG_LAT
            val cosOriginLat = cos(origin.latDeg * PI / 180.0).coerceAtLeast(1e-4)
            val proximityLonDeg = FRONTIER_PROXIMITY_METERS / (METERS_PER_DEG_LAT * cosOriginLat)

            for (cell in sampledCells) {
                if (cell.isUnlocked) continue
                val dist = haversineMeters(origin, cell.center)
                if (dist < minBand || dist > maxBand) continue

                val bearing = bearingDegrees(origin, cell.center)
                val sectorIdx = sectorIndexForBearing(bearing)

                var weight = 1.0
                val isFrontier = isFrontierCell(
                    cell = cell,
                    unlockedHexIds = unlockedHexIds,
                    neighborResolver = neighborResolver,
                    unlockedCenters = unlockedCenters,
                    proximityLatDeg = proximityLatDeg,
                    proximityLonDeg = proximityLonDeg,
                )
                if (isFrontier) {
                    weight += FRONTIER_EXPANSION_BONUS
                    frontierCounts[sectorIdx] += 1
                }
                if (strategy == FogLoopStrategy.FAST_RECON && originElevation != null && cell.elevationMeters != null) {
                    val elevDiff = abs(cell.elevationMeters - originElevation).toDouble()
                    weight = (weight - FAST_RECON_SLOPE_PENALTY_PER_METER * elevDiff).coerceAtLeast(MIN_CELL_WEIGHT)
                }

                scores[sectorIdx] += weight
                unexploredCounts[sectorIdx] += 1
            }
        }

        return (0 until SECTOR_COUNT)
            .map { idx ->
                SectorFogScore(
                    sectorIndex = idx,
                    centerBearingDeg = idx * 30.0,
                    sectorTitleRu = sectorTitlesRu[idx],
                    score = scores[idx],
                    unexploredSampleCount = unexploredCounts[idx],
                    frontierSampleCount = frontierCounts[idx],
                )
            }
            .sortedWith(compareByDescending<SectorFogScore> { it.score }.thenBy { it.sectorIndex })
    }

    private fun isFrontierCell(
        cell: SampledRideableCell,
        unlockedHexIds: Set<HexId>,
        neighborResolver: HexNeighborResolver?,
        unlockedCenters: List<GeoCoordinate>,
        proximityLatDeg: Double,
        proximityLonDeg: Double,
    ): Boolean {
        if (unlockedHexIds.isEmpty()) return false
        if (neighborResolver != null) {
            for (neighbor in neighborResolver.neighborsOf(cell.hexId)) {
                if (neighbor in unlockedHexIds) return true
            }
        }
        val lat = cell.center.latDeg
        val lon = cell.center.lonDeg
        for (unlocked in unlockedCenters) {
            if (abs(unlocked.latDeg - lat) > proximityLatDeg || abs(unlocked.lonDeg - lon) > proximityLonDeg) {
                continue
            }
            if (haversineMeters(cell.center, unlocked) <= FRONTIER_PROXIMITY_METERS) {
                return true
            }
        }
        return false
    }

    private fun sampleUnlockedCenters(
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
    ): List<GeoCoordinate> {
        val count = unlockedHexIds.size
        if (count == 0) return emptyList()
        val stride = maxOf(1, (count + MAX_UNLOCKED_PROXIMITY_SAMPLES - 1) / MAX_UNLOCKED_PROXIMITY_SAMPLES)
        val result = ArrayList<GeoCoordinate>(minOf(count, MAX_UNLOCKED_PROXIMITY_SAMPLES))
        var idx = 0
        for (hexId in unlockedHexIds) {
            if (idx % stride == 0) {
                hexCenterResolver(hexId)?.let(result::add)
            }
            idx++
        }
        return result
    }

    private fun resolveOriginElevation(
        origin: GeoCoordinate,
        rideableSnapshot: RideableHexSnapshot,
        sampledCells: List<SampledRideableCell>,
        cellResolver: ((Double, Double) -> HexId?)?,
    ): Int? {
        val direct = cellResolver?.invoke(origin.latDeg, origin.lonDeg)?.let {
            rideableSnapshot.elevationOrNull(it.raw)
        }
        if (direct != null) return direct

        var bestDist = Double.POSITIVE_INFINITY
        var bestElev: Int? = null
        for (cell in sampledCells) {
            val elev = cell.elevationMeters ?: continue
            val d = haversineMeters(origin, cell.center)
            if (d < bestDist) {
                bestDist = d
                bestElev = elev
            }
        }
        return bestElev
    }

    private fun buildCandidateForSector(
        origin: GeoCoordinate,
        activePackBBox: RegionBBox?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        sector: SectorFogScore,
        rideableSnapshot: RideableHexSnapshot,
        sampledCells: List<SampledRideableCell>,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)?,
        radiusScale: Double,
    ): SmartFogLoopCandidate {
        val safeScale = if (radiusScale.isFinite() && radiusScale > 0.0) radiusScale else 1.0
        val safeBounds = activePackBBox?.let(::safeBoundsFor)
        val anchorOrigin = safeBounds?.clamp(origin) ?: origin
        val geometry = buildLoopGeometry(
            anchorOrigin = anchorOrigin,
            safeBounds = safeBounds,
            preset = preset,
            strategy = strategy,
            sectorCenterDeg = sector.centerBearingDeg,
            radiusScale = safeScale,
        )

        val waypoints = ArrayList<GeoCoordinate>(geometry.anchorAnglesDeg.size + 2)
        val anchorHexIds = ArrayList<HexId>(geometry.anchorAnglesDeg.size)
        waypoints.add(origin)

        for (i in geometry.anchorAnglesDeg.indices) {
            val angleDeg = geometry.anchorAnglesDeg[i]
            val radiusMeters = geometry.anchorRadiiMeters[i]
            val rawAnchor = destinationPoint(anchorOrigin, angleDeg, radiusMeters)
            val clampedAnchor = safeBounds?.clamp(rawAnchor) ?: rawAnchor

            val snapped = snapAnchorToRideableTvhx(
                anchor = clampedAnchor,
                safeBounds = safeBounds,
                rideableSnapshot = rideableSnapshot,
                sampledCells = sampledCells,
                unlockedHexIds = unlockedHexIds,
                hexCenterResolver = hexCenterResolver,
                cellResolver = cellResolver,
            )
            val point = snapped?.first ?: clampedAnchor
            val hexId = snapped?.second

            val prev = waypoints.last()
            if (haversineMeters(prev, point) >= WAYPOINT_DEDUP_METERS &&
                haversineMeters(origin, point) >= WAYPOINT_DEDUP_METERS
            ) {
                waypoints.add(point)
                if (hexId != null) {
                    anchorHexIds.add(hexId)
                }
            }
        }

        // Ensure a valid loop even in extremely tight bounding boxes where dedup filtered all anchors.
        if (waypoints.size == 1 && geometry.anchorAnglesDeg.isNotEmpty()) {
            val fallbackPoint = safeBounds?.clamp(
                destinationPoint(anchorOrigin, geometry.anchorAnglesDeg.first(), geometry.anchorRadiiMeters.first()),
            ) ?: destinationPoint(anchorOrigin, geometry.anchorAnglesDeg.first(), geometry.anchorRadiiMeters.first())
            if (fallbackPoint != origin) {
                waypoints.add(fallbackPoint)
            }
        }

        waypoints.add(origin)

        val resolvedSectorIndex = sectorIndexForBearing(geometry.sectorCenterDeg)
        return SmartFogLoopCandidate(
            waypoints = waypoints,
            anchorHexIds = anchorHexIds,
            sectorIndex = resolvedSectorIndex,
            sectorTitleRu = sectorTitlesRu[resolvedSectorIndex],
            preset = preset,
            strategy = strategy,
        )
    }

    private fun buildLoopGeometry(
        anchorOrigin: GeoCoordinate,
        safeBounds: SafeBBoxBounds?,
        preset: LoopDistancePreset,
        strategy: FogLoopStrategy,
        sectorCenterDeg: Double,
        radiusScale: Double,
    ): LoopGeometryPlan {
        val circuity = circuityFor(strategy)
        val baseRadius = baseIdealRadiusMeters(preset, strategy) * radiusScale

        if (safeBounds == null) {
            val (angles, radiusFactors) = baseAnglesAndFactors(sectorCenterDeg, strategy)
            return LoopGeometryPlan(
                sectorCenterDeg = sectorCenterDeg,
                anchorAnglesDeg = angles,
                anchorRadiiMeters = radiusFactors.map { baseRadius * it },
                promotedToClover = false,
            )
        }

        val maxAvailableClearance = maxClearanceAround(anchorOrigin, safeBounds)
        val wingHalfSpread = when (strategy) {
            FogLoopStrategy.MAX_NEW_HEXES -> 35.0
            FogLoopStrategy.FAST_RECON -> 24.0
        }
        val effectiveSectorDeg = deflectSectorBearingIntoBounds(
            anchorOrigin = anchorOrigin,
            preferredDeg = sectorCenterDeg,
            desiredRadius = baseRadius,
            wingHalfSpreadDeg = wingHalfSpread,
            safeBounds = safeBounds,
            maxAvailableClearance = maxAvailableClearance,
        )
        val effectiveClearance = directionalClearanceMeters(anchorOrigin, effectiveSectorDeg, safeBounds)

        val promoteToClover = baseRadius > effectiveClearance
        if (promoteToClover) {
            val cloverRadius = (preset.targetMeters / (circuity * CLOVER_4_PERIMETER_UNIT)) * radiusScale
            val rawAngles = listOf(
                normalizeDegrees(effectiveSectorDeg - 75.0),
                normalizeDegrees(effectiveSectorDeg - 25.0),
                normalizeDegrees(effectiveSectorDeg + 25.0),
                normalizeDegrees(effectiveSectorDeg + 75.0),
            )
            val resolvedAngles = ArrayList<Double>(rawAngles.size)
            val resolvedRadii = ArrayList<Double>(rawAngles.size)
            for (angle in rawAngles) {
                val (adjustedAngle, radius) = adjustAnchorRayIntoBounds(
                    anchorOrigin = anchorOrigin,
                    preferredAngleDeg = angle,
                    desiredRadius = cloverRadius,
                    safeBounds = safeBounds,
                    maxAvailableClearance = maxAvailableClearance,
                )
                resolvedAngles.add(adjustedAngle)
                resolvedRadii.add(radius)
            }
            return LoopGeometryPlan(
                sectorCenterDeg = effectiveSectorDeg,
                anchorAnglesDeg = resolvedAngles,
                anchorRadiiMeters = resolvedRadii,
                promotedToClover = true,
            )
        }

        val (rawAngles, radiusFactors) = baseAnglesAndFactors(effectiveSectorDeg, strategy)
        val resolvedAngles = ArrayList<Double>(rawAngles.size)
        val resolvedRadii = ArrayList<Double>(rawAngles.size)
        for (idx in rawAngles.indices) {
            val desired = baseRadius * radiusFactors[idx]
            val (adjustedAngle, radius) = adjustAnchorRayIntoBounds(
                anchorOrigin = anchorOrigin,
                preferredAngleDeg = rawAngles[idx],
                desiredRadius = desired,
                safeBounds = safeBounds,
                maxAvailableClearance = maxAvailableClearance,
            )
            resolvedAngles.add(adjustedAngle)
            resolvedRadii.add(radius)
        }
        return LoopGeometryPlan(
            sectorCenterDeg = effectiveSectorDeg,
            anchorAnglesDeg = resolvedAngles,
            anchorRadiiMeters = resolvedRadii,
            promotedToClover = false,
        )
    }

    private fun baseAnglesAndFactors(
        sectorCenterDeg: Double,
        strategy: FogLoopStrategy,
    ): Pair<List<Double>, List<Double>> = when (strategy) {
        FogLoopStrategy.MAX_NEW_HEXES -> listOf(
            normalizeDegrees(sectorCenterDeg - 35.0),
            normalizeDegrees(sectorCenterDeg),
            normalizeDegrees(sectorCenterDeg + 35.0),
        ) to listOf(0.92, 1.0, 0.92)

        FogLoopStrategy.FAST_RECON -> listOf(
            normalizeDegrees(sectorCenterDeg - 24.0),
            normalizeDegrees(sectorCenterDeg + 24.0),
        ) to listOf(1.0, 1.0)
    }

    private fun maxClearanceAround(
        anchorOrigin: GeoCoordinate,
        safeBounds: SafeBBoxBounds,
    ): Double {
        var best = 0.0
        var deg = 0.0
        while (deg < 360.0) {
            best = maxOf(best, directionalClearanceMeters(anchorOrigin, deg, safeBounds))
            deg += DEFLECTION_STEP_DEG
        }
        return best
    }

    private fun deflectSectorBearingIntoBounds(
        anchorOrigin: GeoCoordinate,
        preferredDeg: Double,
        desiredRadius: Double,
        wingHalfSpreadDeg: Double,
        safeBounds: SafeBBoxBounds,
        maxAvailableClearance: Double,
    ): Double {
        if (maxAvailableClearance <= 0.0) return preferredDeg
        val acceptableCenter = minOf(desiredRadius, maxAvailableClearance * 0.85)
        val acceptableWing = acceptableCenter * MIN_WING_CLEARANCE_FRACTION

        fun wingMin(deg: Double): Double = minOf(
            directionalClearanceMeters(anchorOrigin, normalizeDegrees(deg - wingHalfSpreadDeg), safeBounds),
            directionalClearanceMeters(anchorOrigin, normalizeDegrees(deg + wingHalfSpreadDeg), safeBounds),
        )

        val initialCenter = directionalClearanceMeters(anchorOrigin, preferredDeg, safeBounds)
        val initialWing = wingMin(preferredDeg)
        if (initialCenter >= acceptableCenter && initialWing >= acceptableWing) {
            return preferredDeg
        }

        var bestFallbackDeg = preferredDeg
        var bestFallbackScore = initialCenter * 0.6 + initialWing * 0.4

        var step = DEFLECTION_STEP_DEG
        while (step <= 180.0) {
            val plusDeg = normalizeDegrees(preferredDeg + step)
            val minusDeg = normalizeDegrees(preferredDeg - step)
            val candidates = if (step == 180.0) listOf(plusDeg) else listOf(plusDeg, minusDeg)

            var bestQualifiedDeg: Double? = null
            var bestQualifiedScore = -1.0
            for (cand in candidates) {
                val c = directionalClearanceMeters(anchorOrigin, cand, safeBounds)
                val w = wingMin(cand)
                val score = c * 0.6 + w * 0.4
                if (score > bestFallbackScore) {
                    bestFallbackScore = score
                    bestFallbackDeg = cand
                }
                if (c >= acceptableCenter && w >= acceptableWing && score > bestQualifiedScore) {
                    bestQualifiedScore = score
                    bestQualifiedDeg = cand
                }
            }
            if (bestQualifiedDeg != null) return bestQualifiedDeg
            step += DEFLECTION_STEP_DEG
        }
        return bestFallbackDeg
    }

    private fun adjustAnchorRayIntoBounds(
        anchorOrigin: GeoCoordinate,
        preferredAngleDeg: Double,
        desiredRadius: Double,
        safeBounds: SafeBBoxBounds,
        maxAvailableClearance: Double,
    ): Pair<Double, Double> {
        val directClearance = directionalClearanceMeters(anchorOrigin, preferredAngleDeg, safeBounds)
        val minAcceptable = minOf(desiredRadius, maxAvailableClearance * 0.85) * MIN_ANCHOR_CLEARANCE_FRACTION
        if (directClearance >= minAcceptable || maxAvailableClearance <= 0.0) {
            return preferredAngleDeg to minOf(desiredRadius, directClearance)
        }

        val inwardBearing = bearingDegrees(anchorOrigin, safeBounds.center)
        val signedTurnToCenter = (((inwardBearing - preferredAngleDeg + 540.0) % 360.0) + 360.0) % 360.0 - 180.0
        val turnSign = if (signedTurnToCenter >= 0.0) 1.0 else -1.0

        var bestAngle = preferredAngleDeg
        var bestClearance = directClearance
        var step = DEFLECTION_STEP_DEG
        while (step <= 150.0) {
            val cand = normalizeDegrees(preferredAngleDeg + turnSign * step)
            val clearance = directionalClearanceMeters(anchorOrigin, cand, safeBounds)
            if (clearance > bestClearance) {
                bestClearance = clearance
                bestAngle = cand
            }
            if (clearance >= minOf(desiredRadius, maxAvailableClearance * 0.85)) {
                return cand to minOf(desiredRadius, clearance)
            }
            step += DEFLECTION_STEP_DEG
        }
        return bestAngle to minOf(desiredRadius, bestClearance)
    }

    private fun snapAnchorToRideableTvhx(
        anchor: GeoCoordinate,
        safeBounds: SafeBBoxBounds?,
        rideableSnapshot: RideableHexSnapshot,
        sampledCells: List<SampledRideableCell>,
        unlockedHexIds: Set<HexId>,
        hexCenterResolver: (HexId) -> GeoCoordinate?,
        cellResolver: ((Double, Double) -> HexId?)?,
    ): Pair<GeoCoordinate, HexId>? {
        if (rideableSnapshot.isEmpty) return null

        // Fast O(log N) exact hit on TVHX before scanning sampled cells.
        var directFallback: Pair<GeoCoordinate, HexId>? = null
        if (cellResolver != null) {
            val directHex = cellResolver(anchor.latDeg, anchor.lonDeg)
            if (directHex != null && rideableSnapshot.containsCell(directHex.raw)) {
                val center = hexCenterResolver(directHex)
                if (center != null && isInsideOptionalBounds(center, safeBounds)) {
                    if (directHex !in unlockedHexIds) {
                        return center to directHex
                    }
                    directFallback = center to directHex
                }
            }
        }

        var bestUnexplored: SampledRideableCell? = null
        var bestUnexploredDist = PRIMARY_SNAP_RADIUS_METERS
        var bestAny: SampledRideableCell? = null
        var bestAnyDist = FALLBACK_SNAP_RADIUS_METERS

        for (cell in sampledCells) {
            if (!isInsideOptionalBounds(cell.center, safeBounds)) continue
            val dist = haversineMeters(anchor, cell.center)
            if (!cell.isUnlocked && dist <= bestUnexploredDist) {
                bestUnexploredDist = dist
                bestUnexplored = cell
            }
            if (dist <= bestAnyDist) {
                bestAnyDist = dist
                bestAny = cell
            }
        }

        val chosen = bestUnexplored ?: return directFallback ?: bestAny?.let { it.center to it.hexId }
        return chosen.center to chosen.hexId
    }

    private fun isInsideOptionalBounds(coord: GeoCoordinate, bounds: SafeBBoxBounds?): Boolean =
        bounds == null || (coord.latDeg in bounds.minLat..bounds.maxLat && coord.lonDeg in bounds.minLon..bounds.maxLon)

    private fun circuityFor(strategy: FogLoopStrategy): Double = when (strategy) {
        FogLoopStrategy.MAX_NEW_HEXES -> CIRCUITY_MAX_NEW_HEXES
        FogLoopStrategy.FAST_RECON -> CIRCUITY_FAST_RECON
    }

    private fun baseIdealRadiusMeters(preset: LoopDistancePreset, strategy: FogLoopStrategy): Double {
        val circuity = circuityFor(strategy)
        val unitPerimeter = when (strategy) {
            FogLoopStrategy.MAX_NEW_HEXES -> PETAL_3_PERIMETER_UNIT
            FogLoopStrategy.FAST_RECON -> TEARDROP_2_PERIMETER_UNIT
        }
        return preset.targetMeters / (circuity * unitPerimeter)
    }

    private fun safeBoundsFor(bbox: RegionBBox): SafeBBoxBounds {
        val latSpan = bbox.maxLat - bbox.minLat
        val lonSpan = bbox.maxLon - bbox.minLon
        val midLat = (bbox.minLat + bbox.maxLat) * 0.5
        val cosMidLat = cos(midLat * PI / 180.0).coerceAtLeast(1e-4)
        val maxLatMarginDeg = MAX_BBOX_SAFETY_MARGIN_METERS / METERS_PER_DEG_LAT
        val maxLonMarginDeg = MAX_BBOX_SAFETY_MARGIN_METERS / (METERS_PER_DEG_LAT * cosMidLat)
        val latMargin = minOf(latSpan * BBOX_SAFETY_MARGIN_FRACTION, maxLatMarginDeg)
        val lonMargin = minOf(lonSpan * BBOX_SAFETY_MARGIN_FRACTION, maxLonMarginDeg)
        val minLat = minOf(bbox.minLat + latMargin, bbox.maxLat)
        val maxLat = maxOf(bbox.maxLat - latMargin, minLat)
        val minLon = minOf(bbox.minLon + lonMargin, bbox.maxLon)
        val maxLon = maxOf(bbox.maxLon - lonMargin, minLon)
        return SafeBBoxBounds(minLat = minLat, maxLat = maxLat, minLon = minLon, maxLon = maxLon)
    }

    private fun directionalClearanceMeters(
        origin: GeoCoordinate,
        bearingDeg: Double,
        bounds: SafeBBoxBounds,
    ): Double {
        val rad = bearingDeg * PI / 180.0
        val northDir = cos(rad)
        val eastDir = sin(rad)
        val cosLat = cos(origin.latDeg * PI / 180.0).coerceAtLeast(1e-4)
        val metersPerDegLon = METERS_PER_DEG_LAT * cosLat

        var maxDist = Double.POSITIVE_INFINITY
        if (northDir > 1e-6) {
            maxDist = minOf(maxDist, ((bounds.maxLat - origin.latDeg) * METERS_PER_DEG_LAT) / northDir)
        } else if (northDir < -1e-6) {
            maxDist = minOf(maxDist, ((origin.latDeg - bounds.minLat) * METERS_PER_DEG_LAT) / (-northDir))
        }
        if (eastDir > 1e-6) {
            maxDist = minOf(maxDist, ((bounds.maxLon - origin.lonDeg) * metersPerDegLon) / eastDir)
        } else if (eastDir < -1e-6) {
            maxDist = minOf(maxDist, ((origin.lonDeg - bounds.minLon) * metersPerDegLon) / (-eastDir))
        }
        return maxOf(0.0, maxDist)
    }

    private fun destinationPoint(
        origin: GeoCoordinate,
        bearingDeg: Double,
        distanceMeters: Double,
    ): GeoCoordinate {
        val rad = bearingDeg * PI / 180.0
        val dNorth = cos(rad) * distanceMeters
        val dEast = sin(rad) * distanceMeters
        val dLat = dNorth / METERS_PER_DEG_LAT
        val cosLat = cos(origin.latDeg * PI / 180.0).coerceAtLeast(1e-4)
        val dLon = dEast / (METERS_PER_DEG_LAT * cosLat)
        return GeoCoordinate(
            latDeg = (origin.latDeg + dLat).coerceIn(-90.0, 90.0),
            lonDeg = (origin.lonDeg + dLon).coerceIn(-180.0, 180.0),
        )
    }

    private fun sectorIndexForBearing(bearingDeg: Double): Int =
        (((normalizeDegrees(bearingDeg) + 15.0) % 360.0) / 30.0).toInt().coerceIn(0, SECTOR_COUNT - 1)

    private fun bearingDegrees(from: GeoCoordinate, to: GeoCoordinate): Double {
        val lat1 = from.latDeg * PI / 180.0
        val lat2 = to.latDeg * PI / 180.0
        val dLon = (to.lonDeg - from.lonDeg) * PI / 180.0
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return normalizeDegrees(atan2(y, x) * 180.0 / PI)
    }

    private fun normalizeDegrees(deg: Double): Double {
        val normalized = ((deg % 360.0) + 360.0) % 360.0
        return if (normalized == 360.0 || normalized == -0.0) 0.0 else normalized
    }

    private fun positiveMod(value: Int, modulus: Int): Int =
        ((value % modulus) + modulus) % modulus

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
