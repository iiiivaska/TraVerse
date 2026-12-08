package com.traverse.e2e

import com.traverse.adapters.nativebridge.NativeRecordingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.RoutingOutcome
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7Generator
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudViewModel
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class E2E2ConcurrentWalAndValhallaUnloadTest {

    @Test
    fun concurrent1HzWalRecordingAndValhallaActorUnloadPreservesAllFixesAndViewModelState() = runBlocking {
        val bridge = JniTestBridge.instance
        val redactor = TraVerseRedactor()
        val clock = MutableClock(1_767_260_000_000L)
        val idGen = UuidV7Generator(clock, Random(202))
        val riderId = idGen.next()
        val startRes8 = HexId(0x881f1d4881fffffL)
        val totalFixes = 60

        val tempRoot = Files.createTempDirectory("tv_e2e2_").toFile()
        try {
            val walDir = File(tempRoot, "wal").apply { mkdirs() }
            val tilesTar = File(tempRoot, "active_tiles_berlin.tar")
            SyntheticTarBuilder.writeCrossBorderBerlinTilesTar(tilesTar)

            val recordingAdapter = NativeRecordingAdapter(
                bridge = bridge.recording,
                walDirectory = walDir.absolutePath,
                uuidGenerator = idGen,
                redactor = redactor,
            )
            val routingAdapter = NativeRoutingAdapter(
                bridge = bridge.routing,
                clock = clock,
                uuidGenerator = idGen,
                redactor = redactor,
            )
            assertTrue(routingAdapter.open(tilesTar.absolutePath))
            assertTrue(routingAdapter.isOpen())

            JvmStorageFactory.create(
                mainUrl = "jdbc:sqlite:${File(tempRoot, "main.sqlite").absolutePath}",
                hkUrl = "jdbc:sqlite:${File(tempRoot, "hk.sqlite").absolutePath}",
                cacheUrl = "jdbc:sqlite:${File(tempRoot, "unlocked_hexes.sqlite").absolutePath}",
            ).use { storageBundle ->
                val storage = storageBundle.repository
                val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    val hudVm = ActiveRideHudViewModel(
                        recordingPort = recordingAdapter,
                        storagePort = storage,
                        entitlementEngine = EntitlementEngine(clock),
                        clock = clock,
                        idGenerator = idGen,
                        redactor = redactor,
                        scope = vmScope,
                    )
                    val atlasVm = AtlasMapViewModel(
                        riderId = riderId,
                        storagePort = storage,
                        routingEngine = routingAdapter,
                        redactor = redactor,
                        scope = vmScope,
                    )

                    hudVm.onIntent(ActiveRideHudIntent.StartRide(riderId = riderId, title = "Concurrent Gate 4B"))
                    awaitCondition { hudVm.uiState.value.phase == RideRecordingPhase.RECORDING }

                    val walActiveBarrier = CompletableDeferred<Unit>()
                    val crossBorderWaypoints = listOf(
                        GeoCoordinate(52.49000, 13.35010),
                        GeoCoordinate(52.51450, 13.35010),
                    )

                    val recordingJob = async(Dispatchers.IO) {
                        for (i in 0 until totalFixes) {
                            val ts = 1_767_260_000_000L + i * 1_000L
                            val hex = HexId(0x8a1f1d488007fffL + (i % 5) * 0x8000L)
                            hudVm.onIntent(
                                ActiveRideHudIntent.RecordFix(
                                    point = TrackPoint(
                                        latDeg = 52.5050 + i * 0.00009,
                                        lonDeg = 13.3501 + i * 0.00005,
                                        timestampMs = ts,
                                        altitudeMeters = 35.0,
                                        horizontalAccuracyMeters = 4.0,
                                        speedMps = 10.6,
                                    ),
                                    discoveredHexId = hex,
                                    startH3Res8 = if (i == 0) startRes8 else null,
                                ),
                            )
                            if (i == 4) {
                                walActiveBarrier.complete(Unit)
                            }
                            delay(2)
                        }
                    }

                    val routingJob = async(Dispatchers.IO) {
                        walActiveBarrier.await()

                        atlasVm.onIntent(AtlasMapIntent.CalculateRoute(crossBorderWaypoints))
                        awaitCondition { atlasVm.uiState.value.plannedRoute != null }
                        val planned = atlasVm.uiState.value.plannedRoute
                        assertNotNull(planned)
                        assertTrue(planned.distanceMeters > 2_500.0)
                        assertTrue(planned.encodedPolyline.isNotBlank())

                        val inFlightRoute = async(Dispatchers.IO) {
                            routingAdapter.computeRouteDetailed(crossBorderWaypoints, "In-Flight Cross Border")
                        }
                        val unloadJob = async(Dispatchers.IO) {
                            delay(1)
                            routingAdapter.close()
                        }
                        val outcome = inFlightRoute.await()
                        unloadJob.await()

                        assertTrue(
                            outcome is RoutingOutcome.Success || outcome is RoutingOutcome.ActorClosed,
                            "Expected clean completion or ActorClosed during concurrent unload, got $outcome",
                        )
                        assertFalse(routingAdapter.isOpen())
                        assertIs<RoutingOutcome.ActorClosed>(
                            routingAdapter.computeRouteDetailed(crossBorderWaypoints),
                        )

                        assertTrue(routingAdapter.open(tilesTar.absolutePath))
                        val secondOutcome = routingAdapter.computeRouteDetailed(crossBorderWaypoints)
                        assertIs<RoutingOutcome.Success>(secondOutcome)
                        assertEquals(4, secondOutcome.tilesTraversed)
                        routingAdapter.close()
                        assertFalse(routingAdapter.isOpen())
                    }

                    recordingJob.await()
                    routingJob.await()
                    awaitCondition { hudVm.uiState.value.confirmedFixCount == totalFixes }

                    clock.advanceBy(totalFixes * 1_000L)
                    hudVm.onIntent(ActiveRideHudIntent.FinishRide)
                    awaitCondition { hudVm.uiState.value.phase == RideRecordingPhase.SUMMARY }

                    val hudState = hudVm.uiState.value
                    assertNull(hudState.errorMessage)
                    assertEquals(totalFixes, hudState.confirmedFixCount)
                    val completedRide = hudState.completedRide
                    assertNotNull(completedRide)
                    assertEquals(totalFixes, completedRide.track?.allPoints?.size)
                    assertTrue(completedRide.distanceMeters > 500.0)

                    val storedRide = storage.getRideById(completedRide.id)
                    assertNotNull(storedRide)
                    assertEquals(totalFixes, storedRide.track?.allPoints?.size)
                    assertNull(atlasVm.uiState.value.errorMessage)
                } finally {
                    vmScope.cancel()
                    recordingAdapter.closeAllActiveSessions()
                    routingAdapter.close()
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(5)
            }
        }
    }
}
