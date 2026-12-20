package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.NativeClipCircle
import com.traverse.adapters.nativebridge.NativeClipResult
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeRecordingBridge
import com.traverse.adapters.nativebridge.NativeWalRecovery
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.adapters.nativebridge.TvRecStatus
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RegionPackDemProviderHexIndexTest {

    @Test
    fun countsUnlockedHexesPerPackUsingUnsignedComparisonAndTracksTotals() {
        val tempRoot = Files.createTempDirectory("traverse-dem-hex-index-test").toFile()
        try {
            val provider = RegionPackDemProvider(tempRoot, StubRecordingBridge)

            // Before any pack exists on disk
            assertNull(provider.countUnlockedHexesInPack("ru-mow-moscow-center", emptySet()))
            assertNull(provider.totalRideableHexCount("ru-mow-moscow-center"))

            // H3 Res 10 IDs have bit 63 set (negative as signed Long in JVM) — exercises unsigned binary search.
            val moscowHexA = HexId(0x8a11aa688007fffL)
            val moscowHexB = HexId(0x8a11aa688017fffL)
            val moscowVoidElevHex = HexId(0x8a11aa688027fffL)
            val berlinHex = HexId(0x8a1f1d488007fffL)
            val unknownHex = HexId(0x8a2a1072b59ffffL)

            val moscowDir = File(tempRoot, "ru-mow-moscow-center").apply { mkdirs() }
            File(moscowDir, RegionPackDemProvider.HEX_INDEX_FILENAME).writeBytes(
                buildTvhxPayload(
                    listOf(
                        moscowHexA.raw to 145.toShort(),
                        moscowHexB.raw to 152.toShort(),
                        moscowVoidElevHex.raw to RegionPackDemProvider.SRTM_VOID_ELEVATION_M.toShort(),
                    ),
                ),
            )

            val berlinDir = File(tempRoot, "de-be-berlin").apply { mkdirs() }
            File(berlinDir, RegionPackDemProvider.HEX_INDEX_FILENAME).writeBytes(
                buildTvhxPayload(
                    listOf(
                        berlinHex.raw to 38.toShort(),
                    ),
                ),
            )

            assertEquals(3L, provider.totalRideableHexCount("ru-mow-moscow-center"))
            assertEquals(1L, provider.totalRideableHexCount("de-be-berlin"))
            assertNull(provider.totalRideableHexCount("fr-paris"))

            // Empty unlocked set returns 0 (not null) for an installed pack
            assertEquals(0, provider.countUnlockedHexesInPack("ru-mow-moscow-center", emptySet()))

            // Only hexes belonging to Moscow are counted (including SRTM void cell); Berlin & unknown hexes excluded
            val unlocked = setOf(moscowHexA, moscowVoidElevHex, berlinHex, unknownHex)
            assertEquals(2, provider.countUnlockedHexesInPack("ru-mow-moscow-center", unlocked))
            assertEquals(1, provider.countUnlockedHexesInPack("de-be-berlin", unlocked))

            // Unsafe pack IDs fail closed
            assertNull(provider.countUnlockedHexesInPack("../ru-mow-moscow-center", unlocked))
            assertNull(provider.totalRideableHexCount("a/b"))
            assertNull(provider.totalRideableHexCount(""))
            assertNull(provider.rideableHexSnapshot("../ru-mow-moscow-center"))
            assertNull(provider.rideableHexSnapshot("a/b"))
            assertNull(provider.rideableHexSnapshot(""))
            assertNull(provider.rideableHexSnapshot("fr-paris"))

            // rideableHexSnapshot exposes already-parsed TVHX arrays with ZERO duplicate disk reads
            val readsBeforeSnapshot = provider.fileReadCount
            val reloadsBeforeSnapshot = provider.reloadCount
            val moscowSnapshot = assertNotNull(provider.rideableHexSnapshot("ru-mow-moscow-center"))
            val moscowSnapshotAgain = assertNotNull(provider.rideableHexSnapshot("ru-mow-moscow-center"))
            assertSame(moscowSnapshot, moscowSnapshotAgain)
            assertEquals(readsBeforeSnapshot, provider.fileReadCount)
            assertEquals(reloadsBeforeSnapshot, provider.reloadCount)
            assertEquals(3, moscowSnapshot.size)
            assertTrue(moscowSnapshot.containsCell(moscowHexA.raw))
            assertTrue(moscowSnapshot.containsCell(moscowHexB.raw))
            assertTrue(moscowSnapshot.containsCell(moscowVoidElevHex.raw))
            assertFalse(moscowSnapshot.containsCell(berlinHex.raw))
            assertEquals(145, moscowSnapshot.elevationOrNull(moscowHexA.raw))
            assertEquals(152, moscowSnapshot.elevationOrNull(moscowHexB.raw))
            assertNull(moscowSnapshot.elevationOrNull(moscowVoidElevHex.raw))

            val berlinSnapshot = assertNotNull(provider.rideableHexSnapshot("de-be-berlin"))
            assertEquals(readsBeforeSnapshot, provider.fileReadCount)
            assertEquals(1, berlinSnapshot.size)
            assertEquals(38, berlinSnapshot.elevationOrNull(berlinHex.raw))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun buildTvhxPayload(entries: List<Pair<Long, Short>>): ByteArray {
        val sorted = entries.sortedWith { a, b -> java.lang.Long.compareUnsigned(a.first, b.first) }
        val body = ByteBuffer.allocate(sorted.size * 12).order(ByteOrder.LITTLE_ENDIAN)
        var minElev = Int.MAX_VALUE
        var maxElev = Int.MIN_VALUE
        var validSum = 0L
        var validCount = 0
        for ((h3, elev) in sorted) {
            body.putLong(h3)
            body.putShort(elev)
            body.put(1) // surface_class
            body.put(1) // rideable_flags
            val elevInt = elev.toInt()
            if (elevInt != RegionPackDemProvider.SRTM_VOID_ELEVATION_M) {
                minElev = minOf(minElev, elevInt)
                maxElev = maxOf(maxElev, elevInt)
                validSum += elevInt
                validCount++
            }
        }
        val bodyBytes = body.array()
        val crc = CRC32().apply { update(bodyBytes) }.value
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.put('T'.code.toByte())
        header.put('V'.code.toByte())
        header.put('H'.code.toByte())
        header.put('X'.code.toByte())
        header.putShort(1) // version
        header.put(10) // h3 res 10
        header.put(0) // flags
        header.putInt(sorted.size)
        header.putShort((if (validCount > 0) minElev else 0).toShort())
        header.putShort((if (validCount > 0) maxElev else 0).toShort())
        header.putInt(if (validCount > 0) ((validSum * 100L) / validCount).toInt() else 0)
        header.putInt(crc.toInt())
        return header.array() + bodyBytes
    }

    private object StubRecordingBridge : NativeRecordingBridge {
        override fun abiVersion(): Int = 1
        override fun h3PinMajor(): Int = 4
        override fun openWal(path: String): Long = 1L
        override fun appendFix(walHandle: Long, fix: NativeGpsFix): TvRecStatus = TvRecStatus.OK
        override fun closeWal(walHandle: Long): TvRecStatus = TvRecStatus.OK
        override fun recoverWal(path: String, gapBreakMs: Long): NativeWalRecovery =
            NativeWalRecovery(TvRecStatus.OK, emptyList(), 0, false)
        override fun clipCircles(
            points: List<NativeGpsFix>,
            circles: List<NativeClipCircle>,
            minTrimMeters: Double,
            maxTrimMeters: Double,
            seed: Long,
        ): NativeClipResult = NativeClipResult(TvRecStatus.OK, emptyList(), 0, 0.0)
    }
}
