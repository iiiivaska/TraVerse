package com.traverse.presentation.packs

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.HomePackSwitchResult
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.RegionPack
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.presentation.core.StateViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

public data class RegionPackCatalogDescriptor(
    val packId: String,
    val displayName: String,
    val sizeBytes: Long,
    val totalRideableHexCount: Long = 0L,
    val packVersion: String = "v1",
    val graphEpochId: String = "epoch-default",
    val centerLatDeg: Double? = null,
    val centerLonDeg: Double? = null,
    val minLatDeg: Double? = null,
    val maxLatDeg: Double? = null,
    val minLonDeg: Double? = null,
    val maxLonDeg: Double? = null,
)

public object RegionPackDisplayNames {
    private val KNOWN_NAMES_RU: Map<String, String> = mapOf(
        "ru-mow-moscow" to "Москва",
        "ru-mow-moscow-center" to "Москва · Центр",
        "ru-spe-saint-petersburg" to "Санкт-Петербург",
        "by-hm-minsk" to "Минск",
    )

    private val KNOWN_NAMES_EN: Map<String, String> = mapOf(
        "ru-mow-moscow" to "Moscow",
        "ru-mow-moscow-center" to "Moscow · Center",
        "ru-spe-saint-petersburg" to "Saint Petersburg",
        "by-hm-minsk" to "Minsk",
    )

    public val DEFAULT_FALLBACK_CATALOG: List<RegionPackCatalogDescriptor> = listOf(
        RegionPackCatalogDescriptor(
            packId = "ru-mow-moscow",
            displayName = "Москва",
            sizeBytes = 94L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-mow-moscow-center",
            displayName = "Москва · Центр",
            sizeBytes = 20L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 55.7539,
            centerLonDeg = 37.6208,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-spe-saint-petersburg",
            displayName = "Санкт-Петербург",
            sizeBytes = 98L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 59.9343,
            centerLonDeg = 30.3351,
        ),
        RegionPackCatalogDescriptor(
            packId = "by-hm-minsk",
            displayName = "Минск",
            sizeBytes = 61L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 53.9006,
            centerLonDeg = 27.5590,
            minLatDeg = 53.80,
            maxLatDeg = 53.99,
            minLonDeg = 27.32,
            maxLonDeg = 27.74,
        ),
    )

    public fun localizedName(packId: String, fallbackName: String? = null): String {
        KNOWN_NAMES_RU[packId]?.let { return it }
        val trimmed = fallbackName?.trim()
        return if (!trimmed.isNullOrEmpty()) trimmed else packId
    }

    public fun localizedNameEn(packId: String, fallbackName: String? = null): String {
        KNOWN_NAMES_EN[packId]?.let { return it }
        val trimmed = fallbackName?.trim()
        return if (!trimmed.isNullOrEmpty()) trimmed else packId
    }
}

public sealed interface RegionPackDownloadOutcome {
    public data class Installed(val pack: RegionPack) : RegionPackDownloadOutcome

    public data object Cancelled : RegionPackDownloadOutcome

    public data class Failure(val message: String) : RegionPackDownloadOutcome
}

public interface RegionPackTransferPort {
    public suspend fun loadCatalog(): List<RegionPackCatalogDescriptor> = emptyList()

    public suspend fun downloadPack(
        packId: String,
        onProgress: (Double) -> Unit,
    ): RegionPackDownloadOutcome

    public fun cancelDownload(packId: String) {}

    public suspend fun activatePack(packId: String): Boolean = true

    public suspend fun deletePackFiles(packId: String): Boolean
}

public enum class RegionPackItemStatus {
    AVAILABLE,
    DOWNLOADING,
    INSTALLED,
}

