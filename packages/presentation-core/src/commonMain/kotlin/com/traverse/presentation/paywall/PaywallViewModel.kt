package com.traverse.presentation.paywall

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.EntitlementEvaluation
import com.traverse.domain.entitlements.PlanType
import com.traverse.domain.entitlements.ProductSku
import com.traverse.domain.entitlements.RemoteEntitlementSnapshot
import com.traverse.domain.ports.EntitlementProvider
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.InFlightGate
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public sealed interface BillingActionResult {
    public data class Success(val snapshot: RemoteEntitlementSnapshot) : BillingActionResult

    public data object Pending : BillingActionResult

    public data object Cancelled : BillingActionResult

    public data class Failure(val message: String) : BillingActionResult
}

public interface BillingActionPort {
    public suspend fun purchase(sku: ProductSku): BillingActionResult

    public suspend fun restorePurchases(): BillingActionResult
}

public data class FreeTierLimits(
    val maxHomeRegionPacks: Int = EntitlementEngine.FREE_MAX_DOWNLOADED_PACKS,
    val smartQuestsPerMonth: Int = EntitlementEngine.FREE_SMART_QUESTS_PER_MONTH,
    val maxPrivacyZones: Int = EntitlementEngine.FREE_MAX_PRIVACY_ZONES,
    val maxPrimaryBikes: Int = 1,
    val unlimitedRecordingAndImport: Boolean = true,
)

public data class PaywallUiState(
    val isLoading: Boolean = false,
    val isPurchaseInProgress: Boolean = false,
    val isRestoreInProgress: Boolean = false,
    val isPurchasePending: Boolean = false,
    val accessState: AccessState = AccessState.FREE,
    val planType: PlanType = PlanType.NONE,
    val isOfflineGraceExpired: Boolean = false,
    val graceUntilEpochMs: Long? = null,
    val trialReminderAtEpochMs: Long? = null,
    val isRideActive: Boolean = false,
    val activeRideDowngradeDeferred: Boolean = false,
    val showOfflineRecheckBanner: Boolean = false,
    val showFoundingLifetimeOffer: Boolean = false,
    val availableSkus: List<ProductSku> = listOf(ProductSku.PRO_ANNUAL, ProductSku.PRO_MONTHLY),
    val selectedSku: ProductSku = ProductSku.PRO_ANNUAL,
    val remainingFreeSmartQuests: Int = EntitlementEngine.FREE_SMART_QUESTS_PER_MONTH,
    val freeLimits: FreeTierLimits = FreeTierLimits(),
    val zeroDataLockInGuaranteed: Boolean = true,
    val errorMessage: String? = null,
)

public sealed interface PaywallIntent {
    public data class Load(val isRideActive: Boolean = false) : PaywallIntent

    public data class RefreshEntitlement(val isRideActive: Boolean = false) : PaywallIntent

    public data class SetActiveRideStatus(val isRideActive: Boolean) : PaywallIntent

    public data class SelectSku(val sku: ProductSku) : PaywallIntent

    public data object PurchaseSelectedSku : PaywallIntent

    public data object RestorePurchases : PaywallIntent

    public data object ContinueFree : PaywallIntent

    public data object DismissError : PaywallIntent
}

public sealed interface PaywallEffect {
    public data class PurchaseCompleted(val accessState: AccessState) : PaywallEffect

    public data object PurchasePending : PaywallEffect

    public data class RestoreCompleted(
        val accessState: AccessState,
        val restoredPro: Boolean,
    ) : PaywallEffect

    public data class TrialReminderScheduled(val triggerAtEpochMs: Long) : PaywallEffect

    public data object Dismissed : PaywallEffect
}

