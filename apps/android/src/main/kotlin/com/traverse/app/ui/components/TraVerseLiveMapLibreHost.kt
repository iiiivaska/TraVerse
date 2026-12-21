package com.traverse.app.ui.components

import android.annotation.SuppressLint
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewConfiguration
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.traverse.adapters.nativebridge.FogFrameOutcome
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.ui.io.AndroidLocationSignalSample
import com.traverse.app.ui.io.CompassHeadingSample
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.CameraTrackingSnapshot
import com.traverse.domain.navigation.MapCameraTrackingEngine
import com.traverse.domain.navigation.MapCameraTrackingMode
import com.traverse.domain.quest.ExactWaypointRoutePlanner
import com.traverse.domain.quest.ManualHexRoutePlanner
import com.traverse.domain.quest.PlannedWaypoint
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.quest.SelectedRouteHex
import com.traverse.mapfog.FogGeometryBuffer
import com.traverse.mapfog.FogLodMode
import com.traverse.mapfog.FogTintRgba
import com.traverse.mapfog.FogVisualConfig
import com.traverse.mapfog.MapEngineController
import com.traverse.presentation.atlas.AtlasMapIntent
import com.traverse.presentation.atlas.FogDisplayMode
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

data class MapLayerVisibility(
    val showFog: Boolean = true,
    val showCycleways: Boolean = true,
    val showRelief: Boolean = false,
    val showBuildings3d: Boolean = true,
)

internal object TraVerseFogStylePolicy {
    const val LIGHT_TARGET_FOG_OPACITY: Float = 0.20f
    const val DARK_TARGET_FOG_OPACITY: Float = 0.50f
    const val LIGHT_FRONTIER_STROKE_ALPHA: Float = 0.58f
    const val DARK_FRONTIER_STROKE_ALPHA: Float = 0.68f
    const val LIGHT_FRONTIER_HALO_ALPHA: Float = 0.07f
    const val DARK_FRONTIER_HALO_ALPHA: Float = 0.11f

    // INVARIANT: packages/map-fog-engine clamps shader u_opacity to [0.70, 0.85]; pre-blending tint
    // from ground -> fog by (targetAlpha / 0.70) achieves exact 20% daylight / 50% night ground haze.
    fun buildFogVisualConfig(theme: TvTheme): FogVisualConfig {
        val shaderOpacity = FogVisualConfig.MIN_OPACITY.toFloat()
        val targetAlpha = if (theme.isDarkAppearance) DARK_TARGET_FOG_OPACITY else LIGHT_TARGET_FOG_OPACITY
        val blend = (targetAlpha / shaderOpacity).coerceIn(0f, 1f)
        val ground = theme.mapFog.ground
        val fog = theme.mapFog.fog
        val tintR = ground.red + (fog.red - ground.red) * blend
        val tintG = ground.green + (fog.green - ground.green) * blend
        val tintB = ground.blue + (fog.blue - ground.blue) * blend
        val frontierStroke = theme.mapFog.frontierStroke
        val frontierHalo = theme.mapFog.frontierHalo
        val strokeAlpha = if (theme.isDarkAppearance) DARK_FRONTIER_STROKE_ALPHA else LIGHT_FRONTIER_STROKE_ALPHA
        val haloAlpha = if (theme.isDarkAppearance) DARK_FRONTIER_HALO_ALPHA else LIGHT_FRONTIER_HALO_ALPHA

        return FogVisualConfig(
            opacity = FogVisualConfig.MIN_OPACITY,
            fogTintRgba = FogTintRgba(tintR, tintG, tintB, targetAlpha),
            frontierStrokeRgba = FogTintRgba(
                frontierStroke.red,
                frontierStroke.green,
                frontierStroke.blue,
                strokeAlpha,
            ),
            frontierHaloRgba = FogTintRgba(
                frontierHalo.red,
                frontierHalo.green,
                frontierHalo.blue,
                haloAlpha,
            ),
        )
    }
}

internal object LiveMapOverlayPolicy {
    fun shouldRenderPlannedRoute(
        backdrop: AtlasBackdropStyle,
        isManualRouteBuilderActive: Boolean,
        isExactRouteBuilderActive: Boolean,
        hasPlannedRoute: Boolean,
    ): Boolean {
        if (backdrop == AtlasBackdropStyle.COLD_START_FOG || backdrop == AtlasBackdropStyle.PRIVACY_ZONE_EDIT) {
            return false
        }
        if (hasPlannedRoute) return true
        return !isManualRouteBuilderActive && !isExactRouteBuilderActive
    }

    fun shouldRenderExploredCells(backdrop: AtlasBackdropStyle): Boolean =
        backdrop != AtlasBackdropStyle.COLD_START_FOG
}

internal object ManualRouteMapInteractionPolicy {
    fun shouldHandleBuilderMapClick(
        backdrop: AtlasBackdropStyle,
        isManualRouteBuilderActive: Boolean,
    ): Boolean = backdrop == AtlasBackdropStyle.STANDARD_QUEST && isManualRouteBuilderActive

    fun shouldShowManualHexOverlays(
        backdrop: AtlasBackdropStyle,
        isManualRouteBuilderActive: Boolean,
        selectedHexCount: Int,
    ): Boolean = selectedHexCount > 0 &&
        backdrop == AtlasBackdropStyle.STANDARD_QUEST &&
        isManualRouteBuilderActive

    fun shouldHandleExactWaypointClick(
        backdrop: AtlasBackdropStyle,
        isExactRouteBuilderActive: Boolean,
    ): Boolean = backdrop == AtlasBackdropStyle.STANDARD_QUEST && isExactRouteBuilderActive

    fun shouldShowExactWaypointOverlays(
        backdrop: AtlasBackdropStyle,
        isExactRouteBuilderActive: Boolean,
        waypointCount: Int,
    ): Boolean = waypointCount > 0 &&
        backdrop == AtlasBackdropStyle.STANDARD_QUEST &&
        isExactRouteBuilderActive
}

internal object LiveMapCameraPolicy {
    const val DEFAULT_RECENTER_ZOOM: Double = 13.5
    const val WAYPOINT_DRAG_DEBOUNCE_MS: Long = 120L
    val DEFAULT_FALLBACK_CENTER: GeoCoordinate = GeoCoordinate(55.7245, 37.5845)

    fun shouldActivateLocationComponent(
        hasLocationPermission: Boolean,
        isStyleLoaded: Boolean,
    ): Boolean = hasLocationPermission && isStyleLoaded

    fun shouldApplyFollowCameraUpdate(backdrop: AtlasBackdropStyle): Boolean =
        backdrop != AtlasBackdropStyle.PRIVACY_ZONE_EDIT

    fun shouldEnableMapScrollGestures(
        backdrop: AtlasBackdropStyle,
        isPrivacyCenterLocked: Boolean,
    ): Boolean = !(backdrop == AtlasBackdropStyle.PRIVACY_ZONE_EDIT && isPrivacyCenterLocked)

    fun shouldPropagateCameraMoveToPrivacyCenter(
        backdrop: AtlasBackdropStyle,
        isPrivacyCenterLocked: Boolean,
    ): Boolean = backdrop == AtlasBackdropStyle.PRIVACY_ZONE_EDIT && !isPrivacyCenterLocked

    fun resolveRecenterTarget(
        hasLocationPermission: Boolean,
        lastKnownUserLocation: GeoCoordinate?,
        installedPackBBox: RegionPackCatalogBBox?,
    ): GeoCoordinate {
        if (hasLocationPermission && lastKnownUserLocation != null) {
            return lastKnownUserLocation
        }
        if (installedPackBBox != null) {
            return GeoCoordinate(
                latDeg = (installedPackBBox.minLat + installedPackBBox.maxLat) * 0.5,
                lonDeg = (installedPackBBox.minLon + installedPackBBox.maxLon) * 0.5,
            )
        }
        return DEFAULT_FALLBACK_CENTER
    }
}

