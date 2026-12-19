package com.traverse.domain.dedup

import com.traverse.domain.model.Ride
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.UuidV7
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Outcome of evaluating an incoming [Ride] against existing Rides (ADR-003 §2.4). */
sealed interface DeduplicationDecision {
    /** Step 1: Apple HealthKit workout originally written by TraVerse itself (self-write filter). */
    data class SkipSelfWrite(
        val incomingRideId: UuidV7,
        val bundleId: String,
    ) : DeduplicationDecision

    /** No confirmed duplicate found; store [incomingRide] as a distinct Ride. */
    data class KeepAsDistinct(
        val incomingRide: Ride,
    ) : DeduplicationDecision

    /** Re-import of an already-stored Ride with identical [Ride.id] (idempotent replay). */
    data class IdempotentUpdate(
        val existingRide: Ride,
        val incomingRide: Ride,
    ) : DeduplicationDecision

    /**
     * Confirmed duplicate (>= 60% H3 Res 10 Hex overlap).
     * [winner] is retained per source priority (`NATIVE_GPS > FILE_IMPORT_FIT > APPLE_HEALTHKIT > FILE_IMPORT_GPX/TCX`),
     * preventing double-counting Bike distance and duplicate Rides.
     */
    data class MergeDuplicate(
        val winner: Ride,
        val loser: Ride,
        val hexOverlapRatio: Double,
        val upgradedExistingRide: Boolean,
    ) : DeduplicationDecision
}

/**
 * Multi-Source Ride Deduplication Policy (ADR-003 §2.4):
 * 1. Self-Write Filter: skip any `APPLE_HEALTHKIT` Ride whose `externalSourceBundleId` matches TraVerse.
 * 2. Candidate Generation: `(start_time ± 60s AND start_h3_res8 AND distance ± 3%) OR (> 50% temporal overlap)`.
 * 3. Geometry Confirmation: `>= 60%` H3 Res 10 Hex intersection relative to the shorter Ride.
 * 4. Priority Upgrade: `NATIVE_GPS > FILE_IMPORT_FIT > APPLE_HEALTHKIT > FILE_IMPORT_GPX == FILE_IMPORT_TCX`.
 */
