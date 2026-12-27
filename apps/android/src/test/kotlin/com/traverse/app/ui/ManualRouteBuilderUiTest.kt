package com.traverse.app.ui

import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.ManualRouteMapInteractionPolicy
import com.traverse.app.ui.components.buildManualHexPinFeatures
import com.traverse.app.ui.components.buildManualHexPolygonFeatures
import com.traverse.app.ui.components.manualHexMarkerPinId
import com.traverse.app.ui.components.manualHexPolygonCoordinates
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.model.InitialQuestTriggerPolicy
import com.traverse.app.ui.model.ManualRoutePackChangePolicy
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.atlas.ManualRouteBuilderStatus
import com.traverse.presentation.packs.RegionPackManagerEffect
import com.traverse.presentation.packs.RegionPackPaywallReason
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ManualRouteBuilderUiTest {

    @Test
    fun offlineStylePlacesManualHexAndRouteLayersAboveFogAnchor() {
        val styleJson = offlineStyle(
            overviewTiles = File("/tmp/world-overview-z0-z6.pmtiles"),
            regionalTiles = File("/tmp/basemap.pmtiles"),
            regionalPackBBox = RegionPackCatalogBBox(37.3, 55.5, 37.9, 55.9),
            theme = TvTheme.AtlasLight,
            relief = false,
        )
        val root = Json.parseToJsonElement(styleJson).jsonObject
        val sources = root["sources"]!!.jsonObject
        assertNotNull(sources["manual-hex-polygons"])
        assertNotNull(sources["manual-hex-pins"])
        assertNotNull(sources["route"])

        val layerIds = root["layers"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
        val buildings3dIdx = layerIds.indexOf("buildings-3d")
        val fillIdx = layerIds.indexOf("manual-hex-fill")
        val strokeIdx = layerIds.indexOf("manual-hex-stroke")
        val routeIdx = layerIds.indexOf("planned-route")
        val routeXrayIdx = layerIds.indexOf("planned-route-xray")
        val pinsIdx = layerIds.indexOf("manual-hex-pins")

        assertTrue(buildings3dIdx >= 0)
        assertTrue(fillIdx >= 0 && fillIdx < buildings3dIdx, "manual-hex-fill must sit grounded below buildings-3d")
        assertTrue(strokeIdx > fillIdx && strokeIdx < buildings3dIdx, "manual-hex-stroke must stay above fill and below buildings-3d")
        assertTrue(routeIdx > strokeIdx && routeIdx < buildings3dIdx, "Pass-1 planned-route must stay above hex polygons and below buildings-3d")
        assertTrue(routeXrayIdx > buildings3dIdx, "Pass-2 planned-route-xray must stay above buildings-3d")
        assertTrue(pinsIdx > routeXrayIdx, "manual-hex-pins must stay above X-ray route line")
    }

    @Test
    fun manualHexGeoJsonBuildersEmitClosedHexRingsNumberedPinsAndClearEmpty() {
        val hexes = listOf(
            SelectedRouteHex(HexId(0x8a11aa688007fffL), GeoCoordinate(55.7520, 37.6175), isUnexplored = true),
            SelectedRouteHex(HexId(0x8a11aa68800ffffL), GeoCoordinate(55.7580, 37.6240), isUnexplored = false),
            SelectedRouteHex(HexId(0x8a11aa688017fffL), GeoCoordinate(55.7640, 37.6305), isUnexplored = true),
        )
        val ring = manualHexPolygonCoordinates(hexes[0].center)
        assertEquals(7, ring.size)
        assertEquals(ring.first(), ring.last())

        val polygons = buildManualHexPolygonFeatures(hexes)
        val pins = buildManualHexPinFeatures(hexes)
        assertEquals(3, polygons.features()?.size)
        assertEquals(3, pins.features()?.size)
        assertEquals(manualHexMarkerPinId(1), pins.features()!![0].getStringProperty("icon"))
        assertEquals(manualHexMarkerPinId(2), pins.features()!![1].getStringProperty("icon"))
        assertEquals(manualHexMarkerPinId(3), pins.features()!![2].getStringProperty("icon"))

        assertEquals(0, buildManualHexPolygonFeatures(emptyList()).features()?.size)
        assertEquals(0, buildManualHexPinFeatures(emptyList()).features()?.size)
    }

    @Test
    fun projectorFormatsLimitToastLiveMetricsAndBlocksAutoQuestWhileBuilderActive() {
        val riderId = UuidV7.generate(1_765_094_400_000L)
        val hex1 = SelectedRouteHex(HexId(0x8a11aa688007fffL), GeoCoordinate(55.752, 37.617), isUnexplored = true)
        val hex2 = SelectedRouteHex(HexId(0x8a11aa68800ffffL), GeoCoordinate(55.760, 37.625), isUnexplored = true)
        val route = Route(
            id = UuidV7.generate(1_765_094_401_000L),
            name = "Петля · 2 гекса",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC",
            polylinePrecision = 5,
            distanceMeters = 4_800.0,
            createdAtMs = 1_765_094_401_000L,
        )
        val metrics = QuestRouteMetrics(
            distanceMeters = 4_800.0,
            distanceKm = 4.8,
            estimatedMinutes = 16,
            newHexCount = 12,
            totalRouteHexCount = 15,
            elevationGainMeters = 42.4,
            maxGradePercent = 3.2,
            peakElevationMeters = 165.0,
            elevationProfileMeters = listOf(140.0, 165.0, 150.0),
            hasDemData = true,
            profile = BikeValhallaProfile.LIGHT_GRAVEL,
            questTitle = "Петля · 2 гекса · Москва",
            questSubtitle = "Офлайн-маршрут Valhalla + рельеф DEM в туман",
        )

        val state = AtlasMapUiState(
            territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
            isManualRouteBuilderActive = true,
            selectedRouteHexes = listOf(hex1, hex2),
            manualRouteReturnToOrigin = true,
            plannedRoute = route,
            plannedRouteMetrics = metrics,
            activeBikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
            manualRouteBuilderStatus = ManualRouteBuilderStatus.LIMIT_REACHED,
        )

        val projected = TraVerseUiProjector.projectManualRouteBuilder(state)
        assertTrue(projected.isActive)
        assertTrue(projected.returnToOrigin)
        assertTrue(projected.hasComputedRoute)
        assertEquals(2, projected.selectedHexes.size)
        assertEquals(1, projected.selectedHexes[0].number)
        assertEquals(2, projected.selectedHexes[1].number)
        assertEquals("Максимум 5 гексов в маршруте", projected.toastMessage)
        assertEquals(TvToastTone.Info, projected.toastTone)
        assertTrue(projected.metricsHeadline.contains("4.8 км"))
        assertTrue(projected.metricsHeadline.contains("16 мин"))
        assertTrue(projected.metricsHeadline.contains("+12 новых гексов"))
        assertTrue(projected.metricsHeadline.contains("+42 м"))
        assertEquals("VALHALLA · ЛЁГКИЙ ГРЕВЕЛ", projected.profileTag)

        assertFalse(
            InitialQuestTriggerPolicy.shouldAutoGenerateQuest(
                usePreviewFixtures = false,
                isPackInstalled = true,
                hasAtlasLoadedOnce = true,
                isAtlasLoading = false,
                hasPlannedRoute = false,
                isRoutingInProgress = false,
                isManualRouteBuilderActive = true,
            ),
        )
    }

    @Test
    fun androidShareGatewayPreparesSanitizedXml10Gpx11WithUnclippedStart() {
        val cacheDir = Files.createTempDirectory("trv-manual-gpx").toFile()
        try {
            val start = GeoCoordinate(55.752012, 37.617534)
            val finish = GeoCoordinate(55.764100, 37.630200)
            val selected = listOf(
                SelectedRouteHex(HexId(0x8a11aa688007fffL), finish, isUnexplored = true),
            )
            val xml = PlannedRouteGpxSerializer.serialize(
                routeName = "Manual\u0000\u0007 Route",
                routePoints = listOf(start, finish),
                selectedHexes = selected,
                elevationResolver = { _, _ -> 148.6 },
            )
            val gpxFile = AndroidShareExportGateway.prepareManualRouteGpx(cacheDir, xml)
            assertTrue(gpxFile.isFile)
            val text = gpxFile.readText(Charsets.UTF_8)
            assertTrue(text.contains("<name>Manual Route</name>"))
            assertTrue(text.contains("<wpt lat=\"55.764100\" lon=\"37.630200\">"))
            assertTrue(text.contains("<trkpt lat=\"55.752012\" lon=\"37.617534\">"))
            assertFalse(text.contains('\u0000'))
            assertFalse(text.contains('\u0007'))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun manualRouteMapInteractionPolicyGuardsNonAtlasBackdropsAndInactiveBuilder() {
        assertTrue(
            ManualRouteMapInteractionPolicy.shouldHandleBuilderMapClick(
                backdrop = AtlasBackdropStyle.STANDARD_QUEST,
                isManualRouteBuilderActive = true,
            ),
        )
        assertFalse(
            ManualRouteMapInteractionPolicy.shouldHandleBuilderMapClick(
                backdrop = AtlasBackdropStyle.STANDARD_QUEST,
                isManualRouteBuilderActive = false,
            ),
        )
        assertTrue(
            ManualRouteMapInteractionPolicy.shouldShowManualHexOverlays(
                backdrop = AtlasBackdropStyle.STANDARD_QUEST,
                isManualRouteBuilderActive = true,
                selectedHexCount = 2,
            ),
        )
        assertFalse(
            ManualRouteMapInteractionPolicy.shouldShowManualHexOverlays(
                backdrop = AtlasBackdropStyle.STANDARD_QUEST,
                isManualRouteBuilderActive = false,
                selectedHexCount = 2,
            ),
        )
        assertFalse(
            ManualRouteMapInteractionPolicy.shouldShowManualHexOverlays(
                backdrop = AtlasBackdropStyle.STANDARD_QUEST,
                isManualRouteBuilderActive = true,
                selectedHexCount = 0,
            ),
        )

        val restrictedBackdrops = listOf(
            AtlasBackdropStyle.SUNLIGHT_NAVIGATION,
            AtlasBackdropStyle.GPS_LOST_TUNNEL,
            AtlasBackdropStyle.QUARANTINE_TAIL,
            AtlasBackdropStyle.PRIVACY_ZONE_EDIT,
            AtlasBackdropStyle.SHARE_POSTCARD,
            AtlasBackdropStyle.RELIEF_HILLSHADE,
            AtlasBackdropStyle.COLD_START_FOG,
        )
        for (backdrop in restrictedBackdrops) {
            assertFalse(
                ManualRouteMapInteractionPolicy.shouldHandleBuilderMapClick(
                    backdrop = backdrop,
                    isManualRouteBuilderActive = true,
                ),
                "Builder map clicks must be blocked on $backdrop",
            )
            assertFalse(
                ManualRouteMapInteractionPolicy.shouldShowManualHexOverlays(
                    backdrop = backdrop,
                    isManualRouteBuilderActive = true,
                    selectedHexCount = 3,
                ),
                "Manual hex overlays must be hidden on $backdrop",
            )
        }
    }

    @Test
    fun manualRoutePackChangePolicyClearsOnInstallActivateDeleteOnly() {
        assertTrue(ManualRoutePackChangePolicy.shouldClearManualRoute(RegionPackManagerEffect.PackInstalled("ru-spe-saint-petersburg")))
        assertTrue(ManualRoutePackChangePolicy.shouldClearManualRoute(RegionPackManagerEffect.PackActivated("ru-spe-saint-petersburg")))
        assertTrue(ManualRoutePackChangePolicy.shouldClearManualRoute(RegionPackManagerEffect.PackDeleted("ru-mow-moscow-center")))
        assertFalse(
            ManualRoutePackChangePolicy.shouldClearManualRoute(
                RegionPackManagerEffect.PaywallRequired(reason = RegionPackPaywallReason.FREE_PACK_LIMIT_REACHED),
            ),
        )
    }
}
