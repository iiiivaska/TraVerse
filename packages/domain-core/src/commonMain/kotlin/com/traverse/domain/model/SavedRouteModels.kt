package com.traverse.domain.model

import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import kotlinx.serialization.Serializable

/** Origin of a saved planned cycling Route in the Rider's library. */
@Serializable
enum class SavedRouteSource(val storageCode: String) {
    MANUAL("MANUAL"),
    SMART_LOOP("SMART_LOOP"),
    IMPORTED_GPX("IMPORTED_GPX"),
    PAST_RIDE("PAST_RIDE"),
    ;

    companion object {
        fun fromStorageCode(raw: String?): SavedRouteSource {
            val normalized = raw?.trim()?.uppercase() ?: return MANUAL
            return entries.firstOrNull { it.storageCode == normalized } ?: MANUAL
        }
    }
}

/**
 * Persisted planned cycling Route (CONTEXT.md: Route, strictly stored as polyline6 + waypoints,
 * never as Valhalla graph edge IDs). Strictly separate from Rides and unlocked Hexes.
 */
@Serializable
data class SavedRoute(
    val id: UuidV7,
    val title: String,
    val regionPackId: String,
    val encodedPolyline6: String,
    val waypoints: List<GeoCoordinate> = emptyList(),
    val distanceMeters: Double,
    val elevationGainMeters: Double = 0.0,
    val estimatedMinutes: Int = 0,
    val bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    val roadPreference: RoadPreference = RoadPreference.BIKE_PATHS_QUIET,
    val routeOptimization: RouteOptimization = RouteOptimization.FASTEST,
    val isLoop: Boolean = false,
    val isFavorite: Boolean = false,
    val source: SavedRouteSource = SavedRouteSource.MANUAL,
    val createdAtMs: Long,
    val lastUsedAtMs: Long = createdAtMs,
) {
    init {
        require(title.isNotBlank()) { "SavedRoute title must not be blank" }
        require(regionPackId.isNotBlank()) { "SavedRoute regionPackId must not be blank" }
        require(encodedPolyline6.isNotBlank()) { "SavedRoute encodedPolyline6 must not be blank" }
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "SavedRoute distanceMeters must be finite and non-negative"
        }
        require(elevationGainMeters.isFinite() && elevationGainMeters >= 0.0) {
            "SavedRoute elevationGainMeters must be finite and non-negative"
        }
        require(estimatedMinutes >= 0) { "SavedRoute estimatedMinutes must be non-negative" }
        require(createdAtMs >= 0L) { "SavedRoute createdAtMs must be non-negative" }
        require(lastUsedAtMs >= 0L) { "SavedRoute lastUsedAtMs must be non-negative" }
    }

    fun toDomainRoute(): Route = Route(
        id = id,
        name = title,
        encodedPolyline = encodedPolyline6,
        polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
        distanceMeters = distanceMeters,
        createdAtMs = createdAtMs,
    )

    // INVARIANT: ADR-006 §5.2 — never leak route titles, polylines, or waypoints into logs/breadcrumbs.
    override fun toString(): String = "SavedRoute(<redacted>)"
}
