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
        assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdfSession.buildViewportR16f(unionEngine, vp).status)
        assertEquals(TvFogStatus.OK, unionEngine.setPrivacyCircles(emptyList()))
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
                val vp = NativeFogSdfViewportParams(52.515, 13.362, 15.6, 55.0 * PI / 180.0,
                    viewportWidthPt = 390.0, viewportHeightPt = 844.0, gridSizePx = 256)
                val denied = sdfSession.buildViewportR16f(unionEngine, vp)
                assertEquals(TvFogSdfStatus.NEEDS_EXACT_M0, denied.status)
                assertTrue(denied.r16fTexels.isEmpty() && denied.meta == null)
                assertEquals(TvFogSdfStatus.NEEDS_EXACT_M0, sdfSession.buildPairedViewportR16f(unionEngine, vp).status)
                val disk = bridge.recording.gridDiskK1(origin)
                assertEquals(TvFogStatus.OK, unionEngine.setExactH3Cells(disk))
                val build = sdfSession.buildPairedViewportR16f(unionEngine, vp)
                assertEquals(1, build.exactM0?.ringCount)
                val frozen = build.r16fTexels.copyOf()
                assertNull(sdfSession.currentView())
                assertEquals(build.generationId, sdfSession.currentPairedView()?.generationId)
                assertEquals(TvFogSdfStatus.OK, build.status)
                val meta = assertNotNull(build.meta)
                assertEquals(256 * 256, build.r16fTexels.size)
                assertTrue(meta.anchorLatDeg > 52.516, "[P1-10a] frustum trapezoid must shift North of centerCoordinate")

                // [P0-7] Privacy Zone patch -> strict NO_OP
                val privPatch = sdfSession.patchPairedHexR16f(unionEngine, bridge.recording.latLngToCell(52.5192, 13.3722, 10))
                assertEquals(TvFogSdfStatus.NO_OP, privPatch.status)
                assertEquals(NativeFogSdfDirtyRect(), privPatch.dirtyRect)
                assertTrue(privPatch.r16fTexels.isEmpty() && privPatch.meta == null && privPatch.exactM0 == null)
                assertEquals(build.generationId, sdfSession.currentPairedView()?.generationId)
                assertTrue(frozen.contentEquals(assertNotNull(sdfSession.currentPairedView()).r16fTexels))

                // Valid unlock outside Privacy Zone
                val okPatch = sdfSession.patchPairedHexR16f(unionEngine, bridge.recording.latLngToCell(52.512, 13.368, 10))
                assertEquals(TvFogSdfStatus.OK, okPatch.status)
                assertTrue(okPatch.dirtyRect.width in 1..192)
                assertEquals(okPatch.dirtyRect.width * okPatch.dirtyRect.height, okPatch.r16fTexels.size)
                assertEquals(2, okPatch.exactM0?.ringCount)
                assertEquals(build.generationId + 1, okPatch.generationId)
                assertEquals(okPatch.generationId, sdfSession.currentPairedView()?.generationId)
                assertTrue(build.r16fTexels.contentEquals(frozen))
                build.r16fTexels.fill(0)
                assertTrue(assertNotNull(sdfSession.currentPairedView()).r16fTexels.any { it < 0 })
                bridge.createFogUnionEngine().use { other ->
                    assertEquals(TvFogStatus.OK, other.setExactH3Cells(disk))
                    assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdfSession.buildPairedViewportR16f(other, vp).status)
                    assertNull(sdfSession.currentPairedView())
                    assertEquals(TvFogStatus.OK, other.setPrivacyCircles(listOf(NativeFogPrivacyCircle(52.515, 13.362, 500.0))))
                    assertEquals(TvFogSdfStatus.OK, sdfSession.buildPairedViewportR16f(unionEngine, vp).status)
                    val stale = sdfSession.patchPairedHexR16f(other, origin)
                    assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, stale.status)
                    assertTrue(stale.r16fTexels.isEmpty() && stale.meta == null && stale.exactM0 == null)
                    assertNull(sdfSession.currentPairedView())
                    assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, sdfSession.patchPairedHexR16f(unionEngine, origin).status)
                    assertEquals(0, sdfSession.buildPairedViewportR16f(other, vp).exactM0?.ringCount)
                    assertTrue(frozen.contentEquals(sdfSession.buildPairedViewportR16f(unionEngine, vp).r16fTexels))
                }
                assertEquals(TvFogStatus.ERR_INVALID_ARG, unionEngine.setExactH3Cells(longArrayOf(0)))
                assertNull(sdfSession.currentPairedView())
                assertEquals(TvFogStatus.OK, unionEngine.setExactH3Cells(disk))

                // [P0-8] High zoom z19.5 on 512x512 -> NEEDS_FULL_REBUILD
                val hiBuild = sdfSession.buildPairedViewportR16f(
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
                val hiPatch = sdfSession.patchPairedHexR16f(unionEngine, origin)
                assertNull(sdfSession.currentPairedView())
                assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, hiPatch.status)
                assertNull(hiPatch.meta)
                assertNull(sdfSession.currentView())
                assertTrue(sdfSession.currentGridSnapshot().isEmpty())
                assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, sdfSession.patchUnlockedHexR16f(unionEngine, 52.519, 13.372).status)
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

    @Test
    fun incompleteGridOrDirtyRectRevokesTheCachedSnapshot() {
        val real = StubVolumetricSdfBridge()
        var shortBuild = false
        var skipGeneration = false
        val bridge = object : NativeVolumetricFogSdfBridge by real {
            override fun buildViewportR16f(sdfHandle: Long, unionHandle: Long, viewport: NativeFogSdfViewportParams): NativeFogSdfBuildResult {
                val result = real.buildViewportR16f(sdfHandle, unionHandle, viewport)
                return if (shortBuild) result.copy(r16fTexels = ShortArray(15)) else result
            }
            override fun patchUnlockedHexR16f(
                sdfHandle: Long, unionHandle: Long, centerLatDeg: Double, centerLonDeg: Double,
                vertexLatsDeg: DoubleArray?, vertexLonsDeg: DoubleArray?,
            ): NativeFogSdfPatchResult {
                val result = real.patchUnlockedHexR16f(sdfHandle, unionHandle, centerLatDeg, centerLonDeg, vertexLatsDeg, vertexLonsDeg)
                return if (skipGeneration) result.copy(meta = result.meta!!.copy(generationId = 3))
                else result.copy(dirtySubRectTexels = ShortArray(3))
            }
        }
        val vp = NativeFogSdfViewportParams(0.0, 0.0, 16.0, 0.0, viewportWidthPt = 390.0, viewportHeightPt = 844.0)
        NativeFogUnionEngine(StubFogUnionBridge()).use { u ->
            assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
            NativeVolumetricFogSdfSession(bridge).use { s ->
                for (skip in listOf(false, true)) {
                    skipGeneration = skip
                    val original = s.buildViewportR16f(u, vp)
                    assertEquals(original, s.currentView())
                    assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, s.patchUnlockedHexR16f(u, 0.0, 0.0).status)
                    assertNull(s.currentView())
                    assertTrue(original.r16fTexels.all { it.toInt() == 100 })
                }
                assertEquals(TvFogSdfStatus.OK, s.buildViewportR16f(u, vp).status)
                shortBuild = true
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(u, vp).status)
                assertNull(s.currentView())
                assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, s.patchUnlockedHexR16f(u, 0.0, 0.0).status)
            }
        }
    }

    @Test
    fun lateBridgeResultsCannotRestoreOrModifyARevokedGeneration() {
        val delegate = StubVolumetricSdfBridge()
        var duringBuild: (() -> Unit)? = null
        var duringPatch: (() -> Unit)? = null
        val bridge = object : NativeVolumetricFogSdfBridge by delegate {
            override fun buildViewportR16f(sdfHandle: Long, unionHandle: Long, viewport: NativeFogSdfViewportParams) =
                delegate.buildViewportR16f(sdfHandle, unionHandle, viewport).also { duringBuild?.invoke() }

            override fun patchUnlockedHexR16f(
                sdfHandle: Long, unionHandle: Long, centerLatDeg: Double, centerLonDeg: Double,
                vertexLatsDeg: DoubleArray?, vertexLonsDeg: DoubleArray?,
            ) = delegate.patchUnlockedHexR16f(sdfHandle, unionHandle, centerLatDeg, centerLonDeg,
                vertexLatsDeg, vertexLonsDeg).also { duringPatch?.invoke() }
        }
        val vp = NativeFogSdfViewportParams(0.0, 0.0, 16.0, 0.0, viewportWidthPt = 390.0, viewportHeightPt = 844.0)
        NativeFogUnionEngine(StubFogUnionBridge()).use { a ->
            NativeFogUnionEngine(StubFogUnionBridge()).use { b ->
                assertEquals(TvFogStatus.OK, a.setPrivacyCircles(emptyList()))
                assertEquals(TvFogStatus.OK, b.setPrivacyCircles(emptyList()))
                NativeVolumetricFogSdfSession(bridge).use { session ->
                    duringBuild = { session.patchUnlockedHexR16f(b, 0.0, 0.0) }
                    val late = session.buildViewportR16f(a, vp)
                    assertTrue(late.status != TvFogSdfStatus.OK && late.meta == null && late.r16fTexels.isEmpty())
                    assertNull(session.currentView())
                    duringBuild = null
                    val original = session.buildViewportR16f(a, vp)
                    duringPatch = { session.buildViewportR16f(b, vp) }
                    val stale = session.patchUnlockedHexR16f(a, 0.0, 0.0)
                    assertEquals(TvFogSdfStatus.NEEDS_FULL_REBUILD, stale.status)
                    assertTrue(stale.dirtySubRectTexels.isEmpty())
                    assertEquals(original, session.currentView())
                    duringPatch = null
                    assertEquals(TvFogSdfStatus.OK, session.patchUnlockedHexR16f(b, 0.0, 0.0).status)
                }
            }
        }
    }

    @Test
    fun foreignUnionRevokesTheSnapshotBeforeReturningToTheOriginalSource() {
        val bridge = when {
            System.getProperty("traverse.jni.lib.dir") != null -> JvmJniNativeBridge.load()
            else -> JvmJniNativeBridge.loadFromAbsolutePath(System.getProperty("traverse.jni.lib.path") ?: return)
        }
        val lat = 52.515
        val lon = 13.36
        val cells = NativeH3Resolver(bridge.recording).batchResolveFogInputs(longArrayOf(bridge.recording.latLngToCell(lat, lon, 10)))
        val vp = NativeFogSdfViewportParams(lat, lon, 16.0, 0.0, viewportWidthPt = 390.0, viewportHeightPt = 844.0, gridSizePx = 256)
        val a = bridge.createFogUnionEngine()
        val b = bridge.createFogUnionEngine()
        val s = bridge.createVolumetricFogSdfSession()
        try {
            assertEquals(TvFogStatus.OK, a.setCells(cells))
            assertEquals(TvFogStatus.OK, b.setCells(cells))
            assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(a, vp).status)
            assertNull(s.currentView())
            assertNull(s.patchUnlockedHexR16f(a, lat, lon).meta)
            assertEquals(TvFogStatus.OK, a.setPrivacyCircles(emptyList()))
            assertEquals(TvFogStatus.OK, b.setPrivacyCircles(listOf(NativeFogPrivacyCircle(lat, lon, 500.0))))
            val ids = longArrayOf(bridge.recording.latLngToCell(lat, lon, 10))
            assertEquals(TvFogStatus.OK, a.setExactH3Cells(ids))
            assertEquals(TvFogStatus.OK, b.setExactH3Cells(ids))
            val original = s.buildViewportR16f(a, vp)
            val frozen = original.r16fTexels.copyOf()
            assertTrue(frozen.any { it < 0 })
            fun rejected(result: NativeFogSdfPatchResult, status: TvFogSdfStatus = TvFogSdfStatus.NEEDS_FULL_REBUILD) {
                assertEquals(status, result.status)
                assertNull(result.meta)
                assertEquals(NativeFogSdfDirtyRect(), result.dirtyRect)
                assertTrue(result.dirtySubRectTexels.isEmpty())
                assertNull(s.currentView())
                assertNull(s.currentMeta)
                assertTrue(s.currentGridSnapshot().isEmpty())
                assertTrue(original.r16fTexels.contentEquals(frozen))
            }
            rejected(s.patchUnlockedHexR16f(a, lat, lon), TvFogSdfStatus.NEEDS_EXACT_M0)
            assertTrue(s.buildViewportR16f(a, vp).r16fTexels.contentEquals(frozen))
            rejected(s.patchUnlockedHexR16f(b, lat, lon))
            rejected(s.patchUnlockedHexR16f(a, lat, lon))
            val safe = s.buildViewportR16f(b, vp)
            assertEquals(TvFogSdfStatus.OK, safe.status)
            assertTrue(safe.r16fTexels.all { it > 0 } && safe.r16fTexels.size == frozen.size)
            assertTrue(safe.meta!!.generationId > original.meta!!.generationId)
            assertEquals(TvFogSdfStatus.NO_OP, s.patchUnlockedHexR16f(b, lat, lon).status)
            assertEquals(safe, s.currentView())
            rejected(s.patchUnlockedHexR16f(a, lat, lon))
            assertTrue(s.buildViewportR16f(a, vp).r16fTexels.contentEquals(frozen))
            rejected(s.patchUnlockedHexR16f(b, lat, lon, doubleArrayOf(0.0), null))
            assertTrue(s.buildViewportR16f(a, vp).r16fTexels.contentEquals(frozen))
            b.close()
            rejected(s.patchUnlockedHexR16f(b, lat, lon))
        } finally {
            s.close()
            b.close()
            a.close()
        }
    }

    @Test
    fun liveExactSourcesAndMasksRevokeEveryCachedGeneration() {
        val dir = System.getProperty("traverse.jni.lib.dir")
        val path = System.getProperty("traverse.jni.lib.path")
        val bridge = when {
            dir != null -> JvmJniNativeBridge.load()
            path != null -> JvmJniNativeBridge.loadFromAbsolutePath(path)
            else -> return
        }
        val lat = doubleArrayOf(
            52.51508920292357, 52.51448295590478, 52.51405991863972, 52.51424312472285, 52.51484937092331, 52.51527241185902,
            52.51491907108047, 52.51431283657749, 52.51388973586927, 52.51407286599282, 52.51467909967563, 52.51510220405511,
        )
        val lon = doubleArrayOf(
            13.35945825128220, 13.35914221011266, 13.35990009377903, 13.36097402243775, 13.36129008113128, 13.36053219364226,
            13.36817566533097, 13.36785953617043, 13.36861738562826, 13.36969136806272, 13.37000751474456, 13.36924966147083,
        )
        val a = NativeFogPrivacyCircle(52.51466616819253, 13.36021614066510, 500.0)
        val b = NativeFogPrivacyCircle(52.51449597290576, 13.36893352050336, 500.0)
        val away = NativeFogPrivacyCircle(0.0, 0.0, 500.0)
        val vp = NativeFogSdfViewportParams(52.515, 13.364, 16.0, 0.0, viewportWidthPt = 390.0, viewportHeightPt = 844.0, gridSizePx = 256)
        val cells = NativeH3Resolver(bridge.recording).batchResolveFogInputs(longArrayOf(bridge.recording.latLngToCell(52.515, 13.36, 10)))
        val raw = bridge.fogUnion.create()
        val grid = bridge.volumetricFogSdf.createSession()
        try {
            val sdf = bridge.volumetricFogSdf
            val union = bridge.fogUnion
            fun blocked() {
                assertTrue(sdf.patchUnlockedHexR16f(grid, raw, a.effectiveLatDeg, a.effectiveLonDeg).status != TvFogSdfStatus.OK)
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdf.buildViewportR16f(grid, raw, vp).status)
            }
            assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdf.buildViewportR16f(grid, raw, vp).status)
            assertNull(sdf.patchUnlockedHexR16f(grid, raw, a.effectiveLatDeg, a.effectiveLonDeg).meta)
            assertEquals(TvFogStatus.OK, union.setPrivacyCircles(raw, DoubleArray(0), DoubleArray(0), DoubleArray(0)))
            assertEquals(TvFogSdfStatus.OK, sdf.buildViewportR16f(grid, raw, vp).status)
            assertEquals(TvFogStatus.ERR_INVALID_ARG, union.setPrivacyCircles(raw, doubleArrayOf(0.0), DoubleArray(0), DoubleArray(0)))
            blocked()
            assertEquals(TvFogStatus.OK, union.setPrivacyCircles(raw, DoubleArray(0), DoubleArray(0), DoubleArray(0)))
            assertEquals(TvFogSdfStatus.OK, sdf.buildViewportR16f(grid, raw, vp).status)
            assertEquals(TvFogStatus.ERR_INVALID_ARG, union.buildExactPolygons(raw, lat, lon, intArrayOf(0, 6), 1).status)
            blocked()
            assertEquals(TvFogStatus.OK, union.buildExactPolygons(raw, lat, lon, intArrayOf(0, 6, 12), 2).status)
            assertEquals(TvFogSdfStatus.OK, sdf.buildViewportR16f(grid, raw, vp).status)
            val other = union.create()
            try {
                assertEquals(TvFogStatus.OK, union.setPrivacyCircles(other, doubleArrayOf(a.effectiveLatDeg),
                    doubleArrayOf(a.effectiveLonDeg), doubleArrayOf(500.0)))
                fun revoked() {
                    val retry = sdf.patchUnlockedHexR16f(grid, raw, a.effectiveLatDeg, a.effectiveLonDeg, lat.copyOf(6), lon.copyOf(6))
                    assertTrue(retry.status != TvFogSdfStatus.OK)
                    assertNull(retry.meta)
                    assertEquals(NativeFogSdfDirtyRect(), retry.dirtyRect)
                    assertTrue(retry.dirtySubRectTexels.isEmpty())
                    assertEquals(TvFogSdfStatus.OK, sdf.buildViewportR16f(grid, raw, vp).status)
                }
                assertNull(sdf.patchUnlockedHexR16f(grid, other, a.effectiveLatDeg, a.effectiveLonDeg).meta)
                revoked()
                assertNull(sdf.patchUnlockedHexR16f(grid, other, a.effectiveLatDeg, a.effectiveLonDeg, lat, null).meta)
                revoked()
                assertEquals(TvFogStatus.ERR_INVALID_ARG, union.setPrivacyCircles(other, lat, lon, DoubleArray(0)))
                assertNull(sdf.patchUnlockedHexR16f(grid, other, a.effectiveLatDeg, a.effectiveLonDeg).meta)
                revoked()
            } finally {
                union.destroy(other)
            }
            assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, sdf.buildViewportR16f(grid, raw, vp.copy(gridSizePx = 3)).status)
            assertNull(sdf.patchUnlockedHexR16f(grid, raw, a.effectiveLatDeg, a.effectiveLonDeg).meta)
            val closed = sdf.createSession()
            sdf.destroySession(closed)
            val rejected = sdf.patchUnlockedHexR16f(closed, raw, a.effectiveLatDeg, a.effectiveLonDeg)
            assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, rejected.status)
            assertNull(rejected.meta)
        } finally {
            bridge.volumetricFogSdf.destroySession(grid)
            bridge.fogUnion.destroy(raw)
        }
        fun NativeFogUnionEngine.exact(start: Int, count: Int) = buildExactPolygons(
            lat.copyOfRange(start, start + count * 6), lon.copyOfRange(start, start + count * 6),
            IntArray(count + 1) { 6 * it }, count, includeRings = true,
        ).also { assertEquals(TvFogStatus.OK, it.status) }
        fun reference(start: Int, count: Int, mask: List<NativeFogPrivacyCircle> = emptyList()) = bridge.createFogUnionEngine().use { fresh ->
            assertEquals(TvFogStatus.OK, fresh.setPrivacyCircles(mask))
            fresh.exact(start, count)
            bridge.createVolumetricFogSdfSession().use { it.buildViewportR16f(fresh, vp).r16fTexels }
        }

        bridge.createFogUnionEngine().use { u ->
            bridge.createVolumetricFogSdfSession().use { s ->
                fun stale() {
                    assertNull(s.currentMeta)
                    assertTrue(s.currentGridSnapshot().isEmpty())
                    val patch = s.patchUnlockedHexR16f(u, a.effectiveLatDeg, a.effectiveLonDeg)
                    assertTrue(patch.status == TvFogSdfStatus.NEEDS_FULL_REBUILD || patch.status == TvFogSdfStatus.ERR_INVALID_ARG)
                    assertNull(patch.meta)
                    assertTrue(patch.dirtySubRectTexels.isEmpty())
                }
                fun compare(start: Int, count: Int, mask: List<NativeFogPrivacyCircle> = emptyList()) {
                    val result = s.buildViewportR16f(u, vp)
                    assertEquals(TvFogSdfStatus.OK, result.status)
                    assertEquals(count, result.meta?.sourceRingCount)
                    assertTrue(result.r16fTexels.contentEquals(reference(start, count, mask)))
                    assertTrue(result.r16fTexels.contentEquals(s.currentGridSnapshot()))
                }
                assertEquals(TvFogStatus.OK, u.setCells(cells))
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
                fun restoreExact() {
                    val denied = s.buildViewportR16f(u, vp)
                    assertEquals(TvFogSdfStatus.NEEDS_EXACT_M0, denied.status)
                    assertTrue(denied.r16fTexels.isEmpty() && denied.meta == null)
                    assertEquals(TvFogStatus.OK, u.setExactH3Cells(longArrayOf(bridge.recording.latLngToCell(52.515, 13.36, 10))))
                }
                restoreExact()
                val legacy = s.buildViewportR16f(u, vp).r16fTexels
                val shift = 520.0 * 180.0 / (6378137.0 * kotlin.math.cos(a.effectiveLatDeg * PI / 180.0) * PI)
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(listOf(a.copy(effectiveLonDeg = a.effectiveLonDeg - shift))))
                compare(0, 0)
                assertEquals(TvFogSdfStatus.NO_OP, s.patchUnlockedHexR16f(u, a.effectiveLatDeg, a.effectiveLonDeg, lat.copyOf(6), lon.copyOf(6)).status)
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
                val low = vp.copy(centerLatDeg = a.effectiveLatDeg, centerLonDeg = a.effectiveLonDeg,
                    zoom = 11.0, pitchRad = PI / 3, gridSizePx = 0)
                val auto = s.buildPairedViewportR16f(u, low)
                assertEquals(TvFogUnionLod.RES10, auto.meta?.resolvedLod)
                assertEquals(1, auto.exactM0?.ringCount)
                assertEquals(7, auto.exactM0?.totalCoordPairs)
                u.exact(0, 1)
                for (size in listOf(0, 256, 512)) {
                    for (lod in TvFogUnionLod.entries) {
                        val under = s.buildViewportR16f(u, low.copy(gridSizePx = size, lodOverride = lod))
                        assertEquals(TvFogSdfStatus.NEEDS_EXACT_M0, under.status)
                        assertNull(under.meta)
                        assertTrue(under.r16fTexels.isEmpty())
                        stale()
                    }
                }
                compare(0, 1)
                u.exact(6, 1)
                stale()
                compare(6, 1)
                assertEquals(1, u.buildGeoJson(52.5, 52.53, 13.34, 13.39, 16.0).ringCount)
                assertEquals(TvFogStatus.OK, u.fogUnionBuildAmphitheater(52.5, 52.53, 13.34, 13.39, 16.0).status)
                compare(6, 1)
                assertEquals(TvFogStatus.OK, u.setCells(cells))
                stale()
                restoreExact()
                assertTrue(legacy.contentEquals(s.buildViewportR16f(u, vp).r16fTexels))
                u.exact(0, 2)
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(listOf(a)))
                stale()
                compare(6, 1, listOf(a))
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(listOf(b)))
                compare(0, 1, listOf(b))
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(listOf(b)))
                stale()
                assertEquals(1, u.exact(0, 2).ringCount)
                compare(0, 1, listOf(b))
                val before = s.currentGridSnapshot()
                val meta = s.currentMeta
                val hidden = s.patchUnlockedHexR16f(u, a.effectiveLatDeg, a.effectiveLonDeg, lat.copyOfRange(6, 12), lon.copyOfRange(6, 12))
                assertEquals(TvFogSdfStatus.NO_OP, hidden.status)
                assertTrue(hidden.dirtySubRectTexels.isEmpty() && before.contentEquals(s.currentGridSnapshot()))
                assertEquals(meta, s.currentMeta)
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
                compare(0, 2)
                u.exact(0, 0)
                val empty = s.buildViewportR16f(u, vp)
                val original = empty.r16fTexels.copyOf()
                val hash = empty.hashCode()
                assertEquals(empty, s.currentView())
                val patch = s.patchUnlockedHexR16f(u, a.effectiveLatDeg, a.effectiveLonDeg, lat.copyOf(6), lon.copyOf(6))
                assertEquals(TvFogSdfStatus.OK, patch.status)
                assertEquals(hash, empty.hashCode())
                assertTrue(original.contentEquals(empty.r16fTexels))
                val updated = s.currentGridSnapshot()
                val full = reference(0, 1)
                assertEquals(full.size, updated.size)
                assertTrue(updated.any { it < 0 } && !updated.contentEquals(original))
                assertTrue(full.indices.all { (full[it] < 0) == (updated[it] < 0) })
                empty.r16fTexels.fill(0)
                assertTrue(updated.contentEquals(s.currentGridSnapshot()))
                u.exact(0, 1)
                val limit = List(NativeFogUnionEngine.MAX_PRIVACY_CIRCLES - 1) { away } + a
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(limit))
                compare(0, 0)
                assertEquals(TvFogStatus.ERR_INVALID_ARG, u.setPrivacyCircles(listOf(away) + limit))
                stale()
                assertEquals(TvFogStatus.OK, u.setCells(cells))
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(u, vp).status)
                assertEquals(TvFogStatus.OK, u.setPrivacyCircles(emptyList()))
                restoreExact()
                assertTrue(legacy.contentEquals(s.buildViewportR16f(u, vp).r16fTexels))
                assertEquals(TvFogStatus.ERR_INVALID_ARG, u.buildExactPolygons(lat, lon, intArrayOf(0, 2), 1).status)
                stale()
                assertEquals(TvFogStatus.OK, u.setCells(cells))
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(u, vp).status)
                assertEquals(1, u.buildGeoJson(52.5, 52.53, 13.34, 13.39, 16.0).ringCount)
                u.exact(0, 2)
                compare(0, 2)
                assertEquals(TvFogStatus.ERR_INVALID_ARG, u.setCells(cells.copy(latDeg = doubleArrayOf(Double.NaN))))
                u.exact(0, 2)
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(u, vp).status)
                assertEquals(TvFogStatus.OK, u.setCells(cells))
                restoreExact()
                assertTrue(legacy.contentEquals(s.buildViewportR16f(u, vp).r16fTexels))
                assertEquals(TvFogSdfStatus.ERR_INVALID_ARG, s.buildViewportR16f(u, vp.copy(gridSizePx = 3)).status)
                stale()
                u.close()
                assertNull(s.currentMeta)
            }
        }
    }
}
