package com.traverse.presentation.garage

import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.garage.MaintenanceServiceUndoSnapshot
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.StoragePort
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public data class MaintenanceScheduleMeta(
    val scheduleId: UuidV7,
    val presetKind: MaintenanceComponentPreset = MaintenanceComponentPreset.CUSTOM,
    val notes: String? = null,
    val lastAlertedCycleToken: String? = null,
    val createdAtMs: Long = 0L,
) {
    init {
        require(createdAtMs >= 0L) { "createdAtMs must be >= 0" }
    }

    // INVARIANT: ADR-006 §5.2 — never leak schedule notes or cycle tokens in logs.
    override fun toString(): String = "MaintenanceScheduleMeta(<redacted>)"
}

public interface SmartGaragePort {
    public suspend fun upsertScheduleMeta(meta: MaintenanceScheduleMeta)

    public suspend fun getScheduleMeta(scheduleId: UuidV7): MaintenanceScheduleMeta?

    public suspend fun listAllScheduleMeta(): List<MaintenanceScheduleMeta>

    public suspend fun listScheduleMetaForBike(bikeId: UuidV7): List<MaintenanceScheduleMeta>

    public suspend fun deleteScheduleMeta(scheduleId: UuidV7): Boolean

    public suspend fun stampAlertCycleTokens(tokensByScheduleId: Map<UuidV7, String>)

    public suspend fun recordServiceAndHistory(
        entry: MaintenanceHistoryEntry,
        newAlertCycleToken: String? = null,
        scheduleStore: MaintenanceScheduleStore? = null,
    ): MaintenanceHistoryEntry

    public suspend fun undoService(
        snapshot: MaintenanceServiceUndoSnapshot,
        scheduleStore: MaintenanceScheduleStore? = null,
    ): Boolean

    public suspend fun listHistoryForBike(bikeId: UuidV7): List<MaintenanceHistoryEntry>

    public suspend fun listAllHistory(): List<MaintenanceHistoryEntry>

    public suspend fun insertHistoryEntry(entry: MaintenanceHistoryEntry)

    public suspend fun updateHistoryNotes(entryId: UuidV7, notes: String?): Boolean

    public suspend fun deleteHistoryEntry(entryId: UuidV7): Boolean

    public suspend fun onScheduleDeleted(scheduleId: UuidV7)

    public suspend fun onBikeDeleted(bikeId: UuidV7, deletedScheduleIds: Collection<UuidV7>)
}

public class InMemorySmartGaragePort : SmartGaragePort {
    private val mutex = Mutex()
    private val metaByScheduleId = LinkedHashMap<UuidV7, MaintenanceScheduleMeta>()
    private val historyById = LinkedHashMap<UuidV7, MaintenanceHistoryEntry>()

    override suspend fun upsertScheduleMeta(meta: MaintenanceScheduleMeta): Unit = mutex.withLock {
        metaByScheduleId[meta.scheduleId] = meta
    }

    override suspend fun getScheduleMeta(scheduleId: UuidV7): MaintenanceScheduleMeta? = mutex.withLock {
        metaByScheduleId[scheduleId]
    }

    override suspend fun listAllScheduleMeta(): List<MaintenanceScheduleMeta> = mutex.withLock {
        metaByScheduleId.values.toList()
    }

    override suspend fun listScheduleMetaForBike(bikeId: UuidV7): List<MaintenanceScheduleMeta> = mutex.withLock {
        metaByScheduleId.values.toList()
    }

    override suspend fun deleteScheduleMeta(scheduleId: UuidV7): Boolean = mutex.withLock {
        metaByScheduleId.remove(scheduleId) != null
    }

    override suspend fun stampAlertCycleTokens(tokensByScheduleId: Map<UuidV7, String>): Unit = mutex.withLock {
        for ((scheduleId, token) in tokensByScheduleId) {
            val existing = metaByScheduleId[scheduleId]
            metaByScheduleId[scheduleId] = if (existing != null) {
                existing.copy(lastAlertedCycleToken = token)
            } else {
                MaintenanceScheduleMeta(
                    scheduleId = scheduleId,
                    presetKind = MaintenanceComponentPreset.CUSTOM,
                    lastAlertedCycleToken = token,
                )
            }
        }
    }

    override suspend fun recordServiceAndHistory(
        entry: MaintenanceHistoryEntry,
        newAlertCycleToken: String?,
        scheduleStore: MaintenanceScheduleStore?,
    ): MaintenanceHistoryEntry {
        val scheduleId = requireNotNull(entry.scheduleId) { "Service history entry requires scheduleId" }
        if (scheduleStore != null) {
            val current = scheduleStore.getAll().firstOrNull { it.id == scheduleId }
                ?: throw IllegalArgumentException("MaintenanceSchedule not found")
            require(current.bikeId == entry.bikeId) { "MaintenanceSchedule bikeId mismatch" }
            scheduleStore.save(
                current.copy(
                    lastServicedAtMs = entry.servicedAtMs,
                    lastServicedOdometerMeters = entry.odometerMeters,
                ),
            )
        }
        mutex.withLock {
            historyById[entry.id] = entry
            val existingMeta = metaByScheduleId[scheduleId]
            if (existingMeta != null) {
                metaByScheduleId[scheduleId] = existingMeta.copy(lastAlertedCycleToken = newAlertCycleToken)
            } else if (newAlertCycleToken != null) {
                metaByScheduleId[scheduleId] = MaintenanceScheduleMeta(
                    scheduleId = scheduleId,
                    presetKind = entry.presetKind,
                    lastAlertedCycleToken = newAlertCycleToken,
                    createdAtMs = entry.servicedAtMs,
                )
            }
        }
        return entry
    }

