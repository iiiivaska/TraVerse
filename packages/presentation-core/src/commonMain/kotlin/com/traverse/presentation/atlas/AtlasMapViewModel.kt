package com.traverse.presentation.atlas

import androidx.lifecycle.viewModelScope
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public enum class FogDisplayMode {
    FOG_OF_WAR,
    HEX_GRID,
    CLEAN_MAP,
}

public data class AtlasMapUiState(
    val isLoading: Boolean = false,
    val territory: Territory,
    val regionPacks: List<RegionPack> = emptyList(),
    val activeRegionPackId: String? = null,
    val fogDisplayMode: FogDisplayMode = FogDisplayMode.FOG_OF_WAR,
    val isFogOverlayVisible: Boolean = true,
    val isOffline: Boolean = false,
    val isRoutingInProgress: Boolean = false,
    val plannedRoute: Route? = null,
    val errorMessage: String? = null,
) {
    public val activeRegionPack: RegionPack?
        get() = regionPacks.firstOrNull { it.packId == activeRegionPackId }

    public val explorationProgressFraction: Double
        get() {
            val totalRideable = activeRegionPack?.totalRideableHexCount ?: 0L
            if (totalRideable <= 0L) return 0.0
            return (territory.totalHexCount.toDouble() / totalRideable.toDouble()).coerceIn(0.0, 1.0)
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
) : StateViewModel<AtlasMapUiState, AtlasMapEffect>(
    initialState = AtlasMapUiState(
        territory = Territory(riderId = riderId, unlockedHexes = emptySet()),
    ),
    scope = scope,
) {
    private var loadJob: Job? = null
    private var routeJob: Job? = null
    private var latestRouteRequestId: Long = 0L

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
            AtlasMapIntent.ClearRoute -> updateState { it.copy(plannedRoute = null) }
            AtlasMapIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun loadAtlas() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            updateState { it.copy(isLoading = true, errorMessage = null) }
            try {
                val result = runCancellableCatching {
                    val hexes = storagePort.getLiveUnlockedHexes()
                    val packs = storagePort.getAllRegionPacks()
                    hexes to packs
                }
                result.fold(
                    onSuccess = { (hexes, packs) ->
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
                updateState { it.copy(isLoading = false) }
            }
        }
    }

    private fun refreshTerritory() {
        viewModelScope.launch {
            val result = runCancellableCatching { storagePort.getLiveUnlockedHexes() }
            result.fold(
                onSuccess = { hexes ->
                    updateState { current ->
                        current.copy(
                            territory = Territory(riderId = riderId, unlockedHexes = hexes),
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
        }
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
        val requestId = ++latestRouteRequestId
        routeJob = viewModelScope.launch {
            updateState { it.copy(isRoutingInProgress = true, errorMessage = null) }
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
                            it.copy(errorMessage = scrubError(redactor, error, "Route calculation failed"))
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
        val activeJob = routeJob ?: return
        if (!activeJob.isActive) return
        // WHY: bump requestId before cancel so a concurrently resuming coroutine cannot publish stale state.
        latestRouteRequestId++
        activeJob.cancel()
        routeJob = null
        updateState { it.copy(isRoutingInProgress = false) }
        tryEmitEffect(AtlasMapEffect.RouteCalculationCancelled)
    }
}
