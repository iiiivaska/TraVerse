package com.traverse.presentation.garage

import com.traverse.domain.garage.MaintenanceComponentPreset
import com.traverse.domain.garage.MaintenanceHistoryEntry
import com.traverse.domain.garage.MaintenanceServiceUndoSnapshot
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.StoragePort
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

// INVARIANT: ADR-001 §4.2 DAG — L3 presentation-core cannot depend on L2 packages:storage at compile time;
// bridge com.traverse.storage.SmartGarageStorage reflectively on JVM/Android so StorageRepository persists
// maintenance_schedule_meta and maintenance_history atomically in main.sqlite.
internal actual fun resolvePlatformSmartGaragePort(storagePort: StoragePort): SmartGaragePort? {
    val loader = storagePort.javaClass.classLoader ?: return null
    val storageInterface = runCatching {
        Class.forName(SMART_GARAGE_STORAGE_CLASS, false, loader)
    }.getOrNull() ?: return null
    if (!storageInterface.isInstance(storagePort)) return null

    val metaClass = runCatching {
        Class.forName(SCHEDULE_META_RECORD_CLASS, false, loader)
    }.getOrNull() ?: return null

    val historyClass = runCatching {
        Class.forName(HISTORY_RECORD_CLASS, false, loader)
    }.getOrNull() ?: return null

    val binding = runCatching {
        SmartGarageReflectionBinding(
            metaCtor = metaClass.getConstructor(
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                java.lang.Long.TYPE,
            ),
            historyCtor = historyClass.getConstructor(
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                java.lang.Long.TYPE,
                java.lang.Double.TYPE,
                String::class.java,
            ),
            upsertMeta = storageInterface.getMethod(
                "upsertMaintenanceScheduleMeta",
                metaClass,
                Continuation::class.java,
            ),
            getMeta = storageInterface.getMethod(
                "getMaintenanceScheduleMeta",
                String::class.java,
                Continuation::class.java,
            ),
            listAllMeta = storageInterface.getMethod(
                "listAllMaintenanceScheduleMeta",
                Continuation::class.java,
            ),
            listMetaForBike = storageInterface.getMethod(
                "listMaintenanceScheduleMetaForBike",
                String::class.java,
                Continuation::class.java,
            ),
            deleteMeta = storageInterface.getMethod(
                "deleteMaintenanceScheduleMeta",
                String::class.java,
                Continuation::class.java,
            ),
            stampAlertCycleTokens = storageInterface.getMethod(
                "stampMaintenanceAlertCycleTokens",
                Map::class.java,
                Continuation::class.java,
            ),
            recordServiceAndHistory = storageInterface.getMethod(
                "recordMaintenanceServiceAndHistory",
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                java.lang.Long.TYPE,
                java.lang.Double.TYPE,
                String::class.java,
                String::class.java,
                Continuation::class.java,
            ),
            undoService = storageInterface.getMethod(
                "undoMaintenanceService",
                String::class.java,
                String::class.java,
                java.lang.Long::class.java,
                java.lang.Double.TYPE,
                String::class.java,
                Continuation::class.java,
            ),
            listHistoryForBike = storageInterface.getMethod(
                "listMaintenanceHistoryForBike",
                String::class.java,
                Continuation::class.java,
            ),
            listAllHistory = storageInterface.getMethod(
                "listAllMaintenanceHistory",
                Continuation::class.java,
            ),
            insertHistory = storageInterface.getMethod(
                "insertMaintenanceHistoryEntry",
                historyClass,
                Continuation::class.java,
            ),
            updateHistoryNotes = storageInterface.getMethod(
                "updateMaintenanceHistoryNotes",
                String::class.java,
                String::class.java,
                Continuation::class.java,
            ),
            deleteHistory = storageInterface.getMethod(
                "deleteMaintenanceHistoryEntry",
                String::class.java,
                Continuation::class.java,
            ),
            metaGetScheduleId = metaClass.getMethod("getScheduleId"),
            metaGetPresetKind = metaClass.getMethod("getPresetKind"),
            metaGetNotes = metaClass.getMethod("getNotes"),
            metaGetLastAlertedCycleToken = metaClass.getMethod("getLastAlertedCycleToken"),
            metaGetCreatedAtMs = metaClass.getMethod("getCreatedAtMs"),
            histGetId = historyClass.getMethod("getId"),
            histGetBikeId = historyClass.getMethod("getBikeId"),
            histGetScheduleId = historyClass.getMethod("getScheduleId"),
            histGetComponentName = historyClass.getMethod("getComponentName"),
            histGetPresetKind = historyClass.getMethod("getPresetKind"),
            histGetActionLabel = historyClass.getMethod("getActionLabel"),
            histGetServicedAtMs = historyClass.getMethod("getServicedAtMs"),
            histGetOdometerMeters = historyClass.getMethod("getOdometerMeters"),
            histGetNotes = historyClass.getMethod("getNotes"),
        )
    }.getOrNull() ?: return null

    return JvmStorageSmartGarageAdapter(target = storagePort, binding = binding)
}