internal data class DebugCameraOverride(
    val latDeg: Double,
    val lonDeg: Double,
    val zoom: Double,
)

internal class LiveMapHost(
    val graph: TraVerseAppGraph,
    val preview: Boolean,
    val debugCameraOverride: DebugCameraOverride? = null,
) {
    val downloadState: StateFlow<RegionPackDownloadUiState>
        get() = graph.regionPackInstallCoordinator.uiState

    val fogUnionCache: FogUnionGeometryCache = FogUnionGeometryCache()

    private val cameraEngine = MapCameraTrackingEngine(
        initialMode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
        reduceMotion = false,
    )

    private val _cameraSnapshot = MutableStateFlow(cameraEngine.currentSnapshot())
    val cameraSnapshot: StateFlow<CameraTrackingSnapshot> = _cameraSnapshot.asStateFlow()

    private val _recenterTrigger = MutableStateFlow(0L)
    val recenterTrigger: StateFlow<Long> = _recenterTrigger.asStateFlow()

    private val _hasLocationPermission = MutableStateFlow(false)
    val hasLocationPermission: StateFlow<Boolean> = _hasLocationPermission.asStateFlow()

    private val _layerVisibility = MutableStateFlow(MapLayerVisibility())
    val layerVisibility: StateFlow<MapLayerVisibility> = _layerVisibility.asStateFlow()

    private val _elevationScrubCoordinate = MutableStateFlow<GeoCoordinate?>(null)
    val elevationScrubCoordinate: StateFlow<GeoCoordinate?> = _elevationScrubCoordinate.asStateFlow()

    private val _bottomMapPaddingPx = MutableStateFlow(0)
    val bottomMapPaddingPx: StateFlow<Int> = _bottomMapPaddingPx.asStateFlow()

    private val _activeCameraCenter = MutableStateFlow<GeoCoordinate?>(null)
    val activeCameraCenter: StateFlow<GeoCoordinate?> = _activeCameraCenter.asStateFlow()

    fun updateLocationPermission(granted: Boolean) {
        _hasLocationPermission.value = granted
    }

    fun updateReduceMotion(enabled: Boolean, nowMs: Long = System.currentTimeMillis(), isActiveRideRecording: Boolean = false) {
        synchronized(cameraEngine) {
            _cameraSnapshot.value = cameraEngine.setReduceMotion(enabled, nowMs, isActiveRideRecording)
        }
    }

    fun requestRecenter() {
        _recenterTrigger.value = _recenterTrigger.value + 1L
    }

    fun cycleTrackingMode(
        nowMs: Long = System.currentTimeMillis(),
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val next = synchronized(cameraEngine) {
            cameraEngine.onCycleTrackingButtonTapped(nowMs, isActiveRideRecording)
        }
        _cameraSnapshot.value = next
        _recenterTrigger.value = _recenterTrigger.value + 1L
        return next
    }

    fun resetCompassToNorth(
        nowMs: Long = System.currentTimeMillis(),
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val next = synchronized(cameraEngine) {
            cameraEngine.onCompassRoseTapped(nowMs, isActiveRideRecording)
        }
        _cameraSnapshot.value = next
        return next
    }

    fun recenterInHud(nowMs: Long = System.currentTimeMillis()): CameraTrackingSnapshot {
        val next = synchronized(cameraEngine) {
            cameraEngine.onManualRecenterInHud(nowMs, isActiveRideRecording = true)
        }
        _cameraSnapshot.value = next
        _recenterTrigger.value = _recenterTrigger.value + 1L
        return next
    }

    fun onUserMapGesture(
        nowMs: Long = System.currentTimeMillis(),
        currentBearingDeg: Double? = null,
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val next = synchronized(cameraEngine) {
            cameraEngine.onUserPanOrRotateGesture(nowMs, currentBearingDeg, isActiveRideRecording)
        }
        _cameraSnapshot.value = next
        return next
    }

    fun onLocationSignal(
        signal: AndroidLocationSignalSample,
        compassSample: CompassHeadingSample? = null,
        isActiveRideRecording: Boolean = false,
    ) {
        val coord = signal.coordinate ?: return
        val next = synchronized(cameraEngine) {
            cameraEngine.onLocationUpdate(
                fix = coord,
                speedMps = signal.speedMps,
                gpsCourseDeg = signal.bearingDeg,
                compassHeadingDeg = compassSample?.headingDeg,
                compassAccuracyDeg = compassSample?.accuracyDeg,
                nowMs = signal.timestampMs,
                isActiveRideRecording = isActiveRideRecording,
            )
        }
        _cameraSnapshot.value = next
    }

    fun onCompassUpdate(
        sample: CompassHeadingSample,
        speedMps: Double?,
        isActiveRideRecording: Boolean = false,
    ) {
        val next = synchronized(cameraEngine) {
            cameraEngine.onCompassUpdate(
                compassHeadingDeg = sample.headingDeg,
                compassAccuracyDeg = sample.accuracyDeg,
                speedMps = speedMps,
                nowMs = sample.timestampMs,
                isActiveRideRecording = isActiveRideRecording,
            )
        }
        _cameraSnapshot.value = next
    }

    fun onHudTick(
        nowMs: Long = System.currentTimeMillis(),
        isActiveRideRecording: Boolean = false,
    ) {
        val next = synchronized(cameraEngine) {
            cameraEngine.onTick(nowMs, isActiveRideRecording)
        }
        _cameraSnapshot.value = next
    }

    fun updateLayerVisibility(transform: (MapLayerVisibility) -> MapLayerVisibility) {
        val next = transform(_layerVisibility.value)
        _layerVisibility.value = next
        graph.atlasMapViewModel.onIntent(AtlasMapIntent.ToggleFogOverlay(next.showFog))
    }

    fun updateElevationScrubCoordinate(coordinate: GeoCoordinate?) {
        _elevationScrubCoordinate.value = coordinate
    }

    fun updateBottomMapPaddingPx(paddingPx: Int) {
        _bottomMapPaddingPx.value = paddingPx.coerceAtLeast(0)
    }

    internal fun updateActiveCameraCenter(center: GeoCoordinate?) {
        _activeCameraCenter.value = center
    }

    fun resolveInstalledPackDir(state: RegionPackDownloadUiState): File? {
        if (state is RegionPackDownloadUiState.Installed) {
            if (File(state.packDir, "basemap.pmtiles").isFile) {
                return state.packDir
            }
        }
        val fallback = graph.regionPackDirectory
        return if (File(fallback, "basemap.pmtiles").isFile) fallback else null
    }

    fun resolvePackBBox(state: RegionPackDownloadUiState): RegionPackCatalogBBox? {
        if (state is RegionPackDownloadUiState.Installed && state.bbox != null) {
            return state.bbox
        }
        val activePackId = graph.localPreferences.activeRegionPackId
        return graph.regionPackInstallCoordinator.catalog.value
            ?.packs
            ?.firstOrNull { it.packId == activePackId }
            ?.bbox
    }
}

internal val LocalMapHost = staticCompositionLocalOf<LiveMapHost?> { null }

internal val moscowQuestWaypoints =
    listOf(
        GeoCoordinate(55.7313, 37.6001),
        GeoCoordinate(55.7270, 37.5917),
        GeoCoordinate(55.7220, 37.5824),
        GeoCoordinate(55.7186, 37.5744),
        GeoCoordinate(55.7130, 37.5648),
        GeoCoordinate(55.7115, 37.5551),
    )

private fun Color.css() =
    "rgb(${(red * 255).toInt()},${(green * 255).toInt()},${(blue * 255).toInt()})"

internal fun offlineStyle(tiles: File, theme: TvTheme, relief: Boolean): String =
    offlineStyle(
        overviewTiles = null,
        regionalTiles = tiles,
        regionalPackBBox = null,
        theme = theme,
        relief = relief,
    )

