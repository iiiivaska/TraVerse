package com.traverse.e2e

import com.traverse.adapters.nativebridge.NativeCircleClipperAdapter
import com.traverse.adapters.nativebridge.NativeRecordingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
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
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryViewModel
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class E2E1WalRecoveryStorageViewModelsTest {

    @Test
    fun recoversGoldenWalV1AndHexsetIntoMainSqliteAndRendersAtlasAndPostRideSummary() = runTest {
        val bridge = JniTestBridge.instance
        val redactor = TraVerseRedactor()
        val clock = MutableClock(1_767_254_600_000L)
        val idGen = UuidV7Generator(clock, Random(101))
        val riderId = idGen.next()
        val recoveredRideId = idGen.next()

        val tempRoot = Files.createTempDirectory("tv_e2e1_").toFile()
        try {
            val walDir = File(tempRoot, "wal").apply { mkdirs() }
            val walTarget = File(walDir, "active_ride_${recoveredRideId.value}.wal")
            GoldenFixtureSupport.walV1GoldenFile().copyTo(walTarget, overwrite = true)

            val recordingAdapter = NativeRecordingAdapter(
                bridge = bridge.recording,
                walDirectory = walDir.absolutePath,
                uuidGenerator = idGen,
                redactor = redactor,
            )
            val recoveredTrack = recordingAdapter.recoverRideFromWal(recoveredRideId)
            assertNotNull(recoveredTrack)
            assertEquals(1, recoveredTrack.formatVersion)
            assertEquals(2, recoveredTrack.segments.size)
            assertEquals(4, recoveredTrack.allPoints.size)
            assertEquals(2, recoveredTrack.segments[0].points.size)
            assertEquals(2, recoveredTrack.segments[1].points.size)

            val decodedHexset = GoldenFixtureSupport.decodeCellsetV1(
                GoldenFixtureSupport.hexsetV1GoldenFile().readBytes(),
            )
            assertEquals(1, decodedHexset.formatVersion)
            assertEquals(4, decodedHexset.h3LibraryVersion)
            assertEquals(5, decodedHexset.cellIds.size)
            val expectedHexIds = decodedHexset.cellIds.toSet()

            val crashRideId = idGen.next()
            assertTrue(recordingAdapter.startRide(crashRideId))
            assertTrue(
                recordingAdapter.appendFix(
                    crashRideId,
                    TrackPoint(52.5145, 13.3501, 1_767_255_000_000L, altitudeMeters = 35.0, horizontalAccuracyMeters = 4.0, speedMps = 6.0),
                ),
            )
            assertTrue(
                recordingAdapter.appendFix(
                    crashRideId,
                    TrackPoint(52.5150, 13.3510, 1_767_255_001_000L, altitudeMeters = 35.5, horizontalAccuracyMeters = 4.0, speedMps = 6.2),
                ),
            )
            recordingAdapter.closeAllActiveSessions()
            File(walDir, "active_ride_${crashRideId.value}.wal").appendBytes(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0x42))
            val crashRecovered = recordingAdapter.recoverRideFromWal(crashRideId)
            assertNotNull(crashRecovered)
            assertEquals(2, crashRecovered.allPoints.size)

            val mainUrl = "jdbc:sqlite:${File(tempRoot, "main.sqlite").absolutePath}"
            val hkUrl = "jdbc:sqlite:${File(tempRoot, "hk.sqlite").absolutePath}"
            val cacheUrl = "jdbc:sqlite:${File(tempRoot, "unlocked_hexes.sqlite").absolutePath}"

            val persistedRide = Ride(
                id = recoveredRideId,
                riderId = riderId,
                title = "Berlin Tiergarten WAL Recovery",
                startedAtMs = recoveredTrack.allPoints.first().timestampMs,
                endedAtMs = recoveredTrack.allPoints.last().timestampMs,
                distanceMeters = GeoTestMath.trackDistanceMeters(recoveredTrack),
                startH3Res8 = HexId(0x881f1d4881fffffL),
                unlockedHexIds = expectedHexIds,
                h3LibraryVersion = decodedHexset.h3LibraryVersion,
                hexSetFormatVersion = decodedHexset.formatVersion,
                track = recoveredTrack,
                provenance = RideProvenance(sourceProvider = SourceProvider.NATIVE_GPS),
            )

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { firstSession ->
                firstSession.repository.saveRegionPack(
                    RegionPack(
                        packId = "eu-berlin-tiergarten",
                        name = "Berlin Tiergarten",
                        packVersion = "2026.12",
                        graphEpochId = "epoch-2026-12",
                        hexDenominatorVersion = 1,
                        valhallaTileIds = listOf("2/000/821/573.gph"),
                        totalRideableHexCount = 50L,
                        sizeBytes = 12_000_000L,
                        isDownloaded = true,
                        isHomePack = true,
                    ),
                )
                firstSession.repository.ingestRideWithDeduplication(persistedRide)
            }

            JvmStorageFactory.create(mainUrl, hkUrl, cacheUrl).use { reopenedSession ->
                val storage = reopenedSession.repository
                assertEquals(storage.rebuildUnlockedHexes(), storage.getLiveUnlockedHexes())
                val storedRide = storage.getRideById(recoveredRideId)
                assertNotNull(storedRide)
                assertEquals(expectedHexIds, storedRide.unlockedHexIds)
                assertEquals(4, storedRide.h3LibraryVersion)
                assertEquals(1, storedRide.hexSetFormatVersion)

                val routingAdapter = NativeRoutingAdapter(bridge.routing, clock, idGen, redactor)
                val clipperAdapter = NativeCircleClipperAdapter(bridge.recording)
                val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
                try {
                    val atlasVm = AtlasMapViewModel(
                        riderId = riderId,
                        storagePort = storage,
                        routingEngine = routingAdapter,
                        redactor = redactor,
                        scope = scope,
                        regionPackHexIndex = InMemoryRegionPackHexIndex(
                            mapOf("eu-berlin-tiergarten" to expectedHexIds),
                        ),
                    )
                    val summaryVm = PostRideSummaryViewModel(
                        storagePort = storage,
                        circleClipper = clipperAdapter,
                        redactor = redactor,
                        scope = scope,
                    )

                    atlasVm.onIntent(AtlasMapIntent.Load)
                    summaryVm.onIntent(PostRideSummaryIntent.LoadRide(recoveredRideId))
                    advanceUntilIdle()

                    val atlasState = atlasVm.uiState.value
                    assertNull(atlasState.errorMessage)
                    assertEquals(5, atlasState.territory.totalHexCount)
                    assertEquals(5, atlasState.activeRegionPackUnlockedHexCount)
                    assertEquals(0.10, atlasState.explorationProgressFraction, 1e-6)

                    val summaryState = summaryVm.uiState.value
                    assertNull(summaryState.errorMessage)
                    assertNotNull(summaryState.ride)
                    assertEquals(recoveredRideId, summaryState.ride?.id)
                    assertEquals(2, summaryState.ride?.track?.segments?.size)
                    assertEquals(4, summaryState.ride?.track?.allPoints?.size)
                    assertEquals(IntegrityFlag.CLEAN, summaryState.integrityFlag)
                    assertTrue(summaryState.isSocialShareEligible)
                } finally {
                    scope.cancel()
                }
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
