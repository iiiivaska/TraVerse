package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
enum class BikeValhallaProfile(
    val storageCode: String,
    val displayNameRu: String,
    val upperTagRu: String,
) {
    CITY(storageCode = "CITY", displayNameRu = "Город", upperTagRu = "ГОРОД"),
    LIGHT_GRAVEL(storageCode = "LIGHT_GRAVEL", displayNameRu = "Лёгкий гревел", upperTagRu = "ЛЁГКИЙ ГРЕВЕЛ"),
    ROAD(storageCode = "ROAD", displayNameRu = "Шоссе", upperTagRu = "ШОССЕ"),
    MTB(storageCode = "MTB", displayNameRu = "MTB", upperTagRu = "MTB"),
    ;

    companion object {
        fun fromBikeBrand(brand: String?): BikeValhallaProfile {
            val normalized = brand?.trim()?.uppercase() ?: return CITY
            return entries.firstOrNull { it.storageCode == normalized } ?: CITY
        }
    }
}

@Serializable
data class RegionBBox(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    init {
        require(minLat.isFinite() && maxLat.isFinite() && minLat in -90.0..90.0 && maxLat in -90.0..90.0) {
            "Latitude bounds must be finite in [-90, 90]"
        }
        require(minLon.isFinite() && maxLon.isFinite() && minLon in -180.0..180.0 && maxLon in -180.0..180.0) {
            "Longitude bounds must be finite in [-180, 180]"
        }
        require(minLat <= maxLat && minLon <= maxLon) {
            "Bounding box min must be <= max"
        }
    }

    val center: GeoCoordinate
        get() = GeoCoordinate(
            latDeg = (minLat + maxLat) / 2.0,
            lonDeg = (minLon + maxLon) / 2.0,
        )

    val areaDeg2: Double
        get() = ((maxLat - minLat) * (maxLon - minLon)).coerceAtLeast(0.0)

    fun contains(coordinate: GeoCoordinate): Boolean =
        coordinate.latDeg in minLat..maxLat && coordinate.lonDeg in minLon..maxLon

    fun containsBBox(other: RegionBBox): Boolean =
        other.minLat >= minLat && other.maxLat <= maxLat &&
            other.minLon >= minLon && other.maxLon <= maxLon

    fun clamp(coordinate: GeoCoordinate): GeoCoordinate = GeoCoordinate(
        latDeg = coordinate.latDeg.coerceIn(minLat, maxLat),
        lonDeg = coordinate.lonDeg.coerceIn(minLon, maxLon),
    )

    override fun toString(): String = "RegionBBox(<redacted>)"
}

data class QuestWaypointPlan(
    val waypoints: List<GeoCoordinate>,
    val sectorTitleRu: String,
) {
    override fun toString(): String = "QuestWaypointPlan(<redacted>)"
}

data class QuestRouteMetrics(
    val distanceMeters: Double,
    val distanceKm: Double,
    val estimatedMinutes: Int,
    val newHexCount: Int,
    val totalRouteHexCount: Int,
    val elevationGainMeters: Double,
    val maxGradePercent: Double,
    val peakElevationMeters: Double?,
    val elevationProfileMeters: List<Double>,
    val hasDemData: Boolean,
    val profile: BikeValhallaProfile,
    val questTitle: String,
    val questSubtitle: String,
) {
    companion object {
        fun empty(
            profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
            regionName: String = "Атлас",
        ): QuestRouteMetrics {
            val trimmedRegion = regionName.trim().ifEmpty { "Атлас" }
            return QuestRouteMetrics(
                distanceMeters = 0.0,
                distanceKm = 0.0,
                estimatedMinutes = 0,
                newHexCount = 0,
                totalRouteHexCount = 0,
                elevationGainMeters = 0.0,
                maxGradePercent = 0.0,
                peakElevationMeters = null,
                elevationProfileMeters = emptyList(),
                hasDemData = false,
                profile = profile,
                questTitle = "Свободный заезд в туман · $trimmedRegion",
                questSubtitle = "Запись трека 1 Гц и открытие новых гексов",
            )
        }
    }
}

