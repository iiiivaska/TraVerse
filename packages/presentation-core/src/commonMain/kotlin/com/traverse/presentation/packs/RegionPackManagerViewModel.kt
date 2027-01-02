package com.traverse.presentation.packs

import androidx.lifecycle.viewModelScope
import com.traverse.domain.entitlements.AccessState
import com.traverse.domain.entitlements.EntitlementEngine
import com.traverse.domain.entitlements.HomePackSwitchResult
import com.traverse.domain.entitlements.QuotaState
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.RegionPack
import com.traverse.domain.packs.RegionGroup
import com.traverse.domain.packs.WorldCameraContextResolver
import com.traverse.domain.packs.WorldRegionPackDescriptor
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.ports.updateQuota
import com.traverse.domain.quest.RegionBBox
import com.traverse.domain.search.OfflineGazetteerSearchEngine
import com.traverse.presentation.core.GeoMath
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
    val regionGroup: String? = null,
) {
    public val bboxOrNull: RegionBBox?
        get() {
            val s = minLatDeg ?: return null
            val n = maxLatDeg ?: return null
            val w = minLonDeg ?: return null
            val e = maxLonDeg ?: return null
            if (!s.isFinite() || !n.isFinite() || !w.isFinite() || !e.isFinite()) return null
            if (s !in -90.0..90.0 || n !in -90.0..90.0 || w !in -180.0..180.0 || e !in -180.0..180.0) return null
            if (s > n || w > e) return null
            return RegionBBox(minLat = s, maxLat = n, minLon = w, maxLon = e)
        }

    // INVARIANT: ADR-006 §5.2 — never leak pack bounding boxes or coordinates in logs/breadcrumbs.
    override fun toString(): String = "RegionPackCatalogDescriptor(<redacted>)"
}

public object RegionPackDisplayNames {
    private val KNOWN_NAMES_RU: Map<String, String> = mapOf(
        "ru-mow-moscow" to "Москва",
        "ru-mow-moscow-center" to "Москва · Центр",
        "ru-mos-region" to "Москва и Подмосковье",
        "ru-spe-saint-petersburg" to "Санкт-Петербург",
        "ru-len-oblast" to "Ленинградская область",
        "by-hm-minsk" to "Минск",
    )

    private val KNOWN_NAMES_EN: Map<String, String> = mapOf(
        "ru-mow-moscow" to "Moscow",
        "ru-mow-moscow-center" to "Moscow · Center",
        "ru-mos-region" to "Moscow & Region",
        "ru-spe-saint-petersburg" to "Saint Petersburg",
        "ru-len-oblast" to "Leningrad Oblast",
        "by-hm-minsk" to "Minsk",
    )

    // INVARIANT: exact canonical bounds from pipelines/region-pack-builder/config/{moscow,moscow-center,saint-petersburg,minsk}.json.
    private val KNOWN_BBOXES: Map<String, RegionBBox> = mapOf(
        "ru-mow-moscow" to RegionBBox(minLat = 55.57, maxLat = 55.92, minLon = 37.32, maxLon = 37.88),
        "ru-mow-moscow-center" to RegionBBox(minLat = 55.70, maxLat = 55.79, minLon = 37.52, maxLon = 37.68),
        "ru-mos-region" to RegionBBox(minLat = 54.25, maxLat = 56.95, minLon = 35.15, maxLon = 40.25),
        "ru-spe-saint-petersburg" to RegionBBox(minLat = 59.78, maxLat = 60.13, minLon = 29.62, maxLon = 30.63),
        "ru-len-oblast" to RegionBBox(minLat = 58.40, maxLat = 61.30, minLon = 27.75, maxLon = 35.75),
        "by-hm-minsk" to RegionBBox(minLat = 53.80, maxLat = 53.99, minLon = 27.32, maxLon = 27.74),
    )

