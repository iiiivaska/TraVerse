package com.traverse.app.ui.flows

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.painterResource
import com.traverse.app.R
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.traverse.app.ui.components.LocalMapHost
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.traverse.app.di.AppThemeSelection
import com.traverse.app.ui.components.AtlasBackdropStyle
import com.traverse.app.ui.components.AtlasMapBackdrop
import com.traverse.app.ui.components.MapLayerVisibility
import com.traverse.app.ui.components.TraVerseCompactChipButton
import com.traverse.app.ui.components.TraVerseElevationChart
import com.traverse.app.ui.components.TraVerseSecondaryTopBar
import com.traverse.app.ui.components.TraVerseThemePickerRow
import com.traverse.app.ui.components.hairlineBorder
import com.traverse.app.ui.components.strongBorder
import com.traverse.app.ui.model.AtlasDisplayProjection
import com.traverse.app.ui.model.ElevationScrubReadout
import com.traverse.app.ui.model.ExactRouteBuilderProjection
import com.traverse.app.ui.model.GarageBikePillItem
import com.traverse.app.ui.model.InlineRegionDownloadOfferUiModel
import com.traverse.app.ui.model.ManualRouteBuilderProjection
import com.traverse.app.ui.model.MapSignalHudProjection
import com.traverse.app.ui.model.QuestDisplayProjection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.designsystem.components.TvDownloadRowCard
import com.traverse.designsystem.components.TvDownloadRowState
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.components.TvIcon
import com.traverse.designsystem.components.TvIconView
import com.traverse.designsystem.components.TvMapDetentSheet
import com.traverse.designsystem.components.TvMotion
import com.traverse.designsystem.components.TvPrimaryButton
import com.traverse.designsystem.components.TvPrimaryButtonState
import com.traverse.designsystem.components.TvSecondaryButton
import com.traverse.designsystem.components.TvSecondaryButtonState
import com.traverse.designsystem.components.TvSheetDetent
import com.traverse.designsystem.components.TvStatusBanner
import com.traverse.designsystem.components.TvStatusBannerTone
import com.traverse.designsystem.components.TvToast
import com.traverse.designsystem.components.TvToastTone
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.search.GazetteerKind
import com.traverse.domain.search.GazetteerSearchResult
import com.traverse.presentation.atlas.SavedRouteSummary
import com.traverse.presentation.packs.RegionPackGroupSection
import com.traverse.presentation.packs.RegionPackItemUiModel
import com.traverse.presentation.packs.RegionPackManagerUiState
import java.util.Locale
import kotlin.math.roundToInt

internal fun roadPreferenceShortLabelRu(pref: RoadPreference): String = when (pref) {
    RoadPreference.BIKE_PATHS_QUIET -> "Велодорожки"
    RoadPreference.ROADS_FAST -> "Дороги"
    RoadPreference.MIXED_TRAILS -> "Смешанный"
}

internal fun routeOptimizationShortLabelRu(opt: RouteOptimization): String = when (opt) {
    RouteOptimization.FASTEST -> "Быстрее"
    RouteOptimization.FLATTEST -> "Плоский"
    RouteOptimization.MORE_FOG -> "В туман"
}

internal fun loopPresetShortLabelRu(preset: LoopDistancePreset): String = "${preset.targetKm} км"

internal const val ROUTE_BUILDER_CLOSE_LOOP_CHIP_LABEL_RU: String = "Замкнуть"

internal fun shouldShowCloseLoopChip(waypointCount: Int): Boolean = waypointCount >= 2

private enum class AtlasExpandedSheetTab(val labelRu: String) {
    FOG_QUESTS("Квесты в туман"),
    SAVED_ROUTES("Мои маршруты"),
}

@Composable
fun MapHomeDefaultScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onOpenDarkTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    manualRoute: ManualRouteBuilderProjection = ManualRouteBuilderProjection(),
    onToggleManualRouteBuilder: () -> Unit = {},
    onRemoveManualRouteHex: (HexId) -> Unit = {},
    onToggleManualRouteLoop: () -> Unit = {},
    onClearManualRoute: () -> Unit = {},
    onStartManualRouteRide: () -> Unit = onStartQuest,
    onExportManualRouteGpx: () -> Unit = {},
    modifier: Modifier = Modifier,
    exactRoute: ExactRouteBuilderProjection = ExactRouteBuilderProjection(),
    signalHud: MapSignalHudProjection = MapSignalHudProjection(),
    layerVisibility: MapLayerVisibility = MapLayerVisibility(),
    selectedTheme: AppThemeSelection = AppThemeSelection.AUTO,
    scrubReadout: ElevationScrubReadout? = null,
    onOpenProgress: () -> Unit = {},
    onDegradedStatusClick: () -> Unit = {},
    onSelectTheme: (AppThemeSelection) -> Unit = {},
    onUpdateLayerVisibility: ((MapLayerVisibility) -> MapLayerVisibility) -> Unit = {},
    onCycleTrackingMode: () -> Unit = onRecenter,
    onResetCompassToNorth: () -> Unit = {},
    onEnterExactRouteBuilder: () -> Unit = onToggleManualRouteBuilder,
    onExitExactRouteBuilder: () -> Unit = onToggleManualRouteBuilder,
    onRemoveExactWaypoint: (UuidV7) -> Unit = {},
    onUndoExactWaypoint: () -> Unit = {},
    onToggleExactRouteLoop: () -> Unit = onToggleManualRouteLoop,
    onClearExactRoute: () -> Unit = onClearManualRoute,
    onSetRoutingPreferences: (RoutingPreferences) -> Unit = {},
    onSelectSmartLoopPreset: (LoopDistancePreset) -> Unit = {},
    onSelectSmartLoopStrategy: (FogLoopStrategy) -> Unit = {},
    onShuffleSmartLoopSector: () -> Unit = onGenerateNewQuest,
    onStartExactRouteRide: () -> Unit = onStartManualRouteRide,
    onExportExactRouteGpx: () -> Unit = onExportManualRouteGpx,
    onScrubElevationFraction: (Float?) -> Unit = {},
    onMapBottomPaddingChange: (Dp) -> Unit = {},
    isSearchOpen: Boolean = false,
    searchQuery: String = "",
    searchResults: List<GazetteerSearchResult> = emptyList(),
    isGazetteerIndexing: Boolean = false,
    savedRoutes: List<SavedRouteSummary> = emptyList(),
    availableBikes: List<GarageBikePillItem> = emptyList(),
    activeBikeId: UuidV7? = null,
    activeBikeLabel: String = "Город",
    onOpenSearch: () -> Unit = onOpenProgress,
    onCloseSearch: () -> Unit = {},
    onUpdateSearchQuery: (String) -> Unit = {},
    onSelectSearchResultFlyTo: (GazetteerSearchResult) -> Unit = {},
    onSelectSearchResultAddWaypoint: (GazetteerSearchResult) -> Unit = {},
    onSaveCurrentPlannedRoute: () -> Unit = {},
    onLoadSavedRoute: (String) -> Unit = {},
    onToggleSavedRouteFavorite: (String) -> Unit = {},
    onDeleteSavedRoute: (String) -> Unit = {},
    onImportGpxRoute: () -> Unit = {},
    onSelectActiveBike: (UuidV7) -> Unit = {},
    initialSheetDetent: TvSheetDetent = TvSheetDetent.Peek,
    initialSavedRoutesTab: Boolean = false,
    initialLayersSheetOpen: Boolean = false,
    onLayersSheetOpenChange: (Boolean) -> Unit = {},
    is3dPitchActive: Boolean = false,
    onToggle2d3dPitch: () -> Unit = onCycleTrackingMode,
    onDownloadInlineOffer: (String) -> Unit = {},
    onCancelInlineOfferDownload: (String) -> Unit = {},
    onDismissInlineOffer: (String) -> Unit = {},
    offlinePlanner: (@Composable (onManual: () -> Unit) -> Unit)? = null,
    onQuickStart: (() -> Unit)? = null,
) {
    AtlasMapOperateScreen(
        offlinePlanner = offlinePlanner,
        onQuickStart = onQuickStart,
        atlas = atlas,
        quest = quest,
        exactRoute = exactRoute,
        signalHud = signalHud,
        layerVisibility = layerVisibility,
        selectedTheme = selectedTheme,
        scrubReadout = scrubReadout,
        onOpenProgress = onOpenProgress,
        onDegradedStatusClick = onDegradedStatusClick,
        onSelectTheme = onSelectTheme,
        onUpdateLayerVisibility = onUpdateLayerVisibility,
        onCycleTrackingMode = onCycleTrackingMode,
        onToggle2d3dPitch = onToggle2d3dPitch,
        is3dPitchActive = is3dPitchActive,
        onResetCompassToNorth = onResetCompassToNorth,
        onStartFreeRide = onStartQuest,
        onEnterExactRouteBuilder = onEnterExactRouteBuilder,
        onExitExactRouteBuilder = onExitExactRouteBuilder,
        onRemoveExactWaypoint = onRemoveExactWaypoint,
        onUndoExactWaypoint = onUndoExactWaypoint,
        onToggleExactRouteLoop = onToggleExactRouteLoop,
        onClearExactRoute = onClearExactRoute,
        onSetRoutingPreferences = onSetRoutingPreferences,
        onSelectSmartLoopPreset = onSelectSmartLoopPreset,
        onSelectSmartLoopStrategy = onSelectSmartLoopStrategy,
        onShuffleSmartLoopSector = onShuffleSmartLoopSector,
        onStartExactRouteRide = onStartExactRouteRide,
        onExportExactRouteGpx = onExportExactRouteGpx,
        onScrubElevationFraction = onScrubElevationFraction,
        onMapBottomPaddingChange = onMapBottomPaddingChange,
        isSearchOpen = isSearchOpen,
        searchQuery = searchQuery,
        searchResults = searchResults,
        isGazetteerIndexing = isGazetteerIndexing,
        savedRoutes = savedRoutes,
        availableBikes = availableBikes,
        activeBikeId = activeBikeId,
        activeBikeLabel = activeBikeLabel,
        onOpenSearch = onOpenSearch,
        onCloseSearch = onCloseSearch,
        onUpdateSearchQuery = onUpdateSearchQuery,
        onSelectSearchResultFlyTo = onSelectSearchResultFlyTo,
        onSelectSearchResultAddWaypoint = onSelectSearchResultAddWaypoint,
        onSaveCurrentPlannedRoute = onSaveCurrentPlannedRoute,
        onLoadSavedRoute = onLoadSavedRoute,
        onToggleSavedRouteFavorite = onToggleSavedRouteFavorite,
        onDeleteSavedRoute = onDeleteSavedRoute,
        onImportGpxRoute = onImportGpxRoute,
        onSelectActiveBike = onSelectActiveBike,
        initialSheetDetent = initialSheetDetent,
        initialSavedRoutesTab = initialSavedRoutesTab,
        initialLayersSheetOpen = initialLayersSheetOpen,
        onLayersSheetOpenChange = onLayersSheetOpenChange,
        onDownloadInlineOffer = onDownloadInlineOffer,
        onCancelInlineOfferDownload = onCancelInlineOfferDownload,
        onDismissInlineOffer = onDismissInlineOffer,
        modifier = modifier,
    )
}

