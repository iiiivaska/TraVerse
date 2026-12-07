package com.traverse.presentation.core

import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal object GeoMath {
    private const val EARTH_RADIUS_METERS: Double = 6_371_000.0

    fun haversineMeters(from: TrackPoint, to: TrackPoint): Double =
        haversineMeters(from.latDeg, from.lonDeg, to.latDeg, to.lonDeg)

    fun haversineMeters(
        fromLatDeg: Double,
        fromLonDeg: Double,
        toLatDeg: Double,
        toLonDeg: Double,
    ): Double {
        val lat1 = fromLatDeg * PI / 180.0
        val lat2 = toLatDeg * PI / 180.0
        val dLat = lat2 - lat1
        val dLon = (toLonDeg - fromLonDeg) * PI / 180.0
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun trackDistanceMeters(track: Track): Double {
        var total = 0.0
        for (segment in track.segments) {
            if (segment.suspectedMotorized) continue
            val pts = segment.points
            for (i in 1 until pts.size) {
                total += haversineMeters(pts[i - 1], pts[i])
            }
        }
        return total
    }
}
