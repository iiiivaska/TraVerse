package com.traverse.app.ui

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeDemReliefV2Options
import com.traverse.adapters.nativebridge.TvFogCloudPreset
import com.traverse.adapters.nativebridge.TvFogDemPalette
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.offlineStyle
import com.traverse.designsystem.generated.TvTheme
import java.io.File
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class Cartography35AndroidTest {
    private val overview = File("/tmp/world-overview-z0-z6.pmtiles")
    private val regional = File("/tmp/basemap.pmtiles")
    private val bbox = RegionPackCatalogBBox(55.55, 55.95, 37.30, 37.90)

    @Test
    fun premultiplyStraightRgbaRoundsAccuratelyForAllAlphaCases() {
        val straight = byteArrayOf(
            200.toByte(), 100.toByte(), 50.toByte(), 0.toByte(),
            200.toByte(), 100.toByte(), 50.toByte(), 128.toByte(),
            200.toByte(), 100.toByte(), 50.toByte(), 255.toByte(),
            255.toByte(), 127.toByte(), 1.toByte(), 64.toByte(),
        )
        val premul = Cartography35Assets.premultiplyStraightRgba(straight)
        assertEquals(straight.size, premul.size)

        // a = 0 -> (0, 0, 0, 0)
        assertEquals(0, premul[0].toInt() and 0xFF)
        assertEquals(0, premul[1].toInt() and 0xFF)
        assertEquals(0, premul[2].toInt() and 0xFF)
        assertEquals(0, premul[3].toInt() and 0xFF)

        // a = 128 -> ((c * 128 + 127) / 255)
        assertEquals((200 * 128 + 127) / 255, premul[4].toInt() and 0xFF)
        assertEquals((100 * 128 + 127) / 255, premul[5].toInt() and 0xFF)
        assertEquals((50 * 128 + 127) / 255, premul[6].toInt() and 0xFF)
        assertEquals(128, premul[7].toInt() and 0xFF)

        // a = 255 -> exact identity
        assertEquals(200, premul[8].toInt() and 0xFF)
        assertEquals(100, premul[9].toInt() and 0xFF)
        assertEquals(50, premul[10].toInt() and 0xFF)
        assertEquals(255, premul[11].toInt() and 0xFF)

        // a = 64
        assertEquals((255 * 64 + 127) / 255, premul[12].toInt() and 0xFF)
        assertEquals((127 * 64 + 127) / 255, premul[13].toInt() and 0xFF)
        assertEquals((1 * 64 + 127) / 255, premul[14].toInt() and 0xFF)
        assertEquals(64, premul[15].toInt() and 0xFF)
    }

    @Test
    fun horizonMistAlphaScalesLinearlyFrom25To50DegAndZeroesInSunlightHud() {
        assertEquals(0f, Cartography35Assets.computeHorizonMistAlpha(0f, isSunlightHud = false), 0.0001f)
        assertEquals(0f, Cartography35Assets.computeHorizonMistAlpha(25f, isSunlightHud = false), 0.0001f)
        assertEquals(0.5f, Cartography35Assets.computeHorizonMistAlpha(37.5f, isSunlightHud = false), 0.0001f)
        assertEquals(1.0f, Cartography35Assets.computeHorizonMistAlpha(50f, isSunlightHud = false), 0.0001f)
        assertEquals(1.0f, Cartography35Assets.computeHorizonMistAlpha(55f, isSunlightHud = false), 0.0001f)
        assertEquals(0f, Cartography35Assets.computeHorizonMistAlpha(50f, isSunlightHud = true), 0.0001f)
        assertEquals(0f, Cartography35Assets.computeHorizonMistAlpha(Float.NaN, isSunlightHud = false), 0.0001f)
    }

    @Test
    fun offlineStyleCartography35Emits3LayerCloudFogDem3dTerraces315LightAndTactileBasemap() {
        for (theme in listOf(TvTheme.Alabaster, TvTheme.Alpine, TvTheme.Obsidian)) {
            val styleJson = offlineStyle(
                overviewTiles = overview,
                regionalTiles = regional,
                regionalPackBBox = bbox,
                theme = theme,
                relief = true,
            )
            val root = Json.parseToJsonElement(styleJson).jsonObject
            val light = root["light"]!!.jsonObject
            assertEquals("map", light["anchor"]!!.jsonPrimitive.content)
            assertEquals(listOf(1.35, 315.0, 38.0), light["position"]!!.jsonArray.map { it.jsonPrimitive.doubleOrNull!! })
            assertEquals(theme.mapFog.lightSunHex, light["color"]!!.jsonPrimitive.content)
            assertEquals(0.54, light["intensity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)

            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val byId = layers.associateBy { it["id"]!!.jsonPrimitive.content }
            val ids = layers.map { it["id"]!!.jsonPrimitive.content }

            // 3 FillLayers sharing SOURCE_FOG_MASK_ID (0 duplicate triangulation)
            val maskBase = assertNotNull(byId[SparseFogUnionBuilder.LAYER_FOG_MASK_ID])
            val cloudMacro = assertNotNull(byId[Cartography35Assets.LAYER_FOG_CLOUD_MACRO_ID])
            val cloudMicro = assertNotNull(byId[Cartography35Assets.LAYER_FOG_CLOUD_MICRO_ID])
            assertEquals(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID, maskBase["source"]!!.jsonPrimitive.content)
            assertEquals(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID, cloudMacro["source"]!!.jsonPrimitive.content)
            assertEquals(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID, cloudMicro["source"]!!.jsonPrimitive.content)
            assertEquals(Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512, cloudMacro["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
            assertEquals(0.92, cloudMacro["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(Cartography35Assets.IMAGE_FOG_CLOUD_MICRO_256, cloudMicro["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
            assertEquals(listOf(64.0, 48.0), cloudMicro["paint"]!!.jsonObject["fill-translate"]!!.jsonArray.map { it.jsonPrimitive.doubleOrNull!! })
            assertTrue(cloudMicro["paint"]!!.jsonObject["fill-opacity"]!!.toString().contains("0.78"))

            // Outward fog-frontier-mist-outer (positive line-offset strictly into unexplored fog)
            val mistOuter = assertNotNull(byId[Cartography35Assets.LAYER_FOG_FRONTIER_MIST_OUTER_ID])
            val mistPaint = mistOuter["paint"]!!.jsonObject
            assertEquals(theme.mapFog.fogCloudRimHex, mistPaint["line-color"]!!.jsonPrimitive.content)
            assertTrue(mistPaint["line-offset"]!!.toString().contains("3.0") && mistPaint["line-offset"]!!.toString().contains("6.0"))
            assertTrue(mistPaint["line-blur"]!!.toString().contains("6.0") && mistPaint["line-blur"]!!.toString().contains("12.0"))

            // Thin jewel-cut H3 frontier (0.70 -> 1.40dp, miter 2.05, butt)
            val frontier = assertNotNull(byId[SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID])
            assertEquals("miter", frontier["layout"]!!.jsonObject["line-join"]!!.jsonPrimitive.content)
            assertEquals("butt", frontier["layout"]!!.jsonObject["line-cap"]!!.jsonPrimitive.content)
            assertEquals(2.05, frontier["layout"]!!.jsonObject["line-miter-limit"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            val fw = frontier["paint"]!!.jsonObject["line-width"]!!.toString()
            assertTrue(fw.contains("0.7000") && fw.contains("1.4000"), "Expected thin 0.70..1.40 width, got $fw")

            // DEM 3D Maquette Relief layers strictly between landcover-wood/park-stipple and water
            val terraces = assertNotNull(byId[Cartography35Assets.LAYER_DEM_TERRACES_ID])
            assertEquals("fill-extrusion", terraces["type"]!!.jsonPrimitive.content)
            assertEquals("visible", terraces["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
            assertEquals(10.5, terraces["minzoom"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(15.6, terraces["maxzoom"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(true, terraces["paint"]!!.jsonObject["fill-extrusion-vertical-gradient"]!!.jsonPrimitive.booleanOrNull)
            assertEquals(theme.mapFog.reliefTerraceHex, terraces["paint"]!!.jsonObject["fill-extrusion-color"]!!.jsonPrimitive.content)
            assertTrue(ids.indexOf("park-stipple") < ids.indexOf(Cartography35Assets.LAYER_DEM_TERRACES_ID))
            assertTrue(ids.indexOf(Cartography35Assets.LAYER_DEM_CONTOURS_LABEL_ID) < ids.indexOf("waterways"))

            // 3-layer sunken shoreline water + sculpted 3-tier buildings + bridge drop-shadow + botanical stipple
            assertTrue(byId["water-shallow-rim"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!! > 0.4)
            assertTrue(byId["water-inner-glow"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!! > 0.2)
            assertTrue(byId["building-shadow"]!!["paint"]!!.jsonObject["fill-opacity"]!!.toString().contains("interpolate"))
            assertTrue(byId["bridge-drop-shadow"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!! > 0.1)
            assertEquals(Cartography35Assets.IMAGE_BOTANICAL_STIPPLE_64, byId["park-stipple"]!!["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
            assertTrue(byId["park-stipple"]!!["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!! > 0.5)
        }
    }

    @Test
    fun sunlightHudSuppressesAllCloudsReliefShadowsRimsAndUsesHighContrastFrontier() {
        val styleJson = offlineStyle(
            overviewTiles = overview,
            regionalTiles = regional,
            regionalPackBBox = bbox,
            theme = TvTheme.SunlightHud,
            relief = true,
        )
        val root = Json.parseToJsonElement(styleJson).jsonObject
        assertEquals(0.0, root["light"]!!.jsonObject["intensity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)

        val byId = root["layers"]!!.jsonArray.map { it.jsonObject }.associateBy { it["id"]!!.jsonPrimitive.content }

        // Strictly zeroed decorative layers in Sunlight HUD
        assertEquals(0.0, byId[Cartography35Assets.LAYER_FOG_CLOUD_MACRO_ID]!!["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId[Cartography35Assets.LAYER_FOG_CLOUD_MICRO_ID]!!["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId[Cartography35Assets.LAYER_FOG_FRONTIER_MIST_OUTER_ID]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId[SparseFogUnionBuilder.LAYER_FOG_FRONTIER_HALO_ID]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId[SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["building-shadow"]!!["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["water-shallow-rim"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["water-inner-glow"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["bridge-drop-shadow"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["forest-outline"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(0.0, byId["park-stipple"]!!["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals("none", byId[Cartography35Assets.LAYER_DEM_TERRACES_ID]!!["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
        assertEquals("none", byId[Cartography35Assets.LAYER_DEM_CONTOURS_LINE_ID]!!["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
        assertEquals("none", byId[Cartography35Assets.LAYER_DEM_CONTOURS_LABEL_ID]!!["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)

        // Crisp high-contrast Sunlight HUD frontier (1.35 -> 1.75dp @ 1.00 opacity)
        val frontierPaint = byId[SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID]!!["paint"]!!.jsonObject
        assertEquals(1.0, frontierPaint["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
        val fw = frontierPaint["line-width"]!!.toString()
        assertTrue(fw.contains("1.3500") && fw.contains("1.7500"), "Expected Sunlight HUD 1.35..1.75 width, got $fw")
    }

    @Test
    fun jniCartography35BridgeGeneratesPeriodicCloudsStippleAndDemReliefV2() {
        val libPath = System.getProperty("traverse.jni.lib.path")
        assertNotNull(libPath, "traverse.jni.lib.path must be set by Gradle test task")
        val bridge = JvmJniNativeBridge.loadFromAbsolutePath(libPath).fogPrep

        val macro = assertNotNull(
            bridge.buildCloudTileRgba(64, Cartography35Assets.CLOUD_MACRO_SEED, TvFogCloudPreset.MACRO_ALABASTER.code),
        )
        assertEquals(64 * 64 * 4, macro.size)
        assertTrue(macro.indices.step(4).any { (macro[it + 3].toInt() and 0xFF) > 0 })

        val sunMacro = assertNotNull(
            bridge.buildCloudTileRgba(32, Cartography35Assets.CLOUD_MACRO_SEED, TvFogCloudPreset.MACRO_SUNLIGHT.code),
        )
        assertTrue(sunMacro.all { it == 0.toByte() }, "Sunlight cloud tile must be strictly transparent zero")

        val stipple = assertNotNull(
            bridge.buildStippleTileRgba(64, Cartography35Assets.BOTANICAL_STIPPLE_SEED, 1),
        )
        assertEquals(64 * 64 * 4, stipple.size)
        assertTrue(stipple.indices.step(4).any { (stipple[it + 3].toInt() and 0xFF) > 0 })

        // Build DEM v2 on synthetic hill
        val nSide = 16
        val latLons = DoubleArray(nSide * nSide * 2)
        val elevs = ShortArray(nSide * nSide)
        var k = 0
        for (iy in 0 until nSide) {
            for (ix in 0 until nSide) {
                val lat = 55.70 + (iy.toDouble() / (nSide - 1)) * 0.04
                val lon = 37.55 + (ix.toDouble() / (nSide - 1)) * 0.06
                val dx = (ix - 7.5) / 7.5
                val dy = (iy - 7.5) / 7.5
                val z = 120.0 + 115.0 * exp(-(dx * dx + dy * dy) * 2.1)
                latLons[k * 2] = lat
                latLons[k * 2 + 1] = lon
                elevs[k] = z.roundToInt().toShort()
                k++
            }
        }
        val dem = assertNotNull(
            bridge.buildDemReliefV2(
                sampleLatLons = latLons,
                sampleElevationsMeters = elevs,
                options = NativeDemReliefV2Options(
                    minLat = 55.70,
                    maxLat = 55.74,
                    minLon = 37.55,
                    maxLon = 37.61,
                    maxDimensionPx = 128,
                    palette = TvFogDemPalette.ALPINE,
                ),
            ),
        )
        assertEquals(TvFogStatus.OK, dem.status)
        assertTrue(dem.width > 0 && dem.height > 0)
        assertEquals(dem.width * dem.height * 4, dem.rgbaPixels.size)
        assertTrue(dem.terraceBandCount >= 3, "Expected >= 3 terrace bands on synthetic hill")
        assertTrue(dem.terracesGeoJson.contains("\"MultiPolygon\""))
        assertTrue(dem.contoursGeoJson.contains("\"LineString\""))
        // ADR-006 redaction: toString must never leak geographic bounds
        assertFalse(dem.toString().contains("55.70"))
        assertFalse(dem.toString().contains("37.55"))
    }
}
