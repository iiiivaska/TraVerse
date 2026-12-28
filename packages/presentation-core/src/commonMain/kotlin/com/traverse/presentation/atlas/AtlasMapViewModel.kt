package com.traverse.presentation.atlas

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.QuestAccessDecision
import com.traverse.domain.entitlements.QuestDenialReason
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.Route
import com.traverse.domain.model.SavedRoute
import com.traverse.domain.model.SavedRouteSource
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Territory
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.navigation.ElevationProfileScrubber
import com.traverse.domain.navigation.ElevationScrubSample
import com.traverse.domain.packs.CameraRegionContext
import com.traverse.domain.packs.WorldCameraContextResolver
import com.traverse.domain.packs.WorldRegionPackDescriptor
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
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.RideableHexSnapshot
import com.traverse.domain.quest.RouteOptimization
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.domain.quest.SmartFogLoopGenerator
import com.traverse.domain.quest.WaypointEditOutcome
import com.traverse.domain.quest.WaypointUndoStack
import com.traverse.domain.routing.GpxImportError
import com.traverse.domain.routing.GpxRouteImportResult
import com.traverse.domain.routing.GpxRouteImporter
import com.traverse.domain.search.GazetteerEntry
import com.traverse.domain.search.GazetteerSearchResult
import com.traverse.domain.search.MultiPackGazetteerMerger
import com.traverse.domain.search.OfflineGazetteerSearchEngine
import com.traverse.domain.search.PackGazetteerSource
import com.traverse.domain.territory.HexNeighborResolver
import com.traverse.presentation.core.GeoMath
import com.traverse.presentation.core.StateViewModel
import com.traverse.presentation.packs.RegionPackCatalogDescriptor
import com.traverse.presentation.packs.RegionPackDisplayNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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

public fun interface AtlasGazetteerPort {
    public suspend fun loadEntriesForPack(packId: String): List<GazetteerEntry>
}

public fun interface MultiPackGazetteerPort {
    public suspend fun loadSources(
        downloadedPackIds: List<String>,
        cameraCenter: GeoCoordinate?,
    ): List<PackGazetteerSource>
}

public data class SavedRouteSummary(
    val id: String,
    val title: String,
    val regionPackId: String,
    val encodedPolyline6: String,
    val waypoints: List<GeoCoordinate> = emptyList(),
    val distanceMeters: Double,
    val elevationGainMeters: Double = 0.0,
    val estimatedMinutes: Int = 0,
    val bikeProfile: BikeValhallaProfile = BikeValhallaProfile.CITY,
    val roadPreference: com.traverse.domain.quest.RoadPreference = com.traverse.domain.quest.RoadPreference.BIKE_PATHS_QUIET,
    val routeOptimization: RouteOptimization = RouteOptimization.FASTEST,
    val isLoop: Boolean = false,
    val isFavorite: Boolean = false,
    val source: SavedRouteSource = SavedRouteSource.MANUAL,
    val createdAtMs: Long,
    val lastUsedAtMs: Long = createdAtMs,
) {
    public fun toDomainRoute(): Route = Route(
        id = UuidV7(id),
        name = title,
        encodedPolyline = encodedPolyline6,
        polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
        distanceMeters = distanceMeters,
        createdAtMs = createdAtMs,
    )

    // INVARIANT: ADR-006 §5.2 — never leak route titles, polylines, or waypoints into logs/breadcrumbs.
    override fun toString(): String = "SavedRouteSummary(<redacted>)"

    public companion object {
        public fun fromSavedRoute(route: SavedRoute): SavedRouteSummary = SavedRouteSummary(
            id = route.id.value,
            title = route.title,
            regionPackId = route.regionPackId,
            encodedPolyline6 = route.encodedPolyline6,
            waypoints = route.waypoints,
            distanceMeters = route.distanceMeters,
            elevationGainMeters = route.elevationGainMeters,
            estimatedMinutes = route.estimatedMinutes,
            bikeProfile = route.bikeProfile,
            roadPreference = route.roadPreference,
            routeOptimization = route.routeOptimization,
            isLoop = route.isLoop,
            isFavorite = route.isFavorite,
            source = route.source,
            createdAtMs = route.createdAtMs,
            lastUsedAtMs = route.lastUsedAtMs,
        )
    }
}

public interface SavedRouteLibraryPort {
    public suspend fun saveRoute(
        route: SavedRoute,
        originSource: SourceProvider = SourceProvider.NATIVE_GPS,
    )

    public suspend fun listRoutes(regionPackId: String? = null): List<SavedRoute>

    public suspend fun getRoute(routeId: String): SavedRoute?

    public suspend fun setFavorite(routeId: String, isFavorite: Boolean): Boolean

    public suspend fun touchUsed(routeId: String, usedAtMs: Long): Boolean

    public suspend fun deleteRoute(routeId: String): Boolean
}

public class InMemorySavedRouteLibraryPort : SavedRouteLibraryPort {
    private val store = linkedMapOf<String, SavedRoute>()

    override suspend fun saveRoute(route: SavedRoute, originSource: SourceProvider) {
        // INVARIANT: Apple 5.1.3 — APPLE_HEALTHKIT data must never enter saved_routes / main.sqlite.
        require(!originSource.isHealthKit) {
            "Apple 5.1.3 violation: APPLE_HEALTHKIT ride cannot be saved into saved_routes"
        }
        store[route.id.value] = route
    }

    override suspend fun listRoutes(regionPackId: String?): List<SavedRoute> =
        store.values
            .filter { regionPackId == null || it.regionPackId == regionPackId }
            .sortedWith(
                compareByDescending<SavedRoute> { it.isFavorite }
                    .thenByDescending { it.lastUsedAtMs }
                    .thenByDescending { it.createdAtMs },
            )

    override suspend fun getRoute(routeId: String): SavedRoute? = store[routeId]

    override suspend fun setFavorite(routeId: String, isFavorite: Boolean): Boolean {
        val existing = store[routeId] ?: return false
        store[routeId] = existing.copy(isFavorite = isFavorite)
        return true
    }

    override suspend fun touchUsed(routeId: String, usedAtMs: Long): Boolean {
        val existing = store[routeId] ?: return false
        store[routeId] = existing.copy(lastUsedAtMs = usedAtMs.coerceAtLeast(existing.createdAtMs))
        return true
    }