    public val DEFAULT_FALLBACK_CATALOG: List<RegionPackCatalogDescriptor> = listOf(
        RegionPackCatalogDescriptor(
            packId = "ru-mow-moscow",
            displayName = "Москва",
            sizeBytes = 94L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 55.7558,
            centerLonDeg = 37.6173,
            minLatDeg = 55.57,
            maxLatDeg = 55.92,
            minLonDeg = 37.32,
            maxLonDeg = 37.88,
            regionGroup = RegionGroup.CFO.code,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-mow-moscow-center",
            displayName = "Москва · Центр",
            sizeBytes = 20L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 55.7539,
            centerLonDeg = 37.6208,
            minLatDeg = 55.70,
            maxLatDeg = 55.79,
            minLonDeg = 37.52,
            maxLonDeg = 37.68,
            regionGroup = RegionGroup.CFO.code,
        ),
        RegionPackCatalogDescriptor(
            packId = "ru-spe-saint-petersburg",
            displayName = "Санкт-Петербург",
            sizeBytes = 98L * 1024L * 1024L,
            totalRideableHexCount = 0L,
            centerLatDeg = 59.9343,
            centerLonDeg = 30.3351,
            minLatDeg = 59.78,
            maxLatDeg = 60.13,
            minLonDeg = 29.62,
            maxLonDeg = 30.63,
            regionGroup = RegionGroup.SZFO.code,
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
            regionGroup = RegionGroup.BELARUS.code,
        ),
    )

    public fun knownBBoxOrNull(packId: String): RegionBBox? = KNOWN_BBOXES[packId]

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
    val regionGroup: RegionGroup = RegionGroup.OTHER,
    val bbox: RegionBBox? = null,
    val unlockedHexCount: Int = 0,
    val unlockedFraction: Double = 0.0,
    val coveredByPackName: String? = null,
    val distanceFromReferenceKm: Double? = null,
) {
    // INVARIANT: ADR-006 §5.2 — never leak pack bounding boxes or region names in logs/breadcrumbs.
    override fun toString(): String = "RegionPackItemUiModel(<redacted>)"
}

public data class RegionPackGroupSection(
    val group: RegionGroup,
    val titleRu: String,
    val packs: List<RegionPackItemUiModel>,
) {
    // INVARIANT: ADR-006 §5.2 — never dump nested pack items/coordinates in logs.
    override fun toString(): String = "RegionPackGroupSection(group=$group, count=${packs.size})"
}

public enum class RegionPackPaywallReason {
    FREE_PACK_LIMIT_REACHED,
    HOME_PACK_SWITCH_COOLDOWN,
}

public data class RegionPackManagerUiState(
    val isLoading: Boolean = false,
    val packs: List<RegionPackItemUiModel> = emptyList(),
    @Deprecated("All downloaded packs render simultaneously on the world map; use downloadedPacks instead.")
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
    val searchQuery: String = "",
    val downloadedPacks: List<RegionPackItemUiModel> = emptyList(),
    val downloadedTotalSizeBytes: Long = 0L,
    val nearbyAvailablePacks: List<RegionPackItemUiModel> = emptyList(),
    val groupedAvailablePacks: List<RegionPackGroupSection> = emptyList(),
    val referenceCoordinate: GeoCoordinate? = null,
) {
    // INVARIANT: ADR-006 §5.2 — never leak search queries, reference coordinates, or pack names in logs.
    override fun toString(): String =
        "RegionPackManagerUiState(isLoading=$isLoading, downloaded=$downloadedPackCount, packs=${packs.size}, groups=${groupedAvailablePacks.size})"
}

public sealed interface RegionPackManagerIntent {
    public data class Load(
        val catalogPacks: List<RegionPackCatalogDescriptor> = emptyList(),
        val activePackId: String? = null,
        val devProUnlocked: Boolean = false,
        val referenceCoordinate: GeoCoordinate? = null,
        val unlockedHexCountByPackId: Map<String, Int> = emptyMap(),
    ) : RegionPackManagerIntent

