package com.traverse.presentation.timelapse

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Hex
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.AtlasTimeLapseEngine
import com.traverse.domain.territory.TimeLapsePlaybackSpeed
import com.traverse.domain.territory.TimeLapseScope
import com.traverse.domain.timelapse.TimeLapseVideoExportPlan
import com.traverse.domain.timelapse.TimeLapseVideoResolution
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AtlasTimeLapseViewModelTest {
    private val riderId = UuidV7.generate(1_765_200_000_000L)
    private val dayMs = 86_400_000L
    private val baseEpoch = 1_750_000_000_000L

    private fun hex(idx: Int): HexId = HexId(0x8a11aa688007fffL + idx.toLong())

    private fun ride(
        idx: Int,
        endedAtMs: Long,
        hexIds: Set<HexId>,
        sourceProvider: SourceProvider = SourceProvider.NATIVE_GPS,
        distanceMeters: Double = 5_000.0,
    ): Ride = Ride(
        id = UuidV7.generate(endedAtMs - 1_000L + idx.toLong()),
        riderId = riderId,
        startedAtMs = endedAtMs - 3_600_000L,
        endedAtMs = endedAtMs,
        distanceMeters = distanceMeters,
        startH3Res8 = HexId(0x8828308281fffffL),
        unlockedHexIds = hexIds,
        provenance = RideProvenance(sourceProvider = sourceProvider),
    )

    private class GraduatedHexStoragePort : FakeStoragePort() {
        var shareSafeHexOverride: Set<Hex>? = null

        override suspend fun getShareSafeUnlockedHexes(): Set<Hex> =
            shareSafeHexOverride ?: super.getShareSafeUnlockedHexes()
    }

    @Test
    fun constructionDoesNotAutoLaunchStorageReads() = runTest {
        var reads = 0
        val storage = FakeStoragePort().apply { onGetLiveUnlockedHexes = { reads++ } }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            advanceUntilIdle()
            assertEquals(0, reads)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reduceMotionStartsPausedAtFinalKeyframeAndStepsAt2HzWhileNormalPlaysAt15Fps() = runTest {
        val storage = FakeStoragePort()
        // 150 chronological rides so 1x normal playback targets 10_000 / 150 = 66 ms (~15 FPS)
        for (i in 0 until 150) {
            storage.saveRide(
                ride(
                    idx = i,
                    endedAtMs = baseEpoch + i.toLong() * dayMs,
                    hexIds = setOf(hex(i + 1)),
                    distanceMeters = 3_000.0,
                ),
            )
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            // 1. Reduce Motion ON: autoPlay = false, starts paused at final keyframe (149), 500 ms (2 Hz)
            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
            runCurrent()
            assertFalse(vm.uiState.value.isLoading)
            assertFalse(vm.uiState.value.isPlaying)
            assertTrue(vm.uiState.value.reduceMotionEnabled)
            assertEquals(150, vm.uiState.value.keyframeCount)
            assertEquals(149, vm.uiState.value.currentKeyframeIndex)
            assertEquals(150, vm.uiState.value.visibleHexes.size)
            assertEquals(500L, vm.uiState.value.frameDelayMs)

            // Pressing Play when at final keyframe rewinds to 0 and steps cleanly at 2 Hz (500 ms)
            vm.onIntent(AtlasTimeLapseIntent.TogglePlayPause)
            assertTrue(vm.uiState.value.isPlaying)
            assertEquals(0, vm.uiState.value.currentKeyframeIndex)

            advanceTimeBy(499L)
            runCurrent()
            assertEquals(0, vm.uiState.value.currentKeyframeIndex)

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, vm.uiState.value.currentKeyframeIndex)

            // Pause stops advancing
            vm.onIntent(AtlasTimeLapseIntent.TogglePlayPause)
            assertFalse(vm.uiState.value.isPlaying)
            advanceTimeBy(2_000L)
            runCurrent()
            assertEquals(1, vm.uiState.value.currentKeyframeIndex)

            // 2. Reduce Motion OFF: autoPlay = true starting from 0 at 66 ms (~15 FPS)
            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = false))
            runCurrent()
            assertTrue(vm.uiState.value.isPlaying)
            assertEquals(0, vm.uiState.value.currentKeyframeIndex)
            assertEquals(66L, vm.uiState.value.frameDelayMs)

            advanceTimeBy(66L)
            runCurrent()
            assertEquals(1, vm.uiState.value.currentKeyframeIndex)

            // Switching speed to 2x updates frameDelayMs to 50 ms immediately
            vm.onIntent(AtlasTimeLapseIntent.SetPlaybackSpeed(TimeLapseSpeed.FAST_2X))
            assertEquals(TimeLapsePlaybackSpeed.FAST_2X, vm.uiState.value.playbackSpeed)
            assertEquals(50L, vm.uiState.value.frameDelayMs)

            // Advance to end — stops automatically at final keyframe
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isPlaying)
            assertEquals(149, vm.uiState.value.currentKeyframeIndex)
            assertEquals(150, vm.uiState.value.visibleHexes.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun scrubStepDeltaSpeedAndDisposeBehaveDeterministically() = runTest {
        val storage = FakeStoragePort()
        for (i in 0 until 30) {
            storage.saveRide(
                ride(
                    idx = i,
                    endedAtMs = baseEpoch + i.toLong() * dayMs,
                    hexIds = setOf(hex(i + 1)),
                ),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = false))
            runCurrent()
            assertTrue(vm.uiState.value.isPlaying)
            assertEquals(333L, vm.uiState.value.frameDelayMs)

            // 2x speed halves delay from 333ms to 166ms on 30 keyframes
            vm.onIntent(AtlasTimeLapseIntent.SetPlaybackSpeed(TimeLapseSpeed.FAST_2X))
            assertEquals(166L, vm.uiState.value.frameDelayMs)

            // Scrub pauses playback and jumps directly to clamped index
            vm.onIntent(AtlasTimeLapseIntent.ScrubToKeyframe(10))
            assertFalse(vm.uiState.value.isPlaying)
            assertEquals(10, vm.uiState.value.currentKeyframeIndex)
            assertEquals(11, vm.uiState.value.visibleHexes.size)

            vm.onIntent(AtlasTimeLapseIntent.ScrubToKeyframe(999))
            assertEquals(29, vm.uiState.value.currentKeyframeIndex)

            // StepDelta moves cleanly and clamps within bounds
            vm.onIntent(AtlasTimeLapseIntent.StepDelta(-5))
            assertEquals(24, vm.uiState.value.currentKeyframeIndex)
            vm.onIntent(AtlasTimeLapseIntent.StepDelta(-100))
            assertEquals(0, vm.uiState.value.currentKeyframeIndex)

            // Dispose resets visibleHexes & timeline and emits Disposed
            val disposedDeferred = async { vm.effects.first() }
            vm.onIntent(AtlasTimeLapseIntent.Dispose)
            advanceUntilIdle()
            assertEquals(AtlasTimeLapseEffect.Disposed, disposedDeferred.await())
            assertFalse(vm.uiState.value.isPlaying)
            assertNull(vm.uiState.value.timeline)
            assertTrue(vm.uiState.value.visibleHexes.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun prepareShareSnapshotEnforcesApple513NonHealthKitAndPrivacyZoneMasking() = runTest {
        val hkOnlyHex = hex(1)
        val graduatedHex = hex(2)
        val homeMaskedHex = hex(3)
        val publicGpsHex = hex(4)

        val homeCenter = GeoCoordinate(55.7500, 37.6000)
        val publicCenter = GeoCoordinate(55.7900, 37.6600)
        val centerMap = mapOf(
            hkOnlyHex to GeoCoordinate(55.7850, 37.6500),
            graduatedHex to GeoCoordinate(55.7880, 37.6550),
            homeMaskedHex to homeCenter,
            publicGpsHex to publicCenter,
        )

        val t1Hk = baseEpoch + dayMs
        val t2Gps = baseEpoch + 5L * dayMs

        val storage = GraduatedHexStoragePort().apply {
            saveRide(
                ride(
                    idx = 1,
                    endedAtMs = t1Hk,
                    hexIds = setOf(hkOnlyHex, graduatedHex),
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                    distanceMeters = 10_000.0,
                ),
            )
            saveRide(
                ride(
                    idx = 2,
                    endedAtMs = t2Gps,
                    hexIds = setOf(graduatedHex, homeMaskedHex, publicGpsHex),
                    sourceProvider = SourceProvider.NATIVE_GPS,
                    distanceMeters = 12_000.0,
                ),
            )
            savePrivacyZone(
                PrivacyZone(
                    id = UuidV7.generate(baseEpoch),
                    name = "Дом",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = homeCenter.latDeg,
                    centerLonDeg = homeCenter.lonDeg,
                    radiusMeters = PrivacyZone.HOME_MIN_RADIUS_METERS,
                    jitterLatDeg = 0.0,
                    jitterLonDeg = 0.0,
                    createdAtMs = baseEpoch,
                    active = true,
                ),
            )
            // Share-safe storage returns strictly earliest non-HealthKit timestamps (t2Gps - 3_600_000L for graduatedHex, NOT t1Hk!)
            shareSafeHexOverride = setOf(
                Hex(id = graduatedHex, firstUnlockedAtMs = t2Gps - 3_600_000L, provenanceBitmask = SourceProvider.NATIVE_GPS.provenanceBit),
                Hex(id = homeMaskedHex, firstUnlockedAtMs = t2Gps - 3_600_000L, provenanceBitmask = SourceProvider.NATIVE_GPS.provenanceBit),
                Hex(id = publicGpsHex, firstUnlockedAtMs = t2Gps - 3_600_000L, provenanceBitmask = SourceProvider.NATIVE_GPS.provenanceBit),
            )
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            // Even when constructed with maskPrivacyZonesByDefault = false and PERSONAL_ALL_SOURCES:
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { id -> centerMap[id] },
                maskPrivacyZonesByDefault = false,
            )

            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
            runCurrent()
            assertTrue(vm.uiState.value.hasHealthKitData)
            assertEquals(TimeLapseScope.PERSONAL_ALL_SOURCES, vm.uiState.value.scope)
            assertFalse(vm.uiState.value.maskPrivacyZones)
            assertEquals(4, vm.uiState.value.visibleHexes.size)

            // PrepareShareSnapshot MUST lock SHARE_SAFE_NON_HEALTHKIT + maskPrivacyZones = true
            val shareEffect = async { vm.effects.first() }
            vm.onIntent(AtlasTimeLapseIntent.PrepareShareSnapshot)
            runCurrent()

            val ready = shareEffect.await() as AtlasTimeLapseEffect.ShareSnapshotReady
            val snapshot = ready.snapshot
            assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, vm.uiState.value.scope)
            assertTrue(vm.uiState.value.maskPrivacyZones)
            assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, snapshot.scope)
            assertTrue(snapshot.privacyZonesMasked)
            assertEquals(1, snapshot.excludedHealthKitRideCount)
            assertEquals(1, snapshot.excludedHealthKitHexCount)
            assertEquals(1, snapshot.maskedPrivacyZoneHexCount)

            val visibleIds = snapshot.visibleHexes.map { it.hexId }.toSet()
            assertEquals(setOf(graduatedHex, publicGpsHex), visibleIds)
            assertFalse(hkOnlyHex in visibleIds)
            assertFalse(homeMaskedHex in visibleIds)
            // Graduated hex MUST carry its non-HealthKit timestamp, NEVER the earlier HealthKit timestamp!
            val graduatedTimed = snapshot.visibleHexes.first { it.hexId == graduatedHex }
            assertEquals(t2Gps - 3_600_000L, graduatedTimed.unlockedAtMs)

            // Redaction check (Gate 9)
            assertEquals("AtlasTimeLapseShareSnapshot(<redacted>)", snapshot.toString())
            assertFalse(vm.uiState.value.toString().contains("8a11aa"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun shareSnapshotFailsClosedWhenOnlyHealthKitDataExistsAndSetScopeSwitchesCleanly() = runTest {
        val hkHex = hex(10)
        val storage = FakeStoragePort().apply {
            saveRide(
                ride(
                    idx = 1,
                    endedAtMs = baseEpoch + dayMs,
                    hexIds = setOf(hkHex),
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                ),
            )
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = true))
            runCurrent()
            assertEquals(1, vm.uiState.value.visibleHexes.size)

            vm.onIntent(AtlasTimeLapseIntent.PrepareShareSnapshot)
            runCurrent()
            assertEquals(TimeLapseScope.SHARE_SAFE_NON_HEALTHKIT, vm.uiState.value.scope)
            assertTrue(vm.uiState.value.maskPrivacyZones)
            assertNull(vm.uiState.value.shareSnapshot)
            assertTrue(vm.uiState.value.visibleHexes.isEmpty())
            assertNotNull(vm.uiState.value.errorMessage)

            // Switching back to PERSONAL_ALL_SOURCES restores on-device view cleanly
            vm.onIntent(AtlasTimeLapseIntent.SetScope(TimeLapseScope.PERSONAL_ALL_SOURCES))
            assertEquals(TimeLapseScope.PERSONAL_ALL_SOURCES, vm.uiState.value.scope)
            assertEquals(1, vm.uiState.value.visibleHexes.size)
            assertNull(vm.uiState.value.errorMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startVideoExportFailsClosedByDefaultOnHealthKitOnlyAndSucceedsWhenExplicitlyOptedIn() = runTest {
        val homeHkHex = hex(20)
        val outerHkHex = hex(21)
        val centerMap = mapOf(
            homeHkHex to GeoCoordinate(55.7500, 37.6000),
            outerHkHex to GeoCoordinate(55.9000, 37.8000),
        )
        val storage = FakeStoragePort().apply {
            savePrivacyZone(
                PrivacyZone(
                    id = UuidV7.generate(baseEpoch),
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 55.7500,
                    centerLonDeg = 37.6000,
                    radiusMeters = 500.0,
                    jitterLatDeg = 0.0,
                    jitterLonDeg = 0.0,
                    createdAtMs = baseEpoch,
                    active = true,
                ),
            )
            saveRide(
                ride(
                    idx = 1,
                    endedAtMs = baseEpoch + dayMs,
                    hexIds = setOf(homeHkHex, outerHkHex),
                    sourceProvider = SourceProvider.APPLE_HEALTHKIT,
                ),
            )
        }
        val fakeExporter = object : TimeLapseVideoExporterPort {
            override fun allocateTempOutputPath(plan: TimeLapseVideoExportPlan): String =
                "/cache/TraVerseShareTemp/hk-test.mp4.tmp"

            override suspend fun encodeVideo(
                plan: TimeLapseVideoExportPlan,
                tempOutputPath: String,
                onProgressPercent: (Int) -> Unit,
            ): String {
                onProgressPercent(100)
                return "/cache/TraVerseShareTemp/hk-test.mp4"
            }

            override suspend fun cleanupTempFile(tempOutputPath: String) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = AtlasTimeLapseViewModel(
                storagePort = storage,
                redactor = FakeRedactorPort(),
                scope = scope,
                hexCenterResolver = { centerMap[it] },
                videoExporter = fakeExporter,
            )

            // Default (allowOnDeviceHealthVisualExport = false): fails closed
            vm.onIntent(AtlasTimeLapseIntent.StartVideoExport(TimeLapseVideoResolution.HD_720P))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.videoExportState is TimeLapseVideoExportState.Error)

            // Explicit opt-in (allowOnDeviceHealthVisualExport = true): succeeds with Home masked
            vm.onIntent(
                AtlasTimeLapseIntent.StartVideoExport(
                    resolutionPreset = TimeLapseVideoResolution.HD_720P,
                    allowOnDeviceHealthVisualExport = true,
                ),
            )
            advanceUntilIdle()
            val readyState = vm.uiState.value.videoExportState
            assertEquals(TimeLapseVideoExportState.Ready("/cache/TraVerseShareTemp/hk-test.mp4"), readyState)
            val plan = assertNotNull(vm.uiState.value.activeVideoExportPlan)
            assertEquals(setOf(outerHkHex), plan.timeline.sortedHexes.map { it.hexId }.toSet())
            assertTrue(plan.hasActivePrivacyZone)
        } finally {
            scope.cancel()
        }
    }
}
