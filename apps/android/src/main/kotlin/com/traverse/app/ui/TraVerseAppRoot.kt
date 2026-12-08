package com.traverse.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.adapters.healthkit.HealthKitImportOutcome
import com.traverse.app.di.TraVerseAppGraph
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
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.app.ui.navigation.TraVerseNavigationState
import com.traverse.designsystem.TvThemeProvider
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.garage.BikeGarageEffect
import com.traverse.presentation.garage.BikeGarageIntent
import com.traverse.presentation.imports.BulkImportIntent
import com.traverse.presentation.paywall.PaywallEffect
import com.traverse.presentation.paywall.PaywallIntent
import com.traverse.presentation.privacy.PrivacyZoneEffect
import com.traverse.presentation.privacy.PrivacyZoneIntent
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.presentation.summary.PostRideSummaryIntent
import kotlinx.coroutines.launch

@Composable
fun TraVerseAppRoot(
    appGraph: TraVerseAppGraph,
    initialDestination: TraVerseDestination = TraVerseDestination.OnboardingWelcomeZeroLogin,
    initialThemeOverride: TvThemeMode? = null,
    onActiveThemeChanged: ((TvThemeMode) -> Unit)? = null,
) {
    var navState by remember(initialDestination) {
        mutableStateOf(TraVerseNavigationState(backStack = listOf(initialDestination)))
    }
    var healthImportMessage by remember { mutableStateOf<String?>(null) }
    var fallbackDescentOverridden by remember { mutableStateOf(false) }
    var privacyRadiusSliderOverride by remember { mutableStateOf<Float?>(null) }
    var chainWearSliderOverride by remember { mutableStateOf<Float?>(null) }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(appGraph) {
        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load)
        appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
        appGraph.privacyZoneViewModel.onIntent(PrivacyZoneIntent.Load)
        appGraph.paywallViewModel.onIntent(PaywallIntent.Load(isRideActive = false))

        launch {
            appGraph.activeRideHudViewModel.effects.collect { effect ->
                if (effect is ActiveRideHudEffect.RideFinalized) {
                    appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.LoadRide(effect.ride.id))
                    appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory)
                    appGraph.bikeGarageViewModel.onIntent(BikeGarageIntent.Load)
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
                if (effect is PrivacyZoneEffect.PaywallRequired) {
                    navState = navState.navigateTo(TraVerseDestination.PaywallProOffer)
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

    val startQuestAndEnterHud: (String) -> Unit = { title ->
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

    TvThemeProvider(mode = activeThemeMode) {
        when (navState.current) {
            TraVerseDestination.OnboardingWelcomeZeroLogin -> {
                OnboardingWelcomeZeroLoginScreen(
                    onOpenAtlas = { navigateTo(TraVerseDestination.OnboardingRegionPackDownloading) },
                )
            }

            TraVerseDestination.OnboardingRegionPackDownloading -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val atlas = remember(atlasState) { TraVerseUiProjector.projectAtlas(atlasState) }
                OnboardingRegionPackDownloadingScreen(
                    atlas = atlas,
                    onContinueToImport = { navigateTo(TraVerseDestination.OnboardingImportHealthOneTap) },
                    onDeferToWifi = { navigateTo(TraVerseDestination.OnboardingImportHealthOneTap) },
                    onRetryOfflinePack = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load) },
                )
            }

            TraVerseDestination.OnboardingImportHealthOneTap -> {
                OnboardingImportHealthOneTapScreen(
                    healthImportStatus = healthImportMessage,
                    onConnectHealth = {
                        uiScope.launch {
                            val outcome = appGraph.healthKitAdapter.importCyclingWorkouts(appGraph.riderId)
                            healthImportMessage = when (outcome) {
                                is HealthKitImportOutcome.Completed ->
                                    "Импортировано ${outcome.importedCount} поездок в изолированный hk.sqlite"
                                HealthKitImportOutcome.DeferredDeviceLocked ->
                                    "Хранилище Health временно заблокировано — разблокируйте устройство и повторите"
                                HealthKitImportOutcome.AuthorizationUnavailable ->
                                    "Health-источник недоступен на этом устройстве — используйте импорт .fit/.gpx/.zip"
                                is HealthKitImportOutcome.Failed ->
                                    "Не удалось прочитать Health (${outcome.errorCode})"
                            }
                        }
                    },
                    onStartFirstQuestCold = { navigateTo(TraVerseDestination.MapHomeColdStartFog) },
                    onOpenBulkZipImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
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
                val atlas = remember(atlasState) { TraVerseUiProjector.projectAtlas(atlasState) }
                MapHomeDefaultScreen(
                    atlas = atlas,
                    onOpenDarkTheme = { navigateTo(TraVerseDestination.MapHomeDark) },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory) },
                    onStartQuest = { startQuestAndEnterHud("Ботанический квартал") },
                    onOpenGarage = { navigateTo(TraVerseDestination.GarageBikeDetailDefault) },
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onOpenPrivacy = { navigateTo(TraVerseDestination.SettingsPrivacyZoneEdit) },
                    onOpenPaywall = { navigateTo(TraVerseDestination.PaywallProOffer) },
                )
            }

            TraVerseDestination.MapHomeDark -> {
                val atlasState by appGraph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
                val atlas = remember(atlasState) { TraVerseUiProjector.projectAtlas(atlasState) }
                MapHomeDarkScreen(
                    atlas = atlas,
                    onOpenLightTheme = { navigateTo(TraVerseDestination.MapHomeDefault) },
                    onOpenReliefMode = { navigateTo(TraVerseDestination.MapReliefModeToggle) },
                    onRecenter = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory) },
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
                val atlas = remember(atlasState) { TraVerseUiProjector.projectAtlas(atlasState) }
                MapHomeOfflineScreen(
                    atlas = atlas,
                    onBackToOnlineMap = {
                        appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.SetOfflineStatus(false))
                        navigateTo(TraVerseDestination.MapHomeDefault)
                    },
                    onStartOfflineRide = { startQuestAndEnterHud("Офлайн-квест") },
                    onRecenter = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory) },
                )
            }

            TraVerseDestination.MapHomeColdStartFog -> {
                MapHomeColdStartFogScreen(
                    onStartFirstQuestRide = { startQuestAndEnterHud("Первый квест · 15 мин") },
                    onOpenImport = { navigateTo(TraVerseDestination.ImportLocalBulkZip) },
                    onBuildFirstQuest = {
                        appGraph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.CalculateRoute(
                                listOf(
                                    GeoCoordinate(52.3676, 4.9041),
                                    GeoCoordinate(52.3745, 4.9182),
                                ),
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
                    onRecenter = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory) },
                )
            }

            TraVerseDestination.RideHudActiveSunlight -> {
                val hudState by appGraph.activeRideHudViewModel.uiState.collectAsStateWithLifecycle()
                val hud = remember(hudState) { TraVerseUiProjector.projectRideHud(hudState) }
                RideHudActiveSunlightScreen(
                    hud = hud,
                    onTogglePauseResume = {
                        val intent = if (hudState.phase == RideRecordingPhase.PAUSED) {
                            ActiveRideHudIntent.ResumeRide
                        } else {
                            ActiveRideHudIntent.PauseRide
                        }
                        appGraph.activeRideHudViewModel.onIntent(intent)
                    },
                    onOpenGpsLostTunnel = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.MarkSystemInterruption)
                        navigateTo(TraVerseDestination.RideHudGpsLostTunnel)
                    },
                    onFinishRide = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                        navigateTo(TraVerseDestination.PostRideAntiCheatQuarantine)
                    },
                )
            }

            TraVerseDestination.RideHudGpsLostTunnel -> {
                val hudState by appGraph.activeRideHudViewModel.uiState.collectAsStateWithLifecycle()
                val hud = remember(hudState) { TraVerseUiProjector.projectRideHud(hudState) }
                RideHudGpsLostTunnelScreen(
                    hud = hud,
                    onFinishRide = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.FinishRide)
                        navigateTo(TraVerseDestination.PostRideAntiCheatQuarantine)
                    },
                    onReturnToActiveHud = {
                        appGraph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide)
                        navigateTo(TraVerseDestination.RideHudActiveSunlight)
                    },
                )
            }

            TraVerseDestination.PostRideAntiCheatQuarantine -> {
                val summaryState by appGraph.postRideSummaryViewModel.uiState.collectAsStateWithLifecycle()
                val summary = remember(summaryState, fallbackDescentOverridden) {
                    TraVerseUiProjector.projectPostRide(summaryState, fallbackDescentOverridden)
                }
                PostRideAntiCheatQuarantineScreen(
                    summary = summary,
                    onKeepTrim = { fallbackDescentOverridden = false },
                    onOverrideDescent = {
                        if (summaryState.canOverrideDescent) {
                            appGraph.postRideSummaryViewModel.onIntent(PostRideSummaryIntent.OverrideQuarantinedDescent)
                        } else {
                            fallbackDescentOverridden = true
                        }
                    },
                    onSaveAndOpenShareCard = {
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
                val summary = remember(summaryState, fallbackDescentOverridden) {
                    TraVerseUiProjector.projectPostRide(summaryState, fallbackDescentOverridden)
                }
                PostRideShareCardPrivacyZoneScreen(
                    summary = summary,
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
                val bulkImport = remember(importState) { TraVerseUiProjector.projectBulkImport(importState) }
                ImportLocalBulkZipScreen(
                    bulkImport = bulkImport,
                    onOpenPrivacyZone = { navigateTo(TraVerseDestination.SettingsPrivacyZoneEdit) },
                    onPickSingleFile = {
                        appGraph.bulkImportViewModel.onIntent(BulkImportIntent.DismissError)
                    },
                )
            }

            TraVerseDestination.SettingsPrivacyZoneEdit -> {
                val privacyState by appGraph.privacyZoneViewModel.uiState.collectAsStateWithLifecycle()
                val privacy = remember(privacyState, privacyRadiusSliderOverride) {
                    TraVerseUiProjector.projectPrivacyZone(privacyState, privacyRadiusSliderOverride)
                }
                SettingsPrivacyZoneEditScreen(
                    privacy = privacy,
                    onRadiusFractionChange = { privacyRadiusSliderOverride = it },
                    onSavePrivacyZone = {
                        val existing = privacyState.zones.firstOrNull()
                        val targetRadius = privacy.radiusMeters
                        if (existing != null) {
                            appGraph.privacyZoneViewModel.onIntent(
                                PrivacyZoneIntent.UpdateZone(
                                    zoneId = existing.id,
                                    name = existing.name,
                                    radiusMeters = targetRadius,
                                    active = true,
                                ),
                            )
                        } else {
                            appGraph.privacyZoneViewModel.onIntent(
                                PrivacyZoneIntent.CreateZone(
                                    name = "Дом",
                                    kind = PrivacyZoneKind.HOME,
                                    centerLatDeg = 52.3676,
                                    centerLonDeg = 4.9041,
                                    radiusMeters = targetRadius,
                                ),
                            )
                        }
                        navigateTo(TraVerseDestination.GarageBikeDetailDefault)
                    },
                    onOpenManualBackup = { navigateTo(TraVerseDestination.SettingsBackupManualZip) },
                    onBackToAtlas = { navigateTo(TraVerseDestination.MapHomeDefault) },
                )
            }

            TraVerseDestination.GarageBikeDetailDefault -> {
                val garageState by appGraph.bikeGarageViewModel.uiState.collectAsStateWithLifecycle()
                val garage = remember(garageState, chainWearSliderOverride) {
                    TraVerseUiProjector.projectGarage(garageState, chainWearSliderOverride)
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
                val hexCount = atlasState.territory.unlockedHexes.size.takeIf { it > 0 } ?: 1822
                val bikeCount = garageState.bikes.size.coerceAtLeast(1)
                val zoneCount = privacyState.zones.size.coerceAtLeast(1)
                SettingsBackupManualZipScreen(
                    unlockedHexCountText = "${TraVerseUiProjector.formatIntSpaced(hexCount)} ГЕКСА",
                    bikeAndZoneSummary = "$bikeCount BIKE · $zoneCount ЗОНА",
                    onExportAtlasZip = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.RefreshTerritory) },
                    onRestoreAtlasZip = { appGraph.atlasMapViewModel.onIntent(AtlasMapIntent.Load) },
                )
            }

            TraVerseDestination.PaywallProOffer -> {
                val paywallState by appGraph.paywallViewModel.uiState.collectAsStateWithLifecycle()
                val paywall = remember(paywallState) { TraVerseUiProjector.projectPaywall(paywallState) }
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
