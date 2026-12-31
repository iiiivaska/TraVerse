package com.traverse.presentation.ride

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.HexId
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.RecordingPort
import com.traverse.domain.ports.RecordingSessionStatusPort
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.presentation.testsupport.FakeCircleClipperPort
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EarlyFinishRideTest {
    private val clock = FakeClock(1_700_000_000_000L)
    private val recording = FakeRecordingPort()
    private val storage = FakeStoragePort()
    private val start = ActiveRideHudIntent.StartRide(
        riderId = UuidV7.generate(clock.currentMs),
        bikeId = UuidV7.generate(clock.currentMs),
    )

    private val fix = ActiveRideHudIntent.RecordFix(
        point = TrackPoint(47.0, 8.0, timestampMs = clock.currentMs),
        startH3Res8 = HexId(0x8828308281fffffL),
    )

    private fun TestScope.hud(port: RecordingPort = recording) = ActiveRideHudViewModel(
        recordingPort = port,
        storagePort = storage,
        entitlementEngine = EntitlementEngine(clock),
        clock = clock,
        idGenerator = UuidV7Generator(clock, Random(42)),
        redactor = FakeRedactorPort(),
        scope = backgroundScope,
    )

    private suspend fun TestScope.drain(vm: ActiveRideHudViewModel): List<ActiveRideHudEffect> {
        val effects = mutableListOf<ActiveRideHudEffect>()
        val collector = launch { vm.effects.collect { effects.add(it) } }
        runCurrent()
        collector.cancelAndJoin()
        return effects
    }

    @Test
    fun firstRecordingObserverCanFinishEmptyRide() = runTest {
        val vm = hud()
        var id: UuidV7? = null
        val observer = launch(UnconfinedTestDispatcher(testScheduler)) {
            id = vm.uiState.first { it.phase == RideRecordingPhase.RECORDING }.activeRideId
            vm.onIntent(ActiveRideHudIntent.FinishRide)
        }
        vm.onIntent(start)
        runCurrent()
        assertTrue(observer.isCompleted)
        assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(0, storage.ingestRideCalls)
        assertTrue(storage.rides.isEmpty())
        val rideId = assertNotNull(id)
        assertEquals(
            listOf(ActiveRideHudEffect.RideStarted(rideId), ActiveRideHudEffect.EmptyRideDiscarded(rideId)),
            drain(vm),
        )
        assertTrue(drain(vm).isEmpty())
    }

    @Test
    fun queuedFixIsPersistedBeforeFinalizedAndSummaryLoadsTheSameRide() = runTest {
        val vm = hud()
        val commit = CompletableDeferred<Unit>()
        val opened = mutableListOf<UuidV7>()
        recording.onStartRide = { opened.add(it) }
        storage.onIngestRide = { commit.await() }
        var id: UuidV7? = null
        launch(UnconfinedTestDispatcher(testScheduler)) {
            id = vm.uiState.first { it.phase == RideRecordingPhase.RECORDING }.activeRideId
            vm.onIntent(fix)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
        }
        vm.onIntent(start)
        runCurrent()
        val rideId = assertNotNull(id)
        assertEquals(rideId, opened.single())
        assertEquals(RideRecordingPhase.FINALIZING, vm.uiState.value.phase)
        assertTrue(storage.rides.isEmpty())
        assertEquals(listOf(ActiveRideHudEffect.RideStarted(rideId)), drain(vm))
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        commit.complete(Unit)
        runCurrent()
        assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
        val ride = assertNotNull(storage.rides[rideId])
        assertEquals(start.bikeId, ride.bikeId)
        assertEquals(listOf(fix.point), ride.track?.allPoints)
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(1, storage.ingestRideCalls)
        val event = assertIs<ActiveRideHudEffect.RideFinalized>(drain(vm).single())
        assertEquals(ride, event.ride)
        val loaded = mutableListOf<UuidV7>()
        storage.onGetRideById = { loaded.add(it) }
        val summary = PostRideSummaryViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), backgroundScope)
        summary.onIntent(PostRideSummaryIntent.LoadRide(event.ride.id, vm.uiState.value.postRideSummary))
        runCurrent()
        assertEquals(rideId, loaded.single())
        assertEquals(ride, summary.uiState.value.ride)
        assertTrue(drain(vm).isEmpty())
    }

    @Test
    fun concurrentFinishesOnlyFinalizeOnce() = runTest {
        val vm = hud()
        vm.onIntent(start)
        runCurrent()
        val id = assertNotNull(vm.uiState.value.activeRideId)
        val release = CompletableDeferred<Unit>()
        coroutineScope {
            repeat(8) {
                launch(Dispatchers.Default) {
                    release.await()
                    vm.onIntent(ActiveRideHudIntent.FinishRide)
                }
            }
            release.complete(Unit)
        }
        runCurrent()
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
        assertEquals(listOf(ActiveRideHudEffect.RideStarted(id), ActiveRideHudEffect.EmptyRideDiscarded(id)), drain(vm))
    }

    @Test
    fun failedAndCancelledStartsCannotFinishTheNextSession() = runTest {
        val vm = hud()
        for (cancel in listOf(false, true)) {
            val opening = CompletableDeferred<Boolean>()
            recording.onStartRide = { opening.await() }
            vm.onIntent(start)
            runCurrent()
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            if (cancel) opening.cancel(CancellationException("Cancelled start")) else opening.complete(false)
            runCurrent()
            assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRideId)
            assertTrue(drain(vm).isEmpty())
        }
        recording.onStartRide = null
        vm.onIntent(start)
        runCurrent()
        assertEquals(3, recording.startRideCalls)
        assertEquals(0, recording.finalizeRideCalls)
        assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
        val id = assertNotNull(vm.uiState.value.activeRideId)
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        runCurrent()
        assertEquals(listOf(ActiveRideHudEffect.RideStarted(id), ActiveRideHudEffect.EmptyRideDiscarded(id)), drain(vm))
    }

    @Test
    fun onlyConfirmedOpenRideCanResumeAfterFinalizeThrows() = runTest {
        val status = CompletableDeferred<Boolean>()
        val queried = mutableListOf<UuidV7>()
        val port = object : RecordingPort by recording, RecordingSessionStatusPort {
            override suspend fun isSessionOpen(rideId: UuidV7): Boolean {
                queried.add(rideId)
                return status.await()
            }
        }
        val vm = hud(port)
        vm.onIntent(start)
        runCurrent()
        val id = assertNotNull(vm.uiState.value.activeRideId)
        recording.onFinalizeRide = { error("Before close") }
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        runCurrent()
        assertEquals(listOf(id), queried)
        vm.onIntent(ActiveRideHudIntent.ResumeRide)
        vm.onIntent(fix)
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        vm.onIntent(start)
        runCurrent()
        assertEquals(RideRecordingPhase.FINALIZING, vm.uiState.value.phase)
        assertEquals(0, recording.appendFixCalls)
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(1, recording.startRideCalls)
        status.complete(recording.isSessionOpen(id))
        runCurrent()
        assertFalse(vm.uiState.value.isSavePending)
        vm.onIntent(ActiveRideHudIntent.ResumeRide)
        vm.onIntent(fix)
        runCurrent()
        assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
        assertEquals(1, recording.appendFixCalls)
    }

    @Test
    fun missingSessionStatusAllowsOnlySaveRetry() = runTest {
        verifySaveOnly(object : RecordingPort by recording {})
    }

    @Test
    fun failedSessionStatusAllowsOnlySaveRetry() = runTest {
        verifySaveOnly(object : RecordingPort by recording, RecordingSessionStatusPort {
            override suspend fun isSessionOpen(rideId: UuidV7): Boolean = error("Unknown session")
        })
    }

    @Test
    fun cancelledSessionStatusPropagatesAndReleasesFinishGate() = runTest {
        var queryJob: Job? = null
        verifySaveOnly(object : RecordingPort by recording, RecordingSessionStatusPort {
            override suspend fun isSessionOpen(rideId: UuidV7): Boolean {
                queryJob = currentCoroutineContext().job
                throw CancellationException("Status cancelled")
            }
        })
        assertTrue(assertNotNull(queryJob).isCancelled)
    }

    private suspend fun TestScope.verifySaveOnly(port: RecordingPort) {
        val vm = hud(port)
        vm.onIntent(start)
        vm.onIntent(fix)
        runCurrent()
        val id = assertNotNull(vm.uiState.value.activeRideId)
        recording.onFinalizeRide = { error("Uncertain close") }
        repeat(2) {
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            runCurrent()
            assertTrue(vm.uiState.value.isSavePending)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            vm.onIntent(fix)
            runCurrent()
            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertFalse(vm.uiState.value.gpsListeningRequired)
            assertEquals(1, recording.appendFixCalls)
            assertTrue(storage.rides.isEmpty())
        }
        assertEquals(listOf(ActiveRideHudEffect.RideStarted(id)), drain(vm))
        recording.onFinalizeRide = null
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        runCurrent()
        val ride = assertNotNull(storage.rides[id])
        assertEquals(start.bikeId, ride.bikeId)
        assertEquals(listOf(fix.point), ride.track?.allPoints)
        assertEquals(1, storage.ingestRideCalls)
        assertEquals(listOf(ActiveRideHudEffect.RideFinalized(ride)), drain(vm))
        vm.onIntent(start)
        runCurrent()
        assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
        assertTrue(vm.uiState.value.activeRideId != id)
        assertFalse(vm.uiState.value.isSavePending)
    }

    @Test
    fun failedSaveLeavesSameRidePausedUntilExplicitFinish() = runTest {
        val vm = hud()
        storage.onIngestRide = { error("Storage unavailable") }
        launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.first { it.phase == RideRecordingPhase.RECORDING }
            vm.onIntent(fix)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
        }
        vm.onIntent(start)
        runCurrent()
        val id = assertNotNull(vm.uiState.value.activeRideId)
        assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
        val failure = assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isSavePending)
        assertFalse(vm.uiState.value.gpsListeningRequired)
        vm.onIntent(ActiveRideHudIntent.ResumeRide)
        vm.onIntent(fix.copy(point = fix.point.copy(timestampMs = clock.currentMs + 2_000L)))
        runCurrent()
        assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
        assertEquals(failure, vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.gpsListeningRequired)
        assertEquals(1, recording.appendFixCalls)
        assertTrue(storage.rides.isEmpty())
        assertEquals(listOf(ActiveRideHudEffect.RideStarted(id)), drain(vm))
        storage.onIngestRide = null
        vm.onIntent(ActiveRideHudIntent.FinishRide)
        runCurrent()
        val ride = assertNotNull(storage.rides[id])
        assertFalse(vm.uiState.value.isSavePending)
        assertEquals(start.bikeId, ride.bikeId)
        assertEquals(listOf(fix.point), ride.track?.allPoints)
        assertEquals(1, storage.ingestRideCalls)
        assertEquals(listOf(ActiveRideHudEffect.RideFinalized(ride)), drain(vm))
        vm.onIntent(start)
        runCurrent()
        assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
        assertTrue(id != vm.uiState.value.activeRideId)
        assertEquals(2, recording.finalizeRideCalls)
    }
}