internal fun offlineStyle(
    overviewTiles: File?,
    regionalTiles: File?,
    regionalPackBBox: RegionPackCatalogBBox?,
    theme: TvTheme,
    relief: Boolean,
): String {
    val m = theme.mapFog
    fun layer(
        id: String,
        type: String,
        sourceId: String,
        sourceLayer: String,
        paint: String,
        filter: String = "",
        layout: String = "",
        minZoom: Int? = null,
    ): String {
        val minZoomFragment = if (minZoom != null) """"minzoom":$minZoom,""" else ""
        val layoutFragment = if (layout.isNotEmpty()) """"layout":{$layout},""" else ""
        return """{"id":"$id","type":"$type","source":"$sourceId","source-layer":"$sourceLayer",$minZoomFragment$filter$layoutFragment"paint":{$paint}}"""
    }

    val sources = mutableListOf<String>()
    if (overviewTiles != null) {
        sources += """"overview":{"type":"vector","url":"pmtiles://file://${overviewTiles.absolutePath}","attribution":"$OSM_ATTRIBUTION"}"""
    }
    if (regionalTiles != null) {
        sources += """"regional":{"type":"vector","url":"pmtiles://file://${regionalTiles.absolutePath}","attribution":"$OSM_ATTRIBUTION"}"""
    }
    if (regionalTiles != null && regionalPackBBox != null) {
        val minLon = regionalPackBBox.minLon
        val minLat = regionalPackBBox.minLat
        val maxLon = regionalPackBBox.maxLon
        val maxLat = regionalPackBBox.maxLat
        sources += """"regional-mask":{"type":"geojson","data":{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[$minLon,$minLat],[$maxLon,$minLat],[$maxLon,$maxLat],[$minLon,$maxLat],[$minLon,$minLat]]]}}}"""
    }
    sources += """"manual-hex-polygons":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"manual-hex-pins":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"exact-waypoint-pins":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"elevation-scrub":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"route":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_MASK_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-180,-85],[180,-85],[180,85],[-180,85],[-180,-85]]]}}]}}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""

    val layers = mutableListOf<String>()
    layers += """{"id":"ground","type":"background","paint":{"background-color":"${m.groundHex}"}}"""

    if (overviewTiles != null) {
        // INVARIANT: no maxzoom cap on overview layers so MapLibre overzooms z6 everywhere outside a downloaded regional pack.
        layers += layer("overview-landcover", "fill", "overview", "landcover", """"fill-color":"${m.groundHex}","fill-opacity":0.65""")
        layers += layer("overview-landuse", "fill", "overview", "landuse", """"fill-color":"${m.groundHex}"""")
        layers += layer("overview-parks", "fill", "overview", "park", """"fill-color":"${m.parkHex}","fill-opacity":0.85""")
        layers += layer("overview-water", "fill", "overview", "water", """"fill-color":"${m.waterHex}"""")
        layers += layer("overview-waterways", "line", "overview", "waterway", """"line-color":"${m.waterStrokeHex}","line-width":1.0""")
        layers += layer(
            "overview-boundaries",
            "line",
            "overview",
            "boundary",
            """"line-color":"${m.roadCasingHex}","line-width":1.0,"line-dasharray":[4,3]""",
        )
        layers += layer(
            "overview-roads",
            "line",
            "overview",
            "transportation",
            """"line-color":"${m.roadFillHex}","line-width":["interpolate",["linear"],["zoom"],2,0.5,6,1.6,10,2.4]""",
        )
        layers += layer(
            "overview-places",
            "circle",
            "overview",
            "place",
            """"circle-color":"${theme.colors.inkSecondary.css()}","circle-radius":["interpolate",["linear"],["zoom"],1,1.5,6,3.2]""",
        )
    }

    if (regionalTiles != null && regionalPackBBox != null) {
        // INVARIANT: cover coarse z6 overview vectors strictly inside packBBox at street zooms z7+.
        layers += """{"id":"regional-ground","type":"fill","source":"regional-mask","minzoom":7,"paint":{"fill-color":"${m.groundHex}","fill-opacity":1.0}}"""
    }

    if (regionalTiles != null) {
        val regionalMinZoom = if (overviewTiles != null) 7 else null
        layers += layer("landuse", "fill", "regional", "landuse", """"fill-color":"${m.groundHex}"""", minZoom = regionalMinZoom)
        layers += layer(
            "parks",
            "fill",
            "regional",
            "park",
            """"fill-color":"${m.parkHex}","fill-opacity":0.92""",
            minZoom = regionalMinZoom,
        )
        layers += layer("water", "fill", "regional", "water", """"fill-color":"${m.waterHex}"""", minZoom = regionalMinZoom)
        layers += layer(
            "water-stroke",
            "line",
            "regional",
            "water",
            """"line-color":"${m.waterStrokeHex}","line-width":1.6""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "roads-casing",
            "line",
            "regional",
            "transportation",
            """"line-color":"${m.roadCasingHex}","line-width":["interpolate",["linear"],["zoom"],11,1.6,16,6.2]""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "roads",
            "line",
            "regional",
            "transportation",
            """"line-color":"${m.roadFillHex}","line-width":["interpolate",["linear"],["zoom"],11,0.8,16,4.0]""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "cycleways",
            "line",
            "regional",
            "transportation",
            """"line-color":"${m.cyclewayHex}","line-width":2.2,"line-dasharray":[6,4]""",
            filter = """"filter":["==","class","cycleway"],""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "buildings-3d",
            "fill-extrusion",
            "regional",
            "building",
            """"fill-extrusion-color":"${m.buildingHex}","fill-extrusion-opacity":0.52,"fill-extrusion-height":["*",["to-number",["get","render_height"],4],${if (relief) 1.5 else 1.0}]""",
            minZoom = regionalMinZoom,
        )
    }

    // O(K) Sparse Marching-Squares Vector Union Fog mask sits cleanly above 3D buildings with 0 interior webbing.
    val fogTargetOpacity = if (theme.isDarkAppearance) {
        TraVerseFogStylePolicy.DARK_TARGET_FOG_OPACITY
    } else {
        TraVerseFogStylePolicy.LIGHT_TARGET_FOG_OPACITY
    }
    val frontierTargetOpacity = if (theme.isDarkAppearance) {
        TraVerseFogStylePolicy.DARK_FRONTIER_STROKE_ALPHA
    } else {
        TraVerseFogStylePolicy.LIGHT_FRONTIER_STROKE_ALPHA
    }
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_MASK_ID}","type":"fill","source":"${SparseFogUnionBuilder.SOURCE_FOG_MASK_ID}","paint":{"fill-color":"${m.fogHex}","fill-opacity":$fogTargetOpacity}}"""

    if (regionalTiles != null) {
        val regionalMinZoom = if (overviewTiles != null) 7 else null
        // Subtle basemap read-through layers sit above the vector fog mask so streets, parks, and rivers
        // remain legible through airy 20% daylight / 50% night fog while staying crisp over explored areas.
        val hintParkOpacity = if (theme.isDarkAppearance) 0.24 else 0.44
        val hintWaterOpacity = if (theme.isDarkAppearance) 0.30 else 0.48
        val hintRoadCasingOpacity = if (theme.isDarkAppearance) 0.28 else 0.40
        val hintRoadOpacity = if (theme.isDarkAppearance) 0.40 else 0.54
        layers += layer(
            "fog-hint-parks",
            "fill",
            "regional",
            "park",
            """"fill-color":"${m.parkHex}","fill-opacity":$hintParkOpacity""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "fog-hint-water",
            "fill",
            "regional",
            "water",
            """"fill-color":"${m.waterHex}","fill-opacity":$hintWaterOpacity""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "fog-hint-water-stroke",
            "line",
            "regional",
            "water",
            """"line-color":"${m.waterStrokeHex}","line-width":1.4,"line-opacity":$hintWaterOpacity""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "fog-hint-roads-casing",
            "line",
            "regional",
            "transportation",
            """"line-color":"${m.roadCasingHex}","line-width":["interpolate",["linear"],["zoom"],11,1.4,16,5.6],"line-opacity":$hintRoadCasingOpacity""",
            minZoom = regionalMinZoom,
        )
        layers += layer(
            "fog-hint-roads",
            "line",
            "regional",
            "transportation",
            """"line-color":"${m.roadFillHex}","line-width":["interpolate",["linear"],["zoom"],11,0.8,16,3.6],"line-opacity":$hintRoadOpacity""",
            minZoom = regionalMinZoom,
        )
    }

    // Crisp 2dp outer union frontier stroke strictly along merged explored perimeter (zero interior grid).
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.frontierStrokeHex}","line-opacity":$frontierTargetOpacity,"line-width":${SparseFogUnionBuilder.FRONTIER_STROKE_WIDTH_DP}}}"""

    val amberCss = theme.colors.accentAmber.css()
    layers += """{"id":"manual-hex-fill","type":"fill","source":"manual-hex-polygons","paint":{"fill-color":"$amberCss","fill-opacity":0.30}}"""
    layers += """{"id":"manual-hex-stroke","type":"line","source":"manual-hex-polygons","paint":{"line-color":"$amberCss","line-width":2.5}}"""
    // INVARIANT: Anti-Slop Law #7 — user routes are ALWAYS 100% solid 2-layer cased lines (zero line-dasharray).
    layers += """{"id":"planned-route-casing","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,5.5,15,9.0],"line-opacity":0.94}}"""
    layers += """{"id":"planned-route","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.plannedRouteHex}","line-width":["interpolate",["linear"],["zoom"],10,3.5,15,5.5]}}"""
    layers += """{"id":"elevation-scrub-marker","type":"circle","source":"elevation-scrub","paint":{"circle-color":"${m.pinFillHex}","circle-radius":7.0,"circle-stroke-color":"${m.pinBorderHex}","circle-stroke-width":2.5}}"""
    layers += """{"id":"manual-hex-pins","type":"symbol","source":"manual-hex-pins","layout":{"icon-image":["get","icon"],"icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":0.5}}"""
    layers += """{"id":"exact-waypoint-pins","type":"symbol","source":"exact-waypoint-pins","layout":{"icon-image":["get","icon"],"icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":0.5}}"""
    return """{"version":8,"sources":{${sources.joinToString()}},"layers":[${layers.joinToString()}]}"""
}

internal fun manualHexMarkerPinId(number: Int): String = "manual-hex-pin-$number"

internal fun exactWaypointMarkerPinId(number: Int): String = "exact-waypoint-pin-$number"

internal fun manualHexPolygonCoordinates(
    center: GeoCoordinate,
    radiusMeters: Double = 66.0,
): List<Point> {
    val metersPerDegLat = 111_320.0
    val cosLat = cos(center.latDeg * PI / 180.0).coerceAtLeast(1e-6)
    val metersPerDegLon = metersPerDegLat * cosLat
    val ring = ArrayList<Point>(7)
    for (vertex in 0 until 6) {
        val angleRad = (60.0 * vertex + 30.0) * PI / 180.0
        val lat = center.latDeg + (radiusMeters * sin(angleRad)) / metersPerDegLat
        val lon = center.lonDeg + (radiusMeters * cos(angleRad)) / metersPerDegLon
        ring.add(Point.fromLngLat(lon, lat))
    }
    ring.add(ring.first())
    return ring
}

internal fun buildManualHexPolygonFeatures(hexes: List<SelectedRouteHex>): FeatureCollection {
    if (hexes.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
    val features = hexes.mapIndexed { idx, hex ->
        val polygon = Polygon.fromLngLats(listOf(manualHexPolygonCoordinates(hex.center)))
        Feature.fromGeometry(polygon).apply {
            addNumberProperty("order", idx + 1)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

internal fun buildManualHexPinFeatures(hexes: List<SelectedRouteHex>): FeatureCollection {
    if (hexes.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
    val features = hexes.mapIndexed { idx, hex ->
        val number = (idx + 1).coerceIn(1, ManualHexRoutePlanner.MAX_SELECTED_HEXES)
        Feature.fromGeometry(Point.fromLngLat(hex.center.lonDeg, hex.center.latDeg)).apply {
            addStringProperty("icon", manualHexMarkerPinId(number))
            addNumberProperty("order", number)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

internal fun buildExactWaypointPinFeatures(
    waypoints: List<PlannedWaypoint>,
    draggingOverride: Pair<UuidV7, GeoCoordinate>? = null,
): FeatureCollection {
    if (waypoints.isEmpty()) return FeatureCollection.fromFeatures(emptyList())
    val features = waypoints.mapIndexed { idx, wp ->
        val number = (idx + 1).coerceIn(1, ExactWaypointRoutePlanner.MAX_WAYPOINTS)
        val coord = if (draggingOverride != null && draggingOverride.first == wp.id) {
            draggingOverride.second
        } else {
            wp.coordinate
        }
        Feature.fromGeometry(Point.fromLngLat(coord.lonDeg, coord.latDeg)).apply {
            addStringProperty("icon", exactWaypointMarkerPinId(number))
            addNumberProperty("order", number)
            addStringProperty("waypointId", wp.id.value)
        }
    }
    return FeatureCollection.fromFeatures(features)
}

internal fun buildElevationScrubFeatureCollection(coordinate: GeoCoordinate?): FeatureCollection {
    if (coordinate == null) return FeatureCollection.fromFeatures(emptyList())
    return FeatureCollection.fromFeatures(
        listOf(Feature.fromGeometry(Point.fromLngLat(coordinate.lonDeg, coordinate.latDeg))),
    )
}

private fun renderNumberedPinBitmap(
    number: Int,
    fillArgb: Int,
    borderArgb: Int,
    textArgb: Int,
    sizePx: Int = 84,
): Bitmap {
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val strokeWidth = sizePx * 0.09f
    val radius = (sizePx / 2f) - strokeWidth

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillArgb
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.strokeWidth = strokeWidth
        color = borderArgb
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textArgb
        textAlign = Paint.Align.CENTER
        textSize = sizePx * 0.46f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    canvas.drawCircle(cx, cy, radius, fillPaint)
    canvas.drawCircle(cx, cy, radius, borderPaint)
    val textBaseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(number.toString(), cx, textBaseline, textPaint)
    return bitmap
}

@Composable
internal fun TraVerseLiveMapLibreHost(
    host: LiveMapHost,
    installedPackDir: File?,
    backdrop: AtlasBackdropStyle,
    privacyCenter: GeoCoordinate?,
    privacyRadiusMeters: Double,
    isPrivacyCenterLocked: Boolean = false,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val theme = LocalTvTheme.current
    val tilesFile = remember(installedPackDir) {
        installedPackDir?.let { File(it, "basemap.pmtiles").takeIf(File::isFile) }
    }
    var overviewTilesFile by remember(context) {
        mutableStateOf(
            OverviewBasemapExtractor.destinationFile(context.noBackupFilesDir)
                .takeIf { it.isFile && it.length() > 0L },
        )
    }
    LaunchedEffect(context) {
        val extracted = withContext(Dispatchers.IO) {
            OverviewBasemapExtractor.ensureExtracted(context)
        }
        if (extracted != null && extracted.absolutePath != overviewTilesFile?.absolutePath) {
            overviewTilesFile = extracted
        }
    }
    val downloadState by host.downloadState.collectAsStateWithLifecycle()
    val packBBox = remember(host, downloadState, installedPackDir) {
        if (tilesFile != null) host.resolvePackBBox(downloadState) else null
    }
    val hasLocationPermission by host.hasLocationPermission.collectAsStateWithLifecycle()
    val recenterTrigger by host.recenterTrigger.collectAsStateWithLifecycle()
    val cameraSnapshot by host.cameraSnapshot.collectAsStateWithLifecycle()
    val layerVisibility by host.layerVisibility.collectAsStateWithLifecycle()
    val elevationScrubCoordinate by host.elevationScrubCoordinate.collectAsStateWithLifecycle()
    val bottomMapPaddingPx by host.bottomMapPaddingPx.collectAsStateWithLifecycle()
    val view = remember(context, owner) {
        MapView(context, MapEngineController.defaultSurfaceViewOptions()).apply {
            onCreate(null)
        }
    }
    val controller = remember(view) { MapEngineController() }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }
    var viewport by remember(view) { mutableStateOf<NativeFogViewport?>(null) }
    var draggingWaypointOverride by remember(view) { mutableStateOf<Pair<UuidV7, GeoCoordinate>?>(null) }
    val relief = backdrop == AtlasBackdropStyle.RELIEF_HILLSHADE || layerVisibility.showRelief
    val isActiveRideBackdrop = backdrop == AtlasBackdropStyle.SUNLIGHT_NAVIGATION
    val graph = host.graph
    val atlas by graph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
    val lastLiveCoordinate by graph.lastLiveCoordinate.collectAsStateWithLifecycle()

    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())

    DisposableEffect(view) {
        var alive = true
        var started = false
        var resumed = false
        val lifecycle = object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                view.onStart()
                started = true
            }

            override fun onResume(owner: LifecycleOwner) {
                view.onResume()
                resumed = true
            }

            override fun onPause(owner: LifecycleOwner) {
                if (resumed) view.onPause()
                resumed = false
            }

            override fun onStop(owner: LifecycleOwner) {
                if (started) view.onStop()
                started = false
            }
        }
        val memory = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            override fun onLowMemory() = view.onLowMemory()
        }
        val surface = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = controller.onSurfaceRecreated()
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        }
        val holder = (view.renderView as SurfaceView).holder
        holder.addCallback(surface)
        owner.lifecycle.addObserver(lifecycle)
        context.registerComponentCallbacks(memory)
        view.getMapAsync { if (alive) map = it }
        onDispose {
            alive = false
            holder.removeCallback(surface)
            owner.lifecycle.removeObserver(lifecycle)
            context.unregisterComponentCallbacks(memory)
            lifecycle.onPause(owner)
            lifecycle.onStop(owner)
            view.onDestroy()
            controller.close()
        }
    }

    val latestIsActiveRideBackdrop by rememberUpdatedState(isActiveRideBackdrop)
    val latestBackdropForCamera by rememberUpdatedState(backdrop)
    val latestIsPrivacyCenterLocked by rememberUpdatedState(isPrivacyCenterLocked)
    DisposableEffect(map, theme, relief, tilesFile, overviewTilesFile, packBBox) {
        val active = map
        var valid = true
        style = null
        val idle = MapLibreMap.OnCameraIdleListener {
            active?.let {
                val b = it.projection.visibleRegion.latLngBounds
                val target = it.cameraPosition.target
                val shouldUpdateCenter = latestBackdropForCamera != AtlasBackdropStyle.PRIVACY_ZONE_EDIT ||
                    LiveMapCameraPolicy.shouldPropagateCameraMoveToPrivacyCenter(
                        backdrop = latestBackdropForCamera,
                        isPrivacyCenterLocked = latestIsPrivacyCenterLocked,
                    )
                if (shouldUpdateCenter && target != null && target.latitude.isFinite() && target.longitude.isFinite()) {
                    host.updateActiveCameraCenter(GeoCoordinate(target.latitude, target.longitude))
                }
                viewport = NativeFogViewport(
                    b.latitudeSouth,
                    b.latitudeNorth,
                    b.longitudeWest,
                    b.longitudeEast,
                    it.cameraPosition.zoom,
                    it.cameraPosition.tilt.toFloat(),
                    0.15f,
                    System.nanoTime(),
                )
            }
        }
        val moveListener = MapLibreMap.OnCameraMoveListener {
            if (LiveMapCameraPolicy.shouldPropagateCameraMoveToPrivacyCenter(
                    backdrop = latestBackdropForCamera,
                    isPrivacyCenterLocked = latestIsPrivacyCenterLocked,
                )
            ) {
                val target = active?.cameraPosition?.target
                if (target != null && target.latitude.isFinite() && target.longitude.isFinite()) {
                    host.updateActiveCameraCenter(GeoCoordinate(target.latitude, target.longitude))
                }
            }
        }
        val moveStarted = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                host.onUserMapGesture(
                    nowMs = System.currentTimeMillis(),
                    currentBearingDeg = active?.cameraPosition?.bearing,
                    isActiveRideRecording = latestIsActiveRideBackdrop,
                )
            }
        }
        if (active != null) {
            active.uiSettings.isLogoEnabled = false
            // INVARIANT: ADR-002 §5.1 — keep native MapLibre ODbL attribution enabled whenever live OSM vector tiles render.
            active.uiSettings.isAttributionEnabled = true
            active.uiSettings.attributionGravity = Gravity.TOP or Gravity.END
            active.uiSettings.setAttributionTintColor(theme.colors.inkTertiary.toArgb())
            active.uiSettings.isCompassEnabled = false
            active.addOnCameraIdleListener(idle)
            active.addOnCameraMoveListener(moveListener)
            active.addOnCameraMoveStartedListener(moveStarted)
            val camera = active.cameraPosition
            val debugCamera = host.debugCameraOverride
            val defaultTarget = LiveMapCameraPolicy.resolveRecenterTarget(
                hasLocationPermission = false,
                lastKnownUserLocation = null,
                installedPackBBox = packBBox,
            )
            val initialZoom = if (tilesFile != null) LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM else 4.5
            active.cameraPosition = CameraPosition.Builder(camera)
                .target(
                    when {
                        debugCamera != null && camera.zoom < 1 -> LatLng(debugCamera.latDeg, debugCamera.lonDeg)
                        camera.zoom < 1 -> LatLng(defaultTarget.latDeg, defaultTarget.lonDeg)
                        else -> camera.target
                    },
                )
                .zoom(
                    when {
                        debugCamera != null && camera.zoom < 1 -> debugCamera.zoom
                        camera.zoom < 1 -> initialZoom
                        else -> camera.zoom
                    },
                )
                .tilt(if (relief) 48.0 else camera.tilt)
                .build()
            val styleJson = offlineStyle(
                overviewTiles = overviewTilesFile,
                regionalTiles = tilesFile,
                regionalPackBBox = packBBox,
                theme = theme,
                relief = relief,
            )
            val fogAnchorLayerId = when {
                tilesFile != null -> "buildings-3d"
                overviewTilesFile != null -> "overview-roads"
                else -> "ground"
            }
            active.setStyle(Style.Builder().fromJson(styleJson)) { loaded ->
                if (valid) {
                    val amberFillArgb = theme.colors.accentAmber.toArgb()
                    val dockBorderArgb = theme.colors.surfaceDock.toArgb()
                    val maneuverInkArgb = theme.colors.hudManeuverInk.toArgb()
                    for (pinNumber in 1..ManualHexRoutePlanner.MAX_SELECTED_HEXES) {
                        loaded.addImage(
                            manualHexMarkerPinId(pinNumber),
                            renderNumberedPinBitmap(
                                number = pinNumber,
                                fillArgb = amberFillArgb,
                                borderArgb = dockBorderArgb,
                                textArgb = maneuverInkArgb,
                                sizePx = 72,
                            ),
                        )
                    }
                    val pinFillArgb = theme.mapFog.pinFill.toArgb()
                    val pinBorderArgb = theme.mapFog.pinBorder.toArgb()
                    val pinInkArgb = theme.mapFog.pinInk.toArgb()
                    for (pinNumber in 1..ExactWaypointRoutePlanner.MAX_WAYPOINTS) {
                        loaded.addImage(
                            exactWaypointMarkerPinId(pinNumber),
                            renderNumberedPinBitmap(
                                number = pinNumber,
                                fillArgb = pinFillArgb,
                                borderArgb = pinBorderArgb,
                                textArgb = pinInkArgb,
                                sizePx = 84,
                            ),
                        )
                    }
                    style = loaded
                    idle.onCameraIdle()
                }
            }
        }
        onDispose {
            valid = false
            active?.removeOnCameraIdleListener(idle)
            active?.removeOnCameraMoveListener(moveListener)
            active?.removeOnCameraMoveStartedListener(moveStarted)
        }
    }

    LaunchedEffect(map, bottomMapPaddingPx, atlas.isExactRouteBuilderActive, theme) {
        val active = map ?: return@LaunchedEffect
        active.setPadding(0, 0, 0, bottomMapPaddingPx)
        val densityPx = context.resources.displayMetrics.density
        val statusTopPx = ViewCompat.getRootWindowInsets(view)
            ?.getInsets(WindowInsetsCompat.Type.statusBars())
            ?.top
            ?.takeIf { it > 0 }
            ?: (42f * densityPx).toInt()
        val topExtraPx = if (atlas.isExactRouteBuilderActive) (68f * densityPx).toInt() else (14f * densityPx).toInt()
        val sidePx = (14f * densityPx).toInt()
        active.uiSettings.attributionGravity = Gravity.TOP or Gravity.END
        active.uiSettings.setAttributionMargins(sidePx, statusTopPx + topExtraPx, sidePx, 0)
        active.uiSettings.setAttributionTintColor(theme.colors.inkTertiary.toArgb())
    }

    LaunchedEffect(map, style, hasLocationPermission) {
        val active = map ?: return@LaunchedEffect
        val loaded = style ?: return@LaunchedEffect
        syncLocationComponent(
            context = context,
            map = active,
            style = loaded,
            hasLocationPermission = hasLocationPermission,
        )
    }

    LaunchedEffect(map, backdrop, isPrivacyCenterLocked) {
        val active = map ?: return@LaunchedEffect
        active.uiSettings.isScrollGesturesEnabled = LiveMapCameraPolicy.shouldEnableMapScrollGestures(
            backdrop = backdrop,
            isPrivacyCenterLocked = isPrivacyCenterLocked,
        )
    }

    LaunchedEffect(map, style, recenterTrigger, backdrop) {
        if (recenterTrigger <= 0L) return@LaunchedEffect
        if (!LiveMapCameraPolicy.shouldApplyFollowCameraUpdate(backdrop)) return@LaunchedEffect
        val active = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val userLocation = if (hasLocationPermission) {
            resolveLastKnownUserLocation(context, active) ?: lastLiveCoordinate
        } else {
            null
        }
        val target = LiveMapCameraPolicy.resolveRecenterTarget(
            hasLocationPermission = hasLocationPermission,
            lastKnownUserLocation = userLocation,
            installedPackBBox = host.resolvePackBBox(downloadState),
        )
        val snap = cameraSnapshot
        val nextCamera = CameraPosition.Builder(active.cameraPosition)
            .target(LatLng(target.latDeg, target.lonDeg))
            .zoom(maxOf(active.cameraPosition.zoom, LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM))
            .bearing(snap.cameraBearingDeg)
            .tilt(if (relief) 48.0 else snap.cameraPitchDeg)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(nextCamera)
        if (snap.animateCamera) active.animateCamera(update) else active.moveCamera(update)
    }

    LaunchedEffect(map, style, backdrop, cameraSnapshot, lastLiveCoordinate) {
        if (!LiveMapCameraPolicy.shouldApplyFollowCameraUpdate(backdrop)) return@LaunchedEffect
        val active = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val snap = cameraSnapshot
        if (snap.mode == MapCameraTrackingMode.FREE_PAN) {
            if (snap.cameraBearingDeg == 0.0 && active.cameraPosition.bearing != 0.0) {
                val resetNorth = CameraPosition.Builder(active.cameraPosition)
                    .bearing(0.0)
                    .tilt(if (relief) 48.0 else 0.0)
                    .build()
                val update = CameraUpdateFactory.newCameraPosition(resetNorth)
                if (snap.animateCamera) active.animateCamera(update) else active.moveCamera(update)
            }
            return@LaunchedEffect
        }
        val followTarget = if (hasLocationPermission) {
            lastLiveCoordinate ?: resolveLastKnownUserLocation(context, active)
        } else {
            null
        }
        val builder = CameraPosition.Builder(active.cameraPosition)
            .bearing(snap.cameraBearingDeg)
            .tilt(if (relief) 48.0 else snap.cameraPitchDeg)
        if (followTarget != null) {
            builder.target(LatLng(followTarget.latDeg, followTarget.lonDeg))
        }
        val update = CameraUpdateFactory.newCameraPosition(builder.build())
        if (snap.animateCamera) active.animateCamera(update, 260) else active.moveCamera(update)
    }

    LaunchedEffect(style, atlas.isFogOverlayVisible, atlas.fogDisplayMode, layerVisibility) {
        val loaded = style ?: return@LaunchedEffect
        val fogVisible = layerVisibility.showFog &&
            atlas.isFogOverlayVisible &&
            atlas.fogDisplayMode != FogDisplayMode.CLEAN_MAP
        val fogVisProp = PropertyFactory.visibility(if (fogVisible) "visible" else "none")
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID)?.setProperties(fogVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID)?.setProperties(fogVisProp)
        for (hintLayerId in listOf(
            "fog-hint-parks",
            "fog-hint-water",
            "fog-hint-water-stroke",
            "fog-hint-roads-casing",
            "fog-hint-roads",
        )) {
            loaded.getLayer(hintLayerId)?.setProperties(fogVisProp)
        }
        loaded.getLayer("cycleways")
            ?.setProperties(PropertyFactory.visibility(if (layerVisibility.showCycleways) "visible" else "none"))
        loaded.getLayer("buildings-3d")
            ?.setProperties(PropertyFactory.visibility(if (layerVisibility.showBuildings3d) "visible" else "none"))
    }

    LaunchedEffect(style, elevationScrubCoordinate) {
        val loaded = style ?: return@LaunchedEffect
        loaded.getSourceAs<GeoJsonSource>("elevation-scrub")
            ?.setGeoJson(buildElevationScrubFeatureCollection(elevationScrubCoordinate))
    }

    var hasCenteredPrivacyCamera by remember(backdrop, isPrivacyCenterLocked) { mutableStateOf(false) }
    LaunchedEffect(style, backdrop, privacyCenter, isPrivacyCenterLocked) {
        if (style != null &&
            backdrop == AtlasBackdropStyle.PRIVACY_ZONE_EDIT &&
            privacyCenter != null &&
            (isPrivacyCenterLocked || !hasCenteredPrivacyCamera)
        ) {
            hasCenteredPrivacyCamera = true
            map?.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(privacyCenter.latDeg, privacyCenter.lonDeg))
                        .zoom(13.2)
                        .bearing(0.0)
                        .tilt(0.0)
                        .build(),
                ),
            )
            if (!isPrivacyCenterLocked) {
                host.updateActiveCameraCenter(privacyCenter)
            }
        }
    }

    LaunchedEffect(style, privacyCenter, privacyRadiusMeters, backdrop) {
        val loaded = style ?: return@LaunchedEffect
        loaded.getLayer("privacy-boundary")?.let { loaded.removeLayer(it) }
        loaded.getSource("privacy-center")?.let { loaded.removeSource(it) }
        if (backdrop == AtlasBackdropStyle.PRIVACY_ZONE_EDIT && privacyCenter != null) {
            val center = Point.fromLngLat(privacyCenter.lonDeg, privacyCenter.latDeg)
            // MapLibre uses 512 logical pixels per tile, twice the 256-pixel Mercator reference.
            val latitude = privacyCenter.latDeg.coerceIn(-85.05112878, 85.05112878)
            val radiusAtZero = 2 * privacyRadiusMeters / (156543.03392 * cos(Math.toRadians(latitude)))
            val radius = Expression.interpolate(
                Expression.exponential(2),
                Expression.zoom(),
                Expression.stop(0, radiusAtZero),
                Expression.stop(22, Math.scalb(radiusAtZero, 22)),
            )
            loaded.addSource(GeoJsonSource("privacy-center", center))
            loaded.addLayer(
                CircleLayer("privacy-boundary", "privacy-center")
                    .withProperties(
                        PropertyFactory.circleColor(theme.mapFog.privacyZone.css()),
                        PropertyFactory.circleOpacity(theme.mapFog.privacyZone.alpha),
                        PropertyFactory.circleStrokeColor(theme.colors.accentPrimary.css()),
                        PropertyFactory.circleStrokeWidth(2.0f),
                        PropertyFactory.circleRadius(radius),
                    ),
            )
        }
    }

    val tapScope = rememberCoroutineScope()
    val latestBackdrop by rememberUpdatedState(backdrop)
    val latestIsManualBuilderActive by rememberUpdatedState(atlas.isManualRouteBuilderActive)
    val latestIsExactBuilderActive by rememberUpdatedState(atlas.isExactRouteBuilderActive)
    val latestExactWaypoints by rememberUpdatedState(atlas.exactWaypoints)
    val latestPackBBox by rememberUpdatedState(packBBox)
    val latestHasLocationPermission by rememberUpdatedState(hasLocationPermission)
    val latestRegionName by rememberUpdatedState(atlas.activeRegionPack?.name)

    DisposableEffect(map, host) {
        val active = map
        val clickListener = MapLibreMap.OnMapClickListener { latLng ->
            val tapCoord = GeoCoordinate(latDeg = latLng.latitude, lonDeg = latLng.longitude)
            val riderOrigin = if (latestHasLocationPermission && active != null) {
                resolveLastKnownUserLocation(context, active) ?: graph.lastLiveCoordinate.value
            } else {
                graph.lastLiveCoordinate.value
            }
            val regionBBox = latestPackBBox?.let {
                RegionBBox(minLat = it.minLat, maxLat = it.maxLat, minLon = it.minLon, maxLon = it.maxLon)
            }
            val regionName = latestRegionName

            if (ManualRouteMapInteractionPolicy.shouldHandleExactWaypointClick(
                    backdrop = latestBackdrop,
                    isExactRouteBuilderActive = latestIsExactBuilderActive,
                )
            ) {
                val zoom = active?.cameraPosition?.zoom ?: LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM
                val hitRadiusMeters = ExactWaypointRoutePlanner.hitRadiusMetersForZoom(
                    zoomLevel = zoom,
                    latitudeDeg = tapCoord.latDeg,
                )
                val viewportCenter = active?.cameraPosition?.target?.let {
                    if (it.latitude.isFinite() && it.longitude.isFinite()) {
                        GeoCoordinate(it.latitude, it.longitude)
                    } else {
                        null
                    }
                }
                TvHaptics.perform(view, TvHapticCue.MediumImpact)
                tapScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { graph.ensureRoutingOpenForPack() }
                    }
                    graph.atlasMapViewModel.onIntent(
                        AtlasMapIntent.TapMapForExactWaypoint(
                            coordinate = tapCoord,
                            hitRadiusMeters = hitRadiusMeters,
                            riderOrigin = riderOrigin,
                            viewportOrigin = viewportCenter,
                            packBBox = regionBBox,
                            regionName = regionName,
                        ),
                    )
                }
                return@OnMapClickListener true
            }

            if (ManualRouteMapInteractionPolicy.shouldHandleBuilderMapClick(
                    backdrop = latestBackdrop,
                    isManualRouteBuilderActive = latestIsManualBuilderActive,
                )
            ) {
                tapScope.launch {
                    withContext(Dispatchers.IO) {
                        runCatching { graph.ensureRoutingOpenForPack() }
                    }
                    graph.atlasMapViewModel.onIntent(
                        AtlasMapIntent.TapHexForManualRoute(
                            tap = tapCoord,
                            riderOrigin = riderOrigin,
                            packBBox = regionBBox,
                            regionName = regionName,
                        ),
                    )
                }
                return@OnMapClickListener true
            }
            false
        }
        active?.addOnMapClickListener(clickListener)
        onDispose {
            active?.removeOnMapClickListener(clickListener)
        }
    }

    // Long-press + smooth 60fps drag on existing 1..8 exact waypoint pins with 120ms debounced route recompute.
    DisposableEffect(view, map, host) {
        val active = map
        val handler = Handler(Looper.getMainLooper())
        val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong().coerceAtMost(350L)
        val hitRadiusPx = 36f * context.resources.displayMetrics.density

        var candidatePinId: UuidV7? = null
        var draggingPinId: UuidV7? = null
        var downX = 0f
        var downY = 0f
        var dragDebounceJob: Job? = null

        fun dispatchMove(pinId: UuidV7, coord: GeoCoordinate, immediate: Boolean) {
            dragDebounceJob?.cancel()
            val riderOrigin = if (latestHasLocationPermission && active != null) {
                resolveLastKnownUserLocation(context, active) ?: graph.lastLiveCoordinate.value
            } else {
                graph.lastLiveCoordinate.value
            }
            val regionBBox = latestPackBBox?.let {
                RegionBBox(minLat = it.minLat, maxLat = it.maxLat, minLon = it.minLon, maxLon = it.maxLon)
            }
            val viewportCenter = active?.cameraPosition?.target?.let {
                if (it.latitude.isFinite() && it.longitude.isFinite()) {
                    GeoCoordinate(it.latitude, it.longitude)
                } else {
                    null
                }
            }
            val regionName = latestRegionName
            dragDebounceJob = tapScope.launch {
                if (!immediate) delay(LiveMapCameraPolicy.WAYPOINT_DRAG_DEBOUNCE_MS)
                withContext(Dispatchers.IO) {
                    runCatching { graph.ensureRoutingOpenForPack() }
                }
                graph.atlasMapViewModel.onIntent(
                    AtlasMapIntent.MoveExactWaypoint(
                        id = pinId,
                        coordinate = coord,
                        riderOrigin = riderOrigin,
                        viewportOrigin = viewportCenter,
                        packBBox = regionBBox,
                        regionName = regionName,
                    ),
                )
            }
        }

        val longPressRunnable = Runnable {
            val pinId = candidatePinId ?: return@Runnable
            draggingPinId = pinId
            TvHaptics.perform(view, TvHapticCue.HeavyImpact)
            view.parent?.requestDisallowInterceptTouchEvent(true)
        }

        view.setOnTouchListener { _, event ->
            if (active == null || !latestIsExactBuilderActive || latestExactWaypoints.isEmpty()) {
                return@setOnTouchListener false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(longPressRunnable)
                    candidatePinId = null
                    draggingPinId = null
                    downX = event.x
                    downY = event.y
                    var bestPin: PlannedWaypoint? = null
                    var bestDist = hitRadiusPx
                    for (wp in latestExactWaypoints) {
                        val screenPt = active.projection.toScreenLocation(
                            LatLng(wp.coordinate.latDeg, wp.coordinate.lonDeg),
                        )
                        val dist = hypot((screenPt.x - event.x).toDouble(), (screenPt.y - event.y).toDouble()).toFloat()
                        if (dist <= bestDist) {
                            bestDist = dist
                            bestPin = wp
                        }
                    }
                    if (bestPin != null) {
                        candidatePinId = bestPin.id
                        handler.postDelayed(longPressRunnable, longPressTimeoutMs)
                    }
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    val activeDragId = draggingPinId
                    if (activeDragId != null) {
                        val latLng = active.projection.fromScreenLocation(PointF(event.x, event.y))
                        if (latLng.latitude.isFinite() && latLng.longitude.isFinite()) {
                            val nextCoord = GeoCoordinate(latLng.latitude, latLng.longitude)
                            draggingWaypointOverride = activeDragId to nextCoord
                            dispatchMove(activeDragId, nextCoord, immediate = false)
                        }
                        true
                    } else {
                        val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()).toFloat()
                        if (moved > touchSlopPx) {
                            handler.removeCallbacks(longPressRunnable)
                            candidatePinId = null
                        }
                        false
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                -> {
                    handler.removeCallbacks(longPressRunnable)
                    val activeDragId = draggingPinId
                    candidatePinId = null
                    draggingPinId = null
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    if (activeDragId != null) {
                        val latLng = active.projection.fromScreenLocation(PointF(event.x, event.y))
                        if (latLng.latitude.isFinite() && latLng.longitude.isFinite()) {
                            dispatchMove(activeDragId, GeoCoordinate(latLng.latitude, latLng.longitude), immediate = true)
                        }
                        draggingWaypointOverride = null
                        true
                    } else {
                        false
                    }
                }

                else -> false
            }
        }
        onDispose {
            handler.removeCallbacks(longPressRunnable)
            dragDebounceJob?.cancel()
            draggingWaypointOverride = null
            view.setOnTouchListener(null)
        }
    }

    LaunchedEffect(style, backdrop, atlas.isManualRouteBuilderActive, atlas.selectedRouteHexes) {
        val loaded = style ?: return@LaunchedEffect
        val visibleHexes = if (ManualRouteMapInteractionPolicy.shouldShowManualHexOverlays(
                backdrop = backdrop,
                isManualRouteBuilderActive = atlas.isManualRouteBuilderActive,
                selectedHexCount = atlas.selectedRouteHexes.size,
            )
        ) {
            atlas.selectedRouteHexes
        } else {
            emptyList()
        }
        loaded.getSourceAs<GeoJsonSource>("manual-hex-polygons")
            ?.setGeoJson(buildManualHexPolygonFeatures(visibleHexes))
        loaded.getSourceAs<GeoJsonSource>("manual-hex-pins")
            ?.setGeoJson(buildManualHexPinFeatures(visibleHexes))
    }

    LaunchedEffect(style, backdrop, atlas.isExactRouteBuilderActive, atlas.exactWaypoints, draggingWaypointOverride) {
        val loaded = style ?: return@LaunchedEffect
        val visiblePins = if (ManualRouteMapInteractionPolicy.shouldShowExactWaypointOverlays(
                backdrop = backdrop,
                isExactRouteBuilderActive = atlas.isExactRouteBuilderActive,
                waypointCount = atlas.exactWaypoints.size,
            )
        ) {
            atlas.exactWaypoints
        } else {
            emptyList()
        }
        loaded.getSourceAs<GeoJsonSource>("exact-waypoint-pins")
            ?.setGeoJson(buildExactWaypointPinFeatures(visiblePins, draggingWaypointOverride))
    }

    var previewLine by remember(host) { mutableStateOf<LineString?>(null) }
    LaunchedEffect(host, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            graph.foregroundRouting.whileInUse {
                if (host.preview && previewLine == null) {
                    previewLine = withContext(Dispatchers.IO) {
                        graph.routingAdapter.computeRoute(moscowQuestWaypoints)?.let {
                            LineString.fromPolyline(it.encodedPolyline, it.polylinePrecision)
                        }
                    }
                }
                awaitCancellation()
            }
        }
    }
    val route = remember(
        backdrop,
        atlas.plannedRoute,
        previewLine,
        atlas.isManualRouteBuilderActive,
        atlas.isExactRouteBuilderActive,
    ) {
        if (!LiveMapOverlayPolicy.shouldRenderPlannedRoute(
                backdrop = backdrop,
                isManualRouteBuilderActive = atlas.isManualRouteBuilderActive,
                isExactRouteBuilderActive = atlas.isExactRouteBuilderActive,
                hasPlannedRoute = atlas.plannedRoute != null,
            )
        ) {
            null
        } else {
            atlas.plannedRoute?.let {
                LineString.fromPolyline(it.encodedPolyline, it.polylinePrecision)
            } ?: previewLine
        }
    }
    LaunchedEffect(style, route) {
        val source = style?.getSourceAs<GeoJsonSource>("route") ?: return@LaunchedEffect
        if (route != null) {
            source.setGeoJson(route)
        } else {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        }
    }

    var fogUnionGeometry by remember(host) { mutableStateOf(FogUnionGeometry.EMPTY) }
    LaunchedEffect(host, atlas.territory, previewLine, backdrop) {
        fogUnionGeometry = withContext(Dispatchers.Default) {
            val ids = if (LiveMapOverlayPolicy.shouldRenderExploredCells(backdrop)) {
                atlas.territory.unlockedHexes.mapTo(LinkedHashSet()) { it.id }
            } else {
                LinkedHashSet()
            }
            if (host.preview && LiveMapOverlayPolicy.shouldRenderExploredCells(backdrop)) {
                for ((a, b) in previewLine?.coordinates().orEmpty().zipWithNext()) {
                    for (step in 0..50) {
                        val t = step / 50.0
                        ids += graph.h3.cell(
                            GeoCoordinate(
                                a.latitude() * (1 - t) + b.latitude() * t,
                                a.longitude() * (1 - t) + b.longitude() * t,
                            ),
                            10,
                        )
                    }
                }
            }
            val centers = ids.mapNotNull { id -> graph.h3.center(id) }
            val revision = SparseFogUnionBuilder.computeCentersRevision(centers)
            host.fogUnionCache.getOrCompute(
                cellsRevision = revision,
                privacyZonesSignature = 0L,
            ) {
                SparseFogUnionBuilder.build(
                    centers = centers,
                    cellsRevision = revision,
                    privacyZonesSignature = 0L,
                )
            }
        }
    }

    LaunchedEffect(style, fogUnionGeometry) {
        val loaded = style ?: return@LaunchedEffect
        val (maskFc, frontierFc) = withContext(Dispatchers.Default) {
            SparseFogUnionBuilder.buildMaskFeatureCollection(fogUnionGeometry) to
                SparseFogUnionBuilder.buildFrontierFeatureCollection(fogUnionGeometry)
        }
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID)?.setGeoJson(frontierFc)
    }
}

