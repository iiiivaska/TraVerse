package com.traverse.presentation.garage

import com.traverse.domain.garage.MaintenanceRemainingCalculator
import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.Ride
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.StoragePort
import kotlin.math.abs

public data class BikeHealthKitMileageContext(
    val bikeAllRides: List<Ride>,
    val bikeMainRides: List<Ride>,
    val bikeHkRides: List<Ride>,
    val supersededMainRides: List<Ride>,
) {
    override fun toString(): String = "BikeHealthKitMileageContext(<redacted>)"
}

public object SmartGarageHealthKitMileageDeduplicator {
    public const val DEDUP_WINDOW_MS: Long = 5L * 60_000L

    public suspend fun loadBikeContext(
        storagePort: StoragePort,
        bikeId: UuidV7,
    ): BikeHealthKitMileageContext {
        val bikeAllRides = storagePort.getAllRides().filter { it.bikeId == bikeId }
        val bikeMainRides = storagePort.getMainRidesOnly().filter { it.bikeId == bikeId }
        val explicitHkRides = storagePort.getHealthKitRidesOnly().filter { it.bikeId == bikeId }
        return buildBikeContext(
            bikeAllRides = bikeAllRides,
            bikeMainRides = bikeMainRides,
            explicitHkRides = explicitHkRides,
        )
    }

    public fun buildBikeContext(
        bikeAllRides: List<Ride>,
        bikeMainRides: List<Ride>,
        explicitHkRides: List<Ride>,
    ): BikeHealthKitMileageContext {
        val bikeHkRides = mergeDistinctHealthKitRides(
            bikeAllRides = bikeAllRides,
            explicitHkRides = explicitHkRides,
        )
        val supersededMainRides = findSupersededMainRides(
            bikeAllRides = bikeAllRides,
            bikeMainRides = bikeMainRides,
        )
        return BikeHealthKitMileageContext(
            bikeAllRides = bikeAllRides,
            bikeMainRides = bikeMainRides,
            bikeHkRides = bikeHkRides,
            supersededMainRides = supersededMainRides,
        )
    }

    public fun mergeDistinctHealthKitRides(
        bikeAllRides: List<Ride>,
        explicitHkRides: List<Ride>,
    ): List<Ride> {
        val byId = LinkedHashMap<UuidV7, Ride>()
        for (ride in bikeAllRides) {
            if (ride.provenance.sourceProvider.isHealthKit) {
                byId[ride.id] = ride
            }
        }
        for (ride in explicitHkRides) {
            if (ride.provenance.sourceProvider.isHealthKit && ride.id !in byId) {
                byId[ride.id] = ride
            }
        }
        return byId.values.toList()
    }

    public fun findSupersededMainRides(
        bikeAllRides: List<Ride>,
        bikeMainRides: List<Ride>,
    ): List<Ride> {
        if (bikeMainRides.isEmpty()) return emptyList()
        val visibleIds = bikeAllRides.mapTo(HashSet()) { it.id }
        return bikeMainRides.filter { it.id !in visibleIds }
    }

    public fun computeNetHealthKitDistanceAfterServiceMeters(
        lastServicedAtMs: Long?,
        bikeHkRides: List<Ride>,
        supersededMainRides: List<Ride> = emptyList(),
    ): Double {
        if (bikeHkRides.isEmpty()) return 0.0
        val netByHkRideId = computeNetExtraHealthKitMetersByRideId(bikeHkRides, supersededMainRides)
        var total = 0.0
        for (hkRide in bikeHkRides) {
            if (lastServicedAtMs != null && hkRide.endedAtMs <= lastServicedAtMs) continue
            total += netByHkRideId[hkRide.id] ?: 0.0
        }
        return total
    }

    public fun computeNetHealthKitDistanceAtOrBeforeServiceMeters(
        lastServicedAtMs: Long?,
        bikeHkRides: List<Ride>,
        supersededMainRides: List<Ride> = emptyList(),
    ): Double {
        if (lastServicedAtMs == null || bikeHkRides.isEmpty()) return 0.0
        val netByHkRideId = computeNetExtraHealthKitMetersByRideId(bikeHkRides, supersededMainRides)
        var total = 0.0
        for (hkRide in bikeHkRides) {
            if (hkRide.endedAtMs <= lastServicedAtMs) {
                total += netByHkRideId[hkRide.id] ?: 0.0
            }
        }
        return total
    }

