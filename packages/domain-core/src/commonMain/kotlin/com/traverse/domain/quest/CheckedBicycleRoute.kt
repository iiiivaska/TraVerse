package com.traverse.domain.quest

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.ports.RoutingEnginePort

enum class BicycleAccessReason {
    NO_EVIDENCE, UNATTESTED, INCOMPLETE, CONDITIONAL, DIRECTION, DISMOUNT, BARRIER, TURN, RESTRICTED, VERIFIED,
}

class BicycleEvidence private constructor(val verdict: RouteAccess, val reason: BicycleAccessReason) {
    companion object {
        val UNKNOWN = BicycleEvidence(RouteAccess.UNKNOWN, BicycleAccessReason.NO_EVIDENCE)

        fun fromNative(version: Int, verdict: Int, reason: Int, edgeCount: Int): BicycleEvidence {
            if (version != 1 || edgeCount <= 0) return UNKNOWN
            val code = BicycleAccessReason.entries.getOrNull(reason) ?: return UNKNOWN
            return when {
                verdict == 1 && reason in 4..7 -> BicycleEvidence(RouteAccess.DENIED, code)
                verdict == 2 && code == BicycleAccessReason.VERIFIED -> BicycleEvidence(RouteAccess.ALLOWED, code)
                verdict == 0 && (reason in 1..3 || reason == 8) -> BicycleEvidence(RouteAccess.UNKNOWN, code)
                else -> UNKNOWN
            }
        }
    }
}

class CheckedBicycleRoute(val route: Route, val evidence: BicycleEvidence)

interface CheckedBicycleRouting : RoutingEnginePort {
    suspend fun computeCheckedRoute(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
    ): CheckedBicycleRoute?
}
