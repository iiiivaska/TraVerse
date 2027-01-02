package com.traverse.domain.ports

import com.traverse.domain.entitlements.PersistedEntitlementState
import com.traverse.domain.entitlements.QuotaState

interface QuotaTransactions {
    fun editQuota(transform: (QuotaState, PersistedEntitlementState) -> QuotaState): QuotaState
}

suspend fun StoragePort.updateQuota(
    transform: (QuotaState, PersistedEntitlementState) -> QuotaState,
): QuotaState {
    check(this is QuotaTransactions) { "A quota writer must support transactional updates" }
    return editQuota(transform)
}