    override suspend fun deleteRoute(routeId: String): Boolean = store.remove(routeId) != null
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
    val plannedNavigationWaypoints: List<GeoCoordinate> = emptyList(),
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
    val searchQuery: String = "",
    val searchResults: List<GazetteerSearchResult> = emptyList(),
    val isSearchOpen: Boolean = false,
    val isGazetteerIndexing: Boolean = false,
    val savedRoutes: List<SavedRouteSummary> = emptyList(),
    val elevationScrubSamples: List<ElevationScrubSample> = emptyList(),
    val cameraContext: CameraRegionContext = CameraRegionContext.WorldOverview(
        totalGlobalUnlockedHexCount = 0,
        downloadedPackCount = 0,
    ),
    val dismissedInlinePackOfferIds: Set<String> = emptySet(),
    val installedPackBBoxes: List<RegionBBox> = emptyList(),
    val searchableRegionCount: Int = 0,
) {
    // INVARIANT: ADR-006 §5.2 — never leak search queries, place names, routes, or coordinates in toString().
    override fun toString(): String =
        "AtlasMapUiState(isLoading=$isLoading, activePack=$activeRegionPackId, hasRoute=${plannedRoute != null}, savedRoutes=${savedRoutes.size}, isSearchOpen=$isSearchOpen, searchableRegions=$searchableRegionCount)"

    public val focusedRegionPackId: String?
        get() = (cameraContext as? CameraRegionContext.InstalledRegion)?.packId ?: activeRegionPackId

    public val activeInlinePackOffer: CameraRegionContext.UndownloadedCatalogRegion?
        get() = (cameraContext as? CameraRegionContext.UndownloadedCatalogRegion)
            ?.takeIf { it.packId !in dismissedInlinePackOfferIds }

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

    public data object OpenSearch : AtlasMapIntent

    public data object CloseSearch : AtlasMapIntent

    public data class UpdateSearchQuery(
        val query: String,
        val cameraCenter: GeoCoordinate? = null,
    ) : AtlasMapIntent {
        // INVARIANT: ADR-006 §5.2 — never leak raw user search queries or camera coordinates in logs.
        override fun toString(): String = "AtlasMapIntent.UpdateSearchQuery(<redacted>)"
    }

    public data class SelectSearchResultFlyTo(val result: GazetteerSearchResult) : AtlasMapIntent

    public data class SelectSearchResultAddWaypoint(
        val result: GazetteerSearchResult,
        val riderOrigin: GeoCoordinate? = null,
        val viewportOrigin: GeoCoordinate? = null,
        val packBBox: RegionBBox? = null,
        val regionName: String? = null,
    ) : AtlasMapIntent

    public data object RefreshSavedRoutes : AtlasMapIntent

    public data class SaveCurrentPlannedRoute(val customTitle: String? = null) : AtlasMapIntent

    public data class LoadSavedRouteForNavigation(val routeId: String) : AtlasMapIntent

    public data class ToggleSavedRouteFavorite(val routeId: String) : AtlasMapIntent

    public data class DeleteSavedRoute(val routeId: String) : AtlasMapIntent

    public data class ImportGpxForNavigation(val gpxXml: String) : AtlasMapIntent

    public data class RepeatPastRideAsRoute(
        val rideId: String,
        val reverse: Boolean = false,
    ) : AtlasMapIntent

    public data class UpdateViewportContext(
        val centerLatDeg: Double,
        val centerLonDeg: Double,
        val zoom: Double,
    ) : AtlasMapIntent {
        // INVARIANT: ADR-006 §5.2 — never leak camera coordinates into logs/breadcrumbs.
        override fun toString(): String = "AtlasMapIntent.UpdateViewportContext(<redacted>)"
    }

    public data class UpdateCatalogPacks(
        val catalogPacks: List<RegionPackCatalogDescriptor>,
        val downloadProgressByPackId: Map<String, Double> = emptyMap(),
    ) : AtlasMapIntent

    public data class DismissInlinePackOffer(val packId: String) : AtlasMapIntent

    public data class RefreshMultiPackGazetteer(
        val cameraCenter: GeoCoordinate? = null,
    ) : AtlasMapIntent {
        // INVARIANT: ADR-006 §5.2 — never leak camera coordinates into logs/breadcrumbs.
        override fun toString(): String = "AtlasMapIntent.RefreshMultiPackGazetteer(<redacted>)"
    }
}

public sealed interface AtlasMapEffect {
    public data class RouteComputed(val route: Route) : AtlasMapEffect

    public data object RouteCalculationCancelled : AtlasMapEffect

    public data object RouteUnavailable : AtlasMapEffect

    public data class FlyToCoordinate(
        val coordinate: GeoCoordinate,
        val label: String? = null,
    ) : AtlasMapEffect {
        // INVARIANT: ADR-006 §5.2 — never leak GPS coordinates or street/place labels in logs.
        override fun toString(): String = "AtlasMapEffect.FlyToCoordinate(<redacted>)"
    }

    public data class SavedRouteSaved(val routeId: String) : AtlasMapEffect

    public data class SavedRouteLoaded(val route: Route) : AtlasMapEffect

    public data object HealthKitRouteBlocked : AtlasMapEffect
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
    private val gazetteerPort: AtlasGazetteerPort? = null,
    private val savedRouteLibrary: SavedRouteLibraryPort = resolveDefaultSavedRouteLibrary(storagePort),
    private val multiPackGazetteerPort: MultiPackGazetteerPort? = null,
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

    private var gazetteerJob: Job? = null
    private var gazetteerGeneration: Long = 0L
    private var gazetteerLoadedPackId: String? = null
    private var gazetteerEngine: OfflineGazetteerSearchEngine = OfflineGazetteerSearchEngine()
    private var lastSearchCameraCenter: GeoCoordinate? = null

    private var multiPackGazetteerSources: List<PackGazetteerSource> = emptyList()
    private var multiPackLoadedPackIds: Set<String>? = null
    private var multiPackCachedLocalIds: List<String> = emptyList()
    private var multiPackSearchEngine: OfflineGazetteerSearchEngine = OfflineGazetteerSearchEngine()
    private var catalogPacksById: Map<String, RegionPackCatalogDescriptor> = emptyMap()
    private var catalogDownloadProgressByPackId: Map<String, Double> = emptyMap()
    private var lastViewportCenter: GeoCoordinate? = null
    private var lastViewportZoom: Double? = null

    private var savedRoutesJob: Job? = null
    private var activeElevationScrubber: ElevationProfileScrubber = ElevationProfileScrubber.EMPTY
    private var activePlannedRouteSource: SavedRouteSource = SavedRouteSource.MANUAL
    private var activePlannedRouteOrigin: SourceProvider = SourceProvider.NATIVE_GPS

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

            AtlasMapIntent.OpenSearch -> openSearch()
            AtlasMapIntent.CloseSearch -> closeSearch()
            is AtlasMapIntent.UpdateSearchQuery -> updateSearchQuery(intent.query, intent.cameraCenter)
            is AtlasMapIntent.SelectSearchResultFlyTo -> selectSearchResultFlyTo(intent.result)
            is AtlasMapIntent.SelectSearchResultAddWaypoint -> selectSearchResultAddWaypoint(
                result = intent.result,
                riderOrigin = intent.riderOrigin,
                viewportOrigin = intent.viewportOrigin,
                packBBox = intent.packBBox,
                regionName = intent.regionName,
            )