    public data class RefreshCatalog(
        val catalogPacks: List<RegionPackCatalogDescriptor>,
        val activePackId: String? = null,
        val referenceCoordinate: GeoCoordinate? = null,
        val unlockedHexCountByPackId: Map<String, Int> = emptyMap(),
    ) : RegionPackManagerIntent

    public data class UpdateDevProOverride(val devProUnlocked: Boolean) : RegionPackManagerIntent

    public data class UpdateSearchQuery(val query: String) : RegionPackManagerIntent {
        // INVARIANT: ADR-006 §5.2 — never leak raw user search queries into logs/crash breadcrumbs.
        override fun toString(): String = "RegionPackManagerIntent.UpdateSearchQuery(<redacted>)"
    }

    public data class UpdateReferenceLocation(val coordinate: GeoCoordinate?) : RegionPackManagerIntent {
        // INVARIANT: ADR-006 §5.2 — never leak GPS/camera coordinates in logs/breadcrumbs.
        override fun toString(): String = "RegionPackManagerIntent.UpdateReferenceLocation(<redacted>)"
    }

    public data class UpdateUnlockedHexCounts(val unlockedHexCountByPackId: Map<String, Int>) : RegionPackManagerIntent

    public data class FocusRegionOnMap(val packId: String) : RegionPackManagerIntent

    public data class DownloadPack(val packId: String) : RegionPackManagerIntent

    public data class CancelDownload(val packId: String) : RegionPackManagerIntent

    @Deprecated("All downloaded packs render simultaneously on the world map; use FocusRegionOnMap instead.")
    public data class ActivatePack(val packId: String) : RegionPackManagerIntent

    public data class DeletePack(val packId: String) : RegionPackManagerIntent

    public data object DismissError : RegionPackManagerIntent
}

public sealed interface RegionPackManagerEffect {
    public data class PackInstalled(val packId: String) : RegionPackManagerEffect

    @Deprecated("Legacy single-pack activation shim; use FlyToRegion instead.")
    public open class PackActivated(public open val packId: String) : RegionPackManagerEffect {
        override fun equals(other: Any?): Boolean =
            this === other || (other != null && this::class == other::class && packId == (other as PackActivated).packId)

        override fun hashCode(): Int = packId.hashCode()

        override fun toString(): String = "PackActivated(packId=$packId)"
    }

    // INVARIANT: temporarily extends deprecated PackActivated so existing exhaustive `when` blocks
    // in apps/android keep compiling untouched in PR-World-2 until PR-World-4/5 migrate apps.
    @Suppress("DEPRECATION")
    public data class FlyToRegion(
        override val packId: String,
        val bbox: RegionBBox? = null,
    ) : PackActivated(packId) {
        // INVARIANT: ADR-006 §5.2 — never leak region bounding boxes or coordinates in logs.
        override fun toString(): String = "RegionPackManagerEffect.FlyToRegion(<redacted>)"
    }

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
    private var searchQueryState: String = ""
    private var referenceCoordinateState: GeoCoordinate? = null
    private var unlockedHexCountByPackIdState: Map<String, Int> = emptyMap()
    private var loadJob: Job? = null
    private var downloadJob: Job? = null
    private var activeDownloadPackId: String? = null
    private var activeDownloadFraction: Double = 0.0

