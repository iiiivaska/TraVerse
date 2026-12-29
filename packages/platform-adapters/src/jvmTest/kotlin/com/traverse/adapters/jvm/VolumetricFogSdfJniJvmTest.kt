package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeFogCameraFrame
import com.traverse.adapters.nativebridge.NativeFogPrivacyCircle
import com.traverse.adapters.nativebridge.NativeFogSdfBuildResult
import com.traverse.adapters.nativebridge.NativeFogSdfDirtyRect
import com.traverse.adapters.nativebridge.NativeFogSdfGridMeta
import com.traverse.adapters.nativebridge.NativeFogSdfPatchResult
import com.traverse.adapters.nativebridge.NativeFogSdfViewportParams
import com.traverse.adapters.nativebridge.NativeFogUnionBridge
import com.traverse.adapters.nativebridge.NativeFogUnionEngine
import com.traverse.adapters.nativebridge.NativeFogUnionQuery
import com.traverse.adapters.nativebridge.NativeFogUnionResult
import com.traverse.adapters.nativebridge.NativeFogUnionViewportBBox
import com.traverse.adapters.nativebridge.NativeFogUnlockAnimInput
import com.traverse.adapters.nativebridge.NativeFogVolumetricTheme
import com.traverse.adapters.nativebridge.NativeFogVolumetricUniforms
import com.traverse.adapters.nativebridge.NativeH3Resolver
import com.traverse.adapters.nativebridge.NativeVolumetricFogSdfBridge
import com.traverse.adapters.nativebridge.NativeVolumetricFogSdfSession
import com.traverse.adapters.nativebridge.TvFogSdfStatus
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvFogThemePalette
import com.traverse.adapters.nativebridge.TvFogUnionLod
import com.traverse.adapters.nativebridge.TvFogUnionStyle
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VolumetricFogSdfJniJvmTest {

    private class StubFogUnionBridge : NativeFogUnionBridge {
        override fun create(defaultStyle: TvFogUnionStyle): Long = 500L
        override fun destroy(handle: Long) {}
        override fun setStyle(handle: Long, style: TvFogUnionStyle): TvFogStatus = TvFogStatus.OK
        override fun setMaxFacets(handle: Long, maxFacets: Int): TvFogStatus = TvFogStatus.OK
        override fun setCells(
            handle: Long,
            cellIds: LongArray,
            res7Parents: LongArray,
            res8Parents: LongArray,
            latDeg: DoubleArray,
            lonDeg: DoubleArray,
        ): TvFogStatus = TvFogStatus.OK

        override fun setPrivacyCircles(
            handle: Long,
            effectiveLatDeg: DoubleArray,
            effectiveLonDeg: DoubleArray,
            effectiveRadiusMeters: DoubleArray,
        ): TvFogStatus = TvFogStatus.OK

        override fun build(handle: Long, query: NativeFogUnionQuery): NativeFogUnionResult =
            NativeFogUnionResult(status = TvFogStatus.OK)

        override fun buildExactPolygons(
            handle: Long,
            vertexLatsDeg: DoubleArray,
            vertexLonsDeg: DoubleArray,
            cellVertexOffsets: IntArray,
            cellCount: Int,
            viewport: NativeFogUnionViewportBBox?,
            includeRings: Boolean,
        ): NativeFogUnionResult = NativeFogUnionResult(status = TvFogStatus.OK)
    }

    private class StubVolumetricSdfBridge : NativeVolumetricFogSdfBridge {
        var destroyedHandles = mutableListOf<Long>()

        override fun abiVersion(): Int = NativeVolumetricFogSdfBridge.EXPECTED_ABI_VERSION
        override fun dissolveWidthMeters(zoom: Double): Double = 105.0
        override fun defaultTheme(palette: TvFogThemePalette): NativeFogVolumetricTheme =
            NativeFogVolumetricTheme(
                sunlitCrestRgb = floatArrayOf(0f, 0f, 0f),
                midtoneBodyRgb = floatArrayOf(0f, 0f, 0f),
                shadedUnderbellyRgb = floatArrayOf(0f, 0f, 0f),
                groundVeilRgba = floatArrayOf(0f, 0f, 0f, 0f),
                palette = palette,
            )
        override fun buildNoise3dRgba8(sizePx: Int, seed: Int): ByteArray = ByteArray(sizePx * sizePx * sizePx * 4)
        override fun createSession(): Long = 900L
        override fun destroySession(sdfHandle: Long) {
            destroyedHandles += sdfHandle
        }

        override fun buildViewportR16f(
            sdfHandle: Long,
            unionHandle: Long,
            viewport: NativeFogSdfViewportParams,
        ): NativeFogSdfBuildResult = NativeFogSdfBuildResult(
            status = TvFogSdfStatus.OK,
            r16fTexels = ShortArray(16) { 100 },
            meta = NativeFogSdfGridMeta(
                anchorLatDeg = 55.756,
                anchorLonDeg = 37.617,
                widthMeters = 1024.0,
                heightMeters = 1024.0,
                metersPerTexel = 256.0,
                dissolveWidthMeters = 105.0,
                subtexelGuardMeters = 89.6,
                minLatDeg = 55.75,
                maxLatDeg = 55.76,
                minLonDeg = 37.61,
                maxLonDeg = 37.62,
                widthPx = 4,
                heightPx = 4,
                resolvedLod = TvFogUnionLod.RES10,
                sourceRingCount = 1,
                generationId = 1L,
                buildTimeUs = 80L,
            ),
        )

        override fun patchUnlockedHexR16f(
            sdfHandle: Long,
            unionHandle: Long,
            centerLatDeg: Double,
            centerLonDeg: Double,
            vertexLatsDeg: DoubleArray?,
            vertexLonsDeg: DoubleArray?,
        ): NativeFogSdfPatchResult = NativeFogSdfPatchResult(
            status = TvFogSdfStatus.OK,
            dirtyRect = NativeFogSdfDirtyRect(x0 = 1, y0 = 1, width = 2, height = 2, patchTimeUs = 12L),
            dirtySubRectTexels = shortArrayOf(-50, -50, -50, -50),
            meta = NativeFogSdfGridMeta(
                anchorLatDeg = 55.756,
                anchorLonDeg = 37.617,
                widthMeters = 1024.0,
                heightMeters = 1024.0,
                metersPerTexel = 256.0,
                dissolveWidthMeters = 105.0,
                subtexelGuardMeters = 89.6,
                minLatDeg = 55.75,
                maxLatDeg = 55.76,
                minLonDeg = 37.61,
                maxLonDeg = 37.62,
                widthPx = 4,
                heightPx = 4,
                resolvedLod = TvFogUnionLod.RES10,
                sourceRingCount = 1,
                generationId = 2L,
                buildTimeUs = 80L,
            ),
        )

        override fun computeFrameUniforms(
            sdfMeta: NativeFogSdfGridMeta?,
            camera: NativeFogCameraFrame,
            theme: NativeFogVolumetricTheme,
            outUniformFloats: FloatArray,
        ): NativeFogVolumetricUniforms = NativeFogVolumetricUniforms(TvFogSdfStatus.OK, outUniformFloats)
    }

    @Test
    fun sessionContractsBlitSubRectRedactCoordinatesAndAreDoubleCloseSafe() {
        val vp = NativeFogSdfViewportParams(
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
            zoom = 15.6,
            pitchRad = 52.0 * PI / 180.0,
            viewportWidthPt = 390.0,
            viewportHeightPt = 844.0,
        )
        assertFalse(vp.toString().contains("55.7558"))
        assertFalse(vp.toString().contains("37.6173"))

        val anim = NativeFogUnlockAnimInput(latDeg = 55.7558, lonDeg = 37.6173, elapsedMs = 200f)
        assertFalse(anim.toString().contains("55.7558"))

        val cam = NativeFogCameraFrame(
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
            zoom = 15.6,
            pitchRad = 0.85,
            viewportWidthPt = 390.0,
            viewportHeightPt = 844.0,
            unlockAnims = listOf(anim),
        )
        assertFalse(cam.toString().contains("55.7558"))

        val stubSdf = StubVolumetricSdfBridge()
        val unionEngine = NativeFogUnionEngine(StubFogUnionBridge())
        val sdfSession = NativeVolumetricFogSdfSession(stubSdf)
        assertEquals(TvFogSdfStatus.OK, sdfSession.buildViewportR16f(unionEngine, vp).status)
        val patch = sdfSession.patchUnlockedHexR16f(unionEngine, 55.7559, 37.6174)
        assertEquals(TvFogSdfStatus.OK, patch.status)
        val snap = sdfSession.currentGridSnapshot()
        assertEquals(100.toShort(), snap[0])
        assertEquals((-50).toShort(), snap[1 * 4 + 1])
        assertEquals((-50).toShort(), snap[2 * 4 + 2])

        sdfSession.close()
        sdfSession.close()
        unionEngine.close()
        assertTrue(sdfSession.isClosed)
        assertEquals(listOf(900L), stubSdf.destroyedHandles)
        assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdfSession.buildViewportR16f(unionEngine, vp).status)
    }

    @Test
    fun liveJniVolumetricSdfLutPrivacyP07DynamicPatchP08AndMurmanskP09WhenNativeLibraryProvided() {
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

        assertEquals(1, bridge.volumetricFogSdf.abiVersion())
        val w156 = bridge.volumetricFogSdf.dissolveWidthMeters(15.6)
        assertTrue(w156 in 95.0..115.0)
        assertNull(bridge.volumetricFogSdf.buildNoise3dRgba8(sizePx = 48))

        val lut64 = bridge.volumetricFogSdf.buildNoise3dRgba8(sizePx = 64)
        assertNotNull(lut64)
        assertEquals(64 * 64 * 64 * 4, lut64.size)

        val h3 = NativeH3Resolver(bridge.recording)
        val origin = bridge.recording.latLngToCell(52.515, 13.362, 10)
        val resolved = h3.batchResolveFogInputs(bridge.recording.gridDiskK1(origin))

        bridge.createFogUnionEngine().use { unionEngine ->
            assertEquals(TvFogStatus.OK, unionEngine.setCells(resolved))
            assertEquals(
                TvFogStatus.OK,
                unionEngine.setPrivacyCircles(listOf(NativeFogPrivacyCircle(52.519, 13.372, 420.0))),
            )

            bridge.createVolumetricFogSdfSession().use { sdfSession ->
                val build = sdfSession.buildViewportR16f(
                    unionEngine = unionEngine,
                    viewport = NativeFogSdfViewportParams(
                        centerLatDeg = 52.515,
                        centerLonDeg = 13.362,
                        zoom = 15.6,
                        pitchRad = 55.0 * PI / 180.0,
                        bearingRad = 0.0,
                        viewportWidthPt = 390.0,
                        viewportHeightPt = 844.0,
                        gridSizePx = 256,
                    ),
                )
                assertEquals(TvFogSdfStatus.OK, build.status)
                val meta = assertNotNull(build.meta)
                assertEquals(256 * 256, build.r16fTexels.size)
                assertTrue(meta.anchorLatDeg > 52.516, "[P1-10a] frustum trapezoid must shift North of centerCoordinate")

                // [P0-7] Privacy Zone patch -> strict NO_OP
                val privPatch = sdfSession.patchUnlockedHexR16f(unionEngine, 52.5192, 13.3722)
                assertEquals(TvFogSdfStatus.NO_OP, privPatch.status)
                assertEquals(0, privPatch.dirtyRect.width)

                // Valid unlock outside Privacy Zone
                val okPatch = sdfSession.patchUnlockedHexR16f(unionEngine, 52.512, 13.368)
                assertEquals(TvFogSdfStatus.OK, okPatch.status)
                assertTrue(okPatch.dirtyRect.width in 1..192)
                assertEquals(okPatch.dirtyRect.width * okPatch.dirtyRect.height, okPatch.dirtySubRectTexels.size)

                // [P0-8] High zoom z19.5 on 512x512 -> NEEDS_FULL_REBUILD
                val hiBuild = sdfSession.buildViewportR16f(
                    unionEngine = unionEngine,
                    viewport = NativeFogSdfViewportParams(
                        centerLatDeg = 52.515,
                        centerLonDeg = 13.362,
                        zoom = 19.5,
                        pitchRad = 55.0 * PI / 180.0,
                        viewportWidthPt = 390.0,
                        viewportHeightPt = 844.0,
                        gridSizePx = 512,
                    ),
                )
                assertEquals(TvFogSdfStatus.OK, hiBuild.status)
                val hiPatch = sdfSession.patchUnlockedHexR16f(unionEngine, 52.515, 13.362)
                assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, hiPatch.status)
            }
        }

        // [P0-9] Murmansk 69N z20 landscape safe slab scaling + SDK Trap #3 degree guard + [P1-10b] unlock slots
        val obsTheme = bridge.volumetricFogSdf.defaultTheme(TvFogThemePalette.OBSIDIAN).copy(
            lightEnergyFloor = 0.20f,
            maxCloudAlpha = 0.92f,
            reliefPeekThrough = 0.55f,
        )
        assertEquals(obsTheme, obsTheme.copy())
        val murmanskCam = NativeFogCameraFrame(
            centerLatDeg = 68.97,
            centerLonDeg = 33.08,
            zoom = 20.0,
            pitchRad = 55.0 * PI / 180.0,
            bearingRad = 0.2,
            viewportWidthPt = 844.0,
            viewportHeightPt = 390.0,
            windTimeSeconds = 18.0,
            unlockAnims = listOf(NativeFogUnlockAnimInput(68.97, 33.08, 140f, 325f)),
        )
        val ubo = bridge.volumetricFogSdf.computeFrameUniforms(null, murmanskCam, obsTheme)
        assertEquals(TvFogSdfStatus.OK, ubo.status)
        assertEquals(72, ubo.floats.size)
        val oZ = ubo.cameraAltitudeMeters
        val zBase = ubo.scaledBaseHeightMeters
        val zTop = ubo.scaledTopHeightMeters
        assertTrue(zBase > 0f && zBase < zTop && zTop < oZ, "[P0-9] Z_top ($zTop) must stay < O_z ($oZ)")
        assertTrue(ubo.lightEnergyFloor >= 0.38f - 1e-5f)
        assertTrue(ubo.maxCloudAlpha <= 0.72f + 1e-5f)
        assertEquals(1, ubo.activeUnlockSlotCount)
        assertTrue(ubo.isEnabled)
        assertTrue(abs(ubo.floats[59] - 0.875f) < 1e-3f)

        val degUbo = bridge.volumetricFogSdf.computeFrameUniforms(
            null,
            murmanskCam.copy(pitchRad = 55.0),
            obsTheme,
        )
        assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, degUbo.status)
    }
}
