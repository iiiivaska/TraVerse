package com.traverse.storage

// Test-only mirror of packages/storage SmartGarageRecords bytecode contract
// (isolated to :packages:presentation-core:jvmTest because L3 -> L1 DAG forbids depending on :packages:storage).
data class MaintenanceScheduleMetaRecord(
    val scheduleId: String,
    val presetKind: String = "CUSTOM",
    val notes: String? = null,
    val lastAlertedCycleToken: String? = null,
    val createdAtMs: Long = 0L,
)

data class MaintenanceHistoryRecord(
    val id: String,
    val bikeId: String,
    val scheduleId: String? = null,
    val componentName: String,
    val presetKind: String = "CUSTOM",
    val actionLabel: String,
    val servicedAtMs: Long,
    val odometerMeters: Double,
    val notes: String? = null,
)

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
        presetKind: String = "CUSTOM",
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
