package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate

enum class AutoPauseState {
    MOVING,
    AUTO_PAUSED,
}

data class AutoPauseTickResult(
    val state: AutoPauseState,
    val transitioned: Boolean,
    val activeDurationDeltaMs: Long,
    val totalActiveDurationMs: Long,
    val totalPausedDurationMs: Long,
) {
    override fun toString(): String =
        "AutoPauseTickResult(state=$state, transitioned=$transitioned, activeDeltaMs=$activeDurationDeltaMs)"
}

/**
 * Deterministic cycling auto-pause state machine.
 *
 * Pauses active duration accounting after continuous low speed + low displacement while
 * keeping GPS reception active, then resumes immediately upon movement or displacement.
 */
class RideAutoPauseDetector(
    enabled: Boolean = true,
) {
    var enabled: Boolean = enabled
        private set

    var state: AutoPauseState = AutoPauseState.MOVING
        private set

    var totalActiveDurationMs: Long = 0L
        private set

    var totalPausedDurationMs: Long = 0L
        private set

    private var lastTimestampMs: Long? = null
    private var stopWindowStartMs: Long? = null
    private var stopWindowAnchor: GeoCoordinate? = null
    private var pauseAnchor: GeoCoordinate? = null
    private var pendingResumeFromDisable: Boolean = false

    fun setEnabled(enabled: Boolean) {
        if (this.enabled == enabled) return
        this.enabled = enabled
        if (!enabled) {
            if (state == AutoPauseState.AUTO_PAUSED) {
                pendingResumeFromDisable = true
            }
            state = AutoPauseState.MOVING
            stopWindowStartMs = null
            stopWindowAnchor = null
            pauseAnchor = null
        }
    }

    fun reset() {
        state = AutoPauseState.MOVING
        totalActiveDurationMs = 0L
        totalPausedDurationMs = 0L
        lastTimestampMs = null
        stopWindowStartMs = null
        stopWindowAnchor = null
        pauseAnchor = null
        pendingResumeFromDisable = false
    }

    fun onFix(
        coordinate: GeoCoordinate,
        speedMps: Double?,
        nowMs: Long,
    ): AutoPauseTickResult {
        val prevTs = lastTimestampMs
        val dtMs = if (prevTs != null && nowMs > prevTs) nowMs - prevTs else 0L
        lastTimestampMs = if (prevTs == null || nowMs >= prevTs) nowMs else prevTs

        val safeSpeed = speedMps?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        if (!enabled) {
            val wasPaused = state == AutoPauseState.AUTO_PAUSED || pendingResumeFromDisable
            pendingResumeFromDisable = false
            state = AutoPauseState.MOVING
            stopWindowStartMs = null
            stopWindowAnchor = null
            pauseAnchor = null
            if (wasPaused) {
                // Close paused interval cleanly so disabling auto-pause never inflates active time.
                totalPausedDurationMs += dtMs
                return AutoPauseTickResult(
                    state = state,
                    transitioned = true,
                    activeDurationDeltaMs = 0L,
                    totalActiveDurationMs = totalActiveDurationMs,
                    totalPausedDurationMs = totalPausedDurationMs,
                )
            }
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state = state,
                transitioned = false,
                activeDurationDeltaMs = dtMs,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        if (pendingResumeFromDisable) {
            pendingResumeFromDisable = false
            totalPausedDurationMs += dtMs
            return AutoPauseTickResult(
                state = AutoPauseState.MOVING,
                transitioned = true,
                activeDurationDeltaMs = 0L,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        return when (state) {
            AutoPauseState.MOVING -> handleMovingTick(coordinate, safeSpeed, nowMs, dtMs)
            AutoPauseState.AUTO_PAUSED -> handleAutoPausedTick(coordinate, safeSpeed, dtMs)
        }
    }

    private fun handleMovingTick(
        coordinate: GeoCoordinate,
        safeSpeed: Double,
        nowMs: Long,
        dtMs: Long,
    ): AutoPauseTickResult {
        if (safeSpeed >= STOP_SPEED_THRESHOLD_MPS) {
            stopWindowStartMs = null
            stopWindowAnchor = null
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state = AutoPauseState.MOVING,
                transitioned = false,
                activeDurationDeltaMs = dtMs,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        val anchor = stopWindowAnchor
        val windowStart = stopWindowStartMs
        if (anchor == null || windowStart == null) {
            stopWindowStartMs = nowMs
            stopWindowAnchor = coordinate
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state = AutoPauseState.MOVING,
                transitioned = false,
                activeDurationDeltaMs = dtMs,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        val displacementMeters = RouteManeuverExtractor.haversineMeters(
            anchor.latDeg,
            anchor.lonDeg,
            coordinate.latDeg,
            coordinate.lonDeg,
        )
        if (displacementMeters >= STOP_MAX_DISPLACEMENT_METERS) {
            stopWindowStartMs = nowMs
            stopWindowAnchor = coordinate
            totalActiveDurationMs += dtMs
            return AutoPauseTickResult(
                state = AutoPauseState.MOVING,
                transitioned = false,
                activeDurationDeltaMs = dtMs,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        val stoppedElapsedMs = nowMs - windowStart
        if (stoppedElapsedMs >= PAUSE_WINDOW_MS) {
            state = AutoPauseState.AUTO_PAUSED
            pauseAnchor = anchor
            stopWindowStartMs = null
            stopWindowAnchor = null
            // Split dtMs at exact pauseBoundaryMs = windowStart + PAUSE_WINDOW_MS so active/paused
            // totals are invariant to GPS fix frequency.
            val pauseBoundaryMs = windowStart + PAUSE_WINDOW_MS
            val pausedPartMs = (nowMs - pauseBoundaryMs).coerceIn(0L, dtMs)
            val activePartMs = dtMs - pausedPartMs
            totalActiveDurationMs += activePartMs
            totalPausedDurationMs += pausedPartMs
            return AutoPauseTickResult(
                state = AutoPauseState.AUTO_PAUSED,
                transitioned = true,
                activeDurationDeltaMs = activePartMs,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        totalActiveDurationMs += dtMs
        return AutoPauseTickResult(
            state = AutoPauseState.MOVING,
            transitioned = false,
            activeDurationDeltaMs = dtMs,
            totalActiveDurationMs = totalActiveDurationMs,
            totalPausedDurationMs = totalPausedDurationMs,
        )
    }

    private fun handleAutoPausedTick(
        coordinate: GeoCoordinate,
        safeSpeed: Double,
        dtMs: Long,
    ): AutoPauseTickResult {
        val displacementFromPause = pauseAnchor?.let { anchor ->
            RouteManeuverExtractor.haversineMeters(
                anchor.latDeg,
                anchor.lonDeg,
                coordinate.latDeg,
                coordinate.lonDeg,
            )
        } ?: 0.0

        val shouldResume = safeSpeed >= RESUME_SPEED_THRESHOLD_MPS ||
            displacementFromPause >= RESUME_DISPLACEMENT_METERS

        if (shouldResume) {
            state = AutoPauseState.MOVING
            pauseAnchor = null
            stopWindowStartMs = null
            stopWindowAnchor = null
            // Elapsed interval prior to this resume fix occurred while AUTO_PAUSED; never inflate active time.
            totalPausedDurationMs += dtMs
            return AutoPauseTickResult(
                state = AutoPauseState.MOVING,
                transitioned = true,
                activeDurationDeltaMs = 0L,
                totalActiveDurationMs = totalActiveDurationMs,
                totalPausedDurationMs = totalPausedDurationMs,
            )
        }

        totalPausedDurationMs += dtMs
        return AutoPauseTickResult(
            state = AutoPauseState.AUTO_PAUSED,
            transitioned = false,
            activeDurationDeltaMs = 0L,
            totalActiveDurationMs = totalActiveDurationMs,
            totalPausedDurationMs = totalPausedDurationMs,
        )
    }

    companion object {
        const val PAUSE_WINDOW_MS: Long = 5_000L
        const val STOP_SPEED_THRESHOLD_MPS: Double = 1.0
        const val STOP_MAX_DISPLACEMENT_METERS: Double = 5.0
        const val RESUME_SPEED_THRESHOLD_MPS: Double = 1.8
        const val RESUME_DISPLACEMENT_METERS: Double = 10.0
    }
}
