package com.traverse.domain.model

import kotlinx.serialization.Serializable

/** Kind of Rider-defined Privacy Zone (ADR-003 §2.5). */
@Serializable
enum class PrivacyZoneKind {
    HOME,
    CUSTOM,
}

/**
 * Rider-defined geographic area whose revealed Hexes and Track endpoints are masked
 * when sharing, exporting, or comparing Territory (CONTEXT.md: Privacy Zone).
 *
 * Security invariants (ADR-003 §2.5):
 * - HOME zones enforce a hard 500 m minimum radius.
 * - [jitterLatDeg] / [jitterLonDeg] are generated once at creation and persisted so repeated
 *   exports cannot average out the zone center.
 */
@Serializable
data class PrivacyZone(
    val id: UuidV7,
    val name: String,
    val kind: PrivacyZoneKind,
    val centerLatDeg: Double,
    val centerLonDeg: Double,
    val radiusMeters: Double,
    val jitterLatDeg: Double,
    val jitterLonDeg: Double,
    val createdAtMs: Long,
    val active: Boolean = true,
) {
    init {
        require(name.isNotBlank()) { "PrivacyZone name must not be blank" }
        require(centerLatDeg.isFinite() && centerLatDeg in -90.0..90.0) {
            "centerLatDeg must be finite in [-90, 90]"
        }
        require(centerLonDeg.isFinite() && centerLonDeg in -180.0..180.0) {
            "centerLonDeg must be finite in [-180, 180]"
        }
        require(jitterLatDeg.isFinite() && jitterLonDeg.isFinite()) {
            "PrivacyZone jitter offsets must be finite"
        }
        val minRadius = when (kind) {
            PrivacyZoneKind.HOME -> HOME_MIN_RADIUS_METERS
            PrivacyZoneKind.CUSTOM -> CUSTOM_MIN_RADIUS_METERS
        }
        require(radiusMeters.isFinite() && radiusMeters >= minRadius) {
            "PrivacyZone($kind) radiusMeters must be >= $minRadius m, got $radiusMeters m"
        }
        require(createdAtMs >= 0L) { "createdAtMs must be non-negative" }
    }

    /** Jittered effective circle center used by CircleClipperPort (clamped to valid WGS-84 bounds). */
    val effectiveCenterLatDeg: Double
        get() = (centerLatDeg + jitterLatDeg).coerceIn(-90.0, 90.0)

    val effectiveCenterLonDeg: Double
        get() = ((centerLonDeg + jitterLonDeg + 540.0) % 360.0) - 180.0

    override fun toString(): String = "PrivacyZone(<redacted>)"

    companion object {
        const val HOME_MIN_RADIUS_METERS: Double = 500.0
        const val CUSTOM_MIN_RADIUS_METERS: Double = 200.0
        const val DEFAULT_HOME_RADIUS_METERS: Double = 500.0
        const val MAX_FREE_ZONES: Int = 1
        const val MAX_PRO_ZONES: Int = 3
    }
}

/** Lifecycle status of an exploration Quest (CONTEXT.md: Quest). */
@Serializable
enum class QuestStatus {
    DRAFT,
    ACTIVE,
    COMPLETED,
    FAILED,
    EXPIRED,
}

/**
 * Exploration objective combining target unexplored Hexes with a suggested Route (CONTEXT.md: Quest).
 */
@Serializable
data class Quest(
    val id: UuidV7,
    val regionPackId: String,
    val title: String,
    val targetHexIds: Set<HexId>,
    val suggestedRoute: Route? = null,
    val isOnboardingFirstQuest: Boolean = false,
    val status: QuestStatus = QuestStatus.ACTIVE,
    val createdAtMs: Long,
    val completedAtMs: Long? = null,
) {
    init {
        require(regionPackId.isNotBlank()) { "regionPackId must not be blank" }
        require(title.isNotBlank()) { "Quest title must not be blank" }
        require(targetHexIds.isNotEmpty()) { "Quest must target at least one Hex" }
        require(createdAtMs >= 0L) { "createdAtMs must be non-negative" }
        completedAtMs?.let { require(it >= createdAtMs) { "completedAtMs must be >= createdAtMs" } }
    }

    override fun toString(): String = "Quest(<redacted>)"
}

/** Long-term exploration milestone or badge earned across Rides (CONTEXT.md: Achievement). */
@Serializable
data class Achievement(
    val id: UuidV7,
    val code: String,
    val title: String,
    val targetHexCount: Int,
    val unlockedAtMs: Long? = null,
) {
    init {
        require(code.isNotBlank()) { "Achievement code must not be blank" }
        require(title.isNotBlank()) { "Achievement title must not be blank" }
        require(targetHexCount > 0) { "Achievement targetHexCount must be positive" }
    }

    val isUnlocked: Boolean
        get() = unlockedAtMs != null
}

/**
 * Single downloadable geographic bundle combining offline vector map data, cycling routing graph,
 * and rideable Hex index for a region (CONTEXT.md: Region Pack, ADR-002 / ADR-005).
 */
@Serializable
data class RegionPack(
    val packId: String,
    val name: String,
    val packVersion: String,
    val graphEpochId: String,
    val hexDenominatorVersion: Int,
    val valhallaTileIds: List<String>,
    val totalRideableHexCount: Long,
    val sizeBytes: Long,
    val isDownloaded: Boolean = false,
    val isHomePack: Boolean = false,
    val downloadedAtMs: Long? = null,
) {
    init {
        require(packId.isNotBlank()) { "packId must not be blank" }
        require(name.isNotBlank()) { "RegionPack name must not be blank" }
        require(packVersion.isNotBlank()) { "packVersion must not be blank" }
        require(graphEpochId.isNotBlank()) { "graphEpochId must not be blank" }
        require(hexDenominatorVersion >= 1) { "hexDenominatorVersion must be >= 1" }
        require(totalRideableHexCount >= 0L) { "totalRideableHexCount must be non-negative" }
        require(sizeBytes >= 0L) { "sizeBytes must be non-negative" }
    }

    override fun toString(): String = "RegionPack(<redacted>)"
}
