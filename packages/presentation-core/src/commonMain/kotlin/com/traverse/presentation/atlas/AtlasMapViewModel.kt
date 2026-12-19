package com.traverse.presentation.atlas

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.HexTapOutcome
import com.traverse.domain.quest.ManualHexRoutePlanner
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public fun interface RegionPackHexIndexPort {
    public suspend fun countUnlockedHexesInPack(packId: String, unlockedHexIds: Set<HexId>): Int?
}

public class InMemoryRegionPackHexIndex(
    private val rideableHexesByPackId: Map<String, Set<HexId>>,
) : RegionPackHexIndexPort {
    override suspend fun countUnlockedHexesInPack(packId: String, unlockedHexIds: Set<HexId>): Int? {
        val packHexes = rideableHexesByPackId[packId] ?: return null
        return unlockedHexIds.count { it in packHexes }
    }
}

public enum class FogDisplayMode {
    FOG_OF_WAR,
    HEX_GRID,
    CLEAN_MAP,
}

public enum class ManualRouteBuilderStatus {
    LIMIT_REACHED,
    OUTSIDE_REGION_PACK,
    UNRESOLVABLE_COORDINATE,
    NO_ROUTE_TO_EXPORT,
    ROUTE_UNAVAILABLE,
}

public data class AtlasMapUiState(
    val isLoading: Boolean = false,
    val territory: Territory,
    val regionPacks: List<RegionPack> = emptyList(),
    val activeRegionPackId: String? = null,
    val unlockedHexCountByPackId: Map<String, Int> = emptyMap(),
    val fogDisplayMode: FogDisplayMode = FogDisplayMode.FOG_OF_WAR,
    val isFogOverlayVisible: Boolean = true,
    val isOffline: Boolean = false,
    val isRoutingInProgress: Boolean = false,
    val plannedRoute: Route? = null,
    val errorMessage: String? = null,
    val isManualRouteBuilderActive: Boolean = false,
    val selectedRouteHexes: List<SelectedRouteHex> = emptyList(),
    val manualRouteReturnToOrigin: Boolean = false,
    val plannedRouteMetrics: QuestRouteMetrics? = null,
    val activeBikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    val exportedManualRouteGpx: String? = null,
    val manualRouteBuilderStatus: ManualRouteBuilderStatus? = null,
) {
    public val activeRegionPack: RegionPack?
        get() = regionPacks.firstOrNull { it.packId == activeRegionPackId }

    public val activeRegionPackUnlockedHexCount: Int
        get() = activeRegionPackId?.let { unlockedHexCountByPackId[it] } ?: 0

    public val explorationProgressFraction: Double
        get() {
            val totalRideable = activeRegionPack?.totalRideableHexCount ?: 0L
            if (totalRideable <= 0L) return 0.0
            return (activeRegionPackUnlockedHexCount.toDouble() / totalRideable.toDouble()).coerceIn(0.0, 1.0)
        }
}

public sealed interface AtlasMapIntent {
    public data object Load : AtlasMapIntent

    public data object RefreshTerritory : AtlasMapIntent

    public data class SelectRegionPack(val packId: String) : AtlasMapIntent

    public data class SetFogDisplayMode(val mode: FogDisplayMode) : AtlasMapIntent

    public data class ToggleFogOverlay(val visible: Boolean) : AtlasMapIntent

    public data class SetOfflineStatus(val isOffline: Boolean) : AtlasMapIntent

    public data class CalculateRoute(val waypoints: List<GeoCoordinate>) : AtlasMapIntent

    public data object CancelRouteCalculation : AtlasMapIntent

    public data object ClearRoute : AtlasMapIntent

    public data object DismissError : AtlasMapIntent

    public data class SetManualRouteBuilderActive(val active: Boolean) : AtlasMapIntent

    public data object ToggleManualRouteBuilder : AtlasMapIntent

