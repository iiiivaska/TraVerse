package com.traverse.app.di

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
import com.traverse.domain.ports.updateQuota
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Locale

sealed interface RegionPackDownloadUiState {
    data object Idle : RegionPackDownloadUiState

    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val fraction: Double,
    ) : RegionPackDownloadUiState {
        override fun toString(): String =
            "Downloading(fraction=${String.format(Locale.US, "%.2f", fraction)})"
    }

    data class Installed(
        val packDir: File,
        val bbox: RegionPackCatalogBBox?,
    ) : RegionPackDownloadUiState {
        override fun toString(): String = "Installed(<redacted>)"
    }

    data class Failed(
        val redactedMessage: String,
        val lastFraction: Double = 0.0,
    ) : RegionPackDownloadUiState {
        override fun toString(): String = "Failed(<redacted>)"
    }
}

class RegionPackInstallCoordinator(
    private val regionPacksRoot: File,
    private val defaultPackId: String,
    private val catalogClient: RegionPackCatalogClient,
    private val downloadPack: suspend (String) -> RegionPackDownloadResult,
    private val storage: StoragePort,
    private val clock: Clock,
    private val redactor: RedactorPort,
    private val scope: CoroutineScope,
    private val onAtlasReload: () -> Unit,
    private val demHexCountProvider: (String) -> Long? = { null },
    private val onActivePackIdChanged: (String) -> Unit = {},
    private val lastKnownLocationProvider: () -> GeoCoordinate? = { null },
    private val onPackMounted: (suspend (InstalledRegionPackMetadata) -> Unit)? = null,
    private val activePackIdProvider: () -> String = { defaultPackId },
    private val onPacksChanged: () -> Unit = {},
) {
    private val stateLock = Any()
    private var catalogJob: Job? = null
    private var downloadJob: Job? = null
    private var softUpgradeJob: Job? = null
    private var activePackId: String? = null
    private var isDeferredToWifi: Boolean = false
    private var lastDownloadedBytes: Long = 0L
    private var lastTotalBytes: Long = 0L
    private var lastFraction: Double = 0.0

    private val _catalog = MutableStateFlow<RegionPackCatalog?>(
        runCatching { catalogClient.loadCachedCatalog() }.getOrNull(),
    )
    val catalog: StateFlow<RegionPackCatalog?> = _catalog.asStateFlow()

    private val _uiState = MutableStateFlow(resolveInitialState())
    val uiState: StateFlow<RegionPackDownloadUiState> = _uiState.asStateFlow()

    private val _secondaryDownloadFraction = MutableStateFlow<Double?>(null)
    val secondaryDownloadFraction: StateFlow<Double?> = _secondaryDownloadFraction.asStateFlow()

    internal val isDeferredToWifiState: Boolean
        get() = synchronized(stateLock) { isDeferredToWifi }

    fun installedPackIdsOnDisk(): Set<String> =
        regionPacksRoot.listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory && RegionPackPathValidator.isValidPackId(it.name) && isPackInstalledOnDisk(it) }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()

    private fun findBestInstalledPackIdOnDisk(): String? {
        val candidates = linkedSetOf<String>()
        synchronized(stateLock) { activePackId }?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
        activePackIdProvider().trim().takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
        candidates.add(defaultPackId)
        val preferredFirst = candidates.firstOrNull()
        if (preferredFirst == AndroidLocalPreferences.FULL_MOSCOW_PACK_ID ||
            preferredFirst == AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID
        ) {
            candidates.add(AndroidLocalPreferences.FULL_MOSCOW_PACK_ID)
            candidates.add(AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID)
        }
        candidates.firstOrNull { id ->
            RegionPackPathValidator.isValidPackId(id) && isPackInstalledOnDisk(File(regionPacksRoot, id))
        }?.let { return it }
        return installedPackIdsOnDisk().sorted().firstOrNull()
    }

    private fun resolveInitialState(): RegionPackDownloadUiState {
        val installedId = findBestInstalledPackIdOnDisk() ?: return RegionPackDownloadUiState.Idle
        val packDir = File(regionPacksRoot, installedId)
        val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == installedId }
        val metadata = RegionPackManifestParser.parseInstalledDirectory(
            packDirectory = packDir,
            catalogEntry = catalogEntry,
            fallbackHexCount = demHexCountProvider(installedId),
        )
        return RegionPackDownloadUiState.Installed(
            packDir = packDir,
            bbox = metadata?.bbox ?: catalogEntry?.bbox,
        )
    }

    fun onByteProgress(downloadedBytes: Long, totalBytes: Long) {
        val safeTotal = totalBytes.coerceAtLeast(0L)
        val safeDownloaded = if (safeTotal > 0L) {
            downloadedBytes.coerceIn(0L, safeTotal)
        } else {
            downloadedBytes.coerceAtLeast(0L)
        }
        val fraction = if (safeTotal > 0L) {
            (safeDownloaded.toDouble() / safeTotal.toDouble()).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        synchronized(stateLock) {
            if (isDeferredToWifi) return
            lastDownloadedBytes = safeDownloaded
            lastTotalBytes = safeTotal
            lastFraction = fraction
            _secondaryDownloadFraction.value = fraction
            if (_uiState.value !is RegionPackDownloadUiState.Installed) {
                _uiState.value = RegionPackDownloadUiState.Downloading(
                    downloadedBytes = safeDownloaded,
                    totalBytes = safeTotal,
                    fraction = fraction,
                )
            }
        }
    }

    suspend fun persistInstalledPack(
        metadata: InstalledRegionPackMetadata,
        promoteAsHomePack: Boolean = false,
    ) {
        val existingPacks = runCatching { storage.getAllRegionPacks() }.getOrDefault(emptyList())
        val currentQuota = runCatching { storage.getQuotaState() }.getOrNull()
        val existingHomeId = currentQuota?.homeRegionPackId
            ?: existingPacks.firstOrNull { it.isHomePack }?.packId
        val shouldBeHome = promoteAsHomePack || existingHomeId == null || existingHomeId == metadata.packId
        if (promoteAsHomePack) {
            for (existing in existingPacks) {
                if (existing.isHomePack && existing.packId != metadata.packId) {
                    runCatching { storage.saveRegionPack(existing.copy(isHomePack = false)) }
                }
            }
        }
        val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
        val regionPack = metadata.toRegionPack(
            downloadedAtMs = nowMs,
            isHomePack = shouldBeHome,
            fallbackHexCount = demHexCountProvider(metadata.packId),
        )
        storage.saveRegionPack(regionPack)
        // INVARIANT: ADR-004 §2.3 — initialize quota_state.home_region_pack_id on first install (or legacy center -> full Moscow soft upgrade).
        if (currentQuota != null && (currentQuota.homeRegionPackId == null || promoteAsHomePack)) {
            runCatching {
                storage.updateQuota { fresh, _ ->
                    if (fresh.homeRegionPackId == null || (promoteAsHomePack && fresh.homeRegionPackId == currentQuota.homeRegionPackId)) {
                        fresh.copy(homeRegionPackId = metadata.packId, maxSeenWallClockMs = maxOf(fresh.maxSeenWallClockMs, nowMs))
                    } else fresh
                }
            }
        }
        onActivePackIdChanged(metadata.packId)
        synchronized(stateLock) {
            lastFraction = 1.0
            _secondaryDownloadFraction.value = null
            _uiState.value = RegionPackDownloadUiState.Installed(
                packDir = metadata.packDirectory,
                bbox = metadata.bbox,
            )
        }
        onPacksChanged()
        onAtlasReload()
        onPackMounted?.invoke(metadata)
    }

    suspend fun syncAllInstalledPacksOnDisk() {
        val diskIds = installedPackIdsOnDisk().sorted()
        if (diskIds.isEmpty()) {
            onPacksChanged()
            return
        }
        var existingPacks = runCatching { storage.getAllRegionPacks() }.getOrDefault(emptyList())
        for (packId in diskIds) {
            val packDir = File(regionPacksRoot, packId)
            val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == packId }
            val metadata = RegionPackManifestParser.parseInstalledDirectory(
                packDirectory = packDir,
                catalogEntry = catalogEntry,
                fallbackHexCount = demHexCountProvider(packId),
            ) ?: continue
            val existing = existingPacks.firstOrNull { it.packId == packId }
            if (existing == null || !existing.isDownloaded) {
                val currentQuota = runCatching { storage.getQuotaState() }.getOrNull()
                val existingHomeId = currentQuota?.homeRegionPackId
                    ?: existingPacks.firstOrNull { it.isHomePack }?.packId
                val shouldBeHome = existingHomeId == null || existingHomeId == packId
                val nowMs = clock.nowEpochMs().coerceAtLeast(0L)
                val saved = metadata.toRegionPack(
                    downloadedAtMs = nowMs,
                    isHomePack = shouldBeHome,
                    fallbackHexCount = demHexCountProvider(packId),
                )
                runCatching { storage.saveRegionPack(saved) }
                if (currentQuota != null && currentQuota.homeRegionPackId == null) {
                    runCatching {
                        storage.updateQuota { fresh, _ ->
                            if (fresh.homeRegionPackId == null) {
                                fresh.copy(homeRegionPackId = packId, maxSeenWallClockMs = maxOf(fresh.maxSeenWallClockMs, nowMs))
                            } else fresh
                        }
                    }
                }
                existingPacks = runCatching { storage.getAllRegionPacks() }.getOrDefault(existingPacks)
            }
            onPackMounted?.invoke(metadata)
        }
        val bestId = findBestInstalledPackIdOnDisk()
        if (bestId != null) {
            val bestDir = File(regionPacksRoot, bestId)
            val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == bestId }
            val meta = RegionPackManifestParser.parseInstalledDirectory(
                packDirectory = bestDir,
                catalogEntry = catalogEntry,
                fallbackHexCount = demHexCountProvider(bestId),
            )
            synchronized(stateLock) {
                _uiState.value = RegionPackDownloadUiState.Installed(
                    packDir = bestDir,
                    bbox = meta?.bbox ?: catalogEntry?.bbox,
                )
            }
        }
        onPacksChanged()
        onAtlasReload()
    }

    fun prefetchCatalog(): Job {
        synchronized(stateLock) {
            val existing = catalogJob
            if (existing != null && existing.isActive) {
                return existing
            }
            val job = scope.launch {
                val fetched = try {
                    catalogClient.fetchCatalog()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (fetched != null) {
                    _catalog.value = fetched
                }
                syncAllInstalledPacksOnDisk()
                val installedId = findBestInstalledPackIdOnDisk()
                val activeCatalog = fetched ?: _catalog.value
                if (activeCatalog != null) {
                    maybeStartSoftAutoUpgrade(activeCatalog, installedId)
                }
            }
            catalogJob = job
            return job
        }
    }

    private fun maybeStartSoftAutoUpgrade(
        catalog: RegionPackCatalog,
        currentlyInstalledPackId: String?,
    ) {
        if (currentlyInstalledPackId != AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID) return
        val installedOnDisk = installedPackIdsOnDisk()
        if (installedOnDisk != setOf(AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID)) return
        if ("ru-mos-region" in installedOnDisk) return
        val fullPackDir = File(regionPacksRoot, AndroidLocalPreferences.FULL_MOSCOW_PACK_ID)
        if (isPackInstalledOnDisk(fullPackDir)) return
        val preferred = resolvePreferredCatalogEntry(
            packs = catalog.packs,
            lastKnownLocation = lastKnownLocationProvider(),
        ) ?: return
        if (preferred.packId != AndroidLocalPreferences.FULL_MOSCOW_PACK_ID) return

        synchronized(stateLock) {
            if (isDeferredToWifi) return
            val existingUpgrade = softUpgradeJob
            if (existingUpgrade != null && existingUpgrade.isActive) return
            val existingDownload = downloadJob
            if (existingDownload != null && existingDownload.isActive) return
            softUpgradeJob = scope.launch {
                try {
                    val result = downloadPack(preferred.packId)
                    val mountedDir = File(regionPacksRoot, preferred.packId)
                    if (!isPackInstalledOnDisk(mountedDir)) return@launch
                    val resolvedMeta = result.installedMetadata
                        ?: RegionPackManifestParser.parseInstalledDirectory(
                            packDirectory = mountedDir,
                            catalogEntry = preferred,
                            fallbackHexCount = demHexCountProvider(preferred.packId),
                        )
                        ?: return@launch
                    // INVARIANT: switch activeRegionPackId and mount ru-mow-moscow strictly after SHA-256 and atomic swap succeed.
                    val alreadyMounted = synchronized(stateLock) {
                        (_uiState.value as? RegionPackDownloadUiState.Installed)?.packDir == resolvedMeta.packDirectory
                    }
                    val persistedAsHome = runCatching {
                        storage.getAllRegionPacks().any {
                            it.packId == resolvedMeta.packId && it.isDownloaded && it.isHomePack
                        }
                    }.getOrDefault(false)
                    if (!alreadyMounted || !persistedAsHome) {
                        persistInstalledPack(resolvedMeta, promoteAsHomePack = true)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Keep legacy ru-mow-moscow-center mounted and untouched on soft background upgrade failure.
                }
            }
        }
    }

    suspend fun activateInstalledPack(packId: String): Boolean {
        if (!RegionPackPathValidator.isValidPackId(packId)) return false
        val packDir = File(regionPacksRoot, packId)
        if (!isPackInstalledOnDisk(packDir)) return false
        val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == packId }
        val metadata = RegionPackManifestParser.parseInstalledDirectory(
            packDirectory = packDir,
            catalogEntry = catalogEntry,
            fallbackHexCount = demHexCountProvider(packId),
        )
        onActivePackIdChanged(packId)
        synchronized(stateLock) {
            activePackId = packId
            lastFraction = 1.0
            _uiState.value = RegionPackDownloadUiState.Installed(
                packDir = packDir,
                bbox = metadata?.bbox ?: catalogEntry?.bbox,
            )
        }
        onPacksChanged()
        onAtlasReload()
        if (metadata != null) {
            onPackMounted?.invoke(metadata)
        }
        return true
    }

    suspend fun handlePackDeleted(packId: String) {
        onPacksChanged()
        val currentlyMountedId = synchronized(stateLock) {
            (_uiState.value as? RegionPackDownloadUiState.Installed)?.packDir?.name
        }
        if (currentlyMountedId == packId) {
            val fallbackId = installedPackIdsOnDisk().firstOrNull { it != packId }
            if (fallbackId != null) {
                activateInstalledPack(fallbackId)
                return
            }
            synchronized(stateLock) {
                lastDownloadedBytes = 0L
                lastTotalBytes = 0L
                lastFraction = 0.0
                _uiState.value = RegionPackDownloadUiState.Idle
            }
        }
        onAtlasReload()
    }

    fun cancelPackDownload(packId: String) {
        val normalized = packId.trim()
        if (normalized.isEmpty()) return
        val jobToCancel: Job?
        synchronized(stateLock) {
            // INVARIANT: cancelling a single Region Pack download must NOT flip isDeferredToWifi = true for future downloads.
            _secondaryDownloadFraction.value = null
            if (activePackId == normalized) {
                jobToCancel = downloadJob
                downloadJob = null
                activePackId = null
                lastDownloadedBytes = 0L
                lastTotalBytes = 0L
                lastFraction = 0.0
                if (_uiState.value !is RegionPackDownloadUiState.Installed) {
                    _uiState.value = RegionPackDownloadUiState.Idle
                }
            } else {
                jobToCancel = null
            }
        }
        jobToCancel?.cancel()
    }

    fun deferToWifi() {
        val jobToCancel: Job?
        val upgradeToCancel: Job?
        synchronized(stateLock) {
            isDeferredToWifi = true
            jobToCancel = downloadJob
            upgradeToCancel = softUpgradeJob
            downloadJob = null
            softUpgradeJob = null
            activePackId = null
            if (_uiState.value !is RegionPackDownloadUiState.Installed) {
                _uiState.value = RegionPackDownloadUiState.Idle
            }
        }
        jobToCancel?.cancel()
        upgradeToCancel?.cancel()
    }

    fun startOrResume(packId: String = defaultPackId): Job {
        val normalizedPackId = packId.trim().ifEmpty { defaultPackId }
        synchronized(stateLock) {
            isDeferredToWifi = false
            val existingJob = downloadJob
            if (existingJob != null && existingJob.isActive && activePackId == normalizedPackId) {
                return existingJob
            }
            val requestedDir = File(regionPacksRoot, normalizedPackId)
            if (isPackInstalledOnDisk(requestedDir)) {
                val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == normalizedPackId }
                val metadata = RegionPackManifestParser.parseInstalledDirectory(
                    packDirectory = requestedDir,
                    catalogEntry = catalogEntry,
                    fallbackHexCount = demHexCountProvider(normalizedPackId),
                )
                _uiState.value = RegionPackDownloadUiState.Installed(
                    packDir = requestedDir,
                    bbox = metadata?.bbox ?: catalogEntry?.bbox,
                )
                val syncJob = scope.launch {
                    syncAlreadyInstalledPackIfNeeded(normalizedPackId)
                }
                downloadJob = syncJob
                activePackId = normalizedPackId
                return syncJob
            }

            val knownCatalogEntry = _catalog.value?.let { cat ->
                cat.packs.firstOrNull { it.packId == normalizedPackId }
                    ?: resolvePreferredCatalogEntry(cat.packs, lastKnownLocationProvider())
            }
            val knownTotalBytes = lastTotalBytes.takeIf { it > 0L }
                ?: knownCatalogEntry?.totalBytes
                ?: 0L
            _uiState.value = RegionPackDownloadUiState.Downloading(
                downloadedBytes = lastDownloadedBytes,
                totalBytes = knownTotalBytes,
                fraction = lastFraction,
            )
            activePackId = normalizedPackId
            val job = scope.launch {
                try {
                    val catalogNow = _catalog.value ?: if (catalogClient.hasConfiguredRemoteUrl) {
                        try {
                            catalogClient.fetchCatalog().also { _catalog.value = it }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                    } else {
                        null
                    }
                    val targetPackId = resolveTargetPackId(normalizedPackId, catalogNow)
                    val targetDir = File(regionPacksRoot, targetPackId)
                    if (isPackInstalledOnDisk(targetDir)) {
                        syncAlreadyInstalledPackIfNeeded(targetPackId)
                        return@launch
                    }

                    val result = downloadPack(targetPackId)
                    val resolvedMeta = result.installedMetadata
                        ?: RegionPackManifestParser.parseInstalledDirectory(
                            packDirectory = targetDir,
                            catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == targetPackId },
                            fallbackHexCount = demHexCountProvider(targetPackId),
                        )
                    if (resolvedMeta != null) {
                        val alreadyInstalledState = synchronized(stateLock) {
                            (_uiState.value as? RegionPackDownloadUiState.Installed)?.packDir == resolvedMeta.packDirectory
                        }
                        val existingInDb = storage.getAllRegionPacks().any {
                            it.packId == resolvedMeta.packId && it.isDownloaded
                        }
                        if (!existingInDb) {
                            persistInstalledPack(resolvedMeta)
                        } else if (!alreadyInstalledState) {
                            onActivePackIdChanged(resolvedMeta.packId)
                            synchronized(stateLock) {
                                lastFraction = 1.0
                                _uiState.value = RegionPackDownloadUiState.Installed(
                                    packDir = resolvedMeta.packDirectory,
                                    bbox = resolvedMeta.bbox,
                                )
                            }
                            onAtlasReload()
                            onPackMounted?.invoke(resolvedMeta)
                        }
                    } else {
                        onActivePackIdChanged(targetPackId)
                        synchronized(stateLock) {
                            lastFraction = 1.0
                            _uiState.value = RegionPackDownloadUiState.Installed(
                                packDir = targetDir,
                                bbox = _catalog.value?.packs?.firstOrNull { it.packId == targetPackId }?.bbox,
                            )
                        }
                        onAtlasReload()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    val message = toUserFacingErrorMessage(err)
                    synchronized(stateLock) {
                        if (!isDeferredToWifi) {
                            _uiState.value = RegionPackDownloadUiState.Failed(
                                redactedMessage = message,
                                lastFraction = lastFraction,
                            )
                        }
                    }
                }
            }
            downloadJob = job
            return job
        }
    }

    private fun resolveTargetPackId(
        requestedPackId: String,
        catalog: RegionPackCatalog?,
    ): String {
        val packs = catalog?.packs.orEmpty()
        if (packs.isEmpty()) return requestedPackId
        if (packs.any { it.packId == requestedPackId }) {
            return requestedPackId
        }
        return resolvePreferredCatalogEntry(
            packs = packs,
            lastKnownLocation = lastKnownLocationProvider(),
            preferredPackId = requestedPackId,
        )?.packId ?: requestedPackId
    }

    private suspend fun syncAlreadyInstalledPackIfNeeded(packId: String) {
        val packDir = File(regionPacksRoot, packId)
        if (!isPackInstalledOnDisk(packDir)) return
        val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == packId }
        val metadata = RegionPackManifestParser.parseInstalledDirectory(
            packDirectory = packDir,
            catalogEntry = catalogEntry,
            fallbackHexCount = demHexCountProvider(packId),
        ) ?: return

        onActivePackIdChanged(packId)
        synchronized(stateLock) {
            _uiState.value = RegionPackDownloadUiState.Installed(
                packDir = packDir,
                bbox = metadata.bbox ?: catalogEntry?.bbox,
            )
        }
        val alreadyPersisted = runCatching {
            storage.getAllRegionPacks().any { it.packId == packId && it.isDownloaded && it.isHomePack }
        }.getOrDefault(false)
        if (!alreadyPersisted) {
            runCatching { persistInstalledPack(metadata) }
        }
    }

    private fun toUserFacingErrorMessage(err: Throwable): String = when (err) {
        is InsufficientDiskSpaceException ->
            "Недостаточно свободного места (защищён резерв 150 МБ под WAL GPS)"
        is CorruptRegionPackException ->
            "Ошибка целостности пака · Повторите загрузку"
        is IOException ->
            "Сеть прервана · Прогресс сохранён, нажмите «Повторить»"
        else ->
            redactor.redactMessage(err.message ?: "Не удалось загрузить Region Pack")
    }

    companion object {
        fun isPackInstalledOnDisk(packDir: File): Boolean =
            File(packDir, "basemap.pmtiles").isFile &&
                File(packDir, "routing.tar").isFile &&
                File(packDir, "hex_index.bin.zst").isFile &&
                File(packDir, "manifest.json").isFile

        fun resolvePreferredCatalogEntry(
            packs: List<RegionPackCatalogEntry>,
            lastKnownLocation: GeoCoordinate? = null,
            preferredPackId: String = AndroidLocalPreferences.FULL_MOSCOW_PACK_ID,
            fallbackPackId: String = AndroidLocalPreferences.LEGACY_MOSCOW_CENTER_PACK_ID,
        ): RegionPackCatalogEntry? {
            if (packs.isEmpty()) return null
            if (lastKnownLocation != null) {
                val matching = packs.filter { it.bbox.contains(lastKnownLocation) }
                if (matching.isNotEmpty()) {
                    return matching.maxWithOrNull(
                        compareBy<RegionPackCatalogEntry> { it.bbox.areaDegreesSq }
                            .thenBy { if (it.packId == preferredPackId) 1 else 0 }
                            .thenByDescending { it.packId },
                    )
                }
            }
            return packs.firstOrNull { it.packId == preferredPackId }
                ?: packs.firstOrNull { it.packId == fallbackPackId }
                ?: packs.firstOrNull()
        }
    }
}
