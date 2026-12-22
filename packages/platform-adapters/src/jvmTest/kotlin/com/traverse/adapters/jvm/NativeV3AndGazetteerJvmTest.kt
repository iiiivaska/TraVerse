package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmGazetteerIndexFactory
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeRouteOptionsV2
import com.traverse.adapters.nativebridge.NativeRouteOptionsV3
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.TvGazetteerStatus
import com.traverse.adapters.nativebridge.TvRouteCosting
import com.traverse.adapters.nativebridge.TvRouteLanguage
import com.traverse.adapters.nativebridge.TvRouteOptimizationMode
import com.traverse.adapters.nativebridge.TvRouteRoadPreference
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NativeV3AndGazetteerJvmTest {
    @Test
    fun exercisesLiveJniOdinV3AndGazetteerWhenNativeLibraryProvided() = runTest {
        val libDir = System.getProperty("traverse.jni.lib.dir")
        val libPath = System.getProperty("traverse.jni.lib.path")
        if (libDir == null && libPath == null) return@runTest

        val bridge = if (libDir != null) {
            JvmJniNativeBridge.load()
        } else {
            JvmJniNativeBridge.loadFromAbsolutePath(File(libPath!!).absolutePath)
        }
        val clock = Clock { 1_760_000_000_000L }
        val redactor = TraVerseRedactor()

        // 1. Live JNI Odin v3 routing round-trip
        val tarFile = File.createTempFile("tv_route_v3_jvm_", ".tar")
        try {
            writeSyntheticActiveTilesTar(tarFile)
            val adapter = NativeRoutingAdapter(bridge.routing, clock, UuidV7Generator(clock), redactor)
            assertTrue(adapter.open(tarFile.absolutePath))
            try {
                val wps = listOf(
                    GeoCoordinate(52.49000, 13.35010),
                    GeoCoordinate(52.50200, 13.36000),
                    GeoCoordinate(52.51450, 13.35010),
                )
                val candidates = adapter.computeRouteWithPreferences(
                    waypoints = wps,
                    profile = BikeValhallaProfile.CITY,
                    preferences = RoutingPreferences.DEFAULT,
                    maxAlternates = 0,
                    language = "ru",
                )
                assertNotNull(candidates)
                assertTrue(candidates.primary.encodedPolyline.isNotBlank())
                assertTrue(candidates.primary.maneuvers.size >= 2)
                assertTrue(candidates.primary.maneuvers.any { !it.verbalInstruction.isNullOrBlank() })

                val directV3 = bridge.routing.routeV3(
                    actorHandle = 999_999L,
                    waypoints = wps,
                    options = NativeRouteOptionsV3(
                        base = NativeRouteOptionsV2(
                            costing = TvRouteCosting.CITY,
                            roadPreference = TvRouteRoadPreference.BIKE_PATHS_QUIET,
                            optimizationMode = TvRouteOptimizationMode.FASTEST,
                        ),
                        language = TvRouteLanguage.EN,
                    ),
                )
                assertEquals(TvRouteStatus.ERR_INVALID_ARG, directV3?.status)
            } finally {
                adapter.close()
            }
        } finally {
            tarFile.delete()
        }

        // 2. Live JNI PMTiles -> TVGZ v1 Gazetteer build & parse round-trip
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "tv_gaz_jvm_${System.nanoTime()}")
        tmpDir.mkdirs()
        try {
            val pmFile = File(tmpDir, "basemap.pmtiles")
            writeSyntheticMinskPmtiles(pmFile)
            val builder = JvmGazetteerIndexFactory.create(bridge.gazetteer, redactor)
            val stats = builder.ensureBuilt(tmpDir.absolutePath, pmFile.absolutePath)
            assertNotNull(stats)
            assertTrue(stats.tilesScanned >= 1)
            assertTrue(stats.entriesWritten >= 2)

            val entries = builder.loadEntries(tmpDir.absolutePath)
            assertTrue(entries.size >= 2)
            assertTrue(entries.any { it.nameRu == "Проспект Независимости" })
            assertTrue(entries.any { it.nameRu == "Парк Горького" })

            val invalidRes = bridge.gazetteer.buildFromPmtiles("", File(tmpDir, "bad.bin").absolutePath)
            assertEquals(TvGazetteerStatus.ERR_INVALID_ARG, invalidRes.status)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun writeSyntheticActiveTilesTar(target: File) {
        val tilePayload = ByteArray(4096) { idx -> (idx * 31 and 0xFF).toByte() }
        val tileSpecs = listOf(
            Triple("0/003/198.gph", (3198 shl 3) or 0, tilePayload),
            Triple("1/051/313.gph", (51313 shl 3) or 1, tilePayload),
            Triple("2/000/820/133.gph", (820133 shl 3) or 2, tilePayload),
            Triple("2/000/821/573.gph", (821573 shl 3) or 2, tilePayload),
        )
        val indexSize = tileSpecs.size * 16
        val indexPadded = ((indexSize + 511) / 512) * 512
        val indexBuf = ByteBuffer.allocate(indexSize).order(ByteOrder.LITTLE_ENDIAN)
        var cursor = 512L + indexPadded
        for ((_, packedId, data) in tileSpecs) {
            val dataOffset = cursor + 512L
            indexBuf.putLong(dataOffset)
            indexBuf.putInt(packedId)
            indexBuf.putInt(data.size)
            cursor = dataOffset + ((data.size + 511) / 512) * 512
        }
        val out = ByteArrayOutputStream()
        fun writeMember(name: String, data: ByteArray) {
            val hdr = ByteArray(512)
            name.toByteArray(Charsets.US_ASCII).copyInto(hdr, 0)
            "%07o\u0000".format(0x1a4).toByteArray(Charsets.US_ASCII).copyInto(hdr, 100)
            "%07o\u0000".format(0).toByteArray(Charsets.US_ASCII).copyInto(hdr, 108)
            "%07o\u0000".format(0).toByteArray(Charsets.US_ASCII).copyInto(hdr, 116)
            "%011o\u0000".format(data.size.toLong()).toByteArray(Charsets.US_ASCII).copyInto(hdr, 124)
            "%011o\u0000".format(0L).toByteArray(Charsets.US_ASCII).copyInto(hdr, 136)
            for (i in 148 until 156) hdr[i] = ' '.code.toByte()
            hdr[156] = '0'.code.toByte()
            "ustar\u0000".toByteArray(Charsets.US_ASCII).copyInto(hdr, 257)
            hdr[263] = '0'.code.toByte()
            hdr[264] = '0'.code.toByte()
            var sum = 0
            for (b in hdr) sum += (b.toInt() and 0xFF)
            "%06o".format(sum).toByteArray(Charsets.US_ASCII).copyInto(hdr, 148)
            hdr[154] = 0
            hdr[155] = ' '.code.toByte()
            out.write(hdr)
            out.write(data)
            val rem = data.size % 512
            if (rem != 0) out.write(ByteArray(512 - rem))
        }
        writeMember("index.bin", indexBuf.array())
        for ((name, _, data) in tileSpecs) writeMember(name, data)
        out.write(ByteArray(1024))
        target.writeBytes(out.toByteArray())
    }

    private fun writeSyntheticMinskPmtiles(target: File) {
        fun varint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (v >= 0x80L) {
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        fun pbfStr(out: ByteArrayOutputStream, field: Int, s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            varint(out, ((field.toLong()) shl 3) or 2L)
            varint(out, b.size.toLong())
            out.write(b)
        }
        fun pbfBytes(out: ByteArrayOutputStream, field: Int, b: ByteArray) {
            varint(out, ((field.toLong()) shl 3) or 2L)
            varint(out, b.size.toLong())
            out.write(b)
        }
        fun addLayer(tile: ByteArrayOutputStream, name: String, k1: String, v1: String, k2: String, v2: String) {
            val lb = ByteArrayOutputStream()
            pbfStr(lb, 1, name)
            val fb = ByteArrayOutputStream()
            val tags = ByteArrayOutputStream()
            varint(tags, 0); varint(tags, 0); varint(tags, 1); varint(tags, 1)
            pbfBytes(fb, 2, tags.toByteArray())
            varint(fb, (3L shl 3) or 0L); varint(fb, 1L)
            val geom = ByteArrayOutputStream()
            varint(geom, (1L shl 3) or 1L); varint(geom, 2048L shl 1); varint(geom, 2048L shl 1)
            pbfBytes(fb, 4, geom.toByteArray())
            pbfBytes(lb, 2, fb.toByteArray())
            pbfStr(lb, 3, k1); pbfStr(lb, 3, k2)
            val vm1 = ByteArrayOutputStream(); pbfStr(vm1, 1, v1); pbfBytes(lb, 4, vm1.toByteArray())
            val vm2 = ByteArrayOutputStream(); pbfStr(vm2, 1, v2); pbfBytes(lb, 4, vm2.toByteArray())
            varint(lb, (5L shl 3) or 0L); varint(lb, 4096L)
            varint(lb, (15L shl 3) or 0L); varint(lb, 2L)
            pbfBytes(tile, 3, lb.toByteArray())
        }

        val mvtOut = ByteArrayOutputStream()
        addLayer(mvtOut, "transportation_name", "name:ru", "Проспект Независимости", "name:en", "Independence Avenue")
        addLayer(mvtOut, "park", "name:ru", "Парк Горького", "class", "park")
        val mvt = mvtOut.toByteArray()

        // Hilbert tileId for z=12, x=2361, y=1322
        val z = 12
        val base = ((1L shl (2 * z)) - 1L) / 3L
        val n = 1L shl z
        var d = 0L
        var cx = 2361L
        var cy = 1322L
        var s = n / 2L
        while (s > 0L) {
            val rx = if ((cx and s) != 0L) 1L else 0L
            val ry = if ((cy and s) != 0L) 1L else 0L
            d += s * s * ((3L * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) {
                    cx = n - 1L - cx
                    cy = n - 1L - cy
                }
                val tmp = cx; cx = cy; cy = tmp
            }
            s = s shr 1
        }
        val tileId = base + d

        val dirOut = ByteArrayOutputStream()
        varint(dirOut, 1L)
        varint(dirOut, tileId)
        varint(dirOut, 1L)
        varint(dirOut, mvt.size.toLong())
        varint(dirOut, 1L)
        val rootDir = dirOut.toByteArray()

        val hdr = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("PMTiles".toByteArray(Charsets.US_ASCII))
        hdr.put(3.toByte())
        hdr.putLong(127L) // root_off
        hdr.putLong(rootDir.size.toLong()) // root_len
        hdr.putLong(0L); hdr.putLong(0L) // metadata
        hdr.putLong(127L + rootDir.size.toLong()); hdr.putLong(0L) // leaf
        hdr.putLong(127L + rootDir.size.toLong()) // data_off
        hdr.putLong(mvt.size.toLong()) // data_len
        hdr.putLong(1L); hdr.putLong(1L); hdr.putLong(1L) // counts
        hdr.put(1.toByte()) // clustered
        hdr.put(1.toByte()) // internal comp none
        hdr.put(1.toByte()) // tile comp none
        hdr.put(1.toByte()) // MVT
        hdr.put(12.toByte()); hdr.put(12.toByte())

        val out = ByteArrayOutputStream()
        out.write(hdr.array())
        out.write(rootDir)
        out.write(mvt)
        target.writeBytes(out.toByteArray())
    }
}