    public data class TapHexForManualRoute(
        val tap: GeoCoordinate,
        val riderOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data class RemoveManualRouteHex(
        val hexId: HexId,
        val riderOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data class ToggleManualRouteLoop(
        val riderOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data object ClearManualRoute : AtlasMapIntent

    public data class ComputeManualRoute(
        val riderOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data class SetActiveBikeProfile(val profile: BikeValhallaProfile) : AtlasMapIntent

    public data class ExportManualRouteGpx(
        val routeName: String? = null,
        val metadataDescription: String? = null,
    ) : AtlasMapIntent
}

public sealed interface AtlasMapEffect {
    public data class RouteComputed(val route: Route) : AtlasMapEffect

    public data object RouteCalculationCancelled : AtlasMapEffect

    public data object RouteUnavailable : AtlasMapEffect
}

public class AtlasMapViewModel(
    private val riderId: UuidV7,
    private val storagePort: StoragePort,
    private val routingEngine: RoutingEnginePort,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
    private val regionPackHexIndex: RegionPackHexIndexPort = RegionPackHexIndexPort { _, _ -> null },
    private val cellResolver: ((GeoCoordinate) -> HexId?)? = null,
    private val hexCenterResolver: ((HexId) -> GeoCoordinate?)? = null,
    private val elevationResolver: ((Double, Double) -> Double?)? = null,
) : StateViewModel<AtlasMapUiState, AtlasMapEffect>(
    initialState = AtlasMapUiState(
        territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
    ),
    scope = scope,
) {
    private var loadJob: Job? = null
    private var territoryGeneration: Long = 0L
    private var routeJob: Job? = null
    private var manualRouteJob: Job? = null
    private var latestRouteRequestId: Long = 0L

    private var lastManualRiderOrigin: GeoCoordinate? = null
    private var lastManualPackBBox: RegionBBox? = null
    private var lastManualRegionName: String? = null

    public fun onIntent(intent: AtlasMapIntent) {
        when (intent) {
            AtlasMapIntent.Load -> loadAtlas()
            AtlasMapIntent.RefreshTerritory -> refreshTerritory()
            is AtlasMapIntent.SelectRegionPack -> selectRegionPack(intent.packId)
            is AtlasMapIntent.SetFogDisplayMode -> updateState { it.copy(fogDisplayMode = intent.mode) }
            is AtlasMapIntent.ToggleFogOverlay -> updateState { it.copy(isFogOverlayVisible = intent.visible) }
            is AtlasMapIntent.SetOfflineStatus -> updateState { it.copy(isOffline = intent.isOffline) }
            is AtlasMapIntent.CalculateRoute -> calculateRoute(intent.waypoints)
            AtlasMapIntent.CancelRouteCalculation -> cancelRouteCalculation()
            AtlasMapIntent.ClearRoute -> clearRoute()
            AtlasMapIntent.DismissError -> updateState {
                it.copy(errorMessage = null, manualRouteBuilderStatus = null)
            }

            is AtlasMapIntent.SetManualRouteBuilderActive -> setManualRouteBuilderActive(intent.active)
            AtlasMapIntent.ToggleManualRouteBuilder ->
                setManualRouteBuilderActive(!currentState.isManualRouteBuilderActive)

            is AtlasMapIntent.TapHexForManualRoute -> tapHexForManualRoute(intent)
            is AtlasMapIntent.RemoveManualRouteHex -> removeManualRouteHex(intent)
            is AtlasMapIntent.ToggleManualRouteLoop -> toggleManualRouteLoop(intent)
            AtlasMapIntent.ClearManualRoute -> clearManualRoute()
            is AtlasMapIntent.ComputeManualRoute -> computeManualRoute(intent)
            is AtlasMapIntent.SetActiveBikeProfile -> setActiveBikeProfile(intent.profile)
            is AtlasMapIntent.ExportManualRouteGpx ->
                exportManualRouteGpx(intent.routeName, intent.metadataDescription)
        }
    }

    private fun loadAtlas() {
        loadJob?.cancel()
        val generation = ++territoryGeneration
        loadJob = viewModelScope.launch {
            updateState { it.copy(isLoading = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val hexes = storagePort.getLiveUnlockedHexes()
                    val packs = storagePort.getAllRegionPacks()
                    val unlockedIds = hexes.mapTo(LinkedHashSet()) { it.id }
                    val countsByPack = computeUnlockedCountsByPack(packs, unlockedIds)
                    Triple(hexes, packs, countsByPack)
                }
                if (generation != territoryGeneration) return@launch
                result.fold(
                    onSuccess = { (hexes, packs, countsByPack) ->
                        updateState { current ->
                            val resolvedPackId = current.activeRegionPackId
                                ?.takeIf { id -> packs.any { it.packId == id } }
                                ?: packs.firstOrNull { it.isHomePack }?.packId
                                ?: packs.firstOrNull { it.isDownloaded }?.packId
                                ?: packs.firstOrNull()?.packId
                            current.copy(
                                territory = Territory(riderId = riderId, unlockedHexes = hexes),
                                regionPacks = packs,
                                activeRegionPackId = resolvedPackId,
                                unlockedHexCountByPackId = countsByPack,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to load Atlas"))
                        }
                    },
                )
            } finally {
                if (generation == territoryGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun refreshTerritory() {
        loadJob?.cancel()
        val generation = ++territoryGeneration
        loadJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val hexes = storagePort.getLiveUnlockedHexes()
                    val packs = currentState.regionPacks.ifEmpty { storagePort.getAllRegionPacks() }
                    val unlockedIds = hexes.mapTo(LinkedHashSet()) { it.id }
                    val countsByPack = computeUnlockedCountsByPack(packs, unlockedIds)
                    Triple(hexes, packs, countsByPack)
                }
                if (generation != territoryGeneration) return@launch
                result.fold(
                    onSuccess = { (hexes, packs, countsByPack) ->
                        updateState { current ->
                            val resolvedPacks = current.regionPacks.ifEmpty { packs }
                            val resolvedPackId = current.activeRegionPackId
                                ?.takeIf { id -> resolvedPacks.any { it.packId == id } }
                                ?: resolvedPacks.firstOrNull { it.isHomePack }?.packId
                                ?: resolvedPacks.firstOrNull { it.isDownloaded }?.packId
                                ?: resolvedPacks.firstOrNull()?.packId
                            current.copy(
                                territory = Territory(riderId = riderId, unlockedHexes = hexes),
                                regionPacks = resolvedPacks,
                                activeRegionPackId = resolvedPackId,
                                unlockedHexCountByPackId = countsByPack,
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to refresh Territory"))
                        }
                    },
                )
            } finally {
                if (generation == territoryGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private suspend fun computeUnlockedCountsByPack(
        packs: List<RegionPack>,
        unlockedHexIds: Set<HexId>,
    ): Map<String, Int> {
        // INVARIANT: intersect global unlocked Hexes with each pack's rideable index so cross-region Hexes never inflate another pack's progress.
        val counts = linkedMapOf<String, Int>()
        for (pack in packs) {
            val count = regionPackHexIndex.countUnlockedHexesInPack(pack.packId, unlockedHexIds)
            if (count != null) {
                counts[pack.packId] = count.coerceAtLeast(0)
            }
        }
        return counts
    }

    private fun selectRegionPack(packId: String) {
        val pack = currentState.regionPacks.firstOrNull { it.packId == packId }
        if (pack == null) {
            updateState { it.copy(errorMessage = "Region Pack not found") }
            return
        }
        if (currentState.isOffline && !pack.isDownloaded) {
            updateState { it.copy(errorMessage = "Region Pack is not downloaded for offline use") }
            return
        }
        updateState { it.copy(activeRegionPackId = pack.packId, errorMessage = null) }
    }

    private fun calculateRoute(waypoints: List<GeoCoordinate>) {
        if (waypoints.size < 2) {
            updateState { it.copy(errorMessage = "At least two waypoints are required for a Route") }
            return
        }
        routeJob?.cancel()
        manualRouteJob?.cancel()
        manualRouteJob = null
        lastManualRiderOrigin = null
        lastManualPackBBox = null
        lastManualRegionName = null
        val requestId = ++latestRouteRequestId
        updateState {
            it.copy(
                isManualRouteBuilderActive = false,
                selectedRouteHexes = emptyList(),
                manualRouteReturnToOrigin = false,
                plannedRoute = null,
                plannedRouteMetrics = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }
        routeJob = viewModelScope.launch {
            updateState {
                it.copy(
                    isRoutingInProgress = true,
                    errorMessage = null,
                )
            }
            try {
                val result = runCancellableCatching { routingEngine.computeRoute(waypoints) }
                if (requestId != latestRouteRequestId) return@launch
                result.fold(
                    onSuccess = { route ->
                        if (route != null) {
                            updateState { it.copy(plannedRoute = route, errorMessage = null) }
                            emitEffect(AtlasMapEffect.RouteComputed(route))
                        } else {
                            updateState { it.copy(plannedRoute = null, errorMessage = "Offline Route unavailable") }
                            emitEffect(AtlasMapEffect.RouteUnavailable)
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                plannedRoute = null,
                                errorMessage = scrubError(redactor, error, "Route calculation failed"),
                            )
                        }
                    },
                )
            } finally {
                if (requestId == latestRouteRequestId) {
                    updateState { it.copy(isRoutingInProgress = false) }
                }
            }
        }
    }

    private fun cancelRouteCalculation() {
        val hasActiveRoute = routeJob?.isActive == true
        val hasActiveManual = manualRouteJob?.isActive == true
        if (!hasActiveRoute && !hasActiveManual) return
        // WHY: bump requestId before cancel so a concurrently resuming coroutine cannot publish stale state.
        latestRouteRequestId++
        routeJob?.cancel()
        manualRouteJob?.cancel()
        routeJob = null
        manualRouteJob = null
        updateState { it.copy(isRoutingInProgress = false) }
        tryEmitEffect(AtlasMapEffect.RouteCalculationCancelled)
    }

    private fun clearRoute() {
        latestRouteRequestId++
        routeJob?.cancel()
        manualRouteJob?.cancel()
        routeJob = null
        manualRouteJob = null
        updateState {
            it.copy(
                plannedRoute = null,
                plannedRouteMetrics = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                isRoutingInProgress = false,
            )
        }
    }

    private fun setManualRouteBuilderActive(active: Boolean) {
        if (active) {
            updateState {
                it.copy(
                    isManualRouteBuilderActive = true,
                    manualRouteBuilderStatus = null,
                    errorMessage = null,
                )
            }
            return
        }

        if (currentState.plannedRoute != null) {
            updateState {
                it.copy(
                    isManualRouteBuilderActive = false,
                    manualRouteBuilderStatus = null,
                )
            }
        } else {
            cancelAllRouteJobs()
            lastManualRiderOrigin = null
            lastManualPackBBox = null
            lastManualRegionName = null
            updateState {
                it.copy(
                    isManualRouteBuilderActive = false,
                    selectedRouteHexes = emptyList(),
                    manualRouteReturnToOrigin = false,
                    plannedRouteMetrics = null,
                    exportedManualRouteGpx = null,
                    manualRouteBuilderStatus = null,
                    isRoutingInProgress = false,
                )
            }
        }
    }

    private fun tapHexForManualRoute(intent: AtlasMapIntent.TapHexForManualRoute) {
        lastManualRiderOrigin = intent.riderOrigin
        lastManualPackBBox = intent.packBBox
        lastManualRegionName = intent.regionName

        val resolver = cellResolver
        val centerResolver = hexCenterResolver
        if (resolver == null || centerResolver == null) {
            updateState {
                it.copy(
                    manualRouteBuilderStatus = ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE,
                    errorMessage = "Не удалось определить гекс по координате",
                )
            }
            return
        }

        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
        when (
            val outcome = ManualHexRoutePlanner.toggleHexAtCoordinate(
                tap = intent.tap,
                current = currentState.selectedRouteHexes,
                unlockedHexIds = unlockedHexIds,
                activePackBBox = intent.packBBox,
                cellResolver = resolver,
                centerResolver = centerResolver,
            )
        ) {
            is HexTapOutcome.Updated -> {
                updateState {
                    it.copy(
                        selectedRouteHexes = outcome.selected,
                        plannedRoute = null,
                        plannedRouteMetrics = null,
                        exportedManualRouteGpx = null,
                        manualRouteBuilderStatus = null,
                        errorMessage = null,
                    )
                }
                if (outcome.selected.isEmpty()) {
                    cancelAllRouteJobs()
                    updateState {
                        it.copy(
                            plannedRoute = null,
                            plannedRouteMetrics = null,
                            exportedManualRouteGpx = null,
                            isRoutingInProgress = false,
                        )
                    }
                } else {
                    launchManualRouteComputation(
                        selected = outcome.selected,
                        returnToOrigin = currentState.manualRouteReturnToOrigin,
                        profile = currentState.activeBikeProfile,
                        riderOrigin = intent.riderOrigin,
                        packBBox = intent.packBBox,
                        regionName = intent.regionName,
                    )
                }
            }

            is HexTapOutcome.LimitReached -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.LIMIT_REACHED,
                        errorMessage = "Можно выбрать не более ${outcome.maxHexes} гексов для маршрута",
                    )
                }
            }

            HexTapOutcome.OutsideRegionPack -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.OUTSIDE_REGION_PACK,
                        errorMessage = "Точка вне границ активного Region Pack",
                    )
                }
            }

            HexTapOutcome.UnresolvableCoordinate -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE,
                        errorMessage = "Не удалось определить гекс по координате",
                    )
                }
            }
        }
    }

    private fun removeManualRouteHex(intent: AtlasMapIntent.RemoveManualRouteHex) {
        val current = currentState.selectedRouteHexes
        if (current.none { it.hexId == intent.hexId }) return

        val (origin, bbox, regionName) = resolveManualContext(
            riderOrigin = intent.riderOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        val updated = current.filterNot { it.hexId == intent.hexId }
        updateState {
            it.copy(
                selectedRouteHexes = updated,
                plannedRoute = null,
                plannedRouteMetrics = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }
        if (updated.isEmpty()) {
            cancelAllRouteJobs()
            updateState {
                it.copy(
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    exportedManualRouteGpx = null,
                    isRoutingInProgress = false,
                )
            }
        } else {
            launchManualRouteComputation(
                selected = updated,
                returnToOrigin = currentState.manualRouteReturnToOrigin,
                profile = currentState.activeBikeProfile,
                riderOrigin = origin,
                packBBox = bbox,
                regionName = regionName,
            )
        }
    }

    private fun toggleManualRouteLoop(intent: AtlasMapIntent.ToggleManualRouteLoop) {
        val (origin, bbox, regionName) = resolveManualContext(
            riderOrigin = intent.riderOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        val nextReturnToOrigin = !currentState.manualRouteReturnToOrigin
        val selected = currentState.selectedRouteHexes
        updateState {
            it.copy(
                manualRouteReturnToOrigin = nextReturnToOrigin,
                plannedRoute = if (selected.isNotEmpty()) null else it.plannedRoute,
                plannedRouteMetrics = if (selected.isNotEmpty()) null else it.plannedRouteMetrics,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
            )
        }
        if (selected.isNotEmpty()) {
            launchManualRouteComputation(
                selected = selected,
                returnToOrigin = nextReturnToOrigin,
                profile = currentState.activeBikeProfile,
                riderOrigin = origin,
                packBBox = bbox,
                regionName = regionName,
            )
        }
    }

    private fun clearManualRoute() {
        cancelAllRouteJobs()
        lastManualRiderOrigin = null
        lastManualPackBBox = null
        lastManualRegionName = null
        updateState {
            it.copy(
                selectedRouteHexes = emptyList(),
                manualRouteReturnToOrigin = false,
                plannedRoute = null,
                plannedRouteMetrics = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                isRoutingInProgress = false,
                errorMessage = null,
            )
        }
    }

    private fun computeManualRoute(intent: AtlasMapIntent.ComputeManualRoute) {
        val (origin, bbox, regionName) = resolveManualContext(
            riderOrigin = intent.riderOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        val selected = currentState.selectedRouteHexes
        if (selected.isEmpty()) {
            cancelAllRouteJobs()
            updateState {
                it.copy(
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    exportedManualRouteGpx = null,
                    isRoutingInProgress = false,
                    manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                    errorMessage = "Выберите от 1 до ${ManualHexRoutePlanner.MAX_SELECTED_HEXES} гексов",
                )
            }
            return
        }
        launchManualRouteComputation(
            selected = selected,
            returnToOrigin = currentState.manualRouteReturnToOrigin,
            profile = currentState.activeBikeProfile,
            riderOrigin = origin,
            packBBox = bbox,
            regionName = regionName,
        )
    }

    private fun setActiveBikeProfile(profile: BikeValhallaProfile) {
        val previous = currentState.activeBikeProfile
        if (previous == profile) return
        val selected = currentState.selectedRouteHexes
        updateState {
            it.copy(
                activeBikeProfile = profile,
                plannedRoute = if (selected.isNotEmpty()) null else it.plannedRoute,
                plannedRouteMetrics = if (selected.isNotEmpty()) null else it.plannedRouteMetrics,
                exportedManualRouteGpx = null,
            )
        }
        if (selected.isNotEmpty()) {
            launchManualRouteComputation(
                selected = selected,
                returnToOrigin = currentState.manualRouteReturnToOrigin,
                profile = profile,
                riderOrigin = lastManualRiderOrigin,
                packBBox = lastManualPackBBox,
                regionName = lastManualRegionName,
            )
        }
    }

    private fun exportManualRouteGpx(routeName: String?, metadataDescription: String?) {
        val state = currentState
        val route = state.plannedRoute
        if (route == null) {
            updateState {
                it.copy(
                    exportedManualRouteGpx = null,
                    manualRouteBuilderStatus = ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT,
                    errorMessage = "Сначала постройте маршрут для экспорта в GPX",
                )
            }
            return
        }

        val resolvedName = routeName?.trim()?.takeIf { it.isNotEmpty() }
            ?: state.plannedRouteMetrics?.questTitle
            ?: route.name

        val gpxResult = runCancellableCatching {
            PlannedRouteGpxSerializer.serialize(
                route = route,
                selectedHexes = state.selectedRouteHexes,
                routeName = resolvedName,
                metadataDescription = metadataDescription,
                elevationResolver = elevationResolver,
            )
        }
        gpxResult.fold(
            onSuccess = { gpxXml ->
                updateState {
                    it.copy(
                        exportedManualRouteGpx = gpxXml,
                        manualRouteBuilderStatus = null,
                        errorMessage = null,
                    )
                }
            },
            onFailure = { error ->
                updateState {
                    it.copy(
                        exportedManualRouteGpx = null,
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.NO_ROUTE_TO_EXPORT,
                        errorMessage = scrubError(redactor, error, "Не удалось сформировать GPX"),
                    )
                }
            },
        )
    }

    private fun launchManualRouteComputation(
        selected: List<SelectedRouteHex>,
        returnToOrigin: Boolean,
        profile: BikeValhallaProfile,
        riderOrigin: GeoCoordinate?,
        packBBox: RegionBBox?,
        regionName: String?,
    ) {
        val waypoints = ManualHexRoutePlanner.buildValhallaWaypoints(
            selected = selected,
            riderOrigin = riderOrigin,
            activePackBBox = packBBox,
            returnToOrigin = returnToOrigin,
        )
        if (waypoints.size < 2) {
            cancelAllRouteJobs()
            updateState {
                it.copy(
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    exportedManualRouteGpx = null,
                    isRoutingInProgress = false,
                    manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                    errorMessage = "Недостаточно точек для построения маршрута",
                )
            }
            tryEmitEffect(AtlasMapEffect.RouteUnavailable)
            return
        }

        routeJob?.cancel()
        routeJob = null
        manualRouteJob?.cancel()
        val requestId = ++latestRouteRequestId
        val resolvedRegionName = regionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: currentState.activeRegionPack?.name
            ?: "Атлас"
        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }

        updateState {
            it.copy(
                plannedRoute = null,
                plannedRouteMetrics = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }

        manualRouteJob = viewModelScope.launch {
            updateState {
                it.copy(
                    isRoutingInProgress = true,
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    exportedManualRouteGpx = null,
                    manualRouteBuilderStatus = null,
                    errorMessage = null,
                )
            }
            try {
                val result = runCancellableCatching {
                    val route = routingEngine.computeRouteForProfile(waypoints, profile) ?: return@runCancellableCatching null
                    val metrics = ManualHexRoutePlanner.computeMetrics(
                        route = route,
                        selectedHexes = selected,
                        alreadyUnlockedHexIds = unlockedHexIds,
                        cellResolver = cellResolver,
                        elevationResolver = elevationResolver,
                        profile = profile,
                        regionName = resolvedRegionName,
                        returnToOrigin = returnToOrigin,
                    )
                    route to metrics
                }
                if (requestId != latestRouteRequestId) return@launch
                result.fold(
                    onSuccess = { computed ->
                        if (computed != null) {
                            val (route, metrics) = computed
                            updateState {
                                it.copy(
                                    plannedRoute = route,
                                    plannedRouteMetrics = metrics,
                                    manualRouteBuilderStatus = null,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(route))
                        } else {
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedRouteMetrics = null,
                                    manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                                    errorMessage = "Offline Route unavailable",
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteUnavailable)
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                plannedRoute = null,
                                plannedRouteMetrics = null,
                                exportedManualRouteGpx = null,
                                manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                                errorMessage = scrubError(redactor, error, "Route calculation failed"),
                            )
                        }
                    },
                )
            } finally {
                if (requestId == latestRouteRequestId) {
                    updateState { it.copy(isRoutingInProgress = false) }
                }
            }
        }
    }

    private fun resolveManualContext(
        riderOrigin: GeoCoordinate?,
        packBBox: RegionBBox?,
        regionName: String?,
    ): Triple<GeoCoordinate?, RegionBBox?, String?> {
        val hasExplicitContext = riderOrigin != null || packBBox != null || regionName != null
        if (!hasExplicitContext) {
            return Triple(lastManualRiderOrigin, lastManualPackBBox, lastManualRegionName)
        }
        val resolvedBBox = packBBox ?: lastManualPackBBox
        val resolvedRegionName = regionName ?: lastManualRegionName
        val resolvedOrigin = if (packBBox != null) riderOrigin else (riderOrigin ?: lastManualRiderOrigin)
        lastManualRiderOrigin = resolvedOrigin
        lastManualPackBBox = resolvedBBox
        lastManualRegionName = resolvedRegionName
        return Triple(resolvedOrigin, resolvedBBox, resolvedRegionName)
    }

    private fun cancelAllRouteJobs() {
        latestRouteRequestId++
        routeJob?.cancel()
        manualRouteJob?.cancel()
        routeJob = null
        manualRouteJob = null
    }
}
