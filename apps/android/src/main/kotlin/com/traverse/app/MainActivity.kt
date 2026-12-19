package com.traverse.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.traverse.app.ui.components.DebugCameraOverride
import com.traverse.app.ui.components.LocalMapHost
import com.traverse.app.ui.components.LiveMapHost
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.traverse.app.ui.TraVerseAppRoot
import com.traverse.app.ui.navigation.TraVerseDestination
import com.traverse.designsystem.generated.TvThemeMode

class MainActivity : ComponentActivity() {
    private var requestedDebugDestination by mutableStateOf<TraVerseDestination?>(null)
    private var requestedThemeOverride by mutableStateOf<TvThemeMode?>(null)
    private var requestedPreviewFixtures by mutableStateOf(false)
    private var requestedDebugCamera by mutableStateOf<DebugCameraOverride?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyDebugRouteIntent(intent)
        val appGraph = (application as TraVerseApplication).appGraph

        setContent {
            val mapHost = remember(appGraph, requestedPreviewFixtures, requestedDebugCamera) {
                LiveMapHost(appGraph, requestedPreviewFixtures, requestedDebugCamera)
            }
            val resolvedDestination = remember(requestedDebugDestination, appGraph) {
                TraVerseDestination.resolveInitialForColdLaunch(
                    isOnboardingCompleted = appGraph.localPreferences.isOnboardingCompleted,
                    debugOverrideDestination = requestedDebugDestination,
                )
            }
            CompositionLocalProvider(LocalMapHost provides mapHost) {
                TraVerseAppRoot(
                    appGraph = appGraph,
                    initialDestination = resolvedDestination,
                    initialThemeOverride = requestedThemeOverride,
                    usePreviewFixtures = requestedPreviewFixtures,
                    onActiveThemeChanged = { mode ->
                        val useLightBars = mode != TvThemeMode.AtlasDark
                        WindowCompat.getInsetsController(window, window.decorView).apply {
                            isAppearanceLightStatusBars = useLightBars
                            isAppearanceLightNavigationBars = useLightBars
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyDebugRouteIntent(intent)
    }

    private fun applyDebugRouteIntent(intent: Intent?) {
        // INVARIANT: debug route extra is strictly gated behind FLAG_DEBUGGABLE for deterministic QA/screenshot capture.
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable || intent == null) return

        TraVerseDestination.fromRouteName(intent.getStringExtra(EXTRA_START_SCREEN))?.let {
            requestedDebugDestination = it
        }
        val rawTheme = intent.getStringExtra(EXTRA_THEME_MODE)
        requestedThemeOverride = TvThemeMode.entries.firstOrNull {
            it.name.equals(rawTheme, ignoreCase = true) || it.id.equals(rawTheme, ignoreCase = true)
        }
        requestedPreviewFixtures = intent.getBooleanExtra(EXTRA_PREVIEW_FIXTURES, false)
        val camLat = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LAT, Double.NaN)
        val camLon = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_LON, Double.NaN)
        val camZoom = intent.getDoubleExtra(EXTRA_DEBUG_CAMERA_ZOOM, Double.NaN)
        requestedDebugCamera = if (camLat.isFinite() && camLon.isFinite() && camZoom.isFinite()) {
            DebugCameraOverride(latDeg = camLat, lonDeg = camLon, zoom = camZoom)
        } else {
            null
        }
    }

    companion object {
        const val EXTRA_START_SCREEN: String = "start_screen"
        const val EXTRA_THEME_MODE: String = "theme_mode"
        const val EXTRA_PREVIEW_FIXTURES: String = "preview_fixtures"
        const val EXTRA_DEBUG_CAMERA_LAT: String = "debug_camera_lat"
        const val EXTRA_DEBUG_CAMERA_LON: String = "debug_camera_lon"
        const val EXTRA_DEBUG_CAMERA_ZOOM: String = "debug_camera_zoom"
    }
}