@Composable
fun MapHomeDarkScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    onOpenLightTheme: () -> Unit,
    onOpenReliefMode: () -> Unit,
    onRecenter: () -> Unit,
    onStartEveningQuest: () -> Unit,
    onGenerateNewQuest: () -> Unit,
    manualRoute: ManualRouteBuilderProjection = ManualRouteBuilderProjection(),
    onToggleManualRouteBuilder: () -> Unit = {},
    onRemoveManualRouteHex: (HexId) -> Unit = {},
    onToggleManualRouteLoop: () -> Unit = {},
    onClearManualRoute: () -> Unit = {},
    onStartManualRouteRide: () -> Unit = onStartEveningQuest,
    onExportManualRouteGpx: () -> Unit = {},
    modifier: Modifier = Modifier,
    exactRoute: ExactRouteBuilderProjection = ExactRouteBuilderProjection(),
    signalHud: MapSignalHudProjection = MapSignalHudProjection(),
    layerVisibility: MapLayerVisibility = MapLayerVisibility(),
    selectedTheme: AppThemeSelection = AppThemeSelection.OBSIDIAN,
    scrubReadout: ElevationScrubReadout? = null,
    onOpenProgress: () -> Unit = {},
    onDegradedStatusClick: () -> Unit = {},
    onSelectTheme: (AppThemeSelection) -> Unit = {},
    onUpdateLayerVisibility: ((MapLayerVisibility) -> MapLayerVisibility) -> Unit = {},
    onCycleTrackingMode: () -> Unit = onRecenter,
    onResetCompassToNorth: () -> Unit = {},
    onEnterExactRouteBuilder: () -> Unit = onToggleManualRouteBuilder,
    onExitExactRouteBuilder: () -> Unit = onToggleManualRouteBuilder,
    onRemoveExactWaypoint: (UuidV7) -> Unit = {},
    onUndoExactWaypoint: () -> Unit = {},
    onToggleExactRouteLoop: () -> Unit = onToggleManualRouteLoop,
    onClearExactRoute: () -> Unit = onClearManualRoute,
    onSetRoutingPreferences: (RoutingPreferences) -> Unit = {},
    onSelectSmartLoopPreset: (LoopDistancePreset) -> Unit = {},
    onSelectSmartLoopStrategy: (FogLoopStrategy) -> Unit = {},
    onShuffleSmartLoopSector: () -> Unit = onGenerateNewQuest,
    onStartExactRouteRide: () -> Unit = onStartManualRouteRide,
    onExportExactRouteGpx: () -> Unit = onExportManualRouteGpx,
    onScrubElevationFraction: (Float?) -> Unit = {},
    onMapBottomPaddingChange: (Dp) -> Unit = {},
    isSearchOpen: Boolean = false,
    searchQuery: String = "",
    searchResults: List<GazetteerSearchResult> = emptyList(),
    isGazetteerIndexing: Boolean = false,
    savedRoutes: List<SavedRouteSummary> = emptyList(),
    availableBikes: List<GarageBikePillItem> = emptyList(),
    activeBikeId: UuidV7? = null,
    activeBikeLabel: String = "Город",
    onOpenSearch: () -> Unit = onOpenProgress,
    onCloseSearch: () -> Unit = {},
    onUpdateSearchQuery: (String) -> Unit = {},
    onSelectSearchResultFlyTo: (GazetteerSearchResult) -> Unit = {},
    onSelectSearchResultAddWaypoint: (GazetteerSearchResult) -> Unit = {},
    onSaveCurrentPlannedRoute: () -> Unit = {},
    onLoadSavedRoute: (String) -> Unit = {},
    onToggleSavedRouteFavorite: (String) -> Unit = {},
    onDeleteSavedRoute: (String) -> Unit = {},
    onImportGpxRoute: () -> Unit = {},
    onSelectActiveBike: (UuidV7) -> Unit = {},
    initialSheetDetent: TvSheetDetent = TvSheetDetent.Peek,
    initialSavedRoutesTab: Boolean = false,
    initialLayersSheetOpen: Boolean = false,
    onLayersSheetOpenChange: (Boolean) -> Unit = {},
    is3dPitchActive: Boolean = false,
    onToggle2d3dPitch: () -> Unit = onCycleTrackingMode,
    onDownloadInlineOffer: (String) -> Unit = {},
    onCancelInlineOfferDownload: (String) -> Unit = {},
    onDismissInlineOffer: (String) -> Unit = {},
    offlinePlanner: (@Composable (onManual: () -> Unit) -> Unit)? = null,
    onQuickStart: (() -> Unit)? = null,
) {
    AtlasMapOperateScreen(
        offlinePlanner = offlinePlanner,
        onQuickStart = onQuickStart,
        atlas = atlas,
        quest = quest,
        exactRoute = exactRoute,
        signalHud = signalHud,
        layerVisibility = layerVisibility,
        selectedTheme = selectedTheme,
        scrubReadout = scrubReadout,
        onOpenProgress = onOpenProgress,
        onDegradedStatusClick = onDegradedStatusClick,
        onSelectTheme = onSelectTheme,
        onUpdateLayerVisibility = onUpdateLayerVisibility,
        onCycleTrackingMode = onCycleTrackingMode,
        onToggle2d3dPitch = onToggle2d3dPitch,
        is3dPitchActive = is3dPitchActive,
        onResetCompassToNorth = onResetCompassToNorth,
        onStartFreeRide = onStartEveningQuest,
        onEnterExactRouteBuilder = onEnterExactRouteBuilder,
        onExitExactRouteBuilder = onExitExactRouteBuilder,
        onRemoveExactWaypoint = onRemoveExactWaypoint,
        onUndoExactWaypoint = onUndoExactWaypoint,
        onToggleExactRouteLoop = onToggleExactRouteLoop,
        onClearExactRoute = onClearExactRoute,
        onSetRoutingPreferences = onSetRoutingPreferences,
        onSelectSmartLoopPreset = onSelectSmartLoopPreset,
        onSelectSmartLoopStrategy = onSelectSmartLoopStrategy,
        onShuffleSmartLoopSector = onShuffleSmartLoopSector,
        onStartExactRouteRide = onStartExactRouteRide,
        onExportExactRouteGpx = onExportExactRouteGpx,
        onScrubElevationFraction = onScrubElevationFraction,
        onMapBottomPaddingChange = onMapBottomPaddingChange,
        isSearchOpen = isSearchOpen,
        searchQuery = searchQuery,
        searchResults = searchResults,
        isGazetteerIndexing = isGazetteerIndexing,
        savedRoutes = savedRoutes,
        availableBikes = availableBikes,
        activeBikeId = activeBikeId,
        activeBikeLabel = activeBikeLabel,
        onOpenSearch = onOpenSearch,
        onCloseSearch = onCloseSearch,
        onUpdateSearchQuery = onUpdateSearchQuery,
        onSelectSearchResultFlyTo = onSelectSearchResultFlyTo,
        onSelectSearchResultAddWaypoint = onSelectSearchResultAddWaypoint,
        onSaveCurrentPlannedRoute = onSaveCurrentPlannedRoute,
        onLoadSavedRoute = onLoadSavedRoute,
        onToggleSavedRouteFavorite = onToggleSavedRouteFavorite,
        onDeleteSavedRoute = onDeleteSavedRoute,
        onImportGpxRoute = onImportGpxRoute,
        onSelectActiveBike = onSelectActiveBike,
        initialSheetDetent = initialSheetDetent,
        initialSavedRoutesTab = initialSavedRoutesTab,
        initialLayersSheetOpen = initialLayersSheetOpen,
        onLayersSheetOpenChange = onLayersSheetOpenChange,
        onDownloadInlineOffer = onDownloadInlineOffer,
        onCancelInlineOfferDownload = onCancelInlineOfferDownload,
        onDismissInlineOffer = onDismissInlineOffer,
        modifier = modifier,
    )
}

