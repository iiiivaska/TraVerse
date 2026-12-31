package com.traverse.presentation.progress

import com.traverse.domain.dedup.DeduplicationDecision
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ConfirmedProgressProjection
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ConfirmedProgressSnapshot
import com.traverse.domain.territory.ProgressAvailability
import com.traverse.presentation.ride.ActiveRideHudEffect
import com.traverse.presentation.summary.PostRideSummaryIntent

class RideProgressSummary internal constructor(
    private val rideId: UuidV7,
    val progress: ConfirmedProgressProjection,
) {
    val availability: ProgressAvailability get() = progress.rideAvailability(rideId)
    val confirmedNewHexCount: Int? get() = progress.confirmedNewHexCount(rideId)
    val repeatLevel: Int? get() = progress.repeatLevelForRide(rideId)
}

fun interface ConfirmedProgressSource {
    fun currentSnapshot(): ConfirmedProgressSnapshot?
    fun currentProjection(): ConfirmedProgressProjection? = currentSnapshot()?.project()
}

class RideProgressReader(private val source: ConfirmedProgressSource) {
    fun afterFinalization(effect: ActiveRideHudEffect.RideFinalized): RideProgressSummary? =
        forRide(effect.ride.id)

    fun forSummary(intent: PostRideSummaryIntent.LoadRide): RideProgressSummary? =
        forRide(intent.rideId)

    fun afterImport(decision: DeduplicationDecision): RideProgressSummary? =
        (decision as? DeduplicationDecision.KeepAsDistinct)?.let { forRide(it.incomingRide.id) }

    fun forHistory(): ConfirmedProgressProjection? {
        val result = source.currentProjection() ?: ConfirmedProgressProjection.unobservable()
        return result.forPublication(currentRevision())
    }

    fun currentRevision(): ConfirmedProgressRevision? = source.currentSnapshot()?.revision

    fun confirmedNewHexCountForExport(rideId: UuidV7, expectedRevision: ConfirmedProgressRevision?): Int? {
        if (expectedRevision?.policyVersion == null) return null
        val progress = forHistory()?.forPublication(expectedRevision) ?: return null
        return progress.confirmedNewHexCountForExport(rideId)
    }

    fun forRide(rideId: UuidV7): RideProgressSummary? =
        forHistory()?.let { RideProgressSummary(rideId, it) }
}
