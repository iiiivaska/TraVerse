package com.traverse.domain.privacy

import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.CircleClipperPort
import com.traverse.domain.ports.ClipCircle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Domain policy governing Privacy Zone creation, persisted jitter, and Pro -> Free preservation
 * (ADR-003 §2.5 & ADR-004 §2.3).
 */
object PrivacyZonePolicy {
    private const val EARTH_METERS_PER_DEGREE_LAT: Double = 111_320.0
    private const val MIN_JITTER_FRACTION: Double = 0.15
    private const val MAX_JITTER_FRACTION: Double = 0.35

    /**
     * Creates a hardened [PrivacyZone] with a one-time deterministic jitter offset persisted
     * alongside the zone so repeated exports cannot average out the jittered center.
     *
     * Enforces the ADR-003 §2.5 hard 500 m minimum radius for [PrivacyZoneKind.HOME].
     */
    fun createZone(
        id: UuidV7,
        name: String,
        kind: PrivacyZoneKind,
        centerLatDeg: Double,
        centerLonDeg: Double,
        radiusMeters: Double,
        createdAtMs: Long,
        random: Random = Random.Default,
    ): PrivacyZone {
        if (kind == PrivacyZoneKind.HOME) {
            require(radiusMeters >= PrivacyZone.HOME_MIN_RADIUS_METERS) {
                "Home Privacy Zone radius must be >= ${PrivacyZone.HOME_MIN_RADIUS_METERS} m, got $radiusMeters m"
            }
        }
        val jitterFraction =
            MIN_JITTER_FRACTION + random.nextDouble() * (MAX_JITTER_FRACTION - MIN_JITTER_FRACTION)
        val jitterDistanceMeters = radiusMeters * jitterFraction
        val bearingRad = random.nextDouble() * 2.0 * PI

        val deltaLatDeg = (jitterDistanceMeters * cos(bearingRad)) / EARTH_METERS_PER_DEGREE_LAT
        val cosLat = cos(centerLatDeg * PI / 180.0).coerceAtLeast(0.01)
        val deltaLonDeg = (jitterDistanceMeters * sin(bearingRad)) / (EARTH_METERS_PER_DEGREE_LAT * cosLat)

        return PrivacyZone(
            id = id,
            name = name,
            kind = kind,
            centerLatDeg = centerLatDeg,
            centerLonDeg = centerLonDeg,
            radiusMeters = radiusMeters,
            jitterLatDeg = deltaLatDeg,
            jitterLonDeg = deltaLonDeg,
            createdAtMs = createdAtMs,
            active = true,
        )
    }

    /**
     * Existing Privacy Zones are NEVER automatically disabled when Pro expires (ADR-003 §2.5 / ADR-004 §2.3).
     */
    fun shouldDisableOnSubscriptionDowngrade(): Boolean = false

    /** Returns all active zones preserved across any subscription state transition. */
    fun activeZonesForExport(allZones: List<PrivacyZone>): List<PrivacyZone> =
        allZones.filter { it.active }
}

/** Fog of War corridor polyline segment derived directly from a unified masked export snapshot. */
data class MaskedFogCorridor(
    val segmentIndex: Int,
    val points: List<TrackPoint>,
) {
    override fun toString(): String = "MaskedFogCorridor(<redacted>)"
}

/**
 * Single coordinated masked snapshot for GPX export, offscreen Atlas postcard Fog of War rendering,
 * and Hex/Territory sharing (ADR-003 §2.5 & ADR-005 §2.2).
 */
data class UnifiedExportSnapshot(
    val rideId: UuidV7,
    val seed: Long,
    val appliedTrimMeters: Double,
    val maskedTrackSegments: List<TrackSegment>,
    val maskedFogCorridors: List<MaskedFogCorridor>,
    val maskedHexIds: Set<HexId>,
    val appliedZoneIds: List<UuidV7>,
) {
    override fun toString(): String = "UnifiedExportSnapshot(<redacted>)"
}

/**
 * Orchestrates Privacy Zone masking by invoking [CircleClipperPort] ONCE with a single seed and
 * 50–150 m extra trim so GPX segments, Fog of War corridors (rendered in an isolated offscreen
 * renderer), and shared Hex IDs are 100% geometrically consistent.
 */
class UnifiedExportSnapshotOrchestrator(
    private val circleClipper: CircleClipperPort,
) {
    /**
     * Produces one unified masked snapshot for sharing or exporting a completed [Ride].
     *
     * @throws IllegalArgumentException if [forSocialShare] is true and the [Ride] is not
     *   social-visibility eligible (e.g., `APPLE_HEALTHKIT` per Apple 5.1.3(i)).
     */
    fun buildSnapshot(
        ride: Ride,
        track: Track,
        privacyZones: List<PrivacyZone>,
        seed: Long,
        forSocialShare: Boolean = true,
    ): UnifiedExportSnapshot {
        require(track.rideId == ride.id) {
            "Track.rideId (${track.rideId}) must match Ride.id (${ride.id})"
        }
        if (forSocialShare) {
            require(ride.provenance.socialVisibilityEligible && !ride.provenance.sourceProvider.isHealthKit) {
                "Ride ${ride.id} (${ride.provenance.sourceProvider}) is not eligible for social export (Apple 5.1.3)"
            }
        }

        val activeZones = PrivacyZonePolicy.activeZonesForExport(privacyZones)
        val circles = activeZones.map { zone ->
            ClipCircle(
                centerLatDeg = zone.effectiveCenterLatDeg,
                centerLonDeg = zone.effectiveCenterLonDeg,
                radiusMeters = zone.radiusMeters,
            )
        }

        val clipped = if (circles.isEmpty()) {
            // No active Privacy Zones: keep track segments and hexes intact without trimming.
            com.traverse.domain.ports.ClippedTrackResult(
                segments = track.segments,
                survivingHexIds = ride.unlockedHexIds,
                appliedTrimMeters = 0.0,
            )
        } else {
            val result = circleClipper.clipTrackAndHexes(
                track = track,
                rideHexIds = ride.unlockedHexIds,
                circles = circles,
                extraTrimMinMeters = EXTRA_TRIM_MIN_METERS,
                extraTrimMaxMeters = EXTRA_TRIM_MAX_METERS,
                seed = seed,
            )
            require(result.appliedTrimMeters in EXTRA_TRIM_MIN_METERS..EXTRA_TRIM_MAX_METERS) {
                "CircleClipperPort appliedTrimMeters (${result.appliedTrimMeters}) must be in " +
                    "[$EXTRA_TRIM_MIN_METERS, $EXTRA_TRIM_MAX_METERS]"
            }
            result
        }

        val corridors = clipped.segments
            .filter { it.points.isNotEmpty() }
            .map { seg ->
                MaskedFogCorridor(
                    segmentIndex = seg.index,
                    points = seg.points,
                )
            }

        return UnifiedExportSnapshot(
            rideId = ride.id,
            seed = seed,
            appliedTrimMeters = clipped.appliedTrimMeters,
            maskedTrackSegments = clipped.segments,
            maskedFogCorridors = corridors,
            maskedHexIds = clipped.survivingHexIds,
            appliedZoneIds = activeZones.map { it.id },
        )
    }

    companion object {
        const val EXTRA_TRIM_MIN_METERS: Double = 50.0
        const val EXTRA_TRIM_MAX_METERS: Double = 150.0
    }
}