@Composable
private fun AtlasMapOperateScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    exactRoute: ExactRouteBuilderProjection,
    signalHud: MapSignalHudProjection,
    layerVisibility: MapLayerVisibility,
    selectedTheme: AppThemeSelection,
    scrubReadout: ElevationScrubReadout?,
    onOpenProgress: () -> Unit,
    onDegradedStatusClick: () -> Unit,
    onSelectTheme: (AppThemeSelection) -> Unit,
    onUpdateLayerVisibility: ((MapLayerVisibility) -> MapLayerVisibility) -> Unit,
    onCycleTrackingMode: () -> Unit,
    onToggle2d3dPitch: () -> Unit = onCycleTrackingMode,
    is3dPitchActive: Boolean = false,
    onResetCompassToNorth: () -> Unit,
    offlinePlanner: (@Composable (onManual: () -> Unit) -> Unit)?,
    onQuickStart: (() -> Unit)?,
    onStartFreeRide: () -> Unit,
    onEnterExactRouteBuilder: () -> Unit,
    onExitExactRouteBuilder: () -> Unit,
    onRemoveExactWaypoint: (UuidV7) -> Unit,
    onUndoExactWaypoint: () -> Unit,
    onToggleExactRouteLoop: () -> Unit,
    onClearExactRoute: () -> Unit,
    onSetRoutingPreferences: (RoutingPreferences) -> Unit,
    onSelectSmartLoopPreset: (LoopDistancePreset) -> Unit,
    onSelectSmartLoopStrategy: (FogLoopStrategy) -> Unit,
    onShuffleSmartLoopSector: () -> Unit,
    onStartExactRouteRide: () -> Unit,
    onExportExactRouteGpx: () -> Unit,
    onScrubElevationFraction: (Float?) -> Unit,
    onMapBottomPaddingChange: (Dp) -> Unit,
    isSearchOpen: Boolean = false,
    searchQuery: String = "",
    searchResults: List<GazetteerSearchResult> = emptyList(),
    isGazetteerIndexing: Boolean = false,
    savedRoutes: List<SavedRouteSummary> = emptyList(),
    availableBikes: List<GarageBikePillItem> = emptyList(),
    activeBikeId: UuidV7? = null,
    activeBikeLabel: String = "Город",
    onOpenSearch: () -> Unit = onOpenProgress,
    onCloseSearch: () -> Unit = {},
    onUpdateSearchQuery: (String) -> Unit = {},
    onSelectSearchResultFlyTo: (GazetteerSearchResult) -> Unit = {},
    onSelectSearchResultAddWaypoint: (GazetteerSearchResult) -> Unit = {},
    onSaveCurrentPlannedRoute: () -> Unit = {},
    onLoadSavedRoute: (String) -> Unit = {},
    onToggleSavedRouteFavorite: (String) -> Unit = {},
    onDeleteSavedRoute: (String) -> Unit = {},
    onImportGpxRoute: () -> Unit = {},
    onSelectActiveBike: (UuidV7) -> Unit = {},
    initialSheetDetent: TvSheetDetent = TvSheetDetent.Peek,
    initialSavedRoutesTab: Boolean = false,
    initialLayersSheetOpen: Boolean = false,
    onLayersSheetOpenChange: (Boolean) -> Unit = {},
    onDownloadInlineOffer: (String) -> Unit = {},
    onCancelInlineOfferDownload: (String) -> Unit = {},
    onDismissInlineOffer: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val density = LocalDensity.current
    val view = LocalView.current
    var containerHeightDp by remember { mutableFloatStateOf(720f) }
    var inlineChipExtraHeightPx by remember { mutableIntStateOf(0) }
    var measuredSheetPadDp by remember { mutableStateOf(0.dp) }
    val navBarsBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var sheetDetent by remember(initialSheetDetent) { mutableStateOf(initialSheetDetent) }
    val hasPreview = LocalMapHost.current?.routePreview?.collectAsStateWithLifecycle()?.value?.route != null
    val plannerHeight = if (hasPreview) containerHeightDp * 0.66f else containerHeightDp
    var showLayersSheet by remember(initialLayersSheetOpen) { mutableStateOf(initialLayersSheetOpen) }
    val setLayersSheet: (Boolean) -> Unit = { open ->
        showLayersSheet = open
        onLayersSheetOpenChange(open)
    }
    var showBikePickerDialog by remember { mutableStateOf(false) }
    var routeBuilderExpanded by remember(scrubReadout != null) { mutableStateOf(scrubReadout != null) }

    if (showBikePickerDialog && availableBikes.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBikePickerDialog = false },
            title = {
                Text(
                    text = "Выбрать велосипед",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    availableBikes.forEach { bike ->
                        val isActive = bike.id == activeBikeId
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    role = Role.RadioButton
                                    selected = isActive
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusMd),
                            color = if (isActive) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated,
                            border = if (isActive) BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary) else null,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        onSelectActiveBike(bike.id)
                                        showBikePickerDialog = false
                                    }
                                    .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = bike.name,
                                        style = theme.typography.bodyPrimary.textStyle,
                                        color = theme.colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = bike.profile.displayNameRu,
                                        style = theme.typography.captionMetric.textStyle,
                                        color = theme.colors.inkSecondary,
                                    )
                                }
                                if (isActive) {
                                    TvIconView(
                                        icon = TvIcon.Check,
                                        size = theme.metrics.spacingLg,
                                        tint = theme.colors.accentPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBikePickerDialog = false }) {
                    Text(text = "Готово", style = theme.typography.buttonLabel.textStyle)
                }
            },
        )
    }

    val rightThumbMargin = theme.metrics.spacingMd + theme.strongBorder

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground)
            .onSizeChanged { size ->
                val measuredDp = with(density) { size.height.toDp().value }
                if (measuredDp > 0f) {
                    containerHeightDp = measuredDp
                }
            },
    ) {
        AtlasMapBackdrop(
            style = if (layerVisibility.showRelief) AtlasBackdropStyle.RELIEF_HILLSHADE else AtlasBackdropStyle.STANDARD_QUEST,
        )

        // Top zone: strictly ONE passive glass pill (Anti-Slop Law #1 & #2)
        if (exactRoute.isActive) {
            RouteBuilderTopGlassBar(
                summaryLine = exactRoute.topSummaryLineRu,
                canUndo = exactRoute.canUndo,
                onClose = {
                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                    routeBuilderExpanded = false
                    onExitExactRouteBuilder()
                },
                onOpenSearch = {
                    TvHaptics.perform(view, TvHapticCue.Selection)
                    onOpenSearch()
                },
                onUndo = {
                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                    onUndoExactWaypoint()
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingMd),
            )
        } else {
            PassiveCityProgressPill(
                cityName = atlas.topPillTitleRu,
                percentText = atlas.topPillMetricRu,
                degradedText = signalHud.degradedPillText,
                onOpenSearch = {
                    TvHaptics.perform(view, TvHapticCue.Selection)
                    onOpenSearch()
                },
                onDegradedClick = onDegradedStatusClick,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = theme.metrics.spacingMd, start = theme.metrics.spacingLg, end = theme.metrics.spacingLg),
            )
        }

        // Bottom stack: unified 44×140dp frosted Map Controls Stack anchored cleanly above the active sheet + Floating Tab Dock
            val dockBottomClearance = theme.metrics.touchHudPrimary + theme.metrics.spacingLg
        val visibleInlineOffer = atlas.inlinePackOffer?.takeIf {
            !exactRoute.isActive && sheetDetent == TvSheetDetent.Peek
        }
        val effectiveInlineChipPx = if (visibleInlineOffer != null) inlineChipExtraHeightPx else 0
        LaunchedEffect(
            measuredSheetPadDp,
            effectiveInlineChipPx,
            exactRoute.isActive,
            navBarsBottomDp,
            dockBottomClearance,
        ) {
            val totalBottomDp = if (exactRoute.isActive) {
                measuredSheetPadDp
            } else {
                val chipExtraDp = if (effectiveInlineChipPx > 0) {
                    with(density) { effectiveInlineChipPx.toDp() } + theme.metrics.spacingSm
                } else {
                    0.dp
                }
                measuredSheetPadDp + dockBottomClearance + navBarsBottomDp + chipExtraDp
            }
            onMapBottomPaddingChange(totalBottomDp)
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(
                    if (!exactRoute.isActive) {
                        Modifier
                            .navigationBarsPadding()
                            .padding(bottom = dockBottomClearance)
                    } else {
                        Modifier
                    },
                ),
            horizontalAlignment = Alignment.End,
        ) {
            if (sheetDetent != TvSheetDetent.Full || exactRoute.isActive) {
                Column(
                    modifier = Modifier.padding(end = theme.metrics.spacingLg, bottom = theme.metrics.spacingMd),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (signalHud.shouldShowCompassRose) {
                        CircularGlassMapButton(
                            icon = TvIcon.Compass,
                            contentDescription = "Ориентировать карту на север",
                            iconRotationDeg = -signalHud.cameraBearingDeg.toFloat(),
                            active = signalHud.cameraMode == MapCameraTrackingMode.FOLLOW_HEADING_UP,
                            onClick = {
                                TvHaptics.perform(view, TvHapticCue.Selection)
                                onResetCompassToNorth()
                            },
                        )
                    }
                    MapFloatingControlsStack(
                        layersActive = showLayersSheet || layerVisibility.showRelief,
                        is3dActive = is3dPitchActive,
                        locateActive = signalHud.cameraMode != MapCameraTrackingMode.FREE_PAN,
                        onLayersClick = {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            setLayersSheet(true)
                        },
                        onToggle2d3dClick = {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            onToggle2d3dPitch()
                        },
                        onLocateClick = {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            onCycleTrackingMode()
                        },
                    )
                }
            }

            if (visibleInlineOffer != null) {
                InlineRegionDownloadChip(
                    offer = visibleInlineOffer,
                    onDownloadClick = { packId ->
                        TvHaptics.perform(view, TvHapticCue.MediumImpact)
                        onDownloadInlineOffer(packId)
                    },
                    onCancelClick = { packId ->
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        onCancelInlineOfferDownload(packId)
                    },
                    onDismissClick = { packId ->
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        onDismissInlineOffer(packId)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingXs)
                        .onSizeChanged { sz ->
                            inlineChipExtraHeightPx = sz.height
                        },
                )
            }

            if (exactRoute.isActive) {
                ExactRouteBuilderSheet(
                    exactRoute = exactRoute,
                    quest = quest,
                    scrubReadout = scrubReadout,
                    expanded = routeBuilderExpanded,
                    activeBikeLabel = activeBikeLabel,
                    hasBikeSwitcher = availableBikes.isNotEmpty(),
                    onOpenBikeSwitcher = { showBikePickerDialog = true },
                    onToggleExpanded = { routeBuilderExpanded = !routeBuilderExpanded },
                    onRemoveWaypoint = onRemoveExactWaypoint,
                    onToggleLoop = onToggleExactRouteLoop,
                    onClear = onClearExactRoute,
                    onSetRoutingPreferences = onSetRoutingPreferences,
                    onSelectSmartLoopPreset = onSelectSmartLoopPreset,
                    onSaveRoute = onSaveCurrentPlannedRoute,
                    onStartRide = onStartExactRouteRide,
                    onExportGpx = onExportExactRouteGpx,
                    onScrubElevationFraction = onScrubElevationFraction,
                    modifier = Modifier.onSizeChanged { sz ->
                        if (sz.height > 0) {
                            measuredSheetPadDp = with(density) { sz.height.toDp() }
                        }
                    },
                )
            } else {
                val frostedSheetTheme = remember(theme) {
                    theme.copy(
                        colors = theme.colors.copy(
                            surfaceGlass = theme.colors.surfaceGlass.copy(alpha = 0.92f),
                            surfaceGlassStroke = theme.colors.surfaceGlassBorder,
                        ),
                    )
                }
                CompositionLocalProvider(LocalTvTheme provides frostedSheetTheme) {
                    TvMapDetentSheet(
                        detent = sheetDetent,
                        onDetentChange = { next ->
                            sheetDetent = next
                            if (next == TvSheetDetent.Peek) {
                                onScrubElevationFraction(null)
                            }
                        },
                        containerHeight = plannerHeight.dp,
                        onMapBottomPaddingChange = { pad ->
                            measuredSheetPadDp = if (hasPreview && sheetDetent == TvSheetDetent.Full) {
                                (plannerHeight * TvSheetDetent.Full.heightFraction).dp
                            } else pad
                        },
                        modifier = if (sheetDetent == TvSheetDetent.Peek) {
                            Modifier
                                .padding(horizontal = theme.metrics.spacingLg)
                                .clip(RoundedCornerShape(theme.metrics.radiusSheet))
                        } else {
                            Modifier
                        },
                    ) { currentDetent ->
                        CompositionLocalProvider(LocalTvTheme provides theme) {
                            AtlasDetentSheetContent(
                                offlinePlanner = offlinePlanner,
                                onQuickStart = onQuickStart,
                                detent = currentDetent,
                                quest = quest,
                                exactRoute = exactRoute,
                                scrubReadout = scrubReadout,
                                savedRoutes = savedRoutes,
                                activeBikeLabel = activeBikeLabel,
                                hasBikeSwitcher = availableBikes.isNotEmpty(),
                                onOpenBikeSwitcher = { showBikePickerDialog = true },
                                onExpandToHalf = { sheetDetent = TvSheetDetent.Half },
                                onEnterRouteBuilder = {
                                    TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                    sheetDetent = TvSheetDetent.Peek
                                    onEnterExactRouteBuilder()
                                },
                                onStartFreeRide = {
                                    TvHaptics.perform(view, TvHapticCue.HeavyImpact)
                                    onStartFreeRide()
                                },
                                onSelectSmartLoopPreset = onSelectSmartLoopPreset,
                                onSelectSmartLoopStrategy = onSelectSmartLoopStrategy,
                                onShuffleSmartLoopSector = onShuffleSmartLoopSector,
                                onSetRoutingPreferences = onSetRoutingPreferences,
                                onSaveCurrentPlannedRoute = onSaveCurrentPlannedRoute,
                                onLoadSavedRoute = { routeId ->
                                    onLoadSavedRoute(routeId)
                                    sheetDetent = TvSheetDetent.Peek
                                },
                                onToggleSavedRouteFavorite = onToggleSavedRouteFavorite,
                                onDeleteSavedRoute = onDeleteSavedRoute,
                                onImportGpxRoute = onImportGpxRoute,
                                onExportGpx = onExportExactRouteGpx,
                                onScrubElevationFraction = onScrubElevationFraction,
                                initialSavedRoutesTab = initialSavedRoutesTab,
                            )
                        }
                    }
                }
            }
        }

        // Apple Maps-style Offline City-Wide Search Sheet
        AnimatedVisibility(
            visible = isSearchOpen,
            enter = fadeIn(animationSpec = TvMotion.themeCrossfade.toTweenSpec()),
            exit = fadeOut(animationSpec = TvMotion.themeCrossfade.toTweenSpec()),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.colors.inkPrimary.copy(alpha = 0.28f))
                    .clickable(onClick = onCloseSearch),
                contentAlignment = Alignment.BottomCenter,
            ) {
                OfflineGazetteerSearchSheet(
                    query = searchQuery,
                    results = searchResults,
                    isIndexing = isGazetteerIndexing,
                    searchableRegionCount = atlas.searchableRegionCount,
                    onQueryChange = onUpdateSearchQuery,
                    onClose = onCloseSearch,
                    onFlyTo = onSelectSearchResultFlyTo,
                    onAddWaypoint = onSelectSearchResultAddWaypoint,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.84f)
                        .clickable(enabled = false, onClick = {}),
                )
            }
        }

        // Layers & 3-Theme Sheet (Alabaster / Alpine / Obsidian + Auto)
        AnimatedVisibility(
            visible = showLayersSheet,
            enter = fadeIn(animationSpec = TvMotion.themeCrossfade.toTweenSpec()),
            exit = fadeOut(animationSpec = TvMotion.themeCrossfade.toTweenSpec()),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(theme.colors.inkPrimary.copy(alpha = 0.28f))
                    .clickable { setLayersSheet(false) },
                contentAlignment = Alignment.BottomCenter,
            ) {
                MapLayersAndThemeSheet(
                    layerVisibility = layerVisibility,
                    selectedTheme = selectedTheme,
                    onUpdateLayerVisibility = onUpdateLayerVisibility,
                    onSelectTheme = { next ->
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        onSelectTheme(next)
                    },
                    onClose = { setLayersSheet(false) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = false, onClick = {}),
                )
            }
        }
    }
}

@Composable
private fun PassiveCityProgressPill(
    cityName: String,
    percentText: String,
    degradedText: String?,
    onOpenSearch: () -> Unit,
    onDegradedClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val pillHeight = theme.metrics.touchMin + theme.metrics.spacingXs
    val searchVisualSize = theme.metrics.spacing3xl + theme.metrics.spacingXs
    val specularColor = theme.colors.surfaceGlassSpecular
    val hairline = theme.hairlineBorder

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = pillHeight)
            .drawWithContent {
                drawContent()
                if (!theme.isOpaqueSurfaceRequired && specularColor.alpha > 0f) {
                    val inset = size.height * 0.45f
                    drawLine(
                        color = specularColor,
                        start = Offset(inset, hairline.toPx()),
                        end = Offset(size.width - inset, hairline.toPx()),
                        strokeWidth = hairline.toPx(),
                    )
                }
            }
            .semantics { role = Role.Button },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.surfaceGlass.copy(alpha = 0.88f),
        border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenSearch)
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingSm,
                    top = theme.metrics.spacingXs,
                    bottom = theme.metrics.spacingXs,
                ),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(theme.metrics.spacingSm)
                    .clip(CircleShape)
                    .background(theme.colors.accentFogFrontier),
            )
            Text(
                text = cityName,
                style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "·",
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkTertiary,
            )
            Text(
                text = percentText,
                style = theme.typography.metricInline.textStyle.copy(fontWeight = FontWeight.Bold),
                color = theme.colors.accentPrimary,
                maxLines = 1,
            )
            if (!degradedText.isNullOrBlank()) {
                Text(
                    text = "·",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkTertiary,
                )
                Text(
                    text = degradedText,
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable(onClick = onDegradedClick),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .clickable(onClick = onOpenSearch)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Офлайн-поиск мест и улиц"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(searchVisualSize)
                        .clip(CircleShape)
                        .background(theme.colors.surfaceSunken),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(theme.metrics.spacingLg + theme.strongBorder),
                        tint = theme.colors.inkPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapFloatingControlsStack(
    layersActive: Boolean,
    is3dActive: Boolean,
    locateActive: Boolean,
    onLayersClick: () -> Unit,
    onToggle2d3dClick: () -> Unit,
    onLocateClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val stackWidth = theme.metrics.touchMin
    val slotHeight = theme.metrics.touchMin + theme.strongBorder
    val corner = theme.metrics.radiusCard
    val specularColor = theme.colors.surfaceGlassSpecular
    val hairline = theme.hairlineBorder

    Surface(
        modifier = modifier
            .size(width = stackWidth, height = slotHeight * 3 + theme.strongBorder)
            .drawWithContent {
                drawContent()
                if (!theme.isOpaqueSurfaceRequired && specularColor.alpha > 0f) {
                    val inset = corner.toPx() * 0.55f
                    drawLine(
                        color = specularColor,
                        start = Offset(inset, hairline.toPx()),
                        end = Offset(size.width - inset, hairline.toPx()),
                        strokeWidth = hairline.toPx(),
                    )
                }
            },
        shape = RoundedCornerShape(corner),
        color = theme.colors.surfaceGlass.copy(alpha = 0.88f),
        border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(onClick = onLayersClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Слои карты и темы"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Layers,
                    size = theme.metrics.spacingXl,
                    tint = if (layersActive) theme.colors.accentPrimary else theme.colors.inkPrimary,
                )
                if (layersActive) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = theme.metrics.spacingSm, end = theme.metrics.spacingSm)
                            .size(theme.metrics.spacingXs + theme.strongBorder)
                            .clip(CircleShape)
                            .background(theme.colors.accentPrimary),
                    )
                }
            }

            HorizontalDivider(
                thickness = theme.hairlineBorder,
                color = theme.colors.borderSubtle,
                modifier = Modifier.padding(horizontal = theme.metrics.spacingSm),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(onClick = onToggle2d3dClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = if (is3dActive) "Переключить в режим 2D" else "Переключить в режим 3D"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (is3dActive) "3D" else "2D",
                    style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Bold),
                    color = if (is3dActive) theme.colors.accentPrimary else theme.colors.inkPrimary,
                    maxLines = 1,
                )
            }

            HorizontalDivider(
                thickness = theme.hairlineBorder,
                color = theme.colors.borderSubtle,
                modifier = Modifier.padding(horizontal = theme.metrics.spacingSm),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clickable(onClick = onLocateClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Моё местоположение"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Recenter,
                    size = theme.metrics.spacingXl,
                    tint = if (locateActive) theme.colors.accentPrimary else theme.colors.inkPrimary,
                )
            }
        }
    }
}

