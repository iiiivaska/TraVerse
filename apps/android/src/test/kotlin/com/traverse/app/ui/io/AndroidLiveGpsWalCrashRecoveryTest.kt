package com.traverse.app.ui.io

import android.Manifest
import android.os.Build
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStorageHandle
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.model.Bike
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidLiveGpsWalCrashRecoveryTest {

    @Test
    fun runtimePermissionPolicyCoversApi28To35NotificationAndRationaleStates() {
        val preTiramisu = AndroidRuntimePermissionPolicy.requiredPermissionsForSdk(Build.VERSION_CODES.S_V2)
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            preTiramisu.toList(),
        )

        val api33Plus = AndroidRuntimePermissionPolicy.requiredPermissionsForSdk(Build.VERSION_CODES.TIRAMISU)
        assertEquals(
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            ),
            api33Plus.toList(),
        )

        assertEquals(
            AndroidPermissionRequestDecision.READY,
            AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
                hasFineLocation = true,
                hasCoarseLocation = true,
                shouldShowLocationRationale = false,
                hasRequestedBefore = false,
            ),
        )
        assertEquals(
            AndroidPermissionRequestDecision.READY,
            AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
                hasFineLocation = false,
                hasCoarseLocation = true,
                shouldShowLocationRationale = false,
                hasRequestedBefore = true,
            ),
        )
        assertEquals(
            AndroidPermissionRequestDecision.REQUEST_SYSTEM,
            AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
                hasFineLocation = false,
                hasCoarseLocation = false,
                shouldShowLocationRationale = false,
                hasRequestedBefore = false,
            ),
        )
        assertEquals(
            AndroidPermissionRequestDecision.SHOW_RATIONALE,
            AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
                hasFineLocation = false,
                hasCoarseLocation = false,
                shouldShowLocationRationale = true,
                hasRequestedBefore = true,
            ),
        )
        assertEquals(
            AndroidPermissionRequestDecision.DEGRADED_DENIED,
            AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
                hasFineLocation = false,
                hasCoarseLocation = false,
                shouldShowLocationRationale = false,
                hasRequestedBefore = true,
            ),
        )

        val (title33, body33) = AndroidRuntimePermissionPolicy.showPermissionRationaleContent(Build.VERSION_CODES.TIRAMISU)
        assertTrue(title33.isNotBlank())
        assertTrue(body33.contains("WAL"))
        assertTrue(body33.contains("Уведомления"))
        assertFalse(Regex("""\d+\.\d{3,}""").containsMatchIn("$title33 $body33"))
    }

    @Test
    fun fgsGuardsRejectApi34MissingFgsPermissionBackgroundStartAndRevokedLocationWithoutThrowing() {
        val grantedForeground = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = true,
            hasCoarseLocation = true,
            isAppInForeground = true,
        )
        assertTrue(
            TraVerseRideRecordingService.canStartForegroundLocationService(
                snapshot = grantedForeground,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasForegroundServiceLocationPermission = true,
            ),
        )
        // Bug Hypothesis 2: API 34+ without FOREGROUND_SERVICE_LOCATION must fail closed (false, zero SecurityException)
        assertFalse(
            TraVerseRideRecordingService.canStartForegroundLocationService(
                snapshot = grantedForeground,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasForegroundServiceLocationPermission = false,
            ),
        )
        // Background start on Android 14+ must fail closed (false, zero ForegroundServiceStartNotAllowedException)
        val grantedBackground = grantedForeground.copy(isAppInForeground = false)
        assertFalse(
            TraVerseRideRecordingService.canStartForegroundLocationService(
                snapshot = grantedBackground,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasForegroundServiceLocationPermission = true,
            ),
        )
        // Revoked location permission must fail closed
        val revoked = AndroidLocationFeedMapper.permissionSnapshot(
            hasFineLocation = false,
            hasCoarseLocation = false,
            isAppInForeground = true,
        )
        assertFalse(
            TraVerseRideRecordingService.canStartForegroundLocationService(
                snapshot = revoked,
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                hasForegroundServiceLocationPermission = true,
            ),
        )
    }

    @Test
    fun locationMapperAndStationaryDriftFilterRejectInvalidFixesBeforeWal() {
        // Bug Hypothesis 4: horizontalAccuracy <= 0, > 50m, NaN, mock provider, and stationary drift filtered before WAL
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 0.0, speedMps = 5.0, isMockLocation = false,
            ),
        )
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = -5.0, speedMps = 5.0, isMockLocation = false,
            ),
        )
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 55.0, speedMps = 5.0, isMockLocation = false,
            ),
        )
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = Double.NaN, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, isMockLocation = false,
            ),
        )
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = Double.NaN, speedMps = 5.0, isMockLocation = false,
            ),
        )
        assertNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 5.0, speedMps = 5.0, isMockLocation = true,
            ),
        )

        val driftFilter = AndroidStationaryDriftFilter()
        val anchor = assertNotNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.7500, lonDeg = 37.6000, timestampMs = 1_770_000_000_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 6.0, speedMps = 0.2, isMockLocation = false,
            ),
        )
        assertTrue(driftFilter.accept(anchor))

        val stationaryJitter = assertNotNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.75003, lonDeg = 37.60003, timestampMs = 1_770_000_001_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 7.0, speedMps = 0.1, isMockLocation = false,
            ),
        )
        assertFalse(driftFilter.accept(stationaryJitter))

        val movingPoint = assertNotNull(
            AndroidLocationFeedMapper.toTrackPoint(
                latDeg = 55.75025, lonDeg = 37.6000, timestampMs = 1_770_000_002_000L,
                altitudeMeters = 140.0, horizontalAccuracyMeters = 6.0, speedMps = 6.0, isMockLocation = false,
            ),
        )
        assertTrue(driftFilter.accept(movingPoint))
    }

    @Test
    fun oneHzWalCrashRecoveryE2ERecoversRideTrackHexesAndBikeMileageIdempotently() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-wal-crash-e2e").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(133))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)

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
                nativeBridges = TraVerseNativeBridges(jni.recording, jni.routing, jni.fogPrep),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
        }

        try {
            // Session 1: Create primary Bike, record 1Hz fixes across a 45s OEM-kill gap into real WAL on disk,
            // then abruptly terminate WITHOUT FinishRide!
            val graph1 = openGraph()
            val bikeId = idGen.next()
            graph1.storage.saveBike(
                Bike(
                    id = bikeId,
                    name = "Canyon Grail",
                    isPrimary = true,
                    cumulativeDistanceMeters = 1_000.0,
                    createdAtMs = 1_770_000_000_000L,
                ),
            )

            graph1.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = bikeId, title = "Morning Crash Test"),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph1.activeRideHudViewModel.uiState.value.phase)
            val crashedRideId = assertNotNull(graph1.activeRideHudViewModel.uiState.value.activeRideId)

            val driftFilter = AndroidStationaryDriftFilter()
            val baseLat = 55.7500
            val baseLon = 37.6000
            val cosLat = cos(Math.toRadians(baseLat))
            val stepLon = 6.5 / (111_320.0 * cosLat) // ~23.4 km/h cycling at 1 Hz
            val baseTs = 1_770_000_000_000L

            var acceptedCount = 0
            for (sec in 0 until 20) {
                val pt = assertNotNull(
                    AndroidLocationFeedMapper.toTrackPoint(
                        latDeg = baseLat,
                        lonDeg = baseLon + sec * stepLon,
                        timestampMs = baseTs + sec * 1_000L,
                        altitudeMeters = 140.0,
                        horizontalAccuracyMeters = 5.0,
                        speedMps = 6.5,
                        isMockLocation = false,
                    ),
                )
                assertTrue(driftFilter.accept(pt))
                graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(pt))
                acceptedCount++
            }
            // Simulate 45-second OEM background pause gap (> 30s WAL gap break -> must split into segment 2!)
            for (sec in 0 until 20) {
                val pt = assertNotNull(
                    AndroidLocationFeedMapper.toTrackPoint(
                        latDeg = baseLat + 0.0004,
                        lonDeg = baseLon + (25 + sec) * stepLon,
                        timestampMs = baseTs + 65_000L + sec * 1_000L,
                        altitudeMeters = 140.0,
                        horizontalAccuracyMeters = 5.0,
                        speedMps = 6.5,
                        isMockLocation = false,
                    ),
                )
                assertTrue(driftFilter.accept(pt))
                graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(pt))
                acceptedCount++
            }
            advanceUntilIdle()
            assertEquals(40, graph1.activeRideHudViewModel.uiState.value.confirmedFixCount)
            assertEquals(40, acceptedCount)

            // Verify zero Ride persisted yet (crash happens BEFORE FinishRide!)
            assertNull(graph1.storage.getRideById(crashedRideId))
            val walFile = File(paths.walDirectory, "active_ride_${crashedRideId.value}.wal")
            assertTrue(walFile.isFile && walFile.length() > 8L)

            // Abrupt termination: close graph handles without FinishRide and append a torn 17-byte partial frame
            graph1.close()
            FileOutputStream(walFile, true).use { it.write(ByteArray(17) { 0x55 }) }

            // Cold Restart #1: brand-new graph on same directory recovers Ride, Track (2 clean segments), Hexes & Bike distance
            val graph2 = openGraph()
            val recoveredFirst = AndroidWalCrashRecovery.recoverPendingRides(
                appGraph = graph2,
                removeWalAfterPersist = false, // Keep WAL to simulate second crash before unlink (Bug Hypothesis 3)
            )
            assertEquals(1, recoveredFirst.size)
            val recoveredRide = recoveredFirst.single()
            assertEquals(crashedRideId, recoveredRide.id)
            assertEquals(IntegrityFlag.CLEAN, recoveredRide.provenance.integrityFlag)
            val track = assertNotNull(recoveredRide.track)
            assertEquals(40, track.allPoints.size)
            assertEquals(2, track.segments.size, "45s gap must split into 2 distinct TrackSegments without straight-line bridging")
            assertTrue(recoveredRide.unlockedHexIds.size >= 2)
            assertTrue(recoveredRide.res7FilterHexIds.isNotEmpty())
            assertTrue(recoveredRide.distanceMeters in 200.0..300.0, "Distance should exclude the 45s gap jump, got ${recoveredRide.distanceMeters}")

            val liveHexesAfterFirst = graph2.storage.getLiveUnlockedHexes().mapTo(linkedSetOf()) { it.id }
            assertEquals(recoveredRide.unlockedHexIds, liveHexesAfterFirst)
            graph2.storage.rebuildUnlockedHexes()
            assertEquals(liveHexesAfterFirst, graph2.storage.getLiveUnlockedHexes().mapTo(linkedSetOf()) { it.id })

            val bikeAfterFirst = assertNotNull(graph2.storage.getBikeById(bikeId))
            val expectedBikeDistance = 1_000.0 + recoveredRide.distanceMeters
            assertEquals(expectedBikeDistance, bikeAfterFirst.cumulativeDistanceMeters, 0.01)
            graph2.close()

            // Cold Restart #2 with the SAME WAL file still on disk: MUST be 100% idempotent (0 duplicates, 0 doubled Bike mileage!)
            val graph3 = openGraph()
            val recoveredSecond = AndroidWalCrashRecovery.recoverPendingRides(
                appGraph = graph3,
                removeWalAfterPersist = true,
            )
            assertTrue(recoveredSecond.isEmpty(), "Already-recovered WAL must not be re-ingested on second launch")
            assertFalse(walFile.exists(), "Stale WAL file should be removed after idempotent confirmation")
            assertEquals(1, graph3.storage.getMainRidesOnly().size)
            val bikeAfterSecond = assertNotNull(graph3.storage.getBikeById(bikeId))
            assertEquals(expectedBikeDistance, bikeAfterSecond.cumulativeDistanceMeters, 0.001)
            assertEquals(liveHexesAfterFirst, graph3.storage.getLiveUnlockedHexes().mapTo(linkedSetOf()) { it.id })
            graph3.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun transientWalRecoveryFailurePreservesWalFileForNextLaunch() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-wal-transient-err").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(201))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)

        fun openGraph(recordingBridge: NativeRecordingBridge): TraVerseAppGraph {
            val bundle = JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
                hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
                cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
            )
            val handle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() }
            return TraVerseAppGraph.create(
                riderId = riderId,
                storageHandle = handle,
                nativeBridges = TraVerseNativeBridges(recordingBridge, jni.routing, jni.fogPrep),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
        }

        try {
            val graph1 = openGraph(jni.recording)
            graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Transient Error Ride"))
            advanceUntilIdle()
            val rideId = assertNotNull(graph1.activeRideHudViewModel.uiState.value.activeRideId)
            for (sec in 0 until 10) {
                val pt = assertNotNull(
                    AndroidLocationFeedMapper.toTrackPoint(
                        latDeg = 55.7500, lonDeg = 37.6000 + sec * 0.0001,
                        timestampMs = 1_770_000_000_000L + sec * 1_000L,
                        altitudeMeters = 140.0, horizontalAccuracyMeters = 5.0, speedMps = 6.0, isMockLocation = false,
                    ),
                )
                graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(pt))
            }
            advanceUntilIdle()
            graph1.close()

            val walFile = AndroidWalCrashRecovery.walFileFor(paths.walDirectory, rideId)
            assertTrue(walFile.isFile)

            // Simulate transient I/O error during recoverWal -> track == null must NEVER delete WAL file (ADR-003 §2.3 T-1).
            val transientFailBridge = object : NativeRecordingBridge by jni.recording {
                override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery =
                    NativeWalRecovery(
                        status = TvRecStatus.ERR_IO,
                        fixes = emptyList(),
                        formatVersion = 1,
                        droppedCorruptTail = false,
                        segmentCount = 0,
                        gapBreakCount = 0,
                        truncatedTailBytes = 0L,
                    )
            }
            val failedGraph = openGraph(transientFailBridge)
            val failedRecovered = AndroidWalCrashRecovery.recoverPendingRides(failedGraph, removeWalAfterPersist = true)
            assertTrue(failedRecovered.isEmpty())
            assertTrue(walFile.isFile, "WAL file must stay on disk when recoverRideFromWal returns null")
            failedGraph.close()

            // Subsequent healthy launch recovers all 10 fixes cleanly with zero loss.
            val healthyGraph = openGraph(jni.recording)
            val recovered = AndroidWalCrashRecovery.recoverPendingRides(healthyGraph, removeWalAfterPersist = true)
            assertEquals(1, recovered.size)
            assertEquals(10, recovered.single().track?.allPoints?.size)
            assertFalse(walFile.exists())
            healthyGraph.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun finalizedAndDeletedRideIsNotResurrectedAfterRestart() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-wal-no-resurrect").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(202))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)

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
                nativeBridges = TraVerseNativeBridges(jni.recording, jni.routing, jni.fogPrep),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
        }

        try {
            // 1. Finish ride normally and unlink WAL (mirroring TraVerseAppRoot RideFinalized handler)
            val graph1 = openGraph()
            graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Ride To Delete"))
            advanceUntilIdle()
            for (sec in 0 until 8) {
                val pt = assertNotNull(
                    AndroidLocationFeedMapper.toTrackPoint(
                        latDeg = 55.7500, lonDeg = 37.6000 + sec * 0.0001,
                        timestampMs = 1_770_000_000_000L + sec * 1_000L,
                        altitudeMeters = 140.0, horizontalAccuracyMeters = 5.0, speedMps = 6.0, isMockLocation = false,
                    ),
                )
                val hex = graph1.h3.cell(com.traverse.domain.model.GeoCoordinate(pt.latDeg, pt.lonDeg), 10)
                graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.RecordFix(pt, discoveredHexId = hex))
            }
            advanceUntilIdle()
            graph1.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
            advanceUntilIdle()

            val completedRide = assertNotNull(graph1.activeRideHudViewModel.uiState.value.completedRide)
            // INVARIANT: ADR-003 §2.3 — TraVerseAppGraph immediately unlinks finalized WAL even with 0 UI subscribers;
            // subsequent UI-layer cleanup is a safe idempotent no-op.
            assertFalse(AndroidWalCrashRecovery.walFileFor(paths.walDirectory, completedRide.id).exists())
            assertFalse(AndroidWalCrashRecovery.deleteWalFile(paths.walDirectory, completedRide.id))

            // 2. Rider deletes the finished Ride
            assertTrue(graph1.storage.deleteRide(completedRide.id))
            assertNull(graph1.storage.getRideById(completedRide.id))
            assertTrue(graph1.storage.getLiveUnlockedHexes().isEmpty())
            graph1.close()

            // 3. Restart app: deleted Ride must NOT be resurrected from WAL
            val graph2 = openGraph()
            val recovered = AndroidWalCrashRecovery.recoverPendingRides(graph2)
            assertTrue(recovered.isEmpty())
            assertNull(graph2.storage.getRideById(completedRide.id))
            assertTrue(graph2.storage.getMainRidesOnly().isEmpty())
            assertTrue(graph2.storage.getLiveUnlockedHexes().isEmpty())
            graph2.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun syncRecordingServiceForPhaseInterruptsRideOnRevokedPermissionOrFailedFgsStart() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-fgs-sync").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(203))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)
        val bundle = JvmStorageFactory.create(
            mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
            hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
            cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
        )
        val graph = TraVerseAppGraph.create(
            riderId = riderId,
            storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() },
            nativeBridges = TraVerseNativeBridges(jni.recording, jni.routing, jni.fogPrep),
            clock = clock,
            idGenerator = idGen,
            parentScope = CoroutineScope(dispatcher),
            ownsScope = false,
        )
        try {
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "FGS Sync"))
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            // Case 1: Permission revoked while RECORDING -> stopService + MarkSystemInterruption (PAUSED)
            var stopCalls = 0
            var startCalls = 0
            TraVerseRideRecordingService.syncRecordingServiceForPhase(
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = false,
                startService = { startCalls++; true },
                stopService = { stopCalls++ },
                onMarkSystemInterruption = {
                    graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
                },
            )
            advanceUntilIdle()
            assertEquals(0, startCalls)
            assertEquals(1, stopCalls)
            assertEquals(RideRecordingPhase.PAUSED, graph.activeRideHudViewModel.uiState.value.phase)
            assertEquals(1, graph.activeRideHudViewModel.uiState.value.gapRecoveryCount)

            // Resume and test Case 2: startRecordingService returns false -> stopService + MarkSystemInterruption
            graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide)
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            TraVerseRideRecordingService.syncRecordingServiceForPhase(
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = true,
                startService = { startCalls++; false },
                stopService = { stopCalls++ },
                onMarkSystemInterruption = {
                    graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
                },
            )
            advanceUntilIdle()
            assertEquals(1, startCalls)
            assertEquals(2, stopCalls)
            assertEquals(RideRecordingPhase.PAUSED, graph.activeRideHudViewModel.uiState.value.phase)
            assertEquals(2, graph.activeRideHudViewModel.uiState.value.gapRecoveryCount)
        } finally {
            graph.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun failedInsertRestoresSelectedBikeAcrossGraphRestart() = verifyBikeRecovery(legacy = false)

    @Test
    fun legacyWalDoesNotGuessThePrimaryBike() = verifyBikeRecovery(legacy = true)

    @Test
    fun gpsWarningReturnAfterFailedInsertCanOnlyRetrySaving() = verifyBikeRecovery(legacy = false, retry = true)

    @Test
    fun recoveryExceptionAfterNativeCloseKeepsOriginalTrackForSaveRetry() {
        var closes = 0
        var recoveries = 0
        verifyBikeRecovery(legacy = false, retry = true) { native ->
            object : NativeRecordingBridge by native {
                override fun closeWal(walHandle: Long): TvRecStatus =
                    native.closeWal(walHandle).also {
                        assertEquals(TvRecStatus.OK, it)
                        closes++
                    }

                override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery {
                    assertEquals(1, closes)
                    if (++recoveries == 1) throw IOException("After close")
                    return native.recoverWal(path, gapBreakMs)
                }
            }
        }
        assertEquals(1, closes)
        assertEquals(2, recoveries)
    }

    private fun verifyBikeRecovery(
        legacy: Boolean,
        retry: Boolean = false,
        decorate: (NativeRecordingBridge) -> NativeRecordingBridge = { it },
    ) = runTest {
        val tempRoot = Files.createTempDirectory("traverse-bike-recovery").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val recording = decorate(jni.recording)
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(133))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)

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
                nativeBridges = TraVerseNativeBridges(recording, jni.routing, jni.fogPrep),
                clock = clock,
                idGenerator = idGen,
                parentScope = CoroutineScope(dispatcher),
                ownsScope = false,
            )
        }

        fun execute(sql: String) {
            java.sql.DriverManager.getConnection("jdbc:sqlite:${paths.mainDbFile.absolutePath}").use { db ->
                db.createStatement().use { it.execute(sql) }
            }
        }

        var graph = openGraph()
        try {
            val primary = idGen.next()
            val selected = idGen.next()
            graph.storage.saveBike(Bike(primary, "Primary", isPrimary = true, cumulativeDistanceMeters = 0.0, createdAtMs = clock.nowEpochMs()))
            graph.storage.saveBike(Bike(selected, "Selected", isPrimary = false, cumulativeDistanceMeters = 0.0, createdAtMs = clock.nowEpochMs()))
            val points = List(4) { i ->
                TrackPoint(47.0, 8.0 + i * 0.00012, timestampMs = clock.nowEpochMs() + 2_000L * i, speedMps = 4.5, horizontalAccuracyMeters = 4.0)
            }
            val id = if (legacy) {
                val legacyId = idGen.next()
                assertTrue(graph.recordingAdapter.startRide(legacyId))
                points.forEach { assertTrue(graph.recordingAdapter.appendFix(legacyId, it)) }
                legacyId
            } else {
                val hud = graph.activeRideHudViewModel
                execute("CREATE TRIGGER reject_insert BEFORE INSERT ON rides BEGIN SELECT RAISE(ABORT, 'test'); END")
                hud.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, bikeId = selected))
                advanceUntilIdle()
                if (retry) {
                    hud.onIntent(ActiveRideHudIntent.PauseRide)
                    assertTrue(TraVerseUiProjector.projectRideHud(hud.uiState.value).canResumeRide)
                    hud.onIntent(ActiveRideHudIntent.ResumeRide)
                    assertEquals(RideRecordingPhase.RECORDING, hud.uiState.value.phase)
                    assertTrue(hud.uiState.value.gpsListeningRequired)
                }
                points.forEach { hud.onIntent(ActiveRideHudIntent.RecordFix(it)) }
                if (retry) {
                    advanceUntilIdle()
                    assertTrue(TraVerseUiProjector.projectRideHud(hud.uiState.value, gpsSignalLostDurationMs = 6_000L).isGpsWeakOrLost)
                }
                hud.onIntent(ActiveRideHudIntent.FinishRide)
                advanceUntilIdle()
                assertEquals(RideRecordingPhase.PAUSED, hud.uiState.value.phase)
                assertTrue(graph.storage.getMainRidesOnly().isEmpty())
                if (retry) {
                    val paused = hud.uiState.value
                    assertTrue(paused.isSavePending)
                    assertFalse(paused.gpsListeningRequired)
                    hud.onIntent(ActiveRideHudIntent.ResumeRide)
                    hud.onIntent(ActiveRideHudIntent.RecordFix(points.last().copy(timestampMs = clock.nowEpochMs() + 8_000L)))
                    advanceUntilIdle()
                    assertEquals(paused, hud.uiState.value)
                    hud.onIntent(ActiveRideHudIntent.FinishRide)
                    advanceUntilIdle()
                    assertTrue(hud.uiState.value.isSavePending)
                    assertTrue(graph.storage.getMainRidesOnly().isEmpty())
                }
                execute("DROP TRIGGER reject_insert")
                assertNotNull(hud.uiState.value.activeRideId)
            }
            val wal = AndroidWalCrashRecovery.walFileFor(paths.walDirectory, id)
            assertTrue(wal.isFile)
            val restored = if (retry) {
                val hud = graph.activeRideHudViewModel
                val paused = hud.uiState.value
                val display = TraVerseUiProjector.projectRideHud(paused, gpsSignalLostDurationMs = 6_000L)
                assertTrue(display.isPaused && display.isSavePending && display.canFinishRide)
                assertFalse(display.canResumeRide || display.isGpsWeakOrLost)
                assertNotNull(display.errorMessage)
                val original = wal.readBytes()
                hud.onIntent(ActiveRideHudIntent.ResumeRide)
                points.forEach { hud.onIntent(ActiveRideHudIntent.RecordFix(it.copy(timestampMs = it.timestampMs + 10_000L))) }
                advanceUntilIdle()
                assertEquals(paused, hud.uiState.value)
                assertFalse(hud.uiState.value.gpsListeningRequired)
                assertTrue(original.contentEquals(wal.readBytes()))
                val effects = mutableListOf<ActiveRideHudEffect>()
                val collector = launch { graph.activeRideHudEffects.collect { effects.add(it) } }
                advanceUntilIdle()
                assertEquals(listOf<ActiveRideHudEffect>(ActiveRideHudEffect.RideStarted(id)), effects)
                hud.onIntent(ActiveRideHudIntent.FinishRide)
                hud.onIntent(ActiveRideHudIntent.FinishRide)
                advanceUntilIdle()
                collector.cancelAndJoin()
                assertEquals(RideRecordingPhase.SUMMARY, hud.uiState.value.phase)
                val ride = assertNotNull(hud.uiState.value.completedRide)
                assertEquals(listOf(ActiveRideHudEffect.RideStarted(id), ActiveRideHudEffect.RideFinalized(ride)), effects)
                ride
            } else {
                graph.close()
                graph = openGraph()
                AndroidWalCrashRecovery.recoverPendingRides(graph).single()
            }
            assertEquals(id, restored.id)
            assertEquals(if (legacy) null else selected, restored.bikeId)
            val stored = assertNotNull(graph.storage.getRideById(id))
            assertEquals(restored.bikeId, stored.bikeId)
            assertEquals(points.map { it.timestampMs }, stored.track?.allPoints?.map { it.timestampMs })
            assertEquals(points.map { it.timestampMs }, restored.track?.allPoints?.map { it.timestampMs })
            assertTrue(restored.distanceMeters > 0.0)
            assertEquals(0.0, assertNotNull(graph.storage.getBikeById(primary)).cumulativeDistanceMeters)
            val mileage = if (legacy) 0.0 else restored.distanceMeters
            assertEquals(mileage, assertNotNull(graph.storage.getBikeById(selected)).cumulativeDistanceMeters, 0.001)
            assertTrue(paths.walDirectory.listFiles().orEmpty().isEmpty())
            graph.close()
            graph = openGraph()
            assertTrue(AndroidWalCrashRecovery.recoverPendingRides(graph).isEmpty())
            assertEquals(id, graph.storage.getMainRidesOnly().single().id)
            assertEquals(mileage, assertNotNull(graph.storage.getBikeById(selected)).cumulativeDistanceMeters, 0.001)
        } finally {
            graph.close()
            tempRoot.deleteRecursively()
        }
    }

    private fun storagePaths(root: File): TraVerseStoragePaths {
        val mainDir = File(root, "storage").apply { mkdirs() }
        val hkDir = File(root, "healthkit_isolated").apply { mkdirs() }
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
