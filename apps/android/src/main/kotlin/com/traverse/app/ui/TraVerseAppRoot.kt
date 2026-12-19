package com.traverse.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.di.BillingStorefrontCatalog
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.moscowQuestWaypoints
import com.traverse.app.ui.flows.GarageBikeDetailDefaultScreen
import com.traverse.app.ui.flows.ImportLocalBulkZipScreen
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
import com.traverse.app.ui.flows.RideHudActiveSunlightScreen
import com.traverse.app.ui.flows.RideHudGpsLostTunnelScreen
import com.traverse.app.ui.flows.SettingsBackupManualZipScreen
import com.traverse.app.ui.flows.SettingsPrivacyZoneEditScreen
import com.traverse.app.ui.io.AndroidActivityImportBuilder
import com.traverse.app.ui.io.AndroidAtlasBackupGateway
import com.traverse.app.ui.io.AndroidLocationFeedController
import com.traverse.app.ui.io.AndroidLocationFeedMapper
import com.traverse.app.ui.io.AndroidPermissionRequestDecision
import com.traverse.app.ui.io.AndroidRuntimePermissionPolicy
import com.traverse.app.ui.io.AndroidShareExportGateway
import com.traverse.app.ui.io.AndroidWalCrashRecovery
import com.traverse.app.ui.io.TraVerseRideRecordingService
import com.traverse.app.ui.model.PrivacyZoneChooserAction
import com.traverse.app.ui.model.PrivacyZoneEditorCoordinator
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.entitlements.ProductSku
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.garage.BikeGarageEffect
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.imports.BulkImportEffect
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.paywall.PaywallEffect
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.privacy.PrivacyZoneEffect
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryEffect
import com.traverse.presentation.summary.PostRideSummaryIntent
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TraVerseAppRoot(
    appGraph: TraVerseAppGraph,
    initialDestination: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
    initialThemeOverride: TvThemeMode? = null,
    usePreviewFixtures: Boolean = false,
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
    var privacyLatInput by remember { mutableStateOf("") }
    var privacyLonInput by remember { mutableStateOf("") }
    var chainWearSliderOverride by remember { mutableStateOf<Float?>(null) }
    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var backupStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var isBackupBusy by remember { mutableStateOf(false) }
    var shareStatusMessage by remember { mutableStateOf<String?>(null) }
    var shareStatusTone by remember { mutableStateOf(TvToastTone.Info) }
    var importReadErrorMessage by remember { mutableStateOf<String?>(null) }
    var activeImportStagingDir by remember { mutableStateOf<File?>(null) }
    val locationController = remember(context) { AndroidLocationFeedController(context) }
    var hasLocationPermission by remember(locationController) {
        mutableStateOf(locationController.hasAnyLocationPermission())
    }
    var locationPermissionDenied by remember { mutableStateOf(false) }
    var hasRequestedLocationPermission by rememberSaveable { mutableStateOf(false) }
    var showPermissionRationale by rememberSaveable { mutableStateOf(false) }
    var pendingRideTitle by remember { mutableStateOf<String?>(null) }
    var hasDeferredRegionPackToWifi by rememberSaveable { mutableStateOf(false) }
    var billingCatalog by remember { mutableStateOf(BillingStorefrontCatalog.offlineDefault()) }
    val uiScope = rememberCoroutineScope()
    val mapHost = LocalMapHost.current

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
    DisposableEffect(lifecycleOwner, locationController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncLocationAuthorization()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val beginRideAndEnterHud: (String) -> Unit = { title ->
        val activeBikeId = appGraph.bikeGarageViewModel.uiState.value.activeBikeId
        val hudPhase = appGraph.activeRideHudViewModel.uiState.value.phase
        if (hudPhase == RideRecordingPhase.IDLE || hudPhase == RideRecordingPhase.SUMMARY) {
            appGraph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(
                    riderId = appGraph.riderId,
                    bikeId = activeBikeId,
                    title = title,
                ),
            )
        }
        navState = navState.navigateTo(TraVerseDestination.RideHudActiveSunlight)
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
                navState = navState.navigateTo(TraVerseDestination.RideHudActiveSunlight)
            }
        }
    }

    val requestRideLocationPermissions: (String, Boolean) -> Unit = { title, bypassRationale ->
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
                backupStatusMessage = "Атлас сохранён (${exported.byteCount} Б, SHA-256: ${exported.sha256Hex.take(12)}…)"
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
                    AndroidAtlasBackupGateway.restoreBackup(appGraph, bytes)
                }
                backupStatusTone = TvToastTone.Success
                backupStatusMessage =
                    "Восстановлено: ${summary.restoredRides} Ride, ${summary.restoredBikes} Bike, ${summary.rebuiltUnlockedHexCount} Hex"
                appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
                appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
                appGraph.paywallViewModel.onIntent(PaywallIntent.Load(isRideActive = false))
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

    LaunchedEffect(appGraph) {
        val recoveredRides = withContext(Dispatchers.IO) {
            runCatching { AndroidWalCrashRecovery.recoverPendingRides(appGraph) }.getOrDefault(emptyList())
        }
        appGraph.regionPackInstallCoordinator.prefetchCatalog()
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
        appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
        appGraph.paywallViewModel.onIntent(PaywallIntent.Load(isRideActive = false))
        if (recoveredRides.isNotEmpty()) {
            appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
            appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
        }

        launch {
            appGraph.activeRideHudViewModel.effects.collect { effect ->
                when (effect) {
                    is ActiveRideHudEffect.RideFinalized -> {
                        // INVARIANT: ADR-003 §2.3 — unlink finalized WAL after Ride persistence so deleting the Ride later never resurrects it on restart.
                        withContext(Dispatchers.IO) {
                            AndroidWalCrashRecovery.deleteWalFile(appGraph.storagePaths.walDirectory, effect.ride.id)
                        }
                        appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(effect.ride.id))
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
                        navState = navState.applyActiveRideEffect(effect)
                    }

                    is ActiveRideHudEffect.EmptyRideDiscarded -> {
                        withContext(Dispatchers.IO) {
                            AndroidWalCrashRecovery.deleteWalFile(appGraph.storagePaths.walDirectory, effect.rideId)
                        }
                        navState = navState.applyActiveRideEffect(effect)
                    }

                    else -> Unit
                }
            }
        }
        launch {
            appGraph.paywallViewModel.effects.collect { effect ->
                if (effect is PaywallEffect.Dismissed) {
                    navState = navState.resetTo(TraVerseDestination.MapHomeDefault)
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
                        privacyLatInput = ""
                        privacyLonInput = ""
                        navState = navState.navigateTo(TraVerseDestination.GarageBikeDetailDefault)
                    }
                    PrivacyZoneEffect.PaywallRequired -> {
                        isPrivacySaveInFlight = currentCoordinator.onPaywallRequired().isSaveInFlight
                        navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
                    }
                    is PrivacyZoneEffect.ZoneDeleted -> {
                        val updated = currentCoordinator.onZoneDeleted(effect.zoneId.value)
                        editingPrivacyZoneId = updated.editingPrivacyZoneId
                        isPrivacySaveInFlight = updated.isSaveInFlight
                    }
                }
            }
        }
        launch {
            appGraph.bikeGarageViewModel.effects.collect { effect ->
                if (effect is BikeGarageEffect.PaywallRequired) {
                    navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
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
                        val currentRide = appGraph.postRideSummaryViewModel.uiState.value.ride
                        val rideTitle = currentRide?.title?.takeIf { it.isNotBlank() } ?: "Заезд TraVerse"
                        val kmText = TraVerseUiProjector.formatDecimal((currentRide?.distanceMeters ?: 0.0) / 1000.0, 1)
                        try {
                            val artifact = withContext(Dispatchers.IO) {
                                AndroidShareExportGateway.prepareArtifact(
                                    cacheDir = context.cacheDir,
                                    rideTitle = rideTitle,
                                    distanceKmText = kmText,
                                    snapshot = effect.snapshot,
                                )
                            }
                            AndroidShareExportGateway.launchSharesheet(context, artifact, rideTitle)
                            shareStatusTone = TvToastTone.Success
                            shareStatusMessage =
                                "Защищённый GPX готов (Privacy Zone обрезана на ${artifact.trimmedMeters} м)"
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
    }

    BackHandler(enabled = navState.canGoBack) {
        navState = navState.popBack()
    }

    val activeThemeMode = navState.resolveThemeMode(initialThemeOverride)
    LaunchedEffect(activeThemeMode, onActiveThemeChanged) {
        onActiveThemeChanged?.invoke(activeThemeMode)
    }
    val navigateTo: (TraVerseDestination) -> Unit = { target ->
        navState = navState.navigateTo(target)
    }

    val privacyRootState by appGraph.privacyZoneViewModel.uiState.collectAsStateWithLifecycle()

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
        privacyLatInput = ""
        privacyLonInput = ""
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
        requestRideLocationPermissions(title, false)
    }

    TvThemeProvider(mode = activeThemeMode) {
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
        when (navState.current) {
            TraVerseDestination.OnboardingWelcomeZeroLogin -> {
                OnboardingWelcomeZeroLoginScreen(
                    onOpenAtlas = { navigateTo(TraVerseDestination.OnboardingRegionPackDownloading) },
                )
            }

            TraVerseDestination.OnboardingRegionPackDownloading -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val downloadState by appGraph.regionPackInstallCoordinator.uiState.collectAsStateWithLifecycle()
                val catalog by appGraph.regionPackInstallCoordinator.catalog.collectAsStateWithLifecycle()
                val activePackId = appGraph.localPreferences.activeRegionPackId
                val catalogEntry = remember(catalog, activePackId) {
                    catalog?.packs?.firstOrNull { it.packId == activePackId }
                }
                LaunchedEffect(activePackId, usePreviewFixtures, hasDeferredRegionPackToWifi) {
                    if (!usePreviewFixtures && !hasDeferredRegionPackToWifi) {
                        appGraph.regionPackInstallCoordinator.startOrResume(activePackId)
                    }
                }
                val atlas = remember(atlasState, usePreviewFixtures) {
                    TraVerseUiProjector.projectAtlas(atlasState, usePreviewFixtures)
                }
                OnboardingRegionPackDownloadingScreen(
                    atlas = atlas,
                    downloadState = downloadState,
                    catalogPackName = catalogEntry?.displayName,
                    catalogTotalBytes = catalogEntry?.totalBytes,
                    onContinueToImport = { navigateTo(TraVerseDestination.OnboardingImportHealthOneTap) },
                    onDeferToWifi = {
                        hasDeferredRegionPackToWifi = true
                        appGraph.regionPackInstallCoordinator.deferToWifi()
                        navigateTo(TraVerseDestination.OnboardingImportHealthOneTap)
                    },
                    onRetryOfflinePack = {
                        hasDeferredRegionPackToWifi = false
                        appGraph.regionPackInstallCoordinator.startOrResume(activePackId)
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
                    onStart14DayTrial = {
                        appGraph.paywallViewModel.onIntent(PaywallIntent.SelectSku(ProductSku.PRO_ANNUAL))
                        appGraph.paywallViewModel.onIntent(PaywallIntent.PurchaseSelectedSku)
                    },
                    onContinueFree = {
                        appGraph.paywallViewModel.onIntent(PaywallIntent.ContinueFree)
                        navState = navState.resetTo(TraVerseDestination.MapHomeDefault)
                    },
                    onOpenGarage = { navigateTo(TraVerseDestination.GarageBikeDetailDefault) },
                    onRestorePurchases = { appGraph.paywallViewModel.onIntent(PaywallIntent.RestorePurchases) },
                )
            }

            TraVerseDestination.MapHomeDefault -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val atlas = remember(atlasState, usePreviewFixtures) {
                    TraVerseUiProjector.projectAtlas(atlasState, usePreviewFixtures)
                }
                MapHomeDefaultScreen(
                    atlas = atlas,
                    onOpenDarkTheme = { navigateTo(TraVerseDestination.MapHomeDark) },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onStartQuest = { startQuestAndEnterHud("Ботанический квартал") },
                    onOpenGarage = { navigateTo(TraVerseDestination.GarageBikeDetailDefault) },
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onOpenPrivacy = choosePrivacyZone,
                    onOpenPaywall = { navigateTo(TraVerseDestination.PaywallProOffer) },
                )
            }

            TraVerseDestination.MapHomeDark -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val atlas = remember(atlasState, usePreviewFixtures) {
                    TraVerseUiProjector.projectAtlas(atlasState, usePreviewFixtures)
                }
                MapHomeDarkScreen(
                    atlas = atlas,
                    onOpenLightTheme = { navigateTo(TraVerseDestination.MapHomeDefault) },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                    onStartEveningQuest = { startQuestAndEnterHud("Набережная и старый шлюз") },
                    onOpenOffline = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetOfflineStatus(true))
                        navigateTo(TraVerseDestination.MapHomeOffline)
                    },
                    onOpenColdStartFog = { navigateTo(TraVerseDestination.MapHomeColdStartFog) },
                    onOpenGarage = { navigateTo(TraVerseDestination.GarageBikeDetailDefault) },
                )
            }

            TraVerseDestination.MapHomeOffline -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val atlas = remember(atlasState, usePreviewFixtures) {
                    TraVerseUiProjector.projectAtlas(atlasState, usePreviewFixtures)
                }
                MapHomeOfflineScreen(
                    atlas = atlas,
                    onBackToOnlineMap = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetOfflineStatus(false))
                        navigateTo(TraVerseDestination.MapHomeDefault)
                    },
                    onStartOfflineRide = { startQuestAndEnterHud("Офлайн-квест") },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                )
            }

            TraVerseDestination.MapHomeColdStartFog -> {
                MapHomeColdStartFogScreen(
                    onStartFirstQuestRide = { startQuestAndEnterHud("Первый квест · 15 мин") },
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onBuildFirstQuest = {
                        appGraph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.CalculateRoute(
                                moscowQuestWaypoints,
                            ),
                        )
                        navigateTo(TraVerseDestination.MapHomeDefault)
                    },
                    onOpenDefaultMap = { navigateTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.MapReliefModeToggle -> {
                MapReliefModeToggleScreen(
                    onSwitchToAtlas = { navigateTo(TraVerseDestination.MapHomeDefault) },
                    onStartReliefRide = { startQuestAndEnterHud("Рельефный квест") },
                    onRecenter = {
                        mapHost?.requestRecenter()
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    },
                )
            }

            TraVerseDestination.RideHudActiveSunlight -> {
                val hudState = activeHudState
                val projectedHud = remember(hudState, usePreviewFixtures, locationPermissionDenied, hasLocationPermission) {
                    val base = TraVerseUiProjector.projectRideHud(hudState, usePreviewFixtures)
                    if (locationPermissionDenied && !hasLocationPermission) {
                        base.copy(statusChipLabel = "НЕТ ДОСТУПА К GPS · РАЗРЕШИТЕ ГЕОЛОКАЦИЮ")
                    } else {
                        base
                    }
                }
                RideHudActiveSunlightScreen(
                    hud = projectedHud,
                    onTogglePauseResume = {
                        val fallbackTitle = hudState.rideTitle.orEmpty().ifBlank { "Заезд" }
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
                )
            }

            TraVerseDestination.RideHudGpsLostTunnel -> {
                val hudState = activeHudState
                val fixCountOnTunnelEntry = remember { hudState.confirmedFixCount }
                LaunchedEffect(hudState.phase, hudState.confirmedFixCount) {
                    if (hudState.phase == RideRecordingPhase.RECORDING &&
                        hudState.confirmedFixCount > fixCountOnTunnelEntry
                    ) {
                        navigateTo(TraVerseDestination.RideHudActiveSunlight)
                    }
                }
                val hud = remember(hudState, usePreviewFixtures) {
                    TraVerseUiProjector.projectRideHud(hudState, usePreviewFixtures)
                }
                RideHudGpsLostTunnelScreen(
                    hud = hud,
                    onFinishRide = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                    },
                    onReturnToActiveHud = {
                        if (hudState.phase == RideRecordingPhase.PAUSED) {
                            appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide)
                        }
                        navigateTo(TraVerseDestination.RideHudActiveSunlight)
                    },
                )
            }

            TraVerseDestination.PostRideAntiCheatQuarantine -> {
                val summaryState by appGraph.postRideSummaryViewModel.uiState.collectAsStateWithLifecycle()
                val summary = remember(summaryState, fallbackDescentOverridden, usePreviewFixtures) {
                    TraVerseUiProjector.projectPostRide(summaryState, fallbackDescentOverridden, usePreviewFixtures)
                }
                PostRideAntiCheatQuarantineScreen(
                    summary = summary,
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
                    onBackToAtlas = { navState = navState.resetTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.PostRideShareCardPrivacyZone -> {
                val summaryState by appGraph.postRideSummaryViewModel.uiState.collectAsStateWithLifecycle()
                val summary = remember(summaryState, fallbackDescentOverridden, usePreviewFixtures) {
                    TraVerseUiProjector.projectPostRide(summaryState, fallbackDescentOverridden, usePreviewFixtures)
                }
                PostRideShareCardPrivacyZoneScreen(
                    summary = summary,
                    shareStatusMessage = shareStatusMessage,
                    shareStatusTone = shareStatusTone,
                    onSharePostcard = {
                        if (summaryState.exportPreview != null) {
                            appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.ConfirmExport)
                        }
                    },
                    onBackToAtlas = { navState = navState.resetTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.ImportLocalBulkZip -> {
                val importState by appGraph.bulkImportViewModel.uiState.collectAsStateWithLifecycle()
                val bulkImport = remember(importState, usePreviewFixtures, importReadErrorMessage) {
                    val base = TraVerseUiProjector.projectBulkImport(importState, usePreviewFixtures)
                    if (!importReadErrorMessage.isNullOrBlank()) {
                        base.copy(errorMessage = importReadErrorMessage)
                    } else {
                        base
                    }
                }
                ImportLocalBulkZipScreen(
                    bulkImport = bulkImport,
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
                val selectedCenter = remember(privacyLatInput, privacyLonInput) {
                    TraVerseUiProjector.parseUserCoordinates(privacyLatInput, privacyLonInput)
                }
                val privacy = remember(
                    privacyState,
                    privacyRadiusSliderOverride,
                    selectedCenter,
                    editingPrivacyZoneId,
                    isPrivacySaveInFlight,
                ) {
                    val projected = TraVerseUiProjector.projectPrivacyZone(
                        state = privacyState,
                        sliderFractionOverride = privacyRadiusSliderOverride,
                        selectedCenter = selectedCenter,
                        editingPrivacyZoneId = editingPrivacyZoneId,
                    )
                    if (isPrivacySaveInFlight) projected.copy(canSave = false, isSaving = true) else projected
                }
                SettingsPrivacyZoneEditScreen(
                    privacy = privacy,
                    latInput = privacyLatInput,
                    lonInput = privacyLonInput,
                    onLatInputChange = { privacyLatInput = it },
                    onLonInputChange = { privacyLonInput = it },
                    onRadiusFractionChange = { privacyRadiusSliderOverride = it },
                    onSavePrivacyZone = {
                        val intent = privacy.saveIntent ?: return@SettingsPrivacyZoneEditScreen
                        val (updated, allowed) = PrivacyZoneEditorCoordinator(
                            editingPrivacyZoneId = editingPrivacyZoneId,
                            choosingPrivacyZone = choosingPrivacyZone,
                            pendingChoosePrivacyZone = pendingChoosePrivacyZone,
                            isSaveInFlight = isPrivacySaveInFlight,
                        ).tryBeginSave(privacy.canSave)
                        if (allowed) {
                            isPrivacySaveInFlight = updated.isSaveInFlight
                            appGraph.privacyZoneViewModel.onIntent(intent)
                        }
                    },
                    onOpenManualBackup = { navigateTo(TraVerseDestination.SettingsBackupManualZip) },
                    onBackToAtlas = { navigateTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.GarageBikeDetailDefault -> {
                val garageState by appGraph.bikeGarageViewModel.uiState.collectAsStateWithLifecycle()
                val garage = remember(garageState, chainWearSliderOverride, usePreviewFixtures) {
                    TraVerseUiProjector.projectGarage(garageState, chainWearSliderOverride, usePreviewFixtures)
                }
                GarageBikeDetailDefaultScreen(
                    garage = garage,
                    onChainSliderChange = { chainWearSliderOverride = it },
                    onRecalculateMileage = {
                        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.RecalculateMileage)
                    },
                    onOpenManualBackup = { navigateTo(TraVerseDestination.SettingsBackupManualZip) },
                    onBackToAtlas = { navigateTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.SettingsBackupManualZip -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val garageState by appGraph.bikeGarageViewModel.uiState.collectAsStateWithLifecycle()
                val privacyState by appGraph.privacyZoneViewModel.uiState.collectAsStateWithLifecycle()
                val hexCount = atlasState.territory.unlockedHexes.size
                val bikeCount = garageState.bikes.size
                val zoneCount = privacyState.zones.size
                SettingsBackupManualZipScreen(
                    unlockedHexCountText = "${TraVerseUiProjector.formatIntSpaced(hexCount)} ГЕКСОВ",
                    bikeAndZoneSummary = "$bikeCount BIKE · $zoneCount ЗОН",
                    backupStatusMessage = backupStatusMessage,
                    backupStatusTone = backupStatusTone,
                    isBackupBusy = isBackupBusy,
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
                        navState = navState.resetTo(TraVerseDestination.MapHomeDefault)
                    },
                    onOpenFreeComparison = { navigateTo(TraVerseDestination.PaywallProFreeComparison) },
                )
            }

            TraVerseDestination.PaywallProFreeComparison -> {
                PaywallProFreeComparisonScreen(
                    onBackToOffer = { navigateTo(TraVerseDestination.PaywallProOffer) },
                    onStayFreeBackToAtlas = { navState = navState.resetTo(TraVerseDestination.MapHomeDefault) },
                )
            }
        }
    }
}
