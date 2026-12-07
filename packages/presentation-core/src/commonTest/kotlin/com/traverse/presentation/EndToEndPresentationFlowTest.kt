package com.traverse.presentation

import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.HexId
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.atlas.InMemoryRegionPackHexIndex
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.garage.BikeGarageViewModel
import com.traverse.presentation.garage.InMemoryMaintenanceScheduleStore
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.BulkImportViewModel
import com.traverse.presentation.imports.ImportCandidate
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.privacy.PrivacyZoneViewModel
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudViewModel
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.presentation.testsupport.FakeCircleClipperPort
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRecordingPort
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeRoutingEnginePort
import com.traverse.presentation.testsupport.FakeStoragePort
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EndToEndPresentationFlowTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hex1 = HexId(0x8a2830828107fffL)
    private val hex2 = HexId(0x8a283082810ffffL)
    private val hex3 = HexId(0x8a2830828117fffL)

    @Test
    fun rideRecordingToPrivacyClippedSummaryToAtlasTerritoryAndBikeMileageFlow() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val recording = FakeRecordingPort()
        val clipper = FakeCircleClipperPort()
        val redactor = FakeRedactorPort()
        val entitlementEngine = EntitlementEngine(clock)
        val idGen = UuidV7Generator(clock, Random(100))

        storage.saveRegionPack(
            RegionPack(
                packId = "eu-zurich",
                name = "Zurich",
                packVersion = "2026.12",
                graphEpochId = "epoch-1",
                hexDenominatorVersion = 1,
                valhallaTileIds = listOf("0/000"),
                totalRideableHexCount = 100L,
                sizeBytes = 40_000_000L,
                isDownloaded = true,
                isHomePack = true,
            ),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val garageVm = BikeGarageViewModel(
                storagePort = storage,
                scheduleStore = InMemoryMaintenanceScheduleStore(),
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGen,
                redactor = redactor,
                scope = scope,
            )
            val privacyVm = PrivacyZoneViewModel(
                storagePort = storage,
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGen,
                redactor = redactor,
                scope = scope,
                random = Random(77),
            )
            val hudVm = ActiveRideHudViewModel(
                recordingPort = recording,
                storagePort = storage,
                entitlementEngine = entitlementEngine,
                clock = clock,
                idGenerator = idGen,
                redactor = redactor,
                scope = scope,
            )
            val summaryVm = PostRideSummaryViewModel(storage, clipper, redactor, scope)
            val atlasVm = AtlasMapViewModel(
                riderId = riderId,
                storagePort = storage,
                routingEngine = FakeRoutingEnginePort(),
                redactor = redactor,
                scope = scope,
                regionPackHexIndex = InMemoryRegionPackHexIndex(
                    mapOf("eu-zurich" to setOf(hex1, hex2, hex3)),
                ),
            )

            garageVm.onIntent(BikeGarageIntent.AddBike(name = "Explorer Gravel"))
            privacyVm.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 47.3769,
                    centerLonDeg = 8.5417,
                    radiusMeters = 500.0,
                ),
            )
            atlasVm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()

            val bikeId = garageVm.uiState.value.activeBikeId
            assertNotNull(bikeId)
            assertEquals(0, atlasVm.uiState.value.territory.totalHexCount)

            hudVm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId))
            advanceUntilIdle()
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3769, 8.5417, clock.currentMs, speedMps = 6.0),
                    discoveredHexId = hex1,
                    startH3Res8 = startRes8,
                ),
            )
            clock.advanceBy(20_000L)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3810, 8.5417, clock.currentMs, speedMps = 6.5),
                    discoveredHexId = hex2,
                ),
            )
            advanceUntilIdle()

            hudVm.onIntent(ActiveRideHudIntent.PauseRide)
            clock.advanceBy(30_000L)
            hudVm.onIntent(ActiveRideHudIntent.ResumeRide)
            hudVm.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(47.3850, 8.5417, clock.currentMs, speedMps = 5.5),
                    discoveredHexId = hex3,
                ),
            )
            clock.advanceBy(15_000L)
            hudVm.onIntent(ActiveRideHudIntent.RecordFix(TrackPoint(47.3880, 8.5417, clock.currentMs, speedMps = 6.0)))
            advanceUntilIdle()

            hudVm.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, hudVm.uiState.value.phase)
            val completedRide = hudVm.uiState.value.completedRide
            assertNotNull(completedRide)
            assertTrue(completedRide.distanceMeters > 700.0)
            assertEquals(2, completedRide.track?.segments?.size)

            summaryVm.onIntent(PostRideSummaryIntent.LoadRide(completedRide.id))
            advanceUntilIdle()
            summaryVm.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 1234L, forSocialShare = true))
            advanceUntilIdle()
            val preview = summaryVm.uiState.value.exportPreview
            assertNotNull(preview)
            assertEquals(1, preview.appliedZoneIds.size)
            val exportEffect = async { summaryVm.effects.first() }
            summaryVm.onIntent(PostRideSummaryIntent.ConfirmExport)
            advanceUntilIdle()
            assertEquals(PostRideSummaryEffect.ExportReady(preview), exportEffect.await())

            atlasVm.onIntent(AtlasMapIntent.RefreshTerritory)
            garageVm.onIntent(BikeGarageIntent.RecalculateMileage)
            advanceUntilIdle()

            assertEquals(3, atlasVm.uiState.value.territory.totalHexCount)
            assertEquals(0.03, atlasVm.uiState.value.explorationProgressFraction, 1e-6)
            val bikeItem = garageVm.uiState.value.bikes.single()
            assertEquals(1, bikeItem.rideCount)
            assertEquals(completedRide.distanceMeters, bikeItem.computedDistanceMeters, 1e-6)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun bulkImportHandlesDuplicatesAndCorruptFileWithoutDoubleCountingHexes() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(200))
        val rideA = Ride(
            id = idGen.next(),
            riderId = riderId,
            startedAtMs = 1_700_000_000_000L,
            endedAtMs = 1_700_001_800_000L,
            distanceMeters = 9_500.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1, hex2),
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
        )
        val rideADuplicateGpx = Ride(
            id = idGen.next(),
            riderId = riderId,
            startedAtMs = 1_700_000_005_000L,
            endedAtMs = 1_700_001_805_000L,
            distanceMeters = 9_550.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex1, hex2),
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
        )
        val rideB = Ride(
            id = idGen.next(),
            riderId = riderId,
            startedAtMs = 1_700_010_000_000L,
            endedAtMs = 1_700_011_800_000L,
            distanceMeters = 6_000.0,
            startH3Res8 = startRes8,
            unlockedHexIds = setOf(hex2, hex3),
            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_FIT),
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val bulkVm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            val atlasVm = AtlasMapViewModel(riderId, storage, FakeRoutingEnginePort(), FakeRedactorPort(), scope)

            bulkVm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("1.fit", SourceProvider.FILE_IMPORT_FIT, "bundle") {
                            ImportEntryOutcome.Parsed(rideA)
                        },
                        ImportCandidate("1_dup.gpx", SourceProvider.FILE_IMPORT_GPX, "bundle") {
                            ImportEntryOutcome.Parsed(rideADuplicateGpx)
                        },
                        ImportCandidate("broken.tcx", SourceProvider.FILE_IMPORT_TCX, "bundle") {
                            ImportEntryOutcome.Failed("Truncated TCX")
                        },
                        ImportCandidate("2.fit", SourceProvider.FILE_IMPORT_FIT, "bundle") {
                            ImportEntryOutcome.Parsed(rideB)
                        },
                    ),
                ),
            )
            advanceUntilIdle()

            assertEquals(BulkImportPhase.COMPLETED, bulkVm.uiState.value.phase)
            assertEquals(2, bulkVm.uiState.value.acceptedCount)
            assertEquals(1, bulkVm.uiState.value.duplicateCount)
            assertEquals(1, bulkVm.uiState.value.failedCount)
            assertEquals(2, storage.rides.size)

            atlasVm.onIntent(AtlasMapIntent.Load)
            advanceUntilIdle()
            assertEquals(3, atlasVm.uiState.value.territory.totalHexCount)
        } finally {
            scope.cancel()
        }
    }
}
