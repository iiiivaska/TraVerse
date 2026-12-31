package com.traverse.storage

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BicycleEvidence
import com.traverse.domain.quest.CheckedBicycleRoute
import com.traverse.domain.quest.CheckedBicycleRouting
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.OfflineRouteGenerator
import com.traverse.domain.quest.OfflineRoutePack
import com.traverse.domain.quest.OfflineRouteRequest
import com.traverse.domain.quest.OfflineRouteResult
import com.traverse.domain.quest.OfflineRouteSnapshot
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RideableHexSnapshot
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteElevationProfile
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutePreviewPolicy
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.runBlocking

// The app links TraVerseStorage as its only Kotlin framework. Keep domain value classes behind this Swift boundary.
class AtlasRoutePoint(val lat: Double, val lon: Double)
class AtlasRouteTurn(val code: Int, val begin: Int, val end: Int)
class AtlasRoutePath(
    val points: List<AtlasRoutePoint>,
    val turns: List<AtlasRouteTurn>,
    val meters: Double,
    val version: Int = 0,
    val verdict: Int = 0,
    val reason: Int = 0,
    val edgeCount: Int = 0,
)
class AtlasRouteOption(
    val path: AtlasRoutePath,
    val gain: Double?,
    val profile: List<Double>,
    val newCount: Int?,
    val gaps: List<String>,
    val direction: String,
    val forecastMarkers: List<AtlasRoutePoint>,
)
class AtlasRouteOutput(val options: List<AtlasRouteOption>, val failure: String?)

interface AtlasRouteSource {
    fun isCurrent(): Boolean
    fun route(points: List<AtlasRoutePoint>, flat: Boolean): AtlasRoutePath?
    fun cell(lat: Double, lon: Double): Long
    fun center(raw: Long): AtlasRoutePoint?
    fun elevation(lat: Double, lon: Double): Double
}

class AtlasRouteInterop {
    @Throws(Exception::class)
    fun preview(
        source: AtlasRouteSource,
        revision: Long,
        packId: String,
        version: String,
        epoch: String,
        lower: AtlasRoutePoint,
        upper: AtlasRoutePoint,
        permitted: List<String>,
        seeds: List<String>,
        hasDem: Boolean,
        localPreviewAllowed: Boolean,
        start: AtlasRoutePoint,
        destination: AtlasRoutePoint?,
        meters: Double,
        bike: String,
        road: String,
        minGain: Double,
        maxGain: Double,
    ): AtlasRouteOutput = runBlocking {
        if (!localPreviewAllowed || !source.isCurrent()) return@runBlocking AtlasRouteOutput(emptyList(), "PRIVACY")
        val box = RegionBBox(lower.lat, upper.lat, lower.lon, upper.lon)
        val index = LongArray(seeds.size) { HexId.fromHexString(seeds[it]).raw }
        val snapshot = OfflineRouteSnapshot(
            revision, listOf(OfflineRoutePack(packId, version, epoch, box)),
            graphReady = true, demAvailable = hasDem, discoveriesComplete = true,
            permittedDiscoveries = permitted.mapTo(hashSetOf()) { HexId.fromHexString(it) },
            h3Resolution = 10, privacy = RoutePreviewPolicy.LOCAL_ONLY,
            rideableIndex = RideableHexSnapshot(index, ShortArray(index.size) { Short.MIN_VALUE }),
        )
        val originals = mutableMapOf<UuidV7, AtlasRoutePath>()
        val router = object : CheckedBicycleRouting {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

            override suspend fun computeCheckedRoute(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
            ): CheckedBicycleRoute? {
                val path = source.route(
                    waypoints.map { AtlasRoutePoint(it.latDeg, it.lonDeg) },
                    preferences.optimization == RouteOptimization.FLATTEST,
                ) ?: return null
                if (path.points.size !in 2..16_000 || path.turns.size !in 2..16_000 ||
                    path.turns.any { it.begin < 0 || it.end < it.begin || it.end >= path.points.size }
                ) return null
                val id = UuidV7.generate(revision)
                val route = Route(
                    id, "Atlas", QuestRouteMetricsCalculator.encodePolyline(path.points.map { GeoCoordinate(it.lat, it.lon) }),
                    distanceMeters = path.meters, createdAtMs = revision,
                    maneuvers = path.turns.map { RouteManeuver(OdinManeuverType.fromValhallaCode(it.code), it.begin, it.end) },
                )
                originals[id] = path
                return CheckedBicycleRoute(route, BicycleEvidence.fromNative(
                    path.version, path.verdict, path.reason, path.edgeCount,
                ))
            }
        }
        val engine = OfflineRouteGenerator(
            router, { snapshot.takeIf { source.isCurrent() } },
            { point, _ -> source.cell(point.latDeg, point.lonDeg).takeIf { it != 0L }?.let(::HexId) },
            source::elevation,
            { id -> source.center(id.raw)?.let { GeoCoordinate(it.lat, it.lon) } },
        )
        val request = OfflineRouteRequest(
            GeoCoordinate(start.lat, start.lon), destination?.let { GeoCoordinate(it.lat, it.lon) },
            meters, BikeValhallaProfile.valueOf(bike), RoadPreference.valueOf(road),
            RouteElevationProfile(minGain, maxGain.takeIf { it.isFinite() }),
        )
        val options = when (val result = engine.generate(request)) {
            is OfflineRouteResult.Unavailable -> return@runBlocking AtlasRouteOutput(emptyList(), result.reason.name)
            is OfflineRouteResult.Incomplete -> result.candidates
            is OfflineRouteResult.Ready -> result.candidates
        }
        AtlasRouteOutput(options.map {
            AtlasRouteOption(
                originals.getValue(it.route.id), it.elevationGainMeters, it.elevationProfileMeters,
                it.estimatedNewHexCount, it.gaps.map { gap -> gap.name }, it.direction,
                it.forecastMarkers.map { point -> AtlasRoutePoint(point.latDeg, point.lonDeg) },
            )
        }, null)
    }
}
