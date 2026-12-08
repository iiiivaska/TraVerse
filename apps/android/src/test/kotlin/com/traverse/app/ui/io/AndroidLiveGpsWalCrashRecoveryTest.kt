package com.traverse.app.ui.io

import android.Manifest
import android.os.Build
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStorageHandle
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.domain.model.Bike
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.FileOutputStream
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
