package com.traverse.storage

import kotlinx.serialization.Serializable

/**
 * Durable record for a Saved Route stored strictly in `main.sqlite` (`saved_routes`).
 *
 * INVARIANT (Apple 5.1.3 / ADR-003): saved routes must never originate from `APPLE_HEALTHKIT`.
 * INVARIANT (ADR-006): `toString()` redacts geometry, waypoints, title, and region pack identifiers.
 */
@Serializable
data class SavedRouteRecord(
    val id: String,
    val title: String,
    val regionPackId: String,
    val encodedPolyline6: String,
    val waypointsJson: String,
    val distanceMeters: Double,
    val elevationGainMeters: Double,
    val estimatedMinutes: Int,
    val bikeProfile: String,
    val roadPreference: String,
    val routeOptimization: String,
    val isLoop: Boolean = false,
    val isFavorite: Boolean = false,
    val sourceKind: String = SOURCE_USER_PLANNED,
    val createdAtMs: Long,
    val lastUsedAtMs: Long,
) {
    init {
        require(id.isNotBlank()) { "SavedRouteRecord.id must not be blank" }
        require(title.isNotBlank()) { "SavedRouteRecord.title must not be blank" }
        require(regionPackId.isNotBlank()) { "SavedRouteRecord.regionPackId must not be blank" }
        require(encodedPolyline6.isNotBlank()) { "SavedRouteRecord.encodedPolyline6 must not be blank" }
        require(waypointsJson.isNotBlank()) { "SavedRouteRecord.waypointsJson must not be blank" }
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "SavedRouteRecord.distanceMeters must be finite and >= 0"
        }
        require(elevationGainMeters.isFinite() && elevationGainMeters >= 0.0) {
            "SavedRouteRecord.elevationGainMeters must be finite and >= 0"
        }
        require(estimatedMinutes >= 0) { "SavedRouteRecord.estimatedMinutes must be >= 0" }
        require(bikeProfile.isNotBlank()) { "SavedRouteRecord.bikeProfile must not be blank" }
        require(roadPreference.isNotBlank()) { "SavedRouteRecord.roadPreference must not be blank" }
        require(routeOptimization.isNotBlank()) { "SavedRouteRecord.routeOptimization must not be blank" }
        require(sourceKind.isNotBlank()) { "SavedRouteRecord.sourceKind must not be blank" }
        require(!isForbiddenHealthKitSource(sourceKind)) {
            "Apple 5.1.3 violation: SavedRouteRecord cannot originate from APPLE_HEALTHKIT"
        }
        require(createdAtMs >= 0L) { "SavedRouteRecord.createdAtMs must be >= 0" }
        require(lastUsedAtMs >= 0L) { "SavedRouteRecord.lastUsedAtMs must be >= 0" }
    }

    override fun toString(): String = "SavedRouteRecord(<redacted>)"

    companion object {
        const val DEFAULT_ORIGIN_SOURCE: String = "NATIVE_GPS"
        const val SOURCE_USER_PLANNED: String = "USER_PLANNED"
        const val FORBIDDEN_HEALTHKIT_SOURCE: String = "APPLE_HEALTHKIT"

        fun isForbiddenHealthKitSource(raw: String): Boolean {
            val normalized = raw.trim().uppercase()
            return normalized == FORBIDDEN_HEALTHKIT_SOURCE ||
                normalized == "HEALTHKIT" ||
                normalized.contains("HEALTHKIT")
        }
    }
}

interface SavedRouteStorage {
    suspend fun saveSavedRoute(
        record: SavedRouteRecord,
        originSource: String = SavedRouteRecord.DEFAULT_ORIGIN_SOURCE,
    )

    suspend fun listSavedRoutes(regionPackId: String? = null): List<SavedRouteRecord>

    suspend fun getSavedRoute(id: String): SavedRouteRecord?

    suspend fun setSavedRouteFavorite(id: String, isFavorite: Boolean): Boolean

    suspend fun touchSavedRouteUsed(id: String, usedAtMs: Long): Boolean

    suspend fun renameSavedRoute(id: String, title: String): Boolean

    suspend fun deleteSavedRoute(id: String): Boolean
}
