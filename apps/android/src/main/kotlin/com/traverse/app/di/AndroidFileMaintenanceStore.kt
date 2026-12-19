package com.traverse.app.di

import com.traverse.domain.model.MaintenanceSchedule
import com.traverse.domain.model.UuidV7
import com.traverse.presentation.garage.MaintenanceScheduleStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class BikeWearOffsets(
    // INVARIANT: signed offsets (no >= 0 clamp) allow chain/pads wear set on a 0 km bike to persist across restarts.
    val chainKmOffset: Double = 0.0,
    val chainLimitKm: Double = DEFAULT_CHAIN_LIMIT_KM,
    val padsKmOffset: Double = 0.0,
    val padsLimitKm: Double = DEFAULT_PADS_LIMIT_KM,
) {
    fun normalized(): BikeWearOffsets = BikeWearOffsets(
        chainKmOffset = if (chainKmOffset.isFinite()) chainKmOffset else 0.0,
        chainLimitKm = if (chainLimitKm.isFinite() && chainLimitKm > 0.0) chainLimitKm else DEFAULT_CHAIN_LIMIT_KM,
        padsKmOffset = if (padsKmOffset.isFinite()) padsKmOffset else 0.0,
        padsLimitKm = if (padsLimitKm.isFinite() && padsLimitKm > 0.0) padsLimitKm else DEFAULT_PADS_LIMIT_KM,
    )

    fun chainCurrentKm(bikeTotalKm: Double): Double {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val safeLimit = if (chainLimitKm.isFinite() && chainLimitKm > 0.0) chainLimitKm else DEFAULT_CHAIN_LIMIT_KM
        val safeOffset = if (chainKmOffset.isFinite()) chainKmOffset else 0.0
        return (safeTotal - safeOffset).coerceIn(0.0, safeLimit)
    }

    fun chainWearFraction(bikeTotalKm: Double): Float {
        val safeLimit = if (chainLimitKm.isFinite() && chainLimitKm > 0.0) chainLimitKm else DEFAULT_CHAIN_LIMIT_KM
        return (chainCurrentKm(bikeTotalKm) / safeLimit).toFloat().coerceIn(0f, 1f)
    }

    fun padsCurrentKm(bikeTotalKm: Double): Double {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val safeLimit = if (padsLimitKm.isFinite() && padsLimitKm > 0.0) padsLimitKm else DEFAULT_PADS_LIMIT_KM
        val safeOffset = if (padsKmOffset.isFinite()) padsKmOffset else 0.0
        return (safeTotal - safeOffset).coerceIn(0.0, safeLimit)
    }

    fun padsWearFraction(bikeTotalKm: Double): Float {
        val safeLimit = if (padsLimitKm.isFinite() && padsLimitKm > 0.0) padsLimitKm else DEFAULT_PADS_LIMIT_KM
        return (padsCurrentKm(bikeTotalKm) / safeLimit).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        const val DEFAULT_CHAIN_LIMIT_KM: Double = 300.0
        const val DEFAULT_PADS_LIMIT_KM: Double = 1500.0

        fun offsetForDesiredWear(
            bikeTotalKm: Double,
            desiredWearFraction: Float,
            limitKm: Double = DEFAULT_CHAIN_LIMIT_KM,
        ): Double {
            val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
            val safeLimit = if (limitKm.isFinite() && limitKm > 0.0) limitKm else DEFAULT_CHAIN_LIMIT_KM
            val clampedFraction = if (desiredWearFraction.isFinite()) desiredWearFraction.coerceIn(0f, 1f) else 0f
            return safeTotal - (clampedFraction.toDouble() * safeLimit)
        }
    }
}

