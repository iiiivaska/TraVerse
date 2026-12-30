package com.traverse.app.ui

import android.content.Intent
import android.graphics.RectF
import android.view.ViewGroup
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.traverse.app.MainActivity
import com.traverse.app.ui.flows.RideDetailTrackGeoJsonBuilder
import org.maplibre.android.maps.MapView
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAttributionTest {
    @Test
    fun completedRideWithTrackHasOneInteractiveAttribution() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .putExtra("start_screen", "PostRideAntiCheatQuarantine")
            .putExtra("seed_ride_history_fixture", true)
            .putExtra("debug_post_ride_clean", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        try {
            assertTrue(device.wait(Until.hasObject(By.textStartsWith("Дом скрыт")), 15_000))
            val credits = device.findObjects(By.text("© OpenStreetMap"))
            assertEquals(1, credits.size)
            assertAttributionHitArea(device, activity.resources.displayMetrics.density)

            val target = device.findObject(By.desc("Атрибуция карты OpenStreetMap и MapLibre")).visibleBounds
            val trackCoverage = CompletableFuture<Pair<Boolean, Boolean>>()
            instrumentation.runOnMainSync {
                val root = activity.window.decorView as ViewGroup
                val view = root.descendants.filterIsInstance<MapView>().first { it.isShown }
                val offset = IntArray(2)
                view.getLocationOnScreen(offset)
                val badge = RectF(target).apply { offset(-offset[0].toFloat(), -offset[1].toFloat()) }
                val viewport = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                view.getMapAsync { map ->
                    val layer = RideDetailTrackGeoJsonBuilder.LINE_LAYER_ID
                    val visible = map.queryRenderedFeatures(viewport, layer).isNotEmpty()
                    val covered = map.queryRenderedFeatures(badge, layer).isNotEmpty()
                    trackCoverage.complete(visible to covered)
                }
            }
            val (visible, covered) = trackCoverage.get(5, TimeUnit.SECONDS)
            assertTrue("The recorded track must be rendered", visible)
            assertTrue("Attribution must not cover the recorded track", !covered)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun mapAndPrivacyEditorEachShowOneOsmAttribution() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val screens = mapOf(
            "MapHomeDefault" to By.desc("Офлайн-поиск мест и улиц"),
            "SettingsPrivacyZoneEdit" to By.text("Сохранить"),
        )
        for ((screen, button) in screens) {
            val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
                .putExtra("start_screen", screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instrumentation.startActivitySync(intent)
            try {
                assertTrue(device.wait(Until.hasObject(button), 15_000))
                val credits = device.findObjects(By.text("© OpenStreetMap"))
                assertEquals(screen, 1, credits.size)
                assertTrue(!credits.single().visibleBounds.isEmpty)
                if (screen == "MapHomeDefault") assertAttributionHitArea(device, activity.resources.displayMetrics.density)
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
            }
        }
    }

    private fun assertAttributionHitArea(device: UiDevice, density: Float) {
        val button = device.findObject(By.desc("Атрибуция карты OpenStreetMap и MapLibre"))
        val bounds = button.visibleBounds
        val minimum = (48 * density).toInt()
        assertTrue("Attribution hit area: $bounds", bounds.width() >= minimum && bounds.height() >= minimum)
        val x = bounds.centerX()
        for (y in listOf(bounds.centerY(), bounds.top, bounds.bottom - 1)) {
            device.click(x, y)
            assertTrue(device.wait(Until.hasObject(By.textContains("ODbL 1.0")), 5_000))
            assertTrue(device.hasObject(By.text("MapLibre (BSD)")))
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.textContains("ODbL 1.0")), 5_000))
        }
    }
}
