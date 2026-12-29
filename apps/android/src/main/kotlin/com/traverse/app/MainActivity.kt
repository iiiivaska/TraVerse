package com.traverse.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.traverse.app.ui.components.DebugCameraOverride
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.LiveMapHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.ui.TraVerseAppRoot
import com.traverse.app.ui.io.TraVerseRideRecordingService
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.packs.RegionPackManagerIntent
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.summary.PostRideSummaryModel
import com.traverse.storage.MaintenanceHistoryRecord
import com.traverse.storage.MaintenanceScheduleMetaRecord
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private var openActiveHudRequestToken by mutableIntStateOf(0)
    private var requestedDebugDestination by mutableStateOf<TraVerseDestination?>(null)
    private var requestedThemeOverride by mutableStateOf<TvThemeMode?>(null)
    private var requestedPreviewFixtures by mutableStateOf(false)
    private var requestedSeedPr6Fixture by mutableStateOf(false)
    private var requestedSeedRideHistoryFixture by mutableStateOf(false)
    private var requestedDebugCamera by mutableStateOf<DebugCameraOverride?>(null)
    private var requestedActivePackId by mutableStateOf<String?>(null)
    private var requestedDebugSearchQuery by mutableStateOf<String?>(null)
    private var requestedDebugSavedRoutesSheet by mutableStateOf(false)
    private var requestedDebugLayersSheet by mutableStateOf(false)
    private var requestedDebugShowRelief by mutableStateOf(false)
    private var requestedDebugShowFog by mutableStateOf(true)
    private var requestedDebugSeedMoscowQa by mutableStateOf(false)
    private var requestedDebugGarageOverdue by mutableStateOf(false)
    private var requestedDebugRouteBuilderScrub by mutableStateOf(false)
    private var requestedDebugHudShowcase by mutableStateOf(false)
    private var requestedDebugPostRideClean by mutableStateOf(false)
    private var requestedDebugPostcardShare by mutableStateOf(false)
    private var requestedDebugGarageV22Showcase by mutableStateOf(false)
    private var requestedDebugGarageAddSheet by mutableStateOf(false)
    private var requestedDebugGarageHistorySheet by mutableStateOf(false)
    private var requestedDebugGarageTriggerUndo by mutableStateOf(false)
    private var requestedDebugTimeLapseExportMp4 by mutableStateOf(false)
    private var requestedDebugProOverride by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyRideNotificationIntent(intent)
        applyDebugRouteIntent(intent)
        val appGraph = (application as TraVerseApplication).appGraph
        applyDebugVisualPresetIfDebuggable(intent, appGraph)
        if (!requestedActivePackId.isNullOrBlank()) {
            applyDebugActivePackIfDebuggable(appGraph, requestedActivePackId!!)
        }
        if (requestedDebugProOverride) {
            runBlocking {
                appGraph.regionPackInstallCoordinator.syncAllInstalledPacksOnDisk()
            }
            appGraph.regionPackManagerViewModel.onIntent(
                RegionPackManagerIntent.UpdateDevProOverride(true),
            )
        }
        requestedDebugCamera?.let { dbgCam ->
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.UpdateViewportContext(
                    centerLatDeg = dbgCam.latDeg,
                    centerLonDeg = dbgCam.lonDeg,
                    zoom = dbgCam.zoom,
                ),
            )
            appGraph.regionPackManagerViewModel.onIntent(
                RegionPackManagerIntent.UpdateReferenceLocation(
                    GeoCoordinate(dbgCam.latDeg, dbgCam.lonDeg),
                ),
            )
        }
        if (requestedSeedPr6Fixture) {
            seedDebugPr6FixtureIfNeeded(appGraph)
        }
        if (requestedDebugSeedMoscowQa) {
            seedDebugMoscowCloudsDemQaFixtureIfNeeded(appGraph)
        }
        if (requestedSeedRideHistoryFixture) {
            seedDebugRideHistoryFixtureIfNeeded(appGraph)
        }
        if (requestedDebugGarageOverdue) {
            seedDebugGarageOverdueIfNeeded(appGraph)
        }
        if (requestedDebugGarageV22Showcase) {
            seedDebugGarageV22ShowcaseIfNeeded(appGraph, triggerUndo = requestedDebugGarageTriggerUndo)
        }
        if (requestedDebugSavedRoutesSheet || requestedDebugRouteBuilderScrub ||
            requestedDebugHudShowcase || requestedDebugPostRideClean || requestedDebugPostcardShare
        ) {
            applyDebugV21ShowcaseIfDebuggable(appGraph)
        }

        setContent {
            val mapHost = remember(appGraph, requestedPreviewFixtures, requestedDebugCamera) {
                LiveMapHost(appGraph, requestedPreviewFixtures, requestedDebugCamera)
            }
            val resolvedDestination = remember(requestedDebugDestination, appGraph) {
                TraVerseDestination.resolveInitialForColdLaunch(
                    isOnboardingCompleted = appGraph.localPreferences.isOnboardingCompleted,
                    debugOverrideDestination = requestedDebugDestination,
                )
            }
            CompositionLocalProvider(LocalMapHost provides mapHost) {
                TraVerseAppRoot(
                    appGraph = appGraph,
                    initialDestination = resolvedDestination,
                    initialThemeOverride = requestedThemeOverride,
                    usePreviewFixtures = requestedPreviewFixtures,
                    openActiveHudRequestToken = openActiveHudRequestToken,
                    debugInitialSavedRoutesSheet = requestedDebugSavedRoutesSheet,
                    debugInitialLayersSheet = requestedDebugLayersSheet,
                    debugInitialShowRelief = requestedDebugShowRelief,
                    debugInitialShowFog = requestedDebugShowFog,
                    debugInitialScrubFraction = if (requestedDebugRouteBuilderScrub) 0.45f else null,
                    debugInitialHudMapOverlay = requestedDebugHudShowcase,
                    debugInitialSearchQuery = requestedDebugSearchQuery,
                    debugInitialGarageAddSheet = requestedDebugGarageAddSheet,
                    debugInitialGarageHistorySheet = requestedDebugGarageHistorySheet,
                    debugAutoStartTimeLapseVideoExport = requestedDebugTimeLapseExportMp4,
                    debugProOverride = requestedDebugProOverride,
                    onActiveThemeChanged = { mode ->
                        val useLightBars = mode != TvThemeMode.AtlasDark
                        WindowCompat.getInsetsController(window, window.decorView).apply {
                            isAppearanceLightStatusBars = useLightBars
                            isAppearanceLightNavigationBars = useLightBars
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyRideNotificationIntent(intent)
        applyDebugRouteIntent(intent)
        applyDebugVisualPresetIfDebuggable(intent, (application as TraVerseApplication).appGraph)
    }

    private fun applyDebugVisualPresetIfDebuggable(
        intent: Intent?,
        appGraph: com.traverse.app.di.TraVerseAppGraph,
    ) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable || intent == null) return
        val rawPreset = intent.getStringExtra(EXTRA_VISUAL_PRESET)?.trim()
        if (!rawPreset.isNullOrEmpty()) {
            appGraph.localPreferences.themeSelection = AppThemeSelection.fromStorageCode(rawPreset)
        }
    }

    private fun applyRideNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(TraVerseRideRecordingService.EXTRA_OPEN_ACTIVE_HUD, false) == true) {
            openActiveHudRequestToken += 1
            intent.removeExtra(TraVerseRideRecordingService.EXTRA_OPEN_ACTIVE_HUD)
        }
    }

    private fun applyDebugRouteIntent(intent: Intent?) {
        // INVARIANT: debug route extra is strictly gated behind FLAG_DEBUGGABLE for deterministic QA/screenshot capture.
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable || intent == null) return

        TraVerseDestination.fromRouteName(intent.getStringExtra(EXTRA_START_SCREEN))?.let {
            requestedDebugDestination = it
        }
        val rawTheme = intent.getStringExtra(EXTRA_THEME_MODE)
        requestedThemeOverride = TvThemeMode.entries.firstOrNull {
            it.name.equals(rawTheme, ignoreCase = true) || it.id.equals(rawTheme, ignoreCase = true)
        }
        requestedPreviewFixtures = intent.getBooleanExtra(EXTRA_PREVIEW_FIXTURES, false)
        requestedSeedPr6Fixture = intent.getBooleanExtra(EXTRA_SEED_PR6_FIXTURE, false)
        requestedSeedRideHistoryFixture = intent.getBooleanExtra(EXTRA_SEED_RIDE_HISTORY_FIXTURE, false)
        requestedActivePackId = intent.getStringExtra(EXTRA_ACTIVE_PACK_ID)?.trim()?.takeIf { it.isNotEmpty() }
        requestedDebugSearchQuery = intent.getStringExtra(EXTRA_DEBUG_SEARCH_QUERY)?.trim()?.takeIf { it.isNotEmpty() }
        requestedDebugSavedRoutesSheet = intent.getBooleanExtra(EXTRA_DEBUG_SAVED_ROUTES_SHEET, false)
        requestedDebugLayersSheet = intent.getBooleanExtra(EXTRA_DEBUG_LAYERS_SHEET, false)
        requestedDebugShowRelief = intent.getBooleanExtra(EXTRA_DEBUG_SHOW_RELIEF, false)
        requestedDebugShowFog = intent.getBooleanExtra(EXTRA_DEBUG_SHOW_FOG, true)
        requestedDebugSeedMoscowQa = intent.getBooleanExtra(EXTRA_DEBUG_SEED_MOSCOW_QA, false)
        requestedDebugGarageOverdue = intent.getBooleanExtra(EXTRA_DEBUG_GARAGE_OVERDUE, false)
        requestedDebugRouteBuilderScrub = intent.getBooleanExtra(EXTRA_DEBUG_ROUTE_BUILDER_SCRUB, false)
        requestedDebugHudShowcase = intent.getBooleanExtra(EXTRA_DEBUG_HUD_SHOWCASE, false)
        requestedDebugPostRideClean = intent.getBooleanExtra(EXTRA_DEBUG_POST_RIDE_CLEAN, false)
        requestedDebugPostcardShare = intent.getBooleanExtra(EXTRA_DEBUG_POSTCARD_SHARE, false)
        requestedDebugGarageV22Showcase = intent.getBooleanExtra(EXTRA_DEBUG_GARAGE_V22_SHOWCASE, false)
        requestedDebugGarageAddSheet = intent.getBooleanExtra(EXTRA_DEBUG_GARAGE_ADD_SHEET, false)
        requestedDebugGarageHistorySheet = intent.getBooleanExtra(EXTRA_DEBUG_GARAGE_HISTORY_SHEET, false)
        requestedDebugGarageTriggerUndo = intent.getBooleanExtra(EXTRA_DEBUG_GARAGE_TRIGGER_UNDO, false)
        requestedDebugTimeLapseExportMp4 = intent.getBooleanExtra(EXTRA_DEBUG_TIMELAPSE_EXPORT_MP4, false)
        requestedDebugProOverride = BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_DEBUG_PRO_OVERRIDE, false)
        val camLat = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LAT, Double.NaN)
        val camLon = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LON, Double.NaN)
        val camZoom = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_ZOOM, Double.NaN)
        val camTilt = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_TILT, 0.0)
        val camBearing = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_BEARING, 0.0)
        requestedDebugCamera = if (camLat.isFinite() && camLon.isFinite() && camZoom.isFinite()) {
            DebugCameraOverride(
                latDeg = camLat,
                lonDeg = camLon,
                zoom = camZoom,
                tilt = if (camTilt.isFinite()) camTilt else 0.0,
                bearing = if (camBearing.isFinite()) camBearing else 0.0,
            )
        } else {
            null
        }
    }

    private fun seedDebugMoscowCloudsDemQaFixtureIfNeeded(appGraph: com.traverse.app.di.TraVerseAppGraph) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val nowMs = appGraph.clock.nowEpochMs()
            val bikes = appGraph.storage.getAllBikes()
            val bikeId = if (bikes.isEmpty()) {
                val created = Bike(
                    id = appGraph.idGenerator.next(),
                    name = "Canyon Grizl CF 7",
                    brand = "LIGHT_GRAVEL",
                    isPrimary = true,
                    cumulativeDistanceMeters = 28_400.0,
                    createdAtMs = nowMs,
                )
                appGraph.storage.saveBike(created)
                created.id
            } else {
                bikes.first().id
            }

            val existing = appGraph.storage.getMainRidesOnly()
            if (existing.any { it.title == "QA · Москва 3D-облака и DEM" }) return@runBlocking

            val hexes = LinkedHashSet<HexId>()
            fun addCorridor(start: GeoCoordinate, end: GeoCoordinate, steps: Int, ringExpand: Int) {
                for (s in 0..steps) {
                    val t = s.toDouble() / steps.coerceAtLeast(1).toDouble()
                    val pt = GeoCoordinate(
                        start.latDeg * (1.0 - t) + end.latDeg * t,
                        start.lonDeg * (1.0 - t) + end.lonDeg * t,
                    )
                    val c = runCatching { appGraph.h3.cell(pt, 10) }.getOrNull() ?: continue
                    hexes.add(c)
                    if (ringExpand > 0) {
                        var frontier = listOf(c)
                        repeat(ringExpand) {
                            val next = ArrayList<HexId>()
                            for (cell in frontier) {
                                for (n in runCatching { appGraph.h3.gridDiskK1(cell) }.getOrDefault(emptyList())) {
                                    if (hexes.add(n)) next.add(n)
                                }
                            }
                            frontier = next
                        }
                    }
                }
            }

            // 1. Presnenskaya Embankment next to Moscow-City 374m skyscrapers (leaves towers straddling fog edge)
            addCorridor(GeoCoordinate(55.7470, 37.5365), GeoCoordinate(55.7484, 37.5430), steps = 10, ringExpand = 1)
            // 2. Kremlin / Tverskaya corridor for 3D Obsidian amphitheater & 2D no-moat check
            addCorridor(GeoCoordinate(55.7510, 37.6145), GeoCoordinate(55.7555, 37.6195), steps = 12, ringExpand = 1)
            // 3. Krylatskoye eastern edge so orange 120-deg frontier borders foggy Krylatskoye hills
            addCorridor(GeoCoordinate(55.7605, 37.4385), GeoCoordinate(55.7660, 37.4395), steps = 8, ringExpand = 1)

            if (hexes.isEmpty()) return@runBlocking
            val res7 = hexes.mapNotNull { runCatching { appGraph.h3.parent(it, 7) }.getOrNull() }.toSet()
            val startRes8 = runCatching { appGraph.h3.cell(GeoCoordinate(55.7520, 37.6170), 8) }.getOrNull()
                ?: HexId(0x881f1d4817fffffL)
            val rideId = appGraph.idGenerator.next()
            appGraph.storage.saveRide(
                Ride(
                    id = rideId,
                    riderId = appGraph.riderId,
                    bikeId = bikeId,
                    questId = appGraph.idGenerator.next(),
                    title = "QA · Москва 3D-облака и DEM",
                    startedAtMs = nowMs - 3_600_000L,
                    endedAtMs = nowMs,
                    distanceMeters = 18_200.0,
                    startH3Res8 = startRes8,
                    unlockedHexIds = hexes,
                    res7FilterHexIds = res7,
                    track = Track(
                        id = appGraph.idGenerator.next(),
                        rideId = rideId,
                        segments = listOf(
                            TrackSegment(
                                index = 0,
                                points = listOf(
                                    TrackPoint(55.7470, 37.5365, nowMs - 3_600_000L),
                                    TrackPoint(55.7555, 37.6195, nowMs),
                                ),
                            ),
                        ),
                    ),
                    provenance = RideProvenance(
                        sourceProvider = SourceProvider.NATIVE_GPS,
                        integrityFlag = IntegrityFlag.CLEAN,
                        socialVisibilityEligible = true,
                    ),
                ),
            )
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
        }
    }

    private fun seedDebugPr6FixtureIfNeeded(appGraph: com.traverse.app.di.TraVerseAppGraph) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val nowMs = appGraph.clock.nowEpochMs()
            val bikes = appGraph.storage.getAllBikes()
            val bikeId = if (bikes.isEmpty()) {
                val created = Bike(
                    id = appGraph.idGenerator.next(),
                    name = "Canyon Grizl CF 7",
                    brand = "LIGHT_GRAVEL",
                    isPrimary = true,
                    cumulativeDistanceMeters = 28_400.0,
                    createdAtMs = nowMs,
                )
                appGraph.storage.saveBike(created)
                appGraph.maintenanceStore?.setChainWearFraction(created.id, bikeTotalKm = 28.4, wearFraction = 0.65f)
                appGraph.maintenanceStore?.setPadsWearFraction(created.id, bikeTotalKm = 28.4, wearFraction = 0.42f)
                created.id
            } else {
                bikes.first().id
            }

            if (appGraph.storage.getAllPrivacyZones().isEmpty()) {
                appGraph.storage.savePrivacyZone(
                    PrivacyZone(
                        id = appGraph.idGenerator.next(),
                        name = "Дом",
                        kind = PrivacyZoneKind.HOME,
                        centerLatDeg = 55.7420,
                        centerLonDeg = 37.6020,
                        radiusMeters = 500.0,
                        jitterLatDeg = 0.0005,
                        jitterLonDeg = 0.0005,
                        createdAtMs = nowMs,
                        active = true,
                    ),
                )
            }

            if (appGraph.storage.getAllRegionPacks().isEmpty()) {
                appGraph.storage.saveRegionPack(
                    RegionPack(
                        packId = "ru-mow-moscow",
                        name = "Москва",
                        sizeBytes = 94L * 1024L * 1024L,
                        packVersion = "v1",
                        graphEpochId = "moscow-2026",
                        hexDenominatorVersion = 1,
                        valhallaTileIds = emptyList(),
                        totalRideableHexCount = 120L,
                        isDownloaded = true,
                        isHomePack = true,
                        downloadedAtMs = nowMs,
                    ),
                )
            }

            if (appGraph.storage.getMainRidesOnly().isEmpty() || requestedActivePackId == "by-hm-minsk") {
                val seedCenter = if (requestedActivePackId == "by-hm-minsk") {
                    GeoCoordinate(53.9045, 27.5590)
                } else {
                    GeoCoordinate(55.7558, 37.6173)
                }
                val centerCell = runCatching { appGraph.h3.cell(seedCenter, 10) }.getOrNull()
                if (centerCell != null) {
                    val islandSet = LinkedHashSet<HexId>().apply { add(centerCell) }
                    var frontier = listOf(centerCell)
                    repeat(3) {
                        val next = ArrayList<HexId>()
                        for (cell in frontier) {
                            for (n in runCatching { appGraph.h3.gridDiskK1(cell) }.getOrDefault(emptyList())) {
                                if (islandSet.add(n)) next.add(n)
                            }
                        }
                        frontier = next
                    }
                    // Add a scenic hex ribbon along riverfront for unmistakable geometric H3 hex contours
                    val corridorEnd = if (requestedActivePackId == "by-hm-minsk") {
                        GeoCoordinate(53.9140, 27.5420)
                    } else {
                        GeoCoordinate(55.7310, 37.5990)
                    }
                    for (step in 0..24) {
                        val t = step / 24.0
                        val pt = GeoCoordinate(
                            seedCenter.latDeg * (1.0 - t) + corridorEnd.latDeg * t,
                            seedCenter.lonDeg * (1.0 - t) + corridorEnd.lonDeg * t,
                        )
                        runCatching { appGraph.h3.cell(pt, 10) }.getOrNull()?.let { c ->
                            islandSet.add(c)
                            for (n in runCatching { appGraph.h3.gridDiskK1(c) }.getOrDefault(emptyList()).take(2)) {
                                islandSet.add(n)
                            }
                        }
                    }
                    val res7 = islandSet.mapNotNull { runCatching { appGraph.h3.parent(it, 7) }.getOrNull() }.toSet()
                    val startRes8 = runCatching { appGraph.h3.cell(seedCenter, 8) }.getOrNull()
                        ?: HexId(0x881f1d4817fffffL)
                    val rideId = appGraph.idGenerator.next()
                    val ride = Ride(
                        id = rideId,
                        riderId = appGraph.riderId,
                        bikeId = bikeId,
                        questId = appGraph.idGenerator.next(),
                        title = if (requestedActivePackId == "by-hm-minsk") {
                            "Свислочь · Минск"
                        } else {
                            "Набережные Москвы"
                        },
                        startedAtMs = nowMs - 3_600_000L,
                        endedAtMs = nowMs,
                        distanceMeters = 28_400.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = islandSet,
                        res7FilterHexIds = res7,
                        track = Track(
                            id = appGraph.idGenerator.next(),
                            rideId = rideId,
                            segments = listOf(
                                TrackSegment(
                                    index = 0,
                                    points = listOf(
                                        TrackPoint(seedCenter.latDeg, seedCenter.lonDeg, nowMs - 3_600_000L),
                                        TrackPoint(corridorEnd.latDeg, corridorEnd.lonDeg, nowMs),
                                    ),
                                ),
                            ),
                        ),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.NATIVE_GPS,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = true,
                        ),
                    )
                    appGraph.storage.saveRide(ride)
                }
            }
            appGraph.maintenanceStore?.refreshFromStorage()
        }
    }

    private fun seedDebugRideHistoryFixtureIfNeeded(appGraph: com.traverse.app.di.TraVerseAppGraph) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val nowMs = appGraph.clock.nowEpochMs()
            val existingBikes = appGraph.storage.getAllBikes()
            val gravelBikeId = existingBikes.firstOrNull { it.name.contains("Grizl") }?.id ?: run {
                val created = Bike(
                    id = appGraph.idGenerator.next(),
                    name = "Canyon Grizl CF 7",
                    brand = "LIGHT_GRAVEL",
                    isPrimary = existingBikes.isEmpty(),
                    cumulativeDistanceMeters = 47_100.0,
                    createdAtMs = nowMs - 86_400_000L * 10L,
                )
                appGraph.storage.saveBike(created)
                created.id
            }
            val roadBikeId = existingBikes.firstOrNull { it.name.contains("Tarmac") }?.id ?: run {
                val created = Bike(
                    id = appGraph.idGenerator.next(),
                    name = "Specialized Tarmac SL7",
                    brand = "ROAD",
                    isPrimary = false,
                    cumulativeDistanceMeters = 41_200.0,
                    createdAtMs = nowMs - 86_400_000L * 5L,
                )
                appGraph.storage.saveBike(created)
                created.id
            }

            if (appGraph.storage.getAllPrivacyZones().isEmpty()) {
                appGraph.storage.savePrivacyZone(
                    PrivacyZone(
                        id = appGraph.idGenerator.next(),
                        name = "Дом",
                        kind = PrivacyZoneKind.HOME,
                        centerLatDeg = 55.7420,
                        centerLonDeg = 37.6020,
                        radiusMeters = 500.0,
                        jitterLatDeg = 0.0004,
                        jitterLonDeg = 0.0004,
                        createdAtMs = nowMs - 86_400_000L,
                        active = true,
                    ),
                )
            }

            if (appGraph.storage.getAllRideSummaries().size < 3) {
                val startRes8 = runCatching { appGraph.h3.cell(GeoCoordinate(55.7558, 37.6173), 8) }.getOrNull()
                    ?: HexId(0x881f1d4817fffffL)
                val baseCell = runCatching { appGraph.h3.cell(GeoCoordinate(55.7558, 37.6173), 10) }.getOrNull()
                val ringCells = buildSet {
                    if (baseCell != null) {
                        add(baseCell)
                        addAll(runCatching { appGraph.h3.gridDiskK1(baseCell) }.getOrDefault(emptyList()))
                    }
                }
                val res7Cells = ringCells.mapNotNull { runCatching { appGraph.h3.parent(it, 7) }.getOrNull() }.toSet()

                val ride1Id = appGraph.idGenerator.next()
                val seg1Points = List(14) { idx ->
                    val frac = idx / 13.0
                    val lat = 55.7420 + frac * 0.0180
                    val lon = 37.6020 + frac * 0.0220
                    val alt = 126.0 + kotlin.math.sin(frac * kotlin.math.PI) * 54.0 + idx * 1.4
                    TrackPoint(lat, lon, nowMs - 5_400_000L + idx * 180_000L, altitudeMeters = alt)
                }
                val seg2Points = List(12) { idx ->
                    val frac = idx / 11.0
                    val lat = 55.7625 + frac * 0.0110
                    val lon = 37.6280 + frac * 0.0160
                    val alt = 148.0 + kotlin.math.sin(frac * kotlin.math.PI) * 38.0
                    TrackPoint(lat, lon, nowMs - 2_400_000L + idx * 180_000L, altitudeMeters = alt)
                }
                appGraph.storage.saveRide(
                    Ride(
                        id = ride1Id,
                        riderId = appGraph.riderId,
                        bikeId = gravelBikeId,
                        title = "Набережные Москвы · Вечерний круг",
                        startedAtMs = nowMs - 5_400_000L,
                        endedAtMs = nowMs - 600_000L,
                        distanceMeters = 28_400.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = ringCells,
                        res7FilterHexIds = res7Cells,
                        track = Track(
                            id = appGraph.idGenerator.next(),
                            rideId = ride1Id,
                            segments = listOf(
                                TrackSegment(index = 0, points = seg1Points),
                                TrackSegment(index = 1, points = seg2Points),
                            ),
                        ),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.NATIVE_GPS,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = true,
                        ),
                    ),
                )

                val ride2Id = appGraph.idGenerator.next()
                appGraph.storage.saveRide(
                    Ride(
                        id = ride2Id,
                        riderId = appGraph.riderId,
                        bikeId = roadBikeId,
                        title = "Лосиный Остров · Гравийный прогон",
                        startedAtMs = nowMs - 90_000_000L,
                        endedAtMs = nowMs - 84_600_000L,
                        distanceMeters = 41_200.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = ringCells.take(5).toSet(),
                        res7FilterHexIds = res7Cells,
                        track = Track(
                            id = appGraph.idGenerator.next(),
                            rideId = ride2Id,
                            segments = listOf(
                                TrackSegment(
                                    index = 0,
                                    points = listOf(
                                        TrackPoint(55.7920, 37.6850, nowMs - 90_000_000L, altitudeMeters = 142.0),
                                        TrackPoint(55.8140, 37.7210, nowMs - 87_000_000L, altitudeMeters = 168.0),
                                        TrackPoint(55.8290, 37.7520, nowMs - 84_600_000L, altitudeMeters = 151.0),
                                    ),
                                ),
                            ),
                        ),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.FILE_IMPORT_GPX,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = true,
                        ),
                    ),
                )

                val ride3Id = appGraph.idGenerator.next()
                appGraph.storage.saveRide(
                    Ride(
                        id = ride3Id,
                        riderId = appGraph.riderId,
                        bikeId = gravelBikeId,
                        title = "Крылатские Холмы · Интервалы",
                        startedAtMs = nowMs - 172_800_000L,
                        endedAtMs = nowMs - 169_500_000L,
                        distanceMeters = 18_700.0,
                        startH3Res8 = startRes8,
                        unlockedHexIds = ringCells.take(4).toSet(),
                        res7FilterHexIds = res7Cells,
                        track = Track(
                            id = appGraph.idGenerator.next(),
                            rideId = ride3Id,
                            segments = listOf(
                                TrackSegment(
                                    index = 0,
                                    points = listOf(
                                        TrackPoint(55.7580, 37.4190, nowMs - 172_800_000L, altitudeMeters = 135.0),
                                        TrackPoint(55.7640, 37.4310, nowMs - 171_000_000L, altitudeMeters = 192.0),
                                        TrackPoint(55.7560, 37.4250, nowMs - 169_500_000L, altitudeMeters = 140.0),
                                    ),
                                ),
                            ),
                        ),
                        provenance = RideProvenance(
                            sourceProvider = SourceProvider.NATIVE_GPS,
                            integrityFlag = IntegrityFlag.CLEAN,
                            socialVisibilityEligible = true,
                        ),
                    ),
                )
            }
            appGraph.maintenanceStore?.refreshFromStorage()
        }
    }

    private fun seedDebugGarageOverdueIfNeeded(appGraph: com.traverse.app.di.TraVerseAppGraph) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val bikes = appGraph.storage.getAllBikes()
            for (target in bikes) {
                val totalKm = target.cumulativeDistanceMeters / 1000.0
                // Seed honest overdue chain (+40 km past 500 km limit -> 0%) and healthy 54% pads for Smart Garage 3.0 QA.
                appGraph.maintenanceStore?.setWearOffsets(
                    target.id,
                    com.traverse.app.di.BikeWearOffsets(
                        chainKmOffset = totalKm - 540.0,
                        chainLimitKm = 500.0,
                        padsKmOffset = totalKm - 690.0,
                        padsLimitKm = 1500.0,
                    ),
                )
            }
            appGraph.maintenanceStore?.refreshFromStorage()
        }
    }

    private fun applyDebugActivePackIfDebuggable(
        appGraph: com.traverse.app.di.TraVerseAppGraph,
        packId: String,
    ) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        appGraph.localPreferences.activeRegionPackId = packId
        runBlocking {
            val packDir = java.io.File(appGraph.regionPacksRoot, packId)
            val meta = com.traverse.app.di.RegionPackManifestParser.parseInstalledDirectory(packDir)
            if (meta != null) {
                appGraph.regionPackInstallCoordinator.persistInstalledPack(meta)
            }
            appGraph.regionPackInstallCoordinator.activateInstalledPack(packId)
        }
    }

    private fun applyDebugV21ShowcaseIfDebuggable(
        appGraph: com.traverse.app.di.TraVerseAppGraph,
    ) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val nowMs = appGraph.clock.nowEpochMs()
            if (requestedDebugSavedRoutesSheet || requestedDebugRouteBuilderScrub) {
                val sampleGpx = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <gpx version="1.1"><trk><name>Набережные и Парк Горького</name><trkseg>
                    <trkpt lat="55.7313" lon="37.6001"><ele>128</ele></trkpt>
                    <trkpt lat="55.7270" lon="37.5917"><ele>134</ele></trkpt>
                    <trkpt lat="55.7220" lon="37.5824"><ele>142</ele></trkpt>
                    <trkpt lat="55.7186" lon="37.5744"><ele>156</ele></trkpt>
                    <trkpt lat="55.7130" lon="37.5648"><ele>149</ele></trkpt>
                    <trkpt lat="55.7115" lon="37.5551"><ele>138</ele></trkpt>
                    </trkseg></trk></gpx>
                """.trimIndent()
                appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
                delay(150L)
                val existingSaved = appGraph.atlasMapViewModel.uiState.value.savedRoutes
                if (existingSaved.none { it.title == "Набережные и Парк Горького" }) {
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ImportGpxForNavigation(sampleGpx))
                    delay(200L)
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SaveCurrentPlannedRoute("Набережные и Парк Горького"))
                    delay(150L)
                } else if (requestedDebugRouteBuilderScrub) {
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ImportGpxForNavigation(sampleGpx))
                    delay(200L)
                }
                if (requestedDebugRouteBuilderScrub) {
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
                    val demoPins = listOf(
                        GeoCoordinate(55.7313, 37.6001),
                        GeoCoordinate(55.7248, 37.5880),
                        GeoCoordinate(55.7186, 37.5744),
                        GeoCoordinate(55.7115, 37.5551),
                    )
                    runCatching { appGraph.ensureRoutingOpenForPack() }
                    for (pin in demoPins) {
                        appGraph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.TapMapForExactWaypoint(
                                coordinate = pin,
                                hitRadiusMeters = 10.0,
                                riderOrigin = demoPins.first(),
                                viewportOrigin = demoPins[1],
                                packBBox = com.traverse.domain.quest.RegionBBox(55.57, 55.92, 37.32, 37.88),
                                regionName = "Москва",
                            ),
                        )
                        delay(120L)
                    }
                    // Ensure elevation profile is populated even if routing.tar wasn't opened yet
                    if ((appGraph.atlasMapViewModel.uiState.value.plannedRouteMetrics?.elevationProfileMeters?.size ?: 0) < 2) {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ImportGpxForNavigation(sampleGpx))
                        delay(150L)
                    }
                }
            }
            if (requestedDebugHudShowcase) {
                val poly = com.traverse.domain.quest.QuestRouteMetricsCalculator.encodePolyline(
                    listOf(
                        GeoCoordinate(55.7313, 37.6001),
                        GeoCoordinate(55.7332, 37.6030),
                        GeoCoordinate(55.7341, 37.6038),
                        GeoCoordinate(55.7364, 37.6020),
                        GeoCoordinate(55.7380, 37.6010),
                    ),
                )
                val odinRoute = Route(
                    id = appGraph.idGenerator.next(),
                    name = "Крымская набережная",
                    encodedPolyline = poly,
                    distanceMeters = 14_200.0,
                    createdAtMs = nowMs,
                    maneuvers = listOf(
                        RouteManeuver(
                            type = OdinManeuverType.RIGHT,
                            beginShapeIndex = 1,
                            endShapeIndex = 2,
                            lengthMeters = 112.0,
                            timeSeconds = 18.0,
                            streetName = "ул. Остоженка",
                            coordinate = GeoCoordinate(55.7332, 37.6030),
                        ),
                        RouteManeuver(
                            type = OdinManeuverType.LEFT,
                            beginShapeIndex = 2,
                            endShapeIndex = 3,
                            lengthMeters = 280.0,
                            timeSeconds = 36.0,
                            streetName = "Пречистенская наб.",
                            coordinate = GeoCoordinate(55.7341, 37.6038),
                        ),
                        RouteManeuver(
                            type = OdinManeuverType.DESTINATION,
                            beginShapeIndex = 4,
                            endShapeIndex = 4,
                            lengthMeters = 0.0,
                            timeSeconds = 0.0,
                            coordinate = GeoCoordinate(55.7380, 37.6010),
                        ),
                    ),
                )
                appGraph.activeRideHudViewModel.onIntent(
                    ActiveRideHudIntent.StartRide(
                        riderId = appGraph.riderId,
                        title = "Крымская набережная",
                        navigationRoute = odinRoute,
                        navigationWaypoints = listOf(GeoCoordinate(55.7313, 37.6001), GeoCoordinate(55.7380, 37.6010)),
                    ),
                )
                delay(150L)
                val livePts = listOf(
                    TrackPoint(55.7313, 37.6001, nowMs - 40_000L, altitudeMeters = 128.0, speedMps = 6.2),
                    TrackPoint(55.7318, 37.6009, nowMs - 25_000L, altitudeMeters = 131.0, speedMps = 6.5),
                    TrackPoint(55.7322, 37.6015, nowMs - 10_000L, altitudeMeters = 135.0, speedMps = 6.8),
                    TrackPoint(55.7324, 37.6018, nowMs - 2_000L, altitudeMeters = 137.0, speedMps = 6.9),
                )
                for (pt in livePts) {
                    val cell = runCatching { appGraph.h3.cell(GeoCoordinate(pt.latDeg, pt.lonDeg), 10) }.getOrNull()
                    appGraph.activeRideHudViewModel.onIntent(
                        ActiveRideHudIntent.RecordFix(point = pt, discoveredHexId = cell),
                    )
                }
                delay(150L)
            }
            if (requestedDebugPostRideClean || requestedDebugPostcardShare) {
                val rides = appGraph.storage.getAllRideSummaries()
                val firstRide = rides.firstOrNull { it.distanceMeters >= 5_000.0 } ?: rides.firstOrNull()
                if (firstRide != null) {
                    val precomputed = PostRideSummaryModel(
                        rideId = firstRide.id,
                        defaultTitle = firstRide.title ?: "Набережные Москвы · Вечерний круг",
                        newHexesCount = 24,
                        cityPercentBefore = 18.9,
                        cityPercentAfter = 19.2,
                        largestClusterDelta = 12,
                        distanceMeters = firstRide.distanceMeters,
                        activeDurationMs = 52L * 60_000L,
                        averageSpeedKmh = 21.8,
                        elevationGainMeters = 194.0,
                        overdueMaintenanceAlert = "Пора обслужить: Цепь",
                        hasQuarantinedSegments = false,
                        isSocialShareEligible = true,
                    )
                    appGraph.postRideSummaryViewModel.onIntent(
                        PostRideSummaryIntent.LoadRide(
                            rideId = firstRide.id,
                            precomputedSummary = precomputed,
                        ),
                    )
                    delay(200L)
                    if (requestedDebugPostcardShare) {
                        appGraph.postRideSummaryViewModel.onIntent(
                            PostRideSummaryIntent.PrepareExportPreview(seed = nowMs, forSocialShare = true),
                        )
                        delay(200L)
                    }
                }
            }
        }
    }

    private fun seedDebugGarageV22ShowcaseIfNeeded(
        appGraph: com.traverse.app.di.TraVerseAppGraph,
        triggerUndo: Boolean,
    ) {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return
        runBlocking {
            val nowMs = appGraph.clock.nowEpochMs()
            val dayMs = 86_400_000L
            val existingBikes = appGraph.storage.getAllBikes()
            val bike = existingBikes.firstOrNull { it.isPrimary } ?: existingBikes.firstOrNull() ?: run {
                val created = Bike(
                    id = appGraph.idGenerator.next(),
                    name = "Canyon Grizl CF 7",
                    brand = "LIGHT_GRAVEL",
                    isPrimary = true,
                    cumulativeDistanceMeters = 1_428_000.0,
                    createdAtMs = nowMs - 120L * dayMs,
                )
                appGraph.storage.saveBike(created)
                created
            }
            val totalMeters = maxOf(bike.cumulativeDistanceMeters, 1_428_000.0)
            if (bike.cumulativeDistanceMeters < totalMeters) {
                appGraph.storage.saveBike(bike.copy(cumulativeDistanceMeters = totalMeters))
            }

            // Replace schedules cleanly for deterministic Smart Garage 2.2 showcase
            appGraph.storage.deleteMaintenanceSchedulesForBike(bike.id)
            val chainId = appGraph.idGenerator.next()
            val padsId = appGraph.idGenerator.next()
            val tiresId = appGraph.idGenerator.next()
            val sealantId = appGraph.idGenerator.next()

            val schedules = listOf(
                Triple(
                    MaintenanceSchedule(
                        id = chainId,
                        bikeId = bike.id,
                        componentName = "Цепь",
                        intervalMeters = 500_000.0,
                        intervalDays = null,
                        lastServicedAtMs = nowMs - 14L * dayMs,
                        lastServicedOdometerMeters = totalMeters - 540_000.0, // +40 km overdue -> 0%
                    ),
                    MaintenanceComponentPreset.CHAIN,
                    "Восковая смазка Squirt",
                ),
                Triple(
                    MaintenanceSchedule(
                        id = padsId,
                        bikeId = bike.id,
                        componentName = "Колодки",
                        intervalMeters = 1_500_000.0,
                        intervalDays = null,
                        lastServicedAtMs = nowMs - 25L * dayMs,
                        lastServicedOdometerMeters = totalMeters - 690_000.0, // 54% remaining
                    ),
                    MaintenanceComponentPreset.BRAKE_PADS,
                    "Shimano L05A органика",
                ),
                Triple(
                    MaintenanceSchedule(
                        id = tiresId,
                        bikeId = bike.id,
                        componentName = "Покрышки",
                        intervalMeters = 4_000_000.0,
                        intervalDays = null,
                        lastServicedAtMs = nowMs - 40L * dayMs,
                        lastServicedOdometerMeters = totalMeters - 880_000.0, // 78% remaining
                    ),
                    MaintenanceComponentPreset.TIRES,
                    "Pirelli Cinturato Gravel H 40мм",
                ),
                Triple(
                    MaintenanceSchedule(
                        id = sealantId,
                        bikeId = bike.id,
                        componentName = "Герметик",
                        intervalMeters = null,
                        intervalDays = 90,
                        lastServicedAtMs = nowMs - 74L * dayMs, // 18% remaining (16 days left)
                        lastServicedOdometerMeters = totalMeters,
                    ),
                    MaintenanceComponentPreset.TUBELESS_SEALANT,
                    "Stan's NoTubes 60 мл",
                ),
            )
            for ((sched, preset, note) in schedules) {
                appGraph.storage.saveMaintenanceSchedule(sched)
                appGraph.storage.upsertMaintenanceScheduleMeta(
                    MaintenanceScheduleMetaRecord(
                        scheduleId = sched.id.value,
                        presetKind = preset.name,
                        notes = note,
                        lastAlertedCycleToken = null,
                        createdAtMs = nowMs - 30L * dayMs,
                    ),
                )
            }

            // Seed multi-month maintenance history if empty
            if (appGraph.storage.listMaintenanceHistoryForBike(bike.id.value).isEmpty()) {
                val historyEntries = listOf(
                    MaintenanceHistoryRecord(
                        id = appGraph.idGenerator.next().value,
                        bikeId = bike.id.value,
                        scheduleId = chainId.value,
                        componentName = "Цепь",
                        presetKind = MaintenanceComponentPreset.CHAIN.name,
                        actionLabel = "Смазал",
                        servicedAtMs = nowMs - 4L * dayMs,
                        odometerMeters = totalMeters - 95_000.0,
                        notes = "Squirt Wax после дождя на набережной",
                    ),
                    MaintenanceHistoryRecord(
                        id = appGraph.idGenerator.next().value,
                        bikeId = bike.id.value,
                        scheduleId = padsId.value,
                        componentName = "Колодки",
                        presetKind = MaintenanceComponentPreset.BRAKE_PADS.name,
                        actionLabel = "Заменил",
                        servicedAtMs = nowMs - 11L * dayMs,
                        odometerMeters = totalMeters - 240_000.0,
                        notes = "Shimano L05A органика, перед + зад",
                    ),
                    MaintenanceHistoryRecord(
                        id = appGraph.idGenerator.next().value,
                        bikeId = bike.id.value,
                        scheduleId = sealantId.value,
                        componentName = "Герметик",
                        presetKind = MaintenanceComponentPreset.TUBELESS_SEALANT.name,
                        actionLabel = "Обновил",
                        servicedAtMs = nowMs - 38L * dayMs,
                        odometerMeters = totalMeters - 610_000.0,
                        notes = "Долил по 60 мл Stan's в оба колеса",
                    ),
                    MaintenanceHistoryRecord(
                        id = appGraph.idGenerator.next().value,
                        bikeId = bike.id.value,
                        scheduleId = tiresId.value,
                        componentName = "Покрышки",
                        presetKind = MaintenanceComponentPreset.TIRES.name,
                        actionLabel = "Заменил",
                        servicedAtMs = nowMs - 65L * dayMs,
                        odometerMeters = totalMeters - 980_000.0,
                        notes = "Поставил Pirelli Cinturato Gravel H 40мм",
                    ),
                )
                for (rec in historyEntries) {
                    appGraph.storage.insertMaintenanceHistoryEntry(rec)
                }
            }
            appGraph.maintenanceStore?.refreshFromStorage()
            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
            delay(200L)
            if (triggerUndo) {
                appGraph.bikeGarageViewModel.onIntent(
                    BikeGarageIntent.RecordComponentServiced(scheduleId = sealantId, notes = "Свежий герметик 60 мл"),
                )
                delay(200L)
            }
        }
    }

    companion object {
        const val EXTRA_START_SCREEN: String = "start_screen"
        const val EXTRA_THEME_MODE: String = "theme_mode"
        const val EXTRA_VISUAL_PRESET: String = "visual_preset"
        const val EXTRA_PREVIEW_FIXTURES: String = "preview_fixtures"
        const val EXTRA_SEED_PR6_FIXTURE: String = "seed_pr6_fixture"
        const val EXTRA_SEED_RIDE_HISTORY_FIXTURE: String = "seed_ride_history_fixture"
        const val EXTRA_DEBUG_CAMERA_LAT: String = "debug_camera_lat"
        const val EXTRA_DEBUG_CAMERA_LON: String = "debug_camera_lon"
        const val EXTRA_DEBUG_CAMERA_ZOOM: String = "debug_camera_zoom"
        const val EXTRA_DEBUG_CAMERA_TILT: String = "debug_camera_tilt"
        const val EXTRA_DEBUG_CAMERA_BEARING: String = "debug_camera_bearing"
        const val EXTRA_ACTIVE_PACK_ID: String = "active_pack_id"
        const val EXTRA_DEBUG_SEARCH_QUERY: String = "debug_search_query"
        const val EXTRA_DEBUG_SAVED_ROUTES_SHEET: String = "debug_saved_routes_sheet"
        const val EXTRA_DEBUG_LAYERS_SHEET: String = "debug_layers_sheet"
        const val EXTRA_DEBUG_SHOW_RELIEF: String = "debug_show_relief"
        const val EXTRA_DEBUG_SHOW_FOG: String = "debug_show_fog"
        const val EXTRA_DEBUG_SEED_MOSCOW_QA: String = "debug_seed_moscow_qa"
        const val EXTRA_DEBUG_GARAGE_OVERDUE: String = "debug_garage_overdue"
        const val EXTRA_DEBUG_ROUTE_BUILDER_SCRUB: String = "debug_route_builder_scrub"
        const val EXTRA_DEBUG_HUD_SHOWCASE: String = "debug_hud_showcase"
        const val EXTRA_DEBUG_POST_RIDE_CLEAN: String = "debug_post_ride_clean"
        const val EXTRA_DEBUG_POSTCARD_SHARE: String = "debug_postcard_share"
        const val EXTRA_DEBUG_GARAGE_V22_SHOWCASE: String = "debug_garage_v22_showcase"
        const val EXTRA_DEBUG_GARAGE_ADD_SHEET: String = "debug_garage_add_sheet"
        const val EXTRA_DEBUG_GARAGE_HISTORY_SHEET: String = "debug_garage_history_sheet"
        const val EXTRA_DEBUG_GARAGE_TRIGGER_UNDO: String = "debug_garage_trigger_undo"
        const val EXTRA_DEBUG_TIMELAPSE_EXPORT_MP4: String = "debug_timelapse_export_mp4"
        const val EXTRA_DEBUG_PRO_OVERRIDE: String = "debug_pro_override"
    }
}
