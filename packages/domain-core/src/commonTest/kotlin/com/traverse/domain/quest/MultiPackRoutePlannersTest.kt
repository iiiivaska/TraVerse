package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RoutingEnginePort
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MultiPackRoutePlannersTest {
    private val moscowBBox = RegionBBox(minLat = 55.55, maxLat = 55.95, minLon = 37.25, maxLon = 37.95)
    private val moscowRegionBBox = RegionBBox(minLat = 54.25, maxLat = 56.95, minLon = 35.15, maxLon = 40.25)
    private val minskBBox = RegionBBox(minLat = 53.80, maxLat = 53.99, minLon = 27.32, maxLon = 27.74)

    private val moscowPoint = GeoCoordinate(latDeg = 55.7558, lonDeg = 37.6173)
    private val minskPointA = GeoCoordinate(latDeg = 53.9006, lonDeg = 27.5590)
    private val minskPointB = GeoCoordinate(latDeg = 53.9150, lonDeg = 27.5800)
    private val outsidePoint = GeoCoordinate(latDeg = 55.7961, lonDeg = 49.1064) // Kazan (not installed)

    private val rng = Random(42)
    private var idSeq = 1_765_094_400_000L
    private fun nextId(): UuidV7 = UuidV7.generate(++idSeq, rng)

    @Test
    fun exactWaypointPlannerAcceptsAnyInstalledPackBBoxAndRejectsUncoveredPoints() = runTest {
        val installed = listOf(moscowBBox, minskBBox)

        // Tap inside Moscow succeeds.
        val tap1 = assertIs<WaypointEditOutcome.Updated>(
            ExactWaypointRoutePlanner.tapMap(
                tap = moscowPoint,
                current = emptyList(),
                installedPackBBoxes = installed,
                nextId = ::nextId,
            ),
        )
        assertEquals(1, tap1.waypoints.size)

        // Tap inside Minsk (second installed pack) ALSO succeeds.
        val tap2 = assertIs<WaypointEditOutcome.Updated>(
            ExactWaypointRoutePlanner.tapMap(
                tap = minskPointA,
                current = tap1.waypoints,
                installedPackBBoxes = installed,
                nextId = ::nextId,
            ),
        )
        assertEquals(2, tap2.waypoints.size)

        // Tap in undownloaded Kazan is rejected.
        val tapOutside = ExactWaypointRoutePlanner.tapMap(
            tap = outsidePoint,
            current = tap2.waypoints,
            installedPackBBoxes = installed,
            nextId = ::nextId,
        )
        assertEquals(WaypointEditOutcome.OutsideRegionPack, tapOutside)

        // Move waypoint from Moscow to Minsk succeeds with installedPackBBoxes.
        val moved = assertIs<WaypointEditOutcome.Updated>(
            ExactWaypointRoutePlanner.moveWaypoint(
                waypointId = tap2.waypoints[0].id,
                newCoordinate = minskPointB,
                current = tap2.waypoints,
                activePackBBox = null,
                installedPackBBoxes = installed,
            ),
        )
        assertEquals(minskPointB, moved.waypoints[0].coordinate)

        // Move waypoint outside all installed packs fails.
        val movedOut = ExactWaypointRoutePlanner.moveWaypoint(
            waypointId = moved.waypoints[0].id,
            newCoordinate = outsidePoint,
            current = moved.waypoints,
            activePackBBox = null,
            installedPackBBoxes = installed,
        )
        assertEquals(WaypointEditOutcome.OutsideRegionPack, movedOut)

        // buildValhallaWaypoints keeps Minsk riderOrigin when activePackBBox is null and Minsk is in installedPackBBoxes.
        val valhalla = ExactWaypointRoutePlanner.buildValhallaWaypoints(
            waypoints = listOf(PlannedWaypoint(nextId(), minskPointB)),
            riderOrigin = minskPointA,
            activePackBBox = null,
            installedPackBBoxes = installed,
        )
        assertEquals(listOf(minskPointA, minskPointB), valhalla)

        // Legacy single-pack overload remains 100% backwards-compatible.
        val legacyOutside = ExactWaypointRoutePlanner.tapMap(
            tap = minskPointA,
            current = emptyList(),
            activePackBBox = moscowBBox,
            nextId = ::nextId,
        )
        assertEquals(WaypointEditOutcome.OutsideRegionPack, legacyOutside)
    }

    @Test
    fun manualHexRoutePlannerAcceptsHexesAcrossAllInstalledPacksAndPicksMatchingOriginBBox() {
        val installed = listOf(moscowBBox, minskBBox)
        val hexMoscow = HexId(0x8a11aa000000001L)
        val hexMinsk = HexId(0x8a11aa000000002L)
        val hexKazan = HexId(0x8a11aa000000003L)

        val cellResolver: (GeoCoordinate) -> HexId? = { c ->
            when (c) {
                moscowPoint -> hexMoscow
                minskPointA -> hexMinsk
                outsidePoint -> hexKazan
                else -> null
            }
        }
        val centerResolver: (HexId) -> GeoCoordinate? = { id ->
            when (id) {
                hexMoscow -> moscowPoint
                hexMinsk -> minskPointA
                hexKazan -> outsidePoint
                else -> null
            }
        }

        val step1 = assertIs<HexTapOutcome.Updated>(
            ManualHexRoutePlanner.toggleHexAtCoordinate(
                tap = moscowPoint,
                current = emptyList(),
                unlockedHexIds = emptySet(),
                installedPackBBoxes = installed,
                cellResolver = cellResolver,
                centerResolver = centerResolver,
            ),
        )
        val step2 = assertIs<HexTapOutcome.Updated>(
            ManualHexRoutePlanner.toggleHexAtCoordinate(
                tap = minskPointA,
                current = step1.selected,
                unlockedHexIds = emptySet(),
                installedPackBBoxes = installed,
                cellResolver = cellResolver,
                centerResolver = centerResolver,
            ),
        )
        assertEquals(2, step2.selected.size)

        val rejected = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = outsidePoint,
            current = step2.selected,
            unlockedHexIds = emptySet(),
            installedPackBBoxes = installed,
            cellResolver = cellResolver,
            centerResolver = centerResolver,
        )
        assertEquals(HexTapOutcome.OutsideRegionPack, rejected)

        // When riderOrigin is outside all packs and 1 Minsk hex is selected, fallback origin uses Minsk's bbox center!
        val minskOnly = listOf(SelectedRouteHex(hexMinsk, minskPointA, isUnexplored = true))
        val waypoints = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = minskOnly,
            riderOrigin = outsidePoint,
            activePackBBox = null,
            installedPackBBoxes = installed,
        )
        assertEquals(2, waypoints.size)
        assertEquals(minskBBox.center, waypoints[0])
        assertEquals(minskPointA, waypoints[1])
    }

    @Test
    fun smartFogLoopGeneratorPreservesOriginInAnyInstalledPackAndUsesContainingOblastBBox() = runTest {
        val installed = listOf(moscowBBox, moscowRegionBBox, minskBBox)

        // Rider in Minsk is NOT clamped to Moscow when Minsk is in installedPackBBoxes.
        val resolvedMinsk = SmartFogLoopGenerator.resolveOrigin(
            riderOrigin = minskPointA,
            activePackBBox = null,
            installedPackBBoxes = installed,
        )
        assertEquals(minskPointA, resolvedMinsk)

        // Rider outside all packs (near Kazan, closer to Moscow Region than Minsk) clamps to Moscow Region.
        val clampedFromKazan = assertNotNull(
            SmartFogLoopGenerator.resolveOrigin(
                riderOrigin = outsidePoint,
                activePackBBox = null,
                installedPackBBoxes = installed,
            ),
        )
        assertTrue(moscowRegionBBox.contains(clampedFromKazan))

        // When rider is in Moscow and both Moscow + Moscow Oblast are installed, 50km loop uses Moscow Oblast clearance.
        val fakeRouting = object : RoutingEnginePort {
            override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route = Route(
                id = nextId(),
                name = "Loop",
                encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(waypoints),
                distanceMeters = 50_000.0,
                createdAtMs = 1_000L,
            )
        }
        val loopResult = assertNotNull(
            SmartFogLoopGenerator.generateLoop(
                riderOrigin = moscowPoint,
                activePackBBox = null,
                preset = LoopDistancePreset.LONG_50_KM,
                strategy = FogLoopStrategy.MAX_NEW_HEXES,
                bikeProfile = BikeValhallaProfile.ROAD,
                regionName = "Москва и Подмосковье",
                rideableSnapshot = RideableHexSnapshot.EMPTY,
                unlockedHexIds = emptySet(),
                routingEngine = fakeRouting,
                hexCenterResolver = { null },
                installedPackBBoxes = listOf(moscowBBox, moscowRegionBBox),
            ),
        )
        assertTrue(loopResult.candidate.waypoints.all { moscowRegionBBox.contains(it) })
        assertEquals(moscowPoint, loopResult.candidate.waypoints.first())
        assertEquals(moscowPoint, loopResult.candidate.waypoints.last())
    }
}
