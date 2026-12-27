package com.traverse.app.ui

import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.adapters.nativebridge.NativeCloudTuning
import com.traverse.adapters.nativebridge.NativeDemReliefV2Options
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogCorridorPoint
import com.traverse.adapters.nativebridge.NativeFogGeometry
import com.traverse.adapters.nativebridge.NativeFogPrepBridge
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.TvFogCloudPreset
import com.traverse.adapters.nativebridge.TvFogDemPalette
import com.traverse.adapters.nativebridge.TvFogStatus
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.ui.components.Cartography35Assets
import com.traverse.app.ui.components.LiveMapHost
import com.traverse.app.ui.components.SparseFogUnionBuilder
import com.traverse.app.ui.components.offlineStyle
import com.traverse.designsystem.generated.TvTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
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
    fun offlineStyleCartography35EmitsTomographic3DCloudsCanonicalZOrderAndDualPassXrayRoute() {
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

            // Canonical 3D Z-order: ALL surface roads, cycleways, bridges, shadows, manual hexes, Pass-1 routes & facets strictly BELOW buildings-3d
            val b3dIdx = ids.indexOf("buildings-3d")
            assertTrue(b3dIdx > 0)
            for (groundId in listOf(
                "buildings-2d",
                "tunnel-casing",
                "tunnel-fill",
                "rail-base",
                "rail-dashes",
                "path-line",
                "road-service",
                "roads-casing",
                "roads",
                "road-secondary-casing",
                "road-secondary",
                "road-primary-casing",
                "road-primary",
                "road-motorway-casing",
                "road-motorway",
                "cycleway-casing",
                "cycleways",
                "bridge-drop-shadow",
                "bridge-casing",
                "bridge-fill",
                "building-shadow",
                "manual-hex-fill",
                "manual-hex-stroke",
                LiveMapHost.LAYER_PLANNED_ROUTE_CASING_ID,
                LiveMapHost.LAYER_PLANNED_ROUTE_ID,
                LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_ID,
                LiveMapHost.LAYER_LIVE_SESSION_TRACK_ID,
                SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID,
            )) {
                val idx = ids.indexOf(groundId)
                assertTrue(idx in 0 until b3dIdx, "Ground layer '$groundId' (idx=$idx) must sit strictly BELOW buildings-3d ($b3dIdx)")
            }

            // Pass-2 translucent X-ray route & active track strictly ABOVE buildings-3d, 3D clouds & place-city, and BELOW pins/scrub
            val placeCityIdx = ids.indexOf("place-city")
            val hudTopIdx = ids.indexOf(LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID)
            val routeXrayIdx = ids.indexOf(LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID)
            val liveHudTopIdx = ids.indexOf(LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_HUD_TOP_ID)
            val liveXrayIdx = ids.indexOf(LiveMapHost.LAYER_LIVE_SESSION_TRACK_XRAY_ID)
            val scrubIdx = ids.indexOf("elevation-scrub-marker")
            val manualPinsIdx = ids.indexOf("manual-hex-pins")
            val exactPinsIdx = ids.indexOf("exact-waypoint-pins")
            assertTrue(placeCityIdx > b3dIdx)
            assertTrue(hudTopIdx > placeCityIdx && routeXrayIdx > hudTopIdx)
            assertTrue(liveHudTopIdx > routeXrayIdx && liveXrayIdx > liveHudTopIdx)
            assertTrue(scrubIdx > liveXrayIdx && manualPinsIdx > scrubIdx && exactPinsIdx > manualPinsIdx)

            // Dual-pass X-ray opacities & shared sources (0 geometry duplication, HUD top casing hidden outside SunlightHud)
            val expectedXrayOpacity = if (theme == TvTheme.Obsidian) 0.42 else 0.38
            val hudTopLayer = byId[LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID]!!
            assertEquals("route", hudTopLayer["source"]!!.jsonPrimitive.content)
            assertEquals("none", hudTopLayer["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
            assertEquals(0.0, hudTopLayer["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)

            val routeXrayLayer = byId[LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID]!!
            assertEquals("route", routeXrayLayer["source"]!!.jsonPrimitive.content)
            assertNull(routeXrayLayer["paint"]!!.jsonObject["line-dasharray"])
            assertEquals(expectedXrayOpacity, routeXrayLayer["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)

            val liveXrayLayer = byId[LiveMapHost.LAYER_LIVE_SESSION_TRACK_XRAY_ID]!!
            assertEquals(LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID, liveXrayLayer["source"]!!.jsonPrimitive.content)
            assertEquals(expectedXrayOpacity, liveXrayLayer["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)

            // 4 Tomographic 3D cloud layers sharing SOURCE_FOG_MASK_ID (0 duplicate Earcut triangulation)
            val maskBase = assertNotNull(byId[SparseFogUnionBuilder.LAYER_FOG_MASK_ID])
            val cloudMacro = assertNotNull(byId[Cartography35Assets.LAYER_FOG_CLOUD_MACRO_ID])
            val cloudCrown = assertNotNull(byId[Cartography35Assets.LAYER_FOG_CLOUD_CROWN_ID])
            val cloudMicro = assertNotNull(byId[Cartography35Assets.LAYER_FOG_CLOUD_MICRO_ID])
            assertEquals("fill", maskBase["type"]!!.jsonPrimitive.content)
            assertEquals(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID, maskBase["source"]!!.jsonPrimitive.content)
            assertEquals(Cartography35Assets.IMAGE_FOG_GROUND_SHADOW_704, maskBase["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
            assertEquals(1.0, maskBase["paint"]!!.jsonObject["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
            assertNull(maskBase["paint"]!!.jsonObject["fill-translate"])

            fun assert3DCloudDeck(
                layerObj: kotlinx.serialization.json.JsonObject,
                expectedPattern: String,
                expectedZ13M: Double,
            ) {
                assertEquals("fill-extrusion", layerObj["type"]!!.jsonPrimitive.content)
                assertEquals(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID, layerObj["source"]!!.jsonPrimitive.content)
                val paint = layerObj["paint"]!!.jsonObject
                assertEquals(expectedPattern, paint["fill-extrusion-pattern"]!!.jsonPrimitive.content)
                assertEquals(false, paint["fill-extrusion-vertical-gradient"]!!.jsonPrimitive.booleanOrNull)
                assertNull(paint["fill-translate"])
                assertNull(paint["fill-extrusion-translate"])

                val heightArr = paint["fill-extrusion-height"]!!.jsonArray
                val baseArr = paint["fill-extrusion-base"]!!.jsonArray
                assertEquals("interpolate", heightArr[0].jsonPrimitive.content)
                assertEquals("exponential", heightArr[1].jsonArray[0].jsonPrimitive.content)
                assertEquals(1.75, heightArr[1].jsonArray[1].jsonPrimitive.doubleOrNull!!, 0.0001)
                assertEquals(heightArr.size, baseArr.size)
                for (stopIdx in 3 until heightArr.size step 2) {
                    val zoom = heightArr[stopIdx].jsonPrimitive.doubleOrNull!!
                    val h = heightArr[stopIdx + 1].jsonPrimitive.doubleOrNull!!
                    val b = baseArr[stopIdx + 1].jsonPrimitive.doubleOrNull!!
                    assertEquals(h * 0.996, b, 0.001, "base must equal 0.996 * height at z=$zoom")
                    if (zoom == 13.0) {
                        assertEquals(expectedZ13M, h, 0.001, "z13 altitude mismatch")
                    }
                }
            }

            val baseH = theme.mapFog.cloudDeckBaseHeightM.toDouble()
            val thickH = theme.mapFog.cloudDeckThicknessM.toDouble()
            assert3DCloudDeck(cloudMacro, Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512, baseH)
            assertEquals(
                theme.mapFog.fogCloudMacroAlpha.toDouble(),
                cloudMacro["paint"]!!.jsonObject["fill-extrusion-opacity"]!!.jsonPrimitive.doubleOrNull!!,
                0.001,
            )
            assert3DCloudDeck(cloudCrown, Cartography35Assets.IMAGE_FOG_CLOUD_CROWN_704, baseH + 0.52 * thickH)
            assertEquals(
                theme.mapFog.cloudCrownOpacity.toDouble(),
                cloudCrown["paint"]!!.jsonObject["fill-extrusion-opacity"]!!.jsonPrimitive.doubleOrNull!!,
                0.001,
            )
            assert3DCloudDeck(cloudMicro, Cartography35Assets.IMAGE_FOG_CLOUD_MICRO_256, baseH + thickH)
            val microOpacityArr = cloudMicro["paint"]!!.jsonObject["fill-extrusion-opacity"]!!.jsonArray
            assertEquals("interpolate", microOpacityArr[0].jsonPrimitive.content)
            assertEquals(8.5, microOpacityArr[3].jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(0.0, microOpacityArr[4].jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(10.0, microOpacityArr[5].jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(
                theme.mapFog.fogCloudWispAlpha.toDouble(),
                microOpacityArr[6].jsonPrimitive.doubleOrNull!!,
                0.001,
            )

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
    fun sunlightHudSuppressesAllClouds3DHeightReliefShadowsAndEnablesOpaqueTopCasedRoute() {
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

        // Plane 0 uses flat fill-color in Sunlight HUD (no ground shadow pattern)
        val maskPaint = byId[SparseFogUnionBuilder.LAYER_FOG_MASK_ID]!!["paint"]!!.jsonObject
        assertNull(maskPaint["fill-pattern"])
        assertEquals(TvTheme.SunlightHud.mapFog.fogHexRgb, maskPaint["fill-color"]!!.jsonPrimitive.content)
        assertEquals(TvTheme.SunlightHud.mapFog.fogAlpha.toDouble(), maskPaint["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.002)

        // Strictly zeroed 3D cloud decks (0% opacity, 0m height, 0m base) in Sunlight HUD
        assertEquals(0.0f, TvTheme.SunlightHud.mapFog.fogCloudMacroAlpha, 0.0001f)
        assertEquals(0.0f, TvTheme.SunlightHud.mapFog.fogCloudWispAlpha, 0.0001f)
        for (cloudId in listOf(
            Cartography35Assets.LAYER_FOG_CLOUD_MACRO_ID,
            Cartography35Assets.LAYER_FOG_CLOUD_CROWN_ID,
            Cartography35Assets.LAYER_FOG_CLOUD_MICRO_ID,
        )) {
            val paint = byId[cloudId]!!["paint"]!!.jsonObject
            assertEquals(0.0, paint["fill-extrusion-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
            assertEquals(0.0, paint["fill-extrusion-height"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
            assertEquals(0.0, paint["fill-extrusion-base"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        }

        // Sunlight HUD Pass-2 route is 100% opaque with visible top white casing (>= 12:1 contrast)
        val hudTopCasing = byId[LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID]!!
        assertEquals("visible", hudTopCasing["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
        assertEquals(1.0, hudTopCasing["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals(TvTheme.SunlightHud.mapFog.routeCasingHex, hudTopCasing["paint"]!!.jsonObject["line-color"]!!.jsonPrimitive.content)
        assertEquals(1.0, byId[LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)
        assertEquals("visible", byId[LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_HUD_TOP_ID]!!["layout"]!!.jsonObject["visibility"]!!.jsonPrimitive.content)
        assertEquals(1.0, byId[LiveMapHost.LAYER_LIVE_SESSION_TRACK_XRAY_ID]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.0001)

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
    fun nativeCloudTuningSsotWiresAllDeveloperTokensAndZeroesSunlight() {
        val dayTuning = Cartography35Assets.resolveCloudTuning(TvTheme.Alabaster)
        val m = TvTheme.Alabaster.mapFog
        assertEquals(m.cloudParallaxLayers, dayTuning.parallaxLayers)
        assertEquals(m.cloudClearingThreshold, dayTuning.clearingThreshold, 0.0001f)
        assertEquals(m.cloudClearingSoftness, dayTuning.clearingSoftness, 0.0001f)
        assertEquals(m.cloudCoverageBias, dayTuning.coverageBias, 0.0001f)
        assertEquals(m.cloudTroughAlphaFloor, dayTuning.troughAlphaFloor, 0.0001f)
        assertEquals(m.cloudPuffRadiusScale, dayTuning.puffRadiusScale, 0.0001f)
        assertEquals(m.cloudCanopySaturationH, dayTuning.canopySaturationH, 0.0001f)
        assertEquals(m.cloudPuffContrast, dayTuning.puffContrast, 0.0001f)
        assertEquals(m.cloudUnderbellyStrength, dayTuning.underbellyStrength, 0.0001f)
        assertEquals(m.cloudLightingGain, dayTuning.lightingGain, 0.0001f)
        assertEquals(m.cloudShadowOpacityScale, dayTuning.shadowOpacityScale, 0.0001f)
        assertEquals(m.cloudShadowOffsetCells, dayTuning.shadowOffsetCells, 0.0001f)
        assertEquals(m.cloudCrownHeightThreshold, dayTuning.crownHeightThreshold, 0.0001f)
        assertEquals(m.cloudDeckBaseHeightM, dayTuning.deckBaseHeightM, 0.0001f)
        assertEquals(m.cloudDeckThicknessM, dayTuning.deckThicknessM, 0.0001f)

        val sunTuning = Cartography35Assets.resolveCloudTuning(TvTheme.SunlightHud)
        assertEquals(0, sunTuning.parallaxLayers)
        assertEquals(0f, sunTuning.shadowOpacityScale, 0.0001f)
        assertEquals(0f, sunTuning.deckBaseHeightM, 0.0001f)
        assertEquals(0f, sunTuning.deckThicknessM, 0.0001f)
    }

    @Test
    fun coprimeCloudTileSizesAndPremultipliedNonHaloInvariantsHoldFor704And448() {
        assertEquals(704, Cartography35Assets.CLOUD_MACRO_SIZE_PX)
        assertEquals(448, Cartography35Assets.CLOUD_MICRO_SIZE_PX)
        assertEquals(64, Cartography35Assets.BOTANICAL_STIPPLE_SIZE_PX)
        assertEquals(0, Cartography35Assets.CLOUD_MACRO_SIZE_PX % 64)
        assertEquals(0, Cartography35Assets.CLOUD_MICRO_SIZE_PX % 64)

        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val macroUnits = Cartography35Assets.CLOUD_MACRO_SIZE_PX / 64
        val microUnits = Cartography35Assets.CLOUD_MICRO_SIZE_PX / 64
        assertEquals(1, gcd(macroUnits, microUnits), "Cloud tile sizes must be coprime multiples of 64px")

        val libPath = System.getProperty("traverse.jni.lib.path")
        assertNotNull(libPath, "traverse.jni.lib.path must be set by Gradle test task")
        val bridge = JvmJniNativeBridge.loadFromAbsolutePath(libPath).fogPrep

        fun assertPremultipliedNonHalo(sizePx: Int, seed: Int, preset: TvFogCloudPreset, expectNonEmpty: Boolean) {
            val straight = assertNotNull(
                bridge.buildCloudTileRgba(sizePx, seed, preset.code),
                "Failed to build ${sizePx}x${sizePx} cloud tile for $preset",
            )
            assertEquals(sizePx * sizePx * 4, straight.size)
            val premul = Cartography35Assets.premultiplyStraightRgba(straight)
            assertEquals(straight.size, premul.size)

            var nonZeroAlphaCount = 0
            var minAlpha = 255
            var maxAlpha = 0
            var i = 0
            while (i + 3 < premul.size) {
                val r = premul[i].toInt() and 0xFF
                val g = premul[i + 1].toInt() and 0xFF
                val b = premul[i + 2].toInt() and 0xFF
                val a = premul[i + 3].toInt() and 0xFF
                assertTrue(r <= a && g <= a && b <= a, "Premultiplied RGB ($r,$g,$b) exceeded alpha $a at byte $i for $preset")
                if (a == 0) {
                    assertEquals(0, r or g or b, "Zero-alpha pixel must have zero premultiplied RGB for $preset")
                } else {
                    nonZeroAlphaCount++
                }
                if (a < minAlpha) minAlpha = a
                if (a > maxAlpha) maxAlpha = a
                i += 4
            }
            if (expectNonEmpty) {
                assertTrue(nonZeroAlphaCount > 0, "Expected visible cloud pixels for $preset")
                assertTrue(maxAlpha > minAlpha, "Expected volumetric alpha contrast (min=$minAlpha, max=$maxAlpha) for $preset")
            } else {
                assertEquals(0, nonZeroAlphaCount, "Sunlight HUD cloud tile must be 100% transparent for $preset")
            }
        }

        for (preset in listOf(TvFogCloudPreset.MACRO_ALABASTER, TvFogCloudPreset.MACRO_ALPINE, TvFogCloudPreset.MACRO_OBSIDIAN)) {
            assertPremultipliedNonHalo(Cartography35Assets.CLOUD_MACRO_SIZE_PX, Cartography35Assets.CLOUD_MACRO_SEED, preset, expectNonEmpty = true)
        }
        assertPremultipliedNonHalo(Cartography35Assets.CLOUD_MACRO_SIZE_PX, Cartography35Assets.CLOUD_MACRO_SEED, TvFogCloudPreset.MACRO_SUNLIGHT, expectNonEmpty = false)

        for (preset in listOf(TvFogCloudPreset.MICRO_ALABASTER, TvFogCloudPreset.MICRO_ALPINE, TvFogCloudPreset.MICRO_OBSIDIAN)) {
            assertPremultipliedNonHalo(Cartography35Assets.CLOUD_MICRO_SIZE_PX, Cartography35Assets.CLOUD_MICRO_SEED, preset, expectNonEmpty = true)
        }
        assertPremultipliedNonHalo(Cartography35Assets.CLOUD_MICRO_SIZE_PX, Cartography35Assets.CLOUD_MICRO_SEED, TvFogCloudPreset.MICRO_SUNLIGHT, expectNonEmpty = false)

        // Verify v2 tomographic presets (GROUND_SHADOW & CROWN 704x704 + MACRO & MICRO) with SSOT NativeCloudTuning
        val tuning = Cartography35Assets.resolveCloudTuning(TvTheme.Alabaster)
        for (preset in listOf(
            TvFogCloudPreset.GROUND_SHADOW_ALABASTER,
            TvFogCloudPreset.GROUND_SHADOW_ALPINE,
            TvFogCloudPreset.GROUND_SHADOW_OBSIDIAN,
            TvFogCloudPreset.CROWN_ALABASTER,
            TvFogCloudPreset.CROWN_ALPINE,
            TvFogCloudPreset.CROWN_OBSIDIAN,
        )) {
            val straight = assertNotNull(
                bridge.buildCloudTileRgbaV2(704, Cartography35Assets.CLOUD_MACRO_SEED, preset.code, tuning),
                "Failed v2 704x704 tile for $preset",
            )
            assertEquals(704 * 704 * 4, straight.size)
            val premul = Cartography35Assets.premultiplyStraightRgba(straight)
            assertTrue(premul.indices.step(4).any { (premul[it + 3].toInt() and 0xFF) > 0 }, "Expected visible pixels for $preset")
        }
        val sunCrown = assertNotNull(
            bridge.buildCloudTileRgbaV2(
                704,
                Cartography35Assets.CLOUD_CROWN_SEED,
                TvFogCloudPreset.CROWN_SUNLIGHT.code,
                Cartography35Assets.resolveCloudTuning(TvTheme.SunlightHud),
            ),
        )
        assertTrue(sunCrown.all { it == 0.toByte() }, "CROWN_SUNLIGHT must be strictly zero")
        val sunGround = assertNotNull(
            bridge.buildCloudTileRgbaV2(
                704,
                Cartography35Assets.CLOUD_GROUND_SHADOW_SEED,
                TvFogCloudPreset.GROUND_SHADOW_SUNLIGHT.code,
                Cartography35Assets.resolveCloudTuning(TvTheme.SunlightHud),
            ),
        )
        assertTrue(sunGround.all { it == 0.toByte() }, "GROUND_SHADOW_SUNLIGHT must be strictly zero")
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

    @Test
    fun paletteResolutionPrioritizesSunlightAndDarkModeOverLightPreset() {
        // Sunlight HUD always resolves to sunlight regardless of preset
        for (sunTheme in listOf(TvTheme.AlabasterSunlightHud, TvTheme.AlpineSunlightHud, TvTheme.ObsidianSunlightHud)) {
            assertEquals(3, Cartography35Assets.resolveThemePaletteOrdinal(sunTheme))
            assertEquals("sunlight", Cartography35Assets.resolvePresetCacheKey(sunTheme))
            assertEquals(TvFogDemPalette.SUNLIGHT, Cartography35Assets.resolveDemPalette(sunTheme))
        }

        // AtlasDark / isDarkAppearance always resolves to obsidian even for Alabaster or Alpine presets
        for (darkTheme in listOf(TvTheme.AlabasterDark, TvTheme.AlpineDark, TvTheme.ObsidianDark, TvTheme.Obsidian)) {
            assertEquals(2, Cartography35Assets.resolveThemePaletteOrdinal(darkTheme))
            assertEquals("obsidian", Cartography35Assets.resolvePresetCacheKey(darkTheme))
            assertEquals(TvFogDemPalette.OBSIDIAN, Cartography35Assets.resolveDemPalette(darkTheme))
        }

        // Light Alpine resolves to alpine
        assertEquals(1, Cartography35Assets.resolveThemePaletteOrdinal(TvTheme.Alpine))
        assertEquals("alpine", Cartography35Assets.resolvePresetCacheKey(TvTheme.Alpine))
        assertEquals(TvFogDemPalette.ALPINE, Cartography35Assets.resolveDemPalette(TvTheme.Alpine))

        // Light Alabaster & ObsidianLight resolve to alabaster
        for (lightTheme in listOf(TvTheme.Alabaster, TvTheme.ObsidianLight)) {
            assertEquals(0, Cartography35Assets.resolveThemePaletteOrdinal(lightTheme))
            assertEquals("alabaster", Cartography35Assets.resolvePresetCacheKey(lightTheme))
            assertEquals(TvFogDemPalette.ALABASTER, Cartography35Assets.resolveDemPalette(lightTheme))
        }
    }

    @Test
    fun patternCacheSingleFlightDeduplicatesConcurrentCallsOffCallerThread() = runBlocking {
        Cartography35Assets.clearPatternCacheForTest()
        val groundShadowCalls = AtomicInteger(0)
        val macroCalls = AtomicInteger(0)
        val crownCalls = AtomicInteger(0)
        val microCalls = AtomicInteger(0)
        val stippleCalls = AtomicInteger(0)
        val callerThreadName = Thread.currentThread().name
        val workerThreads = java.util.Collections.synchronizedList(mutableListOf<String>())

        val fakeBridge = object : NativeFogPrepBridge {
            override fun abiVersion(): Int = 1
            override fun h3PinMajor(): Int = 4
            override fun create(): Long = 0L
            override fun destroy(handle: Long) = Unit
            override fun setExploredCells(handle: Long, cells: List<NativeFogCellInput>): TvFogStatus = TvFogStatus.OK
            override fun setCorridors(handle: Long, points: List<NativeFogCorridorPoint>): TvFogStatus = TvFogStatus.OK
            override fun submitViewport(handle: Long, viewport: NativeFogViewport): TvFogStatus = TvFogStatus.OK
            override fun acquireLatest(handle: Long): NativeFogGeometry = error("unused")
            override fun waitLatest(handle: Long, minGenerationId: Long, timeoutMs: Int): NativeFogGeometry = error("unused")
            override fun prepareSync(handle: Long, viewport: NativeFogViewport): NativeFogGeometry = error("unused")
            override fun releaseBuffer(handle: Long, slotIndex: Int) = Unit

            override fun buildCloudTileRgbaV2(
                sizePx: Int,
                seed: Int,
                presetOrdinal: Int,
                tuning: NativeCloudTuning,
            ): ByteArray {
                workerThreads.add(Thread.currentThread().name)
                Thread.sleep(20L)
                when (presetOrdinal / 4) {
                    0 -> macroCalls.incrementAndGet()
                    1 -> microCalls.incrementAndGet()
                    3 -> crownCalls.incrementAndGet()
                    4 -> groundShadowCalls.incrementAndGet()
                }
                return ByteArray(sizePx * sizePx * 4)
            }

            override fun buildStippleTileRgba(sizePot: Int, seed: Int, presetOrdinal: Int): ByteArray {
                workerThreads.add(Thread.currentThread().name)
                stippleCalls.incrementAndGet()
                return ByteArray(sizePot * sizePot * 4)
            }
        }

        try {
            val results = (1..8).map {
                async(Dispatchers.Default) {
                    Cartography35Assets.getOrBuildPatternSetAsync(fakeBridge, TvTheme.Alabaster)
                }
            }.awaitAll()

            assertTrue(results.all { it.themeOrdinal == 0 })
            assertEquals(1, groundShadowCalls.get(), "Single-flight must build ground shadow tile exactly once")
            assertEquals(1, macroCalls.get(), "Single-flight must build macro cloud tile exactly once")
            assertEquals(1, crownCalls.get(), "Single-flight must build crown cloud tile exactly once")
            assertEquals(1, microCalls.get(), "Single-flight must build micro cloud tile exactly once")
            assertEquals(1, stippleCalls.get(), "Single-flight must build stipple tile exactly once")
            assertTrue(workerThreads.none { it == callerThreadName }, "Pattern generation must run off caller thread")

            // Warm cache hit invokes zero additional native builds
            val warm = Cartography35Assets.getOrBuildPatternSetAsync(fakeBridge, TvTheme.Alabaster)
            assertEquals(0, warm.themeOrdinal)
            assertEquals(1, groundShadowCalls.get())
            assertEquals(1, macroCalls.get())
            assertEquals(1, crownCalls.get())
            assertEquals(1, microCalls.get())
            assertEquals(1, stippleCalls.get())

            // AlpineDark resolves to obsidian ordinal (2) and builds independently once
            val dark = Cartography35Assets.getOrBuildPatternSetAsync(fakeBridge, TvTheme.AlpineDark)
            assertEquals(2, dark.themeOrdinal)
            assertEquals(2, groundShadowCalls.get())
            assertEquals(2, macroCalls.get())
            assertEquals(2, crownCalls.get())
            assertEquals(2, microCalls.get())
            assertEquals(2, stippleCalls.get())
        } finally {
            Cartography35Assets.clearPatternCacheForTest()
        }
    }

    @Test
    fun demCacheValidatesPngSignatureNonZeroFilesAndAtomicWritesLeaveNoTempFiles() {
        val tempDir = Files.createTempDirectory("traverse-dem-cache-test-").toFile()
        try {
            val pngFile = File(tempDir, "dem_relief_v2_alpine.png")
            val terracesFile = File(tempDir, "dem_terraces_v2.geojson")
            val contoursFile = File(tempDir, "dem_contours_v2.geojson")
            val metaFile = File(tempDir, "dem_bounds_v2.meta")

            val validPngHeader = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D,
            )
            pngFile.writeBytes(validPngHeader)
            assertTrue(Cartography35Assets.writeAtomicUtf8(terracesFile, """{"type":"FeatureCollection","features":[]}"""))
            assertTrue(Cartography35Assets.writeAtomicUtf8(contoursFile, """{"type":"FeatureCollection","features":[]}"""))
            assertTrue(
                Cartography35Assets.writeAtomicUtf8(
                    metaFile,
                    "55.70000000\n55.74000000\n37.55000000\n37.61000000\n12345\n987654321\n",
                ),
            )

            // Zero leftover dem_*.tmp files after atomic writes
            val leftovers = tempDir.listFiles { _, name -> name.startsWith("dem_") && name.endsWith(".tmp") }.orEmpty()
            assertEquals(0, leftovers.size, "Atomic writes must leave zero temporary files behind")

            // Valid complete cache passes
            assertTrue(Cartography35Assets.hasValidPngSignature(pngFile))
            val validMeta = Cartography35Assets.validateCachedDemFiles(
                pngFile, terracesFile, contoursFile, metaFile, 12345L, 987654321L,
            )
            assertNotNull(validMeta)
            assertEquals(55.70, validMeta.minLat, 1e-6)
            assertEquals(37.61, validMeta.maxLon, 1e-6)

            // Corrupted PNG signature rejected
            pngFile.writeBytes(byteArrayOf(0x00, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01))
            assertFalse(Cartography35Assets.hasValidPngSignature(pngFile))
            assertNull(
                Cartography35Assets.validateCachedDemFiles(
                    pngFile, terracesFile, contoursFile, metaFile, 12345L, 987654321L,
                ),
            )

            // Truncated <8 byte PNG rejected
            pngFile.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E))
            assertFalse(Cartography35Assets.hasValidPngSignature(pngFile))

            // 0-byte terraces file rejected even with valid PNG header
            pngFile.writeBytes(validPngHeader)
            terracesFile.writeBytes(ByteArray(0))
            assertNull(
                Cartography35Assets.validateCachedDemFiles(
                    pngFile, terracesFile, contoursFile, metaFile, 12345L, 987654321L,
                ),
            )

            // Mismatched hex_index size rejected
            assertTrue(Cartography35Assets.writeAtomicUtf8(terracesFile, """{"type":"FeatureCollection","features":[]}"""))
            assertNull(
                Cartography35Assets.validateCachedDemFiles(
                    pngFile, terracesFile, contoursFile, metaFile, 99999L, 987654321L,
                ),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
