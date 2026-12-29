package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeAmphitheaterGeoJsonPayload
import com.traverse.adapters.nativebridge.NativeBatchFogCellsResolved
import com.traverse.adapters.nativebridge.NativeFogPrivacyCircle
import com.traverse.adapters.nativebridge.NativeFogUnionBridge
import com.traverse.adapters.nativebridge.NativeFogUnionEngine
import com.traverse.adapters.nativebridge.NativeFogUnionQuery
import com.traverse.adapters.nativebridge.NativeFogUnionResult
import com.traverse.adapters.nativebridge.NativeFogUnionViewportBBox
import com.traverse.adapters.nativebridge.NativeH3Resolver
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvFogUnionLod
import com.traverse.adapters.nativebridge.TvFogUnionStyle
import com.traverse.adapters.nativebridge.TvRecStatus
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FogUnionAndBatchH3JniJvmTest {

    private class RecordingFogUnionStubBridge : NativeFogUnionBridge {
        var createdStyles = mutableListOf<TvFogUnionStyle>()
        var destroyedHandles = mutableListOf<Long>()
        var nextHandle = 700L
        var activeCellsCount = 0
        var activePrivacyCount = 0

        override fun create(defaultStyle: TvFogUnionStyle): Long {
            createdStyles += defaultStyle
            return nextHandle++
        }

        override fun destroy(handle: Long) {
            destroyedHandles += handle
        }

        override fun setStyle(handle: Long, style: TvFogUnionStyle): TvFogStatus = TvFogStatus.OK

        override fun setMaxFacets(handle: Long, maxFacets: Int): TvFogStatus = TvFogStatus.OK

        override fun setCells(
            handle: Long,
            cellIds: LongArray,
            res7Parents: LongArray,
            res8Parents: LongArray,
            latDeg: DoubleArray,
            lonDeg: DoubleArray,
        ): TvFogStatus {
            activeCellsCount = cellIds.size
            return TvFogStatus.OK
        }

        override fun setPrivacyCircles(
            handle: Long,
            effectiveLatDeg: DoubleArray,
            effectiveLonDeg: DoubleArray,
            effectiveRadiusMeters: DoubleArray,
        ): TvFogStatus {
            activePrivacyCount = effectiveLatDeg.size
            return TvFogStatus.OK
        }

        override fun build(handle: Long, query: NativeFogUnionQuery): NativeFogUnionResult =
            NativeFogUnionResult(
                status = TvFogStatus.OK,
                ringCount = if (activeCellsCount > 0 && activePrivacyCount == 0) 1 else 0,
                resolvedLod = if (query.zoom < 8.5) TvFogUnionLod.RES7 else TvFogUnionLod.RES10,
            )

        override fun buildExactPolygons(
            handle: Long,
            vertexLatsDeg: DoubleArray,
            vertexLonsDeg: DoubleArray,
            cellVertexOffsets: IntArray,
            cellCount: Int,
            viewport: NativeFogUnionViewportBBox?,
            includeRings: Boolean,
        ): NativeFogUnionResult = NativeFogUnionResult(
            status = TvFogStatus.OK,
            ringCount = if (cellCount > 0) 1 else 0,
            totalCoordPairs = if (cellCount > 0) 7 else 0,
            facetSegmentCount = (cellCount - 1).coerceAtLeast(0),
            resolvedLod = TvFogUnionLod.RES10,
        )

        override fun fogUnionBuildAmphitheater(
            handle: Long,
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            zoom: Double,
            lodOverride: TvFogUnionLod,
            insetMacroM: Double,
            insetUpperM: Double,
        ): NativeAmphitheaterGeoJsonPayload = NativeAmphitheaterGeoJsonPayload(
            status = TvFogStatus.OK,
            collarGeoJson = if (zoom < 8.5 || insetMacroM == 0.0) {
                NativeFogUnionResult.EMPTY_FEATURE_COLLECTION
            } else {
                """{"type":"FeatureCollection","features":[{"type":"Feature"}]}"""
            },
            resolvedLod = if (zoom < 8.5) TvFogUnionLod.RES7 else TvFogUnionLod.RES10,
            buildTimeUs = 120L,
        )
    }

    @Test
    fun nativeFogUnionEngineDefaultsToSharpHexValidatesInputsAndIsDoubleCloseSafe() {
        val stub = RecordingFogUnionStubBridge()
        val engine = NativeFogUnionEngine(stub)
        assertEquals(listOf(TvFogUnionStyle.SHARP_HEX), stub.createdStyles)
        assertEquals(TvFogUnionStyle.SHARP_HEX, engine.activeStyle)
        assertFalse(engine.isClosed)

        // Input validation guards before crossing JNI
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.setCells(
                cellIds = longArrayOf(1L, 2L),
                res7Parents = longArrayOf(1L),
                res8Parents = longArrayOf(1L, 2L),
                latDeg = doubleArrayOf(55.75, 55.76),
                lonDeg = doubleArrayOf(37.61, 37.62),
            ),
        )
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.setPrivacyCircles(listOf(NativeFogPrivacyCircle(55.75, 37.61, -10.0))),
        )
        assertEquals(TvFogStatus.ERR_INVALID_ARG, engine.buildExactPolygons(DoubleArray(0), DoubleArray(0), IntArray(0), 0).status)
        assertEquals(TvFogStatus.OK, engine.setPrivacyCircles(emptyList()))
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.buildExactPolygons(
                vertexLatsDeg = doubleArrayOf(55.75, 55.75, 55.76),
                vertexLonsDeg = doubleArrayOf(37.60, 37.61, 37.62),
                cellVertexOffsets = intArrayOf(0, 99),
                cellCount = 1,
            ).status,
        )
        // DEF-006: Non-zero cellVertexOffsets[0] and empty/zero-cell edge cases must return ERR_INVALID_ARG / OK cleanly without throwing
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.buildExactPolygons(
                vertexLatsDeg = doubleArrayOf(55.75, 55.75, 55.76, 55.77),
                vertexLonsDeg = doubleArrayOf(37.60, 37.61, 37.62, 37.63),
                cellVertexOffsets = intArrayOf(1, 4),
                cellCount = 1,
            ).status,
        )
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.buildExactPolygons(
                vertexLatsDeg = DoubleArray(0),
                vertexLonsDeg = DoubleArray(0),
                cellVertexOffsets = intArrayOf(3),
                cellCount = 0,
            ).status,
        )
        assertEquals(
            TvFogStatus.OK,
            engine.buildExactPolygons(
                vertexLatsDeg = DoubleArray(0),
                vertexLonsDeg = DoubleArray(0),
                cellVertexOffsets = IntArray(0),
                cellCount = 0,
            ).status,
        )

        // Valid operations
        val resolved = NativeBatchFogCellsResolved(
            status = TvRecStatus.OK,
            cellIds = longArrayOf(101L),
            res7Parents = longArrayOf(10L),
            res8Parents = longArrayOf(20L),
            latDeg = doubleArrayOf(55.75),
            lonDeg = doubleArrayOf(37.61),
        )
        assertEquals(TvFogStatus.OK, engine.setCells(resolved))
        assertEquals(1, engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 14.0).ringCount)

        // Amphitheater validation guards (negative inset, upper < macro, NaN)
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6, insetMacroM = -5.0, insetUpperM = 96.0).status,
        )
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6, insetMacroM = 96.0, insetUpperM = 68.0).status,
        )
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6, insetMacroM = Double.NaN, insetUpperM = 96.0).status,
        )
        val amphOk = engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6)
        assertEquals(TvFogStatus.OK, amphOk.status)
        assertEquals(TvFogUnionLod.RES10, amphOk.resolvedLod)
        assertFalse(amphOk.toString().contains("FeatureCollection"))

        // Double-close safety: destroy invoked strictly once, subsequent operations fail closed
        engine.close()
        engine.close()
        assertTrue(engine.isClosed)
        assertEquals(listOf(700L), stub.destroyedHandles)
        assertEquals(TvFogStatus.ERR_INVALID_ARG, engine.setCells(resolved))
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 14.0).status,
        )
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6).status,
        )
    }

    @Test
    fun decodeAmphitheaterPayloadDecodesAllSixGeoJsonFramesAndRejectsTruncation() {
        val parts = listOf(
            """{"type":"FeatureCollection","features":[{"id":"m0"}]}""",
            """{"type":"FeatureCollection","features":[{"id":"frontier"}]}""",
            """{"type":"FeatureCollection","features":[{"id":"collar"}]}""",
            """{"type":"FeatureCollection","features":[{"id":"m1"}]}""",
            """{"type":"FeatureCollection","features":[{"id":"m2"}]}""",
            """{"type":"FeatureCollection","features":[{"id":"facets"}]}""",
        )
        val out = ByteArrayOutputStream()
        for (p in parts) {
            val b = p.encodeToByteArray()
            out.write(b.size and 0xFF)
            out.write((b.size ushr 8) and 0xFF)
            out.write((b.size ushr 16) and 0xFF)
            out.write((b.size ushr 24) and 0xFF)
            out.write(b)
        }
        val bytes = out.toByteArray()
        val meta = longArrayOf(0L, TvFogUnionLod.RES10.code.toLong(), 310L)
        val decoded = JvmJniNativeBridge.decodeAmphitheaterPayload(meta, bytes)
        assertEquals(TvFogStatus.OK, decoded.status)
        assertEquals(parts[0], decoded.maskGeoJson)
        assertEquals(parts[1], decoded.frontierGeoJson)
        assertEquals(parts[2], decoded.collarGeoJson)
        assertEquals(parts[3], decoded.macroGeoJson)
        assertEquals(parts[4], decoded.upperGeoJson)
        assertEquals(parts[5], decoded.facetsGeoJson)
        assertEquals(TvFogUnionLod.RES10, decoded.resolvedLod)
        assertEquals(310L, decoded.buildTimeUs)
        assertFalse(decoded.toString().contains("collar"))

        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            JvmJniNativeBridge.decodeAmphitheaterPayload(meta, bytes.copyOf(bytes.size - 2)).status,
        )
    }

    @Test
    fun decodeFogUnionPayloadDecodesGeoJsonAndPackedRingsAndRejectsCorruptFrames() {
        val mask = """{"type":"FeatureCollection","features":[{"id":"mask"}]}"""
        val frontier = """{"type":"FeatureCollection","features":[{"id":"frontier"}]}"""
        val facets = """{"type":"FeatureCollection","features":[{"id":"facets"}]}"""

        val out = ByteArrayOutputStream()
        fun writeU32Le(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun writeF64Le(d: Double) {
            val bits = d.toRawBits()
            for (b in 0 until 8) {
                out.write(((bits ushr (b * 8)) and 0xFFL).toInt())
            }
        }
        val maskB = mask.encodeToByteArray()
        val frontierB = frontier.encodeToByteArray()
        val facetsB = facets.encodeToByteArray()
        writeU32Le(maskB.size)
        out.write(maskB)
        writeU32Le(frontierB.size)
        out.write(frontierB)
        writeU32Le(facetsB.size)
        out.write(facetsB)
        out.write(1) // hasRings
        writeU32Le(4) // 4 coord pairs
        val expectedCoords = doubleArrayOf(55.75, 37.60, 55.75, 37.61, 55.76, 37.61, 55.75, 37.60)
        expectedCoords.forEach(::writeF64Le)
        writeU32Le(1) // 1 ring
        writeU32Le(0) // start
        writeU32Le(4) // count
        out.write(0) // kind = REVEALED_HOLE
        writeU32Le(1) // 1 facet segment
        val expectedFacets = doubleArrayOf(55.751, 37.602, 55.752, 37.601)
        expectedFacets.forEach(::writeF64Le)

        val meta = longArrayOf(0L, 1L, 4L, 1L, TvFogUnionLod.RES10.code.toLong(), 420L)
        val payload = out.toByteArray()
        for (invalid in listOf(null, ByteArray(12))) {
            assertEquals(TvFogStatus.ERR_INVALID_ARG, JvmJniNativeBridge.decodeFogUnionPayload(meta, invalid).status)
        }
        for (index in 1..3) {
            val mismatch = meta.copyOf().also { it[index]++ }
            assertEquals(TvFogStatus.ERR_INVALID_ARG, JvmJniNativeBridge.decodeFogUnionPayload(mismatch, payload).status)
        }
        val decoded = JvmJniNativeBridge.decodeFogUnionPayload(meta, payload)
        assertEquals(TvFogStatus.OK, decoded.status)
        assertEquals(mask, decoded.maskGeoJson)
        assertEquals(frontier, decoded.frontierGeoJson)
        assertEquals(facets, decoded.facetsGeoJson)
        assertEquals(1, decoded.ringCount)
        assertEquals(4, decoded.totalCoordPairs)
        assertEquals(1, decoded.facetSegmentCount)
        assertEquals(TvFogUnionLod.RES10, decoded.resolvedLod)
        assertEquals(420L, decoded.buildTimeUs)
        assertContentEquals(expectedCoords, decoded.coordsLatLon)
        assertContentEquals(intArrayOf(0), decoded.ringStartIndices)
        assertContentEquals(intArrayOf(4), decoded.ringPointCounts)
        assertContentEquals(byteArrayOf(0), decoded.ringKinds)
        assertContentEquals(expectedFacets, decoded.facetSegmentsLatLon)

        // Truncated payload must fail closed
        assertEquals(
            TvFogStatus.ERR_INVALID_ARG,
            JvmJniNativeBridge.decodeFogUnionPayload(meta, payload.copyOf(payload.size - 3)).status,
        )
        // Redacted toString checks (ADR-006)
        assertFalse(decoded.toString().contains("55.75"))
        assertFalse(NativeFogPrivacyCircle(55.7512, 37.6123, 500.0).toString().contains("55.7512"))
        assertFalse(NativeFogUnionQuery(55.7, 55.8, 37.5, 37.7, 14.0).toString().contains("55.7"))
    }

    @Test
    fun platformAdaptersJarPackagesSmartGarageAndJniProguardConsumerRules() {
        val proFile = File("proguard/consumer-rules.pro").takeIf { it.isFile }
            ?: File("packages/platform-adapters/proguard/consumer-rules.pro")
        assertTrue(proFile.isFile, "Expected consumer-rules.pro to exist")
        val text = proFile.readText()
        assertTrue(text.contains("com.traverse.adapters.nativebridge.JvmJniNativeBridge"))
        assertTrue(text.contains("-keep interface com.traverse.storage.SmartGarageStorage"))
        assertTrue(text.contains("-keep class com.traverse.storage.MaintenanceScheduleMetaRecord"))
        assertTrue(text.contains("-keep class com.traverse.storage.MaintenanceHistoryRecord"))
    }

    @Test
    fun liveJniBatchH3ScaleParityAndSharpHexFogUnionWhenNativeLibraryProvided() {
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
        val h3 = NativeH3Resolver(bridge.recording)

        // 1. Empty, invalid, and oversized batch H3 guards
        val emptyBatch = h3.batchResolveFogInputs(LongArray(0))
        assertEquals(TvRecStatus.OK, emptyBatch.status)
        assertEquals(0, emptyBatch.count)

        val invalidBatch = h3.batchResolveFogInputs(longArrayOf(0L))
        assertEquals(TvRecStatus.ERR_INVALID_ARG, invalidBatch.status)

        assertFailsWith<IllegalArgumentException> {
            h3.batchResolveFogInputs(LongArray(200_001))
        }

        // 2. 12,000+ H3 Res 10 cells batch parity vs single-cell H3 calls
        val scaleCount = 12_000
        val cellIds = LongArray(scaleCount)
        for (i in 0 until scaleCount) {
            val lat = 55.60 + (i / 120) * 0.0022
            val lon = 37.40 + (i % 120) * 0.0035
            cellIds[i] = bridge.recording.latLngToCell(lat, lon, 10)
        }
        val batch = h3.batchResolveFogInputs(cellIds)
        assertEquals(TvRecStatus.OK, batch.status)
        assertEquals(scaleCount, batch.count)
        for (sampleIdx in listOf(0, 19, 512, 4_096, 9_999, scaleCount - 1)) {
            val cid = cellIds[sampleIdx]
            val singleCenter = bridge.recording.cellToLatLng(cid)
            assertEquals(bridge.recording.cellToParent(cid, 7), batch.res7Parents[sampleIdx])
            assertEquals(bridge.recording.cellToParent(cid, 8), batch.res8Parents[sampleIdx])
            assertTrue(abs(singleCenter.latDeg - batch.latDeg[sampleIdx]) < 1e-12)
            assertTrue(abs(singleCenter.lonDeg - batch.lonDeg[sampleIdx]) < 1e-12)
        }

        // 3. Sharp-Hex Exact-Polygon & Zoom-LOD Fog Union + Privacy Circle exclusion + Double-Close
        val moscowOrigin = bridge.recording.latLngToCell(55.7539, 37.6208, 10)
        val k1Cluster = bridge.recording.gridDiskK1(moscowOrigin)
        assertEquals(7, k1Cluster.size)
        val resolvedCluster = h3.batchResolveFogInputs(k1Cluster)
        assertEquals(TvRecStatus.OK, resolvedCluster.status)

        val engine = bridge.createFogUnionEngine()
        try {
            assertEquals(TvFogUnionStyle.SHARP_HEX, engine.activeStyle)

            // 3a. Exact sharp-hex polygons: 2 adjacent 6-vertex hexagons sharing 1 interior edge -> ringCount == 1, 10 vertices (11 closed pairs, 0 Chaikin!), 1 interior facet
            val exactRes = engine.buildExactPolygons(
                vertexLatsDeg = doubleArrayOf(
                    55.7500, 55.7500, 55.7510, 55.7520, 55.7520, 55.7510,
                    55.7510, 55.7520, 55.7530, 55.7530, 55.7520, 55.7510,
                ),
                vertexLonsDeg = doubleArrayOf(
                    37.6000, 37.6010, 37.6020, 37.6010, 37.6000, 37.5990,
                    37.6020, 37.6010, 37.6020, 37.6030, 37.6040, 37.6030,
                ),
                cellVertexOffsets = intArrayOf(0, 6, 12),
                cellCount = 2,
                includeRings = true,
            )
            assertEquals(TvFogStatus.OK, exactRes.status)
            assertEquals(1, exactRes.ringCount)
            assertEquals(11, exactRes.totalCoordPairs)
            assertEquals(1, exactRes.facetSegmentCount)
            assertTrue(exactRes.maskGeoJson.contains("\"Polygon\""))
            assertTrue(exactRes.frontierGeoJson.contains("\"LineString\""))
            assertTrue(exactRes.facetsGeoJson.contains("\"LineString\""))

            // DEF-006 live JNI: cellCount == 0 with IntArray(0) or intArrayOf(0) returns OK; cellVertexOffsets[0] != 0 returns ERR_INVALID_ARG without throwing IAE
            val emptyExact0 = engine.buildExactPolygons(
                vertexLatsDeg = DoubleArray(0),
                vertexLonsDeg = DoubleArray(0),
                cellVertexOffsets = IntArray(0),
                cellCount = 0,
            )
            assertEquals(TvFogStatus.OK, emptyExact0.status)
            assertEquals(0, emptyExact0.ringCount)

            val nonZeroStartExact = engine.buildExactPolygons(
                vertexLatsDeg = doubleArrayOf(55.7500, 55.7500, 55.7510, 55.7520),
                vertexLonsDeg = doubleArrayOf(37.6000, 37.6010, 37.6020, 37.6010),
                cellVertexOffsets = intArrayOf(1, 4),
                cellCount = 1,
            )
            assertEquals(TvFogStatus.ERR_INVALID_ARG, nonZeroStartExact.status)
            val nonZeroEmptyExact = engine.buildExactPolygons(
                vertexLatsDeg = DoubleArray(0),
                vertexLonsDeg = DoubleArray(0),
                cellVertexOffsets = intArrayOf(2),
                cellCount = 0,
            )
            assertEquals(TvFogStatus.ERR_INVALID_ARG, nonZeroEmptyExact.status)

            // 3b. Session-based Zoom-LOD with SHARP_HEX default
            assertEquals(TvFogStatus.OK, engine.setCells(resolvedCluster))
            val lod7 = engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 7.0)
            assertEquals(TvFogUnionLod.RES7, lod7.resolvedLod)
            val lod8 = engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 9.5)
            assertEquals(TvFogUnionLod.RES8, lod8.resolvedLod)
            val lod10 = engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 14.0, includeRings = true)
            assertEquals(TvFogUnionLod.RES10, lod10.resolvedLod)
            assertEquals(1, lod10.ringCount)
            assertTrue(lod10.facetSegmentCount >= 6, "SHARP_HEX must emit interior facets on adjacent cluster")

            // 3b2. Live Stepped Amphitheater (RES10, RES8, RES7) via JNI
            val amph10 = engine.fogUnionBuildAmphitheater(
                minLat = 55.70,
                maxLat = 55.80,
                minLon = 37.55,
                maxLon = 37.70,
                zoom = 15.6,
                lodOverride = TvFogUnionLod.RES10,
                insetMacroM = 68.0,
                insetUpperM = 96.0,
            )
            assertEquals(TvFogStatus.OK, amph10.status)
            assertEquals(TvFogUnionLod.RES10, amph10.resolvedLod)
            assertTrue(amph10.maskGeoJson.contains("\"Polygon\""))
            assertTrue(amph10.frontierGeoJson.contains("\"LineString\""))
            assertTrue(amph10.collarGeoJson.contains("\"Polygon\""))
            assertTrue(amph10.macroGeoJson.contains("\"Polygon\""))
            assertTrue(amph10.upperGeoJson.contains("\"Polygon\""))
            assertTrue(amph10.facetsGeoJson.contains("\"LineString\""))

            val amph7 = engine.fogUnionBuildAmphitheater(
                minLat = 55.0,
                maxLat = 56.5,
                minLon = 36.5,
                maxLon = 38.5,
                zoom = 7.0,
                lodOverride = TvFogUnionLod.RES7,
                insetMacroM = 68.0,
                insetUpperM = 96.0,
            )
            assertEquals(TvFogStatus.OK, amph7.status)
            assertEquals(TvFogUnionLod.RES7, amph7.resolvedLod)
            assertEquals(NativeFogUnionResult.EMPTY_FEATURE_COLLECTION, amph7.collarGeoJson)

            // 3c. Privacy circle masks cluster cleanly
            assertEquals(
                TvFogStatus.OK,
                engine.setPrivacyCircles(listOf(NativeFogPrivacyCircle(55.7539, 37.6208, 800.0))),
            )
            val masked = engine.buildGeoJson(55.70, 55.80, 37.55, 37.70, zoom = 14.0)
            assertEquals(TvFogStatus.OK, masked.status)
            assertEquals(0, masked.ringCount)
            val maskedAmph = engine.fogUnionBuildAmphitheater(55.70, 55.80, 37.55, 37.70, zoom = 15.6)
            assertEquals(TvFogStatus.OK, maskedAmph.status)
            assertEquals(NativeFogUnionResult.EMPTY_FEATURE_COLLECTION, maskedAmph.collarGeoJson)
        } finally {
            engine.close()
            engine.close()
        }
        assertTrue(engine.isClosed)
    }
}
