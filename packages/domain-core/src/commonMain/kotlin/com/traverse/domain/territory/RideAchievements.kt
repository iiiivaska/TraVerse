package com.traverse.domain.territory

import com.traverse.domain.model.UuidV7

data class ConfirmedRide(val rideId: UuidV7, val endedAtMs: Long) {
    init {
        require(endedAtMs >= 0L)
    }

    override fun toString(): String = "ConfirmedRide(<redacted>)"
}

internal data class RideAchievementRevision(
    val confirmedRidesVersion: Long,
    val policyVersion: Long?,
    val ruleVersion: Long,
)

enum class RideAchievementKind { REPEAT, STREAK }

data class RideAchievementKey(
    val ruleVersion: Long,
    val kind: RideAchievementKind,
    val threshold: Int,
)

internal class RideAchievementState(
    private val revision: RideAchievementRevision,
    val confirmedRideCount: Int,
    val longestStreakDays: Int,
    val earned: Set<RideAchievementKey>,
) {
    fun forPublication(current: RideAchievementRevision): RideAchievementState? = takeIf { revision == current }
}

private const val MILLIS_PER_DAY = 86_400_000L
private val rideAchievementThresholds = listOf(1, 2, 5, 10, 25)

// INVARIANT: the history projection contains only authorized, committed rides after canonical import deduplication and deletion.
internal fun rebuildRideAchievements(
    revision: RideAchievementRevision,
    confirmedRides: Iterable<ConfirmedRide>,
): RideAchievementState? {
    if (revision.policyVersion == null) return null

    val finishByRide = HashMap<UuidV7, Long>()
    for (ride in confirmedRides) {
        val previous = finishByRide.put(ride.rideId, ride.endedAtMs)
        if (previous != null && previous != ride.endedAtMs) return null
    }

    val finishDays = finishByRide.values.mapTo(HashSet()) { it / MILLIS_PER_DAY }.sorted()
    var longestStreak = 0
    var streak = 0
    var previousDay = -2L
    for (day in finishDays) {
        streak = if (day == previousDay + 1) streak + 1 else 1
        longestStreak = maxOf(longestStreak, streak)
        previousDay = day
    }

    val earned = buildSet {
        for (threshold in rideAchievementThresholds) {
            if (finishByRide.size >= threshold) {
                add(RideAchievementKey(revision.ruleVersion, RideAchievementKind.REPEAT, threshold))
            }
            if (longestStreak >= threshold) {
                add(RideAchievementKey(revision.ruleVersion, RideAchievementKind.STREAK, threshold))
            }
        }
    }
    return RideAchievementState(revision, finishByRide.size, longestStreak, earned)
}
