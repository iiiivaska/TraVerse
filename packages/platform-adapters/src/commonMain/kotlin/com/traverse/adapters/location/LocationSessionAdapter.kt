package com.traverse.adapters.location

import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RedactorPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class LocationAuthorizationState {
    NOT_DETERMINED,
    AUTHORIZED_ALWAYS,
    AUTHORIZED_WHEN_IN_USE,
    DENIED,
    RESTRICTED,
}

enum class LocationAccuracyState {
    FULL,
    REDUCED,
}

enum class LocationSessionState {
    IDLE,
    RECORDING,
    PAUSED,
    INTERRUPTED_OS_KILL,
    FINALIZATION_PENDING,
    PERMISSION_DENIED,
    PERMISSION_RESTRICTED,
}

data class RawLocationFix(
    val latDeg: Double,
    val lonDeg: Double,
    val timestampMs: Long,
    val altitudeMeters: Double? = null,
    val horizontalAccuracyMeters: Double? = null,
    val speedMps: Double? = null,
    val isMockLocation: Boolean = false,
) {
    override fun toString(): String = "RawLocationFix(<redacted>)"
}

enum class LocationFixRejection {
    INVALID_COORDINATE,
    NEGATIVE_TIMESTAMP,
    INVALID_ACCURACY,
    LOW_ACCURACY_DRIFT,
    INVALID_SPEED,
    MOCK_LOCATION,
    SESSION_NOT_RECORDING,
    WAL_APPEND_FAILED,
}

sealed interface LocationFixDecision {
    data class Accepted(val point: TrackPoint) : LocationFixDecision

    data class Rejected(val reason: LocationFixRejection) : LocationFixDecision
}

data class LocationSessionSnapshot(
    val sessionState: LocationSessionState = LocationSessionState.IDLE,
    val authorization: LocationAuthorizationState = LocationAuthorizationState.NOT_DETERMINED,
    val accuracy: LocationAccuracyState = LocationAccuracyState.FULL,
    val activeRideId: UuidV7? = null,
    val acceptedFixCount: Int = 0,
    val rejectedFixCount: Int = 0,
    val resumedAfterBackgroundKill: Boolean = false,
) {
    val reducedAccuracyWarning: Boolean
        get() = accuracy == LocationAccuracyState.REDUCED
}

