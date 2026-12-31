package com.traverse.domain.ports

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.Route
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences

/** Injectable wall-clock abstraction for deterministic testing (ADR-004 §2.1). */
fun interface Clock {
    fun nowEpochMs(): Long
}

/** Domain-neutral geometric circle passed to [CircleClipperPort] (ADR-005 §2.2). */
data class ClipCircle(
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val radiusMeters: Double,
) {
    init {
        require(centerLatDeg.isFinite() && centerLatDeg in -90.0..90.0) {
            "centerLatDeg must be finite in [-90, 90]"
        }
        require(centerLonDeg.isFinite() && centerLonDeg in -180.0..180.0) {
            "centerLonDeg must be finite in [-180, 180]"
        }
        require(radiusMeters.isFinite() && radiusMeters > 0.0) {
            "radiusMeters must be finite and positive"
        }
    }

    override fun toString(): String = "ClipCircle(<redacted>)"
}

/** Unified geometric clipping output returned by [CircleClipperPort]. */
data class ClippedTrackResult(
    val segments: List<TrackSegment>,
    val survivingHexIds: Set<HexId>,
    val appliedTrimMeters: Double,
) {
    init {
        require(appliedTrimMeters.isFinite() && appliedTrimMeters >= 0.0) {
            "appliedTrimMeters must be finite and non-negative"
        }
    }

    override fun toString(): String = "ClippedTrackResult(<redacted>)"
}

/**
 * Dependency-inverted port to the Layer-0 geometric circle clipper (`tv_rec_clip_circles`
 * in `packages/ride-recording-core`, ADR-003 §2.5 & ADR-005 §2.2).
 */
interface CircleClipperPort {
    fun clipTrackAndHexes(
        track: Track,
        rideHexIds: Set<HexId>,
        circles: List<ClipCircle>,
        extraTrimMinMeters: Double,
        extraTrimMaxMeters: Double,
        seed: Long,
    ): ClippedTrackResult
}

/** Dependency-inverted billing provider port (implemented in platform-adapters, ADR-004 §2.1). */
interface EntitlementProvider {
    suspend fun fetchRemoteSnapshot(): RemoteEntitlementSnapshot?
}

/**
 * Single canonical PII / GPS / HealthKit scrubbing port (ADR-003 §2.5, Apple 5.1.3(i)).
 * Every log, crash breadcrumb, and analytics event passes through this boundary.
 */
interface RedactorPort {
    fun redactMessage(raw: String): String

    fun redactAttributes(attributes: Map<String, String>): Map<String, String>
}

data class ComputedRouteCandidates(
    val primary: Route,
    val alternates: List<Route> = emptyList(),
) {
    // INVARIANT: ADR-006 §5.2 — prevent accidental route/polyline leaks in logs/exceptions.
    override fun toString(): String = "ComputedRouteCandidates(count=${1 + alternates.size})"
}

/** Dependency-inverted offline routing port (backed by Layer-0 offline-routing-core, ADR-001 §5). */
interface RoutingEnginePort {
    suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route?

    // INVARIANT: distinct name + default delegation preserves compatibility with NativeRoutingAdapter and existing fakes.
    suspend fun computeRouteForProfile(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
    ): Route? = computeRoute(waypoints)

    // INVARIANT: default delegation preserves binary/source compatibility for all existing RoutingEnginePort implementations.
    suspend fun computeRouteWithPreferences(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        maxAlternates: Int = 0,
    ): ComputedRouteCandidates? =
        computeRouteForProfile(waypoints, profile)?.let { ComputedRouteCandidates(primary = it) }
}

/** Dependency-inverted 1Hz durable WAL recording port (backed by Layer-0 ride-recording-core). */
interface RecordingPort {
    suspend fun startRide(rideId: UuidV7): Boolean

    suspend fun appendFix(rideId: UuidV7, point: TrackPoint): Boolean

    suspend fun finalizeRide(rideId: UuidV7): Track?
}

interface RecordingSessionStatusPort {
    // Only an open writer for this ride permits resume after an exceptional finish.
    suspend fun isSessionOpen(rideId: UuidV7): Boolean
}

/**
 * Dependency-inverted persistence port implemented by `packages/storage` (ADR-001 §4.2 & ADR-003).
 * Exposes suspending operations with caller-owned cancellation and zero leaked coroutine scopes.
 */
interface StoragePort {
    suspend fun saveRide(ride: Ride)

    suspend fun ingestRideWithDeduplication(
        incoming: Ride,
        deduplicator: MultiSourceDeduplicator = MultiSourceDeduplicator(),
    ): DeduplicationDecision

    suspend fun getRideById(rideId: UuidV7): Ride?

    suspend fun getAllRides(): List<Ride>

    suspend fun getAllRideSummaries(): List<RideSummary> =
        getAllRides()
            .map(RideSummary::fromRide)
            .sortedWith(compareByDescending<RideSummary> { it.startedAtMs }.thenByDescending { it.id })

    suspend fun updateRideMetadata(
        rideId: UuidV7,
        title: String?,
        bikeId: UuidV7?,
    ): Boolean = false

    suspend fun getMainRidesOnly(): List<Ride>

    suspend fun getHealthKitRidesOnly(): List<Ride>

    suspend fun deleteRide(rideId: UuidV7): Boolean

    suspend fun saveBike(bike: Bike)

    suspend fun getBikeById(bikeId: UuidV7): Bike?

    suspend fun getAllBikes(): List<Bike>

    suspend fun deleteBike(bikeId: UuidV7): Boolean

    suspend fun saveMaintenanceSchedule(schedule: MaintenanceSchedule) {}

    suspend fun getAllMaintenanceSchedules(): List<MaintenanceSchedule> = emptyList()

    suspend fun getMaintenanceSchedulesForBike(bikeId: UuidV7): List<MaintenanceSchedule> =
        getAllMaintenanceSchedules().filter { it.bikeId == bikeId }

    suspend fun deleteMaintenanceSchedule(scheduleId: UuidV7): Boolean = false

    suspend fun deleteMaintenanceSchedulesForBike(bikeId: UuidV7) {}

    suspend fun savePrivacyZone(zone: PrivacyZone)

    suspend fun getAllPrivacyZones(): List<PrivacyZone>

    suspend fun deletePrivacyZone(zoneId: UuidV7): Boolean

    suspend fun saveRegionPack(pack: RegionPack)

    suspend fun getAllRegionPacks(): List<RegionPack>

    suspend fun saveEntitlementState(state: PersistedEntitlementState)

    suspend fun getEntitlementState(): PersistedEntitlementState

    suspend fun saveQuotaState(state: QuotaState)

    suspend fun getQuotaState(): QuotaState

    /** Returns the live materialized unlocked Hex set from the rebuildable cache. */
    suspend fun getLiveUnlockedHexes(): Set<Hex>

    /**
     * Returns unlocked Hexes strictly eligible for external sharing / Time-Lapse export (Apple 5.1.3),
     * excluding HealthKit-only Hexes. Overridden by persistent storage to use earliest non-HealthKit
     * witness timestamps even for graduated Hexes.
     */
    suspend fun getShareSafeUnlockedHexes(): Set<Hex> =
        getLiveUnlockedHexes().filterTo(LinkedHashSet()) { it.isSocialAndBackupEligible }

    /** Rebuilds the materialized unlocked Hex cache deterministically from main + HealthKit witnesses. */
    suspend fun rebuildUnlockedHexes(): Set<Hex>

    /** Explicitly purges all local Apple HealthKit data and rebuilds the unlocked Hex cache. */
    suspend fun deleteAllHealthKitData()
}
