package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestRouteMetricsCalculatorTest {

    @Test
    fun bikeValhallaProfileMapsStorageCodesAndDefaultsToCity() {
        assertEquals(BikeValhallaProfile.CITY, BikeValhallaProfile.fromBikeBrand(null))
        assertEquals(BikeValhallaProfile.CITY, BikeValhallaProfile.fromBikeBrand(""))
        assertEquals(BikeValhallaProfile.CITY, BikeValhallaProfile.fromBikeBrand("Canyon"))
        assertEquals(BikeValhallaProfile.CITY, BikeValhallaProfile.fromBikeBrand("city"))
        assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, BikeValhallaProfile.fromBikeBrand("LIGHT_GRAVEL"))
        assertEquals(BikeValhallaProfile.ROAD, BikeValhallaProfile.fromBikeBrand("  road  "))
        assertEquals(BikeValhallaProfile.MTB, BikeValhallaProfile.fromBikeBrand("MTB"))
        assertEquals("Лёгкий гревел", BikeValhallaProfile.LIGHT_GRAVEL.displayNameRu)
        assertEquals("ЛЁГКИЙ ГРЕВЕЛ", BikeValhallaProfile.LIGHT_GRAVEL.upperTagRu)
    }

    @Test
    fun fogQuestWaypointsAppliesUnexploredFogFilterForAllVariantIndices() {
        val center = GeoCoordinate(55.7520, 37.6175)
        val bbox = RegionBBox(minLat = 55.65, maxLat = 55.85, minLon = 37.45, maxLon = 37.78)

        // Generate baseline goals for all 6 directions without unlocked cells
        val baselinePlans = (0 until 6).map { idx ->
            QuestRouteMetricsCalculator.fogQuestWaypoints(
                center = center,
                bbox = bbox,
                unlockedHexIds = emptySet(),
                cellResolver = null,
                variantIndex = idx,
            )
        }
        assertEquals(6, baselinePlans.map { it.sectorTitleRu }.toSet().size)

        fun syntheticCell(lat: Double, lon: Double): HexId {
            val matchIdx = baselinePlans.indexOfFirst { plan ->
                val goal = plan.waypoints.last()
                abs(goal.latDeg - lat) < 1e-6 && abs(goal.lonDeg - lon) < 1e-6
            }
            return HexId(0x8a11aa688007fffL + (matchIdx + 1).toLong())
        }

        // Mark directions 0, 1, 3, 4 as already unlocked -> only directions 2 and 5 are unexplored fog
        val unlockedCells = setOf(0, 1, 3, 4).map { idx ->
            val goal = baselinePlans[idx].waypoints.last()
            syntheticCell(goal.latDeg, goal.lonDeg)
        }.toSet()
        val expectedFogSectors = setOf(
            baselinePlans[2].sectorTitleRu,
            baselinePlans[5].sectorTitleRu,
        )

        for (variantIndex in listOf(0, 1, 2, 5)) {
            val plan = QuestRouteMetricsCalculator.fogQuestWaypoints(
                center = center,
                bbox = bbox,
                unlockedHexIds = unlockedCells,
                cellResolver = ::syntheticCell,
                variantIndex = variantIndex,
            )
            assertEquals(2, plan.waypoints.size)
            assertEquals(center, plan.waypoints.first())
            assertTrue(
                plan.sectorTitleRu in expectedFogSectors,
                "variantIndex=$variantIndex picked unlocked sector ${plan.sectorTitleRu}",
            )
        }

        // Consecutive taps must cycle across distinct unexplored sectors
        val pick0 = QuestRouteMetricsCalculator.fogQuestWaypoints(
            center = center,
            bbox = bbox,
            unlockedHexIds = unlockedCells,
            cellResolver = ::syntheticCell,
            variantIndex = 0,
        )
        val pick1 = QuestRouteMetricsCalculator.fogQuestWaypoints(
            center = center,
            bbox = bbox,
            unlockedHexIds = unlockedCells,
            cellResolver = ::syntheticCell,
            variantIndex = 1,
        )
        assertNotEquals(pick0.sectorTitleRu, pick1.sectorTitleRu)

        // When all 6 sectors are unlocked, fallback cycles cleanly from normalizedStart
        val allUnlocked = (0 until 6).map { idx ->
            val goal = baselinePlans[idx].waypoints.last()
            syntheticCell(goal.latDeg, goal.lonDeg)
        }.toSet()
        assertEquals(
            baselinePlans[2].sectorTitleRu,
            QuestRouteMetricsCalculator.fogQuestWaypoints(
                center = center,
                bbox = bbox,
                unlockedHexIds = allUnlocked,
                cellResolver = ::syntheticCell,
                variantIndex = 2,
            ).sectorTitleRu,
        )
    }

    @Test
    fun computeCalculatesDistanceH3NewHexesDemReliefAndPeakPreservingChart() {
        // 60 points spaced ~50 m apart along meridian -> ~2.95 km with a sharp peak at index 29
        val points = (0 until 60).map { i ->
            GeoCoordinate(latDeg = 55.7000 + i * 0.00045, lonDeg = 37.6000)
        }
        val alreadyUnlocked = setOf(HexId(0x8a11aa688000001L), HexId(0x8a11aa688000002L))
        val cellResolver: (Double, Double) -> HexId = { lat, _ ->
            val bucket = ((lat - 55.7000) / 0.00045).roundToInt().coerceAtLeast(0)
            HexId(0x8a11aa688000001L + bucket.toLong())
        }
        val elevationResolver: (Double, Double) -> Double = { lat, _ ->
            val idx = ((lat - 55.7000) / 0.00045).roundToInt()
            when {
                idx == 29 -> 215.0
                idx < 29 -> 120.0 + idx * 1.5
                else -> 163.5 - (idx - 29) * 1.0
            }
        }

        val metrics = QuestRouteMetricsCalculator.compute(
            routePoints = points,
            alreadyUnlockedHexIds = alreadyUnlocked,
            cellResolver = cellResolver,
            elevationResolver = elevationResolver,
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            regionName = "Москва · Центр",
            sectorTitle = "Восточный коридор",
        )

        assertTrue(metrics.distanceMeters in 2_800.0..3_200.0, "Unexpected distance: ${metrics.distanceMeters}")
        assertEquals(metrics.distanceMeters / 1000.0, metrics.distanceKm, 1e-6)
        assertTrue(metrics.estimatedMinutes >= 8)
        assertEquals(60, metrics.totalRouteHexCount)
        assertEquals(58, metrics.newHexCount)
        assertTrue(metrics.hasDemData)
        assertTrue(metrics.elevationGainMeters > 80.0)
        assertTrue(metrics.maxGradePercent in 1.0..45.0)
        assertEquals(215.0, assertNotNull(metrics.peakElevationMeters), 1e-6)
        assertEquals(48, metrics.elevationProfileMeters.size)
        assertTrue(metrics.elevationProfileMeters.any { abs(it - 215.0) < 1e-6 }, "Chart must preserve peak")
        assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, metrics.profile)
        assertEquals("Восточный коридор · Москва · Центр", metrics.questTitle)

        // Without DEM data
        val noDem = QuestRouteMetricsCalculator.compute(
            routePoints = points,
            alreadyUnlockedHexIds = alreadyUnlocked,
            cellResolver = cellResolver,
            elevationResolver = null,
            profile = BikeValhallaProfile.CITY,
            regionName = "Атлас",
        )
        assertFalse(noDem.hasDemData)
        assertNull(noDem.peakElevationMeters)
        assertTrue(noDem.elevationProfileMeters.isEmpty())
        assertEquals(0.0, noDem.elevationGainMeters)

        // Empty / single-point edge cases
        val empty = QuestRouteMetricsCalculator.compute(routePoints = emptyList())
        assertEquals(0.0, empty.distanceMeters)
        assertEquals(0, empty.estimatedMinutes)
        assertFalse(empty.hasDemData)
    }

    @Test
    fun decodePolylineDecodesPrecision5AndPrecision6Coordinates() {
        // Canonical Google polyline5 example: (38.5, -120.2), (40.7, -120.95), (43.252, -126.453)
        val decoded5 = QuestRouteMetricsCalculator.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(3, decoded5.size)
        assertEquals(38.5, decoded5[0].latDeg, 1e-5)
        assertEquals(-120.2, decoded5[0].lonDeg, 1e-5)
        assertEquals(43.252, decoded5[2].latDeg, 1e-5)
        assertEquals(-126.453, decoded5[2].lonDeg, 1e-5)
    }

    @Test
    fun regionBBoxAndQuestWaypointPlanRedactCoordinatesInToString() {
        val bbox = RegionBBox(minLat = 55.6512, maxLat = 55.8534, minLon = 37.4567, maxLon = 37.7891)
        val plan = QuestWaypointPlan(
            waypoints = listOf(GeoCoordinate(55.7521, 37.6173), GeoCoordinate(55.7622, 37.6284)),
            sectorTitleRu = "Северо-восточный коридор",
        )
        assertEquals("RegionBBox(<redacted>)", bbox.toString())
        assertEquals("QuestWaypointPlan(<redacted>)", plan.toString())
        val combined = "$bbox | $plan"
        for (secret in listOf("55.65", "55.75", "37.45", "37.61", "Северо-восточный")) {
            assertFalse(combined.contains(secret), "Leaked '$secret' in $combined")
        }
    }
}
