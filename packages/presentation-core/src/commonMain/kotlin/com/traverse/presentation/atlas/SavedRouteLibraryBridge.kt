package com.traverse.presentation.atlas

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.ports.StoragePort

internal expect fun resolvePlatformSavedRouteLibrary(storagePort: StoragePort): SavedRouteLibraryPort?

internal fun resolveDefaultSavedRouteLibrary(storagePort: StoragePort): SavedRouteLibraryPort =
    (storagePort as? SavedRouteLibraryPort)
        ?: resolvePlatformSavedRouteLibrary(storagePort)
        ?: InMemorySavedRouteLibraryPort()

private val WAYPOINT_OBJECT_REGEX = Regex("""\{[^{}]*\}""")
private val WAYPOINT_LAT_REGEX = Regex(""""(?:lat|latDeg)"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")
private val WAYPOINT_LON_REGEX = Regex(""""(?:lon|lonDeg)"\s*:\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""")

internal fun encodeSavedRouteWaypointsJson(waypoints: List<GeoCoordinate>): String {
    if (waypoints.isEmpty()) return "[]"
    val sb = StringBuilder(waypoints.size * 40 + 2)
    sb.append('[')
    for (i in waypoints.indices) {
        if (i > 0) sb.append(',')
        val wp = waypoints[i]
        sb.append("{\"lat\":").append(wp.latDeg).append(",\"lon\":").append(wp.lonDeg).append('}')
    }
    sb.append(']')
    return sb.toString()
}

internal fun decodeSavedRouteWaypointsJson(raw: String): List<GeoCoordinate> {
    if (raw.isBlank() || raw.trim() == "[]") return emptyList()
    val result = mutableListOf<GeoCoordinate>()
    for (match in WAYPOINT_OBJECT_REGEX.findAll(raw)) {
        val body = match.value
        val lat = WAYPOINT_LAT_REGEX.find(body)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
        val lon = WAYPOINT_LON_REGEX.find(body)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
        if (lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0) {
            result.add(GeoCoordinate(lat, lon))
        }
    }
    return result
}