@SuppressLint("MissingPermission")
private fun syncLocationComponent(
    context: Context,
    map: MapLibreMap,
    style: Style,
    hasLocationPermission: Boolean,
) {
    val locationComponent = map.locationComponent
    if (LiveMapCameraPolicy.shouldActivateLocationComponent(hasLocationPermission, isStyleLoaded = true)) {
        runCatching {
            if (!locationComponent.isLocationComponentActivated) {
                val options = LocationComponentActivationOptions.builder(context, style)
                    .useDefaultLocationEngine(true)
                    .build()
                locationComponent.activateLocationComponent(options)
            }
            locationComponent.isLocationComponentEnabled = true
            locationComponent.renderMode = RenderMode.COMPASS
            locationComponent.cameraMode = CameraMode.NONE
        }
    } else if (locationComponent.isLocationComponentActivated) {
        runCatching {
            locationComponent.isLocationComponentEnabled = false
        }
    }
}

@SuppressLint("MissingPermission")
private fun resolveLastKnownUserLocation(
    context: Context,
    map: MapLibreMap,
): GeoCoordinate? {
    val fromComponent: Location? = runCatching {
        if (map.locationComponent.isLocationComponentActivated) {
            map.locationComponent.lastKnownLocation
        } else {
            null
        }
    }.getOrNull()
    val fromManager: Location? = fromComponent ?: runCatching {
        val manager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@runCatching null
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
    }.getOrNull()
    val loc = fromManager ?: return null
    if (!loc.latitude.isFinite() || !loc.longitude.isFinite()) return null
    if (loc.latitude !in -90.0..90.0 || loc.longitude !in -180.0..180.0) return null
    return GeoCoordinate(latDeg = loc.latitude, lonDeg = loc.longitude)
}