public class PaywallViewModel(
    private val storagePort: StoragePort,
    private val entitlementProvider: EntitlementProvider,
    private val billingActions: BillingActionPort,
    private val entitlementEngine: EntitlementEngine,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
) : StateViewModel<PaywallUiState, PaywallEffect>(
    initialState = PaywallUiState(),
    scope = scope,
) {
    private val billingGate = InFlightGate()
    private var loadJob: Job? = null
    private var reconcileGeneration: Long = 0L

    public fun onIntent(intent: PaywallIntent) {
        when (intent) {
            is PaywallIntent.Load -> reconcileFromStorage(fetchRemote = false, isRideActive = intent.isRideActive)
            is PaywallIntent.RefreshEntitlement ->
                reconcileFromStorage(fetchRemote = true, isRideActive = intent.isRideActive)

            is PaywallIntent.SetActiveRideStatus ->
                reconcileFromStorage(fetchRemote = false, isRideActive = intent.isRideActive)

            is PaywallIntent.SelectSku -> selectSku(intent.sku)
            PaywallIntent.PurchaseSelectedSku -> purchaseSelectedSku()
            PaywallIntent.RestorePurchases -> restorePurchases()
            PaywallIntent.ContinueFree -> tryEmitEffect(PaywallEffect.Dismissed)
            PaywallIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun reconcileFromStorage(fetchRemote: Boolean, isRideActive: Boolean) {
        val generation = ++reconcileGeneration
        loadJob?.cancel()
        updateState { it.copy(isLoading = true, isRideActive = isRideActive, errorMessage = null) }
        loadJob = viewModelScope.launch {
            try {
                val result = runCancellableCatching {
                    val persisted = storagePort.getEntitlementState()
                    val quota = storagePort.getQuotaState()
                    val remote = if (fetchRemote) {
                        // WHY: offline fetch failure must fall back to null so 14-day grace evaluates cleanly without breaking offline UX.
                        runCancellableCatching { entitlementProvider.fetchRemoteSnapshot() }.getOrNull()
                    } else {
                        null
                    }
                    // WHY: discard stale refresh before writing storage so a concurrent purchase/restore cannot be overwritten by an older FREE snapshot.
                    if (generation != reconcileGeneration) return@runCancellableCatching null
                    val liveRideActive = currentState.isRideActive
                    val evaluation = entitlementEngine.reconcile(
                        persisted = persisted,
                        remote = remote,
                        isRideActive = liveRideActive,
                    )
                    storagePort.saveEntitlementState(evaluation.updatedState)
                    evaluation to entitlementEngine.remainingFreeSmartQuests(quota)
                }
                if (generation != reconcileGeneration) return@launch
                result.fold(
                    onSuccess = { evaluated ->
                        if (evaluated != null) {
                            val (evaluation, remainingQuests) = evaluated
                            applyEvaluation(evaluation, remainingQuests)
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to load subscription status"))
                        }
                    },
                )
            } finally {
                if (generation == reconcileGeneration) {
                    updateState { it.copy(isLoading = false) }
                }
            }
        }
    }

    private fun selectSku(sku: ProductSku) {
        if (sku == ProductSku.FOUNDING_LIFETIME && !currentState.showFoundingLifetimeOffer) {
            updateState { it.copy(errorMessage = "Founding Lifetime offer is currently unavailable") }
            return
        }
        updateState { it.copy(selectedSku = sku, errorMessage = null) }
    }

    private fun purchaseSelectedSku() {
        val sku = currentState.selectedSku
        if (sku == ProductSku.FOUNDING_LIFETIME && !currentState.showFoundingLifetimeOffer) {
            updateState { it.copy(errorMessage = "Founding Lifetime offer is currently unavailable") }
            return
        }
        if (!billingGate.tryAcquire()) return

        invalidateInFlightReconcile()
        viewModelScope.launch {
            updateState { it.copy(isPurchaseInProgress = true, errorMessage = null) }
            try {
                val actionResult = runCancellableCatching { billingActions.purchase(sku) }
                val outcome = actionResult.getOrElse { error ->
                    updateState { it.copy(errorMessage = scrubError(redactor, error, "Purchase failed")) }
                    return@launch
                }
                handleBillingOutcome(outcome = outcome, isRestore = false)
            } finally {
                updateState { it.copy(isPurchaseInProgress = false) }
                billingGate.release()
            }
        }
    }

    private fun restorePurchases() {
        if (!billingGate.tryAcquire()) return

        invalidateInFlightReconcile()
        viewModelScope.launch {
            updateState { it.copy(isRestoreInProgress = true, errorMessage = null) }
            try {
                val actionResult = runCancellableCatching { billingActions.restorePurchases() }
                val outcome = actionResult.getOrElse { error ->
                    updateState { it.copy(errorMessage = scrubError(redactor, error, "Restore Purchases failed")) }
                    return@launch
                }
                handleBillingOutcome(outcome = outcome, isRestore = true)
            } finally {
                updateState { it.copy(isRestoreInProgress = false) }
                billingGate.release()
            }
        }
    }

    private suspend fun handleBillingOutcome(
        outcome: BillingActionResult,
        isRestore: Boolean,
    ) {
        when (outcome) {
            is BillingActionResult.Success -> {
                invalidateInFlightReconcile()
                val reconcileResult = runCancellableCatching {
                    val persisted = storagePort.getEntitlementState()
                    val quota = storagePort.getQuotaState()
                    // INVARIANT: read live isRideActive at reconciliation time so ADR-004 mid-ride protection holds if a Ride started while billing was in flight.
                    val liveRideActive = currentState.isRideActive
                    val evaluation = entitlementEngine.reconcile(
                        persisted = persisted,
                        remote = outcome.snapshot,
                        isRideActive = liveRideActive,
                    )
                    storagePort.saveEntitlementState(evaluation.updatedState)
                    evaluation to entitlementEngine.remainingFreeSmartQuests(quota)
                }
                reconcileResult.fold(
                    onSuccess = { (evaluation, remainingQuests) ->
                        applyEvaluation(evaluation, remainingQuests)
                        evaluation.trialReminderAtEpochMs?.let { reminderAt ->
                            emitEffect(PaywallEffect.TrialReminderScheduled(reminderAt))
                        }
                        if (isRestore) {
                            emitEffect(
                                PaywallEffect.RestoreCompleted(
                                    accessState = evaluation.accessState,
                                    restoredPro = evaluation.accessState.hasProAccess,
                                ),
                            )
                        } else {
                            emitEffect(PaywallEffect.PurchaseCompleted(evaluation.accessState))
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to persist entitlement"))
                        }
                    },
                )
            }

            BillingActionResult.Pending -> {
                invalidateInFlightReconcile()
                val pendingResult = runCancellableCatching {
                    val persisted = storagePort.getEntitlementState()
                    val quota = storagePort.getQuotaState()
                    val liveRideActive = currentState.isRideActive
                    val existingEval = entitlementEngine.reconcile(
                        persisted = persisted,
                        remote = null,
                        isRideActive = liveRideActive,
                    )
                    // INVARIANT: a PENDING new purchase/upgrade never revokes an already-active Pro entitlement and never grants Pro prematurely to a Free user (ADR-004 §2.2).
                    val evaluation = if (existingEval.accessState.hasProAccess) {
                        existingEval
                    } else {
                        val pendingSnapshot = RemoteEntitlementSnapshot(
                            accountId = persisted.activeAccountId ?: "pending",
                            isOnlineVerification = true,
                            planType = PlanType.NONE,
                            isPending = true,
                        )
                        val eval = entitlementEngine.reconcile(
                            persisted = persisted,
                            remote = pendingSnapshot,
                            isRideActive = liveRideActive,
                        )
                        storagePort.saveEntitlementState(eval.updatedState)
                        eval
                    }
                    evaluation to entitlementEngine.remainingFreeSmartQuests(quota)
                }
                pendingResult.fold(
                    onSuccess = { (evaluation, remainingQuests) ->
                        applyEvaluation(evaluation, remainingQuests, pendingOverride = true)
                        emitEffect(PaywallEffect.PurchasePending)
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(errorMessage = scrubError(redactor, error, "Failed to update pending status"))
                        }
                    },
                )
            }

            BillingActionResult.Cancelled -> Unit

            is BillingActionResult.Failure -> {
                val scrubbed = redactor.redactMessage(outcome.message).ifBlank { "Billing operation failed" }
                updateState { it.copy(errorMessage = scrubbed) }
            }
        }
    }

    private fun invalidateInFlightReconcile() {
        reconcileGeneration++
        loadJob?.cancel()
        loadJob = null
        updateState { it.copy(isLoading = false) }
    }

    private fun applyEvaluation(
        evaluation: EntitlementEvaluation,
        remainingFreeQuests: Int,
        pendingOverride: Boolean? = null,
    ) {
        val skus = buildList {
            add(ProductSku.PRO_ANNUAL)
            add(ProductSku.PRO_MONTHLY)
            if (evaluation.showFoundingLifetimeOffer) {
                add(ProductSku.FOUNDING_LIFETIME)
            }
        }
        updateState { current ->
            val resolvedSelectedSku = if (current.selectedSku in skus) current.selectedSku else ProductSku.PRO_ANNUAL
            current.copy(
                isPurchasePending = pendingOverride ?: (evaluation.accessState == AccessState.PENDING_UI),
                accessState = evaluation.accessState,
                planType = evaluation.updatedState.planType,
                isOfflineGraceExpired = evaluation.showOfflineRecheckBanner,
                graceUntilEpochMs = evaluation.graceUntilEpochMs,
                trialReminderAtEpochMs = evaluation.trialReminderAtEpochMs,
                activeRideDowngradeDeferred = evaluation.activeRideDowngradeDeferred,
                showOfflineRecheckBanner = evaluation.showOfflineRecheckBanner,
                showFoundingLifetimeOffer = evaluation.showFoundingLifetimeOffer,
                availableSkus = skus,
                selectedSku = resolvedSelectedSku,
                remainingFreeSmartQuests = remainingFreeQuests,
                zeroDataLockInGuaranteed = true,
                errorMessage = null,
            )
        }
    }
}
