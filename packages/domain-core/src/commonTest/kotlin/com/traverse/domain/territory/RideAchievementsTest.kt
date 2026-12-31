package com.traverse.domain.territory

import com.traverse.domain.model.UuidV7
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RideAchievementsTest {
    private val revision = RideAchievementRevision(confirmedRidesVersion = 1, policyVersion = 1, ruleVersion = 1)

    @Test
    fun previewAndInProgressRideCannotCountBeforeConfirmation() {
        val persisted = ride(1)
        val preview = state(emptyList())
        val finished = state(listOf(persisted))
        val replayedFinishAndImport = state(listOf(persisted, persisted, persisted.copy()))

        assertEquals(0, preview.confirmedRideCount)
        assertEquals(emptySet(), preview.earned)
        assertEquals(1, replayedFinishAndImport.confirmedRideCount)
        assertEquals(finished.earned, replayedFinishAndImport.earned)
        assertEquals(setOf(1), tiers(finished, RideAchievementKind.REPEAT))
    }

    @Test
    fun repeatTiersChangeOnlyAtTheirBoundariesAndUseRuleVersion() {
        val rides = (1..26).map { ride(it, it * 86_400_000L) }
        val expectations = listOf(
            0 to emptySet(),
            1 to setOf(1),
            2 to setOf(1, 2),
            4 to setOf(1, 2),
            5 to setOf(1, 2, 5),
            9 to setOf(1, 2, 5),
            10 to setOf(1, 2, 5, 10),
            24 to setOf(1, 2, 5, 10),
            25 to setOf(1, 2, 5, 10, 25),
            26 to setOf(1, 2, 5, 10, 25),
        )
        for ((count, expected) in expectations) {
            assertEquals(expected, tiers(state(rides.take(count)), RideAchievementKind.REPEAT), "count=$count")
            assertEquals(expected, tiers(state(rides.take(count)), RideAchievementKind.STREAK), "days=$count")
        }

        val original = state(rides)
        val revised = assertNotNull(rebuildRideAchievements(revision.copy(ruleVersion = 2), rides))
        assertEquals(emptySet(), original.earned intersect revised.earned)
        assertEquals(setOf(2L), revised.earned.map { it.ruleVersion }.toSet())
    }

    @Test
    fun streakUsesDistinctUtcFinishDaysAndSurvivesOnlyWithConfirmedWitnesses() {
        val first = ride(1, 86_399_999L)
        val bridge = ride(2, 86_400_000L)
        val third = ride(3, 172_800_000L)
        val sameDay = ride(4, 172_800_001L)
        val afterGap = ride(5, 345_600_000L)
        val history = listOf(afterGap, third, sameDay, first, bridge, first)

        val original = state(history)
        assertEquals(5, original.confirmedRideCount)
        assertEquals(3, original.longestStreakDays)
        assertEquals(setOf(1, 2), tiers(original, RideAchievementKind.STREAK))
        assertEquals(original.earned, state(history.reversed()).earned)

        val afterDeletion = assertNotNull(rebuildRideAchievements(
            revision.copy(confirmedRidesVersion = 2),
            history.filterNot { it.rideId == bridge.rideId },
        ))
        assertEquals(4, afterDeletion.confirmedRideCount)
        assertEquals(1, afterDeletion.longestStreakDays)
        assertEquals(setOf(1), tiers(afterDeletion, RideAchievementKind.STREAK))
        assertEquals(setOf(1, 2), tiers(afterDeletion, RideAchievementKind.REPEAT))
        assertEquals(original.earned, state(history.distinct()).earned)
    }

    @Test
    fun unknownPolicyAndReplacedHistoryCannotPublishAwards() {
        val event = ride(1)
        val result = state(listOf(event))
        val unknownPolicy = revision.copy(policyVersion = null)

        assertNull(rebuildRideAchievements(unknownPolicy, listOf(event)))
        assertNull(rebuildRideAchievements(revision, listOf(event, event.copy(endedAtMs = 1L))))
        assertEquals(result, result.forPublication(revision))
        assertNull(result.forPublication(unknownPolicy))
        assertNull(result.forPublication(revision.copy(confirmedRidesVersion = 2)))
        assertNull(result.forPublication(revision.copy(ruleVersion = 2)))
    }

    private fun state(rides: List<ConfirmedRide>): RideAchievementState =
        assertNotNull(rebuildRideAchievements(revision, rides))

    private fun ride(index: Int, endedAtMs: Long = 0): ConfirmedRide =
        ConfirmedRide(UuidV7("00000000-0000-7000-8000-${index.toString().padStart(12, '0')}"), endedAtMs)

    private fun tiers(state: RideAchievementState, kind: RideAchievementKind): Set<Int> =
        state.earned.filter { it.kind == kind }.map { it.threshold }.toSet()
}
