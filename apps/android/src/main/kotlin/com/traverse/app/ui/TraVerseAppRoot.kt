package com.traverse.app.ui

import android.app.Activity
import com.traverse.app.di.AtlasOfflineRoutes
import com.traverse.app.ui.flows.AtlasOfflineRoutePanel
import com.traverse.app.ui.flows.AtlasRouteDraft
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.BuildConfig
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.di.BikeWearOffsets
import com.traverse.app.di.BillingStorefrontCatalog
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.di.RegionPackInstallCoordinator
import com.traverse.app.di.RegionPackManifestParser
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.ui.components.LiveMapCameraPolicy
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.MapCameraCycleStage
import com.traverse.app.ui.components.MapLayerVisibility
import com.traverse.app.ui.components.TraVerseBottomNavigationBar
import com.traverse.app.ui.components.rememberAndroidReduceMotion
import com.traverse.app.ui.flows.AtlasTimeLapseScreen
import com.traverse.app.ui.flows.AtlasTimeLapseUiFormatter
import com.traverse.app.ui.flows.DataMilestoneShareCardScreen
import com.traverse.app.ui.flows.GarageBikeDetailDefaultScreen
import com.traverse.app.ui.flows.GarageEditBikeScreen
import com.traverse.app.ui.flows.ImportLocalBulkZipScreen
import com.traverse.app.ui.flows.ConfirmedRideProgressSection
import com.traverse.app.ui.flows.ConfirmedRideProgressTarget
import com.traverse.app.ui.flows.JournalLogbookScreen
import com.traverse.app.ui.flows.MapHomeColdStartFogScreen
import com.traverse.app.ui.flows.MapHomeDarkScreen
import com.traverse.app.ui.flows.MapHomeDefaultScreen
import com.traverse.app.ui.flows.MapHomeOfflineScreen
import com.traverse.app.ui.flows.MapReliefModeToggleScreen
import com.traverse.app.ui.flows.OnboardingImportHealthOneTapScreen
import com.traverse.app.ui.flows.OnboardingRegionPackDownloadingScreen
import com.traverse.app.ui.flows.OnboardingTrialSoftSkipScreen
import com.traverse.app.ui.flows.OnboardingWelcomeZeroLoginScreen
import com.traverse.app.ui.flows.PaywallProFreeComparisonScreen
import com.traverse.app.ui.flows.PaywallProOfferScreen
import com.traverse.app.ui.flows.PostRideAntiCheatQuarantineScreen
import com.traverse.app.ui.flows.PostRideShareCardPrivacyZoneScreen
import com.traverse.app.ui.flows.RideDetailExportHelper
import com.traverse.app.ui.flows.RideDetailScreen
import com.traverse.app.ui.flows.RideSilhouetteBuilder
import com.traverse.app.ui.flows.RideHudActiveSunlightScreen
import com.traverse.app.ui.flows.RideHudGpsLostTunnelScreen
import com.traverse.app.ui.flows.SettingsBackupManualZipScreen
import com.traverse.app.ui.flows.SettingsHubScreen
import com.traverse.app.ui.flows.SettingsPrivacyZoneEditScreen
import com.traverse.app.ui.io.AndroidActivityImportBuilder
import com.traverse.app.ui.io.AndroidAtlasBackupGateway
import com.traverse.app.ui.io.AndroidHeadingSensorController
import com.traverse.app.ui.io.AndroidLocationFeedController
import com.traverse.app.ui.io.AndroidLocationFeedMapper
import com.traverse.app.ui.io.AndroidPermissionRequestDecision
import com.traverse.app.ui.io.AndroidPostcardRenderer
import com.traverse.app.ui.io.AndroidRuntimePermissionPolicy
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.io.AndroidTimeLapseMp4Exporter
import com.traverse.app.ui.io.AndroidWalCrashRecovery
import com.traverse.app.ui.io.MilestonePostcardLayout
import com.traverse.app.ui.io.TraVerseRideRecordingService
import com.traverse.app.ui.model.BikeGarageIntentFactory
import com.traverse.app.ui.model.BikeGarageWearHelper
import com.traverse.app.ui.model.BikeProfileRouteSyncPolicy
import com.traverse.app.ui.model.BikeSaveWearPersistenceHelper
import com.traverse.app.ui.model.InitialQuestTriggerPolicy
import com.traverse.app.ui.model.ManualRoutePackChangePolicy
import com.traverse.app.ui.model.PendingBikeWearDraft
import com.traverse.app.ui.model.PendingNewBikeSave
import com.traverse.app.ui.model.PrivacyZoneChooserAction
import com.traverse.app.ui.model.PrivacyZoneEditorCoordinator
import com.traverse.app.ui.model.PrivacyZoneStatusFormatter
import com.traverse.app.ui.model.forRide
import com.traverse.app.ui.model.resolveRideHud
import com.traverse.app.ui.model.showAvailability
import com.traverse.app.ui.model.RideHudActiveTimer
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.RootTab
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.GpsSignalQuality
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.HeadingSource
import com.traverse.domain.navigation.MapCameraTrackingEngine
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.navigation.OfflineCoverageStatus
import com.traverse.domain.navigation.PackCoverageCandidate
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SmartFogLoopGenerator
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.domain.territory.TerritoryIslandStats
import com.traverse.domain.territory.TerritoryMilestoneEvaluation
import com.traverse.domain.territory.TerritoryMilestoneEvaluator
import com.traverse.presentation.atlas.AtlasMapEffect
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.AtlasMapViewModel
import com.traverse.presentation.garage.BikeGarageEffect
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.history.RideDetailEffect
import com.traverse.presentation.history.RideDetailIntent
import com.traverse.presentation.history.RideHistoryIntent
import com.traverse.presentation.history.RideSourceFilter
import com.traverse.presentation.imports.BulkImportEffect
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.packs.RegionPackCatalogDescriptor
import com.traverse.presentation.packs.RegionPackManagerEffect
import com.traverse.presentation.packs.RegionPackManagerIntent
import com.traverse.presentation.packs.RegionPackManagerViewModel
import com.traverse.presentation.paywall.PaywallEffect
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.privacy.PrivacyZoneEffect
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import com.traverse.presentation.timelapse.AtlasTimeLapseEffect
import com.traverse.presentation.timelapse.AtlasTimeLapseIntent
import com.traverse.storage.AtlasDatabaseSummary
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun resolveActiveBikeProfile(
    activeBikeBrand: String?,
    onboardingBikeStyle: BikeValhallaProfile,
): BikeValhallaProfile =
    activeBikeBrand?.let { BikeValhallaProfile.fromBikeBrand(it) } ?: onboardingBikeStyle

internal fun computeGpsSignalLostDurationMs(
    nowMs: Long,
    lastSignalTimestampMs: Long?,
    rideStartedAtMs: Long?,
): Long {
    val lastFixTs = lastSignalTimestampMs ?: rideStartedAtMs
    return if (lastFixTs != null && lastFixTs > 0L) {
        (nowMs - lastFixTs).coerceAtLeast(0L)
    } else {
        0L
    }
}

