package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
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

class RideVoiceCueEngineTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    /** Offset helper in local tangent meters (northMeters, eastMeters) around Moscow test anchor. */
    private fun offsetCoord(northMeters: Double, eastMeters: Double): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    /** Encodes GeoCoordinate list as a Valhalla precision-6 polyline for end-to-end Route tests. */
    private fun encodePolyline6(points: List<GeoCoordinate>): String {
        val out = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (pt in points) {
            val lat = kotlin.math.round(pt.latDeg * 1_000_000.0).toLong()
            val lon = kotlin.math.round(pt.lonDeg * 1_000_000.0).toLong()
            appendSigned(out, lat - prevLat)
            appendSigned(out, lon - prevLon)
            prevLat = lat
            prevLon = lon
        }
        return out.toString()
    }

    private fun appendSigned(sb: StringBuilder, delta: Long) {
        var v = if (delta < 0L) (delta shl 1).inv() else (delta shl 1)
        while (v >= 0x20L) {
            sb.append((((0x20L or (v and 0x1FL)) + 63L).toInt()).toChar())
            v = v ushr 5
        }
        sb.append(((v + 63L).toInt()).toChar())
    }

    @Test
    fun extractsRightLeftKeepUTurnAndArriveManeuversFromRoutePolyline() {
        val points = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(200.0, 0.0),      // North 200 m -> 90 deg right (East)
            offsetCoord(200.0, 200.0),    // East 200 m -> 90 deg left (North)
            offsetCoord(400.0, 200.0),    // North 200 m -> ~40 deg keep right (NE)
            offsetCoord(553.2, 328.6),    // ~200 m at 40 deg -> ~160 deg U-turn back SW
            offsetCoord(390.0, 240.0),
        )
        val route = Route(
            id = UuidV7.generate(1_765_000_000_000L, Random(7)),
            name = "Test Loop",
            encodedPolyline = encodePolyline6(points),
            polylinePrecision = 6,
            distanceMeters = 1_000.0,
            createdAtMs = 1_765_000_000_000L,
        )

        val maneuvers = RouteManeuverExtractor.extract(route)
        assertEquals(
            listOf(
                RouteManeuverType.TURN_RIGHT,
                RouteManeuverType.TURN_LEFT,
                RouteManeuverType.KEEP_RIGHT,
                RouteManeuverType.U_TURN,
                RouteManeuverType.ARRIVE_GOAL,
            ),
            maneuvers.map { it.type },
        )
        assertTrue(abs(maneuvers[0].alongRouteMeters - 200.0) < 3.0)
        assertTrue(abs(maneuvers[1].alongRouteMeters - 400.0) < 3.0)
        // ADR-006 §5.2 redaction invariant on GPS-bearing model
        assertEquals("RouteManeuver(<redacted>)", maneuvers.first().toString())
        assertFalse(maneuvers.first().toString().contains("55.75"))
    }

    @Test
    fun mergesConsecutiveCurveVerticesWithin40MetersWithoutDuplicateTurnCues() {
        // Rounded 90-degree right corner made of 3 closely spaced vertices (15 m apart)
        val points = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(100.0, 0.0),
            offsetCoord(114.0, 5.0),
            offsetCoord(124.0, 16.0),
            offsetCoord(129.0, 30.0),
            offsetCoord(129.0, 180.0),
        )
        val maneuvers = RouteManeuverExtractor.extractFromPoints(points)
        val nonGoal = maneuvers.filter { it.type != RouteManeuverType.ARRIVE_GOAL }
        assertEquals(1, nonGoal.size, "Curve vertices within 40 m must merge into a single turn maneuver")
        assertEquals(RouteManeuverType.TURN_RIGHT, nonGoal.first().type)
        assertEquals(RouteManeuverType.ARRIVE_GOAL, maneuvers.last().type)
    }

    @Test
    fun handlesDegenerateAndShortStraightRoutesSafely() {
        assertTrue(RouteManeuverExtractor.extractFromPoints(emptyList()).isEmpty())
        assertTrue(RouteManeuverExtractor.extractFromPoints(listOf(offsetCoord(0.0, 0.0))).isEmpty())
        assertTrue(
            RouteManeuverExtractor.extractFromPoints(
                listOf(offsetCoord(0.0, 0.0), offsetCoord(0.0, 0.0)),
            ).isEmpty(),
        )

        val shortStraight = listOf(offsetCoord(0.0, 0.0), offsetCoord(80.0, 0.0))
        val maneuvers = RouteManeuverExtractor.extractFromPoints(shortStraight)
        assertEquals(1, maneuvers.size)
        assertEquals(RouteManeuverType.ARRIVE_GOAL, maneuvers.first().type)
        assertTrue(abs(maneuvers.first().alongRouteMeters - 80.0) < 2.0)

        // Gentle 20-deg bend (< 32 deg threshold) emits no spurious turn maneuver
        val gentleBend = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(100.0, 0.0),
            offsetCoord(194.0, 34.2),
        )
        assertEquals(
            listOf(RouteManeuverType.ARRIVE_GOAL),
            RouteManeuverExtractor.extractFromPoints(gentleBend).map { it.type },
        )

        // 40-deg bear left emits KEEP_LEFT
        val keepLeftRoute = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(100.0, 0.0),
            offsetCoord(176.6, -64.3),
        )
        assertEquals(
            listOf(RouteManeuverType.KEEP_LEFT, RouteManeuverType.ARRIVE_GOAL),
            RouteManeuverExtractor.extractFromPoints(keepLeftRoute).map { it.type },
        )
    }

    @Test
    fun computesAccurateAlongRouteAndCrossTrackProgressOnLongSegments() {
        val routePoints = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(300.0, 0.0),
            offsetCoord(300.0, 300.0),
        )
        val maneuvers = RouteManeuverExtractor.extractFromPoints(routePoints)

        // Rider is 150 m north and 20 m east of the first 300 m straight leg
        val riderLoc = offsetCoord(150.0, 20.0)
        val progress = RouteManeuverExtractor.computeProgress(riderLoc, routePoints, maneuvers)
        assertNotNull(progress)
        assertTrue(abs(progress.alongRouteMeters - 150.0) < 2.0, "got ${progress.alongRouteMeters}")
        assertTrue(abs(progress.crossTrackMeters - 20.0) < 2.0, "got ${progress.crossTrackMeters}")
        assertTrue(abs(progress.remainingRouteMeters - 450.0) < 3.0)
        assertEquals(RouteManeuverType.TURN_RIGHT, progress.nextManeuver?.type)
        assertTrue(abs((progress.distanceToNextManeuverMeters ?: 0.0) - 150.0) < 2.0)

        assertNull(RouteManeuverExtractor.computeProgress(Double.NaN, baseLon, routePoints, maneuvers))
        assertNull(RouteManeuverExtractor.computeProgress(riderLoc, emptyList(), maneuvers))
    }

    @Test
    fun closedLoopDoesNotSnapToFinishAtStartAndAnnouncesArriveGoalOnlyAfterCompletingLoop() {
        val loopPoints = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(200.0, 0.0),
            offsetCoord(200.0, 200.0),
            offsetCoord(0.0, 200.0),
            offsetCoord(0.0, 0.0),
        )
        val maneuvers = RouteManeuverExtractor.extractFromPoints(loopPoints)
        assertEquals(RouteManeuverType.ARRIVE_GOAL, maneuvers.last().type)

        // Start GPS jitter (-1 m north, +2 m east) is closer to closing leg [P3->P4] (1 m) than [P0->P1] (2.24 m),
        // yet closed-loop start preference must anchor near 0 m, NOT ~798 m.
        val jitteredStart = offsetCoord(-1.0, 2.0)
        val startProgress = RouteManeuverExtractor.computeProgress(
            location = jitteredStart,
            routePoints = loopPoints,
            maneuvers = maneuvers,
            previousAlongRouteMeters = null,
        )
        assertNotNull(startProgress)
        assertTrue(startProgress.alongRouteMeters < 10.0, "Expected start near 0 m, got ${startProgress.alongRouteMeters}")
        assertEquals(RouteManeuverType.TURN_RIGHT, startProgress.nextManeuver?.type)

        val engine = RideVoiceCueEngine(VoiceLocale.RU)
        // Normal start tick must not announce ARRIVE_GOAL
        assertNull(
            engine.evaluateTick(
                alongRouteMeters = startProgress.alongRouteMeters,
                crossTrackMeters = startProgress.crossTrackMeters,
                maneuvers = maneuvers,
                newHexCount = 0,
                nowMs = 1_000L,
            ),
        )
        // Even a raw glitch tick jumping straight to ~798 m before leaving start zone must not fire ARRIVE_GOAL
        assertNull(
            engine.evaluateTick(
                alongRouteMeters = 798.0,
                crossTrackMeters = 1.0,
                maneuvers = maneuvers,
                newHexCount = 0,
                nowMs = 2_000L,
            ),
        )

        // Ride around the full loop tracking previousAlongRouteMeters continuously
        var prevAlong = startProgress.alongRouteMeters
        val waypoints = listOf(
            offsetCoord(100.0, 0.0),
            offsetCoord(200.0, 100.0),
            offsetCoord(100.0, 200.0),
            offsetCoord(0.0, 100.0),
        )
        var tMs = 10_000L
        for (wp in waypoints) {
            val step = RouteManeuverExtractor.computeProgress(wp, loopPoints, maneuvers, prevAlong)
            assertNotNull(step)
            assertTrue(step.alongRouteMeters > prevAlong, "Progress must advance continuously along loop")
            prevAlong = step.alongRouteMeters
            engine.evaluateTick(step.alongRouteMeters, step.crossTrackMeters, maneuvers, 0, tMs)
            tMs += 10_000L
        }

        // Approaching finish on closing leg (~20 m before P4) -> ARRIVE_GOAL fires cleanly!
        val nearFinish = RouteManeuverExtractor.computeProgress(
            location = offsetCoord(0.0, 20.0),
            routePoints = loopPoints,
            maneuvers = maneuvers,
            previousAlongRouteMeters = prevAlong,
        )
        assertNotNull(nearFinish)
        assertTrue(nearFinish.alongRouteMeters > 765.0, "Expected near finish ~780 m, got ${nearFinish.alongRouteMeters}")
        val arrivalCue = engine.evaluateTick(
            alongRouteMeters = nearFinish.alongRouteMeters,
            crossTrackMeters = nearFinish.crossTrackMeters,
            maneuvers = maneuvers,
            newHexCount = 0,
            nowMs = tMs,
        )
        assertEquals(RideVoiceUtterance("Вы прибыли к финишу маршрута", interruptCurrent = true), arrivalCue)
    }

    @Test
    fun figureEightSelfIntersectingRouteKeepsProgressOnCurrentLapWhenUsingPreviousAlongRouteMeters() {
        // Self-intersecting figure-8 crossing (0, 0) at ~150 m (heading north) and again at ~600 m (heading west)
        val figureEight = listOf(
            offsetCoord(-150.0, 0.0),
            offsetCoord(150.0, 0.0),   // crosses (0, 0) at 150 m
            offsetCoord(150.0, 150.0), // 450 m
            offsetCoord(0.0, 150.0),   // 600 m
            offsetCoord(0.0, -150.0),  // crosses (0, 0) at 750 m
            offsetCoord(-150.0, -150.0),
            offsetCoord(-150.0, 0.0),
        )
        val maneuvers = RouteManeuverExtractor.extractFromPoints(figureEight)

        // Point (0 m north, +2 m east) sits directly on the 2nd crossing leg (crossTrack = 0 m) and 2 m off leg 1.
        val jitteredCrossing = offsetCoord(0.0, 2.0)

        // When previousAlongRouteMeters is on lap 1 (~140 m), must stay on lap 1 (~150 m), NOT jump to ~748 m!
        val lap1Progress = RouteManeuverExtractor.computeProgress(
            location = jitteredCrossing,
            routePoints = figureEight,
            maneuvers = maneuvers,
            previousAlongRouteMeters = 140.0,
        )
        assertNotNull(lap1Progress)
        assertTrue(
            abs(lap1Progress.alongRouteMeters - 150.0) < 5.0,
            "Expected lap 1 progress near 150 m, got ${lap1Progress.alongRouteMeters}",
        )
        assertTrue(lap1Progress.crossTrackMeters < 3.0)

        // When previousAlongRouteMeters is on lap 2 (~740 m), stays on lap 2 (~748 m).
        val lap2Progress = RouteManeuverExtractor.computeProgress(
            location = jitteredCrossing,
            routePoints = figureEight,
            maneuvers = maneuvers,
            previousAlongRouteMeters = 740.0,
        )
        assertNotNull(lap2Progress)
        assertTrue(
            abs(lap2Progress.alongRouteMeters - 748.0) < 5.0,
            "Expected lap 2 progress near 748 m, got ${lap2Progress.alongRouteMeters}",
        )

        // If rider genuinely cuts across to a far-away segment (> 60 m off local window), global fallback catches up.
        val jumpedToTopCorner = RouteManeuverExtractor.computeProgress(
            location = offsetCoord(150.0, 150.0),
            routePoints = figureEight,
            maneuvers = maneuvers,
            previousAlongRouteMeters = 10.0,
        )
        assertNotNull(jumpedToTopCorner)
        assertTrue(abs(jumpedToTopCorner.alongRouteMeters - 450.0) < 5.0)
    }

    @Test
    fun emitsDeduplicatedPreTurnAndTurnNowCuesInRuAndEnAndRespectsCrossTrackLimit() {
        val maneuvers = listOf(
            RouteManeuver(
                id = 0,
                type = RouteManeuverType.TURN_LEFT,
                alongRouteMeters = 300.0,
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = -90.0,
            ),
            RouteManeuver(
                id = 1,
                type = RouteManeuverType.ARRIVE_GOAL,
                alongRouteMeters = 600.0,
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = 0.0,
            ),
        )
        val ruEngine = RideVoiceCueEngine(VoiceLocale.RU)

        // Too far (200 m before turn) -> null
        assertNull(ruEngine.evaluateTick(100.0, 5.0, maneuvers, 0, 1_000L))

        // Inside 90..165 m window, but off-route (crossTrack > 60 m) -> suppressed
        assertNull(ruEngine.evaluateTick(150.0, 75.0, maneuvers, 0, 2_000L))

        // Back on route at 150 m before turn -> fires pre-turn once
        val preTurn = ruEngine.evaluateTick(150.0, 12.0, maneuvers, 0, 3_000L)
        assertEquals(RideVoiceUtterance("Через 150 метров поверните налево", interruptCurrent = false), preTurn)

        // Second tick still in pre-turn window -> deduplicated
        assertNull(ruEngine.evaluateTick(180.0, 10.0, maneuvers, 0, 4_000L))

        // Turn-now at 30 m -> fires once with interruptCurrent = true
        val turnNow = ruEngine.evaluateTick(270.0, 8.0, maneuvers, 0, 5_000L)
        assertEquals(RideVoiceUtterance("Поверните налево", interruptCurrent = true), turnNow)

        // Subsequent tick at 10 m -> deduplicated
        assertNull(ruEngine.evaluateTick(290.0, 4.0, maneuvers, 0, 6_000L))

        // Arrival goal at <= 35 m
        val arrive = ruEngine.evaluateTick(575.0, 5.0, maneuvers, 0, 20_000L)
        assertEquals(RideVoiceUtterance("Вы прибыли к финишу маршрута", interruptCurrent = true), arrive)

        // EN locale parity + reset() allows re-announcing on a new ride
        ruEngine.locale = VoiceLocale.EN
        ruEngine.reset()
        val enPre = ruEngine.evaluateTick(155.0, 5.0, maneuvers, 0, 25_000L)
        assertEquals(RideVoiceUtterance("In 150 meters, turn left", interruptCurrent = false), enPre)
        val enNow = ruEngine.evaluateTick(275.0, 5.0, maneuvers, 0, 30_000L)
        assertEquals(RideVoiceUtterance("Turn left now", interruptCurrent = true), enNow)
    }

    @Test
    fun defersHexMilestoneDuring6SecondTurnCooldownThenFiresOnceCooldownExpires() {
        val maneuvers = listOf(
            RouteManeuver(
                id = 0,
                type = RouteManeuverType.TURN_RIGHT,
                alongRouteMeters = 200.0,
                lat = baseLat,
                lon = baseLon,
                turnAngleDeg = 90.0,
            ),
        )
        val engine = RideVoiceCueEngine(VoiceLocale.RU)

        // Turn cue fires at t = 10_000 ms
        val turnCue = engine.evaluateTick(170.0, 5.0, maneuvers, newHexCount = 9, nowMs = 10_000L)
        assertNotNull(turnCue)
        assertTrue(turnCue.interruptCurrent)

        // +10 hex milestone reached at t = 12_000 ms (2 s after turn cue) -> deferred!
        assertNull(engine.evaluateTick(220.0, 5.0, maneuvers, newHexCount = 10, nowMs = 12_000L))

        // Still inside 6_000 ms window at t = 15_999 ms -> still deferred!
        assertNull(engine.evaluateTick(260.0, 5.0, maneuvers, newHexCount = 11, nowMs = 15_999L))

        // At t = 16_000 ms (exactly 6_000 ms after turn cue) -> deferred +10 milestone fires!
        val milestone10 = engine.evaluateTick(270.0, 5.0, maneuvers, newHexCount = 11, nowMs = 16_000L)
        assertEquals(RideVoiceUtterance("Открыто 10 новых гексов", interruptCurrent = false), milestone10)

        // Deduplicated on next tick
        assertNull(engine.evaluateTick(280.0, 5.0, maneuvers, newHexCount = 12, nowMs = 20_000L))

        // +25, +50, +100 milestones
        assertEquals(
            RideVoiceUtterance("Открыто 25 новых гексов", interruptCurrent = false),
            engine.evaluateTick(400.0, 5.0, maneuvers, newHexCount = 25, nowMs = 30_000L),
        )
        assertEquals(
            RideVoiceUtterance("Открыто 50 новых гексов", interruptCurrent = false),
            engine.evaluateTick(600.0, 5.0, maneuvers, newHexCount = 50, nowMs = 40_000L),
        )
        assertEquals(
            RideVoiceUtterance("Открыто 100 новых гексов", interruptCurrent = false),
            engine.evaluateTick(900.0, 5.0, maneuvers, newHexCount = 105, nowMs = 50_000L),
        )
        assertNull(engine.evaluateTick(950.0, 5.0, maneuvers, newHexCount = 120, nowMs = 60_000L))
    }

    @Test
    fun formatsLifecycleCuesAndRussianPluralizationCorrectly() {
        val ru = RideVoiceCueEngine(VoiceLocale.RU)
        assertEquals("Поездка начата. Хорошей дороги.", ru.onRideStarted().text)
        assertEquals("Запись на паузе.", ru.onRidePaused().text)
        assertEquals("Запись продолжена.", ru.onRideResumed().text)
        assertEquals(
            "Поездка завершена. Дистанция 12,4 км. Открыт 1 новый гекс.",
            ru.onRideFinished(12.44, 1).text,
        )
        assertEquals(
            "Поездка завершена. Дистанция 12,4 км. Открыт 21 новый гекс.",
            ru.onRideFinished(12.44, 21).text,
        )
        assertEquals(
            "Поездка завершена. Дистанция 5,0 км. Открыто 2 новых гекса.",
            ru.onRideFinished(5.0, 2).text,
        )
        assertEquals(
            "Поездка завершена. Дистанция 5,0 км. Открыто 5 новых гексов.",
            ru.onRideFinished(5.0, 5).text,
        )
        assertEquals(
            "Поездка завершена. Дистанция 5,0 км. Открыто 11 новых гексов.",
            ru.onRideFinished(5.0, 11).text,
        )
        assertEquals(
            "Поездка завершена. Дистанция 0,0 км.",
            ru.onRideFinished(Double.NaN, -3).text,
        )

        assertEquals("1 новый гекс", RideVoiceCueEngine.formatRussianNewHexes(1))
        assertEquals("2 новых гекса", RideVoiceCueEngine.formatRussianNewHexes(2))
        assertEquals("4 новых гекса", RideVoiceCueEngine.formatRussianNewHexes(4))
        assertEquals("5 новых гексов", RideVoiceCueEngine.formatRussianNewHexes(5))
        assertEquals("10 новых гексов", RideVoiceCueEngine.formatRussianNewHexes(10))
        assertEquals("11 новых гексов", RideVoiceCueEngine.formatRussianNewHexes(11))
        assertEquals("14 новых гексов", RideVoiceCueEngine.formatRussianNewHexes(14))
        assertEquals("21 новый гекс", RideVoiceCueEngine.formatRussianNewHexes(21))
        assertEquals("22 новых гекса", RideVoiceCueEngine.formatRussianNewHexes(22))
        assertEquals("25 новых гексов", RideVoiceCueEngine.formatRussianNewHexes(25))

        val en = RideVoiceCueEngine(VoiceLocale.EN)
        assertEquals("Ride started. Have a great ride.", en.onRideStarted().text)
        assertEquals("Ride paused.", en.onRidePaused().text)
        assertEquals("Ride resumed.", en.onRideResumed().text)
        assertEquals(
            "Ride finished. Distance 18.6 kilometers. Unlocked 1 new hex.",
            en.onRideFinished(18.62, 1).text,
        )
        assertEquals(
            "Ride finished. Distance 18.6 kilometers. Unlocked 25 new hexes.",
            en.onRideFinished(18.62, 25).text,
        )
    }
}
