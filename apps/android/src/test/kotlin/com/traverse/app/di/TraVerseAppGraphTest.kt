package com.traverse.app.di

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.traverse.domain.model.PrivacyZone
import com.traverse.storage.StorageRepository
import com.traverse.storage.db.main.MainDatabase
import androidx.compose.runtime.mutableStateOf
import com.traverse.app.ui.flows.receiveAtlasPlan
import com.traverse.domain.entitlements.QuotaState
import java.util.concurrent.CyclicBarrier
import com.traverse.adapters.healthkit.HealthKitFetchResult
import com.traverse.adapters.healthkit.HealthKitImportOutcome
import com.traverse.adapters.healthkit.HealthKitSourceClient
import com.traverse.adapters.healthkit.HealthKitWorkoutRecord
import com.traverse.adapters.nativebridge.BicycleArchive
import com.traverse.adapters.nativebridge.CheckedRouteResponse
import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeRouteManeuver
import com.traverse.adapters.nativebridge.NativeRouteOptionsV3
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.model.GeoCoordinate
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
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BicycleAccessReason
import com.traverse.domain.quest.BicycleEvidence
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.OfflineRouteRequest
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.imports.BulkImportPhase
import com.traverse.presentation.imports.ImportCandidate
import com.traverse.presentation.imports.ImportEntryOutcome
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.storage.JvmStorageFactory
import com.traverse.storage.db.cache.UnlockedHexCacheDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TraVerseAppGraphTest {

    @Test
    fun wiresAllSevenViewModelsAcrossL2AndL3() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-app-graph-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(42))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val hexA = HexId(0x8a1f1d488007fffL)
            val hexB = HexId(0x8a1f1d48800ffffL)

            val fakeRec = InMemoryRecordingBridge()
            val fakeRoute = InMemoryRoutingBridge()
            val fakeFog = InMemoryFogPrepBridge()
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(fakeRec, fakeRoute, fakeFog),
                clock = clock,
                idGenerator = idGen,
                random = Random(7),
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                startCellResolver = { startRes8 },
                hexCenterResolver = { hex ->
                    when (hex) {
                        hexA -> GeoCoordinate(52.5145, 13.3501)
                        hexB -> GeoCoordinate(52.5200, 13.3600)
                        else -> null
                    }
                },
            )

            // 1. BikeGarageViewModel (L3 -> L2 storage)
            graph.bikeGarageViewModel.onIntent(BikeGarageIntent.AddBike(name = "Gravel Explorer", brand = "Canyon"))
            advanceUntilIdle()
            assertEquals(1, graph.bikeGarageViewModel.uiState.value.bikes.size)
            val bikeId = graph.bikeGarageViewModel.uiState.value.bikes.single().bike.id

            // 2. ActiveRideHudViewModel -> NativeRecordingAdapter -> StorageRepository
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId, title = "Tiergarten Loop"),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(52.5145, 13.3501, 1_770_000_001_000L, 34.0, 5.0, 6.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(52.5200, 13.3600, 1_770_000_061_000L, 35.0, 5.0, 6.5),
                    discoveredHexId = hexB,
                ),
            )
            advanceUntilIdle()

            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, graph.activeRideHudViewModel.uiState.value.phase)
            val completedRide = assertNotNull(graph.activeRideHudViewModel.uiState.value.completedRide)

            // 3. AtlasMapViewModel reads unlocked Hexes from StorageRepository + routes via NativeRoutingAdapter
            assertTrue(graph.routingAdapter.open("/synthetic/active_tiles.tar"))
            graph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
            graph.atlasMapViewModel.onIntent(
                AtlasMapIntent.CalculateRoute(
                    listOf(GeoCoordinate(52.5145, 13.3501), GeoCoordinate(52.5200, 13.3600)),
                ),
            )
            advanceUntilIdle()
            assertEquals(2, graph.atlasMapViewModel.uiState.value.territory.unlockedHexes.size)
            assertNotNull(graph.atlasMapViewModel.uiState.value.plannedRoute)

            // 4. PrivacyZoneViewModel creates a zone persisted in main.sqlite
            graph.privacyZoneViewModel.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Home",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 52.5145,
                    centerLonDeg = 13.3501,
                    radiusMeters = 500.0,
                ),
            )
            advanceUntilIdle()
            assertEquals(1, graph.privacyZoneViewModel.uiState.value.zones.size)

            // 5. PostRideSummaryViewModel loads finalized Ride and runs NativeCircleClipperAdapter
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(completedRide.id))
            advanceUntilIdle()
            assertEquals(completedRide.id, graph.postRideSummaryViewModel.uiState.value.ride?.id)
            assertEquals(1, graph.postRideSummaryViewModel.uiState.value.activePrivacyZoneCount)
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 123L))
            advanceUntilIdle()
            assertNotNull(graph.postRideSummaryViewModel.uiState.value.exportPreview)

            // 6. BulkImportViewModel imports a distinct GPX Ride through deduplicator into StorageRepository
            val importedRideId = idGen.next()
            val candidate = ImportCandidate(
                entryPath = "rides/tiergarten.gpx",
                sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                archiveHash = "sha256-synthetic-01",
                parse = {
                    ImportEntryOutcome.Parsed(
                        Ride(
                            id = importedRideId,
                            riderId = riderId,
                            startedAtMs = 1_770_010_000_000L,
                            endedAtMs = 1_770_011_000_000L,
                            distanceMeters = 4_200.0,
                            startH3Res8 = startRes8,
                            unlockedHexIds = setOf(hexB),
                            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
                        ),
                    )
                },
            )
            graph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(listOf(candidate)))
            advanceUntilIdle()
            assertEquals(BulkImportPhase.COMPLETED, graph.bulkImportViewModel.uiState.value.phase)
            assertEquals(1, graph.bulkImportViewModel.uiState.value.acceptedCount)

            // 7. PaywallViewModel evaluates offline 14d grace via RevenueCatEntitlementAdapter
            graph.storage.saveEntitlementState(
                PersistedEntitlementState(
                    planType = PlanType.PRO_ANNUAL,
                    paidThroughEpochMs = 1_770_000_000_000L + 5L * 86_400_000L,
                    lastVerifiedOnlineEpochMs = 1_770_000_000_000L - 86_400_000L,
                    maxSeenWallClockMs = 1_770_000_000_000L,
                    activeAccountId = "anon-rider-01",
                ),
            )
            graph.paywallViewModel.onIntent(PaywallIntent.RefreshEntitlement(isRideActive = false))
            advanceUntilIdle()
            assertEquals(AccessState.PRO_OFFLINE_GRACE, graph.paywallViewModel.uiState.value.accessState)

            // Verify unified native library naming invariant
            assertEquals("traverse_native_core", NativeLoaderConfig.UNIFIED_LIBRARY_NAME)

            // Clean idempotent teardown releases native handles and SQLite drivers
            assertTrue(graph.fogPrepAdapter.open())
            graph.close()
            assertTrue(graph.isClosed)
            assertFalse(graph.routingAdapter.isOpen())
            assertEquals(1, fakeRoute.closedActorCount)
            assertEquals(1, fakeFog.destroyedCount)
            graph.close()
            assertEquals(1, fakeRoute.closedActorCount)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun enforcesPhysicalMainAndHealthKitSqliteIsolation() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-hk-isolation-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(99))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val mainHex = HexId(0x8a1f1d488017fffL)
            val hkHex = HexId(0x8a1f1d48801ffffL)

            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val hkClient = object : HealthKitSourceClient {
                override suspend fun fetchCyclingWorkouts(sinceEpochMs: Long?): HealthKitFetchResult =
                    HealthKitFetchResult.Success(
                        listOf(
                            HealthKitWorkoutRecord(
                                externalWorkoutId = "hk-synthetic-01",
                                sourceBundleId = "com.apple.workout",
                                startedAtMs = 1_770_020_000_000L,
                                endedAtMs = 1_770_023_000_000L,
                                distanceMeters = 9_500.0,
                                startH3Res8 = startRes8,
                                unlockedHexIds = setOf(hkHex),
                            ),
                        ),
                    )
            }

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    InMemoryRecordingBridge(),
                    InMemoryRoutingBridge(),
                    InMemoryFogPrepBridge(),
                ),
                healthKitClient = hkClient,
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )

            graph.storage.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_000_000_000L,
                    endedAtMs = 1_770_001_000_000L,
                    distanceMeters = 3_100.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(mainHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )

            val outcome = graph.healthKitAdapter.importCyclingWorkouts(riderId)
            assertTrue(outcome is HealthKitImportOutcome.Completed)
            assertEquals(1, outcome.importedCount)
            assertTrue(paths.mainDbFile.exists())
            assertTrue(paths.healthKitDbFile.exists())
            assertEquals(1, graph.storage.getMainRidesOnly().size)
            assertEquals(1, graph.storage.getHealthKitRidesOnly().size)
            assertEquals(2, graph.storage.getLiveUnlockedHexes().size)

            graph.healthKitAdapter.purgeLocalHealthKitData()
            assertEquals(1, graph.storage.getMainRidesOnly().size)
            assertEquals(0, graph.storage.getHealthKitRidesOnly().size)
            assertEquals(setOf(mainHex), graph.storage.getLiveUnlockedHexes().map { it.id }.toSet())

            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun persistsImportCheckpointsAcrossGraphRecreation() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-checkpoint-restart-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(123))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val hexA = HexId(0x8a1f1d488027fffL)
            val paths = testStoragePaths(tempRoot)

            fun openGraph(): TraVerseAppGraph {
                val bundle = JvmStorageFactory.create(
                    mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                    hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                    cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
                )
                val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
                return TraVerseAppGraph.create(
                    riderId = riderId,
                    storageHandle = handle,
                    nativeBridges = TraVerseNativeBridges(
                        InMemoryRecordingBridge(),
                        InMemoryRoutingBridge(),
                        InMemoryFogPrepBridge(),
                    ),
                    clock = clock,
                    idGenerator = idGen,
                    parentScope = CoroutineScope(dispatcher),
                    ownsScope = false,
                )
            }

            var parseCalls = 0
            val candidate = ImportCandidate(
                entryPath = "activities/tiergarten_01.gpx",
                sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                archiveHash = "sha256-archive-restart-01",
                parse = {
                    parseCalls += 1
                    ImportEntryOutcome.Parsed(
                        Ride(
                            id = idGen.next(),
                            riderId = riderId,
                            startedAtMs = 1_770_030_000_000L,
                            endedAtMs = 1_770_031_000_000L,
                            distanceMeters = 5_400.0,
                            startH3Res8 = startRes8,
                            unlockedHexIds = setOf(hexA),
                            provenance = RideProvenance(sourceProvider = SourceProvider.FILE_IMPORT_GPX),
                        ),
                    )
                },
            )

            val firstGraph = openGraph()
            firstGraph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(listOf(candidate)))
            advanceUntilIdle()
            assertEquals(BulkImportPhase.COMPLETED, firstGraph.bulkImportViewModel.uiState.value.phase)
            assertEquals(1, firstGraph.bulkImportViewModel.uiState.value.acceptedCount)
            assertEquals(1, parseCalls)
            assertTrue(paths.importCheckpointsFile.isFile)
            firstGraph.close()

            // Recreate graph simulating process restart against the same persisted files
            val restartedGraph = openGraph()
            restartedGraph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(listOf(candidate)))
            advanceUntilIdle()
            assertEquals(BulkImportPhase.COMPLETED, restartedGraph.bulkImportViewModel.uiState.value.phase)
            assertEquals(0, restartedGraph.bulkImportViewModel.uiState.value.acceptedCount)
            assertEquals(1, restartedGraph.bulkImportViewModel.uiState.value.skippedCount)
            assertEquals(1, parseCalls)
            restartedGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rebuildsUnlockedHexCacheOnOpenAfterCacheEviction() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-cache-eviction-test").toFile()
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(55))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val savedHex = HexId(0x8a1f1d488037fffL)
            val paths = testStoragePaths(tempRoot)

            val initialBundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            initialBundle.repository.saveRide(
                Ride(
                    id = idGen.next(),
                    riderId = riderId,
                    startedAtMs = 1_770_000_000_000L,
                    endedAtMs = 1_770_001_000_000L,
                    distanceMeters = 2_500.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = setOf(savedHex),
                    provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
                ),
            )
            assertEquals(setOf(savedHex), initialBundle.repository.getLiveUnlockedHexes().map { it.id }.toSet())
            initialBundle.close()

            // Simulate OS clearing cacheDir or Android backup restore (main.sqlite survives, cache DB is missing/empty)
            assertTrue(paths.cacheDbFile.delete())

            val props = Properties().apply { put("foreign_keys", "true") }
            val mainDriver = JdbcSqliteDriver("jdbc:sqlite:${paths.mainDbFile.absolutePath}", props)
            val hkDriver = JdbcSqliteDriver("jdbc:sqlite:${paths.healthKitDbFile.absolutePath}", props)
            val freshCacheDriver = JdbcSqliteDriver("jdbc:sqlite:${paths.cacheDbFile.absolutePath}", props)
            UnlockedHexCacheDatabase.Schema.create(freshCacheDriver)

            val reopened = TraVerseAppGraph.openStorageHandle(
                paths = paths,
                mainDriver = mainDriver,
                hkDriver = hkDriver,
                cacheDriver = freshCacheDriver,
            )
            assertEquals(setOf(savedHex), reopened.repository.getLiveUnlockedHexes().map { it.id }.toSet())
            reopened.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun finalizesRideUsingNativeStartCellResolverWhenFixOmitsStartH3Hint() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-start-cell-resolver-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(77))
            val riderId = idGen.next()
            val expectedRes8 = HexId(0x881f1d4881fffffL)
            val hexA = HexId(0x8a1f1d488047fffL)
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            var resolverCalls = 0
            val recording = object : NativeRecordingBridge by InMemoryRecordingBridge() {
                override fun latLngToCell(lat: Double, lon: Double, resolution: Int): Long {
                    assertEquals(52.5145, lat)
                    assertEquals(13.3501, lon)
                    assertEquals(8, resolution)
                    resolverCalls++
                    return expectedRes8.raw
                }
            }
            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    recording,
                    InMemoryRoutingBridge(),
                    InMemoryFogPrepBridge(),
                ),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )

            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(52.5145, 13.3501, 1_770_000_001_000L, 34.0, 5.0, 6.0),
                    discoveredHexId = hexA,
                    startH3Res8 = null,
                ),
            )
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            assertEquals(RideRecordingPhase.SUMMARY, graph.activeRideHudViewModel.uiState.value.phase)
            assertEquals(expectedRes8, graph.activeRideHudViewModel.uiState.value.completedRide?.startH3Res8)
            assertEquals(1, resolverCalls)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun overrideQuarantinedDescentRestoresHexesOrFailsClosedWithoutCorruptingRide() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-descent-override-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(88))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val cleanHex = HexId(0x8a1f1d488057fffL)
            val descentHex = HexId(0x8a1f1d48805ffffL)
            val rideId = idGen.next()
            val quarantinedRide = Ride(
                id = rideId,
                riderId = riderId,
                startedAtMs = 1_770_000_000_000L,
                endedAtMs = 1_770_001_000_000L,
                distanceMeters = 1_500.0,
                startH3Res8 = startRes8,
                unlockedHexIds = setOf(cleanHex),
                track = Track(
                    id = idGen.next(),
                    rideId = rideId,
                    segments = listOf(
                        TrackSegment(
                            index = 0,
                            points = listOf(
                                TrackPoint(52.5145, 13.3501, 1_770_000_001_000L),
                                TrackPoint(52.5180, 13.3560, 1_770_000_040_000L),
                            ),
                            suspectedMotorized = true,
                        ),
                    ),
                ),
                provenance = RideProvenance(
                    sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                    integrityFlag = IntegrityFlag.TRIMMED_MOTORIZED,
                ),
            )

            // 1. Default fail-closed resolver must NOT clear suspectedMotorized or corrupt Ride
            val failClosedPaths = testStoragePaths(File(tempRoot, "fail-closed"))
            val failClosedBundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${failClosedPaths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${failClosedPaths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${failClosedPaths.cacheDbFile.absolutePath}",
            )
            failClosedBundle.repository.saveRide(quarantinedRide)
            val failClosedGraph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = TraVerseStorageHandle(failClosedBundle.repository, failClosedPaths) { failClosedBundle.close() },
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
            failClosedGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()
            failClosedGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()
            val unchangedRide = assertNotNull(failClosedGraph.storage.getRideById(rideId))
            assertEquals(IntegrityFlag.TRIMMED_MOTORIZED, unchangedRide.provenance.integrityFlag)
            assertTrue(unchangedRide.track!!.segments.single().suspectedMotorized)
            assertNotNull(failClosedGraph.postRideSummaryViewModel.uiState.value.errorMessage)
            failClosedGraph.close()

            // 2. Configured L0-backed resolver restores quarantined Hexes into Territory
            val wiredPaths = testStoragePaths(File(tempRoot, "wired"))
            val wiredBundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${wiredPaths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${wiredPaths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${wiredPaths.cacheDbFile.absolutePath}",
            )
            wiredBundle.repository.saveRide(quarantinedRide)
            val wiredGraph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = TraVerseStorageHandle(wiredBundle.repository, wiredPaths) { wiredBundle.close() },
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                trackHexResolver = { setOf(descentHex) },
            )
            wiredGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(rideId))
            advanceUntilIdle()
            wiredGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
            advanceUntilIdle()
            val updatedRide = assertNotNull(wiredGraph.storage.getRideById(rideId))
            assertEquals(IntegrityFlag.USER_OVERRIDDEN_DESCENT, updatedRide.provenance.integrityFlag)
            assertFalse(updatedRide.track!!.segments.single().suspectedMotorized)
            assertEquals(setOf(cleanHex, descentHex), wiredGraph.storage.getLiveUnlockedHexes().map { it.id }.toSet())
            wiredGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun defaultProductionGraphWiresSentryEuBackendForExitInfoAndUnhandledExceptions() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-obs-backend-graph-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(91))
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }

            val graph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )

            graph.observabilityHub.recordApplicationExitInfo(
                com.traverse.adapters.observability.ApplicationExitSummary(
                    reason = 3,
                    subreason = 19,
                    importance = 125,
                    pssKb = 65_536L,
                    rssKb = 98_304L,
                    activeWalFound = true,
                ),
            )
            graph.observabilityHub.drainNow()
            assertTrue(
                graph.observabilityHub.captureUnhandledException(
                    throwable = IllegalStateException("secret /data/user/0/com.traverse/home.fit 52.516275,13.377704"),
                    channel = com.traverse.adapters.observability.LogChannel.APP_ANDROID_LIFECYCLE,
                    isFatal = true,
                ),
                "Default Android production graph must wire active SentryEuAllowlistAdapter",
            )

            val diagFiles = paths.diagnosticsDirectory.listFiles()?.toList().orEmpty()
            val eventFile = diagFiles.firstOrNull { it.name.startsWith("sentry-event-") && it.name.endsWith(".envelope") }
            val fatalFile = diagFiles.firstOrNull { it.name.startsWith("sentry-fatal-") && it.name.endsWith(".envelope") }
            assertNotNull(eventFile, "Expected persisted Sentry non-fatal envelope for PREV_PROCESS_EXIT in ${diagFiles.map { it.name }}")
            assertNotNull(fatalFile, "Expected persisted Sentry fatal envelope in ${diagFiles.map { it.name }}")

            val eventLines = eventFile.readText().trimEnd('\n').split('\n')
            assertEquals(3, eventLines.size, "Sentry wire envelope must have 3 lines (header, item header, event payload)")
            assertTrue(eventLines[1].contains("\"type\":\"event\""), eventLines[1])
            assertTrue(eventLines[1].contains("\"length\":${eventLines[2].encodeToByteArray().size}"), eventLines[1])
            assertTrue(eventLines[2].contains("\"event\":\"PREV_PROCESS_EXIT\""), eventLines[2])
            assertTrue(eventLines[2].contains("\"active_wal_found\":true"), eventLines[2])

            val fatalLines = fatalFile.readText().trimEnd('\n').split('\n')
            assertEquals(3, fatalLines.size, "Fatal Sentry wire envelope must have 3 lines")
            assertTrue(fatalLines[1].contains("\"length\":${fatalLines[2].encodeToByteArray().size}"), fatalLines[1])
            assertTrue(fatalLines[2].contains("\"level\":\"fatal\""), fatalLines[2])
            assertTrue(fatalLines[2].contains("\"type\":\"IllegalStateException\""), fatalLines[2])
            assertFalse(fatalLines[2].contains("home.fit"), fatalLines[2])
            assertFalse(fatalLines[2].contains("52.516"), fatalLines[2])

            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun androidGraphInstallsDefaultUncaughtExceptionHandlerAndDefersNonFatalTelemetryDuringActiveRide() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-obs-lifecycle-crash-test").toFile()
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        var priorInvokedWith: Throwable? = null
        val spyPriorHandler = Thread.UncaughtExceptionHandler { _, t -> priorInvokedWith = t }
        Thread.setDefaultUncaughtExceptionHandler(spyPriorHandler)
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(97))
            val riderId = idGen.next()
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val postedEnvelopes = java.util.concurrent.CopyOnWriteArrayList<String>()
            val postThreads = java.util.concurrent.CopyOnWriteArrayList<String>()
            val postLatch = java.util.concurrent.CountDownLatch(1)
            val callerThreadName = Thread.currentThread().name
            val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"
            val storageGuard = com.traverse.adapters.observability.DiagnosticStorageGuard(
                com.traverse.adapters.observability.JvmDiagnosticFileSystem(paths.diagnosticsDirectory),
            )
            val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
                dsn = euDsn,
                storageGuard = storageGuard,
                httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, wireBody ->
                    postThreads.add(Thread.currentThread().name)
                    postedEnvelopes.add(wireBody)
                    postLatch.countDown()
                    true
                },
            )

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                sentryEuDsn = euDsn,
                telemetryTransport = transport,
            )

            // 1. Start Ride via public graph ActiveRideHudViewModel -> non-fatal telemetry MUST be deferred (0 uploads mid-ride)
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            graph.observabilityHub.emit(
                com.traverse.adapters.observability.LogRecord(
                    channel = com.traverse.adapters.observability.LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = com.traverse.adapters.observability.LogLevel.ERROR,
                    statusCode = 7,
                ),
            )
            graph.observabilityHub.drainNow()
            assertEquals(0, postedEnvelopes.size, "Non-fatal remote upload must be deferred during active Ride (ADR-006 §4.3)")

            // 2. Finish Ride via public graph ActiveRideHudViewModel -> flushes asynchronously on consumer thread (never blocking Ride save)
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertTrue(postLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Consumer thread did not flush deferred post-ride telemetry")
            assertEquals(1, postedEnvelopes.size, "Finishing Ride must flush deferred non-fatal telemetry")
            assertTrue(postedEnvelopes.single().contains("\"event\":\"WAL_APPEND_ERR\""))
            assertTrue(
                postThreads.all { it != callerThreadName && it == "traverse-obs-drainer" },
                "Post-ride network flush must run on background consumer thread, got $postThreads",
            )

            // 3. Default JVM UncaughtExceptionHandler captures scrubbed fatal envelope and chains prior handler
            val installedHandler = assertNotNull(Thread.getDefaultUncaughtExceptionHandler())
            assertTrue(installedHandler !== spyPriorHandler, "Graph must install default UncaughtExceptionHandler")
            val boom = IllegalStateException("secret /data/user/0/com.traverse/home.fit 52.516275,13.377704")
            installedHandler.uncaughtException(Thread.currentThread(), boom)
            assertEquals(boom, priorInvokedWith, "Prior UncaughtExceptionHandler must be chained")

            val fatalFile = paths.diagnosticsDirectory.listFiles()
                ?.firstOrNull { it.name.startsWith("sentry-fatal-") && it.name.endsWith(".envelope") }
            assertNotNull(fatalFile, "Uncaught exception handler must persist fatal Sentry Envelope to disk")
            val fatalText = fatalFile.readText()
            assertTrue(fatalText.contains("\"type\":\"IllegalStateException\""), fatalText)
            assertFalse(fatalText.contains("home.fit"), fatalText)
            assertFalse(fatalText.contains("52.516"), fatalText)

            // 4. Closing graph restores prior UncaughtExceptionHandler
            graph.close()
            assertEquals(spyPriorHandler, Thread.getDefaultUncaughtExceptionHandler())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun failedRideFinalizationAndResumeKeepNonFatalTelemetryDeferredUntilConfirmedFinish() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-failed-finalize-obs-test").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(778))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val postedEnvelopes = java.util.concurrent.CopyOnWriteArrayList<String>()
            val postLatch = java.util.concurrent.CountDownLatch(1)
            val euDsn = "https://publickey@o123456.ingest.de.sentry.io/42"
            val storageGuard = com.traverse.adapters.observability.DiagnosticStorageGuard(
                com.traverse.adapters.observability.JvmDiagnosticFileSystem(paths.diagnosticsDirectory),
            )
            val transport = com.traverse.adapters.observability.JvmDiskBackedSentryEuTransport(
                dsn = euDsn,
                storageGuard = storageGuard,
                httpPoster = com.traverse.adapters.observability.SentryEuHttpPoster { _, _, _, wireBody ->
                    postedEnvelopes.add(wireBody)
                    postLatch.countDown()
                    true
                },
            )

            val delegateRec = InMemoryRecordingBridge()
            var failFirstRecover = true
            val flakyRecordingBridge = object : NativeRecordingBridge by delegateRec {
                override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery {
                    if (failFirstRecover) {
                        failFirstRecover = false
                        return NativeWalRecovery(status = TvRecStatus.ERR_IO)
                    }
                    return delegateRec.recoverWal(path, gapBreakMs)
                }
            }

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = storageHandle,
                nativeBridges = TraVerseNativeBridges(flakyRecordingBridge, InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                startCellResolver = com.traverse.presentation.ride.StartCellResolverPort { startRes8 },
                sentryEuDsn = euDsn,
                telemetryTransport = transport,
            )

            val fixTimestampMs = 1_770_000_001_000L
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId))
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(
                        latDeg = 52.5200,
                        lonDeg = 13.4050,
                        timestampMs = fixTimestampMs,
                        horizontalAccuracyMeters = 4.0,
                        speedMps = 6.0,
                    ),
                    startH3Res8 = startRes8,
                ),
            )
            advanceUntilIdle()
            assertTrue(graph.observabilityHub.isRideActive())

            val rideId = assertNotNull(graph.activeRideHudViewModel.uiState.value.activeRideId)
            assertTrue(graph.recordingAdapter.isSessionOpen(rideId))
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            val pending = graph.activeRideHudViewModel.uiState.value
            assertEquals(RideRecordingPhase.PAUSED, pending.phase)
            assertEquals(1, pending.confirmedFixCount)
            assertNotNull(pending.errorMessage)
            assertTrue(pending.isSavePending)
            assertFalse(pending.gpsListeningRequired)
            assertFalse(graph.recordingAdapter.isSessionOpen(rideId))
            assertTrue(graph.storage.getMainRidesOnly().isEmpty())
            assertTrue(
                graph.observabilityHub.isRideActive(),
                "Failed WAL finalization returning to PAUSED must keep rideActive = true (ADR-006 §4.3)",
            )

            // ERR_IO follows closeWal: recording cannot resume, but telemetry stays deferred until commit.
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide)
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(TrackPoint(52.5201, 13.4051, timestampMs = fixTimestampMs + 1_000L)),
            )
            advanceUntilIdle()
            assertEquals(pending, graph.activeRideHudViewModel.uiState.value)
            assertTrue(graph.observabilityHub.isRideActive())
            graph.observabilityHub.emit(
                com.traverse.adapters.observability.LogRecord(
                    channel = com.traverse.adapters.observability.LogChannel.SDK_REC_WAL,
                    eventName = "WAL_APPEND_ERR",
                    level = com.traverse.adapters.observability.LogLevel.ERROR,
                    statusCode = 3,
                ),
            )
            graph.observabilityHub.drainNow()
            assertEquals(0, postedEnvelopes.size, "Pending save must keep non-fatal uploads deferred after a rejected ResumeRide")

            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.SUMMARY, graph.activeRideHudViewModel.uiState.value.phase)
            assertFalse(graph.observabilityHub.isRideActive())
            assertTrue(postLatch.await(5, java.util.concurrent.TimeUnit.SECONDS), "Confirmed Ride finish must flush deferred telemetry")
            assertEquals(1, postedEnvelopes.size)
            assertTrue(postedEnvelopes.single().contains("\"event\":\"WAL_APPEND_ERR\""))

            val saved = graph.storage.getMainRidesOnly().single()
            assertEquals(rideId, saved.id)
            assertEquals(fixTimestampMs, assertNotNull(saved.track).allPoints.single().timestampMs)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun routingAndFogNativeErrorsTriggerEventDrivenNativeFlightRecorderDrainWithoutManagedSignals() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-l0-drain-trigger-test").toFile()
        try {
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(999))
            val riderId = idGen.next()
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }

            val pendingNative = java.util.concurrent.ConcurrentLinkedQueue<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
            val drainedLatch = java.util.concurrent.CountDownLatch(2)
            val nativePort = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
                override fun drainBatch(maxRecords: Int): List<com.traverse.adapters.observability.NativeFlightRecorderRecord> {
                    val out = ArrayList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
                    while (out.size < maxRecords) {
                        val rec = pendingNative.poll() ?: break
                        out.add(rec)
                        drainedLatch.countDown()
                    }
                    return out
                }

                override fun totalDroppedCount(): Long = 0L

                override fun setChannelMinLevel(channelWireName: String, level: com.traverse.adapters.observability.LogLevel) = Unit
            }

            val failingRoutingBridge = object : NativeRoutingBridge by InMemoryRoutingBridge() {
                override fun route(
                    actorHandle: Long,
                    waypoints: List<GeoCoordinate>,
                    searchCutoffMeters: Double,
                    stepsFactor: Double,
                ): NativeRouteResponse {
                    pendingNative.add(
                        com.traverse.adapters.observability.NativeFlightRecorderRecord(
                            channelWireName = "sdk.route.actor",
                            eventName = "ROUTE_ERR",
                            levelCode = com.traverse.adapters.observability.LogLevel.ERROR.code,
                            statusCode = 4,
                            tidHash = 11L,
                            monoNs = 100L,
                            dictVersion = 1,
                            droppedCount = 0L,
                        ),
                    )
                    return NativeRouteResponse(status = TvRouteStatus.ERR_NO_PATH)
                }
            }
            val failingFogBridge = object : NativeFogPrepBridge by InMemoryFogPrepBridge() {
                override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus {
                    pendingNative.add(
                        com.traverse.adapters.observability.NativeFlightRecorderRecord(
                            channelWireName = "sdk.fog.prep",
                            eventName = "PREP_FRAME",
                            levelCode = com.traverse.adapters.observability.LogLevel.ERROR.code,
                            statusCode = 2,
                            tidHash = 12L,
                            monoNs = 200L,
                            dictVersion = 1,
                            droppedCount = 0L,
                        ),
                    )
                    return TvFogStatus.ERR_OUT_OF_MEMORY
                }
            }

            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    recording = InMemoryRecordingBridge(),
                    routing = failingRoutingBridge,
                    fogPrep = failingFogBridge,
                ),
                clock = clock,
                idGenerator = idGen,
                nativeFlightRecorder = nativePort,
            )

            assertTrue(graph.routingAdapter.open("/tmp/test-pack.tar"))
            val routeRes = graph.routingAdapter.computeRoute(
                listOf(GeoCoordinate(52.52, 13.40), GeoCoordinate(52.53, 13.41)),
            )
            assertEquals(null, routeRes)

            assertTrue(graph.fogPrepAdapter.open())
            val fogStatus = graph.fogPrepAdapter.submitViewport(
                NativeFogViewport(
                    minLat = 52.5,
                    maxLat = 52.6,
                    minLon = 13.3,
                    maxLon = 13.5,
                    zoom = 12.0,
                    pitchDeg = 0f,
                    padRatio = 0.1f,
                    generationId = 1L,
                ),
            )
            assertEquals(TvFogStatus.ERR_OUT_OF_MEMORY, fogStatus)

            assertTrue(
                drainedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS),
                "L0 routing and fog errors must wake background consumer and drain native records without any managed log signal",
            )
            val deadline = System.currentTimeMillis() + 3_000L
            while (graph.observabilityHub.retainedJsonlRecords().size < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
            val events = graph.observabilityHub.retainedJsonlRecords().map { it.ev }.toSet()
            assertTrue("ROUTE_ERR" in events, "Expected ROUTE_ERR in $events")
            assertTrue("PREP_FRAME" in events, "Expected PREP_FRAME in $events")
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsOverlappingMainAndHealthKitDirectories() {
        val tempRoot = Files.createTempDirectory("traverse-paths-test").toFile()
        try {
            val sharedDir = File(tempRoot, "shared")
            assertFailsWith<IllegalArgumentException> {
                TraVerseStoragePaths(
                    mainDbFile = File(sharedDir, "main.sqlite"),
                    healthKitDbFile = File(sharedDir, "hk.sqlite"),
                    cacheDbFile = File(tempRoot, "cache/unlocked_hexes.sqlite"),
                    walDirectory = File(tempRoot, "wal"),
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun wiresBlackBoxPathIntoObservabilityHubAndRecoversSanitizedWarnRecords() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-app-graph-blackbox-").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(91))
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }

            var configuredPath: String? = null
            var drainedOnce = false
            val fakeNativeFr = object : com.traverse.adapters.observability.NativeFlightRecorderPort {
                override fun drainBatch(maxRecords: Int) = emptyList<com.traverse.adapters.observability.NativeFlightRecorderRecord>()
                override fun totalDroppedCount(): Long = 0L
                override fun setChannelMinLevel(channelWireName: String, level: com.traverse.adapters.observability.LogLevel) = Unit
                override fun configureBlackBox(filePath: String, slotCount: Int, allowSmallForTests: Boolean): Boolean {
                    configuredPath = filePath
                    return true
                }
                override fun blackBoxStatus() = com.traverse.adapters.observability.BlackBoxStatus(
                    active = true,
                    fallbackToRam = false,
                    recoveredCount = 1L,
                    sessionGen = 2L,
                    slotCount = 4_096,
                )
                override fun drainRecoveredBlackBoxBatch(maxRecords: Int): List<com.traverse.adapters.observability.NativeFlightRecorderRecord> {
                    if (drainedOnce) return emptyList()
                    drainedOnce = true
                    return listOf(
                        com.traverse.adapters.observability.NativeFlightRecorderRecord(
                            channelWireName = com.traverse.adapters.observability.LogChannel.SDK_REC_WAL.wireName,
                            eventName = "WAL_CORRUPT_TAIL",
                            levelCode = com.traverse.adapters.observability.LogLevel.WARN.code,
                            statusCode = 4,
                            tidHash = 7L,
                            monoNs = 123_456L,
                            dictVersion = 1,
                            droppedCount = 0L,
                            kvs = listOf(
                                com.traverse.adapters.observability.LogKv(
                                    "trunc_bytes",
                                    com.traverse.adapters.observability.KvValue.U64(9uL),
                                ),
                                com.traverse.adapters.observability.LogKv(
                                    "path_hash",
                                    com.traverse.adapters.observability.KvValue.U64(999L.toULong()),
                                    com.traverse.adapters.observability.KvSensitivity.PATH,
                                ),
                            ),
                        ),
                    )
                }
            }

            val graph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    InMemoryRecordingBridge(),
                    InMemoryRoutingBridge(),
                    InMemoryFogPrepBridge(),
                ),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                nativeFlightRecorder = fakeNativeFr,
            )

            assertEquals(paths.blackBoxFile.absolutePath, configuredPath)
            assertTrue(graph.observabilityHub.blackBoxStatus().active)
            val recovered = graph.observabilityHub.recoveredBlackBoxJsonlRecords()
            assertEquals(1, recovered.size)
            assertEquals("WAL_CORRUPT_TAIL", recovered.single().ev)
            assertFalse("path_hash" in recovered.single().kv)
            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun sentryEuDsnEmptyFallbackStaysLocalSpoolAndRegionPackCdnUsesBuildConfigDefaultOrOverride() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-buildconfig-defaults-test").toFile()
        try {
            val configuredSentryDsn = com.traverse.app.BuildConfig.TRAVERSE_SENTRY_EU_DSN
            assertTrue(
                configuredSentryDsn.isEmpty() ||
                    com.traverse.adapters.observability.SentryEuOptions.isValidEuDsn(configuredSentryDsn),
                "BuildConfig.TRAVERSE_SENTRY_EU_DSN must be empty or a valid EU Sentry DSN",
            )
            assertEquals(
                com.traverse.adapters.observability.SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN,
                "".ifBlank { com.traverse.adapters.observability.SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN },
            )

            val fs = com.traverse.adapters.observability.InMemoryDiagnosticFileSystem()
            val storageGuard = com.traverse.adapters.observability.DiagnosticStorageGuard(fs)
            val envResolver = com.traverse.adapters.observability.RuntimeEnvironmentResolver(isDebugBuild = false)
            val firewall = com.traverse.adapters.observability.AllowlistPrivacyFirewall()

            for (rawDsn in listOf("", "   ", "https://key@o123.ingest.us.sentry.io/42", "http://key@o123.ingest.de.sentry.io/42")) {
                val adapter = TraVerseAppGraph.createProductionTelemetryBackend(
                    buildVersion = "1.0.0+2",
                    environmentResolver = envResolver,
                    firewall = firewall,
                    storageGuard = storageGuard,
                    sentryEuDsn = rawDsn,
                )
                assertEquals(
                    com.traverse.adapters.observability.SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN,
                    adapter.options.dsn,
                )
            }

            val validEuDsn = "https://publickey@o123456.ingest.de.sentry.io/42"
            val euAdapter = TraVerseAppGraph.createProductionTelemetryBackend(
                buildVersion = "1.0.0+2",
                environmentResolver = envResolver,
                firewall = firewall,
                storageGuard = storageGuard,
                sentryEuDsn = validEuDsn,
            )
            assertEquals(validEuDsn, euAdapter.options.dsn)

            val dispatcher = StandardTestDispatcher(testScheduler)
            val clock = Clock { 1_770_000_000_000L }
            val idGen = UuidV7Generator(clock, Random(149))
            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val sampleEntry = RegionPackCatalogEntry(
                packId = "ru-mow-moscow-center",
                displayName = "Moscow Center",
                bbox = RegionPackCatalogBBox(37.5, 55.5, 37.75, 55.75),
                totalBytes = 1024L,
                hexCount = 6730,
                manifestPath = "packs/ru-mow-moscow-center/2026.12.13/manifest.json",
                manifestSha256 = "0".repeat(64),
                epoch = "2026.12.13",
            )

            val defaultGraph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
            val expectedDefaultBase = assertNotNull(
                RegionPackCatalogClient.resolveConfiguredBaseUrl(
                    buildConfigUrl = com.traverse.app.BuildConfig.TRAVERSE_REGION_PACK_CDN_URL,
                ),
            ).trim().trimEnd('/')
            assertTrue(expectedDefaultBase.startsWith("https://"))
            assertEquals(
                "$expectedDefaultBase/packs/ru-mow-moscow-center/2026.12.13/manifest.json",
                defaultGraph.regionPackCatalogClient.manifestUrl(sampleEntry),
            )
            defaultGraph.close()

            val overridePaths = testStoragePaths(File(tempRoot, "override"))
            val overrideBundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${overridePaths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${overridePaths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${overridePaths.cacheDbFile.absolutePath}",
            )
            val overrideGraph = TraVerseAppGraph.create(
                riderId = idGen.next(),
                storageHandle = TraVerseStorageHandle(overrideBundle.repository, overridePaths) { overrideBundle.close() },
                nativeBridges = TraVerseNativeBridges(InMemoryRecordingBridge(), InMemoryRoutingBridge(), InMemoryFogPrepBridge()),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                regionPackCdnBaseUrl = "https://cdn.traverse.bike",
            )
            assertEquals(
                "https://cdn.traverse.bike/packs/ru-mow-moscow-center/2026.12.13/manifest.json",
                overrideGraph.regionPackCatalogClient.manifestUrl(sampleEntry),
            )
            overrideGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private enum class Handoff {
        REVOKE, BUSY, DELETE, CANCEL, CANCEL_PENDING, REPLAY, LAST_SLOT, SUPERSEDE,
        RECREATE, ACTOR, POLICY, DUPLICATE, LATE_BUSY, ACCOUNT, RETIRE, FINAL_POLICY, FINAL_ACTOR,
        IN_FLIGHT, OVERLAP, ABANDONED, AT_ACCEPT,
    }

    @Test
    fun busyAfterCommitWaitsAndReturnsTheChargedRoute() = checkRouteQuota(Handoff.LATE_BUSY)

    @Test
    fun accountChangeAfterProbeRejectsTheOldOffer() = checkRouteQuota(Handoff.ACCOUNT)

    @Test
    fun replacingAtlasSurfaceFencesOldPlanner() = checkRouteQuota(Handoff.RECREATE)

    @Test
    fun actorReopenedAfterProbeCannotSpend() = checkRouteQuota(Handoff.ACTOR)

    @Test
    fun changedPolicyAfterProbeCannotSpend() = checkRouteQuota(Handoff.POLICY)

    @Test
    fun duplicateWhileAccountingLeavesOriginalPanelIntact() = checkRouteQuota(Handoff.DUPLICATE)

    @Test
    fun revokeAfterRevalidationDoesNotChargeOrDeliver() = checkRouteQuota(Handoff.REVOKE)

    @Test
    fun busyActorRetainsCurrentRouteAndChargesOnce() = checkRouteQuota(Handoff.BUSY)

    @Test
    fun deletionBeforePanelAcceptanceKeepsQuota() = checkRouteQuota(Handoff.DELETE)

    @Test
    fun cancelledPanelKeepsQuota() = checkRouteQuota(Handoff.CANCEL)

    @Test
    fun cancelDuringAccountingLeavesPanelAndQuotaClosed() = checkRouteQuota(Handoff.CANCEL_PENDING)

    @Test
    fun supersededOfferCannotChargeNewSubmission() = checkRouteQuota(Handoff.SUPERSEDE)

    @Test
    fun acceptedOfferRedeliveredChargesOnce() = checkRouteQuota(Handoff.REPLAY)

    @Test
    fun independentOwnersCompeteForLastFreeSlot() = checkRouteQuota(Handoff.LAST_SLOT)

    @Test
    fun requestCancellationDoesNotRetireTheLiveSurface() = checkRouteQuota(Handoff.RETIRE)

    @Test
    fun revokedPolicyAtPublicationKeepsReceipt() = checkRouteQuota(Handoff.FINAL_POLICY)

    @Test
    fun reopenedActorAtPublicationKeepsReceipt() = checkRouteQuota(Handoff.FINAL_ACTOR)

    @Test
    fun writerBeforeSqlFencesANewOffer() = checkRouteQuota(Handoff.IN_FLIGHT)

    @Test
    fun overlappingPolicyWritersStayFencedThroughSqlFailure() = checkRouteQuota(Handoff.OVERLAP)

    @Test
    fun discardedPlannerCannotRevokeAppliedSurface() = checkRouteQuota(Handoff.ABANDONED)

    @Test
    fun lostGenerationBeforeAcceptEndsPendingPanel() = checkRouteQuota(Handoff.AT_ACCEPT)

    private fun checkRouteQuota(case: Handoff) = runTest {
        val root = Files.createTempDirectory("atlas-quota").toFile()
        val paths = testStoragePaths(root)
        val bundle = JvmStorageFactory.create(
            mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
            hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
            cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
        )
        val clock = Clock { 1_770_000_000_000L }
        val ids = UuidV7Generator(clock, Random(374))
        val a = GeoCoordinate(0.0, 0.0)
        val b = GeoCoordinate(0.0, 0.01)
        val cell = 0x8a11aa688007fffL
        val recording = object : NativeRecordingBridge by InMemoryRecordingBridge() {
            override fun latLngToCell(lat: Double, lon: Double, resolution: Int) = cell
            override fun cellToLatLng(cell: Long) = a
        }
        val armed = AtomicBoolean()
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val routing = object : NativeRoutingBridge by InMemoryRoutingBridge() {
            override fun routeIndexed(
                actorHandle: Long, waypoints: List<GeoCoordinate>, options: NativeRouteOptionsV3, archive: BicycleArchive,
            ) = CheckedRouteResponse(
                NativeRouteResponse(
                    TvRouteStatus.OK, distanceMeters = 1112.0, durationSeconds = 250.0,
                    tilesTraversed = 1, polyline6 = QuestRouteMetricsCalculator.encodePolyline(listOf(a, b)),
                    maneuvers = listOf(NativeRouteManeuver(1, 0, 1), NativeRouteManeuver(4, 1, 1)),
                ),
                BicycleEvidence.fromNative(1, 2, BicycleAccessReason.VERIFIED.ordinal, 1),
            )

            override fun validateIndexed(actorHandle: Long, archive: BicycleArchive, verifyContents: Boolean): Boolean {
                if (verifyContents && armed.compareAndSet(true, false)) {
                    entered.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
                return actorHandle > 0 && File(archive.path).isFile && archive.epoch == "test-epoch"
            }
        }
        fun createGraph(handle: TraVerseStorageHandle) = TraVerseAppGraph.create(
            riderId = ids.next(), storageHandle = handle,
            nativeBridges = TraVerseNativeBridges(recording, routing, InMemoryFogPrepBridge()),
            clock = clock, idGenerator = ids, random = Random(7),
            parentScope = CoroutineScope(StandardTestDispatcher(testScheduler)), ownsScope = false,
            regionPackCdnBaseUrl = null, hexCenterResolver = { a },
        )
        val writerEntered = CompletableDeferred<Unit>()
        val allowSql = CountDownLatch(1)
        val secondEntered = CompletableDeferred<Unit>()
        val allowSecond = CountDownLatch(1)
        val blockEntitlement = AtomicBoolean()
        val driver = object : SqlDriver by bundle.mainDriver {
            override fun execute(
                identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?,
            ): QueryResult<Long> {
                if (sql.contains("INSERT OR REPLACE INTO privacy_zones")) {
                    writerEntered.complete(Unit)
                    check(allowSql.await(15, TimeUnit.SECONDS))
                }
                if (sql.contains("INSERT OR REPLACE INTO entitlement_state") && blockEntitlement.get()) {
                    secondEntered.complete(Unit)
                    check(allowSecond.await(15, TimeUnit.SECONDS))
                }
                return bundle.mainDriver.execute(identifier, sql, parameters, binders)
            }
        }
        val repo = if (case == Handoff.IN_FLIGHT || case == Handoff.OVERLAP) {
            StorageRepository(MainDatabase(driver), bundle.hkDb, bundle.cacheDb)
        } else bundle.repository
        val graph = createGraph(TraVerseStorageHandle(repo, paths) { bundle.close() })
        val peer = if (case == Handoff.LAST_SLOT) {
            val other = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = JdbcSqliteDriver.IN_MEMORY, cacheUrl = JdbcSqliteDriver.IN_MEMORY,
            )
            createGraph(TraVerseStorageHandle(other.repository, paths) { other.close() })
        } else null
        try {
            advanceUntilIdle()
            val dir = graph.regionPackDirectory
            check(dir.mkdirs() || dir.isDirectory)
            File(dir, "manifest.json").writeText(
                """{"pack_id":"${dir.name}","pack_version":"test","graph_epoch_id":"test-epoch","bbox":{"min_lat":-1,"max_lat":1,"min_lon":-1,"max_lon":1}}"""
            )
            File(dir, "basemap.pmtiles").writeText("fixture")
            // A pre-opened actor and an empty tar bypass the device-only assembler on JVM.
            val tar = File(dir, "routing.tar").apply { createNewFile() }
            check(graph.routingAdapter.open(tar.path))
            val body = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                .putLong(cell).putShort(100).put(1).put(1).array()
            val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
                .put("TVHX".toByteArray()).putShort(1).put(10).put(0).putInt(1)
                .putShort(100).putShort(100).putInt(10000).putInt(CRC32().apply { update(body) }.value.toInt())
            File(dir, "hex_index.bin.zst").writeBytes(header.array() + body)
            val initial = requireNotNull(graph.regionPackRouting.currentRevision())
            val before = graph.storage.getQuotaState()
            assertTrue(before.smartQuestUsageEpochMs.isEmpty())
            val request = OfflineRouteRequest(a, b, 1112.0, BikeValhallaProfile.ROAD)
            val gate = CyclicBarrier(2)
            val probes = mutableListOf<IndexedGraphState>()
            var calls = 0
            val paused = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            lateinit var planner: AtlasOfflineRoutes
            var waited = false
            val epochBefore = graph.storage.routePolicy.value
            val writer = if (case == Handoff.IN_FLIGHT || case == Handoff.OVERLAP) {
                val zone = PrivacyZone(ids.next(), "fixture", PrivacyZoneKind.HOME, 0.0, 0.0, 500.0, 0.0, 0.0, clock.nowEpochMs())
                async(Dispatchers.IO) { graph.storage.savePrivacyZone(zone) }
            } else null
            if (writer != null) {
                writerEntered.await()
                check(graph.storage.routePolicy.value > epochBefore && graph.storage.getAllPrivacyZones().isEmpty())
                println("writer entered epoch=${graph.storage.routePolicy.value} zones=0")
            }
            val owner = RouteQuotaCommit { revision, probe, commit ->
                assertEquals(initial, revision)
                calls++
                when (case) {
                    Handoff.CANCEL_PENDING -> planner.cancel()
                    Handoff.RECREATE -> AtlasOfflineRoutes(graph).attach()
                    Handoff.DUPLICATE -> {
                        paused.complete(Unit)
                        resume.await()
                    }
                    Handoff.REVOKE -> assertTrue(graph.regionPackDownloader.deletePackFiles(dir.name))
                    Handoff.BUSY -> {
                        armed.set(true)
                        val archive = BicycleArchive(tar.path, "test-epoch")
                        async(Dispatchers.IO) {
                            check(graph.routingAdapter.revalidateIndexed(archive, graph.routingAdapter.graphRevision))
                        }
                        entered.await()
                    }
                    Handoff.LAST_SLOT -> gate.await(10, TimeUnit.SECONDS)
                    else -> Unit
                }
                val committed = graph.regionPackRouting.commitQuotaIfCurrent(revision, {
                    probe().also {
                        probes += it
                        if (case != Handoff.LATE_BUSY) release.countDown()
                    }
                }) {
                    when (case) {
                        Handoff.ACTOR -> {
                            graph.routingAdapter.close()
                            check(graph.routingAdapter.open(tar.path))
                        }
                        Handoff.POLICY -> graph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
                        Handoff.ACCOUNT -> graph.storage.saveEntitlementState(PersistedEntitlementState(activeAccountId = "other"))
                        else -> Unit
                    }
                    commit()
                }
                if (writer != null) {
                    check(committed && graph.storage.getAllPrivacyZones().isEmpty())
                    println("before policy SQL usage=${graph.storage.getQuotaState().smartQuestUsageEpochMs.size}")
                    allowSql.countDown()
                    writer.await()
                    check(graph.storage.getAllPrivacyZones().single().active)
                }
                if (case == Handoff.LATE_BUSY) {
                    check(committed && graph.storage.getQuotaState().smartQuestUsageEpochMs.size == 1)
                    armed.set(true)
                    val archive = BicycleArchive(tar.path, "test-epoch")
                    async(Dispatchers.IO) {
                        check(graph.routingAdapter.revalidateIndexed(archive, graph.routingAdapter.graphRevision))
                    }
                    entered.await()
                    check(probe() == IndexedGraphState.BUSY)
                }
                committed
            }
            planner = AtlasOfflineRoutes(graph, owner) {
                waited = true
                release.countDown()
                graph.routingAdapter.isOpen()
            }
            planner.attach()
            if (case == Handoff.OVERLAP) {
                val first = requireNotNull(writer)
                bundle.mainDriver.execute(null, """
                    CREATE TRIGGER reject_test_policy BEFORE INSERT ON entitlement_state
                    BEGIN SELECT RAISE(ABORT, 'test policy rejected'); END
                """.trimIndent(), 0)
                blockEntitlement.set(true)
                val second = async(Dispatchers.IO) {
                    runCatching { graph.storage.saveEntitlementState(PersistedEntitlementState(activeAccountId = "test")) }
                }
                secondEntered.await()
                assertNull(graph.storage.stableRoutePolicy)
                allowSql.countDown()
                first.await()
                assertNull(graph.storage.stableRoutePolicy)
                val blocked = planner.submit(request)
                val denied = planner.plan(blocked)
                assertNull(denied.offer)
                assertEquals("Данные изменились. Постройте маршрут заново.", denied.notice)
                assertEquals(before, graph.storage.getQuotaState())
                allowSecond.countDown()
                val failure = second.await().exceptionOrNull()
                assertTrue(failure?.message?.contains("test policy rejected") == true, failure?.message)
                assertEquals(epochBefore + 4, graph.storage.stableRoutePolicy)
                assertEquals(1, graph.storage.getAllPrivacyZones().size)
                assertNull(graph.storage.getEntitlementState().activeAccountId)
                assertEquals(0, calls)
                assertTrue(graph.storage.deletePrivacyZone(graph.storage.getAllPrivacyZones().single().id))
                assertEquals(epochBefore + 6, graph.storage.stableRoutePolicy)
                assertTrue(graph.storage.getAllPrivacyZones().isEmpty())
                assertStableSubmission(graph, request)
                return@runTest
            }
            val input = planner.submit(request)
            val submitted = mutableStateOf<AtlasSubmission?>(input)
            val panel = mutableStateOf<AtlasPlan?>(null)
            if (case == Handoff.ABANDONED) {
                AtlasOfflineRoutes(graph)
                println("after construction active=${input.active}")
                assertTrue(input.active, "unapplied planner retired the live surface")
                return@runTest
            }
            val proposal = planner.plan(input)
            if (writer != null) {
                try {
                    receiveAtlasPlan(planner, input, proposal, submitted, panel)
                } finally {
                    allowSql.countDown()
                    writer.await()
                }
                val usage = graph.storage.getQuotaState().smartQuestUsageEpochMs.size
                val zones = graph.storage.getAllPrivacyZones().size
                val visible = panel.value?.options?.isNotEmpty() == true
                println("after commit epoch=${graph.storage.routePolicy.value} zones=$zones offered=${proposal.offer!=null} visible=$visible ready=${panel.value?.ready} usage=$usage calls=$calls")
                assertEquals(1, zones)
                assertFalse(visible || panel.value?.ready == true, "old-policy plan escaped")
                assertNull(proposal.offer)
                assertEquals(0, calls)
                assertEquals(0, usage)
                assertEquals(epochBefore + 2, graph.storage.stableRoutePolicy)
                assertStableSubmission(graph, request)
                return@runTest
            }
            val offer = assertNotNull(proposal.offer, proposal.notice)
            assertFalse(proposal.ready)
            assertTrue(proposal.options.isEmpty())
            assertEquals(input.id, offer.submission.id)
            assertEquals(before, graph.storage.getQuotaState())
            assertNull(offer.confirmed())
            suspend fun deliver() = receiveAtlasPlan(planner, input, proposal, submitted, panel)
            if (case == Handoff.AT_ACCEPT) {
                val checked = AtlasPlan(offer = offer, stillCurrent = {
                    check(proposal.stillCurrent())
                    graph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
                    true
                })
                receiveAtlasPlan(planner, input, checked, submitted, panel)
                val stale = panel.value?.notice == "Данные изменились. Постройте маршрут заново."
                println("lost before accept stale=$stale pending=${panel.value == null} calls=$calls")
                assertTrue(stale, "obsolete request left the panel running")
                assertEquals(0, calls)
                assertEquals(before, graph.storage.getQuotaState())
                return@runTest
            }
            if (case == Handoff.RETIRE) {
                planner.cancel()
                assertFalse(input.active)
                val next = planner.submit(request)
                assertTrue(next.active)
                planner.detach()
                assertFalse(next.active)
                assertFalse(planner.submit(request).active)
                val replacement = AtlasOfflineRoutes(graph).also { it.attach() }
                val other = replacement.submit(request)
                planner.detach()
                assertTrue(other.active)
                assertEquals(before, graph.storage.getQuotaState())
                return@runTest
            }
            if (case == Handoff.FINAL_POLICY || case == Handoff.FINAL_ACTOR) {
                check(input.accept(offer))
                panel.value = proposal
                val route = planner.confirm(input, input.id, proposal)
                assertTrue(route.ready && route.mounted())
                when (case) {
                    Handoff.FINAL_ACTOR -> {
                        graph.routingAdapter.close()
                        check(graph.routingAdapter.open(tar.path))
                    }
                    else -> graph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
                }
                assertFalse(planner.publish(input, offer, route) {
                    panel.value = route
                    true
                })
                assertTrue(panel.value === proposal && !proposal.ready && proposal.options.isEmpty())
                assertEquals(AtlasRouteAdmission.Outcome.UNDELIVERED, graph.routeAdmission.pending(input.id))
                assertEquals(1, graph.storage.getQuotaState().smartQuestUsageEpochMs.size)
                assertEquals(1, calls)
                return@runTest
            }
            when (case) {
                Handoff.DUPLICATE -> {
                    val first = async { deliver() }
                    paused.await()
                    try {
                        assertTrue(panel.value === proposal && !proposal.ready)
                        deliver()
                        assertTrue(panel.value === proposal && !proposal.ready)
                        assertEquals(before, graph.storage.getQuotaState())
                    } finally {
                        resume.complete(Unit)
                    }
                    first.await()
                    val accepted = assertNotNull(panel.value)
                    assertTrue(accepted.ready && accepted.options.isNotEmpty())
                    deliver()
                    assertTrue(accepted === panel.value)
                    assertEquals(1, calls)
                    assertEquals(1, graph.storage.getQuotaState().smartQuestUsageEpochMs.size)
                    assertNull(graph.routeAdmission.pending(input.id))
                    return@runTest
                }
                Handoff.DELETE -> assertTrue(graph.regionPackDownloader.deletePackFiles(dir.name))
                Handoff.CANCEL -> planner.cancel()
                Handoff.SUPERSEDE -> submitted.value = planner.submit(request)
                Handoff.LAST_SLOT -> {
                    val second = requireNotNull(peer)
                    check(second.routingAdapter.open(tar.path))
                    val peerPlanner = AtlasOfflineRoutes(second, RouteQuotaCommit { revision, probe, commit ->
                        gate.await(10, TimeUnit.SECONDS)
                        second.regionPackRouting.commitQuotaIfCurrent(revision, probe, commit)
                    })
                    peerPlanner.attach()
                    val other = peerPlanner.submit(request)
                    val otherPanel = mutableStateOf<AtlasPlan?>(null)
                    val otherOffer = peerPlanner.plan(other)
                    assertNotNull(otherOffer.offer, otherOffer.notice)
                    check(other.id != input.id)
                    val prior = listOf(clock.nowEpochMs() - 2, clock.nowEpochMs() - 1)
                    graph.storage.saveQuotaState(QuotaState(smartQuestUsageEpochMs = prior))
                    val first = async(Dispatchers.IO) { deliver() }
                    val last = async(Dispatchers.IO) {
                        receiveAtlasPlan(peerPlanner, other, otherOffer, mutableStateOf<AtlasSubmission?>(other), otherPanel)
                    }
                    first.await()
                    last.await()
                    val outcomes = listOf(requireNotNull(panel.value), requireNotNull(otherPanel.value))
                    assertEquals(1, outcomes.count { it.ready })
                    assertEquals("Проверьте домашний регион и лимит квестов.", outcomes.single { !it.ready }.notice)
                    assertEquals(prior + clock.nowEpochMs(), graph.storage.getQuotaState().smartQuestUsageEpochMs)
                    assertEquals(graph.storage.getQuotaState(), second.storage.getQuotaState())
                    return@runTest
                }
                else -> Unit
            }
            deliver()
            if (case == Handoff.REPLAY) {
                assertTrue(panel.value?.ready == true)
                assertEquals(1, graph.storage.getQuotaState().smartQuestUsageEpochMs.size)
                val shown = panel.value
                assertTrue(planner.plan(input) === proposal)
                deliver()
                assertTrue(shown === panel.value)
                assertEquals(1, calls)
            }
            val after = graph.storage.getQuotaState()
            when (case) {
                Handoff.CANCEL, Handoff.SUPERSEDE -> {
                    assertNull(panel.value)
                    assertEquals(0, calls)
                    assertEquals(before, after)
                }
                Handoff.CANCEL_PENDING, Handoff.RECREATE, Handoff.ACTOR, Handoff.POLICY, Handoff.ACCOUNT -> {
                    assertEquals(1, calls)
                    assertTrue(panel.value?.ready == false && panel.value?.options?.isEmpty() == true)
                    assertEquals(before, after)
                }
                Handoff.REVOKE, Handoff.DELETE -> {
                    assertEquals(if (case == Handoff.REVOKE) 1 else 0, calls)
                    assertEquals(initial.files + 2, graph.regionPackRouting.currentRevision()?.files)
                    val plan = assertNotNull(panel.value)
                    assertFalse(plan.ready)
                    assertTrue(plan.options.isEmpty())
                    assertEquals("Данные изменились. Постройте маршрут заново.", plan.notice)
                    assertEquals(before, after)
                }
                Handoff.BUSY, Handoff.REPLAY, Handoff.LATE_BUSY -> {
                    if (case == Handoff.LATE_BUSY) {
                        assertTrue(waited)
                        assertTrue(input.accounted)
                        assertNull(graph.routeAdmission.pending(input.id))
                        assertEquals(1, calls)
                    }
                    if (case == Handoff.BUSY) assertEquals(listOf(IndexedGraphState.BUSY, IndexedGraphState.CURRENT), probes)
                    assertEquals(initial, graph.regionPackRouting.currentRevision())
                    val plan = assertNotNull(panel.value)
                    assertTrue(plan.ready && plan.options.isNotEmpty() && plan.stillCurrent())
                    assertEquals(listOf(clock.nowEpochMs()), after.smartQuestUsageEpochMs)
                }
                else -> error("unexpected scenario")
            }
        } finally {
            allowSql.countDown()
            allowSecond.countDown()
            release.countDown()
            peer?.close()
            graph.close()
            root.deleteRecursively()
        }
    }

    private suspend fun assertStableSubmission(graph: TraVerseAppGraph, request: OfflineRouteRequest) {
        val planner = AtlasOfflineRoutes(graph)
        planner.attach()
        val input = planner.submit(request)
        val proposal = planner.plan(input)
        val state = mutableStateOf<AtlasPlan?>(null)
        receiveAtlasPlan(planner, input, proposal, mutableStateOf<AtlasSubmission?>(input), state)
        assertTrue(state.value?.ready == true, state.value?.notice)
        assertEquals(1, graph.storage.getQuotaState().smartQuestUsageEpochMs.size)
        planner.detach()
    }

    @Test
    fun finishToRideProgressReaderToShareExportGatewayHonorsOpeningDeltasAndFailClosedPrivacy() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-opening-delta-e2e").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var nowMs = 1_770_100_000_000L
            val clock = Clock { nowMs }
            val idGen = UuidV7Generator(clock, Random(373))
            val riderId = idGen.next()
            val startRes8 = HexId(0x881f1d4881fffffL)
            val hexA = HexId(0x8a1f1d488007fffL)
            val hexB = HexId(0x8a1f1d48800ffffL)
            val hexC = HexId(0x8a1f1d488017fffL)

            val paths = testStoragePaths(tempRoot)
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            val graph = TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(
                    InMemoryRecordingBridge(),
                    InMemoryRoutingBridge(),
                    InMemoryFogPrepBridge(),
                ),
                clock = clock,
                idGenerator = idGen,
                random = Random(373),
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
                startCellResolver = { startRes8 },
                hexCenterResolver = { hex ->
                    when (hex) {
                        hexA -> GeoCoordinate(55.7512, 37.6184)
                        hexB -> GeoCoordinate(55.7530, 37.6210)
                        hexC -> GeoCoordinate(55.7700, 37.6440)
                        else -> null
                    }
                },
            )

            // 1. Finish Ride 1 with activeZones == 0 -> confirmed +2 in RideProgressReader & ShareExportGateway
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Утренний круг"))
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7512, 37.6184, nowMs + 1_000L, 140.0, 5.0, 6.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7530, 37.6210, nowMs + 61_000L, 145.0, 5.0, 4.5),
                    discoveredHexId = hexB,
                ),
            )
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride1 = assertNotNull(graph.activeRideHudViewModel.uiState.value.completedRide)
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(ride1.id))
            advanceUntilIdle()
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 11L))
            advanceUntilIdle()

            val rev1 = assertNotNull(graph.rideProgressReader.currentRevision())
            assertEquals(2, graph.rideProgressReader.forRide(ride1.id)?.confirmedNewHexCount)
            val exportDelta1 = graph.rideProgressReader.confirmedNewHexCountForExport(ride1.id, rev1)
            assertEquals(2, exportDelta1)
            val preview1 = assertNotNull(graph.postRideSummaryViewModel.uiState.value.exportPreview)
            val summaryText1 = com.traverse.app.ui.io.AndroidShareExportGateway.buildShareSummaryText(
                rideTitle = "Утренний круг",
                distanceKmText = "1.0",
                snapshot = preview1,
                activePrivacyZoneCount = 0,
                confirmedNewHexCount = exportDelta1,
            )
            assertTrue("+2 гекса" in summaryText1, "Expected +2 гекса in share summary: $summaryText1")

            // 2. Finish Ride 2 on the same hexes (repeat) -> proven 0 for Ride 2, Ride 1 export revoked
            nowMs += 3_600_000L
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Повторный круг"))
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7512, 37.6184, nowMs + 1_000L, 140.0, 5.0, 6.0),
                    discoveredHexId = hexA,
                    startH3Res8 = startRes8,
                ),
            )
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7530, 37.6210, nowMs + 61_000L, 145.0, 5.0, 4.5),
                    discoveredHexId = hexB,
                ),
            )
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride2 = assertNotNull(graph.activeRideHudViewModel.uiState.value.completedRide)
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(ride2.id))
            advanceUntilIdle()
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 22L))
            advanceUntilIdle()

            val rev2 = assertNotNull(graph.rideProgressReader.currentRevision())
            assertEquals(2, graph.rideProgressReader.forRide(ride1.id)?.confirmedNewHexCount)
            assertNull(graph.rideProgressReader.confirmedNewHexCountForExport(ride1.id, rev2))
            assertEquals(0, graph.rideProgressReader.forRide(ride2.id)?.confirmedNewHexCount)
            val exportDelta2 = graph.rideProgressReader.confirmedNewHexCountForExport(ride2.id, rev2)
            assertEquals(0, exportDelta2)
            val preview2 = assertNotNull(graph.postRideSummaryViewModel.uiState.value.exportPreview)
            val summaryText2 = com.traverse.app.ui.io.AndroidShareExportGateway.buildShareSummaryText(
                rideTitle = "Повторный круг",
                distanceKmText = "1.0",
                snapshot = preview2,
                activePrivacyZoneCount = 0,
                confirmedNewHexCount = exportDelta2,
            )
            assertTrue("0 гексов" in summaryText2, "Expected 0 гексов in repeat share summary: $summaryText2")

            // 3. Active Privacy Zone (> 0) -> fail-closed UNOBSERVABLE & ShareExportGateway hides hex metric
            graph.privacyZoneViewModel.onIntent(
                PrivacyZoneIntent.CreateZone(
                    name = "Дом",
                    kind = PrivacyZoneKind.HOME,
                    centerLatDeg = 55.7512,
                    centerLonDeg = 37.6184,
                    radiusMeters = 500.0,
                ),
            )
            advanceUntilIdle()

            nowMs += 3_600_000L
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Приватный круг"))
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7620, 37.6320, nowMs + 1_000L, 140.0, 5.0, 6.0),
                    discoveredHexId = hexC,
                    startH3Res8 = startRes8,
                ),
            )
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7660, 37.6380, nowMs + 121_000L, 145.0, 5.0, 5.0),
                    discoveredHexId = hexC,
                ),
            )
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.RecordFix(
                    point = TrackPoint(55.7700, 37.6440, nowMs + 241_000L, 150.0, 5.0, 5.0),
                    discoveredHexId = hexC,
                ),
            )
            advanceUntilIdle()
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val ride3 = assertNotNull(graph.activeRideHudViewModel.uiState.value.completedRide)
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(ride3.id))
            advanceUntilIdle()
            graph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.PrepareExportPreview(seed = 33L))
            advanceUntilIdle()

            val rev3 = assertNotNull(graph.rideProgressReader.currentRevision())
            assertNull(rev3.policyVersion)
            assertNull(graph.rideProgressReader.forRide(ride3.id)?.confirmedNewHexCount)
            val exportDelta3 = graph.rideProgressReader.confirmedNewHexCountForExport(ride3.id, rev3)
            assertNull(exportDelta3)
            val preview3 = assertNotNull(graph.postRideSummaryViewModel.uiState.value.exportPreview)
            val summaryText3 = com.traverse.app.ui.io.AndroidShareExportGateway.buildShareSummaryText(
                rideTitle = "Приватный круг",
                distanceKmText = "1.0",
                snapshot = preview3,
                activePrivacyZoneCount = 1,
                confirmedNewHexCount = exportDelta3,
            )
            assertFalse("гекс" in summaryText3, "Privacy zone share summary must omit hex count: $summaryText3")
            assertTrue("Privacy Zone: скрыто 1 зон" in summaryText3)

            graph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun testStoragePaths(root: File): TraVerseStoragePaths {
        val mainDir = File(root, "storage").apply { mkdirs() }
        val hkDir = File(root, "healthkit").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val walDir = File(root, "wal").apply { mkdirs() }
        return TraVerseStoragePaths(
            mainDbFile = File(mainDir, "main.sqlite"),
            healthKitDbFile = File(hkDir, "hk.sqlite"),
            cacheDbFile = File(cacheDir, "unlocked_hexes.sqlite"),
            walDirectory = walDir,
        )
    }
}