private const val SMART_GARAGE_STORAGE_CLASS: String = "com.traverse.storage.SmartGarageStorage"
private const val SCHEDULE_META_RECORD_CLASS: String = "com.traverse.storage.MaintenanceScheduleMetaRecord"
private const val HISTORY_RECORD_CLASS: String = "com.traverse.storage.MaintenanceHistoryRecord"

private class SmartGarageReflectionBinding(
    val metaCtor: Constructor<*>,
    val historyCtor: Constructor<*>,
    val upsertMeta: Method,
    val getMeta: Method,
    val listAllMeta: Method,
    val listMetaForBike: Method,
    val deleteMeta: Method,
    val stampAlertCycleTokens: Method,
    val recordServiceAndHistory: Method,
    val undoService: Method,
    val listHistoryForBike: Method,
    val listAllHistory: Method,
    val insertHistory: Method,
    val updateHistoryNotes: Method,
    val deleteHistory: Method,
    val metaGetScheduleId: Method,
    val metaGetPresetKind: Method,
    val metaGetNotes: Method,
    val metaGetLastAlertedCycleToken: Method,
    val metaGetCreatedAtMs: Method,
    val histGetId: Method,
    val histGetBikeId: Method,
    val histGetScheduleId: Method,
    val histGetComponentName: Method,
    val histGetPresetKind: Method,
    val histGetActionLabel: Method,
    val histGetServicedAtMs: Method,
    val histGetOdometerMeters: Method,
    val histGetNotes: Method,
)

