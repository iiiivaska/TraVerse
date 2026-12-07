package com.traverse.adapters.billing

import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.ports.EntitlementProvider
import com.traverse.domain.ports.RedactorPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

data class RevenueCatConfig(
    val apiKey: String,
    val appUserId: String,
    val useStoreKit2: Boolean = true,
) {
    init {
        require(apiKey.isNotBlank() && !apiKey.contains("YOUR_", ignoreCase = true)) {
            "RevenueCat API key must be non-blank"
        }
        // INVARIANT: ADR-004 §4.2 — RevenueCat appUserId must be anonymous (never email or HealthKit ID).
        require(appUserId.isNotBlank() && !appUserId.contains("@") && !appUserId.contains("healthkit", ignoreCase = true)) {
            "RevenueCat appUserId must be a non-blank anonymous identifier"
        }
    }

    override fun toString(): String =
        "RevenueCatConfig(apiKey=${TraVerseRedactor.REDACTED_SECRET}, appUserId=$appUserId, useStoreKit2=$useStoreKit2)"
}

data class RevenueCatCustomerSnapshot(
    val appUserId: String,
    val isFromCache: Boolean,
    val activeProductIds: Set<String> = emptySet(),
    val purchasedNonConsumableIds: Set<String> = emptySet(),
    val paidThroughEpochMs: Long? = null,
    val isInTrialPeriod: Boolean = false,
    val trialEndsAtEpochMs: Long? = null,
    val isPendingPurchase: Boolean = false,
    val isRevokedOrRefunded: Boolean = false,
    val foundingLifetimeOfferEnabled: Boolean? = null,
)

interface RevenueCatClient {
    suspend fun fetchCustomerSnapshot(): RevenueCatCustomerSnapshot?
}

class RevenueCatEntitlementAdapter(
    private val client: RevenueCatClient,
    private val redactor: RedactorPort,
    private val timeoutMs: Long = DEFAULT_FETCH_TIMEOUT_MS,
    private val onDiagnostic: ((String) -> Unit)? = null,
) : EntitlementProvider {
    init {
        require(timeoutMs > 0L) { "timeoutMs must be positive" }
    }

    override suspend fun fetchRemoteSnapshot(): RemoteEntitlementSnapshot? {
        val raw = try {
            withTimeoutOrNull(timeoutMs) {
                client.fetchCustomerSnapshot()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Exception) {
            // INVARIANT: ADR-004 fail-open — offline/SDK failures return null so EntitlementEngine holds 14d grace.
            val summary = if (redactor is TraVerseRedactor) {
                redactor.redactThrowable(err)
            } else {
                redactor.redactMessage(err.message ?: err::class.simpleName.orEmpty())
            }
            emitDiagnostic("RevenueCat fetch failed (fail-open): $summary")
            return null
        }

        if (raw == null) {
            emitDiagnostic("RevenueCat fetch returned empty or timed out (fail-open)")
            return null
        }
        if (raw.appUserId.isBlank()) {
            emitDiagnostic("RevenueCat snapshot rejected: blank appUserId")
            return null
        }

        return mapSnapshot(raw)
    }

    private fun mapSnapshot(raw: RevenueCatCustomerSnapshot): RemoteEntitlementSnapshot {
        // INVARIANT: ADR-004 §2.2 anti-loop — cached/offline reads MUST set isOnlineVerification = false.
        val isOnline = !raw.isFromCache
        val offerEnabled = isOnline && (raw.foundingLifetimeOfferEnabled == true)

        if (raw.isRevokedOrRefunded) {
            return RemoteEntitlementSnapshot(
                accountId = raw.appUserId,
                isOnlineVerification = isOnline,
                planType = PlanType.NONE,
                isRevokedOrRefunded = true,
                foundingLifetimeOfferEnabled = offerEnabled,
            )
        }
        if (raw.isPendingPurchase) {
            return RemoteEntitlementSnapshot(
                accountId = raw.appUserId,
                isOnlineVerification = isOnline,
                planType = PlanType.NONE,
                isPending = true,
                foundingLifetimeOfferEnabled = offerEnabled,
            )
        }

        val hasLifetime = ProductSku.FOUNDING_LIFETIME.productId in raw.purchasedNonConsumableIds ||
            ProductSku.FOUNDING_LIFETIME.productId in raw.activeProductIds
        val hasAnnual = ProductSku.PRO_ANNUAL.productId in raw.activeProductIds
        val hasMonthly = ProductSku.PRO_MONTHLY.productId in raw.activeProductIds

        val planType = when {
            hasLifetime -> PlanType.FOUNDING_LIFETIME
            hasAnnual && raw.isInTrialPeriod -> PlanType.PRO_TRIAL_ANNUAL
            hasAnnual -> PlanType.PRO_ANNUAL
            hasMonthly -> PlanType.PRO_MONTHLY
            else -> PlanType.NONE
        }

        return RemoteEntitlementSnapshot(
            accountId = raw.appUserId,
            isOnlineVerification = isOnline,
            planType = planType,
            paidThroughEpochMs = if (planType == PlanType.FOUNDING_LIFETIME) null else raw.paidThroughEpochMs,
            trialEndsAtEpochMs = if (planType == PlanType.PRO_TRIAL_ANNUAL) {
                raw.trialEndsAtEpochMs ?: raw.paidThroughEpochMs
            } else {
                null
            },
            isPending = false,
            isRevokedOrRefunded = false,
            foundingLifetimeOfferEnabled = offerEnabled,
        )
    }

    private fun emitDiagnostic(message: String) {
        onDiagnostic?.invoke(redactor.redactMessage(message))
    }

    companion object {
        const val DEFAULT_FETCH_TIMEOUT_MS: Long = 5_000L
    }
}
