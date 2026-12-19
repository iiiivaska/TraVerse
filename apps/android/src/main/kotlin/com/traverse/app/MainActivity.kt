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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.traverse.app.ui.TraVerseAppRoot
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.model.Bike
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private var requestedDebugDestination by mutableStateOf<TraVerseDestination?>(null)
    private var requestedThemeOverride by mutableStateOf<TvThemeMode?>(null)
    private var requestedPreviewFixtures by mutableStateOf(false)
    private var requestedSeedPr6Fixture by mutableStateOf(false)
    private var requestedDebugCamera by mutableStateOf<DebugCameraOverride?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyDebugRouteIntent(intent)
        val appGraph = (application as TraVerseApplication).appGraph
        if (requestedSeedPr6Fixture) {
            seedDebugPr6FixtureIfNeeded(appGraph)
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
        applyDebugRouteIntent(intent)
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
        val camLat = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LAT, Double.NaN)
        val camLon = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LON, Double.NaN)
        val camZoom = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_ZOOM, Double.NaN)
        requestedDebugCamera = if (camLat.isFinite() && camLon.isFinite() && camZoom.isFinite()) {
            DebugCameraOverride(latDeg = camLat, lonDeg = camLon, zoom = camZoom)
        } else {
            null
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

            if (appGraph.storage.getMainRidesOnly().isEmpty()) {
                val centerCell = runCatching { appGraph.h3.cell(GeoCoordinate(55.7558, 37.6173), 10) }.getOrNull()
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
                    val res7 = islandSet.mapNotNull { runCatching { appGraph.h3.parent(it, 7) }.getOrNull() }.toSet()
                    val startRes8 = runCatching { appGraph.h3.cell(GeoCoordinate(55.7558, 37.6173), 8) }.getOrNull()
                        ?: HexId(0x881f1d4817fffffL)
                    val rideId = appGraph.idGenerator.next()
                    val ride = Ride(
                        id = rideId,
                        riderId = appGraph.riderId,
                        bikeId = bikeId,
                        questId = appGraph.idGenerator.next(),
                        title = "Набережные Москвы · Остров H3",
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
                                        TrackPoint(55.7510, 37.6110, nowMs - 3_600_000L),
                                        TrackPoint(55.7590, 37.6240, nowMs),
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

    companion object {
        const val EXTRA_START_SCREEN: String = "start_screen"
        const val EXTRA_THEME_MODE: String = "theme_mode"
        const val EXTRA_PREVIEW_FIXTURES: String = "preview_fixtures"
        const val EXTRA_SEED_PR6_FIXTURE: String = "seed_pr6_fixture"
        const val EXTRA_DEBUG_CAMERA_LAT: String = "debug_camera_lat"
        const val EXTRA_DEBUG_CAMERA_LON: String = "debug_camera_lon"
        const val EXTRA_DEBUG_CAMERA_ZOOM: String = "debug_camera_zoom"
    }
}
