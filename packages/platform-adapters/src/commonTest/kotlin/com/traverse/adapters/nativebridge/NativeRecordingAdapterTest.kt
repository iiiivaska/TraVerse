package com.traverse.adapters.nativebridge

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeRecordingAdapterTest {
    private val clock = Clock { 1_730_000_000_000L }
    private val uuidGen = UuidV7Generator(clock)
    private val redactor = TraVerseRedactor()

    @Test
    fun importsPointsThroughTheGraphRecordingAdapter() {
        val track = NativeParsedTrack(NativeImportFormat.GPX, listOf(NativeGpsFix(1000, 52.51, 13.35)))
        val recording = object : NativeRecordingBridge by FakeNativeRecordingBridge() {
            override fun parseImportTrackFd(fd: Int, format: NativeImportFormat): NativeParsedTrack {
                assertEquals(7, fd)
                assertEquals(track.format, format)
                return track
            }

            override fun streamImportZipFd(fd: Int): NativeZipImportResult {
                assertEquals(8, fd)
                return NativeZipImportResult(listOf(track))
            }
        }
        val adapter = NativeRecordingAdapter(recording, "/var/tmp/wal", uuidGen, redactor)
        assertEquals(track, adapter.parseImportTrackFd(7, NativeImportFormat.GPX))
        assertEquals(listOf(track), adapter.streamImportZipFd(8).tracks)
    }

    @Test
    fun recordsFixesAndFinalizesTrackWithGapSplitting() = runTest {
        val bridge = FakeNativeRecordingBridge()
        val adapter = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/var/tmp/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val rideId = uuidGen.next()

        assertTrue(adapter.startRide(rideId))
        assertTrue(adapter.appendFix(rideId, TrackPoint(52.5145, 13.3501, 1_000L, 35.0, 5.0, 6.2)))
        assertTrue(adapter.appendFix(rideId, TrackPoint(52.5150, 13.3510, 2_000L, 35.5, 4.5, 6.5)))
        assertTrue(adapter.appendFix(rideId, TrackPoint(52.5180, 13.3550, 45_000L, 36.0, 6.0, 5.8)))

        val track = adapter.finalizeRide(rideId)
        assertNotNull(track)
        assertEquals(rideId, track.rideId)
        assertEquals(2, track.segments.size)
        assertEquals(2, track.segments[0].points.size)
        assertEquals(1, track.segments[1].points.size)
        assertEquals(0, bridge.activeOpenHandleCount())
    }

    @Test
    fun doubleFinalizeIsIdempotentAndClosesNativeHandleExactlyOnce() = runTest {
        val bridge = FakeNativeRecordingBridge()
        val adapter = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/var/tmp/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val rideId = uuidGen.next()

        assertTrue(adapter.startRide(rideId))
        assertTrue(adapter.appendFix(rideId, TrackPoint(52.5145, 13.3501, 1_000L)))

        val first = adapter.finalizeRide(rideId)
        val second = adapter.finalizeRide(rideId)
        assertNotNull(first)
        assertEquals(first, second)
        assertFalse(adapter.startRide(rideId))
        assertEquals(1, bridge.closeCountByHandle.values.sum())
    }

    @Test
    fun concurrentStartAppendFinalizeNeverRacesOrDoubleCloses() = runTest {
        val bridge = FakeNativeRecordingBridge()
        val adapter = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/var/tmp/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val rideId = uuidGen.next()
        assertTrue(adapter.startRide(rideId))

        val appendJobs = (1..20).map { idx ->
            async {
                adapter.appendFix(
                    rideId,
                    TrackPoint(52.5145 + idx * 0.0001, 13.3501, 1_000L + idx * 1_000L),
                )
            }
        }
        assertTrue(appendJobs.awaitAll().all { it })

        val finalizeJobs = listOf(
            async { adapter.finalizeRide(rideId) },
            async { adapter.finalizeRide(rideId) },
            async { adapter.finalizeRide(rideId) },
        )
        val tracks = finalizeJobs.awaitAll()
        assertNotNull(tracks[0])
        assertEquals(tracks[0], tracks[1])
        assertEquals(tracks[0], tracks[2])
        assertEquals(20, tracks[0]!!.allPoints.size)
        assertEquals(1, bridge.closeCountByHandle.values.sum())
    }

    @Test
    fun rejectsStartOnAbiMismatchOrAppendOnInactiveRide() = runTest {
        val bridge = FakeNativeRecordingBridge().apply { recAbiVersion = 99 }
        val adapter = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/var/tmp/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val rideId = UuidV7.generate(1_730_000_000_000L)

        assertFalse(adapter.startRide(rideId))
        assertFalse(adapter.appendFix(rideId, TrackPoint(52.5145, 13.3501, 1_000L)))
        assertNull(adapter.finalizeRide(rideId))
    }

    @Test
    fun exceptionReturningFromCloseRetainsRecoveryPathOnlyForThatRide() = runTest {
        val native = FakeNativeRecordingBridge()
        val bridge = object : NativeRecordingBridge by native {
            override fun closeWal(walHandle: Long): TvRecStatus {
                assertEquals(TvRecStatus.OK, native.closeWal(walHandle))
                error("Lost close response")
            }
        }
        val adapter = NativeRecordingAdapter(bridge, "/var/tmp/wal", uuidGen, redactor)
        val id = uuidGen.next()
        val other = uuidGen.next()
        assertFalse(adapter.isSessionOpen(id))
        assertTrue(adapter.startRide(id))
        assertTrue(adapter.isSessionOpen(id))
        assertFalse(adapter.isSessionOpen(other))
        assertTrue(adapter.appendFix(id, TrackPoint(47.0, 8.0, 1000L)))
        assertFailsWith<IllegalStateException> { adapter.finalizeRide(id) }
        assertFalse(adapter.isSessionOpen(id))
        assertFalse(adapter.startRide(id))
        val track = assertNotNull(adapter.finalizeRide(id))
        assertEquals(id, track.rideId)
        assertEquals(listOf(1000L), track.allPoints.map { it.timestampMs })
        assertEquals(1, native.closeCountByHandle.values.sum())
        assertFalse(adapter.isSessionOpen(id))
    }

    @Test
    fun allowsRetryingFinalizeAfterTransientWalRecoveryErrorWithoutDoubleClose() = runTest {
        val bridge = FakeNativeRecordingBridge()
        val adapter = NativeRecordingAdapter(
            bridge = bridge,
            walDirectory = "/var/tmp/wal",
            uuidGenerator = uuidGen,
            redactor = redactor,
        )
        val rideId = uuidGen.next()
        assertTrue(adapter.startRide(rideId))
        assertTrue(adapter.appendFix(rideId, TrackPoint(52.5145, 13.3501, 1_000L)))

        bridge.failNextRecoverWith = TvRecStatus.ERR_IO
        assertNull(adapter.finalizeRide(rideId))
        assertEquals(1, bridge.closeCountByHandle.values.sum())
        assertFalse(adapter.startRide(rideId))

        val recovered = adapter.finalizeRide(rideId)
        assertNotNull(recovered)
        assertEquals(1, recovered.allPoints.size)
        assertEquals(1, bridge.closeCountByHandle.values.sum())
    }
}
