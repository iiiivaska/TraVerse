package com.traverse.domain.garage

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import kotlin.math.roundToLong

data class MaintenanceAlertCandidate(
    val schedule: MaintenanceSchedule,
    val preset: MaintenanceComponentPreset = MaintenanceComponentPreset.inferFromComponentName(schedule.componentName),
    val lastAlertedCycleToken: String? = null,
    val effectiveDistanceSinceServiceMeters: Double,
) {
    init {
        require(effectiveDistanceSinceServiceMeters.isFinite() && effectiveDistanceSinceServiceMeters >= 0.0) {
            "effectiveDistanceSinceServiceMeters must be finite and non-negative"
        }
    }

    // INVARIANT: ADR-006 §5.2 — redact bike/component/odometer state in logs.
    override fun toString(): String = "MaintenanceAlertCandidate(<redacted>)"
}

data class MaintenanceAlertTrigger(
    val schedule: MaintenanceSchedule,
    val preset: MaintenanceComponentPreset,
    val status: MaintenanceRemainingStatus,
    val cycleToken: String,
) {
    // INVARIANT: ADR-006 §5.2 — redact component names and odometer tokens in logs.
    override fun toString(): String = "MaintenanceAlertTrigger(<redacted>)"
}

data class MaintenanceAlertBatch(
    val bikeId: UuidV7,
    val newlyOverdueSchedules: List<MaintenanceAlertTrigger>,
    val cycleTokensToStamp: Map<UuidV7, String>,
) {
    val hasAlerts: Boolean
        get() = newlyOverdueSchedules.isNotEmpty()

    // INVARIANT: ADR-006 §5.2 — expose only count, never bike ID or component details.
    override fun toString(): String = "MaintenanceAlertBatch(count=${newlyOverdueSchedules.size})"
}

object MaintenanceAlertEvaluator {
    fun cycleToken(
        lastServicedAtMs: Long?,
        lastServicedOdometerMeters: Double,
    ): String {
        require(lastServicedOdometerMeters.isFinite()) {
            "lastServicedOdometerMeters must be finite"
        }
        val decimeters = (lastServicedOdometerMeters * 10.0).roundToLong()
        return "${lastServicedAtMs ?: 0L}:$decimeters"
    }

    fun cycleToken(schedule: MaintenanceSchedule): String =
        cycleToken(schedule.lastServicedAtMs, schedule.lastServicedOdometerMeters)

    fun evaluateBike(
        bikeId: UuidV7,
        candidates: List<MaintenanceAlertCandidate>,
        nowEpochMs: Long,
        isActiveRideInProgress: Boolean,
    ): MaintenanceAlertBatch {
        if (isActiveRideInProgress) {
            return MaintenanceAlertBatch(
                bikeId = bikeId,
                newlyOverdueSchedules = emptyList(),
                cycleTokensToStamp = emptyMap(),
            )
        }

        val triggersById = linkedMapOf<UuidV7, MaintenanceAlertTrigger>()
        for (candidate in candidates) {
            if (candidate.schedule.bikeId != bikeId) continue
            val status = MaintenanceRemainingCalculator.evaluate(
                schedule = candidate.schedule,
                effectiveDistanceSinceServiceMeters = candidate.effectiveDistanceSinceServiceMeters,
                nowEpochMs = nowEpochMs,
            )
            if (status.bindingWearFraction < 1.0) continue

            val token = cycleToken(candidate.schedule)
            if (candidate.lastAlertedCycleToken == token) continue

            val existing = triggersById[candidate.schedule.id]
            if (existing == null || status.bindingWearFraction > existing.status.bindingWearFraction) {
                triggersById[candidate.schedule.id] = MaintenanceAlertTrigger(
                    schedule = candidate.schedule,
                    preset = candidate.preset,
                    status = status,
                    cycleToken = token,
                )
            }
        }

        val sortedTriggers = triggersById.values.sortedWith(
            compareByDescending<MaintenanceAlertTrigger> { it.status.bindingWearFraction }
                .thenBy { it.schedule.id },
        )
        val tokensToStamp = LinkedHashMap<UuidV7, String>(sortedTriggers.size)
        for (trigger in sortedTriggers) {
            tokensToStamp[trigger.schedule.id] = trigger.cycleToken
        }

        return MaintenanceAlertBatch(
            bikeId = bikeId,
            newlyOverdueSchedules = sortedTriggers,
            cycleTokensToStamp = tokensToStamp,
        )
    }

    fun formatCoalescedBannerRu(
        bikeName: String?,
        triggers: List<MaintenanceAlertTrigger>,
    ): String? {
        if (triggers.isEmpty()) return null
        val firstComponent = triggers.first().schedule.componentName.trim()
        val trimmedBike = bikeName?.trim()?.takeIf { it.isNotEmpty() }
        val extraCount = triggers.size - 1
        return if (extraCount == 0) {
            if (trimmedBike != null) {
                "$trimmedBike: пора обслужить $firstComponent"
            } else {
                "Пора обслужить: $firstComponent"
            }
        } else {
            val plural = pluralComponentsRu(extraCount)
            if (trimmedBike != null) {
                "$trimmedBike: пора обслужить $firstComponent и ещё $extraCount $plural"
            } else {
                "Пора обслужить: $firstComponent и ещё $extraCount $plural"
            }
        }
    }

    private fun pluralComponentsRu(count: Int): String {
        val mod100 = count % 100
        val mod10 = count % 10
        return when {
            mod100 in 11..14 -> "компонентов"
            mod10 == 1 -> "компонент"
            mod10 in 2..4 -> "компонента"
            else -> "компонентов"
        }
    }
}
