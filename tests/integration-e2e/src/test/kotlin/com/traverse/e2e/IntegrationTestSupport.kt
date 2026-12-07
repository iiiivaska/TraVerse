package com.traverse.e2e

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.observability.NativeFlightRecorderBridge
import com.traverse.adapters.observability.RuntimeEnvironment
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Track
import com.traverse.domain.ports.Clock
import com.traverse.domain.privacy.UnifiedExportSnapshot
import com.traverse.presentation.paywall.BillingActionPort
import com.traverse.presentation.paywall.BillingActionResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

internal object JniTestBridge {
    val instance: JvmJniNativeBridge by lazy {
        val libDir = System.getProperty("traverse.jni.lib.dir")
        val libPath = System.getProperty("traverse.jni.lib.path")
        val bridge = when {
            !libPath.isNullOrBlank() -> {
                val file = File(libPath)
                check(file.exists()) { "JNI library not found at traverse.jni.lib.path=$libPath" }
                JvmJniNativeBridge.loadFromAbsolutePath(file.absolutePath)
            }

            !libDir.isNullOrBlank() -> JvmJniNativeBridge.load()

            else -> error(
                "Real JNI library required for :tests:integration-e2e. Pass -Dtraverse.jni.lib.dir=<dir> " +
                    "or -Dtraverse.jni.lib.path=<libtraverse_platform_jni.so|.dylib>.",
            )
        }
        check(bridge.recording.abiVersion() == 1) { "Unexpected rec ABI version" }
        check(bridge.recording.h3PinMajor() == 4) { "Unexpected rec H3 pin major" }
        check(bridge.routing.abiVersion() == 1) { "Unexpected route ABI version" }
        check(bridge.fogPrep.abiVersion() == 1) { "Unexpected fog ABI version" }
        check(bridge.fogPrep.h3PinMajor() == 4) { "Unexpected fog H3 pin major" }
        // INVARIANT: ADR-006 §3.1 — attach L0 C11 log sinks before any E2E test creates an L0 handle.
        check(NativeFlightRecorderBridge.initAndAttachForProfile(RuntimeEnvironment.DEBUG)) {
            "Failed to attach L0 C11 log sinks to native Vyukov Flight Recorder"
        }
        bridge
    }
}

internal class MutableClock(var currentMs: Long) : Clock {
    override fun nowEpochMs(): Long = currentMs

    fun advanceBy(deltaMs: Long) {
        currentMs += deltaMs
    }
}

internal object NoopBillingActionPort : BillingActionPort {
    override suspend fun purchase(sku: ProductSku): BillingActionResult = BillingActionResult.Cancelled

    override suspend fun restorePurchases(): BillingActionResult = BillingActionResult.Cancelled
}

internal object GoldenFixtureSupport {
    fun repoRoot(): File {
        val configured = System.getProperty("traverse.repo.root")
        if (!configured.isNullOrBlank()) {
            val dir = File(configured)
            if (dir.isDirectory) return dir
        }
        var cur: File? = File(".").canonicalFile
        while (cur != null) {
            if (File(cur, "packages/ride-recording-core/fixtures/wal_v1_golden.bin").isFile) {
                return cur
            }
            cur = cur.parentFile
        }
        error("Could not locate TraVerse repo root for golden fixtures")
    }

    fun walV1GoldenFile(): File =
        File(repoRoot(), "packages/ride-recording-core/fixtures/wal_v1_golden.bin").also {
            check(it.isFile) { "Missing golden WAL fixture: ${it.absolutePath}" }
        }

    fun hexsetV1GoldenFile(): File =
        File(repoRoot(), "packages/ride-recording-core/fixtures/hexset_v1_golden.bin").also {
            check(it.isFile) { "Missing golden hexset fixture: ${it.absolutePath}" }
        }

    data class DecodedCellset(
        val formatVersion: Int,
        val h3LibraryVersion: Int,
        val cellIds: List<HexId>,
    )

    fun decodeCellsetV1(bytes: ByteArray): DecodedCellset {
        require(bytes.size >= 3) { "Cellset too short: ${bytes.size}" }
        val formatVersion = bytes[0].toInt() and 0xFF
        val h3Major = bytes[1].toInt() and 0xFF
        require(formatVersion == 1) { "Unsupported cellset format_version=$formatVersion" }

        var pos = 2
        fun readUleb128(): ULong {
            var result = 0uL
            var shift = 0
            for (i in 0 until 10) {
                require(pos < bytes.size) { "Truncated ULEB128 in cellset" }
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toULong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            error("ULEB128 overflow in cellset")
        }

        val count = readUleb128().toInt()
        val ids = ArrayList<HexId>(count)
        var acc = 0uL
        for (i in 0 until count) {
            val delta = readUleb128()
            acc = if (i == 0) delta else acc + delta
            ids += HexId(acc.toLong())
        }
        require(pos == bytes.size) { "Trailing bytes in cellset" }
        return DecodedCellset(formatVersion = formatVersion, h3LibraryVersion = h3Major, cellIds = ids)
    }
}

internal object SyntheticTarBuilder {
    private const val TAR_BLOCK: Int = 512

    private data class TileSpec(
        val name: String,
        val packedGraphId: Int,
        val payload: ByteArray,
    )

