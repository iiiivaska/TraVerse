package com.traverse.domain.entitlements

import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.RegionPack
import com.traverse.domain.ports.Clock

/**
 * Pure deterministic Entitlements & Free Quota engine implementing ADR-004 §§2–3.
 *
 * Key invariants enforced:
 * - Fail-open 14-day offline grace: `graceUntil = max(paidThrough, lastVerifiedOnline + 14d)`.
 * - Anti-loop rule: offline/cached snapshots NEVER advance `lastVerifiedOnlineEpochMs`.
 * - Never downgrade mid-Ride: active Ride retains uninterrupted Pro capabilities until finished.
 * - High-water-mark wall clock (`maxSeenWallClockMs`): backward clock rollback never refunds
 *   Free quotas and never extends expired offline grace.
 * - Zero Data Lock-In: existing Privacy Zones and downloaded Region Packs are never disabled or locked
 *   when transitioning from Pro to Free.
 * - Founding Lifetime offer is default-closed when offline or unconfigured, while existing
 *   `PRO_LIFETIME` owners are permanently honored without an offline expiration timer.
 */
class EntitlementEngine(
    private val clock: Clock,
) {
    /** Computes monotonic effective wall-clock timestamp immune to backward system clock rollback. */
    fun effectiveNow(maxSeenWallClockMs: Long): Long {
        val rawNow = clock.nowEpochMs().coerceAtLeast(0L)
        return maxOf(rawNow, maxSeenWallClockMs)
    }

    /**
     * ADR-004 §2.2 deterministic grace formula:
     * `grace_until = max(paid_through, last_verified_online + 14 days)`.
     */
    fun computeGraceUntil(
        paidThroughEpochMs: Long?,
        lastVerifiedOnlineEpochMs: Long?,
    ): Long? {
        val fourteenDaysAfterVerify = lastVerifiedOnlineEpochMs?.let { it + OFFLINE_GRACE_DURATION_MS }
        return when {
            paidThroughEpochMs != null && fourteenDaysAfterVerify != null ->
                maxOf(paidThroughEpochMs, fourteenDaysAfterVerify)

            paidThroughEpochMs != null -> paidThroughEpochMs
            fourteenDaysAfterVerify != null -> fourteenDaysAfterVerify
            else -> null
        }
    }

    /**
     * Evaluates current [AccessState] and updated [PersistedEntitlementState] across every scenario
     * in ADR-004 §3 (online active/trial/lifetime, offline grace Day 1–14, Day 15+ expiry,
     * mid-Ride protection, pending purchase, refund/chargeback, account switch, clock rollback).
     */
    fun reconcile(
        persisted: PersistedEntitlementState,
        remote: RemoteEntitlementSnapshot?,
        isRideActive: Boolean = false,
    ): EntitlementEvaluation {
        val now = effectiveNow(persisted.maxSeenWallClockMs)

        // Account switch clears prior cached entitlement (ADR-004 §3: Account Switch / New Device).
        val baseState = if (
            remote != null &&
            persisted.activeAccountId != null &&
            remote.accountId != persisted.activeAccountId
        ) {
            PersistedEntitlementState(
                maxSeenWallClockMs = now,
                activeAccountId = remote.accountId,
            )
        } else {
            persisted.copy(
                maxSeenWallClockMs = now,
                activeAccountId = persisted.activeAccountId ?: remote?.accountId,
            )
        }

        val previouslyHadPro = hasPersistedProEntitlement(baseState, now)
        val showLifetimeOffer = isFoundingLifetimeOfferVisible(remote)

        // Branch 1: Confirmed online verification (only path allowed to mutate lastVerifiedOnlineEpochMs).
        if (remote != null && remote.isOnlineVerification) {
            return reconcileOnline(
                baseState = baseState,
                remote = remote,
                now = now,
                isRideActive = isRideActive,
                previouslyHadPro = previouslyHadPro,
                showLifetimeOffer = showLifetimeOffer,
            )
        }

        // Branch 2: Offline or stale/cached read (ANTI-LOOP: never updates lastVerifiedOnlineEpochMs).
        return reconcileOffline(
            baseState = baseState,
            remote = remote,
            now = now,
            isRideActive = isRideActive,
            showLifetimeOffer = showLifetimeOffer,
        )
    }

    /** Explicitly clears cached entitlement state on account logout/switch (ADR-004 §3). */
    fun onAccountLogout(persisted: PersistedEntitlementState): PersistedEntitlementState {
        val now = effectiveNow(persisted.maxSeenWallClockMs)
        return PersistedEntitlementState(
            planType = PlanType.NONE,
            paidThroughEpochMs = null,
            lastVerifiedOnlineEpochMs = null,
            trialEndsAtEpochMs = null,
            isPendingPurchase = false,
            deferredDowngradePending = false,
            downgradeAppliedWhileIdle = false,
            maxSeenWallClockMs = now,
            activeAccountId = null,
        )
    }

    /**
     * Founding Lifetime offer is remote-gated and strictly default-closed (ADR-004 §2.1).
     * Never used to revoke existing PRO_LIFETIME owners.
     */
    fun isFoundingLifetimeOfferVisible(remote: RemoteEntitlementSnapshot?): Boolean {
        return remote != null && remote.isOnlineVerification && remote.foundingLifetimeOfferEnabled
    }

    /** Free allows creating a new Privacy Zone only when count < 1; Pro allows up to 3 (ADR-004 §2.3). */
    fun canCreatePrivacyZone(accessState: AccessState, existingZoneCount: Int): Boolean {
        require(existingZoneCount >= 0) { "existingZoneCount must be non-negative" }
        val limit = if (accessState.hasProAccess) PRO_MAX_PRIVACY_ZONES else FREE_MAX_PRIVACY_ZONES
        return existingZoneCount < limit
    }

    /**
     * Existing Privacy Zones (even up to 3 created during Pro) remain permanently active,
     * editable, and deletable after Pro -> Free downgrade (ADR-003 §2.5 & ADR-004 §2.3).
     */
    fun canEditOrDeletePrivacyZone(zone: PrivacyZone): Boolean = true

    /** Every previously downloaded Region Pack remains 100% viewable offline on Free (ADR-004 §2.3). */
    fun canViewDownloadedRegionPack(pack: RegionPack): Boolean = pack.isDownloaded

    /** Free allows downloading a new pack only if no pack is downloaded yet; Pro is unlimited. */
    fun canDownloadNewRegionPack(accessState: AccessState, downloadedPackCount: Int): Boolean {
        require(downloadedPackCount >= 0) { "downloadedPackCount must be non-negative" }
        return accessState.hasProAccess || downloadedPackCount < FREE_MAX_DOWNLOADED_PACKS
    }

    /** All Bikes remain visible; managing secondary Bikes or v1.1 Maintenance Schedules requires Pro. */
    fun canManageSecondaryBikes(accessState: AccessState): Boolean = accessState.hasProAccess

    /**
     * Evaluates whether a Rider can generate a smart Quest under Free quotas (ADR-004 §2.3):
     * - Pro: always allowed without quota consumption.
     * - Free onboarding First Quest: permanently free and excluded from the 3/month counter.
     * - Free smart Quests: restricted to the designated Home Region Pack (when set) and capped
     *   at 3 successful generations per 30-day rolling window measured against `effectiveNow`.
     */
    fun canGenerateQuest(
        accessState: AccessState,
        quota: QuotaState,
        targetRegionPackId: String,
        isOnboardingFirstQuest: Boolean = false,
    ): QuestAccessDecision {
        if (accessState.hasProAccess) {
            return QuestAccessDecision.Allowed(consumesMonthlyQuota = false)
        }
        if (isOnboardingFirstQuest && !quota.onboardingFirstQuestUsed) {
            return QuestAccessDecision.Allowed(consumesMonthlyQuota = false)
        }
        if (quota.homeRegionPackId != null && targetRegionPackId != quota.homeRegionPackId) {
            return QuestAccessDecision.Denied(QuestDenialReason.OUTSIDE_HOME_REGION_PACK)
        }
        val now = effectiveNow(quota.maxSeenWallClockMs)
        val usedInWindow = countActiveQuestUsages(quota.smartQuestUsageEpochMs, now)
        return if (usedInWindow < FREE_SMART_QUESTS_PER_MONTH) {
            QuestAccessDecision.Allowed(consumesMonthlyQuota = true)
        } else {
            QuestAccessDecision.Denied(QuestDenialReason.MONTHLY_QUEST_QUOTA_EXCEEDED)
        }
    }

    /**
     * Records the outcome of a Quest generation attempt.
     * Failed Quest generations NEVER decrement Free quota (ADR-004 §2.3), while `maxSeenWallClockMs`
     * still ratchets forward monotonically.
     */
    fun recordQuestGenerationResult(
        quota: QuotaState,
        isOnboardingFirstQuest: Boolean,
        succeeded: Boolean,
    ): QuotaState {
        val now = effectiveNow(quota.maxSeenWallClockMs)
        if (!succeeded) {
            return quota.copy(maxSeenWallClockMs = now)
        }
        if (isOnboardingFirstQuest && !quota.onboardingFirstQuestUsed) {
            return quota.copy(
                onboardingFirstQuestUsed = true,
                maxSeenWallClockMs = now,
            )
        }
        val activeHistory = pruneExpiredQuestUsages(quota.smartQuestUsageEpochMs, now)
        return quota.copy(
            smartQuestUsageEpochMs = activeHistory + now,
            maxSeenWallClockMs = now,
        )
    }

    /** Returns remaining Free smart Quest slots in the current 30-day window. */
    fun remainingFreeSmartQuests(quota: QuotaState): Int {
        val now = effectiveNow(quota.maxSeenWallClockMs)
        val used = countActiveQuestUsages(quota.smartQuestUsageEpochMs, now)
        return (FREE_SMART_QUESTS_PER_MONTH - used).coerceAtLeast(0)
    }

    /**
     * Switches the Rider's Home Region Pack.
     * On Free, switching from an already-assigned Home pack to a different pack enforces a
     * 30-day cooldown measured against high-water-mark `effectiveNow` (ADR-004 §2.3).
     */
    fun switchHomeRegionPack(
        accessState: AccessState,
        quota: QuotaState,
        newPackId: String,
    ): HomePackSwitchResult {
        require(newPackId.isNotBlank()) { "newPackId must not be blank" }
        val now = effectiveNow(quota.maxSeenWallClockMs)
        val ratcheted = quota.copy(maxSeenWallClockMs = now)

        if (quota.homeRegionPackId == newPackId) {
            return HomePackSwitchResult.Switched(ratcheted)
        }
        if (quota.homeRegionPackId == null || accessState.hasProAccess) {
            return HomePackSwitchResult.Switched(
                ratcheted.copy(
                    homeRegionPackId = newPackId,
                    lastHomePackSwitchEpochMs = if (quota.homeRegionPackId != null) now else quota.lastHomePackSwitchEpochMs,
                ),
            )
        }

        val lastSwitch = quota.lastHomePackSwitchEpochMs
        if (lastSwitch != null) {
            val elapsed = now - lastSwitch
            if (elapsed < HOME_PACK_SWITCH_COOLDOWN_MS) {
                return HomePackSwitchResult.CooldownActive(
                    updatedQuota = ratcheted,
                    remainingCooldownMs = HOME_PACK_SWITCH_COOLDOWN_MS - elapsed,
                )
            }
        }

        return HomePackSwitchResult.Switched(
            ratcheted.copy(
                homeRegionPackId = newPackId,
                lastHomePackSwitchEpochMs = now,
            ),
        )
    }

    private fun reconcileOnline(
        baseState: PersistedEntitlementState,
        remote: RemoteEntitlementSnapshot,
        now: Long,
        isRideActive: Boolean,
        previouslyHadPro: Boolean,
        showLifetimeOffer: Boolean,
    ): EntitlementEvaluation {
        if (remote.isRevokedOrRefunded) {
            val deferDowngrade = isRideActive && previouslyHadPro
            val cleared = baseState.copy(
                planType = PlanType.NONE,
                paidThroughEpochMs = null,
                lastVerifiedOnlineEpochMs = null,
                trialEndsAtEpochMs = null,
                isPendingPurchase = false,
                deferredDowngradePending = deferDowngrade,
                downgradeAppliedWhileIdle = !deferDowngrade,
                maxSeenWallClockMs = now,
                activeAccountId = remote.accountId,
            )
            return EntitlementEvaluation(
                accessState = if (deferDowngrade) AccessState.PRO_OFFLINE_GRACE else AccessState.FREE,
                updatedState = cleared,
                effectiveNowEpochMs = now,
                graceUntilEpochMs = null,
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = deferDowngrade,
                showOfflineRecheckBanner = false,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        if (remote.isPending) {
            val pendingState = baseState.copy(
                planType = PlanType.NONE,
                paidThroughEpochMs = null,
                lastVerifiedOnlineEpochMs = null,
                trialEndsAtEpochMs = null,
                isPendingPurchase = true,
                deferredDowngradePending = false,
                downgradeAppliedWhileIdle = false,
                maxSeenWallClockMs = now,
                activeAccountId = remote.accountId,
            )
            return EntitlementEvaluation(
                accessState = AccessState.PENDING_UI,
                updatedState = pendingState,
                effectiveNowEpochMs = now,
                graceUntilEpochMs = null,
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = false,
                showOfflineRecheckBanner = false,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        return when (remote.planType) {
            PlanType.FOUNDING_LIFETIME -> {
                val updated = baseState.copy(
                    planType = PlanType.FOUNDING_LIFETIME,
                    paidThroughEpochMs = null,
                    lastVerifiedOnlineEpochMs = now,
                    trialEndsAtEpochMs = null,
                    isPendingPurchase = false,
                    deferredDowngradePending = false,
                    downgradeAppliedWhileIdle = false,
                    maxSeenWallClockMs = now,
                    activeAccountId = remote.accountId,
                )
                EntitlementEvaluation(
                    accessState = AccessState.PRO_LIFETIME,
                    updatedState = updated,
                    effectiveNowEpochMs = now,
                    graceUntilEpochMs = null,
                    trialReminderAtEpochMs = null,
                    activeRideDowngradeDeferred = false,
                    showOfflineRecheckBanner = false,
                    showFoundingLifetimeOffer = showLifetimeOffer,
                )
            }

            PlanType.PRO_TRIAL_ANNUAL -> {
                val trialEnd = remote.trialEndsAtEpochMs ?: remote.paidThroughEpochMs
                val trialActive = trialEnd == null || now <= trialEnd
                if (trialActive) {
                    val updated = baseState.copy(
                        planType = PlanType.PRO_TRIAL_ANNUAL,
                        paidThroughEpochMs = trialEnd,
                        lastVerifiedOnlineEpochMs = now,
                        trialEndsAtEpochMs = trialEnd,
                        isPendingPurchase = false,
                        deferredDowngradePending = false,
                        downgradeAppliedWhileIdle = false,
                        maxSeenWallClockMs = now,
                        activeAccountId = remote.accountId,
                    )
                    val reminderAt = trialEnd?.let { (it - TRIAL_REMINDER_LEAD_MS).coerceAtLeast(0L) }
                    EntitlementEvaluation(
                        accessState = AccessState.PRO_TRIAL,
                        updatedState = updated,
                        effectiveNowEpochMs = now,
                        graceUntilEpochMs = computeGraceUntil(trialEnd, now),
                        trialReminderAtEpochMs = reminderAt,
                        activeRideDowngradeDeferred = false,
                        showOfflineRecheckBanner = false,
                        showFoundingLifetimeOffer = showLifetimeOffer,
                    )
                } else {
                    downgradeToFreeOrDeferMidRide(
                        baseState = baseState,
                        accountId = remote.accountId,
                        now = now,
                        isRideActive = isRideActive,
                        previouslyHadPro = previouslyHadPro,
                        showLifetimeOffer = showLifetimeOffer,
                    )
                }
            }

            PlanType.PRO_ANNUAL,
            PlanType.PRO_MONTHLY,
            -> {
                val paidThrough = remote.paidThroughEpochMs
                val subActive = paidThrough == null || now <= paidThrough
                if (subActive) {
                    val updated = baseState.copy(
                        planType = remote.planType,
                        paidThroughEpochMs = paidThrough,
                        lastVerifiedOnlineEpochMs = now,
                        trialEndsAtEpochMs = null,
                        isPendingPurchase = false,
                        deferredDowngradePending = false,
                        downgradeAppliedWhileIdle = false,
                        maxSeenWallClockMs = now,
                        activeAccountId = remote.accountId,
                    )
                    EntitlementEvaluation(
                        accessState = AccessState.PRO_ACTIVE,
                        updatedState = updated,
                        effectiveNowEpochMs = now,
                        graceUntilEpochMs = computeGraceUntil(paidThrough, now),
                        trialReminderAtEpochMs = null,
                        activeRideDowngradeDeferred = false,
                        showOfflineRecheckBanner = false,
                        showFoundingLifetimeOffer = showLifetimeOffer,
                    )
                } else {
                    downgradeToFreeOrDeferMidRide(
                        baseState = baseState,
                        accountId = remote.accountId,
                        now = now,
                        isRideActive = isRideActive,
                        previouslyHadPro = previouslyHadPro,
                        showLifetimeOffer = showLifetimeOffer,
                    )
                }
            }

            PlanType.NONE -> {
                downgradeToFreeOrDeferMidRide(
                    baseState = baseState,
                    accountId = remote.accountId,
                    now = now,
                    isRideActive = isRideActive,
                    previouslyHadPro = previouslyHadPro,
                    showLifetimeOffer = showLifetimeOffer,
                )
            }
        }
    }

    private fun reconcileOffline(
        baseState: PersistedEntitlementState,
        remote: RemoteEntitlementSnapshot?,
        now: Long,
        isRideActive: Boolean,
        showLifetimeOffer: Boolean,
    ): EntitlementEvaluation {
        // Carry forward an in-flight mid-Ride downgrade deferral across subsequent ticks until Ride finishes.
        if (baseState.deferredDowngradePending) {
            if (isRideActive) {
                return EntitlementEvaluation(
                    accessState = AccessState.PRO_OFFLINE_GRACE,
                    updatedState = baseState.copy(maxSeenWallClockMs = now),
                    effectiveNowEpochMs = now,
                    graceUntilEpochMs = computeGraceUntil(baseState.paidThroughEpochMs, baseState.lastVerifiedOnlineEpochMs),
                    trialReminderAtEpochMs = null,
                    activeRideDowngradeDeferred = true,
                    showOfflineRecheckBanner = false,
                    showFoundingLifetimeOffer = showLifetimeOffer,
                )
            }
            val finalized = baseState.copy(
                deferredDowngradePending = false,
                downgradeAppliedWhileIdle = true,
                maxSeenWallClockMs = now,
            )
            return EntitlementEvaluation(
                accessState = AccessState.FREE,
                updatedState = finalized,
                effectiveNowEpochMs = now,
                graceUntilEpochMs = computeGraceUntil(baseState.paidThroughEpochMs, baseState.lastVerifiedOnlineEpochMs),
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = false,
                showOfflineRecheckBanner = baseState.planType.isRecurringOrTrial,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        // Pending purchase from cached/persisted state never grants Pro.
        if (baseState.isPendingPurchase || (remote != null && remote.isPending && baseState.planType == PlanType.NONE)) {
            return EntitlementEvaluation(
                accessState = AccessState.PENDING_UI,
                updatedState = baseState.copy(isPendingPurchase = true, maxSeenWallClockMs = now),
                effectiveNowEpochMs = now,
                graceUntilEpochMs = null,
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = false,
                showOfflineRecheckBanner = false,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        // Founding Lifetime has NO offline expiration timer (ADR-004 §2.2 & §3).
        if (baseState.planType == PlanType.FOUNDING_LIFETIME) {
            return EntitlementEvaluation(
                accessState = AccessState.PRO_LIFETIME,
                updatedState = baseState.copy(maxSeenWallClockMs = now),
                effectiveNowEpochMs = now,
                graceUntilEpochMs = null,
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = false,
                showOfflineRecheckBanner = false,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        if (baseState.planType.isRecurringOrTrial) {
            val graceUntil = computeGraceUntil(
                paidThroughEpochMs = baseState.paidThroughEpochMs,
                lastVerifiedOnlineEpochMs = baseState.lastVerifiedOnlineEpochMs,
            )
            if (graceUntil != null && now <= graceUntil) {
                val reminderAt = if (baseState.planType == PlanType.PRO_TRIAL_ANNUAL) {
                    baseState.trialEndsAtEpochMs?.let { (it - TRIAL_REMINDER_LEAD_MS).coerceAtLeast(0L) }
                } else {
                    null
                }
                return EntitlementEvaluation(
                    accessState = AccessState.PRO_OFFLINE_GRACE,
                    // ANTI-LOOP: lastVerifiedOnlineEpochMs stays untouched!
                    updatedState = baseState.copy(maxSeenWallClockMs = now),
                    effectiveNowEpochMs = now,
                    graceUntilEpochMs = graceUntil,
                    trialReminderAtEpochMs = reminderAt,
                    activeRideDowngradeDeferred = false,
                    showOfflineRecheckBanner = false,
                    showFoundingLifetimeOffer = showLifetimeOffer,
                )
            }

            // Day 15+ offline grace elapsed: protect an already-active Ride (never resurrect Pro for
            // a brand-new Ride started AFTER downgrade was already applied while idle).
            if (isRideActive && !baseState.downgradeAppliedWhileIdle) {
                return EntitlementEvaluation(
                    accessState = AccessState.PRO_OFFLINE_GRACE,
                    updatedState = baseState.copy(
                        deferredDowngradePending = true,
                        maxSeenWallClockMs = now,
                    ),
                    effectiveNowEpochMs = now,
                    graceUntilEpochMs = graceUntil,
                    trialReminderAtEpochMs = null,
                    activeRideDowngradeDeferred = true,
                    showOfflineRecheckBanner = false,
                    showFoundingLifetimeOffer = showLifetimeOffer,
                )
            }

            return EntitlementEvaluation(
                accessState = AccessState.FREE,
                updatedState = baseState.copy(
                    deferredDowngradePending = false,
                    downgradeAppliedWhileIdle = true,
                    maxSeenWallClockMs = now,
                ),
                effectiveNowEpochMs = now,
                graceUntilEpochMs = graceUntil,
                trialReminderAtEpochMs = null,
                activeRideDowngradeDeferred = false,
                showOfflineRecheckBanner = true,
                showFoundingLifetimeOffer = showLifetimeOffer,
            )
        }

        return EntitlementEvaluation(
            accessState = AccessState.FREE,
            updatedState = baseState.copy(maxSeenWallClockMs = now),
            effectiveNowEpochMs = now,
            graceUntilEpochMs = null,
            trialReminderAtEpochMs = null,
            activeRideDowngradeDeferred = false,
            showOfflineRecheckBanner = false,
            showFoundingLifetimeOffer = showLifetimeOffer,
        )
    }

    private fun downgradeToFreeOrDeferMidRide(
        baseState: PersistedEntitlementState,
        accountId: String,
        now: Long,
        isRideActive: Boolean,
        previouslyHadPro: Boolean,
        showLifetimeOffer: Boolean,
    ): EntitlementEvaluation {
        val deferDowngrade = isRideActive && previouslyHadPro
        val cleared = baseState.copy(
            planType = PlanType.NONE,
            paidThroughEpochMs = null,
            lastVerifiedOnlineEpochMs = null,
            trialEndsAtEpochMs = null,
            isPendingPurchase = false,
            deferredDowngradePending = deferDowngrade,
            downgradeAppliedWhileIdle = !deferDowngrade,
            maxSeenWallClockMs = now,
            activeAccountId = accountId,
        )
        return EntitlementEvaluation(
            accessState = if (deferDowngrade) AccessState.PRO_OFFLINE_GRACE else AccessState.FREE,
            updatedState = cleared,
            effectiveNowEpochMs = now,
            graceUntilEpochMs = null,
            trialReminderAtEpochMs = null,
            activeRideDowngradeDeferred = deferDowngrade,
            showOfflineRecheckBanner = false,
            showFoundingLifetimeOffer = showLifetimeOffer,
        )
    }

    private fun hasPersistedProEntitlement(
        state: PersistedEntitlementState,
        now: Long,
    ): Boolean {
        if (state.deferredDowngradePending) return true
        if (state.planType == PlanType.FOUNDING_LIFETIME) return true
        if (!state.planType.isRecurringOrTrial) return false
        val graceUntil = computeGraceUntil(state.paidThroughEpochMs, state.lastVerifiedOnlineEpochMs) ?: return false
        // Preserve mid-Ride continuity when an active Ride crosses the grace boundary and the first
        // post-grace check arrives online (unless downgrade was already finalized while idle).
        return now <= graceUntil || !state.downgradeAppliedWhileIdle
    }

    private fun countActiveQuestUsages(usages: List<Long>, now: Long): Int {
        val windowStart = now - QUEST_QUOTA_WINDOW_MS
        return usages.count { it > windowStart && it <= now }
    }

    private fun pruneExpiredQuestUsages(usages: List<Long>, now: Long): List<Long> {
        val windowStart = now - QUEST_QUOTA_WINDOW_MS
        return usages.filter { it > windowStart && it <= now }
    }

    companion object {
        const val DAY_MS: Long = 24L * 60L * 60L * 1_000L
        const val OFFLINE_GRACE_DURATION_MS: Long = 14L * DAY_MS
        const val TRIAL_REMINDER_LEAD_MS: Long = 3L * DAY_MS
        const val QUEST_QUOTA_WINDOW_MS: Long = 30L * DAY_MS
        const val HOME_PACK_SWITCH_COOLDOWN_MS: Long = 30L * DAY_MS
        const val FREE_SMART_QUESTS_PER_MONTH: Int = 3
        const val FREE_MAX_PRIVACY_ZONES: Int = 1
        const val PRO_MAX_PRIVACY_ZONES: Int = 3
        const val FREE_MAX_DOWNLOADED_PACKS: Int = 1
    }
}