class LocationSessionAdapter(
    private val recordingPort: RecordingPort,
    private val redactor: RedactorPort,
    private val maxHorizontalAccuracyMeters: Double = DEFAULT_MAX_HORIZONTAL_ACCURACY_METERS,
    private val onDiagnostic: ((String) -> Unit)? = null,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(LocationSessionSnapshot())
    val state: StateFlow<LocationSessionSnapshot> = _state.asStateFlow()

    init {
        require(maxHorizontalAccuracyMeters.isFinite() && maxHorizontalAccuracyMeters > 0.0) {
            "maxHorizontalAccuracyMeters must be finite and positive"
        }
    }

    suspend fun onAuthorizationChanged(newStatus: LocationAuthorizationState) = mutex.withLock {
        val current = _state.value
        val nextSessionState = if (current.sessionState == LocationSessionState.FINALIZATION_PENDING) {
            LocationSessionState.FINALIZATION_PENDING
        } else {
            when (newStatus) {
                LocationAuthorizationState.DENIED -> LocationSessionState.PERMISSION_DENIED
                LocationAuthorizationState.RESTRICTED -> LocationSessionState.PERMISSION_RESTRICTED
                LocationAuthorizationState.NOT_DETERMINED,
                LocationAuthorizationState.AUTHORIZED_ALWAYS,
                LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE,
                -> {
                    if (current.sessionState == LocationSessionState.PERMISSION_DENIED ||
                        current.sessionState == LocationSessionState.PERMISSION_RESTRICTED
                    ) {
                        if (current.activeRideId != null) LocationSessionState.PAUSED else LocationSessionState.IDLE
                    } else {
                        current.sessionState
                    }
                }
            }
        }
        _state.value = current.copy(
            authorization = newStatus,
            sessionState = nextSessionState,
        )
        emitDiagnostic("Location authorization updated: $newStatus")
    }

    suspend fun onAccuracyChanged(newAccuracy: LocationAccuracyState) = mutex.withLock {
        _state.value = _state.value.copy(accuracy = newAccuracy)
        if (newAccuracy == LocationAccuracyState.REDUCED) {
            emitDiagnostic("Location accuracy reduced; precise GPS required for clean Hex discovery")
        }
    }

    suspend fun startSession(rideId: UuidV7): Boolean = mutex.withLock {
        val current = _state.value
        if (current.sessionState == LocationSessionState.FINALIZATION_PENDING) {
            emitDiagnostic("Location session start rejected: ride finalization pending")
            return@withLock false
        }
        val existingRideId = current.activeRideId
        if (existingRideId != null) {
            if (existingRideId != rideId) {
                emitDiagnostic("Location session start rejected: another ride is active")
                return@withLock false
            }
            if (current.sessionState == LocationSessionState.RECORDING) {
                return@withLock true
            }
        }
        when (current.authorization) {
            LocationAuthorizationState.DENIED -> {
                _state.value = current.copy(sessionState = LocationSessionState.PERMISSION_DENIED)
                emitDiagnostic("Location session blocked: permission denied")
                return@withLock false
            }

            LocationAuthorizationState.RESTRICTED -> {
                _state.value = current.copy(sessionState = LocationSessionState.PERMISSION_RESTRICTED)
                emitDiagnostic("Location session blocked: permission restricted")
                return@withLock false
            }

            LocationAuthorizationState.NOT_DETERMINED -> {
                emitDiagnostic("Location session blocked: permission not determined")
                return@withLock false
            }

            LocationAuthorizationState.AUTHORIZED_ALWAYS,
            LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE,
            -> Unit
        }

        if (!recordingPort.startRide(rideId)) {
            emitDiagnostic("Location session failed to start WAL for ride $rideId")
            return@withLock false
        }
        val sameRide = existingRideId == rideId
        _state.value = current.copy(
            sessionState = LocationSessionState.RECORDING,
            activeRideId = rideId,
            acceptedFixCount = if (sameRide) current.acceptedFixCount else 0,
            rejectedFixCount = if (sameRide) current.rejectedFixCount else 0,
            resumedAfterBackgroundKill = if (sameRide) current.resumedAfterBackgroundKill else false,
        )
        true
    }

    suspend fun pauseSession(): Boolean = mutex.withLock {
        val current = _state.value
        if (current.sessionState != LocationSessionState.RECORDING) return@withLock false
        _state.value = current.copy(sessionState = LocationSessionState.PAUSED)
        true
    }

    suspend fun onBackgroundKillDetected() = mutex.withLock {
        val current = _state.value
        if (current.activeRideId != null && current.sessionState == LocationSessionState.RECORDING) {
            _state.value = current.copy(sessionState = LocationSessionState.INTERRUPTED_OS_KILL)
            emitDiagnostic("Location session interrupted by OS background termination; WAL preserved for resume")
        }
    }

    suspend fun resumeSession(): Boolean = mutex.withLock {
        val current = _state.value
        val rideId = current.activeRideId ?: return@withLock false
        if (current.authorization != LocationAuthorizationState.AUTHORIZED_ALWAYS &&
            current.authorization != LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE
        ) {
            return@withLock false
        }
        val wasKilled = current.sessionState == LocationSessionState.INTERRUPTED_OS_KILL
        if (!wasKilled && current.sessionState != LocationSessionState.PAUSED) {
            return@withLock false
        }
        if (wasKilled && !recordingPort.startRide(rideId)) {
            return@withLock false
        }
        _state.value = current.copy(
            sessionState = LocationSessionState.RECORDING,
            resumedAfterBackgroundKill = current.resumedAfterBackgroundKill || wasKilled,
        )
        true
    }

    suspend fun onRawFix(raw: RawLocationFix): LocationFixDecision = mutex.withLock {
        val current = _state.value
        val rideId = current.activeRideId
        if (current.sessionState != LocationSessionState.RECORDING || rideId == null) {
            return@withLock rejectLocked(LocationFixRejection.SESSION_NOT_RECORDING)
        }
        if (raw.isMockLocation) {
            return@withLock rejectLocked(LocationFixRejection.MOCK_LOCATION)
        }
        if (!raw.latDeg.isFinite() || !raw.lonDeg.isFinite() ||
            raw.latDeg !in -90.0..90.0 || raw.lonDeg !in -180.0..180.0
        ) {
            return@withLock rejectLocked(LocationFixRejection.INVALID_COORDINATE)
        }
        if (raw.timestampMs < 0L) {
            return@withLock rejectLocked(LocationFixRejection.NEGATIVE_TIMESTAMP)
        }
        val accuracy = raw.horizontalAccuracyMeters
        if (accuracy == null || !accuracy.isFinite() || accuracy <= 0.0) {
            return@withLock rejectLocked(LocationFixRejection.INVALID_ACCURACY)
        }
        if (accuracy > maxHorizontalAccuracyMeters) {
            return@withLock rejectLocked(LocationFixRejection.LOW_ACCURACY_DRIFT)
        }
        val speed = raw.speedMps?.takeIf { it.isFinite() }
        if (speed != null && speed < 0.0) {
            return@withLock rejectLocked(LocationFixRejection.INVALID_SPEED)
        }
        val altitude = raw.altitudeMeters?.takeIf { it.isFinite() }

        val point = TrackPoint(
            latDeg = raw.latDeg,
            lonDeg = raw.lonDeg,
            timestampMs = raw.timestampMs,
            altitudeMeters = altitude,
            horizontalAccuracyMeters = accuracy,
            speedMps = speed,
        )
        if (!recordingPort.appendFix(rideId, point)) {
            return@withLock rejectLocked(LocationFixRejection.WAL_APPEND_FAILED)
        }
        _state.value = _state.value.copy(acceptedFixCount = _state.value.acceptedFixCount + 1)
        LocationFixDecision.Accepted(point)
    }

    suspend fun stopAndFinalize(): Track? = mutex.withLock {
        val current = _state.value
        val rideId = current.activeRideId ?: return@withLock null
        val track = recordingPort.finalizeRide(rideId)
        if (track == null) {
            // INVARIANT: preserve activeRideId in FINALIZATION_PENDING so caller retries finalize without resuming closed WAL.
            _state.value = current.copy(sessionState = LocationSessionState.FINALIZATION_PENDING)
            return@withLock null
        }
        _state.value = current.copy(
            sessionState = LocationSessionState.IDLE,
            activeRideId = null,
        )
        track
    }

    private fun rejectLocked(reason: LocationFixRejection): LocationFixDecision.Rejected {
        _state.value = _state.value.copy(rejectedFixCount = _state.value.rejectedFixCount + 1)
        emitDiagnostic("GPS fix rejected reason=$reason")
        return LocationFixDecision.Rejected(reason)
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val DEFAULT_MAX_HORIZONTAL_ACCURACY_METERS: Double = 40.0
    }
}
