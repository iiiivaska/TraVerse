package com.traverse.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IosAtlasCameraTest {
    @Test
    fun oneViewportCrossesTheBoundaryAndReturns() {
        val city = IosAtlasPack("ru-mow-moscow", "Москва", 55.55, 55.95, 37.25, 37.95, 0, true, 80_000, 8, null)
        val area = IosAtlasPack("ru-mos-region", "Московская область", 54.25, 56.95, 35.15, 40.25, 0, true, 400_000, 120, null)
        val packs = listOf(area, city)
        val camera = IosAtlasCamera()
        fun sample(lat: Double, lon: Double, expected: IosAtlasPack, fraction: Double) {
            val view = camera.resolve(lat, lon, 12.0, packs, 120)
            assertEquals(expected.packId, view.packId)
            assertEquals(expected.displayName, view.displayName)
            assertEquals(expected.unlocked, view.unlocked)
            assertEquals(expected.total, view.total)
            assertEquals(fraction, view.fraction)
            assertNull(view.offerBytes)
        }
        sample(55.7558, 37.6173, city, 0.0001)
        sample(55.0950, 38.7650, area, 0.0003)
        sample(55.7558, 37.6173, city, 0.0001)
    }
}