            AtlasMapIntent.RefreshSavedRoutes -> refreshSavedRoutes()
            is AtlasMapIntent.SaveCurrentPlannedRoute -> saveCurrentPlannedRoute(intent.customTitle)
            is AtlasMapIntent.LoadSavedRouteForNavigation -> loadSavedRouteForNavigation(intent.routeId)
            is AtlasMapIntent.ToggleSavedRouteFavorite -> toggleSavedRouteFavorite(intent.routeId)
            is AtlasMapIntent.DeleteSavedRoute -> deleteSavedRoute(intent.routeId)
            is AtlasMapIntent.ImportGpxForNavigation -> importGpxForNavigation(intent.gpxXml)
            is AtlasMapIntent.RepeatPastRideAsRoute -> repeatPastRideAsRoute(intent.rideId, intent.reverse)
            is AtlasMapIntent.UpdateViewportContext -> updateViewportContext(
                centerLatDeg = intent.centerLatDeg,
                centerLonDeg = intent.centerLonDeg,
                zoom = intent.zoom,
            )
            is AtlasMapIntent.UpdateCatalogPacks -> updateCatalogPacks(
                catalogPacks = intent.catalogPacks,
                downloadProgressByPackId = intent.downloadProgressByPackId,
            )
            is AtlasMapIntent.DismissInlinePackOffer -> dismissInlinePackOffer(intent.packId)
            is AtlasMapIntent.RefreshMultiPackGazetteer -> refreshMultiPackGazetteer(intent.cameraCenter)
        }
    }

    /**
     * Pure 60/120 FPS elevation lookup along the active planned route geometry.
     * Never mutates [AtlasMapUiState] and never bumps fog revision.
     */
    public fun sampleElevationAt(fraction: Double): ElevationScrubSample? =
        activeElevationScrubber.sampleAt(fraction)

    public fun loadGazetteerEntries(
        entries: List<GazetteerEntry>,
        packId: String? = currentState.activeRegionPackId,
    ) {
        gazetteerGeneration++
        gazetteerJob?.cancel()
        gazetteerJob = null
        multiPackGazetteerSources = emptyList()
        multiPackLoadedPackIds = null
        multiPackCachedLocalIds = emptyList()
        multiPackSearchEngine = OfflineGazetteerSearchEngine()
        gazetteerEngine = OfflineGazetteerSearchEngine(entries)
        gazetteerLoadedPackId = packId
        updateState {
            it.copy(
                isGazetteerIndexing = false,
                searchableRegionCount = if (entries.isNotEmpty()) 1 else 0,
            )
        }
        val q = currentState.searchQuery
        if (currentState.isSearchOpen && q.isNotBlank()) {
            updateSearchQuery(q, lastSearchCameraCenter)
        }
    }

    public fun loadMultiPackGazetteerSources(
        sources: List<PackGazetteerSource>,
        cameraCenter: GeoCoordinate? = lastSearchCameraCenter ?: lastViewportCenter,
    ) {
        gazetteerGeneration++
        gazetteerJob?.cancel()
        gazetteerJob = null
        multiPackGazetteerSources = sources
        multiPackLoadedPackIds = sources.mapTo(LinkedHashSet()) { it.packId }
        multiPackCachedLocalIds = MultiPackGazetteerMerger.selectNearestPackIds(sources, cameraCenter)
        multiPackSearchEngine = MultiPackGazetteerMerger.buildEngine(sources, cameraCenter)
        updateState {
            it.copy(
                isGazetteerIndexing = false,
                searchableRegionCount = sources.size,
            )
        }
        val q = currentState.searchQuery
        if (currentState.isSearchOpen && q.isNotBlank()) {
            updateSearchQuery(q, cameraCenter)
        }
    }

    public fun openSearch() {
        updateState { it.copy(isSearchOpen = true, errorMessage = null) }
        if (multiPackGazetteerPort != null) {
            val currentDownloadedIds = currentState.regionPacks
                .asSequence()
                .filter { it.isDownloaded }
                .mapTo(LinkedHashSet()) { it.packId }
            if (currentDownloadedIds.isEmpty()) {
                clearMultiPackGazetteerCache(markEmpty = true)
                return
            }
            if (multiPackLoadedPackIds != currentDownloadedIds) {
                refreshMultiPackGazetteer(lastSearchCameraCenter ?: lastViewportCenter)
            }
            return
        }
        if (multiPackGazetteerSources.isNotEmpty()) return
        val packId = currentState.activeRegionPackId
        if (gazetteerPort != null && packId != null && gazetteerLoadedPackId != packId) {
            loadGazetteerForPack(packId)
        }
    }

    private fun clearMultiPackGazetteerCache(markEmpty: Boolean) {
        gazetteerGeneration++
        gazetteerJob?.cancel()
        gazetteerJob = null
        multiPackGazetteerSources = emptyList()
        multiPackCachedLocalIds = emptyList()
        multiPackSearchEngine = OfflineGazetteerSearchEngine()
        multiPackLoadedPackIds = if (markEmpty) emptySet() else null
        updateState {
            it.copy(
                isGazetteerIndexing = false,
                searchableRegionCount = 0,
                searchResults = emptyList(),
            )
        }
    }

    public fun closeSearch() {
        lastSearchCameraCenter = null
        updateState {
            it.copy(
                isSearchOpen = false,
                searchQuery = "",
                searchResults = emptyList(),
            )
        }
    }

    public fun updateSearchQuery(
        query: String,
        cameraCenter: GeoCoordinate? = null,
    ) {
        lastSearchCameraCenter = cameraCenter ?: lastSearchCameraCenter
        val activeCamera = cameraCenter ?: lastSearchCameraCenter ?: lastViewportCenter
        val unlockedIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
        val exploredResolver: ((GeoCoordinate) -> Boolean?)? = cellResolver?.let { fn ->
            { coord -> fn(coord)?.let { it in unlockedIds } ?: false }
        }
        val results = if (query.isBlank()) {
            emptyList()
        } else if (multiPackGazetteerSources.isNotEmpty()) {
            val nearestIds = MultiPackGazetteerMerger.selectNearestPackIds(multiPackGazetteerSources, activeCamera)
            if (nearestIds != multiPackCachedLocalIds) {
                multiPackCachedLocalIds = nearestIds
                multiPackSearchEngine = MultiPackGazetteerMerger.buildEngine(multiPackGazetteerSources, activeCamera)
            }
            multiPackSearchEngine.search(
                query = query,
                cameraCenter = activeCamera,
                exploredResolver = exploredResolver,
            )
        } else {
            gazetteerEngine.search(
                query = query,
                cameraCenter = activeCamera,
                exploredResolver = exploredResolver,
            )
        }
        updateState {
            it.copy(
                searchQuery = query,
                searchResults = results,
            )
        }
    }

    private fun updateViewportContext(
        centerLatDeg: Double,
        centerLonDeg: Double,
        zoom: Double,
    ) {
        if (!centerLatDeg.isFinite() || centerLatDeg !in -90.0..90.0 ||
            !centerLonDeg.isFinite() || centerLonDeg !in -180.0..180.0 ||
            !zoom.isFinite()
        ) {
            return
        }
        val center = GeoCoordinate(latDeg = centerLatDeg, lonDeg = centerLonDeg)
        lastViewportCenter = center
        lastViewportZoom = zoom
        updateState { state ->
            state.copy(
                cameraContext = resolveCameraContextForState(
                    state = state,
                    center = center,
                    zoom = zoom,
                ),
            )
        }
    }

    private fun updateCatalogPacks(
        catalogPacks: List<RegionPackCatalogDescriptor>,
        downloadProgressByPackId: Map<String, Double>,
    ) {
        catalogPacksById = catalogPacks.associateBy { it.packId }
        catalogDownloadProgressByPackId = downloadProgressByPackId
        updateState { state ->
            val installedBBoxes = computeInstalledPackBBoxes(state.regionPacks)
            val nextContext = resolveLatestCameraContext(state)
            state.copy(
                installedPackBBoxes = installedBBoxes,
                cameraContext = nextContext,
            )
        }
    }

    private fun dismissInlinePackOffer(rawPackId: String) {
        val packId = rawPackId.trim()
        if (packId.isEmpty()) return
        updateState { state ->
            if (packId in state.dismissedInlinePackOfferIds) {
                state
            } else {
                state.copy(dismissedInlinePackOfferIds = state.dismissedInlinePackOfferIds + packId)
            }
        }
    }

    private fun refreshMultiPackGazetteer(cameraCenter: GeoCoordinate? = null) {
        val effectiveCamera = cameraCenter ?: lastSearchCameraCenter ?: lastViewportCenter
        val downloadedPacks = currentState.regionPacks.filter { it.isDownloaded }
        val downloadedPackIds = downloadedPacks.mapTo(LinkedHashSet()) { it.packId }
        val mpPort = multiPackGazetteerPort
        val singlePort = gazetteerPort
        if (mpPort == null && singlePort == null) return
        if (downloadedPackIds.isEmpty()) {
            clearMultiPackGazetteerCache(markEmpty = true)
            return
        }

        gazetteerJob?.cancel()
        val generation = ++gazetteerGeneration
        updateState { it.copy(isGazetteerIndexing = true) }
        gazetteerJob = viewModelScope.launch {
            try {
                val loaded = runCancellableCatching {
                    if (mpPort != null) {
                        mpPort.loadSources(downloadedPackIds.toList(), effectiveCamera)
                    } else {
                        val fallbackPort = singlePort!!
                        downloadedPacks.mapNotNull { pack ->
                            val entries = fallbackPort.loadEntriesForPack(pack.packId)
                            val bbox = resolveBBoxForPackId(pack.packId)
                                ?: entries.firstOrNull()?.coordinate?.let { c ->
                                    RegionBBox(c.latDeg, c.latDeg, c.lonDeg, c.lonDeg)
                                }
                                ?: return@mapNotNull null
                            PackGazetteerSource(
                                packId = pack.packId,
                                regionLabel = RegionPackDisplayNames.localizedName(pack.packId, pack.name),
                                bbox = bbox,
                                entries = entries,
                            )
                        }
                    }
                }
                if (generation != gazetteerGeneration) return@launch
                loaded.fold(
                    onSuccess = { sources ->
                        multiPackGazetteerSources = sources
                        multiPackLoadedPackIds = downloadedPackIds
                        multiPackCachedLocalIds = MultiPackGazetteerMerger.selectNearestPackIds(sources, effectiveCamera)
                        multiPackSearchEngine = MultiPackGazetteerMerger.buildEngine(sources, effectiveCamera)
                        updateState { it.copy(searchableRegionCount = sources.size) }
                        val q = currentState.searchQuery
                        if (currentState.isSearchOpen && q.isNotBlank()) {
                            updateSearchQuery(q, effectiveCamera)
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить индекс поиска"))
                        }
                    },
                )
            } finally {
                if (generation == gazetteerGeneration) {
                    updateState { it.copy(isGazetteerIndexing = false) }
                }
            }
        }
    }

    private fun resolveBBoxForPackId(packId: String): RegionBBox? =
        catalogPacksById[packId]?.bboxOrNull ?: RegionPackDisplayNames.knownBBoxOrNull(packId)

    private fun computeInstalledPackBBoxes(regionPacks: List<RegionPack>): List<RegionBBox> =
        regionPacks
            .asSequence()
            .filter { it.isDownloaded }
            .mapNotNull { resolveBBoxForPackId(it.packId) }
            .distinct()
            .toList()

    private fun buildWorldPackDescriptors(state: AtlasMapUiState): List<WorldRegionPackDescriptor> {
        val storedById = state.regionPacks.associateBy { it.packId }
        val allIds = LinkedHashSet<String>()
        catalogPacksById.keys.forEach(allIds::add)
        storedById.keys.forEach(allIds::add)

        return allIds.mapNotNull { packId ->
            val cat = catalogPacksById[packId]
            val stored = storedById[packId]
            val bbox = cat?.bboxOrNull ?: RegionPackDisplayNames.knownBBoxOrNull(packId) ?: return@mapNotNull null
            val displayName = RegionPackDisplayNames.localizedName(packId, cat?.displayName ?: stored?.name)
            val totalHexes = when {
                stored != null && stored.totalRideableHexCount > 0L -> stored.totalRideableHexCount
                cat != null && cat.totalRideableHexCount > 0L -> cat.totalRideableHexCount
                else -> 0L
            }
            val sizeBytes = when {
                stored != null && stored.sizeBytes > 0L -> stored.sizeBytes
                cat != null && cat.sizeBytes > 0L -> cat.sizeBytes
                else -> 0L
            }
            WorldRegionPackDescriptor(
                packId = packId,
                displayName = displayName,
                bbox = bbox,
                sizeBytes = sizeBytes,
                totalRideableHexCount = totalHexes,
                isDownloaded = stored?.isDownloaded == true,
                downloadProgressFraction = catalogDownloadProgressByPackId[packId],
                regionGroup = cat?.regionGroup,
            )
        }
    }

    private fun resolveCameraContextForState(
        state: AtlasMapUiState,
        center: GeoCoordinate,
        zoom: Double,
    ): CameraRegionContext = WorldCameraContextResolver.resolve(
        cameraCenter = center,
        zoom = zoom,
        packs = buildWorldPackDescriptors(state),
        totalGlobalUnlockedHexCount = state.territory.totalHexCount,
        unlockedHexCountByPackId = state.unlockedHexCountByPackId,
        previousContext = state.cameraContext,
        downloadProgressByPackId = catalogDownloadProgressByPackId,
    )

    private fun resolveLatestCameraContext(state: AtlasMapUiState): CameraRegionContext {
        val center = lastViewportCenter
        val zoom = lastViewportZoom
        if (center != null && zoom != null) {
            return resolveCameraContextForState(state, center, zoom)
        }
        return CameraRegionContext.WorldOverview(
            totalGlobalUnlockedHexCount = state.territory.totalHexCount,
            downloadedPackCount = state.regionPacks.count { it.isDownloaded },
        )
    }

    private fun resolvePlannerInstalledBBoxes(explicitPackBBox: RegionBBox?): List<RegionBBox> =
        if (explicitPackBBox != null) emptyList() else currentState.installedPackBBoxes

    public fun selectSearchResultFlyTo(result: GazetteerSearchResult) {
        closeSearch()
        tryEmitEffect(
            AtlasMapEffect.FlyToCoordinate(
                coordinate = result.entry.coordinate,
                label = result.entry.nameRu,
            ),
        )
    }

    public fun selectSearchResultAddWaypoint(
        result: GazetteerSearchResult,
        riderOrigin: GeoCoordinate? = null,
        viewportOrigin: GeoCoordinate? = null,
        packBBox: RegionBBox? = null,
        regionName: String? = null,
    ) {
        closeSearch()
        if (!currentState.isExactRouteBuilderActive) {
            enterExactRouteBuilder()
        }
        tapMapForExactWaypoint(
            AtlasMapIntent.TapMapForExactWaypoint(
                coordinate = result.entry.coordinate,
                riderOrigin = riderOrigin,
                viewportOrigin = viewportOrigin,
                packBBox = packBBox,
                regionName = regionName,
                label = result.entry.nameRu,
            ),
        )
    }

    public fun refreshSavedRoutes() {
        savedRoutesJob?.cancel()
        savedRoutesJob = viewModelScope.launch {
            val result = runCancellableCatching {
                savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
            }
            result.fold(
                onSuccess = { list -> updateState { it.copy(savedRoutes = list) } },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить сохранённые маршруты"))
                    }
                },
            )
        }
    }

    public fun saveCurrentPlannedRoute(customTitle: String? = null) {
        val state = currentState
        val route = state.plannedRoute
        if (route == null) {
            updateState { it.copy(errorMessage = "Сначала постройте маршрут для сохранения") }
            return
        }
        // INVARIANT: Apple 5.1.3 — never persist any route derived from APPLE_HEALTHKIT into saved_routes / main.sqlite.
        if (activePlannedRouteOrigin.isHealthKit) {
            updateState { it.copy(errorMessage = HEALTHKIT_ROUTE_BLOCKED_RU) }
            tryEmitEffect(AtlasMapEffect.HealthKitRouteBlocked)
            return
        }
        val title = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: state.plannedRouteMetrics?.questTitle?.takeIf { it.isNotBlank() }
            ?: route.name.takeIf { it.isNotBlank() }
            ?: "Маршрут TraVerse"
        val regionPackId = state.focusedRegionPackId
            ?: state.activeRegionPackId
            ?: state.regionPacks.firstOrNull { it.isDownloaded }?.packId
            ?: state.regionPacks.firstOrNull()?.packId
            ?: DEFAULT_REGION_PACK_ID
        val waypoints = when {
            state.plannedNavigationWaypoints.size >= 2 -> state.plannedNavigationWaypoints
            state.exactWaypoints.isNotEmpty() -> state.exactWaypoints.map { it.coordinate }
            state.selectedRouteHexes.isNotEmpty() -> state.selectedRouteHexes.map { it.center }
            else -> {
                val decoded = QuestRouteMetricsCalculator.decodePolyline(
                    encoded = route.encodedPolyline,
                    precision = route.polylinePrecision,
                )
                when {
                    decoded.size >= 2 -> listOf(decoded.first(), decoded.last())
                    else -> decoded
                }
            }
        }
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
        val distanceMeters = route.distanceMeters.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val elevationGain = (state.plannedRouteMetrics?.elevationGainMeters
            ?: activeElevationScrubber.elevationGainMeters)
            .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val nominalKmh = when (state.activeBikeProfile) {
            BikeValhallaProfile.ROAD -> 24.0
            BikeValhallaProfile.LIGHT_GRAVEL -> 20.0
            BikeValhallaProfile.CITY -> 17.0
            BikeValhallaProfile.MTB -> 15.0
        }
        val estimatedMinutes = state.plannedRouteMetrics?.estimatedMinutes
            ?: ((distanceMeters / 1_000.0) / nominalKmh * 60.0)
                .roundToInt()
                .coerceAtLeast(1)
        val isLoop = state.exactRouteReturnToOrigin ||
            state.manualRouteReturnToOrigin ||
            state.smartLoopSectorTitleRu != null
        val saved = SavedRoute(
            id = nextWaypointId(),
            title = title,
            regionPackId = regionPackId,
            encodedPolyline6 = route.encodedPolyline,
            waypoints = waypoints,
            distanceMeters = distanceMeters,
            elevationGainMeters = elevationGain,
            estimatedMinutes = estimatedMinutes,
            bikeProfile = state.activeBikeProfile,
            roadPreference = state.routingPreferences.roadPreference,
            routeOptimization = state.routingPreferences.optimization,
            isLoop = isLoop,
            isFavorite = false,
            source = activePlannedRouteSource,
            createdAtMs = nowMs,
            lastUsedAtMs = nowMs,
        )
        viewModelScope.launch {
            val res = runCancellableCatching {
                savedRouteLibrary.saveRoute(saved, originSource = activePlannedRouteOrigin)
                savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
            }
            res.fold(
                onSuccess = { list ->
                    updateState { it.copy(savedRoutes = list, errorMessage = null) }
                    emitEffect(AtlasMapEffect.SavedRouteSaved(saved.id.value))
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось сохранить маршрут"))
                    }
                },
            )
        }
    }

    public fun loadSavedRouteForNavigation(routeId: String) {
        if (routeId.isBlank()) return
        cancelAllRouteJobs()
        val requestId = ++latestRouteRequestId
        routeJob = viewModelScope.launch {
            updateState { it.copy(isRoutingInProgress = true, errorMessage = null) }
            try {
                val res = runCancellableCatching {
                    val saved = savedRouteLibrary.getRoute(routeId) ?: return@runCancellableCatching null
                    if (requestId != latestRouteRequestId) return@runCancellableCatching null
                    val nowMs = clock.nowEpochMs().coerceAtLeast(saved.createdAtMs)
                    savedRouteLibrary.touchUsed(routeId, nowMs)
                    if (requestId != latestRouteRequestId) return@runCancellableCatching null
                    val refreshed = savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
                    saved to refreshed
                }
                if (requestId != latestRouteRequestId) return@launch
                res.fold(
                    onSuccess = { pair ->
                        if (pair == null) {
                            updateState { it.copy(errorMessage = "Сохранённый маршрут не найден") }
                            return@fold
                        }
                        val (saved, refreshedList) = pair
                        val route = saved.toDomainRoute()
                        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
                        val latLonCellResolver: ((Double, Double) -> HexId?)? =
                            cellResolver?.let { fn -> { lat, lon -> fn(GeoCoordinate(lat, lon)) } }
                        val predictedNew = ExactWaypointRoutePlanner.predictNewHexIds(
                            route = route,
                            alreadyUnlockedHexIds = unlockedHexIds,
                            cellResolver = latLonCellResolver,
                        )
                        val metrics = QuestRouteMetricsCalculator.compute(
                            route = route,
                            alreadyUnlockedHexIds = unlockedHexIds,
                            cellResolver = latLonCellResolver,
                            elevationResolver = elevationResolver,
                            profile = saved.bikeProfile,
                            regionName = saved.title,
                        )
                        val scrubber = buildElevationScrubber(route)
                        activeElevationScrubber = scrubber
                        activePlannedRouteSource = saved.source
                        activePlannedRouteOrigin = SourceProvider.NATIVE_GPS
                        val plannedWaypoints = saved.waypoints.map { wp ->
                            PlannedWaypoint(id = nextWaypointId(), coordinate = wp)
                        }
                        exactUndoStack = WaypointUndoStack.EMPTY
                        updateState {
                            it.copy(
                                plannedRoute = route,
                                plannedNavigationWaypoints = saved.waypoints,
                                plannedRouteMetrics = metrics,
                                predictedNewHexIds = predictedNew,
                                elevationScrubSamples = scrubber.samples,
                                exactWaypoints = plannedWaypoints,
                                canUndoWaypoint = false,
                                exactRouteReturnToOrigin = saved.isLoop,
                                activeBikeProfile = saved.bikeProfile,
                                routingPreferences = RoutingPreferences(
                                    roadPreference = saved.roadPreference,
                                    optimization = saved.routeOptimization,
                                ),
                                savedRoutes = refreshedList,
                                smartLoopSectorTitleRu = null,
                                manualRouteBuilderStatus = null,
                                errorMessage = null,
                            )
                        }
                        emitEffect(AtlasMapEffect.SavedRouteLoaded(route))
                        emitEffect(AtlasMapEffect.RouteComputed(route))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить сохранённый маршрут"))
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

    public fun toggleSavedRouteFavorite(routeId: String) {
        if (routeId.isBlank()) return
        viewModelScope.launch {
            val res = runCancellableCatching {
                val existing = savedRouteLibrary.getRoute(routeId) ?: return@runCancellableCatching null
                savedRouteLibrary.setFavorite(routeId, !existing.isFavorite)
                savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
            }
            res.fold(
                onSuccess = { list ->
                    if (list != null) {
                        updateState { it.copy(savedRoutes = list, errorMessage = null) }
                    }
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось обновить избранное"))
                    }
                },
            )
        }
    }

    public fun deleteSavedRoute(routeId: String) {
        if (routeId.isBlank()) return
        viewModelScope.launch {
            val res = runCancellableCatching {
                savedRouteLibrary.deleteRoute(routeId)
                savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
            }
            res.fold(
                onSuccess = { list ->
                    updateState { it.copy(savedRoutes = list, errorMessage = null) }
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось удалить маршрут"))
                    }
                },
            )
        }
    }

    public fun importGpxForNavigation(gpxXml: String) {
        cancelAllRouteJobs()
        updateState { it.copy(isRoutingInProgress = false) }
        // INVARIANT: GPX-to-Navigate creates ONLY a planned Route preview; NEVER writes to rides or unlocked_hexes.
        when (val imported = GpxRouteImporter.parse(gpxXml)) {
            is GpxRouteImportResult.Failure -> {
                val msg = when (imported.error) {
                    GpxImportError.EMPTY_INPUT -> "Файл GPX пуст"
                    GpxImportError.FILE_TOO_LARGE -> "Файл GPX превышает лимит 10 МБ"
                    GpxImportError.MALFORMED_XML -> "Некорректный формат GPX XML"
                    GpxImportError.TOO_MANY_POINTS -> "В GPX слишком много точек (лимит 50 000)"
                    GpxImportError.INSUFFICIENT_POINTS -> "В GPX недостаточно точек для маршрута"
                    GpxImportError.INVALID_COORDINATE -> "В GPX обнаружены некорректные координаты"
                }
                updateState { it.copy(isRoutingInProgress = false, errorMessage = msg) }
            }

            is GpxRouteImportResult.Success -> {
                val draft = imported.draft
                val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                val route = Route(
                    id = nextWaypointId(),
                    name = draft.title,
                    encodedPolyline = draft.encodedPolyline6,
                    polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
                    distanceMeters = draft.distanceMeters,
                    createdAtMs = nowMs,
                )
                val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
                val latLonCellResolver: ((Double, Double) -> HexId?)? =
                    cellResolver?.let { fn -> { lat, lon -> fn(GeoCoordinate(lat, lon)) } }
                val predictedNew = ExactWaypointRoutePlanner.predictNewHexIds(
                    route = route,
                    alreadyUnlockedHexIds = unlockedHexIds,
                    cellResolver = latLonCellResolver,
                )
                // Prefer DEM elevationResolver when available, falling back to GPX <ele> samples.
                val resolvedElevations = draft.points.mapIndexed { idx, pt ->
                    elevationResolver?.invoke(pt.latDeg, pt.lonDeg)?.takeIf { it.isFinite() }
                        ?: draft.elevationsMeters.getOrNull(idx)?.takeIf { it.isFinite() }
                }
                val scrubber = ElevationProfileScrubber.build(
                    routePoints = draft.points,
                    elevationSamplesMeters = resolvedElevations,
                )
                val metrics = QuestRouteMetricsCalculator.compute(
                    route = route,
                    alreadyUnlockedHexIds = unlockedHexIds,
                    cellResolver = latLonCellResolver,
                    elevationResolver = { lat, lon ->
                        elevationResolver?.invoke(lat, lon)?.takeIf { it.isFinite() }
                    },
                    profile = currentState.activeBikeProfile,
                    regionName = draft.title,
                ).let { base ->
                    val effectiveGain = if (base.elevationGainMeters > 0.0) {
                        base.elevationGainMeters
                    } else {
                        maxOf(scrubber.elevationGainMeters, draft.elevationGainMeters)
                    }
                    base.copy(
                        questTitle = draft.title,
                        elevationGainMeters = effectiveGain,
                        newHexCount = predictedNew.size,
                    )
                }
                activeElevationScrubber = scrubber
                activePlannedRouteSource = SavedRouteSource.IMPORTED_GPX
                activePlannedRouteOrigin = SourceProvider.FILE_IMPORT_GPX
                exactUndoStack = WaypointUndoStack.EMPTY
                val plannedWaypoints = draft.waypoints.map { wp ->
                    PlannedWaypoint(id = nextWaypointId(), coordinate = wp)
                }
                updateState {
                    it.copy(
                        isRoutingInProgress = false,
                        plannedRoute = route,
                        plannedNavigationWaypoints = draft.waypoints,
                        plannedRouteMetrics = metrics,
                        predictedNewHexIds = predictedNew,
                        elevationScrubSamples = scrubber.samples,
                        exactWaypoints = plannedWaypoints,
                        canUndoWaypoint = false,
                        exactRouteReturnToOrigin = draft.isLoop,
                        selectedRouteHexes = emptyList(),
                        smartLoopSectorTitleRu = null,
                        manualRouteBuilderStatus = null,
                        errorMessage = null,
                    )
                }
                tryEmitEffect(AtlasMapEffect.RouteComputed(route))
            }
        }
    }

    public fun repeatPastRideAsRoute(rideId: String, reverse: Boolean = false) {
        val parsedId = UuidV7.parseOrNull(rideId)
        if (parsedId == null) {
            updateState { it.copy(errorMessage = "Некорректный идентификатор заезда") }
            return
        }
        cancelAllRouteJobs()
        val requestId = ++latestRouteRequestId
        routeJob = viewModelScope.launch {
            updateState { it.copy(isRoutingInProgress = true, errorMessage = null) }
            try {
                val res = runCancellableCatching { storagePort.getRideById(parsedId) }
                if (requestId != latestRouteRequestId) return@launch
                res.fold(
                    onSuccess = { ride ->
                        if (ride == null) {
                            updateState { it.copy(errorMessage = "Заезд не найден") }
                            return@fold
                        }
                        // INVARIANT: Apple 5.1.3 — strictly prohibit APPLE_HEALTHKIT rides from entering saved_routes / main.sqlite.
                        if (ride.provenance.sourceProvider.isHealthKit) {
                            updateState { it.copy(errorMessage = HEALTHKIT_ROUTE_BLOCKED_RU) }
                            emitEffect(AtlasMapEffect.HealthKitRouteBlocked)
                            return@fold
                        }
                        val eligibleSegments = mutableListOf<List<com.traverse.domain.model.TrackPoint>>()
                        val excisedMotorizedBetween = mutableListOf<Boolean>()
                        var sawMotorizedSinceLastClean = false
                        for (segment in ride.track?.segments.orEmpty()) {
                            if (segment.suspectedMotorized) {
                                if (eligibleSegments.isNotEmpty()) {
                                    sawMotorizedSinceLastClean = true
                                }
                                continue
                            }
                            if (segment.points.isEmpty()) continue
                            if (eligibleSegments.isNotEmpty()) {
                                excisedMotorizedBetween.add(sawMotorizedSinceLastClean)
                            }
                            eligibleSegments.add(segment.points)
                            sawMotorizedSinceLastClean = false
                        }
                        val totalPoints = eligibleSegments.sumOf { it.size }
                        if (totalPoints < 2) {
                            updateState { it.copy(errorMessage = "У заезда недостаточно точек для повтора маршрута") }
                            return@fold
                        }
                        val orderedSegments = if (reverse) {
                            eligibleSegments.asReversed().map { it.asReversed() }
                        } else {
                            eligibleSegments
                        }
                        val orderedMotorizedGaps = if (reverse) {
                            excisedMotorizedBetween.asReversed()
                        } else {
                            excisedMotorizedBetween
                        }

                        val coords = mutableListOf<GeoCoordinate>()
                        val resolvedElevations = mutableListOf<Double?>()
                        fun appendTrackPoint(pt: com.traverse.domain.model.TrackPoint) {
                            val coord = GeoCoordinate(pt.latDeg, pt.lonDeg)
                            val prev = coords.lastOrNull()
                            if (prev != null &&
                                GeoMath.haversineMeters(prev.latDeg, prev.lonDeg, coord.latDeg, coord.lonDeg) < 0.01
                            ) {
                                return
                            }
                            coords.add(coord)
                            resolvedElevations.add(
                                pt.altitudeMeters?.takeIf { it.isFinite() }
                                    ?: elevationResolver?.invoke(pt.latDeg, pt.lonDeg)?.takeIf { it.isFinite() },
                            )
                        }

                        for (pt in orderedSegments.first()) {
                            appendTrackPoint(pt)
                        }
                        for (segIdx in 1 until orderedSegments.size) {
                            val prevPt = orderedSegments[segIdx - 1].last()
                            val nextPt = orderedSegments[segIdx].first()
                            val prevCoord = GeoCoordinate(prevPt.latDeg, prevPt.lonDeg)
                            val nextCoord = GeoCoordinate(nextPt.latDeg, nextPt.lonDeg)
                            val gapMeters = GeoMath.haversineMeters(
                                prevCoord.latDeg,
                                prevCoord.lonDeg,
                                nextCoord.latDeg,
                                nextCoord.lonDeg,
                            )
                            val hadExcisedMotorized = orderedMotorizedGaps[segIdx - 1]
                            val needsBridge = !gapMeters.isFinite() ||
                                gapMeters > REPEAT_RIDE_GAP_THRESHOLD_METERS ||
                                (hadExcisedMotorized && gapMeters > REPEAT_RIDE_EXCISED_MIN_BRIDGE_METERS)
                            if (needsBridge) {
                                val bridgeResult = runCancellableCatching {
                                    routingEngine.computeRouteWithPreferences(
                                        waypoints = listOf(prevCoord, nextCoord),
                                        profile = currentState.activeBikeProfile,
                                        preferences = currentState.routingPreferences,
                                        maxAlternates = 0,
                                    )
                                }
                                if (requestId != latestRouteRequestId) return@launch
                                val bridgeRoute = bridgeResult.getOrNull()?.primary
                                val bridgeCoords = bridgeRoute?.let {
                                    QuestRouteMetricsCalculator.decodePolyline(
                                        encoded = it.encodedPolyline,
                                        precision = it.polylinePrecision,
                                    )
                                }.orEmpty()
                                if (bridgeCoords.size < 2) {
                                    updateState {
                                        it.copy(
                                            errorMessage = REPEAT_RIDE_GAP_UNBRIDGEABLE_RU,
                                            manualRouteBuilderStatus = ManualRouteBuilderStatus.ROUTE_UNAVAILABLE,
                                        )
                                    }
                                    emitEffect(AtlasMapEffect.RouteUnavailable)
                                    return@launch
                                }
                                val startIdx = if (
                                    GeoMath.haversineMeters(
                                        coords.last().latDeg,
                                        coords.last().lonDeg,
                                        bridgeCoords.first().latDeg,
                                        bridgeCoords.first().lonDeg,
                                    ) <= 1.0
                                ) {
                                    1
                                } else {
                                    0
                                }
                                val endExclusive = if (
                                    bridgeCoords.size > startIdx &&
                                    GeoMath.haversineMeters(
                                        bridgeCoords.last().latDeg,
                                        bridgeCoords.last().lonDeg,
                                        nextCoord.latDeg,
                                        nextCoord.lonDeg,
                                    ) <= 1.0
                                ) {
                                    bridgeCoords.size - 1
                                } else {
                                    bridgeCoords.size
                                }
                                for (bi in startIdx until endExclusive) {
                                    val c = bridgeCoords[bi]
                                    coords.add(c)
                                    resolvedElevations.add(
                                        elevationResolver?.invoke(c.latDeg, c.lonDeg)?.takeIf { it.isFinite() },
                                    )
                                }
                            }
                            for (pt in orderedSegments[segIdx]) {
                                appendTrackPoint(pt)
                            }
                        }
                        if (coords.size < 2) {
                            updateState { it.copy(errorMessage = "У заезда недостаточно точек для повтора маршрута") }
                            return@fold
                        }
                        val encoded = QuestRouteMetricsCalculator.encodePolyline(
                            points = coords,
                            precision = Route.DEFAULT_POLYLINE_PRECISION,
                        )
                        var distMeters = 0.0
                        for (i in 1 until coords.size) {
                            val step = GeoMath.haversineMeters(
                                coords[i - 1].latDeg,
                                coords[i - 1].lonDeg,
                                coords[i].latDeg,
                                coords[i].lonDeg,
                            )
                            if (step.isFinite() && step > 0.0) distMeters += step
                        }
                        val baseTitle = ride.title?.trim()?.takeIf { it.isNotEmpty() } ?: "Повтор заезда"
                        val routeTitle = if (reverse) "$baseTitle (обратно)" else baseTitle
                        val route = Route(
                            id = nextWaypointId(),
                            name = routeTitle,
                            encodedPolyline = encoded,
                            polylinePrecision = Route.DEFAULT_POLYLINE_PRECISION,
                            distanceMeters = distMeters,
                            createdAtMs = clock.nowEpochMs().coerceAtLeast(0L),
                        )
                        val unlockedHexIds = currentState.territory.unlockedHexes.mapTo(HashSet()) { it.id }
                        val latLonCellResolver: ((Double, Double) -> HexId?)? =
                            cellResolver?.let { fn -> { lat, lon -> fn(GeoCoordinate(lat, lon)) } }
                        val predictedNew = ExactWaypointRoutePlanner.predictNewHexIds(
                            route = route,
                            alreadyUnlockedHexIds = unlockedHexIds,
                            cellResolver = latLonCellResolver,
                        )
                        val scrubber = ElevationProfileScrubber.build(
                            routePoints = coords,
                            elevationSamplesMeters = resolvedElevations,
                        )
                        val metrics = QuestRouteMetricsCalculator.compute(
                            route = route,
                            alreadyUnlockedHexIds = unlockedHexIds,
                            cellResolver = latLonCellResolver,
                            elevationResolver = elevationResolver,
                            profile = currentState.activeBikeProfile,
                            regionName = routeTitle,
                        ).copy(
                            questTitle = routeTitle,
                            elevationGainMeters = maxOf(scrubber.elevationGainMeters, 0.0),
                            newHexCount = predictedNew.size,
                        )
                        activeElevationScrubber = scrubber
                        activePlannedRouteSource = SavedRouteSource.PAST_RIDE
                        activePlannedRouteOrigin = ride.provenance.sourceProvider
                        exactUndoStack = WaypointUndoStack.EMPTY
                        updateState {
                            it.copy(
                                plannedRoute = route,
                                plannedNavigationWaypoints = listOf(coords.first(), coords.last()),
                                plannedRouteMetrics = metrics,
                                predictedNewHexIds = predictedNew,
                                elevationScrubSamples = scrubber.samples,
                                exactWaypoints = listOf(
                                    PlannedWaypoint(id = nextWaypointId(), coordinate = coords.first()),
                                    PlannedWaypoint(id = nextWaypointId(), coordinate = coords.last()),
                                ),
                                canUndoWaypoint = false,
                                selectedRouteHexes = emptyList(),
                                smartLoopSectorTitleRu = null,
                                manualRouteBuilderStatus = null,
                                errorMessage = null,
                            )
                        }
                        emitEffect(AtlasMapEffect.RouteComputed(route))
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить заезд"))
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

    private fun loadGazetteerForPack(packId: String) {
        val port = gazetteerPort ?: return
        gazetteerJob?.cancel()
        val generation = ++gazetteerGeneration
        updateState { it.copy(isGazetteerIndexing = true) }
        gazetteerJob = viewModelScope.launch {
            try {
                val loaded = runCancellableCatching { port.loadEntriesForPack(packId) }
                if (generation != gazetteerGeneration) return@launch
                loaded.fold(
                    onSuccess = { entries ->
                        gazetteerEngine = OfflineGazetteerSearchEngine(entries)
                        gazetteerLoadedPackId = packId
                        val q = currentState.searchQuery
                        if (currentState.isSearchOpen && q.isNotBlank()) {
                            updateSearchQuery(q, lastSearchCameraCenter)
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Не удалось загрузить индекс поиска"))
                        }
                    },
                )
            } finally {
                if (generation == gazetteerGeneration) {
                    updateState { it.copy(isGazetteerIndexing = false) }
                }
            }
        }
    }

    private fun buildElevationScrubber(route: Route): ElevationProfileScrubber {
        val resolver = elevationResolver ?: return ElevationProfileScrubber.EMPTY
        return ElevationProfileScrubber.build(route = route, elevationResolver = resolver)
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
                    val saved = runCancellableCatching {
                        savedRouteLibrary.listRoutes(regionPackId = null).map(SavedRouteSummary::fromSavedRoute)
                    }.getOrDefault(emptyList())
                    LoadResult(hexes, packs, countsByPack, remainingFreeQuests, saved)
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
                            val updated = current.copy(
                                territory = Territory(riderId = riderId, unlockedHexes = loaded.hexes),
                                regionPacks = loaded.packs,
                                activeRegionPackId = resolvedPackId,
                                unlockedHexCountByPackId = loaded.countsByPack,
                                remainingFreeSmartQuests = if (entitlementEngine != null) {
                                    loaded.remainingFreeSmartQuests
                                } else {
                                    current.remainingFreeSmartQuests
                                },
                                savedRoutes = loaded.savedRoutes,
                                installedPackBBoxes = computeInstalledPackBBoxes(loaded.packs),
                                errorMessage = null,
                            )
                            updated.copy(cameraContext = resolveLatestCameraContext(updated))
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
        val savedRoutes: List<SavedRouteSummary>,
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
                            val updated = current.copy(
                                territory = Territory(riderId = riderId, unlockedHexes = hexes),
                                regionPacks = resolvedPacks,
                                activeRegionPackId = resolvedPackId,
                                unlockedHexCountByPackId = countsByPack,
                                installedPackBBoxes = computeInstalledPackBBoxes(resolvedPacks),
                                errorMessage = null,
                            )
                            updated.copy(cameraContext = resolveLatestCameraContext(updated))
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
        val packChanged = currentState.activeRegionPackId != pack.packId
        if (packChanged) {
            gazetteerGeneration++
            gazetteerJob?.cancel()
            gazetteerJob = null
            gazetteerLoadedPackId = null
            gazetteerEngine = OfflineGazetteerSearchEngine()
        }
        updateState {
            it.copy(
                activeRegionPackId = pack.packId,
                smartLoopPaywallRequired = false,
                searchResults = if (packChanged) emptyList() else it.searchResults,
                isGazetteerIndexing = if (packChanged) false else it.isGazetteerIndexing,
                errorMessage = null,
            )
        }
        if (packChanged && gazetteerPort != null) {
            loadGazetteerForPack(pack.packId)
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
                            val scrubber = buildElevationScrubber(route)
                            activeElevationScrubber = scrubber
                            activePlannedRouteSource = SavedRouteSource.MANUAL
                            activePlannedRouteOrigin = SourceProvider.NATIVE_GPS
                            updateState {
                                it.copy(
                                    plannedRoute = route,
                                    plannedNavigationWaypoints = waypoints,
                                    elevationScrubSamples = scrubber.samples,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(route))
                        } else {
                            activeElevationScrubber = ElevationProfileScrubber.EMPTY
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedNavigationWaypoints = emptyList(),
                                    elevationScrubSamples = emptyList(),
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
        activeElevationScrubber = ElevationProfileScrubber.EMPTY
        updateState {
            it.copy(
                plannedRoute = null,
                plannedNavigationWaypoints = emptyList(),
                plannedRouteMetrics = null,
                predictedNewHexIds = emptySet(),
                elevationScrubSamples = emptyList(),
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
        val manualInstalledBBoxes = resolvePlannerInstalledBBoxes(intent.packBBox)
        when (
            val outcome = if (manualInstalledBBoxes.isNotEmpty()) {
                ManualHexRoutePlanner.toggleHexAtCoordinate(
                    tap = intent.tap,
                    current = currentState.selectedRouteHexes,
                    unlockedHexIds = unlockedHexIds,
                    installedPackBBoxes = manualInstalledBBoxes,
                    cellResolver = resolver,
                    centerResolver = centerResolver,
                )
            } else {
                ManualHexRoutePlanner.toggleHexAtCoordinate(
                    tap = intent.tap,
                    current = currentState.selectedRouteHexes,
                    unlockedHexIds = unlockedHexIds,
                    activePackBBox = intent.packBBox,
                    cellResolver = resolver,
                    centerResolver = centerResolver,
                )
            }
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
                plannedNavigationWaypoints = emptyList(),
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
        val exactInstalledBBoxes = resolvePlannerInstalledBBoxes(context.packBBox)
        when (
            val outcome = if (exactInstalledBBoxes.isNotEmpty()) {
                ExactWaypointRoutePlanner.tapMap(
                    tap = intent.coordinate,
                    current = previous,
                    installedPackBBoxes = exactInstalledBBoxes,
                    hitRadiusMeters = intent.hitRadiusMeters,
                    label = intent.label,
                    nextId = ::nextWaypointId,
                )
            } else {
                ExactWaypointRoutePlanner.tapMap(
                    tap = intent.coordinate,
                    current = previous,
                    activePackBBox = context.packBBox,
                    hitRadiusMeters = intent.hitRadiusMeters,
                    label = intent.label,
                    nextId = ::nextWaypointId,
                )
            }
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
                installedPackBBoxes = resolvePlannerInstalledBBoxes(context.packBBox),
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
                plannedNavigationWaypoints = emptyList(),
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
        val exactInstalledBBoxes = resolvePlannerInstalledBBoxes(context.packBBox)
        val valhallaWaypoints = ExactWaypointRoutePlanner.buildValhallaWaypoints(
            waypoints = waypoints,
            riderOrigin = context.riderOrigin,
            activePackBBox = context.packBBox,
            returnToOrigin = returnToOrigin,
            viewportOrigin = context.viewportOrigin,
            installedPackBBoxes = exactInstalledBBoxes,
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
                        installedPackBBoxes = exactInstalledBBoxes,
                    )
                }
                if (requestId != latestRouteRequestId) return@launch
                result.fold(
                    onSuccess = { evaluation ->
                        if (evaluation != null) {
                            val scrubber = buildElevationScrubber(evaluation.route)
                            activeElevationScrubber = scrubber
                            activePlannedRouteSource = SavedRouteSource.MANUAL
                            activePlannedRouteOrigin = SourceProvider.NATIVE_GPS
                            updateState {
                                it.copy(
                                    plannedRoute = evaluation.route,
                                    plannedNavigationWaypoints = valhallaWaypoints,
                                    plannedRouteMetrics = evaluation.metrics,
                                    predictedNewHexIds = evaluation.predictedNewHexIds,
                                    elevationScrubSamples = scrubber.samples,
                                    smartLoopSectorTitleRu = null,
                                    manualRouteBuilderStatus = null,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(evaluation.route))
                        } else {
                            activeElevationScrubber = ElevationProfileScrubber.EMPTY
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedNavigationWaypoints = emptyList(),
                                    plannedRouteMetrics = null,
                                    predictedNewHexIds = emptySet(),
                                    elevationScrubSamples = emptyList(),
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
                        installedPackBBoxes = resolvePlannerInstalledBBoxes(packBBox),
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
                            val scrubber = buildElevationScrubber(loopResult.route)
                            activeElevationScrubber = scrubber
                            activePlannedRouteSource = SavedRouteSource.SMART_LOOP
                            activePlannedRouteOrigin = SourceProvider.NATIVE_GPS
                            exactUndoStack = WaypointUndoStack.EMPTY
                            updateState {
                                it.copy(
                                    plannedRoute = loopResult.route,
                                    plannedNavigationWaypoints = loopResult.candidate.waypoints,
                                    plannedRouteMetrics = loopResult.metrics,
                                    predictedNewHexIds = predictedNew,
                                    elevationScrubSamples = scrubber.samples,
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
            installedPackBBoxes = resolvePlannerInstalledBBoxes(packBBox),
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
                            val scrubber = buildElevationScrubber(route)
                            activeElevationScrubber = scrubber
                            activePlannedRouteSource = SavedRouteSource.MANUAL
                            activePlannedRouteOrigin = SourceProvider.NATIVE_GPS
                            updateState {
                                it.copy(
                                    plannedRoute = route,
                                    plannedNavigationWaypoints = waypoints,
                                    plannedRouteMetrics = metrics,
                                    elevationScrubSamples = scrubber.samples,
                                    manualRouteBuilderStatus = null,
                                    errorMessage = null,
                                )
                            }
                            emitEffect(AtlasMapEffect.RouteComputed(route))
                        } else {
                            activeElevationScrubber = ElevationProfileScrubber.EMPTY
                            updateState {
                                it.copy(
                                    plannedRoute = null,
                                    plannedNavigationWaypoints = emptyList(),
                                    plannedRouteMetrics = null,
                                    elevationScrubSamples = emptyList(),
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

    private companion object {
        const val DEFAULT_REGION_PACK_ID: String = "ru-mow-moscow"
        const val REPEAT_RIDE_GAP_THRESHOLD_METERS: Double = 120.0
        const val REPEAT_RIDE_EXCISED_MIN_BRIDGE_METERS: Double = 5.0
        const val REPEAT_RIDE_GAP_UNBRIDGEABLE_RU: String =
            "Заезд содержит разрыв трека, который не удалось соединить по дорогам"
        const val HEALTHKIT_ROUTE_BLOCKED_RU: String =
            "Данные Apple Health хранятся только локально и не могут сохраняться как маршруты (Apple 5.1.3)"
    }
}