class MultiSourceDeduplicator(
    selfBundleIds: Set<String> = DEFAULT_SELF_BUNDLE_IDS,
) {
    private val normalizedSelfBundleIds: Set<String> =
        selfBundleIds.mapTo(LinkedHashSet()) { it.trim().lowercase() }

    fun evaluate(
        incoming: Ride,
        existingRides: List<Ride>,
    ): DeduplicationDecision {
        // Step 1: Self-write filter for Apple HealthKit (case-insensitive bundle ID or native external UUID prefix).
        if (incoming.provenance.sourceProvider == SourceProvider.APPLE_HEALTHKIT) {
            val bundleId = incoming.provenance.externalSourceBundleId
            val normalizedBundleId = bundleId?.trim()?.lowercase()
            val isSelfBundle = normalizedBundleId != null && normalizedBundleId in normalizedSelfBundleIds
            val isSelfExternalUuid = isSelfAuthoredExternalUuid(incoming.provenance.externalSourceId)
            if (isSelfBundle || isSelfExternalUuid) {
                return DeduplicationDecision.SkipSelfWrite(
                    incomingRideId = incoming.id,
                    bundleId = bundleId ?: TRAVERSE_NATIVE_HEALTHKIT_EXTERNAL_UUID_PREFIX,
                )
            }
        }

        // Idempotent replay check: same Ride.id must never be treated as a brand-new Ride.
        val sameIdExisting = existingRides.firstOrNull { it.id == incoming.id }
        if (sameIdExisting != null) {
            return DeduplicationDecision.IdempotentUpdate(
                existingRide = sameIdExisting,
                incomingRide = incoming,
            )
        }

        // Step 2 & 3: Find best confirmed duplicate candidate by highest H3 Res 10 overlap.
        var bestCandidate: Ride? = null
        var bestOverlap = 0.0

        for (existing in existingRides) {
            if (!isCandidate(incoming, existing)) continue

            val hexOverlap = computeHexOverlapRatio(incoming, existing)
            if (hexOverlap >= HEX_INTERSECTION_THRESHOLD && hexOverlap > bestOverlap) {
                bestOverlap = hexOverlap
                bestCandidate = existing
            }
        }

        if (bestCandidate == null) {
            return DeduplicationDecision.KeepAsDistinct(incoming)
        }

        val incomingWins = selectWinner(incoming = incoming, existing = bestCandidate)
        return if (incomingWins) {
            DeduplicationDecision.MergeDuplicate(
                winner = incoming,
                loser = bestCandidate,
                hexOverlapRatio = bestOverlap,
                upgradedExistingRide = true,
            )
        } else {
            DeduplicationDecision.MergeDuplicate(
                winner = bestCandidate,
                loser = incoming,
                hexOverlapRatio = bestOverlap,
                upgradedExistingRide = false,
            )
        }
    }

    internal fun isCandidate(a: Ride, b: Ride): Boolean {
        val startTimeMatch = abs(a.startedAtMs - b.startedAtMs) <= START_TIME_TOLERANCE_MS
        val startCellMatch = a.startH3Res8 == b.startH3Res8
        val distanceMatch = isDistanceWithinTolerance(a.distanceMeters, b.distanceMeters)
        if (startTimeMatch && startCellMatch && distanceMatch) {
            return true
        }
        return computeTemporalOverlapRatio(a, b) > TEMPORAL_OVERLAP_THRESHOLD
    }

    internal fun isDistanceWithinTolerance(distanceA: Double, distanceB: Double): Boolean {
        val maxDist = max(distanceA, distanceB)
        if (maxDist == 0.0) return true
        return abs(distanceA - distanceB) / maxDist <= DISTANCE_TOLERANCE_RATIO
    }

    internal fun computeTemporalOverlapRatio(a: Ride, b: Ride): Double {
        val minDuration = min(a.durationMs, b.durationMs)
        if (minDuration <= 0L) return 0.0
        val overlapStart = max(a.startedAtMs, b.startedAtMs)
        val overlapEnd = min(a.endedAtMs, b.endedAtMs)
        val overlapMs = (overlapEnd - overlapStart).coerceAtLeast(0L)
        return overlapMs.toDouble() / minDuration.toDouble()
    }

    internal fun computeHexOverlapRatio(a: Ride, b: Ride): Double {
        val minSize = min(a.unlockedHexIds.size, b.unlockedHexIds.size)
        if (minSize == 0) return 0.0
        val (smaller, larger) = if (a.unlockedHexIds.size <= b.unlockedHexIds.size) {
            a.unlockedHexIds to b.unlockedHexIds
        } else {
            b.unlockedHexIds to a.unlockedHexIds
        }
        val intersectionCount = smaller.count { it in larger }
        return intersectionCount.toDouble() / minSize.toDouble()
    }

    private fun selectWinner(incoming: Ride, existing: Ride): Boolean {
        val incomingRank = incoming.provenance.sourceProvider.priorityRank
        val existingRank = existing.provenance.sourceProvider.priorityRank
        if (incomingRank != existingRank) {
            return incomingRank > existingRank
        }
        // Equal priority: keep the existing ride unless incoming has strictly more coverage.
        return incoming.unlockedHexIds.size > existing.unlockedHexIds.size
    }

    companion object {
        val DEFAULT_SELF_BUNDLE_IDS: Set<String> = setOf(
            "com.traverse.app",
            "com.iiiivaska.TraVerse",
            "com.iiiivaska.traverse.app",
            "com.traverse.simulatorhost",
        )
        const val TRAVERSE_NATIVE_HEALTHKIT_EXTERNAL_UUID_PREFIX: String = "traverse:native:"
        const val START_TIME_TOLERANCE_MS: Long = 60_000L
        const val DISTANCE_TOLERANCE_RATIO: Double = 0.03
        const val TEMPORAL_OVERLAP_THRESHOLD: Double = 0.50
        const val HEX_INTERSECTION_THRESHOLD: Double = 0.60

        fun isSelfAuthoredExternalUuid(externalUuid: String?): Boolean {
            val trimmed = externalUuid?.trim() ?: return false
            return trimmed.startsWith(TRAVERSE_NATIVE_HEALTHKIT_EXTERNAL_UUID_PREFIX, ignoreCase = true) &&
                trimmed.length > TRAVERSE_NATIVE_HEALTHKIT_EXTERNAL_UUID_PREFIX.length
        }
    }
}
