package com.traverse.adapters.jvm

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeDemReliefV2Options
import com.traverse.adapters.nativebridge.NativeDemReliefV2Result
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
