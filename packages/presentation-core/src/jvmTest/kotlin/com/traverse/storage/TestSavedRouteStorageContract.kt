package com.traverse.storage

// Test-only mirror of packages/storage SavedRouteRecord & SavedRouteStorage bytecode contract
// (isolated to :packages:presentation-core:jvmTest because L3 -> L1 DAG forbids depending on :packages:storage).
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
    val sourceKind: String = "USER_PLANNED",
    val createdAtMs: Long,
    val lastUsedAtMs: Long,
)

interface SavedRouteStorage {
    suspend fun saveSavedRoute(
        record: SavedRouteRecord,
        originSource: String = "NATIVE_GPS",
    )

    suspend fun listSavedRoutes(regionPackId: String? = null): List<SavedRouteRecord>

    suspend fun getSavedRoute(id: String): SavedRouteRecord?

    suspend fun setSavedRouteFavorite(id: String, isFavorite: Boolean): Boolean

    suspend fun touchSavedRouteUsed(id: String, usedAtMs: Long): Boolean

    suspend fun renameSavedRoute(id: String, title: String): Boolean

    suspend fun deleteSavedRoute(id: String): Boolean
}
