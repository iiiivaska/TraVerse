package com.traverse.app.ui

import android.hardware.SensorManager
import androidx.lifecycle.Lifecycle
import com.traverse.app.di.AndroidLocalPreferences
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.LiveMapOverlayPolicy
import com.traverse.app.ui.components.ManualRouteMapInteractionPolicy
import com.traverse.app.ui.components.TraVerseFogStylePolicy
import com.traverse.app.ui.components.buildElevationScrubFeatureCollection
import com.traverse.app.ui.components.buildExactWaypointPinFeatures
import com.traverse.app.ui.components.exactWaypointMarkerPinId
import com.traverse.app.ui.components.offlineStyle
import com.traverse.app.ui.components.rootTabDisplayLabelRu
import com.traverse.app.ui.components.rootTabTvIcon
import com.traverse.app.ui.flows.ActiveRideHudPolicy
import com.traverse.app.ui.flows.ONBOARDING_BIKE_STYLE_OPTIONS
import com.traverse.app.ui.flows.ROUTE_BUILDER_CLOSE_LOOP_CHIP_LABEL_RU
import com.traverse.app.ui.flows.formatOnboardingMapStatusLine
import com.traverse.app.ui.flows.loopPresetShortLabelRu
import com.traverse.app.ui.flows.roadPreferenceShortLabelRu
import com.traverse.app.ui.flows.routeOptimizationShortLabelRu
import com.traverse.app.ui.flows.shouldShowCloseLoopChip
import com.traverse.app.ui.io.AndroidHeadingMath
import com.traverse.app.ui.io.AndroidHeadingSensorController
import com.traverse.app.ui.io.AndroidLocationSignalSample
import com.traverse.app.ui.io.CompassHeadingSample
import com.traverse.app.ui.io.HeadingSensorBackend
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.RootTab
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.GpsSignalQuality
import com.traverse.domain.navigation.MapCameraTrackingEngine
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.navigation.PackCoverageCandidate
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.PlannedWaypoint
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.presentation.atlas.AtlasMapUiState
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraVerse20MapRoutingHudTest {

    @Test
    fun preferencesPersistThemeSelectionRoutingPreferencesAndBikeStyle() {
        val prefs = AndroidLocalPreferences.inMemory()
        assertEquals(AppThemeSelection.AUTO, prefs.themeSelection)
        assertEquals(RoutingPreferences.DEFAULT, prefs.routingPreferences)
        assertEquals(BikeValhallaProfile.CITY, prefs.onboardingBikeStyle)

        prefs.themeSelection = AppThemeSelection.HORIZON
        prefs.routingPreferences = RoutingPreferences(
            roadPreference = RoadPreference.ROADS_FAST,
            optimization = RouteOptimization.FLATTEST,
        )
        prefs.onboardingBikeStyle = BikeValhallaProfile.LIGHT_GRAVEL

        assertEquals(AppThemeSelection.HORIZON, prefs.themeSelection)
        assertEquals(RoadPreference.ROADS_FAST, prefs.routingPreferences.roadPreference)
        assertEquals(RouteOptimization.FLATTEST, prefs.routingPreferences.optimization)
        assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, prefs.onboardingBikeStyle)

        assertEquals(AppThemeSelection.ALABASTER, AppThemeSelection.fromStorageCode("CUBE"))
        assertEquals(AppThemeSelection.ALPINE, AppThemeSelection.fromStorageCode("HORIZON"))
        assertEquals(AppThemeSelection.OBSIDIAN, AppThemeSelection.fromStorageCode("VICE"))
        assertEquals(TvVisualPreset.ALABASTER to TvThemeMode.AtlasLight, AppThemeSelection.AUTO.resolvePresetAndMode(isSystemDark = false))
        assertEquals(TvVisualPreset.OBSIDIAN to TvThemeMode.AtlasDark, AppThemeSelection.AUTO.resolvePresetAndMode(isSystemDark = true))
        assertEquals(TvVisualPreset.ALPINE to TvThemeMode.SunlightHud, AppThemeSelection.ALPINE.resolvePresetAndMode(isSystemDark = false, isHudOpaqueRequired = true))
        assertEquals(TvVisualPreset.OBSIDIAN to TvThemeMode.SunlightHud, AppThemeSelection.OBSIDIAN.resolvePresetAndMode(isSystemDark = false, isHudOpaqueRequired = true))
    }

    @Test
    fun offlineStyleRendersSolidTwoLayerRouteWithZeroDashesAcrossAllFourTraVerse30Modes() {
        val fakeTiles = File("/tmp/basemap.pmtiles")
        val bbox = RegionPackCatalogBBox(37.3, 55.5, 37.9, 55.9)
        val modes = listOf(
            TvTheme.Alabaster,
            TvTheme.Alpine,
            TvTheme.Obsidian,
            TvTheme.SunlightHud,
        )

        for (theme in modes) {
            val styleJson = offlineStyle(
                overviewTiles = File("/tmp/world.pmtiles"),
                regionalTiles = fakeTiles,
                regionalPackBBox = bbox,
                theme = theme,
                relief = false,
            )
            val root = Json.parseToJsonElement(styleJson).jsonObject
            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val byId = layers.associateBy { it["id"]!!.jsonPrimitive.content }
            val ids = layers.map { it["id"]!!.jsonPrimitive.content }

            val casing = assertNotNull(byId["planned-route-casing"])
            val route = assertNotNull(byId["planned-route"])
            val cycleways = assertNotNull(byId["cycleways"])
            assertNotNull(byId["exact-waypoint-pins"])
            assertNotNull(byId["elevation-scrub-marker"])

            // Cartography 3.0: ZERO line-dasharray on planned-route, planned-route-casing, and hero cycleways!
            assertNull(casing["paint"]!!.jsonObject["line-dasharray"], "planned-route-casing must be solid")
            assertNull(route["paint"]!!.jsonObject["line-dasharray"], "planned-route must be solid (0 dashes)")
            assertNull(cycleways["paint"]!!.jsonObject["line-dasharray"], "Cartography 3.0 hero cycleways use solid emerald/teal stroke")

            assertEquals("round", casing["layout"]!!.jsonObject["line-cap"]!!.jsonPrimitive.content)
            assertEquals("round", route["layout"]!!.jsonObject["line-cap"]!!.jsonPrimitive.content)
            assertEquals(theme.mapFog.routeCasingHex, casing["paint"]!!.jsonObject["line-color"]!!.jsonPrimitive.content)
            assertEquals(theme.mapFog.plannedRouteHex, route["paint"]!!.jsonObject["line-color"]!!.jsonPrimitive.content)
            assertEquals(theme.mapFog.landHex, byId["ground"]!!["paint"]!!.jsonObject["background-color"]!!.jsonPrimitive.content)
            val b3dColor = byId["buildings-3d"]!!["paint"]!!.jsonObject["fill-extrusion-color"]!!.toString()
            assertTrue(
                b3dColor.contains(theme.mapFog.buildingLowHex) &&
                    b3dColor.contains(theme.mapFog.buildingMidHex) &&
                    b3dColor.contains(theme.mapFog.buildingHighHex),
                "buildings-3d must use 3-tier height-graded color tokens: $b3dColor",
            )

            val casingIdx = ids.indexOf("planned-route-casing")
            val routeIdx = ids.indexOf("planned-route")
            val scrubIdx = ids.indexOf("elevation-scrub-marker")
            val exactPinsIdx = ids.indexOf("exact-waypoint-pins")
            assertTrue(casingIdx < routeIdx, "planned-route-casing must sit directly below planned-route")
            assertTrue(routeIdx < scrubIdx && scrubIdx < exactPinsIdx, "pins and scrub marker must sit above route")
        }
    }

    @Test
    fun exactWaypointPinFeaturesPreserveTappedCoordinatesAndLiveDragOverride() {
        val id1 = UuidV7.generate(1_770_000_001_000L)
        val id2 = UuidV7.generate(1_770_000_002_000L)
        val coord1 = GeoCoordinate(55.751234, 37.617891)
        val coord2 = GeoCoordinate(55.762345, 37.628912)
        val dragged2 = GeoCoordinate(55.765555, 37.631111)
        val waypoints = listOf(
            PlannedWaypoint(id = id1, coordinate = coord1),
            PlannedWaypoint(id = id2, coordinate = coord2),
        )

        val fc = buildExactWaypointPinFeatures(waypoints, draggingOverride = id2 to dragged2)
        val features = fc.features().orEmpty()
        assertEquals(2, features.size)
        assertEquals(exactWaypointMarkerPinId(1), features[0].getStringProperty("icon"))
        assertEquals(exactWaypointMarkerPinId(2), features[1].getStringProperty("icon"))

        val pt1 = features[0].geometry() as org.maplibre.geojson.Point
        val pt2 = features[1].geometry() as org.maplibre.geojson.Point
        assertEquals(coord1.latDeg, pt1.latitude(), 1e-6)
        assertEquals(coord1.lonDeg, pt1.longitude(), 1e-6)
        assertEquals(dragged2.latDeg, pt2.latitude(), 1e-6)
        assertEquals(dragged2.lonDeg, pt2.longitude(), 1e-6)

        assertTrue(ManualRouteMapInteractionPolicy.shouldHandleExactWaypointClick(AtlasBackdropStyle.STANDARD_QUEST, true))
        assertFalse(ManualRouteMapInteractionPolicy.shouldHandleExactWaypointClick(AtlasBackdropStyle.SUNLIGHT_NAVIGATION, true))
        assertTrue(ManualRouteMapInteractionPolicy.shouldShowExactWaypointOverlays(AtlasBackdropStyle.STANDARD_QUEST, true, 2))
        assertFalse(ManualRouteMapInteractionPolicy.shouldShowExactWaypointOverlays(AtlasBackdropStyle.STANDARD_QUEST, true, 0))
    }

    @Test
    fun exactRouteProjectionAndElevationScrubReadoutWorkEndToEnd() {
        val riderId = UuidV7.generate(1_770_000_010_000L)
        val wp1 = PlannedWaypoint(UuidV7.generate(1_770_000_011_000L), GeoCoordinate(55.750, 37.610))
        val wp2 = PlannedWaypoint(UuidV7.generate(1_770_000_012_000L), GeoCoordinate(55.760, 37.625))
        val route = Route(
            id = UuidV7.generate(1_770_000_013_000L),
            name = "Свежая петля",
            encodedPolyline = "_p~iF~ps|U_ulLnnqC",
            polylinePrecision = 5,
            distanceMeters = 15_400.0,
            createdAtMs = 1_770_000_013_000L,
        )
        val metrics = QuestRouteMetrics(
            distanceMeters = 15_400.0,
            distanceKm = 15.4,
            estimatedMinutes = 46,
            newHexCount = 18,
            totalRouteHexCount = 24,
            elevationGainMeters = 112.0,
            maxGradePercent = 5.4,
            peakElevationMeters = 178.0,
            elevationProfileMeters = listOf(130.0, 150.0, 178.0, 145.0),
            hasDemData = true,
            profile = BikeValhallaProfile.CITY,
            questTitle = "Свежий круг · 15 км",
            questSubtitle = "Офлайн-маршрут",
        )
        val state = AtlasMapUiState(
            territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
            isExactRouteBuilderActive = true,
            exactWaypoints = listOf(wp1, wp2),
            canUndoWaypoint = true,
            exactRouteReturnToOrigin = true,
            routingPreferences = RoutingPreferences(RoadPreference.BIKE_PATHS_QUIET, RouteOptimization.MORE_FOG),
            smartLoopPreset = LoopDistancePreset.MEDIUM_30_KM,
            smartLoopStrategy = FogLoopStrategy.MAX_NEW_HEXES,
            plannedRoute = route,
            plannedRouteMetrics = metrics,
            predictedNewHexIds = setOf(HexId(0x8a11aa688007fffL)),
        )

        val projected = TraVerseUiProjector.projectExactRouteBuilder(state)
        assertTrue(projected.isActive)
        assertTrue(projected.canUndo)
        assertTrue(projected.returnToOrigin)
        assertEquals(2, projected.waypoints.size)
        assertEquals(LoopDistancePreset.MEDIUM_30_KM, projected.smartLoopPreset)
        assertTrue(projected.topSummaryLineRu.contains("15,4 км"))
        assertTrue(projected.topSummaryLineRu.contains("↑112 м"))
        assertTrue(projected.topSummaryLineRu.contains("+18 гексов"))
        assertTrue(projected.peekPreviewLineRu.contains("15,4 км"))

        assertEquals("Велодорожки", roadPreferenceShortLabelRu(RoadPreference.BIKE_PATHS_QUIET))
        assertEquals("Дороги", roadPreferenceShortLabelRu(RoadPreference.ROADS_FAST))
        assertEquals("Смешанный", roadPreferenceShortLabelRu(RoadPreference.MIXED_TRAILS))
        assertEquals("Быстрее", routeOptimizationShortLabelRu(RouteOptimization.FASTEST))
        assertEquals("Плоский", routeOptimizationShortLabelRu(RouteOptimization.FLATTEST))
        assertEquals("В туман", routeOptimizationShortLabelRu(RouteOptimization.MORE_FOG))
        assertEquals("15 км", loopPresetShortLabelRu(LoopDistancePreset.SHORT_15_KM))
        assertEquals("30 км", loopPresetShortLabelRu(LoopDistancePreset.MEDIUM_30_KM))
        assertEquals("50 км", loopPresetShortLabelRu(LoopDistancePreset.LONG_50_KM))

        val readout = assertNotNull(
            TraVerseUiProjector.computeElevationScrubReadout(
                fraction = 0.5f,
                routePoints = listOf(GeoCoordinate(55.75, 37.61), GeoCoordinate(55.77, 37.63)),
                elevationProfileMeters = listOf(120.0, 160.0, 140.0),
                totalDistanceKm = 10.0,
            ),
        )
        assertEquals("5,0 км", readout.distanceKmText)
        assertEquals("160 м", readout.altitudeMetersText)
        assertEquals(1, buildElevationScrubFeatureCollection(readout.coordinate).features()?.size)
        assertEquals(0, buildElevationScrubFeatureCollection(null).features()?.size)
    }

    @Test
    fun headingSensorMathSignalHudAndRedactionWorkCleanly() {
        assertEquals(10.0, AndroidHeadingMath.accuracyStatusToDegrees(SensorManager.SENSOR_STATUS_ACCURACY_HIGH))
        assertEquals(22.0, AndroidHeadingMath.accuracyStatusToDegrees(SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM))
        assertEquals(45.0, AndroidHeadingMath.accuracyStatusToDegrees(SensorManager.SENSOR_STATUS_ACCURACY_LOW))
        assertEquals(90.0, AndroidHeadingMath.accuracyStatusToDegrees(SensorManager.SENSOR_STATUS_UNRELIABLE))
        assertEquals(90.0, AndroidHeadingMath.azimuthFromOrientationRadians((Math.PI / 2.0).toFloat()), 0.5)
        assertEquals(270.0, AndroidHeadingMath.azimuthFromOrientationRadians((-Math.PI / 2.0).toFloat()), 0.5)

        // Gate 9: zero raw coordinates or azimuths in toString()
        val signalSample = AndroidLocationSignalSample(
            coordinate = GeoCoordinate(55.751, 37.618),
            horizontalAccuracyMeters = 4.5,
            speedMps = 6.2,
            bearingDeg = 123.0,
            timestampMs = 1_770_000_000_000L,
        )
        val compassSample = CompassHeadingSample(headingDeg = 215.4, accuracyDeg = 10.0, timestampMs = 1_770_000_000_000L)
        assertEquals("AndroidLocationSignalSample(<redacted>)", signalSample.toString())
        assertEquals("CompassHeadingSample(<redacted>)", compassSample.toString())

        val engine = MapCameraTrackingEngine(initialMode = MapCameraTrackingMode.FOLLOW_HEADING_UP)
        val panned = engine.onUserPanOrRotateGesture(nowMs = 10_000L, currentCameraBearingDeg = 42.0, isActiveRideRecording = true)
        val tick5s = engine.onTick(nowMs = 13_000L, isActiveRideRecording = true)
        val coverage = MapCameraTrackingEngine.classifyOfflineCoverage(
            targetCoordinate = GeoCoordinate(59.93, 30.33),
            activePackId = "ru-mow-moscow",
            packs = listOf(
                PackCoverageCandidate("ru-mow-moscow", "Москва", RegionBBox(55.4, 56.0, 37.2, 38.0), isDownloaded = true),
                PackCoverageCandidate("ru-spe-spb", "Санкт-Петербург", RegionBBox(59.7, 60.1, 30.0, 30.6), isDownloaded = true),
            ),
        )
        assertEquals(OfflineCoverageStatus.OTHER_DOWNLOADED_PACK_AVAILABLE, coverage.status)

        val hudSignal = TraVerseUiProjector.projectMapSignalHud(
            hasLocationPermission = true,
            horizontalAccuracyMeters = 6.0,
            fixAgeMs = 1_000L,
            cameraSnapshot = tick5s,
            coverageAssessment = coverage,
            isOffline = false,
        )
        assertEquals(GpsSignalQuality.EXCELLENT, hudSignal.gpsQuality)
        assertEquals(5, hudSignal.autoRecenterRemainingSeconds)
        assertEquals("↺ К КУРСУ · 5с", hudSignal.autoRecenterPillText)
        assertNull(hudSignal.degradedPillText)
        assertTrue(panned.shouldShowCompassRose)
    }

    @Test
    fun activeRideHudContextualGpsAndClimbCardsAndOnboardingAreCleanRussian() {
        val normalHud = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(
                phase = RideRecordingPhase.RECORDING,
                distanceMeters = 18_400.0,
                currentSpeedMps = 7.9,
                elapsedActiveMs = 2_538_000L,
                confirmedFixCount = 1200,
                newHexCount = 14,
            ),
            gpsSignalLostDurationMs = 2_000L,
            currentGradePercent = 1.8,
            climbRemainingMeters = 200,
        )
        assertFalse(normalHud.isGpsWeakOrLost)
        assertNull(normalHud.activeClimbGradePercent)
        assertEquals("00:42:18", normalHud.hudElapsedCleanText)
        assertEquals("18,4 км", normalHud.hudDistanceCleanText)
        assertEquals("+14", normalHud.hudNewHexesCleanText)

        val climbGpsLostHud = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, confirmedFixCount = 200),
            gpsSignalLostDurationMs = 7_500L,
            currentGradePercent = 6.4,
            climbRemainingMeters = 340,
        )
        assertTrue(climbGpsLostHud.isGpsWeakOrLost)
        assertEquals(6.4, climbGpsLostHud.activeClimbGradePercent)
        assertEquals("Подъём · +6,4% · осталось 340 м", ActiveRideHudPolicy.formatClimbSummaryRu(6.4, 340))
        assertEquals(1_000, ActiveRideHudPolicy.RAIN_LOCK_UNLOCK_HOLD_MS)
        assertEquals(1_500, ActiveRideHudPolicy.FINISH_HOLD_MS)
        assertEquals(5, ActiveRideHudPolicy.FINISH_UNDO_WINDOW_SECONDS)

        val colors = TvTheme.resolve(TvVisualPreset.CUBE, TvThemeMode.SunlightHud).colors
        assertEquals(colors.hudClimbLow, ActiveRideHudPolicy.resolveClimbColor(3.2, colors))
        assertEquals(colors.hudClimbMed, ActiveRideHudPolicy.resolveClimbColor(6.0, colors))
        assertEquals(colors.hudClimbHigh, ActiveRideHudPolicy.resolveClimbColor(9.1, colors))

        // Clean 2-step onboarding: 4 bike styles & zero technical jargon
        assertEquals(listOf("Город", "Шоссе", "Гравий", "MTB"), ONBOARDING_BIKE_STYLE_OPTIONS.map { it.labelRu })
        val atlas = AtlasDisplayProjection(
            unlockedHexCount = 0,
            explorationPercent = 0,
            districtProgressValue = "0%",
            activePackName = "Москва",
            activePackSummary = "",
            activePackSizeMb = 24,
            isOffline = false,
            isColdStart = true,
            isRoutingInProgress = false,
            errorMessage = null,
        )
        val statusLines = listOf(
            formatOnboardingMapStatusLine(atlas, RegionPackDownloadUiState.Idle, "Москва", 24L * 1024L * 1024L),
            formatOnboardingMapStatusLine(atlas, RegionPackDownloadUiState.Downloading(fraction = 0.45, downloadedBytes = 10L, totalBytes = 24L * 1024L * 1024L), "Москва", 24L * 1024L * 1024L),
            formatOnboardingMapStatusLine(atlas, RegionPackDownloadUiState.Installed(File("/tmp/mow"), null), "Москва", 24L * 1024L * 1024L),
            formatOnboardingMapStatusLine(atlas, RegionPackDownloadUiState.Failed("timeout", 0.2), "Москва", 24L * 1024L * 1024L),
        )
        val bannedJargon = listOf("ENOSPC", "WAL", "PMTiles", "Valhalla", "H3", "fsync")
        for (line in statusLines) {
            for (jargon in bannedJargon) {
                assertFalse(line.contains(jargon, ignoreCase = true), "Onboarding line must not contain '$jargon': $line")
            }
        }

        // Native TvIcon mapping for bottom tab bar
        assertEquals(TvIcon.Map, rootTabTvIcon(RootTab.ATLAS))
        assertEquals(TvIcon.Bicycle, rootTabTvIcon(RootTab.GARAGE))
        assertEquals(TvIcon.Journal, rootTabTvIcon(RootTab.DATA))
        assertEquals(TvIcon.Settings, rootTabTvIcon(RootTab.SETTINGS))
        assertEquals(listOf("Карта", "Журнал", "Гараж", "Настройки"), RootTab.entries.map(::rootTabDisplayLabelRu))
    }

    @Test
    fun headingSensorPausesOnLifecyclePauseAndRejectsNanRotationVectors() {
        var registerCount = 0
        var unregisterCount = 0
        var callback: ((FloatArray) -> Unit)? = null
        val fakeBackend = object : HeadingSensorBackend {
            override fun isAvailable(): Boolean = true
            override fun register(
                onRotationVector: (FloatArray) -> Unit,
                onAccuracyChanged: (Int) -> Unit,
            ): Boolean {
                registerCount += 1
                callback = onRotationVector
                return true
            }

            override fun unregister() {
                unregisterCount += 1
                callback = null
            }
        }
        val controller = AndroidHeadingSensorController(
            backend = fakeBackend,
            displayRotationProvider = { 0 },
            rotationVectorToAzimuthDeg = { values, _ -> (values[0] * 180.0) },
            nowMs = { 1_770_000_000_000L },
        )

        // ON_RESUME starts sensor; ON_PAUSE stops sensor immediately (zero background battery drain).
        controller.handleLifecycleEvent(Lifecycle.Event.ON_RESUME, enabled = true)
        assertTrue(controller.isListening)
        assertEquals(1, registerCount)

        // NaN / Infinity / short vectors must be rejected before invoking getRotationMatrixFromVector.
        assertFalse(AndroidHeadingMath.areRotationVectorValuesFinite(floatArrayOf(0.1f, 0.2f)))
        assertFalse(AndroidHeadingMath.areRotationVectorValuesFinite(floatArrayOf(Float.NaN, 0.1f, 0.2f)))
        assertFalse(AndroidHeadingMath.areRotationVectorValuesFinite(floatArrayOf(0.1f, Float.POSITIVE_INFINITY, 0.2f)))
        assertFalse(AndroidHeadingMath.areRotationVectorValuesFinite(floatArrayOf(0.1f, 0.2f, 0.3f, Float.NaN)))
        assertTrue(AndroidHeadingMath.areRotationVectorValuesFinite(floatArrayOf(0.1f, 0.2f, 0.3f, 0.9f)))

        callback?.invoke(floatArrayOf(Float.NaN, 0.2f, 0.3f))
        assertNull(controller.heading.value)

        callback?.invoke(floatArrayOf(0.5f, 0.0f, 0.0f, 0.866f))
        assertEquals(90.0, assertNotNull(controller.heading.value).headingDeg, 0.01)

        controller.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE, enabled = true)
        assertFalse(controller.isListening)
        assertEquals(1, unregisterCount)

        // Disabled screen never starts on ON_RESUME.
        controller.handleLifecycleEvent(Lifecycle.Event.ON_RESUME, enabled = false)
        assertFalse(controller.isListening)
        assertEquals(1, registerCount)
    }

    @Test
    fun gpsSignalLostDurationGrowsPastFiveSecondsWithoutNewSignals() {
        val rideStartMs = 1_770_000_000_000L
        // No live signal yet -> falls back to rideStartedAtMs, grows past 5s and triggers weak GPS banner.
        assertEquals(2_000L, computeGpsSignalLostDurationMs(rideStartMs + 2_000L, lastSignalTimestampMs = null, rideStartedAtMs = rideStartMs))
        val lostMs = computeGpsSignalLostDurationMs(rideStartMs + 6_500L, lastSignalTimestampMs = null, rideStartedAtMs = rideStartMs)
        assertTrue(lostMs > 5_000L)

        val hudWeak = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, startedAtMs = rideStartMs),
            gpsSignalLostDurationMs = lostMs,
        )
        assertTrue(hudWeak.isGpsWeakOrLost)

        // Fresh signal arrives -> duration drops back under 5s.
        val freshMs = computeGpsSignalLostDurationMs(
            nowMs = rideStartMs + 8_000L,
            lastSignalTimestampMs = rideStartMs + 7_500L,
            rideStartedAtMs = rideStartMs,
        )
        assertEquals(500L, freshMs)
        val hudOk = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, startedAtMs = rideStartMs),
            gpsSignalLostDurationMs = freshMs,
        )
        assertFalse(hudOk.isGpsWeakOrLost)
    }

    @Test
    fun onboardingBikeStyleIsPreservedWhenGarageIsEmpty() {
        assertEquals(BikeValhallaProfile.ROAD, resolveActiveBikeProfile(activeBikeBrand = null, onboardingBikeStyle = BikeValhallaProfile.ROAD))
        assertEquals(BikeValhallaProfile.LIGHT_GRAVEL, resolveActiveBikeProfile(activeBikeBrand = null, onboardingBikeStyle = BikeValhallaProfile.LIGHT_GRAVEL))
        assertEquals(BikeValhallaProfile.MTB, resolveActiveBikeProfile(activeBikeBrand = null, onboardingBikeStyle = BikeValhallaProfile.MTB))
        // When a garage bike exists, its stored brand takes precedence.
        assertEquals(
            BikeValhallaProfile.MTB,
            resolveActiveBikeProfile(activeBikeBrand = BikeValhallaProfile.MTB.storageCode, onboardingBikeStyle = BikeValhallaProfile.ROAD),
        )
    }

    @Test
    fun liveClimbTelemetryActivatesHudClimbCardOnSteepGrades() {
        val profile = listOf(100.0, 108.0, 120.0, 134.0, 134.0, 130.0)
        // 5 segments over 1000 m -> 200 m per segment. Segment 1->2 rises +12 m / 200 m = +6.0%, climbing through index 3 (600 m).
        val progress = RouteProgress(
            alongRouteMeters = 250.0,
            crossTrackMeters = 2.0,
            remainingRouteMeters = 750.0,
            totalRouteMeters = 1_000.0,
            nextManeuver = null,
            distanceToNextManeuverMeters = null,
        )
        val climb = assertNotNull(
            TraVerseUiProjector.computeLiveClimbTelemetry(
                routeProgress = progress,
                elevationProfileMeters = profile,
                fallbackTotalRouteMeters = 1_000.0,
            ),
        )
        assertEquals(6.0, climb.first, 0.1)
        assertEquals(350, climb.second)

        val hudWithClimb = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, confirmedFixCount = 120),
            currentGradePercent = climb.first,
            climbRemainingMeters = climb.second,
        )
        assertEquals(6.0, assertNotNull(hudWithClimb.activeClimbGradePercent), 0.1)
        assertEquals(350, hudWithClimb.activeClimbRemainingMeters)

        // Flat / descending segment returns null.
        val flatProgress = progress.copy(alongRouteMeters = 700.0, remainingRouteMeters = 300.0)
        assertNull(TraVerseUiProjector.computeLiveClimbTelemetry(flatProgress, profile, 1_000.0))
    }

    @Test
    fun round2DesignerVisualPoliciesFogOverlayHudAndOnboardingMatchSpec() {
        val alabasterTheme = TvTheme.Alabaster
        val alpineTheme = TvTheme.Alpine
        val obsidianTheme = TvTheme.Obsidian
        val alabasterFog = TraVerseFogStylePolicy.buildFogVisualConfig(alabasterTheme)
        val alpineFog = TraVerseFogStylePolicy.buildFogVisualConfig(alpineTheme)
        val obsidianFog = TraVerseFogStylePolicy.buildFogVisualConfig(obsidianTheme)
        assertEquals(alabasterTheme.mapFog.fogAlpha, alabasterFog.fogTintRgba.clampedA, 0.002f)
        assertEquals(alpineTheme.mapFog.fogAlpha, alpineFog.fogTintRgba.clampedA, 0.002f)
        assertEquals(obsidianTheme.mapFog.fogAlpha, obsidianFog.fogTintRgba.clampedA, 0.002f)
        assertTrue(alabasterFog.fogTintRgba.clampedR > 0.65f, "Alabaster Frontier Veil must stay bright mineral, not dark charcoal")
        assertEquals(alabasterTheme.mapFog.frontierStrokeAlpha, alabasterFog.frontierStrokeRgba.clampedA, 0.002f)
        assertEquals(0.86f, alabasterFog.frontierStrokeRgba.clampedA, 0.005f)
        assertEquals(alpineTheme.mapFog.frontierStrokeAlpha, alpineFog.frontierStrokeRgba.clampedA, 0.002f)
        assertEquals(0.88f, alpineFog.frontierStrokeRgba.clampedA, 0.005f)
        assertEquals(obsidianTheme.mapFog.frontierStrokeAlpha, obsidianFog.frontierStrokeRgba.clampedA, 0.002f)
        assertEquals(0.88f, obsidianFog.frontierStrokeRgba.clampedA, 0.005f)
        assertTrue(alabasterFog.frontierHaloRgba.clampedA in 0.18f..0.24f, "Frontier glow must sit in [0.18, 0.24]")
        assertTrue(obsidianFog.frontierHaloRgba.clampedA in 0.18f..0.24f, "Obsidian frontier glow must sit in [0.18, 0.24]")

        // Onboarding Step 1 (COLD_START_FOG) must NEVER render planned route or explored cells.
        assertFalse(
            LiveMapOverlayPolicy.shouldRenderPlannedRoute(
                backdrop = AtlasBackdropStyle.COLD_START_FOG,
                isManualRouteBuilderActive = false,
                isExactRouteBuilderActive = false,
                hasPlannedRoute = true,
            ),
        )
        assertFalse(LiveMapOverlayPolicy.shouldRenderExploredCells(AtlasBackdropStyle.COLD_START_FOG))
        assertTrue(LiveMapOverlayPolicy.shouldRenderExploredCells(AtlasBackdropStyle.STANDARD_QUEST))

        // HUD Finish title and hold instruction, 80sp hero speed multiplier, and calm dark-graphite Pause button in Obsidian night.
        assertEquals("Финиш", ActiveRideHudPolicy.FINISH_BUTTON_LABEL_RU)
        assertEquals("Удерживайте 1,5 с", ActiveRideHudPolicy.FINISH_HOLD_HINT_RU)
        assertEquals(1.25f, ActiveRideHudPolicy.HERO_SPEED_SCALE_MULTIPLIER)
        val sunlightHud = TvTheme.resolve(TvVisualPreset.ALABASTER, TvThemeMode.SunlightHud)
        val obsidianNight = TvTheme.resolve(TvVisualPreset.OBSIDIAN, TvThemeMode.AtlasDark)
        assertEquals(sunlightHud.colors.inkPrimary to sunlightHud.colors.inkInverse, ActiveRideHudPolicy.resolvePauseButtonColors(sunlightHud))
        assertEquals(obsidianNight.colors.surfaceElevated to obsidianNight.colors.inkPrimary, ActiveRideHudPolicy.resolvePauseButtonColors(obsidianNight))

        // Route builder "Замкнуть" chip only appears at >= 2 waypoints; Onboarding Шоссе uses clean Fastest icon.
        assertEquals("Замкнуть", ROUTE_BUILDER_CLOSE_LOOP_CHIP_LABEL_RU)
        assertFalse(shouldShowCloseLoopChip(0))
        assertFalse(shouldShowCloseLoopChip(1))
        assertTrue(shouldShowCloseLoopChip(2))
        assertEquals(
            TvIcon.Bolt,
            ONBOARDING_BIKE_STYLE_OPTIONS.first { it.profile == BikeValhallaProfile.ROAD }.icon,
        )
    }

    @Test
    fun cartography30StyleIncludesOfflineCyrillicLabelsExponentialRoadsHeroCycleways3dBuildingsAndFrontierVeilAcrossAllFourModes() {
        val overview = File("/tmp/world-overview-z0-z6.pmtiles")
        val regional = File("/tmp/ru-mow-moscow/basemap.pmtiles")
        val bbox = RegionPackCatalogBBox(37.32, 55.57, 37.88, 55.92)
        val bundledFonts = setOf("Noto Sans Regular", "Noto Sans Medium", "Noto Sans Italic")
        val legacyForbiddenHexes = setOf("#D92D20", "#F5F4EF", "#F7F5EE", "#F3EFE6", "#D91B68", "#FF3B8B", "#D61F69")
        val alabaster = TvTheme.Alabaster
        val alpine = TvTheme.Alpine
        val obsidian = TvTheme.Obsidian
        val sunlight = TvTheme.SunlightHud

        // Distinct visual identities across all 4 TraVerse 3.0 modes
        assertTrue(alabaster.mapFog.landHex != alpine.mapFog.landHex)
        assertTrue(alabaster.mapFog.waterHex != alpine.mapFog.waterHex)
        assertTrue(alabaster.mapFog.forestHex != alpine.mapFog.forestHex)
        assertTrue(alabaster.mapFog.landHex != obsidian.mapFog.landHex)
        assertTrue(alabaster.mapFog.landHex != sunlight.mapFog.landHex)

        val renderedStyles = mutableSetOf<String>()
        for (theme in listOf(alabaster, alpine, obsidian, sunlight)) {
            val styleJson = offlineStyle(
                overviewTiles = overview,
                regionalTiles = regional,
                regionalPackBBox = bbox,
                theme = theme,
                relief = false,
                initialPitchDeg = 50.0,
            )
            renderedStyles += styleJson
            for (legacyHex in legacyForbiddenHexes) {
                assertFalse(styleJson.contains(legacyHex, ignoreCase = true), "Forbidden legacy hex $legacyHex leaked into ${theme.preset}/${theme.mode}")
            }

            val root = Json.parseToJsonElement(styleJson).jsonObject
            assertEquals("asset://glyphs/{fontstack}/{range}.pbf", root["glyphs"]!!.jsonPrimitive.content)

            val light = assertNotNull(root["light"]?.jsonObject, "Style must define directional light")
            assertEquals("map", light["anchor"]!!.jsonPrimitive.content)
            val expectedLightIntensity = if (theme.mode == TvThemeMode.SunlightHud) 0.0 else 0.54
            assertEquals(expectedLightIntensity, light["intensity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(listOf(1.35, 315.0, 38.0), light["position"]!!.jsonArray.map { it.jsonPrimitive.doubleOrNull!! })
            assertEquals(theme.mapFog.lightSunHex, light["color"]!!.jsonPrimitive.content)

            val layers = root["layers"]!!.jsonArray.map { it.jsonObject }
            val byId = layers.associateBy { it["id"]!!.jsonPrimitive.content }
            val ids = layers.map { it["id"]!!.jsonPrimitive.content }

            // ZERO muddy fog-hint-* overdraw layers
            assertTrue(ids.none { it.startsWith("fog-hint-") }, "All fog-hint-* layers must be removed")

            // Required Cartography 3.5++ Canonical 3D Z-order: landscape -> botanical -> DEM relief -> sunken water -> buildings-2d -> roads/cycleways/bridges -> building-shadow -> manual hex & Pass-1 grounded routes -> facets -> buildings-3d -> local labels -> 4-plane 3D cloud canopy -> mist/bloom/frontier -> macro labels -> Pass-2 X-ray routes -> pins
            val expectedOrder = listOf(
                "ground",
                "overview-places",
                "regional-ground",
                "landuse-residential",
                "landuse-industrial",
                "landuse-park",
                "landcover-grass",
                "landcover-sand",
                "parks",
                "landcover-wood",
                "forest-outline",
                "park-stipple",
                "dem-contours-line",
                "waterways",
                "waterways-tunnel",
                "water",
                "water-shallow-rim",
                "water-inner-glow",
                "water-stroke",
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
                "planned-route-casing",
                "planned-route",
                "live-session-track-casing",
                "live-session-track",
                "fog-union-hex-facets",
                "buildings-3d",
                "dem-contours-label",
                "water-name-line",
                "water-name-point",
                "park-label",
                "poi-transit",
                "road-label-minor",
                "road-label-secondary",
                "road-label-primary",
                "fog-union-mask",
                "fog-cloud-collar",
                "fog-cloud-macro",
                "fog-cloud-crown",
                "fog-cloud-micro",
                "fog-frontier-mist-outer",
                "fog-union-frontier-halo",
                "fog-union-frontier",
                "place-neighbourhood",
                "place-suburb",
                "place-city",
                "planned-route-casing-hud-top",
                "planned-route-xray",
                "live-session-track-casing-hud-top",
                "live-session-track-xray",
                "elevation-scrub-marker",
                "manual-hex-pins",
                "exact-waypoint-pins",
            )
            var prevIdx = -1
            for (id in expectedOrder) {
                val idx = ids.indexOf(id)
                assertTrue(idx > prevIdx, "Expected layer '$id' after index $prevIdx (actual=$idx) in ${theme.preset}")
                prevIdx = idx
            }

            // Z-order invariant: road-label-*, poi-transit, and water-name-* sit BELOW fog; place-* sit strictly ABOVE fog
            val fogMaskIdx = ids.indexOf("fog-union-mask")
            val fogFrontierIdx = ids.indexOf("fog-union-frontier")
            for (belowFogLabel in listOf(
                "water-name-line",
                "water-name-point",
                "park-label",
                "poi-transit",
                "road-label-minor",
                "road-label-secondary",
                "road-label-primary",
            )) {
                assertTrue(ids.indexOf(belowFogLabel) < fogMaskIdx, "$belowFogLabel must sit below fog-union-mask")
            }
            for (aboveFogLabel in listOf("place-neighbourhood", "place-suburb", "place-city")) {
                assertTrue(ids.indexOf(aboveFogLabel) > fogFrontierIdx, "$aboveFogLabel must sit strictly above fog-union-frontier")
            }

            // P1 regression: overview-parks, parks, and park-label must exclude UNESCO/boundary protected_area
            for (parkLayerId in listOf("overview-parks", "parks", "park-label")) {
                val filterStr = byId[parkLayerId]!!["filter"]!!.toString()
                assertTrue(
                    filterStr.contains("""["!=",["get","class"],"protected_area"]"""),
                    "Layer $parkLayerId must exclude protected_area (got $filterStr)",
                )
            }

            // P2 regression: path-line must exclude bicycle == designated so cycleways never double-render
            val pathLineFilter = byId["path-line"]!!["filter"]!!.toString()
            assertTrue(
                pathLineFilter.contains("""["!=",["get","bicycle"],"designated"]"""),
                "path-line must exclude bicycle=designated (got $pathLineFilter)",
            )

            // Every OSM text symbol layer uses Russian-first coalesce and an explicitly bundled Noto Sans font stack
            val textSymbolLayers = layers.filter {
                it["type"]?.jsonPrimitive?.content == "symbol" &&
                    it["layout"]?.jsonObject?.containsKey("text-field") == true
            }
            assertEquals(12, textSymbolLayers.size, "Expected 11 OSM Cyrillic text symbol layers + 1 DEM contour label layer")
            for (sym in textSymbolLayers) {
                val symId = sym["id"]!!.jsonPrimitive.content
                val layout = sym["layout"]!!.jsonObject
                val fonts = layout["text-font"]!!.jsonArray.map { it.jsonPrimitive.content }
                assertTrue(fonts.isNotEmpty() && fonts.all { it in bundledFonts }, "Invalid text-font on $symId: $fonts")
                val textFieldJson = layout["text-field"]!!.toString()
                if (symId == "dem-contours-label") {
                    assertTrue(textFieldJson.contains(" м"), "dem-contours-label must format Cyrillic meters: $textFieldJson")
                } else {
                    assertEquals("""["coalesce",["get","name:ru"],["get","name"],["get","name:en"]]""", textFieldJson)
                }
            }

            // Water labels use water-matched halo (1.8pt width + 0.4pt blur)
            val waterLinePaint = byId["water-name-line"]!!["paint"]!!.jsonObject
            assertEquals(theme.mapFog.waterHex, waterLinePaint["text-halo-color"]!!.jsonPrimitive.content)
            assertEquals(1.8, waterLinePaint["text-halo-width"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(0.4, waterLinePaint["text-halo-blur"]!!.jsonPrimitive.doubleOrNull!!, 0.001)

            // Buildings 2D & 3D anti-Z-fighting + height clamping + preserved alpha on buildingOutline
            val b2d = byId["buildings-2d"]!!
            assertEquals(13.0, b2d["minzoom"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertEquals(theme.mapFog.buildingHex, b2d["paint"]!!.jsonObject["fill-color"]!!.jsonPrimitive.content)
            val outlineColor = b2d["paint"]!!.jsonObject["fill-outline-color"]!!.jsonPrimitive.content
            assertTrue(outlineColor.startsWith("rgba("), "buildings-2d fill-outline-color must preserve alpha via rgba(): $outlineColor")
            if (theme.mode == TvThemeMode.AtlasDark) {
                assertTrue(outlineColor.endsWith(",0.651)"), "Obsidian buildings-2d outline must preserve 0.651 alpha (got $outlineColor)")
            }

            val roadServiceOpacity = byId["road-service"]!!["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!
            assertEquals(minOf(theme.mapFog.roadServiceAlpha, 0.72f).toDouble(), roadServiceOpacity, 0.001)

            val b3d = byId["buildings-3d"]!!
            assertEquals(13.8, b3d["minzoom"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            assertTrue(b3d["filter"]!!.toString().contains("hide_3d"), "buildings-3d must filter out hide_3d == true")
            assertEquals(true, b3d["paint"]!!.jsonObject["fill-extrusion-vertical-gradient"]!!.jsonPrimitive.booleanOrNull)
            assertTrue(b3d["paint"]!!.jsonObject["fill-extrusion-base"]!!.toString().contains("render_min_height"))
            assertTrue(b3d["paint"]!!.jsonObject["fill-extrusion-height"]!!.toString().contains("54.0000"))
            val b3dColorExpr = b3d["paint"]!!.jsonObject["fill-extrusion-color"]!!.toString()
            assertTrue(b3dColorExpr.contains(theme.mapFog.buildingLowHex))
            assertTrue(b3dColorExpr.contains(theme.mapFog.buildingMidHex))
            assertTrue(b3dColorExpr.contains(theme.mapFog.buildingHighHex))

            // Underground subways & indoor corridors excluded from all road/bridge/tunnel/rail/cycleway layers
            val surfaceRoadIds = listOf(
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
                "bridge-casing",
                "bridge-fill",
            )
            for (roadId in surfaceRoadIds) {
                val filterStr = byId[roadId]!!["filter"]!!.toString()
                assertTrue(filterStr.contains("subway"), "Layer $roadId must explicitly exclude subway")
                assertTrue(filterStr.contains("indoor"), "Layer $roadId must explicitly exclude indoor")
            }

            // Hero solid cycleways with exponential zoom width
            val cycleways = byId["cycleways"]!!
            val cwFilter = cycleways["filter"]!!.toString()
            assertTrue(cwFilter.contains("subclass") && cwFilter.contains("cycleway"))
            assertTrue(cwFilter.contains("bicycle") && cwFilter.contains("designated"))
            assertFalse(cwFilter.contains("""["==","class","cycleway"]"""))
            assertNull(cycleways["paint"]!!.jsonObject["line-dasharray"])
            assertTrue(cycleways["paint"]!!.jsonObject["line-width"]!!.toString().contains("exponential"))

            // Cartography 3.5++ Plane 0 Ground Shadow Pattern in 3D modes, flat fill-color in Sunlight HUD
            val fogMaskPaint = byId["fog-union-mask"]!!["paint"]!!.jsonObject
            if (theme.mode == TvThemeMode.SunlightHud) {
                assertEquals(theme.mapFog.fogHexRgb, fogMaskPaint["fill-color"]!!.jsonPrimitive.content)
                assertEquals(theme.mapFog.fogAlpha.toDouble(), fogMaskPaint["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.002)
            } else {
                assertEquals("fog-ground-shadow-704", fogMaskPaint["fill-pattern"]!!.jsonPrimitive.content)
                assertEquals(1.0, fogMaskPaint["fill-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.002)
            }

            val haloPaint = byId["fog-union-frontier-halo"]!!["paint"]!!.jsonObject
            assertTrue(haloPaint["line-width"]!!.toString().contains("interpolate"))
            assertEquals(3.5, haloPaint["line-blur"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            val haloOp = haloPaint["line-opacity"]!!.jsonPrimitive.doubleOrNull!!
            val expectedBloomOp = if (theme.mode == TvThemeMode.SunlightHud) 0.0 else theme.mapFog.fogFrontierBloomAlpha.toDouble()
            assertEquals(expectedBloomOp, haloOp, 0.002)

            val frontierPaint = byId["fog-union-frontier"]!!["paint"]!!.jsonObject
            assertEquals(theme.mapFog.frontierStrokeHex, frontierPaint["line-color"]!!.jsonPrimitive.content)
            assertTrue(frontierPaint["line-width"]!!.toString().contains("interpolate"))
            assertEquals(theme.mapFog.frontierStrokeAlpha.toDouble(), frontierPaint["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.002)

            // Cartography 3.5 sharp geometric 120° miter corners + zoom-faded internal hex facet hairlines!
            assertEquals("miter", byId["fog-union-frontier"]!!["layout"]!!.jsonObject["line-join"]!!.jsonPrimitive.content)
            assertEquals("miter", byId["fog-union-frontier-halo"]!!["layout"]!!.jsonObject["line-join"]!!.jsonPrimitive.content)
            val facetsLayer = assertNotNull(byId["fog-union-hex-facets"])
            assertEquals("miter", facetsLayer["layout"]!!.jsonObject["line-join"]!!.jsonPrimitive.content)
            if (theme.mode == TvThemeMode.SunlightHud) {
                assertEquals(0.0, facetsLayer["paint"]!!.jsonObject["line-opacity"]!!.jsonPrimitive.doubleOrNull!!, 0.001)
            } else {
                val facetsOpExpr = facetsLayer["paint"]!!.jsonObject["line-opacity"]!!.toString()
                assertTrue(facetsOpExpr.contains("interpolate") && facetsOpExpr.contains("0.0750"), "Unexpected facet opacity: $facetsOpExpr")
            }
        }
        assertEquals(4, renderedStyles.size, "All 4 TraVerse 3.0 modes must emit distinct Cartography 3.0 style JSONs")
    }
}
