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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.traverse.app.ui.model.routeForRide
import com.traverse.adapters.nativebridge.FogFrameOutcome
import com.traverse.adapters.nativebridge.NativeFogCellInput
import com.traverse.adapters.nativebridge.NativeFogViewport
import com.traverse.adapters.nativebridge.RegionPackDemProvider
import com.traverse.app.di.OverviewBasemapExtractor
import com.traverse.app.di.RegionPackCatalogBBox
import com.traverse.app.di.RegionPackDownloadUiState
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseWorldMapLibreBootstrap
import com.traverse.app.di.TraVerseWorldTileCallFactory
import com.traverse.app.di.WorldPackPathCanonicalizer
import com.traverse.app.ui.io.AndroidLocationSignalSample
import com.traverse.app.ui.io.CompassHeadingSample
import com.traverse.designsystem.components.TvHapticCue
import com.traverse.designsystem.components.TvHaptics
import com.traverse.designsystem.generated.LocalTvTheme
import com.traverse.designsystem.generated.TvTheme
import com.traverse.designsystem.generated.TvThemeMode
import com.traverse.designsystem.generated.TvVisualPreset
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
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
import com.traverse.presentation.packs.RegionPackManagerIntent
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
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
    const val FRONTIER_STROKE_OPACITY: Float = 0.92f
    const val FRONTIER_HALO_MIN_OPACITY: Float = 0.18f
    const val FRONTIER_HALO_MAX_OPACITY: Float = 0.24f

    fun fogOpacity(theme: TvTheme): Float = theme.mapFog.fogAlpha.coerceIn(0f, 1f)

    fun frontierStrokeOpacity(theme: TvTheme): Float =
        theme.mapFog.frontierStrokeAlpha.coerceIn(0f, 1f)

    fun frontierHaloOpacity(theme: TvTheme): Float =
        theme.mapFog.frontierHaloAlpha.coerceIn(FRONTIER_HALO_MIN_OPACITY, FRONTIER_HALO_MAX_OPACITY)

    // INVARIANT: packages/map-fog-engine clamps shader u_opacity to [0.70, 0.85]; pre-blending tint
    // from ground -> fog by (fogAlpha / 0.70) matches the calibrated theme token alpha directly.
    fun buildFogVisualConfig(theme: TvTheme): FogVisualConfig {
        val shaderOpacity = FogVisualConfig.MIN_OPACITY.toFloat()
        val targetAlpha = fogOpacity(theme)
        val blend = (targetAlpha / shaderOpacity).coerceIn(0f, 1f)
        val ground = theme.mapFog.ground
        val fog = theme.mapFog.fog
        val tintR = ground.red + (fog.red - ground.red) * blend
        val tintG = ground.green + (fog.green - ground.green) * blend
        val tintB = ground.blue + (fog.blue - ground.blue) * blend
        val frontierStroke = theme.mapFog.frontierStroke
        val frontierHalo = theme.mapFog.frontierHalo
        val haloAlpha = frontierHaloOpacity(theme)

        return FogVisualConfig(
            opacity = FogVisualConfig.MIN_OPACITY,
            fogTintRgba = FogTintRgba(tintR, tintG, tintB, targetAlpha),
            frontierStrokeRgba = FogTintRgba(
                frontierStroke.red,
                frontierStroke.green,
                frontierStroke.blue,
                frontierStrokeOpacity(theme),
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
    val tilt: Double = 0.0,
    val bearing: Double = 0.0,
)

enum class MapCameraCycleStage {
    CENTER_2D,
    COURSE_3D_50,
    OVERVIEW_2D,
}

// Identity distinguishes repeated requests for the same place and protects against late acknowledgements.
internal sealed class MapCameraCommand {
    class FlyTo(val coordinate: GeoCoordinate) : MapCameraCommand()
    class FitBounds(val bbox: RegionBBox) : MapCameraCommand()
    class Recenter : MapCameraCommand()
}

internal class LiveRoutePreview(val option: com.traverse.domain.quest.OfflineRouteCandidate?) {
    val route get() = option?.route
}

internal class LiveMapHost(
    val graph: TraVerseAppGraph,
    val preview: Boolean,
    val debugCameraOverride: DebugCameraOverride? = null,
) {
    val routePreview = MutableStateFlow<LiveRoutePreview?>(null)
    val downloadState: StateFlow<RegionPackDownloadUiState>
        get() = graph.regionPackInstallCoordinator.uiState

    val fogUnionCache: FogUnionGeometryCache = FogUnionGeometryCache()

    private val cameraEngine = MapCameraTrackingEngine(
        initialMode = MapCameraTrackingMode.FOLLOW_NORTH_UP,
        reduceMotion = false,
    )

    private val _cameraSnapshot = MutableStateFlow(cameraEngine.currentSnapshot())
    val cameraSnapshot: StateFlow<CameraTrackingSnapshot> = _cameraSnapshot.asStateFlow()

    private val _cameraCycleStage = MutableStateFlow(MapCameraCycleStage.CENTER_2D)
    val cameraCycleStage: StateFlow<MapCameraCycleStage> = _cameraCycleStage.asStateFlow()

    private val _pendingCameraCommand = MutableStateFlow<MapCameraCommand?>(null)
    val pendingCameraCommand = _pendingCameraCommand.asStateFlow()

    fun acknowledgeCameraCommand(command: MapCameraCommand) {
        _pendingCameraCommand.compareAndSet(command, null)
    }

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

    private val _activeCameraZoom = MutableStateFlow(LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM)
    val activeCameraZoom: StateFlow<Double> = _activeCameraZoom.asStateFlow()

    private var reduceMotionEnabled: Boolean = false

    fun updateLocationPermission(granted: Boolean) {
        _hasLocationPermission.value = granted
    }

    fun updateReduceMotion(enabled: Boolean, nowMs: Long = System.currentTimeMillis(), isActiveRideRecording: Boolean = false) {
        reduceMotionEnabled = enabled
        synchronized(cameraEngine) {
            _cameraSnapshot.value = cameraEngine.setReduceMotion(enabled, nowMs, isActiveRideRecording)
        }
    }

    fun requestRecenter() {
        _pendingCameraCommand.value = MapCameraCommand.Recenter()
    }

    fun requestFlyTo(
        coordinate: GeoCoordinate,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(cameraEngine) {
            _cameraSnapshot.value = cameraEngine.onUserPanOrRotateGesture(
                nowMs = nowMs,
                currentCameraBearingDeg = _cameraSnapshot.value.cameraBearingDeg,
                isActiveRideRecording = false,
            )
        }
        _pendingCameraCommand.value = MapCameraCommand.FlyTo(coordinate)
    }

    fun requestFlyToBounds(
        bbox: RegionBBox,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(cameraEngine) {
            _cameraSnapshot.value = cameraEngine.onUserPanOrRotateGesture(
                nowMs = nowMs,
                currentCameraBearingDeg = _cameraSnapshot.value.cameraBearingDeg,
                isActiveRideRecording = false,
            )
        }
        _pendingCameraCommand.value = MapCameraCommand.FitBounds(bbox)
    }

    // 3-state camera cycle (B8): Центр (2D) -> 3D-курс (50°) -> 2D-обзор -> Центр
    fun cycleTrackingMode(
        nowMs: Long = System.currentTimeMillis(),
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val nextStage = when (_cameraCycleStage.value) {
            MapCameraCycleStage.CENTER_2D -> MapCameraCycleStage.COURSE_3D_50
            MapCameraCycleStage.COURSE_3D_50 -> MapCameraCycleStage.OVERVIEW_2D
            MapCameraCycleStage.OVERVIEW_2D -> MapCameraCycleStage.CENTER_2D
        }
        _cameraCycleStage.value = nextStage
        val next = synchronized(cameraEngine) {
            when (nextStage) {
                MapCameraCycleStage.CENTER_2D ->
                    cameraEngine.setMode(MapCameraTrackingMode.FOLLOW_NORTH_UP, nowMs, isActiveRideRecording)
                MapCameraCycleStage.COURSE_3D_50 -> {
                    val base = cameraEngine.setMode(MapCameraTrackingMode.FOLLOW_HEADING_UP, nowMs, isActiveRideRecording)
                    base.copy(cameraPitchDeg = if (reduceMotionEnabled) 0.0 else COURSE_3D_PITCH_DEG)
                }
                MapCameraCycleStage.OVERVIEW_2D ->
                    cameraEngine.setMode(MapCameraTrackingMode.FOLLOW_NORTH_UP, nowMs, isActiveRideRecording)
                        .copy(cameraBearingDeg = 0.0, cameraPitchDeg = 0.0)
            }
        }
        _cameraSnapshot.value = next
        requestRecenter()
        return next
    }

    fun toggle2d3dPitch(
        nowMs: Long = System.currentTimeMillis(),
        isActiveRideRecording: Boolean = false,
    ): CameraTrackingSnapshot {
        val nextStage = if (_cameraCycleStage.value == MapCameraCycleStage.COURSE_3D_50) {
            MapCameraCycleStage.CENTER_2D
        } else {
            MapCameraCycleStage.COURSE_3D_50
        }
        _cameraCycleStage.value = nextStage
        val next = synchronized(cameraEngine) {
            when (nextStage) {
                MapCameraCycleStage.COURSE_3D_50 -> {
                    val base = cameraEngine.setMode(MapCameraTrackingMode.FOLLOW_HEADING_UP, nowMs, isActiveRideRecording)
                    base.copy(cameraPitchDeg = if (reduceMotionEnabled) 0.0 else COURSE_3D_PITCH_DEG)
                }
                else -> cameraEngine.setMode(MapCameraTrackingMode.FOLLOW_NORTH_UP, nowMs, isActiveRideRecording)
                    .copy(cameraPitchDeg = 0.0)
            }
        }
        _cameraSnapshot.value = next
        requestRecenter()
        return next
    }

    companion object {
        const val COURSE_3D_PITCH_DEG: Double = 50.0
        const val OVERVIEW_2D_ZOOM: Double = 11.4
        const val FLY_TO_ZOOM: Double = 14.8
        const val LIVE_FOG_THROTTLE_MS: Long = 650L
        const val SOURCE_ELEVATION_SCRUB_CURSOR_ID: String = "elevation-scrub-cursor"
        const val SOURCE_LIVE_SESSION_TRACK_ID: String = "live-session-track"
        const val LAYER_PLANNED_ROUTE_CASING_ID: String = "planned-route-casing"
        const val LAYER_PLANNED_ROUTE_ID: String = "planned-route"
        const val LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID: String = "planned-route-casing-hud-top"
        const val LAYER_PLANNED_ROUTE_XRAY_ID: String = "planned-route-xray"
        const val LAYER_LIVE_SESSION_TRACK_CASING_ID: String = "live-session-track-casing"
        const val LAYER_LIVE_SESSION_TRACK_ID: String = "live-session-track"
        const val LAYER_LIVE_SESSION_TRACK_CASING_HUD_TOP_ID: String = "live-session-track-casing-hud-top"
        const val LAYER_LIVE_SESSION_TRACK_XRAY_ID: String = "live-session-track-xray"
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
        requestRecenter()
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

    internal fun updateActiveCameraViewport(center: GeoCoordinate?, zoom: Double?) {
        if (center != null) {
            _activeCameraCenter.value = center
        }
        if (zoom != null && zoom.isFinite()) {
            _activeCameraZoom.value = zoom
        }
    }

    fun resolveInstalledPackDir(state: RegionPackDownloadUiState): File? {
        val focusedId = graph.atlasMapViewModel.uiState.value.focusedRegionPackId
        val mounted = graph.worldMountedPacks.value.mountedPacks
        val packId = mounted.firstOrNull { it.packId == focusedId }?.packId
            ?: mounted.firstOrNull()?.packId
            ?: (state as? RegionPackDownloadUiState.Installed)?.packDir?.name
            ?: graph.localPreferences.activeRegionPackId
        return WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(graph.regionPacksRoot, packId)?.parentFile
    }

    fun resolvePackBBox(state: RegionPackDownloadUiState): RegionPackCatalogBBox? {
        val focusedId = graph.atlasMapViewModel.uiState.value.focusedRegionPackId
        val mounted = graph.worldMountedPacks.value.mountedPacks
        if (focusedId != null) {
            mounted.firstOrNull { it.packId == focusedId }?.bbox?.let { return it }
        }
        val cam = _activeCameraCenter.value
        if (cam != null) {
            mounted
                .filter { it.bbox.contains(cam) }
                .minByOrNull { it.bbox.areaDegreesSq }
                ?.bbox
                ?.let { return it }
        }
        mounted.firstOrNull()?.bbox?.let { return it }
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

private fun Color.cssRgba() =
    String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(), alpha)

private fun String.rgbHex(): String =
    if (length == 9 && startsWith("#")) substring(0, 7) else this

private fun formatJsonFloat(value: Float): String = String.format(Locale.US, "%.4f", value)

private fun formatZoom(zoom: Double): String =
    if (zoom == zoom.toInt().toDouble()) zoom.toInt().toString() else zoom.toString()

private const val OFFLINE_GLYPHS_URL = "asset://glyphs/{fontstack}/{range}.pbf"
private const val RU_NAME_EXPR = """["coalesce",["get","name:ru"],["get","name"],["get","name:en"]]"""
private const val HAS_ANY_NAME_FILTER = """["any",["has","name:ru"],["has","name"],["has","name:en"]]"""
private const val SURFACE_ROAD_GUARDS =
    """["!=",["get","brunnel"],"bridge"],["!=",["get","brunnel"],"tunnel"],["!=",["get","subclass"],"subway"],["!=",["get","indoor"],1],["==",["geometry-type"],"LineString"]"""

internal fun offlineStyle(tiles: File, theme: TvTheme, relief: Boolean, initialPitchDeg: Double = 0.0): String =
    offlineStyle(
        overviewTiles = null,
        regionalTiles = tiles,
        regionalPackBBox = null,
        theme = theme,
        relief = relief,
        initialPitchDeg = initialPitchDeg,
    )

internal fun offlineWorldStyle(
    overviewTiles: File?,
    worldTileGeneration: Long,
    installedPackBBoxes: List<RegionPackCatalogBBox>,
    theme: TvTheme,
    relief: Boolean,
    initialPitchDeg: Double = 0.0,
): String {
    return offlineStyleInternal(
        overviewTiles = overviewTiles,
        regionalTiles = null,
        regionalPackBBox = null,
        worldTileUrlTemplate = if (installedPackBBoxes.isNotEmpty()) {
            TraVerseWorldTileCallFactory.tileUrlTemplate(worldTileGeneration)
        } else {
            null
        },
        installedPackBBoxes = installedPackBBoxes,
        theme = theme,
        relief = relief,
        initialPitchDeg = initialPitchDeg,
    )
}

internal fun offlineStyle(
    overviewTiles: File?,
    regionalTiles: File?,
    regionalPackBBox: RegionPackCatalogBBox?,
    theme: TvTheme,
    relief: Boolean,
    initialPitchDeg: Double = 0.0,
): String = offlineStyleInternal(
    overviewTiles = overviewTiles,
    regionalTiles = regionalTiles,
    regionalPackBBox = regionalPackBBox,
    worldTileUrlTemplate = null,
    installedPackBBoxes = emptyList(),
    theme = theme,
    relief = relief,
    initialPitchDeg = initialPitchDeg,
)

private fun offlineStyleInternal(
    overviewTiles: File?,
    regionalTiles: File?,
    regionalPackBBox: RegionPackCatalogBBox?,
    worldTileUrlTemplate: String?,
    installedPackBBoxes: List<RegionPackCatalogBBox>,
    theme: TvTheme,
    relief: Boolean,
    initialPitchDeg: Double = 0.0,
): String {
    val m = theme.mapFog
    val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
    val reliefActive = relief && !isSunlightHud
    val labelHaloRgba = m.labelHalo.cssRgba()
    val cyclewayOpacity = formatJsonFloat(m.cyclewayAlpha)
    val routeCasingOpacity = formatJsonFloat(m.routeCasingAlpha)
    val lightColorHex = m.lightSunHex
    // INVARIANT: Unified 0.54 daylight/night intensity prevents 3D FillExtrusionPattern cloud brightness jumps between 2D/3D & relief toggles.
    val lightIntensity = if (isSunlightHud) "0.0" else "0.54"
    val miterLimitStr = formatJsonFloat(m.frontierMiterLimit)
    val secondaryCss = theme.colors.accentSecondary.css()
    val facetOpacityExpr = if (isSunlightHud || m.hexFacetOpacity <= 0f) {
        "0.0"
    } else {
        """["interpolate",["linear"],["zoom"],12.2,0.0,${formatJsonFloat(m.hexFacetMinZoom)},${formatJsonFloat(m.hexFacetOpacity)}]"""
    }

    fun layer(
        id: String,
        type: String,
        sourceId: String,
        sourceLayer: String,
        paint: String,
        filter: String = "",
        layout: String = "",
        minZoom: Double? = null,
        maxZoom: Double? = null,
    ): String {
        val minZoomFragment = if (minZoom != null) """"minzoom":${formatZoom(minZoom)},""" else ""
        val maxZoomFragment = if (maxZoom != null) """"maxzoom":${formatZoom(maxZoom)},""" else ""
        val layoutFragment = if (layout.isNotEmpty()) """"layout":{$layout},""" else ""
        return """{"id":"$id","type":"$type","source":"$sourceId","source-layer":"$sourceLayer",$minZoomFragment$maxZoomFragment$filter$layoutFragment"paint":{$paint}}"""
    }

    val useWorldRegional = worldTileUrlTemplate != null && installedPackBBoxes.isNotEmpty()
    val hasRegionalVectors = useWorldRegional || regionalTiles != null
    val regionalSourceId = if (useWorldRegional) "world-regional" else "regional"
    val maskBBoxes: List<RegionPackCatalogBBox> = when {
        useWorldRegional -> installedPackBBoxes
        regionalTiles != null && regionalPackBBox != null -> listOf(regionalPackBBox)
        else -> emptyList()
    }

    val sources = mutableListOf<String>()
    if (overviewTiles != null) {
        sources += """"overview":{"type":"vector","url":"pmtiles://file://${overviewTiles.absolutePath}","attribution":"$OSM_ATTRIBUTION"}"""
    }
    if (useWorldRegional) {
        sources += """"world-regional":{"type":"vector","tiles":["$worldTileUrlTemplate"],"minzoom":7,"maxzoom":14,"attribution":"$OSM_ATTRIBUTION"}"""
    } else if (regionalTiles != null) {
        sources += """"regional":{"type":"vector","url":"pmtiles://file://${regionalTiles.absolutePath}","attribution":"$OSM_ATTRIBUTION"}"""
    }
    if (maskBBoxes.size == 1) {
        val box = maskBBoxes[0]
        sources += """"regional-mask":{"type":"geojson","data":{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[${box.minLon},${box.minLat}],[${box.maxLon},${box.minLat}],[${box.maxLon},${box.maxLat}],[${box.minLon},${box.maxLat}],[${box.minLon},${box.minLat}]]]}}}"""
    } else if (maskBBoxes.size > 1) {
        val multiRings = maskBBoxes.joinToString(",") { box ->
            "[[[${box.minLon},${box.minLat}],[${box.maxLon},${box.minLat}],[${box.maxLon},${box.maxLat}],[${box.minLon},${box.maxLat}],[${box.minLon},${box.minLat}]]]"
        }
        sources += """"regional-mask":{"type":"geojson","data":{"type":"Feature","geometry":{"type":"MultiPolygon","coordinates":[$multiRings]}}}"""
    }
    sources += """"${Cartography35Assets.SOURCE_DEM_CONTOURS_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"manual-hex-polygons":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"manual-hex-pins":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"exact-waypoint-pins":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"${LiveMapHost.SOURCE_ELEVATION_SCRUB_CURSOR_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"route":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    val fullWorldFeatureJson = """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-180,-85],[180,-85],[180,85],[-180,85],[-180,-85]]]}}]}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_MASK_ID}":{"type":"geojson","data":$fullWorldFeatureJson}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID}":{"type":"geojson","data":$fullWorldFeatureJson}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID}":{"type":"geojson","data":$fullWorldFeatureJson}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""
    sources += """"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}":{"type":"geojson","data":{"type":"FeatureCollection","features":[]}}"""

    val layers = mutableListOf<String>()
    layers += """{"id":"ground","type":"background","paint":{"background-color":"${m.landHex}"}}"""

    if (overviewTiles != null) {
        // INVARIANT: no maxzoom cap on overview geometry layers so MapLibre overzooms z6 everywhere outside a downloaded regional pack.
        layers += layer(
            "overview-landcover",
            "fill",
            "overview",
            "landcover",
            """"fill-color":["match",["get","class"],"wood","${m.forestHex}","grass","${m.grassHex}","sand","${m.sandHex}","${m.landHex}"],"fill-opacity":0.82""",
        )
        layers += layer("overview-landuse", "fill", "overview", "landuse", """"fill-color":"${m.landuseResidentialHex}","fill-opacity":0.65""")
        layers += layer(
            "overview-parks",
            "fill",
            "overview",
            "park",
            """"fill-color":"${m.parkHex}","fill-opacity":0.85""",
            filter = """"filter":["all",["==",["geometry-type"],"Polygon"],["!=",["get","class"],"protected_area"]],""",
        )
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
            """"line-color":"${m.roadMotorwayCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],2,0.6,6,1.8,10,2.6]""",
        )
        layers += layer(
            "overview-places",
            "symbol",
            "overview",
            "place",
            """"text-color":"${m.labelPrimaryHex}","text-halo-color":"$labelHaloRgba","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["country","state","city","town"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],1,10,4,12,6,14],"text-letter-spacing":0.04,"text-max-width":8,"text-padding":10""",
        )
    }

    if (hasRegionalVectors && maskBBoxes.isNotEmpty()) {
        // INVARIANT: cover coarse z6 overview vectors strictly inside installed pack bboxes at street zooms z7+.
        layers += """{"id":"regional-ground","type":"fill","source":"regional-mask","minzoom":7,"paint":{"fill-color":"${m.landHex}","fill-opacity":1.0}}"""
    }

    val regionalBaseZoom = if (overviewTiles != null || useWorldRegional) 7.0 else 0.0
    fun rZoom(target: Double): Double? = maxOf(regionalBaseZoom, target).takeIf { it > 0.0 }
    fun rLayer(
        id: String,
        type: String,
        sourceLayer: String,
        paint: String,
        filter: String = "",
        layout: String = "",
        minZoom: Double? = null,
        maxZoom: Double? = null,
    ): String = layer(
        id = id,
        type = type,
        sourceId = regionalSourceId,
        sourceLayer = sourceLayer,
        paint = paint,
        filter = filter,
        layout = layout,
        minZoom = minZoom,
        maxZoom = maxZoom,
    )

    if (hasRegionalVectors) {
        // Cartography 3.5 Tactile Adventure Atlas: warm land, botanical parks & stipple
        layers += layer(
            "landuse-residential",
            "fill",
            regionalSourceId,
            "landuse",
            """"fill-color":"${m.landuseResidentialHex}","fill-opacity":["interpolate",["linear"],["zoom"],10.5,0.0,12.0,0.78]""",
            filter = """"filter":["in",["get","class"],["literal",["residential","suburb","quarter","neighbourhood"]]],""",
            minZoom = rZoom(10.5),
        )
        layers += layer(
            "landuse-industrial",
            "fill",
            regionalSourceId,
            "landuse",
            """"fill-color":"${m.landuseIndustrialHex}","fill-opacity":["interpolate",["linear"],["zoom"],11.0,0.0,12.5,0.74]""",
            filter = """"filter":["in",["get","class"],["literal",["industrial","commercial","retail","railway","garages","construction","quarry"]]],""",
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "landuse-park",
            "fill",
            regionalSourceId,
            "landuse",
            """"fill-color":"${m.parkHex}","fill-opacity":0.80""",
            filter = """"filter":["in",["get","class"],["literal",["park","recreation_ground","cemetery","pitch","stadium","playground","leisure","zoo","theme_park"]]],""",
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "landcover-grass",
            "fill",
            regionalSourceId,
            "landcover",
            """"fill-color":"${m.grassHex}","fill-opacity":0.88""",
            filter = """"filter":["any",["==",["get","class"],"grass"],["in",["get","subclass"],["literal",["park","garden","recreation_ground","meadow","grassland","village_green","orchard"]]]],""",
            minZoom = rZoom(10.0),
        )
        layers += layer(
            "landcover-sand",
            "fill",
            regionalSourceId,
            "landcover",
            """"fill-color":"${m.sandHex}","fill-opacity":0.90""",
            filter = """"filter":["any",["==",["get","class"],"sand"],["in",["get","subclass"],["literal",["sand","beach"]]]],""",
            minZoom = rZoom(11.0),
        )
        val parkPolyFilter =
            """"filter":["all",["==",["geometry-type"],"Polygon"],["!=",["get","class"],"protected_area"],["!=",["get","class"],"historic"]],"""
        layers += layer(
            "parks",
            "fill",
            regionalSourceId,
            "park",
            """"fill-color":"${m.parkHex}","fill-opacity":0.90""",
            filter = parkPolyFilter,
            minZoom = rZoom(7.0),
        )
        val woodFilter =
            """"filter":["any",["==",["get","class"],"wood"],["in",["get","subclass"],["literal",["wood","forest"]]]],"""
        layers += layer(
            "landcover-wood",
            "fill",
            regionalSourceId,
            "landcover",
            """"fill-color":"${m.forestHex}","fill-opacity":0.92""",
            filter = woodFilter,
            minZoom = rZoom(8.0),
        )
        val forestOutlineOpacity = if (isSunlightHud) "0.0" else formatJsonFloat(m.forestOutlineAlpha)
        layers += layer(
            "forest-outline",
            "line",
            regionalSourceId,
            "landcover",
            """"line-color":"${m.forestOutlineHex}","line-width":1.0,"line-opacity":$forestOutlineOpacity""",
            filter = woodFilter,
            minZoom = rZoom(11.0),
        )
        val stippleOpacity = if (isSunlightHud) "0.0" else "0.85"
        layers += layer(
            "park-stipple",
            "fill",
            regionalSourceId,
            "park",
            """"fill-pattern":"${Cartography35Assets.IMAGE_BOTANICAL_STIPPLE_64}","fill-opacity":$stippleOpacity""",
            filter = parkPolyFilter,
            minZoom = rZoom(12.0),
        )
    }

    // DEM Relief v3: hillshade raster (inserted dynamically below dem-contours-line) + contours strictly ABOVE parks/forest and BELOW waterways/water.
    val reliefVisibility = if (reliefActive) "visible" else "none"
    val contourOpacityExpr = Cartography35Assets.buildDemContourOpacityExpressionJson(theme)
    val contourLabelOpacity = if (isSunlightHud) "0.0" else formatJsonFloat(Cartography35Assets.DEM_CONTOURS_LABEL_OPACITY)
    layers += """{"id":"${Cartography35Assets.LAYER_DEM_CONTOURS_LINE_ID}","type":"line","source":"${Cartography35Assets.SOURCE_DEM_CONTOURS_ID}","minzoom":${formatZoom(Cartography35Assets.DEM_CONTOURS_LINE_MIN_ZOOM)},"layout":{"visibility":"$reliefVisibility","line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.contourHexRgb}","line-width":["case",["==",["get","major"],1],${Cartography35Assets.DEM_CONTOURS_MAJOR_WIDTH},${Cartography35Assets.DEM_CONTOURS_MINOR_WIDTH}],"line-opacity":$contourOpacityExpr}}"""

    if (hasRegionalVectors) {
        // 3-Layer Sunken Shoreline Water (water-fill -> water-shallow-rim -> water-inner-glow -> water-stroke)
        layers += layer(
            "waterways",
            "line",
            regionalSourceId,
            "waterway",
            """"line-color":"${m.waterStrokeHex}","line-width":["interpolate",["exponential",1.5],["zoom"],10,["match",["get","class"],"river",1.6,"canal",1.1,0.6],14,["match",["get","class"],"river",4.2,"canal",2.6,1.3],16,["match",["get","class"],"river",7.2,"canal",4.4,2.1]],"line-opacity":0.92""",
            filter = """"filter":["!=",["get","brunnel"],"tunnel"],""",
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(9.0),
        )
        layers += layer(
            "waterways-tunnel",
            "line",
            regionalSourceId,
            "waterway",
            """"line-color":"${m.waterStrokeHex}","line-width":1.0,"line-dasharray":[3,3],"line-opacity":0.32""",
            filter = """"filter":["==",["get","brunnel"],"tunnel"],""",
            minZoom = rZoom(12.0),
        )
        layers += layer(
            "water",
            "fill",
            regionalSourceId,
            "water",
            """"fill-color":"${m.waterHex}"""",
            minZoom = rZoom(7.0),
        )
        val shallowRimOpacity = if (isSunlightHud) "0.0" else formatJsonFloat(m.waterShallowRimAlpha)
        layers += layer(
            "water-shallow-rim",
            "line",
            regionalSourceId,
            "water",
            """"line-color":"${m.waterShallowRimHex}","line-width":["interpolate",["linear"],["zoom"],12,2.5,16,5.5],"line-blur":1.5,"line-opacity":$shallowRimOpacity""",
            minZoom = rZoom(10.0),
        )
        val waterDepthOpacity = if (isSunlightHud) "0.0" else formatJsonFloat(m.waterDepthShadowAlpha)
        layers += layer(
            "water-inner-glow",
            "line",
            regionalSourceId,
            "water",
            """"line-color":"${m.waterDepthShadowHex}","line-width":["interpolate",["linear"],["zoom"],10,3.0,16,7.5],"line-blur":["interpolate",["linear"],["zoom"],10,2.2,16,5.0],"line-opacity":$waterDepthOpacity""",
            minZoom = rZoom(10.0),
        )
        layers += layer(
            "water-stroke",
            "line",
            regionalSourceId,
            "water",
            """"line-color":"${m.waterStrokeHex}","line-width":["interpolate",["linear"],["zoom"],8,0.9,14,1.0,17,1.25],"line-opacity":0.90""",
            minZoom = rZoom(8.0),
        )

        // Ground 2D building footprints strictly BELOW roads so wide z17+ casings never clip; stays visible when buildings-3d is hidden.
        layers += layer(
            "buildings-2d",
            "fill",
            regionalSourceId,
            "building",
            """"fill-color":"${m.buildingMidHex}","fill-outline-color":"${m.buildingOutline.cssRgba()}","fill-opacity":["interpolate",["linear"],["zoom"],13.0,0.0,13.8,0.88,15.0,0.65]""",
            minZoom = rZoom(13.0),
        )

        // Tunnels beneath surface roads (excluding rail/transit/subway/indoor)
        val tunnelFilter =
            """"filter":["all",["==",["get","brunnel"],"tunnel"],["!",["in",["get","class"],["literal",["rail","transit","path","ferry","aerialway"]]]],["!=",["get","subclass"],"subway"],["!=",["get","indoor"],1],["==",["geometry-type"],"LineString"]],"""
        layers += layer(
            "tunnel-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],11,2.2,14,5.4,16,10.0],"line-dasharray":[3,3],"line-opacity":0.38""",
            filter = tunnelFilter,
            layout = """"line-join":"round"""",
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "tunnel-fill",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":["match",["get","class"],["motorway","trunk"],"${m.roadMotorwayHex}","primary","${m.roadPrimaryHex}",["secondary","tertiary"],"${m.roadMajorHex}","${m.roadMinorHex}"],"line-width":["interpolate",["exponential",1.5],["zoom"],11,1.2,14,3.8,16,7.8],"line-opacity":0.38""",
            filter = tunnelFilter,
            layout = """"line-join":"round"""",
            minZoom = rZoom(11.0),
        )

        // Rail & surface tram (excluding tunnels and underground subways)
        val railFilter =
            """"filter":["all",["!=",["get","brunnel"],"tunnel"],["!=",["get","subclass"],"subway"],["!=",["get","indoor"],1],["any",["==",["get","class"],"rail"],["==",["get","subclass"],"tram"]]],"""
        layers += layer(
            "rail-base",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.railHex}","line-width":["interpolate",["linear"],["zoom"],11,0.7,14,1.2,16,1.8,18,2.4],"line-opacity":0.85""",
            filter = railFilter,
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "rail-dashes",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.railHex}","line-width":["interpolate",["linear"],["zoom"],12.5,1.8,16,3.6,18,4.8],"line-dasharray":[1,5],"line-opacity":0.72""",
            filter = railFilter,
            minZoom = rZoom(12.5),
        )

        // Park paths & footways (exclude bicycle=designated so cycleways never double-render underneath)
        layers += layer(
            "path-line",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.pathHex}","line-width":["interpolate",["exponential",1.5],["zoom"],14,0.9,16,1.5,18,2.2],"line-dasharray":[2.2,2.2],"line-opacity":0.82""",
            filter = """"filter":["all",["==",["get","class"],"path"],["in",["get","subclass"],["literal",["footway","pedestrian","path","steps"]]],["!=",["get","bicycle"],"designated"],$SURFACE_ROAD_GUARDS],""",
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(14.0),
        )

        // Laser-etched exponential 6-tier surface road network (strictly excluding bridges, tunnels, subways, indoor)
        val roadServiceOpacity = formatJsonFloat(minOf(m.roadServiceAlpha, 0.72f))
        layers += layer(
            "road-service",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadServiceHex}","line-width":["interpolate",["exponential",1.5],["zoom"],14.5,1.2,16,2.2,18,4.2],"line-opacity":$roadServiceOpacity""",
            filter = """"filter":["all",["in",["get","class"],["literal",["service","track"]]],$SURFACE_ROAD_GUARDS],""",
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(14.5),
        )
        val minorFilter =
            """"filter":["all",["in",["get","class"],["literal",["minor","residential"]]],$SURFACE_ROAD_GUARDS],"""
        layers += layer(
            "roads-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadMinorCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],13.5,2.4,14,2.9,16,5.6,18,9.0],"line-opacity":["interpolate",["linear"],["zoom"],13.5,0.0,14.2,1.0]""",
            filter = minorFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(13.5),
        )
        layers += layer(
            "roads",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadMinorHex}","line-width":["interpolate",["exponential",1.5],["zoom"],12.5,1.0,14,1.9,16,4.5,18,7.8],"line-opacity":["interpolate",["linear"],["zoom"],12.5,0.0,13.5,1.0]""",
            filter = minorFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(12.5),
        )
        val secondaryFilter =
            """"filter":["all",["in",["get","class"],["literal",["secondary","tertiary"]]],$SURFACE_ROAD_GUARDS],"""
        layers += layer(
            "road-secondary-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],10,1.8,12,3.0,14,5.0,16,8.4,18,12.8]""",
            filter = secondaryFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(10.0),
        )
        layers += layer(
            "road-secondary",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadMajorHex}","line-width":["interpolate",["exponential",1.5],["zoom"],10,0.8,12,1.6,14,3.5,16,6.9,18,11.2]""",
            filter = secondaryFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(10.0),
        )
        val primaryFilter =
            """"filter":["all",["==",["get","class"],"primary"],$SURFACE_ROAD_GUARDS],"""
        layers += layer(
            "road-primary-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadPrimaryCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],8,1.8,10,2.6,12,4.4,14,6.8,16,11.4,18,16.8]""",
            filter = primaryFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(8.0),
        )
        layers += layer(
            "road-primary",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadPrimaryHex}","line-width":["interpolate",["exponential",1.5],["zoom"],8,0.8,10,1.2,12,2.5,14,4.9,16,9.4,18,14.8]""",
            filter = primaryFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(8.0),
        )
        val motorwayFilter =
            """"filter":["all",["in",["get","class"],["literal",["motorway","trunk"]]],$SURFACE_ROAD_GUARDS],"""
        layers += layer(
            "road-motorway-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadMotorwayCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],6,["case",["==",["get","ramp"],1],1.4,2.2],10,["case",["==",["get","ramp"],1],2.4,3.8],12,["case",["==",["get","ramp"],1],3.4,5.4],14,["case",["==",["get","ramp"],1],5.2,8.4],16,["case",["==",["get","ramp"],1],8.6,14.0],18,["case",["==",["get","ramp"],1],13.0,20.8]]""",
            filter = motorwayFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(6.0),
        )
        layers += layer(
            "road-motorway",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.roadMotorwayHex}","line-width":["interpolate",["exponential",1.5],["zoom"],6,["case",["==",["get","ramp"],1],0.6,1.0],10,["case",["==",["get","ramp"],1],1.1,1.8],12,["case",["==",["get","ramp"],1],2.0,3.4],14,["case",["==",["get","ramp"],1],3.8,6.2],16,["case",["==",["get","ramp"],1],6.8,11.8],18,["case",["==",["get","ramp"],1],11.0,18.4]]""",
            filter = motorwayFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(6.0),
        )

        // Hero Cycleways: vivid solid emerald/teal (2.2 -> 4.0px) with soft ground casing
        val cyclewayFilter =
            """"filter":["all",["!=",["get","brunnel"],"tunnel"],["!=",["get","subclass"],"subway"],["!=",["get","indoor"],1],["any",["==",["get","subclass"],"cycleway"],["==",["get","bicycle"],"designated"]]],"""
        layers += layer(
            "cycleway-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.landHex}","line-width":["interpolate",["exponential",1.5],["zoom"],11.5,3.6,14,4.4,16,5.2,18,6.0],"line-opacity":0.68""",
            filter = cyclewayFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(11.5),
        )
        layers += layer(
            "cycleways",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.cyclewayHex}","line-opacity":$cyclewayOpacity,"line-width":["interpolate",["exponential",1.5],["zoom"],11.5,2.2,14,2.8,16,3.4,18,4.0]""",
            filter = cyclewayFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(11.5),
        )

        // Bridges strictly ABOVE water and surface roads with soft drop-shadow (hidden in Sunlight HUD)
        val bridgeFilter =
            """"filter":["all",["==",["get","brunnel"],"bridge"],["in",["get","class"],["literal",["motorway","trunk","primary","secondary","tertiary","minor","residential","service"]]],["!=",["get","subclass"],"subway"],["!=",["get","indoor"],1],["==",["geometry-type"],"LineString"]],"""
        val bridgeShadowOpacity = if (isSunlightHud) "0.0" else formatJsonFloat(m.bridgeShadowAlpha)
        layers += layer(
            "bridge-drop-shadow",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.bridgeShadowHex}","line-opacity":$bridgeShadowOpacity,"line-blur":2.8,"line-translate":[0,2.2],"line-translate-anchor":"viewport","line-width":["interpolate",["exponential",1.5],["zoom"],10,["match",["get","class"],["motorway","trunk"],5.5,"primary",4.4,["secondary","tertiary"],3.2,2.1],14,["match",["get","class"],["motorway","trunk"],10.8,"primary",8.7,["secondary","tertiary"],6.9,4.6],16,["match",["get","class"],["motorway","trunk"],17.2,"primary",14.0,["secondary","tertiary"],11.0,7.8],18,["match",["get","class"],["motorway","trunk"],25.0,"primary",20.2,["secondary","tertiary"],16.1,11.7]]""",
            filter = bridgeFilter,
            layout = """"line-cap":"butt","line-join":"round"""",
            minZoom = rZoom(10.0),
        )
        layers += layer(
            "bridge-casing",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":"${m.bridgeCasingHex}","line-width":["interpolate",["exponential",1.5],["zoom"],10,["match",["get","class"],["motorway","trunk"],4.8,"primary",3.8,["secondary","tertiary"],2.8,1.8],14,["match",["get","class"],["motorway","trunk"],9.4,"primary",7.6,["secondary","tertiary"],6.0,4.0],16,["match",["get","class"],["motorway","trunk"],15.0,"primary",12.2,["secondary","tertiary"],9.6,6.8],18,["match",["get","class"],["motorway","trunk"],21.8,"primary",17.6,["secondary","tertiary"],14.0,10.2]]""",
            filter = bridgeFilter,
            layout = """"line-cap":"butt","line-join":"round"""",
            minZoom = rZoom(10.0),
        )
        layers += layer(
            "bridge-fill",
            "line",
            regionalSourceId,
            "transportation",
            """"line-color":["match",["get","class"],["motorway","trunk"],"${m.roadMotorwayHex}","primary","${m.roadPrimaryHex}",["secondary","tertiary"],"${m.roadMajorHex}","${m.roadMinorHex}"],"line-width":["interpolate",["exponential",1.5],["zoom"],10,["match",["get","class"],["motorway","trunk"],1.8,"primary",1.2,["secondary","tertiary"],0.8,0.5],14,["match",["get","class"],["motorway","trunk"],6.2,"primary",4.9,["secondary","tertiary"],3.5,1.9],16,["match",["get","class"],["motorway","trunk"],11.8,"primary",9.4,["secondary","tertiary"],6.9,4.5],18,["match",["get","class"],["motorway","trunk"],18.4,"primary",14.8,["secondary","tertiary"],11.2,7.8]]""",
            filter = bridgeFilter,
            layout = """"line-cap":"round","line-join":"round"""",
            minZoom = rZoom(10.0),
        )

        // Ground building shadow cast onto streets & bridges, strictly BELOW buildings-3d (hidden in Sunlight HUD)
        val buildingShadowOpacityExpr = if (isSunlightHud) {
            "0.0"
        } else {
            """["interpolate",["linear"],["zoom"],14.5,0.0,15.2,${formatJsonFloat(m.buildingShadowAlpha)}]"""
        }
        layers += layer(
            "building-shadow",
            "fill",
            regionalSourceId,
            "building",
            """"fill-color":"${m.buildingShadowHex}","fill-opacity":$buildingShadowOpacityExpr,"fill-translate":[2.2,2.2],"fill-translate-anchor":"map"""",
            minZoom = rZoom(14.5),
        )

        // Pass-1 Grounded manual hexes, primary route, active track & internal H3 facets — strictly BELOW buildings-3d!
        // INVARIANT: Cartography 3.5++ Canonical 3D Z-Order — ground streets, bridges, facets & Pass-1 cased routes sit below buildings-3d.
        layers += """{"id":"manual-hex-fill","type":"fill","source":"manual-hex-polygons","paint":{"fill-color":"$secondaryCss","fill-opacity":0.24}}"""
        layers += """{"id":"manual-hex-stroke","type":"line","source":"manual-hex-polygons","paint":{"line-color":"$secondaryCss","line-width":2.2}}"""
        layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_CASING_ID}","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,9.0,15,12.0],"line-opacity":$routeCasingOpacity}}"""
        layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_ID}","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.plannedRouteHex}","line-width":["interpolate",["linear"],["zoom"],10,5.0,15,6.5]}}"""
        layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,8.5,15,11.5],"line-opacity":$routeCasingOpacity}}"""
        layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.trackHex}","line-width":["interpolate",["linear"],["zoom"],10,4.5,15,6.0]}}"""
        layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID}","layout":{"line-cap":"butt","line-join":"miter","line-miter-limit":$miterLimitStr},"paint":{"line-color":"${m.frontierStrokeHex}","line-width":["interpolate",["linear"],["zoom"],12.2,${formatJsonFloat(m.hexFacetWidthMin)},16,${formatJsonFloat(m.hexFacetWidthMax)}],"line-opacity":$facetOpacityExpr}}"""

        // Sculpted 3-Tier 3D Buildings with monotonic 54m architectural maquette soft-cap (strictly below 58m cloud deck).
        val building3dColorExpr =
            """["step",["coalesce",["get","render_height"],6],"${m.buildingLowHex}",10,"${m.buildingMidHex}",26,"${m.buildingHighHex}"]"""
        val building3dOpacityMax = when {
            isSunlightHud -> "0.72"
            relief -> "0.88"
            else -> "0.86"
        }
        val roundedCornerExpr = if (isSunlightHud) "0.0" else """["step",["zoom"],0.0,15.2,0.6]"""
        val buildingMaxH = m.buildingMaxHeightM.toDouble()
        val buildingBaseExpr = Cartography35Assets.buildBuildingSoftExtrusionExpressionJson(
            propertyName = "render_min_height",
            fallbackMeters = 0.0,
            pitchDeg = initialPitchDeg,
            maxHeightM = buildingMaxH,
        )
        val buildingHeightExpr = Cartography35Assets.buildBuildingSoftExtrusionExpressionJson(
            propertyName = "render_height",
            fallbackMeters = 6.0,
            pitchDeg = initialPitchDeg,
            maxHeightM = buildingMaxH,
        )
        layers += layer(
            "buildings-3d",
            "fill-extrusion",
            regionalSourceId,
            "building",
            """"fill-extrusion-color":$building3dColorExpr,"fill-extrusion-base":$buildingBaseExpr,"fill-extrusion-height":$buildingHeightExpr,"fill-extrusion-vertical-gradient":true,"fill-extrusion-rounded-corner-distance":$roundedCornerExpr,"fill-extrusion-opacity":["interpolate",["linear"],["zoom"],13.8,0.0,14.8,$building3dOpacityMax]""",
            filter = """"filter":["!=",["get","hide_3d"],true],""",
            minZoom = rZoom(Cartography35Assets.BUILDINGS_3D_MIN_ZOOM),
        )

        // DEM Relief v3 elevation labels strictly ABOVE buildings-3d and below water/park/road labels for unobstructed legibility.
        layers += """{"id":"${Cartography35Assets.LAYER_DEM_CONTOURS_LABEL_ID}","type":"symbol","source":"${Cartography35Assets.SOURCE_DEM_CONTOURS_ID}","minzoom":${formatZoom(Cartography35Assets.DEM_CONTOURS_LABEL_MIN_ZOOM)},"filter":["==",["get","major"],1],"layout":{"visibility":"$reliefVisibility","symbol-placement":"line","symbol-spacing":${Cartography35Assets.DEM_CONTOURS_LABEL_SPACING},"text-field":["concat",["to-string",["get","ele"]]," м"],"text-font":["Noto Sans Medium"],"text-size":${formatZoom(Cartography35Assets.DEM_CONTOURS_LABEL_SIZE)},"text-max-angle":25,"text-allow-overlap":false,"text-padding":${Cartography35Assets.DEM_CONTOURS_LABEL_PADDING}},"paint":{"text-color":"${m.contourHexRgb}","text-opacity":$contourLabelOpacity,"text-halo-color":"$labelHaloRgba","text-halo-width":${Cartography35Assets.DEM_CONTOURS_LABEL_HALO_WIDTH},"text-halo-blur":0.4}}"""

        // Anti-Slop 100% offline Cyrillic labels BELOW fog (water-matched halo on rivers, disciplined transit POIs)
        layers += layer(
            "water-name-line",
            "symbol",
            regionalSourceId,
            "waterway",
            """"text-color":"${m.labelWaterHex}","text-halo-color":"${m.waterHex}","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":$HAS_ANY_NAME_FILTER,""",
            layout = """"symbol-placement":"line","symbol-spacing":380,"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Italic"],"text-size":["interpolate",["linear"],["zoom"],11,10.5,15,13],"text-letter-spacing":0.08,"text-max-angle":30""",
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "water-name-point",
            "symbol",
            regionalSourceId,
            "water_name",
            """"text-color":"${m.labelWaterHex}","text-halo-color":"${m.waterHex}","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":$HAS_ANY_NAME_FILTER,""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Italic"],"text-size":["interpolate",["linear"],["zoom"],11,10.5,15,12.5],"text-letter-spacing":0.05,"text-max-width":7,"text-padding":10""",
            minZoom = rZoom(11.0),
        )
        layers += layer(
            "park-label",
            "symbol",
            regionalSourceId,
            "park",
            """"text-color":"${m.labelParkHex}","text-halo-color":"$labelHaloRgba","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":["all",["==",["geometry-type"],"Point"],["!=",["get","class"],"protected_area"],["!=",["get","class"],"historic"],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],12,10.5,15,13],"text-letter-spacing":0.03,"text-max-width":7,"text-padding":12""",
            minZoom = rZoom(12.0),
        )
        layers += layer(
            "poi-transit",
            "symbol",
            regionalSourceId,
            "poi",
            """"text-color":"${m.labelTransitHex}","text-halo-color":"$labelHaloRgba","text-halo-width":1.7,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["railway","subway","transit"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],14,10,16,11.5],"text-max-width":8,"text-padding":10""",
            minZoom = rZoom(14.0),
        )
        layers += layer(
            "road-label-minor",
            "symbol",
            regionalSourceId,
            "transportation_name",
            """"text-color":"${m.labelSecondaryHex}","text-halo-color":"$labelHaloRgba","text-halo-width":1.6,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["minor","residential"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"symbol-placement":"line","symbol-spacing":280,"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],15,10,17,11.5],"text-max-angle":28,"text-padding":6""",
            minZoom = rZoom(15.0),
        )
        layers += layer(
            "road-label-secondary",
            "symbol",
            regionalSourceId,
            "transportation_name",
            """"text-color":"${m.labelPrimaryHex}","text-halo-color":"$labelHaloRgba","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["secondary","tertiary"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"symbol-placement":"line","symbol-spacing":300,"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],13.5,10,16,12],"text-letter-spacing":0.01,"text-max-angle":30,"text-padding":6""",
            minZoom = rZoom(13.5),
        )
        layers += layer(
            "road-label-primary",
            "symbol",
            regionalSourceId,
            "transportation_name",
            """"text-color":"${m.labelPrimaryHex}","text-halo-color":"$labelHaloRgba","text-halo-width":2.0,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["motorway","trunk","primary"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"symbol-placement":"line","symbol-spacing":340,"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],12,10.5,16,13],"text-letter-spacing":0.02,"text-max-angle":30,"text-padding":8""",
            minZoom = rZoom(12.0),
        )
    }

    // Cartography 3.5++ Stepped Amphitheater 3D Cloud Canopy (M_0 veil/frontier, M_collar = M_0 \ M_1, M_1 macro @ 58m, M_2 crown/micro @ 70/82m).
    val tuning = Cartography35Assets.resolveCloudTuning(theme)
    val fogOpacity = formatJsonFloat(TraVerseFogStylePolicy.fogOpacity(theme))
    val frontierStrokeOpacity = formatJsonFloat(TraVerseFogStylePolicy.frontierStrokeOpacity(theme))
    val use3DClouds = !isSunlightHud && tuning.parallaxLayers >= 2 && tuning.deckBaseHeightM > 0f
    val useCrownDeck = use3DClouds && tuning.parallaxLayers >= 3 && m.cloudCrownOpacity > 0f
    val cloudOpacities = Cartography35Assets.computeCloudDeckOpacities(
        theme = theme,
        pitchDeg = initialPitchDeg,
        reliefActive = reliefActive,
    )
    val cloudCollarOpacity = formatJsonFloat(cloudOpacities.collarOpacity)
    val cloudMacroOpacity = formatJsonFloat(cloudOpacities.macroOpacity)
    val cloudCrownOpacity = formatJsonFloat(cloudOpacities.crownOpacity)
    val cloudMicroOpacityExpr = Cartography35Assets.buildCloudMicroOpacityExpressionJson(cloudOpacities.microMaxOpacity)
    val cloudVisibility = if (isSunlightHud || !use3DClouds) "none" else "visible"
    val macro3dM = if (use3DClouds) tuning.deckBaseHeightM.toDouble() else 0.0
    val crown3dM = if (useCrownDeck) {
        tuning.deckBaseHeightM.toDouble() + Cartography35Assets.CROWN_THICKNESS_FRACTION * tuning.deckThicknessM.toDouble()
    } else {
        0.0
    }
    val micro3dM = if (use3DClouds) {
        tuning.deckBaseHeightM.toDouble() + tuning.deckThicknessM.toDouble()
    } else {
        0.0
    }
    val macroHeightExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_MACRO_M,
        macro3dM,
        initialPitchDeg,
        1.0,
    )
    val macroBaseExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_MACRO_M,
        macro3dM,
        initialPitchDeg,
        Cartography35Assets.ALTITUDE_BASE_RATIO,
    )
    val crownHeightExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_CROWN_M,
        crown3dM,
        initialPitchDeg,
        1.0,
    )
    val crownBaseExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_CROWN_M,
        crown3dM,
        initialPitchDeg,
        Cartography35Assets.ALTITUDE_BASE_RATIO,
    )
    val microHeightExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_MICRO_M,
        micro3dM,
        initialPitchDeg,
        1.0,
    )
    val microBaseExpr = Cartography35Assets.buildPitchCoupledCloudAltitudeExpressionJson(
        Cartography35Assets.CLOUD_2D_FLOOR_MICRO_M,
        micro3dM,
        initialPitchDeg,
        Cartography35Assets.ALTITUDE_BASE_RATIO,
    )
    val mistOuterOpacity = if (isSunlightHud || m.fogCloudRimAlpha <= 0f) "0.0" else formatJsonFloat(m.fogCloudRimAlpha)
    val frontierBloomOpacity = if (isSunlightHud || m.fogFrontierBloomAlpha <= 0f) "0.0" else formatJsonFloat(m.fogFrontierBloomAlpha)
    if (!hasRegionalVectors) {
        layers += """{"id":"manual-hex-fill","type":"fill","source":"manual-hex-polygons","paint":{"fill-color":"$secondaryCss","fill-opacity":0.24}}"""
        layers += """{"id":"manual-hex-stroke","type":"line","source":"manual-hex-polygons","paint":{"line-color":"$secondaryCss","line-width":2.2}}"""
        layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_CASING_ID}","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,9.0,15,12.0],"line-opacity":$routeCasingOpacity}}"""
        layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_ID}","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.plannedRouteHex}","line-width":["interpolate",["linear"],["zoom"],10,5.0,15,6.5]}}"""
        layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,8.5,15,11.5],"line-opacity":$routeCasingOpacity}}"""
        layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.trackHex}","line-width":["interpolate",["linear"],["zoom"],10,4.5,15,6.0]}}"""
        layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID}","layout":{"line-cap":"butt","line-join":"miter","line-miter-limit":$miterLimitStr},"paint":{"line-color":"${m.frontierStrokeHex}","line-width":["interpolate",["linear"],["zoom"],12.2,${formatJsonFloat(m.hexFacetWidthMin)},16,${formatJsonFloat(m.hexFacetWidthMax)}],"line-opacity":$facetOpacityExpr}}"""
        layers += """{"id":"${Cartography35Assets.LAYER_DEM_CONTOURS_LABEL_ID}","type":"symbol","source":"${Cartography35Assets.SOURCE_DEM_CONTOURS_ID}","minzoom":${formatZoom(Cartography35Assets.DEM_CONTOURS_LABEL_MIN_ZOOM)},"filter":["==",["get","major"],1],"layout":{"visibility":"$reliefVisibility","symbol-placement":"line","symbol-spacing":${Cartography35Assets.DEM_CONTOURS_LABEL_SPACING},"text-field":["concat",["to-string",["get","ele"]]," м"],"text-font":["Noto Sans Medium"],"text-size":${formatZoom(Cartography35Assets.DEM_CONTOURS_LABEL_SIZE)},"text-max-angle":25,"text-allow-overlap":false,"text-padding":${Cartography35Assets.DEM_CONTOURS_LABEL_PADDING}},"paint":{"text-color":"${m.contourHexRgb}","text-opacity":$contourLabelOpacity,"text-halo-color":"$labelHaloRgba","text-halo-width":${Cartography35Assets.DEM_CONTOURS_LABEL_HALO_WIDTH},"text-halo-blur":0.4}}"""
    }
    // Plane 0 (z = 0 m, M_0): Ground veil + detached 135-deg SE cloud cast shadow pattern in non-Sunlight 3D; flat fill-color in Sunlight HUD.
    if (use3DClouds) {
        layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_MASK_ID}","type":"fill","source":"${SparseFogUnionBuilder.SOURCE_FOG_MASK_ID}","paint":{"fill-pattern":"${Cartography35Assets.IMAGE_FOG_GROUND_SHADOW_704}","fill-opacity":1.0}}"""
    } else {
        layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_MASK_ID}","type":"fill","source":"${SparseFogUnionBuilder.SOURCE_FOG_MASK_ID}","paint":{"fill-color":"${m.fogHexRgb}","fill-opacity":$fogOpacity}}"""
    }
    // Seamless M_collar = M_0 \ M_1 (z = 0 m): 100% macroOpacity in 2D (0 bald moat), fades smoothly to 25% valley mist at 3D pitch.
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_CLOUD_COLLAR_ID}","type":"fill","source":"${SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID}","layout":{"visibility":"$cloudVisibility"},"paint":{"fill-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512}","fill-opacity":$cloudCollarOpacity}}"""
    // Plane 1..3: Thin-cap pitch-coupled 3D fill-extrusion decks strictly above 54m buildings (M_1 @ 58m, M_2 @ 70/82m).
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_CLOUD_MACRO_ID}","type":"fill-extrusion","source":"${SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID}","layout":{"visibility":"$cloudVisibility"},"paint":{"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MACRO_512}","fill-extrusion-height":$macroHeightExpr,"fill-extrusion-base":$macroBaseExpr,"fill-extrusion-vertical-gradient":false,"fill-extrusion-opacity":$cloudMacroOpacity}}"""
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_CLOUD_CROWN_ID}","type":"fill-extrusion","source":"${SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID}","layout":{"visibility":"$cloudVisibility"},"paint":{"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_CROWN_704}","fill-extrusion-height":$crownHeightExpr,"fill-extrusion-base":$crownBaseExpr,"fill-extrusion-vertical-gradient":false,"fill-extrusion-opacity":$cloudCrownOpacity}}"""
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_CLOUD_MICRO_ID}","type":"fill-extrusion","source":"${SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID}","layout":{"visibility":"$cloudVisibility"},"paint":{"fill-extrusion-pattern":"${Cartography35Assets.IMAGE_FOG_CLOUD_MICRO_256}","fill-extrusion-height":$microHeightExpr,"fill-extrusion-base":$microBaseExpr,"fill-extrusion-vertical-gradient":false,"fill-extrusion-opacity":$cloudMicroOpacityExpr}}"""
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_FRONTIER_MIST_OUTER_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}","layout":{"line-cap":"butt","line-join":"miter","line-miter-limit":$miterLimitStr},"paint":{"line-color":"${m.fogCloudRimHex}","line-width":["interpolate",["linear"],["zoom"],10,8.0,15,16.0],"line-blur":["interpolate",["linear"],["zoom"],10,6.0,15,12.0],"line-offset":["interpolate",["linear"],["zoom"],10,3.0,15,6.0],"line-opacity":$mistOuterOpacity}}"""
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_FRONTIER_HALO_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}","layout":{"line-cap":"butt","line-join":"miter","line-miter-limit":$miterLimitStr},"paint":{"line-color":"${m.fogFrontierBloomHex}","line-width":["interpolate",["linear"],["zoom"],10,2.0,12,2.8,14,3.6,15,4.4,17,5.2],"line-blur":${SparseFogUnionBuilder.FRONTIER_HALO_BLUR_DP},"line-opacity":$frontierBloomOpacity}}"""
    layers += """{"id":"${SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID}","type":"line","source":"${SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID}","layout":{"line-cap":"butt","line-join":"miter","line-miter-limit":$miterLimitStr},"paint":{"line-color":"${m.frontierStrokeHex}","line-opacity":$frontierStrokeOpacity,"line-width":["interpolate",["linear"],["zoom"],10,${formatJsonFloat(m.frontierWidthZ10)},12,${formatJsonFloat(m.frontierWidthZ12)},14,${formatJsonFloat(m.frontierWidthZ14)},15,${formatJsonFloat(m.frontierWidthZ15)},17,${formatJsonFloat(m.frontierWidthZ17)}]}}"""

    if (hasRegionalVectors) {
        // Macro orientation labels ABOVE fog so riders can plan routes into unexplored districts & cities.
        layers += layer(
            "place-neighbourhood",
            "symbol",
            regionalSourceId,
            "place",
            """"text-color":"${m.labelSecondaryHex}","text-opacity":0.82,"text-halo-color":"$labelHaloRgba","text-halo-width":1.6,"text-halo-blur":0.4""",
            filter = """"filter":["all",["==",["get","class"],"neighbourhood"],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],13,10.5,15,12],"text-letter-spacing":0.06,"text-max-width":8,"text-padding":16""",
            minZoom = rZoom(13.0),
            maxZoom = 16.0,
        )
        layers += layer(
            "place-suburb",
            "symbol",
            regionalSourceId,
            "place",
            """"text-color":"${m.labelSecondaryHex}","text-opacity":0.86,"text-halo-color":"$labelHaloRgba","text-halo-width":1.8,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["suburb","quarter"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],11,11,14,13.5],"text-transform":"uppercase","text-letter-spacing":0.10,"text-max-width":8,"text-padding":18""",
            minZoom = rZoom(11.0),
            maxZoom = 15.5,
        )
        layers += layer(
            "place-city",
            "symbol",
            regionalSourceId,
            "place",
            """"text-color":"${m.labelPrimaryHex}","text-halo-color":"$labelHaloRgba","text-halo-width":2.0,"text-halo-blur":0.4""",
            filter = """"filter":["all",["in",["get","class"],["literal",["city","town","village"]]],$HAS_ANY_NAME_FILTER],""",
            layout = """"text-field":$RU_NAME_EXPR,"text-font":["Noto Sans Medium"],"text-size":["interpolate",["linear"],["zoom"],7,13,10,16,13,18],"text-letter-spacing":0.04,"text-max-width":8,"text-padding":12""",
            minZoom = rZoom(7.0),
            maxZoom = 13.5,
        )
    }

    // Pass-2 Translucent Peek-Through Route & Active Track (above place-city & privacy-boundary, strictly below pins & puck).
    // Shares existing GeoJsonSources (0 geometry duplication); HUD top casing active ONLY in SunlightHud (>= 12:1 safety).
    val xrayOpacity = formatJsonFloat(Cartography35Assets.resolveRouteXrayOpacity(theme))
    val hudTopCasingVis = if (isSunlightHud) "visible" else "none"
    val hudTopCasingOpacity = if (isSunlightHud) "1.0" else "0.0"
    layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID}","type":"line","source":"route","layout":{"visibility":"$hudTopCasingVis","line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,9.0,15,12.0],"line-opacity":$hudTopCasingOpacity}}"""
    layers += """{"id":"${LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID}","type":"line","source":"route","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.plannedRouteHex}","line-width":["interpolate",["linear"],["zoom"],10,5.0,15,6.5],"line-opacity":$xrayOpacity}}"""
    layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_CASING_HUD_TOP_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"visibility":"$hudTopCasingVis","line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.routeCasingHex}","line-width":["interpolate",["linear"],["zoom"],10,8.5,15,11.5],"line-opacity":$hudTopCasingOpacity}}"""
    layers += """{"id":"${LiveMapHost.LAYER_LIVE_SESSION_TRACK_XRAY_ID}","type":"line","source":"${LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID}","layout":{"line-cap":"round","line-join":"round"},"paint":{"line-color":"${m.trackHex}","line-width":["interpolate",["linear"],["zoom"],10,4.5,15,6.0],"line-opacity":$xrayOpacity}}"""
    layers += """{"id":"elevation-scrub-marker","type":"circle","source":"${LiveMapHost.SOURCE_ELEVATION_SCRUB_CURSOR_ID}","paint":{"circle-color":"${m.pinFillHex}","circle-radius":7.0,"circle-stroke-color":"${m.pinBorderHex}","circle-stroke-width":2.5}}"""
    layers += """{"id":"manual-hex-pins","type":"symbol","source":"manual-hex-pins","layout":{"icon-image":["get","icon"],"icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":0.5}}"""
    layers += """{"id":"atlas-forecast-markers","type":"symbol","source":"exact-waypoint-pins","filter":["==","icon","preview-new"],"layout":{"icon-image":["get","icon"],"icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":0.5}}"""
    layers += """{"id":"exact-waypoint-pins","type":"symbol","source":"exact-waypoint-pins","filter":["!=","icon","preview-new"],"layout":{"icon-image":["get","icon"],"icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":0.5}}"""
    return """{"version":8,"glyphs":"$OFFLINE_GLYPHS_URL","light":{"anchor":"map","color":"$lightColorHex","intensity":$lightIntensity,"position":[1.35,315,38]},"sources":{${sources.joinToString()}},"layers":[${layers.joinToString()}]}"""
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

