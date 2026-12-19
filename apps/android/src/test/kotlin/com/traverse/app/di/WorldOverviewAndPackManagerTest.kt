package com.traverse.app.di

import com.traverse.app.ui.components.offlineStyle
import com.traverse.designsystem.generated.TvTheme
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldOverviewAndPackManagerTest {

    @Test
    fun overviewBasemapExtractorCopiesOnceAndSkipsMatchingSize() {
        val tempDir = Files.createTempDirectory("trv-overview-extract").toFile()
        try {
            val dest = OverviewBasemapExtractor.destinationFile(tempDir)
            val payload = ByteArray(1024) { (it % 251).toByte() }
            var openCount = 0

            val first = OverviewBasemapExtractor.extractAtomicallyIfNeeded(
                sourceStreamProvider = {
                    openCount++
                    ByteArrayInputStream(payload)
                },
                expectedSizeBytes = payload.size.toLong(),
                destinationFile = dest,
            )
            assertEquals(dest, first)
            assertEquals(1, openCount)
            assertEquals(payload.size.toLong(), dest.length())

            val second = OverviewBasemapExtractor.extractAtomicallyIfNeeded(
                sourceStreamProvider = {
                    openCount++
                    ByteArrayInputStream(payload)
                },
                expectedSizeBytes = payload.size.toLong(),
                destinationFile = dest,
            )
            assertEquals(dest, second)
            assertEquals(1, openCount, "Warm start with matching byte length must skip redundant extraction")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun twoLayerOfflineStyleComposesOverviewRegionalMaskAndDetailLayersInDayAndNight() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val regional = File("/tmp/ru-mow-moscow/basemap.pmtiles")
        val bbox = RegionPackCatalogBBox(minLon = 37.30, minLat = 55.55, maxLon = 37.90, maxLat = 55.95)

        for (theme in listOf(TvTheme.AtlasLight, TvTheme.AtlasDark)) {
            val styleJson = offlineStyle(
                overviewTiles = overview,
                regionalTiles = regional,
                regionalPackBBox = bbox,
                theme = theme,
                relief = false,
            )
            val root = Json.parseToJsonElement(styleJson).jsonObject
            val sources = root["sources"]!!.jsonObject
            assertNotNull(sources["overview"])
            assertNotNull(sources["regional"])
            assertNotNull(sources["regional-mask"])
            assertTrue(
                sources["overview"]!!.jsonObject["url"]!!.jsonPrimitive.content.contains("world-overview-z0-z6.pmtiles"),
            )

            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val ids = layers.map { it["id"]!!.jsonPrimitive.content }

            val overviewWaterIdx = ids.indexOf("overview-water")
            val overviewRoadsIdx = ids.indexOf("overview-roads")
            val regionalGroundIdx = ids.indexOf("regional-ground")
            val regionalWaterIdx = ids.indexOf("water")
            val buildingsIdx = ids.indexOf("buildings-3d")
            val routeIdx = ids.indexOf("planned-route")

            assertTrue(overviewWaterIdx > 0 && overviewRoadsIdx > overviewWaterIdx)
            assertTrue(regionalGroundIdx > overviewRoadsIdx)
            assertTrue(regionalWaterIdx > regionalGroundIdx)
            assertTrue(buildingsIdx > regionalWaterIdx)
            assertTrue(routeIdx > buildingsIdx)

            // Overview layers must have NO maxzoom cap so MapLibre overzooms z6 everywhere outside packBBox.
            val overviewLayers = layers.filter { it["source"]?.jsonPrimitive?.content == "overview" }
            assertTrue(overviewLayers.isNotEmpty())
            for (layer in overviewLayers) {
                assertNull(layer["maxzoom"], "Overview layer ${layer["id"]} must not set maxzoom")
            }

            // regional-ground polygon must mask z6 vectors strictly inside packBBox at minzoom 7.
            val regionalGround = layers[regionalGroundIdx]
            assertEquals("fill", regionalGround["type"]!!.jsonPrimitive.content)
            assertEquals("regional-mask", regionalGround["source"]!!.jsonPrimitive.content)
            assertEquals(7, regionalGround["minzoom"]!!.jsonPrimitive.intOrNull)
            assertEquals(
                theme.mapFog.groundHex,
                regionalGround["paint"]!!.jsonObject["fill-color"]!!.jsonPrimitive.content,
            )

            // Regional detail layers must start at minzoom 7.
            val regionalLayers = layers.filter { it["source"]?.jsonPrimitive?.content == "regional" }
            assertTrue(regionalLayers.isNotEmpty())
            for (layer in regionalLayers) {
                assertEquals(7, layer["minzoom"]!!.jsonPrimitive.intOrNull)
            }
        }
    }

    @Test
    fun overviewOnlyOfflineStyleRendersGlobalMapWithoutRegionalPack() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val styleJson = offlineStyle(
            overviewTiles = overview,
            regionalTiles = null,
            regionalPackBBox = null,
            theme = TvTheme.AtlasLight,
            relief = false,
        )
        val root = Json.parseToJsonElement(styleJson).jsonObject
        val sources = root["sources"]!!.jsonObject
        assertNotNull(sources["overview"])
        assertNull(sources["regional"])
        assertNull(sources["regional-mask"])

        val ids = root["layers"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        assertTrue("overview-water" in ids)
        assertTrue("overview-roads" in ids)
        assertFalse("regional-ground" in ids)
        assertFalse("buildings-3d" in ids)
    }

    @Test
    fun saintPetersburgLocalizedNameAndSafeDiskDeletionWork() = runTest {
        assertEquals("Санкт-Петербург", RegionPackManifestParser.defaultDisplayNameFor("ru-spe-saint-petersburg"))
        assertEquals("Москва", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow"))
        assertEquals("Москва · Центр", RegionPackManifestParser.defaultDisplayNameFor("ru-mow-moscow-center"))

        val root = Files.createTempDirectory("trv-pack-delete").toFile()
        try {
            val packDir = File(root, "ru-spe-saint-petersburg").apply { mkdirs() }
            File(packDir, "basemap.pmtiles").writeBytes(byteArrayOf(1, 2, 3))
            val adapter = AndroidRegionPackDownloadAdapter(root = root)

            assertFalse(adapter.deletePackFiles("../escape"))
            assertTrue(packDir.exists())
            assertTrue(adapter.deletePackFiles("ru-spe-saint-petersburg"))
            assertFalse(packDir.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
