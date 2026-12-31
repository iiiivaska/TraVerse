package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Valhalla may split a straight edge at a via point. Preserve reversals, corners and traversal order.
internal fun previewShapeKey(points: List<GeoCoordinate>): String {
    val result = ArrayList<GeoCoordinate>()
    fun units(value: Double) = (value * 1_000_000).roundToLong()
    for (p in points) {
        if (result.lastOrNull() == p) continue
        while (result.size >= 2) {
            val a = result[result.lastIndex - 1]
            val b = result.last()
            val x = units(b.lonDeg - a.lonDeg)
            val y = units(b.latDeg - a.latDeg)
            val dx = units(p.lonDeg - b.lonDeg)
            val dy = units(p.latDeg - b.latDeg)
            if (x * dy != y * dx || x * dx + y * dy <= 0) break
            result.removeAt(result.lastIndex)
        }
        result.add(p)
    }
    return QuestRouteMetricsCalculator.encodePolyline(result, precision = 6)
}

internal fun previewDirection(points: List<GeoCoordinate>): String {
    val first = points.first()
    var distance = 0.0
    var initial = ""
    var previous = first
    var firstTurn: String? = null
    for (point in points.drop(1)) {
        val length = ExactWaypointRoutePlanner.haversineMeters(previous, point)
        if (length < 1.0) continue
        val north = point.latDeg - previous.latDeg
        val east = ((point.lonDeg - previous.lonDeg + 540.0) % 360.0 - 180.0) * cos(previous.latDeg * PI / 180.0)
        val heading = if (abs(north) > abs(east)) {
            if (north > 0) "север" else "юг"
        } else {
            if (east > 0) "восток" else "запад"
        }
        if (initial.isEmpty()) initial = heading
        if (heading != initial && distance >= 10.0 && length >= 10.0) {
            val turn = "на $heading через ${distance.roundToInt()} м"
            if (firstTurn == null) {
                firstTurn = turn
                initial = heading
            } else {
                return "$firstTurn · $turn"
            }
        }
        previous = point
        distance += length
    }
    return firstTurn ?: "На $initial"
}
