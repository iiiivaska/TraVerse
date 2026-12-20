package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import kotlinx.coroutines.test.runTest
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExactWaypointRoutePlannerTest {
    private val rng = Random(20261220)
    private var seq = 1
    private val moscowBBox = RegionBBox(
        minLat = 55.65,
        maxLat = 55.85,
        minLon = 37.45,
        maxLon = 37.78,
    )
    private val spbBBox = RegionBBox(
        minLat = 59.80,
        maxLat = 60.08,
        minLon = 30.15,
        maxLon = 30.55,
    )

    private fun nextId(): UuidV7 = UuidV7.generate(1_765_094_400_000L + (seq++), rng)

    private fun hexId(index: Int): HexId = HexId(0x8a11aa688007fffL + index.toLong())

    private fun encodePolyline6(points: List<GeoCoordinate>): String {
        val sb = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = (p.latDeg * 1_000_000.0).roundToLong()
            val lon = (p.lonDeg * 1_000_000.0).roundToLong()
            appendEncodedValue(sb, lat - prevLat)
            appendEncodedValue(sb, lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
        return sb.toString()
    }

    private fun appendEncodedValue(sb: StringBuilder, delta: Long) {
        var v = if (delta < 0L) (delta shl 1).inv() else (delta shl 1)
        while (v >= 0x20L) {
            sb.append(((0x20L or (v and 0x1FL)) + 63L).toInt().toChar())
            v = v ushr 5
        }
        sb.append((v + 63L).toInt().toChar())
    }

    private fun routeFromPoints(
        name: String,
        points: List<GeoCoordinate>,
        distanceMeters: Double = 0.0,
    ): Route = Route(
        id = nextId(),
        name = name,
        encodedPolyline = encodePolyline6(points),
        polylinePrecision = 6,
        distanceMeters = distanceMeters,
        createdAtMs = 1_765_094_400_000L,
    )

    @Test
    fun routingPreferencesMatchCppAbiCodesAndStorageCodes() {
        assertEquals(0, RoadPreference.BIKE_PATHS_QUIET.code)
        assertEquals(1, RoadPreference.ROADS_FAST.code)
        assertEquals(2, RoadPreference.MIXED_TRAILS.code)
        assertEquals("BIKE_PATHS_QUIET", RoadPreference.BIKE_PATHS_QUIET.storageCode)
        assertEquals("ROADS_FAST", RoadPreference.ROADS_FAST.storageCode)
        assertEquals("MIXED_TRAILS", RoadPreference.MIXED_TRAILS.storageCode)
        assertEquals("Велодорожки и тихие", RoadPreference.BIKE_PATHS_QUIET.labelRu)
        assertEquals("Автодороги", RoadPreference.ROADS_FAST.labelRu)
        assertEquals("Парки и грунт", RoadPreference.MIXED_TRAILS.labelRu)
        assertEquals(RoadPreference.ROADS_FAST, RoadPreference.fromCode(1))
        assertEquals(RoadPreference.BIKE_PATHS_QUIET, RoadPreference.fromCode(99))
        assertEquals(RoadPreference.MIXED_TRAILS, RoadPreference.fromStorageCode(" mixed_trails "))
        assertEquals(RoadPreference.BIKE_PATHS_QUIET, RoadPreference.fromStorageCode(null))

        assertEquals(0, RouteOptimization.FASTEST.code)
        assertEquals(1, RouteOptimization.FLATTEST.code)
        assertEquals(2, RouteOptimization.MORE_FOG.code)
        assertEquals("FASTEST", RouteOptimization.FASTEST.storageCode)
        assertEquals("FLATTEST", RouteOptimization.FLATTEST.storageCode)
        assertEquals("MORE_FOG", RouteOptimization.MORE_FOG.storageCode)
        assertEquals("Быстрее", RouteOptimization.FASTEST.labelRu)
        assertEquals("Плоский", RouteOptimization.FLATTEST.labelRu)
        assertEquals("Максимум тумана", RouteOptimization.MORE_FOG.labelRu)
        assertEquals(RouteOptimization.FLATTEST, RouteOptimization.fromCode(1))
        assertEquals(RouteOptimization.FASTEST, RouteOptimization.fromCode(-1))
        assertEquals(RouteOptimization.MORE_FOG, RouteOptimization.fromStorageCode("MORE_FOG"))

        assertEquals(RoadPreference.BIKE_PATHS_QUIET, RoutingPreferences.DEFAULT.roadPreference)
        assertEquals(RouteOptimization.FASTEST, RoutingPreferences.DEFAULT.optimization)
    }

    @Test
    fun tapMapStoresExactCoordinatesUpToEightRemovesOnHitAndEnforcesGuards() {
        var pins = emptyList<PlannedWaypoint>()
        val rawCoords = (0 until 9).map { idx ->
            GeoCoordinate(latDeg = 55.701234 + idx * 0.012345, lonDeg = 37.501234 + idx * 0.012345)
        }

        for (i in 0 until 8) {
            val outcome = ExactWaypointRoutePlanner.tapMap(
                tap = rawCoords[i],
                current = pins,
                activePackBBox = moscowBBox,
                hitRadiusMeters = 25.0,
                nextId = ::nextId,
            )
            val updated = assertIs<WaypointEditOutcome.Updated>(outcome)
            pins = updated.waypoints
            assertEquals(i + 1, pins.size)
            assertEquals(rawCoords[i], pins.last().coordinate)
        }

        val ninthOutcome = ExactWaypointRoutePlanner.tapMap(
            tap = rawCoords[8],
            current = pins,
            activePackBBox = moscowBBox,
            hitRadiusMeters = 25.0,
            nextId = ::nextId,
        )
        val limit = assertIs<WaypointEditOutcome.LimitReached>(ninthOutcome)
        assertEquals(ExactWaypointRoutePlanner.MAX_WAYPOINTS, limit.maxWaypoints)

        // Tapping within hitRadiusMeters (~11 m) of Pin 4 removes it even when at 8/8 capacity
        val nearPin4 = GeoCoordinate(rawCoords[3].latDeg + 0.00010, rawCoords[3].lonDeg)
        val removedOutcome = ExactWaypointRoutePlanner.tapMap(
            tap = nearPin4,
            current = pins,
            activePackBBox = moscowBBox,
            hitRadiusMeters = 25.0,
            nextId = ::nextId,
        )
        val afterRemove = assertIs<WaypointEditOutcome.Updated>(removedOutcome)
        assertEquals(7, afterRemove.waypoints.size)
        assertTrue(afterRemove.waypoints.none { it.id == pins[3].id })

        val outsideOutcome = ExactWaypointRoutePlanner.tapMap(
            tap = GeoCoordinate(59.9343, 30.3351),
            current = afterRemove.waypoints,
            activePackBBox = moscowBBox,
            nextId = ::nextId,
        )
        assertIs<WaypointEditOutcome.OutsideRegionPack>(outsideOutcome)

        val invalidOutcome = ExactWaypointRoutePlanner.tapMap(
            latDeg = Double.NaN,
            lonDeg = 37.61,
            current = afterRemove.waypoints,
            activePackBBox = moscowBBox,
            nextId = ::nextId,
        )
        assertIs<WaypointEditOutcome.InvalidCoordinate>(invalidOutcome)

        assertEquals(
            ExactWaypointRoutePlanner.MIN_HIT_RADIUS_METERS,
            ExactWaypointRoutePlanner.hitRadiusMetersForZoom(zoomLevel = 20.0, latitudeDeg = 55.75),
        )
        assertEquals(
            ExactWaypointRoutePlanner.MAX_HIT_RADIUS_METERS,
            ExactWaypointRoutePlanner.hitRadiusMetersForZoom(zoomLevel = 8.0, latitudeDeg = 55.75),
        )
    }

    @Test
    fun moveRemoveAndUndoStackPreserveOrderAndCapAtSixteenSnapshots() {
        val p1 = PlannedWaypoint(nextId(), GeoCoordinate(55.71, 37.55), label = "Набережная")
        val p2 = PlannedWaypoint(nextId(), GeoCoordinate(55.74, 37.60), label = "Мост")
        val p3 = PlannedWaypoint(nextId(), GeoCoordinate(55.77, 37.65))
        val initial = listOf(p1, p2, p3)

        val dragged = GeoCoordinate(55.745678, 37.612345)
        val movedOutcome = ExactWaypointRoutePlanner.moveWaypoint(
            waypointId = p2.id,
            newCoordinate = dragged,
            current = initial,
            activePackBBox = moscowBBox,
        )
        val moved = assertIs<WaypointEditOutcome.Updated>(movedOutcome).waypoints
        assertEquals(listOf(p1.id, p2.id, p3.id), moved.map { it.id })
        assertEquals(dragged, moved[1].coordinate)
        assertEquals("Мост", moved[1].label)

        assertIs<WaypointEditOutcome.OutsideRegionPack>(
            ExactWaypointRoutePlanner.moveWaypoint(p2.id, GeoCoordinate(59.93, 30.33), initial, moscowBBox),
        )
        assertIs<WaypointEditOutcome.InvalidCoordinate>(
            ExactWaypointRoutePlanner.moveWaypoint(p2.id, 95.0, 37.60, initial, moscowBBox),
        )

        val removed = ExactWaypointRoutePlanner.removeWaypoint(p2.id, moved).waypoints
        assertEquals(listOf(p1.id, p3.id), removed.map { it.id })

        var undo = WaypointUndoStack.EMPTY
        assertFalse(undo.canUndo)
        assertNull(undo.pop().first)

        for (step in 1..20) {
            val snap = listOf(PlannedWaypoint(nextId(), GeoCoordinate(55.70 + step * 0.001, 37.55), label = "S$step"))
            undo = undo.push(snap)
        }
        assertEquals(ExactWaypointRoutePlanner.MAX_UNDO_SNAPSHOTS, undo.size)
        assertTrue(undo.canUndo)

        val (top, afterPop) = undo.pop()
        assertEquals("S20", top?.single()?.label)
        assertEquals(15, afterPop.size)

        var draining = afterPop
        var oldestLabel: String? = null
        while (draining.canUndo) {
            val (item, rest) = draining.pop()
            oldestLabel = item?.single()?.label
            draining = rest
        }
        assertEquals("S5", oldestLabel)
    }

    @Test
    fun buildValhallaWaypointsNeverForcesBBoxCenterAndHandlesOriginVariants() {
        val pin1 = PlannedWaypoint(nextId(), GeoCoordinate(59.9310, 30.3600))
        val pin2 = PlannedWaypoint(nextId(), GeoCoordinate(59.9500, 30.3150))
        val pin3 = PlannedWaypoint(nextId(), GeoCoordinate(59.9700, 30.3400))
        val moscowGps = GeoCoordinate(55.7512, 37.6184)
        val spbGps = GeoCoordinate(59.9100, 30.3200)
        val spbViewport = GeoCoordinate(59.9200, 30.3500)

        // Remote city planning: riderOrigin == null and k >= 2 -> Pin 1 is Start, NEVER bbox.center
        assertEquals(
            listOf(pin1.coordinate, pin2.coordinate, pin3.coordinate),
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1, pin2, pin3),
                riderOrigin = null,
                activePackBBox = spbBBox,
                returnToOrigin = false,
            ),
        )
        assertEquals(
            listOf(pin1.coordinate, pin2.coordinate, pin1.coordinate),
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1, pin2),
                riderOrigin = moscowGps,
                activePackBBox = spbBBox,
                returnToOrigin = true,
            ),
        )

        // Single pin without in-pack riderOrigin and without viewportOrigin -> waits for Pin 2 (emptyList, NEVER bbox.center!)
        assertTrue(
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1),
                riderOrigin = null,
                activePackBBox = spbBBox,
                returnToOrigin = false,
                viewportOrigin = null,
            ).isEmpty(),
        )
        assertTrue(
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1),
                riderOrigin = moscowGps,
                activePackBBox = spbBBox,
                returnToOrigin = true,
                viewportOrigin = moscowGps,
            ).isEmpty(),
        )

        // Single pin with in-pack viewportOrigin -> [viewportOrigin, pin1]
        assertEquals(
            listOf(spbViewport, pin1.coordinate),
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1),
                riderOrigin = null,
                activePackBBox = spbBBox,
                returnToOrigin = false,
                viewportOrigin = spbViewport,
            ),
        )

        // Live in-pack riderOrigin -> [riderOrigin, pin1, pin2] (+ riderOrigin for loop)
        assertEquals(
            listOf(spbGps, pin1.coordinate, pin2.coordinate, spbGps),
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1, pin2),
                riderOrigin = spbGps,
                activePackBBox = spbBBox,
                returnToOrigin = true,
            ),
        )

        // Deduplicates consecutive points < 5 m
        val nearPin1 = PlannedWaypoint(nextId(), GeoCoordinate(pin1.coordinate.latDeg + 0.00001, pin1.coordinate.lonDeg))
        assertEquals(
            listOf(pin1.coordinate, pin2.coordinate),
            ExactWaypointRoutePlanner.buildValhallaWaypoints(
                waypoints = listOf(pin1, nearPin1, pin2),
                riderOrigin = null,
                activePackBBox = spbBBox,
            ),
        )
    }

    @Test
    fun selectBestCandidateFlattestUsesDemTieBreakFormula() {
        // Primary: ~2.22 km with +120 m climb -> score = 2.22 + 0.05 * 120 = 8.22
        val hillyPrimary = routeFromPoints(
            name = "Hilly Primary",
            points = listOf(
                GeoCoordinate(55.7000, 37.5500),
                GeoCoordinate(55.7100, 37.5500),
                GeoCoordinate(55.7200, 37.5500),
            ),
        )
        // Alternate: ~3.10 km with +10 m climb -> score = 3.10 + 0.05 * 10 = 3.60 (wins!)
        val flatAlternate = routeFromPoints(
            name = "Flat Alternate",
            points = listOf(
                GeoCoordinate(55.7000, 37.5500),
                GeoCoordinate(55.7100, 37.5650),
                GeoCoordinate(55.7200, 37.5500),
            ),
        )

        val elevationResolver: (Double, Double) -> Double = { lat, lon ->
            if (lon > 37.558) {
                120.0 + if (lat > 55.705) 10.0 else 0.0
            } else {
                when {
                    lat < 55.705 -> 120.0
                    lat < 55.715 -> 240.0
                    else -> 130.0
                }
            }
        }

        val flatResult = ExactWaypointRoutePlanner.selectBestCandidate(
            candidates = ComputedRouteCandidates(primary = hillyPrimary, alternates = listOf(flatAlternate)),
            preferences = RoutingPreferences(optimization = RouteOptimization.FLATTEST),
            elevationResolver = elevationResolver,
            waypointCount = 2,
            regionName = "Москва",
        )
        assertEquals(flatAlternate.id, flatResult.route.id)
        assertTrue(flatResult.metrics.hasDemData)
        assertEquals("Маршрут · 2 точки · Москва", flatResult.metrics.questTitle)

        // In FASTEST mode, primary always wins over alternate
        val fastestResult = ExactWaypointRoutePlanner.selectBestCandidate(
            candidates = ComputedRouteCandidates(primary = hillyPrimary, alternates = listOf(flatAlternate)),
            preferences = RoutingPreferences(optimization = RouteOptimization.FASTEST),
            elevationResolver = elevationResolver,
            waypointCount = 2,
        )
        assertEquals(hillyPrimary.id, fastestResult.route.id)

        // Degenerate 0-distance alternate must never beat a valid primary in FLATTEST or MORE_FOG
        val emptyAlternate = routeFromPoints(
            name = "Degenerate",
            points = listOf(GeoCoordinate(55.7000, 37.5500)),
            distanceMeters = 0.0,
        )
        assertEquals(
            hillyPrimary.id,
            ExactWaypointRoutePlanner.selectBestCandidate(
                candidates = ComputedRouteCandidates(primary = hillyPrimary, alternates = listOf(emptyAlternate)),
                preferences = RoutingPreferences(optimization = RouteOptimization.FLATTEST),
                elevationResolver = elevationResolver,
            ).route.id,
        )
        assertEquals(
            hillyPrimary.id,
            ExactWaypointRoutePlanner.selectBestCandidate(
                candidates = ComputedRouteCandidates(primary = hillyPrimary, alternates = listOf(emptyAlternate)),
                preferences = RoutingPreferences(optimization = RouteOptimization.MORE_FOG),
            ).route.id,
        )
    }

    @Test
    fun selectBestCandidateMoreFogRespectsOnePointThreeDistanceCap() {
        val start = GeoCoordinate(55.7000, 37.5500)
        val end = GeoCoordinate(55.7300, 37.5500)
        // ~3.34 km straight primary
        val primary = routeFromPoints("Primary", listOf(start, end))
        // ~3.90 km detour (~1.17x primary <= 1.30x) passing through virgin eastern corridor
        val validDetour = routeFromPoints(
            "Valid Fog Detour",
            listOf(start, GeoCoordinate(55.7150, 37.5650), end),
        )
        // ~5.60 km detour (~1.68x primary > 1.30x) passing through even more fog — MUST be rejected!
        val excessiveDetour = routeFromPoints(
            "Excessive Detour",
            listOf(start, GeoCoordinate(55.7150, 37.5900), end),
        )

        val cellResolver: (Double, Double) -> HexId = { lat, lon ->
            val latBucket = ((lat - 55.65) * 1000.0).toInt().coerceAtLeast(0)
            val lonBucket = ((lon - 37.45) * 1000.0).toInt().coerceAtLeast(0)
            HexId(0x8a11aa680000000L + (latBucket.toLong() shl 16) + lonBucket.toLong())
        }
        // Mark primary corridor hexes as already unlocked so detours yield far more new hexes
        val alreadyUnlocked = ExactWaypointRoutePlanner.predictNewHexIds(primary, emptySet(), cellResolver)

        val adopted = ExactWaypointRoutePlanner.selectBestCandidate(
            candidates = ComputedRouteCandidates(primary = primary),
            preferences = RoutingPreferences(optimization = RouteOptimization.MORE_FOG),
            detourCandidate = validDetour,
            alreadyUnlockedHexIds = alreadyUnlocked,
            cellResolver = cellResolver,
            waypointCount = 2,
        )
        assertEquals(validDetour.id, adopted.route.id)
        assertTrue(adopted.usedFogDetourVia)
        assertTrue(adopted.predictedNewHexIds.isNotEmpty())
        assertEquals(adopted.metrics.newHexCount, adopted.predictedNewHexIds.size)

        val rejected = ExactWaypointRoutePlanner.selectBestCandidate(
            candidates = ComputedRouteCandidates(primary = primary),
            preferences = RoutingPreferences(optimization = RouteOptimization.MORE_FOG),
            detourCandidate = excessiveDetour,
            alreadyUnlockedHexIds = alreadyUnlocked,
            cellResolver = cellResolver,
            waypointCount = 2,
        )
        assertEquals(primary.id, rejected.route.id)
        assertFalse(rejected.usedFogDetourVia)
    }

    @Test
    fun findMoreFogViaWaypointSelectsHighestDensityUnexploredTvhxClusterAndPlanRouteRunsAtMostTwoCalls() = runTest {
        val start = GeoCoordinate(55.7000, 37.5500)
        val end = GeoCoordinate(55.7400, 37.5500) // ~4.45 km leg (>= 1.2 km)

        // Build a TVHX snapshot with:
        // - 1 lone unexplored cell on west side
        // - 5 dense unexplored cells on east side inside 0.28 * legLength (~1.24 km)
        // - 6 already-unlocked cells on west side (must be ignored)
        // - 10 unexplored cells far east outside ellipse (must be ignored)
        val entries = ArrayList<Pair<HexId, GeoCoordinate>>()
        val unlocked = LinkedHashSet<HexId>()
        var idx = 1

        // Lone west cell
        entries.add(hexId(idx++) to GeoCoordinate(55.7200, 37.5430))
        // Dense east cluster inside corridor
        val eastClusterIds = LinkedHashSet<HexId>()
        for (k in 0 until 5) {
            val h = hexId(idx++)
            eastClusterIds.add(h)
            entries.add(h to GeoCoordinate(55.7190 + k * 0.0004, 37.5590 + k * 0.0002))
        }
        // Unlocked west cluster (ignored)
        for (k in 0 until 6) {
            val h = hexId(idx++)
            unlocked.add(h)
            entries.add(h to GeoCoordinate(55.7190 + k * 0.0003, 37.5420))
        }
        // Far east cluster outside lateral 0.28*L ellipse (~3.5 km east)
        for (k in 0 until 10) {
            val h = hexId(idx++)
            entries.add(h to GeoCoordinate(55.7200 + k * 0.0003, 37.6100))
        }

        val sorted = entries.sortedBy { it.first.raw.toULong() }
        val snapshot = RideableHexSnapshot(
            sortedH3Ids = LongArray(sorted.size) { sorted[it].first.raw },
            elevationsMeters = ShortArray(sorted.size) { 145.toShort() },
        )
        val centerMap = entries.toMap()

        val detour = ExactWaypointRoutePlanner.findMoreFogViaWaypoint(
            valhallaWaypoints = listOf(start, end),
            rideableSnapshot = snapshot,
            alreadyUnlockedHexIds = unlocked,
            hexCenterResolver = { centerMap[it] },
            activePackBBox = moscowBBox,
        )
        assertNotNull(detour)
        assertEquals(0, detour.insertAfterWaypointIndex)
        assertTrue(detour.viaHexId in eastClusterIds)
        assertEquals(5, detour.clusterUnexploredCount)

        // Leg < 1.2 km must not trigger detour
        assertNull(
            ExactWaypointRoutePlanner.findMoreFogViaWaypoint(
                valhallaWaypoints = listOf(start, GeoCoordinate(55.7050, 37.5500)),
                rideableSnapshot = snapshot,
                alreadyUnlockedHexIds = unlocked,
                hexCenterResolver = { centerMap[it] },
            ),
        )

        var callCount = 0
        val recordedMaxAlternates = mutableListOf<Int>()
        val fakeRoutingEngine = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = null

            override suspend fun computeRouteWithPreferences(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
                preferences: RoutingPreferences,
                maxAlternates: Int,
            ): ComputedRouteCandidates {
                callCount++
                recordedMaxAlternates.add(maxAlternates)
                return ComputedRouteCandidates(
                    primary = routeFromPoints("Route-$callCount", waypoints),
                )
            }
        }

        val cellResolver: (Double, Double) -> HexId = { lat, lon ->
            val latBucket = ((lat - 55.65) * 1000.0).toInt().coerceAtLeast(0)
            val lonBucket = ((lon - 37.45) * 1000.0).toInt().coerceAtLeast(0)
            HexId(0x8a11aa680000000L + (latBucket.toLong() shl 16) + lonBucket.toLong())
        }
        val primaryUnlocked = ExactWaypointRoutePlanner.predictNewHexIds(
            routePoints = listOf(start, end),
            alreadyUnlockedHexIds = emptySet(),
            cellResolver = cellResolver,
        )

        val evaluation = ExactWaypointRoutePlanner.planRoute(
            waypoints = listOf(PlannedWaypoint(nextId(), start), PlannedWaypoint(nextId(), end)),
            routingEngine = fakeRoutingEngine,
            activePackBBox = moscowBBox,
            preferences = RoutingPreferences(
                roadPreference = RoadPreference.BIKE_PATHS_QUIET,
                optimization = RouteOptimization.MORE_FOG,
            ),
            alreadyUnlockedHexIds = unlocked + primaryUnlocked,
            rideableSnapshot = snapshot,
            hexCenterResolver = { centerMap[it] },
            cellResolver = cellResolver,
        )
        assertNotNull(evaluation)
        assertEquals(2, callCount)
        assertEquals(listOf(2, 0), recordedMaxAlternates)
        assertTrue(evaluation.usedFogDetourVia)
        assertTrue(evaluation.predictedNewHexIds.isNotEmpty())
        assertEquals(evaluation.metrics.newHexCount, evaluation.predictedNewHexIds.size)
    }

    @Test
    fun routingEnginePortDefaultComputeRouteWithPreferencesDelegatesToLegacyMethod() = runTest {
        val points = listOf(GeoCoordinate(55.70, 37.55), GeoCoordinate(55.72, 37.57))
        val expected = routeFromPoints("Legacy", points)
        var capturedProfile: BikeValhallaProfile? = null
        val legacyEngine = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route = expected
            override suspend fun computeRouteForProfile(
                waypoints: List<GeoCoordinate>,
                profile: BikeValhallaProfile,
            ): Route {
                capturedProfile = profile
                return expected
            }
        }

        val result = legacyEngine.computeRouteWithPreferences(
            waypoints = points,
            profile = BikeValhallaProfile.ROAD,
            preferences = RoutingPreferences(RoadPreference.ROADS_FAST, RouteOptimization.FLATTEST),
            maxAlternates = 2,
        )
        assertNotNull(result)
        assertEquals(expected.id, result.primary.id)
        assertTrue(result.alternates.isEmpty())
        assertEquals(BikeValhallaProfile.ROAD, capturedProfile)
    }

    @Test
    fun gpxSerializerWaypointsOverloadEmitsExactPinsLabelsRussianDefaultsAndStripsControlChars() {
        val p1 = GeoCoordinate(55.752012, 37.617534)
        val p2 = GeoCoordinate(55.760100, 37.625200)
        val p3 = GeoCoordinate(55.770500, 37.640900)
        val waypoints = listOf(
            PlannedWaypoint(nextId(), p1, label = "Старт & <Набережная>"),
            PlannedWaypoint(nextId(), p2, label = null),
            PlannedWaypoint(nextId(), p3, label = "\u0000\u0007\u001F\uFFFE"),
        )
        val route = routeFromPoints("Утренний круг", listOf(p1, p2, p3))

        val xml = PlannedRouteGpxSerializer.serializeWaypoints(
            route = route,
            waypoints = waypoints,
            metadataDescription = "Точки 1..3\u0000\u0008",
            elevationResolver = { lat, _ -> if (lat < 55.765) 148.44 else null },
        )

        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"))
        assertTrue(xml.contains("<desc>Точки 1..3</desc>"))
        assertTrue(
            xml.contains(
                "  <wpt lat=\"55.752012\" lon=\"37.617534\">\n    <ele>148.4</ele>\n    <name>Старт &amp; &lt;Набережная&gt;</name>\n  </wpt>\n",
            ),
        )
        assertTrue(
            xml.contains(
                "  <wpt lat=\"55.760100\" lon=\"37.625200\">\n    <ele>148.4</ele>\n    <name>Точка 2</name>\n  </wpt>\n",
            ),
        )
        assertTrue(
            xml.contains(
                "  <wpt lat=\"55.770500\" lon=\"37.640900\">\n    <name>Точка 3</name>\n  </wpt>\n",
            ),
        )
        assertTrue(xml.contains("<rtept lat=\"55.752012\" lon=\"37.617534\">"))
        assertTrue(xml.contains("<trkpt lat=\"55.770500\" lon=\"37.640900\" />"))
        for (ch in xml) {
            val code = ch.code
            assertFalse(
                (code < 0x20 && code != 0x09 && code != 0x0A && code != 0x0D) || code in 0xFFFE..0xFFFF,
                "Unexpected XML 1.0 forbidden char U+${code.toString(16)}",
            )
        }
    }
}