public data class RegionPackItemUiModel(
    val packId: String,
    val displayName: String,
    val sizeBytes: Long,
    val sizeMiB: Double,
    val totalRideableHexCount: Long,
    val packVersion: String,
    val graphEpochId: String,
    val isDownloaded: Boolean,
    val isActive: Boolean,
    val isHomePack: Boolean,
    val isDownloading: Boolean,
    val downloadFraction: Double,
    val status: RegionPackItemStatus,
)

public enum class RegionPackPaywallReason {
    FREE_PACK_LIMIT_REACHED,
    HOME_PACK_SWITCH_COOLDOWN,
}

public data class RegionPackManagerUiState(
    val isLoading: Boolean = false,
    val packs: List<RegionPackItemUiModel> = emptyList(),
    val activePackId: String? = null,
    val homePackId: String? = null,
    val downloadingPackId: String? = null,
    val accessState: AccessState = AccessState.FREE,
    val isProUnlocked: Boolean = false,
    val downloadedPackCount: Int = 0,
    val freeMaxDownloadedPacks: Int = EntitlementEngine.FREE_MAX_DOWNLOADED_PACKS,
    val homePackCooldownDaysRemaining: Int? = null,
    val freeLimitBannerMessage: String? = null,
    val errorMessage: String? = null,
)

public sealed interface RegionPackManagerIntent {
    public data class Load(
        val catalogPacks: List<RegionPackCatalogDescriptor> = emptyList(),
        val activePackId: String? = null,
        val devProUnlocked: Boolean = false,
    ) : RegionPackManagerIntent

    public data class RefreshCatalog(
        val catalogPacks: List<RegionPackCatalogDescriptor>,
        val activePackId: String? = null,
    ) : RegionPackManagerIntent

    public data class UpdateDevProOverride(val devProUnlocked: Boolean) : RegionPackManagerIntent

    public data class DownloadPack(val packId: String) : RegionPackManagerIntent

    public data class CancelDownload(val packId: String) : RegionPackManagerIntent

    public data class ActivatePack(val packId: String) : RegionPackManagerIntent

    public data class DeletePack(val packId: String) : RegionPackManagerIntent

    public data object DismissError : RegionPackManagerIntent
}

public sealed interface RegionPackManagerEffect {
    public data class PackInstalled(val packId: String) : RegionPackManagerEffect

    public data class PackActivated(val packId: String) : RegionPackManagerEffect

    public data class PackDeleted(val packId: String) : RegionPackManagerEffect

    public data class PaywallRequired(
        val reason: RegionPackPaywallReason,
        val remainingCooldownDays: Int? = null,
    ) : RegionPackManagerEffect
}