private class InMemoryRecordingBridge : NativeRecordingBridge {
    private var nextHandle = 1L
    private val pathByHandle = linkedMapOf<Long, String>()
    private val fixesByPath = linkedMapOf<String, MutableList<NativeGpsFix>>()

    override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_REC_ABI_VERSION

    override fun h3PinMajor(): Int = NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR

    override fun openWal(path: String): Long {
        val handle = nextHandle++
        pathByHandle[handle] = path
        fixesByPath.getOrPut(path) { mutableListOf() }
        return handle
    }

    override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus {
        val path = pathByHandle[walHandle] ?: return TvRecStatus.ERR_INVALID_ARG
        fixesByPath.getValue(path).add(fix)
        return TvRecStatus.OK
    }

    override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery {
        val fixes = fixesByPath[path]?.toList() ?: return NativeWalRecovery(TvRecStatus.ERR_IO)
        return NativeWalRecovery(
            status = TvRecStatus.OK,
            fixes = fixes,
            formatVersion = 1,
            segmentCount = if (fixes.isEmpty()) 0 else 1,
        )
    }

    override fun closeWal(walHandle: Long): TvRecStatus =
        if (pathByHandle.remove(walHandle) != null) TvRecStatus.OK else TvRecStatus.ERR_INVALID_ARG

