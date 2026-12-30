package com.traverse.presentation.ride

import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.HexId
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class OrderedRideFixesTest {
    private class LastInFirstOut : CoroutineDispatcher() {
        private val jobs = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            jobs.addLast(block)
        }

        fun drain() {
            while (jobs.isNotEmpty()) jobs.removeLast().run()
        }
    }

    @Test
    fun finishCannotOvertakeEarlierFixesEvenWhenDispatchedFirst() = runTest {
        verifyOrder(LastInFirstOut(), 0)
    }

    @Test
    fun defaultDispatcherPreservesBurstsFromFirstRecording() = runTest {
        repeat(100) { verifyOrder(Dispatchers.Default, it) }
    }

    @Test
    fun fixesFromRejectedStartCannotReachNextRide() = runTest {
        val dispatcher = LastInFirstOut()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val clock = FakeClock()
        val ids = UuidV7Generator(clock, Random(0))
        val recording = FakeRecordingPort()
        val vm = ActiveRideHudViewModel(recording, FakeStoragePort(), EntitlementEngine(clock), clock, ids, FakeRedactorPort(), scope)
        val start = ActiveRideHudIntent.StartRide(riderId = ids.next())
        try {
            recording.startResult = false
            vm.onIntent(start)
            vm.onIntent(ActiveRideHudIntent.RecordFix(TrackPoint(47.0, 8.0, timestampMs = clock.currentMs)))
            dispatcher.drain()
            assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
            recording.startResult = true
            vm.onIntent(start)
            dispatcher.drain()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
            assertEquals(0, recording.appendFixCalls)
            assertEquals(0, recording.finalizeRideCalls)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun TestScope.verifyOrder(dispatcher: CoroutineDispatcher, seed: Int) {
        val clock = FakeClock()
        val ids = UuidV7Generator(clock, Random(seed))
        val start = ActiveRideHudIntent.StartRide(riderId = ids.next(), bikeId = ids.next())
        val recording = FakeRecordingPort()
        val storage = FakeStoragePort()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val vm = ActiveRideHudViewModel(recording, storage, EntitlementEngine(clock), clock, ids, FakeRedactorPort(), scope)
        val points = List(4) { i -> TrackPoint(47.0, 8.0 + i * 0.00012, timestampMs = clock.currentMs + i * 2_000L) }
        val appended = mutableListOf<TrackPoint>()
        recording.onAppendFix = { _, point -> appended.add(point) }
        fun submit(point: TrackPoint) {
            vm.onIntent(ActiveRideHudIntent.RecordFix(point, startH3Res8 = HexId(0x8828308281fffffL)))
        }
        try {
            var id: UuidV7? = null
            val observer = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                id = vm.uiState.first { it.phase == RideRecordingPhase.RECORDING }.activeRideId
                points.forEach(::submit)
                vm.onIntent(ActiveRideHudIntent.FinishRide)
                submit(TrackPoint(47.0, 8.001, timestampMs = clock.currentMs + 10_000L))
                vm.onIntent(ActiveRideHudIntent.FinishRide)
            }
            vm.onIntent(start)
            if (dispatcher is LastInFirstOut) dispatcher.drain()
            observer.join()
            scope.coroutineContext.job.children.toList().joinAll()

            assertEquals(points, appended)
            assertEquals(1, recording.finalizeRideCalls)
            assertEquals(1, storage.ingestRideCalls)
            val ride = assertNotNull(storage.rides[assertNotNull(id)])
            assertEquals(points, ride.track?.allPoints)
            assertEquals(start.bikeId, ride.bikeId)
            val events = mutableListOf<ActiveRideHudEffect>()
            val collector = launch { vm.effects.collect { events.add(it) } }
            runCurrent()
            collector.cancelAndJoin()
            assertEquals(listOf(ActiveRideHudEffect.RideStarted(ride.id), ActiveRideHudEffect.RideFinalized(ride)), events)
            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
        } finally {
            scope.cancel()
        }
    }
}
