package com.traverse.adapters.jvm

import com.traverse.adapters.location.AndroidFgsStartEligibility
import com.traverse.adapters.location.AndroidLocationFgsContract
import com.traverse.adapters.location.AndroidLocationPermissionSnapshot
import com.traverse.adapters.location.LocationAccuracyState
import com.traverse.adapters.location.LocationAuthorizationState
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.NativeGpsFix
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.adapters.nativebridge.TvRecStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmPlatformAdaptersTest {
    @Test
    fun mapsAndroidFgsPermissionsAndBlocksBackgroundStartOnAndroid14() {
        val bgBlocked = AndroidLocationPermissionSnapshot(
            hasFineLocation = true,
            hasCoarseLocation = true,
            hasBackgroundLocation = true,
            isAppInForeground = false,
        )
        assertEquals(LocationAuthorizationState.AUTHORIZED_ALWAYS, AndroidLocationFgsContract.mapAuthorization(bgBlocked))
        assertEquals(LocationAccuracyState.FULL, AndroidLocationFgsContract.mapAccuracy(bgBlocked))
        assertEquals(
            AndroidFgsStartEligibility.BACKGROUND_START_BLOCKED_ANDROID14,
            AndroidLocationFgsContract.checkFgsStartEligibility(bgBlocked),
        )

        val coarseFg = AndroidLocationPermissionSnapshot(
            hasFineLocation = false,
            hasCoarseLocation = true,
            hasBackgroundLocation = false,
            isAppInForeground = true,
        )
        assertEquals(LocationAuthorizationState.AUTHORIZED_WHEN_IN_USE, AndroidLocationFgsContract.mapAuthorization(coarseFg))
        assertEquals(LocationAccuracyState.REDUCED, AndroidLocationFgsContract.mapAccuracy(coarseFg))
        assertEquals(AndroidFgsStartEligibility.ELIGIBLE, AndroidLocationFgsContract.checkFgsStartEligibility(coarseFg))

        val denied = AndroidLocationPermissionSnapshot(false, false, false, true)
        assertEquals(LocationAuthorizationState.DENIED, AndroidLocationFgsContract.mapAuthorization(denied))
        assertEquals(AndroidFgsStartEligibility.MISSING_FINE_LOCATION, AndroidLocationFgsContract.checkFgsStartEligibility(denied))
    }

    @Test
    fun resolvesUnifiedVsStandaloneNativeLibraryNames() {
        assertEquals(
            NativeLoaderConfig.UNIFIED_LIBRARY_NAME,
            NativeLoaderConfig.libraryNameFor(true, NativeLoaderConfig.RECORDING_STANDALONE_NAME),
        )
        assertEquals(
            NativeLoaderConfig.RECORDING_STANDALONE_NAME,
            NativeLoaderConfig.libraryNameFor(false, NativeLoaderConfig.RECORDING_STANDALONE_NAME),
        )
    }

    @Test
    fun exercisesLiveJniBridgeViaDefaultLoaderAndPreservesFogMercatorAnchors() {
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

        assertEquals(1, bridge.recording.abiVersion())
        assertEquals(4, bridge.recording.h3PinMajor())
        assertEquals(1, bridge.routing.abiVersion())
        assertEquals(1, bridge.fogPrep.abiVersion())
        assertEquals(4, bridge.fogPrep.h3PinMajor())

        val cell = bridge.recording.latLngToCell(55.7539, 37.6208, 10)
        val center = bridge.recording.cellToLatLng(cell)
        assertTrue(kotlin.math.abs(center.latDeg - 55.7539) < 0.0007)
        assertTrue(bridge.recording.cellToParent(cell, 6) != cell)
        assertEquals(listOf(cell), bridge.recording.trackToCells(listOf(NativeGpsFix(1000, 55.7539, 37.6208)), 10).toList())

        val descent = listOf(NativeGpsFix(1000, 55.7539, 37.620), NativeGpsFix(9500, 55.7539, 37.623))
        assertTrue(bridge.recording.trackToCells(descent, 10).isEmpty())
        val confirmed = bridge.recording.confirmedDescentToCells(descent + NativeGpsFix(10000, 55.7539, 38.0), 10)
        assertTrue(confirmed.size >= 2)
        assertTrue(bridge.recording.latLngToCell(55.7539, 38.0, 10) !in confirmed)

        val tempWal = File.createTempFile("tv_live_jni_", ".wal")
        tempWal.delete()
        try {
            val handle = bridge.recording.openWal(tempWal.absolutePath)
            assertTrue(handle > 0L)
            assertEquals(
                TvRecStatus.OK,
                bridge.recording.appendFix(handle, NativeGpsFix(1_000L, 52.5145, 13.3501, 35f, 5f, 6f)),
            )
            assertEquals(TvRecStatus.OK, bridge.recording.closeWal(handle))
            assertEquals(TvRecStatus.ERR_INVALID_ARG, bridge.recording.closeWal(handle))

            val recovery = bridge.recording.recoverWal(tempWal.absolutePath, 30_000L)
            assertEquals(TvRecStatus.OK, recovery.status)
            assertEquals(1, recovery.fixes.size)
        } finally {
            tempWal.delete()
        }

        val fog = bridge.fogPrep.create()
        assertTrue(fog > 0L)
        try {
            assertEquals(
                TvFogStatus.OK,
                bridge.fogPrep.setExploredCells(
                    fog,
                    listOf(NativeFogCellInput(0x8a1f1d48a25ffffL, 0x871f1d48affffffL, 52.5145, 13.3501, 65f)),
                ),
            )
            val syncGeom = bridge.fogPrep.prepareSync(
                fog,
                NativeFogViewport(52.50, 52.53, 13.33, 13.38, 12.0, 45f, 0.15f, 1L),
            )
            assertEquals(TvFogStatus.OK, syncGeom.status)
            assertEquals(1, syncGeom.culledCellCount)
            assertTrue(syncGeom.anchorMercatorX in 0.5..0.6, "Expected Berlin Mercator X, got ${syncGeom.anchorMercatorX}")
            assertTrue(syncGeom.anchorMercatorY in 0.3..0.4, "Expected Berlin Mercator Y, got ${syncGeom.anchorMercatorY}")
            assertEquals(12.0, syncGeom.zoom, 1e-6)

            assertEquals(
                TvFogStatus.OK,
                bridge.fogPrep.submitViewport(
                    fog,
                    NativeFogViewport(52.50, 52.53, 13.33, 13.38, 13.5, 30f, 0.15f, 2L),
                ),
            )
            val asyncGeom = bridge.fogPrep.waitLatest(fog, minGenerationId = 2L, timeoutMs = 2_000)
            assertEquals(TvFogStatus.OK, asyncGeom.status)
            assertEquals(2L, asyncGeom.generationId)
            assertTrue(asyncGeom.anchorMercatorX in 0.5..0.6, "Expected async Mercator X, got ${asyncGeom.anchorMercatorX}")
            assertTrue(asyncGeom.anchorMercatorY in 0.3..0.4, "Expected async Mercator Y, got ${asyncGeom.anchorMercatorY}")
            assertEquals(13.5, asyncGeom.zoom, 1e-6)
        } finally {
            bridge.fogPrep.destroy(fog)
            bridge.fogPrep.destroy(fog)
        }
    }
}