@Composable
fun TraVerseAppRoot(
    appGraph: TraVerseAppGraph,
    initialDestination: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
    initialThemeOverride: TvThemeMode? = null,
    usePreviewFixtures: Boolean = false,
    openActiveHudRequestToken: Int = 0,
    hudActiveTimer: RideHudActiveTimer = TraVerseRideRecordingService.sharedRideHudActiveTimer,
    debugInitialSavedRoutesSheet: Boolean = false,
    debugInitialLayersSheet: Boolean = false,
    debugInitialShowRelief: Boolean = false,
    debugInitialShowFog: Boolean = true,
    debugInitialScrubFraction: Float? = null,
    debugInitialHudMapOverlay: Boolean = false,
    debugInitialSearchQuery: String? = null,
    debugInitialGarageAddSheet: Boolean = false,
    debugInitialGarageHistorySheet: Boolean = false,
    debugAutoStartTimeLapseVideoExport: Boolean = false,
    debugProOverride: Boolean = false,
    onActiveThemeChanged: ((TvThemeMode) -> Unit)? = null,
) {
    val context = LocalContext.current
    val activeHudState by appGraph.activeRideHudViewModel.uiState.collectAsStateWithLifecycle()
    var navState by rememberSaveable(
        initialDestination,
        stateSaver = TraVerseNavigationState.saver(initialDestination),
    ) {
        mutableStateOf(
            TraVerseNavigationState.initialForLaunch(
                initialDestination = initialDestination,
                isRideActive = appGraph.activeRideHudViewModel.uiState.value.isRideActive,
            ),
        )
    }
    var fallbackDescentOverridden by remember { mutableStateOf(false) }
    var editingPrivacyZoneId by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingPrivacyZone by rememberSaveable { mutableStateOf(false) }
    var pendingChoosePrivacyZone by remember { mutableStateOf(false) }
    var isPrivacySaveInFlight by remember { mutableStateOf(false) }
    var privacyRadiusSliderOverride by remember { mutableStateOf<Float?>(null) }
    var privacyStatusMessage by remember { mutableStateOf<String?>(null) }
    var privacyStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var chainWearSliderOverride by remember { mutableStateOf<Float?>(null) }
    var padsWearSliderOverride by remember { mutableStateOf<Float?>(null) }
    var editingGarageBikeId by rememberSaveable { mutableStateOf<String?>(null) }
    var isEditingExistingBike by rememberSaveable { mutableStateOf(false) }
    var pendingNewBikeSave by remember { mutableStateOf<PendingNewBikeSave?>(null) }
    var garageUndoSnapshot by remember { mutableStateOf<Pair<UuidV7, BikeWearOffsets>?>(null) }
    var garageUndoMessage by remember { mutableStateOf<String?>(null) }
    var timeLapseStatusMessage by remember { mutableStateOf<String?>(null) }
    var timeLapseStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var isTimeLapseExporting by remember { mutableStateOf(false) }
    var hideHomeOnMilestonePostcard by rememberSaveable { mutableStateOf(true) }
    var diagnosticsStatusMessage by remember { mutableStateOf<String?>(null) }
    var diagnosticsStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    val reduceMotion = rememberAndroidReduceMotion()
    var themeSelection by rememberSaveable(appGraph, initialThemeOverride, initialDestination) {
        mutableStateOf(
            when {
                initialThemeOverride == TvThemeMode.AtlasDark ||
                    initialDestination == TraVerseDestination.MapHomeDark ||
                    initialDestination == TraVerseDestination.RideHudActiveNight -> AppThemeSelection.OBSIDIAN
                else -> appGraph.localPreferences.themeSelection
            },
        )
    }
    var onboardingBikeStyle by rememberSaveable(appGraph) {
        mutableStateOf(appGraph.localPreferences.onboardingBikeStyle)
    }
    var autoPauseEnabled by rememberSaveable(appGraph) {
        mutableStateOf(appGraph.localPreferences.isAutoPauseEnabled)
    }
    var capturedPostcardMapBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var rideSilhouettes by remember { mutableStateOf<Map<UuidV7, List<List<Pair<Float, Float>>>>>(emptyMap()) }
    var scrubbedElevationFraction by remember(debugInitialScrubFraction) { mutableStateOf(debugInitialScrubFraction) }
    var gpsSignalLostDurationMs by remember { mutableStateOf(0L) }
    val isSystemDark = isSystemInDarkTheme()
    val userDarkThemeEnabled = remember(themeSelection, isSystemDark) {
        themeSelection.resolvePreset(isSystemDark) == TvVisualPreset.OBSIDIAN
    }
    val density = LocalDensity.current
    var lastRoutedBikeProfile by remember { mutableStateOf<BikeValhallaProfile?>(null) }
    var pendingPromotePrimaryBikeId by remember { mutableStateOf<UuidV7?>(null) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var backupStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var isBackupBusy by remember { mutableStateOf(false) }
    var shareStatusMessage by remember { mutableStateOf<String?>(null) }
    var shareStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var rideDetailStatusMessage by remember { mutableStateOf<String?>(null) }
    var rideDetailStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var milestoneShareStatusMessage by remember { mutableStateOf<String?>(null) }
    var milestoneShareStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var isMilestonePostcardRendering by remember { mutableStateOf(false) }
    var territoryEvaluation by remember(appGraph) {
        mutableStateOf(
            TerritoryMilestoneEvaluation(
                islandStats = TerritoryIslandStats.EMPTY,
                shareableHexCount = 0,
                excludedHealthKitOnlyHexCount = 0,
                activePackMasteryPercent = 0.0,
                exploredPackCount = 0,
                achievements = TerritoryMilestoneEvaluator.evaluateAchievements(
                    unlockedHexes = emptySet(),
                    neighborResolver = HexNeighborResolver { emptyList() },
                ).achievements,
            ),
        )
    }
    var questExportStatusMessage by remember { mutableStateOf<String?>(null) }
    var questExportStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var manualRouteExportStatusMessage by remember { mutableStateOf<String?>(null) }
    var manualRouteExportStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var importReadErrorMessage by remember { mutableStateOf<String?>(null) }
    var selectedImportArchiveName by rememberSaveable { mutableStateOf<String?>(null) }
    var activeImportStagingDir by remember { mutableStateOf<File?>(null) }
    var questVariantIndex by rememberSaveable { mutableStateOf(0) }
    var currentQuestSectorTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var liveQuestMetrics by remember { mutableStateOf(QuestRouteMetrics.empty()) }
    var liveQuestRoutePoints by remember { mutableStateOf<List<GeoCoordinate>>(emptyList()) }
    var hasInitialAtlasLoaded by remember(appGraph) { mutableStateOf(false) }
    var liveHudElapsedMs by remember(appGraph, hudActiveTimer) {
        mutableStateOf(hudActiveTimer.elapsedActiveMs(SystemClock.elapsedRealtime()))
    }
    val lastLiveCoordinate by appGraph.lastLiveCoordinate.collectAsStateWithLifecycle()
    val lastLocationSignal by appGraph.lastLocationSignal.collectAsStateWithLifecycle()
    val isHudVoiceEnabled by appGraph.voiceGuidanceController.isVoiceEnabled.collectAsStateWithLifecycle()
    val liveRouteProgress by appGraph.voiceGuidanceController.routeProgress.collectAsStateWithLifecycle()
    val headingController = remember(context) { AndroidHeadingSensorController(context) }
    val compassSample by headingController.heading.collectAsStateWithLifecycle()
    var databaseSummary by remember {
        mutableStateOf(
            AtlasDatabaseSummary(
                mainRideCount = 0,
                totalRideCount = 0,
                unlockedHexCount = 0,
                activePrivacyZoneCount = 0,
                bikeCount = 0,
                mainDatabaseSizeBytes = 0L,
            ),
        )
    }
    val locationController = remember(context) { AndroidLocationFeedController(context) }
    var hasLocationPermission by remember(locationController) {
        mutableStateOf(locationController.hasAnyLocationPermission())
    }
    var locationPermissionDenied by remember { mutableStateOf(false) }
    var hasRequestedLocationPermission by rememberSaveable { mutableStateOf(false) }
    var showPermissionRationale by rememberSaveable { mutableStateOf(false) }
    var pendingRideTitle by remember { mutableStateOf<String?>(null) }
    var requestedRideTitle by remember { mutableStateOf("Заезд") }
    var startWithAtlasRoute by rememberSaveable { mutableStateOf(false) }
    var hasDeferredRegionPackToWifi by rememberSaveable { mutableStateOf(false) }
    var billingCatalog by remember { mutableStateOf(BillingStorefrontCatalog.offlineDefault()) }
    val uiScope = rememberCoroutineScope()
    val mapHost = LocalMapHost.current
    val defaultCameraSnapshot = remember {
        CameraTrackingSnapshot(
            mode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
            resumeModeAfterAutoRecenter = MapCameraTrackingMode.FOLLOW_NORTH_UP,
            cameraBearingDeg = 0.0,
            cameraPitchDeg = 0.0,
            smoothedHeadingDeg = null,
            headingSource = HeadingSource.NONE,
            freePanStartedAtMs = null,
            autoRecenterRemainingSeconds = null,
            shouldShowCompassRose = false,
            animateCamera = true,
        )
    }
    val emptyCameraFlow = remember { MutableStateFlow(defaultCameraSnapshot) }
    val emptyCycleStageFlow = remember { MutableStateFlow(MapCameraCycleStage.CENTER_2D) }
    val emptyLayerFlow = remember { MutableStateFlow(MapLayerVisibility()) }
    val emptyCameraCenterFlow = remember { MutableStateFlow<GeoCoordinate?>(null) }
    val emptyCameraZoomFlow = remember { MutableStateFlow(LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM) }
    val cameraSnapshot by (mapHost?.cameraSnapshot ?: emptyCameraFlow).collectAsStateWithLifecycle()
    val cameraCycleStage by (mapHost?.cameraCycleStage ?: emptyCycleStageFlow).collectAsStateWithLifecycle()
    val is3dPitchActive = cameraCycleStage == MapCameraCycleStage.COURSE_3D_50 ||
        (mapHost?.debugCameraOverride?.tilt ?: 0.0) > 15.0
    val layerVisibility by (mapHost?.layerVisibility ?: emptyLayerFlow).collectAsStateWithLifecycle()
    var postcardPreset by remember {
        mutableStateOf(
            if (themeSelection.resolvePreset(isSystemDark) == TvVisualPreset.OBSIDIAN) {
                TvVisualPreset.OBSIDIAN
            } else {
                TvVisualPreset.ALABASTER
            },
        )
    }
    LaunchedEffect(themeSelection, isSystemDark) {
        postcardPreset = if (themeSelection.resolvePreset(isSystemDark) == TvVisualPreset.OBSIDIAN) {
            TvVisualPreset.OBSIDIAN
        } else {
            TvVisualPreset.ALABASTER
        }
    }
    var showMapLayersSheet by remember(debugInitialLayersSheet) { mutableStateOf(debugInitialLayersSheet) }
    LaunchedEffect(debugInitialLayersSheet, debugInitialShowRelief, debugInitialShowFog, mapHost) {
        if (debugInitialLayersSheet || debugInitialShowRelief || !debugInitialShowFog) {
            mapHost?.updateLayerVisibility { current ->
                current.copy(
                    showRelief = if (debugInitialLayersSheet || debugInitialShowRelief) true else current.showRelief,
                    showFog = debugInitialShowFog,
                )
            }
        }
    }
    val activeCameraCenter by (mapHost?.activeCameraCenter ?: emptyCameraCenterFlow).collectAsStateWithLifecycle()
    val activeCameraZoom by (mapHost?.activeCameraZoom ?: emptyCameraZoomFlow).collectAsStateWithLifecycle()
    val atlasRootState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
    val rideHudRootState by appGraph.activeRideHudViewModel.uiState.collectAsStateWithLifecycle()
    val garageRootState by appGraph.bikeGarageViewModel.uiState.collectAsStateWithLifecycle()
    val privacyRootState by appGraph.privacyZoneViewModel.uiState.collectAsStateWithLifecycle()
    val packManagerState by appGraph.regionPackManagerViewModel.uiState.collectAsStateWithLifecycle()
    val packDownloadState by appGraph.regionPackInstallCoordinator.uiState.collectAsStateWithLifecycle()
    val packCatalog by appGraph.regionPackInstallCoordinator.catalog.collectAsStateWithLifecycle()
    val emptyWearOffsetsFlow = remember { MutableStateFlow(emptyMap<String, com.traverse.app.di.BikeWearOffsets>()) }
    val wearOffsetsByBikeId by (appGraph.maintenanceStore?.wearOffsets ?: emptyWearOffsetsFlow).collectAsStateWithLifecycle()

    val activePrivacyZoneCount = remember(privacyRootState.zones) {
        privacyRootState.zones.count { it.active }
    }
    val activeBikeItem = remember(garageRootState.bikes, garageRootState.activeBikeId) {
        garageRootState.bikes.firstOrNull { it.bike.id == garageRootState.activeBikeId }
            ?: garageRootState.bikes.firstOrNull()
    }
    val activeBikeProfile = remember(activeBikeItem, onboardingBikeStyle) {
        resolveActiveBikeProfile(
            activeBikeBrand = activeBikeItem?.bike?.brand,
            onboardingBikeStyle = onboardingBikeStyle,
        )
    }

    val resolveInstalledPackBBox: () -> RegionPackCatalogBBox? = {
        val dl = appGraph.regionPackInstallCoordinator.uiState.value
        if (dl is RegionPackDownloadUiState.Installed && dl.bbox != null) {
            dl.bbox
        } else {
            val packId = appGraph.localPreferences.activeRegionPackId
            appGraph.regionPackInstallCoordinator.catalog.value
                ?.packs
                ?.firstOrNull { it.packId == packId }
                ?.bbox
        }
    }

    val resolvePlannerPackBBoxOverride: () -> RegionBBox? = {
        if (appGraph.atlasMapViewModel.uiState.value.installedPackBBoxes.isNotEmpty()) {
            null
        } else {
            resolveInstalledPackBBox()?.let { RegionBBox(it.minLat, it.maxLat, it.minLon, it.maxLon) }
        }
    }

    val refreshDatabaseSummary: () -> Unit = {
        uiScope.launch {
            val summary = withContext(Dispatchers.IO) {
                runCatching {
                    appGraph.storage.getDatabaseSummary(appGraph.computeMainDatabaseSizeBytes())
                }.getOrNull()
            }
            if (summary != null) {
                databaseSummary = summary
            }
        }
    }

    val requestQuestCalculation: (Int) -> Unit = { variant ->
        uiScope.launch {
            val bboxRaw = resolveInstalledPackBBox()
            val center = LiveMapCameraPolicy.resolveRecenterTarget(
                hasLocationPermission = false,
                lastKnownUserLocation = null,
                installedPackBBox = bboxRaw,
            )
            val regionBBox = bboxRaw?.let {
                RegionBBox(minLat = it.minLat, maxLat = it.maxLat, minLon = it.minLon, maxLon = it.maxLon)
            }
            val unlockedHexIds = appGraph.atlasMapViewModel.uiState.value.territory.unlockedHexes
                .mapTo(HashSet()) { it.id }
            val plan = withContext(Dispatchers.Default) {
                QuestRouteMetricsCalculator.fogQuestWaypoints(
                    center = center,
                    bbox = regionBBox,
                    unlockedHexIds = unlockedHexIds,
                    cellResolver = { lat, lon ->
                        runCatching { appGraph.h3.cell(GeoCoordinate(lat, lon), 10) }.getOrNull()
                    },
                    variantIndex = variant,
                )
            }
            currentQuestSectorTitle = plan.sectorTitleRu
            appGraph.routingAdapter.setDefaultBikeProfile(activeBikeProfile)
            val routingOpened = withContext(Dispatchers.IO) {
                runCatching { appGraph.ensureRoutingOpenForPack() }.getOrDefault(false)
            }
            if (routingOpened || appGraph.routingAdapter.isOpen()) {
                lastRoutedBikeProfile = activeBikeProfile
                appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.CalculateRoute(plan.waypoints))
            }
        }
    }

    LaunchedEffect(activeBikeProfile, atlasRootState.isRoutingInProgress, atlasRootState.isManualRouteBuilderActive, atlasRootState.isExactRouteBuilderActive) {
        appGraph.routingAdapter.setDefaultBikeProfile(activeBikeProfile)
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetActiveBikeProfile(activeBikeProfile))
        if (atlasRootState.isManualRouteBuilderActive ||
            atlasRootState.selectedRouteHexes.isNotEmpty() ||
            atlasRootState.isExactRouteBuilderActive ||
            atlasRootState.exactWaypoints.isNotEmpty()
        ) {
            lastRoutedBikeProfile = activeBikeProfile
            return@LaunchedEffect
        }
        val decision = BikeProfileRouteSyncPolicy.evaluate(
            previousProfile = lastRoutedBikeProfile,
            currentProfile = activeBikeProfile,
            hasPlannedRoute = atlasRootState.plannedRoute != null,
            isRoutingInProgress = atlasRootState.isRoutingInProgress,
        )
        lastRoutedBikeProfile = decision.nextLastRoutedProfile
        if (decision.shouldRecompute) {
            requestQuestCalculation(questVariantIndex)
        }
    }

    val sensorLifecycleOwner = LocalLifecycleOwner.current
    val isHeadingRelevantScreen = navState.current.isMapHomeDestination ||
        navState.current == TraVerseDestination.RideHudActiveSunlight ||
        navState.current == TraVerseDestination.RideHudActiveNight
    DisposableEffect(
        sensorLifecycleOwner,
        headingController,
        locationController,
        isHeadingRelevantScreen,
        hasLocationPermission,
        usePreviewFixtures,
    ) {
        fun startForegroundSensors() {
            if (!isHeadingRelevantScreen) return
            headingController.start()
            if (hasLocationPermission && !usePreviewFixtures) {
                // INVARIANT: foreground signal feed only updates lastLocationSignal (onFix is no-op so FGS WAL recording is never duplicated).
                locationController.startListening(
                    onFix = {},
                    onSignal = { signal -> appGraph.updateLastLocationSignal(signal) },
                )
            } else {
                locationController.stopListening()
            }
        }

        fun stopForegroundSensors() {
            headingController.stop()
            locationController.stopListening()
        }

        if (sensorLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            startForegroundSensors()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> startForegroundSensors()
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
                -> stopForegroundSensors()
                else -> Unit
            }
        }
        sensorLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            sensorLifecycleOwner.lifecycle.removeObserver(observer)
            stopForegroundSensors()
        }
    }

    LaunchedEffect(compassSample, mapHost, activeHudState.phase, lastLocationSignal) {
        val sample = compassSample ?: return@LaunchedEffect
        mapHost?.onCompassUpdate(
            sample = sample,
            speedMps = lastLocationSignal?.speedMps,
            isActiveRideRecording = activeHudState.phase == RideRecordingPhase.RECORDING,
        )
    }

    LaunchedEffect(lastLocationSignal, mapHost, compassSample, activeHudState.phase) {
        val signal = lastLocationSignal ?: return@LaunchedEffect
        mapHost?.onLocationSignal(
            signal = signal,
            compassSample = compassSample,
            isActiveRideRecording = activeHudState.phase == RideRecordingPhase.RECORDING,
        )
    }

    LaunchedEffect(activeHudState.phase, activeHudState.startedAtMs) {
        liveHudElapsedMs = hudActiveTimer.onStateChanged(
            phase = activeHudState.phase,
            startedAtMs = activeHudState.startedAtMs,
            nowMonoMs = SystemClock.elapsedRealtime(),
        )
        if (activeHudState.phase == RideRecordingPhase.IDLE || activeHudState.phase == RideRecordingPhase.SUMMARY) {
            appGraph.updateLastLiveCoordinate(null)
            gpsSignalLostDurationMs = 0L
        }
        while (activeHudState.phase == RideRecordingPhase.RECORDING) {
            delay(1_000L)
            val nowMs = System.currentTimeMillis()
            liveHudElapsedMs = hudActiveTimer.elapsedActiveMs(SystemClock.elapsedRealtime())
            mapHost?.onHudTick(nowMs = nowMs, isActiveRideRecording = true)
            gpsSignalLostDurationMs = computeGpsSignalLostDurationMs(
                nowMs = nowMs,
                lastSignalTimestampMs = appGraph.lastLocationSignal.value?.timestampMs,
                rideStartedAtMs = activeHudState.startedAtMs,
            )
        }
    }

    LaunchedEffect(packDownloadState, atlasRootState.regionPacks) {
        if (atlasRootState.activeRegionPackId != null) return@LaunchedEffect
        val installedDir = (packDownloadState as? RegionPackDownloadUiState.Installed)?.packDir ?: return@LaunchedEffect
        val installedPackId = installedDir.name
        if (atlasRootState.regionPacks.any { it.packId == installedPackId }) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SelectRegionPack(installedPackId))
        }
    }

    LaunchedEffect(
        packDownloadState,
        hasInitialAtlasLoaded,
        atlasRootState.isLoading,
        atlasRootState.isManualRouteBuilderActive,
        atlasRootState.isExactRouteBuilderActive,
        usePreviewFixtures,
    ) {
        if (InitialQuestTriggerPolicy.shouldAutoGenerateQuest(
                usePreviewFixtures = usePreviewFixtures,
                isPackInstalled = packDownloadState is RegionPackDownloadUiState.Installed,
                hasAtlasLoadedOnce = hasInitialAtlasLoaded,
                isAtlasLoading = atlasRootState.isLoading,
                hasPlannedRoute = atlasRootState.plannedRoute != null,
                isRoutingInProgress = atlasRootState.isRoutingInProgress,
                isManualRouteBuilderActive = atlasRootState.isManualRouteBuilderActive || atlasRootState.isExactRouteBuilderActive,
            )
        ) {
            requestQuestCalculation(questVariantIndex)
        }
    }

    LaunchedEffect(
        atlasRootState.plannedRoute,
        atlasRootState.plannedRouteMetrics,
        atlasRootState.territory.unlockedHexes,
        atlasRootState.activeRegionPack?.name,
        activeBikeProfile,
        currentQuestSectorTitle,
    ) {
        val route = atlasRootState.plannedRoute
        val manualMetrics = atlasRootState.plannedRouteMetrics
        val regionName = atlasRootState.activeRegionPack?.name ?: "Атлас"
        val unlockedIds = atlasRootState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
        val (points, metrics) = withContext(Dispatchers.Default) {
            val decoded = if (route != null) {
                QuestRouteMetricsCalculator.decodePolyline(route.encodedPolyline, route.polylinePrecision)
            } else {
                emptyList()
            }
            val computed = when {
                manualMetrics != null -> manualMetrics
                decoded.size >= 2 -> QuestRouteMetricsCalculator.compute(
                    routePoints = decoded,
                    alreadyUnlockedHexIds = unlockedIds,
                    cellResolver = { lat, lon ->
                        runCatching { appGraph.h3.cell(GeoCoordinate(lat, lon), 10) }.getOrNull()
                    },
                    elevationResolver = { lat, lon ->
                        appGraph.demElevationProvider.elevationMeters(lat, lon)
                    },
                    profile = activeBikeProfile,
                    regionName = regionName,
                    sectorTitle = currentQuestSectorTitle,
                )
                else -> QuestRouteMetrics.empty(profile = activeBikeProfile, regionName = regionName)
            }
            decoded to computed
        }
        liveQuestRoutePoints = points
        liveQuestMetrics = metrics
    }

    val questProjection = remember(liveQuestMetrics, atlasRootState.isRoutingInProgress) {
        TraVerseUiProjector.projectQuest(
            metrics = liveQuestMetrics,
            isRoutingInProgress = atlasRootState.isRoutingInProgress,
        )
    }
    val manualRouteProjection = remember(
        atlasRootState,
        manualRouteExportStatusMessage,
        manualRouteExportStatusTone,
    ) {
        TraVerseUiProjector.projectManualRouteBuilder(
            state = atlasRootState,
            exportToastMessage = manualRouteExportStatusMessage,
            exportToastTone = manualRouteExportStatusTone,
        )
    }
    val exactRouteProjection = remember(
        atlasRootState,
        liveQuestMetrics,
        manualRouteExportStatusMessage,
        manualRouteExportStatusTone,
    ) {
        TraVerseUiProjector.projectExactRouteBuilder(
            state = atlasRootState,
            fallbackMetrics = liveQuestMetrics.takeIf { atlasRootState.plannedRoute != null },
            exportToastMessage = manualRouteExportStatusMessage,
            exportToastTone = manualRouteExportStatusTone,
        )
    }
    val elevationScrubReadout = remember(
        scrubbedElevationFraction,
        liveQuestRoutePoints,
        liveQuestMetrics.elevationProfileMeters,
        liveQuestMetrics.distanceKm,
        atlasRootState.elevationScrubSamples,
    ) {
        val frac = scrubbedElevationFraction ?: return@remember null
        val exactSample = appGraph.atlasMapViewModel.sampleElevationAt(frac.toDouble())
        if (exactSample != null) {
            val sign = if (exactSample.gradePercent >= 0.05) "+" else ""
            com.traverse.app.ui.model.ElevationScrubReadout(
                fraction = frac,
                coordinate = exactSample.coordinate,
                distanceKmText = "${TraVerseUiProjector.formatDecimalCommaRu(exactSample.distanceKm, 1)} км",
                altitudeMetersText = "${exactSample.elevationMeters.roundToInt()} м",
                gradePercentText = "$sign${TraVerseUiProjector.formatDecimalCommaRu(exactSample.gradePercent, 1)}%",
            )
        } else {
            TraVerseUiProjector.computeElevationScrubReadout(
                fraction = frac,
                routePoints = liveQuestRoutePoints,
                elevationProfileMeters = liveQuestMetrics.elevationProfileMeters,
                totalDistanceKm = liveQuestMetrics.distanceKm,
            )
        }
    }
    LaunchedEffect(elevationScrubReadout, mapHost) {
        mapHost?.updateElevationScrubCoordinate(elevationScrubReadout?.coordinate)
    }
    val coverageAssessment = remember(
        lastLiveCoordinate,
        activeCameraCenter,
        atlasRootState.activeRegionPackId,
        atlasRootState.regionPacks,
        packCatalog,
    ) {
        val catalogById = packCatalog?.packs.orEmpty().associateBy { it.packId }
        val candidates = atlasRootState.regionPacks.mapNotNull { pack ->
            val bbox = catalogById[pack.packId]?.bbox ?: return@mapNotNull null
            PackCoverageCandidate(
                packId = pack.packId,
                name = pack.name,
                bbox = RegionBBox(bbox.minLat, bbox.maxLat, bbox.minLon, bbox.maxLon),
                isDownloaded = pack.isDownloaded,
            )
        }
        if (candidates.isEmpty()) {
            null
        } else {
            MapCameraTrackingEngine.classifyOfflineCoverage(
                targetCoordinate = lastLiveCoordinate ?: activeCameraCenter,
                activePackId = atlasRootState.activeRegionPackId,
                packs = candidates,
            )
        }
    }
    val mapSignalHud = remember(
        hasLocationPermission,
        lastLocationSignal,
        cameraSnapshot,
        coverageAssessment,
        atlasRootState.isOffline,
    ) {
        val fixAgeMs = lastLocationSignal?.timestampMs?.let { ts ->
            (System.currentTimeMillis() - ts).coerceAtLeast(0L)
        }
        TraVerseUiProjector.projectMapSignalHud(
            hasLocationPermission = hasLocationPermission,
            horizontalAccuracyMeters = lastLocationSignal?.horizontalAccuracyMeters,
            fixAgeMs = fixAgeMs,
            cameraSnapshot = cameraSnapshot,
            coverageAssessment = coverageAssessment,
            isOffline = atlasRootState.isOffline,
        )
    }

    val legacyGuidanceFixUsable = gpsSignalLostDurationMs <= 10_000 &&
        (mapSignalHud.gpsQuality == GpsSignalQuality.EXCELLENT || mapSignalHud.gpsQuality == GpsSignalQuality.GOOD)

    val selectAppTheme: (AppThemeSelection) -> Unit = { next ->
        themeSelection = next
        appGraph.localPreferences.themeSelection = next
    }

    val enterExactRouteBuilder: () -> Unit = {
        manualRouteExportStatusMessage = null
        scrubbedElevationFraction = null
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetActiveBikeProfile(activeBikeProfile))
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.EnterExactRouteBuilder)
    }

    val exitExactRouteBuilder: () -> Unit = {
        manualRouteExportStatusMessage = null
        scrubbedElevationFraction = null
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ExitExactRouteBuilder)
    }

    val removeExactWaypoint: (UuidV7) -> Unit = { waypointId ->
        manualRouteExportStatusMessage = null
        val regionBBox = resolvePlannerPackBBoxOverride()
        uiScope.launch {
            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.RemoveExactWaypoint(
                    id = waypointId,
                    riderOrigin = lastLiveCoordinate,
                    viewportOrigin = activeCameraCenter,
                    packBBox = regionBBox,
                    regionName = atlasRootState.activeRegionPack?.name,
                ),
            )
        }
    }

    val setRoutingPreferences: (RoutingPreferences) -> Unit = { prefs ->
        appGraph.localPreferences.routingPreferences = prefs
        uiScope.launch {
            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetRoutingPreferences(prefs))
        }
    }

    var smartLoopAccessJob by remember(appGraph) { mutableStateOf<Job?>(null) }
    val triggerSmartFogLoop: (LoopDistancePreset?, FogLoopStrategy?, Boolean) -> Unit = { preset, strategy, shuffle ->
        manualRouteExportStatusMessage = null
        scrubbedElevationFraction = null
        val vm = appGraph.atlasMapViewModel
        if (preset != null) vm.onIntent(AtlasMapIntent.SetSmartLoopPreset(preset))
        if (strategy != null) vm.onIntent(AtlasMapIntent.SetSmartLoopStrategy(strategy))
        smartLoopAccessJob?.cancel()
        smartLoopAccessJob = uiScope.launch {
            val bounds = appGraph.worldMountedPacks.value.mountedPacks.associate { pack ->
                val box = pack.bbox
                pack.packId to RegionBBox(box.minLat, box.maxLat, box.minLon, box.maxLon)
            }
            val dispatched = try {
                vm.generateAndroidSmartLoop(
                    origin = appGraph.lastLiveCoordinate.value,
                    shuffle = shuffle,
                    bounds = bounds,
                    storage = appGraph.storage,
                    entitlementEngine = appGraph.entitlementEngine,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                manualRouteExportStatusMessage = "Не удалось проверить доступ к умным петлям"
                return@launch
            }
            if (!dispatched) {
                manualRouteExportStatusMessage = "Для умной петли загрузите офлайн-карту региона"
            }
        }
    }

    val toggleManualRouteBuilder: () -> Unit = {
        manualRouteExportStatusMessage = null
        if (atlasRootState.isManualRouteBuilderActive) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearManualRoute)
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
            if (packDownloadState is RegionPackDownloadUiState.Installed) {
                requestQuestCalculation(questVariantIndex)
            }
        } else {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetActiveBikeProfile(activeBikeProfile))
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(true))
        }
    }

    val removeManualRouteHex: (com.traverse.domain.model.HexId) -> Unit = { hexId ->
        manualRouteExportStatusMessage = null
        val regionBBox = resolvePlannerPackBBoxOverride()
        uiScope.launch {
            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.RemoveManualRouteHex(
                    hexId = hexId,
                    riderOrigin = lastLiveCoordinate,
                    packBBox = regionBBox,
                    regionName = atlasRootState.activeRegionPack?.name,
                ),
            )
        }
    }

    val toggleManualRouteLoop: () -> Unit = {
        manualRouteExportStatusMessage = null
        val regionBBox = resolvePlannerPackBBoxOverride()
        uiScope.launch {
            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.ToggleManualRouteLoop(
                    riderOrigin = lastLiveCoordinate,
                    packBBox = regionBBox,
                    regionName = atlasRootState.activeRegionPack?.name,
                ),
            )
        }
    }

    val clearManualRoute: () -> Unit = {
        manualRouteExportStatusMessage = null
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearManualRoute)
    }

    val exportManualRouteGpx: () -> Unit = {
        uiScope.launch {
            val state = appGraph.atlasMapViewModel.uiState.value
            val route = state.plannedRoute
            if (route == null) {
                manualRouteExportStatusTone = TvToastTone.Info
                manualRouteExportStatusMessage = "Сначала постройте маршрут для экспорта в .GPX"
                return@launch
            }
            try {
                val routeTitle = state.plannedRouteMetrics?.questTitle?.takeIf { it.isNotBlank() }
                    ?: route.name.ifBlank { "Ручной маршрут" }
                val gpxFile = withContext(Dispatchers.IO) {
                    val xml = if (state.exactWaypoints.isNotEmpty()) {
                        PlannedRouteGpxSerializer.serializeWaypoints(
                            route = route,
                            waypoints = state.exactWaypoints,
                            routeName = routeTitle,
                            metadataDescription = "TraVerse · Маршрут (${state.exactWaypoints.size} точек)",
                            elevationResolver = { lat, lon ->
                                appGraph.demElevationProvider.elevationMeters(lat, lon)
                            },
                        )
                    } else {
                        PlannedRouteGpxSerializer.serialize(
                            route = route,
                            selectedHexes = state.selectedRouteHexes,
                            routeName = routeTitle,
                            metadataDescription = "TraVerse · Ручной маршрут (${state.selectedRouteHexes.size} гексов)",
                            elevationResolver = { lat, lon ->
                                appGraph.demElevationProvider.elevationMeters(lat, lon)
                            },
                        )
                    }
                    AndroidShareExportGateway.prepareManualRouteGpx(
                        cacheDir = context.cacheDir,
                        gpxXml = xml,
                    )
                }
                AndroidShareExportGateway.launchQuestGpxSharesheet(
                    context = context,
                    gpxFile = gpxFile,
                    questTitle = routeTitle,
                )
                manualRouteExportStatusTone = TvToastTone.Success
                manualRouteExportStatusMessage = "Маршрут экспортирован в .gpx для Garmin / Wahoo"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                manualRouteExportStatusTone = TvToastTone.Error
                manualRouteExportStatusMessage = appGraph.redactor.redactMessage(
                    err.message ?: "Не удалось экспортировать маршрут в .gpx",
                )
            }
        }
    }

    LaunchedEffect(packCatalog, packDownloadState, navState.current) {
        val descriptors = packCatalog?.packs.orEmpty().map { entry ->
            RegionPackCatalogDescriptor(
                packId = entry.packId,
                displayName = entry.displayName,
                sizeBytes = entry.totalBytes,
                totalRideableHexCount = entry.hexCount.toLong(),
                packVersion = entry.epoch,
                graphEpochId = entry.epoch,
                centerLatDeg = (entry.bbox.minLat + entry.bbox.maxLat) * 0.5,
                centerLonDeg = (entry.bbox.minLon + entry.bbox.maxLon) * 0.5,
                minLatDeg = entry.bbox.minLat,
                maxLatDeg = entry.bbox.maxLat,
                minLonDeg = entry.bbox.minLon,
                maxLonDeg = entry.bbox.maxLon,
                regionGroup = entry.regionGroup,
            )
        }
        val activeId = (packDownloadState as? RegionPackDownloadUiState.Installed)?.packDir?.name
            ?: appGraph.localPreferences.activeRegionPackId
        if (descriptors.isNotEmpty()) {
            appGraph.regionPackManagerViewModel.onIntent(
                RegionPackManagerIntent.RefreshCatalog(
                    catalogPacks = descriptors,
                    activePackId = activeId,
                ),
            )
        } else if (navState.current == TraVerseDestination.MapHomeOffline) {
            appGraph.regionPackManagerViewModel.loadRegionPacks(activeId, debugProOverride)
        }
    }

    LaunchedEffect(
        atlasRootState.territory.unlockedHexes,
        atlasRootState.regionPacks,
        atlasRootState.activeRegionPackId,
        databaseSummary.mainRideCount,
        rideHudRootState.completedRide?.id,
        packCatalog,
        packDownloadState,
    ) {
        val unlockedHexes = atlasRootState.territory.unlockedHexes
        val regionPacks = atlasRootState.regionPacks
        val activePackId = atlasRootState.activeRegionPackId
        val catalogPacks = packCatalog?.packs.orEmpty()
        val evaluation = withContext(Dispatchers.Default) {
            val mainRides = runCatching { appGraph.storage.getMainRidesOnly() }.getOrDefault(emptyList())
            val completedQuests = mainRides.count { it.questId != null }
            val packProgressList = TraVerseUiProjector.buildRegionPackExplorationProgress(
                regionPacks = regionPacks,
                activePackId = activePackId,
                unlockedHexes = unlockedHexes,
                countInPackHexIndex = { packId, shareableIds ->
                    runCatching {
                        appGraph.regionPackHexIndex.countUnlockedHexesInPack(packId, shareableIds)
                    }.getOrNull()
                },
                packBBoxResolver = { packId ->
                    val catalogEntry = catalogPacks.firstOrNull { it.packId == packId }
                    catalogEntry?.bbox ?: runCatching {
                        RegionPackManifestParser.parseInstalledDirectory(
                            packDirectory = File(appGraph.regionPacksRoot, packId),
                            catalogEntry = catalogEntry,
                        )?.bbox
                    }.getOrNull()
                },
                hexCenterResolver = { hex -> appGraph.cachedHexCenter(hex) },
            )
            TerritoryMilestoneEvaluator.evaluateAchievements(
                unlockedHexes = unlockedHexes,
                neighborResolver = HexNeighborResolver { cell ->
                    runCatching { appGraph.h3.gridDiskK1(cell) }.getOrDefault(emptyList())
                },
                regionPacks = packProgressList,
                completedQuestsCount = completedQuests,
            )
        }
        territoryEvaluation = evaluation
    }

    LaunchedEffect(garageRootState.errorMessage) {
        if (!garageRootState.errorMessage.isNullOrBlank()) {
            pendingNewBikeSave = null
        }
    }

    LaunchedEffect(navState.current) {
        if (navState.current == TraVerseDestination.DataHub ||
            navState.current == TraVerseDestination.DataMilestoneShareCard ||
            navState.current == TraVerseDestination.ImportLocalBulkZip ||
            navState.current == TraVerseDestination.SettingsBackupManualZip
        ) {
            refreshDatabaseSummary()
        }
        if (navState.current == TraVerseDestination.DataHub) {
            appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
        }
    }

    LaunchedEffect(mapHost, hasLocationPermission) {
        mapHost?.updateLocationPermission(hasLocationPermission)
    }

    LaunchedEffect(navState.current, usePreviewFixtures) {
        if (!usePreviewFixtures && navState.current.isMapHomeDestination) {
            appGraph.localPreferences.isOnboardingCompleted = true
        }
    }

    val syncLocationAuthorization: () -> Unit = {
        val snapshot = locationController.readPermissionSnapshot(isAppInForeground = true)
        val granted = snapshot.hasFineLocation || snapshot.hasCoarseLocation
        hasLocationPermission = granted
        if (granted) {
            locationPermissionDenied = false
        }
        uiScope.launch {
            appGraph.locationSessionAdapter.onAuthorizationChanged(AndroidLocationFeedMapper.mapAuthorization(snapshot))
            appGraph.locationSessionAdapter.onAccuracyChanged(AndroidLocationFeedMapper.mapAccuracy(snapshot))
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, locationController, hudActiveTimer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncLocationAuthorization()
                liveHudElapsedMs = hudActiveTimer.elapsedActiveMs(SystemClock.elapsedRealtime())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val preferredHudDestination: () -> TraVerseDestination = {
        if (userDarkThemeEnabled || navState.current == TraVerseDestination.MapHomeDark) {
            TraVerseDestination.RideHudActiveNight
        } else {
            TraVerseDestination.RideHudActiveSunlight
        }
    }

    LaunchedEffect(openActiveHudRequestToken) {
        val isAlreadyOnHud = navState.current == TraVerseDestination.RideHudActiveSunlight ||
            navState.current == TraVerseDestination.RideHudActiveNight
        if (TraVerseRideRecordingService.shouldRouteToActiveHud(
                openActiveHudRequested = openActiveHudRequestToken > 0,
                isRideActive = appGraph.activeRideHudViewModel.uiState.value.isRideActive,
                isAlreadyOnHud = isAlreadyOnHud,
            )
        ) {
            navState = navState.navigateTo(preferredHudDestination())
        }
    }

    var explicitRide by remember { mutableStateOf<ActiveRideHudIntent.StartRide?>(null) }
    val beginRideAndEnterHud: (String) -> Unit = { title ->
        val requestedRide = explicitRide
        explicitRide = null
        val activeBikeId = appGraph.bikeGarageViewModel.uiState.value.activeBikeId
        val atlasSnapshot = appGraph.atlasMapViewModel.uiState.value
        val activePlannedRoute = atlasSnapshot.plannedRoute.takeIf { startWithAtlasRoute }
        startWithAtlasRoute = false
        val hudPhase = appGraph.activeRideHudViewModel.uiState.value.phase
        if (hudPhase == RideRecordingPhase.IDLE || hudPhase == RideRecordingPhase.SUMMARY) {
            if (activePlannedRoute == null) appGraph.activeRideHudViewModel.clearNavigationRoute()
            appGraph.activeRideHudViewModel.onIntent(
                requestedRide ?: TraVerseUiProjector.buildStartRideIntent(
                    riderId = appGraph.riderId,
                    bikeId = activeBikeId,
                    plannedRoute = activePlannedRoute,
                    title = title,
                    navigationWaypoints = if (activePlannedRoute != null) atlasSnapshot.plannedNavigationWaypoints else emptyList(),
                    bikeProfile = activeBikeProfile,
                    routingPreferences = atlasSnapshot.routingPreferences,
                ),
            )
        }
        navState = navState.navigateTo(preferredHudDestination())
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasRequestedLocationPermission = true
        syncLocationAuthorization()
        val granted = locationController.hasAnyLocationPermission()
        hasLocationPermission = granted
        locationPermissionDenied = !granted
        showPermissionRationale = false
        val requestedTitle = pendingRideTitle
        pendingRideTitle = null
        if (requestedTitle != null) {
            if (granted) {
                beginRideAndEnterHud(requestedTitle)
            } else {
                navState = navState.navigateTo(preferredHudDestination())
            }
        }
    }

    val requestRideLocationPermissions: (String, Boolean) -> Unit = { title, bypassRationale ->
        requestedRideTitle = title
        syncLocationAuthorization()
        val snapshot = locationController.readPermissionSnapshot(isAppInForeground = true)
        val activity = context as? Activity
        val decision = AndroidRuntimePermissionPolicy.evaluateRideStartDecision(
            hasFineLocation = snapshot.hasFineLocation,
            hasCoarseLocation = snapshot.hasCoarseLocation,
            shouldShowLocationRationale = !bypassRationale && locationController.shouldShowPermissionRationale(activity),
            hasRequestedBefore = hasRequestedLocationPermission,
        )
        when (decision) {
            AndroidPermissionRequestDecision.READY -> {
                locationPermissionDenied = false
                showPermissionRationale = false
                beginRideAndEnterHud(title)
            }

            AndroidPermissionRequestDecision.SHOW_RATIONALE -> {
                pendingRideTitle = title
                showPermissionRationale = true
            }

            AndroidPermissionRequestDecision.REQUEST_SYSTEM -> {
                pendingRideTitle = title
                locationPermissionLauncher.launch(AndroidLocationFeedController.REQUIRED_PERMISSIONS)
            }

            AndroidPermissionRequestDecision.DEGRADED_DENIED -> {
                if (!bypassRationale) {
                    pendingRideTitle = title
                    showPermissionRationale = true
                } else {
                    pendingRideTitle = title
                    locationPermissionLauncher.launch(AndroidLocationFeedController.REQUIRED_PERMISSIONS)
                }
            }
        }
    }

    LaunchedEffect(activeHudState.phase, hasLocationPermission) {
        TraVerseRideRecordingService.syncRecordingServiceForPhase(
            phase = activeHudState.phase,
            hasLocationPermission = hasLocationPermission,
            startService = {
                // INVARIANT: ADR-003 §2.3 — start location FGS from foreground so 1Hz GPS WAL recording survives screen lock.
                TraVerseRideRecordingService.startRecordingService(context, isAppInForeground = true)
            },
            stopService = { TraVerseRideRecordingService.stopRecordingService(context) },
            onMarkSystemInterruption = {
                appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
            },
        )
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uiScope.launch {
            isBackupBusy = true
            try {
                val exported = withContext(Dispatchers.IO) {
                    val result = AndroidAtlasBackupGateway.exportBackup(appGraph)
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: error("Unable to open SAF destination for writing")
                    stream.use { it.write(result.zipBytes) }
                    result
                }
                backupStatusTone = TvToastTone.Success
                backupStatusMessage = "Резервная копия сохранена (${TraVerseUiProjector.formatDatabaseSize(exported.byteCount.toLong())})"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                backupStatusTone = TvToastTone.Error
                backupStatusMessage = appGraph.redactor.redactMessage(err.message ?: "Ошибка экспорта .zip бэкапа")
            } finally {
                isBackupBusy = false
            }
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uiScope.launch {
            isBackupBusy = true
            try {
                val summary = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("Unable to open SAF archive for reading")
                    val bytes = stream.use { AndroidAtlasBackupGateway.readBoundedBytes(it) }
                    AndroidAtlasBackupGateway.restoreBackup(appGraph, bytes).also {
                        appGraph.maintenanceStore?.refreshFromStorage()
                    }
                }
                backupStatusTone = TvToastTone.Success
                backupStatusMessage =
                    "Восстановлено: поездок ${summary.restoredRides}, велосипедов ${summary.restoredBikes}, открытых участков ${summary.rebuiltUnlockedHexCount}"
                appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
                appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
                appGraph.paywallViewModel.onIntent(PaywallIntent.Load(isRideActive = false))
                refreshDatabaseSummary()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                backupStatusTone = TvToastTone.Error
                backupStatusMessage = appGraph.redactor.redactMessage(err.message ?: "Ошибка восстановления .zip бэкапа")
            } finally {
                isBackupBusy = false
            }
        }
    }

    val gpxRouteImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uiScope.launch {
            val gpxXml = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        AndroidAtlasBackupGateway.readBoundedBytes(stream, maxBytes = 8 * 1024 * 1024)
                            .toString(Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (!gpxXml.isNullOrBlank()) {
                appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ImportGpxForNavigation(gpxXml))
            } else {
                manualRouteExportStatusTone = TvToastTone.Error
                manualRouteExportStatusMessage = "Не удалось прочитать GPX-маршрут"
            }
        }
    }

    val activityImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (!AndroidActivityImportBuilder.canStartNewImportSelection(appGraph.bulkImportViewModel.uiState.value.phase)) {
            return@rememberLauncherForActivityResult
        }
        uiScope.launch {
            if (!AndroidActivityImportBuilder.canStartNewImportSelection(appGraph.bulkImportViewModel.uiState.value.phase)) {
                return@launch
            }
            importReadErrorMessage = null
            val previousDir = activeImportStagingDir
            activeImportStagingDir = null
            val prepared = withContext(Dispatchers.IO) {
                previousDir?.deleteRecursively()
                AndroidActivityImportBuilder.prepareCandidatesFromUrisSafely(
                    contentResolver = context.contentResolver,
                    uris = uris,
                    cacheDir = context.cacheDir,
                    appGraph = appGraph,
                )
            }
            prepared.fold(
                onSuccess = { batch ->
                    if (!AndroidActivityImportBuilder.canStartNewImportSelection(appGraph.bulkImportViewModel.uiState.value.phase)) {
                        withContext(Dispatchers.IO) { batch.batchDir.deleteRecursively() }
                        return@fold
                    }
                    activeImportStagingDir = batch.batchDir
                    selectedImportArchiveName = batch.displayLabel
                    appGraph.bulkImportViewModel.onIntent(BulkImportIntent.StartImport(batch.candidates))
                },
                onFailure = { err ->
                    importReadErrorMessage = appGraph.redactor.redactMessage(
                        err.message ?: "Не удалось прочитать выбранные файлы для импорта",
                    )
                },
            )
        }
    }

    val latestDarkThemeEnabled by rememberUpdatedState(userDarkThemeEnabled)
    // INVARIANT: subscribe to buffered HUD lifecycle effects immediately on composition without waiting for WAL crash recovery or initial atlas load.
    LaunchedEffect(appGraph) {
        appGraph.activeRideHudEffects.collect { effect ->
            when (effect) {
                is ActiveRideHudEffect.RideFinalized -> {
                    // INVARIANT: ADR-003 §2.3 — idempotent WAL unlink (TraVerseAppGraph already deletes WAL immediately even without live UI).
                    withContext(Dispatchers.IO) {
                        AndroidWalCrashRecovery.deleteWalFile(appGraph.storagePaths.walDirectory, effect.ride.id)
                    }
                    appGraph.postRideSummaryViewModel.onIntent(
                        PostRideSummaryIntent.LoadRide(
                            rideId = effect.ride.id,
                            precomputedSummary = appGraph.activeRideHudViewModel.uiState.value.postRideSummary,
                            autoPauseEnabled = autoPauseEnabled,
                        ),
                    )
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                    appGraph.bikeGarageViewModel.onIntent(
                        BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(isActiveRideInProgress = false),
                    )
                    appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                    refreshDatabaseSummary()
                    navState = navState.applyActiveRideEffect(effect)
                }

                is ActiveRideHudEffect.EmptyRideDiscarded -> {
                    withContext(Dispatchers.IO) {
                        AndroidWalCrashRecovery.deleteWalFile(appGraph.storagePaths.walDirectory, effect.rideId)
                    }
                    navState = navState.applyActiveRideEffect(effect, isDarkTheme = latestDarkThemeEnabled)
                }

                else -> Unit
            }
        }
    }

    LaunchedEffect(appGraph) {
        val recoveredRides = withContext(Dispatchers.IO) {
            runCatching { AndroidWalCrashRecovery.recoverPendingRides(appGraph) }.getOrDefault(emptyList())
        }
        appGraph.regionPackInstallCoordinator.prefetchCatalog()
        val initialLoadSettled = CompletableDeferred<Unit>()
        val initialLoadObserver = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            var sawLoading = false
            appGraph.atlasMapViewModel.uiState.collect { st ->
                if (st.isLoading) {
                    sawLoading = true
                } else if (sawLoading) {
                    initialLoadSettled.complete(Unit)
                }
            }
        }
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
        appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
        appGraph.paywallViewModel.onIntent(PaywallIntent.Load(isRideActive = false))
        appGraph.regionPackManagerViewModel.loadRegionPacks(appGraph.localPreferences.activeRegionPackId, debugProOverride)
        try {
            withTimeoutOrNull(3_000L) { initialLoadSettled.await() }
        } finally {
            initialLoadObserver.cancel()
            hasInitialAtlasLoaded = true
        }
        if (recoveredRides.isNotEmpty()) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
            appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
        }

        launch {
            appGraph.atlasMapViewModel.effects.collect { effect ->
                when (effect) {
                    is AtlasMapEffect.FlyToCoordinate -> {
                        mapHost?.requestFlyTo(effect.coordinate)
                    }
                    is AtlasMapEffect.SavedRouteSaved -> {
                        manualRouteExportStatusTone = TvToastTone.Success
                        manualRouteExportStatusMessage = "Маршрут сохранён в «Мои маршруты»"
                    }
                    is AtlasMapEffect.SavedRouteLoaded -> {
                        manualRouteExportStatusTone = TvToastTone.Success
                        manualRouteExportStatusMessage = "Маршрут загружен на карту"
                    }
                    AtlasMapEffect.HealthKitRouteBlocked -> {
                        manualRouteExportStatusTone = TvToastTone.Error
                        manualRouteExportStatusMessage = "Данные Apple Health нельзя сохранить как маршрут"
                    }
                    else -> Unit
                }
            }
        }
        launch {
            appGraph.paywallViewModel.effects.collect { effect ->
                if (effect is PaywallEffect.Dismissed) {
                    navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                }
            }
        }
        launch {
            @Suppress("DEPRECATION")
            appGraph.regionPackManagerViewModel.effects.collect { effect ->
                when (effect) {
                    is RegionPackManagerEffect.PaywallRequired -> {
                        navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
                    }
                    is RegionPackManagerEffect.FlyToRegion -> {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                        val box = effect.bbox
                        if (box != null) {
                            mapHost?.requestFlyToBounds(box)
                        }
                    }
                    is RegionPackManagerEffect.PackInstalled,
                    is RegionPackManagerEffect.PackActivated,
                    is RegionPackManagerEffect.PackDeleted,
                    -> {
                        if (ManualRoutePackChangePolicy.shouldClearManualRoute(effect)) {
                            manualRouteExportStatusMessage = null
                            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearManualRoute)
                            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
                            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearExactRoute)
                            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ExitExactRouteBuilder)
                        }
                        appGraph.worldTileRouterCoordinator.refreshFromDisk(force = true)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshMultiPackGazetteer())
                        refreshDatabaseSummary()
                    }
                }
            }
        }
        launch {
            appGraph.privacyZoneViewModel.effects.collect { effect ->
                val currentCoordinator = PrivacyZoneEditorCoordinator(
                    editingPrivacyZoneId = editingPrivacyZoneId,
                    choosingPrivacyZone = choosingPrivacyZone,
                    pendingChoosePrivacyZone = pendingChoosePrivacyZone,
                    isSaveInFlight = isPrivacySaveInFlight,
                )
                when (effect) {
                    is PrivacyZoneEffect.ZoneSaved -> {
                        val updated = currentCoordinator.onZoneSaved(effect.zoneId.value)
                        editingPrivacyZoneId = updated.editingPrivacyZoneId
                        choosingPrivacyZone = updated.choosingPrivacyZone
                        pendingChoosePrivacyZone = updated.pendingChoosePrivacyZone
                        isPrivacySaveInFlight = updated.isSaveInFlight
                        privacyRadiusSliderOverride = null
                        privacyStatusTone = TvToastTone.Success
                        privacyStatusMessage = "Зона приватности сохранена"
                        refreshDatabaseSummary()
                    }
                    PrivacyZoneEffect.PaywallRequired -> {
                        isPrivacySaveInFlight = currentCoordinator.onPaywallRequired().isSaveInFlight
                        navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
                    }
                    is PrivacyZoneEffect.ZoneDeleted -> {
                        val updated = currentCoordinator.onZoneDeleted(effect.zoneId.value)
                        editingPrivacyZoneId = updated.editingPrivacyZoneId
                        isPrivacySaveInFlight = updated.isSaveInFlight
                        privacyRadiusSliderOverride = null
                        privacyStatusTone = TvToastTone.Info
                        privacyStatusMessage = "Зона приватности удалена"
                        refreshDatabaseSummary()
                    }
                }
            }
        }
        launch {
            appGraph.bikeGarageViewModel.effects.collect { effect ->
                when (effect) {
                    is BikeGarageEffect.BikeSaved -> {
                        val pendingCreate = pendingNewBikeSave
                        pendingNewBikeSave = null
                        val currentBikesCount = appGraph.bikeGarageViewModel.uiState.value.bikes.size
                        val shouldReload = BikeSaveWearPersistenceHelper.onBikeSaved(
                            bikeId = effect.bikeId,
                            bikeCountAfterSave = currentBikesCount,
                            pendingNewBike = pendingCreate,
                            assignUnownedRides = { bikeId ->
                                withContext(Dispatchers.IO) {
                                    appGraph.storage.assignUnownedMainRidesToBike(bikeId)
                                }
                            },
                            resolveBikeTotalKm = { bikeId ->
                                withContext(Dispatchers.IO) {
                                    val storedBike = appGraph.storage.getBikeById(bikeId)
                                    val ridesMeters = appGraph.storage.getMainRidesOnly()
                                        .filter { it.bikeId == bikeId }
                                        .sumOf { it.distanceMeters.coerceAtLeast(0.0) }
                                    maxOf(storedBike?.cumulativeDistanceMeters ?: 0.0, ridesMeters) / 1000.0
                                }
                            },
                            persistWearOffsets = { bikeId, offsets ->
                                appGraph.maintenanceStore?.setWearOffsets(bikeId, offsets)
                            },
                        )
                        if (shouldReload) {
                            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                        }
                        if (pendingPromotePrimaryBikeId == effect.bikeId) {
                            pendingPromotePrimaryBikeId = null
                            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.SelectActiveBike(effect.bikeId))
                        }
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                        refreshDatabaseSummary()
                    }
                    is BikeGarageEffect.BikeDeleted -> {
                        pendingNewBikeSave = null
                        chainWearSliderOverride = null
                        padsWearSliderOverride = null
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                        refreshDatabaseSummary()
                    }
                    is BikeGarageEffect.ActiveBikeChanged -> {
                        chainWearSliderOverride = null
                        padsWearSliderOverride = null
                    }
                    is BikeGarageEffect.PaywallRequired -> {
                        // INVARIANT: clear stale pending create draft on Free-tier Paywall so editing bike #1 never overwrites its wear.
                        pendingNewBikeSave = null
                        navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
                    }
                    else -> Unit
                }
            }
        }
        launch {
            appGraph.bulkImportViewModel.effects.collect { effect ->
                if (effect is BulkImportEffect.BatchCompleted || effect is BulkImportEffect.BatchCancelled) {
                    val dir = activeImportStagingDir
                    activeImportStagingDir = null
                    if (dir != null) {
                        withContext(Dispatchers.IO) { dir.deleteRecursively() }
                    }
                }
                if (effect is BulkImportEffect.BatchCompleted) {
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                    appGraph.bikeGarageViewModel.onIntent(
                        BikeGarageIntent.EvaluateProactiveMaintenanceAlerts(
                            isActiveRideInProgress = appGraph.activeRideHudViewModel.uiState.value.isRideActive,
                        ),
                    )
                    appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                    refreshDatabaseSummary()
                    val firstQuarantined = appGraph.bulkImportViewModel.uiState.value.quarantinedRideIds.firstOrNull()
                    if (firstQuarantined != null) {
                        appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(firstQuarantined))
                        navState = navState.navigateTo(TraVerseDestination.PostRideAntiCheatQuarantine)
                    }
                }
            }
        }
        launch {
            appGraph.postRideSummaryViewModel.effects.collect { effect ->
                when (effect) {
                    is PostRideSummaryEffect.ExportReady -> {
                        val summaryUi = appGraph.postRideSummaryViewModel.uiState.value
                        val currentRide = summaryUi.ride
                        val rideTitle = currentRide?.title?.takeIf { it.isNotBlank() } ?: "Заезд TraVerse"
                        val kmText = TraVerseUiProjector.formatDecimal((currentRide?.distanceMeters ?: 0.0) / 1000.0, 1)
                        val activeZones = maxOf(summaryUi.activePrivacyZoneCount, effect.snapshot.appliedZoneIds.size)
                        val receiptRevision = appGraph.rideProgressReader.currentRevision()
                        val confirmedNewHexCount = if (currentRide?.id == effect.snapshot.rideId && activeZones == 0) {
                            appGraph.rideProgressReader.confirmedNewHexCountForExport(effect.snapshot.rideId, receiptRevision)
                        } else null
                        val shareTheme = TvTheme.resolve(postcardPreset, postcardPreset.defaultMode)
                        try {
                            val artifact = withContext(Dispatchers.IO) {
                                AndroidShareExportGateway.prepareArtifact(
                                    cacheDir = context.cacheDir,
                                    rideTitle = rideTitle,
                                    distanceKmText = kmText,
                                    snapshot = effect.snapshot,
                                    theme = shareTheme,
                                    activePrivacyZoneCount = activeZones,
                                    confirmedNewHexCount = confirmedNewHexCount,
                                    mapSnapshotBitmap = capturedPostcardMapBitmap,
                                )
                            }
                            if (confirmedNewHexCount != null && appGraph.rideProgressReader.currentRevision() != receiptRevision) {
                                artifact.postcardFile?.delete()
                                error("Прогресс поездки изменился. Повторите экспорт.")
                            }
                            AndroidShareExportGateway.launchSharesheet(context, artifact, rideTitle)
                            shareStatusTone = TvToastTone.Success
                            shareStatusMessage = if (activeZones > 0) {
                                "Открытка 9:16 и защищённый GPX готовы (Privacy Zone обрезана на ${artifact.trimmedMeters} м)"
                            } else {
                                "Открытка 9:16 и GPX готовы (Privacy Zone не задана)"
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            shareStatusTone = TvToastTone.Error
                            shareStatusMessage = appGraph.redactor.redactMessage(
                                err.message ?: "Не удалось открыть системный экспорт",
                            )
                        }
                    }

                    PostRideSummaryEffect.ShareBlockedHealthKit -> {
                        shareStatusTone = TvToastTone.Error
                        shareStatusMessage =
                            "Треки из изолированного хранилища здоровья нельзя публиковать социально"
                    }

                    PostRideSummaryEffect.DescentOverridden -> {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    }
                }
            }
        }
        launch {
            appGraph.rideDetailViewModel.effects.collect { effect ->
                when (effect) {
                    is RideDetailEffect.MetadataSaved -> {
                        rideDetailStatusTone = TvToastTone.Success
                        rideDetailStatusMessage = "Изменения заезда сохранены"
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                        refreshDatabaseSummary()
                    }

                    is RideDetailEffect.ShareExportReady -> {
                        val detailUi = appGraph.rideDetailViewModel.uiState.value
                        val currentRide = detailUi.ride
                        val rideTitle = currentRide?.title?.takeIf { it.isNotBlank() } ?: "Заезд TraVerse"
                        val kmText = TraVerseUiProjector.formatDecimal((currentRide?.distanceMeters ?: 0.0) / 1000.0, 1)
                        val activeZones = maxOf(detailUi.activePrivacyZoneCount, effect.snapshot.appliedZoneIds.size)
                        val receiptRevision = appGraph.rideProgressReader.currentRevision()
                        val confirmedNewHexCount = if (currentRide?.id == effect.snapshot.rideId && activeZones == 0) {
                            appGraph.rideProgressReader.confirmedNewHexCountForExport(effect.snapshot.rideId, receiptRevision)
                        } else null
                        try {
                            val artifact = withContext(Dispatchers.IO) {
                                AndroidShareExportGateway.prepareArtifact(
                                    cacheDir = context.cacheDir,
                                    rideTitle = rideTitle,
                                    distanceKmText = kmText,
                                    snapshot = effect.snapshot,
                                    theme = TvTheme.AtlasDark,
                                    activePrivacyZoneCount = activeZones,
                                    confirmedNewHexCount = confirmedNewHexCount,
                                )
                            }
                            if (confirmedNewHexCount != null && appGraph.rideProgressReader.currentRevision() != receiptRevision) {
                                artifact.postcardFile?.delete()
                                error("Прогресс поездки изменился. Повторите экспорт.")
                            }
                            AndroidShareExportGateway.launchSharesheet(context, artifact, rideTitle)
                            rideDetailStatusTone = TvToastTone.Success
                            rideDetailStatusMessage = if (activeZones > 0) {
                                "Открытка 9:16 и защищённый GPX готовы (обрезка ${artifact.trimmedMeters} м)"
                            } else {
                                "Открытка 9:16 и GPX готовы"
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            rideDetailStatusTone = TvToastTone.Error
                            rideDetailStatusMessage = appGraph.redactor.redactMessage(
                                err.message ?: "Не удалось подготовить экспорт открытки 9:16",
                            )
                        }
                    }

                    is RideDetailEffect.GpxExportReady -> {
                        val detailUi = appGraph.rideDetailViewModel.uiState.value
                        val currentRide = detailUi.ride
                        val rideTitle = currentRide?.title?.takeIf { it.isNotBlank() } ?: "Заезд TraVerse"
                        val kmText = TraVerseUiProjector.formatDecimal((currentRide?.distanceMeters ?: 0.0) / 1000.0, 1)
                        val activeZones = maxOf(detailUi.activePrivacyZoneCount, effect.snapshot.appliedZoneIds.size)
                        try {
                            val gpxFile = withContext(Dispatchers.IO) {
                                RideDetailExportHelper.prepareMaskedGpxFile(
                                    cacheDir = context.cacheDir,
                                    rideTitle = rideTitle,
                                    snapshot = effect.snapshot,
                                )
                            }
                            val summaryText = AndroidShareExportGateway.buildShareSummaryText(
                                rideTitle = rideTitle,
                                distanceKmText = kmText,
                                snapshot = effect.snapshot,
                                activePrivacyZoneCount = activeZones,
                            )
                            RideDetailExportHelper.launchMaskedGpxSharesheet(
                                context = context,
                                gpxFile = gpxFile,
                                rideTitle = rideTitle,
                                summaryText = summaryText,
                            )
                            rideDetailStatusTone = TvToastTone.Success
                            rideDetailStatusMessage = "Защищённый трек .gpx 1.1 готов к экспорту"
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            rideDetailStatusTone = TvToastTone.Error
                            rideDetailStatusMessage = appGraph.redactor.redactMessage(
                                err.message ?: "Не удалось экспортировать .gpx",
                            )
                        }
                    }

                    is RideDetailEffect.ShareBlockedHealthKit -> {
                        rideDetailStatusTone = TvToastTone.Error
                        rideDetailStatusMessage = effect.reason
                    }

                    is RideDetailEffect.RideDeleted -> {
                        rideDetailStatusMessage = null
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.Refresh)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                        refreshDatabaseSummary()
                        navState = if (navState.canGoBack) {
                            navState.popBack()
                        } else {
                            navState.selectRootTab(RootTab.DATA, isDarkTheme = userDarkThemeEnabled)
                        }
                    }
                }
            }
        }
        launch {
            appGraph.atlasTimeLapseViewModel.effects.collect { effect ->
                when (effect) {
                    is AtlasTimeLapseEffect.ShareSnapshotReady -> {
                        if (isTimeLapseExporting) return@collect
                        isTimeLapseExporting = true
                        try {
                            val regionName = appGraph.atlasMapViewModel.uiState.value.activeRegionPack?.name ?: "Атлас"
                            val zones = appGraph.privacyZoneViewModel.uiState.value.zones
                            val eraSpec = withContext(Dispatchers.Default) {
                                AtlasTimeLapseUiFormatter.buildEraPostcardSpec(
                                    regionName = regionName,
                                    snapshot = effect.snapshot,
                                    activePrivacyZones = zones,
                                    hexCenterResolver = { hexId -> appGraph.cachedHexCenter(hexId) },
                                    neighborResolver = HexNeighborResolver { cell ->
                                        runCatching { appGraph.h3.gridDiskK1(cell) }.getOrDefault(emptyList())
                                    },
                                )
                            }
                            val pngFile = withContext(Dispatchers.Default) {
                                AndroidPostcardRenderer.renderMilestone9x16Png(
                                    cacheDir = context.cacheDir,
                                    spec = eraSpec,
                                    theme = TvTheme.AtlasDark,
                                )
                            }
                            if (pngFile != null) {
                                val summary = "${eraSpec.headlineText} · ${eraSpec.islandStatText} · ${eraSpec.attributionText} · TraVerse"
                                AndroidShareExportGateway.launchMilestonePostcardSharesheet(
                                    context = context,
                                    pngFile = pngFile,
                                    headline = eraSpec.headlineText,
                                    summaryText = summary,
                                )
                                timeLapseStatusTone = TvToastTone.Success
                                timeLapseStatusMessage = "Открытка 9:16 готова к отправке"
                            } else {
                                timeLapseStatusTone = TvToastTone.Error
                                timeLapseStatusMessage = "Не удалось подготовить открытку 9:16"
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Throwable) {
                            timeLapseStatusTone = TvToastTone.Error
                            timeLapseStatusMessage = appGraph.redactor.redactMessage(
                                err.message ?: "Ошибка экспорта открытки 9:16",
                            )
                        } finally {
                            isTimeLapseExporting = false
                        }
                    }

                    AtlasTimeLapseEffect.Disposed -> Unit
                }
            }
        }
    }

    LaunchedEffect(debugInitialSearchQuery, hasInitialAtlasLoaded) {
        val q = debugInitialSearchQuery?.trim()
        if (!q.isNullOrEmpty() && hasInitialAtlasLoaded) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.OpenSearch)
            delay(400L)
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.UpdateSearchQuery(
                    query = q,
                    cameraCenter = activeCameraCenter ?: lastLiveCoordinate,
                ),
            )
            delay(600L)
            appGraph.atlasMapViewModel.onIntent(
                AtlasMapIntent.UpdateSearchQuery(
                    query = q,
                    cameraCenter = activeCameraCenter ?: lastLiveCoordinate,
                ),
            )
        }
    }

    // Fix B3: Open Paywall cleanly when Free Smart Loop quota is exhausted instead of dead-end toast.
    LaunchedEffect(atlasRootState.smartLoopPaywallRequired) {
        if (atlasRootState.smartLoopPaywallRequired) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.DismissError)
            navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
        }
    }

    LaunchedEffect(garageUndoMessage) {
        if (garageUndoMessage != null) {
            delay(5_000L)
            garageUndoMessage = null
            garageUndoSnapshot = null
        }
    }

    BackHandler(enabled = navState.canGoBack) {
        navState = navState.popBack()
    }

    val isHudDestination = navState.current == TraVerseDestination.RideHudActiveSunlight ||
        navState.current == TraVerseDestination.RideHudActiveNight ||
        navState.current == TraVerseDestination.RideHudGpsLostTunnel
    val resolvedPresetAndMode = remember(themeSelection, isSystemDark, initialThemeOverride, navState.current) {
        when {
            initialThemeOverride == TvThemeMode.AtlasDark -> TvVisualPreset.OBSIDIAN to TvThemeMode.AtlasDark
            initialThemeOverride == TvThemeMode.SunlightHud ->
                themeSelection.resolvePreset(isSystemDark) to TvThemeMode.SunlightHud
            isHudDestination -> {
                val hudPreset = if (navState.current == TraVerseDestination.RideHudActiveNight) {
                    TvVisualPreset.OBSIDIAN
                } else {
                    themeSelection.resolvePreset(isSystemDark)
                }
                hudPreset to TvThemeMode.SunlightHud
            }
            navState.current == TraVerseDestination.PostRideShareCardPrivacyZone ->
                themeSelection.resolvePresetAndMode(isSystemDark = isSystemDark, isHudOpaqueRequired = false)
            else -> themeSelection.resolvePresetAndMode(isSystemDark = isSystemDark, isHudOpaqueRequired = false)
        }
    }
    val activeVisualPreset = resolvedPresetAndMode.first
    val activeThemeMode = resolvedPresetAndMode.second
    val resolvedActiveTheme = remember(activeVisualPreset, activeThemeMode) {
        TvTheme.resolve(activeVisualPreset, activeThemeMode)
    }
    val isDarkResolvedAppearance = resolvedActiveTheme.isDarkAppearance
    LaunchedEffect(resolvedActiveTheme) {
        appGraph.updateActiveTheme(resolvedActiveTheme)
    }
    LaunchedEffect(activeThemeMode, isDarkResolvedAppearance, onActiveThemeChanged) {
        onActiveThemeChanged?.invoke(if (isDarkResolvedAppearance) TvThemeMode.AtlasDark else activeThemeMode)
    }
    val navigateTo: (TraVerseDestination) -> Unit = { target ->
        navState = navState.navigateTo(target)
    }
    val navigateBackOrToTab: (RootTab) -> Unit = { fallbackTab ->
        navState = if (navState.canGoBack) {
            navState.popBack()
        } else {
            navState.selectRootTab(fallbackTab, isDarkTheme = userDarkThemeEnabled)
        }
    }

    val openPrivacyEditor: (String?) -> Unit = { id ->
        val updated = PrivacyZoneEditorCoordinator(
            editingPrivacyZoneId = editingPrivacyZoneId,
            choosingPrivacyZone = choosingPrivacyZone,
            pendingChoosePrivacyZone = pendingChoosePrivacyZone,
            isSaveInFlight = isPrivacySaveInFlight,
        ).openEditor(id)
        editingPrivacyZoneId = updated.editingPrivacyZoneId
        choosingPrivacyZone = updated.choosingPrivacyZone
        pendingChoosePrivacyZone = updated.pendingChoosePrivacyZone
        isPrivacySaveInFlight = updated.isSaveInFlight
        privacyRadiusSliderOverride = null
        privacyStatusMessage = null
        navigateTo(TraVerseDestination.SettingsPrivacyZoneEdit)
    }
    LaunchedEffect(privacyRootState, pendingChoosePrivacyZone, isPrivacySaveInFlight) {
        val (updated, action) = PrivacyZoneEditorCoordinator(
            editingPrivacyZoneId = editingPrivacyZoneId,
            choosingPrivacyZone = choosingPrivacyZone,
            pendingChoosePrivacyZone = pendingChoosePrivacyZone,
            isSaveInFlight = isPrivacySaveInFlight,
        ).onStateChanged(privacyRootState)
        editingPrivacyZoneId = updated.editingPrivacyZoneId
        choosingPrivacyZone = updated.choosingPrivacyZone
        pendingChoosePrivacyZone = updated.pendingChoosePrivacyZone
        isPrivacySaveInFlight = updated.isSaveInFlight
        if (action == PrivacyZoneChooserAction.OPEN_NEW_EDITOR) {
            openPrivacyEditor(null)
        }
    }
    val choosePrivacyZone: () -> Unit = {
        val currentState = appGraph.privacyZoneViewModel.uiState.value
        val (updated, action) = PrivacyZoneEditorCoordinator(
            editingPrivacyZoneId = editingPrivacyZoneId,
            choosingPrivacyZone = choosingPrivacyZone,
            pendingChoosePrivacyZone = pendingChoosePrivacyZone,
            isSaveInFlight = isPrivacySaveInFlight,
        ).requestChoose(currentState)
        editingPrivacyZoneId = updated.editingPrivacyZoneId
        choosingPrivacyZone = updated.choosingPrivacyZone
        pendingChoosePrivacyZone = updated.pendingChoosePrivacyZone
        isPrivacySaveInFlight = updated.isSaveInFlight
        if (action == PrivacyZoneChooserAction.OPEN_NEW_EDITOR) {
            openPrivacyEditor(null)
        } else if (!currentState.hasLoaded && !currentState.isLoading) {
            appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
        }
    }

    val startQuestAndEnterHud: (String) -> Unit = { title ->
        explicitRide = null
        startWithAtlasRoute = true
        requestRideLocationPermissions(title, false)
    }
    val quickStart: () -> Unit = {
        startWithAtlasRoute = false
        val title = "Свободный заезд"
        explicitRide = ActiveRideHudIntent.StartRide(
            riderId = appGraph.riderId, bikeId = activeBikeItem?.bike?.id, title = title, bikeProfile = activeBikeProfile,
        )
        requestRideLocationPermissions(title, false)
    }
    var routeDraft by remember(activeBikeProfile) { mutableStateOf(AtlasRouteDraft(bike = activeBikeProfile)) }
    val offlinePanel: @Composable (() -> Unit) -> Unit = { manual ->
        androidx.compose.runtime.key(
            atlasRootState.activeRegionPack, atlasRootState.territory, privacyRootState, packDownloadState,
        ) {
            val planner = remember(appGraph) { AtlasOfflineRoutes(appGraph) }
            AtlasOfflineRoutePanel(
                planner, routeDraft, { routeDraft = it }, atlasRootState.routingPreferences.roadPreference,
                lastLiveCoordinate.takeIf { hasLocationPermission }, activeCameraCenter, manual,
            ) { selected, request, proof, stillCurrent ->
                if (!locationController.hasAnyLocationPermission()) {
                    locationPermissionLauncher.launch(AndroidLocationFeedController.REQUIRED_PERMISSIONS)
                    true
                } else {
                    val intent = TraVerseUiProjector.buildStartRideIntent(
                        appGraph.riderId, activeBikeItem?.bike?.id, selected.route, "Квест в туман",
                        selected.waypoints, request.bikeProfile, atlasRootState.routingPreferences,
                    )
                    val started = appGraph.phoneGuidance?.startVerified(proof) {
                        appGraph.activeRideHudViewModel.startIndexedRide(intent, stillCurrent)
                    } == true
                    if (started) navState = navState.navigateTo(preferredHudDestination())
                    started
                }
            }
        }
    }

    TvThemeProvider(preset = activeVisualPreset, mode = activeThemeMode) {
        val animatedContainerBg by animateColorAsState(
            targetValue = LocalTvTheme.current.colors.surfaceBase,
            animationSpec = TvMotion.themeCrossfade.toTweenSpec(),
            label = "themeContainerCrossfade",
        )
        val showBottomTabBar = navState.isTabBarVisible &&
            !atlasRootState.isExactRouteBuilderActive &&
            !atlasRootState.isManualRouteBuilderActive &&
            !atlasRootState.isSearchOpen &&
            !showMapLayersSheet
        if (showPermissionRationale) {
            val (rationaleTitle, rationaleBody) = AndroidRuntimePermissionPolicy.showPermissionRationaleContent()
            AlertDialog(
                onDismissRequest = {
                    showPermissionRationale = false
                    pendingRideTitle = null
                },
                title = { Text(rationaleTitle) },
                text = { Text(rationaleBody) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showPermissionRationale = false
                            locationPermissionLauncher.launch(AndroidLocationFeedController.REQUIRED_PERMISSIONS)
                        },
                    ) { Text("Разрешить") }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showPermissionRationale = false
                            locationPermissionDenied = true
                            val requested = pendingRideTitle
                            pendingRideTitle = null
                            if (requested != null) {
                                navState = navState.navigateTo(TraVerseDestination.RideHudActiveSunlight)
                            }
                        },
                    ) { Text("Без записи") }
                },
            )
        }
        if (choosingPrivacyZone) {
            val state by appGraph.privacyZoneViewModel.uiState.collectAsStateWithLifecycle()
            AlertDialog(
                onDismissRequest = { choosingPrivacyZone = false },
                title = { Text("Зоны приватности") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        state.zones.forEach { zone ->
                            TextButton(onClick = { openPrivacyEditor(zone.id.value) }) { Text(zone.name) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { openPrivacyEditor(null) }) { Text("Новая зона") } },
                dismissButton = { TextButton(onClick = { choosingPrivacyZone = false }) { Text("Отмена") } },
            )
        }
        // TraVerse 3.0 Full-bleed root canvas with floating translucent Glass Tab Dock overlaid directly above map/content.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(animatedContainerBg),
        ) {
            val transitionDurationMs = TvMotion.resolvedDurationMillis(TvMotion.tabSwitch, reduceMotion)
            AnimatedContent(
                targetState = navState.current,
                transitionSpec = {
                    fadeIn(
                        animationSpec = androidx.compose.animation.core.tween(transitionDurationMs),
                    ) togetherWith fadeOut(
                        animationSpec = androidx.compose.animation.core.tween(transitionDurationMs),
                    )
                },
                label = "rootDestinationTransition",
                modifier = Modifier.fillMaxSize(),
            ) { currentDestination ->
                when (currentDestination) {
            TraVerseDestination.OnboardingWelcomeZeroLogin -> {
                OnboardingWelcomeZeroLoginScreen(
                    onOpenAtlas = { navigateTo(TraVerseDestination.OnboardingRegionPackDownloading) },
                )
            }

            TraVerseDestination.OnboardingRegionPackDownloading -> {
                val activePackId = appGraph.localPreferences.activeRegionPackId
                val catalogEntry = remember(packCatalog, activePackId, lastLiveCoordinate) {
                    val packs = packCatalog?.packs.orEmpty()
                    RegionPackInstallCoordinator.resolvePreferredCatalogEntry(
                        packs = packs,
                        lastKnownLocation = lastLiveCoordinate,
                        preferredPackId = activePackId,
                    )
                }
                val resolvedPackId = catalogEntry?.packId ?: activePackId
                LaunchedEffect(resolvedPackId, usePreviewFixtures, hasDeferredRegionPackToWifi) {
                    if (!usePreviewFixtures && !hasDeferredRegionPackToWifi) {
                        appGraph.regionPackInstallCoordinator.startOrResume(resolvedPackId)
                    }
                }
                val atlas = remember(atlasRootState, usePreviewFixtures, activePrivacyZoneCount) {
                    TraVerseUiProjector.projectAtlas(atlasRootState, usePreviewFixtures, activePrivacyZoneCount)
                }
                OnboardingRegionPackDownloadingScreen(
                    atlas = atlas,
                    downloadState = packDownloadState,
                    catalogPackName = catalogEntry?.displayName,
                    catalogTotalBytes = catalogEntry?.totalBytes,
                    selectedStyle = onboardingBikeStyle,
                    onSelectStyle = { style ->
                        onboardingBikeStyle = style
                        appGraph.localPreferences.onboardingBikeStyle = style
                        uiScope.launch { appGraph.routingAdapter.setDefaultBikeProfile(style) }
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetActiveBikeProfile(style))
                    },
                    onContinueToImport = {
                        appGraph.localPreferences.isOnboardingCompleted = true
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onOpenMap = {
                        appGraph.localPreferences.isOnboardingCompleted = true
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onImportPastRides = {
                        appGraph.localPreferences.isOnboardingCompleted = true
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                        if (AndroidActivityImportBuilder.canStartNewImportSelection(appGraph.bulkImportViewModel.uiState.value.phase)) {
                            importReadErrorMessage = null
                            activityImportLauncher.launch(arrayOf("*/*"))
                        }
                    },
                    onDeferToWifi = {
                        hasDeferredRegionPackToWifi = true
                        appGraph.regionPackInstallCoordinator.deferToWifi()
                        appGraph.localPreferences.isOnboardingCompleted = true
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onRetryOfflinePack = {
                        hasDeferredRegionPackToWifi = false
                        appGraph.regionPackInstallCoordinator.startOrResume(resolvedPackId)
                    },
                )
            }

            TraVerseDestination.OnboardingImportHealthOneTap -> {
                OnboardingImportHealthOneTapScreen(
                    onPickLocalImport = {
                        navigateTo(TraVerseDestination.ImportLocalBulkZip)
                        if (AndroidActivityImportBuilder.canStartNewImportSelection(appGraph.bulkImportViewModel.uiState.value.phase)) {
                            importReadErrorMessage = null
                            activityImportLauncher.launch(arrayOf("*/*"))
                        }
                    },
                    onStartFirstQuestCold = { navigateTo(TraVerseDestination.MapHomeColdStartFog) },
                    onSkipToTrial = { navigateTo(TraVerseDestination.OnboardingTrialSoftSkip) },
                )
            }

            TraVerseDestination.OnboardingTrialSoftSkip -> {
                val paywallState by appGraph.paywallViewModel.uiState.collectAsStateWithLifecycle()
                val paywall = remember(paywallState) { TraVerseUiProjector.projectPaywall(paywallState) }
                OnboardingTrialSoftSkipScreen(
                    paywall = paywall,
                    quest = questProjection,
                    onStart14DayTrial = {
                        appGraph.paywallViewModel.onIntent(PaywallIntent.SelectSku(ProductSku.PRO_ANNUAL))
                        appGraph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku)
                    },
                    onContinueFree = {
                        appGraph.paywallViewModel.onIntent(PaywallIntent.ContinueFree)
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onOpenGarage = { navState = navState.selectRootTab(RootTab.GARAGE, isDarkTheme = userDarkThemeEnabled) },
                    onRestorePurchases = { appGraph.paywallViewModel.onIntent(PaywallIntent.RestorePurchases) },
                )
            }

            TraVerseDestination.MapHomeDefault -> {
                val activeDownloadingFraction = remember(packManagerState.packs, packManagerState.downloadingPackId) {
                    packManagerState.downloadingPackId?.let { id ->
                        packManagerState.packs.firstOrNull { it.packId == id }?.downloadFraction
                    }
                }
                val atlas = remember(
                    atlasRootState,
                    usePreviewFixtures,
                    activePrivacyZoneCount,
                    activeCameraZoom,
                    packManagerState.downloadingPackId,
                    activeDownloadingFraction,
                ) {
                    TraVerseUiProjector.projectAtlas(
                        state = atlasRootState,
                        usePreviewFixtures = usePreviewFixtures,
                        activePrivacyZoneCount = activePrivacyZoneCount,
                        cameraZoom = activeCameraZoom,
                        downloadingPackId = packManagerState.downloadingPackId,
                        downloadingFraction = activeDownloadingFraction,
                    )
                }
                val garageBikePills = remember(garageRootState.bikes) {
                    garageRootState.bikes.map { item ->
                        com.traverse.app.ui.model.GarageBikePillItem(
                            id = item.bike.id,
                            name = item.bike.name,
                            profile = BikeValhallaProfile.fromBikeBrand(item.bike.brand),
                            isPrimary = item.bike.isPrimary,
                            odometerKm = (item.computedDistanceMeters / 1000.0).roundToInt(),
                            rideCount = item.rideCount,
                        )
                    }
                }
                val activeBikeLabel = activeBikeItem?.bike?.name ?: activeBikeProfile.displayNameRu
                MapHomeDefaultScreen(
                    offlinePlanner = offlinePanel,
                    onQuickStart = quickStart,
                    atlas = atlas,
                    quest = questProjection,
                    manualRoute = manualRouteProjection,
                    exactRoute = exactRouteProjection,
                    signalHud = mapSignalHud,
                    layerVisibility = layerVisibility,
                    selectedTheme = themeSelection,
                    scrubReadout = elevationScrubReadout,
                    isSearchOpen = atlasRootState.isSearchOpen,
                    searchQuery = atlasRootState.searchQuery,
                    searchResults = atlasRootState.searchResults,
                    isGazetteerIndexing = atlasRootState.isGazetteerIndexing,
                    savedRoutes = atlasRootState.savedRoutes,
                    availableBikes = garageBikePills,
                    activeBikeId = activeBikeItem?.bike?.id,
                    activeBikeLabel = activeBikeLabel,
                    onOpenSearch = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.OpenSearch) },
                    onCloseSearch = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.CloseSearch) },
                    onUpdateSearchQuery = { q ->
                        appGraph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.UpdateSearchQuery(
                                query = q,
                                cameraCenter = activeCameraCenter ?: lastLiveCoordinate,
                            ),
                        )
                    },
                    onSelectSearchResultFlyTo = { res ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SelectSearchResultFlyTo(res))
                    },
                    onSelectSearchResultAddWaypoint = { res ->
                        val regionBBox = resolvePlannerPackBBoxOverride()
                        uiScope.launch {
                            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
                            appGraph.atlasMapViewModel.onIntent(
                                AtlasMapIntent.SelectSearchResultAddWaypoint(
                                    result = res,
                                    riderOrigin = lastLiveCoordinate,
                                    viewportOrigin = activeCameraCenter,
                                    packBBox = regionBBox,
                                    regionName = atlasRootState.activeRegionPack?.name,
                                ),
                            )
                        }
                    },
                    onSaveCurrentPlannedRoute = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SaveCurrentPlannedRoute())
                    },
                    onLoadSavedRoute = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.LoadSavedRouteForNavigation(routeId))
                    },
                    onToggleSavedRouteFavorite = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ToggleSavedRouteFavorite(routeId))
                    },
                    onDeleteSavedRoute = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.DeleteSavedRoute(routeId))
                    },
                    onImportGpxRoute = {
                        gpxRouteImportLauncher.launch(arrayOf("*/*"))
                    },
                    onSelectActiveBike = { bikeId ->
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.SelectActiveBike(bikeId))
                    },
                    initialSheetDetent = if (debugInitialSavedRoutesSheet) {
                        com.traverse.designsystem.components.TvSheetDetent.Half
                    } else {
                        com.traverse.designsystem.components.TvSheetDetent.Peek
                    },
                    initialSavedRoutesTab = debugInitialSavedRoutesSheet,
                    initialLayersSheetOpen = showMapLayersSheet,
                    onLayersSheetOpenChange = { showMapLayersSheet = it },
                    is3dPitchActive = is3dPitchActive,
                    onToggle2d3dPitch = { mapHost?.toggle2d3dPitch(isActiveRideRecording = false) },
                    onDownloadInlineOffer = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.DownloadPack(packId))
                    },
                    onCancelInlineOfferDownload = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.CancelDownload(packId))
                    },
                    onDismissInlineOffer = { packId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.DismissInlinePackOffer(packId))
                    },
                    onOpenProgress = { navState = navState.selectRootTab(RootTab.DATA, isDarkTheme = userDarkThemeEnabled) },
                    onDegradedStatusClick = {
                        navigateTo(TraVerseDestination.MapHomeOffline)
                    },
                    onSelectTheme = selectAppTheme,
                    onUpdateLayerVisibility = { transform -> mapHost?.updateLayerVisibility(transform) },
                    onCycleTrackingMode = {
                        mapHost?.cycleTrackingMode(isActiveRideRecording = false)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onResetCompassToNorth = { mapHost?.resetCompassToNorth(isActiveRideRecording = false) },
                    onOpenDarkTheme = {
                        selectAppTheme(AppThemeSelection.OBSIDIAN)
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = true)
                    },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = {
                        mapHost?.cycleTrackingMode(isActiveRideRecording = false)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onStartQuest = { startQuestAndEnterHud(exactRouteProjection.routeTitle) },
                    onGenerateNewQuest = { triggerSmartFogLoop(null, null, true) },
                    onToggleManualRouteBuilder = toggleManualRouteBuilder,
                    onRemoveManualRouteHex = removeManualRouteHex,
                    onToggleManualRouteLoop = toggleManualRouteLoop,
                    onClearManualRoute = clearManualRoute,
                    onStartManualRouteRide = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
                        startQuestAndEnterHud(manualRouteProjection.routeTitle)
                    },
                    onExportManualRouteGpx = exportManualRouteGpx,
                    onEnterExactRouteBuilder = enterExactRouteBuilder,
                    onExitExactRouteBuilder = exitExactRouteBuilder,
                    onRemoveExactWaypoint = removeExactWaypoint,
                    onUndoExactWaypoint = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.UndoExactWaypoint) },
                    onToggleExactRouteLoop = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ToggleExactRouteReturnToOrigin) },
                    onClearExactRoute = {
                        manualRouteExportStatusMessage = null
                        scrubbedElevationFraction = null
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearExactRoute)
                    },
                    onSetRoutingPreferences = setRoutingPreferences,
                    onSelectSmartLoopPreset = { preset -> triggerSmartFogLoop(preset, null, false) },
                    onSelectSmartLoopStrategy = { strategy -> triggerSmartFogLoop(null, strategy, false) },
                    onShuffleSmartLoopSector = { triggerSmartFogLoop(null, null, true) },
                    onStartExactRouteRide = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ExitExactRouteBuilder)
                        startQuestAndEnterHud(exactRouteProjection.routeTitle)
                    },
                    onExportExactRouteGpx = exportManualRouteGpx,
                    onScrubElevationFraction = { frac -> scrubbedElevationFraction = frac },
                    onMapBottomPaddingChange = { padDp ->
                        val px = with(density) { padDp.roundToPx() }
                        mapHost?.updateBottomMapPaddingPx(px)
                    },
                )
            }

            TraVerseDestination.MapHomeDark -> {
                val activeDownloadingFraction = remember(packManagerState.packs, packManagerState.downloadingPackId) {
                    packManagerState.downloadingPackId?.let { id ->
                        packManagerState.packs.firstOrNull { it.packId == id }?.downloadFraction
                    }
                }
                val atlas = remember(
                    atlasRootState,
                    usePreviewFixtures,
                    activePrivacyZoneCount,
                    activeCameraZoom,
                    packManagerState.downloadingPackId,
                    activeDownloadingFraction,
                ) {
                    TraVerseUiProjector.projectAtlas(
                        state = atlasRootState,
                        usePreviewFixtures = usePreviewFixtures,
                        activePrivacyZoneCount = activePrivacyZoneCount,
                        cameraZoom = activeCameraZoom,
                        downloadingPackId = packManagerState.downloadingPackId,
                        downloadingFraction = activeDownloadingFraction,
                    )
                }
                val garageBikePills = remember(garageRootState.bikes) {
                    garageRootState.bikes.map { item ->
                        com.traverse.app.ui.model.GarageBikePillItem(
                            id = item.bike.id,
                            name = item.bike.name,
                            profile = BikeValhallaProfile.fromBikeBrand(item.bike.brand),
                            isPrimary = item.bike.isPrimary,
                            odometerKm = (item.computedDistanceMeters / 1000.0).roundToInt(),
                            rideCount = item.rideCount,
                        )
                    }
                }
                val activeBikeLabel = activeBikeItem?.bike?.name ?: activeBikeProfile.displayNameRu
                MapHomeDarkScreen(
                    offlinePlanner = offlinePanel,
                    onQuickStart = quickStart,
                    atlas = atlas,
                    quest = questProjection,
                    manualRoute = manualRouteProjection,
                    exactRoute = exactRouteProjection,
                    signalHud = mapSignalHud,
                    layerVisibility = layerVisibility,
                    selectedTheme = themeSelection,
                    scrubReadout = elevationScrubReadout,
                    isSearchOpen = atlasRootState.isSearchOpen,
                    searchQuery = atlasRootState.searchQuery,
                    searchResults = atlasRootState.searchResults,
                    isGazetteerIndexing = atlasRootState.isGazetteerIndexing,
                    savedRoutes = atlasRootState.savedRoutes,
                    availableBikes = garageBikePills,
                    activeBikeId = activeBikeItem?.bike?.id,
                    activeBikeLabel = activeBikeLabel,
                    onOpenSearch = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.OpenSearch) },
                    onCloseSearch = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.CloseSearch) },
                    onUpdateSearchQuery = { q ->
                        appGraph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.UpdateSearchQuery(
                                query = q,
                                cameraCenter = activeCameraCenter ?: lastLiveCoordinate,
                            ),
                        )
                    },
                    onSelectSearchResultFlyTo = { res ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SelectSearchResultFlyTo(res))
                    },
                    onSelectSearchResultAddWaypoint = { res ->
                        val regionBBox = resolvePlannerPackBBoxOverride()
                        uiScope.launch {
                            withContext(Dispatchers.IO) { runCatching { appGraph.ensureRoutingOpenForPack() } }
                            appGraph.atlasMapViewModel.onIntent(
                                AtlasMapIntent.SelectSearchResultAddWaypoint(
                                    result = res,
                                    riderOrigin = lastLiveCoordinate,
                                    viewportOrigin = activeCameraCenter,
                                    packBBox = regionBBox,
                                    regionName = atlasRootState.activeRegionPack?.name,
                                ),
                            )
                        }
                    },
                    onSaveCurrentPlannedRoute = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SaveCurrentPlannedRoute())
                    },
                    onLoadSavedRoute = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.LoadSavedRouteForNavigation(routeId))
                    },
                    onToggleSavedRouteFavorite = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ToggleSavedRouteFavorite(routeId))
                    },
                    onDeleteSavedRoute = { routeId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.DeleteSavedRoute(routeId))
                    },
                    onImportGpxRoute = {
                        gpxRouteImportLauncher.launch(arrayOf("*/*"))
                    },
                    onSelectActiveBike = { bikeId ->
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.SelectActiveBike(bikeId))
                    },
                    initialSheetDetent = if (debugInitialSavedRoutesSheet) {
                        com.traverse.designsystem.components.TvSheetDetent.Half
                    } else {
                        com.traverse.designsystem.components.TvSheetDetent.Peek
                    },
                    initialSavedRoutesTab = debugInitialSavedRoutesSheet,
                    initialLayersSheetOpen = showMapLayersSheet,
                    onLayersSheetOpenChange = { showMapLayersSheet = it },
                    is3dPitchActive = is3dPitchActive,
                    onToggle2d3dPitch = { mapHost?.toggle2d3dPitch(isActiveRideRecording = false) },
                    onDownloadInlineOffer = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.DownloadPack(packId))
                    },
                    onCancelInlineOfferDownload = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.CancelDownload(packId))
                    },
                    onDismissInlineOffer = { packId ->
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.DismissInlinePackOffer(packId))
                    },
                    onOpenProgress = { navState = navState.selectRootTab(RootTab.DATA, isDarkTheme = userDarkThemeEnabled) },
                    onDegradedStatusClick = {
                        navigateTo(TraVerseDestination.MapHomeOffline)
                    },
                    onSelectTheme = selectAppTheme,
                    onUpdateLayerVisibility = { transform -> mapHost?.updateLayerVisibility(transform) },
                    onCycleTrackingMode = {
                        mapHost?.cycleTrackingMode(isActiveRideRecording = false)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onResetCompassToNorth = { mapHost?.resetCompassToNorth(isActiveRideRecording = false) },
                    onOpenLightTheme = {
                        selectAppTheme(AppThemeSelection.ALABASTER)
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = false)
                    },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = {
                        mapHost?.cycleTrackingMode(isActiveRideRecording = false)
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onStartEveningQuest = { startQuestAndEnterHud(exactRouteProjection.routeTitle) },
                    onGenerateNewQuest = { triggerSmartFogLoop(null, null, true) },
                    onToggleManualRouteBuilder = toggleManualRouteBuilder,
                    onRemoveManualRouteHex = removeManualRouteHex,
                    onToggleManualRouteLoop = toggleManualRouteLoop,
                    onClearManualRoute = clearManualRoute,
                    onStartManualRouteRide = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetManualRouteBuilderActive(false))
                        startQuestAndEnterHud(manualRouteProjection.routeTitle)
                    },
                    onExportManualRouteGpx = exportManualRouteGpx,
                    onEnterExactRouteBuilder = enterExactRouteBuilder,
                    onExitExactRouteBuilder = exitExactRouteBuilder,
                    onRemoveExactWaypoint = removeExactWaypoint,
                    onUndoExactWaypoint = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.UndoExactWaypoint) },
                    onToggleExactRouteLoop = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ToggleExactRouteReturnToOrigin) },
                    onClearExactRoute = {
                        manualRouteExportStatusMessage = null
                        scrubbedElevationFraction = null
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ClearExactRoute)
                    },
                    onSetRoutingPreferences = setRoutingPreferences,
                    onSelectSmartLoopPreset = { preset -> triggerSmartFogLoop(preset, null, false) },
                    onSelectSmartLoopStrategy = { strategy -> triggerSmartFogLoop(null, strategy, false) },
                    onShuffleSmartLoopSector = { triggerSmartFogLoop(null, null, true) },
                    onStartExactRouteRide = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.ExitExactRouteBuilder)
                        startQuestAndEnterHud(exactRouteProjection.routeTitle)
                    },
                    onExportExactRouteGpx = exportManualRouteGpx,
                    onScrubElevationFraction = { frac -> scrubbedElevationFraction = frac },
                    onMapBottomPaddingChange = { padDp ->
                        val px = with(density) { padDp.roundToPx() }
                        mapHost?.updateBottomMapPaddingPx(px)
                    },
                )
            }

            TraVerseDestination.MapHomeOffline -> {
                val atlas = remember(atlasRootState, usePreviewFixtures, activePrivacyZoneCount) {
                    TraVerseUiProjector.projectAtlas(atlasRootState, usePreviewFixtures, activePrivacyZoneCount)
                }
                MapHomeOfflineScreen(
                    atlas = atlas,
                    quest = questProjection,
                    packManager = packManagerState,
                    questExportStatusMessage = questExportStatusMessage,
                    questExportStatusTone = questExportStatusTone,
                    onBackToOnlineMap = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetOfflineStatus(false))
                        navigateBackOrToTab(RootTab.SETTINGS)
                    },
                    onStartOfflineRide = { startQuestAndEnterHud(questProjection.questTitle) },
                    onExportQuestGpx = {
                        uiScope.launch {
                            try {
                                val points = liveQuestRoutePoints.ifEmpty {
                                    atlasRootState.plannedRoute?.let { route ->
                                        QuestRouteMetricsCalculator.decodePolyline(
                                            route.encodedPolyline,
                                            route.polylinePrecision,
                                        )
                                    }.orEmpty()
                                }
                                val gpxFile = withContext(Dispatchers.IO) {
                                    AndroidShareExportGateway.preparePlannedRouteGpx(
                                        cacheDir = context.cacheDir,
                                        questTitle = questProjection.questTitle,
                                        routePoints = points,
                                    )
                                }
                                AndroidShareExportGateway.launchQuestGpxSharesheet(
                                    context = context,
                                    gpxFile = gpxFile,
                                    questTitle = questProjection.questTitle,
                                )
                                questExportStatusTone = TvToastTone.Success
                                questExportStatusMessage = "Квест экспортирован в .gpx для Garmin / Wahoo"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (err: Throwable) {
                                questExportStatusTone = TvToastTone.Error
                                questExportStatusMessage = appGraph.redactor.redactMessage(
                                    err.message ?: "Не удалось экспортировать квест в .gpx",
                                )
                            }
                        }
                    },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onDownloadPack = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.DownloadPack(packId))
                    },
                    onCancelDownload = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.CancelDownload(packId))
                    },
                    onFocusRegionOnMap = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.FocusRegionOnMap(packId))
                    },
                    onUpdateSearchQuery = { query ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.UpdateSearchQuery(query))
                    },
                    onDeletePack = { packId ->
                        appGraph.regionPackManagerViewModel.onIntent(RegionPackManagerIntent.DeletePack(packId))
                    },
                    onOpenPaywall = { navigateTo(TraVerseDestination.PaywallProOffer) },
                )
            }

            TraVerseDestination.MapHomeColdStartFog -> {
                MapHomeColdStartFogScreen(
                    quest = questProjection,
                    onStartFirstQuestRide = { startQuestAndEnterHud(questProjection.questTitle) },
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onBuildFirstQuest = {
                        requestQuestCalculation(questVariantIndex)
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onOpenDefaultMap = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                )
            }

            TraVerseDestination.MapReliefModeToggle -> {
                MapReliefModeToggleScreen(
                    quest = questProjection,
                    onSwitchToAtlas = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onStartReliefRide = { startQuestAndEnterHud(questProjection.questTitle) },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                )
            }

            TraVerseDestination.RideHudActiveSunlight,
            TraVerseDestination.RideHudActiveNight,
            -> {
                val phone = appGraph.phoneGuidance?.hud?.collectAsStateWithLifecycle()?.value.forRide(activeHudState)
                val hudState = phone.resolveRideHud(activeHudState, legacyFixUsable = legacyGuidanceFixUsable)
                val routePoints = liveQuestRoutePoints.takeIf { usePreviewFixtures && !activeHudState.isRideActive }.orEmpty()
                val routeProgress = liveRouteProgress.takeIf {
                    phone == null && hudState.activeRoute != null && hudState.activeRoute == atlasRootState.plannedRoute
                }
                val questTargetKm = hudState.activeRoute?.distanceMeters?.div(1_000.0)
                val liveClimbTelemetry = remember(
                    routeProgress,
                    liveQuestMetrics.elevationProfileMeters,
                    liveQuestMetrics.distanceMeters,
                ) {
                    TraVerseUiProjector.computeLiveClimbTelemetry(
                        routeProgress = routeProgress,
                        elevationProfileMeters = liveQuestMetrics.elevationProfileMeters,
                        fallbackTotalRouteMeters = liveQuestMetrics.distanceMeters,
                    )
                }
                val projectedHud = remember(
                    hudState,
                    phone,
                    usePreviewFixtures,
                    locationPermissionDenied,
                    hasLocationPermission,
                    liveHudElapsedMs,
                    questTargetKm,
                    routePoints,
                    lastLiveCoordinate,
                    questProjection.questTitle,
                    isHudVoiceEnabled,
                    routeProgress,
                    gpsSignalLostDurationMs,
                    liveClimbTelemetry,
                ) {
                    val base = TraVerseUiProjector.projectRideHud(
                        state = hudState,
                        usePreviewFixtures = usePreviewFixtures,
                        liveElapsedMs = liveHudElapsedMs,
                        questTargetKm = questTargetKm,
                        plannedRoutePoints = routePoints,
                        lastLiveCoordinate = lastLiveCoordinate,
                        questTitle = questProjection.questTitle,
                        isVoiceEnabled = isHudVoiceEnabled,
                        gpsSignalLostDurationMs = gpsSignalLostDurationMs,
                        currentGradePercent = liveClimbTelemetry?.first,
                        climbRemainingMeters = liveClimbTelemetry?.second,
                        hasLocationPermission = hasLocationPermission,
                    )
                    val withGuidance = phone?.showAvailability(base) ?: base
                    if (locationPermissionDenied && !hasLocationPermission) {
                        withGuidance.copy(statusChipLabel = "НЕТ ДОСТУПА К GPS · РАЗРЕШИТЕ ГЕОЛОКАЦИЮ")
                    } else {
                        withGuidance
                    }
                }
                RideHudActiveSunlightScreen(
                    hud = projectedHud,
                    signalHud = mapSignalHud,
                    initialShowMapOverlay = debugInitialHudMapOverlay,
                    onRecenterInHud = { mapHost?.recenterInHud() },
                    onTogglePauseResume = toggle@{
                        if (projectedHud.startActionLabel != null) {
                            requestRideLocationPermissions(requestedRideTitle, false)
                            return@toggle
                        }
                        val fallbackTitle = hudState.rideTitle.orEmpty().ifBlank { "Заезд" }
                        startWithAtlasRoute = false
                        explicitRide = null
                        if (!hasLocationPermission) {
                            requestRideLocationPermissions(fallbackTitle, false)
                        } else if (hudState.phase == RideRecordingPhase.IDLE || hudState.phase == RideRecordingPhase.SUMMARY) {
                            beginRideAndEnterHud(fallbackTitle)
                        } else {
                            val intent = if (hudState.phase == RideRecordingPhase.PAUSED) {
                                ActiveRideHudIntent.ResumeRide
                            } else {
                                ActiveRideHudIntent.PauseRide
                            }
                            appGraph.activeRideHudViewModel.onIntent(intent)
                        }
                    },
                    onOpenGpsLostTunnel = {
                        // INVARIANT: keep RECORDING phase active so TraVerseRideRecordingService continues listening for fixes on tunnel exit.
                        navigateTo(TraVerseDestination.RideHudGpsLostTunnel)
                    },
                    onFinishRide = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                    },
                    onToggleNightHud = {
                        val nextHud = if (navState.current == TraVerseDestination.RideHudActiveNight) {
                            TraVerseDestination.RideHudActiveSunlight
                        } else {
                            TraVerseDestination.RideHudActiveNight
                        }
                        navState = navState.navigateTo(nextHud, replaceTop = true)
                    },
                    onToggleVoiceGuidance = {
                        appGraph.voiceGuidanceController.toggleVoiceEnabled()
                    },
                )
            }

            TraVerseDestination.RideHudGpsLostTunnel -> {
                val phone = appGraph.phoneGuidance?.hud?.collectAsStateWithLifecycle()?.value.forRide(activeHudState)
                val hudState = phone.resolveRideHud(activeHudState, legacyFixUsable = legacyGuidanceFixUsable)
                val routePoints = liveQuestRoutePoints.takeIf { usePreviewFixtures && !activeHudState.isRideActive }.orEmpty()
                val fixCountOnTunnelEntry = remember { hudState.confirmedFixCount }
                LaunchedEffect(hudState.phase, hudState.confirmedFixCount) {
                    if (hudState.phase == RideRecordingPhase.RECORDING &&
                        hudState.confirmedFixCount > fixCountOnTunnelEntry
                    ) {
                        navigateTo(preferredHudDestination())
                    }
                }
                val hud = remember(
                    hudState,
                    usePreviewFixtures,
                    liveHudElapsedMs,
                    liveQuestMetrics.distanceKm,
                    routePoints,
                    phone,
                    lastLiveCoordinate,
                ) {
                    TraVerseUiProjector.projectRideHud(
                        state = hudState,
                        usePreviewFixtures = usePreviewFixtures,
                        liveElapsedMs = liveHudElapsedMs,
                        questTargetKm = hudState.activeRoute?.distanceMeters?.div(1_000.0),
                        plannedRoutePoints = routePoints,
                        lastLiveCoordinate = lastLiveCoordinate,
                        questTitle = questProjection.questTitle,
                    ).let { phone?.showAvailability(it) ?: it }
                }
                RideHudGpsLostTunnelScreen(
                    hud = hud,
                    onFinishRide = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                    },
                    onReturnToActiveHud = {
                        if (hud.canResumeRide) {
                            appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide)
                        }
                        navigateTo(preferredHudDestination())
                    },
                )
            }

            TraVerseDestination.PostRideAntiCheatQuarantine -> {
                val summaryState by appGraph.postRideSummaryViewModel.uiState.collectAsStateWithLifecycle()
                val summaryRegionName = TraVerseUiProjector.postRideRegionName(atlasRootState)
                val rideBikeName = remember(summaryState.ride?.bikeId, garageRootState.bikes, activeBikeItem) {
                    val targetBikeId = summaryState.ride?.bikeId ?: activeBikeItem?.bike?.id
                    garageRootState.bikes.firstOrNull { it.bike.id == targetBikeId }?.bike?.name
                }
                val activePrivacyZones = remember(privacyRootState.zones) {
                    privacyRootState.zones.filter { it.active }
                }
                val postRidePrivacyStatus = remember(privacyRootState.zones) {
                    PrivacyZoneStatusFormatter.format(privacyRootState.zones)
                }
                val currentRide = summaryState.ride
                val currentRideTrack = currentRide?.track
                val matchingExportPreview = summaryState.exportPreview?.takeIf {
                    currentRide != null && it.rideId == currentRide.id
                }
                val computedMaskedPreview by androidx.compose.runtime.produceState<Pair<List<com.traverse.domain.model.TrackSegment>, Set<com.traverse.domain.model.HexId>>?>(
                    initialValue = null,
                    currentRide,
                    activePrivacyZones,
                    matchingExportPreview,
                ) {
                    if (currentRide == null || currentRideTrack == null || activePrivacyZones.isEmpty() || matchingExportPreview != null) {
                        value = null
                    } else {
                        value = withContext(Dispatchers.Default) {
                            val clipped = runCatching {
                                appGraph.circleClipperAdapter.clipTrackAndHexes(
                                    track = currentRideTrack,
                                    rideHexIds = currentRide.unlockedHexIds,
                                    circles = activePrivacyZones.map { z ->
                                        com.traverse.domain.ports.ClipCircle(
                                            centerLatDeg = z.effectiveCenterLatDeg,
                                            centerLonDeg = z.effectiveCenterLonDeg,
                                            radiusMeters = z.radiusMeters,
                                        )
                                    },
                                    extraTrimMinMeters = 50.0,
                                    extraTrimMaxMeters = 150.0,
                                    seed = currentRide.startedAtMs,
                                )
                            }.getOrNull()
                            if (clipped != null) {
                                clipped.segments to clipped.survivingHexIds
                            } else {
                                emptyList<com.traverse.domain.model.TrackSegment>() to emptySet()
                            }
                        }
                    }
                }
                val (previewSegments, previewHexIds, isPrivacyMaskApplied) = when {
                    currentRide == null -> Triple(
                        emptyList<com.traverse.domain.model.TrackSegment>(),
                        emptySet<com.traverse.domain.model.HexId>(),
                        false,
                    )
                    activePrivacyZones.isEmpty() -> Triple(
                        currentRideTrack?.segments.orEmpty(),
                        currentRide.unlockedHexIds,
                        false,
                    )
                    matchingExportPreview != null -> Triple(
                        matchingExportPreview.maskedTrackSegments,
                        matchingExportPreview.maskedHexIds,
                        true,
                    )
                    computedMaskedPreview != null -> Triple(
                        computedMaskedPreview!!.first,
                        computedMaskedPreview!!.second,
                        true,
                    )
                    else -> Triple(
                        emptyList<com.traverse.domain.model.TrackSegment>(),
                        emptySet<com.traverse.domain.model.HexId>(),
                        false,
                    )
                }
                val summary = remember(summaryState, fallbackDescentOverridden, usePreviewFixtures, summaryRegionName, rideBikeName) {
                    TraVerseUiProjector.projectPostRide(
                        state = summaryState,
                        fallbackOverridden = fallbackDescentOverridden,
                        usePreviewFixtures = usePreviewFixtures,
                        regionName = summaryRegionName,
                        selectedBikeLabel = rideBikeName,
                    )
                }
                PostRideAntiCheatQuarantineScreen(
                    summary = summary,
                    rideSegments = previewSegments,
                    rideUnlockedHexIds = previewHexIds,
                    maskedPrivacyZones = activePrivacyZones,
                    primaryPrivacyRadiusLabel = postRidePrivacyStatus.primaryRadiusLabelRu,
                    isPrivacyMaskApplied = isPrivacyMaskApplied,
                    confirmedProgress = {
                        ConfirmedRideProgressSection(
                            reader = appGraph.rideProgressReader,
                            revisions = appGraph.rideProgressRevisions,
                            target = ConfirmedRideProgressTarget.Ride(summary.rideId, currentRide?.id),
                        )
                    },
                    onUpdateRideTitle = { newTitle ->
                        val targetId = summaryState.ride?.id ?: summary.rideId
                        if (targetId != null) {
                            appGraph.postRideSummaryViewModel.onIntent(
                                PostRideSummaryIntent.UpdateRideTitle(targetId, newTitle),
                            )
                        }
                    },
                    onKeepTrim = { fallbackDescentOverridden = false },
                    onOverrideDescent = {
                        if (summaryState.canOverrideDescent) {
                            appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
                        } else if (usePreviewFixtures) {
                            fallbackDescentOverridden = true
                        }
                    },
                    onSaveAndOpenShareCard = {
                        shareStatusMessage = null
                        capturedPostcardMapBitmap = null
                        if (summaryState.ride != null) {
                            appGraph.postRideSummaryViewModel.onIntent(
                                PostRideSummaryIntent.PrepareExportPreview(
                                    seed = appGraph.clock.nowEpochMs(),
                                    forSocialShare = true,
                                ),
                            )
                        }
                        navigateTo(TraVerseDestination.PostRideShareCardPrivacyZone)
                    },
                    onOpenGarage = {
                        navState = navState.selectRootTab(RootTab.GARAGE, isDarkTheme = userDarkThemeEnabled)
                    },
                    onBackToAtlas = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                )
            }

            TraVerseDestination.PostRideShareCardPrivacyZone -> {
                val summaryState by appGraph.postRideSummaryViewModel.uiState.collectAsStateWithLifecycle()
                val activePrivacyZones = remember(privacyRootState.zones) {
                    privacyRootState.zones.filter { it.active }
                }
                val postcardPrivacyStatus = remember(privacyRootState.zones) {
                    PrivacyZoneStatusFormatter.format(privacyRootState.zones)
                }
                LaunchedEffect(summaryState.exportPreview, postcardPreset) {
                    capturedPostcardMapBitmap = null
                }
                DisposableEffect(Unit) {
                    onDispose {
                        capturedPostcardMapBitmap = null
                    }
                }
                LaunchedEffect(summaryState.ride?.id, activePrivacyZoneCount) {
                    if (summaryState.ride != null &&
                        (summaryState.exportPreview == null || summaryState.activePrivacyZoneCount != activePrivacyZoneCount)
                    ) {
                        appGraph.postRideSummaryViewModel.onIntent(
                            PostRideSummaryIntent.PrepareExportPreview(
                                seed = appGraph.clock.nowEpochMs(),
                                forSocialShare = true,
                            ),
                        )
                    }
                }
                val summaryRegionName = TraVerseUiProjector.postRideRegionName(atlasRootState)
                val summary = remember(summaryState, fallbackDescentOverridden, usePreviewFixtures, summaryRegionName) {
                    TraVerseUiProjector.projectPostRide(
                        state = summaryState,
                        fallbackOverridden = fallbackDescentOverridden,
                        usePreviewFixtures = usePreviewFixtures,
                        regionName = summaryRegionName,
                    )
                }
                val progressRevision by appGraph.rideProgressRevisions.collectAsStateWithLifecycle(initialValue = null)
                val previewRideId = summaryState.exportPreview?.rideId
                val confirmedNewHexCount = previewRideId
                    ?.takeIf { it == summaryState.ride?.id && activePrivacyZones.isEmpty() }
                    ?.let { appGraph.rideProgressReader.confirmedNewHexCountForExport(it, progressRevision) }
                PostRideShareCardPrivacyZoneScreen(
                    summary = summary,
                    confirmedNewHexCount = confirmedNewHexCount,
                    shareStatusMessage = shareStatusMessage,
                    shareStatusTone = shareStatusTone,
                    exportPreview = summaryState.exportPreview,
                    selectedPreset = postcardPreset,
                    onSelectPreset = { next ->
                        postcardPreset = next
                        capturedPostcardMapBitmap = null
                    },
                    maskedPrivacyZones = activePrivacyZones,
                    primaryPrivacyRadiusLabel = postcardPrivacyStatus.primaryRadiusLabelRu,
                    onMapSnapshotCaptured = { bmp -> capturedPostcardMapBitmap = bmp },
                    onSharePostcard = {
                        if (summaryState.exportPreview != null) {
                            appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.ConfirmExport)
                        }
                    },
                    onBackToAtlas = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                )
            }

            TraVerseDestination.DataHub -> {
                val rideHistoryState by appGraph.rideHistoryViewModel.uiState.collectAsStateWithLifecycle()
                val importState by appGraph.bulkImportViewModel.uiState.collectAsStateWithLifecycle()
                val regionName = atlasRootState.activeRegionPack?.name ?: "Атлас"
                LaunchedEffect(rideHistoryState.allSummaries) {
                    val missingIds = rideHistoryState.allSummaries
                        .map { it.id }
                        .filter { it !in rideSilhouettes }
                        .take(40)
                    if (missingIds.isNotEmpty()) {
                        val loaded = withContext(Dispatchers.IO) {
                            buildMap<UuidV7, List<List<Pair<Float, Float>>>> {
                                for (id in missingIds) {
                                    val ride = runCatching { appGraph.storage.getRideById(id) }.getOrNull()
                                    val segs = ride?.track?.segments.orEmpty()
                                    if (segs.isNotEmpty()) {
                                        put(id, RideSilhouetteBuilder.buildNormalizedSilhouette(segs))
                                    }
                                }
                            }
                        }
                        if (loaded.isNotEmpty()) {
                            rideSilhouettes = rideSilhouettes + loaded
                        }
                    }
                }
                val territoryDashboard = remember(territoryEvaluation, regionName, activePrivacyZoneCount) {
                    TraVerseUiProjector.projectTerritoryDashboard(
                        evaluation = territoryEvaluation,
                        regionName = regionName,
                        activePrivacyZoneCount = activePrivacyZoneCount,
                    )
                }
                JournalLogbookScreen(
                    rideHistory = rideHistoryState,
                    territoryDashboard = territoryDashboard,
                    confirmedProgress = {
                        ConfirmedRideProgressSection(
                            reader = appGraph.rideProgressReader,
                            revisions = appGraph.rideProgressRevisions,
                            target = ConfirmedRideProgressTarget.History,
                        )
                    },
                    rideSilhouettes = rideSilhouettes,
                    onQuickImportFile = {
                        if (AndroidActivityImportBuilder.canStartNewImportSelection(importState.phase)) {
                            importReadErrorMessage = null
                            activityImportLauncher.launch(arrayOf("*/*"))
                        }
                    },
                    onStartFirstRide = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onSelectRideHistorySource = { filter ->
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.SetSourceFilter(filter))
                    },
                    onSelectRideHistoryBike = { bikeId ->
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.SetBikeFilter(bikeId))
                    },
                    onOpenRideDetail = { rideId ->
                        rideDetailStatusMessage = null
                        appGraph.rideDetailViewModel.onIntent(RideDetailIntent.Load(rideId))
                        navState = navState.openRideDetail(rideId.value)
                    },
                    onResetRideHistoryFilters = {
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.SetSourceFilter(RideSourceFilter.ALL))
                        appGraph.rideHistoryViewModel.onIntent(RideHistoryIntent.SetBikeFilter(null))
                    },
                    onOpenTimeLapse = {
                        timeLapseStatusMessage = null
                        navigateTo(TraVerseDestination.AtlasTimeLapse)
                    },
                    onOpenMilestonePostcard = {
                        milestoneShareStatusMessage = null
                        navigateTo(TraVerseDestination.DataMilestoneShareCard)
                    },
                )
            }

            TraVerseDestination.AtlasTimeLapse -> {
                val timeLapseState by appGraph.atlasTimeLapseViewModel.uiState.collectAsStateWithLifecycle()
                val regionName = atlasRootState.activeRegionPack?.name ?: "Атлас"
                LaunchedEffect(debugAutoStartTimeLapseVideoExport, timeLapseState.timeline) {
                    if (debugAutoStartTimeLapseVideoExport &&
                        timeLapseState.timeline != null &&
                        timeLapseState.videoExportState is com.traverse.presentation.timelapse.TimeLapseVideoExportState.Idle
                    ) {
                        val resolution = AndroidTimeLapseMp4Exporter.negotiateResolution(context)
                        appGraph.atlasTimeLapseViewModel.onIntent(
                            AtlasTimeLapseIntent.StartVideoExport(resolutionPreset = resolution),
                        )
                    }
                }
                AtlasTimeLapseScreen(
                    state = timeLapseState,
                    regionName = regionName,
                    activePrivacyZones = privacyRootState.zones,
                    statusMessage = timeLapseStatusMessage,
                    statusTone = timeLapseStatusTone,
                    isExportingPostcard = isTimeLapseExporting,
                    onLoad = { isReduceMotion ->
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.Load(reduceMotionEnabled = isReduceMotion))
                    },
                    onDisposeTimeLapse = {
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.Dispose)
                    },
                    onTogglePlayPause = {
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.TogglePlayPause)
                    },
                    onScrubToKeyframe = { idx ->
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.ScrubToKeyframe(idx))
                    },
                    onStepDelta = { delta ->
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.StepDelta(delta))
                    },
                    onSelectSpeed = { speed ->
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.SetPlaybackSpeed(speed))
                    },
                    onSelectPeriodFilter = { filter ->
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.SetPeriodFilter(filter))
                    },
                    onShareEraPostcard = {
                        timeLapseStatusMessage = null
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.PrepareShareSnapshot)
                    },
                    onStartVideoExport = {
                        timeLapseStatusMessage = null
                        val resolution = AndroidTimeLapseMp4Exporter.negotiateResolution(context)
                        appGraph.atlasTimeLapseViewModel.onIntent(
                            AtlasTimeLapseIntent.StartVideoExport(resolutionPreset = resolution),
                        )
                    },
                    onCancelVideoExport = {
                        appGraph.atlasTimeLapseViewModel.onIntent(AtlasTimeLapseIntent.CancelVideoExport)
                    },
                    onVideoExportReady = { outputPath ->
                        val mp4File = File(outputPath)
                        val fileReady = mp4File.isFile && mp4File.length() > 0L
                        val launchedOk = when {
                            !fileReady -> false
                            debugAutoStartTimeLapseVideoExport -> true
                            else -> runCatching {
                                AndroidShareExportGateway.launchTimeLapseVideoSharesheet(
                                    context = context,
                                    mp4File = mp4File,
                                    summaryText = "Таймлапс открытий · $regionName · © OpenStreetMap · TraVerse",
                                )
                            }.isSuccess
                        }
                        if (launchedOk) {
                            timeLapseStatusTone = TvToastTone.Success
                            timeLapseStatusMessage = "Видео 9:16 готово к отправке"
                        } else {
                            timeLapseStatusTone = TvToastTone.Error
                            timeLapseStatusMessage = "Не удалось открыть отправку видео"
                        }
                    },
                    onStartFirstRide = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    onOpenPrivacyZones = choosePrivacyZone,
                    onClose = { navigateBackOrToTab(RootTab.DATA) },
                )
            }

            TraVerseDestination.RideDetail -> {
                val rideDetailState by appGraph.rideDetailViewModel.uiState.collectAsStateWithLifecycle()
                val rideHistoryState by appGraph.rideHistoryViewModel.uiState.collectAsStateWithLifecycle()
                val targetId = navState.activeRideDetailId?.let { UuidV7.parseOrNull(it) }
                    ?: rideHistoryState.allSummaries.firstOrNull()?.id
                LaunchedEffect(navState.activeRideDetailId, rideHistoryState.allSummaries) {
                    if (targetId != null &&
                        rideDetailState.ride?.id != targetId &&
                        !rideDetailState.isLoading
                    ) {
                        appGraph.rideDetailViewModel.onIntent(RideDetailIntent.Load(targetId))
                    }
                }
                val ridePrivacyStatus = remember(privacyRootState.zones) {
                    PrivacyZoneStatusFormatter.format(privacyRootState.zones)
                }
                val activeRidePrivacyZones = remember(privacyRootState.zones) {
                    privacyRootState.zones.filter { it.active }
                }
                RideDetailScreen(
                    state = rideDetailState,
                    confirmedProgress = {
                        ConfirmedRideProgressSection(
                            reader = appGraph.rideProgressReader,
                            revisions = appGraph.rideProgressRevisions,
                            target = ConfirmedRideProgressTarget.Ride(targetId, rideDetailState.ride?.id),
                        )
                    },
                    primaryPrivacyRadiusLabel = ridePrivacyStatus.primaryRadiusLabelRu,
                    activePrivacyZones = activeRidePrivacyZones,
                    statusMessage = rideDetailStatusMessage,
                    statusTone = rideDetailStatusTone,
                    onBack = { navigateBackOrToTab(RootTab.DATA) },
                    onTogglePrivacyPreview = {
                        appGraph.rideDetailViewModel.onIntent(RideDetailIntent.ToggleOnDevicePrivacyPreview)
                    },
                    onOpenTimeLapse = {
                        timeLapseStatusMessage = null
                        navigateTo(TraVerseDestination.AtlasTimeLapse)
                    },
                    onSaveMetadata = { title, bikeId ->
                        rideDetailStatusMessage = null
                        appGraph.rideDetailViewModel.onIntent(
                            RideDetailIntent.SaveMetadata(title = title, bikeId = bikeId),
                        )
                    },
                    onExportPostcard = {
                        rideDetailStatusMessage = null
                        appGraph.rideDetailViewModel.onIntent(
                            RideDetailIntent.PrepareShareExport(seed = appGraph.clock.nowEpochMs()),
                        )
                    },
                    onExportGpx = {
                        rideDetailStatusMessage = null
                        appGraph.rideDetailViewModel.onIntent(
                            RideDetailIntent.ExportGpx(seed = appGraph.clock.nowEpochMs()),
                        )
                    },
                    onConfirmDelete = {
                        rideDetailStatusMessage = null
                        appGraph.rideDetailViewModel.onIntent(RideDetailIntent.DeleteRide)
                    },
                    onRepeatRoute = { reverse ->
                        appGraph.rideDetailViewModel.onIntent(RideDetailIntent.RepeatRideAsRoute(reverse = reverse))
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                    sampleElevationAt = appGraph.rideDetailViewModel::sampleElevationAt,
                )
            }

            TraVerseDestination.DataMilestoneShareCard -> {
                val activeTheme = LocalTvTheme.current
                val regionName = atlasRootState.activeRegionPack?.name ?: "Атлас"
                val effectivePrivacyZones = remember(privacyRootState.zones, hideHomeOnMilestonePostcard) {
                    if (hideHomeOnMilestonePostcard) privacyRootState.zones else emptyList()
                }
                val milestoneSpec = remember(
                    territoryEvaluation,
                    atlasRootState.territory.unlockedHexes,
                    effectivePrivacyZones,
                    regionName,
                ) {
                    MilestonePostcardLayout.buildSpec(
                        regionName = regionName,
                        evaluation = territoryEvaluation,
                        unlockedHexes = atlasRootState.territory.unlockedHexes,
                        activePrivacyZones = effectivePrivacyZones,
                        hexCenterResolver = { hexId -> runCatching { appGraph.h3.center(hexId) }.getOrNull() },
                        neighborResolver = HexNeighborResolver { cell ->
                            runCatching { appGraph.h3.gridDiskK1(cell) }.getOrDefault(emptyList())
                        },
                    )
                }
                val postcardPrivacyStatus = remember(privacyRootState.zones, hideHomeOnMilestonePostcard) {
                    PrivacyZoneStatusFormatter.format(
                        zones = privacyRootState.zones,
                        isMaskingEnabled = hideHomeOnMilestonePostcard,
                    )
                }
                DataMilestoneShareCardScreen(
                    spec = milestoneSpec,
                    privacyStatus = postcardPrivacyStatus,
                    hideHomeEnabled = hideHomeOnMilestonePostcard,
                    onToggleHideHome = { hideHomeOnMilestonePostcard = it },
                    onConfigurePrivacyZone = choosePrivacyZone,
                    statusMessage = milestoneShareStatusMessage,
                    statusTone = milestoneShareStatusTone,
                    isRenderingPng = isMilestonePostcardRendering,
                    onShareMilestonePostcard = {
                        if (isMilestonePostcardRendering) return@DataMilestoneShareCardScreen
                        uiScope.launch {
                            isMilestonePostcardRendering = true
                            try {
                                val pngFile = withContext(Dispatchers.Default) {
                                    AndroidPostcardRenderer.renderMilestone9x16Png(
                                        cacheDir = context.cacheDir,
                                        spec = milestoneSpec,
                                        theme = activeTheme,
                                    )
                                }
                                if (pngFile != null) {
                                    val shareSummary = "${milestoneSpec.headlineText} · ${milestoneSpec.islandStatText} · ${milestoneSpec.attributionText} · TraVerse"
                                    AndroidShareExportGateway.launchMilestonePostcardSharesheet(
                                        context = context,
                                        pngFile = pngFile,
                                        headline = milestoneSpec.headlineText,
                                        summaryText = shareSummary,
                                    )
                                    milestoneShareStatusTone = TvToastTone.Success
                                    milestoneShareStatusMessage = "Открытка 9:16 готова к отправке"
                                } else {
                                    milestoneShareStatusTone = TvToastTone.Error
                                    milestoneShareStatusMessage = "Не удалось подготовить открытку 9:16"
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (err: Throwable) {
                                milestoneShareStatusTone = TvToastTone.Error
                                milestoneShareStatusMessage = appGraph.redactor.redactMessage(
                                    err.message ?: "Ошибка экспорта открытки 9:16",
                                )
                            } finally {
                                isMilestonePostcardRendering = false
                            }
                        }
                    },
                    onBack = { navigateBackOrToTab(RootTab.DATA) },
                )
            }

            TraVerseDestination.SettingsHub -> {
                val atlas = remember(atlasRootState, usePreviewFixtures, activePrivacyZoneCount) {
                    TraVerseUiProjector.projectAtlas(atlasRootState, usePreviewFixtures, activePrivacyZoneCount)
                }
                val paywallState by appGraph.paywallViewModel.uiState.collectAsStateWithLifecycle()
                val settingsPrivacyStatus = remember(privacyRootState.zones) {
                    PrivacyZoneStatusFormatter.format(privacyRootState.zones)
                }
                SettingsHubScreen(
                    atlas = atlas,
                    selectedTheme = themeSelection,
                    hasProAccess = paywallState.accessState.hasProAccess,
                    privacySubtitleOverride = settingsPrivacyStatus.settingsSubtitleRu,
                    diagnosticsStatusMessage = diagnosticsStatusMessage,
                    diagnosticsStatusTone = diagnosticsStatusTone,
                    autoPauseEnabled = autoPauseEnabled,
                    onToggleAutoPause = { enabled ->
                        autoPauseEnabled = enabled
                        appGraph.localPreferences.isAutoPauseEnabled = enabled
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.SetAutoPauseEnabled(enabled))
                    },
                    onSelectTheme = selectAppTheme,
                    onOpenOfflinePacks = {
                        questExportStatusMessage = null
                        navigateTo(TraVerseDestination.MapHomeOffline)
                    },
                    onOpenPrivacyZones = choosePrivacyZone,
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onOpenBackup = { navigateTo(TraVerseDestination.SettingsBackupManualZip) },
                    onOpenPaywall = { navigateTo(TraVerseDestination.PaywallProOffer) },
                    onExportDiagnostics = {
                        uiScope.launch {
                            try {
                                val diagFile = withContext(Dispatchers.IO) {
                                    val bundle = appGraph.observabilityHub.exportDiagnosticZip(persistToDisk = false)
                                    val exportDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
                                    File(exportDir, bundle.fileName).apply { writeBytes(bundle.zipBytes) }
                                }
                                val authority = "${context.packageName}.fileprovider"
                                val uri = FileProvider.getUriForFile(context, authority, diagFile)
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/zip"
                                    putExtra(Intent.EXTRA_SUBJECT, "TraVerse · Диагностика")
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val chooser = Intent.createChooser(shareIntent, "Экспортировать диагностику").apply {
                                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(chooser)
                                diagnosticsStatusTone = TvToastTone.Success
                                diagnosticsStatusMessage = "Диагностический архив готов к отправке"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (err: Throwable) {
                                diagnosticsStatusTone = TvToastTone.Error
                                diagnosticsStatusMessage = appGraph.redactor.redactMessage(
                                    err.message ?: "Не удалось экспортировать диагностику",
                                )
                            }
                        }
                    },
                )
            }

            TraVerseDestination.ImportLocalBulkZip -> {
                val importState by appGraph.bulkImportViewModel.uiState.collectAsStateWithLifecycle()
                val bulkImport = remember(
                    importState,
                    usePreviewFixtures,
                    importReadErrorMessage,
                    selectedImportArchiveName,
                    activeBikeItem?.bike?.name,
                ) {
                    val base = TraVerseUiProjector.projectBulkImport(
                        state = importState,
                        usePreviewFixtures = usePreviewFixtures,
                        selectedArchiveName = selectedImportArchiveName,
                        activeBikeName = activeBikeItem?.bike?.name,
                    )
                    if (!importReadErrorMessage.isNullOrBlank()) {
                        base.copy(errorMessage = importReadErrorMessage)
                    } else {
                        base
                    }
                }
                ImportLocalBulkZipScreen(
                    bulkImport = bulkImport,
                    databaseSummary = databaseSummary,
                    onBackToAtlas = { navigateBackOrToTab(RootTab.SETTINGS) },
                    onOpenPrivacyZone = choosePrivacyZone,
                    onPickSingleFile = {
                        if (AndroidActivityImportBuilder.canStartNewImportSelection(importState.phase)) {
                            importReadErrorMessage = null
                            activityImportLauncher.launch(arrayOf("*/*"))
                        }
                    },
                )
            }

            TraVerseDestination.SettingsPrivacyZoneEdit -> {
                val privacyState = privacyRootState
                val fallbackPackCenter = remember(packDownloadState, packCatalog) {
                    LiveMapCameraPolicy.resolveRecenterTarget(
                        hasLocationPermission = hasLocationPermission,
                        lastKnownUserLocation = lastLiveCoordinate,
                        installedPackBBox = resolveInstalledPackBBox(),
                    )
                }
                val existingZoneCenter = remember(privacyState.zones, editingPrivacyZoneId) {
                    privacyState.zones
                        .find { it.id.value == editingPrivacyZoneId }
                        ?.let { GeoCoordinate(it.effectiveCenterLatDeg, it.effectiveCenterLonDeg) }
                }
                val livePrivacyCenter = existingZoneCenter ?: activeCameraCenter ?: fallbackPackCenter
                val privacy = remember(
                    privacyState,
                    privacyRadiusSliderOverride,
                    livePrivacyCenter,
                    editingPrivacyZoneId,
                    isPrivacySaveInFlight,
                ) {
                    val projected = TraVerseUiProjector.projectPrivacyZone(
                        state = privacyState,
                        sliderFractionOverride = privacyRadiusSliderOverride,
                        selectedCenter = livePrivacyCenter,
                        editingPrivacyZoneId = editingPrivacyZoneId,
                    )
                    if (isPrivacySaveInFlight) projected.copy(canSave = false, isSaving = true) else projected
                }
                SettingsPrivacyZoneEditScreen(
                    privacy = privacy,
                    liveMapCenter = livePrivacyCenter,
                    privacyStatusMessage = privacyStatusMessage,
                    privacyStatusTone = privacyStatusTone,
                    onRadiusFractionChange = {
                        privacyStatusMessage = null
                        privacyRadiusSliderOverride = it
                    },
                    onSavePrivacyZone = {
                        val intent = privacy.saveIntent ?: return@SettingsPrivacyZoneEditScreen
                        val (updated, allowed) = PrivacyZoneEditorCoordinator(
                            editingPrivacyZoneId = editingPrivacyZoneId,
                            choosingPrivacyZone = choosingPrivacyZone,
                            pendingChoosePrivacyZone = pendingChoosePrivacyZone,
                            isSaveInFlight = isPrivacySaveInFlight,
                        ).tryBeginSave(privacy.canSave)
                        if (allowed) {
                            privacyStatusMessage = null
                            isPrivacySaveInFlight = updated.isSaveInFlight
                            appGraph.privacyZoneViewModel.onIntent(intent)
                        }
                    },
                    onDeletePrivacyZone = {
                        val targetId = editingPrivacyZoneId?.let { raw -> runCatching { UuidV7(raw) }.getOrNull() }
                            ?: return@SettingsPrivacyZoneEditScreen
                        privacyStatusMessage = null
                        appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.DeleteZone(targetId))
                    },
                    onBackToAtlas = { navigateBackOrToTab(RootTab.SETTINGS) },
                )
            }

            TraVerseDestination.GarageBikeDetailDefault -> {
                val garage = remember(
                    garageRootState,
                    chainWearSliderOverride,
                    padsWearSliderOverride,
                    usePreviewFixtures,
                    wearOffsetsByBikeId,
                ) {
                    TraVerseUiProjector.projectGarage(
                        state = garageRootState,
                        chainSliderOverride = chainWearSliderOverride,
                        usePreviewFixtures = usePreviewFixtures,
                        wearOffsetsByBikeId = wearOffsetsByBikeId,
                        padsSliderOverride = padsWearSliderOverride,
                    )
                }
                GarageBikeDetailDefaultScreen(
                    garage = garage,
                    undoToastMessage = garageUndoMessage,
                    onUndoMaintenanceAction = {
                        if (garage.undoBanner != null) {
                            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.UndoLastMaintenanceService)
                        } else {
                            val snapshot = garageUndoSnapshot
                            if (snapshot != null) {
                                appGraph.maintenanceStore?.setWearOffsets(snapshot.first, snapshot.second)
                                garageUndoSnapshot = null
                                garageUndoMessage = null
                                appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                            }
                        }
                    },
                    onRecordComponentServiced = { scheduleId ->
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntent.RecordComponentServiced(scheduleId = scheduleId),
                        )
                    },
                    onAddCustomComponent = { preset, title, intervalKm, intervalDays, alreadyUsedKm, alreadyElapsedDays, notes ->
                        val targetBikeId = garage.activeBikeId ?: return@GarageBikeDetailDefaultScreen
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntent.AddCustomMaintenanceComponent(
                                bikeId = targetBikeId,
                                preset = preset,
                                title = title,
                                intervalKm = intervalKm,
                                intervalDays = intervalDays,
                                alreadyUsedKm = alreadyUsedKm,
                                alreadyElapsedDays = alreadyElapsedDays,
                                notes = notes,
                            ),
                        )
                    },
                    onDeleteComponent = { scheduleId ->
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntent.DeleteMaintenanceComponent(scheduleId),
                        )
                    },
                    onUpdateHistoryNote = { entryId, notes ->
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntent.UpdateMaintenanceHistoryNote(entryId = entryId, notes = notes),
                        )
                    },
                    onDeleteHistoryEntry = { entryId ->
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntent.DeleteMaintenanceHistoryEntry(entryId = entryId),
                        )
                    },
                    debugInitialAddComponentSheet = debugInitialGarageAddSheet,
                    debugInitialHistorySheet = debugInitialGarageHistorySheet,
                    onSelectBike = { bikeId ->
                        chainWearSliderOverride = null
                        padsWearSliderOverride = null
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.SelectActiveBike(bikeId))
                    },
                    onOpenAddBike = {
                        pendingNewBikeSave = null
                        editingGarageBikeId = null
                        isEditingExistingBike = false
                        navigateTo(TraVerseDestination.GarageEditBike)
                    },
                    onOpenEditBike = {
                        pendingNewBikeSave = null
                        editingGarageBikeId = garage.activeBikeId?.value
                        isEditingExistingBike = garage.activeBikeId != null
                        navigateTo(TraVerseDestination.GarageEditBike)
                    },
                    onOpenRideLogbook = {
                        navState = navState.selectRootTab(RootTab.DATA, isDarkTheme = userDarkThemeEnabled)
                    },
                    onUpdateComponentLimits = { chainLimitKm, padsLimitKm ->
                        val targetBikeId = garage.activeBikeId
                        if (targetBikeId != null) {
                            val current = appGraph.maintenanceStore?.getWearOffsets(targetBikeId)
                                ?: com.traverse.app.di.BikeWearOffsets()
                            appGraph.maintenanceStore?.setWearOffsets(
                                targetBikeId,
                                current.copy(chainLimitKm = chainLimitKm, padsLimitKm = padsLimitKm),
                            )
                            garageUndoMessage = "Интервалы обновлены: цепь ${chainLimitKm.toInt()} км · колодки ${padsLimitKm.toInt()} км"
                            garageUndoSnapshot = targetBikeId to current
                            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                        }
                    },
                    onSelectValhallaProfile = { profile ->
                        pendingNewBikeSave = null
                        val activeId = garage.activeBikeId ?: return@GarageBikeDetailDefaultScreen
                        appGraph.bikeGarageViewModel.onIntent(
                            BikeGarageIntentFactory.buildUpdateBikeIntent(
                                state = garageRootState,
                                bikeId = activeId,
                                name = garage.bikeName,
                                profile = profile,
                            ),
                        )
                    },
                    onResetChainLubrication = {
                        val chainSchedule = garage.components.firstOrNull {
                            it.preset == com.traverse.domain.garage.MaintenanceComponentPreset.CHAIN
                        }
                        if (chainSchedule != null) {
                            appGraph.bikeGarageViewModel.onIntent(
                                BikeGarageIntent.RecordComponentServiced(chainSchedule.scheduleId),
                            )
                        } else {
                            val targetBikeId = garage.activeBikeId
                            if (targetBikeId != null) {
                                val previous = appGraph.maintenanceStore?.getWearOffsets(targetBikeId)
                                if (previous != null) {
                                    garageUndoSnapshot = targetBikeId to previous
                                    garageUndoMessage = "Цепь смазана"
                                }
                                appGraph.maintenanceStore?.resetChainLubrication(
                                    bikeId = targetBikeId,
                                    bikeTotalKm = garage.activeBikeTotalKm,
                                )
                                appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                            }
                        }
                        chainWearSliderOverride = null
                    },
                    onResetPadsWear = {
                        val padsSchedule = garage.components.firstOrNull {
                            it.preset == com.traverse.domain.garage.MaintenanceComponentPreset.BRAKE_PADS
                        }
                        if (padsSchedule != null) {
                            appGraph.bikeGarageViewModel.onIntent(
                                BikeGarageIntent.RecordComponentServiced(padsSchedule.scheduleId),
                            )
                        } else {
                            val targetBikeId = garage.activeBikeId
                            if (targetBikeId != null) {
                                val previous = appGraph.maintenanceStore?.getWearOffsets(targetBikeId)
                                if (previous != null) {
                                    garageUndoSnapshot = targetBikeId to previous
                                    garageUndoMessage = "Колодки обновлены"
                                }
                                appGraph.maintenanceStore?.resetPadsWear(
                                    bikeId = targetBikeId,
                                    bikeTotalKm = garage.activeBikeTotalKm,
                                )
                                appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                            }
                        }
                        padsWearSliderOverride = null
                    },
                )
            }

            TraVerseDestination.GarageEditBike -> {
                val garage = remember(
                    garageRootState,
                    usePreviewFixtures,
                    wearOffsetsByBikeId,
                ) {
                    TraVerseUiProjector.projectGarage(
                        state = garageRootState,
                        chainSliderOverride = null,
                        usePreviewFixtures = usePreviewFixtures,
                        wearOffsetsByBikeId = wearOffsetsByBikeId,
                    )
                }
                val targetBikeId = remember(editingGarageBikeId, garage.activeBikeId, isEditingExistingBike) {
                    if (isEditingExistingBike) {
                        editingGarageBikeId?.let { raw -> runCatching { UuidV7(raw) }.getOrNull() }
                            ?: garage.activeBikeId
                    } else {
                        null
                    }
                }
                val isEditing = targetBikeId != null
                val targetOffsets = remember(targetBikeId, wearOffsetsByBikeId) {
                    targetBikeId?.let { wearOffsetsByBikeId[it.value] }
                }
                val initialChainKm = remember(isEditing, targetOffsets, garage.activeBikeTotalKm) {
                    if (isEditing && targetOffsets != null) {
                        targetOffsets.chainCurrentKm(garage.activeBikeTotalKm).roundToInt()
                    } else {
                        0
                    }
                }
                val initialChainLimitKm = remember(isEditing, targetOffsets) {
                    (if (isEditing) targetOffsets?.chainLimitKm else null)?.roundToInt()
                        ?: BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM.roundToInt()
                }
                val initialPadsKm = remember(isEditing, targetOffsets, garage.activeBikeTotalKm) {
                    if (isEditing && targetOffsets != null) {
                        targetOffsets.padsCurrentKm(garage.activeBikeTotalKm).roundToInt()
                    } else {
                        0
                    }
                }
                val initialPadsLimitKm = remember(isEditing, targetOffsets) {
                    (if (isEditing) targetOffsets?.padsLimitKm else null)?.roundToInt()
                        ?: BikeWearOffsets.DEFAULT_PADS_LIMIT_KM.roundToInt()
                }
                GarageEditBikeScreen(
                    isEditing = isEditing,
                    initialBikeName = if (isEditing) garage.bikeName else "",
                    initialProfile = if (isEditing) garage.activeBikeProfile else onboardingBikeStyle,
                    initialIsPrimary = if (isEditing) garage.activeBikeIsPrimary else garage.bikes.isEmpty(),
                    initialChainKm = initialChainKm,
                    initialChainLimitKm = initialChainLimitKm,
                    initialPadsKm = initialPadsKm,
                    initialPadsLimitKm = initialPadsLimitKm,
                    bikeId = targetBikeId,
                    onBack = {
                        pendingNewBikeSave = null
                        navigateBackOrToTab(RootTab.GARAGE)
                    },
                    onSave = { name, profile, makePrimary, wearDraft ->
                        if (targetBikeId != null) {
                            pendingNewBikeSave = null
                            val updatedOffsets = BikeGarageWearHelper.buildOffsetsForDraft(
                                bikeTotalKm = garage.activeBikeTotalKm,
                                draft = wearDraft,
                            )
                            appGraph.maintenanceStore?.setWearOffsets(targetBikeId, updatedOffsets)
                            if (makePrimary && !garage.activeBikeIsPrimary) {
                                pendingPromotePrimaryBikeId = targetBikeId
                            }
                            appGraph.bikeGarageViewModel.onIntent(
                                BikeGarageIntentFactory.buildUpdateBikeIntent(
                                    state = garageRootState,
                                    bikeId = targetBikeId,
                                    name = name,
                                    profile = profile,
                                ),
                            )
                        } else {
                            pendingNewBikeSave = PendingNewBikeSave(wearDraft = wearDraft)
                            appGraph.bikeGarageViewModel.onIntent(
                                BikeGarageIntent.AddBike(
                                    name = name,
                                    brand = profile.storageCode,
                                    makePrimary = makePrimary,
                                ),
                            )
                        }
                        navigateBackOrToTab(RootTab.GARAGE)
                    },
                    onDelete = if (targetBikeId != null) {
                        { idToDelete ->
                            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.DeleteBike(idToDelete))
                            navigateBackOrToTab(RootTab.GARAGE)
                        }
                    } else {
                        null
                    },
                )
            }

            TraVerseDestination.SettingsBackupManualZip -> {
                SettingsBackupManualZipScreen(
                    databaseSummary = databaseSummary,
                    backupStatusMessage = backupStatusMessage,
                    backupStatusTone = backupStatusTone,
                    isBackupBusy = isBackupBusy,
                    onBackToAtlas = { navigateBackOrToTab(RootTab.SETTINGS) },
                    onExportAtlasZip = {
                        exportBackupLauncher.launch("traverse-atlas-backup.zip")
                    },
                    onRestoreAtlasZip = {
                        restoreBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    },
                )
            }

            TraVerseDestination.PaywallProOffer -> {
                val paywallState by appGraph.paywallViewModel.uiState.collectAsStateWithLifecycle()
                LaunchedEffect(appGraph) {
                    appGraph.paywallViewModel.onIntent(
                        PaywallIntent.RefreshEntitlement(isRideActive = activeHudState.isRideActive),
                    )
                    appGraph.billingClient?.let { client ->
                        billingCatalog = client.fetchStorefrontCatalog()
                    }
                }
                val paywall = remember(paywallState, billingCatalog) {
                    TraVerseUiProjector.projectPaywall(paywallState, billingCatalog)
                }
                PaywallProOfferScreen(
                    paywall = paywall,
                    onSelectSku = { sku -> appGraph.paywallViewModel.onIntent(PaywallIntent.SelectSku(sku)) },
                    onPurchaseSelected = { appGraph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku) },
                    onRestorePurchases = { appGraph.paywallViewModel.onIntent(PaywallIntent.RestorePurchases) },
                    onContinueFree = {
                        appGraph.paywallViewModel.onIntent(PaywallIntent.ContinueFree)
                        navigateBackOrToTab(RootTab.SETTINGS)
                    },
                    onOpenFreeComparison = { navigateTo(TraVerseDestination.PaywallProFreeComparison) },
                )
            }

            TraVerseDestination.PaywallProFreeComparison -> {
                PaywallProFreeComparisonScreen(
                    onBackToOffer = { navigateBackOrToTab(RootTab.SETTINGS) },
                    onStayFreeBackToAtlas = {
                        navState = navState.selectRootTab(RootTab.ATLAS, isDarkTheme = userDarkThemeEnabled)
                    },
                )
            }
                }
            }

            if (showBottomTabBar) {
                TraVerseBottomNavigationBar(
                    activeTab = navState.activeRootTab,
                    onSelectTab = { tab ->
                        navState = navState.selectRootTab(tab, isDarkTheme = userDarkThemeEnabled)
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

internal fun RegionPackManagerViewModel.loadRegionPacks(
    activePackId: String?,
    debugProOverride: Boolean,
) {
    onIntent(
        RegionPackManagerIntent.Load(
            activePackId = activePackId,
            devProUnlocked = BuildConfig.DEBUG && debugProOverride,
        ),
    )
}

internal suspend fun AtlasMapViewModel.generateAndroidSmartLoop(
    origin: GeoCoordinate?,
    shuffle: Boolean,
    bounds: Map<String, RegionBBox>,
    storage: StoragePort,
    entitlementEngine: EntitlementEngine,
): Boolean {
    val freeQuota = withContext(Dispatchers.IO) {
        val access = entitlementEngine.reconcile(storage.getEntitlementState(), remote = null).accessState
        if (access.hasProAccess) null else storage.getQuotaState()
    }
    val state = uiState.value
    val candidates = state.regionPacks.filter { it.isDownloaded }.mapNotNull { pack ->
        bounds[pack.packId]?.let { box -> pack to box }
    }
    val homeId = freeQuota?.let { quota ->
        quota.homeRegionPackId ?: state.regionPacks.firstOrNull { it.isHomePack }?.packId
    }
    val home = candidates.firstOrNull { (pack, _) -> pack.packId == homeId }
    // Never clamp an out-of-coverage GPS fix into Home before the Free access check.
    val resolvedOrigin = if (homeId != null) {
        origin ?: home?.second?.center
    } else {
        SmartFogLoopGenerator.resolveOrigin(origin, null, candidates.map { it.second })
    } ?: return false
    val (target, bbox) = home?.takeIf { (_, box) -> box.contains(resolvedOrigin) }
        ?: candidates.filter { (_, box) -> box.contains(resolvedOrigin) }
            .maxByOrNull { (_, box) -> box.areaDeg2 }
        ?: return false
    // Atlas can enforce the paywall only when the quota already has a persisted Home ID.
    if (homeId != null && target.packId != homeId && freeQuota.homeRegionPackId == null) return false

    // Atlas captures the active ID synchronously for both entitlement and the hex snapshot.
    if (target.packId != state.activeRegionPackId) onIntent(AtlasMapIntent.SelectRegionPack(target.packId))
    if (uiState.value.activeRegionPackId != target.packId) return false
    onIntent(
        AtlasMapIntent.GenerateSmartFogLoop(
            shuffleNextSector = shuffle,
            riderOrigin = resolvedOrigin,
            packBBox = bbox,
            regionName = target.name,
        ),
    )
    return true
}
