package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RideAutoPauseDetectorTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offset(northMeters: Double, eastMeters: Double = 0.0): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    @Test
    fun pausesAfter5SecondsStoppedAndResumesOnSpeedOr10mDisplacementWithoutInflatingActiveTime() {
        val detector = RideAutoPauseDetector(enabled = true)

        // Moving phase: 0..2000 ms -> 2000 ms active
        val t0 = detector.onFix(offset(0.0), speedMps = 5.0, nowMs = 0L)
        assertEquals(AutoPauseState.MOVING, t0.state)
        assertEquals(0L, t0.activeDurationDeltaMs)

        val t1 = detector.onFix(offset(10.0), speedMps = 5.0, nowMs = 2_000L)
        assertEquals(AutoPauseState.MOVING, t1.state)
        assertEquals(2_000L, t1.activeDurationDeltaMs)
        assertEquals(2_000L, t1.totalActiveDurationMs)

        // Stop begins at t = 3_000 ms (speed < 1.0)
        val s0 = detector.onFix(offset(12.0), speedMps = 0.4, nowMs = 3_000L)
        assertEquals(AutoPauseState.MOVING, s0.state)
        assertFalse(s0.transitioned)

        // At t = 7_999 ms (4999 ms stopped, < 5000 ms) -> still MOVING
        val sBefore = detector.onFix(offset(13.5), speedMps = 0.2, nowMs = 7_999L)
        assertEquals(AutoPauseState.MOVING, sBefore.state)
        assertFalse(sBefore.transitioned)

        // At t = 8_000 ms (5000 ms stopped, displacement 2 m < 5 m) -> AUTO_PAUSED!
        val paused = detector.onFix(offset(14.0), speedMps = 0.1, nowMs = 8_000L)
        assertEquals(AutoPauseState.AUTO_PAUSED, paused.state)
        assertTrue(paused.transitioned)
        assertEquals(1L, paused.activeDurationDeltaMs) // final 1 ms up to exact pause boundary (7_999 -> 8_000)
        assertEquals(8_000L, paused.totalActiveDurationMs)
        assertEquals(0L, paused.totalPausedDurationMs)
        val activeAtPause = paused.totalActiveDurationMs

        // Stopped for 30 seconds -> zero active time added!
        val stillPaused = detector.onFix(offset(14.5), speedMps = 0.8, nowMs = 38_000L)
        assertEquals(AutoPauseState.AUTO_PAUSED, stillPaused.state)
        assertFalse(stillPaused.transitioned)
        assertEquals(0L, stillPaused.activeDurationDeltaMs)
        assertEquals(activeAtPause, stillPaused.totalActiveDurationMs)
        assertEquals(30_000L, stillPaused.totalPausedDurationMs)

        // Resume via speed >= 1.8 m/s
        val resumedBySpeed = detector.onFix(offset(16.0), speedMps = 2.0, nowMs = 39_000L)
        assertEquals(AutoPauseState.MOVING, resumedBySpeed.state)
        assertTrue(resumedBySpeed.transitioned)
        assertEquals(0L, resumedBySpeed.activeDurationDeltaMs) // paused interval does not inflate active time

        // Subsequent moving tick adds active time cleanly
        val movingAgain = detector.onFix(offset(21.0), speedMps = 5.0, nowMs = 40_000L)
        assertEquals(AutoPauseState.MOVING, movingAgain.state)
        assertEquals(1_000L, movingAgain.activeDurationDeltaMs)
        assertEquals(activeAtPause + 1_000L, movingAgain.totalActiveDurationMs)

        // Pause again, then resume purely via displacement >= 10 m even if OS speed reports null/0
        detector.onFix(offset(21.0), speedMps = 0.0, nowMs = 41_000L)
        val paused2 = detector.onFix(offset(21.5), speedMps = 0.0, nowMs = 46_000L)
        assertEquals(AutoPauseState.AUTO_PAUSED, paused2.state)

        val resumedByDisp = detector.onFix(offset(32.0), speedMps = null, nowMs = 50_000L)
        assertEquals(AutoPauseState.MOVING, resumedByDisp.state)
        assertTrue(resumedByDisp.transitioned)
    }

    @Test
    fun slowRollBeyond5MetersResetsStopWindowAndDisabledModeNeverAutoPauses() {
        val detector = RideAutoPauseDetector(enabled = true)
        detector.onFix(offset(0.0), speedMps = 0.5, nowMs = 0L)
        // Crawl 6 m (>= 5 m) at 4_000 ms -> resets stop window start to 4_000 ms
        detector.onFix(offset(6.0), speedMps = 0.5, nowMs = 4_000L)
        // At 6_000 ms (only 2 s since window reset) -> must still be MOVING
        val res = detector.onFix(offset(6.5), speedMps = 0.5, nowMs = 6_000L)
        assertEquals(AutoPauseState.MOVING, res.state)

        // Disabled auto-pause stays MOVING and accounts full elapsed time
        val disabled = RideAutoPauseDetector(enabled = false)
        disabled.onFix(offset(0.0), speedMps = 0.0, nowMs = 0L)
        val after = disabled.onFix(offset(0.0), speedMps = 0.0, nowMs = 20_000L)
        assertEquals(AutoPauseState.MOVING, after.state)
        assertFalse(after.transitioned)
        assertEquals(20_000L, after.totalActiveDurationMs)
        assertEquals(0L, after.totalPausedDurationMs)
    }

    @Test
    fun disablingAutoPauseWhileAutoPausedPreservesTransitionAndNeverInflatesActiveTime() {
        val detector = RideAutoPauseDetector(enabled = true)
        detector.onFix(offset(0.0), speedMps = 5.0, nowMs = 0L)
        detector.onFix(offset(10.0), speedMps = 5.0, nowMs = 2_000L) // active = 2_000 ms

        // Stop for 5 seconds -> AUTO_PAUSED at exact boundary t = 8_000 ms (0..8_000 active, 8_000+ paused)
        detector.onFix(offset(11.0), speedMps = 0.1, nowMs = 3_000L) // active = 3_000 ms
        val paused = detector.onFix(offset(11.5), speedMps = 0.0, nowMs = 8_000L)
        assertEquals(AutoPauseState.AUTO_PAUSED, paused.state)
        assertEquals(8_000L, paused.totalActiveDurationMs)
        assertEquals(0L, paused.totalPausedDurationMs)

        // Remain paused until t = 18_000 ms
        detector.onFix(offset(11.5), speedMps = 0.0, nowMs = 18_000L)
        assertEquals(8_000L, detector.totalActiveDurationMs)
        assertEquals(10_000L, detector.totalPausedDurationMs)

        // User disables auto-pause while stopped; next fix arrives 10 s later at t = 28_000 ms
        detector.setEnabled(false)
        assertEquals(AutoPauseState.MOVING, detector.state)

        val resumeTick = detector.onFix(offset(11.5), speedMps = 0.0, nowMs = 28_000L)
        assertEquals(AutoPauseState.MOVING, resumeTick.state)
        assertTrue(resumeTick.transitioned, "Disabling while AUTO_PAUSED must emit transition event")
        assertEquals(0L, resumeTick.activeDurationDeltaMs, "Paused interval must NOT inflate active time")
        assertEquals(8_000L, resumeTick.totalActiveDurationMs)
        assertEquals(20_000L, resumeTick.totalPausedDurationMs)

        // Subsequent fix while disabled accumulates active time normally without duplicate transition
        val nextTick = detector.onFix(offset(11.5), speedMps = 0.0, nowMs = 30_000L)
        assertEquals(AutoPauseState.MOVING, nextTick.state)
        assertFalse(nextTick.transitioned)
        assertEquals(2_000L, nextTick.activeDurationDeltaMs)
        assertEquals(10_000L, nextTick.totalActiveDurationMs)
    }

    @Test
    fun splitsPauseTransitionAtExactBoundaryInvariantlyAcrossGpsFixFrequencies() {
        fun runStoppedSequence(timestampsMs: List<Long>): Pair<Long, Long> {
            val d = RideAutoPauseDetector(enabled = true)
            for (ts in timestampsMs) {
                d.onFix(offset(0.0), speedMps = 0.0, nowMs = ts)
            }
            assertEquals(AutoPauseState.AUTO_PAUSED, d.state)
            return d.totalActiveDurationMs to d.totalPausedDurationMs
        }

        // [0, 5000] vs [0, 4000, 5000] -> both exact (active=5000, paused=0)
        assertEquals(5_000L to 0L, runStoppedSequence(listOf(0L, 5_000L)))
        assertEquals(5_000L to 0L, runStoppedSequence(listOf(0L, 4_000L, 5_000L)))

        // [0, 6000] vs [0, 5000, 6000] vs [0, 4000, 5000, 6000] -> all exact (active=5000, paused=1000)
        assertEquals(5_000L to 1_000L, runStoppedSequence(listOf(0L, 6_000L)))
        assertEquals(5_000L to 1_000L, runStoppedSequence(listOf(0L, 5_000L, 6_000L)))
        assertEquals(5_000L to 1_000L, runStoppedSequence(listOf(0L, 4_000L, 5_000L, 6_000L)))
    }
}