private class JvmStorageSmartGarageAdapter(
    private val target: StoragePort,
    private val binding: SmartGarageReflectionBinding,
) : SmartGaragePort {

    override suspend fun upsertScheduleMeta(meta: MaintenanceScheduleMeta) {
        val rec = toMetaRecord(meta)
        invokeSuspend(binding.upsertMeta, rec)
    }

    override suspend fun getScheduleMeta(scheduleId: UuidV7): MaintenanceScheduleMeta? {
        val raw = invokeSuspend(binding.getMeta, scheduleId.value) ?: return null
        return toDomainMeta(raw)
    }

    override suspend fun listAllScheduleMeta(): List<MaintenanceScheduleMeta> {
        val raw = invokeSuspend(binding.listAllMeta) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.let(::toDomainMeta) }
    }

    override suspend fun listScheduleMetaForBike(bikeId: UuidV7): List<MaintenanceScheduleMeta> {
        val raw = invokeSuspend(binding.listMetaForBike, bikeId.value) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.let(::toDomainMeta) }
    }

    override suspend fun deleteScheduleMeta(scheduleId: UuidV7): Boolean =
        invokeSuspend(binding.deleteMeta, scheduleId.value) as? Boolean ?: false

    override suspend fun stampAlertCycleTokens(tokensByScheduleId: Map<UuidV7, String>) {
        if (tokensByScheduleId.isEmpty()) return
        val rawMap = LinkedHashMap<String, String>(tokensByScheduleId.size)
        for ((id, token) in tokensByScheduleId) {
            rawMap[id.value] = token
        }
        invokeSuspend(binding.stampAlertCycleTokens, rawMap)
    }

    override suspend fun recordServiceAndHistory(
        entry: MaintenanceHistoryEntry,
        newAlertCycleToken: String?,
        scheduleStore: MaintenanceScheduleStore?,
    ): MaintenanceHistoryEntry {
        val scheduleId = requireNotNull(entry.scheduleId) { "Service history entry requires scheduleId" }
        // If a standalone in-memory scheduleStore was paired with StorageRepository in a unit test, ensure main.sqlite has the schedule row first.
        if (scheduleStore is InMemoryMaintenanceScheduleStore) {
            val inMem = scheduleStore.getAll().firstOrNull { it.id == scheduleId }
            if (inMem != null && target.getMaintenanceSchedulesForBike(entry.bikeId).none { it.id == scheduleId }) {
                target.saveMaintenanceSchedule(inMem)
            }
        }
        val rawRecord = invokeSuspend(
            binding.recordServiceAndHistory,
            entry.id.value,
            entry.bikeId.value,
            scheduleId.value,
            entry.componentName,
            entry.presetKind.name,
            entry.actionLabel,
            entry.servicedAtMs,
            entry.odometerMeters,
            entry.notes,
            newAlertCycleToken,
        )
        if (scheduleStore is InMemoryMaintenanceScheduleStore) {
            val current = scheduleStore.getAll().firstOrNull { it.id == scheduleId }
            if (current != null) {
                scheduleStore.save(
                    current.copy(
                        lastServicedAtMs = entry.servicedAtMs,
                        lastServicedOdometerMeters = entry.odometerMeters,
                    ),
                )
            }
        }
        return rawRecord?.let(::toDomainHistory) ?: entry
    }

    override suspend fun undoService(
        snapshot: MaintenanceServiceUndoSnapshot,
        scheduleStore: MaintenanceScheduleStore?,
    ): Boolean {
        val ok = invokeSuspend(
            binding.undoService,
            snapshot.historyEntryId.value,
            snapshot.scheduleId.value,
            snapshot.previousLastServicedAtMs,
            snapshot.previousLastServicedOdometerMeters,
            snapshot.previousLastAlertedCycleToken,
        ) as? Boolean ?: false
        if (ok && scheduleStore is InMemoryMaintenanceScheduleStore) {
            val current = scheduleStore.getAll().firstOrNull { it.id == snapshot.scheduleId }
            if (current != null) {
                scheduleStore.save(snapshot.restoreSchedule(current))
            }
        }
        return ok
    }

    override suspend fun listHistoryForBike(bikeId: UuidV7): List<MaintenanceHistoryEntry> {
        val raw = invokeSuspend(binding.listHistoryForBike, bikeId.value) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.let(::toDomainHistory) }
    }

    override suspend fun listAllHistory(): List<MaintenanceHistoryEntry> {
        val raw = invokeSuspend(binding.listAllHistory) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.let(::toDomainHistory) }
    }

    override suspend fun insertHistoryEntry(entry: MaintenanceHistoryEntry) {
        invokeSuspend(binding.insertHistory, toHistoryRecord(entry))
    }

    override suspend fun updateHistoryNotes(entryId: UuidV7, notes: String?): Boolean =
        invokeSuspend(binding.updateHistoryNotes, entryId.value, notes) as? Boolean ?: false

    override suspend fun deleteHistoryEntry(entryId: UuidV7): Boolean =
        invokeSuspend(binding.deleteHistory, entryId.value) as? Boolean ?: false

    override suspend fun onScheduleDeleted(scheduleId: UuidV7) {
        // SQLite FK ON DELETE CASCADE / ON DELETE SET NULL handles main.sqlite when schedule row is deleted;
        // if an in-memory scheduleStore was used, also delete meta explicitly.
        runCatching { deleteScheduleMeta(scheduleId) }
    }

    override suspend fun onBikeDeleted(bikeId: UuidV7, deletedScheduleIds: Collection<UuidV7>) {
        // SQLite FK ON DELETE CASCADE cleans up maintenance_schedules, maintenance_schedule_meta, and maintenance_history.
    }

    override fun toString(): String = "JvmStorageSmartGarageAdapter(<redacted>)"

    private fun toMetaRecord(meta: MaintenanceScheduleMeta): Any = try {
        binding.metaCtor.newInstance(
            meta.scheduleId.value,
            meta.presetKind.name,
            meta.notes,
            meta.lastAlertedCycleToken,
            meta.createdAtMs,
        )
    } catch (e: InvocationTargetException) {
        throw (e.targetException ?: e)
    }

    private fun toHistoryRecord(entry: MaintenanceHistoryEntry): Any = try {
        binding.historyCtor.newInstance(
            entry.id.value,
            entry.bikeId.value,
            entry.scheduleId?.value,
            entry.componentName,
            entry.presetKind.name,
            entry.actionLabel,
            entry.servicedAtMs,
            entry.odometerMeters,
            entry.notes,
        )
    } catch (e: InvocationTargetException) {
        throw (e.targetException ?: e)
    }

    private fun toDomainMeta(record: Any): MaintenanceScheduleMeta? {
        val scheduleIdRaw = binding.metaGetScheduleId.invoke(record) as? String ?: return null
        val scheduleId = UuidV7.parseOrNull(scheduleIdRaw) ?: return null
        val presetRaw = binding.metaGetPresetKind.invoke(record) as? String
        val notes = binding.metaGetNotes.invoke(record) as? String
        val token = binding.metaGetLastAlertedCycleToken.invoke(record) as? String
        val createdAtMs = (binding.metaGetCreatedAtMs.invoke(record) as? Number)?.toLong() ?: 0L
        return MaintenanceScheduleMeta(
            scheduleId = scheduleId,
            presetKind = MaintenanceComponentPreset.fromStorageCodeOrDefault(presetRaw),
            notes = notes,
            lastAlertedCycleToken = token,
            createdAtMs = createdAtMs.coerceAtLeast(0L),
        )
    }

    private fun toDomainHistory(record: Any): MaintenanceHistoryEntry? {
        val idRaw = binding.histGetId.invoke(record) as? String ?: return null
        val id = UuidV7.parseOrNull(idRaw) ?: return null
        val bikeIdRaw = binding.histGetBikeId.invoke(record) as? String ?: return null
        val bikeId = UuidV7.parseOrNull(bikeIdRaw) ?: return null
        val scheduleIdRaw = binding.histGetScheduleId.invoke(record) as? String
        val scheduleId = scheduleIdRaw?.let(UuidV7::parseOrNull)
        val componentName = binding.histGetComponentName.invoke(record) as? String ?: return null
        val presetRaw = binding.histGetPresetKind.invoke(record) as? String
        val actionLabel = binding.histGetActionLabel.invoke(record) as? String ?: return null
        val servicedAtMs = (binding.histGetServicedAtMs.invoke(record) as? Number)?.toLong() ?: 0L
        val odometerMeters = (binding.histGetOdometerMeters.invoke(record) as? Number)?.toDouble() ?: 0.0
        val notes = binding.histGetNotes.invoke(record) as? String
        return runCatching {
            MaintenanceHistoryEntry(
                id = id,
                bikeId = bikeId,
                scheduleId = scheduleId,
                componentName = componentName,
                presetKind = MaintenanceComponentPreset.fromStorageCodeOrDefault(presetRaw),
                actionLabel = actionLabel,
                servicedAtMs = servicedAtMs,
                odometerMeters = odometerMeters,
                notes = notes,
            )
        }.getOrNull()
    }

    private suspend fun invokeSuspend(method: Method, vararg args: Any?): Any? =
        suspendCoroutineUninterceptedOrReturn { cont ->
            try {
                val fullArgs = arrayOfNulls<Any?>(args.size + 1)
                for (i in args.indices) {
                    fullArgs[i] = args[i]
                }
                fullArgs[args.size] = cont
                method.invoke(target, *fullArgs)
            } catch (e: InvocationTargetException) {
                throw (e.targetException ?: e)
            }
        }
}
