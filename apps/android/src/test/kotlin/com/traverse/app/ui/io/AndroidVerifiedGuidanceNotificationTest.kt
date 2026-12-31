package com.traverse.app.ui.io

import com.traverse.app.di.AndroidGuidanceSummaryKey
import com.traverse.app.di.AndroidRideGuidanceSummary
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.GuidanceRouteVersion
import com.traverse.domain.navigation.GuidanceSummary
import com.traverse.domain.navigation.LiveManeuverSymbol
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.UpcomingManeuver
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidVerifiedGuidanceNotificationTest {
    private val rideId = UuidV7.generate(1_765_000_000_000L, Random(30))
    private val recording = ActiveRideHudUiState(
        phase = RideRecordingPhase.RECORDING,
        activeRideId = rideId,
        distanceMeters = 1_500.0,
        currentSpeedMps = 3.0,
        newHexCount = 3,
        lockScreenSafeManeuverText = "UNVERIFIED",
    )

    @Test
    fun guidanceUsesOnlyRoundedDistanceAndDirectionWithExistingActions() {
        val model = AndroidRideNotificationUpdateController().updates(recording, summary(), 1_000).single()
        assertEquals("Через 120 м · Направо", model.title)
        assertFalse(listOf(model.title, model.collapsedText, model.expandedText).any { "PRIVATE" in it || "UNVERIFIED" in it })
        assertEquals(TraVerseRideRecordingService.ACTION_PAUSE, model.primaryActionIntentAction)
        assertEquals("Открыть HUD", model.openHudActionLabel)
        assertTrue(model.ongoing)
        assertTrue(model.onlyAlertOnce)
        assertTrue(model.usesChronometer)
    }

    @Test
    fun nullClearsImmediatelyAndKeepsOrdinaryRecording() {
        val controller = AndroidRideNotificationUpdateController()
        val guidance = summary()
        val initial = controller.updates(recording, guidance, 1_000).single()
        val cleared = controller.updates(recording, null, 1_001).single()
        assertEquals("Запись заезда", cleared.title)
        assertEquals(initial.collapsedText, cleared.collapsedText)
        assertEquals(initial.primaryActionIntentAction, cleared.primaryActionIntentAction)
        assertEquals(LiveManeuverSymbol.FREE_RIDE, cleared.snapshot.maneuverSymbol)
        assertTrue(cleared.ongoing)
        assertTrue(controller.updates(recording, null, 1_002).isEmpty())
    }

    @Test
    fun aNewGenerationFirstRemovesThePreviousRouteSummary() {
        val controller = AndroidRideNotificationUpdateController()
        controller.updates(recording, summary(), 1_000)
        val replacement = summary(direction = RouteManeuverType.TURN_LEFT)
        assertEquals(
            listOf("Запись заезда", "Через 120 м · Налево"),
            controller.updates(recording, replacement, 1_001).map { it.title },
        )
    }

    @Test
    fun pauseImmediatelyClearsAndResumeRejectsThePausedGeneration() {
        val controller = AndroidRideNotificationUpdateController()
        val old = summary()
        controller.updates(recording, old, 1_000)
        val action = controller.updates(recording, old, 1_001, suspendGuidance = true).single()
        assertEquals("Запись заезда", action.title)
        val paused = controller.updates(recording.copy(phase = RideRecordingPhase.PAUSED), old, 1_002).single()
        assertTrue(paused.title.startsWith("Пауза"))
        assertEquals(TraVerseRideRecordingService.ACTION_RESUME, paused.primaryActionIntentAction)
        assertFalse(paused.usesChronometer)
        val resumed = controller.updates(recording, old, 1_003).single()
        assertEquals("Запись заезда", resumed.title)
        assertTrue(resumed.usesChronometer)
        assertEquals("Через 120 м · Направо", controller.updates(recording, summary(), 1_004).single().title)
    }

    @Test
    fun delayedCallbackAfterStopDoesNotPublishForAnotherRide() {
        val controller = AndroidRideNotificationUpdateController()
        val old = summary()
        controller.updates(recording, old, 1_000)
        assertTrue(controller.updates(recording.copy(phase = RideRecordingPhase.SUMMARY), old, 1_001).isEmpty())
        val nextRide = recording.copy(activeRideId = UuidV7.generate(1_765_000_000_000L, Random(31)))
        val base = controller.updates(nextRide, old, 1_002, force = true).single()
        assertEquals("Запись заезда", base.title)
        assertTrue(base.ongoing)
    }

    private fun summary(direction: RouteManeuverType = RouteManeuverType.TURN_RIGHT): AndroidRideGuidanceSummary =
        AndroidRideGuidanceSummary(
            AndroidGuidanceSummaryKey(rideId, GuidanceRouteVersion(), actorGeneration = 3, policyEpoch = 5),
            GuidanceSummary.guiding(UpcomingManeuver(
                id = 1,
                type = direction,
                alongRouteMeters = 300.0,
                distanceMeters = 123.0,
                streetName = "PRIVATE STREET",
                verbalInstruction = "PRIVATE LOCATION",
            )),
        )

    private fun AndroidRideNotificationUpdateController.updates(
        state: ActiveRideHudUiState,
        guidance: AndroidRideGuidanceSummary?,
        now: Long,
        force: Boolean = false,
        suspendGuidance: Boolean = false,
    ) = evaluateVerifiedUpdates(state, guidance, BikeValhallaProfile.CITY, now, now, force, suspendGuidance)
}
