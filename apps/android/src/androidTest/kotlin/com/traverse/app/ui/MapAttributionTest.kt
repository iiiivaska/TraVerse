package com.traverse.app.ui

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.traverse.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAttributionTest {
    @Test
    fun mapAndPrivacyEditorEachShowOneOsmAttribution() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val screens = mapOf(
            "MapHomeDefault" to "ПРИВАТНОСТЬ",
            "SettingsPrivacyZoneEdit" to "СОХРАНИТЬ PRIVACY ZONE",
        )
        for ((screen, button) in screens) {
            val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
                .putExtra("start_screen", screen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instrumentation.startActivitySync(intent)
            try {
                assertTrue(device.wait(Until.hasObject(By.text(button)), 5_000))
                val credits = device.findObjects(By.text("© OpenStreetMap contributors"))
                assertEquals(screen, 1, credits.size)
                assertTrue(!credits.single().visibleBounds.isEmpty)
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
            }
        }
    }
}
