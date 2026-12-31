package com.traverse.domain.territory

import com.traverse.domain.model.HexId

internal data class AreaCoverageRevision(
    val areaId: String,
    val geometryVersion: Long,
    val h3Resolution: Int,
    val installedCoverageVersion: Long,
) {
    init {
        require(areaId.isNotBlank())
        require(h3Resolution in 0..15)
    }

    override fun toString(): String = "AreaCoverageRevision(<redacted>)"
}

internal data class DiscoveryRevision(
    val discoveryVersion: Long,
    val policyVersion: Long?,
    val h3Resolution: Int,
)

internal data class AuthorizedDiscoveries(
    val revision: DiscoveryRevision,
    val hexes: Set<HexId>,
) {
    override fun toString(): String = "AuthorizedDiscoveries(<redacted>)"
}

internal data class AreaProgressRevision(
    val area: AreaCoverageRevision,
    val discoveries: DiscoveryRevision,
)

enum class AreaCoverage {
    COMPLETE,
    PARTIAL,
    MISSING,
    UNSUPPORTED,
    INVALID,
    POLICY_UNAVAILABLE,
}

internal class AreaProgress(
    private val revision: AreaProgressRevision,
    val coverage: AreaCoverage,
    val discoveredCount: Int?,
    val validDenominator: Int?,
) {
    val fraction: Double?
        get() {
            val denominator = validDenominator ?: return null
            return discoveredCount?.takeIf { denominator > 0 }?.div(denominator.toDouble())
        }

    val isComplete: Boolean
        get() = validDenominator != null && validDenominator > 0 && discoveredCount == validDenominator

    val reachedMasteryThresholds: List<Int>
        get() {
            val denominator = validDenominator ?: return emptyList()
            val numerator = discoveredCount ?: return emptyList()
            return TerritoryMilestoneEvaluator.REGION_MASTERY_PERCENT_THRESHOLDS.filter { threshold ->
                TerritoryMilestoneEvaluator.meetsPercentThreshold(numerator.toLong(), denominator.toLong(), threshold)
            }
        }

    // INVARIANT: the caller checks and publishes within the same revision-serialized operation.
    fun forPublication(current: AreaProgressRevision): AreaProgress? = takeIf { revision == current }
}

internal fun calculateAreaProgress(
    area: AreaCoverageRevision,
    coverage: AreaCoverage,
    fragments: Iterable<Set<HexId>>,
    discoveries: AuthorizedDiscoveries,
): AreaProgress {
    val revision = AreaProgressRevision(area, discoveries.revision)
    if (discoveries.revision.policyVersion == null) {
        return AreaProgress(revision, AreaCoverage.POLICY_UNAVAILABLE, null, null)
    }
    if (area.h3Resolution != discoveries.revision.h3Resolution) {
        return AreaProgress(revision, AreaCoverage.INVALID, null, null)
    }
    if (coverage != AreaCoverage.COMPLETE && coverage != AreaCoverage.PARTIAL) {
        return AreaProgress(revision, coverage, null, null)
    }

    val rideableHexes = HashSet<HexId>()
    for (fragment in fragments) {
        for (hex in fragment) {
            if (!hex.hasCellHeader(area.h3Resolution)) {
                return AreaProgress(revision, AreaCoverage.INVALID, null, null)
            }
            rideableHexes.add(hex)
        }
    }
    return AreaProgress(
        revision,
        coverage,
        rideableHexes.count { it in discoveries.hexes },
        rideableHexes.size.takeIf { coverage == AreaCoverage.COMPLETE },
    )
}

// INVARIANT: the coverage reader validates H3 topology before projecting cells into this snapshot.
private fun HexId.hasCellHeader(resolution: Int): Boolean =
    (raw ushr 56) == 8L && ((raw ushr 52) and 0xFL) == resolution.toLong() &&
        ((raw ushr 45) and 0x7FL) <= 121L
