package com.traverse.domain.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/**
 * 64-bit Uber H3 cell index identifier (canonical H3 Res 10 for Hex discovery,
 * Res 8 for deduplication start bucketing, Res 7 for spatial filter indexing).
 */
@JvmInline
@Serializable
value class HexId(val raw: Long) : Comparable<HexId> {
    init {
        require(raw != 0L) { "HexId must be non-zero" }
    }

    fun toHexString(): String = raw.toULong().toString(16)

    override fun compareTo(other: HexId): Int = raw.toULong().compareTo(other.raw.toULong())

    // INVARIANT: ADR-006 §5.2 — prevent accidental H3 cell leaks in logs/exceptions; use toHexString() explicitly.
    override fun toString(): String = "HexId(<redacted>)"

    companion object {
        fun fromHexString(hex: String): HexId = HexId(hex.trim().toULong(16).toLong())
    }
}

/**
 * A single hexagonal cell in the global spatial grid unlocked by a Rider (CONTEXT.md: Hex).
 * Tracks merged provenance bitmask and earliest unlock timestamp (ADR-003 §2.2).
 */
@Serializable
data class Hex(
    val id: HexId,
    val firstUnlockedAtMs: Long,
    val provenanceBitmask: Int,
) {
    init {
        require(provenanceBitmask != 0) { "Unlocked Hex must carry at least one provenance bit" }
        require(firstUnlockedAtMs >= 0L) { "firstUnlockedAtMs must be non-negative" }
    }

    /** True when backed by at least one non-HealthKit Ride witness (HealthKit Graduation Rule). */
    val hasNativeOrFileWitness: Boolean
        get() = (provenanceBitmask and NON_HEALTHKIT_MASK) != 0

    /** True when backed exclusively by Apple HealthKit (Apple 5.1.3 PHI isolated). */
    val isHealthKitOnly: Boolean
        get() = (provenanceBitmask and PROVENANCE_APPLE_HEALTHKIT) != 0 && !hasNativeOrFileWitness

    /** Eligible for manual .zip Atlas Backup and future social Territory sharing. */
    val isSocialAndBackupEligible: Boolean
        get() = hasNativeOrFileWitness

    override fun toString(): String = "Hex(<redacted>)"

    companion object {
        const val PROVENANCE_NATIVE_GPS: Int = 1 shl 0
        const val PROVENANCE_FILE_IMPORT_FIT: Int = 1 shl 1
        const val PROVENANCE_FILE_IMPORT_GPX: Int = 1 shl 2
        const val PROVENANCE_FILE_IMPORT_TCX: Int = 1 shl 3
        const val PROVENANCE_APPLE_HEALTHKIT: Int = 1 shl 4

        const val NON_HEALTHKIT_MASK: Int =
            PROVENANCE_NATIVE_GPS or
                PROVENANCE_FILE_IMPORT_FIT or
                PROVENANCE_FILE_IMPORT_GPX or
                PROVENANCE_FILE_IMPORT_TCX
    }
}

/** WGS-84 geographic coordinate with strict range & finiteness validation. */
@Serializable
data class GeoCoordinate(
    val latDeg: Double,
    val lonDeg: Double,
) {
    init {
        require(latDeg.isFinite() && latDeg in -90.0..90.0) {
            "Latitude must be finite in [-90, 90]"
        }
        require(lonDeg.isFinite() && lonDeg in -180.0..180.0) {
            "Longitude must be finite in [-180, 180]"
        }
    }

    override fun toString(): String = "GeoCoordinate(<redacted>)"
}

/**
 * Aggregate set of map area and Hexes revealed by a Rider (CONTEXT.md: Territory).
 */
@Serializable
data class Territory(
    val riderId: UuidV7,
    val unlockedHexes: Set<Hex>,
    val totalAreaSqMeters: Double = 0.0,
) {
    init {
        require(totalAreaSqMeters.isFinite() && totalAreaSqMeters >= 0.0) {
            "totalAreaSqMeters must be non-negative and finite"
        }
    }

    val totalHexCount: Int
        get() = unlockedHexes.size

    val socialEligibleHexes: Set<Hex>
        get() = unlockedHexes.filterTo(LinkedHashSet()) { it.isSocialAndBackupEligible }

    override fun toString(): String = "Territory(<redacted>)"
}
