package com.traverse.app.ui

import com.traverse.app.di.AndroidGuidanceHud
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.app.ui.model.forRide
import com.traverse.app.ui.model.resolveRideHud
import com.traverse.app.ui.model.showAvailability
import com.traverse.app.ui.model.routeForRide
import com.traverse.domain.model.Route
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.GuidanceRouteVersion
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.PhoneGuidanceHud
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AndroidPhoneGuidanceHudProjectionTest {
    @Test
    fun existingHudShowsVerifiedDirectionAndMetresThenClearsThemWhenGraphIsLost() {
        val rideId = UuidV7.generate(1_765_000_000_000L, Random(3))
        val legacy = UpcomingManeuver(2, RouteManeuverType.TURN_LEFT, alongRouteMeters = 250.0, distanceMeters = 45.0)
        val current = UpcomingManeuver(1, RouteManeuverType.TURN_RIGHT, alongRouteMeters = 300.0, distanceMeters = 120.0)
        val recording = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING, activeRideId = rideId, confirmedFixCount = 1, nextManeuver = legacy,
        )
        val line = Route(rideId, "Synthetic", "??", distanceMeters = 500.0, createdAtMs = 0)
        val managed = AndroidGuidanceHud(
            rideId, PhoneGuidanceHud(GuidanceStatus.GUIDING, GuidanceRouteVersion(), line, current),
        )
        assertSame(line, managed.routeForRide(recording))
        assertNull(managed.routeForRide(recording.copy(phase = RideRecordingPhase.PAUSED)))
        val live = managed.showAvailability(TraVerseUiProjector.projectRideHud(managed.resolveRideHud(recording, legacyFixUsable = true)))
        assertTrue(live.hudManeuverCleanDistanceText.contains("120"))
        assertTrue(live.hudManeuverCleanInstructionText.contains("направо", ignoreCase = true))

        val stale = managed.copy(guidance = PhoneGuidanceHud(GuidanceStatus.GRAPH_UNAVAILABLE, null, null, null))
        val display = stale.showAvailability(TraVerseUiProjector.projectRideHud(stale.resolveRideHud(recording, legacyFixUsable = true)))
        assertEquals("Ведение недоступно", display.statusChipLabel)
        assertEquals("Ведение недоступно", display.hudManeuverCleanDistanceText)
        assertNull(stale.routeForRide(recording.copy(activeRoute = line)))
        assertFalse(display.hasPlannedRoute)
        assertEquals("Запись идёт", display.recordingGuidanceNote)
    }
    @Test
    fun freeRideDoesNotUsePrecedingRideSummaryOrManeuver() {
        val oldId = UuidV7.generate(1_765_000_000_000L, Random(5))
        val newId = UuidV7.generate(1_765_000_000_000L, Random(6))
        val oldLine = Route(oldId, "Previous route", "??", distanceMeters = 1_000.0, createdAtMs = 0)
        val oldTurn = UpcomingManeuver(
            1, RouteManeuverType.TURN_LEFT, alongRouteMeters = 710.0, distanceMeters = 710.0,
        )
        val oldPhone = AndroidGuidanceHud(
            oldId, PhoneGuidanceHud(GuidanceStatus.GUIDING, GuidanceRouteVersion(), oldLine, oldTurn),
        )
        val recording = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING, activeRideId = newId, confirmedFixCount = 1,
            distanceMeters = 250.0, nextManeuver = oldTurn, lockScreenSafeManeuverText = oldTurn.lockScreenSafeLabel(),
        )
        val selected = oldPhone.resolveRideHud(recording, legacyFixUsable = true)
        val hud = TraVerseUiProjector.projectRideHud(selected)
        assertNull(oldPhone.forRide(recording))
        assertNull(selected.lockScreenSafeManeuverText)
        assertFalse(hud.hasPlannedRoute)
        assertEquals("Запись идёт", hud.hudManeuverCleanDistanceText)
        assertEquals("0.25", hud.distanceKmText)
    }

    @Test
    fun aPlannedRideShowsNoOldCommandBeforeTheFirstConfirmedFix() {
        val id = UuidV7.generate(1_765_000_000_000L, Random(7))
        val line = Route(id, "Planned route", "??", distanceMeters = 1_000.0, createdAtMs = 0)
        val turn = UpcomingManeuver(
            1, RouteManeuverType.TURN_LEFT, alongRouteMeters = 710.0, distanceMeters = 710.0,
        )
        val state = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING, activeRideId = id, activeRoute = line, nextManeuver = turn,
        )
        val noPhone: AndroidGuidanceHud? = null
        assertNull(noPhone.resolveRideHud(state, legacyFixUsable = true).nextManeuver)
        val recorded = state.copy(confirmedFixCount = 1)
        assertNull(noPhone.resolveRideHud(recorded, legacyFixUsable = false).nextManeuver)
        assertEquals(turn, noPhone.resolveRideHud(recorded, legacyFixUsable = true).nextManeuver)
    }

}
