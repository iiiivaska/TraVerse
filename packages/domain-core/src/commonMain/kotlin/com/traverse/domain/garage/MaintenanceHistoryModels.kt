package com.traverse.domain.garage

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import kotlinx.serialization.Serializable

@Serializable
data class MaintenanceHistoryEntry(
    val id: UuidV7,
    val bikeId: UuidV7,
    val scheduleId: UuidV7? = null,
    val componentName: String,
    val presetKind: MaintenanceComponentPreset = MaintenanceComponentPreset.inferFromComponentName(componentName),
    val actionLabel: String,
    val servicedAtMs: Long,
    val odometerMeters: Double,
    val notes: String? = null,
) {
    init {
        require(componentName.isNotBlank()) { "componentName must not be blank" }
        require(actionLabel.isNotBlank()) { "actionLabel must not be blank" }
        require(servicedAtMs >= 0L) { "servicedAtMs must be non-negative" }
        require(odometerMeters.isFinite() && odometerMeters >= 0.0) {
            "odometerMeters must be finite and non-negative"
        }
    }

    // INVARIANT: ADR-006 §5.2 — never leak free-text notes, component names, timestamps, or odometers in logs.
    override fun toString(): String = "MaintenanceHistoryEntry(<redacted>)"
}

@Serializable
data class MaintenanceServiceUndoSnapshot(
    val historyEntryId: UuidV7,
    val scheduleId: UuidV7,
    val previousLastServicedAtMs: Long?,
    val previousLastServicedOdometerMeters: Double,
    val previousLastAlertedCycleToken: String? = null,
    val createdAtMs: Long,
    val undoWindowMs: Long = DEFAULT_UNDO_WINDOW_MS,
) {
    init {
        previousLastServicedAtMs?.let {
            require(it >= 0L) { "previousLastServicedAtMs must be non-negative" }
        }
        require(previousLastServicedOdometerMeters.isFinite()) {
            "previousLastServicedOdometerMeters must be finite"
        }
        require(createdAtMs >= 0L) { "createdAtMs must be non-negative" }
        require(undoWindowMs > 0L) { "undoWindowMs must be positive" }
    }

    fun isUndoAvailable(nowEpochMs: Long): Boolean =
        nowEpochMs >= createdAtMs && (nowEpochMs - createdAtMs) <= undoWindowMs

    fun restoreSchedule(current: MaintenanceSchedule): MaintenanceSchedule {
        require(current.id == scheduleId) {
            "Schedule id mismatch when applying MaintenanceServiceUndoSnapshot"
        }
        return current.copy(
            lastServicedAtMs = previousLastServicedAtMs,
            lastServicedOdometerMeters = previousLastServicedOdometerMeters,
        )
    }

    // INVARIANT: ADR-006 §5.2 — redact previous service timestamps, odometers, and alert tokens.
    override fun toString(): String = "MaintenanceServiceUndoSnapshot(<redacted>)"

    companion object {
        const val DEFAULT_UNDO_WINDOW_MS: Long = 5_000L
    }
}
