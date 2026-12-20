package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import kotlin.math.roundToLong

object PlannedRouteGpxSerializer {
    private const val DEFAULT_ROUTE_NAME: String = "TraVerse Route"
    private const val COORD_DECIMALS: Int = 6
    private const val ELEVATION_DECIMALS: Int = 1

    private data class ResolvedGpxWaypoint(
        val coordinate: GeoCoordinate,
        val escapedName: String,
    )

    fun serialize(
        route: Route,
        selectedHexes: List<SelectedRouteHex> = emptyList(),
        routeName: String = route.name,
        waypointNames: List<String> = emptyList(),
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): String {
        val decodedPoints = QuestRouteMetricsCalculator.decodePolyline(
            encoded = route.encodedPolyline,
            precision = route.polylinePrecision,
        )
        return serialize(
            routeName = routeName,
            routePoints = decodedPoints,
            selectedHexes = selectedHexes,
            waypointNames = waypointNames,
            metadataDescription = metadataDescription,
            elevationResolver = elevationResolver,
        )
    }

    fun serialize(
        routeName: String,
        routePoints: List<GeoCoordinate>,
        selectedHexes: List<SelectedRouteHex> = emptyList(),
        waypointNames: List<String> = emptyList(),
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): String {
        val resolvedWaypoints = selectedHexes.mapIndexed { index, hex ->
            val wptName = waypointNames.getOrNull(index)
                ?.let(::escapeXml)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Hex ${index + 1}"
            ResolvedGpxWaypoint(coordinate = hex.center, escapedName = wptName)
        }
        return serializeResolved(
            routeName = routeName,
            routePoints = routePoints,
            waypoints = resolvedWaypoints,
            metadataDescription = metadataDescription,
            elevationResolver = elevationResolver,
        )
    }

    fun serializeWaypoints(
        route: Route,
        waypoints: List<PlannedWaypoint> = emptyList(),
        routeName: String = route.name,
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): String {
        val decodedPoints = QuestRouteMetricsCalculator.decodePolyline(
            encoded = route.encodedPolyline,
            precision = route.polylinePrecision,
        )
        return serializeWaypoints(
            routeName = routeName,
            routePoints = decodedPoints,
            waypoints = waypoints,
            metadataDescription = metadataDescription,
            elevationResolver = elevationResolver,
        )
    }

    fun serializeWaypoints(
        routeName: String,
        routePoints: List<GeoCoordinate>,
        waypoints: List<PlannedWaypoint> = emptyList(),
        metadataDescription: String? = null,
        elevationResolver: ((Double, Double) -> Double?)? = null,
    ): String {
        val resolvedWaypoints = waypoints.mapIndexed { index, pin ->
            val wptName = pin.label
                ?.let(::escapeXml)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Точка ${index + 1}"
            ResolvedGpxWaypoint(coordinate = pin.coordinate, escapedName = wptName)
        }
        return serializeResolved(
            routeName = routeName,
            routePoints = routePoints,
            waypoints = resolvedWaypoints,
            metadataDescription = metadataDescription,
            elevationResolver = elevationResolver,
        )
    }

    private fun serializeResolved(
        routeName: String,
        routePoints: List<GeoCoordinate>,
        waypoints: List<ResolvedGpxWaypoint>,
        metadataDescription: String?,
        elevationResolver: ((Double, Double) -> Double?)?,
    ): String {
        require(routePoints.size >= 2) {
            "At least two route points are required for GPX serialization"
        }

        // WHY: 02-features-and-mvp-scope.md §6.3 — personal bike-computer routes preserve unclipped start/end points.
        val safeName = escapeXml(routeName).trim().ifEmpty { DEFAULT_ROUTE_NAME }
        val safeDesc = metadataDescription?.let(::escapeXml)?.trim()?.takeIf { it.isNotEmpty() }

        val sb = StringBuilder(256 + routePoints.size * 96 + waypoints.size * 96)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"TraVerse\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata>\n")
        sb.append("    <name>").append(safeName).append("</name>\n")
        if (safeDesc != null) {
            sb.append("    <desc>").append(safeDesc).append("</desc>\n")
        }
        sb.append("  </metadata>\n")