    override fun clipCircles(
        points: List<NativeGpsFix>,
        circles: List<NativeClipCircle>,
        minTrimMeters: Double,
        maxTrimMeters: Double,
        seed: Long,
    ): NativeClipResult =
        NativeClipResult(
            status = TvRecStatus.OK,
            points = points.drop(1),
            segmentCount = if (points.size > 1) 1 else 0,
            appliedTrimMeters = minTrimMeters,
        )
}

private class InMemoryRoutingBridge : NativeRoutingBridge {
    private var nextHandle = 1L
    var closedActorCount: Int = 0
        private set

    override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION

    override fun openActor(tilesTarPath: String): Long = nextHandle++

    override fun closeActor(actorHandle: Long) {
        if (actorHandle > 0L) closedActorCount++
    }

    override fun workerStackSize(actorHandle: Long): Long = NativeLoaderConfig.MIN_ROUTER_STACK_BYTES

    override fun route(
        actorHandle: Long,
        waypoints: List<GeoCoordinate>,
        searchCutoffMeters: Double,
        stepsFactor: Double,
    ): NativeRouteResponse =
        NativeRouteResponse(
            status = TvRouteStatus.OK,
            distanceMeters = 1_250.0,
            durationSeconds = 250.0,
            maxSnapDistanceMeters = 4.0,
            tilesTraversed = 1,
            polyline6 = "synthetic_poly6",
        )
}

private class InMemoryFogPrepBridge : NativeFogPrepBridge {
    private var nextHandle = 1L
    var destroyedCount: Int = 0
        private set

    override fun abiVersion(): Int = NativeLoaderConfig.EXPECTED_FOG_ABI_VERSION

    override fun h3PinMajor(): Int = NativeLoaderConfig.EXPECTED_H3_PIN_MAJOR

    override fun create(): Long = nextHandle++

    override fun destroy(handle: Long) {
        if (handle > 0L) destroyedCount++
    }

    override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus = TvFogStatus.OK

    override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus = TvFogStatus.OK

    override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus = TvFogStatus.OK

    override fun acquireLatest(handle: Long): NativeFogGeometry = NativeFogGeometry(status = TvFogStatus.OK)

    override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry =
        NativeFogGeometry(status = TvFogStatus.OK)

    override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry =
        NativeFogGeometry(status = TvFogStatus.OK, generationId = viewport.generationId)

    override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit
}