public class RegionPackManagerViewModel(
    private val storagePort: StoragePort,
    private val transferPort: RegionPackTransferPort,
    private val entitlementEngine: EntitlementEngine,
    private val redactor: RedactorPort,
    scope: CoroutineScope,
) : StateViewModel<RegionPackManagerUiState, RegionPackManagerEffect>(
    initialState = RegionPackManagerUiState(),
    scope = scope,
) {
    private var catalogEntries: List<RegionPackCatalogDescriptor> = emptyList()
    private var activePackIdOverride: String? = null
    private var devProOverride: Boolean = false
    private var loadJob: Job? = null
    private var downloadJob: Job? = null
    private var activeDownloadPackId: String? = null
    private var activeDownloadFraction: Double = 0.0

    public fun onIntent(intent: RegionPackManagerIntent) {
        when (intent) {
            is RegionPackManagerIntent.Load -> {
                if (intent.catalogPacks.isNotEmpty()) {
                    catalogEntries = intent.catalogPacks
                }
                if (intent.activePackId != null) {
                    activePackIdOverride = intent.activePackId
                }
                devProOverride = intent.devProUnlocked
                reloadState(fetchRemoteCatalog = intent.catalogPacks.isEmpty())
            }

            is RegionPackManagerIntent.RefreshCatalog -> {
                if (intent.catalogPacks.isNotEmpty()) {
                    catalogEntries = intent.catalogPacks
                }
                if (intent.activePackId != null) {
                    activePackIdOverride = intent.activePackId
                }
                reloadState(fetchRemoteCatalog = false)
            }

            is RegionPackManagerIntent.UpdateDevProOverride -> {
                devProOverride = intent.devProUnlocked
                reloadState(fetchRemoteCatalog = false)
            }

            is RegionPackManagerIntent.DownloadPack -> startDownload(intent.packId)
            is RegionPackManagerIntent.CancelDownload -> cancelDownload(intent.packId)
            is RegionPackManagerIntent.ActivatePack -> activatePack(intent.packId)
            is RegionPackManagerIntent.DeletePack -> deletePack(intent.packId)
            RegionPackManagerIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun reloadState(fetchRemoteCatalog: Boolean) {
        loadJob?.cancel()
        updateState { it.copy(isLoading = true, errorMessage = null) }
        loadJob = viewModelScope.launch {
            try {
                val loaded = runCancellableCatching {
                    if (fetchRemoteCatalog) {
                        val remote = runCancellableCatching { transferPort.loadCatalog() }.getOrDefault(emptyList())
                        if (remote.isNotEmpty()) {
                            catalogEntries = remote
                        }
                    }
                    buildSnapshot()
                }
                loaded.fold(
                    onSuccess = { snapshot -> updateState { snapshot } },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                isLoading = false,
                                errorMessage = scrubError(redactor, error, "Не удалось загрузить список регионов"),
                            )
                        }
                    },
                )
            } finally {
                updateState { it.copy(isLoading = false) }
            }
        }
    }

    private fun startDownload(rawPackId: String) {
        val packId = rawPackId.trim()
        if (packId.isEmpty()) return
        if (downloadJob?.isActive == true) {
            if (activeDownloadPackId == packId) return
            updateState {
                it.copy(errorMessage = "Дождитесь завершения текущей загрузки или отмените её")
            }
            return
        }

        downloadJob = viewModelScope.launch {
            val gateResult = runCancellableCatching {
                val storedPacks = storagePort.getAllRegionPacks()
                val existing = storedPacks.firstOrNull { it.packId == packId }
                if (existing != null && existing.isDownloaded) {
                    return@runCancellableCatching DownloadGateDecision.AlreadyInstalled
                }

                val quota = storagePort.getQuotaState()
                val effectiveHomePackId = quota.homeRegionPackId
                    ?: storedPacks.firstOrNull { it.isHomePack }?.packId
                val effectiveQuota = if (effectiveHomePackId != null && quota.homeRegionPackId == null) {
                    quota.copy(homeRegionPackId = effectiveHomePackId)
                } else {
                    quota
                }
                val effectiveAccess = resolveEffectiveAccess()
                val downloadedCount = storedPacks.count { it.isDownloaded }

                if (!entitlementEngine.canDownloadNewRegionPack(effectiveAccess, downloadedCount)) {
                    return@runCancellableCatching DownloadGateDecision.FreeLimitReached(
                        quota = effectiveQuota,
                        effectiveAccess = effectiveAccess,
                    )
                }

                when (val switchResult = entitlementEngine.switchHomeRegionPack(effectiveAccess, effectiveQuota, packId)) {
                    is HomePackSwitchResult.CooldownActive -> {
                        // INVARIANT: ADR-004 §2.3 — persist ratcheted maxSeenWallClockMs even when cooldown blocks switch.
                        storagePort.saveQuotaState(switchResult.updatedQuota)
                        DownloadGateDecision.CooldownBlocked(
                            remainingDays = ceilDays(switchResult.remainingCooldownMs),
                        )
                    }

                    is HomePackSwitchResult.Switched -> {
                        DownloadGateDecision.Allowed(pendingQuota = switchResult.updatedQuota)
                    }
                }
            }

            val decision = gateResult.getOrElse { error ->
                updateState {
                    it.copy(errorMessage = scrubError(redactor, error, "Не удалось проверить лимит регионов"))
                }
                return@launch
            }

            when (decision) {
                DownloadGateDecision.AlreadyInstalled -> {
                    activatePackInternal(packId)
                    return@launch
                }

                is DownloadGateDecision.FreeLimitReached -> {
                    val snapshot = runCancellableCatching { buildSnapshot() }.getOrNull()
                    if (snapshot != null) {
                        updateState {
                            snapshot.copy(
                                freeLimitBannerMessage = buildFreeLimitBanner(
                                    downloadedCount = snapshot.downloadedPackCount,
                                    cooldownDays = snapshot.homePackCooldownDaysRemaining,
                                ),
                            )
                        }
                    }
                    emitEffect(
                        RegionPackManagerEffect.PaywallRequired(
                            reason = RegionPackPaywallReason.FREE_PACK_LIMIT_REACHED,
                        ),
                    )
                    return@launch
                }

                is DownloadGateDecision.CooldownBlocked -> {
                    val snapshot = runCancellableCatching { buildSnapshot() }.getOrNull()
                    if (snapshot != null) {
                        updateState {
                            snapshot.copy(
                                homePackCooldownDaysRemaining = decision.remainingDays,
                                freeLimitBannerMessage = buildCooldownBanner(decision.remainingDays),
                            )
                        }
                    }
                    emitEffect(
                        RegionPackManagerEffect.PaywallRequired(
                            reason = RegionPackPaywallReason.HOME_PACK_SWITCH_COOLDOWN,
                            remainingCooldownDays = decision.remainingDays,
                        ),
                    )
                    return@launch
                }

                is DownloadGateDecision.Allowed -> {
                    activeDownloadPackId = packId
                    activeDownloadFraction = 0.0
                    refreshSnapshotBestEffort()

                    try {
                        val outcome = transferPort.downloadPack(packId) { fraction ->
                            val clamped = fraction.coerceIn(0.0, 1.0)
                            activeDownloadFraction = clamped
                            updateState { state ->
                                state.copy(
                                    downloadingPackId = packId,
                                    packs = state.packs.map { item ->
                                        if (item.packId == packId) {
                                            item.copy(
                                                isDownloading = true,
                                                downloadFraction = clamped,
                                                status = RegionPackItemStatus.DOWNLOADING,
                                            )
                                        } else {
                                            item
                                        }
                                    },
                                )
                            }
                        }

                        when (outcome) {
                            is RegionPackDownloadOutcome.Installed -> {
                                val nextHomePackId = decision.pendingQuota.homeRegionPackId ?: packId
                                val existingPacks = storagePort.getAllRegionPacks()
                                for (existing in existingPacks) {
                                    val shouldBeHome = existing.packId == nextHomePackId
                                    if (existing.packId != outcome.pack.packId && existing.isHomePack != shouldBeHome) {
                                        storagePort.saveRegionPack(existing.copy(isHomePack = shouldBeHome))
                                    }
                                }
                                storagePort.saveRegionPack(
                                    outcome.pack.copy(
                                        isDownloaded = true,
                                        isHomePack = outcome.pack.packId == nextHomePackId,
                                    ),
                                )
                                storagePort.saveQuotaState(decision.pendingQuota)
                                activePackIdOverride = outcome.pack.packId
                                runCancellableCatching { transferPort.activatePack(outcome.pack.packId) }
                                activeDownloadPackId = null
                                activeDownloadFraction = 0.0
                                refreshSnapshotBestEffort()
                                emitEffect(RegionPackManagerEffect.PackInstalled(outcome.pack.packId))
                            }

                            RegionPackDownloadOutcome.Cancelled -> {
                                activeDownloadPackId = null
                                activeDownloadFraction = 0.0
                                refreshSnapshotBestEffort()
                            }

                            is RegionPackDownloadOutcome.Failure -> {
                                activeDownloadPackId = null
                                activeDownloadFraction = 0.0
                                val scrubbed = redactor.redactMessage(outcome.message)
                                    .ifBlank { "Не удалось скачать регион" }
                                refreshSnapshotBestEffort(errorMessage = scrubbed)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        activeDownloadPackId = null
                        activeDownloadFraction = 0.0
                        throw cancelled
                    } catch (error: Exception) {
                        activeDownloadPackId = null
                        activeDownloadFraction = 0.0
                        refreshSnapshotBestEffort(
                            errorMessage = scrubError(redactor, error, "Не удалось скачать регион"),
                        )
                    }
                }
            }
        }
    }

    private fun cancelDownload(packId: String) {
        if (activeDownloadPackId != packId) return
        transferPort.cancelDownload(packId)
        downloadJob?.cancel()
        downloadJob = null
        activeDownloadPackId = null
        activeDownloadFraction = 0.0
        viewModelScope.launch {
            refreshSnapshotBestEffort()
        }
    }

    private fun activatePack(packId: String) {
        viewModelScope.launch {
            activatePackInternal(packId)
        }
    }

    private suspend fun activatePackInternal(packId: String) {
        val result = runCancellableCatching {
            val pack = storagePort.getAllRegionPacks().firstOrNull { it.packId == packId }
            if (pack == null || !entitlementEngine.canViewDownloadedRegionPack(pack)) {
                return@runCancellableCatching false
            }
            val mounted = transferPort.activatePack(packId)
            if (mounted) {
                activePackIdOverride = packId
            }
            mounted
        }
        result.fold(
            onSuccess = { activated ->
                if (activated) {
                    refreshSnapshotBestEffort()
                    emitEffect(RegionPackManagerEffect.PackActivated(packId))
                } else {
                    updateState { it.copy(errorMessage = "Регион не установлен на устройстве") }
                }
            },
            onFailure = { error ->
                updateState {
                    it.copy(errorMessage = scrubError(redactor, error, "Не удалось переключить активный регион"))
                }
            },
        )
    }

    private fun deletePack(packId: String) {
        viewModelScope.launch {
            if (activeDownloadPackId == packId) {
                transferPort.cancelDownload(packId)
                downloadJob?.cancel()
                downloadJob = null
                activeDownloadPackId = null
                activeDownloadFraction = 0.0
            }

            val result = runCancellableCatching {
                val deletedFiles = transferPort.deletePackFiles(packId)
                if (!deletedFiles) return@runCancellableCatching false

                val storedPacks = storagePort.getAllRegionPacks()
                val target = storedPacks.firstOrNull { it.packId == packId }
                if (target != null) {
                    // INVARIANT: ADR-004 §2.3 anti-abuse — deleting files clears isDownloaded only;
                    // quota_state.homeRegionPackId and lastHomePackSwitchEpochMs MUST stay intact.
                    storagePort.saveRegionPack(
                        target.copy(
                            isDownloaded = false,
                            downloadedAtMs = null,
                        ),
                    )
                }

                if (activePackIdOverride == packId || currentState.activePackId == packId) {
                    val remaining = storagePort.getAllRegionPacks().firstOrNull { it.isDownloaded }
                    activePackIdOverride = remaining?.packId
                    if (remaining != null) {
                        transferPort.activatePack(remaining.packId)
                    }
                }
                true
            }

            result.fold(
                onSuccess = { deleted ->
                    if (deleted) {
                        refreshSnapshotBestEffort()
                        emitEffect(RegionPackManagerEffect.PackDeleted(packId))
                    } else {
                        updateState { it.copy(errorMessage = "Не удалось удалить файлы региона") }
                    }
                },
                onFailure = { error ->
                    updateState {
                        it.copy(errorMessage = scrubError(redactor, error, "Не удалось удалить регион"))
                    }
                },
            )
        }
    }

    private suspend fun refreshSnapshotBestEffort(errorMessage: String? = null) {
        val snapshot = runCancellableCatching { buildSnapshot(errorMessage = errorMessage) }.getOrNull()
        if (snapshot != null) {
            updateState { snapshot }
        } else if (errorMessage != null) {
            updateState { it.copy(errorMessage = errorMessage) }
        }
    }

    private suspend fun resolveEffectiveAccess(): AccessState {
        val persisted = storagePort.getEntitlementState()
        val reconciled = entitlementEngine.reconcile(
            persisted = persisted,
            remote = null,
            isRideActive = false,
        ).accessState
        return if (devProOverride && !reconciled.hasProAccess) {
            AccessState.PRO_ACTIVE
        } else {
            reconciled
        }
    }

    private suspend fun buildSnapshot(errorMessage: String? = null): RegionPackManagerUiState {
        val storedPacks = storagePort.getAllRegionPacks()
        val storedById = storedPacks.associateBy { it.packId }
        val quota = storagePort.getQuotaState()
        val effectiveAccess = resolveEffectiveAccess()
        val isPro = effectiveAccess.hasProAccess

        val effectiveCatalog = if (catalogEntries.isNotEmpty()) {
            catalogEntries
        } else if (storedPacks.isNotEmpty()) {
            val storedDescriptors = storedPacks.map {
                RegionPackCatalogDescriptor(
                    packId = it.packId,
                    displayName = it.name,
                    sizeBytes = it.sizeBytes,
                    totalRideableHexCount = it.totalRideableHexCount,
                    packVersion = it.packVersion,
                    graphEpochId = it.graphEpochId,
                )
            }
            mergeCatalogWithDefaults(storedDescriptors)
        } else {
            RegionPackDisplayNames.DEFAULT_FALLBACK_CATALOG
        }

        val orderedIds = LinkedHashSet<String>()
        effectiveCatalog.forEach { orderedIds.add(it.packId) }
        storedPacks.forEach { orderedIds.add(it.packId) }

        val catalogById = effectiveCatalog.associateBy { it.packId }
        val downloadedIds = storedPacks.filter { it.isDownloaded }.mapTo(LinkedHashSet()) { it.packId }
        val resolvedActiveId = activePackIdOverride?.takeIf { it in downloadedIds }
            ?: currentState.activePackId?.takeIf { it in downloadedIds }
            ?: storedPacks.firstOrNull { it.isDownloaded && it.isHomePack }?.packId
            ?: downloadedIds.firstOrNull()
        activePackIdOverride = resolvedActiveId

        val resolvedHomeId = quota.homeRegionPackId
            ?: storedPacks.firstOrNull { it.isHomePack }?.packId

        val cooldownDays = computeCooldownDaysRemaining(effectiveAccess, quota)
        val items = orderedIds.map { packId ->
            val cat = catalogById[packId]
            val stored = storedById[packId]
            val isDownloaded = stored?.isDownloaded == true
            val isDownloading = activeDownloadPackId == packId
            val sizeBytes = when {
                stored != null && stored.sizeBytes > 0L -> stored.sizeBytes
                cat != null && cat.sizeBytes > 0L -> cat.sizeBytes
                else -> 0L
            }
            val hexCount = when {
                stored != null && stored.totalRideableHexCount > 0L -> stored.totalRideableHexCount
                cat != null && cat.totalRideableHexCount > 0L -> cat.totalRideableHexCount
                else -> 0L
            }
            val status = when {
                isDownloading -> RegionPackItemStatus.DOWNLOADING
                isDownloaded -> RegionPackItemStatus.INSTALLED
                else -> RegionPackItemStatus.AVAILABLE
            }
            RegionPackItemUiModel(
                packId = packId,
                displayName = RegionPackDisplayNames.localizedName(packId, cat?.displayName ?: stored?.name),
                sizeBytes = sizeBytes,
                sizeMiB = sizeBytes.toDouble() / BYTES_PER_MIB,
                totalRideableHexCount = hexCount,
                packVersion = stored?.packVersion ?: cat?.packVersion ?: "v1",
                graphEpochId = stored?.graphEpochId ?: cat?.graphEpochId ?: "epoch-default",
                isDownloaded = isDownloaded,
                isActive = isDownloaded && packId == resolvedActiveId,
                isHomePack = packId == resolvedHomeId,
                isDownloading = isDownloading,
                downloadFraction = if (isDownloading) activeDownloadFraction else if (isDownloaded) 1.0 else 0.0,
                status = status,
            )
        }

        val banner = if (isPro) {
            null
        } else {
            buildFreeLimitBanner(downloadedIds.size, cooldownDays)
        }

        return RegionPackManagerUiState(
            isLoading = false,
            packs = items,
            activePackId = resolvedActiveId,
            homePackId = resolvedHomeId,
            downloadingPackId = activeDownloadPackId,
            accessState = effectiveAccess,
            isProUnlocked = isPro,
            downloadedPackCount = downloadedIds.size,
            freeMaxDownloadedPacks = EntitlementEngine.FREE_MAX_DOWNLOADED_PACKS,
            homePackCooldownDaysRemaining = cooldownDays,
            freeLimitBannerMessage = banner,
            errorMessage = errorMessage,
        )
    }

    private fun mergeCatalogWithDefaults(
        existing: List<RegionPackCatalogDescriptor>,
    ): List<RegionPackCatalogDescriptor> {
        val byId = LinkedHashMap<String, RegionPackCatalogDescriptor>()
        existing.forEach { byId[it.packId] = it }
        RegionPackDisplayNames.DEFAULT_FALLBACK_CATALOG.forEach { fallback ->
            if (fallback.packId !in byId) {
                byId[fallback.packId] = fallback
            }
        }
        return byId.values.toList()
    }

    private fun computeCooldownDaysRemaining(
        accessState: AccessState,
        quota: QuotaState,
    ): Int? {
        if (accessState.hasProAccess) return null
        val lastSwitch = quota.lastHomePackSwitchEpochMs ?: return null
        val now = entitlementEngine.effectiveNow(quota.maxSeenWallClockMs)
        val elapsed = now - lastSwitch
        if (elapsed >= EntitlementEngine.HOME_PACK_SWITCH_COOLDOWN_MS) return null
        return ceilDays(EntitlementEngine.HOME_PACK_SWITCH_COOLDOWN_MS - elapsed)
    }

    private fun ceilDays(remainingMs: Long): Int {
        val safe = remainingMs.coerceAtLeast(1L)
        return ((safe + EntitlementEngine.DAY_MS - 1L) / EntitlementEngine.DAY_MS).toInt().coerceAtLeast(1)
    }

    private fun buildFreeLimitBanner(downloadedCount: Int, cooldownDays: Int?): String? = when {
        cooldownDays != null -> buildCooldownBanner(cooldownDays)
        downloadedCount >= EntitlementEngine.FREE_MAX_DOWNLOADED_PACKS ->
            "Free: 1 скачанный регион одновременно. Удалите текущий (смена раз в 30 дн.) или откройте безлимит в TraVerse Pro."
        else -> null
    }

    private fun buildCooldownBanner(cooldownDays: Int): String =
        "Смена домашнего региона на Free доступна через $cooldownDays дн. Свой домашний пак можно перекачать бесплатно, или откройте безлимит в TraVerse Pro."

    private sealed interface DownloadGateDecision {
        data object AlreadyInstalled : DownloadGateDecision

        data class FreeLimitReached(
            val quota: QuotaState,
            val effectiveAccess: AccessState,
        ) : DownloadGateDecision

        data class CooldownBlocked(val remainingDays: Int) : DownloadGateDecision

        data class Allowed(val pendingQuota: QuotaState) : DownloadGateDecision
    }

    private companion object {
        const val BYTES_PER_MIB: Double = 1024.0 * 1024.0
    }
}
