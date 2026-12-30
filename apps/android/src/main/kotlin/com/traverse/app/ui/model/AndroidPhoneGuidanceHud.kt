package com.traverse.app.ui.model

import com.traverse.app.di.AndroidGuidanceHud
import com.traverse.domain.model.Route
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase

internal fun AndroidGuidanceHud?.forRide(state: ActiveRideHudUiState): AndroidGuidanceHud? =
    this?.takeIf { it.rideId == state.activeRideId }

internal fun ActiveRideHudUiState.withoutManeuver(): ActiveRideHudUiState = copy(
    activeRoute = null,
    isOffRoute = false,
    isRerouting = false,
    nextManeuver = null,
    nextManeuverStreetName = null,
    nextManeuverRoundaboutExit = 0,
    thenManeuver = null,
    lockScreenSafeManeuverText = null,
    remainingRouteMeters = null,
)

internal fun AndroidGuidanceHud?.resolveRideHud(
    state: ActiveRideHudUiState,
    legacyFixUsable: Boolean,
): ActiveRideHudUiState {
    val managed = forRide(state)
    if (managed != null) return managed.applyToRide(state)
    return state.takeIf {
        it.phase == RideRecordingPhase.RECORDING && !it.isAutoPaused &&
            it.activeRoute != null && it.confirmedFixCount > 0 && legacyFixUsable
    } ?: state.withoutManeuver()
}

internal fun AndroidGuidanceHud.applyToRide(state: ActiveRideHudUiState): ActiveRideHudUiState {
    val guided = forRide(state)?.guidance
    val next = guided?.nextManeuver.takeIf {
        state.phase == RideRecordingPhase.RECORDING && !state.isAutoPaused &&
            guided?.status == GuidanceStatus.GUIDING
    }
    return state.withoutManeuver().copy(
        activeRoute = routeForRide(state),
        nextManeuver = next,
        nextManeuverStreetName = next?.streetName,
        nextManeuverRoundaboutExit = next?.roundaboutExitCount ?: 0,
        isOffRoute = guided?.status == GuidanceStatus.OFF_ROUTE,
        isRerouting = guided?.status == GuidanceStatus.REROUTING,
    )
}

internal fun AndroidGuidanceHud.showAvailability(hud: RideHudDisplayProjection): RideHudDisplayProjection {
    if (hud.phase != RideRecordingPhase.RECORDING || hud.isAutoPaused) return hud
    val label = when (guidance?.status) {
        GuidanceStatus.GUIDING, GuidanceStatus.REROUTING -> return hud
        GuidanceStatus.WAITING_FOR_FIX -> "Ожидаем GPS для ведения"
        GuidanceStatus.STALE_FIX -> "Нет точной позиции"
        GuidanceStatus.OFF_ROUTE -> "Вы вне маршрута"
        GuidanceStatus.REROUTE_FAILED -> "Не удалось перестроить маршрут"
        GuidanceStatus.GRAPH_UNAVAILABLE, GuidanceStatus.ROUTING_UNAVAILABLE,
        GuidanceStatus.ROUTE_STALE, GuidanceStatus.ROUTE_UNVERIFIED, GuidanceStatus.ROUTE_INVALID,
        GuidanceStatus.STOPPED, null -> "Ведение недоступно"
    }
    return hud.copy(
        hasPlannedRoute = false,
        statusChipLabel = label,
        hudManeuverCleanDistanceText = label,
        hudManeuverCleanInstructionText = label,
        bannerInstructionText = label,
        recordingGuidanceNote = "Запись идёт",
    )
}

internal fun AndroidGuidanceHud.routeForRide(state: ActiveRideHudUiState): Route? =
    guidance?.route.takeIf {
        rideId == state.activeRideId && state.phase == RideRecordingPhase.RECORDING && !state.isAutoPaused
    }
