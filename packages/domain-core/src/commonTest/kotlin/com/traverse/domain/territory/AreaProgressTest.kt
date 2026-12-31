package com.traverse.domain.territory

import com.traverse.domain.model.HexId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AreaProgressTest {
    private val a = HexId.fromHexString("8a283082800ffff")
    private val b = HexId.fromHexString("8a283082801ffff")
    private val c = HexId.fromHexString("8a283082802ffff")
    private val district = AreaCoverageRevision("district-1", geometryVersion = 2, h3Resolution = 10, installedCoverageVersion = 7)
    private val discoveries = AuthorizedDiscoveries(DiscoveryRevision(3, policyVersion = 2, h3Resolution = 10), setOf(a, c))

    @Test
    fun overlappingFragmentsAreUnionedPerArea() {
        val progress = calculateAreaProgress(district, AreaCoverage.COMPLETE, listOf(setOf(a, b), setOf(b, c)), discoveries)
        val park = calculateAreaProgress(district.copy(areaId = "park-1"), AreaCoverage.COMPLETE, listOf(setOf(a)), discoveries)

        assertEquals(2, progress.discoveredCount)
        assertEquals(3, progress.validDenominator)
        assertEquals(AreaCoverage.COMPLETE, progress.coverage)
        assertFalse(progress.isComplete)
        assertEquals(listOf(25, 50), progress.reachedMasteryThresholds)
        assertEquals(1, park.discoveredCount)
        assertEquals(1, park.validDenominator)
        assertTrue(park.isComplete)
        assertEquals(listOf(25, 50, 75, 90), park.reachedMasteryThresholds)
    }

    @Test
    fun partialEmptyMissingAndInvalidCoverageHaveNoCompletion() {
        val partial = calculateAreaProgress(district, AreaCoverage.PARTIAL, listOf(setOf(a)), discoveries)
        val empty = calculateAreaProgress(district, AreaCoverage.COMPLETE, emptyList(), discoveries)
        val missing = calculateAreaProgress(district, AreaCoverage.MISSING, emptyList(), discoveries)
        val wrongResolution = HexId.fromHexString("89283082803ffff")
        val invalid = calculateAreaProgress(district, AreaCoverage.COMPLETE, listOf(setOf(a, wrongResolution)), discoveries)

        assertEquals(1, partial.discoveredCount)
        assertNull(partial.validDenominator)
        assertEquals(AreaCoverage.PARTIAL, partial.coverage)
        assertEquals(0, empty.validDenominator)
        assertEquals(0, empty.discoveredCount)
        assertEquals(AreaCoverage.MISSING, missing.coverage)
        assertEquals(AreaCoverage.INVALID, invalid.coverage)
        assertNull(invalid.discoveredCount)
        for (result in listOf(partial, empty, missing, invalid)) {
            assertNull(result.fraction)
            assertFalse(result.isComplete)
            assertTrue(result.reachedMasteryThresholds.isEmpty())
        }
    }

    @Test
    fun unknownPolicyWithholdsCountsAndRevisionChangesRejectResults() {
        val result = calculateAreaProgress(district, AreaCoverage.COMPLETE, listOf(setOf(a)), discoveries)
        val unknown = discoveries.copy(revision = discoveries.revision.copy(policyVersion = null))
        val blocked = calculateAreaProgress(district, AreaCoverage.COMPLETE, listOf(setOf(a)), unknown)
        val revision = AreaProgressRevision(district, discoveries.revision)

        assertEquals(AreaCoverage.POLICY_UNAVAILABLE, blocked.coverage)
        assertNull(blocked.discoveredCount)
        assertNull(blocked.validDenominator)
        assertFalse(blocked.isComplete)
        assertTrue(blocked.reachedMasteryThresholds.isEmpty())
        assertEquals(result, result.forPublication(revision))
        assertNull(result.forPublication(revision.copy(area = district.copy(areaId = "park-1"))))
        assertNull(result.forPublication(revision.copy(area = district.copy(h3Resolution = 9))))
        assertNull(result.forPublication(revision.copy(area = district.copy(geometryVersion = 3))))
        assertNull(result.forPublication(revision.copy(area = district.copy(installedCoverageVersion = 8))))
        assertNull(result.forPublication(revision.copy(discoveries = discoveries.revision.copy(discoveryVersion = 4))))
        assertNull(result.forPublication(revision.copy(discoveries = unknown.revision)))
        val mismatched = discoveries.copy(revision = discoveries.revision.copy(h3Resolution = 9))
        val invalid = calculateAreaProgress(district, AreaCoverage.COMPLETE, listOf(setOf(a)), mismatched)
        assertEquals(AreaCoverage.INVALID, invalid.coverage)
    }
}
