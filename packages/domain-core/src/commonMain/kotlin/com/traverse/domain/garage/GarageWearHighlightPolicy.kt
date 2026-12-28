package com.traverse.domain.garage

import kotlinx.serialization.Serializable

@Serializable
enum class GarageWearTier {
    HEALTHY,
    DUE_SOON,
    CRITICAL,
    OVERDUE,
}

@Serializable
enum class PinVisibility {
    HIDDEN,
    COMPACT_DOT_AMBER,
    COMPACT_DOT_CRITICAL,
}

@Serializable
data class GaragePinPresentation(
    val tier: GarageWearTier,
    val visibility: PinVisibility,
    val showSoftHalo: Boolean,
    val showExpandedPill: Boolean,
    val isOverdue: Boolean,
)

object GarageWearHighlightPolicy {
    // INVARIANT: Unified TraVerse Studio Garage wear thresholds (<=40% remaining amber, <=15% critical, 0% overdue).
    const val WARNING_WEAR_RATIO: Double = 0.60
    const val CRITICAL_WEAR_RATIO: Double = 0.85
    const val OVERDUE_WEAR_RATIO: Double = 1.0

    fun classifyTier(wearRatio: Double): GarageWearTier {
        if (wearRatio.isNaN() || wearRatio < WARNING_WEAR_RATIO) {
            return GarageWearTier.HEALTHY
        }
        return when {
            wearRatio >= OVERDUE_WEAR_RATIO -> GarageWearTier.OVERDUE
            wearRatio >= CRITICAL_WEAR_RATIO -> GarageWearTier.CRITICAL
            else -> GarageWearTier.DUE_SOON
        }
    }

    fun pinVisibility(wearRatio: Double): PinVisibility = when (classifyTier(wearRatio)) {
        GarageWearTier.HEALTHY -> PinVisibility.HIDDEN
        GarageWearTier.DUE_SOON -> PinVisibility.COMPACT_DOT_AMBER
        GarageWearTier.CRITICAL,
        GarageWearTier.OVERDUE,
        -> PinVisibility.COMPACT_DOT_CRITICAL
    }

    fun evaluatePin(
        wearRatio: Double,
        isSelected: Boolean = false,
    ): GaragePinPresentation {
        val tier = classifyTier(wearRatio)
        val visibility = when (tier) {
            GarageWearTier.HEALTHY -> PinVisibility.HIDDEN
            GarageWearTier.DUE_SOON -> PinVisibility.COMPACT_DOT_AMBER
            GarageWearTier.CRITICAL,
            GarageWearTier.OVERDUE,
            -> PinVisibility.COMPACT_DOT_CRITICAL
        }
        return GaragePinPresentation(
            tier = tier,
            visibility = visibility,
            showSoftHalo = visibility == PinVisibility.COMPACT_DOT_CRITICAL,
            showExpandedPill = isSelected && visibility != PinVisibility.HIDDEN,
            isOverdue = tier == GarageWearTier.OVERDUE,
        )
    }

    fun toResourceStatus(wearRatio: Double): MaintenanceResourceStatus = when (classifyTier(wearRatio)) {
        GarageWearTier.HEALTHY -> MaintenanceResourceStatus.OK
        GarageWearTier.DUE_SOON -> MaintenanceResourceStatus.DUE_SOON
        GarageWearTier.CRITICAL,
        GarageWearTier.OVERDUE,
        -> MaintenanceResourceStatus.OVERDUE
    }
}