internal fun buildLiveSessionTrackFeatureCollection(coordinates: List<GeoCoordinate>): FeatureCollection {
    if (coordinates.size < 2) return FeatureCollection.fromFeatures(emptyList())
    val points = coordinates
        .filter { it.latDeg.isFinite() && it.lonDeg.isFinite() }
        .map { Point.fromLngLat(it.lonDeg, it.latDeg) }
    if (points.size < 2) return FeatureCollection.fromFeatures(emptyList())
    return FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(LineString.fromLngLats(points))))
}

private fun renderNumberedPinBitmap(
    number: Int,
    fillArgb: Int,
    borderArgb: Int,
    textArgb: Int,
    sizePx: Int = 84,
    label: String = number.toString(),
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
    canvas.drawText(label, cx, textBaseline, textPaint)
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
    val density = LocalDensity.current
    remember(context) {
        TraVerseWorldMapLibreBootstrap.install(context)
        true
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
    val hasLocationPermission by host.hasLocationPermission.collectAsStateWithLifecycle()
    val cameraCommand by host.pendingCameraCommand.collectAsStateWithLifecycle()
    val cameraSnapshot by host.cameraSnapshot.collectAsStateWithLifecycle()
    val cameraCycleStage by host.cameraCycleStage.collectAsStateWithLifecycle()
    val layerVisibility by host.layerVisibility.collectAsStateWithLifecycle()
    val elevationScrubCoordinate by host.elevationScrubCoordinate.collectAsStateWithLifecycle()
    val bottomMapPaddingPx by host.bottomMapPaddingPx.collectAsStateWithLifecycle()
    val worldSnapshot by host.graph.worldMountedPacks.collectAsStateWithLifecycle()
    val view = remember(context, owner) {
        MapView(context, MapEngineController.defaultSurfaceViewOptions()).apply {
            onCreate(null)
        }
    }
    val controller = remember(view) { MapEngineController() }
    var map by remember(view) { mutableStateOf<MapLibreMap?>(null) }
    var style by remember(view) { mutableStateOf<Style?>(null) }
    var viewport by remember(view) { mutableStateOf<NativeFogViewport?>(null) }
    var currentTiltDeg by remember(view) {
        mutableFloatStateOf(
            (host.debugCameraOverride?.tilt ?: 0.0)
                .coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG)
                .toFloat(),
        )
    }
    var draggingWaypointOverride by remember(view) { mutableStateOf<Pair<UuidV7, GeoCoordinate>?>(null) }
    val relief = backdrop == AtlasBackdropStyle.RELIEF_HILLSHADE || layerVisibility.showRelief
    val isActiveRideBackdrop = backdrop == AtlasBackdropStyle.SUNLIGHT_NAVIGATION
    val effectiveBottomMapPaddingPx = if (privacyCenter != null || isActiveRideBackdrop) 0 else bottomMapPaddingPx
    val graph = host.graph
    val atlas by graph.atlasMapViewModel.uiState.collectAsStateWithLifecycle()
    val packBBox = remember(host, downloadState, installedPackDir, atlas.installedPackBBoxes) {
        if (atlas.installedPackBBoxes.isNotEmpty()) {
            null
        } else if (installedPackDir != null) {
            host.resolvePackBBox(downloadState)
        } else {
            null
        }
    }
    val activeRide by graph.activeRideHudViewModel.uiState.collectAsStateWithLifecycle()
    val phoneGuidance = graph.phoneGuidance?.hud?.collectAsStateWithLifecycle()?.value
        ?.takeIf { it.rideId == activeRide.activeRideId }
    val lastLiveCoordinate by graph.lastLiveCoordinate.collectAsStateWithLifecycle()

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        val horizonMistAlpha = Cartography35Assets.computeHorizonMistAlpha(
            tiltDeg = currentTiltDeg,
            isSunlightHud = theme.mode == TvThemeMode.SunlightHud,
        )
        if (horizonMistAlpha > 0.001f && theme.mapFog.skyHorizonTopAlpha > 0.001f) {
            val topColor = theme.mapFog.skyHorizonTop.copy(
                alpha = (theme.mapFog.skyHorizonTopAlpha * horizonMistAlpha).coerceIn(0f, 1f),
            )
            // Zero-cost native 3D atmospheric horizon mist (height = 96dp via spacing3xl * 3, non-clickable).
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(theme.metrics.spacing3xl * 3)
                    .background(Brush.verticalGradient(listOf(topColor, Color.Transparent))),
            )
        }
        if (backdrop != AtlasBackdropStyle.SHARE_POSTCARD) {
            val bottomAttributionOffset = with(density) { effectiveBottomMapPaddingPx.toDp() } + theme.metrics.spacingSm
            TraVerseOsmAttributionBadge(
                interactive = backdrop != AtlasBackdropStyle.SUNLIGHT_NAVIGATION,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = theme.metrics.spacingLg,
                        bottom = bottomAttributionOffset,
                    ),
            )
        }
    }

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
    val latestStyleForCamera by rememberUpdatedState(style)
    val latestThemeForCamera by rememberUpdatedState(theme)
    val latestReliefForCamera by rememberUpdatedState(relief)
    var lastQuantizedPitchDeg by remember(view) { mutableIntStateOf(-1) }
    var lastContextKey by remember(view) { mutableStateOf("") }
    val emitViewportSnapshot = remember(host) {
        { activeMap: MapLibreMap ->
            val b = activeMap.projection.visibleRegion.latLngBounds
            val target = activeMap.cameraPosition.target
            val camZoom = activeMap.cameraPosition.zoom
            currentTiltDeg = activeMap.cameraPosition.tilt.toFloat()
            val quantized = Cartography35Assets.quantizePitchDeg(activeMap.cameraPosition.tilt)
            if (quantized != lastQuantizedPitchDeg) {
                lastQuantizedPitchDeg = quantized
                latestStyleForCamera?.let { loadedStyle ->
                    Cartography35Assets.syncPitchCoupled3DElevation(
                        style = loadedStyle,
                        pitchDeg = quantized.toDouble(),
                        theme = latestThemeForCamera,
                        reliefActive = latestReliefForCamera,
                        animateOpacityTransition = false,
                    )
                }
            }
            val shouldUpdateCenter = latestBackdropForCamera != AtlasBackdropStyle.PRIVACY_ZONE_EDIT ||
                LiveMapCameraPolicy.shouldPropagateCameraMoveToPrivacyCenter(
                    backdrop = latestBackdropForCamera,
                    isPrivacyCenterLocked = latestIsPrivacyCenterLocked,
                )
            if (shouldUpdateCenter && target != null && target.latitude.isFinite() && target.longitude.isFinite()) {
                val centerCoord = GeoCoordinate(target.latitude, target.longitude)
                host.updateActiveCameraViewport(centerCoord, camZoom)
                if (latestBackdropForCamera == AtlasBackdropStyle.STANDARD_QUEST ||
                    latestBackdropForCamera == AtlasBackdropStyle.RELIEF_HILLSHADE
                ) {
                    val latBucket = (target.latitude * 2_000.0).toLong()
                    val lonBucket = (target.longitude * 2_000.0).toLong()
                    val zoomBucket = (camZoom * 20.0).toInt()
                    val nextKey = "$latBucket:$lonBucket:$zoomBucket"
                    if (nextKey != lastContextKey) {
                        lastContextKey = nextKey
                        graph.atlasMapViewModel.onIntent(
                            AtlasMapIntent.UpdateViewportContext(
                                centerLatDeg = target.latitude,
                                centerLonDeg = target.longitude,
                                zoom = camZoom,
                            ),
                        )
                        if (graph.lastLiveCoordinate.value == null) {
                            graph.regionPackManagerViewModel.onIntent(
                                RegionPackManagerIntent.UpdateReferenceLocation(centerCoord),
                            )
                        }
                    }
                }
            }
            viewport = NativeFogViewport(
                b.latitudeSouth,
                b.latitudeNorth,
                b.longitudeWest,
                b.longitudeEast,
                camZoom,
                activeMap.cameraPosition.tilt.toFloat(),
                0.15f,
                System.nanoTime(),
            )
        }
    }
    DisposableEffect(map, theme, worldSnapshot.generation) {
        val active = map
        val idle = MapLibreMap.OnCameraIdleListener {
            active?.let { emitViewportSnapshot(it) }
        }
        val moveListener = MapLibreMap.OnCameraMoveListener {
            active?.cameraPosition?.tilt?.let { rawTilt ->
                val tilt = rawTilt.toFloat()
                if (kotlin.math.abs(tilt - currentTiltDeg) >= 0.25f) {
                    currentTiltDeg = tilt
                }
                val quantized = Cartography35Assets.quantizePitchDeg(rawTilt)
                if (quantized != lastQuantizedPitchDeg) {
                    lastQuantizedPitchDeg = quantized
                    latestStyleForCamera?.let { loadedStyle ->
                        Cartography35Assets.syncPitchCoupled3DElevation(
                            style = loadedStyle,
                            pitchDeg = quantized.toDouble(),
                            theme = latestThemeForCamera,
                            reliefActive = latestReliefForCamera,
                            animateOpacityTransition = false,
                        )
                    }
                }
            }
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
            active.uiSettings.isAttributionEnabled = false
            active.uiSettings.isCompassEnabled = false
            // Clamp 3D camera pitch <= 55 deg so MapLibre background void never intrudes above the horizon gradient.
            active.setMaxPitchPreference(Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG)
            active.addOnCameraIdleListener(idle)
            active.addOnCameraMoveListener(moveListener)
            active.addOnCameraMoveStartedListener(moveStarted)
            val camera = active.cameraPosition
            val debugCamera = host.debugCameraOverride
            val defaultTarget = LiveMapCameraPolicy.resolveRecenterTarget(
                hasLocationPermission = false,
                lastKnownUserLocation = null,
                installedPackBBox = worldSnapshot.bboxes.firstOrNull() ?: packBBox,
            )
            val hasRegionalPacks = worldSnapshot.mountedPacks.isNotEmpty()
            val initialZoom = if (hasRegionalPacks) LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM else 4.5
            // INVARIANT: Cartography 3.5 decouples Relief toggle from forced camera tilt so relief works cleanly in both 2D (0°) and 3D (50°).
            val resolvedTilt = when {
                debugCamera != null && debugCamera.tilt >= 0.0 ->
                    debugCamera.tilt.coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG)
                else -> camera.tilt.coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG)
            }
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
                .tilt(resolvedTilt)
                .bearing(
                    if (debugCamera != null && debugCamera.bearing != 0.0) debugCamera.bearing else camera.bearing,
                )
                .build()
            currentTiltDeg = resolvedTilt.toFloat()
        }
        onDispose {
            active?.removeOnCameraIdleListener(idle)
            active?.removeOnCameraMoveListener(moveListener)
            active?.removeOnCameraMoveStartedListener(moveStarted)
        }
    }

    // INVARIANT: Reload style ONLY when theme, overview extract, or mounted pack generation changes — zero reloads on pan/zoom or DEM toggle.
    LaunchedEffect(map, theme, overviewTilesFile, worldSnapshot.generation) {
        val active = map ?: return@LaunchedEffect
        style = null
        val patterns = Cartography35Assets.getOrBuildPatternSetAsync(graph.nativeFogPrepBridge, theme)
        val initialPitch = active.cameraPosition.tilt
            .takeIf { it.isFinite() && it >= 0.0 }
            ?: currentTiltDeg.toDouble()
        val styleJson = offlineWorldStyle(
            overviewTiles = overviewTilesFile,
            worldTileGeneration = worldSnapshot.generation,
            installedPackBBoxes = worldSnapshot.bboxes,
            theme = theme,
            relief = false,
            initialPitchDeg = initialPitch,
        )
        val styleBuilder = Cartography35Assets.attachPatterns(
            Style.Builder().fromJson(styleJson),
            patterns,
        )
        val loaded = suspendCancellableCoroutine<Style> { cont ->
            active.setStyle(styleBuilder) { loadedStyle ->
                if (cont.isActive) {
                    cont.resume(loadedStyle)
                }
            }
        }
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
        for (letter in listOf("A", "B")) {
            loaded.addImage("preview-$letter", renderNumberedPinBitmap(0, pinFillArgb, pinBorderArgb, pinInkArgb, 136, letter))
        }
        loaded.addImage("preview-new", renderNumberedPinBitmap(0, pinBorderArgb, pinFillArgb, pinInkArgb, 38, ""))
        style = loaded
        lastQuantizedPitchDeg = Cartography35Assets.quantizePitchDeg(active.cameraPosition.tilt)
        Cartography35Assets.syncPitchCoupled3DElevation(
            style = loaded,
            pitchDeg = lastQuantizedPitchDeg.toDouble(),
            theme = theme,
            reliefActive = relief,
            animateOpacityTransition = false,
        )
        emitViewportSnapshot(active)
    }

    LaunchedEffect(style, theme, relief) {
        val loaded = style ?: return@LaunchedEffect
        val quantized = Cartography35Assets.quantizePitchDeg(map?.cameraPosition?.tilt ?: currentTiltDeg.toDouble())
        lastQuantizedPitchDeg = quantized
        Cartography35Assets.syncPitchCoupled3DElevation(
            style = loaded,
            pitchDeg = quantized.toDouble(),
            theme = theme,
            reliefActive = relief,
            animateOpacityTransition = true,
        )
    }

    val activeDemPacks = remember(relief, viewport, worldSnapshot.mountedPacks) {
        val vp = viewport
        if (!relief || vp == null) {
            emptyList()
        } else {
            Cartography35Assets.selectViewportDemPacks(
                mountedPacks = worldSnapshot.mountedPacks,
                minLat = vp.minLat,
                maxLat = vp.maxLat,
                minLon = vp.minLon,
                maxLon = vp.maxLon,
                zoom = vp.zoom,
            )
        }
    }
    val fallbackDemPackDir = installedPackDir?.takeIf { worldSnapshot.mountedPacks.isEmpty() }
    val activeDemPackIdsKey = remember(activeDemPacks, fallbackDemPackDir, worldSnapshot.generation) {
        Cartography35Assets.buildActiveDemPackRevisionKey(
            activeDemPacks = activeDemPacks,
            fallbackPackDir = fallbackDemPackDir,
        )
    }
    LaunchedEffect(style, relief, activeDemPackIdsKey, fallbackDemPackDir, theme) {
        val loaded = style ?: return@LaunchedEffect
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        if (!relief || isSunlightHud) {
            Cartography35Assets.applyMultiPackDemReliefToStyleWithCrossfade(
                style = loaded,
                assetsList = emptyList(),
                showRelief = false,
                theme = theme,
            )
            return@LaunchedEffect
        }
        val demAssets = if (activeDemPacks.isNotEmpty()) {
            activeDemPacks.mapNotNull { pack ->
                Cartography35Assets.loadOrBuildDemReliefV2(
                    packDir = pack.canonicalPackDir,
                    packId = pack.packId,
                    theme = theme,
                    demProvider = graph.demElevationProvider as? RegionPackDemProvider,
                    recordingBridge = graph.nativeRecording,
                    fogBridge = graph.nativeFogPrepBridge,
                )
            }
        } else if (worldSnapshot.mountedPacks.isEmpty() && installedPackDir != null) {
            listOfNotNull(
                Cartography35Assets.loadOrBuildDemReliefV2(
                    packDir = installedPackDir,
                    packId = installedPackDir.name,
                    theme = theme,
                    demProvider = graph.demElevationProvider as? RegionPackDemProvider,
                    recordingBridge = graph.nativeRecording,
                    fogBridge = graph.nativeFogPrepBridge,
                ),
            )
        } else {
            emptyList()
        }
        Cartography35Assets.applyMultiPackDemReliefToStyleWithCrossfade(
            style = loaded,
            assetsList = demAssets,
            showRelief = demAssets.isNotEmpty(),
            theme = theme,
        )
    }

    LaunchedEffect(map, effectiveBottomMapPaddingPx) {
        val active = map ?: return@LaunchedEffect
        active.setPadding(0, 0, 0, effectiveBottomMapPaddingPx)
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

    LaunchedEffect(map, style, cameraCommand, backdrop) {
        val command = cameraCommand ?: return@LaunchedEffect
        val active = map ?: return@LaunchedEffect
        if (style == null || command !== host.pendingCameraCommand.value) return@LaunchedEffect
        when (command) {
            is MapCameraCommand.FitBounds -> {
                val targetBox = command.bbox
                val paddingPx = with(density) { (theme.metrics.touchMin + theme.metrics.spacingXs).roundToPx() }
                val latSpan = (targetBox.maxLat - targetBox.minLat).coerceAtLeast(1e-4)
                val lonSpan = (targetBox.maxLon - targetBox.minLon).coerceAtLeast(1e-4)
                val bounds = LatLngBounds.from(
                    targetBox.minLat + latSpan,
                    targetBox.minLon + lonSpan,
                    targetBox.minLat,
                    targetBox.minLon,
                )
                val update = CameraUpdateFactory.newLatLngBounds(
                    bounds,
                    paddingPx,
                    paddingPx,
                    paddingPx,
                    maxOf(paddingPx, bottomMapPaddingPx + paddingPx / 2),
                )
                runCatching {
                    if (cameraSnapshot.animateCamera) active.animateCamera(update, 540) else active.moveCamera(update)
                }.onFailure {
                    val center = targetBox.center
                    active.moveCamera(
                        CameraUpdateFactory.newLatLngZoom(LatLng(center.latDeg, center.lonDeg), 11.2),
                    )
                }
            }
            is MapCameraCommand.Recenter -> {
                if (!LiveMapCameraPolicy.shouldApplyFollowCameraUpdate(backdrop)) return@LaunchedEffect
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
                val targetZoom = when (cameraCycleStage) {
                    MapCameraCycleStage.OVERVIEW_2D -> LiveMapHost.OVERVIEW_2D_ZOOM
                    MapCameraCycleStage.COURSE_3D_50 -> maxOf(active.cameraPosition.zoom, 15.2)
                    MapCameraCycleStage.CENTER_2D -> maxOf(active.cameraPosition.zoom, LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM)
                }
                val targetTilt = when {
                    cameraCycleStage == MapCameraCycleStage.COURSE_3D_50 ->
                        if (snap.animateCamera) LiveMapHost.COURSE_3D_PITCH_DEG else 0.0
                    else -> snap.cameraPitchDeg
                }.coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG)
                val nextCamera = CameraPosition.Builder(active.cameraPosition)
                    .target(LatLng(target.latDeg, target.lonDeg))
                    .zoom(targetZoom)
                    .bearing(if (cameraCycleStage == MapCameraCycleStage.OVERVIEW_2D) 0.0 else snap.cameraBearingDeg)
                    .tilt(targetTilt)
                    .build()
                val update = CameraUpdateFactory.newCameraPosition(nextCamera)
                if (snap.animateCamera) active.animateCamera(update) else active.moveCamera(update)
            }
            is MapCameraCommand.FlyTo -> {
                val targetCoord = command.coordinate
                val nextCamera = CameraPosition.Builder(active.cameraPosition)
                    .target(LatLng(targetCoord.latDeg, targetCoord.lonDeg))
                    .zoom(maxOf(active.cameraPosition.zoom, LiveMapHost.FLY_TO_ZOOM))
                    .tilt(0.0)
                    .build()
                val update = CameraUpdateFactory.newCameraPosition(nextCamera)
                if (cameraSnapshot.animateCamera) active.animateCamera(update, 480) else active.moveCamera(update)
            }
        }
        host.acknowledgeCameraCommand(command)
    }

    LaunchedEffect(map, style, backdrop, cameraSnapshot, lastLiveCoordinate) {
        if (cameraCommand != null || host.pendingCameraCommand.value != null) return@LaunchedEffect
        if (host.debugCameraOverride != null) return@LaunchedEffect
        if (!LiveMapCameraPolicy.shouldApplyFollowCameraUpdate(backdrop)) return@LaunchedEffect
        val active = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val snap = cameraSnapshot
        if (snap.mode == MapCameraTrackingMode.FREE_PAN) {
            if (snap.cameraBearingDeg == 0.0 && active.cameraPosition.bearing != 0.0) {
                val resetNorth = CameraPosition.Builder(active.cameraPosition)
                    .bearing(0.0)
                    .tilt(active.cameraPosition.tilt.coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG))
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
            .tilt(snap.cameraPitchDeg.coerceIn(0.0, Cartography35Assets.MAX_3D_CAMERA_PITCH_DEG))
        if (followTarget != null) {
            builder.target(LatLng(followTarget.latDeg, followTarget.lonDeg))
        }
        val update = CameraUpdateFactory.newCameraPosition(builder.build())
        if (snap.animateCamera) active.animateCamera(update, 260) else active.moveCamera(update)
    }

    LaunchedEffect(style, atlas.isFogOverlayVisible, atlas.fogDisplayMode, layerVisibility, theme) {
        val loaded = style ?: return@LaunchedEffect
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val fogVisible = layerVisibility.showFog &&
            atlas.isFogOverlayVisible &&
            atlas.fogDisplayMode != FogDisplayMode.CLEAN_MAP
        val fogVisProp = PropertyFactory.visibility(if (fogVisible) "visible" else "none")
        val cloudVisProp = PropertyFactory.visibility(if (fogVisible && !isSunlightHud) "visible" else "none")
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_MASK_ID)?.setProperties(fogVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_COLLAR_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MACRO_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_CROWN_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_CLOUD_MICRO_ID)?.setProperties(cloudVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_MIST_OUTER_ID)?.setProperties(fogVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_HEX_FACETS_ID)?.setProperties(fogVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_HALO_ID)?.setProperties(fogVisProp)
        loaded.getLayer(SparseFogUnionBuilder.LAYER_FOG_FRONTIER_ID)?.setProperties(fogVisProp)
        val cyclewayVisProp = PropertyFactory.visibility(if (layerVisibility.showCycleways) "visible" else "none")
        loaded.getLayer("cycleway-casing")?.setProperties(cyclewayVisProp)
        loaded.getLayer("cycleways")?.setProperties(cyclewayVisProp)
        val buildingsVisProp = PropertyFactory.visibility(if (layerVisibility.showBuildings3d) "visible" else "none")
        loaded.getLayer("building-shadow")?.setProperties(buildingsVisProp)
        loaded.getLayer("buildings-3d")?.setProperties(buildingsVisProp)
    }

    LaunchedEffect(style, elevationScrubCoordinate) {
        val loaded = style ?: return@LaunchedEffect
        loaded.getSourceAs<GeoJsonSource>(LiveMapHost.SOURCE_ELEVATION_SCRUB_CURSOR_ID)
            ?.setGeoJson(buildElevationScrubFeatureCollection(elevationScrubCoordinate))
    }

    LaunchedEffect(style, activeRide.liveSessionCoordinates, activeRide.isRideActive) {
        val loaded = style ?: return@LaunchedEffect
        val coords = if (activeRide.isRideActive) activeRide.liveSessionCoordinates else emptyList()
        loaded.getSourceAs<GeoJsonSource>(LiveMapHost.SOURCE_LIVE_SESSION_TRACK_ID)
            ?.setGeoJson(buildLiveSessionTrackFeatureCollection(coords))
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
            val privacyLayer = CircleLayer("privacy-boundary", "privacy-center")
                .withProperties(
                    PropertyFactory.circleColor(theme.mapFog.privacyZone.css()),
                    PropertyFactory.circleOpacity(theme.mapFog.privacyZone.alpha),
                    PropertyFactory.circleStrokeColor(theme.colors.accentPrimary.css()),
                    PropertyFactory.circleStrokeWidth(2.0f),
                    PropertyFactory.circleRadius(radius),
                )
            // INVARIANT: Anchor privacy-boundary strictly above place-city and below Pass-2 X-ray routes & pins.
            when {
                loaded.getLayer(LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID) != null ->
                    loaded.addLayerBelow(privacyLayer, LiveMapHost.LAYER_PLANNED_ROUTE_CASING_HUD_TOP_ID)
                loaded.getLayer(LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID) != null ->
                    loaded.addLayerBelow(privacyLayer, LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID)
                loaded.getLayer("place-city") != null ->
                    loaded.addLayerAbove(privacyLayer, "place-city")
                else -> loaded.addLayer(privacyLayer)
            }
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
                // RegionPackRouting mounts from all waypoints under its compute lock.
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

    val offlinePreview by host.routePreview.collectAsStateWithLifecycle()
    LaunchedEffect(style, backdrop, atlas.isExactRouteBuilderActive, atlas.exactWaypoints, draggingWaypointOverride,
        offlinePreview, activeRide.isRideActive) {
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
        val selected = offlinePreview?.option
        val markers = if (selected != null && !activeRide.isRideActive && !atlas.isExactRouteBuilderActive &&
            backdrop == AtlasBackdropStyle.STANDARD_QUEST
        ) {
            val features = mutableListOf<Feature>()
            fun mark(point: Point, icon: String) {
                features += Feature.fromGeometry(point).apply { addStringProperty("icon", icon) }
            }
            selected.forecastMarkers.forEach { mark(Point.fromLngLat(it.lonDeg, it.latDeg), "preview-new") }
            val line = LineString.fromPolyline(selected.route.encodedPolyline, selected.route.polylinePrecision).coordinates()
            mark(line.first(), "preview-A")
            if (selected.waypoints.first() != selected.waypoints.last()) mark(line.last(), "preview-B")
            FeatureCollection.fromFeatures(features)
        } else buildExactWaypointPinFeatures(visiblePins, draggingWaypointOverride)
        loaded.getSourceAs<GeoJsonSource>("exact-waypoint-pins")?.setGeoJson(markers)
    }

    var previewLine by remember(host) { mutableStateOf<LineString?>(null) }
    LaunchedEffect(host, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            graph.foregroundRouting.whileInUse {
                if (host.preview && previewLine == null) {
                    previewLine = withContext(Dispatchers.IO) {
                        graph.regionPackRouting.computeRoute(moscowQuestWaypoints)?.let {
                            LineString.fromPolyline(it.encodedPolyline, it.polylinePrecision)
                        }
                    }
                }
                awaitCancellation()
            }
        }
    }
    val route = remember(
        offlinePreview,
        backdrop,
        atlas.plannedRoute,
        activeRide.activeRoute,
        activeRide.isRideActive,
        activeRide.phase,
        activeRide.isAutoPaused,
        phoneGuidance,
        previewLine,
        atlas.isManualRouteBuilderActive,
        atlas.isExactRouteBuilderActive,
    ) {
        val effectiveRoute = when {
            phoneGuidance != null -> phoneGuidance.routeForRide(activeRide)
            activeRide.isRideActive -> activeRide.activeRoute
            offlinePreview != null && backdrop == AtlasBackdropStyle.STANDARD_QUEST -> offlinePreview?.route
            else -> atlas.plannedRoute
        }
        if (!LiveMapOverlayPolicy.shouldRenderPlannedRoute(
                backdrop = backdrop,
                isManualRouteBuilderActive = atlas.isManualRouteBuilderActive,
                isExactRouteBuilderActive = atlas.isExactRouteBuilderActive,
                hasPlannedRoute = effectiveRoute != null,
            )
        ) {
            null
        } else {
            effectiveRoute?.let {
                LineString.fromPolyline(it.encodedPolyline, it.polylinePrecision)
            } ?: previewLine.takeIf { phoneGuidance == null && offlinePreview == null && !activeRide.isRideActive }
        }
    }
    LaunchedEffect(map, offlinePreview, activeRide.isRideActive, backdrop, bottomMapPaddingPx) {
        val active = map ?: return@LaunchedEffect
        val preview = offlinePreview?.route ?: return@LaunchedEffect
        if (activeRide.isRideActive || backdrop != AtlasBackdropStyle.STANDARD_QUEST) return@LaunchedEffect
        val bounds = org.maplibre.android.geometry.LatLngBounds.Builder()
        val points = LineString.fromPolyline(preview.encodedPolyline, preview.polylinePrecision).coordinates()
        points.forEach { bounds.include(LatLng(it.latitude(), it.longitude())) }
        // CameraUpdateFactory replaces the map padding when fitting bounds.
        val density = context.resources.displayMetrics.density
        val top = minOf((112 * density).toInt(), view.height / 4)
        val bottom = (bottomMapPaddingPx + (36 * density).toInt()).coerceAtMost((view.height - top - (64 * density).toInt()).coerceAtLeast(0))
        val side = minOf((72 * density).toInt(), view.width / 4)
        if (view.height > top + bottom && view.width > 2 * side) {
            active.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), side, top, side, bottom))
        }
    }
    val selectedLightPreview = offlinePreview?.route != null && backdrop == AtlasBackdropStyle.STANDARD_QUEST &&
        !activeRide.isRideActive && !atlas.isExactRouteBuilderActive && !atlas.isManualRouteBuilderActive &&
        theme.mode == TvThemeMode.AtlasLight && !theme.isDarkAppearance
    val routeOpacity = if (selectedLightPreview) theme.mapFog.plannedRoute.alpha else Cartography35Assets.resolveRouteXrayOpacity(theme)
    LaunchedEffect(style, route, routeOpacity) {
        val loaded = style ?: return@LaunchedEffect
        val source = loaded.getSourceAs<GeoJsonSource>("route") ?: return@LaunchedEffect
        loaded.getLayer(LiveMapHost.LAYER_PLANNED_ROUTE_XRAY_ID)?.setProperties(PropertyFactory.lineOpacity(routeOpacity))
        if (route != null) {
            source.setGeoJson(route)
        } else {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        }
    }

    val nativeFogSession = remember(host) {
        graph.nativeFogUnionBridge?.let { bridge ->
            NativeSharpHexFogSession(
                bridge = bridge,
                batchCellResolver = graph::resolveFogCellsBatch,
            )
        }
    }
    DisposableEffect(nativeFogSession) {
        onDispose {
            nativeFogSession?.close()
        }
    }

    var nativeFogGeoJson by remember(host) { mutableStateOf<FogGeoJsonPayload?>(null) }
    var fogUnionGeometry by remember(host) { mutableStateOf(FogUnionGeometry.EMPTY) }
    val liveSessionHexCount = if (activeRide.isRideActive) activeRide.liveSessionHexIds.size else 0
    var lastLiveFogRebuildMs by remember(host) { mutableStateOf(0L) }
    val fogViewportBounds = remember(viewport, packBBox) {
        val vp = viewport
        when {
            vp != null -> FogViewportBounds(
                minLat = vp.minLat,
                maxLat = vp.maxLat,
                minLon = vp.minLon,
                maxLon = vp.maxLon,
                zoom = vp.zoom,
            )
            packBBox != null -> FogViewportBounds(
                minLat = packBBox.minLat,
                maxLat = packBBox.maxLat,
                minLon = packBBox.minLon,
                maxLon = packBBox.maxLon,
                zoom = LiveMapCameraPolicy.DEFAULT_RECENTER_ZOOM,
            )
            else -> FogViewportBounds.DEFAULT_WORLD
        }
    }
    LaunchedEffect(host, nativeFogSession, atlas.territory, liveSessionHexCount, previewLine, backdrop, fogViewportBounds, theme) {
        if (activeRide.isRideActive && liveSessionHexCount > 1) {
            val elapsed = System.currentTimeMillis() - lastLiveFogRebuildMs
            val waitMs = LiveMapHost.LIVE_FOG_THROTTLE_MS - elapsed
            if (waitMs > 0L) {
                delay(waitMs)
            }
        }
        val isSunlightHud = theme.mode == TvThemeMode.SunlightHud
        val insetMacroM = if (isSunlightHud) 0.0 else theme.mapFog.cloudAmphitheaterInsetMacroM.toDouble()
        val insetUpperM = if (isSunlightHud) 0.0 else theme.mapFog.cloudAmphitheaterInsetUpperM.toDouble()
        withContext(Dispatchers.Default) {
            val ids = if (LiveMapOverlayPolicy.shouldRenderExploredCells(backdrop)) {
                atlas.territory.unlockedHexes.mapTo(LinkedHashSet()) { it.id }.apply {
                    if (activeRide.isRideActive) {
                        for (rawHex in activeRide.liveSessionHexIds) {
                            add(HexId(rawHex))
                        }
                    }
                }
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
            if (nativeFogSession != null) {
                nativeFogGeoJson = nativeFogSession.buildForViewport(
                    hexIds = ids,
                    maskedPrivacyZones = emptyList(),
                    viewport = fogViewportBounds,
                    insetMacroM = insetMacroM,
                    insetUpperM = insetUpperM,
                )
            } else {
                val revision = SparseFogUnionBuilder.computeHexIdsRevision(ids)
                fogUnionGeometry = host.fogUnionCache.getOrCompute(
                    cellsRevision = revision,
                    privacyZonesSignature = 0L,
                ) {
                    SparseFogUnionBuilder.buildHexUnion(
                        hexIds = ids,
                        hexCenterResolver = { id -> graph.cachedHexCenter(id) },
                        neighborResolver = { id -> runCatching { graph.h3.gridDiskK1(id) }.getOrDefault(emptyList()) },
                        cellsRevision = revision,
                        privacyZonesSignature = 0L,
                    )
                }
            }
        }
        if (activeRide.isRideActive && liveSessionHexCount > 0) {
            lastLiveFogRebuildMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(style, nativeFogGeoJson, fogUnionGeometry) {
        val loaded = style ?: return@LaunchedEffect
        val zeroGcPayload = nativeFogGeoJson
        if (zeroGcPayload != null) {
            // INVARIANT: Zero-GC path feeds C++20 amphitheater GeoJSON strings straight into GeoJsonSource (0 Point/Gson allocations).
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(zeroGcPayload.maskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)?.setGeoJson(zeroGcPayload.collarMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(zeroGcPayload.macroMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(zeroGcPayload.upperMaskGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID)?.setGeoJson(zeroGcPayload.facetsGeoJson)
            loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_FRONTIER_ID)?.setGeoJson(zeroGcPayload.frontierGeoJson)
            return@LaunchedEffect
        }
        val (maskFc, facetsFc, frontierFc) = withContext(Dispatchers.Default) {
            Triple(
                SparseFogUnionBuilder.buildMaskFeatureCollection(fogUnionGeometry),
                SparseFogUnionBuilder.buildHexFacetsFeatureCollection(fogUnionGeometry),
                SparseFogUnionBuilder.buildFrontierFeatureCollection(fogUnionGeometry),
            )
        }
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MASK_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_COLLAR_ID)
            ?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_MACRO_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_UPPER_ID)?.setGeoJson(maskFc)
        loaded.getSourceAs<GeoJsonSource>(SparseFogUnionBuilder.SOURCE_FOG_HEX_FACETS_ID)?.setGeoJson(facetsFc)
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
            val locationOptions = LocationComponentOptions.builder(context)
                .layerAbove("exact-waypoint-pins")
                .build()
            if (!locationComponent.isLocationComponentActivated) {
                val options = LocationComponentActivationOptions.builder(context, style)
                    .locationComponentOptions(locationOptions)
                    .useDefaultLocationEngine(true)
                    .build()
                locationComponent.activateLocationComponent(options)
            } else {
                locationComponent.applyStyle(locationOptions)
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
