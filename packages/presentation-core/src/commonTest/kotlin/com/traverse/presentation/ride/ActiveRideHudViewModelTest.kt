package com.traverse.presentation.ride

import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Route
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveRideHudViewModelTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hexA = HexId(0x8a2830828107fffL)
    private val hexB = HexId(0x8a283082810ffffL)

    @Test
    fun indexedStartRejectsClosedProofAndChangesDuringWalThenAcceptsUnchangedRetry() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val gate = CompletableDeferred<Boolean>()
        val recording = FakeRecordingPort().apply { onStartRide = { gate.await() } }
        val vm = ActiveRideHudViewModel(
            recordingPort = recording, storagePort = FakeStoragePort(), entitlementEngine = EntitlementEngine(clock),
            clock = clock, idGenerator = UuidV7Generator(clock, Random(42)), redactor = FakeRedactorPort(), scope = backgroundScope,
        )
        val intent = ActiveRideHudIntent.StartRide(
            riderId = riderId,
            navigationRoute = Route(id = riderId, name = "Synthetic", encodedPolyline = "????", distanceMeters = 100.0, createdAtMs = 0),
        )
        var current = false
        assertFalse(vm.startIndexedRide(intent) { current })
        assertEquals(0, recording.startRideCalls)
        current = true
        val attempt = async { vm.startIndexedRide(intent) { current } }
        testScheduler.runCurrent()
        assertEquals(1, recording.startRideCalls)
        current = false
        gate.complete(true)
        assertFalse(attempt.await())
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
        current = true
        assertTrue(vm.startIndexedRide(intent) { current })
        assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
    }

    @Test
    fun indexedStartCancellationDuringWalCannotAttachGuidance() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val gate = CompletableDeferred<Boolean>()
        val recording = FakeRecordingPort().apply { onStartRide = { gate.await() } }
        val vm = ActiveRideHudViewModel(
            recordingPort = recording, storagePort = FakeStoragePort(), entitlementEngine = EntitlementEngine(clock),
            clock = clock, idGenerator = UuidV7Generator(clock, Random(42)), redactor = FakeRedactorPort(), scope = backgroundScope,
        )
        val intent = ActiveRideHudIntent.StartRide(
            riderId = riderId,
            navigationRoute = Route(id = riderId, name = "Synthetic", encodedPolyline = "????", distanceMeters = 100.0, createdAtMs = 0),
        )
        val attempt = async { vm.startIndexedRide(intent) { true } }
        testScheduler.runCurrent()
        assertEquals(1, recording.startRideCalls)
        attempt.cancel()
        attempt.join()
        gate.complete(true)
        testScheduler.runCurrent()
        assertEquals(1, recording.finalizeRideCalls)
        assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
    }

    @Test
    fun fullLifecycleRecordsFixesHandlesPauseGapAndPersistsRide() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(42)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            val bikeId = UuidV7.generate(1_699_000_000_000L)
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)

            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            clock.advanceBy(10_000L)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3779, 8.5417, timestampMs = clock.currentMs, speedMps = 7.0),
                    discoveredHexId = hexB,
                ),
            )
            advanceUntilIdle()

            val distanceBeforePause = vm.uiState.value.distanceMeters
            assertTrue(distanceBeforePause > 100.0 && distanceBeforePause < 120.0)
            assertEquals(2, vm.uiState.value.confirmedFixCount)
            assertEquals(2, vm.uiState.value.newHexCount)

            vm.onIntent(ActiveRideHudIntent.PauseRide)
            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertEquals(0.0, vm.uiState.value.currentSpeedMps)

            clock.advanceBy(60_000L)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)

            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3900, 8.5417, timestampMs = clock.currentMs, speedMps = 5.0),
                    discoveredHexId = hexB,
                ),
            )
            advanceUntilIdle()

            assertEquals(distanceBeforePause, vm.uiState.value.distanceMeters, 1e-6)
            assertEquals(3, vm.uiState.value.confirmedFixCount)

            clock.advanceBy(5_000L)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            val savedRide = vm.uiState.value.completedRide
            assertNotNull(savedRide)
            assertEquals(bikeId, savedRide.bikeId)
            assertEquals(setOf(hexA, hexB), savedRide.unlockedHexIds)
            assertEquals(1, storage.rides.size)
            assertEquals(1, recording.finalizeRideCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rapidDoubleTapStartAndFinishAreIdempotent() = runTest {
        val startGate = CompletableDeferred<Boolean>()
        val finalizeGate = CompletableDeferred<Unit>()
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort().apply {
            onStartRide = { startGate.await() }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(7)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            startGate.complete(true)
            advanceUntilIdle()

            assertEquals(1, recording.startRideCalls)
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)

            val recordedFix = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 5.0)
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = recordedFix,
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()

            recording.onFinalizeRide = { id ->
                finalizeGate.await()
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = id,
                    segments = listOf(TrackSegment(index = 0, points = listOf(recordedFix))),
                )
            }
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            finalizeGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, recording.finalizeRideCalls)
            assertEquals(1, storage.ingestRideCalls)
            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun subscriptionExpiryMidRideDoesNotInterruptRecordingAndAppliesAfterFinish() = runTest {
        val startMs = 1_700_000_000_000L
        val clock = FakeClock(startMs)
        val storage = FakeStoragePort().apply {
            entitlementState = PersistedEntitlementState(
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = startMs + EntitlementEngine.DAY_MS,
                lastVerifiedOnlineEpochMs = startMs,
                maxSeenWallClockMs = startMs,
                activeAccountId = "acct-1",
            )
        }
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(11)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)

            clock.advanceBy(16L * EntitlementEngine.DAY_MS)
            vm.onIntent(
                ActiveRideHudIntent.EvaluateEntitlement(
                    remote = RemoteEntitlementSnapshot(
                        accountId = "acct-1",
                        isOnlineVerification = true,
                        planType = PlanType.NONE,
                    ),
                ),
            )
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
            assertEquals(AccessState.PRO_OFFLINE_GRACE, vm.uiState.value.accessState)
            assertTrue(vm.uiState.value.isMidRideEntitlementProtected)

            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            assertNotNull(vm.uiState.value.completedRide)
            assertEquals(AccessState.FREE, vm.uiState.value.accessState)
            assertFalse(vm.uiState.value.isMidRideEntitlementProtected)
            assertTrue(storage.entitlementState.downgradeAppliedWhileIdle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun systemInterruptionPreservesConfirmedPointsAndDoesNotLoseTrack() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(9)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertEquals(1, vm.uiState.value.gapRecoveryCount)
            assertEquals(1, vm.uiState.value.confirmedFixCount)
            assertNotNull(vm.uiState.value.activeRideId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionPropagatesWithoutSettingErrorMessage() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val recording = FakeRecordingPort().apply {
            onStartRide = { throw CancellationException("cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = FakeStoragePort(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(5)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
            assertNull(vm.uiState.value.errorMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationDuringFinalizeRestoresPausedPhaseWithoutLosingRide() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { throw CancellationException("finalize cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = FakeStoragePort(),
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(6)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertNotNull(vm.uiState.value.activeRideId)
            assertEquals(1, vm.uiState.value.confirmedFixCount)
            assertNull(vm.uiState.value.errorMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun queuedFixesBeforeFinishRideAreFlushedIntoFinalizedTrackAndMetrics() = runTest {
        val walGate = CompletableDeferred<Boolean>()
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        var fixIndex = 0
        val recording = FakeRecordingPort().apply {
            onAppendFix = { _, _ ->
                if (fixIndex++ == 0) walGate.await() else true
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(31)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
            val p2 = TrackPoint(47.3779, 8.5417, timestampMs = clock.currentMs + 10_000L, speedMps = 6.0)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexB))
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            vm.onIntent(ActiveRideHudIntent.FinishRide)

            walGate.complete(true)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            assertEquals(2, vm.uiState.value.confirmedFixCount)
            assertEquals(1, recording.finalizeRideCalls)
            val ride = assertNotNull(vm.uiState.value.completedRide)
            assertEquals(setOf(hexA, hexB), ride.unlockedHexIds)
            assertTrue(ride.distanceMeters > 100.0)
            assertEquals(listOf(p1, p2), ride.track?.allPoints)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun systemInterruptionAndPauseSplitFinalizedTrackIntoSeparateSegments() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(32)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
            val p2 = TrackPoint(47.3900, 8.5417, timestampMs = clock.currentMs + 60_000L, speedMps = 6.0)
            val p3 = TrackPoint(47.4050, 8.5417, timestampMs = clock.currentMs + 120_000L, speedMps = 6.0)

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexB))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.PauseRide)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p3, discoveredHexId = hexB))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val segments = assertNotNull(vm.uiState.value.completedRide?.track?.segments)
            assertEquals(3, segments.size)
            assertEquals(listOf(p1), segments[0].points)
            assertEquals(listOf(p2), segments[1].points)
            assertEquals(listOf(p3), segments[2].points)
            assertEquals(0.0, vm.uiState.value.distanceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pauseAndResumeDuringSuspendedWalAppendKeepsGapOnFirstPostResumeFix() = runTest {
        val walGate = CompletableDeferred<Boolean>()
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        var appendCount = 0
        val recording = FakeRecordingPort().apply {
            onAppendFix = { _, _ ->
                if (appendCount++ == 0) walGate.await() else true
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(39)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
            val p2 = TrackPoint(47.4100, 8.5417, timestampMs = clock.currentMs + 60_000L, speedMps = 6.0)

            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            testScheduler.runCurrent()

            vm.onIntent(ActiveRideHudIntent.PauseRide)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexB))

            walGate.complete(true)
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val segments = assertNotNull(vm.uiState.value.completedRide?.track?.segments)
            assertEquals(2, segments.size)
            assertEquals(listOf(p1), segments[0].points)
            assertEquals(listOf(p2), segments[1].points)
            assertEquals(0.0, vm.uiState.value.distanceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeReturningNullTrackWithConfirmedFixesKeepsRidePausedForRecovery() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { null }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(41)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 5.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertNull(vm.uiState.value.completedRide)
            assertNotNull(vm.uiState.value.errorMessage)
            assertEquals(0, storage.rides.size)
            assertEquals(1, vm.uiState.value.confirmedFixCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeExcludesMotorizedSegmentHexesAndSetsTrimmedMotorizedFlag() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val pClean = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
        val pMotorized = TrackPoint(47.3900, 8.5417, timestampMs = clock.currentMs + 10_000L, speedMps = 25.0)
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = rideId,
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(pClean), suspectedMotorized = false),
                        TrackSegment(index = 1, points = listOf(pMotorized), suspectedMotorized = true),
                    ),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(42)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = pClean, discoveredHexId = hexA, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = pMotorized, discoveredHexId = hexB))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride = assertNotNull(vm.uiState.value.completedRide)
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, ride.provenance.integrityFlag)
            assertEquals(setOf(hexA), ride.unlockedHexIds)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeResolvesStartH3Res8ViaResolverAndRejectsMissingStartCell() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val resolvedRes8 = HexId(0x8828308283fffffL)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vmWithoutResolver = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(43)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vmWithoutResolver.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vmWithoutResolver.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs),
                    discoveredHexId = hexA,
                    startH3Res8 = null,
                ),
            )
            advanceUntilIdle()

            vmWithoutResolver.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.PAUSED, vmWithoutResolver.uiState.value.phase)
            assertEquals(0, storage.rides.size)

            val vmWithResolver = ActiveRideHudViewModel(
                recordingPort = FakeRecordingPort(),
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(44)),
                redactor = FakeRedactorPort(),
                scope = scope,
                startCellResolver = StartCellResolverPort { resolvedRes8 },
            )
            vmWithResolver.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vmWithResolver.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs),
                    discoveredHexId = hexA,
                    startH3Res8 = null,
                ),
            )
            advanceUntilIdle()

            vmWithResolver.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            val ride = assertNotNull(vmWithResolver.uiState.value.completedRide)
            assertEquals(resolvedRes8, ride.startH3Res8)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeRecomputesDistanceFromFinalTrackSegmentsExcludingGpsTeleportJump() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
        val p2 = TrackPoint(47.3779, 8.5417, timestampMs = clock.currentMs + 10_000L, speedMps = 6.0)
        val pJump = TrackPoint(47.4500, 8.5417, timestampMs = clock.currentMs + 20_000L, speedMps = 6.0)
        val p3 = TrackPoint(47.4510, 8.5417, timestampMs = clock.currentMs + 30_000L, speedMps = 6.0)
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = rideId,
                    segments = listOf(
                        TrackSegment(index = 0, points = listOf(p1, p2)),
                        TrackSegment(index = 1, points = listOf(pJump, p3)),
                    ),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(45)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexA))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = pJump, discoveredHexId = hexB))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p3, discoveredHexId = hexB))
            advanceUntilIdle()

            assertTrue(vm.uiState.value.distanceMeters > 8_000.0)

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride = assertNotNull(vm.uiState.value.completedRide)
            assertTrue(ride.distanceMeters > 200.0 && ride.distanceMeters < 240.0)
            assertEquals(ride.distanceMeters, vm.uiState.value.distanceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finishEmptyRideWithZeroFixesReturnsCleanlyToIdleWithoutPersistingRide() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(46)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            val startedId = assertNotNull(vm.uiState.value.activeRideId)
            assertEquals(ActiveRideHudEffect.RideStarted(startedId), vm.effects.first())

            val discardedEffect = async { vm.effects.first() }
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRideId)
            assertNull(vm.uiState.value.errorMessage)
            assertEquals(0, storage.rides.size)
            assertEquals(ActiveRideHudEffect.EmptyRideDiscarded(startedId), discardedEffect.await())

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, vm.uiState.value.phase)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun filteredFirstPostResumePointStillSplitsTrackAtNextSurvivingPoint() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
        val p2DroppedByAntiCheat = TrackPoint(47.3900, 8.5417, timestampMs = clock.currentMs + 60_000L, horizontalAccuracyMeters = 80.0)
        val p3Surviving = TrackPoint(47.3910, 8.5417, timestampMs = clock.currentMs + 65_000L, speedMps = 6.0)
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = rideId,
                    segments = listOf(TrackSegment(index = 0, points = listOf(p1, p3Surviving))),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(47)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2DroppedByAntiCheat, discoveredHexId = hexB))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p3Surviving, discoveredHexId = hexB))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride = assertNotNull(vm.uiState.value.completedRide)
            val segments = assertNotNull(ride.track?.segments)
            assertEquals(2, segments.size)
            assertEquals(listOf(p1), segments[0].points)
            assertEquals(listOf(p3Surviving), segments[1].points)
            assertEquals(0.0, ride.distanceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeExcludesHexesFromDroppedLowAccuracyPointsAndUpdatesRestoredBikeOdometer() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val idGen = UuidV7Generator(clock, Random(48))
        val bikeId = idGen.next()
        val storage = FakeStoragePort().apply {
            saveBike(
                Bike(
                    id = bikeId,
                    name = "Restored Gravel",
                    isPrimary = true,
                    cumulativeDistanceMeters = 20_000.0,
                    createdAtMs = clock.currentMs - 10_000L,
                ),
            )
        }
        val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, speedMps = 6.0)
        val p2 = TrackPoint(47.3819, 8.5417, timestampMs = clock.currentMs + 30_000L, speedMps = 6.0)
        val pDropped = TrackPoint(47.3950, 8.5417, timestampMs = clock.currentMs + 35_000L, horizontalAccuracyMeters = 85.0)
        val hexDropped = HexId(0x8a2830828117fffL)
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = rideId,
                    segments = listOf(TrackSegment(index = 0, points = listOf(p1, p2), suspectedMotorized = false)),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexB))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = pDropped, discoveredHexId = hexDropped))
            advanceUntilIdle()

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride = assertNotNull(vm.uiState.value.completedRide)
            assertEquals(IntegrityFlag.CLEAN, ride.provenance.integrityFlag)
            assertEquals(setOf(hexA, hexB), ride.unlockedHexIds)
            assertEquals(20_000.0 + ride.distanceMeters, storage.getBikeById(bikeId)?.cumulativeDistanceMeters ?: 0.0, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun finalizeWithAllFixesFilteredOutByAntiCheatDiscardsEmptyRideCleanly() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort().apply {
            onFinalizeRide = { rideId ->
                Track(
                    id = UuidV7.generate(clock.currentMs),
                    rideId = rideId,
                    segments = emptyList(),
                )
            }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(49)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            val startedId = assertNotNull(vm.uiState.value.activeRideId)
            assertEquals(ActiveRideHudEffect.RideStarted(startedId), vm.effects.first())

            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs, horizontalAccuracyMeters = 90.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()

            val discarded = async { vm.effects.first() }
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.IDLE, vm.uiState.value.phase)
            assertNull(vm.uiState.value.activeRideId)
            assertNull(vm.uiState.value.errorMessage)
            assertEquals(0, storage.rides.size)
            assertEquals(ActiveRideHudEffect.EmptyRideDiscarded(startedId), discarded.await())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun repeatedWalAppendRejectionsWithoutEffectCollectorNeverDeadlockRecordingOrFinish() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort().apply { appendResult = false }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(50)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            repeat(100) { i ->
                vm.onIntent(
                    ActiveRideHudIntent.RecordFix(
                        point = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs + i * 1_000L),
                        discoveredHexId = hexA,
                        startH3Res8 = startRes8,
                    ),
                )
            }
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.confirmedFixCount)
            assertNotNull(vm.uiState.value.errorMessage)

            recording.appendResult = true
            vm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3780, 8.5417, timestampMs = clock.currentMs + 200_000L),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            assertEquals(1, vm.uiState.value.confirmedFixCount)
            assertNotNull(vm.uiState.value.completedRide)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedFinalizationAdvancesSegmentEpochSoResumedRideSplitsCleanly() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = EntitlementEngine(clock),
                clock = clock,
                idGenerator = UuidV7Generator(clock, Random(51)),
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()

            val p1 = TrackPoint(47.3769, 8.5417, timestampMs = clock.currentMs)
            val p2 = TrackPoint(47.3774, 8.5417, timestampMs = clock.currentMs + 10_000L)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p1, discoveredHexId = hexA, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p2, discoveredHexId = hexA, startH3Res8 = startRes8))
            advanceUntilIdle()

            recording.onFinalizeRide = { throw IllegalStateException("Transient WAL flush failure") }
            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.PAUSED, vm.uiState.value.phase)
            assertNotNull(vm.uiState.value.errorMessage)
            assertEquals(0, storage.rides.size)

            recording.onFinalizeRide = null
            vm.onIntent(ActiveRideHudIntent.ResumeRide)
            // 100 m movement during failed finalization pause (< 300 m anti-cheat threshold)
            val p3 = TrackPoint(47.3783, 8.5417, timestampMs = clock.currentMs + 60_000L)
            val p4 = TrackPoint(47.3788, 8.5417, timestampMs = clock.currentMs + 70_000L)
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p3, discoveredHexId = hexB, startH3Res8 = startRes8))
            vm.onIntent(ActiveRideHudIntent.RecordFix(point = p4, discoveredHexId = hexB, startH3Res8 = startRes8))
            advanceUntilIdle()

            val expectedDistance = GeoMath.haversineMeters(p1, p2) + GeoMath.haversineMeters(p3, p4)
            assertEquals(expectedDistance, vm.uiState.value.distanceMeters, 1e-3)

            vm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, vm.uiState.value.phase)
            val completed = vm.uiState.value.completedRide
            assertNotNull(completed)
            val track = completed.track
            assertNotNull(track)
            assertEquals(2, track.segments.size)
            assertEquals(listOf(p1, p2), track.segments[0].points)
            assertEquals(listOf(p3, p4), track.segments[1].points)
            assertEquals(expectedDistance, completed.distanceMeters, 1e-3)
        } finally {
            scope.cancel()
        }
    }
}