object QuestRouteMetricsCalculator {
    const val AVERAGE_CYCLING_SPEED_KMH: Double = 18.0
    private const val HEX_SAMPLING_STEP_METERS: Double = 50.0
    private const val MIN_GRADE_WINDOW_METERS: Double = 15.0
    private const val MAX_PLAUSIBLE_GRADE_PCT: Double = 45.0
    private const val MAX_CHART_SAMPLE_COUNT: Int = 48
    private const val EARTH_RADIUS_METERS: Double = 6_371_008.8

    private data class DirectionSpec(
        val angleDeg: Double,
        val labelRu: String,
    )

    private val directions: List<DirectionSpec> = listOf(
        DirectionSpec(30.0, "Северо-восточный коридор"),
        DirectionSpec(90.0, "Восточный коридор"),
        DirectionSpec(150.0, "Юго-восточный коридор"),
        DirectionSpec(210.0, "Юго-западный коридор"),
        DirectionSpec(270.0, "Западный коридор"),
        DirectionSpec(330.0, "Северо-западный коридор"),
    )

    fun decodePolyline(
        encoded: String,
        precision: Int = Route.DEFAULT_POLYLINE_PRECISION,
    ): List<GeoCoordinate> {
        if (encoded.isEmpty()) return emptyList()
        val factor = 10.0.pow(precision.coerceIn(5, 6))
        val points = ArrayList<GeoCoordinate>()
        var index = 0
        var lat = 0L
        var lon = 0L
        val length = encoded.length

        while (index < length) {
            val dLat = decodeNextSignedDelta(encoded, index) ?: break
            lat += dLat.first
            index = dLat.second

            val dLon = decodeNextSignedDelta(encoded, index) ?: break
            lon += dLon.first
            index = dLon.second

            val latDeg = lat.toDouble() / factor
            val lonDeg = lon.toDouble() / factor
            if (latDeg.isFinite() && lonDeg.isFinite() && latDeg in -90.0..90.0 && lonDeg in -180.0..180.0) {
                points.add(GeoCoordinate(latDeg = latDeg, lonDeg = lonDeg))
            }
        }
        return points
    }

