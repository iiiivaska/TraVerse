package com.traverse.domain.model

import kotlinx.serialization.Serializable

/**
 * Canonical provenance source for a Ride (ADR-003 §2.2 & §2.4).
 * Priority order for multi-source deduplication:
 * NATIVE_GPS > FILE_IMPORT_FIT > APPLE_HEALTHKIT > FILE_IMPORT_GPX == FILE_IMPORT_TCX.
 */
@Serializable
enum class SourceProvider(
    val priorityRank: Int,
    val provenanceBit: Int,
    val isHealthKit: Boolean,
    val defaultSocialVisibilityEligible: Boolean,
) {
    NATIVE_GPS(
        priorityRank = 4,
        provenanceBit = Hex.PROVENANCE_NATIVE_GPS,
        isHealthKit = false,
        defaultSocialVisibilityEligible = true,
    ),
    FILE_IMPORT_FIT(
        priorityRank = 3,
        provenanceBit = Hex.PROVENANCE_FILE_IMPORT_FIT,
        isHealthKit = false,
        defaultSocialVisibilityEligible = true,
    ),
    APPLE_HEALTHKIT(
        priorityRank = 2,
        provenanceBit = Hex.PROVENANCE_APPLE_HEALTHKIT,
        isHealthKit = true,
        defaultSocialVisibilityEligible = false,
    ),
    FILE_IMPORT_GPX(
        priorityRank = 1,
        provenanceBit = Hex.PROVENANCE_FILE_IMPORT_GPX,
        isHealthKit = false,
        defaultSocialVisibilityEligible = true,
    ),
    FILE_IMPORT_TCX(
        priorityRank = 1,
        provenanceBit = Hex.PROVENANCE_FILE_IMPORT_TCX,
        isHealthKit = false,
        defaultSocialVisibilityEligible = true,
    ),
}

/** Anti-cheat integrity classification for a Ride (ADR-003 §2.2 & §2.4). */
@Serializable
enum class IntegrityFlag {
    CLEAN,
    TRIMMED_MOTORIZED,
    USER_OVERRIDDEN_DESCENT,
}

/**
 * Provenance metadata attached to every Ride (ADR-003 §2.2).
 * Enforces Apple 5.1.3(i) invariant: APPLE_HEALTHKIT Rides are never social-visibility eligible.
 */
@Serializable
data class RideProvenance(
    val sourceProvider: SourceProvider,
    val deviceManufacturer: String? = null,
    val deviceModel: String? = null,
    val externalSourceId: String? = null,
    val externalSourceBundleId: String? = null,
    val integrityFlag: IntegrityFlag = IntegrityFlag.CLEAN,
    val socialVisibilityEligible: Boolean = sourceProvider.defaultSocialVisibilityEligible,
    val importedAtMs: Long? = null,
) {
    init {
        if (sourceProvider.isHealthKit) {
            require(!socialVisibilityEligible) {
                "APPLE_HEALTHKIT Rides must have socialVisibilityEligible = false (Apple 5.1.3)"
            }
        }
    }

    override fun toString(): String = "RideProvenance(<redacted>)"
}

/** Single timestamped GPS point within a TrackSegment (CONTEXT.md: Track). */
@Serializable
data class TrackPoint(
    val latDeg: Double,
    val lonDeg: Double,
    val timestampMs: Long,
    val altitudeMeters: Double? = null,
    val horizontalAccuracyMeters: Double? = null,
    val speedMps: Double? = null,
) {
    init {
        require(latDeg.isFinite() && latDeg in -90.0..90.0) {
            "Latitude must be finite in [-90, 90]"
        }
        require(lonDeg.isFinite() && lonDeg in -180.0..180.0) {
            "Longitude must be finite in [-180, 180]"
        }
        require(timestampMs >= 0L) { "timestampMs must be non-negative" }
        altitudeMeters?.let { require(it.isFinite()) { "altitudeMeters must be finite" } }
        horizontalAccuracyMeters?.let {
            require(it.isFinite() && it >= 0.0) { "horizontalAccuracyMeters must be finite and non-negative" }
        }
        speedMps?.let { require(it.isFinite() && it >= 0.0) { "speedMps must be finite and non-negative" } }
    }

    override fun toString(): String = "TrackPoint(<redacted>)"
}

