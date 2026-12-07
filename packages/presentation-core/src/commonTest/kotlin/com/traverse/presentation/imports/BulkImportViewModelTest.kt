package com.traverse.presentation.imports

import com.traverse.domain.dedup.MultiSourceDeduplicator
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.testsupport.FakeClock
import com.traverse.presentation.testsupport.FakeRedactorPort
import com.traverse.presentation.testsupport.FakeStoragePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BulkImportViewModelTest {
    private val riderId = UuidV7.generate(1_700_000_000_000L)
    private val startRes8 = HexId(0x8828308281fffffL)
    private val hex1 = HexId(0x8a2830828107fffL)
    private val hex2 = HexId(0x8a283082810ffffL)
    private val hex3 = HexId(0x8a2830828117fffL)

    private fun buildRide(
        id: UuidV7,
        source: SourceProvider,
        startedAtMs: Long,
        hexes: Set<HexId>,
        bundleId: String? = null,
    ): Ride = Ride(
        id = id,
        riderId = riderId,
        startedAtMs = startedAtMs,
        endedAtMs = startedAtMs + 1_800_000L,
        distanceMeters = 10_000.0,
        startH3Res8 = startRes8,
        unlockedHexIds = hexes,
        provenance = RideProvenance(
            sourceProvider = source,
            externalSourceBundleId = bundleId,
        ),
    )

    @Test
    fun importsBatchDeduplicatingDuplicatesSkippingSelfWritesAndIsolatingCorruptFiles() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(12))
        val fitRide = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1, hex2))
        val gpxDuplicate = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_GPX, 1_700_000_010_000L, setOf(hex1, hex2))
        val selfWriteHk = buildRide(
            id = idGen.next(),
            source = SourceProvider.APPLE_HEALTHKIT,
            startedAtMs = 1_700_005_000_000L,
            hexes = setOf(hex3),
            bundleId = "com.traverse.app",
        )

        val candidates = listOf(
            ImportCandidate("activities/ride1.fit", SourceProvider.FILE_IMPORT_FIT, "zip-1") {
                ImportEntryOutcome.Parsed(fitRide)
            },
            ImportCandidate("activities/ride1.gpx", SourceProvider.FILE_IMPORT_GPX, "zip-1") {
                ImportEntryOutcome.Parsed(gpxDuplicate)
            },
            ImportCandidate("healthkit/self.hk", SourceProvider.APPLE_HEALTHKIT, null) {
                ImportEntryOutcome.Parsed(selfWriteHk)
            },
            ImportCandidate("activities/corrupt.tcx", SourceProvider.FILE_IMPORT_TCX, "zip-1") {
                ImportEntryOutcome.Failed("Malformed XML near 47.376900, 8.541700")
            },
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(BulkImportIntent.StartImport(candidates))
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals(BulkImportPhase.COMPLETED, state.phase)
            assertEquals(4, state.totalCount)
            assertEquals(4, state.processedCount)
            assertEquals(1.0, state.progressFraction, 1e-6)
            assertEquals(1, state.acceptedCount)
            assertEquals(1, state.duplicateCount)
            assertEquals(1, state.skippedCount)
            assertEquals(1, state.failedCount)
            assertEquals(1, storage.rides.size)
            assertEquals(setOf(hex1, hex2), storage.getLiveUnlockedHexes().map { it.id }.toSet())
            assertTrue(state.recentFailures.single().contains("[REDACTED_COORD]"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelImportPreservesAlreadyImportedRidesAndSkipsCheckpointsOnResume() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(33))
        val ride1 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1))
        val ride2 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_010_000_000L, setOf(hex2))
        val secondEntryGate = CompletableDeferred<ImportEntryOutcome>()
        var firstParseCount = 0

        val initialBatch = listOf(
            ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, "arch-A") {
                firstParseCount++
                ImportEntryOutcome.Parsed(ride1)
            },
            ImportCandidate("activities/2.fit", SourceProvider.FILE_IMPORT_FIT, "arch-A") {
                secondEntryGate.await()
            },
        )

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(BulkImportIntent.StartImport(initialBatch))
            advanceUntilIdle()
            assertEquals(BulkImportPhase.RUNNING, vm.uiState.value.phase)
            assertEquals(1, storage.rides.size)

            vm.onIntent(BulkImportIntent.CancelImport)
            advanceUntilIdle()

            assertEquals(BulkImportPhase.CANCELLED, vm.uiState.value.phase)
            assertEquals(1, vm.uiState.value.acceptedCount)
            assertEquals(1, storage.rides.size)
            assertTrue(ImportCheckpoint("arch-A", "activities/1.fit") in vm.uiState.value.completedCheckpoints)

            val resumeBatch = listOf(
                ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, "arch-A") {
                    firstParseCount++
                    ImportEntryOutcome.Parsed(ride1)
                },
                ImportCandidate("activities/2.fit", SourceProvider.FILE_IMPORT_FIT, "arch-A") {
                    ImportEntryOutcome.Parsed(ride2)
                },
            )
            vm.onIntent(BulkImportIntent.StartImport(resumeBatch))
            advanceUntilIdle()

            assertEquals(BulkImportPhase.COMPLETED, vm.uiState.value.phase)
            assertEquals(1, firstParseCount)
            assertEquals(2, storage.rides.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellationExceptionFromStorageIsNotCountedAsFailure() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort().apply {
            onIngestRide = { throw CancellationException("scope cancelled") }
        }
        val idGen = UuidV7Generator(clock, Random(4))
        val ride = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )
            vm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, null) {
                            ImportEntryOutcome.Parsed(ride)
                        },
                    ),
                ),
            )
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.failedCount)
            assertEquals(BulkImportPhase.CANCELLED, vm.uiState.value.phase)
            assertNull(vm.uiState.value.errorMessage)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recreatedViewModelResumesFromPersistedCheckpointStoreWithoutReparsing() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val checkpointStore = InMemoryImportCheckpointStore()
        val idGen = UuidV7Generator(clock, Random(99))
        val ride1 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1))
        val ride2 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_010_000_000L, setOf(hex2))
        val secondEntryGate = CompletableDeferred<ImportEntryOutcome>()
        var firstParseCount = 0

        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm1 = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
                checkpointStore = checkpointStore,
            )
            vm1.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, "arch-persist") {
                            firstParseCount++
                            ImportEntryOutcome.Parsed(ride1)
                        },
                        ImportCandidate("activities/2.fit", SourceProvider.FILE_IMPORT_FIT, "arch-persist") {
                            secondEntryGate.await()
                        },
                    ),
                ),
            )
            advanceUntilIdle()
            vm1.onIntent(BulkImportIntent.CancelImport)
            advanceUntilIdle()

            val vm2 = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
                checkpointStore = checkpointStore,
            )
            vm2.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, "arch-persist") {
                            firstParseCount++
                            ImportEntryOutcome.Parsed(ride1)
                        },
                        ImportCandidate("activities/2.fit", SourceProvider.FILE_IMPORT_FIT, "arch-persist") {
                            ImportEntryOutcome.Parsed(ride2)
                        },
                    ),
                ),
            )
            advanceUntilIdle()

            assertEquals(BulkImportPhase.COMPLETED, vm2.uiState.value.phase)
            assertEquals(1, firstParseCount)
            assertEquals(1, vm2.uiState.value.skippedCount)
            assertEquals(1, vm2.uiState.value.acceptedCount)
            assertEquals(2, storage.rides.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelBeforeStartCoroutineRunsStillReleasesGateForNextImport() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val idGen = UuidV7Generator(clock, Random(101))
        val ride1 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1))
        val ride2 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_020_000_000L, setOf(hex2))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
            )

            vm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/first.fit", SourceProvider.FILE_IMPORT_FIT, null) {
                            ImportEntryOutcome.Parsed(ride1)
                        },
                    ),
                ),
            )
            vm.onIntent(BulkImportIntent.CancelImport)
            vm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/second.fit", SourceProvider.FILE_IMPORT_FIT, null) {
                            ImportEntryOutcome.Parsed(ride2)
                        },
                    ),
                ),
            )
            advanceUntilIdle()

            assertEquals(BulkImportPhase.COMPLETED, vm.uiState.value.phase)
            assertEquals(1, vm.uiState.value.acceptedCount)
            assertEquals(1, storage.rides.size)
            assertTrue(ride2.id in storage.rides)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resetImmediatelyFollowedByStartImportSerializesCheckpointClearWithoutWipingUiState() = runTest {
        val clock = FakeClock(1_700_000_000_000L)
        val storage = FakeStoragePort()
        val clearGate = CompletableDeferred<Unit>()
        val backing = InMemoryImportCheckpointStore()
        val checkpointStore = object : ImportCheckpointStore {
            override suspend fun loadCompletedCheckpoints(): Set<ImportCheckpoint> =
                backing.loadCompletedCheckpoints()

            override suspend fun recordCheckpoint(checkpoint: ImportCheckpoint) {
                backing.recordCheckpoint(checkpoint)
            }

            override suspend fun clearCheckpoints() {
                clearGate.await()
                backing.clearCheckpoints()
            }
        }
        val idGen = UuidV7Generator(clock, Random(102))
        val ride1 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_000_000_000L, setOf(hex1))
        val ride2 = buildRide(idGen.next(), SourceProvider.FILE_IMPORT_FIT, 1_700_020_000_000L, setOf(hex2))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val vm = BulkImportViewModel(
                storagePort = storage,
                deduplicator = MultiSourceDeduplicator(),
                clock = clock,
                idGenerator = idGen,
                redactor = FakeRedactorPort(),
                scope = scope,
                checkpointStore = checkpointStore,
            )

            vm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/1.fit", SourceProvider.FILE_IMPORT_FIT, "arch-reset") {
                            ImportEntryOutcome.Parsed(ride1)
                        },
                    ),
                ),
            )
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.completedCheckpoints.size)

            vm.onIntent(BulkImportIntent.Reset)
            vm.onIntent(
                BulkImportIntent.StartImport(
                    listOf(
                        ImportCandidate("activities/2.fit", SourceProvider.FILE_IMPORT_FIT, "arch-reset") {
                            ImportEntryOutcome.Parsed(ride2)
                        },
                    ),
                ),
            )
            clearGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(BulkImportPhase.COMPLETED, vm.uiState.value.phase)
            assertEquals(1, vm.uiState.value.totalCount)
            assertEquals(1, vm.uiState.value.acceptedCount)
            assertEquals(setOf(ImportCheckpoint("arch-reset", "activities/2.fit")), vm.uiState.value.completedCheckpoints)
        } finally {
            scope.cancel()
        }
    }
}
