package com.traverse.presentation.atlas

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.QuestAccessDecision
import com.traverse.domain.entitlements.QuestDenialReason
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.ExactWaypointRoutePlanner
import com.traverse.domain.quest.FogLoopStrategy
import com.traverse.domain.quest.HexTapOutcome
import com.traverse.domain.quest.LoopDistancePreset
import com.traverse.domain.quest.ManualHexRoutePlanner
import com.traverse.domain.quest.PlannedRouteGpxSerializer
import com.traverse.domain.quest.PlannedWaypoint
import com.traverse.domain.quest.QuestRouteMetrics
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RideableHexSnapshot
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.quest.SmartFogLoopGenerator
import com.traverse.domain.quest.WaypointEditOutcome
import com.traverse.domain.quest.WaypointUndoStack
import com.traverse.domain.territory.HexNeighborResolver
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
    val exactWaypoints: List<PlannedWaypoint> = emptyList(),
    val canUndoWaypoint: Boolean = false,
    val exactRouteReturnToOrigin: Boolean = false,
    val routingPreferences: RoutingPreferences = RoutingPreferences.DEFAULT,
    val predictedNewHexIds: Set<HexId> = emptySet(),
    val isExactRouteBuilderActive: Boolean = false,
    val smartLoopPreset: LoopDistancePreset = LoopDistancePreset.SHORT_15_KM,
    val smartLoopStrategy: FogLoopStrategy = FogLoopStrategy.MAX_NEW_HEXES,
    val smartLoopVariantIndex: Int = 0,
    val smartLoopSectorTitleRu: String? = null,
    val remainingFreeSmartQuests: Int? = null,
    val smartLoopPaywallRequired: Boolean = false,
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

    public data object EnterExactRouteBuilder : AtlasMapIntent

    public data object ExitExactRouteBuilder : AtlasMapIntent

    public data class TapMapForExactWaypoint(
        val coordinate: GeoCoordinate,
        val hitRadiusMeters: Double = ExactWaypointRoutePlanner.DEFAULT_HIT_RADIUS_METERS,
        val riderOrigin: GeoCoordinate? = null,
        val viewportOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
        val label: String? = null,
    ) : AtlasMapIntent

    public data class MoveExactWaypoint(
        val id: UuidV7,
        val coordinate: GeoCoordinate,
        val riderOrigin: GeoCoordinate? = null,
        val viewportOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data class RemoveExactWaypoint(
        val id: UuidV7,
        val riderOrigin: GeoCoordinate? = null,
        val viewportOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data object UndoExactWaypoint : AtlasMapIntent

    public data object ToggleExactRouteReturnToOrigin : AtlasMapIntent

    public data object ClearExactRoute : AtlasMapIntent

    public data class SetRoutingPreferences(val preferences: RoutingPreferences) : AtlasMapIntent

    public data class SetSmartLoopPreset(val preset: LoopDistancePreset) : AtlasMapIntent

    public data class SetSmartLoopStrategy(val strategy: FogLoopStrategy) : AtlasMapIntent

    public data class GenerateSmartFogLoop(
        val shuffleNextSector: Boolean = false,
        val riderOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
        val isOnboardingFirstQuest: Boolean = false,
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
    private val rideableHexSnapshotProvider: (suspend (String) -> RideableHexSnapshot?)? = null,
    private val neighborResolver: HexNeighborResolver? = null,
    private val entitlementEngine: EntitlementEngine? = null,
    private val clock: Clock = Clock { 0L },
    private val waypointIdGenerator: (() -> UuidV7)? = null,
) : StateViewModel<AtlasMapUiState, AtlasMapEffect>(
    initialState = AtlasMapUiState(
        territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
    ),
    scope = scope,
) {
    private val fallbackUuidGenerator = UuidV7Generator(clock)

    private var loadJob: Job? = null
    private var territoryGeneration: Long = 0L
    private var routeJob: Job? = null
    private var manualRouteJob: Job? = null
    private var exactRouteJob: Job? = null
    private var smartLoopJob: Job? = null
    private var latestRouteRequestId: Long = 0L

    private var lastManualRiderOrigin: GeoCoordinate? = null
    private var lastManualPackBBox: RegionBBox? = null
    private var lastManualRegionName: String? = null

    private var exactUndoStack: WaypointUndoStack = WaypointUndoStack.EMPTY
    private var lastExactRiderOrigin: GeoCoordinate? = null
    private var lastExactViewportOrigin: GeoCoordinate? = null
    private var lastExactPackBBox: RegionBBox? = null
    private var lastExactRegionName: String? = null

    private data class ExactRouteContext(
        val riderOrigin: GeoCoordinate?,
        val viewportOrigin: GeoCoordinate?,
        val packBBox: RegionBBox?,
        val regionName: String?,
    )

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
                it.copy(
                    errorMessage = null,
                    manualRouteBuilderStatus = null,
                    smartLoopPaywallRequired = false,
                )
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

            AtlasMapIntent.EnterExactRouteBuilder -> enterExactRouteBuilder()
            AtlasMapIntent.ExitExactRouteBuilder -> exitExactRouteBuilder()
            is AtlasMapIntent.TapMapForExactWaypoint -> tapMapForExactWaypoint(intent)
            is AtlasMapIntent.MoveExactWaypoint -> moveExactWaypoint(intent)
            is AtlasMapIntent.RemoveExactWaypoint -> removeExactWaypoint(intent)
            AtlasMapIntent.UndoExactWaypoint -> undoExactWaypoint()
            AtlasMapIntent.ToggleExactRouteReturnToOrigin -> toggleExactRouteReturnToOrigin()
            AtlasMapIntent.ClearExactRoute -> clearExactRoute()
            is AtlasMapIntent.SetRoutingPreferences -> setRoutingPreferences(intent.preferences)

            is AtlasMapIntent.SetSmartLoopPreset -> setSmartLoopPreset(intent.preset)
            is AtlasMapIntent.SetSmartLoopStrategy -> setSmartLoopStrategy(intent.strategy)
            is AtlasMapIntent.GenerateSmartFogLoop -> generateSmartFogLoop(intent)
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
                    val remainingFreeQuests = resolveRemainingFreeSmartQuestsOrNull()
                    LoadResult(hexes, packs, countsByPack, remainingFreeQuests)
                }
                if (generation != territoryGeneration) return@launch
                result.fold(
                    onSuccess = { loaded ->
                        updateState { current ->
                            val resolvedPackId = current.activeRegionPackId
                                ?.takeIf { id -> loaded.packs.any { it.packId == id } }
                                ?: loaded.packs.firstOrNull { it.isHomePack }?.packId
                                ?: loaded.packs.firstOrNull { it.isDownloaded }?.packId
                                ?: loaded.packs.firstOrNull()?.packId
                            current.copy(
                                territory = Territory(riderId = riderId, unlockedHexes = loaded.hexes),
                                regionPacks = loaded.packs,
                                activeRegionPackId = resolvedPackId,
                                unlockedHexCountByPackId = loaded.countsByPack,
                                remainingFreeSmartQuests = if (entitlementEngine != null) {
                                    loaded.remainingFreeSmartQuests
                                } else {
                                    current.remainingFreeSmartQuests
                                },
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

    private data class LoadResult(
        val hexes: Set<com.traverse.domain.model.Hex>,
        val packs: List<RegionPack>,
        val countsByPack: Map<String, Int>,
        val remainingFreeSmartQuests: Int?,
    )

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

    private suspend fun resolveRemainingFreeSmartQuestsOrNull(): Int? {
        val engine = entitlementEngine ?: return null
        val persisted = storagePort.getEntitlementState()
        val quota = storagePort.getQuotaState()
        val eval = engine.reconcile(persisted = persisted, remote = null, isRideActive = false)
        return if (eval.accessState.hasProAccess) null else engine.remainingFreeSmartQuests(quota)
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
        updateState {
            it.copy(
                activeRegionPackId = pack.packId,
                smartLoopPaywallRequired = false,
                errorMessage = null,
            )
        }
    }

    private fun calculateRoute(waypoints: List<GeoCoordinate>) {
        if (waypoints.size < 2) {
            updateState { it.copy(errorMessage = "At least two waypoints are required for a Route") }
            return
        }
        cancelAllRouteJobs()
        lastManualRiderOrigin = null
        lastManualPackBBox = null
        lastManualRegionName = null
        exactUndoStack = WaypointUndoStack.EMPTY
        lastExactRiderOrigin = null
        lastExactViewportOrigin = null
        lastExactPackBBox = null
        lastExactRegionName = null
        val requestId = ++latestRouteRequestId
        updateState {
            it.copy(
                isManualRouteBuilderActive = false,
                isExactRouteBuilderActive = false,
                selectedRouteHexes = emptyList(),
                exactWaypoints = emptyList(),
                canUndoWaypoint = false,
                manualRouteReturnToOrigin = false,
                exactRouteReturnToOrigin = false,
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                smartLoopSectorTitleRu = null,
                smartLoopPaywallRequired = false,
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
        val hasActive = routeJob?.isActive == true ||
            manualRouteJob?.isActive == true ||
            exactRouteJob?.isActive == true ||
            smartLoopJob?.isActive == true
        if (!hasActive) return
        // WHY: bump requestId before cancel so a concurrently resuming coroutine cannot publish stale state.
        cancelAllRouteJobs()
        updateState { it.copy(isRoutingInProgress = false) }
        tryEmitEffect(AtlasMapEffect.RouteCalculationCancelled)
    }

    private fun clearRoute() {
        cancelAllRouteJobs()
        updateState {
            it.copy(
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                smartLoopSectorTitleRu = null,
                smartLoopPaywallRequired = false,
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
                    isExactRouteBuilderActive = false,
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
                    predictedNewHexIds = emptySet(),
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
                        predictedNewHexIds = emptySet(),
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
                            predictedNewHexIds = emptySet(),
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
                predictedNewHexIds = emptySet(),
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
                    predictedNewHexIds = emptySet(),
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
                predictedNewHexIds = emptySet(),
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
                    predictedNewHexIds = emptySet(),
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
        val exactPins = currentState.exactWaypoints
        val selected = currentState.selectedRouteHexes
        val hasPendingPins = exactPins.isNotEmpty() || selected.isNotEmpty()
        updateState {
            it.copy(
                activeBikeProfile = profile,
                plannedRoute = if (hasPendingPins) null else it.plannedRoute,
                plannedRouteMetrics = if (hasPendingPins) null else it.plannedRouteMetrics,
                predictedNewHexIds = if (hasPendingPins) emptySet() else it.predictedNewHexIds,
                exportedManualRouteGpx = null,
            )
        }
        when {
            exactPins.isNotEmpty() -> {
                launchExactRouteComputation(
                    waypoints = exactPins,
                    returnToOrigin = currentState.exactRouteReturnToOrigin,
                    profile = profile,
                    preferences = currentState.routingPreferences,
                    context = ExactRouteContext(
                        riderOrigin = lastExactRiderOrigin,
                        viewportOrigin = lastExactViewportOrigin,
                        packBBox = lastExactPackBBox,
                        regionName = lastExactRegionName,
                    ),
                )
            }

            selected.isNotEmpty() -> {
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
            if (state.exactWaypoints.isNotEmpty()) {
                PlannedRouteGpxSerializer.serializeWaypoints(
                    route = route,
                    waypoints = state.exactWaypoints,
                    routeName = resolvedName,
                    metadataDescription = metadataDescription,
                    elevationResolver = elevationResolver,
                )
            } else {
                PlannedRouteGpxSerializer.serialize(
                    route = route,
                    selectedHexes = state.selectedRouteHexes,
                    routeName = resolvedName,
                    metadataDescription = metadataDescription,
                    elevationResolver = elevationResolver,
                )
            }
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

    // --- TraVerse 2.0 Exact-Coordinate Waypoint Route Builder (1..8 pins, zero H3-center snapping) ---

    private fun enterExactRouteBuilder() {
        updateState {
            it.copy(
                isExactRouteBuilderActive = true,
                isManualRouteBuilderActive = false,
                manualRouteBuilderStatus = null,
                smartLoopPaywallRequired = false,
                errorMessage = null,
            )
        }
    }

    private fun exitExactRouteBuilder() {
        if (currentState.plannedRoute != null) {
            updateState {
                it.copy(
                    isExactRouteBuilderActive = false,
                    manualRouteBuilderStatus = null,
                )
            }
        } else {
            cancelAllRouteJobs()
            exactUndoStack = WaypointUndoStack.EMPTY
            lastExactRiderOrigin = null
            lastExactViewportOrigin = null
            lastExactPackBBox = null
            lastExactRegionName = null
            updateState {
                it.copy(
                    isExactRouteBuilderActive = false,
                    exactWaypoints = emptyList(),
                    canUndoWaypoint = false,
                    exactRouteReturnToOrigin = false,
                    plannedRouteMetrics = null,
                    predictedNewHexIds = emptySet(),
                    exportedManualRouteGpx = null,
                    manualRouteBuilderStatus = null,
                    isRoutingInProgress = false,
                    errorMessage = null,
                )
            }
        }
    }

    private fun tapMapForExactWaypoint(intent: AtlasMapIntent.TapMapForExactWaypoint) {
        val context = resolveExactContext(
            riderOrigin = intent.riderOrigin,
            viewportOrigin = intent.viewportOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        val previous = currentState.exactWaypoints
        when (
            val outcome = ExactWaypointRoutePlanner.tapMap(
                tap = intent.coordinate,
                current = previous,
                activePackBBox = context.packBBox,
                hitRadiusMeters = intent.hitRadiusMeters,
                label = intent.label,
                nextId = ::nextWaypointId,
            )
        ) {
            is WaypointEditOutcome.Updated -> {
                exactUndoStack = exactUndoStack.push(previous)
                updateState {
                    it.copy(
                        exactWaypoints = outcome.waypoints,
                        canUndoWaypoint = exactUndoStack.canUndo,
                        selectedRouteHexes = emptyList(),
                        plannedRoute = null,
                        plannedRouteMetrics = null,
                        predictedNewHexIds = emptySet(),
                        smartLoopSectorTitleRu = null,
                        exportedManualRouteGpx = null,
                        manualRouteBuilderStatus = null,
                        errorMessage = null,
                    )
                }
                if (outcome.waypoints.isEmpty()) {
                    cancelAllRouteJobs()
                    updateState { it.copy(isRoutingInProgress = false) }
                } else {
                    launchExactRouteComputation(
                        waypoints = outcome.waypoints,
                        returnToOrigin = currentState.exactRouteReturnToOrigin,
                        profile = currentState.activeBikeProfile,
                        preferences = currentState.routingPreferences,
                        context = context,
                    )
                }
            }

            is WaypointEditOutcome.LimitReached -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.LIMIT_REACHED,
                        errorMessage = "Можно поставить не более ${outcome.maxWaypoints} точек на карте",
                    )
                }
            }

            WaypointEditOutcome.OutsideRegionPack -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.OUTSIDE_REGION_PACK,
                        errorMessage = "Точка вне границ активного Region Pack",
                    )
                }
            }

            WaypointEditOutcome.InvalidCoordinate -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE,
                        errorMessage = "Некорректные координаты точки",
                    )
                }
            }
        }
    }

    private fun moveExactWaypoint(intent: AtlasMapIntent.MoveExactWaypoint) {
        val previous = currentState.exactWaypoints
        if (previous.none { it.id == intent.id }) return

        val context = resolveExactContext(
            riderOrigin = intent.riderOrigin,
            viewportOrigin = intent.viewportOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        when (
            val outcome = ExactWaypointRoutePlanner.moveWaypoint(
                waypointId = intent.id,
                newCoordinate = intent.coordinate,
                current = previous,
                activePackBBox = context.packBBox,
            )
        ) {
            is WaypointEditOutcome.Updated -> {
                exactUndoStack = exactUndoStack.push(previous)
                updateState {
                    it.copy(
                        exactWaypoints = outcome.waypoints,
                        canUndoWaypoint = exactUndoStack.canUndo,
                        plannedRoute = null,
                        plannedRouteMetrics = null,
                        predictedNewHexIds = emptySet(),
                        smartLoopSectorTitleRu = null,
                        exportedManualRouteGpx = null,
                        manualRouteBuilderStatus = null,
                        errorMessage = null,
                    )
                }
                launchExactRouteComputation(
                    waypoints = outcome.waypoints,
                    returnToOrigin = currentState.exactRouteReturnToOrigin,
                    profile = currentState.activeBikeProfile,
                    preferences = currentState.routingPreferences,
                    context = context,
                )
            }

            WaypointEditOutcome.OutsideRegionPack -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.OUTSIDE_REGION_PACK,
                        errorMessage = "Точка вне границ активного Region Pack",
                    )
                }
            }

            WaypointEditOutcome.InvalidCoordinate -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.UNRESOLVABLE_COORDINATE,
                        errorMessage = "Некорректные координаты точки",
                    )
                }
            }

            is WaypointEditOutcome.LimitReached -> {
                updateState {
                    it.copy(
                        manualRouteBuilderStatus = ManualRouteBuilderStatus.LIMIT_REACHED,
                        errorMessage = "Можно поставить не более ${outcome.maxWaypoints} точек на карте",
                    )
                }
            }
        }
    }

    private fun removeExactWaypoint(intent: AtlasMapIntent.RemoveExactWaypoint) {
        val previous = currentState.exactWaypoints
        if (previous.none { it.id == intent.id }) return

        val context = resolveExactContext(
            riderOrigin = intent.riderOrigin,
            viewportOrigin = intent.viewportOrigin,
            packBBox = intent.packBBox,
            regionName = intent.regionName,
        )
        val updated = ExactWaypointRoutePlanner.removeWaypoint(intent.id, previous).waypoints
        exactUndoStack = exactUndoStack.push(previous)
        updateState {
            it.copy(
                exactWaypoints = updated,
                canUndoWaypoint = exactUndoStack.canUndo,
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                smartLoopSectorTitleRu = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }
        if (updated.isEmpty()) {
            cancelAllRouteJobs()
            updateState { it.copy(isRoutingInProgress = false) }
        } else {
            launchExactRouteComputation(
                waypoints = updated,
                returnToOrigin = currentState.exactRouteReturnToOrigin,
                profile = currentState.activeBikeProfile,
                preferences = currentState.routingPreferences,
                context = context,
            )
        }
    }

    private fun undoExactWaypoint() {
        val (restored, nextStack) = exactUndoStack.pop()
        if (restored == null) return
        exactUndoStack = nextStack
        updateState {
            it.copy(
                exactWaypoints = restored,
                canUndoWaypoint = exactUndoStack.canUndo,
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                smartLoopSectorTitleRu = null,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }
        if (restored.isEmpty()) {
            cancelAllRouteJobs()
            updateState { it.copy(isRoutingInProgress = false) }
        } else {
            launchExactRouteComputation(
                waypoints = restored,
                returnToOrigin = currentState.exactRouteReturnToOrigin,
                profile = currentState.activeBikeProfile,
                preferences = currentState.routingPreferences,
                context = ExactRouteContext(
                    riderOrigin = lastExactRiderOrigin,
                    viewportOrigin = lastExactViewportOrigin,
                    packBBox = lastExactPackBBox,
                    regionName = lastExactRegionName,
                ),
            )
        }
    }

    private fun toggleExactRouteReturnToOrigin() {
        val nextReturnToOrigin = !currentState.exactRouteReturnToOrigin
        val pins = currentState.exactWaypoints
        updateState {
            it.copy(
                exactRouteReturnToOrigin = nextReturnToOrigin,
                plannedRoute = if (pins.isNotEmpty()) null else it.plannedRoute,
                plannedRouteMetrics = if (pins.isNotEmpty()) null else it.plannedRouteMetrics,
                predictedNewHexIds = if (pins.isNotEmpty()) emptySet() else it.predictedNewHexIds,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
            )
        }
        if (pins.isNotEmpty()) {
            launchExactRouteComputation(
                waypoints = pins,
                returnToOrigin = nextReturnToOrigin,
                profile = currentState.activeBikeProfile,
                preferences = currentState.routingPreferences,
                context = ExactRouteContext(
                    riderOrigin = lastExactRiderOrigin,
                    viewportOrigin = lastExactViewportOrigin,
                    packBBox = lastExactPackBBox,
                    regionName = lastExactRegionName,
                ),
            )
        }
    }

    private fun clearExactRoute() {
        cancelAllRouteJobs()
        exactUndoStack = WaypointUndoStack.EMPTY
        lastExactRiderOrigin = null
        lastExactViewportOrigin = null
        lastExactPackBBox = null
        lastExactRegionName = null
        updateState {
            it.copy(
                exactWaypoints = emptyList(),
                canUndoWaypoint = false,
                exactRouteReturnToOrigin = false,
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                smartLoopSectorTitleRu = null,
                smartLoopPaywallRequired = false,
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                isRoutingInProgress = false,
                errorMessage = null,
            )
        }
    }

    private fun setRoutingPreferences(preferences: RoutingPreferences) {
        val previous = currentState.routingPreferences
        if (previous == preferences) return
        val pins = currentState.exactWaypoints
        updateState {
            it.copy(
                routingPreferences = preferences,
                plannedRoute = if (pins.isNotEmpty()) null else it.plannedRoute,
                plannedRouteMetrics = if (pins.isNotEmpty()) null else it.plannedRouteMetrics,
                predictedNewHexIds = if (pins.isNotEmpty()) emptySet() else it.predictedNewHexIds,
                exportedManualRouteGpx = if (pins.isNotEmpty()) null else it.exportedManualRouteGpx,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }
        if (pins.isNotEmpty()) {
            launchExactRouteComputation(
                waypoints = pins,
                returnToOrigin = currentState.exactRouteReturnToOrigin,
                profile = currentState.activeBikeProfile,
                preferences = preferences,
                context = ExactRouteContext(
                    riderOrigin = lastExactRiderOrigin,
                    viewportOrigin = lastExactViewportOrigin,
                    packBBox = lastExactPackBBox,
                    regionName = lastExactRegionName,
                ),
            )
        }
    }

    private fun launchExactRouteComputation(
        waypoints: List<PlannedWaypoint>,
        returnToOrigin: Boolean,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        context: ExactRouteContext,
    ) {
        val valhallaWaypoints = ExactWaypointRoutePlanner.buildValhallaWaypoints(
            waypoints = waypoints,
            riderOrigin = context.riderOrigin,
            activePackBBox = context.packBBox,
            returnToOrigin = returnToOrigin,
            viewportOrigin = context.viewportOrigin,
        )
        if (valhallaWaypoints.size < 2) {
            cancelAllRouteJobs()
            val waitingForSecondPin = waypoints.size == 1 &&
                context.riderOrigin == null &&
                context.viewportOrigin == null
            updateState {
                it.copy(
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    predictedNewHexIds = emptySet(),
                    exportedManualRouteGpx = null,
                    isRoutingInProgress = false,
                    manualRouteBuilderStatus = if (waitingForSecondPin) null else ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                    errorMessage = if (waitingForSecondPin) {
                        ExactWaypointRoutePlanner.WAIT_FOR_SECOND_PIN_HINT_RU
                    } else {
                        "Недостаточно точек для построения маршрута"
                    },
                )
            }
            if (!waitingForSecondPin) {
                tryEmitEffect(AtlasMapEffect.RouteUnavailable)
            }
            return
        }

        cancelAllRouteJobs()
        val requestId = ++latestRouteRequestId
        val resolvedRegionName = context.regionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: currentState.activeRegionPack?.name
            ?: "Атлас"
        val activePackId = currentState.activeRegionPackId
        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
        val latLonCellResolver: ((Double, Double) -> HexId?)? =
            cellResolver?.let { fn -> { lat, lon -> fn(GeoCoordinate(lat, lon)) } }

        updateState {
            it.copy(
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                errorMessage = null,
            )
        }

        exactRouteJob = viewModelScope.launch {
            updateState {
                it.copy(
                    isRoutingInProgress = true,
                    plannedRoute = null,
                    plannedRouteMetrics = null,
                    predictedNewHexIds = emptySet(),
                    exportedManualRouteGpx = null,
                    manualRouteBuilderStatus = null,
                    errorMessage = null,
                )
            }
            try {
                val result = runCancellableCatching {
                    val snapshot = if (preferences.optimization == RouteOptimization.MORE_FOG && activePackId != null) {
                        runCancellableCatching { rideableHexSnapshotProvider?.invoke(activePackId) }.getOrNull()
                    } else {
                        null
                    }
                    ExactWaypointRoutePlanner.planRoute(
                        waypoints = waypoints,
                        routingEngine = routingEngine,
                        riderOrigin = context.riderOrigin,
                        viewportOrigin = context.viewportOrigin,
                        activePackBBox = context.packBBox,
                        returnToOrigin = returnToOrigin,
                        profile = profile,
                        preferences = preferences,
                        regionName = resolvedRegionName,
                        alreadyUnlockedHexIds = unlockedHexIds,
                        rideableSnapshot = snapshot,
                        hexCenterResolver = hexCenterResolver,
                        cellResolver = latLonCellResolver,
                        elevationResolver = elevationResolver,
                    )
                }
                if (requestId != latestRouteRequestId) return@launch
                result.fold(
                    onSuccess = { evaluation ->
                        if (evaluation != null) {
                            updateState {
                                it.copy(
                                    plannedRoute = evaluation.route,
                                    plannedRouteMetrics = evaluation.metrics,
                                    predictedNewHexIds = evaluation.predictedNewHexIds,
                                    smartLoopSectorTitleRu = null,
                                    manualRouteBuilderStatus = null,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(evaluation.route))
                        } else {
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedRouteMetrics = null,
                                    predictedNewHexIds = emptySet(),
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
                                predictedNewHexIds = emptySet(),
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

    // --- v1.3-H Smart Fog-Seeking Loop Generator (15 / 30 / 50 km + Entitlement Quota Gate) ---

    private fun setSmartLoopPreset(preset: LoopDistancePreset) {
        if (currentState.smartLoopPreset == preset) return
        updateState {
            it.copy(
                smartLoopPreset = preset,
                smartLoopVariantIndex = 0,
                smartLoopPaywallRequired = false,
                errorMessage = null,
            )
        }
    }

    private fun setSmartLoopStrategy(strategy: FogLoopStrategy) {
        if (currentState.smartLoopStrategy == strategy) return
        updateState {
            it.copy(
                smartLoopStrategy = strategy,
                smartLoopVariantIndex = 0,
                smartLoopPaywallRequired = false,
                errorMessage = null,
            )
        }
    }

    private fun generateSmartFogLoop(intent: AtlasMapIntent.GenerateSmartFogLoop) {
        cancelAllRouteJobs()
        val requestId = ++latestRouteRequestId

        val stateSnapshot = currentState
        val targetPackId = stateSnapshot.activeRegionPackId
            ?: stateSnapshot.regionPacks.firstOrNull { it.isHomePack }?.packId
            ?: stateSnapshot.regionPacks.firstOrNull { it.isDownloaded }?.packId
            ?: ""
        val resolvedRegionName = intent.regionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: stateSnapshot.activeRegionPack?.name
            ?: "Атлас"
        val nextVariantIndex = if (intent.shuffleNextSector) {
            stateSnapshot.smartLoopVariantIndex + 1
        } else {
            stateSnapshot.smartLoopVariantIndex
        }
        val origin = intent.riderOrigin ?: lastExactRiderOrigin ?: lastManualRiderOrigin
        val packBBox = intent.packBBox ?: lastExactPackBBox ?: lastManualPackBBox
        val preset = stateSnapshot.smartLoopPreset
        val strategy = stateSnapshot.smartLoopStrategy
        val bikeProfile = stateSnapshot.activeBikeProfile
        val preferences = stateSnapshot.routingPreferences
        val unlockedHexIds = stateSnapshot.territory.unlockedHexes.mapTo(HashSet()) { it.id }
        val latLonCellResolver: ((Double, Double) -> HexId?)? =
            cellResolver?.let { fn -> { lat, lon -> fn(GeoCoordinate(lat, lon)) } }

        updateState {
            it.copy(
                isRoutingInProgress = true,
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                exportedManualRouteGpx = null,
                manualRouteBuilderStatus = null,
                smartLoopPaywallRequired = false,
                errorMessage = null,
            )
        }

        smartLoopJob = viewModelScope.launch {
            try {
                var remainingBefore: Int? = currentState.remainingFreeSmartQuests
                var allowedQuotaRecord: Pair<com.traverse.domain.entitlements.QuotaState, Boolean>? = null
                var hasProAccess = false

                val engine = entitlementEngine
                if (engine != null) {
                    val gateResult = runCancellableCatching {
                        val persisted = storagePort.getEntitlementState()
                        val quota = storagePort.getQuotaState()
                        val eval = engine.reconcile(persisted = persisted, remote = null, isRideActive = false)
                        Triple(eval.accessState, quota, engine.canGenerateQuest(
                            accessState = eval.accessState,
                            quota = quota,
                            targetRegionPackId = targetPackId,
                            isOnboardingFirstQuest = intent.isOnboardingFirstQuest,
                        ))
                    }
                    if (requestId != latestRouteRequestId) return@launch
                    val (accessState, quotaState, decision) = gateResult.getOrElse { error ->
                        updateState {
                            it.copy(
                                errorMessage = scrubError(redactor, error, "Failed to verify quest quota"),
                            )
                        }
                        return@launch
                    }
                    hasProAccess = accessState.hasProAccess
                    remainingBefore = if (hasProAccess) null else engine.remainingFreeSmartQuests(quotaState)

                    when (decision) {
                        is QuestAccessDecision.Denied -> {
                            val denialMsg = when (decision.reason) {
                                QuestDenialReason.OUTSIDE_HOME_REGION_PACK ->
                                    "Умные петли вне домашнего Region Pack доступны в TraVerse Pro"
                                QuestDenialReason.MONTHLY_QUEST_QUOTA_EXCEEDED ->
                                    "Лимит бесплатных умных петель (${EntitlementEngine.FREE_SMART_QUESTS_PER_MONTH}/мес) исчерпан — откройте TraVerse Pro"
                            }
                            updateState {
                                it.copy(
                                    remainingFreeSmartQuests = remainingBefore,
                                    smartLoopPaywallRequired = true,
                                    errorMessage = denialMsg,
                                )
                            }
                            return@launch
                        }

                        is QuestAccessDecision.Allowed -> {
                            allowedQuotaRecord = quotaState to decision.consumesMonthlyQuota
                        }
                    }
                }

                val loopRoutingPort = object : RoutingEnginePort {
                    override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
                        routingEngine.computeRoute(waypoints)

                    override suspend fun computeRouteForProfile(
                        waypoints: List<GeoCoordinate>,
                        profile: BikeValhallaProfile,
                    ): Route? {
                        val loopPrefs = RoutingPreferences(
                            roadPreference = preferences.roadPreference,
                            optimization = when (strategy) {
                                FogLoopStrategy.MAX_NEW_HEXES -> RouteOptimization.MORE_FOG
                                FogLoopStrategy.FAST_RECON -> RouteOptimization.FLATTEST
                            },
                        )
                        return routingEngine.computeRouteWithPreferences(
                            waypoints = waypoints,
                            profile = profile,
                            preferences = loopPrefs,
                            maxAlternates = 0,
                        )?.primary
                    }
                }

                val result = runCancellableCatching {
                    val snapshot = targetPackId.takeIf { it.isNotBlank() }?.let { packId ->
                        runCancellableCatching { rideableHexSnapshotProvider?.invoke(packId) }.getOrNull()
                    } ?: RideableHexSnapshot.EMPTY

                    SmartFogLoopGenerator.generateLoop(
                        riderOrigin = origin,
                        activePackBBox = packBBox,
                        preset = preset,
                        strategy = strategy,
                        bikeProfile = bikeProfile,
                        regionName = resolvedRegionName,
                        rideableSnapshot = snapshot,
                        unlockedHexIds = unlockedHexIds,
                        routingEngine = loopRoutingPort,
                        hexCenterResolver = hexCenterResolver ?: { null },
                        cellResolver = latLonCellResolver,
                        neighborResolver = neighborResolver,
                        elevationResolver = elevationResolver,
                        variantIndex = nextVariantIndex,
                    )
                }
                if (requestId != latestRouteRequestId) return@launch

                result.fold(
                    onSuccess = { loopResult ->
                        if (loopResult != null) {
                            var remainingAfter = remainingBefore
                            if (engine != null && !hasProAccess && allowedQuotaRecord != null) {
                                val (quotaBefore, consumesMonthlyQuota) = allowedQuotaRecord
                                val shouldRecord = consumesMonthlyQuota ||
                                    (intent.isOnboardingFirstQuest && !quotaBefore.onboardingFirstQuestUsed)
                                if (shouldRecord) {
                                    // INVARIANT: ADR-004 §2.3 — persist Free quota decrement ONLY after Valhalla returns a valid loop.
                                    val updatedQuota = engine.recordQuestGenerationResult(
                                        quota = quotaBefore,
                                        isOnboardingFirstQuest = intent.isOnboardingFirstQuest,
                                        succeeded = true,
                                    )
                                    storagePort.saveQuotaState(updatedQuota)
                                    remainingAfter = engine.remainingFreeSmartQuests(updatedQuota)
                                }
                            }
                            if (requestId != latestRouteRequestId) return@launch
                            val predictedNew = ExactWaypointRoutePlanner.predictNewHexIds(
                                route = loopResult.route,
                                alreadyUnlockedHexIds = unlockedHexIds,
                                cellResolver = latLonCellResolver,
                            )
                            exactUndoStack = WaypointUndoStack.EMPTY
                            updateState {
                                it.copy(
                                    plannedRoute = loopResult.route,
                                    plannedRouteMetrics = loopResult.metrics,
                                    predictedNewHexIds = predictedNew,
                                    smartLoopVariantIndex = nextVariantIndex,
                                    smartLoopSectorTitleRu = loopResult.candidate.sectorTitleRu,
                                    remainingFreeSmartQuests = remainingAfter,
                                    smartLoopPaywallRequired = false,
                                    exactWaypoints = emptyList(),
                                    canUndoWaypoint = false,
                                    selectedRouteHexes = emptyList(),
                                    manualRouteBuilderStatus = null,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(loopResult.route))
                        } else {
                            // INVARIANT: ADR-004 §2.3 — failed route calculation NEVER consumes Free quota.
                            if (engine != null && !hasProAccess && allowedQuotaRecord != null) {
                                val (quotaBefore, _) = allowedQuotaRecord
                                val ratcheted = engine.recordQuestGenerationResult(
                                    quota = quotaBefore,
                                    isOnboardingFirstQuest = intent.isOnboardingFirstQuest,
                                    succeeded = false,
                                )
                                if (ratcheted != quotaBefore) {
                                    storagePort.saveQuotaState(ratcheted)
                                }
                                remainingBefore = engine.remainingFreeSmartQuests(ratcheted)
                            }
                            if (requestId != latestRouteRequestId) return@launch
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedRouteMetrics = null,
                                    predictedNewHexIds = emptySet(),
                                    smartLoopSectorTitleRu = null,
                                    remainingFreeSmartQuests = remainingBefore,
                                    smartLoopPaywallRequired = false,
                                    manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                                    errorMessage = "Offline Route unavailable",
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteUnavailable)
                        }
                    },
                    onFailure = { error ->
                        // INVARIANT: ADR-004 §2.3 — exceptions during route calculation NEVER consume Free quota.
                        updateState {
                            it.copy(
                                plannedRoute = null,
                                plannedRouteMetrics = null,
                                predictedNewHexIds = emptySet(),
                                smartLoopSectorTitleRu = null,
                                remainingFreeSmartQuests = remainingBefore,
                                smartLoopPaywallRequired = false,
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
                    predictedNewHexIds = emptySet(),
                    exportedManualRouteGpx = null,
                    isRoutingInProgress = false,
                    manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                    errorMessage = "Недостаточно точек для построения маршрута",
                )
            }
            tryEmitEffect(AtlasMapEffect.RouteUnavailable)
            return
        }

        cancelAllRouteJobs()
        val requestId = ++latestRouteRequestId
        val resolvedRegionName = regionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: currentState.activeRegionPack?.name
            ?: "Атлас"
        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }

        updateState {
            it.copy(
                plannedRoute = null,
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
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
                    predictedNewHexIds = emptySet(),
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

    private fun nextWaypointId(): UuidV7 =
        waypointIdGenerator?.invoke() ?: fallbackUuidGenerator.next()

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

    private fun resolveExactContext(
        riderOrigin: GeoCoordinate?,
        viewportOrigin: GeoCoordinate?,
        packBBox: RegionBBox?,
        regionName: String?,
    ): ExactRouteContext {
        val hasExplicitContext =
            riderOrigin != null || viewportOrigin != null || packBBox != null || regionName != null
        if (!hasExplicitContext) {
            return ExactRouteContext(
                riderOrigin = lastExactRiderOrigin,
                viewportOrigin = lastExactViewportOrigin,
                packBBox = lastExactPackBBox,
                regionName = lastExactRegionName,
            )
        }
        val resolvedBBox = packBBox ?: lastExactPackBBox
        val resolvedRegionName = regionName ?: lastExactRegionName
        val resolvedOrigin = if (packBBox != null) riderOrigin else (riderOrigin ?: lastExactRiderOrigin)
        val resolvedViewport = if (packBBox != null) viewportOrigin else (viewportOrigin ?: lastExactViewportOrigin)
        lastExactRiderOrigin = resolvedOrigin
        lastExactViewportOrigin = resolvedViewport
        lastExactPackBBox = resolvedBBox
        lastExactRegionName = resolvedRegionName
        return ExactRouteContext(
            riderOrigin = resolvedOrigin,
            viewportOrigin = resolvedViewport,
            packBBox = resolvedBBox,
            regionName = resolvedRegionName,
        )
    }

    private fun cancelAllRouteJobs() {
        latestRouteRequestId++
        routeJob?.cancel()
        manualRouteJob?.cancel()
        exactRouteJob?.cancel()
        smartLoopJob?.cancel()
        routeJob = null
        manualRouteJob = null
        exactRouteJob = null
        smartLoopJob = null
    }
}
