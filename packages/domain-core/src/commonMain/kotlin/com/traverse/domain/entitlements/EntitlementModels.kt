package com.traverse.domain.entitlements

import kotlinx.serialization.Serializable

/**
 * Canonical subscription & trial access states (ADR-004 §3).
 *
 * Notice [PENDING_UI] represents a pending store purchase (Ask-to-Buy / slow Play payment)
 * that NEVER grants Pro prematurely (`hasProAccess == false`).
 */
@Serializable
enum class AccessState {
    FREE,
    PRO_TRIAL,
    PRO_ACTIVE,
    PRO_OFFLINE_GRACE,
    PRO_LIFETIME,
    PENDING_UI;

    val hasProAccess: Boolean
        get() = when (this) {
            PRO_TRIAL,
            PRO_ACTIVE,
            PRO_OFFLINE_GRACE,
            PRO_LIFETIME,
            -> true

            FREE,
            PENDING_UI,
            -> false
        }
}

/** Store product SKUs for TraVerse v1.0 (ADR-004 §2.1). */
@Serializable
enum class ProductSku(val productId: String) {
    PRO_ANNUAL("traverse_pro_annual"),
    PRO_MONTHLY("traverse_pro_monthly"),
    FOUNDING_LIFETIME("traverse_founding_lifetime"),
}

/** Persisted plan type independent of billing vendor SDK types (ADR-004 §2.2). */
@Serializable
enum class PlanType {
    NONE,
    PRO_MONTHLY,
    PRO_ANNUAL,
    PRO_TRIAL_ANNUAL,
    FOUNDING_LIFETIME;

    val isRecurringOrTrial: Boolean
        get() = when (this) {
            PRO_MONTHLY,
            PRO_ANNUAL,
            PRO_TRIAL_ANNUAL,
            -> true

            NONE,
            FOUNDING_LIFETIME,
            -> false
        }
}

/**
 * Persisted local entitlement state stored in main storage (ADR-004 §2.2).
 * [lastVerifiedOnlineEpochMs] is ONLY updated on confirmed online verification —
 * NEVER when reading stale/offline cached data.
 */
@Serializable
data class PersistedEntitlementState(
    val planType: PlanType = PlanType.NONE,
    val paidThroughEpochMs: Long? = null,
    val lastVerifiedOnlineEpochMs: Long? = null,
    val trialEndsAtEpochMs: Long? = null,
    val isPendingPurchase: Boolean = false,
    val deferredDowngradePending: Boolean = false,
    val downgradeAppliedWhileIdle: Boolean = false,
    val maxSeenWallClockMs: Long = 0L,
    val activeAccountId: String? = null,
) {
    init {
        require(maxSeenWallClockMs >= 0L) { "maxSeenWallClockMs must be non-negative" }
    }

    override fun toString(): String = "PersistedEntitlementState(<redacted>)"
}

/**
 * Snapshot supplied by [com.traverse.domain.ports.EntitlementProvider].
 * [isOnlineVerification] MUST be true only when freshly verified online against the billing service;
 * cached/offline responses set [isOnlineVerification] = false so the anti-loop rule holds.
 */
@Serializable
data class RemoteEntitlementSnapshot(
    val accountId: String,
    val isOnlineVerification: Boolean,
    val planType: PlanType,
    val paidThroughEpochMs: Long? = null,
    val trialEndsAtEpochMs: Long? = null,
    val isPending: Boolean = false,
    val isRevokedOrRefunded: Boolean = false,
    /** Default-closed Founding Lifetime launch window flag (ADR-004 §2.1). */
    val foundingLifetimeOfferEnabled: Boolean = false,
) {
    init {
        require(accountId.isNotBlank()) { "accountId must not be blank" }
    }
}

/**
 * Local Free quota state protected by a high-water-mark wall clock (ADR-004 §2.3).
 */
@Serializable
data class QuotaState(
    val onboardingFirstQuestUsed: Boolean = false,
    val smartQuestUsageEpochMs: List<Long> = emptyList(),
    val homeRegionPackId: String? = null,
    val lastHomePackSwitchEpochMs: Long? = null,
    val maxSeenWallClockMs: Long = 0L,
) {
    init {
        require(maxSeenWallClockMs >= 0L) { "maxSeenWallClockMs must be non-negative" }
    }

    override fun toString(): String = "QuotaState(<redacted>)"
}

/** Result of reconciling persisted entitlement state, optional remote snapshot, and active Ride status. */
@Serializable
data class EntitlementEvaluation(
    val accessState: AccessState,
    val updatedState: PersistedEntitlementState,
    val effectiveNowEpochMs: Long,
    val graceUntilEpochMs: Long?,
    /** Scheduled local notification timestamp on Trial Day 11 (trialEnd - 3 days). */
    val trialReminderAtEpochMs: Long?,
    /** True when downgrade is deferred until an active Ride finishes (ADR-004 §2.2). */
    val activeRideDowngradeDeferred: Boolean,
    /** True when offline grace has expired after Ride completion and a calm recheck banner is warranted. */
    val showOfflineRecheckBanner: Boolean,
    /** Default-closed Founding Lifetime purchase visibility (never affects existing owners). */
    val showFoundingLifetimeOffer: Boolean,
)

/** Outcome of checking whether a Rider may generate a Quest. */
sealed interface QuestAccessDecision {
    data class Allowed(val consumesMonthlyQuota: Boolean) : QuestAccessDecision

    data class Denied(val reason: QuestDenialReason) : QuestAccessDecision
}

enum class QuestDenialReason {
    OUTSIDE_HOME_REGION_PACK,
    MONTHLY_QUEST_QUOTA_EXCEEDED,
}

/** Outcome of attempting to switch the Free Home Region Pack (30-day cooldown). */
sealed interface HomePackSwitchResult {
    data class Switched(val updatedQuota: QuotaState) : HomePackSwitchResult

    data class CooldownActive(
        val updatedQuota: QuotaState,
        val remainingCooldownMs: Long,
    ) : HomePackSwitchResult
}
