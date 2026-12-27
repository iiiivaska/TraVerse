package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeCloudTuning
import com.traverse.adapters.nativebridge.NativeDemReliefV2Options
import com.traverse.adapters.nativebridge.NativeDemReliefV2Result
import com.traverse.adapters.nativebridge.TvFogCloudPreset
import com.traverse.adapters.nativebridge.TvFogDemPalette
import com.traverse.adapters.nativebridge.TvFogStatus
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Cartography35JniJvmTest {
    @Test
    fun tileSizePotValidationEnforcesPowerOfTwoRange16To512() {
        for (valid in listOf(16, 32, 64, 128, 256, 512)) {
            assertTrue(JvmJniNativeBridge.isValidTileSizePot(valid), "$valid should be valid")
        }
        for (invalid in listOf(-16, 0, 1, 8, 15, 48, 100, 300, 448, 704, 1024)) {
            assertFalse(JvmJniNativeBridge.isValidTileSizePot(invalid), "$invalid should be invalid")
        }
    }

    @Test
    fun cloudTileSizeValidationAcceptsPotUpTo1024And64PxMultiples() {
        for (valid in listOf(16, 32, 64, 128, 192, 256, 320, 384, 448, 512, 576, 640, 704, 768, 832, 896, 960, 1024)) {
            assertTrue(JvmJniNativeBridge.isValidCloudTileSize(valid), "$valid should be valid for cloud tile")
        }
        for (invalid in listOf(-16, 0, 1, 8, 15, 17, 48, 100, 127, 255, 300, 513, 1088, 2048)) {
            assertFalse(JvmJniNativeBridge.isValidCloudTileSize(invalid), "$invalid should be invalid for cloud tile")
        }
    }

    @Test
    fun cloudTileV2ContractCoversAll20PresetsAnd14PackedTuningFloats() {
        assertEquals(20, TvFogCloudPreset.entries.size)
        assertEquals(0, TvFogCloudPreset.MACRO_ALABASTER.code)
        assertEquals(12, TvFogCloudPreset.CROWN_ALABASTER.code)
        assertEquals(16, TvFogCloudPreset.GROUND_SHADOW_ALABASTER.code)
        assertEquals(19, TvFogCloudPreset.GROUND_SHADOW_SUNLIGHT.code)
        assertEquals(14, NativeCloudTuning.DEFAULT.toPackedFloatArray().size)
        assertEquals(3, NativeCloudTuning.DEFAULT.parallaxLayers)
    }

    @Test
    fun cloudTileV2JniCoversAll20PresetsAnd704By704And448By448() {
        val libDir = System.getProperty("traverse.jni.lib.dir")
        val libPath = System.getProperty("traverse.jni.lib.path")
        if (libDir == null && libPath == null) return

        val fogPrep = if (libDir != null) {
            JvmJniNativeBridge.load().fogPrep
        } else {
            JvmJniNativeBridge.loadFromAbsolutePath(libPath!!).fogPrep
        }

        // Invalid bounds must return null cleanly without crashing
        assertNull(fogPrep.buildCloudTileRgbaV2(64, 0x54563335, -1, NativeCloudTuning.DEFAULT))
        assertNull(fogPrep.buildCloudTileRgbaV2(64, 0x54563335, 20, NativeCloudTuning.DEFAULT))
        assertNull(fogPrep.buildCloudTileRgbaV2(300, 0x54563335, 0, NativeCloudTuning.DEFAULT))
        assertNull(
            fogPrep.buildCloudTileRgbaV2(
                64,
                0x54563335,
                0,
                NativeCloudTuning.DEFAULT.copy(parallaxLayers = 4),
            ),
        )
        assertNull(
            fogPrep.buildCloudTileRgbaV2(
                64,
                0x54563335,
                0,
                NativeCloudTuning.DEFAULT.copy(clearingThreshold = Float.NaN),
            ),
        )

        // All 20 presets (0..19): MACRO, MICRO, STIPPLE, CROWN, GROUND_SHADOW (SUNLIGHT strict zero)
        for (preset in TvFogCloudPreset.entries) {
            val tile = assertNotNull(
                fogPrep.buildCloudTileRgbaV2(64, 0x54563335, preset.code, NativeCloudTuning.DEFAULT),
                "Expected valid 64x64 tile for preset $preset (${preset.code})",
            )
            assertEquals(64 * 64 * 4, tile.size)
            val isSunlight = (preset.code % 4) == 3
            if (isSunlight) {
                assertTrue(tile.all { it == 0.toByte() }, "SUNLIGHT preset $preset must be strictly zero")
            } else {
                assertTrue(
                    tile.indices.step(4).any { (tile[it + 3].toInt() and 0xFF) > 0 },
                    "Non-SUNLIGHT preset $preset must have visible alpha",
                )
            }
        }

        // Coprime 704x704 (GROUND_SHADOW, MACRO, CROWN) and 448x448 (MICRO)
        for (preset in listOf(
            TvFogCloudPreset.GROUND_SHADOW_ALABASTER,
            TvFogCloudPreset.GROUND_SHADOW_ALPINE,
            TvFogCloudPreset.GROUND_SHADOW_OBSIDIAN,
            TvFogCloudPreset.MACRO_ALABASTER,
            TvFogCloudPreset.CROWN_ALABASTER,
            TvFogCloudPreset.CROWN_OBSIDIAN,
        )) {
            val tile704 = assertNotNull(
                fogPrep.buildCloudTileRgbaV2(704, 0x54563335, preset.code, NativeCloudTuning.DEFAULT),
                "Expected 704x704 tile for $preset",
            )
            assertEquals(704 * 704 * 4, tile704.size)
            assertTrue(tile704.indices.step(4).any { (tile704[it + 3].toInt() and 0xFF) > 0 })
        }

        val micro448 = assertNotNull(
            fogPrep.buildCloudTileRgbaV2(
                448,
                0x54563336,
                TvFogCloudPreset.MICRO_ALPINE.code,
                NativeCloudTuning.DEFAULT,
            ),
        )
        assertEquals(448 * 448 * 4, micro448.size)
        assertTrue(micro448.indices.step(4).any { (micro448[it + 3].toInt() and 0xFF) > 0 })

        val sunGround704 = assertNotNull(
            fogPrep.buildCloudTileRgbaV2(
                704,
                0x54563335,
                TvFogCloudPreset.GROUND_SHADOW_SUNLIGHT.code,
                NativeCloudTuning.DEFAULT,
            ),
        )
        assertTrue(sunGround704.all { it == 0.toByte() }, "GROUND_SHADOW_SUNLIGHT 704x704 must be strictly zero")
    }

    @Test
    fun decodeDemReliefV2PayloadParsesExactLengthsAndRejectsTruncated() {
        val rgba = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val contours = """{"type":"FeatureCollection","features":[]}"""
        val terraces = """{"type":"FeatureCollection","features":[{"type":"Feature"}]}"""

        val out = ByteArrayOutputStream()
        fun writeU32Le(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        val contoursBytes = contours.encodeToByteArray()
        val terracesBytes = terraces.encodeToByteArray()
        writeU32Le(rgba.size)
        out.write(rgba)
        writeU32Le(contoursBytes.size)
        out.write(contoursBytes)
        writeU32Le(terracesBytes.size)
        out.write(terracesBytes)

        val payload = out.toByteArray()
        val decoded = assertNotNull(JvmJniNativeBridge.decodeDemReliefV2Payload(payload))
        assertContentEquals(rgba, decoded.rgba)
        assertEquals(contours, decoded.contoursGeoJson)
        assertEquals(terraces, decoded.terracesGeoJson)

        // Truncated or trailing garbage must return null
        assertNull(JvmJniNativeBridge.decodeDemReliefV2Payload(payload.copyOf(payload.size - 1)))
        assertNull(JvmJniNativeBridge.decodeDemReliefV2Payload(payload + byteArrayOf(0)))
        assertNull(JvmJniNativeBridge.decodeDemReliefV2Payload(ByteArray(4)))
    }

    @Test
    fun demReliefContractsRedactGeographicCoordinatesInToString() {
        val opts = NativeDemReliefV2Options(
            minLat = 55.7123,
            maxLat = 55.8123,
            minLon = 37.5123,
            maxLon = 37.6123,
            palette = TvFogDemPalette.OBSIDIAN,
        )
        assertFalse(opts.toString().contains("55.7123"))
        assertFalse(opts.toString().contains("37.5123"))

        val res = NativeDemReliefV2Result(
            status = TvFogStatus.OK,
            width = 64,
            height = 64,
            minLat = 55.7123,
            maxLat = 55.8123,
            minLon = 37.5123,
            maxLon = 37.6123,
        )
        assertFalse(res.toString().contains("55.7123"))
        assertFalse(res.toString().contains("37.5123"))
    }
}
