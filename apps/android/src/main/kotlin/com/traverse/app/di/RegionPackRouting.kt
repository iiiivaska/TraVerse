package com.traverse.app.di

import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.domain.model.GeoCoordinate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File

internal data class InstalledRoutingPackCandidate(
    val packId: String,
    val canonicalTarFile: File,
    val graphEpochId: String,
    val bbox: RegionPackCatalogBBox?,
    val manifestText: String,
) {
    // INVARIANT: ADR-006 §5.2 — redact paths and bboxes in logs.
    override fun toString(): String = "InstalledRoutingPackCandidate(<redacted>)"
}

internal class RegionPackRouting(
    private val packDirectoryProvider: () -> File,
    private val cache: File,
    private val adapter: NativeRoutingAdapter,
    private val assembler: ((archivePath: String, epoch: String, outputDir: String) -> String?)? = null,
    private val regionPacksRootProvider: (() -> File?)? = null,
    private val multiAssembler: ((archivePaths: List<String>, epochs: List<String>, outputDir: String) -> String?)? = null,
    private val catalogProvider: () -> RegionPackCatalog? = { null },
) {
    private val mutex = Mutex()
    private var preparedSelectionKey: String? = null
    private var preparedPath: String? = null

    private external fun assemble(path: String, epoch: String, directory: String): String?

    private external fun assemblePacks(
        paths: Array<String>,
        epochs: Array<String>,
        directory: String,
    ): String?

    suspend fun open(): Boolean = openForWaypoints(emptyList())

    suspend fun hasInstalledRoutingPacksOnDisk(): Boolean =
        discoverInstalledCandidates().isNotEmpty()

    suspend fun openForWaypoints(waypoints: List<GeoCoordinate>): Boolean = mutex.withLock {
        val candidates = discoverInstalledCandidates()
        if (candidates.isEmpty()) {
            // Keep pre-opened in-memory test adapters open when no disk packs exist.
            if (preparedSelectionKey != null && adapter.isOpen()) {
                adapter.close()
            }
            preparedSelectionKey = null
            preparedPath = null
            return@withLock false
        }

        val preferredId = packDirectoryProvider().name
        val selected = selectCoveringPacks(
            candidates = candidates,
            waypoints = waypoints,
            preferredPackId = preferredId,
        )
        if (selected.isEmpty()) {
            if (preparedSelectionKey != null && adapter.isOpen()) {
                adapter.close()
            }
            preparedSelectionKey = null
            preparedPath = null
            return@withLock false
        }

        val selectionKey = selected.joinToString(separator = "|") { item ->
            "${item.packId}:${item.canonicalTarFile.path}:${item.manifestText.hashCode()}:${item.canonicalTarFile.length()}"
        }
        if (preparedSelectionKey == selectionKey && adapter.isOpen()) {
            return@withLock true
        }
        val cached = preparedPath
        if (preparedSelectionKey == selectionKey && cached != null && File(cached).isFile && adapter.open(cached)) {
            return@withLock true
        }

        // INVARIANT: close previous 16 MiB Valhalla actor BEFORE assembling/opening new tar so <= 1 actor lives in RAM.
        if (adapter.isOpen()) {
            adapter.close()
        }
        preparedSelectionKey = null
        preparedPath = null

        val output = File(cache, "routing")
        if (!output.isDirectory && !output.mkdirs()) return@withLock false

        val combined = if (selected.size == 1) {
            val single = selected[0]
            when {
                multiAssembler != null -> multiAssembler.invoke(
                    listOf(single.canonicalTarFile.path),
                    listOf(single.graphEpochId),
                    output.path,
                )
                assembler != null -> assembler.invoke(
                    single.canonicalTarFile.path,
                    single.graphEpochId,
                    output.path,
                )
                else -> {
                    System.loadLibrary(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
                    assemble(single.canonicalTarFile.path, single.graphEpochId, output.path)
                }
            }
        } else {
            val paths = selected.map { it.canonicalTarFile.path }
            val epochs = selected.map { it.graphEpochId }
            when {
                multiAssembler != null -> multiAssembler.invoke(paths, epochs, output.path)
                assembler != null -> assembler.invoke(paths.first(), epochs.first(), output.path)
                else -> {
                    System.loadLibrary(NativeLoaderConfig.UNIFIED_LIBRARY_NAME)
                    assemblePacks(paths.toTypedArray(), epochs.toTypedArray(), output.path)
                }
            }
        } ?: return@withLock false

        if (!adapter.open(combined)) return@withLock false
        preparedSelectionKey = selectionKey
        preparedPath = combined
        true
    }

    private fun discoverInstalledCandidates(): List<InstalledRoutingPackCandidate> {
        val root = regionPacksRootProvider?.invoke()
        val catalogById = catalogProvider()?.packs?.associateBy { it.packId }.orEmpty()
        if (root != null && root.isDirectory) {
            val dirs = root.listFiles()
                ?.filter { it.isDirectory && RegionPackPathValidator.isValidPackId(it.name) }
                ?.sortedBy { it.name }
                .orEmpty()
            val discovered = ArrayList<InstalledRoutingPackCandidate>(dirs.size)
            for (dir in dirs) {
                val packId = dir.name
                val canonicalTar = WorldPackPathCanonicalizer.canonicalizeRoutingTar(root, packId) ?: continue
                val canonicalDir = canonicalTar.parentFile ?: continue
                parseCandidateFromDir(
                    packId = packId,
                    packDir = canonicalDir,
                    tarFile = canonicalTar,
                    catalogEntry = catalogById[packId],
                )?.let { discovered += it }
            }
            if (discovered.isNotEmpty()) return discovered
        }

        val fallbackPackDir = packDirectoryProvider()
        val packId = fallbackPackDir.name
        val canonicalTar = if (root != null) {
            WorldPackPathCanonicalizer.canonicalizeRoutingTar(root, packId)
        } else {
            val archive = File(fallbackPackDir, "routing.tar")
            runCatching {
                if (java.nio.file.Files.isSymbolicLink(fallbackPackDir.toPath()) ||
                    java.nio.file.Files.isSymbolicLink(archive.toPath())
                ) {
                    null
                } else {
                    val canonicalDir = fallbackPackDir.canonicalFile
                    val canonicalFile = archive.canonicalFile
                    if (canonicalFile.isFile && canonicalFile.length() > 0L && canonicalFile.parentFile == canonicalDir) {
                        canonicalFile
                    } else {
                        null
                    }
                }
            }.getOrNull()
        } ?: return emptyList()
        val canonicalDir = canonicalTar.parentFile ?: return emptyList()
        return listOfNotNull(
            parseCandidateFromDir(
                packId = packId,
                packDir = canonicalDir,
                tarFile = canonicalTar,
                catalogEntry = catalogById[packId],
            ),
        )
    }

    private fun parseCandidateFromDir(
        packId: String,
        packDir: File,
        tarFile: File,
        catalogEntry: RegionPackCatalogEntry?,
    ): InstalledRoutingPackCandidate? {
        val manifestFile = File(packDir, "manifest.json")
        if (!manifestFile.isFile) return null
        val manifestText = runCatching { manifestFile.readText() }.getOrNull() ?: return null
        val root = runCatching { MANIFEST_JSON.parseToJsonElement(manifestText) as? JsonObject }.getOrNull()
            ?: return null
        val epoch = (root["graph_epoch_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val bbox = parseManifestBBox(root["bbox"] as? JsonObject)
            ?: catalogEntry?.bbox
            ?: RegionPackManifestParser.fallbackBBoxFor(packId)
        return InstalledRoutingPackCandidate(
            packId = packId,
            canonicalTarFile = tarFile,
            graphEpochId = epoch,
            bbox = bbox,
            manifestText = manifestText,
        )
    }

    companion object {
        private val MANIFEST_JSON = Json { ignoreUnknownKeys = true }
        private const val ROUTE_CORRIDOR_PAD_DEG: Double = 0.12
        private const val MAX_MULTI_PACK_ASSEMBLY: Int = 8

        private fun parseManifestBBox(obj: JsonObject?): RegionPackCatalogBBox? {
            if (obj == null) return null
            val minLon = (obj["min_lon"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val minLat = (obj["min_lat"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val maxLon = (obj["max_lon"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val maxLat = (obj["max_lat"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val bbox = RegionPackCatalogBBox(minLon = minLon, minLat = minLat, maxLon = maxLon, maxLat = maxLat)
            return runCatching { bbox.validate(); bbox }.getOrNull()
        }

        internal fun selectCoveringPacks(
            candidates: List<InstalledRoutingPackCandidate>,
            waypoints: List<GeoCoordinate>,
            preferredPackId: String? = null,
        ): List<InstalledRoutingPackCandidate> {
            if (candidates.isEmpty()) return emptyList()
            if (candidates.size == 1) return candidates

            val validWaypoints = waypoints.filter {
                it.latDeg.isFinite() && it.lonDeg.isFinite() &&
                    it.latDeg in -90.0..90.0 && it.lonDeg in -180.0..180.0
            }
            if (validWaypoints.isEmpty()) {
                val preferred = preferredPackId?.let { id -> candidates.firstOrNull { it.packId == id } }
                    ?: candidates.minByOrNull { it.bbox?.areaDegreesSq ?: Double.MAX_VALUE }
                    ?: candidates.first()
                return listOf(preferred)
            }

            val fullContaining = candidates.filter { cand ->
                val box = cand.bbox ?: return@filter false
                validWaypoints.all { box.contains(it) }
            }
            if (fullContaining.isNotEmpty()) {
                val bestSingle = fullContaining.minWith(
                    compareBy<InstalledRoutingPackCandidate> { it.bbox?.areaDegreesSq ?: Double.MAX_VALUE }
                        .thenBy { if (it.packId == preferredPackId) 0 else 1 }
                        .thenBy { it.packId },
                )
                return listOf(bestSingle)
            }

            val minLat = (validWaypoints.minOf { it.latDeg } - ROUTE_CORRIDOR_PAD_DEG).coerceAtLeast(-90.0)
            val maxLat = (validWaypoints.maxOf { it.latDeg } + ROUTE_CORRIDOR_PAD_DEG).coerceAtMost(90.0)
            val minLon = (validWaypoints.minOf { it.lonDeg } - ROUTE_CORRIDOR_PAD_DEG).coerceAtLeast(-180.0)
            val maxLon = (validWaypoints.maxOf { it.lonDeg } + ROUTE_CORRIDOR_PAD_DEG).coerceAtMost(180.0)
            val corridor = RegionPackCatalogBBox(
                minLon = minLon,
                minLat = if (minLat < maxLat) minLat else (minLat - 0.01).coerceAtLeast(-90.0),
                maxLon = if (minLon < maxLon) maxLon else (maxLon + 0.01).coerceAtMost(180.0),
                maxLat = maxLat,
            )

            val intersecting = candidates.filter { cand ->
                val box = cand.bbox
                box == null || WorldTileRouterCoordinator.bboxesIntersect(box, corridor)
            }
            val pool = intersecting.ifEmpty { candidates }
            val nonNested = pool.filter { cand ->
                val box = cand.bbox ?: return@filter true
                pool.none { other ->
                    val otherBox = other.bbox
                    other.packId != cand.packId &&
                        other.graphEpochId == cand.graphEpochId &&
                        otherBox != null &&
                        otherBox.areaDegreesSq > box.areaDegreesSq &&
                        WorldTileRouterCoordinator.bboxContains(otherBox, box)
                }
            }.ifEmpty { pool }

            val bestEpochGroup = nonNested
                .groupBy { it.graphEpochId }
                .values
                .maxWithOrNull(
                    compareBy<List<InstalledRoutingPackCandidate>> { group ->
                        validWaypoints.count { wp -> group.any { it.bbox?.contains(wp) == true } }
                    }.thenBy { it.size },
                )
                .orEmpty()

            return bestEpochGroup
                .sortedBy { it.packId }
                .take(MAX_MULTI_PACK_ASSEMBLY)
        }
    }
}
