package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route

enum class RoutePreviewPolicy { UNKNOWN, DENIED, LOCAL_ONLY }

data class OfflineRoutePack(
    val packId: String,
    val packVersion: String,
    val graphEpochId: String,
    val coverage: RegionBBox,
) {
    override fun toString() = "OfflineRoutePack(<redacted>)"
}

// Publish a new instance and advance revision atomically on any pack, capability, discovery or policy change.
class OfflineRouteSnapshot(
    val revision: Long,
    packs: List<OfflineRoutePack>,
    val graphReady: Boolean,
    val demAvailable: Boolean,
    val discoveriesComplete: Boolean,
    permittedDiscoveries: Set<HexId>,
    val h3Resolution: Int,
    val privacy: RoutePreviewPolicy,
    rideableIndex: RideableHexSnapshot? = null,
) {
    private val installed = packs.toList()
    internal val coverage = installed.map { it.coverage }
    internal val graphUsable = graphReady && installed.isNotEmpty() &&
        installed.all { it.packId.isNotBlank() && it.packVersion.isNotBlank() && it.graphEpochId.isNotBlank() } &&
        installed.distinctBy { it.packId }.size == installed.size &&
        installed.all { it.graphEpochId == installed.first().graphEpochId }
    internal val unlocked = permittedDiscoveries.toSet()
    internal val canPredict = discoveriesComplete && h3Resolution == 10 && unlocked.all { it.isDiscoveryHex() }

    // The full TVHX arrays are mutable and may be replaced when a pack is unmounted.
    internal val seeds = if (rideableIndex == null || rideableIndex.isEmpty) {
        RideableHexSnapshot.EMPTY
    } else {
        val count = minOf(rideableIndex.size, SmartFogLoopGenerator.MAX_SCORING_SAMPLES)
        val ids = LongArray(count) { i ->
            rideableIndex.sortedH3Ids[(i.toLong() * rideableIndex.size / count).toInt()]
        }
        RideableHexSnapshot(ids, ShortArray(count) { RideableHexSnapshot.SRTM_VOID_ELEVATION_M.toShort() })
    }

    override fun toString() = "OfflineRouteSnapshot(<redacted>)"
}

// H3 cell mode, reserved bits and resolution 10. Native H3 owns full cell validation.
internal fun HexId.isDiscoveryHex() = raw ushr 52 == 0x8aL

data class RouteElevationProfile(
    val minimumGainMeters: Double = 0.0,
    val maximumGainMeters: Double? = null,
) {
    override fun toString() = "RouteElevationProfile(<redacted>)"

    internal val constrained get() = minimumGainMeters > 0.0 || maximumGainMeters != null

    internal fun accepts(gain: Double) =
        gain >= minimumGainMeters && (maximumGainMeters == null || gain <= maximumGainMeters)
}

data class OfflineRouteRequest(
    val start: GeoCoordinate,
    val destination: GeoCoordinate?,
    val targetMeters: Double,
    val bikeProfile: BikeValhallaProfile,
    val roadPreference: RoadPreference = RoadPreference.BIKE_PATHS_QUIET,
    val elevation: RouteElevationProfile = RouteElevationProfile(),
    val toleranceRatio: Double = SmartFogLoopGenerator.CALIBRATION_ERROR_THRESHOLD,
) {
    internal val valid: Boolean
        get() = targetMeters in 1.0..500_000.0 && toleranceRatio in 0.0..0.5 &&
            elevation.minimumGainMeters.isFinite() && elevation.minimumGainMeters >= 0.0 &&
            elevation.maximumGainMeters?.let { it.isFinite() && it >= elevation.minimumGainMeters } != false &&
            (destination == null || ExactWaypointRoutePlanner.haversineMeters(start, destination) >=
                ExactWaypointRoutePlanner.WAYPOINT_DEDUP_METERS)

    override fun toString() = "OfflineRouteRequest(<redacted>)"
}

enum class RouteAccess { UNKNOWN, DENIED, ALLOWED }

enum class RoutePreviewGap { ACCESS, COVERAGE, DISCOVERIES, DEM }

enum class RoutePreviewFailure {
    INVALID_REQUEST, PRIVACY, NO_GRAPH, OUTSIDE_COVERAGE, NO_ROUTABLE_CANDIDATE, NO_MATCH, ACCESS_DENIED, STALE,
}

class OfflineRouteCandidate internal constructor(
    val route: Route,
    val estimatedNewHexCount: Int?,
    val elevationGainMeters: Double?,
    val distanceErrorMeters: Double,
    val gaps: Set<RoutePreviewGap>,
    val elevationProfileMeters: List<Double>,
    val waypoints: List<GeoCoordinate>,
    val accessReason: BicycleAccessReason?,
    val direction: String,
    val forecastMarkers: List<GeoCoordinate>,
) {
    override fun toString() = "OfflineRouteCandidate(<redacted>)"
}

sealed interface OfflineRouteResult {
    class Ready internal constructor(
        val revision: Long,
        val candidates: List<OfflineRouteCandidate>,
    ) : OfflineRouteResult {
        val selected = candidates.first()
    }

    class Incomplete internal constructor(
        val revision: Long,
        val candidates: List<OfflineRouteCandidate>,
    ) : OfflineRouteResult {
        val reasons = candidates.first().gaps
    }

    class Unavailable internal constructor(val reason: RoutePreviewFailure) : OfflineRouteResult
}
