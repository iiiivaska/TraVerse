package com.traverse.domain.navigation

import com.traverse.domain.quest.BikeValhallaProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RideLiveTelemetryFormatterTest {

    @Test
    fun formatsPrivacySafeGuidedAndFreeRideSnapshotsWithoutCoordinatesOrH3() {
        val maneuver = RouteManeuver(
            id = 4,
            type = RouteManeuverType.TURN_RIGHT,
            alongRouteMeters = 1_240.0,
            lat = 55.755812,
            lon = 37.617349,
            turnAngleDeg = 88.0,
        )
        val nowMs = 1_765_094_400_000L
        val elapsedMs = (42L * 60L + 18L) * 1_000L

        val guided = RideLiveTelemetryFormatter.format(
            phase = LiveRidePhaseBadge.RECORDING,
            elapsedActiveMs = elapsedMs,
            nowEpochMs = nowMs,
            distanceMeters = 18_420.0,
            speedMps = 7.361, // ~26.5 km/h
            newHexCount = 24,
            nextManeuver = maneuver,
            distanceToNextManeuverMeters = 142.0,
            bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
        )

        assertEquals(LiveRidePhaseBadge.RECORDING, guided.phase)
        assertEquals(nowMs - elapsedMs, guided.chronometerBaseEpochMs)
        assertEquals("42:18", guided.elapsedStaticText)
        assertEquals("18.4 КМ", guided.distanceKmText)
        assertEquals("26.5 КМ/Ч", guided.speedKmhText)
        assertEquals(24, guided.newHexCount)
        assertEquals(LiveManeuverSymbol.TURN_RIGHT, guided.maneuverSymbol)
        assertEquals("140 М", guided.maneuverDistanceText)
        assertEquals("НАПРАВО", guided.maneuverInstructionRu)
        assertEquals("ЛЁГКИЙ ГРЕВЕЛ", guided.bikeProfileTagRu)
        assertEquals("140 М · НАПРАВО", RideLiveTelemetryFormatter.formatNotificationTitle(guided))
        assertEquals("18.4 КМ · 26.5 КМ/Ч · +24 H3", RideLiveTelemetryFormatter.formatNotificationMetricsLine(guided))

        // Privacy audit: ZERO coordinates, H3 indices, or street names in any lock-screen string
        val allLockScreenText = listOf(
            guided.elapsedStaticText,
            guided.distanceKmText,
            guided.speedKmhText,
            guided.maneuverDistanceText,
            guided.maneuverInstructionRu,
            guided.bikeProfileTagRu,
            RideLiveTelemetryFormatter.formatNotificationTitle(guided),
            RideLiveTelemetryFormatter.formatNotificationMetricsLine(guided),
        ).joinToString(" | ")
        for (forbidden in listOf("55.75", "37.61", "8a", "ул.", "улица", "проспект")) {
            assertFalse(allLockScreenText.contains(forbidden, ignoreCase = true), "Leaked '$forbidden' in: $allLockScreenText")
        }

        // Free ride (no maneuver) + > 1 hour elapsed
        val freeRide = RideLiveTelemetryFormatter.format(
            phase = LiveRidePhaseBadge.RECORDING,
            elapsedActiveMs = 3_909_000L, // 1:05:09
            nowEpochMs = nowMs,
            distanceMeters = 0.0,
            speedMps = Double.NaN,
            newHexCount = -5,
            nextManeuver = null,
            bikeProfile = BikeValhallaProfile.CITY,
        )
        assertEquals("1:05:09", freeRide.elapsedStaticText)
        assertEquals("0.0 КМ", freeRide.distanceKmText)
        assertEquals("0.0 КМ/Ч", freeRide.speedKmhText)
        assertEquals(0, freeRide.newHexCount)
        assertEquals(LiveManeuverSymbol.FREE_RIDE, freeRide.maneuverSymbol)
        assertEquals("", freeRide.maneuverDistanceText)
        assertEquals("ЗАПИСЬ В ТУМАН", freeRide.maneuverInstructionRu)
        assertEquals("TraVerse · Запись заезда", RideLiveTelemetryFormatter.formatNotificationTitle(freeRide))

        // Paused state
        val paused = RideLiveTelemetryFormatter.format(
            phase = LiveRidePhaseBadge.PAUSED,
            elapsedActiveMs = elapsedMs,
            nowEpochMs = nowMs,
            distanceMeters = 18_420.0,
            speedMps = 0.0,
            newHexCount = 24,
            nextManeuver = maneuver,
            distanceToNextManeuverMeters = 1_420.0,
        )
        assertEquals("ПАУЗА", paused.maneuverInstructionRu)
        assertEquals("1.4 КМ", paused.maneuverDistanceText)
        assertEquals("Пауза · 42:18", RideLiveTelemetryFormatter.formatNotificationTitle(paused))
    }

    @Test
    fun mapsAllManeuverTypesIncludingSharpTurns() {
        fun maneuver(type: RouteManeuverType, angle: Double) = RouteManeuver(
            id = 1,
            type = type,
            alongRouteMeters = 100.0,
            lat = 55.75,
            lon = 37.61,
            turnAngleDeg = angle,
        )

        assertEquals(LiveManeuverSymbol.FREE_RIDE, RideLiveTelemetryFormatter.mapManeuverSymbol(null))
        assertEquals(LiveManeuverSymbol.SLIGHT_LEFT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.KEEP_LEFT, -40.0)))
        assertEquals(LiveManeuverSymbol.SLIGHT_RIGHT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.KEEP_RIGHT, 40.0)))
        assertEquals(LiveManeuverSymbol.TURN_LEFT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.TURN_LEFT, -90.0)))
        assertEquals(LiveManeuverSymbol.SHARP_LEFT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.TURN_LEFT, -125.0)))
        assertEquals(LiveManeuverSymbol.TURN_RIGHT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.TURN_RIGHT, 90.0)))
        assertEquals(LiveManeuverSymbol.SHARP_RIGHT, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.TURN_RIGHT, 130.0)))
        assertEquals(LiveManeuverSymbol.U_TURN, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.U_TURN, 175.0)))
        assertEquals(LiveManeuverSymbol.ARRIVE, RideLiveTelemetryFormatter.mapManeuverSymbol(maneuver(RouteManeuverType.ARRIVE_GOAL, 0.0)))
    }

    @Test
    fun updatePolicyPushesImmediatelyOnStateEventsAndThrottlesCruiseTicks() {
        val base = RideLiveTelemetryFormatter.format(
            phase = LiveRidePhaseBadge.RECORDING,
            elapsedActiveMs = 10_000L,
            nowEpochMs = 1_000_000L,
            distanceMeters = 1_000.0,
            speedMps = 6.0,
            newHexCount = 5,
            nextManeuver = null,
        )

        // Initial push always fires
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = null,
                next = base,
                previousDistanceMeters = 0.0,
                nextDistanceMeters = 1_000.0,
                elapsedSinceLastPushMs = 0L,
            ),
        )

        // Immediate push on phase change even at 0 ms
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base.copy(phase = LiveRidePhaseBadge.PAUSED),
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_000.0,
                elapsedSinceLastPushMs = 0L,
            ),
        )

        // Immediate push on new hex unlocked
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base.copy(newHexCount = 6),
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_010.0,
                elapsedSinceLastPushMs = 500L,
            ),
        )

        // Immediate push on maneuver symbol change
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base.copy(maneuverSymbol = LiveManeuverSymbol.TURN_LEFT),
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_005.0,
                elapsedSinceLastPushMs = 300L,
            ),
        )

        // Throttled during steady cruise (< 5 s, < 50 m)
        assertFalse(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base,
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_045.0,
                elapsedSinceLastPushMs = 4_999L,
            ),
        )

        // Fires at 5 s cruise boundary
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base,
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_010.0,
                elapsedSinceLastPushMs = 5_000L,
            ),
        )

        // Distance throttle: >= 50 m suppressed below 2 s, fires at >= 2 s
        assertFalse(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base,
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_060.0,
                elapsedSinceLastPushMs = 1_999L,
            ),
        )
        assertTrue(
            LiveTelemetryUpdatePolicy.shouldPushUpdate(
                previous = base,
                next = base,
                previousDistanceMeters = 1_000.0,
                nextDistanceMeters = 1_050.0,
                elapsedSinceLastPushMs = 2_000L,
            ),
        )
    }
}
