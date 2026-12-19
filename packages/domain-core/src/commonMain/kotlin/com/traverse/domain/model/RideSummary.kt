package com.traverse.domain.model

import kotlinx.serialization.Serializable

/**
 * Lightweight Ride metadata projection for Ride History lists without deserializing `track_json`.
 */
@Serializable
data class RideSummary(
    val id: UuidV7,
    val riderId: UuidV7,
    val bikeId: UuidV7? = null,
    val questId: UuidV7? = null,
    val title: String? = null,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceMeters: Double,
    val unlockedHexCount: Int,
    val provenance: RideProvenance,
) {
    init {
        require(startedAtMs >= 0L) { "startedAtMs must be non-negative" }
        require(endedAtMs >= startedAtMs) { "endedAtMs ($endedAtMs) must be >= startedAtMs ($startedAtMs)" }
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "distanceMeters must be finite and non-negative"
        }
        require(unlockedHexCount >= 0) { "unlockedHexCount must be non-negative" }
    }

    val durationMs: Long
        get() = endedAtMs - startedAtMs

    override fun toString(): String = "RideSummary(<redacted>)"

    companion object {
        fun fromRide(ride: Ride): RideSummary = RideSummary(
            id = ride.id,
            riderId = ride.riderId,
            bikeId = ride.bikeId,
            questId = ride.questId,
            title = ride.title,
            startedAtMs = ride.startedAtMs,
            endedAtMs = ride.endedAtMs,
            distanceMeters = ride.distanceMeters,
            unlockedHexCount = ride.unlockedHexIds.size,
            provenance = ride.provenance,
        )
    }
}