    // INVARIANT: Apple 5.1.3 & v2.1->v2.2 migration — legacy v2.1 schedules (without a v2.2 MaintenanceScheduleMeta
    // baseline createdAtMs > 0) stored displayedDistanceMeters (including pre-service HealthKit rides) in
    // lastServicedOdometerMeters. Compensate pre-service net HealthKit contribution strictly in memory so upgraded
    // v2.1 bikes never freeze wear at 0% while keeping main.sqlite 100% HealthKit-free.
    public fun computeEffectiveDistanceSinceServiceMeters(
        schedule: MaintenanceSchedule,
        meta: MaintenanceScheduleMeta?,
        backupEligibleBikeOdometerMeters: Double,
        bikeHkRides: List<Ride>,
        supersededMainRides: List<Ride> = emptyList(),
    ): Double {
        val hasV22BackupEligibleBaseline = meta != null && meta.createdAtMs > 0L
        // INVARIANT: When a v2.2 component is created with alreadyUsedKm + alreadyElapsedDays, historical HealthKit rides
        // before meta.createdAtMs are already represented in alreadyUsedKm; only count HealthKit rides strictly after
        // maxOf(schedule.lastServicedAtMs, meta.createdAtMs), while preserving schedule.lastServicedAtMs for day-wear.
        val postServiceHkCutoffMs: Long? = if (hasV22BackupEligibleBaseline) {
            maxOf(schedule.lastServicedAtMs ?: 0L, meta!!.createdAtMs)
        } else {
            schedule.lastServicedAtMs
        }
        val postServiceNetHk = computeNetHealthKitDistanceAfterServiceMeters(
            lastServicedAtMs = postServiceHkCutoffMs,
            bikeHkRides = bikeHkRides,
            supersededMainRides = supersededMainRides,
        )
        val legacyPreServiceHkInflation = if (!hasV22BackupEligibleBaseline && schedule.lastServicedOdometerMeters > 0.0) {
            val preServiceNetHk = computeNetHealthKitDistanceAtOrBeforeServiceMeters(
                lastServicedAtMs = schedule.lastServicedAtMs,
                bikeHkRides = bikeHkRides,
                supersededMainRides = supersededMainRides,
            )
            minOf(schedule.lastServicedOdometerMeters, preServiceNetHk)
        } else {
            0.0
        }
        val adjustedLastServicedBackupOdometer = schedule.lastServicedOdometerMeters - legacyPreServiceHkInflation
        return MaintenanceRemainingCalculator.computeEffectiveDistanceSinceService(
            backupEligibleBikeOdometerMeters = backupEligibleBikeOdometerMeters,
            lastServicedBackupEligibleOdometerMeters = adjustedLastServicedBackupOdometer,
            localHealthKitDistanceAfterLastServiceMeters = postServiceNetHk,
        )
    }

    private fun computeNetExtraHealthKitMetersByRideId(
        bikeHkRides: List<Ride>,
        supersededMainRides: List<Ride>,
    ): Map<UuidV7, Double> {
        if (bikeHkRides.isEmpty()) return emptyMap()
        val remainingSupersededCredits = DoubleArray(supersededMainRides.size) { idx ->
            supersededMainRides[idx].distanceMeters.coerceAtLeast(0.0)
        }
        val result = LinkedHashMap<UuidV7, Double>(bikeHkRides.size)
        for (hkRide in bikeHkRides) {
            var netHk = hkRide.distanceMeters.coerceAtLeast(0.0)
            if (supersededMainRides.isNotEmpty() && netHk > 0.0) {
                val candidateIndices = supersededMainRides.indices
                    .filter { idx ->
                        remainingSupersededCredits[idx] > 0.0 &&
                            abs(supersededMainRides[idx].startedAtMs - hkRide.startedAtMs) <= DEDUP_WINDOW_MS
                    }
                    .sortedBy { idx -> abs(supersededMainRides[idx].startedAtMs - hkRide.startedAtMs) }
                for (idx in candidateIndices) {
                    if (netHk <= 0.0) break
                    val credit = minOf(netHk, remainingSupersededCredits[idx])
                    netHk -= credit
                    remainingSupersededCredits[idx] -= credit
                }
            }
            result[hkRide.id] = netHk.coerceAtLeast(0.0)
        }
        return result
    }
}