@Composable
private fun RouteBuilderTopGlassBar(
    summaryLine: String,
    canUndo: Boolean,
    onClose: () -> Unit,
    onOpenSearch: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.surfaceGlass.copy(alpha = 0.88f),
        border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .padding(horizontal = theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Box(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .clip(CircleShape)
                    .clickable(onClick = onClose)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Закрыть конструктор маршрута"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Close,
                    size = theme.metrics.spacingLg + theme.strongBorder,
                    tint = theme.colors.inkPrimary,
                )
            }
            Text(
                text = summaryLine,
                style = theme.typography.bodySecondary.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenSearch)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Поиск места для точки маршрута"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(theme.metrics.spacingLg + theme.strongBorder),
                    tint = theme.colors.accentPrimary,
                )
            }
            Box(
                modifier = Modifier
                    .size(theme.metrics.touchMin)
                    .clip(CircleShape)
                    .clickable(enabled = canUndo, onClick = onUndo)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Отменить последнюю точку"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Undo,
                    size = theme.metrics.spacingLg + theme.strongBorder,
                    tint = if (canUndo) theme.colors.inkPrimary else theme.colors.inkTertiary,
                )
            }
        }
    }
}

@Composable
private fun CircularGlassMapButton(
    icon: TvIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    iconRotationDeg: Float = 0f,
) {
    val theme = LocalTvTheme.current
    val buttonSize = theme.metrics.touchMin + theme.metrics.spacingXs
    Surface(
        modifier = modifier
            .size(buttonSize)
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Button
            },
        shape = CircleShape,
        color = theme.colors.surfaceGlass.copy(alpha = 0.88f),
        border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            TvIconView(
                icon = icon,
                size = theme.metrics.spacingXl,
                tint = if (active) theme.colors.accentPrimary else theme.colors.inkPrimary,
                modifier = Modifier.graphicsLayer { rotationZ = iconRotationDeg },
            )
        }
    }
}