class AndroidFileMaintenanceStore(
    private val storageFile: File,
) : MaintenanceWearController {
    private val lock = Any()
    private val schedulesById = LinkedHashMap<UuidV7, MaintenanceSchedule>()
    private val offsetsByBikeId = LinkedHashMap<String, BikeWearOffsets>()
    private val _wearOffsets = MutableStateFlow<Map<String, BikeWearOffsets>>(emptyMap())

    override val wearOffsets: StateFlow<Map<String, BikeWearOffsets>> = _wearOffsets.asStateFlow()

    init {
        loadFromDisk()
    }

    override fun refreshFromStorage() {
        loadFromDisk()
    }

    override suspend fun getAll(): List<MaintenanceSchedule> = synchronized(lock) {
        schedulesById.values.toList()
    }

    override suspend fun save(schedule: MaintenanceSchedule) {
        synchronized(lock) {
            schedulesById[schedule.id] = schedule
            persistLocked()
        }
    }

    override suspend fun delete(scheduleId: UuidV7): Boolean = synchronized(lock) {
        val removed = schedulesById.remove(scheduleId) != null
        if (removed) {
            persistLocked()
        }
        removed
    }

    override suspend fun deleteForBike(bikeId: UuidV7) {
        synchronized(lock) {
            val ids = schedulesById.values.filter { it.bikeId == bikeId }.map { it.id }
            var changed = false
            for (id in ids) {
                if (schedulesById.remove(id) != null) changed = true
            }
            if (offsetsByBikeId.remove(bikeId.value) != null) {
                changed = true
            }
            if (changed) {
                persistLocked()
                _wearOffsets.value = offsetsByBikeId.toMap()
            }
        }
    }

    override fun getWearOffsets(bikeId: UuidV7): BikeWearOffsets = synchronized(lock) {
        offsetsByBikeId[bikeId.value] ?: BikeWearOffsets()
    }

    override fun setWearOffsets(bikeId: UuidV7, offsets: BikeWearOffsets): BikeWearOffsets = synchronized(lock) {
        val normalized = offsets.normalized()
        offsetsByBikeId[bikeId.value] = normalized
        persistLocked()
        _wearOffsets.value = offsetsByBikeId.toMap()
        normalized
    }

    override fun setChainWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets = synchronized(lock) {
        val current = offsetsByBikeId[bikeId.value] ?: BikeWearOffsets()
        val updatedOffset = BikeWearOffsets.offsetForDesiredWear(
            bikeTotalKm = bikeTotalKm,
            desiredWearFraction = wearFraction,
            limitKm = current.chainLimitKm,
        )
        val updated = current.copy(chainKmOffset = updatedOffset).normalized()
        offsetsByBikeId[bikeId.value] = updated
        persistLocked()
        _wearOffsets.value = offsetsByBikeId.toMap()
        updated
    }

    override fun resetChainLubrication(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets = synchronized(lock) {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val current = offsetsByBikeId[bikeId.value] ?: BikeWearOffsets()
        val updated = current.copy(chainKmOffset = safeTotal).normalized()
        offsetsByBikeId[bikeId.value] = updated
        persistLocked()
        _wearOffsets.value = offsetsByBikeId.toMap()
        updated
    }

    override fun setPadsWearFraction(
        bikeId: UuidV7,
        bikeTotalKm: Double,
        wearFraction: Float,
    ): BikeWearOffsets = synchronized(lock) {
        val current = offsetsByBikeId[bikeId.value] ?: BikeWearOffsets()
        val updatedOffset = BikeWearOffsets.offsetForDesiredWear(
            bikeTotalKm = bikeTotalKm,
            desiredWearFraction = wearFraction,
            limitKm = current.padsLimitKm,
        )
        val updated = current.copy(padsKmOffset = updatedOffset).normalized()
        offsetsByBikeId[bikeId.value] = updated
        persistLocked()
        _wearOffsets.value = offsetsByBikeId.toMap()
        updated
    }

    override fun resetPadsWear(
        bikeId: UuidV7,
        bikeTotalKm: Double,
    ): BikeWearOffsets = synchronized(lock) {
        val safeTotal = if (bikeTotalKm.isFinite()) maxOf(0.0, bikeTotalKm) else 0.0
        val current = offsetsByBikeId[bikeId.value] ?: BikeWearOffsets()
        val updated = current.copy(padsKmOffset = safeTotal).normalized()
        offsetsByBikeId[bikeId.value] = updated
        persistLocked()
        _wearOffsets.value = offsetsByBikeId.toMap()
        updated
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            if (!storageFile.isFile) return
            val root = runCatching {
                STORE_JSON.parseToJsonElement(storageFile.readText(Charsets.UTF_8)) as? JsonObject
            }.getOrNull() ?: return

            schedulesById.clear()
            val rawSchedules = root["schedules"] as? JsonArray
            rawSchedules?.forEach { elem ->
                runCatching {
                    STORE_JSON.decodeFromJsonElement(MaintenanceSchedule.serializer(), elem)
                }.getOrNull()?.let { schedule ->
                    schedulesById[schedule.id] = schedule
                }
            }

            offsetsByBikeId.clear()
            val rawOffsets = root["wearOffsetsByBikeId"] as? JsonObject
            rawOffsets?.forEach { (bikeId, elem) ->
                val obj = elem as? JsonObject ?: return@forEach
                val offsets = BikeWearOffsets(
                    chainKmOffset = (obj["chainKmOffset"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    chainLimitKm = (obj["chainLimitKm"] as? JsonPrimitive)?.doubleOrNull
                        ?: BikeWearOffsets.DEFAULT_CHAIN_LIMIT_KM,
                    padsKmOffset = (obj["padsKmOffset"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    padsLimitKm = (obj["padsLimitKm"] as? JsonPrimitive)?.doubleOrNull
                        ?: BikeWearOffsets.DEFAULT_PADS_LIMIT_KM,
                ).normalized()
                offsetsByBikeId[bikeId] = offsets
            }
            _wearOffsets.value = offsetsByBikeId.toMap()
        }
    }

    private fun persistLocked() {
        val parent = storageFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = buildJsonObject {
            put("schemaVersion", 1)
            put(
                "schedules",
                buildJsonArray {
                    for (schedule in schedulesById.values) {
                        add(STORE_JSON.encodeToJsonElement(MaintenanceSchedule.serializer(), schedule))
                    }
                },
            )
            put(
                "wearOffsetsByBikeId",
                buildJsonObject {
                    for ((bikeId, offsets) in offsetsByBikeId) {
                        val norm = offsets.normalized()
                        put(
                            bikeId,
                            buildJsonObject {
                                put("chainKmOffset", norm.chainKmOffset)
                                put("chainLimitKm", norm.chainLimitKm)
                                put("padsKmOffset", norm.padsKmOffset)
                                put("padsLimitKm", norm.padsLimitKm)
                            },
                        )
                    }
                },
            )
        }
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeText(payload.toString(), Charsets.UTF_8)
        try {
            Files.move(
                tmpFile.toPath(),
                storageFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: UnsupportedOperationException) {
            Files.move(tmpFile.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpFile.toPath(), storageFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val DEFAULT_FILENAME: String = "garage_maintenance_v1.json"

        private val STORE_JSON: Json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
