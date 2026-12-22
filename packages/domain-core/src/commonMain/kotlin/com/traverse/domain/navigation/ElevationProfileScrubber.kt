package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.quest.QuestRouteMetricsCalculator

data class ElevationScrubSample(
    val fraction: Double,
    val distanceKm: Double,
    val elevationMeters: Double,
    val gradePercent: Double,
    val coordinate: GeoCoordinate,
) {
    // INVARIANT: ADR-006 §5.2 — never leak GPS coordinates into logs or crash breadcrumbs.
    override fun toString(): String = "ElevationScrubSample(<redacted>)"
}

/**
 * Precomputes up to 128 equidistant elevation chart samples along a Route while retaining the
 * cleaned original polyline geometry so [sampleAt] resolves exact road-following coordinates,
 * elevation, and grade via O(log N) binary search at 60/120 FPS without cutting corners.
 */
class ElevationProfileScrubber private constructor(
    val samples: List<ElevationScrubSample>,
    val totalDistanceKm: Double,
    val minElevationMeters: Double?,
    val maxElevationMeters: Double?,
    val elevationGainMeters: Double,
    private val polylineCumDistMeters: DoubleArray,
    private val polylineLatDeg: DoubleArray,
    private val polylineLonDeg: DoubleArray,
    private val polylineElevationsMeters: DoubleArray,
    private val totalDistanceMeters: Double,
) {
    val isEmpty: Boolean
        get() = samples.isEmpty()

    /**
     * O(log N) binary-search lookup along the real polyline geometry across [0.0, 1.0].
     * Guarantees the scrubbed map cursor stays strictly on road corners rather than cutting chords.
     */
    fun sampleAt(fraction: Double): ElevationScrubSample? {
        if (samples.isEmpty() || polylineCumDistMeters.isEmpty()) return null
        val clamped = if (fraction.isFinite()) fraction.coerceIn(0.0, 1.0) else 0.0
        if (polylineCumDistMeters.size == 1 || totalDistanceMeters <= 1e-9) {
            return samples.first().copy(fraction = clamped)
        }
        return samplePolyline(
            cumDistMeters = polylineCumDistMeters,
            latDeg = polylineLatDeg,
            lonDeg = polylineLonDeg,
            elevationsMeters = polylineElevationsMeters,
            totalDistanceMeters = totalDistanceMeters,
            fraction = clamped,
        )
    }

    override fun toString(): String = "ElevationProfileScrubber(samples=${samples.size})"

    companion object {
        const val MAX_SAMPLES: Int = 128
        const val MAX_PLAUSIBLE_GRADE_PCT: Double = 45.0
        private const val GRADE_FALLBACK_HALF_WINDOW_METERS: Double = 10.0

        val EMPTY: ElevationProfileScrubber = ElevationProfileScrubber(
            samples = emptyList(),
            totalDistanceKm = 0.0,
            minElevationMeters = null,
            maxElevationMeters = null,
            elevationGainMeters = 0.0,
            polylineCumDistMeters = DoubleArray(0),
            polylineLatDeg = DoubleArray(0),
            polylineLonDeg = DoubleArray(0),
            polylineElevationsMeters = DoubleArray(0),
            totalDistanceMeters = 0.0,
        )

        fun build(
            route: Route,
            elevationResolver: (Double, Double) -> Double?,
            maxSamples: Int = MAX_SAMPLES,
        ): ElevationProfileScrubber {
            val points = QuestRouteMetricsCalculator.decodePolyline(
                encoded = route.encodedPolyline,
                precision = route.polylinePrecision,
            )
            return build(
                routePoints = points,
                elevationResolver = elevationResolver,
                maxSamples = maxSamples,
            )
        }

        fun build(
            routePoints: List<GeoCoordinate>,
            elevationResolver: (Double, Double) -> Double?,
            maxSamples: Int = MAX_SAMPLES,
        ): ElevationProfileScrubber {
            val elevations = routePoints.map { pt -> elevationResolver(pt.latDeg, pt.lonDeg) }
            return build(
                routePoints = routePoints,
                elevationSamplesMeters = elevations,
                maxSamples = maxSamples,
            )
        }

        fun build(
            routePoints: List<GeoCoordinate>,
            elevationSamplesMeters: List<Double?>,
            maxSamples: Int = MAX_SAMPLES,
        ): ElevationProfileScrubber {
            if (routePoints.size < 2 || elevationSamplesMeters.isEmpty()) return EMPTY

            val count = minOf(routePoints.size, elevationSamplesMeters.size)
            val validPoints = ArrayList<GeoCoordinate>(count)
            val rawElevations = ArrayList<Double?>(count)
            var finiteCount = 0
            for (i in 0 until count) {
                val pt = routePoints[i]
                if (!pt.latDeg.isFinite() || !pt.lonDeg.isFinite() ||
                    pt.latDeg !in -90.0..90.0 || pt.lonDeg !in -180.0..180.0
                ) {
                    continue
                }
                val ele = elevationSamplesMeters[i]?.takeIf { it.isFinite() }
                if (ele != null) finiteCount++
                validPoints.add(pt)
                rawElevations.add(ele)
            }
            if (validPoints.size < 2 || finiteCount == 0) return EMPTY

            val n = validPoints.size
            val cumDistMeters = DoubleArray(n)
            val latDeg = DoubleArray(n)
            val lonDeg = DoubleArray(n)
            latDeg[0] = validPoints[0].latDeg
            lonDeg[0] = validPoints[0].lonDeg
            var acc = 0.0
            for (i in 1 until n) {
                latDeg[i] = validPoints[i].latDeg
                lonDeg[i] = validPoints[i].lonDeg
                val seg = RouteManeuverExtractor.haversineMeters(
                    latDeg[i - 1],
                    lonDeg[i - 1],
                    latDeg[i],
                    lonDeg[i],
                )
                acc += if (seg.isFinite() && seg > 0.0) seg else 0.0
                cumDistMeters[i] = acc
            }
            val totalDistanceMeters = cumDistMeters.last()
            val filledElevations = fillMissingElevations(rawElevations, cumDistMeters)

            var gainMeters = 0.0
            var minEle = filledElevations[0]
            var maxEle = filledElevations[0]
            for (i in 1 until filledElevations.size) {
                val cur = filledElevations[i]
                val prev = filledElevations[i - 1]
                if (cur > prev) gainMeters += (cur - prev)
                if (cur < minEle) minEle = cur
                if (cur > maxEle) maxEle = cur
            }

            val cappedMax = maxSamples.coerceIn(2, MAX_SAMPLES)
            // Keep full up-to-maxSamples resolution on real-distance routes even with sparse vertices
            // (e.g., 3-vertex 90-degree turn), while avoiding duplicate samples on zero-length inputs.
            val targetSamples = if (totalDistanceMeters > 1e-9) {
                cappedMax
            } else {
                minOf(cappedMax, n)
            }

            val samples = ArrayList<ElevationScrubSample>(targetSamples)
            for (s in 0 until targetSamples) {
                val fraction = s.toDouble() / (targetSamples - 1).toDouble()
                samples.add(
                    samplePolyline(
                        cumDistMeters = cumDistMeters,
                        latDeg = latDeg,
                        lonDeg = lonDeg,
                        elevationsMeters = filledElevations,
                        totalDistanceMeters = totalDistanceMeters,
                        fraction = fraction,
                    ),
                )
            }

            return ElevationProfileScrubber(
                samples = samples,
                totalDistanceKm = totalDistanceMeters / 1_000.0,
                minElevationMeters = minEle,
                maxElevationMeters = maxEle,
                elevationGainMeters = gainMeters,
                polylineCumDistMeters = cumDistMeters,
                polylineLatDeg = latDeg,
                polylineLonDeg = lonDeg,
                polylineElevationsMeters = filledElevations,
                totalDistanceMeters = totalDistanceMeters,
            )
        }

        private fun samplePolyline(
            cumDistMeters: DoubleArray,
            latDeg: DoubleArray,
            lonDeg: DoubleArray,
            elevationsMeters: DoubleArray,
            totalDistanceMeters: Double,
            fraction: Double,
        ): ElevationScrubSample {
            val targetDist = fraction * totalDistanceMeters
            val segLo = locateSegmentIndex(cumDistMeters, targetDist)
            val segHi = (segLo + 1).coerceAtMost(cumDistMeters.lastIndex)

            val segStart = cumDistMeters[segLo]
            val segEnd = cumDistMeters[segHi]
            val segLen = segEnd - segStart
            val t = if (segLen > 1e-9) {
                ((targetDist - segStart) / segLen).coerceIn(0.0, 1.0)
            } else {
                if (fraction >= 1.0) 1.0 else 0.0
            }

            val lat = (latDeg[segLo] + (latDeg[segHi] - latDeg[segLo]) * t).coerceIn(-90.0, 90.0)
            var dLon = lonDeg[segHi] - lonDeg[segLo]
            if (dLon > 180.0) dLon -= 360.0 else if (dLon < -180.0) dLon += 360.0
            var lon = lonDeg[segLo] + dLon * t
            if (lon > 180.0) lon -= 360.0 else if (lon < -180.0) lon += 360.0
            val ele = elevationsMeters[segLo] + (elevationsMeters[segHi] - elevationsMeters[segLo]) * t

            val rawGrade = if (segLen >= 1.0) {
                ((elevationsMeters[segHi] - elevationsMeters[segLo]) / segLen) * 100.0
            } else if (totalDistanceMeters >= 1.0) {
                val dLo = (targetDist - GRADE_FALLBACK_HALF_WINDOW_METERS).coerceAtLeast(0.0)
                val dHi = (targetDist + GRADE_FALLBACK_HALF_WINDOW_METERS).coerceAtMost(totalDistanceMeters)
                val span = dHi - dLo
                if (span >= 1.0) {
                    val eLo = interpolateElevationAtDistance(cumDistMeters, elevationsMeters, dLo)
                    val eHi = interpolateElevationAtDistance(cumDistMeters, elevationsMeters, dHi)
                    ((eHi - eLo) / span) * 100.0
                } else {
                    0.0
                }
            } else {
                0.0
            }
            val grade = if (rawGrade.isFinite()) {
                rawGrade.coerceIn(-MAX_PLAUSIBLE_GRADE_PCT, MAX_PLAUSIBLE_GRADE_PCT)
            } else {
                0.0
            }

            return ElevationScrubSample(
                fraction = fraction,
                distanceKm = targetDist / 1_000.0,
                elevationMeters = ele,
                gradePercent = grade,
                coordinate = GeoCoordinate(latDeg = lat, lonDeg = lon),
            )
        }

        private fun locateSegmentIndex(cumDistMeters: DoubleArray, targetDistMeters: Double): Int {
            val lastIdx = cumDistMeters.lastIndex
            if (lastIdx <= 1) return 0
            if (targetDistMeters <= cumDistMeters[0]) return 0
            if (targetDistMeters >= cumDistMeters[lastIdx]) {
                // Step back over any zero-length trailing duplicates so interpolation uses the last real leg.
                var idx = lastIdx - 1
                while (idx > 0 && cumDistMeters[idx + 1] - cumDistMeters[idx] <= 1e-9) {
                    idx--
                }
                return idx
            }

            var lo = 0
            var hi = lastIdx
            while (lo + 1 < hi) {
                val mid = (lo + hi) ushr 1
                if (cumDistMeters[mid] <= targetDistMeters) lo = mid else hi = mid
            }
            return lo
        }

        private fun interpolateElevationAtDistance(
            cumDistMeters: DoubleArray,
            elevationsMeters: DoubleArray,
            targetDistMeters: Double,
        ): Double {
            val lo = locateSegmentIndex(cumDistMeters, targetDistMeters)
            val hi = (lo + 1).coerceAtMost(cumDistMeters.lastIndex)
            val segLen = cumDistMeters[hi] - cumDistMeters[lo]
            val t = if (segLen > 1e-9) ((targetDistMeters - cumDistMeters[lo]) / segLen).coerceIn(0.0, 1.0) else 0.0
            return elevationsMeters[lo] + (elevationsMeters[hi] - elevationsMeters[lo]) * t
        }

        private fun fillMissingElevations(
            raw: List<Double?>,
            cumDistMeters: DoubleArray,
        ): DoubleArray {
            val out = DoubleArray(raw.size)
            var firstKnown = -1
            for (i in raw.indices) {
                if (raw[i] != null) {
                    firstKnown = i
                    break
                }
            }
            if (firstKnown < 0) return out

            val firstVal = raw[firstKnown]!!
            for (i in 0..firstKnown) out[i] = firstVal

            var prevKnown = firstKnown
            for (i in (firstKnown + 1) until raw.size) {
                val cur = raw[i] ?: continue
                out[i] = cur
                val prevVal = raw[prevKnown]!!
                val spanDist = cumDistMeters[i] - cumDistMeters[prevKnown]
                for (k in (prevKnown + 1) until i) {
                    val t = if (spanDist > 1e-9) {
                        ((cumDistMeters[k] - cumDistMeters[prevKnown]) / spanDist).coerceIn(0.0, 1.0)
                    } else {
                        (k - prevKnown).toDouble() / (i - prevKnown).toDouble()
                    }
                    out[k] = prevVal + (cur - prevVal) * t
                }
                prevKnown = i
            }

            val lastVal = raw[prevKnown]!!
            for (i in (prevKnown + 1) until raw.size) out[i] = lastVal
            return out
        }
    }
}