@Composable
private fun AtlasDetentSheetContent(
    detent: TvSheetDetent,
    quest: QuestDisplayProjection,
    exactRoute: ExactRouteBuilderProjection,
    scrubReadout: ElevationScrubReadout?,
    savedRoutes: List<SavedRouteSummary>,
    activeBikeLabel: String,
    hasBikeSwitcher: Boolean,
    onOpenBikeSwitcher: () -> Unit,
    onExpandToHalf: () -> Unit,
    onEnterRouteBuilder: () -> Unit,
    offlinePlanner: (@Composable (onManual: () -> Unit) -> Unit)?,
    onQuickStart: (() -> Unit)?,
    onStartFreeRide: () -> Unit,
    onSelectSmartLoopPreset: (LoopDistancePreset) -> Unit,
    onSelectSmartLoopStrategy: (FogLoopStrategy) -> Unit,
    onShuffleSmartLoopSector: () -> Unit,
    onSetRoutingPreferences: (RoutingPreferences) -> Unit,
    onSaveCurrentPlannedRoute: () -> Unit,
    onLoadSavedRoute: (String) -> Unit,
    onToggleSavedRouteFavorite: (String) -> Unit,
    onDeleteSavedRoute: (String) -> Unit,
    onImportGpxRoute: () -> Unit,
    onExportGpx: () -> Unit,
    onScrubElevationFraction: (Float?) -> Unit,
    initialSavedRoutesTab: Boolean = false,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val buttonHeight = theme.metrics.touchMin + theme.metrics.spacingXs
    val scroll = rememberScrollState()
    val shown = LocalMapHost.current?.routePreview?.collectAsStateWithLifecycle()?.value?.route
    androidx.compose.runtime.LaunchedEffect(shown) { scroll.scrollTo(0) }
    var legacy by remember { mutableStateOf(false) }
    var selectedTab by remember(initialSavedRoutesTab) {
        mutableStateOf(
            if (initialSavedRoutesTab) AtlasExpandedSheetTab.SAVED_ROUTES else AtlasExpandedSheetTab.FOG_QUESTS,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (detent != TvSheetDetent.Peek) Modifier.verticalScroll(scroll) else Modifier),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        if (detent == TvSheetDetent.Peek) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = buttonHeight)
                        .semantics { role = Role.Button },
                    shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                    color = theme.colors.surfaceSunken,
                    border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = buttonHeight)
                            .clickable {
                                if (offlinePlanner == null) onEnterRouteBuilder() else {
                                    selectedTab = AtlasExpandedSheetTab.FOG_QUESTS
                                    legacy = false
                                    onExpandToHalf()
                                }
                            }
                            .padding(horizontal = theme.metrics.spacingMd),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Route, size = theme.metrics.spacingXl, tint = theme.colors.inkPrimary)
                        Text(
                            text = "Маршрут",
                            style = theme.typography.buttonLabel.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = buttonHeight)
                        .semantics { role = Role.Button },
                    shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                    color = theme.colors.accentPrimary,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = buttonHeight)
                            .clickable(onClick = onQuickStart ?: onStartFreeRide)
                            .padding(horizontal = theme.metrics.spacingMd),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Play, size = theme.metrics.spacingXl, tint = theme.colors.inkOnAccent)
                        Text(
                            text = if (onQuickStart == null) "Поехали" else "Запись",
                            style = theme.typography.buttonLabel.textStyle,
                            color = theme.colors.inkOnAccent,
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = theme.metrics.spacing3xl)
                    .clickable {
                        if (offlinePlanner != null) {
                            selectedTab = AtlasExpandedSheetTab.FOG_QUESTS
                            legacy = false
                        }
                        onExpandToHalf()
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = exactRoute.peekPreviewLineRu,
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TvIconView(
                    icon = TvIcon.ChevronForward,
                    size = theme.metrics.spacingLg,
                    tint = theme.colors.inkTertiary,
                )
            }
        } else {
            // Half & Full detents: Segmented switcher Квесты в туман | Мои маршруты + compact Bike Switcher chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(theme.metrics.radiusMd))
                        .background(theme.colors.surfaceElevated)
                        .padding(theme.metrics.spacingXs),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    AtlasExpandedSheetTab.entries.forEach { tab ->
                        val active = tab == selectedTab
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(theme.metrics.spacing3xl + theme.metrics.spacingXs)
                                .semantics {
                                    role = Role.Tab
                                    selected = active
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusSm + theme.strongBorder),
                            color = if (active) theme.colors.surfaceCard else Color.Transparent,
                            shadowElevation = if (active) theme.elevation.cardSubtle.elevation else 0.dp,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        selectedTab = tab
                                    }
                                    .padding(horizontal = theme.metrics.spacingXs),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tab.labelRu,
                                    style = theme.typography.captionMetric.textStyle,
                                    color = if (active) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (hasBikeSwitcher) {
                    BikeSwitcherChip(
                        label = activeBikeLabel,
                        onClick = onOpenBikeSwitcher,
                    )
                }
            }

            if (selectedTab == AtlasExpandedSheetTab.SAVED_ROUTES) {
                SavedRoutesSheetContent(
                    savedRoutes = savedRoutes,
                    onImportGpxRoute = onImportGpxRoute,
                    onLoadSavedRoute = onLoadSavedRoute,
                    onToggleFavorite = onToggleSavedRouteFavorite,
                    onDeleteSavedRoute = onDeleteSavedRoute,
                )
            } else if (offlinePlanner != null && !legacy) {
                offlinePlanner(onEnterRouteBuilder)
                androidx.compose.material3.TextButton(onClick = { legacy = true }) {
                    Text("Другие квесты", color = theme.colors.inkPrimary)
                }
            } else {
                if (offlinePlanner != null) {
                    androidx.compose.material3.TextButton(onClick = { legacy = false }) {
                        Text("Петля или из A в B", color = theme.colors.inkPrimary)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = exactRoute.smartLoopSectorTitleRu?.let { "Петля · $it" } ?: "Свежий круг в туман",
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = exactRoute.topSummaryLineRu,
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .heightIn(min = theme.metrics.touchMin)
                            .semantics { role = Role.Button },
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = theme.colors.surfaceElevated,
                    ) {
                        Row(
                            modifier = Modifier
                                .clickable(onClick = onShuffleSmartLoopSector)
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(icon = TvIcon.Refresh, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                            Text(
                                text = "Другой сектор",
                                style = theme.typography.captionMetric.textStyle,
                                color = theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                SmartLoopPresetRow(
                    selectedPreset = exactRoute.smartLoopPreset,
                    onSelectPreset = onSelectSmartLoopPreset,
                )

                // INVARIANT: >= 20dp horizontal inset preserves Android Predictive Back edge gesture zone.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    if (scrubReadout != null) {
                        Text(
                            text = "${scrubReadout.distanceKmText} · ${scrubReadout.altitudeMetersText} · уклон ${scrubReadout.gradePercentText}",
                            style = theme.typography.captionMetric.textStyle,
                            color = theme.colors.accentPrimary,
                            maxLines = 1,
                        )
                    }
                    TraVerseElevationChart(
                        peakLabel = if (quest.hasDemData) quest.reliefPeakCleanLabel else "",
                        elevationProfileMeters = quest.elevationProfileMeters,
                        scrubbedFraction = scrubReadout?.fraction,
                        onScrubFractionChange = onScrubElevationFraction,
                    )
                }

                if (detent == TvSheetDetent.Full) {
                    SegmentedControlRow(
                        label = "Режим петли",
                        options = listOf(
                            FogLoopStrategy.MAX_NEW_HEXES to "В туман",
                            FogLoopStrategy.FAST_RECON to "Быстрая разведка",
                        ),
                        selected = exactRoute.smartLoopStrategy,
                        onSelect = onSelectSmartLoopStrategy,
                    )
                    SegmentedControlRow(
                        label = "Дороги",
                        options = RoadPreference.entries.map { it to roadPreferenceShortLabelRu(it) },
                        selected = exactRoute.routingPreferences.roadPreference,
                        onSelect = { road ->
                            onSetRoutingPreferences(exactRoute.routingPreferences.copy(roadPreference = road))
                        },
                    )
                    SegmentedControlRow(
                        label = "Приоритет",
                        options = RouteOptimization.entries.map { it to routeOptimizationShortLabelRu(it) },
                        selected = exactRoute.routingPreferences.optimization,
                        onSelect = { opt ->
                            onSetRoutingPreferences(exactRoute.routingPreferences.copy(optimization = opt))
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = theme.metrics.touchHudSecondary)
                            .semantics { role = Role.Button },
                        shape = RoundedCornerShape(theme.metrics.radiusLg),
                        color = theme.colors.accentPrimary,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = theme.metrics.touchHudSecondary)
                                .clickable(onClick = onStartFreeRide)
                                .padding(horizontal = theme.metrics.spacingLg),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(icon = TvIcon.Play, size = theme.metrics.spacingXl, tint = theme.colors.inkOnAccent)
                            Text(
                                text = "Поехать по маршруту",
                                style = theme.typography.buttonLabel.textStyle,
                                color = theme.colors.inkOnAccent,
                                maxLines = 1,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .size(theme.metrics.touchHudSecondary)
                            .semantics {
                                role = Role.Button
                                contentDescription = "Сохранить маршрут"
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusLg),
                        color = theme.colors.surfaceElevated,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(enabled = exactRoute.hasComputedRoute) {
                                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                                    onSaveCurrentPlannedRoute()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TvIconView(
                                icon = TvIcon.Archive,
                                size = theme.metrics.spacingXl,
                                tint = if (exactRoute.hasComputedRoute) theme.colors.accentPrimary else theme.colors.inkTertiary,
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .size(theme.metrics.touchHudSecondary)
                            .semantics {
                                role = Role.Button
                                contentDescription = "Экспорт маршрута в GPX"
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusLg),
                        color = theme.colors.surfaceElevated,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(enabled = exactRoute.hasComputedRoute, onClick = onExportGpx),
                            contentAlignment = Alignment.Center,
                        ) {
                            TvIconView(
                                icon = TvIcon.Share,
                                size = theme.metrics.spacingXl,
                                tint = if (exactRoute.hasComputedRoute) theme.colors.inkPrimary else theme.colors.inkTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BikeSwitcherChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    Surface(
        modifier = modifier
            .height(theme.metrics.spacing3xl + theme.metrics.spacingXs)
            .semantics {
                role = Role.Button
                contentDescription = "Переключить велосипед: $label"
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.surfaceElevated,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator),
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = theme.metrics.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvIconView(
                icon = TvIcon.Bicycle,
                size = theme.metrics.spacingLg,
                tint = theme.colors.accentPrimary,
            )
            Text(
                text = "$label ▾",
                style = theme.typography.captionMetric.textStyle,
                color = theme.colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SavedRoutesSheetContent(
    savedRoutes: List<SavedRouteSummary>,
    onImportGpxRoute: () -> Unit,
    onLoadSavedRoute: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onDeleteSavedRoute: (String) -> Unit,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = theme.metrics.touchMin)
                .semantics { role = Role.Button },
            shape = RoundedCornerShape(theme.metrics.radiusMd),
            color = theme.colors.surfaceElevated,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSeparator),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        TvHaptics.perform(view, TvHapticCue.LightImpact)
                        onImportGpxRoute()
                    }
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(icon = TvIcon.Plus, size = theme.metrics.spacingLg, tint = theme.colors.accentPrimary)
                Text(
                    text = "Импорт GPX-маршрута",
                    style = theme.typography.buttonLabel.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
        }

        if (savedRoutes.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusLg),
                color = theme.colors.surfaceElevated,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(theme.metrics.spacingLg),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    Text(
                        text = "Сохранённых маршрутов пока нет",
                        style = theme.typography.bodyPrimary.textStyle,
                        color = theme.colors.inkPrimary,
                    )
                    Text(
                        text = "Сохраните петлю или ручной маршрут, либо импортируйте .gpx для офлайн-навигации.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                savedRoutes.forEach { route ->
                    val kmText = TraVerseUiProjector.formatDecimalCommaRu(route.distanceMeters / 1000.0, 1)
                    val elevPart = if (route.elevationGainMeters >= 1.0) {
                        " · +${route.elevationGainMeters.roundToInt()} м"
                    } else {
                        ""
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.surfaceElevated,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                    onLoadSavedRoute(route.id)
                                }
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingMd),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(
                                icon = if (route.isLoop) TvIcon.Loop else TvIcon.Route,
                                size = theme.metrics.spacingXl,
                                tint = theme.colors.accentPrimary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = route.title,
                                    style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                    color = theme.colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$kmText км$elevPart · ${route.bikeProfile.displayNameRu}",
                                    style = theme.typography.captionMetric.textStyle,
                                    color = theme.colors.inkSecondary,
                                    maxLines = 1,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(theme.metrics.touchMin)
                                    .clip(CircleShape)
                                    .clickable {
                                        TvHaptics.perform(view, TvHapticCue.Selection)
                                        onLoadSavedRoute(route.id)
                                    }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Открыть маршрут"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Play,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.accentPrimary,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(theme.metrics.touchMin)
                                    .clip(CircleShape)
                                    .clickable { onDeleteSavedRoute(route.id) }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Удалить маршрут"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Trash,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.inkSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun deduplicateGazetteerResults(
    results: List<GazetteerSearchResult>,
): List<GazetteerSearchResult> {
    if (results.size <= 1) return results
    val bestByKey = LinkedHashMap<Triple<String, GazetteerKind, String>, GazetteerSearchResult>(results.size)
    for (candidate in results) {
        val normalizedName = candidate.entry.nameRu
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(Locale("ru"))
            .replace('ё', 'е')
        val packScope = candidate.entry.packId ?: candidate.entry.regionLabel.orEmpty()
        val key = Triple(normalizedName, candidate.entry.kind, packScope)
        val existing = bestByKey[key]
        if (existing == null) {
            bestByKey[key] = candidate
        } else {
            val candDist = candidate.distanceFromCameraMeters ?: Double.POSITIVE_INFINITY
            val prevDist = existing.distanceFromCameraMeters ?: Double.POSITIVE_INFINITY
            if (candDist < prevDist) {
                bestByKey[key] = candidate
            }
        }
    }
    return bestByKey.values.toList()
}

private enum class SearchFilterOption(val labelRu: String) {
    ALL("Все"),
    IN_FOG("В тумане"),
    PARKS("Парки"),
    STREETS("Улицы"),
    WATER("Водоёмы"),
}

@Composable
private fun InlineRegionDownloadChip(
    offer: InlineRegionDownloadOfferUiModel,
    onDownloadClick: (String) -> Unit,
    onCancelClick: (String) -> Unit,
    onDismissClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val minTouchTarget = theme.metrics.touchMin + theme.metrics.spacingXs
    val pct = (offer.downloadFraction * 100.0).roundToInt().coerceIn(0, 100)
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = minTouchTarget)
            .semantics {
                role = Role.Button
                contentDescription = if (offer.isDownloading) {
                    "Загрузка региона ${offer.displayName}: $pct%"
                } else {
                    "Скачать регион ${offer.displayName} (${offer.sizeLabelRu})"
                }
            },
        shape = RoundedCornerShape(theme.metrics.radiusPill),
        color = theme.colors.surfaceGlass.copy(alpha = 0.94f),
        border = BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary.copy(alpha = 0.42f)),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.floatingControl.elevation,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = minTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = minTouchTarget)
                    .then(
                        if (!offer.isDownloading) {
                            Modifier.clickable { onDownloadClick(offer.packId) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(
                        start = theme.metrics.spacingMd,
                        end = theme.metrics.spacingXs,
                        top = theme.metrics.spacingXs,
                        bottom = theme.metrics.spacingXs,
                    ),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(theme.metrics.spacing3xl)
                        .clip(CircleShape)
                        .background(theme.colors.accentPrimarySoft),
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.DownloadOffline,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.accentPrimary,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
                ) {
                    Text(
                        text = if (offer.isDownloading) {
                            "Загрузка: ${offer.displayName} · $pct%"
                        } else {
                            "Скачать ${offer.displayName} · ${offer.sizeLabelRu}"
                        },
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (offer.isDownloading) {
                        LinearProgressIndicator(
                            progress = { offer.downloadFraction.toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = theme.colors.accentPrimary,
                            trackColor = theme.colors.surfaceSunken,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .size(minTouchTarget)
                    .clickable {
                        if (offer.isDownloading) {
                            onCancelClick(offer.packId)
                        } else {
                            onDismissClick(offer.packId)
                        }
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = if (offer.isDownloading) "Отменить загрузку" else "Скрыть предложение региона"
                    },
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = TvIcon.Close,
                    size = theme.metrics.spacingLg,
                    tint = theme.colors.inkSecondary,
                )
            }
        }
    }
}

@Composable
private fun OfflineGazetteerSearchSheet(
    query: String,
    results: List<GazetteerSearchResult>,
    isIndexing: Boolean,
    searchableRegionCount: Int = 0,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onFlyTo: (GazetteerSearchResult) -> Unit,
    onAddWaypoint: (GazetteerSearchResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    val sheetCorner = theme.metrics.radiusSheet
    var activeFilter by remember { mutableStateOf(SearchFilterOption.ALL) }
    val uniqueResults = remember(results) { deduplicateGazetteerResults(results) }
    val filteredResults = remember(uniqueResults, activeFilter) {
        when (activeFilter) {
            SearchFilterOption.ALL -> uniqueResults
            SearchFilterOption.IN_FOG -> uniqueResults.filter { it.isExplored != true }
            SearchFilterOption.PARKS -> uniqueResults.filter { it.entry.kind == GazetteerKind.PARK }
            SearchFilterOption.STREETS -> uniqueResults.filter { it.entry.kind == GazetteerKind.STREET }
            SearchFilterOption.WATER -> uniqueResults.filter { it.entry.kind == GazetteerKind.WATER }
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner, bottomStart = 0.dp, bottomEnd = 0.dp),
        color = theme.colors.surfacePrimary,
        border = if (theme.isDarkAppearance) BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder) else null,
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingLg,
                    top = theme.metrics.spacingSm,
                    bottom = theme.metrics.spacingLg,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = theme.metrics.spacing3xl + theme.metrics.spacingXs, height = theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkTertiary.copy(alpha = 0.35f)),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Офлайн-поиск",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Box(
                    modifier = Modifier
                        .size(theme.metrics.touchMin)
                        .clickable(onClick = onClose)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Закрыть поиск"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(theme.metrics.spacing3xl)
                            .clip(CircleShape)
                            .background(theme.colors.surfaceSunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(icon = TvIcon.Close, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                leadingIcon = {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(theme.metrics.spacingXl),
                        tint = theme.colors.inkTertiary,
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        Box(
                            modifier = Modifier
                                .size(theme.metrics.touchMin)
                                .clickable { onQueryChange("") }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Очистить поиск"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            TvIconView(icon = TvIcon.Close, size = theme.metrics.spacingLg, tint = theme.colors.inkSecondary)
                        }
                    }
                } else {
                    null
                },
                placeholder = {
                    Text(
                        text = "Улицы, парки, районы и набережные",
                        style = theme.typography.bodySecondary.textStyle,
                    )
                },
                shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = theme.colors.surfaceSunken,
                    unfocusedContainerColor = theme.colors.surfaceSunken,
                    focusedBorderColor = theme.colors.accentPrimary,
                    unfocusedBorderColor = theme.colors.borderSubtle,
                ),
                singleLine = true,
                textStyle = theme.typography.bodyPrimary.textStyle,
                modifier = Modifier.fillMaxWidth(),
            )

            // Filter chips (Все / В тумане / Парки / Улицы / Водоёмы)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                SearchFilterOption.entries.forEach { option ->
                    val isSelected = option == activeFilter
                    Surface(
                        modifier = Modifier
                            .heightIn(min = theme.metrics.spacing3xl + theme.metrics.spacingXs)
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusChip),
                        color = if (isSelected) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
                        border = BorderStroke(
                            width = theme.hairlineBorder,
                            color = if (isSelected) theme.colors.accentPrimary else theme.colors.borderSubtle,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.Selection)
                                    activeFilter = option
                                }
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = option.labelRu,
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isSelected) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (isIndexing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvIconView(icon = TvIcon.Refresh, size = theme.metrics.spacingLg, tint = theme.colors.accentPrimary)
                    Text(
                        text = "Готовим офлайн-базу мест…",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
            ) {
                if (query.isBlank()) {
                    Text(
                        text = "Введите название улицы, парка, набережной или района — поиск работает полностью офлайн.",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                } else if (filteredResults.isEmpty() && !isIndexing) {
                    Text(
                        text = "По запросу ничего не найдено в загруженных регионах",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                } else {
                    filteredResults.forEach { result ->
                        val entry = result.entry
                        val kindLabel = when (entry.kind) {
                            GazetteerKind.PLACE_CITY -> "Город"
                            GazetteerKind.PLACE_DISTRICT -> "Район"
                            GazetteerKind.PARK -> "Парк"
                            GazetteerKind.WATER -> "Водоём"
                            GazetteerKind.STREET -> "Улица"
                        }
                        val regionPart = entry.regionLabel
                            ?.takeIf { it.isNotBlank() && !it.equals(entry.nameRu, ignoreCase = true) }
                            ?.let { " · $it" }
                            .orEmpty()
                        val distPart = result.distanceFromCameraMeters?.let { meters ->
                            if (meters >= 1_000.0) {
                                " · ${TraVerseUiProjector.formatDecimalCommaRu(meters / 1_000.0, 1)} км"
                            } else {
                                " · ${meters.roundToInt()} м"
                            }
                        }.orEmpty()
                        val isExplored = result.isExplored == true

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(theme.metrics.radiusInnerCard),
                            color = theme.colors.surfaceCard,
                            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(theme.metrics.spacingMd),
                                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(theme.metrics.spacing3xl + theme.metrics.spacingXs)
                                            .clip(RoundedCornerShape(theme.metrics.radiusBadgeSm))
                                            .background(theme.colors.surfaceSunken),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        when (entry.kind) {
                                            GazetteerKind.PLACE_CITY,
                                            GazetteerKind.PLACE_DISTRICT,
                                            -> Icon(
                                                painter = painterResource(id = R.drawable.ic_category_city),
                                                contentDescription = kindLabel,
                                                modifier = Modifier.size(theme.metrics.spacingXl),
                                                tint = theme.colors.inkPrimary,
                                            )
                                            GazetteerKind.PARK -> Icon(
                                                painter = painterResource(id = R.drawable.ic_category_park),
                                                contentDescription = kindLabel,
                                                modifier = Modifier.size(theme.metrics.spacingXl),
                                                tint = theme.colors.statusOk,
                                            )
                                            GazetteerKind.WATER -> TvIconView(
                                                icon = TvIcon.RainDrop,
                                                size = theme.metrics.spacingXl,
                                                tint = theme.colors.accentPrimary,
                                            )
                                            GazetteerKind.STREET -> TvIconView(
                                                icon = TvIcon.Route,
                                                size = theme.metrics.spacingXl,
                                                tint = theme.colors.inkPrimary,
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.nameRu,
                                            style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                            color = theme.colors.inkPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "$kindLabel$regionPart$distPart",
                                            style = theme.typography.captionMetric.textStyle,
                                            color = theme.colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(theme.metrics.radiusBadgeSm),
                                        color = if (isExplored) theme.colors.statusOkSoft else theme.colors.accentSecondarySoft,
                                    ) {
                                        Text(
                                            text = if (isExplored) "Открыто" else "В тумане",
                                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (isExplored) theme.colors.statusOk else theme.colors.accentSecondary,
                                            modifier = Modifier.padding(
                                                horizontal = theme.metrics.spacingSm,
                                                vertical = theme.metrics.spacingXs,
                                            ),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = theme.metrics.touchMin)
                                            .semantics { role = Role.Button },
                                        shape = RoundedCornerShape(theme.metrics.radiusButtonMd),
                                        color = theme.colors.surfaceSunken,
                                        border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    TvHaptics.perform(view, TvHapticCue.LightImpact)
                                                    onFlyTo(result)
                                                }
                                                .padding(vertical = theme.metrics.spacingSm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Показать",
                                                style = theme.typography.buttonLabel.textStyle,
                                                color = theme.colors.inkPrimary,
                                            )
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1.25f)
                                            .heightIn(min = theme.metrics.touchMin)
                                            .semantics { role = Role.Button },
                                        shape = RoundedCornerShape(theme.metrics.radiusButtonMd),
                                        color = theme.colors.accentPrimarySoft,
                                        border = BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary.copy(alpha = 0.28f)),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                                    onAddWaypoint(result)
                                                }
                                                .padding(vertical = theme.metrics.spacingSm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "+ Точка",
                                                style = theme.typography.buttonLabel.textStyle,
                                                color = theme.colors.accentPrimary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(theme.metrics.spacingMd))
                }
            }

            Text(
                text = if (searchableRegionCount >= 2) {
                    "Офлайн-поиск по $searchableRegionCount регионам · работает без интернета"
                } else {
                    "Офлайн-база регионов · поиск работает без интернета"
                },
                style = theme.typography.captionMetric.textStyle,
                color = theme.colors.inkTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = theme.metrics.spacingSm),
            )
        }
    }
}

@Composable
private fun ExactRouteBuilderSheet(
    exactRoute: ExactRouteBuilderProjection,
    quest: QuestDisplayProjection,
    scrubReadout: ElevationScrubReadout?,
    expanded: Boolean,
    activeBikeLabel: String,
    hasBikeSwitcher: Boolean,
    onOpenBikeSwitcher: () -> Unit,
    onToggleExpanded: () -> Unit,
    onRemoveWaypoint: (UuidV7) -> Unit,
    onToggleLoop: () -> Unit,
    onClear: () -> Unit,
    onSetRoutingPreferences: (RoutingPreferences) -> Unit,
    onSelectSmartLoopPreset: (LoopDistancePreset) -> Unit,
    onSaveRoute: () -> Unit,
    onStartRide: () -> Unit,
    onExportGpx: () -> Unit,
    onScrubElevationFraction: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sheetCorner = theme.metrics.radiusSheet
    val iconButtonSize = theme.metrics.touchMin + theme.metrics.spacingXs
    val compactPillHeight = theme.metrics.spacing3xl + theme.metrics.spacingXs

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner, bottomStart = 0.dp, bottomEnd = 0.dp),
        color = theme.colors.surfaceElevated,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    top = theme.metrics.spacingSm,
                    bottom = theme.metrics.spacingLg,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = theme.metrics.spacing3xl + theme.metrics.spacingSm, height = theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkPrimary.copy(alpha = 0.20f))
                    .clickable(onClick = onToggleExpanded),
            )

            if (!exactRoute.toastMessage.isNullOrBlank()) {
                Box(modifier = Modifier.padding(horizontal = theme.metrics.spacingLg)) {
                    TvToast(message = exactRoute.toastMessage, tone = exactRoute.toastTone)
                }
            }

            if (exactRoute.waypoints.isNotEmpty()) {
                // Edge-to-edge LazyRow so waypoint chips and "Замкнуть" bleed smoothly past screen edge without hard clipping.
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = theme.metrics.spacingLg),
                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(exactRoute.waypoints, key = { it.id.value }) { wp ->
                        Surface(
                            modifier = Modifier
                                .height(compactPillHeight)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Удалить точку ${wp.number}"
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusChip),
                            color = theme.colors.surfaceElevated,
                            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
                        ) {
                            Row(
                                modifier = Modifier
                                    .clickable { onRemoveWaypoint(wp.id) }
                                    .padding(start = theme.metrics.spacingXs + theme.strongBorder, end = theme.metrics.spacingSm),
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs + theme.strongBorder),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(theme.metrics.spacing2xl)
                                        .clip(CircleShape)
                                        .background(theme.colors.accentPrimary),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${wp.number}",
                                        style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.Bold),
                                        color = theme.colors.inkOnAccent,
                                    )
                                }
                                TvIconView(
                                    icon = TvIcon.Close,
                                    size = theme.metrics.spacingMd + theme.strongBorder,
                                    tint = theme.colors.inkTertiary,
                                )
                            }
                        }
                    }

                    if (shouldShowCloseLoopChip(exactRoute.waypoints.size)) {
                        item(key = "close-loop") {
                            Surface(
                                modifier = Modifier
                                    .height(compactPillHeight)
                                    .semantics {
                                        role = Role.Button
                                        selected = exactRoute.returnToOrigin
                                    },
                                shape = RoundedCornerShape(theme.metrics.radiusPill),
                                color = if (exactRoute.returnToOrigin) theme.colors.accentPrimaryTint else theme.colors.surfaceElevated,
                                border = if (exactRoute.returnToOrigin) {
                                    BorderStroke(theme.hairlineBorder, theme.colors.accentPrimary)
                                } else {
                                    null
                                },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clickable(onClick = onToggleLoop)
                                        .padding(horizontal = theme.metrics.spacingMd),
                                    horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TvIconView(
                                        icon = TvIcon.Loop,
                                        size = theme.metrics.spacingLg,
                                        tint = if (exactRoute.returnToOrigin) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                    )
                                    Text(
                                        text = ROUTE_BUILDER_CLOSE_LOOP_CHIP_LABEL_RU,
                                        style = theme.typography.captionMetric.textStyle,
                                        color = if (exactRoute.returnToOrigin) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
            // Block 1: Smart Fog Loop 1-tap (15 / 30 / 50 km compact 34dp pills) + Bike Switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasBikeSwitcher) {
                    BikeSwitcherChip(
                        label = activeBikeLabel,
                        onClick = onOpenBikeSwitcher,
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(icon = TvIcon.Loop, size = theme.metrics.spacingLg, tint = theme.colors.inkSecondary)
                        Text(
                            text = "Умная петля",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
                    LoopDistancePreset.entries.forEach { preset ->
                        val active = exactRoute.smartLoopPreset == preset && exactRoute.waypoints.isEmpty() && exactRoute.hasComputedRoute
                        Surface(
                            modifier = Modifier
                                .height(compactPillHeight)
                                .semantics {
                                    role = Role.Button
                                    selected = active
                                },
                            shape = RoundedCornerShape(theme.metrics.radiusChip),
                            color = if (active) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken,
                            border = BorderStroke(
                                width = theme.hairlineBorder,
                                color = if (active) theme.colors.accentPrimary else theme.colors.borderSubtle,
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clickable { onSelectSmartLoopPreset(preset) }
                                    .padding(horizontal = theme.metrics.spacingMd),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = loopPresetShortLabelRu(preset),
                                    style = theme.typography.captionMetric.textStyle,
                                    color = if (active) theme.colors.accentPrimary else theme.colors.inkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // Block 2: Valhalla RoadPreference & RouteOptimization native segmented controls
            SegmentedControlRow(
                label = "Дороги",
                options = RoadPreference.entries.map { it to roadPreferenceShortLabelRu(it) },
                selected = exactRoute.routingPreferences.roadPreference,
                onSelect = { road ->
                    onSetRoutingPreferences(exactRoute.routingPreferences.copy(roadPreference = road))
                },
            )
            SegmentedControlRow(
                label = "Приоритет",
                options = RouteOptimization.entries.map { it to routeOptimizationShortLabelRu(it) },
                selected = exactRoute.routingPreferences.optimization,
                onSelect = { opt ->
                    onSetRoutingPreferences(exactRoute.routingPreferences.copy(optimization = opt))
                },
            )

            if (expanded && quest.elevationProfileMeters.size >= 2) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = theme.metrics.spacingXs),
                    verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                ) {
                    if (scrubReadout != null) {
                        Text(
                            text = "${scrubReadout.distanceKmText} · ${scrubReadout.altitudeMetersText} · ${scrubReadout.gradePercentText}",
                            style = theme.typography.captionMetric.textStyle,
                            color = theme.colors.accentPrimary,
                        )
                    }
                    TraVerseElevationChart(
                        peakLabel = if (quest.hasDemData) quest.reliefPeakCleanLabel else "",
                        elevationProfileMeters = quest.elevationProfileMeters,
                        scrubbedFraction = scrubReadout?.fraction,
                        onScrubFractionChange = onScrubElevationFraction,
                    )
                }
            }

            // Block 3: Bottom actions (Clear + Export GPX + Primary Поехать)
            val canClear = exactRoute.waypoints.isNotEmpty() || exactRoute.hasComputedRoute
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm + theme.strongBorder),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .size(iconButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Очистить маршрут"
                        },
                    shape = RoundedCornerShape(theme.metrics.radiusMd + theme.strongBorder),
                    color = theme.colors.surfaceElevated,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(enabled = canClear, onClick = onClear),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(
                            icon = TvIcon.Trash,
                            size = theme.metrics.spacingXl,
                            tint = if (canClear) theme.colors.inkPrimary else theme.colors.inkTertiary,
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(iconButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Сохранить маршрут"
                        },
                    shape = RoundedCornerShape(theme.metrics.radiusMd + theme.strongBorder),
                    color = theme.colors.surfaceElevated,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(enabled = exactRoute.hasComputedRoute && !exactRoute.isRoutingInProgress, onClick = onSaveRoute),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(
                            icon = TvIcon.Archive,
                            size = theme.metrics.spacingXl,
                            tint = if (exactRoute.hasComputedRoute) theme.colors.accentPrimary else theme.colors.inkTertiary,
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .size(iconButtonSize)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Экспорт GPX"
                        },
                    shape = RoundedCornerShape(theme.metrics.radiusMd + theme.strongBorder),
                    color = theme.colors.surfaceElevated,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(enabled = exactRoute.hasComputedRoute && !exactRoute.isRoutingInProgress, onClick = onExportGpx),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(
                            icon = TvIcon.Share,
                            size = theme.metrics.spacingXl,
                            tint = if (exactRoute.hasComputedRoute) theme.colors.inkPrimary else theme.colors.inkTertiary,
                        )
                    }
                }
                val startEnabled = exactRoute.hasComputedRoute && !exactRoute.isRoutingInProgress
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = iconButtonSize)
                        .semantics { role = Role.Button },
                    shape = RoundedCornerShape(theme.metrics.radiusMd + theme.strongBorder),
                    color = if (startEnabled) theme.colors.accentPrimary else theme.colors.surfaceElevated,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = iconButtonSize)
                            .clickable(enabled = startEnabled, onClick = onStartRide)
                            .padding(horizontal = theme.metrics.spacingLg),
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvIconView(
                            icon = TvIcon.Play,
                            size = theme.metrics.spacingXl,
                            tint = if (startEnabled) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                        )
                        Text(
                            text = if (exactRoute.isRoutingInProgress) "Считаем…" else "Поехать",
                            style = theme.typography.buttonLabel.textStyle,
                            color = if (startEnabled) theme.colors.inkOnAccent else theme.colors.inkTertiary,
                            maxLines = 1,
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun SmartLoopPresetRow(
    selectedPreset: LoopDistancePreset,
    onSelectPreset: (LoopDistancePreset) -> Unit,
) {
    val theme = LocalTvTheme.current
    val segmentHeight = theme.metrics.touchMin
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(theme.metrics.radiusMd))
            .background(theme.colors.surfaceElevated)
            .padding(theme.metrics.spacingXs),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
    ) {
        LoopDistancePreset.entries.forEach { preset ->
            val active = preset == selectedPreset
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(segmentHeight)
                    .semantics {
                        role = Role.Tab
                        selected = active
                    },
                shape = RoundedCornerShape(theme.metrics.radiusSm + theme.strongBorder),
                color = if (active) theme.colors.surfaceCard else Color.Transparent,
                shadowElevation = if (active) theme.elevation.cardSubtle.elevation else 0.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(segmentHeight)
                        .clickable { onSelectPreset(preset) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = loopPresetShortLabelRu(preset),
                        style = theme.typography.metricInline.textStyle,
                        color = if (active) theme.colors.inkPrimary else theme.colors.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> SegmentedControlRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val theme = LocalTvTheme.current
    val segmentHeight = theme.metrics.spacing3xl + theme.metrics.spacingXs
    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs)) {
        Text(
            text = label,
            style = theme.typography.captionMetric.textStyle,
            color = theme.colors.inkSecondary,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(theme.metrics.radiusButtonMd),
            color = theme.colors.surfaceSunken,
            border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingXs),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
            ) {
                options.forEach { (value, title) ->
                    val active = value == selected
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(segmentHeight)
                            .semantics {
                                role = Role.Tab
                                this.selected = active
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusBadgeSm + theme.strongBorder),
                        color = if (active) theme.colors.surfaceElevated else Color.Transparent,
                        shadowElevation = if (active && !theme.isDarkAppearance) theme.elevation.cardSubtle.elevation else 0.dp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(segmentHeight)
                                .clickable { onSelect(value) }
                                .padding(horizontal = theme.metrics.spacingXs),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = title,
                                style = theme.typography.captionMetric.textStyle.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) theme.colors.inkPrimary else theme.colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapLayersAndThemeSheet(
    layerVisibility: MapLayerVisibility,
    selectedTheme: AppThemeSelection,
    onUpdateLayerVisibility: ((MapLayerVisibility) -> MapLayerVisibility) -> Unit,
    onSelectTheme: (AppThemeSelection) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val sheetCorner = theme.metrics.radiusSheet

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner, bottomStart = 0.dp, bottomEnd = 0.dp),
        color = theme.colors.surfacePrimary,
        border = if (theme.isDarkAppearance) BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassBorder) else null,
        shadowElevation = if (theme.isDarkAppearance) 0.dp else theme.elevation.dock.elevation,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingLg,
                    top = theme.metrics.spacingSm,
                    bottom = theme.metrics.spacingLg,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = theme.metrics.spacing3xl + theme.metrics.spacingXs, height = theme.metrics.spacingXs)
                    .clip(RoundedCornerShape(theme.metrics.radiusPill))
                    .background(theme.colors.inkTertiary.copy(alpha = 0.35f)),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Слои и вид карты",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Box(
                    modifier = Modifier
                        .size(theme.metrics.touchMin)
                        .clickable(onClick = onClose)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Закрыть слои карты"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(theme.metrics.spacing3xl)
                            .clip(CircleShape)
                            .background(theme.colors.surfaceSunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        TvIconView(icon = TvIcon.Close, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                    }
                }
            }

            TraVerseThemePickerRow(
                selectedTheme = selectedTheme,
                onSelectTheme = onSelectTheme,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(theme.metrics.radiusInnerCard),
                color = theme.colors.surfaceCard,
                border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LayerSwitchRow(
                        leadingIcon = TvIcon.Elevation,
                        title = "Рельеф и высоты",
                        subtitle = "Швейцарская светотень и горизонтали",
                        checked = layerVisibility.showRelief,
                        onCheckedChange = { checked -> onUpdateLayerVisibility { it.copy(showRelief = checked) } },
                    )
                    HorizontalDivider(thickness = theme.hairlineBorder, color = theme.colors.borderSubtle)
                    LayerSwitchRow(
                        leadingIcon = TvIcon.Layers,
                        title = "Объёмные здания",
                        checked = layerVisibility.showBuildings3d,
                        onCheckedChange = { checked -> onUpdateLayerVisibility { it.copy(showBuildings3d = checked) } },
                    )
                    HorizontalDivider(thickness = theme.hairlineBorder, color = theme.colors.borderSubtle)
                    LayerSwitchRow(
                        leadingIcon = TvIcon.Cycleway,
                        title = "Велодорожки",
                        checked = layerVisibility.showCycleways,
                        onCheckedChange = { checked -> onUpdateLayerVisibility { it.copy(showCycleways = checked) } },
                    )
                    HorizontalDivider(thickness = theme.hairlineBorder, color = theme.colors.borderSubtle)
                    LayerSwitchRow(
                        leadingIcon = TvIcon.Hexagon,
                        title = "Туман войны",
                        checked = layerVisibility.showFog,
                        onCheckedChange = { checked -> onUpdateLayerVisibility { it.copy(showFog = checked) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun LayerSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leadingIcon: TvIcon? = null,
    subtitle: String? = null,
) {
    val theme = LocalTvTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = theme.metrics.touchHudSecondary)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier
                    .size(theme.metrics.spacing3xl)
                    .clip(RoundedCornerShape(theme.metrics.radiusBadgeSm))
                    .background(if (checked) theme.colors.accentPrimarySoft else theme.colors.surfaceSunken),
                contentAlignment = Alignment.Center,
            ) {
                TvIconView(
                    icon = leadingIcon,
                    size = theme.metrics.spacingLg,
                    tint = if (checked) theme.colors.accentPrimary else theme.colors.inkSecondary,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
        ) {
            Text(
                text = title,
                style = theme.typography.bodyPrimary.textStyle,
                color = theme.colors.inkPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = theme.colors.inkOnAccent,
                checkedTrackColor = theme.colors.accentPrimary,
                checkedBorderColor = theme.colors.accentPrimary,
                uncheckedThumbColor = theme.colors.inkTertiary,
                uncheckedTrackColor = theme.colors.surfaceSunken,
                uncheckedBorderColor = theme.colors.borderControl,
            ),
        )
    }
}

@Composable
fun MapHomeOfflineScreen(
    atlas: AtlasDisplayProjection,
    quest: QuestDisplayProjection,
    packManager: RegionPackManagerUiState = RegionPackManagerUiState(),
    questExportStatusMessage: String?,
    questExportStatusTone: TvToastTone,
    onBackToOnlineMap: () -> Unit,
    onStartOfflineRide: () -> Unit,
    onExportQuestGpx: () -> Unit,
    onRecenter: () -> Unit,
    onDownloadPack: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onFocusRegionOnMap: (String) -> Unit = {},
    onUpdateSearchQuery: (String) -> Unit = {},
    onDeletePack: (String) -> Unit = {},
    onOpenPaywall: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val view = LocalView.current
    var pendingDeletePack by remember { mutableStateOf<RegionPackItemUiModel?>(null) }
    var collapsedGroupCodes by remember { mutableStateOf(emptySet<String>()) }

    pendingDeletePack?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePack = null },
            title = {
                Text(
                    text = "Удалить карту «${target.displayName}»?",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
            },
            text = {
                Text(
                    text = "Карта (${formatPackSizeMiB(target.sizeMiB)}) будет удалена с телефона. Ваши поездки и открытая территория сохранятся.",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePack = null
                        onDeletePack(target.packId)
                    },
                ) {
                    Text(
                        text = "Удалить",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.accentTimerRed,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePack = null }) {
                    Text(
                        text = "Отмена",
                        style = theme.typography.buttonLabel.textStyle,
                        color = theme.colors.inkSecondary,
                    )
                }
            },
        )
    }

    val isSearchActive = packManager.searchQuery.isNotBlank()
    val useLegacyPacksFallback = !isSearchActive &&
        packManager.downloadedPacks.isEmpty() &&
        packManager.groupedAvailablePacks.isEmpty() &&
        packManager.packs.isNotEmpty()
    val downloadedList = remember(packManager.downloadedPacks, packManager.packs, useLegacyPacksFallback) {
        if (useLegacyPacksFallback) {
            packManager.packs.filter { it.isDownloaded }
        } else {
            packManager.downloadedPacks
        }
    }
    val groupedSections: List<RegionPackGroupSection> = remember(
        packManager.groupedAvailablePacks,
        packManager.packs,
        useLegacyPacksFallback,
    ) {
        if (useLegacyPacksFallback) {
            val available = packManager.packs.filter { !it.isDownloaded }
            available
                .groupBy { it.regionGroup }
                .entries
                .sortedBy { it.key.sortOrder }
                .map { (grp, list) ->
                    RegionPackGroupSection(
                        group = grp,
                        titleRu = grp.displayTitleRu,
                        packs = list,
                    )
                }
        } else {
            packManager.groupedAvailablePacks
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(theme.colors.surfaceBase),
    ) {
        TraVerseSecondaryTopBar(
            parentLabel = "Настройки",
            screenTitle = "Офлайн-карты",
            onBack = onBackToOnlineMap,
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                horizontal = theme.metrics.spacingLg,
                vertical = theme.metrics.spacingMd,
            ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
        ) {
            item(key = "pack_search_bar", contentType = "search_bar") {
                OutlinedTextField(
                    value = packManager.searchQuery,
                    onValueChange = onUpdateSearchQuery,
                    leadingIcon = {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_search),
                            contentDescription = null,
                            modifier = Modifier.size(theme.metrics.spacingXl),
                            tint = theme.colors.inkTertiary,
                        )
                    },
                    trailingIcon = if (packManager.searchQuery.isNotEmpty()) {
                        {
                            Box(
                                modifier = Modifier
                                    .size(theme.metrics.touchMin)
                                    .clickable { onUpdateSearchQuery("") }
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Очистить поиск региона"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                TvIconView(
                                    icon = TvIcon.Close,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.inkSecondary,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    placeholder = {
                        Text(
                            text = "Поиск города, области или округа…",
                            style = theme.typography.bodySecondary.textStyle,
                        )
                    },
                    shape = RoundedCornerShape(theme.metrics.radiusButtonLg),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = theme.colors.surfaceCard,
                        unfocusedContainerColor = theme.colors.surfaceCard,
                        focusedBorderColor = theme.colors.accentPrimary,
                        unfocusedBorderColor = theme.colors.borderSubtle,
                    ),
                    singleLine = true,
                    textStyle = theme.typography.bodyPrimary.textStyle,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (!packManager.isProUnlocked && !packManager.freeLimitBannerMessage.isNullOrBlank()) {
                item(key = "free_limit_banner", contentType = "banner") {
                    Column(verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm)) {
                        TvStatusBanner(
                            title = "Доступен 1 офлайн-регион",
                            message = packManager.freeLimitBannerMessage.orEmpty(),
                            tone = TvStatusBannerTone.Amber,
                        )
                        TvSecondaryButton(
                            title = "Открыть все регионы в Pro",
                            onClick = onOpenPaywall,
                        )
                    }
                }
            }

            if (!packManager.errorMessage.isNullOrBlank()) {
                item(key = "pack_error_toast", contentType = "toast") {
                    TvToast(message = packManager.errorMessage.orEmpty(), tone = TvToastTone.Error)
                }
            }

            if (downloadedList.isNotEmpty()) {
                item(key = "downloaded_section_header", contentType = "section_header") {
                    val totalSizeText = formatPackSizeMiB(
                        packManager.downloadedTotalSizeBytes.takeIf { it > 0L }?.let { it.toDouble() / (1024.0 * 1024.0) }
                            ?: downloadedList.sumOf { it.sizeMiB },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = theme.metrics.spacingXs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "На карте · ${downloadedList.size}",
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkPrimary,
                        )
                        Text(
                            text = totalSizeText,
                            style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = theme.colors.inkSecondary,
                        )
                    }
                }
                items(
                    items = downloadedList,
                    key = { "downloaded:${it.packId}" },
                    contentType = { "downloaded_pack" },
                ) { pack ->
                    DownloadedRegionPackCard(
                        pack = pack,
                        theme = theme,
                        showHomeBadge = !packManager.isProUnlocked && pack.isHomePack,
                        onFocusOnMap = {
                            TvHaptics.perform(view, TvHapticCue.Selection)
                            onFocusRegionOnMap(pack.packId)
                        },
                        onRequestDelete = {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            pendingDeletePack = pack
                        },
                    )
                }
            }

            if (!isSearchActive && packManager.nearbyAvailablePacks.isNotEmpty()) {
                item(key = "nearby_section_header", contentType = "section_header") {
                    Text(
                        text = "Рядом с вами",
                        style = theme.typography.sectionTitle.textStyle,
                        color = theme.colors.inkPrimary,
                        modifier = Modifier.padding(top = theme.metrics.spacingXs),
                    )
                }
                items(
                    items = packManager.nearbyAvailablePacks,
                    key = { "nearby:${it.packId}" },
                    contentType = { "available_pack" },
                ) { pack ->
                    AvailableRegionPackCard(
                        pack = pack,
                        theme = theme,
                        showDistance = true,
                        onDownload = {
                            TvHaptics.perform(view, TvHapticCue.MediumImpact)
                            onDownloadPack(pack.packId)
                        },
                        onCancel = {
                            TvHaptics.perform(view, TvHapticCue.LightImpact)
                            onCancelDownload(pack.packId)
                        },
                    )
                }
            }

            for (section in groupedSections) {
                val groupCode = section.group.code
                val isExpanded = isSearchActive || groupCode !in collapsedGroupCodes
                item(key = "group_hdr:$groupCode", contentType = "group_header") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = theme.metrics.touchMin)
                            .semantics {
                                role = Role.Button
                                contentDescription = "${section.titleRu}: регионов ${section.packs.size}"
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusMd),
                        color = theme.colors.surfaceSunken,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = theme.metrics.touchMin)
                                .clickable {
                                    TvHaptics.perform(view, TvHapticCue.Selection)
                                    collapsedGroupCodes = if (groupCode in collapsedGroupCodes) {
                                        collapsedGroupCodes - groupCode
                                    } else {
                                        collapsedGroupCodes + groupCode
                                    }
                                }
                                .padding(horizontal = theme.metrics.spacingMd, vertical = theme.metrics.spacingSm),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = section.titleRu,
                                style = theme.typography.sectionTitle.textStyle,
                                color = theme.colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(theme.metrics.radiusPill),
                                    color = theme.colors.surfaceCard,
                                ) {
                                    Text(
                                        text = section.packs.size.toString(),
                                        style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                        color = theme.colors.inkSecondary,
                                        modifier = Modifier.padding(
                                            horizontal = theme.metrics.spacingSm,
                                            vertical = theme.strongBorder,
                                        ),
                                    )
                                }
                                TvIconView(
                                    icon = TvIcon.ChevronForward,
                                    size = theme.metrics.spacingLg,
                                    tint = theme.colors.inkSecondary,
                                    modifier = Modifier.graphicsLayer {
                                        rotationZ = if (isExpanded) 90f else 0f
                                    },
                                )
                            }
                        }
                    }
                }
                if (isExpanded) {
                    items(
                        items = section.packs,
                        key = { "avail:$groupCode:${it.packId}" },
                        contentType = { "available_pack" },
                    ) { pack ->
                        AvailableRegionPackCard(
                            pack = pack,
                            theme = theme,
                            showDistance = false,
                            onDownload = {
                                TvHaptics.perform(view, TvHapticCue.MediumImpact)
                                onDownloadPack(pack.packId)
                            },
                            onCancel = {
                                TvHaptics.perform(view, TvHapticCue.LightImpact)
                                onCancelDownload(pack.packId)
                            },
                        )
                    }
                }
            }

            if (isSearchActive && downloadedList.isEmpty() && groupedSections.isEmpty()) {
                item(key = "empty_search_state", contentType = "empty_state") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(theme.metrics.radiusLg),
                        color = theme.colors.surfaceCard,
                    ) {
                        Text(
                            text = "По запросу «${packManager.searchQuery}» регионы не найдены",
                            style = theme.typography.bodySecondary.textStyle,
                            color = theme.colors.inkSecondary,
                            modifier = Modifier.padding(theme.metrics.spacingLg),
                        )
                    }
                }
            }

            if (packManager.packs.isEmpty() && !isSearchActive) {
                item(key = "fallback_single_row", contentType = "fallback") {
                    TvDownloadRowCard(
                        title = atlas.activePackName,
                        subtitle = atlas.activePackSummary,
                        actionLabel = if (atlas.activePackSizeMb > 0) "На карте" else "Нет",
                        state = if (atlas.activePackSizeMb > 0) TvDownloadRowState.Installed else TvDownloadRowState.Default,
                        onActionClick = onRecenter,
                    )
                }
            }

            if (!questExportStatusMessage.isNullOrBlank()) {
                item(key = "quest_export_toast", contentType = "toast") {
                    TvToast(message = questExportStatusMessage, tone = questExportStatusTone)
                }
            }
        }
    }
}