    @Suppress("DEPRECATION")
    public fun onIntent(intent: RegionPackManagerIntent) {
        when (intent) {
            is RegionPackManagerIntent.Load -> {
                if (intent.catalogPacks.isNotEmpty()) {
                    catalogEntries = intent.catalogPacks
                }
                if (intent.activePackId != null) {
                    activePackIdOverride = intent.activePackId
                }
                if (intent.referenceCoordinate != null) {
                    referenceCoordinateState = intent.referenceCoordinate
                }
                if (intent.unlockedHexCountByPackId.isNotEmpty()) {
                    unlockedHexCountByPackIdState = intent.unlockedHexCountByPackId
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
                if (intent.referenceCoordinate != null) {
                    referenceCoordinateState = intent.referenceCoordinate
                }
                if (intent.unlockedHexCountByPackId.isNotEmpty()) {
                    unlockedHexCountByPackIdState = intent.unlockedHexCountByPackId
                }
                reloadState(fetchRemoteCatalog = false)
            }

            is RegionPackManagerIntent.UpdateDevProOverride -> {
                devProOverride = intent.devProUnlocked
                reloadState(fetchRemoteCatalog = false)
            }

            is RegionPackManagerIntent.UpdateSearchQuery -> {
                searchQueryState = intent.query
                updateState { state ->
                    applyDerivedSections(
                        base = state.copy(searchQuery = intent.query),
                        items = state.packs,
                        searchQuery = intent.query,
                        referenceCoordinate = state.referenceCoordinate,
                    )
                }
            }

            is RegionPackManagerIntent.UpdateReferenceLocation -> {
                referenceCoordinateState = intent.coordinate
                updateState { state ->
                    val updatedItems = recomputeDistances(state.packs, intent.coordinate)
                    applyDerivedSections(
                        base = state.copy(packs = updatedItems, referenceCoordinate = intent.coordinate),
                        items = updatedItems,
                        searchQuery = state.searchQuery,
                        referenceCoordinate = intent.coordinate,
                    )
                }
            }

            is RegionPackManagerIntent.UpdateUnlockedHexCounts -> {
                unlockedHexCountByPackIdState = intent.unlockedHexCountByPackId
                updateState { state ->
                    val updatedItems = state.packs.map { item ->
                        val unlocked = (intent.unlockedHexCountByPackId[item.packId] ?: 0).coerceAtLeast(0)
                        val fraction = if (item.totalRideableHexCount > 0L) {
                            (unlocked.toDouble() / item.totalRideableHexCount.toDouble()).coerceIn(0.0, 1.0)
                        } else {
                            0.0
                        }
                        item.copy(unlockedHexCount = unlocked, unlockedFraction = fraction)
                    }
                    applyDerivedSections(
                        base = state.copy(packs = updatedItems),
                        items = updatedItems,
                        searchQuery = state.searchQuery,
                        referenceCoordinate = state.referenceCoordinate,
                    )
                }
            }

            is RegionPackManagerIntent.FocusRegionOnMap -> focusRegionOnMap(intent.packId)
            is RegionPackManagerIntent.DownloadPack -> startDownload(intent.packId)
            is RegionPackManagerIntent.CancelDownload -> cancelDownload(intent.packId)
            is RegionPackManagerIntent.ActivatePack -> activatePack(intent.packId)
            is RegionPackManagerIntent.DeletePack -> deletePack(intent.packId)
            RegionPackManagerIntent.DismissError -> updateState { it.copy(errorMessage = null) }
        }
    }

    private fun focusRegionOnMap(rawPackId: String) {
        val packId = rawPackId.trim()
        if (packId.isEmpty()) return
        val existingItem = currentState.packs.firstOrNull { it.packId == packId }
        val catalogMatch = catalogEntries.firstOrNull { it.packId == packId }
        val resolvedBBox = existingItem?.bbox
            ?: catalogMatch?.bboxOrNull
            ?: RegionPackDisplayNames.knownBBoxOrNull(packId)
        if (existingItem == null && catalogMatch == null && resolvedBBox == null) return
        tryEmitEffect(RegionPackManagerEffect.FlyToRegion(packId = packId, bbox = resolvedBBox))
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
                        storagePort.updateQuota { fresh, _ ->
                            fresh.copy(maxSeenWallClockMs = maxOf(fresh.maxSeenWallClockMs, switchResult.updatedQuota.maxSeenWallClockMs))
                        }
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
                                val updatedItems = state.packs.map { item ->
                                    if (item.packId == packId) {
                                        item.copy(
                                            isDownloading = true,
                                            downloadFraction = clamped,
                                            status = RegionPackItemStatus.DOWNLOADING,
                                        )
                                    } else {
                                        item
                                    }
                                }
                                applyDerivedSections(
                                    base = state.copy(
                                        downloadingPackId = packId,
                                        packs = updatedItems,
                                    ),
                                    items = updatedItems,
                                    searchQuery = state.searchQuery,
                                    referenceCoordinate = state.referenceCoordinate,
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
                                storagePort.updateQuota { fresh, _ ->
                                    val pending = decision.pendingQuota
                                    val clock = maxOf(fresh.maxSeenWallClockMs, pending.maxSeenWallClockMs)
                                    if (compareValues(fresh.lastHomePackSwitchEpochMs, pending.lastHomePackSwitchEpochMs) > 0) {
                                        fresh.copy(maxSeenWallClockMs = clock)
                                    } else fresh.copy(
                                        homeRegionPackId = pending.homeRegionPackId,
                                        lastHomePackSwitchEpochMs = pending.lastHomePackSwitchEpochMs,
                                        maxSeenWallClockMs = clock,
                                    )
                                }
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

    @Suppress("DEPRECATION")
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

    @Suppress("DEPRECATION")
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

    @Suppress("DEPRECATION")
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
        val rawItems = orderedIds.map { packId ->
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
            val displayName = RegionPackDisplayNames.localizedName(packId, cat?.displayName ?: stored?.name)
            val bbox = cat?.bboxOrNull ?: RegionPackDisplayNames.knownBBoxOrNull(packId)
            val regionGroup = RegionGroup.resolve(cat?.regionGroup, packId)
            val unlocked = (unlockedHexCountByPackIdState[packId] ?: 0).coerceAtLeast(0)
            val unlockedFraction = if (hexCount > 0L) {
                (unlocked.toDouble() / hexCount.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            RegionPackItemUiModel(
                packId = packId,
                displayName = displayName,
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
                regionGroup = regionGroup,
                bbox = bbox,
                unlockedHexCount = unlocked,
                unlockedFraction = unlockedFraction,
            )
        }

        val itemsWithCoverageAndDistance = recomputeDistances(
            items = annotateCoveredDownloadedPacks(rawItems),
            reference = referenceCoordinateState,
        )

        val banner = if (isPro) {
            null
        } else {
            buildFreeLimitBanner(downloadedIds.size, cooldownDays)
        }

        val baseState = RegionPackManagerUiState(
            isLoading = false,
            packs = itemsWithCoverageAndDistance,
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
            searchQuery = searchQueryState,
            referenceCoordinate = referenceCoordinateState,
        )
        return applyDerivedSections(
            base = baseState,
            items = itemsWithCoverageAndDistance,
            searchQuery = searchQueryState,
            referenceCoordinate = referenceCoordinateState,
        )
    }

    private fun annotateCoveredDownloadedPacks(
        items: List<RegionPackItemUiModel>,
    ): List<RegionPackItemUiModel> {
        val downloadedDescriptors = items.mapNotNull { item ->
            val bbox = item.bbox ?: return@mapNotNull null
            if (!item.isDownloaded) return@mapNotNull null
            WorldRegionPackDescriptor(
                packId = item.packId,
                displayName = item.displayName,
                bbox = bbox,
                sizeBytes = item.sizeBytes,
                totalRideableHexCount = item.totalRideableHexCount,
                isDownloaded = true,
                regionGroup = item.regionGroup.code,
            )
        }
        if (downloadedDescriptors.size < 2) return items
        val descriptorById = downloadedDescriptors.associateBy { it.packId }
        return items.map { item ->
            val candidate = descriptorById[item.packId] ?: return@map item.copy(coveredByPackName = null)
            val covering = WorldCameraContextResolver.findCoveringDownloadedPack(candidate, downloadedDescriptors)
            item.copy(coveredByPackName = covering?.displayName)
        }
    }

    private fun recomputeDistances(
        items: List<RegionPackItemUiModel>,
        reference: GeoCoordinate?,
    ): List<RegionPackItemUiModel> {
        if (reference == null) {
            return items.map { if (it.distanceFromReferenceKm != null) it.copy(distanceFromReferenceKm = null) else it }
        }
        return items.map { item ->
            val distKm = computeDistanceKm(reference, item.bbox)
            item.copy(distanceFromReferenceKm = distKm)
        }
    }

    private fun applyDerivedSections(
        base: RegionPackManagerUiState,
        items: List<RegionPackItemUiModel>,
        searchQuery: String,
        referenceCoordinate: GeoCoordinate?,
    ): RegionPackManagerUiState {
        val normQuery = OfflineGazetteerSearchEngine.normalize(searchQuery)
        val filtered = if (normQuery.isEmpty()) {
            items
        } else {
            items.filter { matchesSearchQuery(it, normQuery) }
        }

        val downloadedTotalBytes = items.filter { it.isDownloaded }.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val downloaded = filtered.filter { it.isDownloaded }
        val available = filtered.filter { !it.isDownloaded }

        val nearby = if (referenceCoordinate != null) {
            available
                .filter { item ->
                    val distKm = item.distanceFromReferenceKm ?: return@filter false
                    distKm <= NEARBY_RADIUS_KM
                }
                .sortedWith(
                    compareBy<RegionPackItemUiModel> { it.distanceFromReferenceKm ?: Double.POSITIVE_INFINITY }
                        .thenBy { it.bbox?.areaDeg2 ?: Double.POSITIVE_INFINITY }
                        .thenBy { it.displayName },
                )
                .take(MAX_NEARBY_AVAILABLE_PACKS)
        } else {
            emptyList()
        }

        val grouped = available
            .groupBy { it.regionGroup }
            .entries
            .sortedBy { it.key.sortOrder }
            .map { (group, groupPacks) ->
                RegionPackGroupSection(
                    group = group,
                    titleRu = group.displayTitleRu,
                    packs = groupPacks.sortedBy { OfflineGazetteerSearchEngine.normalize(it.displayName) },
                )
            }

        return base.copy(
            downloadedPacks = downloaded,
            downloadedTotalSizeBytes = downloadedTotalBytes,
            nearbyAvailablePacks = nearby,
            groupedAvailablePacks = grouped,
        )
    }

    private fun matchesSearchQuery(item: RegionPackItemUiModel, normalizedQuery: String): Boolean {
        if (OfflineGazetteerSearchEngine.normalize(item.displayName).contains(normalizedQuery)) return true
        if (OfflineGazetteerSearchEngine.normalize(item.regionGroup.displayTitleRu).contains(normalizedQuery)) return true
        if (OfflineGazetteerSearchEngine.normalize(item.regionGroup.code).contains(normalizedQuery)) return true
        val enName = RegionPackDisplayNames.localizedNameEn(item.packId, null)
        if (OfflineGazetteerSearchEngine.normalize(enName).contains(normalizedQuery)) return true
        return OfflineGazetteerSearchEngine.normalize(item.packId).contains(normalizedQuery)
    }

    private fun computeDistanceKm(reference: GeoCoordinate, bbox: RegionBBox?): Double? {
        if (bbox == null) return null
        if (bbox.contains(reference)) return 0.0
        val clamped = bbox.clamp(reference)
        val meters = GeoMath.haversineMeters(
            reference.latDeg,
            reference.lonDeg,
            clamped.latDeg,
            clamped.lonDeg,
        )
        return if (meters.isFinite()) meters / 1_000.0 else null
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
        const val NEARBY_RADIUS_KM: Double = 250.0
        const val MAX_NEARBY_AVAILABLE_PACKS: Int = 3
    }
}
