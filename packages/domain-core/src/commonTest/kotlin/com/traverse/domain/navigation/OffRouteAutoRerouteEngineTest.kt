package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.RouteOptimization
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OffRouteAutoRerouteEngineTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offset(northMeters: Double, eastMeters: Double): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    @Test
    fun requires3ConsecutiveMovingOffRouteFixesWithAccuracyAwareThresholdAndDisplacement() {
        val engine = OffRouteAutoRerouteEngine(preferredOptimization = RouteOptimization.MORE_FOG)
        val start = offset(0.0, 0.0)
        val dest = offset(1_000.0, 0.0)
        engine.setRoute(listOf(start, dest))

        // Poor GPS accuracy ±40 m -> threshold = max(35, 1.5 * 40) = 60 m; crossTrack 50 m must NOT trigger!
        assertEquals(
            OffRouteDecision.StayOnRoute,
            engine.evaluate(
                riderCoordinate = offset(100.0, 50.0),
                crossTrackMeters = 50.0,
                horizontalAccuracyMeters = 40.0,
                speedMps = 5.0,
                nowMs = 1_000L,
            ),
        )

        // Stationary / walking (speed < 1.8 m/s) must NOT accumulate off-route fixes
        assertEquals(
            OffRouteDecision.StayOnRoute,
            engine.evaluate(
                riderCoordinate = offset(100.0, 45.0),
                crossTrackMeters = 45.0,
                horizontalAccuracyMeters = 8.0,
                speedMps = 1.2,
                nowMs = 2_000L,
            ),
        )

        // Fix 1 off-route (moving >= 1.8 m/s) -> PendingOffRoute(1)
        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(
                riderCoordinate = offset(100.0, 45.0),
                crossTrackMeters = 45.0,
                horizontalAccuracyMeters = 8.0,
                speedMps = 5.0,
                nowMs = 3_000L,
            ),
        )

        // Tiny jitter (5 m < 12 m from anchor) must NOT increment count
        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(
                riderCoordinate = offset(105.0, 45.0),
                crossTrackMeters = 45.0,
                horizontalAccuracyMeters = 8.0,
                speedMps = 5.0,
                nowMs = 4_000L,
            ),
        )

        // Fix 2 (+15 m from anchor >= 12 m) -> PendingOffRoute(2)
        assertEquals(
            OffRouteDecision.PendingOffRoute(2),
            engine.evaluate(
                riderCoordinate = offset(115.0, 50.0),
                crossTrackMeters = 50.0,
                horizontalAccuracyMeters = 8.0,
                speedMps = 5.0,
                nowMs = 5_000L,
            ),
        )

        // Fix 3 (+15 m from Fix 2) -> TriggerReroute with MORE_FOG normalized to FASTEST!
        val decision = engine.evaluate(
            riderCoordinate = offset(130.0, 55.0),
            crossTrackMeters = 55.0,
            horizontalAccuracyMeters = 8.0,
            speedMps = 5.0,
            nowMs = 6_000L,
        )
        val trigger = assertIs<OffRouteDecision.TriggerReroute>(decision)
        assertEquals(RouteOptimization.FASTEST, trigger.preferredOptimization)
        assertEquals(listOf(offset(130.0, 55.0), dest), trigger.remainingWaypoints)
        assertFalse(trigger.toString().contains("55.75"))
    }

    @Test
    fun returnHysteresisAt22MetersClearsPendingOffRouteState() {
        val engine = OffRouteAutoRerouteEngine(preferredOptimization = RouteOptimization.FLATTEST)
        engine.setRoute(listOf(offset(0.0, 0.0), offset(1_000.0, 0.0)))

        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(offset(50.0, 40.0), 40.0, horizontalAccuracyMeters = 6.0, speedMps = 4.0, nowMs = 1_000L),
        )
        assertEquals(
            OffRouteDecision.PendingOffRoute(2),
            engine.evaluate(offset(65.0, 42.0), 42.0, horizontalAccuracyMeters = 6.0, speedMps = 4.0, nowMs = 2_000L),
        )

        // Hysteresis deadband (28 m, between 22 m and 35 m) holds pending state
        assertEquals(
            OffRouteDecision.PendingOffRoute(2),
            engine.evaluate(offset(80.0, 28.0), 28.0, horizontalAccuracyMeters = 6.0, speedMps = 4.0, nowMs = 3_000L),
        )

        // Back within <= 22 m clears pending state completely
        assertEquals(
            OffRouteDecision.StayOnRoute,
            engine.evaluate(offset(95.0, 21.0), 21.0, horizontalAccuracyMeters = 6.0, speedMps = 4.0, nowMs = 4_000L),
        )

        // Next off-route starts fresh at 1
        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(offset(115.0, 45.0), 45.0, horizontalAccuracyMeters = 6.0, speedMps = 4.0, nowMs = 5_000L),
        )
    }

    @Test
    fun loopVisitedWaypointPruningGuidesToNextUnvisitedPinInsteadOfCollapsingLoop() {
        val start = offset(0.0, 0.0)
        val pin1 = offset(400.0, 0.0)
        val pin2 = offset(400.0, 400.0)
        val pin3 = offset(0.0, 400.0)
        val loopWaypoints = listOf(start, pin1, pin2, pin3, start)
        val routePoints = listOf(start, pin1, pin2, pin3, start)

        val engine = OffRouteAutoRerouteEngine(preferredOptimization = RouteOptimization.FLATTEST)
        engine.setRoute(loopWaypoints, routePoints)

        // Pass within 60 m of pin1 -> pin1 marked visited (index 1)
        assertEquals(
            OffRouteDecision.StayOnRoute,
            engine.evaluate(
                riderCoordinate = offset(370.0, 10.0),
                crossTrackMeters = 10.0,
                alongRouteMeters = 370.0,
                horizontalAccuracyMeters = 5.0,
                speedMps = 5.0,
                nowMs = 10_000L,
            ),
        )
        assertEquals(1, engine.visitedWaypointIndex)

        // Go off-route on leg pin1 -> pin2
        engine.evaluate(offset(450.0, 80.0), 50.0, alongRouteMeters = 480.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 15_000L)
        engine.evaluate(offset(460.0, 95.0), 60.0, alongRouteMeters = 495.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 18_000L)
        val riderLoc = offset(470.0, 110.0)
        val decision = engine.evaluate(riderLoc, 70.0, alongRouteMeters = 510.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 21_000L)
        val trigger = assertIs<OffRouteDecision.TriggerReroute>(decision)

        // Must preserve pin2 -> pin3 -> start (NOT collapse directly to start, NOT send back to pin1!)
        assertEquals(listOf(riderLoc, pin2, pin3, start), trigger.remainingWaypoints)
        assertEquals(RouteOptimization.FLATTEST, trigger.preferredOptimization)
    }

    @Test
    fun convergingLoopBranchNearStartNeverSkipsDistantPinOrCollapsesRoute() {
        val start = offset(0.0, 0.0)
        val distantPin = offset(600.0, 0.0)
        val pinNearStart = offset(20.0, 15.0) // Only ~25 m from start on the return leg!
        val finish = offset(0.0, 5.0)
        val waypoints = listOf(start, distantPin, pinNearStart, finish)
        val routePoints = listOf(start, distantPin, offset(600.0, 200.0), pinNearStart, finish)

        val engine = OffRouteAutoRerouteEngine()
        engine.setRoute(waypoints, routePoints)

        // First fix near start is within 60 m of pinNearStart, yet distantPin is NOT visited!
        assertEquals(
            OffRouteDecision.StayOnRoute,
            engine.evaluate(
                riderCoordinate = offset(10.0, 5.0),
                crossTrackMeters = 5.0,
                alongRouteMeters = 10.0,
                horizontalAccuracyMeters = 5.0,
                speedMps = 5.0,
                nowMs = 1_000L,
            ),
        )
        assertEquals(0, engine.visitedWaypointIndex, "Must not skip unvisited distantPin")

        // Going off-route shortly after start MUST keep both distantPin and pinNearStart
        engine.evaluate(offset(50.0, 50.0), 50.0, alongRouteMeters = 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 3_000L)
        engine.evaluate(offset(65.0, 55.0), 55.0, alongRouteMeters = 65.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 6_000L)
        val offLoc = offset(80.0, 60.0)
        val trigger = assertIs<OffRouteDecision.TriggerReroute>(
            engine.evaluate(offLoc, 60.0, alongRouteMeters = 80.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 9_000L),
        )
        assertEquals(listOf(offLoc, distantPin, pinNearStart, finish), trigger.remainingWaypoints)

        // Also verify out-and-back where the ONLY intermediate pin is near start on the return leg:
        // alongRouteMeters near 0 must block premature proximity visit until rider nears wpAlong!
        val outAndBack = OffRouteAutoRerouteEngine()
        val oabWaypoints = listOf(start, pinNearStart, finish)
        outAndBack.setRoute(oabWaypoints, routePoints)
        outAndBack.evaluate(
            riderCoordinate = offset(15.0, 10.0),
            crossTrackMeters = 8.0,
            alongRouteMeters = 15.0,
            horizontalAccuracyMeters = 5.0,
            speedMps = 5.0,
            nowMs = 1_000L,
        )
        assertEquals(0, outAndBack.visitedWaypointIndex, "Along-route guard must prevent visiting return-leg pin at start")

        // After riding around the loop (~1380 m along), proximity to pinNearStart visits it cleanly
        outAndBack.evaluate(
            riderCoordinate = offset(20.0, 15.0),
            crossTrackMeters = 2.0,
            alongRouteMeters = 1_380.0,
            horizontalAccuracyMeters = 5.0,
            speedMps = 5.0,
            nowMs = 120_000L,
        )
        assertEquals(1, outAndBack.visitedWaypointIndex)
    }

    @Test
    fun enforcesInFlightGuard15sSuccessCooldownAnd30sTo60sExponentialFailureBackoff() {
        val engine = OffRouteAutoRerouteEngine()
        engine.setRoute(listOf(offset(0.0, 0.0), offset(1_000.0, 0.0)))

        // Trigger reroute
        engine.evaluate(offset(100.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 1_000L)
        engine.evaluate(offset(115.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 2_000L)
        assertIs<OffRouteDecision.TriggerReroute>(
            engine.evaluate(offset(130.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 3_000L),
        )

        // In-flight guard blocks concurrent reroutes
        engine.markRerouteStarted()
        assertTrue(engine.inFlight)
        val inFlightDecision = engine.evaluate(offset(145.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 4_000L)
        assertEquals(OffRouteDecision.CoolingDown(remainingMs = 0L, inFlight = true), inFlightDecision)

        // Success -> 15_000 ms cooldown
        engine.markRerouteSucceeded(nowMs = 5_000L)
        assertFalse(engine.inFlight)
        assertEquals(
            OffRouteDecision.CoolingDown(remainingMs = 10_000L, inFlight = false),
            engine.evaluate(offset(160.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 10_000L),
        )
        // After 15_000 ms (at 20_000 ms), accumulation resumes
        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(offset(175.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 20_000L),
        )

        // 1st failure -> 30_000 ms backoff
        engine.markRerouteStarted()
        engine.markRerouteFailed(nowMs = 25_000L)
        assertEquals(
            OffRouteDecision.CoolingDown(remainingMs = 20_000L, inFlight = false),
            engine.evaluate(offset(190.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 35_000L),
        )

        // 2nd consecutive failure -> 60_000 ms backoff
        engine.markRerouteStarted()
        engine.markRerouteFailed(nowMs = 60_000L)
        assertEquals(
            OffRouteDecision.CoolingDown(remainingMs = 50_000L, inFlight = false),
            engine.evaluate(offset(205.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 70_000L),
        )
        assertEquals(
            OffRouteDecision.PendingOffRoute(1),
            engine.evaluate(offset(220.0, 50.0), 50.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, nowMs = 120_000L),
        )
    }
}
