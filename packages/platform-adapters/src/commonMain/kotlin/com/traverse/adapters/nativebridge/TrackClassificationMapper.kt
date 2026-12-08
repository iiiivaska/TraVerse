package com.traverse.adapters.nativebridge

import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment

object TrackClassificationMapper {
    fun integrityFlagFor(classification: NativeAntiCheatResult?): IntegrityFlag =
        if (classification != null &&
            classification.status == TvRecStatus.OK &&
            classification.motorizedSegmentCount > 0
        ) {
            IntegrityFlag.TRIMMED_MOTORIZED
        } else {
            IntegrityFlag.CLEAN
        }

    fun buildSegments(
        fixes: List<NativeGpsFix>,
        classification: NativeAntiCheatResult?,
        dropDiscardedFixes: Boolean,
    ): List<TrackSegment> {
        if (fixes.isEmpty()) return emptyList()
        if (classification == null ||
            classification.status != TvRecStatus.OK ||
            classification.segments.isEmpty()
        ) {
            return buildRawSegments(fixes)
        }

        val cleanMask = BooleanArray(fixes.size)
        val motorizedMask = BooleanArray(fixes.size)
        val breakBefore = BooleanArray(fixes.size)

        for (seg in classification.segments) {
            when (seg.classification) {
                NativeSegmentClass.CLEAN,
                NativeSegmentClass.INTERPOLATED_GAP,
                NativeSegmentClass.UNVERIFIED_NO_TIMESTAMP -> {
                    val start = seg.startIndex.coerceAtLeast(0)
                    val end = seg.endIndex.coerceAtMost(fixes.size)
                    for (i in start until end) {
                        cleanMask[i] = true
                    }
                }

                NativeSegmentClass.BREAK_TELEPORT -> {
                    val target = seg.endIndex - 1
                    if (target in fixes.indices) {
                        breakBefore[target] = true
                    }
                }

                else -> Unit
            }
        }

        for (seg in classification.segments) {
            if (seg.classification != NativeSegmentClass.SUSPECTED_MOTORIZED) continue
            val start = seg.startIndex.coerceAtLeast(0)
            val end = seg.endIndex.coerceAtMost(fixes.size)
            val from = if (start in fixes.indices && cleanMask[start] && start + 1 < end) {
                start + 1
            } else {
                start
            }
            for (i in from until end) {
                motorizedMask[i] = true
            }
        }

        val result = ArrayList<TrackSegment>()
        var currentPoints = ArrayList<TrackPoint>()
        var currentMotorized = false
        var prevInputSegment = Int.MIN_VALUE
        var outIndex = 0

        for (i in fixes.indices) {
            val fix = fixes[i]
            if (!isValidCoordinate(fix.latDeg, fix.lonDeg) || fix.timestampMs < 0L) continue
            if (dropDiscardedFixes && i < classification.pointDiscarded.size && classification.pointDiscarded[i]) {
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
            val motorized = motorizedMask[i]
            val shouldSplit = currentPoints.isNotEmpty() && (
                breakBefore[i] ||
                    fix.segmentIndex != prevInputSegment ||
                    motorized != currentMotorized
                )
            if (shouldSplit) {
                result.add(
                    TrackSegment(
                        index = outIndex++,
                        points = currentPoints,
                        suspectedMotorized = currentMotorized,
                    ),
                )
                currentPoints = ArrayList()
            }
            if (currentPoints.isEmpty()) {
                currentMotorized = motorized
            }
            currentPoints.add(point)
            prevInputSegment = fix.segmentIndex
        }

        if (currentPoints.isNotEmpty()) {
            result.add(
                TrackSegment(
                    index = outIndex,
                    points = currentPoints,
                    suspectedMotorized = currentMotorized,
                ),
            )
        }
        return result
    }

    private fun buildRawSegments(fixes: List<NativeGpsFix>): List<TrackSegment> {
        val grouped = LinkedHashMap<Int, MutableList<TrackPoint>>()
        for (fix in fixes) {
            if (!isValidCoordinate(fix.latDeg, fix.lonDeg) || fix.timestampMs < 0L) continue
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
        return grouped.entries.map { (segIdx, pts) ->
            TrackSegment(index = segIdx, points = pts)
        }
    }

    private fun isValidCoordinate(lat: Double, lon: Double): Boolean =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
}
