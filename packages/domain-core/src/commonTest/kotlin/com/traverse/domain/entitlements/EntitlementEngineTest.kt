package com.traverse.domain.entitlements

import com.traverse.domain.model.PrivacyZone
import com.traverse.domain.model.PrivacyZoneKind
import com.traverse.domain.model.RegionPack
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.Clock
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntitlementEngineTest {
    private val dayMs = EntitlementEngine.DAY_MS
    private val t0 = 1_765_000_000_000L

    @Test
    fun freshInstallDefaultsToFreeAndFoundingLifetimeOfferIsDefaultClosed() {
        val engine = EntitlementEngine(Clock { t0 })
        val eval = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = null,
        )
        assertEquals(AccessState.FREE, eval.accessState)
        assertFalse(eval.accessState.hasProAccess)
        assertFalse(eval.showFoundingLifetimeOffer)
        assertFalse(eval.showOfflineRecheckBanner)
    }

    @Test
    fun trialLifecycleSchedulesDay11ReminderRenewsToActiveAndHandlesCancellation() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        // Trial Day 1
        val trialEnd = t0 + 14L * dayMs
        val day1 = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_TRIAL_ANNUAL,
                trialEndsAtEpochMs = trialEnd,
                paidThroughEpochMs = trialEnd,
            ),
        )
        assertEquals(AccessState.PRO_TRIAL, day1.accessState)
        assertTrue(day1.accessState.hasProAccess)
        assertEquals(t0 + 11L * dayMs, day1.trialReminderAtEpochMs)
        assertEquals(t0, day1.updatedState.lastVerifiedOnlineEpochMs)

        // Trial Day 15: renewed to paid annual
        now = t0 + 15L * dayMs
        val renewedPaidThrough = now + 365L * dayMs
        val renewed = engine.reconcile(
            persisted = day1.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = renewedPaidThrough,
            ),
        )
        assertEquals(AccessState.PRO_ACTIVE, renewed.accessState)
        assertEquals(renewedPaidThrough, renewed.updatedState.paidThroughEpochMs)
        assertEquals(now, renewed.updatedState.lastVerifiedOnlineEpochMs)

        // Trial Day 15: canceled scenario (separate path)
        val canceled = engine.reconcile(
            persisted = day1.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.NONE,
            ),
            isRideActive = false,
        )
        assertEquals(AccessState.FREE, canceled.accessState)
        assertFalse(canceled.accessState.hasProAccess)
    }

    @Test
    fun offlineGraceUsesMaxFormulaAndAntiLoopNeverExtendsLastVerifiedOnline() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        // Online verification on Day 0; subscription paidThrough Day 5.
        val paidThrough = t0 + 5L * dayMs
        val online = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = paidThrough,
            ),
        )
        assertEquals(AccessState.PRO_ACTIVE, online.accessState)
        // graceUntil = max(t0 + 5d, t0 + 14d) = t0 + 14d
        assertEquals(t0 + 14L * dayMs, online.graceUntilEpochMs)

        // Day 10 offline, receiving stale cached snapshot (isOnlineVerification = false)
        now = t0 + 10L * dayMs
        val staleCached = RemoteEntitlementSnapshot(
            accountId = "acct-1",
            isOnlineVerification = false,
            planType = PlanType.PRO_MONTHLY,
            paidThroughEpochMs = paidThrough,
        )
        val day10 = engine.reconcile(persisted = online.updatedState, remote = staleCached)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, day10.accessState)
        assertTrue(day10.accessState.hasProAccess)
        // Anti-loop invariant: lastVerifiedOnline MUST NOT move to Day 10!
        assertEquals(t0, day10.updatedState.lastVerifiedOnlineEpochMs)
        assertEquals(t0 + 14L * dayMs, day10.graceUntilEpochMs)

        // Day 14 exact boundary: still in offline grace
        now = t0 + 14L * dayMs
        val day14 = engine.reconcile(persisted = day10.updatedState, remote = null)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, day14.accessState)

        // Day 15 (past 14d): grace expired -> FREE + calm recheck banner
        now = t0 + 15L * dayMs
        val day15 = engine.reconcile(persisted = day14.updatedState, remote = null, isRideActive = false)
        assertEquals(AccessState.FREE, day15.accessState)
        assertTrue(day15.showOfflineRecheckBanner)
    }

    @Test
    fun paidThroughLongerThan14DaysExtendsGraceUntilPaidThrough() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        val paidThrough = t0 + 30L * dayMs
        val online = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = paidThrough,
            ),
        )
        assertEquals(paidThrough, online.graceUntilEpochMs)

        // Day 25 offline: past lastVerified+14d, still <= paidThrough -> PRO_OFFLINE_GRACE
        now = t0 + 25L * dayMs
        val day25 = engine.reconcile(persisted = online.updatedState, remote = null)
        assertEquals(AccessState.PRO_OFFLINE_GRACE, day25.accessState)
    }

    @Test
    fun hypothesis1ClockRollbackNeverExtendsExpiredGraceAndNeverRefundsFreeQuotas() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        // Verify Pro online at t0 (paidThrough t0 + 5d -> graceUntil = t0 + 14d)
        val online = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = t0 + 5L * dayMs,
            ),
        )
        // Advance to Day 16 -> grace expires, maxSeenWallClockMs ratchets to Day 16
        now = t0 + 16L * dayMs
        val expired = engine.reconcile(persisted = online.updatedState, remote = null)
        assertEquals(AccessState.FREE, expired.accessState)
        assertEquals(t0 + 16L * dayMs, expired.updatedState.maxSeenWallClockMs)

        // Roll system clock back to Day 3!
        now = t0 + 3L * dayMs
        val afterRollback = engine.reconcile(persisted = expired.updatedState, remote = null)
        assertEquals(AccessState.FREE, afterRollback.accessState, "Clock rollback must NOT revive expired grace")
        assertEquals(t0 + 16L * dayMs, afterRollback.effectiveNowEpochMs)

        // Now test Free Quest quotas & Home Region Pack switch cooldown under clock rollback
        var quota = QuotaState(homeRegionPackId = "de-berlin", maxSeenWallClockMs = t0)
        now = t0 + 1L * dayMs
        // Spend all 3 monthly smart quests
        repeat(3) {
            assertEquals(
                QuestAccessDecision.Allowed(consumesMonthlyQuota = true),
                engine.canGenerateQuest(AccessState.FREE, quota, "de-berlin"),
            )
            quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = true)
        }
        assertEquals(0, engine.remainingFreeSmartQuests(quota))
        assertEquals(
            QuestAccessDecision.Denied(QuestDenialReason.MONTHLY_QUEST_QUOTA_EXCEEDED),
            engine.canGenerateQuest(AccessState.FREE, quota, "de-berlin"),
        )

        // Roll clock backward by 60 days — quotas must NOT be refunded!
        now = t0 - 60L * dayMs
        assertEquals(0, engine.remainingFreeSmartQuests(quota))
        assertEquals(
            QuestAccessDecision.Denied(QuestDenialReason.MONTHLY_QUEST_QUOTA_EXCEEDED),
            engine.canGenerateQuest(AccessState.FREE, quota, "de-berlin"),
        )

        // Switch Home pack once, then roll clock back — 30-day cooldown must still block switch
        now = t0 + 2L * dayMs
        val switched = engine.switchHomeRegionPack(AccessState.FREE, quota, "fr-paris")
        assertTrue(switched is HomePackSwitchResult.Switched)
        quota = switched.updatedQuota

        now = t0 - 45L * dayMs
        val blockedSwitch = engine.switchHomeRegionPack(AccessState.FREE, quota, "es-madrid")
        assertTrue(blockedSwitch is HomePackSwitchResult.CooldownActive)
        assertEquals(EntitlementEngine.HOME_PACK_SWITCH_COOLDOWN_MS, blockedSwitch.remainingCooldownMs)
    }

    @Test
    fun midRideProtectionPreventsDowngradeUntilRideEnds() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        val online = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = t0 + 2L * dayMs,
            ),
        )

        // Day 15 during an active Ride -> stays active until Ride completes
        now = t0 + 15L * dayMs
        val duringRide = engine.reconcile(
            persisted = online.updatedState,
            remote = null,
            isRideActive = true,
        )
        assertEquals(AccessState.PRO_OFFLINE_GRACE, duringRide.accessState)
        assertTrue(duringRide.accessState.hasProAccess)
        assertTrue(duringRide.activeRideDowngradeDeferred)
        assertFalse(duringRide.showOfflineRecheckBanner)

        // Ride ends -> graceful downgrade to FREE + calm recheck banner
        val afterRide = engine.reconcile(
            persisted = duringRide.updatedState,
            remote = null,
            isRideActive = false,
        )
        assertEquals(AccessState.FREE, afterRide.accessState)
        assertFalse(afterRide.activeRideDowngradeDeferred)
        assertTrue(afterRide.showOfflineRecheckBanner)

        // Starting a brand-new Ride on Day 16 AFTER idle downgrade must NOT resurrect Pro!
        now = t0 + 16L * dayMs
        val newRideAfterDowngrade = engine.reconcile(
            persisted = afterRide.updatedState,
            remote = null,
            isRideActive = true,
        )
        assertEquals(AccessState.FREE, newRideAfterDowngrade.accessState)
        assertFalse(newRideAfterDowngrade.accessState.hasProAccess)
        assertFalse(newRideAfterDowngrade.activeRideDowngradeDeferred)

        // Online expiration during an active Ride stays deferred across multiple offline ticks until Ride ends!
        now = t0
        val activeOnline = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-2",
                isOnlineVerification = true,
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = t0 + 5L * dayMs,
            ),
        )
        now = t0 + 5L * dayMs
        val canceledMidRideTick1 = engine.reconcile(
            persisted = activeOnline.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-2",
                isOnlineVerification = true,
                planType = PlanType.NONE,
            ),
            isRideActive = true,
        )
        assertTrue(canceledMidRideTick1.accessState.hasProAccess)
        assertTrue(canceledMidRideTick1.activeRideDowngradeDeferred)

        // Tick 2 (offline, still in the SAME Ride) MUST remain protected!
        now = t0 + 5L * dayMs + 60_000L
        val canceledMidRideTick2 = engine.reconcile(
            persisted = canceledMidRideTick1.updatedState,
            remote = null,
            isRideActive = true,
        )
        assertTrue(canceledMidRideTick2.accessState.hasProAccess)
        assertTrue(canceledMidRideTick2.activeRideDowngradeDeferred)

        // Ride ends -> transitions cleanly to FREE
        val canceledAfterRide = engine.reconcile(
            persisted = canceledMidRideTick2.updatedState,
            remote = null,
            isRideActive = false,
        )
        assertEquals(AccessState.FREE, canceledAfterRide.accessState)
        assertFalse(canceledAfterRide.activeRideDowngradeDeferred)

        // Codex P0 regression: Ride started before grace expired; first check AFTER grace boundary arrives ONLINE
        // with planType = NONE -> must STILL defer downgrade while isRideActive = true (ADR-004 §2.2)!
        now = t0
        val proBeforeBoundary = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-3",
                isOnlineVerification = true,
                planType = PlanType.PRO_MONTHLY,
                paidThroughEpochMs = t0 + 2L * dayMs,
            ),
        )
        // Cross 14d grace boundary (Day 15) while Ride is active, and connectivity returns with online NONE
        now = t0 + 15L * dayMs
        val onlinePostGraceDuringRide = engine.reconcile(
            persisted = proBeforeBoundary.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-3",
                isOnlineVerification = true,
                planType = PlanType.NONE,
            ),
            isRideActive = true,
        )
        assertEquals(AccessState.PRO_OFFLINE_GRACE, onlinePostGraceDuringRide.accessState)
        assertTrue(onlinePostGraceDuringRide.accessState.hasProAccess)
        assertTrue(onlinePostGraceDuringRide.activeRideDowngradeDeferred)

        // Once the active Ride finishes, transition cleanly to FREE (and subsequent new Ride stays FREE)
        val onlinePostGraceAfterRide = engine.reconcile(
            persisted = onlinePostGraceDuringRide.updatedState,
            remote = null,
            isRideActive = false,
        )
        assertEquals(AccessState.FREE, onlinePostGraceAfterRide.accessState)
        assertFalse(onlinePostGraceAfterRide.activeRideDowngradeDeferred)

        val nextRideOnlineAfterIdleDowngrade = engine.reconcile(
            persisted = onlinePostGraceAfterRide.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-3",
                isOnlineVerification = true,
                planType = PlanType.NONE,
            ),
            isRideActive = true,
        )
        assertEquals(AccessState.FREE, nextRideOnlineAfterIdleDowngrade.accessState)
        assertFalse(nextRideOnlineAfterIdleDowngrade.accessState.hasProAccess)
    }

    @Test
    fun foundingLifetimeNeverExpiresOfflineIsDefaultClosedToPurchaseAndRevokesOnRefund() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })

        // Online with offer enabled -> visible
        val purchased = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.FOUNDING_LIFETIME,
                foundingLifetimeOfferEnabled = true,
            ),
        )
        assertEquals(AccessState.PRO_LIFETIME, purchased.accessState)
        assertTrue(purchased.showFoundingLifetimeOffer)
        assertNull(purchased.graceUntilEpochMs)

        // 5 years offline (offer default-closed when offline, yet owner still honored!)
        now = t0 + 1_825L * dayMs
        val offlineYearsLater = engine.reconcile(persisted = purchased.updatedState, remote = null)
        assertEquals(AccessState.PRO_LIFETIME, offlineYearsLater.accessState)
        assertTrue(offlineYearsLater.accessState.hasProAccess)
        assertFalse(offlineYearsLater.showFoundingLifetimeOffer)

        // Refund / chargeback revokes even PRO_LIFETIME on next online verification
        val refunded = engine.reconcile(
            persisted = offlineYearsLater.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.NONE,
                isRevokedOrRefunded = true,
            ),
        )
        assertEquals(AccessState.FREE, refunded.accessState)
        assertEquals(PlanType.NONE, refunded.updatedState.planType)
    }

    @Test
    fun pendingPurchaseNeverGrantsProAndAccountSwitchClearsCachedEntitlement() {
        val engine = EntitlementEngine(Clock { t0 })

        val pending = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_ANNUAL,
                isPending = true,
            ),
        )
        assertEquals(AccessState.PENDING_UI, pending.accessState)
        assertFalse(pending.accessState.hasProAccess)

        // Active Pro on acct-1
        val proAcct1 = engine.reconcile(
            persisted = PersistedEntitlementState(),
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-1",
                isOnlineVerification = true,
                planType = PlanType.PRO_ANNUAL,
                paidThroughEpochMs = t0 + 365L * dayMs,
            ),
        )
        assertEquals(AccessState.PRO_ACTIVE, proAcct1.accessState)

        // Switch to acct-2 offline/unentitled -> prior acct-1 cache cleared!
        val switchedToAcct2 = engine.reconcile(
            persisted = proAcct1.updatedState,
            remote = RemoteEntitlementSnapshot(
                accountId = "acct-2",
                isOnlineVerification = false,
                planType = PlanType.NONE,
            ),
        )
        assertEquals(AccessState.FREE, switchedToAcct2.accessState)
        assertEquals("acct-2", switchedToAcct2.updatedState.activeAccountId)

        // Explicit logout also clears cached state while keeping maxSeenWallClockMs
        val loggedOut = engine.onAccountLogout(proAcct1.updatedState)
        assertEquals(PlanType.NONE, loggedOut.planType)
        assertNull(loggedOut.activeAccountId)
        assertEquals(t0, loggedOut.maxSeenWallClockMs)
    }

    @Test
    fun freeQuotasExcludeFirstQuestAndFailedQuestsAndRespectHomePack() {
        var now = t0
        val engine = EntitlementEngine(Clock { now })
        var quota = QuotaState(homeRegionPackId = "de-berlin", maxSeenWallClockMs = t0)

        // Onboarding first quest is permanently free and does not consume monthly counter.
        val firstDecision = engine.canGenerateQuest(
            accessState = AccessState.FREE,
            quota = quota,
            targetRegionPackId = "de-berlin",
            isOnboardingFirstQuest = true,
        )
        assertEquals(QuestAccessDecision.Allowed(consumesMonthlyQuota = false), firstDecision)
        quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = true, succeeded = true)
        assertTrue(quota.onboardingFirstQuestUsed)
        assertEquals(3, engine.remainingFreeSmartQuests(quota))

        // Failed quest never decrements quota.
        quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = false)
        assertEquals(3, engine.remainingFreeSmartQuests(quota))

        // Outside Home Region Pack denied on Free, allowed on Pro.
        assertEquals(
            QuestAccessDecision.Denied(QuestDenialReason.OUTSIDE_HOME_REGION_PACK),
            engine.canGenerateQuest(AccessState.FREE, quota, "de-munich"),
        )
        assertEquals(
            QuestAccessDecision.Allowed(consumesMonthlyQuota = false),
            engine.canGenerateQuest(AccessState.PRO_ACTIVE, quota, "de-munich"),
        )

        // After 31 days, 30-day rolling quest slots replenish cleanly.
        repeat(3) {
            quota = engine.recordQuestGenerationResult(quota, isOnboardingFirstQuest = false, succeeded = true)
        }
        assertEquals(0, engine.remainingFreeSmartQuests(quota))
        now = t0 + 31L * dayMs
        assertEquals(3, engine.remainingFreeSmartQuests(quota))
    }

    @Test
    fun hypothesis4ProToFreePreservesExisting3PrivacyZonesAndDownloadedPacksWhileBlockingNewCreation() {
        val engine = EntitlementEngine(Clock { t0 })
        val rng = Random(5)
        val zones = List(3) { i ->
            PrivacyZone(
                id = UuidV7.generate(t0 + i, rng),
                name = "Zone $i",
                kind = if (i == 0) PrivacyZoneKind.HOME else PrivacyZoneKind.CUSTOM,
                centerLatDeg = 52.5 + i * 0.01,
                centerLonDeg = 13.35,
                radiusMeters = 500.0,
                jitterLatDeg = 0.0005,
                jitterLonDeg = 0.0005,
                createdAtMs = t0,
                active = true,
            )
        }
        val pack = RegionPack(
            packId = "de-munich",
            name = "Munich",
            packVersion = "2026.12.1",
            graphEpochId = "epoch-1",
            hexDenominatorVersion = 1,
            valhallaTileIds = listOf("2/000/100"),
            totalRideableHexCount = 10_000L,
            sizeBytes = 50_000_000L,
            isDownloaded = true,
            isHomePack = false,
        )

        // While Pro: can create up to 3 zones (3rd ok when 2 exist, 4th blocked)
        assertTrue(engine.canCreatePrivacyZone(AccessState.PRO_ACTIVE, existingZoneCount = 2))
        assertFalse(engine.canCreatePrivacyZone(AccessState.PRO_ACTIVE, existingZoneCount = 3))

        // After Pro -> Free downgrade: all 3 existing zones remain active & editable/deletable,
        // creating a 4th is blocked, and previously downloaded Region Packs remain viewable!
        zones.forEach { zone ->
            assertTrue(zone.active)
            assertTrue(engine.canEditOrDeletePrivacyZone(zone))
        }
        assertFalse(engine.canCreatePrivacyZone(AccessState.FREE, existingZoneCount = 3))
        assertTrue(engine.canViewDownloadedRegionPack(pack))
        assertFalse(engine.canDownloadNewRegionPack(AccessState.FREE, downloadedPackCount = 2))
        assertFalse(engine.canManageSecondaryBikes(AccessState.FREE))
        assertNotNull(pack.graphEpochId)
    }
}
