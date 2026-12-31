package com.traverse.domain.territory

import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7

data class ConfirmedProgressRevision(
    val historyVersion: Long,
    val discoveriesVersion: Long,
    val installedCoverageVersion: Long?,
    val policyVersion: Long?,
    val ruleVersion: Long,
    val h3Resolution: Int,
    val observationVersion: Long = 0,
) {
    init {
        require(h3Resolution in 0..15)
    }
}

enum class ProgressAvailability { READY, PARTIAL, UNOBSERVABLE }

data class InstalledAreaProgress(
    val areaId: String,
    val geometryVersion: Long?,
    val availability: ProgressAvailability,
    val discoveredCount: Int?,
    val validDenominator: Int?,
    val masteryThresholds: List<Int>,
) {
    override fun toString(): String = "InstalledAreaProgress(<redacted>)"
}

class InstalledProgressArea(
    val areaId: String,
    val geometryVersion: Long?,
    val h3Resolution: Int,
    val coverage: AreaCoverage,
    fragments: Iterable<Set<HexId>>,
) {
    init {
        require(areaId.isNotBlank())
        require(h3Resolution in 0..15)
        require(geometryVersion != null || coverage == AreaCoverage.MISSING)
    }

    internal val fragments = fragments.map { it.toSet() }
}

class ConfirmedRideOpeningDelta private constructor(
    internal val rideId: UuidV7,
    internal val policyVersion: Long,
    internal val h3Resolution: Int,
    internal val historyVersion: Long,
    internal val hexes: Set<HexId>,
) {
    companion object {
        // INVARIANT: both views bracket the same successful distinct-ride commit under its write serialization.
        fun afterDistinctCommit(
            rideId: UuidV7,
            before: ConfirmedProgressRevision,
            beforeDiscoveries: Set<HexId>,
            after: ConfirmedProgressRevision,
            afterDiscoveries: Set<HexId>,
        ): ConfirmedRideOpeningDelta? {
            val policyVersion = after.policyVersion ?: return null
            if (before.policyVersion != policyVersion || before.h3Resolution != after.h3Resolution ||
                before.historyVersion >= after.historyVersion
            ) return null
            return ConfirmedRideOpeningDelta(
                rideId, policyVersion, after.h3Resolution, after.historyVersion, afterDiscoveries - beforeDiscoveries,
            )
        }
    }
}

class ConfirmedProgressProjection internal constructor(
    val revision: ConfirmedProgressRevision?,
    val availability: ProgressAvailability,
    val areas: List<InstalledAreaProgress>,
    val confirmedRideCount: Int?,
    val longestStreakDays: Int?,
    val achievements: Set<RideAchievementKey>,
    private val confirmedRideIds: Set<UuidV7>,
    private val confirmedOpenings: Map<UuidV7, Int>,
    private val repeatLevelsByRide: Map<UuidV7, Int>,
    private val currentCommitOpeningIds: Set<UuidV7>,
) {
    fun confirmedNewHexCount(rideId: UuidV7): Int? = confirmedOpenings[rideId]

    fun confirmedNewHexCountForExport(rideId: UuidV7): Int? =
        confirmedOpenings[rideId].takeIf { rideId in currentCommitOpeningIds }

    fun repeatLevelForRide(rideId: UuidV7): Int? = repeatLevelsByRide[rideId]

    fun rideAvailability(rideId: UuidV7): ProgressAvailability = when {
        rideId !in confirmedRideIds -> ProgressAvailability.UNOBSERVABLE
        rideId !in confirmedOpenings -> ProgressAvailability.PARTIAL
        else -> ProgressAvailability.READY
    }

    // INVARIANT: callers check the revision within the same serialized operation that publishes the result.
    fun forPublication(current: ConfirmedProgressRevision?): ConfirmedProgressProjection? =
        takeIf { revision == current }

    companion object {
        fun unobservable(revision: ConfirmedProgressRevision? = null): ConfirmedProgressProjection = ConfirmedProgressProjection(
            revision, ProgressAvailability.UNOBSERVABLE, emptyList(), null, null, emptySet(), emptySet(), emptyMap(), emptyMap(), emptySet(),
        )
    }
}