    // INVARIANT: member #0 index.bin (<QII, 512 B aligned) matches offline-routing-core ustar assembler contract.
    fun writeCrossBorderBerlinTilesTar(target: File) {
        val tiles = listOf(
            TileSpec("0/003/198.gph", (3198 shl 3) or 0, syntheticPayload(1001, 16384)),
            TileSpec("1/051/313.gph", (51313 shl 3) or 1, syntheticPayload(1002, 16384)),
            TileSpec("2/000/820/133.gph", (820133 shl 3) or 2, syntheticPayload(2001, 16384)),
            TileSpec("2/000/821/573.gph", (821573 shl 3) or 2, syntheticPayload(2002, 16384)),
        )

        val indexBytesLen = tiles.size * 16
        val indexPaddedBytes = ((indexBytesLen + TAR_BLOCK - 1) / TAR_BLOCK) * TAR_BLOCK
        var dataOffset = (TAR_BLOCK + indexPaddedBytes).toLong()

        val indexBuf = ByteBuffer.allocate(indexBytesLen).order(ByteOrder.LITTLE_ENDIAN)
        for (tile in tiles) {
            val payloadOffset = dataOffset + TAR_BLOCK
            indexBuf.putLong(payloadOffset)
            indexBuf.putInt(tile.packedGraphId)
            indexBuf.putInt(tile.payload.size)
            val paddedPayload = ((tile.payload.size + TAR_BLOCK - 1) / TAR_BLOCK) * TAR_BLOCK
            dataOffset = payloadOffset + paddedPayload
        }

        val out = ByteArrayOutputStream()
        writeEntry(out, "index.bin", indexBuf.array())
        for (tile in tiles) {
            writeEntry(out, tile.name, tile.payload)
        }
        out.write(ByteArray(TAR_BLOCK * 2))
        target.writeBytes(out.toByteArray())
    }

    private fun syntheticPayload(seed: Int, size: Int): ByteArray {
        val buf = ByteArray(size)
        var x = seed xor 0x9e3779b9.toInt()
        for (i in 0 until size) {
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            buf[i] = (x and 0xFF).toByte()
        }
        return buf
    }

    private fun writeEntry(out: ByteArrayOutputStream, name: String, payload: ByteArray) {
        val hdr = ByteArray(TAR_BLOCK)
        val nameBytes = name.toByteArray(Charsets.US_ASCII)
        System.arraycopy(nameBytes, 0, hdr, 0, nameBytes.size)
        putAscii(hdr, 100, "%07o".format(420))
        putAscii(hdr, 108, "%07o".format(0))
        putAscii(hdr, 116, "%07o".format(0))
        putAscii(hdr, 124, "%011o".format(payload.size))
        putAscii(hdr, 136, "%011o".format(0))
        for (i in 148 until 156) hdr[i] = ' '.code.toByte()
        hdr[156] = '0'.code.toByte()
        putAscii(hdr, 257, "ustar\u0000")
        hdr[263] = '0'.code.toByte()
        hdr[264] = '0'.code.toByte()

        var sum = 0
        for (b in hdr) sum += (b.toInt() and 0xFF)
        putAscii(hdr, 148, "%06o".format(sum))
        hdr[154] = 0
        hdr[155] = ' '.code.toByte()

        out.write(hdr)
        out.write(payload)
        val rem = payload.size % TAR_BLOCK
        if (rem != 0) {
            out.write(ByteArray(TAR_BLOCK - rem))
        }
    }

    private fun putAscii(dst: ByteArray, offset: Int, value: String) {
        val bytes = value.toByteArray(Charsets.US_ASCII)
        System.arraycopy(bytes, 0, dst, offset, bytes.size)
    }
}

internal object GeoTestMath {
    private const val EARTH_RADIUS_M: Double = 6_371_008.8
    private const val DEG_TO_RAD: Double = PI / 180.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * DEG_TO_RAD
        val dLon = (lon2 - lon1) * DEG_TO_RAD
        val a = sin(dLat * 0.5) * sin(dLat * 0.5) +
            cos(lat1 * DEG_TO_RAD) * cos(lat2 * DEG_TO_RAD) * sin(dLon * 0.5) * sin(dLon * 0.5)
        return 2.0 * EARTH_RADIUS_M * asin(sqrt(min(1.0, a)))
    }

    fun mercatorXToLon(mx: Double): Double = mx * 360.0 - 180.0

    fun mercatorYToLat(my: Double): Double {
        val n = PI * (1.0 - 2.0 * my)
        return atan(sinh(n)) * (180.0 / PI)
    }

    fun trackDistanceMeters(track: Track): Double {
        var total = 0.0
        for (segment in track.segments) {
            if (segment.suspectedMotorized) continue
            for (i in 0 until segment.points.lastIndex) {
                val a = segment.points[i]
                val b = segment.points[i + 1]
                total += haversineMeters(a.latDeg, a.lonDeg, b.latDeg, b.lonDeg)
            }
        }
        return total
    }
}

internal object GpxSnapshotSerializer {
    fun toGpxXml(snapshot: UnifiedExportSnapshot): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"TraVerse\">\n<trk>\n")
        for (segment in snapshot.maskedTrackSegments) {
            append("  <trkseg>\n")
            for (pt in segment.points) {
                append("    <trkpt lat=\"${pt.latDeg}\" lon=\"${pt.lonDeg}\"/>\n")
            }
            append("  </trkseg>\n")
        }
        append("</trk>\n</gpx>\n")
    }
}
