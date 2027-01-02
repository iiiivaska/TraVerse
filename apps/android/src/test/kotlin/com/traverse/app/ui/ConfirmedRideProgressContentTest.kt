package com.traverse.app.ui

import com.traverse.app.ui.flows.ConfirmedRideProgressContent
import com.traverse.app.ui.flows.ConfirmedRideProgressTarget
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7
import com.traverse.domain.territory.ConfirmedProgressRevision
import com.traverse.domain.territory.ConfirmedProgressSnapshot
import com.traverse.domain.territory.ConfirmedRide
import com.traverse.domain.territory.ConfirmedRideOpeningDelta
import com.traverse.presentation.progress.RideProgressReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmedRideProgressContentTest {
    private val firstId = UuidV7("00000000-0000-7000-8000-000000000001")
    private val secondId = UuidV7("00000000-0000-7000-8000-000000000002")
    private val cell = HexId.fromHexString("8a283082800ffff")
    private val before = ConfirmedProgressRevision(1, 1, null, 1, 1, 10)
    private val after = before.copy(historyVersion = 2, discoveriesVersion = 2, observationVersion = 1)
    private val first = ConfirmedRide(firstId, 86_400_000)
    private val second = ConfirmedRide(secondId, 172_800_000)

    @Test
    fun partialShowsRideLevelsAndOnlyReceiptedOpenings() {
        var current = snapshot(after, listOf(first))
        val reader = RideProgressReader { current }
        val target = ConfirmedRideProgressTarget.Ride(firstId, firstId)
        val partial = ConfirmedRideProgressContent.read(reader, after, target)
        assertEquals(
            listOf("Поездок в журнале: 1", "Уровень в истории: 1", "Нет данных по району"),
            partial.details,
        )

        val measuredZero = after.copy(observationVersion = 2)
        val zero = requireNotNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
            firstId, before, setOf(cell), measuredZero, setOf(cell),
        ))
        current = snapshot(measuredZero, listOf(first), listOf(zero))
        assertTrue("Новые гексы: 0" in ConfirmedRideProgressContent.read(reader, measuredZero, target).details)

        val measuredOpening = after.copy(observationVersion = 3)
        val opening = requireNotNull(ConfirmedRideOpeningDelta.afterDistinctCommit(
            firstId, before, emptySet(), measuredOpening, setOf(cell),
        ))
        current = snapshot(measuredOpening, listOf(first), listOf(opening))
        assertTrue("Новые гексы: +1" in ConfirmedRideProgressContent.read(reader, measuredOpening, target).details)
    }

    @Test
    fun priorRideAndPolicyRevisionCannotPublish() {
        var current: ConfirmedProgressSnapshot? = snapshot(after, listOf(first, second))
        val reader = RideProgressReader { current }

        val switching = ConfirmedRideProgressTarget.Ride(secondId, firstId)
        assertUnavailable(ConfirmedRideProgressContent.read(reader, after, switching))
        val selected = ConfirmedRideProgressTarget.Ride(secondId, secondId)
        assertTrue("Уровень в истории: 2" in ConfirmedRideProgressContent.read(reader, after, selected).details)

        val revoked = after.copy(policyVersion = null, observationVersion = 2)
        current = snapshot(revoked, listOf(first, second))
        assertUnavailable(ConfirmedRideProgressContent.read(reader, after, selected))
        assertUnavailable(ConfirmedRideProgressContent.read(reader, revoked, ConfirmedRideProgressTarget.History))
        current = null
        assertUnavailable(ConfirmedRideProgressContent.read(reader, null, selected))
    }

    @Test
    fun committedHistoryDeduplicatesAndDeletionRemovesTheRideLevel() {
        var current = snapshot(after, listOf(first, first, second))
        val reader = RideProgressReader { current }
        val history = ConfirmedRideProgressTarget.History
        assertEquals(
            listOf("Поездок в журнале: 2", "Уровни: 1, 2", "Нет данных по району"),
            ConfirmedRideProgressContent.read(reader, after, history).details,
        )

        val deleted = after.copy(historyVersion = 3, observationVersion = 2)
        current = snapshot(deleted, listOf(first))
        assertUnavailable(ConfirmedRideProgressContent.read(
            reader, deleted, ConfirmedRideProgressTarget.Ride(secondId, secondId),
        ))
        assertUnavailable(ConfirmedRideProgressContent.read(reader, after, history))
        assertTrue("Уровни: 1" in ConfirmedRideProgressContent.read(reader, deleted, history).details)
    }

    @Test
    fun policyBumpAndActivePrivacyZoneHideProgressAndKeepDistrictPlaceholderHonest() {
        val opening = requireNotNull(
            ConfirmedRideOpeningDelta.afterDistinctCommit(
                firstId, before, emptySet(), after, setOf(cell),
            ),
        )
        var current = snapshot(after, listOf(first), listOf(opening))
        val reader = RideProgressReader { current }
        val target = ConfirmedRideProgressTarget.Ride(firstId, firstId)

        val ready = ConfirmedRideProgressContent.read(reader, after, target)
        assertEquals(
            listOf("Поездок в журнале: 1", "Уровень в истории: 1", "Новые гексы: +1", "Нет данных по району"),
            ready.details,
        )

        // Active privacy zone -> policyVersion = null -> fail-closed unavailable
        val activeZoneRevision = after.copy(policyVersion = null, observationVersion = 2)
        current = snapshot(activeZoneRevision, listOf(first), listOf(opening))
        assertUnavailable(ConfirmedRideProgressContent.read(reader, activeZoneRevision, target))
        assertUnavailable(ConfirmedRideProgressContent.read(reader, after, target))

        // Return to activeZones == 0 with incremented policyVersion -> ride count returns without stale +1
        val afterFence = after.copy(policyVersion = 2, observationVersion = 3)
        current = snapshot(afterFence, listOf(first), listOf(opening))
        val partialAfterFence = ConfirmedRideProgressContent.read(reader, afterFence, target)
        assertEquals(
            listOf("Поездок в журнале: 1", "Уровень в истории: 1", "Нет данных по району"),
            partialAfterFence.details,
        )
    }

    private fun snapshot(
        revision: ConfirmedProgressRevision,
        rides: List<ConfirmedRide>,
        deltas: List<ConfirmedRideOpeningDelta> = emptyList(),
    ) = ConfirmedProgressSnapshot(revision, setOf(cell), null, rides, deltas)

    private fun assertUnavailable(content: ConfirmedRideProgressContent) {
        assertEquals("Прогресс недоступен", content.title)
        assertTrue(content.details.isEmpty())
    }
}