@Composable
private fun DownloadedRegionPackCard(
    pack: RegionPackItemUiModel,
    theme: TvTheme,
    showHomeBadge: Boolean,
    onFocusOnMap: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val sizeText = formatPackSizeMiB(pack.sizeMiB)
    val pctPart = if (pack.totalRideableHexCount > 0L) {
        " · открыто ${TraVerseUiProjector.formatDecimalCommaRu((pack.unlockedFraction * 100.0).coerceIn(0.0, 100.0), 1)}%"
    } else {
        ""
    }
    val homePart = if (showHomeBadge) " · Основной" else ""

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                role = Role.Button
                contentDescription = "Показать ${pack.displayName} на карте"
            },
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onFocusOnMap)
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingSm,
                    top = theme.metrics.spacingMd,
                    bottom = theme.metrics.spacingMd,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = pack.displayName,
                            style = theme.typography.sectionTitle.textStyle,
                            color = theme.colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = RoundedCornerShape(theme.metrics.radiusPill),
                            color = theme.colors.statusOkSoft,
                        ) {
                            Text(
                                text = "На карте",
                                style = theme.typography.captionMetric.textStyle.copy(fontWeight = FontWeight.SemiBold),
                                color = theme.colors.statusOk,
                                modifier = Modifier.padding(
                                    horizontal = theme.metrics.spacingSm,
                                    vertical = theme.strongBorder,
                                ),
                            )
                        }
                    }
                    Text(
                        text = "$sizeText$pctPart$homePart",
                        style = theme.typography.bodySecondary.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(theme.metrics.touchMin)
                        .clip(CircleShape)
                        .clickable(onClick = onRequestDelete)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Удалить карту ${pack.displayName}"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    TvIconView(
                        icon = TvIcon.Trash,
                        size = theme.metrics.spacingLg,
                        tint = theme.colors.inkSecondary,
                    )
                }
            }
            if (!pack.coveredByPackName.isNullOrBlank()) {
                Text(
                    text = "Входит в «${pack.coveredByPackName}» — можно удалить для экономии места",
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkTertiary,
                    modifier = Modifier.padding(end = theme.metrics.spacingMd),
                )
            }
        }
    }
}

