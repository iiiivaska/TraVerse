package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeWorldPackEntry
import com.traverse.adapters.nativebridge.NativeWorldSetPacksResult
import com.traverse.adapters.nativebridge.NativeWorldTileResult
import com.traverse.adapters.nativebridge.NativeWorldTileRouter
import com.traverse.adapters.nativebridge.NativeWorldTileRouterBridge
import com.traverse.adapters.nativebridge.TvWorldTileStatus
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldTileRouterJniJvmTest {

    private class StubWorldTileRouterBridge : NativeWorldTileRouterBridge {
        var createdMaxOpenFiles: Int? = null
        var destroyedHandles = mutableListOf<Long>()
        var gen = 0L

        override fun create(maxOpenFiles: Int): Long {
            createdMaxOpenFiles = maxOpenFiles
            return 901L
        }

        override fun destroy(handle: Long) {
            destroyedHandles += handle
        }

        override fun setPacks(handle: Long, packs: List<NativeWorldPackEntry>): NativeWorldSetPacksResult {
            gen += 1L
            return NativeWorldSetPacksResult(status = TvWorldTileStatus.OK, generation = gen)
        }

        override fun getTile(handle: Long, z: Int, x: Int, y: Int): NativeWorldTileResult =
            NativeWorldTileResult(status = TvWorldTileStatus.NOT_FOUND, generation = gen)

        override fun generation(handle: Long): Long = gen

        override fun openFdCount(handle: Long): Int = 0
    }

    @Test
    fun nativeWorldTileRouterContractValidatesInputsRedactsToStringAndIsDoubleCloseSafe() {
        val stub = StubWorldTileRouterBridge()
        val router = NativeWorldTileRouter(stub, maxOpenFiles = 0)
        assertEquals(NativeWorldTileRouterBridge.DEFAULT_MAX_OPEN_FILES, stub.createdMaxOpenFiles)
        assertFalse(router.isClosed)

        val samplePack = NativeWorldPackEntry(
            packId = "ru-mow-moscow",
            basemapPmtilesPath = "/var/mobile/secret/ru-mow-moscow.pmtiles",
            minLon = 37.3,
            minLat = 55.5,
            maxLon = 37.9,
            maxLat = 55.9,
            priorityRank = 10,
            isClippedPoly = true,
        )
        // ADR-006 redaction: paths and bbox coordinates must not appear in toString().
        val packStr = samplePack.toString()
        assertFalse(packStr.contains("/var/mobile/secret"))
        assertFalse(packStr.contains("55.5"))
        assertFalse(packStr.contains("37.3"))

        // Reject path traversal, NaN bbox, inverted bbox, duplicate IDs, and z > 22 before JNI
        assertEquals(
            TvWorldTileStatus.ERR_INVALID_ARG,
            router.setPacks(listOf(samplePack.copy(basemapPmtilesPath = "/tmp/../etc/passwd"))).status,
        )
        assertEquals(
            TvWorldTileStatus.ERR_INVALID_ARG,
            router.setPacks(listOf(samplePack.copy(minLon = Double.NaN))).status,
        )
        assertEquals(
            TvWorldTileStatus.ERR_INVALID_ARG,
            router.setPacks(listOf(samplePack.copy(minLon = 38.0, maxLon = 37.0))).status,
        )
        assertEquals(
            TvWorldTileStatus.ERR_INVALID_ARG,
            router.setPacks(listOf(samplePack, samplePack)).status,
        )
        assertEquals(TvWorldTileStatus.ERR_INVALID_ARG, router.getTile(23, 0, 0).status)
        assertEquals(TvWorldTileStatus.ERR_INVALID_ARG, router.getTile(4, 16, 0).status)

        val setOk = router.setPacks(listOf(samplePack))
        assertEquals(TvWorldTileStatus.OK, setOk.status)
        assertEquals(1L, setOk.generation)

        router.close()
        router.close()
        assertTrue(router.isClosed)
        assertEquals(listOf(901L), stub.destroyedHandles)
        assertEquals(TvWorldTileStatus.ERR_INVALID_ARG, router.getTile(10, 619, 320).status)
    }

    @Test
    fun liveJniWorldTileRouterSinglePackBorderMergeAndFdCapWhenNativeLibraryProvided() {
        val libDir = System.getProperty("traverse.jni.lib.dir")
        val libPath = System.getProperty("traverse.jni.lib.path")
        if (libDir == null && libPath == null) return

        val bridge = if (libDir != null) {
            JvmJniNativeBridge.load()
        } else {
            val libFile = File(libPath!!)
            assertTrue(libFile.exists(), "Provided JNI library does not exist: $libPath")
            JvmJniNativeBridge.loadFromAbsolutePath(libFile.absolutePath)
        }

        val tmpDir = Files.createTempDirectory("tv_jvm_world_router_test").toFile()
        try {
            val z = 10
            val xBorder = 619
            val yBorder = 320
            val xInterior = 618
            val yInterior = 320
            val (bMinLon, bMinLat, bMaxLon, bMaxLat) = tileToLonLatBBox(z, xBorder, yBorder)
            val (iMinLon, iMinLat, iMaxLon, iMaxLat) = tileToLonLatBBox(z, xInterior, yInterior)
            val midLon = 0.5 * (bMinLon + bMaxLon)

            val mvtInterior = encodeSingleLayerMvt("building", 701L, mapOf("height" to "18"))
            val mvtBorderA = encodeSingleLayerMvt("transportation", 1001L, mapOf("class" to "cycleway"))
            val mvtBorderB = encodeSingleLayerMvt("transportation", 1002L, mapOf("surface" to "gravel"))

            val packAFile = File(tmpDir, "ru-mow-moscow.pmtiles")
            val packBFile = File(tmpDir, "ru-mos-region.pmtiles")
            writeSyntheticPmTiles(
                file = packAFile,
                tiles = listOf(
                    zxyToTileId(z, xInterior, yInterior) to mvtInterior,
                    zxyToTileId(z, xBorder, yBorder) to mvtBorderA,
                ),
                gzipInternal = true,
                gzipTiles = true,
            )
            writeSyntheticPmTiles(
                file = packBFile,
                tiles = listOf(zxyToTileId(z, xBorder, yBorder) to mvtBorderB),
                gzipInternal = false,
                gzipTiles = false,
            )

            bridge.createWorldTileRouter(maxOpenFiles = 8).use { router ->
                val setRes = router.setPacks(
                    listOf(
                        NativeWorldPackEntry(
                            packId = "ru-mow-moscow",
                            basemapPmtilesPath = packAFile.absolutePath,
                            minLon = iMinLon,
                            minLat = iMinLat,
                            maxLon = midLon,
                            maxLat = iMaxLat,
                            priorityRank = 10,
                            isClippedPoly = true,
                        ),
                        NativeWorldPackEntry(
                            packId = "ru-mos-region",
                            basemapPmtilesPath = packBFile.absolutePath,
                            minLon = midLon,
                            minLat = bMinLat,
                            maxLon = bMaxLon + 0.5,
                            maxLat = bMaxLat,
                            priorityRank = 5,
                            isClippedPoly = true,
                        ),
                    ),
                )
                assertEquals(TvWorldTileStatus.OK, setRes.status)
                assertEquals(1L, setRes.generation)

                // 1. Interior tile: zero-copy gzipped pass-through
                val interior = router.getTile(z, xInterior, yInterior)
                assertEquals(TvWorldTileStatus.OK, interior.status)
                assertTrue(interior.isGzipped)
                assertFalse(interior.wasMerged)
                assertEquals(1, interior.sourcePackCount)
                assertNotNull(interior.bytes)
                assertTrue(interior.bytes.isNotEmpty())

                // 2. Border tile: true MVT layer-level merge with 0 duplicate layer names
                val border = router.getTile(z, xBorder, yBorder)
                assertEquals(TvWorldTileStatus.OK, border.status)
                assertFalse(border.isGzipped)
                assertTrue(border.wasMerged)
                assertEquals(2, border.sourcePackCount)
                val mergedBytes = assertNotNull(border.bytes)
                val layerNames = extractMvtLayerNames(mergedBytes)
                assertEquals(listOf("transportation"), layerNames)

                // 3. Outside all packs -> NOT_FOUND
                val miss = router.getTile(z, 100, 100)
                assertEquals(TvWorldTileStatus.NOT_FOUND, miss.status)
                assertNull(miss.bytes)

                // 4. 20 simultaneous packs with max_open_files = 8 -> openFdCount strictly <= 8
                val manyPacks = ArrayList<NativeWorldPackEntry>(20)
                for (i in 0 until 20) {
                    val tx = 400 + i
                    val ty = 320
                    val (lon0, lat0, lon1, lat1) = tileToLonLatBBox(z, tx, ty)
                    val f = File(tmpDir, "pack_$i.pmtiles")
                    writeSyntheticPmTiles(
                        file = f,
                        tiles = listOf(zxyToTileId(z, tx, ty) to encodeSingleLayerMvt("place", 10L + i, mapOf("id" to "$i"))),
                        gzipInternal = false,
                        gzipTiles = false,
                    )
                    manyPacks += NativeWorldPackEntry(
                        packId = "pack-$i",
                        basemapPmtilesPath = f.absolutePath,
                        minLon = lon0,
                        minLat = lat0,
                        maxLon = lon1,
                        maxLat = lat1,
                        priorityRank = 10,
                    )
                }
                val setMany = router.setPacks(manyPacks)
                assertEquals(TvWorldTileStatus.OK, setMany.status)
                assertEquals(2L, setMany.generation)
                for (i in 0 until 20) {
                    val r = router.getTile(z, 400 + i, 320)
                    assertEquals(TvWorldTileStatus.OK, r.status)
                    assertTrue(router.openFdCount() <= 8, "FD cap exceeded: ${router.openFdCount()}")
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun tileToLonLatBBox(z: Int, x: Int, y: Int): DoubleArray {
        val n = (1L shl z).toDouble()
        val minLon = (x / n) * 360.0 - 180.0
        val maxLon = ((x + 1) / n) * 360.0 - 180.0
        val maxLat = atan(sinh(PI * (1.0 - 2.0 * y / n))) * 180.0 / PI
        val minLat = atan(sinh(PI * (1.0 - 2.0 * (y + 1) / n))) * 180.0 / PI
        return doubleArrayOf(minLon, minLat, maxLon, maxLat)
    }

    private fun zxyToTileId(z: Int, x: Int, y: Int): Long {
        if (z == 0) return 0L
        val n = 1L shl z
        val base = ((1L shl (2 * z)) - 1L) / 3L
        var tx = x.toLong()
        var ty = y.toLong()
        var d = 0L
        var s = n ushr 1
        while (s > 0L) {
            val rx = if ((tx and s) != 0L) 1L else 0L
            val ry = if ((ty and s) != 0L) 1L else 0L
            d += s * s * ((3L * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) {
                    tx = (n - 1L) - tx
                    ty = (n - 1L) - ty
                }
                val tmp = tx
                tx = ty
                ty = tmp
            }
            s = s ushr 1
        }
        return base + d
    }

    private fun ByteArrayOutputStream.writeVarint(value: Long) {
        var v = value
        while (v >= 0x80L || v < 0L) {
            write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        write(v.toInt())
    }

    private fun ByteArrayOutputStream.writeLeU64(value: Long) {
        for (b in 0 until 8) {
            write(((value ushr (b * 8)) and 0xFFL).toInt())
        }
    }

    private fun ByteArrayOutputStream.writePbBytes(fieldNum: Int, payload: ByteArray) {
        writeVarint((fieldNum.toLong() shl 3) or 2L)
        writeVarint(payload.size.toLong())
        write(payload)
    }

    private fun encodeSingleLayerMvt(layerName: String, featureId: Long, props: Map<String, String>): ByteArray {
        val keys = props.keys.toList()
        val vals = props.values.toList()
        val feat = ByteArrayOutputStream().apply {
            writeVarint((1L shl 3) or 0L)
            writeVarint(featureId)
            val tags = ByteArrayOutputStream()
            for (i in keys.indices) {
                tags.writeVarint(i.toLong())
                tags.writeVarint(i.toLong())
            }
            writePbBytes(2, tags.toByteArray())
            writeVarint((3L shl 3) or 0L)
            writeVarint(2L)
            writePbBytes(4, byteArrayOf(0x09, 0x04, 0x04, 0x0A, 0x08, 0x08))
        }.toByteArray()

        val layer = ByteArrayOutputStream().apply {
            writeVarint((15L shl 3) or 0L)
            writeVarint(2L)
            writePbBytes(1, layerName.encodeToByteArray())
            writePbBytes(2, feat)
            for (k in keys) writePbBytes(3, k.encodeToByteArray())
            for (v in vals) {
                val valPb = ByteArrayOutputStream().apply { writePbBytes(1, v.encodeToByteArray()) }.toByteArray()
                writePbBytes(4, valPb)
            }
            writeVarint((5L shl 3) or 0L)
            writeVarint(4096L)
        }.toByteArray()

        return ByteArrayOutputStream().apply { writePbBytes(3, layer) }.toByteArray()
    }

    private fun gzipBytes(raw: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        return bos.toByteArray()
    }

    private fun writeSyntheticPmTiles(
        file: File,
        tiles: List<Pair<Long, ByteArray>>,
        gzipInternal: Boolean,
        gzipTiles: Boolean,
    ) {
        val sorted = tiles.sortedBy { it.first }
        val blob = ByteArrayOutputStream()
        val offsets = LongArray(sorted.size)
        val lengths = LongArray(sorted.size)
        sorted.forEachIndexed { idx, (_, rawMvt) ->
            val stored = if (gzipTiles) gzipBytes(rawMvt) else rawMvt
            offsets[idx] = blob.size().toLong()
            lengths[idx] = stored.size.toLong()
            blob.write(stored)
        }

        val rawDir = ByteArrayOutputStream().apply {
            writeVarint(sorted.size.toLong())
            var lastId = 0L
            for ((tid, _) in sorted) {
                writeVarint(tid - lastId)
                lastId = tid
            }
            repeat(sorted.size) { writeVarint(1L) }
            for (len in lengths) writeVarint(len)
            for (i in sorted.indices) {
                if (i > 0 && offsets[i] == offsets[i - 1] + lengths[i - 1]) {
                    writeVarint(0L)
                } else {
                    writeVarint(offsets[i] + 1L)
                }
            }
        }.toByteArray()
        val dirBytes = if (gzipInternal) gzipBytes(rawDir) else rawDir
        val blobBytes = blob.toByteArray()

        val out = ByteArrayOutputStream()
        out.write("PMTiles".encodeToByteArray())
        out.write(3)
        out.writeLeU64(127L)
        out.writeLeU64(dirBytes.size.toLong())
        out.writeLeU64(127L + dirBytes.size)
        out.writeLeU64(0L)
        out.writeLeU64(127L + dirBytes.size)
        out.writeLeU64(0L)
        out.writeLeU64(127L + dirBytes.size)
        out.writeLeU64(blobBytes.size.toLong())
        out.writeLeU64(sorted.size.toLong())
        out.writeLeU64(sorted.size.toLong())
        out.writeLeU64(sorted.size.toLong())
        out.write(1) // clustered
        out.write(if (gzipInternal) 2 else 1)
        out.write(if (gzipTiles) 2 else 1)
        out.write(1) // MVT
        out.write(7) // min_zoom
        out.write(14) // max_zoom
        while (out.size() < 127) out.write(0)
        out.write(dirBytes)
        out.write(blobBytes)
        file.writeBytes(out.toByteArray())
    }

    private fun extractMvtLayerNames(tileBytes: ByteArray): List<String> {
        var pos = 0
        fun readVarint(buf: ByteArray, end: Int): Long {
            var res = 0L
            var shift = 0
            while (pos < end) {
                val b = buf[pos++].toInt() and 0xFF
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            error("Truncated varint")
        }

        val names = mutableListOf<String>()
        while (pos < tileBytes.size) {
            val tag = readVarint(tileBytes, tileBytes.size)
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 7L).toInt()
            assertEquals(3, fn)
            assertEquals(2, wt)
            val llen = readVarint(tileBytes, tileBytes.size).toInt()
            val lEnd = pos + llen
            val savedEnd = lEnd
            while (pos < savedEnd) {
                val ltag = readVarint(tileBytes, savedEnd)
                val lfn = (ltag ushr 3).toInt()
                val lwt = (ltag and 7L).toInt()
                when (lwt) {
                    0 -> readVarint(tileBytes, savedEnd)
                    2 -> {
                        val blen = readVarint(tileBytes, savedEnd).toInt()
                        if (lfn == 1) {
                            names += tileBytes.decodeToString(pos, pos + blen)
                        }
                        pos += blen
                    }
                    else -> error("Unexpected wire type $lwt")
                }
            }
        }
        return names
    }
}
