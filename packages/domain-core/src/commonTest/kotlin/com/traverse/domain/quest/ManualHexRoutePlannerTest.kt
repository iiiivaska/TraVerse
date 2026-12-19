package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManualHexRoutePlannerTest {
    private val moscowBBox = RegionBBox(
        minLat = 55.65,
        maxLat = 55.85,
        minLon = 37.45,
        maxLon = 37.78,
    )

    private fun hexId(index: Int): HexId = HexId(0x8a11aa688007fffL + index.toLong())

    private fun coordFor(index: Int): GeoCoordinate =
        GeoCoordinate(latDeg = 55.70 + index * 0.015, lonDeg = 37.55 + index * 0.015)

    @Test
    fun toggleHexAtCoordinateSelectsUpToFiveUndoAndEnforcesLimit() {
        val unlocked = setOf(hexId(2))
        val points = (1..6).map(::coordFor)
        val cellMap = points.mapIndexed { idx, coord -> coord to hexId(idx + 1) }.toMap()
        val centerMap = (1..6).associate { idx -> hexId(idx) to coordFor(idx) }

        var selected: List<SelectedRouteHex> = emptyList()
        for (i in 0 until 5) {
            val outcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
                tap = points[i],
                current = selected,
                unlockedHexIds = unlocked,
                activePackBBox = moscowBBox,
                cellResolver = { cellMap[it] },
                centerResolver = { centerMap[it] },
            )
            val updated = assertIs<HexTapOutcome.Updated>(outcome)
            selected = updated.selected
            assertEquals(i + 1, selected.size)
        }

        assertTrue(selected[0].isUnexplored)
        assertFalse(selected[1].isUnexplored)
        assertTrue(selected[2].isUnexplored)

        // 6th distinct hex must hit deterministic limit without mutating or throwing
        val sixthOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = points[5],
            current = selected,
            unlockedHexIds = unlocked,
            activePackBBox = moscowBBox,
            cellResolver = { cellMap[it] },
            centerResolver = { centerMap[it] },
        )
        val limit = assertIs<HexTapOutcome.LimitReached>(sixthOutcome)
        assertEquals(ManualHexRoutePlanner.MAX_SELECTED_HEXES, limit.maxHexes)

        // Re-tapping an already-selected hex even at 5/5 must perform 1-tap undo
        val undoOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = points[2],
            current = selected,
            unlockedHexIds = unlocked,
            activePackBBox = moscowBBox,
            cellResolver = { cellMap[it] },
            centerResolver = { centerMap[it] },
        )
        val afterUndo = assertIs<HexTapOutcome.Updated>(undoOutcome)
        assertEquals(4, afterUndo.selected.size)
        assertTrue(afterUndo.selected.none { it.hexId == hexId(3) })
    }

    @Test
    fun toggleHexAtCoordinateRejectsOutsideRegionPackAndUnresolvableCoordinate() {
        val outsideTap = GeoCoordinate(latDeg = 59.9343, lonDeg = 30.3351)
        val outsideOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = outsideTap,
            current = emptyList(),
            unlockedHexIds = emptySet(),
            activePackBBox = moscowBBox,
            cellResolver = { hexId(10) },
            centerResolver = { outsideTap },
        )
        assertIs<HexTapOutcome.OutsideRegionPack>(outsideOutcome)

        val insideTap = GeoCoordinate(latDeg = 55.75, lonDeg = 37.61)
        val outsideCenterOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = insideTap,
            current = emptyList(),
            unlockedHexIds = emptySet(),
            activePackBBox = moscowBBox,
            cellResolver = { hexId(11) },
            centerResolver = { outsideTap },
        )
        assertIs<HexTapOutcome.OutsideRegionPack>(outsideCenterOutcome)

        val nullCellOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = insideTap,
            current = emptyList(),
            unlockedHexIds = emptySet(),
            activePackBBox = moscowBBox,
            cellResolver = { null },
            centerResolver = { insideTap },
        )
        assertIs<HexTapOutcome.UnresolvableCoordinate>(nullCellOutcome)

        val nullCenterOutcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
            tap = insideTap,
            current = emptyList(),
            unlockedHexIds = emptySet(),
            activePackBBox = moscowBBox,
            cellResolver = { hexId(12) },
            centerResolver = { null },
        )
        assertIs<HexTapOutcome.UnresolvableCoordinate>(nullCenterOutcome)
    }

    @Test
    fun buildValhallaWaypointsSupportsSingleHexWithGpsAndPackCenterFallback() {
        val hex1 = SelectedRouteHex(hexId(1), GeoCoordinate(55.78, 37.65), isUnexplored = true)
        val inPackGps = GeoCoordinate(55.73, 37.60)
        val outOfPackGps = GeoCoordinate(37.7749, -122.4194)

        val withGps = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = listOf(hex1),
            riderOrigin = inPackGps,
            activePackBBox = moscowBBox,
            returnToOrigin = false,
        )
        assertEquals(listOf(inPackGps, hex1.center), withGps)

        val withGpsLoop = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = listOf(hex1),
            riderOrigin = inPackGps,
            activePackBBox = moscowBBox,
            returnToOrigin = true,
        )
        assertEquals(listOf(inPackGps, hex1.center, inPackGps), withGpsLoop)

        val noGpsFallback = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = listOf(hex1),
            riderOrigin = null,
            activePackBBox = moscowBBox,
            returnToOrigin = false,
        )
        assertEquals(listOf(moscowBBox.center, hex1.center), noGpsFallback)

        val outOfPackFallback = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = listOf(hex1),
            riderOrigin = outOfPackGps,
            activePackBBox = moscowBBox,
            returnToOrigin = true,
        )
        assertEquals(listOf(moscowBBox.center, hex1.center, moscowBBox.center), outOfPackFallback)
    }

    @Test
    fun buildValhallaWaypointsUsesFirstHexAsOriginForMultiHexWithoutGpsAndSupportsLoop() {
        val hexes = (1..3).map { i -> SelectedRouteHex(hexId(i), coordFor(i), isUnexplored = true) }

        val openRoute = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = hexes,
            riderOrigin = null,
            activePackBBox = moscowBBox,
            returnToOrigin = false,
        )
        assertEquals(listOf(hexes[0].center, hexes[1].center, hexes[2].center), openRoute)

        val loopRoute = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = hexes,
            riderOrigin = null,
            activePackBBox = moscowBBox,
            returnToOrigin = true,
        )
        assertEquals(
            listOf(hexes[0].center, hexes[1].center, hexes[2].center, hexes[0].center),
            loopRoute,
        )

        val inPackOrigin = GeoCoordinate(55.68, 37.50)
        val gpsLoopRoute = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = hexes,
            riderOrigin = inPackOrigin,
            activePackBBox = moscowBBox,
            returnToOrigin = true,
        )
        assertEquals(
            listOf(inPackOrigin, hexes[0].center, hexes[1].center, hexes[2].center, inPackOrigin),
            gpsLoopRoute,
        )
    }

    @Test
    fun buildValhallaWaypointsDeduplicatesConsecutivePointsUnderFiveMeters() {
        val origin = GeoCoordinate(55.750000, 37.610000)
        // ~2.2 m north of origin (< 5 m threshold)
        val nearOrigin = GeoCoordinate(55.750020, 37.610000)
        val farPoint = GeoCoordinate(55.765000, 37.625000)

        val selected = listOf(
            SelectedRouteHex(hexId(1), nearOrigin, isUnexplored = true),
            SelectedRouteHex(hexId(2), farPoint, isUnexplored = true),
        )
        assertTrue(ManualHexRoutePlanner.haversineMeters(origin, nearOrigin) < 5.0)

        val waypoints = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = selected,
            riderOrigin = origin,
            activePackBBox = moscowBBox,
            returnToOrigin = false,
        )
        assertEquals(listOf(origin, farPoint), waypoints)

        // Single hex identical to pack center deduplicates to 1 point and does not append bogus loop
        val centerHex = SelectedRouteHex(hexId(3), moscowBBox.center, isUnexplored = true)
        val singleDedup = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = listOf(centerHex),
            riderOrigin = null,
            activePackBBox = moscowBBox,
            returnToOrigin = true,
        )
        assertEquals(listOf(moscowBBox.center), singleDedup)

        assertTrue(
            ManualHexRoutePlanner.buildValhallaWaypoints(
                selected = emptyList(),
                riderOrigin = origin,
                activePackBBox = moscowBBox,
                returnToOrigin = true,
            ).isEmpty(),
        )
    }

    @Test
    fun computeMetricsDelegatesToQuestRouteMetricsCalculatorWithProfileAndDem() {
        // Canonical Google polyline5: (38.5, -120.2), (40.7, -120.95), (43.252, -126.453)
        val route = Route(
            id = UuidV7.generate(1_765_094_400_000L),
            name = "Manual Route",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
            polylinePrecision = 5,
            distanceMeters = 520_000.0,
            createdAtMs = 1_765_094_400_000L,
        )
        val selected = listOf(
            SelectedRouteHex(hexId(1), GeoCoordinate(38.5, -120.2), isUnexplored = true),
            SelectedRouteHex(hexId(2), GeoCoordinate(40.7, -120.95), isUnexplored = true),
        )
        val metrics = ManualHexRoutePlanner.computeMetrics(
            route = route,
            selectedHexes = selected,
            alreadyUnlockedHexIds = setOf(hexId(1)),
            cellResolver = { coord ->
                val bucket = ((coord.latDeg - 38.0) * 10.0).toInt().coerceAtLeast(0)
                hexId(bucket + 1)
            },
            elevationResolver = { lat, _ -> 100.0 + (lat - 38.0) * 20.0 },
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            regionName = "Москва",
            returnToOrigin = true,
        )

        assertTrue(metrics.distanceMeters > 0.0)
        assertTrue(metrics.newHexCount > 0)
        assertTrue(metrics.hasDemData)
        assertTrue(metrics.elevationGainMeters > 0.0)
        assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, metrics.profile)
        assertEquals("Петля · 2 гекса · Москва", metrics.questTitle)
    }
}