@Composable
private fun AvailableRegionPackCard(
    pack: RegionPackItemUiModel,
    theme: TvTheme,
    showDistance: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    val sizeText = formatPackSizeMiB(pack.sizeMiB)
    val distPart = if (showDistance && pack.distanceFromReferenceKm != null && pack.distanceFromReferenceKm!!.isFinite()) {
        val km = pack.distanceFromReferenceKm!!.roundToInt()
        if (km <= 1) " · рядом" else " · ~$km км"
    } else {
        ""
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(theme.metrics.radiusLg),
        color = theme.colors.surfaceCard,
        border = BorderStroke(theme.hairlineBorder, theme.colors.borderSubtle),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = theme.metrics.spacingLg,
                    end = theme.metrics.spacingMd,
                    top = theme.metrics.spacingMd,
                    bottom = theme.metrics.spacingMd,
                ),
            verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = theme.metrics.spacingSm),
                    verticalArrangement = Arrangement.spacedBy(theme.hairlineBorder),
                ) {
                    Text(
                        text = pack.displayName,
                        style = theme.typography.bodyPrimary.textStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = theme.colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$sizeText$distPart",
                        style = theme.typography.captionMetric.textStyle,
                        color = theme.colors.inkSecondary,
                        maxLines = 1,
                    )
                }

                if (pack.isDownloading) {
                    TraVerseCompactChipButton(label = "Отменить", onClick = onCancel)
                } else {
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minWidth = theme.metrics.touchMin, minHeight = theme.metrics.touchMin)
                            .semantics {
                                role = Role.Button
                                contentDescription = "Скачать карту ${pack.displayName} ($sizeText)"
                            },
                        shape = RoundedCornerShape(theme.metrics.radiusPill),
                        color = theme.colors.accentPrimarySoft,
                    ) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = theme.metrics.touchMin)
                                .clickable(onClick = onDownload)
                                .padding(horizontal = theme.metrics.spacingMd),
                            horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingXs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvIconView(
                                icon = TvIcon.DownloadOffline,
                                size = theme.metrics.spacingLg,
                                tint = theme.colors.accentPrimary,
                            )
                            Text(
                                text = "Скачать",
                                style = theme.typography.buttonLabel.textStyle,
                                color = theme.colors.accentPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (pack.isDownloading) {
                val pct = (pack.downloadFraction * 100.0).roundToInt().coerceIn(0, 100)
                LinearProgressIndicator(
                    progress = { pack.downloadFraction.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = theme.colors.accentPrimary,
                    trackColor = theme.colors.surfaceElevated,
                )
                Text(
                    text = "Загружается · $pct%",
                    style = theme.typography.captionMetric.textStyle,
                    color = theme.colors.inkSecondary,
                )
            }
        }
    }
}

