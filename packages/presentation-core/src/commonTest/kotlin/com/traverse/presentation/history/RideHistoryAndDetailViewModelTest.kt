package com.traverse.presentation.history

import com.traverse.domain.model.Bike
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.RideSummary
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.presentation.testsupport.FakeCircleClipperPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RideHistoryAndDetailViewModelTest {
    private val riderId = UuidV7.generate(1_765_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)

    private class HistoryTestStoragePort : FakeStoragePort() {
        var getAllRideSummariesCalls: Int = 0
        var getRideByIdCalls: Int = 0
        var getAllPrivacyZonesCalls: Int = 0
        var updateRideMetadataCalls: Int = 0
        var deleteRideCalls: Int = 0

        var onGetAllRideSummaries: (suspend () -> Unit)? = null
        var onUpdateRideMetadata: (suspend (UuidV7, String?, UuidV7?) -> Unit)? = null
        var onDeleteRide: (suspend (UuidV7) -> Unit)? = null

        override suspend fun getRideById(rideId: UuidV7): Ride? {
            getRideByIdCalls++
            return super.getRideById(rideId)
        }

        override suspend fun getAllPrivacyZones(): List<PrivacyZone> {
            getAllPrivacyZonesCalls++
            return super.getAllPrivacyZones()
        }

        override suspend fun getAllRideSummaries(): List<RideSummary> {
            getAllRideSummariesCalls++
            onGetAllRideSummaries?.invoke()
            return super.getAllRideSummaries()
        }

        override suspend fun updateRideMetadata(
            rideId: UuidV7,
            title: String?,
            bikeId: UuidV7?,
        ): Boolean {
            updateRideMetadataCalls++
            onUpdateRideMetadata?.invoke(rideId, title, bikeId)
            val existing = rides[rideId] ?: return false
            if (!existing.provenance.sourceProvider.isHealthKit) {
                if (bikeId != null && bikes[bikeId] == null) return false
                if (existing.bikeId != bikeId) {
                    existing.bikeId?.let { oldId ->
                        bikes[oldId]?.let { oldBike ->
                            bikes[oldId] = oldBike.copy(
                                cumulativeDistanceMeters = (oldBike.cumulativeDistanceMeters - existing.distanceMeters)
                                    .coerceAtLeast(0.0),
                            )
                        }
                    }
                    bikeId?.let { newId ->
                        bikes[newId]?.let { newBike ->
                            bikes[newId] = newBike.copy(
                                cumulativeDistanceMeters = newBike.cumulativeDistanceMeters + existing.distanceMeters,
                            )
                        }
                    }
                }
            }
            rides[rideId] = existing.copy(title = title, bikeId = bikeId)
            return true
        }

        override suspend fun deleteRide(rideId: UuidV7): Boolean {
            deleteRideCalls++
            onDeleteRide?.invoke(rideId)
            val removed = rides.remove(rideId) ?: return false
            if (!removed.provenance.sourceProvider.isHealthKit) {
                removed.bikeId?.let { oldId ->
                    bikes[oldId]?.let { oldBike ->
                        bikes[oldId] = oldBike.copy(
                            cumulativeDistanceMeters = (oldBike.cumulativeDistanceMeters - removed.distanceMeters)
                                .coerceAtLeast(0.0),
                        )
                    }
                }
            }
            return true
        }
    }

    private fun makeBike(ts: Long, name: String, distanceMeters: Double = 0.0): Bike = Bike(
        id = UuidV7.generate(ts),
        name = name,
        cumulativeDistanceMeters = distanceMeters,
        createdAtMs = ts,
    )

    private fun makeRide(
        ts: Long,
        provider: SourceProvider,
        bikeId: UuidV7? = null,
        distanceMeters: Double = 10_000.0,
        durationMs: Long = 1_800_000L,
        hexCount: Int = 2,
        title: String? = "${provider.name} Ride",
        segments: List<TrackSegment>? = null,
    ): Ride {
        val rideId = UuidV7.generate(ts)
        val hexes = (0 until hexCount).mapTo(LinkedHashSet()) { HexId(10_000L + ts % 100_000L + it) }
        val resolvedSegments = segments ?: listOf(
            TrackSegment(
                index = 0,
                points = listOf(
                    TrackPoint(55.7500, 37.6000, ts, altitudeMeters = 120.0),
                    TrackPoint(55.7550, 37.6100, ts + durationMs / 2, altitudeMeters = 140.0),
                    TrackPoint(55.7600, 37.6200, ts + durationMs, altitudeMeters = 135.0),
                ),
            ),
        )
        return Ride(
            id = rideId,
            riderId = riderId,
            bikeId = bikeId,
            title = title,
            startedAtMs = ts,
            endedAtMs = ts + durationMs,
            distanceMeters = distanceMeters,
            startH3Res8 = startRes8,
            unlockedHexIds = hexes,
            track = Track(
                id = UuidV7.generate(ts + 1L),
                rideId = rideId,
                segments = resolvedSegments,
            ),
            provenance = RideProvenance(sourceProvider = provider),
        )
    }

    @Test
    fun rideHistoryFiltersAllSourcesBikesAndAggregatesTotals() = runTest {
        val storage = HistoryTestStoragePort()
        val bikeA = makeBike(1_765_000_001_000L, "Gravel A")
        val bikeB = makeBike(1_765_000_002_000L, "Road B")
        storage.saveBike(bikeA)
        storage.saveBike(bikeB)

        val nativeRide = makeRide(1_765_000_100_000L, SourceProvider.NATIVE_GPS, bikeA.id, 12_000.0, 2_000_000L, 4)
        val fitRide = makeRide(1_765_000_200_000L, SourceProvider.FILE_IMPORT_FIT, bikeA.id, 18_000.0, 3_000_000L, 6)
        val gpxRide = makeRide(1_765_000_300_000L, SourceProvider.FILE_IMPORT_GPX, bikeB.id, 8_000.0, 1_500_000L, 3)
        val tcxRide = makeRide(1_765_000_400_000L, SourceProvider.FILE_IMPORT_TCX, null, 6_000.0, 1_000_000L, 2)
        val hkRide = makeRide(1_765_000_500_000L, SourceProvider.APPLE_HEALTHKIT, bikeB.id, 15_000.0, 2_500_000L, 5)
        listOf(nativeRide, fitRide, gpxRide, tcxRide, hkRide).forEach { storage.saveRide(it) }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideHistoryViewModel(storage, FakeRedactorPort(), scope)
            vm.onIntent(RideHistoryIntent.Refresh)
            advanceUntilIdle()

            // ALL + no bike filter
            assertEquals(5, vm.uiState.value.totalRidesCount)
            assertEquals(59.0, vm.uiState.value.totalDistanceKm, 1e-6)
            assertEquals(10_000_000L, vm.uiState.value.totalDurationMs)
            assertEquals(20, vm.uiState.value.totalUnlockedHexes)
            assertEquals(
                listOf(hkRide.id, tcxRide.id, gpxRide.id, fitRide.id, nativeRide.id),
                vm.uiState.value.filteredSummaries.map { it.id },
            )

            // FILE_IMPORT covers FIT + GPX + TCX
            vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.FILE_IMPORT))
            assertEquals(3, vm.uiState.value.totalRidesCount)
            assertEquals(32.0, vm.uiState.value.totalDistanceKm, 1e-6)
            assertEquals(5_500_000L, vm.uiState.value.totalDurationMs)
            assertEquals(11, vm.uiState.value.totalUnlockedHexes)
            assertEquals(listOf(tcxRide.id, gpxRide.id, fitRide.id), vm.uiState.value.filteredSummaries.map { it.id })

            // Combine FILE_IMPORT + bikeA -> only FIT ride
            vm.onIntent(RideHistoryIntent.SetBikeFilter(bikeA.id))
            assertEquals(1, vm.uiState.value.totalRidesCount)
            assertEquals(18.0, vm.uiState.value.totalDistanceKm, 1e-6)
            assertEquals(listOf(fitRide.id), vm.uiState.value.filteredSummaries.map { it.id })

            // NATIVE_GPS + bikeA -> native ride
            vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.NATIVE_GPS))
            assertEquals(listOf(nativeRide.id), vm.uiState.value.filteredSummaries.map { it.id })

            // APPLE_HEALTHKIT + bikeA -> empty, then clear bike filter -> hkRide
            vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.APPLE_HEALTHKIT))
            assertEquals(0, vm.uiState.value.totalRidesCount)
            vm.onIntent(RideHistoryIntent.SetBikeFilter(null))
            assertEquals(listOf(hkRide.id), vm.uiState.value.filteredSummaries.map { it.id })
            assertEquals(15.0, vm.uiState.value.totalDistanceKm, 1e-6)
            assertEquals(5, vm.uiState.value.totalUnlockedHexes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideHistoryRapidRefreshCancelsStaleRequestAndPreservesFilterSelection() = runTest {
        val storage = HistoryTestStoragePort()
        val r1 = makeRide(1_765_000_100_000L, SourceProvider.NATIVE_GPS, distanceMeters = 5_000.0)
        val r2 = makeRide(1_765_000_200_000L, SourceProvider.APPLE_HEALTHKIT, distanceMeters = 9_000.0)
        storage.saveRide(r1)

        val firstGate = CompletableDeferred<Unit>()
        var call = 0
        storage.onGetAllRideSummaries = {
            call++
            if (call == 1) {
                firstGate.await()
            }
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideHistoryViewModel(storage, FakeRedactorPort(), scope)
            vm.onIntent(RideHistoryIntent.Refresh)
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            // User picks a filter while first refresh is in flight, then triggers a second refresh with newer DB state.
            vm.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.APPLE_HEALTHKIT))
            storage.saveRide(r2)
            vm.onIntent(RideHistoryIntent.Refresh)
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoading)
            assertEquals(RideSourceFilter.APPLE_HEALTHKIT, vm.uiState.value.sourceFilter)
            assertEquals(listOf(r2.id), vm.uiState.value.filteredSummaries.map { it.id })

            firstGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(r2.id), vm.uiState.value.filteredSummaries.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailHealthKitHardLockBlocksShareAndGpxWithoutInvokingOrchestrator() = runTest {
        val storage = HistoryTestStoragePort()
        val hkRide = makeRide(1_765_000_500_000L, SourceProvider.APPLE_HEALTHKIT, distanceMeters = 14_000.0)
        storage.saveRide(hkRide)
        val clipper = FakeCircleClipperPort()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(storage, clipper, FakeRedactorPort(), scope)
            vm.onIntent(RideDetailIntent.Load(hkRide.id))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isExternalShareAllowed)
            assertEquals(RideDetailViewModel.HEALTHKIT_SHARE_BLOCKED_RU, vm.uiState.value.shareBlockedReason)

            val shareEffect = async { vm.effects.first() }
            vm.onIntent(RideDetailIntent.PrepareShareExport(seed = 11L))
            advanceUntilIdle()
            assertEquals(
                RideDetailEffect.ShareBlockedHealthKit(RideDetailViewModel.HEALTHKIT_SHARE_BLOCKED_RU),
                shareEffect.await(),
            )

            val gpxEffect = async { vm.effects.first() }
            vm.onIntent(RideDetailIntent.ExportGpx(seed = 12L))
            advanceUntilIdle()
            assertEquals(
                RideDetailEffect.ShareBlockedHealthKit(RideDetailViewModel.HEALTHKIT_SHARE_BLOCKED_RU),
                gpxEffect.await(),
            )

            assertEquals(0, clipper.clipCalls, "HealthKit ride MUST NEVER invoke CircleClipperPort / orchestrator")
            assertNull(vm.uiState.value.exportSnapshot)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailPrivacyPreviewToggleSplitsSegmentsWithoutDbRequeryWhileExportAlwaysMasks() = runTest {
        val storage = HistoryTestStoragePort()
        // Active privacy zone centered at (55.7550, 37.6100) with 500 m radius and 0 jitter for deterministic geometry.
        val zone = PrivacyZone(
            id = UuidV7.generate(1_764_999_000_000L),
            name = "Home",
            kind = PrivacyZoneKind.HOME,
            centerLatDeg = 55.7550,
            centerLonDeg = 37.6100,
            radiusMeters = 500.0,
            jitterLatDeg = 0.0,
            jitterLonDeg = 0.0,
            createdAtMs = 1_764_999_000_000L,
            active = true,
        )
        storage.savePrivacyZone(zone)

        val seg0 = TrackSegment(
            index = 0,
            points = listOf(
                TrackPoint(55.7400, 37.6100, 1_765_000_100_000L), // outside (~1.67 km south)
                TrackPoint(55.7450, 37.6100, 1_765_000_110_000L), // outside (~1.11 km south)
                TrackPoint(55.7550, 37.6100, 1_765_000_120_000L), // INSIDE zone center!
                TrackPoint(55.7650, 37.6100, 1_765_000_130_000L), // outside (~1.11 km north)
                TrackPoint(55.7700, 37.6100, 1_765_000_140_000L), // outside (~1.67 km north)
            ),
        )
        // Pause gap into segment 1 whose coarse chord cuts straight across the privacy zone without an interior vertex.
        val seg1 = TrackSegment(
            index = 1,
            points = listOf(
                TrackPoint(55.7550, 37.5900, 1_765_000_500_000L), // outside west
                TrackPoint(55.7550, 37.6300, 1_765_000_510_000L), // outside east (chord crosses center!)
            ),
        )
        val ride = makeRide(
            ts = 1_765_000_100_000L,
            provider = SourceProvider.NATIVE_GPS,
            segments = listOf(seg0, seg1),
        )
        storage.saveRide(ride)
        val clipper = FakeCircleClipperPort()

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(storage, clipper, FakeRedactorPort(), scope)
            vm.onIntent(RideDetailIntent.Load(ride.id))
            advanceUntilIdle()

            // Default preview masking is ON: seg0 splits into 2 (no chord over cutout), seg1 splits into 2 (no chord over zone).
            assertTrue(vm.uiState.value.isMaskPrivacyZonesOnPreview)
            assertEquals(4, vm.uiState.value.displaySegments.size)
            assertEquals(listOf(2, 2, 1, 1), vm.uiState.value.displaySegments.map { it.points.size })
            assertEquals(0, clipper.clipCalls, "Preview rendering must not invoke export clipper")

            val rideReadsBeforeToggle = storage.getRideByIdCalls
            val zoneReadsBeforeToggle = storage.getAllPrivacyZonesCalls

            // Toggle preview masking OFF -> restores original 2 pause-separated segments with ZERO DB queries.
            vm.onIntent(RideDetailIntent.ToggleOnDevicePrivacyPreview)
            assertFalse(vm.uiState.value.isMaskPrivacyZonesOnPreview)
            assertEquals(2, vm.uiState.value.displaySegments.size)
            assertEquals(listOf(5, 2), vm.uiState.value.displaySegments.map { it.points.size })
            assertEquals(rideReadsBeforeToggle, storage.getRideByIdCalls)
            assertEquals(zoneReadsBeforeToggle, storage.getAllPrivacyZonesCalls)

            // Even with on-device preview OFF, PrepareShareExport MUST invoke UnifiedExportSnapshotOrchestrator with Privacy Zones ON.
            val shareEffect = async { vm.effects.first() }
            vm.onIntent(RideDetailIntent.PrepareShareExport(seed = 77L))
            advanceUntilIdle()

            val ready = shareEffect.await() as RideDetailEffect.ShareExportReady
            assertEquals(1, clipper.clipCalls)
            assertEquals(77L, clipper.lastSeed)
            assertEquals(1, clipper.lastCircles.size)
            assertEquals(listOf(zone.id), ready.snapshot.appliedZoneIds)
            assertEquals(ready.snapshot, vm.uiState.value.exportSnapshot)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailElevationProfileHandles48PointDownsamplingDemFallbackNanAndZeroDistance() = runTest {
        val storage = HistoryTestStoragePort()
        val clipper = FakeCircleClipperPort()

        // 1. 120-point track without embedded altitude -> DEM fallback with peak at index 73 and injected NaN/Infinity.
        val points120 = (0 until 120).map { i ->
            TrackPoint(
                latDeg = 55.7500 + i * 0.0005, // ~55.6 m per step
                lonDeg = 37.6000,
                timestampMs = 1_765_000_100_000L + i * 5_000L,
                altitudeMeters = null,
            )
        }
        val demRide = makeRide(
            ts = 1_765_000_100_000L,
            provider = SourceProvider.NATIVE_GPS,
            segments = listOf(TrackSegment(0, points120)),
        )
        storage.saveRide(demRide)

        // 2. Degenerate track: identical coordinates (zero horizontal distance), flat + pause gap.
        val zeroDistRide = makeRide(
            ts = 1_765_000_200_000L,
            provider = SourceProvider.NATIVE_GPS,
            segments = listOf(
                TrackSegment(
                    index = 0,
                    points = listOf(
                        TrackPoint(55.7500, 37.6000, 1_765_000_200_000L, altitudeMeters = 100.0),
                        TrackPoint(55.7500, 37.6000, 1_765_000_205_000L, altitudeMeters = 110.0),
                    ),
                ),
                TrackSegment(
                    index = 1,
                    points = listOf(
                        TrackPoint(55.7500, 37.6000, 1_765_000_500_000L, altitudeMeters = 500.0),
                    ),
                ),
            ),
        )
        storage.saveRide(zeroDistRide)

        // 3. Empty track.
        val emptyTrackRide = makeRide(
            ts = 1_765_000_300_000L,
            provider = SourceProvider.NATIVE_GPS,
            segments = emptyList(),
        )
        storage.saveRide(emptyTrackRide)

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val demResolver: (Double, Double) -> Double? = { lat, _ ->
                val idx = ((lat - 55.7500) / 0.0005).toInt()
                when (idx) {
                    10 -> Double.NaN
                    20 -> Double.POSITIVE_INFINITY
                    30 -> Double.NEGATIVE_INFINITY
                    40 -> null
                    73 -> 325.0 // sharp peak
                    else -> 100.0 + (idx % 20) * 2.0
                }
            }
            val vm = RideDetailViewModel(storage, clipper, FakeRedactorPort(), scope, elevationResolver = demResolver)

            vm.onIntent(RideDetailIntent.Load(demRide.id))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.hasElevationData)
            assertEquals(48, vm.uiState.value.elevationProfileMeters.size)
            assertEquals(325.0, vm.uiState.value.peakElevationMeters)
            assertTrue(vm.uiState.value.elevationProfileMeters.contains(325.0), "48-pt chart must preserve peak")
            assertTrue(vm.uiState.value.elevationGainMeters.isFinite() && vm.uiState.value.elevationGainMeters > 0.0)
            assertTrue(vm.uiState.value.maxGradePercent.isFinite() && vm.uiState.value.maxGradePercent in 0.0..45.0)
            assertTrue(vm.uiState.value.elevationProfileMeters.all { it.isFinite() })

            // Zero-distance & pause-gap jump: no NaN/Infinity grade, pause jump (110 -> 500) NOT counted as gain.
            vm.onIntent(RideDetailIntent.Load(zeroDistRide.id))
            advanceUntilIdle()
            assertTrue(vm.uiState.value.hasElevationData)
            assertEquals(0.0, vm.uiState.value.maxGradePercent)
            assertEquals(10.0, vm.uiState.value.elevationGainMeters, 1e-6)
            assertEquals(500.0, vm.uiState.value.peakElevationMeters)

            // Empty track: zero elevation data, no NaN.
            vm.onIntent(RideDetailIntent.Load(emptyTrackRide.id))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.hasElevationData)
            assertEquals(0.0, vm.uiState.value.elevationGainMeters)
            assertEquals(0.0, vm.uiState.value.maxGradePercent)
            assertNull(vm.uiState.value.peakElevationMeters)
            assertTrue(vm.uiState.value.elevationProfileMeters.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailSaveMetadataRefreshesOdometerAndGuardsDoubleSaveAndDelete() = runTest {
        val storage = HistoryTestStoragePort()
        val bikeA = makeBike(1_765_000_001_000L, "Gravel A", distanceMeters = 30_000.0)
        val bikeB = makeBike(1_765_000_002_000L, "Road B", distanceMeters = 10_000.0)
        storage.saveBike(bikeA)
        storage.saveBike(bikeB)

        val ride = makeRide(
            ts = 1_765_000_100_000L,
            provider = SourceProvider.NATIVE_GPS,
            bikeId = bikeA.id,
            distanceMeters = 12_000.0,
            title = "Before Edit",
        )
        storage.saveRide(ride)

        val saveGate = CompletableDeferred<Unit>()
        storage.onUpdateRideMetadata = { _, _, _ -> saveGate.await() }
        val deleteGate = CompletableDeferred<Unit>()
        storage.onDeleteRide = { _ -> deleteGate.await() }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(RideDetailIntent.Load(ride.id))
            advanceUntilIdle()

            // Fire double-save -> second tap must be dropped by mutationGate.
            val savedEffect = async { vm.effects.first() }
            vm.onIntent(RideDetailIntent.SaveMetadata(title = "  Evening Ride  ", bikeId = bikeB.id))
            vm.onIntent(RideDetailIntent.SaveMetadata(title = "Duplicate Tap", bikeId = bikeA.id))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isSavingMetadata)

            saveGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, storage.updateRideMetadataCalls)
            assertEquals(RideDetailEffect.MetadataSaved(ride.id), savedEffect.await())
            assertEquals("Evening Ride", vm.uiState.value.ride?.title)
            assertEquals(bikeB.id, vm.uiState.value.ride?.bikeId)
            val refreshedBikes = vm.uiState.value.bikes.associateBy { it.id }
            assertEquals(18_000.0, refreshedBikes.getValue(bikeA.id).cumulativeDistanceMeters, 1e-6)
            assertEquals(22_000.0, refreshedBikes.getValue(bikeB.id).cumulativeDistanceMeters, 1e-6)

            // Saving with a non-existent bike returns false and surfaces error without mutating ride.
            storage.onUpdateRideMetadata = null
            vm.onIntent(RideDetailIntent.SaveMetadata(title = "Invalid Bike", bikeId = UuidV7.generate(1_765_999_999_000L)))
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isSavingMetadata)
            assertNotNull(vm.uiState.value.errorMessage)
            assertEquals("Evening Ride", vm.uiState.value.ride?.title)
            assertEquals(bikeB.id, vm.uiState.value.ride?.bikeId)

            // Fire double-delete -> only 1 storage delete call and 1 RideDeleted effect.
            val deletedEffect = async { vm.effects.first() }
            vm.onIntent(RideDetailIntent.DeleteRide)
            vm.onIntent(RideDetailIntent.DeleteRide)
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isDeleting)

            deleteGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, storage.deleteRideCalls)
            assertEquals(RideDetailEffect.RideDeleted(ride.id), deletedEffect.await())
            assertNull(vm.uiState.value.ride)
            assertNull(storage.getRideById(ride.id))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rideDetailConcurrentLoadCancelsStaleRideResult() = runTest {
        val storage = HistoryTestStoragePort()
        val rideA = makeRide(1_765_000_100_000L, SourceProvider.NATIVE_GPS, title = "Ride A")
        val rideB = makeRide(1_765_000_200_000L, SourceProvider.APPLE_HEALTHKIT, title = "Ride B")
        storage.saveRide(rideA)
        storage.saveRide(rideB)

        val gateA = CompletableDeferred<Unit>()
        storage.onGetRideById = { id ->
            if (id == rideA.id) gateA.await()
        }

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = RideDetailViewModel(storage, FakeCircleClipperPort(), FakeRedactorPort(), scope)
            vm.onIntent(RideDetailIntent.Load(rideA.id))
            testScheduler.runCurrent()
            assertTrue(vm.uiState.value.isLoading)

            vm.onIntent(RideDetailIntent.Load(rideB.id))
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoading)
            assertEquals(rideB.id, vm.uiState.value.ride?.id)
            assertFalse(vm.uiState.value.isExternalShareAllowed)

            gateA.complete(Unit)
            advanceUntilIdle()
            assertEquals(rideB.id, vm.uiState.value.ride?.id)
            assertNotNull(vm.uiState.value.ride)
        } finally {
            scope.cancel()
        }
    }
}