class ConfirmedProgressSnapshot(
    val revision: ConfirmedProgressRevision,
    authorizedDiscoveries: Set<HexId>?,
    installedAreas: Iterable<InstalledProgressArea>?,
    confirmedRides: Iterable<ConfirmedRide>?,
    openingDeltas: Iterable<ConfirmedRideOpeningDelta>,
) {
    private val discoveries = authorizedDiscoveries?.toSet()
    private val areas = installedAreas?.toList()
    private val rides = confirmedRides?.toList()
    private val deltas = openingDeltas.toList()

    fun project(): ConfirmedProgressProjection {
        val policy = revision.policyVersion ?: return ConfirmedProgressProjection.unobservable(revision)
        val discoveries = discoveries ?: return ConfirmedProgressProjection.unobservable(revision)
        val authorized = AuthorizedDiscoveries(
            DiscoveryRevision(revision.discoveriesVersion, policy, revision.h3Resolution),
            discoveries,
        )
        val history = rides?.let { rides ->
            rebuildRideAchievements(
                RideAchievementRevision(revision.historyVersion, policy, revision.ruleVersion),
                rides,
            )
        }
        val progress = areas.orEmpty().map { area -> area.project(authorized) }
        val currentRideIds = rides.orEmpty().mapTo(HashSet()) { it.rideId }
        val counts = if (history == null) {
            emptyMap()
        } else {
            deltas.filter {
                it.rideId in currentRideIds && it.policyVersion == policy && it.h3Resolution == revision.h3Resolution &&
                    it.historyVersion <= revision.historyVersion
            }.groupBy { it.rideId }.mapNotNull { (rideId, receipts) ->
                val hexes = receipts.first().hexes
                if (receipts.any { it.hexes != hexes } || !discoveries.containsAll(hexes)) null else rideId to hexes.size
            }.toMap()
        }
        val partial = history == null || counts.size != currentRideIds.size || areas == null ||
            progress.any { it.availability != ProgressAvailability.READY }
        val orderedRides = if (history == null) emptyList() else rides.orEmpty()
            .distinctBy { it.rideId }
            .sortedWith(compareBy<ConfirmedRide> { it.endedAtMs }.thenBy { it.rideId })
        val repeatLevels = history?.earned.orEmpty()
            .filter { it.kind == RideAchievementKind.REPEAT }
            .associate { orderedRides[it.threshold - 1].rideId to it.threshold }
        return ConfirmedProgressProjection(
            revision,
            if (partial) ProgressAvailability.PARTIAL else ProgressAvailability.READY,
            progress,
            history?.confirmedRideCount,
            history?.longestStreakDays,
            history?.earned.orEmpty(),
            currentRideIds.takeIf { history != null }.orEmpty(),
            counts,
            repeatLevels,
            deltas.filter {
                it.rideId in counts && it.historyVersion == revision.historyVersion &&
                    it.policyVersion == policy && it.h3Resolution == revision.h3Resolution
            }.mapTo(HashSet()) { it.rideId },
        )
    }

    private fun InstalledProgressArea.project(discoveries: AuthorizedDiscoveries): InstalledAreaProgress {
        val geometry = geometryVersion
        val installed = revision.installedCoverageVersion
        if (geometry == null || installed == null) return InstalledAreaProgress(
            areaId, geometry, ProgressAvailability.PARTIAL, null, null, emptyList(),
        )
        val progress = calculateAreaProgress(
            AreaCoverageRevision(areaId, geometry, h3Resolution, installed),
            coverage,
            fragments,
            discoveries,
        )
        val availability = when (progress.coverage) {
            AreaCoverage.COMPLETE -> ProgressAvailability.READY
            AreaCoverage.PARTIAL, AreaCoverage.MISSING -> ProgressAvailability.PARTIAL
            AreaCoverage.INVALID, AreaCoverage.UNSUPPORTED, AreaCoverage.POLICY_UNAVAILABLE -> ProgressAvailability.UNOBSERVABLE
        }
        return InstalledAreaProgress(
            areaId, geometry, availability, progress.discoveredCount, progress.validDenominator,
            progress.reachedMasteryThresholds,
        )
    }
}
