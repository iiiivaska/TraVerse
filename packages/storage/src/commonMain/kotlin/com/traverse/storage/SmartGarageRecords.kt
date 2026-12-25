package com.traverse.storage

import kotlinx.serialization.Serializable

/**
 * Extended metadata for a [com.traverse.domain.model.MaintenanceSchedule] stored strictly in
 * `main.sqlite` (`maintenance_schedule_meta`).
 *
 * INVARIANT (Apple 5.1.3 / ADR-003): never stores or accepts `APPLE_HEALTHKIT` provenance.
 * INVARIANT (ADR-006): `toString()` redacts `notes`, `scheduleId`, and `lastAlertedCycleToken`.
 */
@Serializable
data class MaintenanceScheduleMetaRecord(
    val scheduleId: String,
    val presetKind: String = DEFAULT_PRESET_KIND,
    val notes: String? = null,
    val lastAlertedCycleToken: String? = null,
    val createdAtMs: Long = 0L,
) {
    init {
        require(scheduleId.isNotBlank()) { "MaintenanceScheduleMetaRecord.scheduleId must not be blank" }
        require(presetKind.isNotBlank()) { "MaintenanceScheduleMetaRecord.presetKind must not be blank" }
        require(!SavedRouteRecord.isForbiddenHealthKitSource(presetKind)) {
            "Apple 5.1.3 violation: MaintenanceScheduleMetaRecord cannot carry APPLE_HEALTHKIT provenance"
        }
        require(createdAtMs >= 0L) { "MaintenanceScheduleMetaRecord.createdAtMs must be >= 0" }
    }

    override fun toString(): String = "MaintenanceScheduleMetaRecord(<redacted>)"

    companion object {
        const val DEFAULT_PRESET_KIND: String = "CUSTOM"
    }
}

/**
 * Service history entry stored strictly in `main.sqlite` (`maintenance_history`).
 *
 * INVARIANT (Apple 5.1.3 / ADR-003): `odometerMeters` records backup-eligible non-HealthKit
 * odometer only; never stores or accepts `APPLE_HEALTHKIT` provenance.
 * INVARIANT (ADR-006): `toString()` redacts `notes`, `bikeId`, `scheduleId`, and `componentName`.
 */
@Serializable
data class MaintenanceHistoryRecord(
    val id: String,
    val bikeId: String,
    val scheduleId: String? = null,
    val componentName: String,
    val presetKind: String = MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND,
    val actionLabel: String,
    val servicedAtMs: Long,
    val odometerMeters: Double,
    val notes: String? = null,
) {
    init {
        require(id.isNotBlank()) { "MaintenanceHistoryRecord.id must not be blank" }
        require(bikeId.isNotBlank()) { "MaintenanceHistoryRecord.bikeId must not be blank" }
        scheduleId?.let {
            require(it.isNotBlank()) { "MaintenanceHistoryRecord.scheduleId must not be blank when set" }
        }
        require(componentName.isNotBlank()) { "MaintenanceHistoryRecord.componentName must not be blank" }
        require(presetKind.isNotBlank()) { "MaintenanceHistoryRecord.presetKind must not be blank" }
        require(!SavedRouteRecord.isForbiddenHealthKitSource(presetKind)) {
            "Apple 5.1.3 violation: MaintenanceHistoryRecord cannot carry APPLE_HEALTHKIT provenance"
        }
        require(actionLabel.isNotBlank()) { "MaintenanceHistoryRecord.actionLabel must not be blank" }
        require(servicedAtMs >= 0L) { "MaintenanceHistoryRecord.servicedAtMs must be >= 0" }
        require(odometerMeters.isFinite() && odometerMeters >= 0.0) {
            "MaintenanceHistoryRecord.odometerMeters must be finite and >= 0"
        }
    }

    override fun toString(): String = "MaintenanceHistoryRecord(<redacted>)"
}

interface SmartGarageStorage {
    suspend fun upsertMaintenanceScheduleMeta(record: MaintenanceScheduleMetaRecord)

    suspend fun getMaintenanceScheduleMeta(scheduleId: String): MaintenanceScheduleMetaRecord?

    suspend fun listAllMaintenanceScheduleMeta(): List<MaintenanceScheduleMetaRecord>

    suspend fun listMaintenanceScheduleMetaForBike(bikeId: String): List<MaintenanceScheduleMetaRecord>

    suspend fun deleteMaintenanceScheduleMeta(scheduleId: String): Boolean

    suspend fun stampMaintenanceAlertCycleTokens(tokensByScheduleId: Map<String, String>)

    suspend fun recordMaintenanceServiceAndHistory(
        historyEntryId: String,
        bikeId: String,
        scheduleId: String,
        componentName: String,
        presetKind: String = MaintenanceScheduleMetaRecord.DEFAULT_PRESET_KIND,
        actionLabel: String,
        servicedAtMs: Long,
        backupEligibleOdometerMeters: Double,
        notes: String? = null,
        newAlertCycleToken: String? = null,
    ): MaintenanceHistoryRecord

    suspend fun undoMaintenanceService(
        historyEntryId: String,
        scheduleId: String,
        previousServicedAtMs: Long?,
        previousServicedOdometerMeters: Double,
        previousAlertCycleToken: String?,
    ): Boolean

    suspend fun listMaintenanceHistoryForBike(bikeId: String): List<MaintenanceHistoryRecord>

    suspend fun listAllMaintenanceHistory(): List<MaintenanceHistoryRecord>

    suspend fun insertMaintenanceHistoryEntry(record: MaintenanceHistoryRecord)

    suspend fun updateMaintenanceHistoryNotes(entryId: String, notes: String?): Boolean

    suspend fun deleteMaintenanceHistoryEntry(entryId: String): Boolean
}
