package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRouteGeneratorTest {
    private val a = GeoCoordinate(0.0, 0.0)
    private val b = GeoCoordinate(0.0, 0.01)
    private val north = GeoCoordinate(0.003, 0.005)
    private val south = GeoCoordinate(-0.003, 0.005)
    private val area = RegionBBox(-1.0, 1.0, -1.0, 1.0)
    private val request = OfflineRouteRequest(a, b, 1_300.0, BikeValhallaProfile.ROAD)
    private val known = HexId(0x8a11aa688007fffL)
    private val first = HexId(0x8a11aa68800ffffL)
    private val second = HexId(0x8a11aa688017fffL)

    private fun snapshot(
        boxes: List<RegionBBox> = listOf(area),
        unlocked: Set<HexId> = setOf(known),
        revision: Long = 1,
        privacy: RoutePreviewPolicy = RoutePreviewPolicy.LOCAL_ONLY,
        graph: Boolean = true,
        dem: Boolean = true,
        complete: Boolean = true,
        resolution: Int = 10,
        packs: List<OfflineRoutePack> = boxes.mapIndexed { i, box -> OfflineRoutePack("pack-$i", "v1", "epoch", box) },
        index: RideableHexSnapshot? = null,
    ) = OfflineRouteSnapshot(
        revision = revision,
        packs = packs,
        rideableIndex = index,
        graphReady = graph,
        demAvailable = dem,
        discoveriesComplete = complete,
        permittedDiscoveries = unlocked,
        h3Resolution = resolution,
        privacy = privacy,
    )

    private var current = snapshot()
    private var cell: (GeoCoordinate, Int) -> HexId? = { point, resolution ->
        assertEquals(10, resolution)
        when {
            point.latDeg < 0 && point.lonDeg < 0.005 -> second
            point.latDeg != 0.0 -> first
            else -> known
        }
    }
    private var dem: (Double, Double) -> Double? = { lat, _ -> 100.0 - lat * 10_000 }
    private var calls = 0
    private var expected = request
    private var access: (Route) -> RouteAccess = { RouteAccess.ALLOWED }
    private var respond: suspend (List<GeoCoordinate>) -> ComputedRouteCandidates? = { null }
    private val router = object : RoutingEnginePort {
        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route = error("Missing costing")

        override suspend fun computeRouteWithPreferences(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
            preferences: RoutingPreferences,
            maxAlternates: Int,
        ): ComputedRouteCandidates? {
            calls++
            assertEquals(expected.bikeProfile, profile)
            assertEquals(expected.roadPreference, preferences.roadPreference)
            assertEquals(if (waypoints.size == 2) 2 else 0, maxAlternates)
            assertEquals(
                if (expected.elevation.maximumGainMeters != null) RouteOptimization.FLATTEST else RouteOptimization.MORE_FOG,
                preferences.optimization,
            )
            assertEquals(a, waypoints.first())
            return respond(waypoints)
        }
    }

    private fun generator() = OfflineRouteGenerator(router, { current }, cell, dem, access = access)

    private fun route(points: List<GeoCoordinate>, meters: Double = 1_300.0) = Route(
        id = UuidV7.generate(1_700_000_000_000L, Random(calls)),
        name = "Synthetic",
        encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(points),
        distanceMeters = meters,
        createdAtMs = 0,
        maneuvers = listOf(
            RouteManeuver(OdinManeuverType.START, 0, points.lastIndex),
            RouteManeuver(OdinManeuverType.DESTINATION, points.lastIndex, points.lastIndex),
        ),
    )

    @Test
    fun previewCollapsesOnlyStraightSubdivisionsAndKeepsTurnsAndReversals() {
        val via = GeoCoordinate(0.0, 0.005)
        val direct = previewShapeKey(listOf(a, b))
        assertEquals(direct, previewShapeKey(listOf(a, via, via, b)))
        assertFalse(direct == previewShapeKey(listOf(a, b, via, b)))
        assertFalse(direct == previewShapeKey(listOf(a, north, b)))
        assertTrue(previewDirection(listOf(a, GeoCoordinate(0.003, 0.0))).contains("север"))
        assertTrue(previewDirection(listOf(a, GeoCoordinate(-0.003, 0.0))).contains("юг"))
    }

    @Test
    fun ranksUniqueUnseenInteriorCellsAndDeduplicatesRoutedShapes() = runTest {
        val one = route(listOf(a, north, b))
        val two = route(listOf(a, south, b), 1_310.0)
        respond = { points ->
            assertEquals(b, points.last())
            if (points.size == 2) ComputedRouteCandidates(one, listOf(two, one)) else null
        }
        val result = assertIs<OfflineRouteResult.Ready>(generator().generate(request))
        assertEquals(listOf(two, one), result.candidates.map { it.route })
        assertEquals(listOf(2, 1), result.candidates.map { it.estimatedNewHexCount })
        assertEquals(listOf(2, 1), result.candidates.map { it.forecastMarkers.distinct().size })
        assertEquals(30.0, result.candidates.first().elevationGainMeters)
        assertTrue(calls in 2..6)
    }
    @Test
    fun loopUsesDistinctClosedProposalsAndOnlyReturnsRoutedGeometry() = runTest {
        val seen = mutableSetOf<List<GeoCoordinate>>()
        val loop = route(listOf(a, north, b, a), 2_410.0)
        respond = { points ->
            assertTrue(points.size >= 3)
            assertEquals(a, points.last())
            assertTrue(seen.add(points))
            if (calls == 1) null else ComputedRouteCandidates(loop)
        }
        val result = generator().generate(request.copy(destination = null, targetMeters = 2_400.0))
        val selected = assertIs<OfflineRouteResult.Ready>(result).candidates.single()
        assertEquals(loop, selected.route)
        assertEquals(10.0, selected.distanceErrorMeters)
        assertTrue(seen.size in 2..6)
    }

    @Test
    fun viaSearchStillFindsARouteWhenDirectRoutingFails() = runTest {
        val path = route(listOf(a, south, b))
        respond = { points -> if (points.size == 3 && points[1].latDeg < 0) ComputedRouteCandidates(path) else null }
        val selected = assertIs<OfflineRouteResult.Ready>(generator().generate(request)).candidates.single()
        assertEquals(path, selected.route)
        assertEquals(2, selected.estimatedNewHexCount)
    }

    @Test
    fun forwardsEveryBikeAndRoadProfileAndAppliesElevationBoundsBeforeRanking() = runTest {
        val one = route(listOf(a, north, b))
        val two = route(listOf(a, south, b))
        dem = { lat, _ -> if (lat > 0) 100.0 else 100.0 - lat * 10_000 }
        respond = { ComputedRouteCandidates(one, listOf(two)) }
        for (profile in BikeValhallaProfile.entries) {
            for (road in RoadPreference.entries) {
                expected = request.copy(
                    bikeProfile = profile,
                    roadPreference = road,
                    elevation = RouteElevationProfile(maximumGainMeters = 5.0),
                )
                val flat = assertIs<OfflineRouteResult.Ready>(generator().generate(expected))
                assertEquals(one, flat.candidates.single().route)
            }
        }
        expected = request.copy(elevation = RouteElevationProfile(minimumGainMeters = 30.0))
        val climb = assertIs<OfflineRouteResult.Ready>(generator().generate(expected))
        assertEquals(two, climb.candidates.single().route)
        assertFailure(RoutePreviewFailure.NO_MATCH, expected.copy(elevation = RouteElevationProfile(31.0)))
    }

    @Test
    fun snapshotCopiesPermittedDiscoveriesAndNeverWritesAPrediction() = runTest {
        val unlocked = mutableSetOf(known, first)
        current = snapshot(unlocked = unlocked)
        unlocked.clear()
        respond = { ComputedRouteCandidates(route(listOf(a, south, b))) }
        repeat(2) {
            val result = assertIs<OfflineRouteResult.Ready>(generator().generate(request))
            assertEquals(1, result.candidates.single().estimatedNewHexCount)
        }
        assertTrue(unlocked.isEmpty())
        current = snapshot(unlocked = setOf(first, second, known), revision = 2)
        val result = assertIs<OfflineRouteResult.Ready>(generator().generate(request))
        assertEquals(0, result.candidates.single().estimatedNewHexCount)
        assertEquals(2L, result.revision)
    }

    @Test
    fun deterministicTiesIgnorePortOrderAndGeneratedIds() = runTest {
        cell = { _, _ -> first }
        val one = route(listOf(a, north, b))
        val two = route(listOf(a, south, b))
        suspend fun ranking(primary: Route, secondary: Route): List<String> {
            respond = { ComputedRouteCandidates(primary, listOf(secondary)) }
            return assertIs<OfflineRouteResult.Ready>(generator().generate(request)).candidates.map { it.route.encodedPolyline }
        }
        val original = ranking(one, two)
        assertEquals(2, original.size)
        assertEquals(original, ranking(route(listOf(a, south, b)), route(listOf(a, north, b))))
    }

    @Test
    fun narrowGapBetweenPacksSuppressesPredictionEvenWhenBothEndpointsAreCovered() = runTest {
        val west = RegionBBox(-1.0, 1.0, -1.0, 0.004)
        val east = RegionBBox(-1.0, 1.0, 0.004001, 1.0)
        current = snapshot(boxes = listOf(west, east))
        respond = { ComputedRouteCandidates(route(listOf(a, b), 1_112.0)) }
        val partial = assertIs<OfflineRouteResult.Incomplete>(generator().generate(request))
        assertTrue(RoutePreviewGap.COVERAGE in partial.reasons)
        assertNull(partial.candidates.single().estimatedNewHexCount)
        assertTrue(partial.candidates.single().forecastMarkers.isEmpty())
        current = snapshot(boxes = listOf(west, east.copy(minLon = 0.004)))
        assertIs<OfflineRouteResult.Ready>(generator().generate(request))
    }

    @Test
    fun missingOrMixedResolutionDiscoveriesNeverBecomeZeroNewHexes() = runTest {
        respond = { ComputedRouteCandidates(route(listOf(a, south, b))) }
        suspend fun incomplete() {
            val result = assertIs<OfflineRouteResult.Incomplete>(generator().generate(request))
            assertEquals(setOf(RoutePreviewGap.DISCOVERIES), result.reasons)
            assertNull(result.candidates.single().estimatedNewHexCount)
        }
        current = snapshot(complete = false)
        incomplete()
        current = snapshot(resolution = 9)
        incomplete()
        current = snapshot(unlocked = setOf(HexId(0x8911aa68803ffffL)))
        incomplete()
        current = snapshot()
        cell = { point, _ -> if (point.lonDeg in 0.001..0.002) null else known }
        incomplete()
        cell = { _, _ -> HexId(0x8911aa68803ffffL) }
        incomplete()
    }

    @Test
    fun absentVoidOrSparseDemDoesNotClaimZeroGainOrMeetAnElevationGoal() = runTest {
        expected = request.copy(elevation = RouteElevationProfile(maximumGainMeters = 5.0))
        respond = { ComputedRouteCandidates(route(listOf(a, north, b))) }
        suspend fun incomplete() {
            val result = assertIs<OfflineRouteResult.Incomplete>(generator().generate(expected))
            assertEquals(setOf(RoutePreviewGap.DEM), result.reasons)
            assertNull(result.candidates.single().elevationGainMeters)
        }
        current = snapshot(dem = false)
        dem = { _, _ -> error("Unavailable DEM must not be queried") }
        incomplete()
        current = snapshot()
        for (missing in listOf(null, Double.NaN, -32768.0)) {
            dem = { _, lon -> if (lon in 0.001..0.002) missing else 10.0 }
            incomplete()
        }
    }

    @Test
    fun blocksUnknownPrivacyAndUnavailableGraphBeforeRouting() = runTest {
        for (policy in listOf(RoutePreviewPolicy.UNKNOWN, RoutePreviewPolicy.DENIED)) {
            current = snapshot(privacy = policy)
            assertFailure(RoutePreviewFailure.PRIVACY)
        }
        current = snapshot(graph = false)
        assertFailure(RoutePreviewFailure.NO_GRAPH)
        current = snapshot(boxes = emptyList())
        assertFailure(RoutePreviewFailure.NO_GRAPH)
        current = snapshot(boxes = listOf(RegionBBox(-0.1, 0.1, -0.1, 0.001)))
        assertFailure(RoutePreviewFailure.OUTSIDE_COVERAGE)
        assertEquals(0, calls)
    }

    @Test
    fun rejectsInvalidInputAndEnforcesInclusiveMeterTolerance() = runTest {
        assertFailure(RoutePreviewFailure.INVALID_REQUEST, request.copy(targetMeters = Double.NaN))
        assertFailure(RoutePreviewFailure.INVALID_REQUEST, request.copy(destination = a))
        assertFailure(RoutePreviewFailure.INVALID_REQUEST, request.copy(elevation = RouteElevationProfile(50.0, 20.0)))
        assertFailure(RoutePreviewFailure.INVALID_REQUEST, request.copy(toleranceRatio = -0.1))
        assertEquals(0, calls)
        respond = { ComputedRouteCandidates(route(listOf(a, north, b))) }
        val boundary = request.copy(targetMeters = 1_250.0, toleranceRatio = 0.04)
        assertIs<OfflineRouteResult.Ready>(generator().generate(boundary))
        assertFailure(RoutePreviewFailure.NO_MATCH, boundary.copy(targetMeters = 1_249.0))
    }

    @Test
    fun neverSubstitutesAStraightLineOrAcceptsMalformedGeometryOrManeuvers() = runTest {
        assertFailure(RoutePreviewFailure.NO_ROUTABLE_CANDIDATE)
        assertTrue(calls in 1..6)
        val valid = route(listOf(a, north, b))
        for (bad in listOf(
            valid.copy(maneuvers = emptyList()),
            valid.copy(encodedPolyline = valid.encodedPolyline + "_"),
            valid.copy(distanceMeters = 1.3),
            valid.copy(maneuvers = valid.maneuvers + RouteManeuver(OdinManeuverType.DESTINATION, 3, 3)),
            valid.copy(maneuvers = listOf(valid.maneuvers.first(), RouteManeuver(OdinManeuverType.STEPS_ENTER, 1, 1), valid.maneuvers.last())),
            route(listOf(b, north, a)),
        )) {
            respond = { ComputedRouteCandidates(bad) }
            assertFailure(RoutePreviewFailure.NO_ROUTABLE_CANDIDATE)
        }
    }

    @Test
    fun unknownAccessCannotWinAndDeniedRoadsAreRejected() = runTest {
        val allowed = route(listOf(a, north, b))
        val unknown = route(listOf(a, south, b))
        respond = { ComputedRouteCandidates(unknown) }
        val result = OfflineRouteGenerator(router, { current }, cell, dem).generate(request)
        val partial = assertIs<OfflineRouteResult.Incomplete>(result)
        assertEquals(setOf(RoutePreviewGap.ACCESS), partial.reasons)
        assertNull(partial.candidates.single().estimatedNewHexCount)
        assertTrue(partial.candidates.single().forecastMarkers.isEmpty())
        access = { RouteAccess.DENIED }
        assertFailure(RoutePreviewFailure.ACCESS_DENIED)
        access = { if (it == allowed) RouteAccess.ALLOWED else RouteAccess.UNKNOWN }
        respond = { ComputedRouteCandidates(unknown, listOf(allowed)) }
        val ready = assertIs<OfflineRouteResult.Ready>(generator().generate(request))
        assertEquals(allowed, ready.candidates.single().route)
    }

    @Test
    fun discardsOldSnapshotAfterRoutingAndDuringScoring() = runTest {
        respond = {
            current = snapshot(revision = 2)
            ComputedRouteCandidates(route(listOf(a, north, b)))
        }
        assertFailure(RoutePreviewFailure.STALE)
        assertEquals(1, calls)
        respond = { ComputedRouteCandidates(route(listOf(a, north, b))) }
        cell = { _, _ ->
            current = snapshot(revision = 3, privacy = RoutePreviewPolicy.DENIED)
            first
        }
        assertFailure(RoutePreviewFailure.STALE)
        assertEquals(2, calls)
    }

    @Test
    fun cancellationDuringNativeCallPreventsScoringAndFurtherRequests() = runTest {
        cell = { _, _ -> error("Cancelled route reached scoring") }
        respond = {
            currentCoroutineContext().cancel()
            ComputedRouteCandidates(route(listOf(a, north, b)))
        }
        val job = async { generator().generate(request) }
        assertFailsWith<CancellationException> { job.await() }
        assertEquals(1, calls)
    }

    @Test
    fun copiesPackRevisionsAndRejectsCrossEpochGraphs() = runTest {
        val west = OfflineRoutePack("west", "1", "e1", area)
        val east = OfflineRoutePack("east", "2", "e2", area)
        current = snapshot(packs = listOf(west, east))
        assertFailure(RoutePreviewFailure.NO_GRAPH)
        assertEquals(0, calls)
        val packs = mutableListOf(west)
        current = snapshot(packs = packs)
        packs.add(east)
        respond = { ComputedRouteCandidates(route(listOf(a, north, b))) }
        assertIs<OfflineRouteResult.Ready>(generator().generate(request))
    }

    @Test
    fun usesFrozenRideableIndexForCorridorProposalWithoutCountingTheAnchor() = runTest {
        val ids = longArrayOf(first.raw)
        current = snapshot(index = RideableHexSnapshot(ids, shortArrayOf(100)))
        ids[0] = second.raw
        val end = GeoCoordinate(0.0, 0.02)
        val via = GeoCoordinate(0.002, 0.011)
        val path = route(listOf(a, via, end), 2_270.0)
        respond = { if (it == listOf(a, via, end)) ComputedRouteCandidates(path) else null }
        val generator = OfflineRouteGenerator(
            router, { current }, { _, _ -> known }, dem,
            hexCenterResolver = { if (it == first) via else null },
            access = access,
        )
        val result = generator.generate(request.copy(destination = end, targetMeters = 2_300.0))
        val selected = assertIs<OfflineRouteResult.Ready>(result).selected
        assertEquals(path, selected.route)
        assertEquals(0, selected.estimatedNewHexCount)
        assertEquals(6, calls)
    }

    @Test
    fun redactsSensitiveValues() = runTest {
        val path = route(listOf(a, north, b))
        respond = { ComputedRouteCandidates(path) }
        val result = assertIs<OfflineRouteResult.Ready>(generator().generate(request))
        for (value in listOf(request, current, result, result.candidates.first(), path)) {
            assertFalse(value.toString().contains(path.encodedPolyline))
            assertFalse(value.toString().contains(known.toHexString()))
            assertFalse(value.toString().contains("0.01"))
            assertFalse(value.toString().contains("pack-0"))
        }
    }

    private suspend fun assertFailure(reason: RoutePreviewFailure, input: OfflineRouteRequest = request) {
        assertEquals(reason, assertIs<OfflineRouteResult.Unavailable>(generator().generate(input)).reason)
    }
}