        for (waypoint in waypoints) {
            val elev = resolveFiniteElevation(elevationResolver, waypoint.coordinate)
            sb.append("  <wpt lat=\"")
                .append(formatDecimal(waypoint.coordinate.latDeg, COORD_DECIMALS))
                .append("\" lon=\"")
                .append(formatDecimal(waypoint.coordinate.lonDeg, COORD_DECIMALS))
                .append("\">\n")
            if (elev != null) {
                sb.append("    <ele>").append(formatDecimal(elev, ELEVATION_DECIMALS)).append("</ele>\n")
            }
            sb.append("    <name>").append(waypoint.escapedName).append("</name>\n")
            sb.append("  </wpt>\n")
        }

        sb.append("  <rte>\n")
        sb.append("    <name>").append(safeName).append("</name>\n")
        for (point in routePoints) {
            appendPointElement(
                sb = sb,
                indent = "    ",
                tag = "rtept",
                point = point,
                elevation = resolveFiniteElevation(elevationResolver, point),
            )
        }
        sb.append("  </rte>\n")

        sb.append("  <trk>\n")
        sb.append("    <name>").append(safeName).append("</name>\n")
        sb.append("    <trkseg>\n")
        for (point in routePoints) {
            appendPointElement(
                sb = sb,
                indent = "      ",
                tag = "trkpt",
                point = point,
                elevation = resolveFiniteElevation(elevationResolver, point),
            )
        }
        sb.append("    </trkseg>\n")
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    private fun resolveFiniteElevation(
        elevationResolver: ((Double, Double) -> Double?)?,
        point: GeoCoordinate,
    ): Double? = elevationResolver?.invoke(point.latDeg, point.lonDeg)?.takeIf { it.isFinite() }

    private fun appendPointElement(
        sb: StringBuilder,
        indent: String,
        tag: String,
        point: GeoCoordinate,
        elevation: Double?,
    ) {
        sb.append(indent)
            .append('<').append(tag)
            .append(" lat=\"").append(formatDecimal(point.latDeg, COORD_DECIMALS))
            .append("\" lon=\"").append(formatDecimal(point.lonDeg, COORD_DECIMALS))
            .append('"')
        if (elevation != null) {
            sb.append(">\n")
                .append(indent).append("  <ele>")
                .append(formatDecimal(elevation, ELEVATION_DECIMALS))
                .append("</ele>\n")
                .append(indent).append("</").append(tag).append(">\n")
        } else {
            sb.append(" />\n")
        }
    }

    internal fun escapeXml(value: String): String {
        val sb = StringBuilder(value.length + 16)
        for (ch in value) {
            val code = ch.code
            if ((code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) || code in 0xFFFE..0xFFFF) {
                continue
            }
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    internal fun formatDecimal(value: Double, decimals: Int): String {
        require(value.isFinite()) { "GPX numeric value must be finite" }
        require(decimals in 0..9) { "Unsupported decimal precision: $decimals" }
        var scale = 1L
        repeat(decimals) { scale *= 10L }
        val scaled = (value * scale.toDouble()).roundToLong()
        if (scaled == 0L) {
            return if (decimals == 0) "0" else "0." + "0".repeat(decimals)
        }
        val negative = scaled < 0L
        val absScaled = if (negative) -scaled else scaled
        val whole = absScaled / scale
        val frac = absScaled % scale
        val prefix = if (negative) "-" else ""
        if (decimals == 0) {
            return "$prefix$whole"
        }
        val fracStr = frac.toString().padStart(decimals, '0')
        return "$prefix$whole.$fracStr"
    }
}