    fun encodePolyline(
        points: List<GeoCoordinate>,
        precision: Int = Route.DEFAULT_POLYLINE_PRECISION,
    ): String {
        if (points.isEmpty()) return ""
        val factor = 10.0.pow(precision.coerceIn(5, 6))
        val out = StringBuilder(points.size * 8)
        var prevLat = 0L
        var prevLon = 0L
        for (pt in points) {
            val lat = kotlin.math.round(pt.latDeg * factor).toLong()
            val lon = kotlin.math.round(pt.lonDeg * factor).toLong()
            appendEncodedSignedDelta(out, lat - prevLat)
            appendEncodedSignedDelta(out, lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
        return out.toString()
    }

    private fun appendEncodedSignedDelta(out: StringBuilder, delta: Long) {
        var value = if (delta < 0L) (delta shl 1).inv() else (delta shl 1)
        while (value >= 0x20L) {
            out.append((((0x20L or (value and 0x1FL)) + 63L).toInt()).toChar())
            value = value ushr 5
        }
        out.append(((value + 63L).toInt()).toChar())
    }

    fun fogQuestWaypoints(
        center: GeoCoordinate,
        bbox: RegionBBox?,
        unlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
        variantIndex: Int = 0,
    ): QuestWaypointPlan {
        val latSpan = if (bbox != null) {
            ((bbox.maxLat - bbox.minLat) * 0.22).coerceIn(0.003, 0.014)
        } else {
            0.008
        }
        val lonSpan = if (bbox != null) {
            ((bbox.maxLon - bbox.minLon) * 0.22).coerceIn(0.004, 0.022)
        } else {
            0.014
        }

        fun goalPoint(dirIndex: Int): GeoCoordinate {
            val rad = directions[dirIndex].angleDeg * PI / 180.0
            var goalLat = center.latDeg + cos(rad) * latSpan
            var goalLon = center.lonDeg + sin(rad) * lonSpan
            if (bbox != null) {
                val latMargin = maxOf(0.0005, (bbox.maxLat - bbox.minLat) * 0.08)
                val lonMargin = maxOf(0.0005, (bbox.maxLon - bbox.minLon) * 0.08)
                val minAllowedLat = minOf(bbox.minLat + latMargin, bbox.maxLat)
                val maxAllowedLat = maxOf(bbox.maxLat - latMargin, minAllowedLat)
                val minAllowedLon = minOf(bbox.minLon + lonMargin, bbox.maxLon)
                val maxAllowedLon = maxOf(bbox.maxLon - lonMargin, minAllowedLon)
                goalLat = goalLat.coerceIn(minAllowedLat, maxAllowedLat)
                goalLon = goalLon.coerceIn(minAllowedLon, maxAllowedLon)
            }
            return GeoCoordinate(
                latDeg = goalLat.coerceIn(-90.0, 90.0),
                lonDeg = goalLon.coerceIn(-180.0, 180.0),
            )
        }

        val count = directions.size
        val normalizedStart = ((variantIndex % count) + count) % count
        val chosenIndex = if (cellResolver != null && unlockedHexIds.isNotEmpty()) {
            val fogIndices = (0 until count).filter { idx ->
                val candidate = goalPoint(idx)
                val cell = cellResolver(candidate.latDeg, candidate.lonDeg)
                cell == null || cell !in unlockedHexIds
            }
            if (fogIndices.isNotEmpty()) {
                val fogSlot = ((variantIndex % fogIndices.size) + fogIndices.size) % fogIndices.size
                fogIndices[fogSlot]
            } else {
                normalizedStart
            }
        } else {
            normalizedStart
        }

        val chosen = directions[chosenIndex]
        return QuestWaypointPlan(
            waypoints = listOf(center, goalPoint(chosenIndex)),
            sectorTitleRu = chosen.labelRu,
        )
    }

    fun compute(
        route: Route,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        regionName: String = "Атлас",
        sectorTitle: String? = null,
    ): QuestRouteMetrics {
        val decoded = decodePolyline(route.encodedPolyline, route.polylinePrecision)
        return compute(
            routePoints = decoded,
            alreadyUnlockedHexIds = alreadyUnlockedHexIds,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = profile,
            regionName = regionName,
            sectorTitle = sectorTitle,
        )
    }

    fun compute(
        routePoints: List<GeoCoordinate>,
        alreadyUnlockedHexIds: Set<HexId> = emptySet(),
        cellResolver: ((Double, Double) -> HexId?)? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
        profile: BikeValhallaProfile = BikeValhallaProfile.CITY,
        regionName: String = "Атлас",
        sectorTitle: String? = null,
    ): QuestRouteMetrics {
        val validPoints = routePoints.filter {
            it.latDeg.isFinite() && it.lonDeg.isFinite() &&
                it.latDeg in -90.0..90.0 && it.lonDeg in -180.0..180.0
        }
        if (validPoints.size < 2) {
            return QuestRouteMetrics.empty(profile = profile, regionName = regionName)
        }

        var totalDistanceMeters = 0.0
        val cumulativeDistances = DoubleArray(validPoints.size)
        for (idx in 1 until validPoints.size) {
            val prev = validPoints[idx - 1]
            val curr = validPoints[idx]
            val segMeters = haversineMeters(prev.latDeg, prev.lonDeg, curr.latDeg, curr.lonDeg)
            val safeSeg = if (segMeters.isFinite()) maxOf(0.0, segMeters) else 0.0
            totalDistanceMeters += safeSeg
            cumulativeDistances[idx] = totalDistanceMeters
        }

        val distanceKm = totalDistanceMeters / 1000.0
        val estimatedMinutes = if (totalDistanceMeters > 0.0) {
            maxOf(1, ((distanceKm / AVERAGE_CYCLING_SPEED_KMH) * 60.0).roundToInt())
        } else {
            0
        }

        val routeHexes = LinkedHashSet<HexId>()
        if (cellResolver != null) {
            for (idx in validPoints.indices) {
                val pt = validPoints[idx]
                cellResolver(pt.latDeg, pt.lonDeg)?.let { routeHexes.add(it) }
                if (idx + 1 < validPoints.size) {
                    val next = validPoints[idx + 1]
                    val segDist = cumulativeDistances[idx + 1] - cumulativeDistances[idx]
                    if (segDist > HEX_SAMPLING_STEP_METERS) {
                        val steps = minOf(200, floor(segDist / HEX_SAMPLING_STEP_METERS).toInt())
                        for (step in 1..steps) {
                            val t = step.toDouble() / (steps + 1).toDouble()
                            val lat = pt.latDeg + (next.latDeg - pt.latDeg) * t
                            val lon = pt.lonDeg + (next.lonDeg - pt.lonDeg) * t
                            cellResolver(lat, lon)?.let { routeHexes.add(it) }
                        }
                    }
                }
            }
        }
        val newHexCount = routeHexes.count { it !in alreadyUnlockedHexIds }

        val demDistances = ArrayList<Double>()
        val demElevations = ArrayList<Double>()
        if (elevationResolver != null) {
            for (idx in validPoints.indices) {
                val pt = validPoints[idx]
                val elev = elevationResolver(pt.latDeg, pt.lonDeg)
                if (elev != null && elev.isFinite()) {
                    demDistances.add(cumulativeDistances[idx])
                    demElevations.add(elev)
                }
            }
        }

        val hasDemData = demElevations.isNotEmpty()
        var elevationGainMeters = 0.0
        var maxGradePercent = 0.0
        val peakElevationMeters = demElevations.maxOrNull()

        if (demElevations.size >= 2) {
            var windowStartDist = demDistances[0]
            var windowStartElev = demElevations[0]
            for (idx in 1 until demElevations.size) {
                val deltaElev = demElevations[idx] - demElevations[idx - 1]
                if (deltaElev > 0.0) {
                    elevationGainMeters += deltaElev
                }
                val windowDist = demDistances[idx] - windowStartDist
                if (windowDist >= MIN_GRADE_WINDOW_METERS) {
                    val grade = abs(demElevations[idx] - windowStartElev) / windowDist * 100.0
                    if (grade.isFinite()) {
                        maxGradePercent = maxOf(maxGradePercent, minOf(MAX_PLAUSIBLE_GRADE_PCT, grade))
                    }
                    windowStartDist = demDistances[idx]
                    windowStartElev = demElevations[idx]
                }
            }
            if (maxGradePercent == 0.0) {
                val overallDist = demDistances.last() - demDistances.first()
                if (overallDist >= 1.0) {
                    val grade = abs(demElevations.last() - demElevations.first()) / overallDist * 100.0
                    if (grade.isFinite()) {
                        maxGradePercent = minOf(MAX_PLAUSIBLE_GRADE_PCT, grade)
                    }
                }
            }
        }

        val chartSamples = downsamplePreservingPeak(demElevations, MAX_CHART_SAMPLE_COUNT)
        val resolvedSector = sectorTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: deriveSectorTitle(validPoints.first(), validPoints.last())
        val trimmedRegion = regionName.trim()
        val questTitle = if (trimmedRegion.isEmpty()) resolvedSector else "$resolvedSector · $trimmedRegion"
        val questSubtitle = if (hasDemData) {
            "Офлайн-маршрут Valhalla + рельеф DEM в туман"
        } else {
            "Офлайн-маршрут Valhalla в нераскрытые гексы"
        }

        return QuestRouteMetrics(
            distanceMeters = maxOf(0.0, totalDistanceMeters),
            distanceKm = maxOf(0.0, distanceKm),
            estimatedMinutes = maxOf(0, estimatedMinutes),
            newHexCount = maxOf(0, newHexCount),
            totalRouteHexCount = routeHexes.size,
            elevationGainMeters = maxOf(0.0, elevationGainMeters),
            maxGradePercent = maxOf(0.0, maxGradePercent),
            peakElevationMeters = peakElevationMeters,
            elevationProfileMeters = chartSamples,
            hasDemData = hasDemData,
            profile = profile,
            questTitle = questTitle,
            questSubtitle = questSubtitle,
        )
    }

    private fun decodeNextSignedDelta(encoded: String, startIndex: Int): Pair<Long, Int>? {
        var index = startIndex
        var result = 0L
        var shift = 0
        while (index < encoded.length) {
            val chunk = encoded[index++].code - 63
            if (chunk < 0) return null
            result = result or ((chunk and 0x1F).toLong() shl shift)
            shift += 5
            if (chunk < 0x20) {
                val signed = if ((result and 1L) != 0L) (result shr 1).inv() else (result shr 1)
                return signed to index
            }
            if (shift > 60) return null
        }
        return null
    }

    private fun deriveSectorTitle(start: GeoCoordinate, end: GeoCoordinate): String {
        val dLat = end.latDeg - start.latDeg
        val dLon = end.lonDeg - start.lonDeg
        if (abs(dLat) < 1e-6 && abs(dLon) < 1e-6) {
            return "Локальный квест"
        }
        val angle = atan2(dLon, dLat) * 180.0 / PI
        val bearing = if (angle >= 0.0) angle else angle + 360.0
        return when {
            bearing >= 337.5 || bearing < 22.5 -> "Северный коридор"
            bearing < 67.5 -> "Северо-восточный коридор"
            bearing < 112.5 -> "Восточный коридор"
            bearing < 157.5 -> "Юго-восточный коридор"
            bearing < 202.5 -> "Южный коридор"
            bearing < 247.5 -> "Юго-западный коридор"
            bearing < 292.5 -> "Западный коридор"
            else -> "Северо-западный коридор"
        }
    }

    private fun downsamplePreservingPeak(values: List<Double>, maxCount: Int): List<Double> {
        if (values.size <= maxCount || maxCount < 3) return values.toList()
        var peakIndex = 0
        var peakValue = values[0]
        for (idx in 1 until values.size) {
            if (values[idx] > peakValue) {
                peakValue = values[idx]
                peakIndex = idx
            }
        }
        val result = ArrayList<Double>(maxCount)
        val lastIndex = values.size - 1
        var includedPeak = false
        for (i in 0 until maxCount) {
            val srcIdx = ((i.toDouble() / (maxCount - 1).toDouble()) * lastIndex.toDouble()).roundToInt()
                .coerceIn(0, lastIndex)
            if (srcIdx == peakIndex) {
                includedPeak = true
            }
            result.add(values[srcIdx])
        }
        if (!includedPeak) {
            val targetSlot = ((peakIndex.toDouble() / lastIndex.toDouble()) * (maxCount - 1).toDouble())
                .roundToInt()
                .coerceIn(1, maxCount - 2)
            result[targetSlot] = peakValue
        }
        return result
    }

    private fun haversineMeters(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
        val dLat = (lat2Deg - lat1Deg) * PI / 180.0
        val dLon = (lon2Deg - lon1Deg) * PI / 180.0
        val lat1 = lat1Deg * PI / 180.0
        val lat2 = lat2Deg * PI / 180.0
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val h = (sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h))
    }
}
