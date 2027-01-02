package com.traverse.app.di

import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.File
import com.traverse.domain.ports.RouteRevision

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

internal interface RoutingActor : RoutingEnginePort {
    suspend fun open(path: String): Boolean
    suspend fun close()
    suspend fun isOpen(): Boolean
}

internal class NativeRoutingActor(
    private val adapter: NativeRoutingAdapter,
) : RoutingActor, RoutingEnginePort by adapter {
    override suspend fun open(path: String) = adapter.open(path)
    override suspend fun close() = adapter.close()
    override suspend fun isOpen() = adapter.isOpen()
}

internal fun interface RouteQuotaCommit {
    suspend fun commitQuotaIfCurrent(
        expected: RegionPackRouting.Revision,
        probe: () -> IndexedGraphState,
        commit: suspend () -> Unit,
    ): Boolean
}

internal class RegionPackRouting(
    private val packDirectoryProvider: () -> File,
    private val cache: File,
    private val adapter: RoutingActor,
    private val assembler: ((archivePath: String, epoch: String, outputDir: String) -> String?)? = null,
    private val regionPacksRootProvider: (() -> File?)? = null,
    private val multiAssembler: ((archivePaths: List<String>, epochs: List<String>, outputDir: String) -> String?)? = null,
    private val catalogProvider: () -> RegionPackCatalog? = { null },
    private val preferredRevision: () -> Long = { 0L },
) : RoutingEnginePort, RouteQuotaCommit {
    private val mutex = Mutex()
    private var preparedSelectionKey: String? = null
    private var preparedPath: String? = null
    private val filesRevision = RouteRevision()
    val fileChanges = filesRevision.changes
    fun bindRouteChanges(serialize: (() -> Unit) -> Unit) = filesRevision.bind(serialize)
    private val quotaCommit = Mutex()

    internal data class Revision(val preferred: Long, val files: Long)

    internal fun currentRevision(): Revision? {
        val files = filesRevision.value
        if (files % 2L != 0L) return null
        val preferred = preferredRevision()
        return if (filesRevision.value == files) Revision(preferred, files) else null
    }

    override suspend fun commitQuotaIfCurrent(
        expected: Revision,
        probe: () -> IndexedGraphState,
        commit: suspend () -> Unit,
    ): Boolean {
        while (true) {
            quotaCommit.withLock {
                currentCoroutineContext().ensureActive()
                if (currentRevision() != expected) return false
                when (probe()) {
                    IndexedGraphState.CHANGED -> return false
                    IndexedGraphState.CURRENT -> {
                        currentCoroutineContext().ensureActive()
                        commit()
                        return true
                    }
                    IndexedGraphState.BUSY -> Unit
                }
            }
            // Never delay revocation while waiting for the actor. Only a fresh probe admits the write.
            if (!adapter.isOpen()) return false
        }
    }

    // installMutex → routing mutex → actor. Odd revisions revoke readers before waiting for a solve.
    internal suspend fun <T> changeInstalledFiles(change: () -> T): T {
        val before = filesRevision.value
        check(before <= Long.MAX_VALUE - 2L)
        // Serialize revocation with the quota write, never with the download or an in-flight solve.
        quotaCommit.withLock {
            check(before % 2L == 0L && before == filesRevision.value)
            filesRevision.advance()
        }
        try {
            return mutex.withLock {
                currentCoroutineContext().ensureActive()
                if (adapter.isOpen()) adapter.close()
                preparedSelectionKey = null
                preparedPath = null
                currentCoroutineContext().ensureActive()
                change()
            }
        } finally {
            // Even a restored directory cannot make an earlier route current again.
            filesRevision.advance()
        }
    }

    private external fun assemble(path: String, epoch: String, directory: String): String?

    private external fun assemblePacks(
        paths: Array<String>,
        epochs: Array<String>,
        directory: String,
    ): String?

    suspend fun open(): Boolean = openForWaypoints(emptyList())

    suspend fun close() = mutex.withLock { adapter.close() }

    override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? =
        withGraph(waypoints) { adapter.computeRoute(waypoints) }

    override suspend fun computeRouteForProfile(waypoints: List<GeoCoordinate>, profile: BikeValhallaProfile): Route? =
        withGraph(waypoints) { adapter.computeRouteForProfile(waypoints, profile) }

    override suspend fun computeRouteWithPreferences(
        waypoints: List<GeoCoordinate>,
        profile: BikeValhallaProfile,
        preferences: RoutingPreferences,
        maxAlternates: Int,
    ): ComputedRouteCandidates? = withGraph(waypoints) {
        adapter.computeRouteWithPreferences(waypoints, profile, preferences, maxAlternates)
    }

    private suspend fun <T> withGraph(waypoints: List<GeoCoordinate>, compute: suspend () -> T?): T? {
        currentCoroutineContext().ensureActive()
        val revision = currentRevision() ?: return null
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (currentRevision() != revision || !mountLocked(waypoints, revision)) return@withLock null
            currentCoroutineContext().ensureActive()
            val result = if (currentRevision() == revision) compute() else null
            if (currentRevision() == revision) return@withLock result
            adapter.close()
            preparedSelectionKey = null
            preparedPath = null
            null
        }
    }

    suspend fun openForWaypoints(waypoints: List<GeoCoordinate>): Boolean =
        withGraph(waypoints) { true } == true

    private suspend fun mountLocked(waypoints: List<GeoCoordinate>, revision: Revision): Boolean {
        val candidates = discoverInstalledCandidates()
        // Tests can supply a pre-opened actor without any disk-backed graph.
        if (candidates.isEmpty() && preparedSelectionKey == null) return adapter.isOpen()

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
            return false
        }

        val selectionKey = selected.joinToString(separator = "|", prefix = "${revision.preferred}:${revision.files}|") { item ->
            "${item.packId}:${item.canonicalTarFile.path}:${item.manifestText.hashCode()}:${item.canonicalTarFile.length()}"
        }
        if (preparedSelectionKey == selectionKey && adapter.isOpen()) {
            return true
        }
        val cached = preparedPath
        if (preparedSelectionKey == selectionKey && cached != null && File(cached).isFile && adapter.open(cached)) {
            return true
        }

        // INVARIANT: close previous 16 MiB Valhalla actor BEFORE assembling/opening new tar so <= 1 actor lives in RAM.
        if (adapter.isOpen()) {
            adapter.close()
        }
        preparedSelectionKey = null
        preparedPath = null

        val output = File(cache, "routing")
        if (!output.isDirectory && !output.mkdirs()) return false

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
        } ?: return false

        if (currentRevision() != revision || !adapter.open(combined)) return false
        preparedSelectionKey = selectionKey
        preparedPath = combined
        return true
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
            if (candidates.size == 1 && candidates.first().bbox == null) return candidates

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

            val known = candidates.filter { it.bbox != null }
            val nearby = known.filter { WorldTileRouterCoordinator.bboxesIntersect(requireNotNull(it.bbox), corridor) }
            selectConnectedEpoch(nearby, validWaypoints)?.let { return it }
            if (nearby.size == known.size) return emptyList()
            return selectConnectedEpoch(known, validWaypoints).orEmpty()
        }

        private fun selectConnectedEpoch(
            candidates: List<InstalledRoutingPackCandidate>,
            waypoints: List<GeoCoordinate>,
        ): List<InstalledRoutingPackCandidate>? {
            val groups = candidates.groupBy { it.graphEpochId }.values
                .sortedWith(
                    compareByDescending<List<InstalledRoutingPackCandidate>> { it.size }
                        .thenBy { it.first().graphEpochId },
                )
            for (group in groups) {
                val packs = group.filter { candidate ->
                    val box = requireNotNull(candidate.bbox)
                    group.none { other ->
                        val outer = requireNotNull(other.bbox)
                        outer.areaDegreesSq > box.areaDegreesSq && WorldTileRouterCoordinator.bboxContains(outer, box)
                    }
                }.sortedBy { it.packId }
                val boxes = packs.map { requireNotNull(it.bbox) }
                val targets = waypoints.map { point -> boxes.indices.filter { boxes[it].contains(point) } }.distinct()
                if (targets.any { it.isEmpty() }) continue
                val neighbors = boxes.mapIndexed { i, box ->
                    boxes.indices.filter { j ->
                        val other = boxes[j]
                        i != j && box.minLon <= other.maxLon && box.maxLon >= other.minLon &&
                            box.minLat <= other.maxLat && box.maxLat >= other.minLat
                    }
                }
                if (packs.size <= MAX_MULTI_PACK_ASSEMBLY && distancesTo(listOf(0), neighbors).all { it < packs.size }) {
                    return packs
                }
                val distances = targets.map { distancesTo(it, neighbors) }
                val starts = targets.minBy { it.size }
                for (start in starts) {
                    val connected = connect(listOf(start), neighbors, distances) ?: continue
                    return connected.sorted().map { packs[it] }
                }
            }
            return null
        }

        private fun distancesTo(target: List<Int>, neighbors: List<List<Int>>): IntArray {
            val distance = IntArray(neighbors.size) { Int.MAX_VALUE }
            val queue = ArrayDeque(target)
            for (i in target) distance[i] = 0
            while (queue.isNotEmpty()) {
                val i = queue.removeFirst()
                for (j in neighbors[i]) {
                    if (distance[j] != Int.MAX_VALUE) continue
                    distance[j] = distance[i] + 1
                    queue.addLast(j)
                }
            }
            return distance
        }

        private fun connect(
            chosen: List<Int>,
            neighbors: List<List<Int>>,
            distances: List<IntArray>,
        ): List<Int>? {
            val remaining = MAX_MULTI_PACK_ASSEMBLY - chosen.size
            val uncovered = distances.filter { d -> chosen.none { d[it] == 0 } }
            if (uncovered.isEmpty()) return chosen
            if (uncovered.any { d -> chosen.minOf { d[it] } > remaining }) return null

            // Any feasible set contains a chordless path from the chosen packs to the next waypoint.
            val target = uncovered.first()
            fun extend(path: List<Int>): List<Int>? {
                val frontier = if (path.isEmpty()) chosen.flatMap { neighbors[it] }.distinct() else neighbors[path.last()]
                val candidates = frontier.filter { next ->
                    next !in chosen && next !in path && target[next] < remaining - path.size &&
                        (path.isEmpty() || neighbors[next].none { it in chosen || (it in path && it != path.last()) })
                }
                for (next in candidates.sortedBy { target[it] }) {
                    val result = if (target[next] == 0) {
                        connect(chosen + path + next, neighbors, uncovered)
                    } else {
                        extend(path + next)
                    }
                    if (result != null) return result
                }
                return null
            }
            return extend(emptyList())
        }
    }
}
