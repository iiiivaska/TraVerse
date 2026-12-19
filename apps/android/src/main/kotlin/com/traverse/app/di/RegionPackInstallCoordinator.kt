package com.traverse.app.di

import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.RedactorPort
import com.traverse.domain.ports.StoragePort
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
) {
    private val _catalog = MutableStateFlow<RegionPackCatalog?>(
        runCatching { catalogClient.loadCachedCatalog() }.getOrNull(),
    )
    val catalog: StateFlow<RegionPackCatalog?> = _catalog.asStateFlow()

    private val _uiState = MutableStateFlow(resolveInitialState())
    val uiState: StateFlow<RegionPackDownloadUiState> = _uiState.asStateFlow()

    private val stateLock = Any()
    private var catalogJob: Job? = null
    private var downloadJob: Job? = null
    private var activePackId: String? = null
    private var isDeferredToWifi: Boolean = false
    private var lastDownloadedBytes: Long = 0L
    private var lastTotalBytes: Long = 0L
    private var lastFraction: Double = 0.0

    private fun resolveInitialState(): RegionPackDownloadUiState {
        val packDir = File(regionPacksRoot, defaultPackId)
        if (!isPackInstalledOnDisk(packDir)) {
            return RegionPackDownloadUiState.Idle
        }
        val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == defaultPackId }
        val metadata = RegionPackManifestParser.parseInstalledDirectory(
            packDirectory = packDir,
            catalogEntry = catalogEntry,
            fallbackHexCount = demHexCountProvider(defaultPackId),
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
            if (_uiState.value !is RegionPackDownloadUiState.Installed) {
                _uiState.value = RegionPackDownloadUiState.Downloading(
                    downloadedBytes = safeDownloaded,
                    totalBytes = safeTotal,
                    fraction = fraction,
                )
            }
        }
    }

    suspend fun persistInstalledPack(metadata: InstalledRegionPackMetadata) {
        val regionPack = metadata.toRegionPack(
            downloadedAtMs = clock.nowEpochMs(),
            isHomePack = true,
            fallbackHexCount = demHexCountProvider(metadata.packId),
        )
        storage.saveRegionPack(regionPack)
        synchronized(stateLock) {
            lastFraction = 1.0
            _uiState.value = RegionPackDownloadUiState.Installed(
                packDir = metadata.packDirectory,
                bbox = metadata.bbox,
            )
        }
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
                syncAlreadyInstalledPackIfNeeded(defaultPackId)
            }
            catalogJob = job
            return job
        }
    }

    fun deferToWifi() {
        val jobToCancel: Job?
        synchronized(stateLock) {
            isDeferredToWifi = true
            jobToCancel = downloadJob
            downloadJob = null
            activePackId = null
            if (_uiState.value !is RegionPackDownloadUiState.Installed) {
                _uiState.value = RegionPackDownloadUiState.Idle
            }
        }
        jobToCancel?.cancel()
    }

    fun startOrResume(packId: String = defaultPackId): Job {
        val normalizedPackId = packId.trim().ifEmpty { defaultPackId }
        synchronized(stateLock) {
            isDeferredToWifi = false
            val existingJob = downloadJob
            if (existingJob != null && existingJob.isActive && activePackId == normalizedPackId) {
                return existingJob
            }
            val packDir = File(regionPacksRoot, normalizedPackId)
            if (isPackInstalledOnDisk(packDir)) {
                val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == normalizedPackId }
                val metadata = RegionPackManifestParser.parseInstalledDirectory(
                    packDirectory = packDir,
                    catalogEntry = catalogEntry,
                    fallbackHexCount = demHexCountProvider(normalizedPackId),
                )
                _uiState.value = RegionPackDownloadUiState.Installed(
                    packDir = packDir,
                    bbox = metadata?.bbox ?: catalogEntry?.bbox,
                )
                val syncJob = scope.launch {
                    syncAlreadyInstalledPackIfNeeded(normalizedPackId)
                }
                downloadJob = syncJob
                activePackId = normalizedPackId
                return syncJob
            }

            val knownTotalBytes = lastTotalBytes.takeIf { it > 0L }
                ?: _catalog.value?.packs?.firstOrNull { it.packId == normalizedPackId }?.totalBytes
                ?: 0L
            _uiState.value = RegionPackDownloadUiState.Downloading(
                downloadedBytes = lastDownloadedBytes,
                totalBytes = knownTotalBytes,
                fraction = lastFraction,
            )
            activePackId = normalizedPackId
            val job = scope.launch {
                try {
                    val result = downloadPack(normalizedPackId)
                    val resolvedMeta = result.installedMetadata
                        ?: RegionPackManifestParser.parseInstalledDirectory(
                            packDirectory = packDir,
                            catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == normalizedPackId },
                            fallbackHexCount = demHexCountProvider(normalizedPackId),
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
                            synchronized(stateLock) {
                                lastFraction = 1.0
                                _uiState.value = RegionPackDownloadUiState.Installed(
                                    packDir = resolvedMeta.packDirectory,
                                    bbox = resolvedMeta.bbox,
                                )
                            }
                            onAtlasReload()
                        }
                    } else {
                        synchronized(stateLock) {
                            lastFraction = 1.0
                            _uiState.value = RegionPackDownloadUiState.Installed(
                                packDir = packDir,
                                bbox = _catalog.value?.packs?.firstOrNull { it.packId == normalizedPackId }?.bbox,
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

    private suspend fun syncAlreadyInstalledPackIfNeeded(packId: String) {
        val packDir = File(regionPacksRoot, packId)
        if (!isPackInstalledOnDisk(packDir)) return
        val catalogEntry = _catalog.value?.packs?.firstOrNull { it.packId == packId }
        val metadata = RegionPackManifestParser.parseInstalledDirectory(
            packDirectory = packDir,
            catalogEntry = catalogEntry,
            fallbackHexCount = demHexCountProvider(packId),
        ) ?: return

        synchronized(stateLock) {
            _uiState.value = RegionPackDownloadUiState.Installed(
                packDir = packDir,
                bbox = metadata.bbox ?: catalogEntry?.bbox,
            )
        }
        val alreadyPersisted = runCatching {
            storage.getAllRegionPacks().any { it.packId == packId && it.isDownloaded }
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
    }
}
