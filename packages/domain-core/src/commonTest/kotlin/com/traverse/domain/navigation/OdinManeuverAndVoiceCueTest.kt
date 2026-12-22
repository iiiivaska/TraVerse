package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver as OdinRouteManeuver
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OdinManeuverAndVoiceCueTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offset(northMeters: Double, eastMeters: Double): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    @Test
    fun odinManeuverTypeMapsAllValhallaCodesAndHandlesUnknownSafely() {
        assertEquals(OdinManeuverType.START, OdinManeuverType.fromValhallaCode(1))
        assertEquals(OdinManeuverType.DESTINATION, OdinManeuverType.fromValhallaCode(4))
        assertEquals(OdinManeuverType.RIGHT, OdinManeuverType.fromValhallaCode(10))
        assertEquals(OdinManeuverType.LEFT, OdinManeuverType.fromValhallaCode(15))
        assertEquals(OdinManeuverType.ROUNDABOUT_ENTER, OdinManeuverType.fromValhallaCode(26))
        assertEquals(OdinManeuverType.ROUNDABOUT_EXIT, OdinManeuverType.fromValhallaCode(27))
        assertEquals(OdinManeuverType.NONE, OdinManeuverType.fromValhallaCode(999))
        assertEquals(OdinManeuverType.NONE, OdinManeuverType.fromValhallaCode(-5))
    }

    @Test
    fun extractsRealOdinManeuversWithStreetNamesRoundaboutAndThenManeuver() {
        val points = listOf(
            offset(0.0, 0.0),      // idx 0: 0 m
            offset(250.0, 0.0),    // idx 1: 250 m (Right onto Tverskaya)
            offset(250.0, 120.0),  // idx 2: 370 m (Left onto Petrovka — 120 m gap <= 180 m!)
            offset(550.0, 120.0),  // idx 3: 670 m (Roundabout enter, 2nd exit — 300 m gap > 180 m)
            offset(600.0, 140.0),  // idx 4: ~724 m (Roundabout exit onto Sadovoe)
            offset(900.0, 140.0),  // idx 5: ~1024 m (Destination)
        )
        val odinManeuvers = listOf(
            OdinRouteManeuver(
                type = OdinManeuverType.START,
                beginShapeIndex = 0,
                endShapeIndex = 1,
                lengthMeters = 250.0,
                timeSeconds = 50.0,
                streetName = "Моховая улица",
                coordinate = points[0],
            ),
            OdinRouteManeuver(
                type = OdinManeuverType.RIGHT,
                beginShapeIndex = 1,
                endShapeIndex = 2,
                lengthMeters = 120.0,
                timeSeconds = 24.0,
                streetName = "Тверскую улицу",
                verbalInstruction = "Поверните направо на Тверскую улицу",
                coordinate = points[1],
            ),
            OdinRouteManeuver(
                type = OdinManeuverType.LEFT,
                beginShapeIndex = 2,
                endShapeIndex = 3,
                lengthMeters = 300.0,
                timeSeconds = 60.0,
                streetName = "улицу Петровка",
                coordinate = points[2],
            ),
            OdinRouteManeuver(
                type = OdinManeuverType.ROUNDABOUT_ENTER,
                beginShapeIndex = 3,
                endShapeIndex = 4,
                roundaboutExitCount = 2,
                lengthMeters = 54.0,
                timeSeconds = 12.0,
                coordinate = points[3],
            ),
            OdinRouteManeuver(
                type = OdinManeuverType.ROUNDABOUT_EXIT,
                beginShapeIndex = 4,
                endShapeIndex = 5,
                lengthMeters = 300.0,
                timeSeconds = 60.0,
                streetName = "Садовое кольцо",
                coordinate = points[4],
            ),
            OdinRouteManeuver(
                type = OdinManeuverType.DESTINATION,
                beginShapeIndex = 5,
                endShapeIndex = 5,
                lengthMeters = 0.0,
                timeSeconds = 0.0,
                coordinate = points[5],
            ),
        )

        val route = Route(
            id = UuidV7.generate(1_765_000_000_000L, Random(11)),
            name = "Odin Route",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(points),
            distanceMeters = 1_024.0,
            createdAtMs = 1_765_000_000_000L,
            maneuvers = odinManeuvers,
        )

        val extracted = RouteManeuverExtractor.extract(route)
        // START skipped, ROUNDABOUT_EXIT merged into ROUNDABOUT_ENTER -> 4 actionable maneuvers
        assertEquals(4, extracted.size)
        assertEquals(RouteManeuverType.TURN_RIGHT, extracted[0].type)
        assertEquals("Тверскую улицу", extracted[0].streetName)
        assertEquals(RouteManeuverType.TURN_LEFT, extracted[1].type)
        assertEquals("улицу Петровка", extracted[1].streetName)
        assertEquals(OdinManeuverType.ROUNDABOUT_ENTER, extracted[2].odinType)
        assertEquals(2, extracted[2].roundaboutExitCount)
        assertEquals("Садовое кольцо", extracted[2].streetName)
        assertEquals(RouteManeuverType.ARRIVE_GOAL, extracted[3].type)

        // Progress at 100 m along route -> nextManeuver at 250 m (dist 150 m), thenManeuver at 370 m (gap 120 m <= 180 m)
        val progress = RouteManeuverExtractor.computeProgress(offset(100.0, 0.0), points, extracted)
        assertNotNull(progress)
        val next = progress.nextUpcomingManeuver
        val thenM = progress.thenManeuver
        assertNotNull(next)
        assertNotNull(thenM)
        assertEquals("Тверскую улицу", next.streetName)
        assertEquals(RouteManeuverType.TURN_LEFT, thenM.type)
        assertTrue(abs(thenM.distanceMeters - 120.0) < 3.0)

        // Lock screen privacy check: MUST strictly strip street name in RU and EN!
        val lockRu = next.lockScreenSafeLabel(VoiceLocale.RU)
        val lockEn = next.lockScreenSafeLabel(VoiceLocale.EN)
        assertTrue(lockRu.contains("Направо"), "got $lockRu")
        assertTrue(lockRu.contains("150 м"), "got $lockRu")
        assertFalse(lockRu.contains("Тверск"), "Lock screen label leaked street name: $lockRu")
        assertTrue(lockEn.contains("Turn right"), "got $lockEn")
        assertFalse(lockEn.contains("Тверск"), "Lock screen label leaked street name: $lockEn")

        // Roundabout lock screen label shows exit number without street name
        val progressBeforeRoundabout = RouteManeuverExtractor.computeProgress(offset(450.0, 120.0), points, extracted)
        assertNotNull(progressBeforeRoundabout)
        val rbUpcoming = progressBeforeRoundabout.nextUpcomingManeuver
        assertNotNull(rbUpcoming)
        assertEquals(2, rbUpcoming.roundaboutExitCount)
        assertNull(progressBeforeRoundabout.thenManeuver) // gap ~354 m > 180 m
        val rbLockRu = rbUpcoming.lockScreenSafeLabel(VoiceLocale.RU)
        assertTrue(rbLockRu.contains("2-й съезд"), "got $rbLockRu")
        assertFalse(rbLockRu.contains("Садовое"), "Lock screen label leaked street name: $rbLockRu")
    }

    @Test
    fun fallsBackToGeometryExtractionWhenRouteHasNoOdinManeuvers() {
        val points = listOf(
            offset(0.0, 0.0),
            offset(200.0, 0.0),
            offset(200.0, 200.0),
        )
        val gpxRoute = Route(
            id = UuidV7.generate(1_765_000_000_000L, Random(12)),
            name = "GPX Route",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(points),
            distanceMeters = 400.0,
            createdAtMs = 1_765_000_000_000L,
            maneuvers = emptyList(),
        )
        val maneuvers = RouteManeuverExtractor.extract(gpxRoute)
        assertEquals(listOf(RouteManeuverType.TURN_RIGHT, RouteManeuverType.ARRIVE_GOAL), maneuvers.map { it.type })
        assertNull(maneuvers.first().streetName)
    }

    @Test
    fun voiceEngineSpeaksStreetNamesRoundaboutsThenClauseAndRouteRecalculated() {
        val maneuvers = listOf(
            RouteManeuver(
                id = 0,
                type = RouteManeuverType.TURN_RIGHT,
                alongRouteMeters = 300.0,
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = 90.0,
                odinType = OdinManeuverType.RIGHT,
                streetName = "Тверскую улицу",
            ),
            RouteManeuver(
                id = 1,
                type = RouteManeuverType.TURN_LEFT,
                alongRouteMeters = 420.0, // 120 m after maneuver 0 -> triggers "Затем..."
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = -90.0,
                odinType = OdinManeuverType.LEFT,
            ),
            RouteManeuver(
                id = 2,
                type = RouteManeuverType.TURN_RIGHT,
                alongRouteMeters = 800.0,
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = 90.0,
                odinType = OdinManeuverType.ROUNDABOUT_ENTER,
                roundaboutExitCount = 2,
            ),
        )

        val ru = RideVoiceCueEngine(VoiceLocale.RU)
        val preRu = ru.evaluateTick(150.0, 5.0, maneuvers, newHexCount = 0, nowMs = 1_000L)
        assertEquals(
            "Через 150 метров поверните направо на Тверскую улицу. Затем поверните налево",
            preRu?.text,
        )

        val rbNowRu = ru.evaluateTick(780.0, 5.0, maneuvers, newHexCount = 0, nowMs = 20_000L)
        assertEquals("На кольце 2-й съезд", rbNowRu?.text)
        assertTrue(rbNowRu?.interruptCurrent == true)

        // Route recalculated resets maneuver trigger state while preserving hex milestones
        val milestone = ru.evaluateTick(810.0, 5.0, maneuvers, newHexCount = 12, nowMs = 30_000L)
        assertEquals("Открыто 10 новых гексов", milestone?.text)

        val recalcRu = ru.onRouteRecalculated(VoiceLocale.RU)
        assertEquals(RideVoiceUtterance("Маршрут перестроен", interruptCurrent = true), recalcRu)

        // Maneuver id 0 can now be announced again on the recalculated route!
        val reannounced = ru.evaluateTick(150.0, 5.0, maneuvers, newHexCount = 12, nowMs = 40_000L)
        assertNotNull(reannounced)
        assertTrue(reannounced.text.contains("Тверскую улицу"))

        // +10 hex milestone is NOT re-announced after reroute in the same ride
        assertNull(ru.evaluateTick(500.0, 5.0, maneuvers, newHexCount = 12, nowMs = 50_000L))

        val en = RideVoiceCueEngine(VoiceLocale.EN)
        val recalcEn = en.onRouteRecalculated(VoiceLocale.EN)
        assertEquals(RideVoiceUtterance("Route recalculated", interruptCurrent = true), recalcEn)
        val enPre = en.evaluateTick(150.0, 5.0, maneuvers, newHexCount = 0, nowMs = 60_000L)
        assertEquals(
            "In 150 meters, turn right onto Тверскую улицу, then turn left",
            enPre?.text,
        )
        val enRb = en.evaluateTick(780.0, 5.0, maneuvers, newHexCount = 0, nowMs = 70_000L)
        assertEquals("At the roundabout, take the 2nd exit", enRb?.text)
    }

    @Test
    fun nonDirectionalOdinManeuversNeverFabricateKeepRightWhileExplicitRightKeepMapsCleanly() {
        val points = List(10) { idx -> offset(idx * 100.0, 0.0) }
        val odinManeuvers = listOf(
            OdinRouteManeuver(OdinManeuverType.START, 0, 1, lengthMeters = 100.0, coordinate = points[0]),
            OdinRouteManeuver(OdinManeuverType.STEPS_ENTER, 1, 2, lengthMeters = 100.0, coordinate = points[1]),
            OdinRouteManeuver(OdinManeuverType.RAMP_STRAIGHT, 2, 3, lengthMeters = 100.0, coordinate = points[2]),
            OdinRouteManeuver(OdinManeuverType.MERGE, 3, 4, lengthMeters = 100.0, coordinate = points[3]),
            OdinRouteManeuver(OdinManeuverType.FERRY_ENTER, 4, 5, lengthMeters = 100.0, coordinate = points[4]),
            OdinRouteManeuver(OdinManeuverType.ELEVATOR_ENTER, 5, 6, lengthMeters = 100.0, coordinate = points[5]),
            OdinRouteManeuver(OdinManeuverType.SLIGHT_RIGHT, 6, 7, lengthMeters = 100.0, coordinate = points[6]),
            OdinRouteManeuver(OdinManeuverType.STAY_RIGHT, 7, 8, lengthMeters = 100.0, coordinate = points[7]),
            OdinRouteManeuver(OdinManeuverType.MERGE_RIGHT, 8, 9, lengthMeters = 100.0, coordinate = points[8]),
            OdinRouteManeuver(OdinManeuverType.DESTINATION, 9, 9, lengthMeters = 0.0, coordinate = points[9]),
        )

        val extracted = RouteManeuverExtractor.extractFromOdin(odinManeuvers, points)
        // Non-directional STEPS_ENTER, RAMP_STRAIGHT, MERGE, FERRY_ENTER, ELEVATOR_ENTER must all be skipped!
        assertEquals(
            listOf(
                OdinManeuverType.SLIGHT_RIGHT,
                OdinManeuverType.STAY_RIGHT,
                OdinManeuverType.MERGE_RIGHT,
                OdinManeuverType.DESTINATION,
            ),
            extracted.map { it.odinType },
        )
        assertEquals(
            listOf(
                RouteManeuverType.KEEP_RIGHT,
                RouteManeuverType.KEEP_RIGHT,
                RouteManeuverType.KEEP_RIGHT,
                RouteManeuverType.ARRIVE_GOAL,
            ),
            extracted.map { it.type },
        )

        // Route containing ONLY non-directional Odin steps + DESTINATION emits ONLY ARRIVE_GOAL (zero KEEP_RIGHT)
        val nonDirectionalOnly = listOf(
            OdinRouteManeuver(OdinManeuverType.START, 0, 1, lengthMeters = 100.0, coordinate = points[0]),
            OdinRouteManeuver(OdinManeuverType.STEPS_ENTER, 1, 2, lengthMeters = 100.0, coordinate = points[1]),
            OdinRouteManeuver(OdinManeuverType.RAMP_STRAIGHT, 2, 3, lengthMeters = 100.0, coordinate = points[2]),
            OdinRouteManeuver(OdinManeuverType.MERGE, 3, 4, lengthMeters = 100.0, coordinate = points[3]),
            OdinRouteManeuver(OdinManeuverType.FERRY_ENTER, 4, 5, lengthMeters = 100.0, coordinate = points[4]),
            OdinRouteManeuver(OdinManeuverType.ELEVATOR_ENTER, 5, 6, lengthMeters = 100.0, coordinate = points[5]),
            OdinRouteManeuver(OdinManeuverType.DESTINATION, 9, 9, lengthMeters = 0.0, coordinate = points[9]),
        )
        val onlyGoal = RouteManeuverExtractor.extractFromOdin(nonDirectionalOnly, points)
        assertEquals(listOf(RouteManeuverType.ARRIVE_GOAL), onlyGoal.map { it.type })
        assertFalse(onlyGoal.any { it.type == RouteManeuverType.KEEP_RIGHT })
    }
}