private fun formatPackSizeMiB(sizeMiB: Double): String {
    if (!sizeMiB.isFinite() || sizeMiB <= 0.0) return "—"
    return if (sizeMiB >= 10.0) {
        "${sizeMiB.roundToInt()} МБ"
    } else {
        String.format(Locale.US, "%.1f МБ", sizeMiB).replace('.', ',')
    }
}

@Composable
fun MapHomeColdStartFogScreen(
    quest: QuestDisplayProjection,
    onStartFirstQuestRide: () -> Unit,
    onOpenImport: () -> Unit,
    onBuildFirstQuest: () -> Unit,
    onOpenDefaultMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val cardCorner = theme.metrics.radiusXl + theme.metrics.spacingXs

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        AtlasMapBackdrop(style = AtlasBackdropStyle.COLD_START_FOG)

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingLg),
            shape = RoundedCornerShape(cardCorner),
            color = theme.colors.surfaceGlass,
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
            shadowElevation = theme.elevation.dock.elevation,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacing2xl),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Text(
                    text = "Карта ждёт первой поездки",
                    style = theme.typography.titleScreen.textStyle,
                    color = theme.colors.inkPrimary,
                )
                Text(
                    text = "Выезжайте прямо от дома или импортируйте прошлые треки, чтобы открыть знакомые маршруты.",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkSecondary,
                )
                TvPrimaryButton(
                    title = "Открыть карту",
                    onClick = onOpenDefaultMap,
                )
                TvSecondaryButton(
                    title = "Импортировать поездки",
                    onClick = onOpenImport,
                )
            }
        }
    }
}

@Composable
fun MapReliefModeToggleScreen(
    quest: QuestDisplayProjection,
    onSwitchToAtlas: () -> Unit,
    onStartReliefRide: () -> Unit,
    onRecenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalTvTheme.current
    val cardCorner = theme.metrics.radiusXl + theme.metrics.spacingXs

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.mapFog.ground),
    ) {
        AtlasMapBackdrop(style = AtlasBackdropStyle.RELIEF_HILLSHADE)

        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = theme.metrics.spacingMd),
            shape = RoundedCornerShape(theme.metrics.radiusPill),
            color = theme.colors.surfaceGlass,
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
        ) {
            Row(
                modifier = Modifier
                    .clickable(onClick = onSwitchToAtlas)
                    .padding(horizontal = theme.metrics.spacingLg, vertical = theme.metrics.spacingSm),
                horizontalArrangement = Arrangement.spacedBy(theme.metrics.spacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIconView(icon = TvIcon.Back, size = theme.metrics.spacingLg, tint = theme.colors.inkPrimary)
                Text(
                    text = "Рельеф и высоты",
                    style = theme.typography.bodySecondary.textStyle,
                    color = theme.colors.inkPrimary,
                )
            }
        }

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding(),
            shape = RoundedCornerShape(topStart = cardCorner, topEnd = cardCorner, bottomStart = 0.dp, bottomEnd = 0.dp),
            color = theme.colors.surfaceGlass,
            border = BorderStroke(theme.hairlineBorder, theme.colors.surfaceGlassStroke),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(theme.metrics.spacingLg),
                verticalArrangement = Arrangement.spacedBy(theme.metrics.spacingMd),
            ) {
                Text(
                    text = "Профиль высот",
                    style = theme.typography.sectionTitle.textStyle,
                    color = theme.colors.inkPrimary,
                )
                TraVerseElevationChart(
                    peakLabel = if (quest.hasDemData) quest.reliefPeakCleanLabel else "",
                    elevationProfileMeters = quest.elevationProfileMeters,
                )
                TvPrimaryButton(
                    title = "Поехать по маршруту",
                    onClick = onStartReliefRide,
                )
            }
        }
    }
}
