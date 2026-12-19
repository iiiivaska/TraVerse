package com.traverse.domain.model

import kotlinx.serialization.Serializable

/**
 * Bicycle registered in a Rider's garage whose cumulative distance is tracked from Rides (CONTEXT.md: Bike).
 */
@Serializable
data class Bike(
    val id: UuidV7,
    val name: String,
    val brand: String? = null,
    val model: String? = null,
    val isPrimary: Boolean = false,
    val cumulativeDistanceMeters: Double = 0.0,
    val createdAtMs: Long,
) {
    init {
        require(name.isNotBlank()) { "Bike name must not be blank" }
        require(cumulativeDistanceMeters.isFinite() && cumulativeDistanceMeters >= 0.0) {
            "cumulativeDistanceMeters must be finite and non-negative"
        }
        require(createdAtMs >= 0L) { "createdAtMs must be non-negative" }
    }

    override fun toString(): String = "Bike(<redacted>)"
}

/**
 * Distance- or time-based service reminder attached to a Bike (CONTEXT.md: Maintenance Schedule).
 * Reserved for v1.1; UUIDv7 schema and domain entity are defined upfront per ADR-003 §2.2.
 */
@Serializable
data class MaintenanceSchedule(
    val id: UuidV7,
    val bikeId: UuidV7,
    val componentName: String,
    val intervalMeters: Double? = null,
    val intervalDays: Int? = null,
    val lastServicedAtMs: Long? = null,
    val lastServicedOdometerMeters: Double = 0.0,
) {
    init {
        require(componentName.isNotBlank()) { "componentName must not be blank" }
        require(intervalMeters != null || intervalDays != null) {
            "MaintenanceSchedule must define intervalMeters or intervalDays"
        }
        intervalMeters?.let { require(it.isFinite() && it > 0.0) { "intervalMeters must be positive" } }
        intervalDays?.let { require(it > 0) { "intervalDays must be positive" } }
        // INVARIANT: #173 P1-3 — signed offsets allow initial wear on a 0 km bike (negative odometer offset).
        require(lastServicedOdometerMeters.isFinite()) {
            "lastServicedOdometerMeters must be finite"
        }
    }
}

/** Processing outcome for an external Activity Import record (CONTEXT.md: Activity Import). */
@Serializable
enum class ActivityImportStatus {
    PENDING,
    IMPORTED,
    MERGED_DUPLICATE,
    SKIPPED_SELF_WRITE,
    FAILED,
}

/**
 * External cycling record ingested from a third-party service or file (CONTEXT.md: Activity Import).
 * Supports idempotent resume checkpoints keyed by (archiveHash, entryPath) per ADR-003 §2.4.
 */
@Serializable
data class ActivityImport(
    val id: UuidV7,
    val sourceProvider: SourceProvider,
    val externalSourceId: String? = null,
    val archiveHash: String? = null,
    val entryPath: String? = null,
    val status: ActivityImportStatus,
    val resultingRideId: UuidV7? = null,
    val importedAtMs: Long,
) {
    init {
        require(importedAtMs >= 0L) { "importedAtMs must be non-negative" }
    }

    override fun toString(): String = "ActivityImport(<redacted>)"
}