/** Contiguous segment of a Track (split across gaps, Privacy Zone exits, or motorized quarantine). */
@Serializable
data class TrackSegment(
    val index: Int,
    val points: List<TrackPoint>,
    val suspectedMotorized: Boolean = false,
) {
    init {
        require(index >= 0) { "TrackSegment index must be non-negative" }
    }

    override fun toString(): String = "TrackSegment(<redacted>)"
}

/**
 * Recorded sequence of timestamped GPS points captured during a Ride (CONTEXT.md: Track).
 * Carries an explicit binary formatVersion byte per ADR-003 §2.2 & ADR-005 §2.3.
 */
@Serializable
data class Track(
    val id: UuidV7,
    val rideId: UuidV7,
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val segments: List<TrackSegment>,
) {
    init {
        require(formatVersion >= 1) { "Track formatVersion must be >= 1" }
    }

    val allPoints: List<TrackPoint>
        get() = segments.flatMap { it.points }

    override fun toString(): String = "Track(<redacted>)"

    companion object {
        const val CURRENT_FORMAT_VERSION: Int = 1
    }
}

/**
 * Completed or in-progress cycling session belonging to a Rider (CONTEXT.md: Ride).
 */
@Serializable
data class Ride(
    val id: UuidV7,
    val riderId: UuidV7,
    val bikeId: UuidV7? = null,
    val questId: UuidV7? = null,
    val title: String? = null,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val distanceMeters: Double,
    val startH3Res8: HexId,
    val unlockedHexIds: Set<HexId>,
    val res7FilterHexIds: Set<HexId> = emptySet(),
    val h3LibraryVersion: Int = 4,
    val hexSetFormatVersion: Int = 1,
    val track: Track? = null,
    val provenance: RideProvenance,
) {
    init {
        require(startedAtMs >= 0L) { "startedAtMs must be non-negative" }
        require(endedAtMs >= startedAtMs) { "endedAtMs ($endedAtMs) must be >= startedAtMs ($startedAtMs)" }
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "distanceMeters must be finite and non-negative"
        }
        require(h3LibraryVersion >= 1) { "h3LibraryVersion must be >= 1" }
        require(hexSetFormatVersion >= 1) { "hexSetFormatVersion must be >= 1" }
        if (track != null) {
            require(track.rideId == id) { "Attached Track.rideId must match Ride.id" }
        }
    }

    val durationMs: Long
        get() = endedAtMs - startedAtMs

    override fun toString(): String = "Ride(<redacted>)"
}

/**
 * Planned cycling course created before or during a Ride (CONTEXT.md: Route).
 * Always persisted as an encoded polyline — NEVER as Valhalla graph edge IDs (ADR-003 §2.2).
 */
@Serializable
data class Route(
    val id: UuidV7,
    val name: String,
    val encodedPolyline: String,
    val polylinePrecision: Int = DEFAULT_POLYLINE_PRECISION,
    val distanceMeters: Double,
    val createdAtMs: Long,
    val questId: UuidV7? = null,
    val maneuvers: List<RouteManeuver> = emptyList(),
) {
    init {
        require(name.isNotBlank()) { "Route name must not be blank" }
        require(encodedPolyline.isNotBlank()) { "Route encodedPolyline must not be blank" }
        require(polylinePrecision in 5..6) { "Route polylinePrecision must be 5 or 6, got $polylinePrecision" }
        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "Route distanceMeters must be finite and non-negative"
        }
        require(createdAtMs >= 0L) { "createdAtMs must be non-negative" }
    }

    override fun toString(): String = "Route(<redacted>)"

    companion object {
        const val DEFAULT_POLYLINE_PRECISION: Int = 6
    }
}
