package com.traverse.adapters.location

import com.traverse.adapters.nativebridge.FakeNativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRecordingAdapter
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocationSessionAdapterTest {
    private val clock = Clock { 1_730_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()

    @Test
    fun deniesSessionStartWhenPermissionDeniedOrRestricted() = runTest {
        val recording = NativeRecordingAdapter(FakeNativeRecordingBridge(), "/var/tmp/wal", uuidGen, redactor)
        val adapter = LocationSessionAdapter(recordingPort = recording, redactor = redactor)
        val rideId = uuidGen.next()

        adapter.onAuthorizationChanged(LocationAuthorizationState.DENIED)
        assertFalse(adapter.startSession(rideId))
        assertEquals(LocationSessionState.PERMISSION_DENIED, adapter.state.value.sessionState)

        adapter.onAuthorizationChanged(LocationAuthorizationState.RESTRICTED)
        assertFalse(adapter.startSession(rideId))
        assertEquals(LocationSessionState.PERMISSION_RESTRICTED, adapter.state.value.sessionState)
    }

    @Test
    fun filtersNanZeroAccuracyNoisyDriftAndHandlesReducedAccuracyAndResume() = runTest {
        val recording = NativeRecordingAdapter(FakeNativeRecordingBridge(), "/var/tmp/wal", uuidGen, redactor)
        val adapter = LocationSessionAdapter(recordingPort = recording, redactor = redactor)
        val rideId = uuidGen.next()

        adapter.onAuthorizationChanged(LocationAuthorizationState.AUTHORIZED_ALWAYS)
        adapter.onAccuracyChanged(LocationAccuracyState.REDUCED)
        assertTrue(adapter.startSession(rideId))
        assertTrue(adapter.state.value.reducedAccuracyWarning)

        assertIs<LocationFixDecision.Rejected>(
            adapter.onRawFix(RawLocationFix(Double.NaN, 13.3501, 1_000L, horizontalAccuracyMeters = 5.0)),
        ).also { assertEquals(LocationFixRejection.INVALID_COORDINATE, it.reason) }

        assertIs<LocationFixDecision.Rejected>(
            adapter.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, horizontalAccuracyMeters = 0.0)),
        ).also { assertEquals(LocationFixRejection.INVALID_ACCURACY, it.reason) }

        assertIs<LocationFixDecision.Rejected>(
            adapter.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, horizontalAccuracyMeters = 85.0)),
        ).also { assertEquals(LocationFixRejection.LOW_ACCURACY_DRIFT, it.reason) }

        assertIs<LocationFixDecision.Accepted>(
            adapter.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, altitudeMeters = 35.0, horizontalAccuracyMeters = 6.0, speedMps = 6.5)),
        )

        adapter.onBackgroundKillDetected()
        assertEquals(LocationSessionState.INTERRUPTED_OS_KILL, adapter.state.value.sessionState)
        assertTrue(adapter.resumeSession())
        assertTrue(adapter.state.value.resumedAfterBackgroundKill)
        assertEquals(LocationSessionState.RECORDING, adapter.state.value.sessionState)

        assertIs<LocationFixDecision.Accepted>(
            adapter.onRawFix(RawLocationFix(52.5160, 13.3520, 45_000L, altitudeMeters = 36.0, horizontalAccuracyMeters = 5.0, speedMps = 6.0)),
        )

        val track = adapter.stopAndFinalize()
        assertNotNull(track)
        assertEquals(2, track.segments.size)
        assertEquals(2, adapter.state.value.acceptedFixCount)
        assertEquals(3, adapter.state.value.rejectedFixCount)
        assertEquals(LocationSessionState.IDLE, adapter.state.value.sessionState)
    }

    @Test
    fun preservesResumableRideAcrossMidRidePermissionRevocationAndRestore() = runTest {
        val recording = NativeRecordingAdapter(FakeNativeRecordingBridge(), "/var/tmp/wal", uuidGen, redactor)
        val adapter = LocationSessionAdapter(recordingPort = recording, redactor = redactor)
        val rideId = uuidGen.next()

        adapter.onAuthorizationChanged(LocationAuthorizationState.AUTHORIZED_ALWAYS)
        assertTrue(adapter.startSession(rideId))
        assertIs<LocationFixDecision.Accepted>(
            adapter.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, horizontalAccuracyMeters = 5.0)),
        )

        adapter.onAuthorizationChanged(LocationAuthorizationState.DENIED)
        assertEquals(LocationSessionState.PERMISSION_DENIED, adapter.state.value.sessionState)
        assertIs<LocationFixDecision.Rejected>(
            adapter.onRawFix(RawLocationFix(52.5150, 13.3505, 2_000L, horizontalAccuracyMeters = 5.0)),
        ).also { assertEquals(LocationFixRejection.SESSION_NOT_RECORDING, it.reason) }

        adapter.onAuthorizationChanged(LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE)
        assertEquals(LocationSessionState.PAUSED, adapter.state.value.sessionState)
        assertTrue(adapter.resumeSession())
        assertEquals(LocationSessionState.RECORDING, adapter.state.value.sessionState)
        assertIs<LocationFixDecision.Accepted>(
            adapter.onRawFix(RawLocationFix(52.5160, 13.3515, 3_000L, horizontalAccuracyMeters = 5.0)),
        )

        val track = adapter.stopAndFinalize()
        assertNotNull(track)
        assertEquals(2, track.allPoints.size)
        assertEquals(LocationSessionState.IDLE, adapter.state.value.sessionState)
    }

    @Test
    fun rejectsStartingDifferentRideWhileActiveAndPreservesActiveRideOnTransientFinalizeFailure() = runTest {
        val bridge = FakeNativeRecordingBridge()
        val recording = NativeRecordingAdapter(bridge, "/var/tmp/wal", uuidGen, redactor)
        val adapter = LocationSessionAdapter(recordingPort = recording, redactor = redactor)
        val ride1 = uuidGen.next()
        val ride2 = uuidGen.next()

        adapter.onAuthorizationChanged(LocationAuthorizationState.AUTHORIZED_ALWAYS)
        assertTrue(adapter.startSession(ride1))
        assertIs<LocationFixDecision.Accepted>(
            adapter.onRawFix(RawLocationFix(52.5145, 13.3501, 1_000L, horizontalAccuracyMeters = 5.0)),
        )

        assertFalse(adapter.startSession(ride2))
        assertEquals(1, bridge.activeOpenHandleCount())
        assertEquals(ride1, adapter.state.value.activeRideId)

        assertTrue(adapter.startSession(ride1))
        assertEquals(1, adapter.state.value.acceptedFixCount)

        bridge.failNextRecoverWith = com.traverse.adapters.nativebridge.TvRecStatus.ERR_IO
        assertEquals(null, adapter.stopAndFinalize())
        assertEquals(ride1, adapter.state.value.activeRideId)
        assertEquals(LocationSessionState.FINALIZATION_PENDING, adapter.state.value.sessionState)
        assertFalse(adapter.resumeSession())
        assertFalse(adapter.startSession(ride1))
        assertIs<LocationFixDecision.Rejected>(
            adapter.onRawFix(RawLocationFix(52.5150, 13.3505, 2_000L, horizontalAccuracyMeters = 5.0)),
        ).also { assertEquals(LocationFixRejection.SESSION_NOT_RECORDING, it.reason) }

        val retried = adapter.stopAndFinalize()
        assertNotNull(retried)
        assertEquals(ride1, retried.rideId)
        assertEquals(1, retried.allPoints.size)
        assertEquals(LocationSessionState.IDLE, adapter.state.value.sessionState)
        assertEquals(null, adapter.state.value.activeRideId)
    }
}
