package com.traverse.domain

import kotlin.jvm.JvmInline

/**
 * Canonical Layer-1 domain anchors aligned with CONTEXT.md.
 * Pure Kotlin commonMain with zero platform, storage, map, or billing dependencies.
 */
@JvmInline
public value class HexId(public val value: Long)

@JvmInline
public value class RideId(public val value: String)

@JvmInline
public value class BikeId(public val value: String)

@JvmInline
public value class QuestId(public val value: String)

@JvmInline
public value class RegionPackId(public val value: String)

public data class PrivacyZone(
    val id: String,
    val centerLat: Double,
    val centerLon: Double,
    val radiusMeters: Int,
) {
    init {
        require(radiusMeters >= MIN_RADIUS_METERS) {
            "Privacy Zone radius must be at least $MIN_RADIUS_METERS meters (ADR-003)"
        }
    }

    public companion object {
        public const val MIN_RADIUS_METERS: Int = 500
    }
}

public interface StoragePort {
    public suspend fun countUnlockedHexes(): Int
}

public interface RoutingEnginePort {
    public fun isGraphLoaded(): Boolean
}

public interface RedactorPort {
    public fun scrubMessage(raw: String): String
}
