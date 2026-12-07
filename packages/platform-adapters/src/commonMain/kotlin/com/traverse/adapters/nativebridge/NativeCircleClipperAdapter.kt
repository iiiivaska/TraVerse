package com.traverse.adapters.nativebridge

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.ClipCircle
import com.traverse.domain.ports.ClippedTrackResult
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class NativeCircleClipperAdapter(
    private val bridge: NativeRecordingBridge,
    private val hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
) : CircleClipperPort {
    override fun clipTrackAndHexes(
        track: Track,
        rideHexIds: Set<HexId>,
        circles: List<ClipCircle>,
        extraTrimMinMeters: Double,
        extraTrimMaxMeters: Double,
        seed: Long,
    ): ClippedTrackResult {
        require(extraTrimMinMeters.isFinite() && extraTrimMinMeters >= 0.0) {
            "extraTrimMinMeters must be finite and non-negative"
        }
        require(extraTrimMaxMeters.isFinite() && extraTrimMaxMeters >= extraTrimMinMeters) {
            "extraTrimMaxMeters must be finite and >= extraTrimMinMeters"
        }
        if (circles.isEmpty()) {
            return ClippedTrackResult(
                segments = track.segments,
                survivingHexIds = rideHexIds,
                appliedTrimMeters = 0.0,
            )
        }

        val nativePoints = ArrayList<NativeGpsFix>()
        for (segment in track.segments) {
            for (pt in segment.points) {
                nativePoints.add(
                    NativeGpsFix(
                        timestampMs = pt.timestampMs,
                        latDeg = pt.latDeg,
                        lonDeg = pt.lonDeg,
                        altitudeM = pt.altitudeMeters?.toFloat() ?: Float.NaN,
                        horizontalAccuracyM = pt.horizontalAccuracyMeters?.toFloat() ?: 0f,
                        speedMps = pt.speedMps?.toFloat() ?: Float.NaN,
                        segmentIndex = segment.index,
                        flags = 0,
                    ),
                )
            }
        }
        if (nativePoints.isEmpty()) {
            return ClippedTrackResult(
                segments = emptyList(),
                survivingHexIds = emptySet(),
                appliedTrimMeters = extraTrimMinMeters,
            )
        }

        val nativeCircles = circles.map { circle ->
            NativeClipCircle(
                centerLatDeg = circle.centerLatDeg,
                centerLonDeg = circle.centerLonDeg,
                radiusMeters = circle.radiusMeters,
            )
        }

        val nativeResult = bridge.clipCircles(
            points = nativePoints,
            circles = nativeCircles,
            minTrimMeters = extraTrimMinMeters,
            maxTrimMeters = extraTrimMaxMeters,
            seed = seed,
        )
        check(nativeResult.status == TvRecStatus.OK) {
            "Native circle clipper failed with status=${nativeResult.status}"
        }

        val clippedSegments = groupClippedPoints(nativeResult.points)
        val appliedTrim = nativeResult.appliedTrimMeters.coerceIn(extraTrimMinMeters, extraTrimMaxMeters)
        val survivingHexes = filterSurvivingHexes(
            rideHexIds = rideHexIds,
            clippedSegments = clippedSegments,
            circles = circles,
            appliedTrimMeters = appliedTrim,
        )

        return ClippedTrackResult(
            segments = clippedSegments,
            survivingHexIds = survivingHexes,
            appliedTrimMeters = appliedTrim,
        )
    }

    private fun groupClippedPoints(points: List<NativeGpsFix>): List<TrackSegment> {
        if (points.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<Int, MutableList<TrackPoint>>()
        for (fix in points) {
            if (!fix.latDeg.isFinite() || !fix.lonDeg.isFinite() ||
                fix.latDeg !in -90.0..90.0 || fix.lonDeg !in -180.0..180.0 ||
                fix.timestampMs < 0L
            ) {
                continue
            }
            val point = TrackPoint(
                latDeg = fix.latDeg,
                lonDeg = fix.lonDeg,
                timestampMs = fix.timestampMs,
                altitudeMeters = fix.altitudeM.takeIf { it.isFinite() }?.toDouble(),
                horizontalAccuracyMeters = fix.horizontalAccuracyM.takeIf { it.isFinite() && it >= 0f }?.toDouble(),
                speedMps = fix.speedMps.takeIf { it.isFinite() && it >= 0f }?.toDouble(),
            )
            grouped.getOrPut(fix.segmentIndex.coerceAtLeast(0)) { ArrayList() }.add(point)
        }
        return grouped.entries.mapIndexed { idx, (_, pts) ->
            TrackSegment(index = idx, points = pts)
        }
    }

    private fun filterSurvivingHexes(
        rideHexIds: Set<HexId>,
        clippedSegments: List<TrackSegment>,
        circles: List<ClipCircle>,
        appliedTrimMeters: Double,
    ): Set<HexId> {
        // INVARIANT: ADR-003 §2.5 fail-closed — never return unfiltered Hexes when Privacy Zones are active without a resolver.
        if (clippedSegments.isEmpty() || rideHexIds.isEmpty()) return emptySet()
        val resolver = hexCenterResolver ?: return emptySet()
        val surviving = LinkedHashSet<HexId>(rideHexIds.size)
        for (hexId in rideHexIds) {
            val center = resolver(hexId) ?: continue
            val masked = circles.any { circle ->
                haversineMeters(
                    center.latDeg,
                    center.lonDeg,
                    circle.centerLatDeg,
                    circle.centerLonDeg,
                ) <= circle.radiusMeters + appliedTrimMeters
            }
            if (!masked) {
                surviving.add(hexId)
            }
        }
        return surviving
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * DEG_TO_RAD
        val dLon = (lon2 - lon1) * DEG_TO_RAD
        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = sinLat * sinLat + cos(lat1 * DEG_TO_RAD) * cos(lat2 * DEG_TO_RAD) * sinLon * sinLon
        return 2.0 * EARTH_RADIUS_METERS * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    companion object {
        private const val EARTH_RADIUS_METERS: Double = 6_371_000.0
        private const val DEG_TO_RAD: Double = PI / 180.0
    }
}
