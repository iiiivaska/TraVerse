package com.traverse.app.ui.flows

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoadPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AtlasOfflineRouteDraftTest {
    private val draft = AtlasRouteDraft("0 0", "0 0,01", false, "1,3", 1, BikeValhallaProfile.ROAD)

    @Test
    fun keepsExactPinsAndConvertsOnlyTheUnits() {
        val request = assertNotNull(draft.request(RoadPreference.MIXED_TRAILS))
        assertEquals(GeoCoordinate(0.0, 0.01), request.destination)
        assertEquals(1300.0, request.targetMeters)
        assertEquals(100.0, request.elevation.maximumGainMeters)
        assertEquals(BikeValhallaProfile.ROAD, request.bikeProfile)
        assertNull(assertNotNull(draft.copy(loop = true).request(RoadPreference.MIXED_TRAILS)).destination)
        assertFalse(draft.toString().contains("0,01"))
    }

    @Test
    fun neverFallsBackToAnImplicitLocation() {
        for (start in listOf("", "0", "0 0.01", "91 2", "0 NaN")) {
            assertNull(draft.copy(start = start).request(RoadPreference.MIXED_TRAILS))
        }
        assertNull(draft.copy(km = "NaN").request(RoadPreference.ROADS_FAST))
    }
}
