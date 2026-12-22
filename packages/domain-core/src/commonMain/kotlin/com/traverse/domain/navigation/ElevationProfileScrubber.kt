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
 * Precomputes up to 128 equidistant elevation samples along a Route for O(1), 60/120 FPS
 * interactive elevation scrubbing with smooth linear interpolation of coordinate, elevation,
 * and grade without mutating map Fog of War state.
 */
class ElevationProfileScrubber private constructor(
    val samples: List<ElevationScrubSample>,
    val totalDistanceKm: Double,
    val minElevationMeters: Double?,
    val maxElevationMeters: Double?,
    val elevationGainMeters: Double,
) {
    val isEmpty: Boolean
        get() = samples.isEmpty()

    /** O(1) array-indexed lookup with smooth linear interpolation across [0.0, 1.0]. */
    fun sampleAt(fraction: Double): ElevationScrubSample? {
        if (samples.isEmpty()) return null
        if (samples.size == 1) return samples[0]

        val clamped = if (fraction.isFinite()) fraction.coerceIn(0.0, 1.0) else 0.0
        val lastIdx = samples.size - 1
        val scaled = clamped * lastIdx.toDouble()
        val lo = scaled.toInt().coerceIn(0, lastIdx)
        val hi = (lo + 1).coerceAtMost(lastIdx)
        if (lo == hi) return samples[lo]

        val t = (scaled - lo.toDouble()).coerceIn(0.0, 1.0)
        val a = samples[lo]
        val b = samples[hi]
        return ElevationScrubSample(
            fraction = clamped,
            distanceKm = a.distanceKm + (b.distanceKm - a.distanceKm) * t,
            elevationMeters = a.elevationMeters + (b.elevationMeters - a.elevationMeters) * t,
            gradePercent = a.gradePercent + (b.gradePercent - a.gradePercent) * t,
            coordinate = GeoCoordinate(
                latDeg = (a.coordinate.latDeg + (b.coordinate.latDeg - a.coordinate.latDeg) * t).coerceIn(-90.0, 90.0),
                lonDeg = (a.coordinate.lonDeg + (b.coordinate.lonDeg - a.coordinate.lonDeg) * t).coerceIn(-180.0, 180.0),
            ),
        )
    }

    override fun toString(): String = "ElevationProfileScrubber(samples=${samples.size})"

    companion object {
        const val MAX_SAMPLES: Int = 128
        const val MAX_PLAUSIBLE_GRADE_PCT: Double = 45.0

        val EMPTY: ElevationProfileScrubber = ElevationProfileScrubber(
            samples = emptyList(),
            totalDistanceKm = 0.0,
            minElevationMeters = null,
            maxElevationMeters = null,
            elevationGainMeters = 0.0,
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

            val cumDistMeters = DoubleArray(validPoints.size)
            var acc = 0.0
            for (i in 1 until validPoints.size) {
                val seg = RouteManeuverExtractor.haversineMeters(
                    validPoints[i - 1].latDeg,
                    validPoints[i - 1].lonDeg,
                    validPoints[i].latDeg,
                    validPoints[i].lonDeg,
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
            val targetSamples = minOf(cappedMax, validPoints.size)

            val sampledDist = DoubleArray(targetSamples)
            val sampledEle = DoubleArray(targetSamples)
            val sampledCoord = Array(targetSamples) { validPoints[0] }

            var srcIdx = 0
            for (s in 0 until targetSamples) {
                val fraction = s.toDouble() / (targetSamples - 1).toDouble()
                val targetDist = fraction * totalDistanceMeters
                while (srcIdx + 1 < validPoints.lastIndex && cumDistMeters[srcIdx + 1] < targetDist) {
                    srcIdx++
                }
                val segStart = cumDistMeters[srcIdx]
                val segEnd = cumDistMeters[srcIdx + 1]
                val segLen = segEnd - segStart
                val t = if (segLen > 1e-9) {
                    ((targetDist - segStart) / segLen).coerceIn(0.0, 1.0)
                } else {
                    if (s == targetSamples - 1) 1.0 else 0.0
                }
                val a = validPoints[srcIdx]
                val b = validPoints[srcIdx + 1]
                sampledDist[s] = targetDist
                sampledEle[s] = filledElevations[srcIdx] + (filledElevations[srcIdx + 1] - filledElevations[srcIdx]) * t
                sampledCoord[s] = GeoCoordinate(
                    latDeg = (a.latDeg + (b.latDeg - a.latDeg) * t).coerceIn(-90.0, 90.0),
                    lonDeg = (a.lonDeg + (b.lonDeg - a.lonDeg) * t).coerceIn(-180.0, 180.0),
                )
            }

            val samples = ArrayList<ElevationScrubSample>(targetSamples)
            for (s in 0 until targetSamples) {
                val loIdx = (s - 1).coerceAtLeast(0)
                val hiIdx = (s + 1).coerceAtMost(targetSamples - 1)
                val dMeters = sampledDist[hiIdx] - sampledDist[loIdx]
                val rawGrade = if (dMeters >= 1.0) {
                    ((sampledEle[hiIdx] - sampledEle[loIdx]) / dMeters) * 100.0
                } else {
                    0.0
                }
                val grade = if (rawGrade.isFinite()) {
                    rawGrade.coerceIn(-MAX_PLAUSIBLE_GRADE_PCT, MAX_PLAUSIBLE_GRADE_PCT)
                } else {
                    0.0
                }
                val fraction = s.toDouble() / (targetSamples - 1).toDouble()
                samples.add(
                    ElevationScrubSample(
                        fraction = fraction,
                        distanceKm = sampledDist[s] / 1_000.0,
                        elevationMeters = sampledEle[s],
                        gradePercent = grade,
                        coordinate = sampledCoord[s],
                    ),
                )
            }

            return ElevationProfileScrubber(
                samples = samples,
                totalDistanceKm = totalDistanceMeters / 1_000.0,
                minElevationMeters = minEle,
                maxElevationMeters = maxEle,
                elevationGainMeters = gainMeters,
            )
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
