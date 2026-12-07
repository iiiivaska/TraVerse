package com.traverse.presentation.summary

import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.privacy.PrivacyZonePolicy
import com.traverse.presentation.testsupport.FakeCircleClipperPort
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
class PostRideSummaryViewModelTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)
    private val rideId = UuidV7.generate(1_700_000_010_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hex1 = HexId(0x8a2830828107fffL)
    private val hex2 = HexId(0x8a283082810ffffL)

    private fun sampleRide(
        source: SourceProvider = SourceProvider.NATIVE_GPS,
        integrity: IntegrityFlag = IntegrityFlag.CLEAN,
        quarantinedSegment: Boolean = false,
    ): Ride {
        val track = Track(
            id = UuidV7.generate(1_700_000_011_000L),
            rideId = rideId,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(47.3769, 8.5417, 1_700_000_010_000L),
                        TrackPoint(47.3800, 8.5500, 1_700_000_020_000L),
                        TrackPoint(47.3900, 8.5600, 1_700_000_030_000L),
                    ),
                    suspectedMotorized = quarantinedSegment,
                ),
            ),
        )
        return Ride(
            id = rideId,
            riderId = riderId,
            startedAtMs = 1_700_000_010_000L,
            endedAtMs = 1_700_000_040_000L,
            distanceMeters = 4_200.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1, hex2),
            track = track,
            provenance = RideProvenance(sourceProvider = source, integrityFlag = integrity),
        )
    }

    @Test
    fun loadAndPrepareExportPreviewAppliesPrivacyZoneClippingBeforeShare() = runTest {
        val storage = FakeStoragePort()
        storage.saveRide(sampleRide())
        val homeZone = PrivacyZonePolicy.createZone(
            id = UuidV7.generate(1_699_000_000_000L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 47.3769,
            centerLonDeg = 8.5417,
            radiusMeters = 500.0,
            createdAtMs = 1_699_000_000_000L,
            random = Random(3),
        )
        storage.savePrivacyZone(homeZone)
        val clipper = FakeCircleClipperPort()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, clipper, FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.activePrivacyZoneCount)
            assertTrue(vm.uiState.value.isSocialShareEligible)
            assertEquals(IntegrityFlag.CLEAN, vm.uiState.value.integrityFlag)

            vm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 99L, forSocialShare = true))
            advanceUntilIdle()

            val preview = vm.uiState.value.exportPreview
            assertNotNull(preview)
            assertEquals(1, clipper.clipCalls)
            assertEquals(listOf(homeZone.id), preview.appliedZoneIds)
            assertEquals(100.0, preview.appliedTrimMeters, 1e-6)
            assertEquals(1, preview.maskedHexIds.size)

            val effect = async { vm.effects.first() }
            vm.onIntent(PostRideSummaryIntent.ConfirmExport)
            advanceUntilIdle()
            assertEquals(PostRideSummaryEffect.ExportReady(preview), effect.await())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun overridesQuarantinedDescentAndPersistsUpdatedIntegrityFlag() = runTest {
        val storage = FakeStoragePort()
        storage.saveRide(
            sampleRide(
                integrity = IntegrityFlag.TRIMMED_MOTORIZED,
                quarantinedSegment = true,
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, vm.uiState.value.integrityFlag)
            assertEquals(1, vm.uiState.value.quarantinedSegmentCount)
            assertTrue(vm.uiState.value.canOverrideDescent)

            vm.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()

            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, vm.uiState.value.integrityFlag)
            assertEquals(0, vm.uiState.value.quarantinedSegmentCount)
            assertFalse(vm.uiState.value.canOverrideDescent)
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, storage.getRideById(rideId)?.provenance?.integrityFlag)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun blocksSocialShareForAppleHealthKitRidesPerApple513() = runTest {
        val storage = FakeStoragePort()
        storage.saveRide(sampleRide(source = SourceProvider.APPLE_HEALTHKIT))
        val clipper = FakeCircleClipperPort()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, clipper, FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isSocialShareEligible)
            val blocked = async { vm.effects.first() }
            vm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 7L, forSocialShare = true))
            advanceUntilIdle()

            assertEquals(PostRideSummaryEffect.ShareBlockedHealthKit, blocked.await())
            assertNull(vm.uiState.value.exportPreview)
            assertEquals(0, clipper.clipCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionPropagatesWithoutSettingErrorMessage() = runTest {
        val storage = FakeStoragePort().apply {
            onGetRideById = { throw CancellationException("cancelled") }
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            assertNull(vm.uiState.value.errorMessage)
            assertFalse(vm.uiState.value.isLoading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loadingAnotherRideOrClearingPreviewDiscardsInFlightExportPreview() = runTest {
        val rideBId = UuidV7.generate(1_700_000_099_000L)
        val rideA = sampleRide()
        val rideB = sampleRide().copy(
            id = rideBId,
            track = sampleRide().track!!.copy(rideId = rideBId),
        )
        val zonesGate = CompletableDeferred<Unit>()
        var blockNextZonesRead = false
        val storage = FakeStoragePort().apply {
            onGetAllPrivacyZones = {
                if (blockNextZonesRead) {
                    blockNextZonesRead = false
                    zonesGate.await()
                }
            }
        }
        storage.saveRide(rideA)
        storage.saveRide(rideB)

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideA.id))
            advanceUntilIdle()

            blockNextZonesRead = true
            vm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 11L, forSocialShare = true))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isPreparingExport)

            vm.onIntent(PostRideSummaryIntent.LoadRide(rideB.id))
            zonesGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(rideB.id, vm.uiState.value.ride?.id)
            assertNull(vm.uiState.value.exportPreview)
            assertFalse(vm.uiState.value.isPreparingExport)

            val clearGate = CompletableDeferred<Unit>()
            storage.onGetAllPrivacyZones = { clearGate.await() }
            vm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 22L, forSocialShare = true))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isPreparingExport)

            vm.onIntent(PostRideSummaryIntent.ClearExportPreview)
            clearGate.complete(Unit)
            advanceUntilIdle()

            assertNull(vm.uiState.value.exportPreview)
            assertFalse(vm.uiState.value.isPreparingExport)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun overrideQuarantinedDescentDiscardsUiUpdateAfterSwitchingToAnotherRide() = runTest {
        val rideBId = UuidV7.generate(1_700_000_099_000L)
        val rideA = sampleRide(
            source = SourceProvider.NATIVE_GPS,
            integrity = IntegrityFlag.TRIMMED_MOTORIZED,
            quarantinedSegment = true,
        )
        val rideB = sampleRide(
            source = SourceProvider.APPLE_HEALTHKIT,
            integrity = IntegrityFlag.CLEAN,
            quarantinedSegment = false,
        ).copy(
            id = rideBId,
            track = sampleRide().track!!.copy(rideId = rideBId),
        )
        val saveGate = CompletableDeferred<Unit>()
        var blockNextSave = false
        val storage = FakeStoragePort().apply {
            onIngestRide = {
                if (blockNextSave) {
                    blockNextSave = false
                    saveGate.await()
                }
            }
        }
        storage.saveRide(rideA)
        storage.saveRide(rideB)

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideA.id))
            advanceUntilIdle()

            blockNextSave = true
            vm.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            testScheduler.runCurrent()

            vm.onIntent(PostRideSummaryIntent.LoadRide(rideB.id))
            saveGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(rideB.id, vm.uiState.value.ride?.id)
            assertFalse(vm.uiState.value.isSocialShareEligible)
            assertEquals(IntegrityFlag.CLEAN, vm.uiState.value.integrityFlag)
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, storage.getRideById(rideA.id)?.provenance?.integrityFlag)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun overrideQuarantinedDescentRestoresQuarantinedSegmentHexesIntoPersistedRide() = runTest {
        val hexQuarantined = HexId(0x8a2830828117fffL)
        val storage = FakeStoragePort()
        val rideWithQuarantined = sampleRide(
            integrity = IntegrityFlag.TRIMMED_MOTORIZED,
            quarantinedSegment = true,
        ).copy(distanceMeters = 0.0, unlockedHexIds = setOf(hex1))
        storage.saveRide(rideWithQuarantined)

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(
                storagePort = storage,
                circleClipper = FakeCircleClipperPort(),
                redactor = FakeRedactorPort(),
                scope = scope,
                trackHexResolver = TrackHexResolverPort { segments ->
                    if (segments.isNotEmpty()) setOf(hexQuarantined) else emptySet()
                },
            )
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()

            vm.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()

            val persisted = assertNotNull(storage.getRideById(rideId))
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, persisted.provenance.integrityFlag)
            assertEquals(setOf(hex1, hexQuarantined), persisted.unlockedHexIds)
            assertEquals(setOf(hex1, hexQuarantined), vm.uiState.value.ride?.unlockedHexIds)
            assertTrue(persisted.distanceMeters > 1_500.0)
            assertEquals(persisted.distanceMeters, vm.uiState.value.ride?.distanceMeters ?: 0.0, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun prepareExportPreviewIsBlockedWhileSwitchingToAnotherRide() = runTest {
        val rideBId = UuidV7.generate(1_700_000_099_000L)
        val rideA = sampleRide()
        val rideB = sampleRide().copy(
            id = rideBId,
            track = sampleRide().track!!.copy(rideId = rideBId),
        )
        val loadBGate = CompletableDeferred<Unit>()
        val storage = FakeStoragePort().apply {
            onGetRideById = { id ->
                if (id == rideBId) loadBGate.await()
            }
        }
        storage.saveRide(rideA)
        storage.saveRide(rideB)
        val clipper = FakeCircleClipperPort()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = PostRideSummaryViewModel(storage, clipper, FakeRedactorPort(), scope)
            vm.onIntent(PostRideSummaryIntent.LoadRide(rideA.id))
            advanceUntilIdle()

            vm.onIntent(PostRideSummaryIntent.LoadRide(rideB.id))
            testScheduler.runCurrent()

            vm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 55L, forSocialShare = true))
            testScheduler.runCurrent()
            assertEquals(0, clipper.clipCalls)
            assertNull(vm.uiState.value.exportPreview)

            loadBGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(rideB.id, vm.uiState.value.ride?.id)
            assertNull(vm.uiState.value.exportPreview)
        } finally {
            scope.cancel()
        }
    }
}
