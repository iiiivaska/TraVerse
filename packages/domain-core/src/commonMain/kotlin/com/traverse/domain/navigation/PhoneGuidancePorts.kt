@file:OptIn(kotlin.experimental.ExperimentalObjCRefinement::class)

package com.traverse.domain.navigation

import kotlin.native.HiddenFromObjC

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences

@HiddenFromObjC
public class PhoneGuidanceRide

@HiddenFromObjC
public data class PhoneRoutingBinding(
    val archive: String,
    val epoch: String,
    val actorGeneration: Long,
    val profile: BikeValhallaProfile,
    val preferences: RoutingPreferences,
) {
    override fun toString(): String = "PhoneRoutingBinding(<redacted>)"
}

@HiddenFromObjC
public data class PhoneRoutingGraph(
    val binding: PhoneRoutingBinding,
    val actor: PhoneGuidanceGraphActor,
)

@HiddenFromObjC
public fun interface PhoneGuidanceGraphActor {
    // The owner resolves the binding and runs the block within the same actor use transaction.
    suspend fun use(
        expected: PhoneRoutingBinding,
        compute: suspend (RoutingEnginePort) -> ComputedRouteCandidates?,
    ): PhoneGraphUse
}

@HiddenFromObjC
public sealed interface PhoneGraphUse {
    data class Completed(
        val binding: PhoneRoutingBinding,
        val result: ComputedRouteCandidates?,
    ) : PhoneGraphUse

    data object Unknown : PhoneGraphUse
}

@HiddenFromObjC
public data class PhoneRouteLink(
    val routeId: UuidV7,
    val routeRevision: Long,
    val binding: PhoneRoutingBinding,
) {
    override fun toString(): String = "PhoneRouteLink(<redacted>)"
}

@HiddenFromObjC
public sealed interface PhoneRouteAdmission {
    data class Verified(val link: PhoneRouteLink) : PhoneRouteAdmission
    data object Unknown : PhoneRouteAdmission
    data object Denied : PhoneRouteAdmission
}

@HiddenFromObjC
public data class PhoneGuidanceRoute(
    val route: Route,
    val revision: Long,
    val admission: PhoneRouteAdmission,
    val waypoints: List<GeoCoordinate> = emptyList(),
)

@HiddenFromObjC
public sealed interface PhoneGuidanceInput {
    data class Start(val ride: PhoneGuidanceRide, val route: PhoneGuidanceRoute) : PhoneGuidanceInput
    data class Replace(val ride: PhoneGuidanceRide, val route: PhoneGuidanceRoute) : PhoneGuidanceInput
    data class Stop(val ride: PhoneGuidanceRide) : PhoneGuidanceInput

    data class Fix(
        val version: GuidanceRouteVersion,
        val point: TrackPoint,
        val elapsedMs: Long,
    ) : PhoneGuidanceInput

    data class Privacy(val ready: Boolean, val revision: Long) : PhoneGuidanceInput
    data object Refresh : PhoneGuidanceInput
}

@HiddenFromObjC
public data class PhoneGuidanceHud(
    val status: GuidanceStatus,
    val version: GuidanceRouteVersion?,
    val route: Route?,
    val nextManeuver: UpcomingManeuver?,
) {
    override fun toString(): String = "PhoneGuidanceHud(status=$status)"
}

@HiddenFromObjC
public interface PhoneGuidanceOutput {
    fun updateHud(state: PhoneGuidanceHud)
    fun updateSystemSummary(state: GuidanceSummary?)
    fun updateSystemSummaryFor(version: GuidanceRouteVersion?, policyRevision: Long, state: GuidanceSummary?) =
        updateSystemSummary(state)
    fun showCue(id: GuidanceCueId, text: String)
    fun pulse(id: GuidanceCueId)
    fun invalidateCues() {}
}
