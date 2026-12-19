package com.traverse.app.di

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.garage.MaintenanceScheduleStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

interface MaintenanceWearController : MaintenanceScheduleStore {
    val wearOffsets: StateFlow<Map<String, BikeWearOffsets>>

    fun getWearOffsets(bikeId: UuidV7): BikeWearOffsets

    fun setWearOffsets(bikeId: UuidV7, offsets: BikeWearOffsets): BikeWearOffsets

    fun setChainWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets

    fun resetChainLubrication(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets

    fun setPadsWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets

    fun resetPadsWear(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets

    fun refreshFromStorage()
}

class SqliteMaintenanceScheduleStore(
    private val storage: StoragePort,
    private val idGenerator: UuidV7Generator,
    private val clock: Clock,
    private val legacyJsonFile: File? = null,
) : MaintenanceWearController {
    private val lock = Any()
    private val _wearOffsets = MutableStateFlow<Map<String, BikeWearOffsets>>(emptyMap())

    override val wearOffsets: StateFlow<Map<String, BikeWearOffsets>> = _wearOffsets.asStateFlow()

    init {
        synchronized(lock) {
            migrateLegacyJsonLocked()
            refreshOffsetsLocked()
        }
    }

    override suspend fun getAll(): List<MaintenanceSchedule> {
        val schedules = storage.getAllMaintenanceSchedules()
        synchronized(lock) {
            _wearOffsets.value = computeOffsetsByBikeId(schedules)
        }
        return schedules
    }

    override suspend fun save(schedule: MaintenanceSchedule) {
        storage.saveMaintenanceSchedule(schedule)
        refreshFromStorage()
    }

    override suspend fun delete(scheduleId: UuidV7): Boolean {
        val removed = storage.deleteMaintenanceSchedule(scheduleId)
        if (removed) {
            refreshFromStorage()
        }
        return removed
    }

    override suspend fun deleteForBike(bikeId: UuidV7) {
        storage.deleteMaintenanceSchedulesForBike(bikeId)
        refreshFromStorage()
    }

    override fun refreshFromStorage() {
        synchronized(lock) {
            refreshOffsetsLocked()
        }
    }

    override fun getWearOffsets(bikeId: UuidV7): BikeWearOffsets = synchronized(lock) {
        _wearOffsets.value[bikeId.value] ?: BikeWearOffsets()
    }

    override fun setWearOffsets(bikeId: UuidV7, offsets: BikeWearOffsets): BikeWearOffsets = synchronized(lock) {
        val normalized = offsets.normalized()
        upsertWearPairLocked(bikeId = bikeId, offsets = normalized, updateChain = true, updatePads = true)
        refreshOffsetsLocked()
        _wearOffsets.value[bikeId.value] ?: normalized
    }

    override fun setChainWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets = synchronized(lock) {
        val current = _wearOffsets.value[bikeId.value] ?: BikeWearOffsets()
        val updatedOffset = BikeWearOffsets.offsetForDesiredWear(
            bikeTotalKm = bikeTotalKm,
            desiredWearFraction = wearFraction,
            limitKm = current.chainLimitKm,
        )
        val updated = current.copy(chainKmOffset = updatedOffset).normalized()
        upsertWearPairLocked(bikeId = bikeId, offsets = updated, updateChain = true, updatePads = false)
        refreshOffsetsLocked()
        _wearOffsets.value[bikeId.value] ?: updated
    }

    override fun resetChainLubrication(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets = synchronized(lock) {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val current = _wearOffsets.value[bikeId.value] ?: BikeWearOffsets()
        val updated = current.copy(chainKmOffset = safeTotal).normalized()
        upsertWearPairLocked(bikeId = bikeId, offsets = updated, updateChain = true, updatePads = false)
        refreshOffsetsLocked()
        _wearOffsets.value[bikeId.value] ?: updated
    }

    override fun setPadsWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets = synchronized(lock) {
        val current = _wearOffsets.value[bikeId.value] ?: BikeWearOffsets()
        val updatedOffset = BikeWearOffsets.offsetForDesiredWear(
            bikeTotalKm = bikeTotalKm,
            desiredWearFraction = wearFraction,
            limitKm = current.padsLimitKm,
        )
        val updated = current.copy(padsKmOffset = updatedOffset).normalized()
        upsertWearPairLocked(bikeId = bikeId, offsets = updated, updateChain = false, updatePads = true)
        refreshOffsetsLocked()
        _wearOffsets.value[bikeId.value] ?: updated
    }

    override fun resetPadsWear(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets = synchronized(lock) {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val current = _wearOffsets.value[bikeId.value] ?: BikeWearOffsets()
        val updated = current.copy(padsKmOffset = safeTotal).normalized()
        upsertWearPairLocked(bikeId = bikeId, offsets = updated, updateChain = false, updatePads = true)
        refreshOffsetsLocked()
        _wearOffsets.value[bikeId.value] ?: updated
    }

    private fun upsertWearPairLocked(
        bikeId: UuidV7,
        offsets: BikeWearOffsets,
        updateChain: Boolean,
        updatePads: Boolean,
    ) {
        runBlocking {
            // INVARIANT: SQLite FK maintenance_schedules(bike_id) -> bikes(id) requires the bike row to exist.
            if (storage.getBikeById(bikeId) == null) return@runBlocking
            val existing = storage.getMaintenanceSchedulesForBike(bikeId)
            val nowMs = clock.nowEpochMs().coerceAtLeast(0L)

            if (updateChain) {
                val existingChain = findChainSchedule(existing)
                val chainSchedule = MaintenanceSchedule(
                    id = existingChain?.id ?: idGenerator.next(),
                    bikeId = bikeId,
                    componentName = existingChain?.componentName ?: CHAIN_COMPONENT_NAME,
                    intervalMeters = offsets.chainLimitKm * 1000.0,
                    intervalDays = existingChain?.intervalDays,
                    lastServicedAtMs = nowMs,
                    lastServicedOdometerMeters = offsets.chainKmOffset * 1000.0,
                )
                storage.saveMaintenanceSchedule(chainSchedule)
            }

            if (updatePads) {
                val existingPads = findPadsSchedule(existing)
                val padsSchedule = MaintenanceSchedule(
                    id = existingPads?.id ?: idGenerator.next(),
                    bikeId = bikeId,
                    componentName = existingPads?.componentName ?: PADS_COMPONENT_NAME,
                    intervalMeters = offsets.padsLimitKm * 1000.0,
                    intervalDays = existingPads?.intervalDays,
                    lastServicedAtMs = nowMs,
                    lastServicedOdometerMeters = offsets.padsKmOffset * 1000.0,
                )
                storage.saveMaintenanceSchedule(padsSchedule)
            }
        }
    }

    private fun refreshOffsetsLocked() {
        val schedules = runBlocking { storage.getAllMaintenanceSchedules() }
        _wearOffsets.value = computeOffsetsByBikeId(schedules)
    }

    private fun migrateLegacyJsonLocked() {
        val sourceFile = legacyJsonFile ?: return
        val sentinelFile = migratedSentinelFor(sourceFile)
        if (!sourceFile.isFile || sentinelFile.exists()) return

        val root = runCatching {
            MIGRATION_JSON.parseToJsonElement(sourceFile.readText(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return

        runBlocking {
            val existingBikeIds = storage.getAllBikes().mapTo(HashSet()) { it.id }
            val existingSchedules = storage.getAllMaintenanceSchedules()
            val existingScheduleIds = existingSchedules.mapTo(HashSet()) { it.id }
            val schedulesByBike = existingSchedules.groupBy { it.bikeId }.mapValues { it.value.toMutableList() }.toMutableMap()
            val nowMs = clock.nowEpochMs().coerceAtLeast(0L)

            val rawSchedules = root["schedules"] as? JsonArray
            rawSchedules?.forEach { elem ->
                val parsed = runCatching {
                    MIGRATION_JSON.decodeFromJsonElement(MaintenanceSchedule.serializer(), elem)
                }.getOrNull() ?: return@forEach
                if (parsed.bikeId !in existingBikeIds) return@forEach
                if (parsed.id in existingScheduleIds) return@forEach
                storage.saveMaintenanceSchedule(parsed)
                existingScheduleIds.add(parsed.id)
                schedulesByBike.getOrPut(parsed.bikeId) { mutableListOf() }.add(parsed)
            }

            val rawOffsets = root["wearOffsetsByBikeId"] as? JsonObject
            rawOffsets?.forEach { (bikeIdRaw, elem) ->
                val bikeId = runCatching { UuidV7(bikeIdRaw) }.getOrNull() ?: return@forEach
                if (bikeId !in existingBikeIds) return@forEach
                val obj = elem as? JsonObject ?: return@forEach
                val offsets = BikeWearOffsets(
                    chainKmOffset = (obj["chainKmOffset"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    chainLimitKm = (obj["chainLimitKm"] as? JsonPrimitive)?.doubleOrNull
                        ?: BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM,
                    padsKmOffset = (obj["padsKmOffset"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    padsLimitKm = (obj["padsLimitKm"] as? JsonPrimitive)?.doubleOrNull
                        ?: BikeWearOffsets.DEFAULT_PADS_LIMIT_KM,
                ).normalized()

                val bikeSchedules = schedulesByBike.getOrPut(bikeId) { mutableListOf() }
                if (findChainSchedule(bikeSchedules) == null) {
                    val chainRow = MaintenanceSchedule(
                        id = idGenerator.next(),
                        bikeId = bikeId,
                        componentName = CHAIN_COMPONENT_NAME,
                        intervalMeters = offsets.chainLimitKm * 1000.0,
                        intervalDays = null,
                        lastServicedAtMs = nowMs,
                        lastServicedOdometerMeters = offsets.chainKmOffset * 1000.0,
                    )
                    storage.saveMaintenanceSchedule(chainRow)
                    bikeSchedules.add(chainRow)
                }
                if (findPadsSchedule(bikeSchedules) == null) {
                    val padsRow = MaintenanceSchedule(
                        id = idGenerator.next(),
                        bikeId = bikeId,
                        componentName = PADS_COMPONENT_NAME,
                        intervalMeters = offsets.padsLimitKm * 1000.0,
                        intervalDays = null,
                        lastServicedAtMs = nowMs,
                        lastServicedOdometerMeters = offsets.padsKmOffset * 1000.0,
                    )
                    storage.saveMaintenanceSchedule(padsRow)
                    bikeSchedules.add(padsRow)
                }
            }
        }

        moveFileToSentinel(sourceFile, sentinelFile)
    }

    private fun moveFileToSentinel(sourceFile: File, sentinelFile: File) {
        try {
            Files.move(
                sourceFile.toPath(),
                sentinelFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: UnsupportedOperationException) {
            runCatching {
                Files.move(sourceFile.toPath(), sentinelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: AtomicMoveNotSupportedException) {
            runCatching {
                Files.move(sourceFile.toPath(), sentinelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    companion object {
        const val CHAIN_COMPONENT_NAME: String = "Смазка цепи"
        const val PADS_COMPONENT_NAME: String = "Плановое ТО / Колодки"

        private val MIGRATION_JSON: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        fun migratedSentinelFor(legacyFile: File): File =
            File(legacyFile.parentFile, "${legacyFile.name}.migrated")

        internal fun findChainSchedule(schedules: List<MaintenanceSchedule>): MaintenanceSchedule? =
            schedules.firstOrNull { it.componentName.equals(CHAIN_COMPONENT_NAME, ignoreCase = true) }
                ?: schedules.firstOrNull {
                    val lower = it.componentName.lowercase()
                    "цеп" in lower || "chain" in lower
                }

        internal fun findPadsSchedule(schedules: List<MaintenanceSchedule>): MaintenanceSchedule? =
            schedules.firstOrNull { it.componentName.equals(PADS_COMPONENT_NAME, ignoreCase = true) }
                ?: schedules.firstOrNull {
                    val lower = it.componentName.lowercase()
                    "колод" in lower || "pad" in lower || "плановое то" in lower || "brake" in lower
                }

        internal fun computeOffsetsByBikeId(
            schedules: List<MaintenanceSchedule>,
        ): Map<String, BikeWearOffsets> {
            val grouped = schedules.groupBy { it.bikeId }
            val result = LinkedHashMap<String, BikeWearOffsets>(grouped.size)
            for ((bikeId, bikeSchedules) in grouped) {
                val chain = findChainSchedule(bikeSchedules)
                val pads = findPadsSchedule(bikeSchedules)
                val chainLimitKm = chain?.intervalMeters?.div(1000.0) ?: BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM
                val chainOffsetKm = chain?.lastServicedOdometerMeters?.div(1000.0) ?: 0.0
                val padsLimitKm = pads?.intervalMeters?.div(1000.0) ?: BikeWearOffsets.DEFAULT_PADS_LIMIT_KM
                val padsOffsetKm = pads?.lastServicedOdometerMeters?.div(1000.0) ?: 0.0
                result[bikeId.value] = BikeWearOffsets(
                    chainKmOffset = chainOffsetKm,
                    chainLimitKm = chainLimitKm,
                    padsKmOffset = padsOffsetKm,
                    padsLimitKm = padsLimitKm,
                ).normalized()
            }
            return result
        }
    }
}
