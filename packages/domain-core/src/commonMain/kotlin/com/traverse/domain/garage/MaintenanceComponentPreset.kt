package com.traverse.domain.garage

import kotlinx.serialization.Serializable

@Serializable
enum class MaintenanceComponentPreset(
    val defaultTitleRu: String,
    val actionVerbRu: String,
    val defaultIntervalKm: Int?,
    val defaultIntervalDays: Int?,
    val quickKmOptions: List<Int>,
    val quickDayOptions: List<Int>,
) {
    CHAIN(
        defaultTitleRu = "Цепь",
        actionVerbRu = "Смазал",
        defaultIntervalKm = 500,
        defaultIntervalDays = null,
        quickKmOptions = listOf(300, 500, 800),
        quickDayOptions = emptyList(),
    ),
    BRAKE_PADS(
        defaultTitleRu = "Колодки",
        actionVerbRu = "Заменил",
        defaultIntervalKm = 1500,
        defaultIntervalDays = null,
        quickKmOptions = listOf(1000, 1500, 2500),
        quickDayOptions = emptyList(),
    ),
    TIRES(
        defaultTitleRu = "Покрышки",
        actionVerbRu = "Заменил",
        defaultIntervalKm = 4000,
        defaultIntervalDays = null,
        quickKmOptions = listOf(2500, 3500, 4000, 5000),
        quickDayOptions = emptyList(),
    ),
    CASSETTE(
        defaultTitleRu = "Кассета",
        actionVerbRu = "Заменил",
        defaultIntervalKm = 5000,
        defaultIntervalDays = null,
        quickKmOptions = listOf(4000, 5000, 6000, 8000),
        quickDayOptions = emptyList(),
    ),
    TUBELESS_SEALANT(
        defaultTitleRu = "Герметик",
        actionVerbRu = "Обновил",
        defaultIntervalKm = null,
        defaultIntervalDays = 90,
        quickKmOptions = emptyList(),
        quickDayOptions = listOf(60, 90, 180),
    ),
    FORK_SERVICE(
        defaultTitleRu = "ТО вилки",
        actionVerbRu = "Обслужил",
        defaultIntervalKm = 1000,
        defaultIntervalDays = 180,
        quickKmOptions = listOf(1000, 2000),
        quickDayOptions = listOf(180, 365),
    ),
    CUSTOM(
        defaultTitleRu = "Свой компонент",
        actionVerbRu = "Обслужил",
        defaultIntervalKm = 1000,
        defaultIntervalDays = null,
        quickKmOptions = listOf(500, 1000, 3000),
        quickDayOptions = listOf(30, 90, 180),
    ),
    ;

    val defaultIntervalMeters: Double?
        get() = defaultIntervalKm?.let { it * 1_000.0 }

    companion object {
        fun inferFromComponentName(rawName: String): MaintenanceComponentPreset {
            val normalized = rawName.trim().lowercase()
            if (normalized.isEmpty()) return CUSTOM
            return when {
                normalized.contains("цеп") || normalized.contains("chain") -> CHAIN
                normalized.contains("колод") || normalized.contains("pad") -> BRAKE_PADS
                normalized.contains("покрыш") ||
                    normalized.contains("шин") ||
                    normalized.contains("tire") ||
                    normalized.contains("tyre") -> TIRES
                normalized.contains("кассет") || normalized.contains("cassette") -> CASSETTE
                normalized.contains("гермет") || normalized.contains("sealant") -> TUBELESS_SEALANT
                normalized.contains("вилк") || normalized.contains("fork") -> FORK_SERVICE
                else -> CUSTOM
            }
        }

        fun fromStorageCodeOrDefault(raw: String?): MaintenanceComponentPreset {
            val normalized = raw?.trim()?.uppercase() ?: return CUSTOM
            return entries.firstOrNull { it.name == normalized } ?: CUSTOM
        }
    }
}
