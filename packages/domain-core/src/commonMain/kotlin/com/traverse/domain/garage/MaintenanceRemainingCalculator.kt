package com.traverse.domain.garage

import com.traverse.domain.model.MaintenanceSchedule
import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.roundToInt

@Serializable
enum class MaintenanceWearAxis {
    DISTANCE,
    TIME,
    NONE,
}

@Serializable
enum class MaintenanceResourceStatus {
    OK,
    DUE_SOON,
    OVERDUE,
}

@Serializable
data class MaintenanceRemainingStatus(
    val effectiveDistanceSinceServiceMeters: Double,
    val elapsedDaysSinceService: Double?,
    val distanceWearFraction: Double?,
    val timeWearFraction: Double?,
    val bindingWearFraction: Double,
    val bindingAxis: MaintenanceWearAxis,
    val remainingPercent: Int,
    val status: MaintenanceResourceStatus,
    val remainingKm: Double?,
    val remainingDays: Int?,
    val overdueByKm: Double?,
    val overdueByDays: Int?,
) {
    init {
        require(effectiveDistanceSinceServiceMeters.isFinite() && effectiveDistanceSinceServiceMeters >= 0.0) {
            "effectiveDistanceSinceServiceMeters must be finite and non-negative"
        }
        require(bindingWearFraction.isFinite() && bindingWearFraction >= 0.0) {
            "bindingWearFraction must be finite and non-negative"
        }
        require(remainingPercent in 0..100) {
            "remainingPercent must be in 0..100, got $remainingPercent"
        }
    }

    val isThresholdCrossed: Boolean
        get() = bindingWearFraction >= 1.0

    // INVARIANT: ADR-006 §5.2 — redact maintenance distance/time metrics in logs and crash breadcrumbs.
    override fun toString(): String = "MaintenanceRemainingStatus(<redacted>)"
}

object MaintenanceRemainingCalculator {
    const val MILLIS_PER_DAY: Long = 86_400_000L
    const val DUE_SOON_MAX_REMAINING_PERCENT: Int = 40
    const val OVERDUE_MAX_REMAINING_PERCENT: Int = 15

    // INVARIANT: Apple 5.1.3 — keep persisted odometer strictly backup-eligible (non-HealthKit) and add local HealthKit mileage after lastServicedAtMs in memory only.
    fun computeEffectiveDistanceSinceService(
        backupEligibleBikeOdometerMeters: Double,
        lastServicedBackupEligibleOdometerMeters: Double,
        localHealthKitDistanceAfterLastServiceMeters: Double = 0.0,
    ): Double {
        val safeBackupOdometer =
            if (backupEligibleBikeOdometerMeters.isFinite()) backupEligibleBikeOdometerMeters else 0.0
        val safeLastServiced =
            if (lastServicedBackupEligibleOdometerMeters.isFinite()) lastServicedBackupEligibleOdometerMeters else 0.0
        val safeLocalHk =
            if (localHealthKitDistanceAfterLastServiceMeters.isFinite()) {
                localHealthKitDistanceAfterLastServiceMeters.coerceAtLeast(0.0)
            } else {
                0.0
            }
        return (safeBackupOdometer - safeLastServiced).coerceAtLeast(0.0) + safeLocalHk
    }

    fun evaluate(
        schedule: MaintenanceSchedule,
        backupEligibleBikeOdometerMeters: Double,
        localHealthKitDistanceAfterLastServiceMeters: Double,
        nowEpochMs: Long,
    ): MaintenanceRemainingStatus {
        val effectiveDistance = computeEffectiveDistanceSinceService(
            backupEligibleBikeOdometerMeters = backupEligibleBikeOdometerMeters,
            lastServicedBackupEligibleOdometerMeters = schedule.lastServicedOdometerMeters,
            localHealthKitDistanceAfterLastServiceMeters = localHealthKitDistanceAfterLastServiceMeters,
        )
        return evaluate(
            schedule = schedule,
            effectiveDistanceSinceServiceMeters = effectiveDistance,
            nowEpochMs = nowEpochMs,
        )
    }