    override suspend fun undoService(
        snapshot: MaintenanceServiceUndoSnapshot,
        scheduleStore: MaintenanceScheduleStore?,
    ): Boolean {
        val matchedHistory = mutex.withLock {
            val row = historyById[snapshot.historyEntryId] ?: return@withLock null
            if (row.scheduleId != snapshot.scheduleId) return@withLock null
            val latestForSchedule = historyById.values
                .filter { it.scheduleId == snapshot.scheduleId }
                .maxWithOrNull(compareBy<MaintenanceHistoryEntry> { it.servicedAtMs }.thenBy { it.id })
            if (latestForSchedule?.id != snapshot.historyEntryId) return@withLock null
            row
        } ?: return false

        if (scheduleStore != null) {
            val current = scheduleStore.getAll().firstOrNull { it.id == snapshot.scheduleId } ?: return false
            if (current.lastServicedAtMs != matchedHistory.servicedAtMs ||
                current.lastServicedOdometerMeters != matchedHistory.odometerMeters
            ) {
                return false
            }
            scheduleStore.save(snapshot.restoreSchedule(current))
        }

        mutex.withLock {
            historyById.remove(snapshot.historyEntryId)
            val existingMeta = metaByScheduleId[snapshot.scheduleId]
            if (existingMeta != null) {
                metaByScheduleId[snapshot.scheduleId] = existingMeta.copy(
                    lastAlertedCycleToken = snapshot.previousLastAlertedCycleToken,
                )
            } else if (snapshot.previousLastAlertedCycleToken != null) {
                metaByScheduleId[snapshot.scheduleId] = MaintenanceScheduleMeta(
                    scheduleId = snapshot.scheduleId,
                    presetKind = MaintenanceComponentPreset.CUSTOM,
                    lastAlertedCycleToken = snapshot.previousLastAlertedCycleToken,
                )
            }
        }
        return true
    }

    override suspend fun listHistoryForBike(bikeId: UuidV7): List<MaintenanceHistoryEntry> = mutex.withLock {
        historyById.values
            .filter { it.bikeId == bikeId }
            .sortedWith(compareByDescending<MaintenanceHistoryEntry> { it.servicedAtMs }.thenByDescending { it.id })
    }

    override suspend fun listAllHistory(): List<MaintenanceHistoryEntry> = mutex.withLock {
        historyById.values
            .sortedWith(compareByDescending<MaintenanceHistoryEntry> { it.servicedAtMs }.thenByDescending { it.id })
    }

    override suspend fun insertHistoryEntry(entry: MaintenanceHistoryEntry): Unit = mutex.withLock {
        historyById[entry.id] = entry
    }

    override suspend fun updateHistoryNotes(entryId: UuidV7, notes: String?): Boolean = mutex.withLock {
        val existing = historyById[entryId] ?: return@withLock false
        historyById[entryId] = existing.copy(notes = notes)
        true
    }

    override suspend fun deleteHistoryEntry(entryId: UuidV7): Boolean = mutex.withLock {
        historyById.remove(entryId) != null
    }

    override suspend fun onScheduleDeleted(scheduleId: UuidV7): Unit = mutex.withLock {
        // INVARIANT: Mirrors SQLDelight ON DELETE CASCADE on maintenance_schedule_meta and ON DELETE SET NULL on maintenance_history.schedule_id.
        metaByScheduleId.remove(scheduleId)
        val matchingIds = historyById.values.filter { it.scheduleId == scheduleId }.map { it.id }
        for (id in matchingIds) {
            val row = historyById[id] ?: continue
            historyById[id] = row.copy(scheduleId = null)
        }
    }

    override suspend fun onBikeDeleted(
        bikeId: UuidV7,
        deletedScheduleIds: Collection<UuidV7>,
    ): Unit = mutex.withLock {
        for (sid in deletedScheduleIds) {
            metaByScheduleId.remove(sid)
        }
        val historyIds = historyById.values.filter { it.bikeId == bikeId }.map { it.id }
        for (hid in historyIds) {
            historyById.remove(hid)
        }
    }

    override fun toString(): String = "InMemorySmartGaragePort(<redacted>)"
}

internal expect fun resolvePlatformSmartGaragePort(storagePort: StoragePort): SmartGaragePort?

internal fun resolveDefaultSmartGaragePort(storagePort: StoragePort): SmartGaragePort =
    (storagePort as? SmartGaragePort)
        ?: resolvePlatformSmartGaragePort(storagePort)
        ?: InMemorySmartGaragePort()