    fun evaluate(
        schedule: MaintenanceSchedule,
        effectiveDistanceSinceServiceMeters: Double,
        nowEpochMs: Long,
    ): MaintenanceRemainingStatus {
        val safeDistanceMeters = if (effectiveDistanceSinceServiceMeters.isFinite()) {
            effectiveDistanceSinceServiceMeters.coerceAtLeast(0.0)
        } else {
            0.0
        }
        val safeNowMs = nowEpochMs.coerceAtLeast(0L)

        val intervalMeters = schedule.intervalMeters?.takeIf { it.isFinite() && it > 0.0 }
        val distanceWearFraction = intervalMeters?.let { (safeDistanceMeters / it).coerceAtLeast(0.0) }
        val remainingKm = intervalMeters?.let { ((it - safeDistanceMeters).coerceAtLeast(0.0)) / 1_000.0 }
        val overdueByKm = intervalMeters
            ?.takeIf { safeDistanceMeters > it }
            ?.let { (safeDistanceMeters - it) / 1_000.0 }

        val intervalDays = schedule.intervalDays?.takeIf { it > 0 }
        val lastServicedAtMs = schedule.lastServicedAtMs
        val elapsedDaysSinceService = if (lastServicedAtMs != null) {
            (safeNowMs - lastServicedAtMs).coerceAtLeast(0L).toDouble() / MILLIS_PER_DAY.toDouble()
        } else {
            null
        }
        val timeWearFraction = if (intervalDays != null && elapsedDaysSinceService != null) {
            (elapsedDaysSinceService / intervalDays.toDouble()).coerceAtLeast(0.0)
        } else {
            null
        }
        val remainingDays = if (intervalDays != null && elapsedDaysSinceService != null) {
            ceil(intervalDays.toDouble() - elapsedDaysSinceService).toInt().coerceAtLeast(0)
        } else {
            null
        }
        val overdueByDays = if (
            intervalDays != null &&
            elapsedDaysSinceService != null &&
            elapsedDaysSinceService > intervalDays.toDouble()
        ) {
            ceil(elapsedDaysSinceService - intervalDays.toDouble()).toInt().coerceAtLeast(1)
        } else {
            null
        }

        val (bindingWearFraction, bindingAxis) = when {
            distanceWearFraction != null && timeWearFraction != null -> {
                if (timeWearFraction > distanceWearFraction) {
                    timeWearFraction to MaintenanceWearAxis.TIME
                } else {
                    distanceWearFraction to MaintenanceWearAxis.DISTANCE
                }
            }
            distanceWearFraction != null -> distanceWearFraction to MaintenanceWearAxis.DISTANCE
            timeWearFraction != null -> timeWearFraction to MaintenanceWearAxis.TIME
            else -> 0.0 to MaintenanceWearAxis.NONE
        }

        val remainingPercent = ((1.0 - bindingWearFraction) * 100.0).roundToInt().coerceIn(0, 100)
        val status = when {
            remainingPercent <= OVERDUE_MAX_REMAINING_PERCENT || bindingWearFraction >= 1.0 ->
                MaintenanceResourceStatus.OVERDUE
            remainingPercent <= DUE_SOON_MAX_REMAINING_PERCENT ->
                MaintenanceResourceStatus.DUE_SOON
            else -> MaintenanceResourceStatus.OK
        }

        return MaintenanceRemainingStatus(
            effectiveDistanceSinceServiceMeters = safeDistanceMeters,
            elapsedDaysSinceService = elapsedDaysSinceService,
            distanceWearFraction = distanceWearFraction,
            timeWearFraction = timeWearFraction,
            bindingWearFraction = bindingWearFraction,
            bindingAxis = bindingAxis,
            remainingPercent = remainingPercent,
            status = status,
            remainingKm = remainingKm,
            remainingDays = remainingDays,
            overdueByKm = overdueByKm,
            overdueByDays = overdueByDays,
        )
    }
}
