package com.traverse.app.di

import android.content.Context
import com.traverse.adapters.nativebridge.NativeWorldPackEntry
import com.traverse.adapters.nativebridge.NativeWorldTileResult
import com.traverse.adapters.nativebridge.NativeWorldTileRouter
import com.traverse.adapters.nativebridge.NativeWorldTileRouterBridge
import com.traverse.adapters.nativebridge.TvWorldTileStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

object WorldPackPathCanonicalizer {
    fun canonicalizeArtifactUnderPacksRoot(
        regionPacksRoot: File,
        packId: String,
        artifactFilename: String,
    ): File? {
        if (!RegionPackPathValidator.isValidPackId(packId)) return null
        if (!RegionPackPathValidator.isValidRelativePath(artifactFilename, requiredBasename = artifactFilename)) {
            return null
        }
        val canonicalRoot = runCatching { regionPacksRoot.canonicalFile }.getOrNull() ?: return null
        val rawPackDir = File(regionPacksRoot, packId)
        val rawArtifact = File(rawPackDir, artifactFilename)
        if (!rawPackDir.exists() || !rawArtifact.exists()) return null
        // INVARIANT: PR #341 QA security boundary — reject symlinks and paths escaping context.filesDir/region_packs/.
        if (runCatching { Files.isSymbolicLink(rawPackDir.toPath()) || Files.isSymbolicLink(rawArtifact.toPath()) }.getOrDefault(true)) {
            return null
        }
        if (!rawPackDir.isDirectory || !rawArtifact.isFile || rawArtifact.length() <= 0L) {
            return null
        }
        val canonicalPackDir = runCatching { rawPackDir.canonicalFile }.getOrNull() ?: return null
        val canonicalArtifact = runCatching { rawArtifact.canonicalFile }.getOrNull() ?: return null
        if (canonicalPackDir.name != packId || canonicalPackDir.parentFile != canonicalRoot) {
            return null
        }
        if (canonicalArtifact.name != artifactFilename || canonicalArtifact.parentFile != canonicalPackDir) {
            return null
        }
        if (!canonicalArtifact.toPath().startsWith(canonicalRoot.toPath())) {
            return null
        }
        return canonicalArtifact
    }

    fun canonicalizeBasemapPmtiles(regionPacksRoot: File, packId: String): File? =
        canonicalizeArtifactUnderPacksRoot(regionPacksRoot, packId, "basemap.pmtiles")

    fun canonicalizeRoutingTar(regionPacksRoot: File, packId: String): File? =
        canonicalizeArtifactUnderPacksRoot(regionPacksRoot, packId, "routing.tar")
}

data class MountedWorldPack(
    val packId: String,
    val displayName: String,
    val canonicalPackDir: File,
    val canonicalPmtilesFile: File,
    val bbox: RegionPackCatalogBBox,
    val graphEpochId: String,
    val priorityRank: Int,
    val isClippedPoly: Boolean,
) {
    // INVARIANT: ADR-006 §5.2 — never leak file paths, bboxes, or region names in logs/breadcrumbs.
    override fun toString(): String = "MountedWorldPack(<redacted>)"
}

data class WorldMountedPacksSnapshot(
    val generation: Long = 0L,
    val mountedPacks: List<MountedWorldPack> = emptyList(),
) {
    val bboxes: List<RegionPackCatalogBBox>
        get() = mountedPacks.map { it.bbox }

    override fun toString(): String =
        "WorldMountedPacksSnapshot(gen=$generation, count=${mountedPacks.size})"
}

class WorldTileRouterCoordinator(
    private val regionPacksRoot: File,
    routerBridge: NativeWorldTileRouterBridge?,
    private val catalogProvider: () -> RegionPackCatalog? = { null },
    private val onDiagnostic: ((String) -> Unit)? = null,
    private val bindGlobalCallFactory: Boolean = true,
) : AutoCloseable {
    private val lock = ReentrantReadWriteLock()
    private val closed = AtomicBoolean(false)
    private val syntheticGeneration = AtomicLong(1L)
    private var lastSignature: List<String>? = null

    private val router: NativeWorldTileRouter? = routerBridge?.let {
        runCatching { NativeWorldTileRouter(it) }.onFailure {
            onDiagnostic?.invoke("world-tile-router: native handle creation failed")
        }.getOrNull()
    }

    private val inactive = WorldMountedPacksSnapshot()
    private val notFound = NativeWorldTileResult(status = TvWorldTileStatus.NOT_FOUND)
    private var readsEnabled = false
    private val _state = MutableStateFlow(inactive)
    val state: StateFlow<WorldMountedPacksSnapshot> = _state.asStateFlow()

    init {
        if (bindGlobalCallFactory && router != null) {
            TraVerseWorldTileCallFactory.bindActiveRouter(this)
        }
        refreshFromDisk()
    }

    fun getTile(z: Int, x: Int, y: Int): NativeWorldTileResult = lock.read {
        val active = router
        if (!readsEnabled || closed.get() || active == null || active.isClosed) {
            notFound
        } else {
            active.getTile(z, x, y)
        }
    }

    fun refreshFromDisk(force: Boolean = false): WorldMountedPacksSnapshot {
        lock.write {
            if (closed.get()) return _state.value
            // Revalidation may abort before JNI. Never let a reader lazily open an unchecked path.
            readsEnabled = false
            val catalogById = catalogProvider()?.packs?.associateBy { it.packId }.orEmpty()
            val discoveredDirs = regionPacksRoot.listFiles()
                ?.filter { it.isDirectory && RegionPackPathValidator.isValidPackId(it.name) }
                ?.sortedBy { it.name }
                .orEmpty()

            data class Candidate(
                val packId: String,
                val displayName: String,
                val canonicalPackDir: File,
                val canonicalPmtiles: File,
                val bbox: RegionPackCatalogBBox,
                val graphEpochId: String,
                val manifestClippedPoly: Boolean,
                val signaturePart: String,
            )

            val candidates = ArrayList<Candidate>(discoveredDirs.size)
            for (dir in discoveredDirs) {
                val packId = dir.name
                val canonicalPmtiles = WorldPackPathCanonicalizer.canonicalizeBasemapPmtiles(regionPacksRoot, packId)
                    ?: continue
                val canonicalPackDir = canonicalPmtiles.parentFile ?: continue
                val catalogEntry = catalogById[packId]
                val meta = RegionPackManifestParser.parseInstalledDirectory(
                    packDirectory = canonicalPackDir,
                    catalogEntry = catalogEntry,
                )
                val bbox = meta?.bbox
                    ?: catalogEntry?.bbox
                    ?: RegionPackManifestParser.fallbackBBoxFor(packId)
                    ?: continue
                if (runCatching { bbox.validate() }.isFailure) continue
                val sig = buildString {
                    append(packId)
                    append(':')
                    append(canonicalPmtiles.length())
                    append(':')
                    append(canonicalPmtiles.lastModified())
                    append(':')
                    append(bbox.minLon)
                    append(',')
                    append(bbox.minLat)
                    append(',')
                    append(bbox.maxLon)
                    append(',')
                    append(bbox.maxLat)
                }
                candidates += Candidate(
                    packId = packId,
                    displayName = meta?.displayName ?: catalogEntry?.displayName ?: RegionPackManifestParser.defaultDisplayNameFor(packId),
                    canonicalPackDir = canonicalPackDir,
                    canonicalPmtiles = canonicalPmtiles,
                    bbox = bbox,
                    graphEpochId = meta?.graphEpochId ?: catalogEntry?.epoch ?: "epoch-default",
                    manifestClippedPoly = meta?.isClippedPoly == true,
                    signaturePart = sig,
                )
            }

            val signature = candidates.map { it.signaturePart }
            if (!force && signature == lastSignature) {
                readsEnabled = _state.value.mountedPacks.isNotEmpty()
                return _state.value
            }

            lastSignature = null
            val withdrawn = _state.value.mountedPacks.any { previous ->
                candidates.none { it.canonicalPmtiles == previous.canonicalPmtilesFile }
            }
            // Revoke before the fallible swap: even an allocation failure must propagate without cleanup.
            if (withdrawn) _state.value = inactive
            readsEnabled = _state.value.mountedPacks.isNotEmpty()

            val mounted = ArrayList<MountedWorldPack>(candidates.size)
            val nativeEntries = ArrayList<NativeWorldPackEntry>(candidates.size)
            for (c in candidates) {
                val hasPartialSiblingOverlap = candidates.any { other ->
                    other.packId != c.packId &&
                        bboxesIntersect(c.bbox, other.bbox) &&
                        !bboxContains(c.bbox, other.bbox) &&
                        !bboxContains(other.bbox, c.bbox)
                }
                val isClipped = c.manifestClippedPoly || hasPartialSiblingOverlap
                val area = c.bbox.areaDegreesSq.coerceAtLeast(1e-6)
                val rank = (10_000.0 / (1.0 + area * 10.0)).roundToInt().coerceIn(1, 10_000)
                mounted += MountedWorldPack(
                    packId = c.packId,
                    displayName = c.displayName,
                    canonicalPackDir = c.canonicalPackDir,
                    canonicalPmtilesFile = c.canonicalPmtiles,
                    bbox = c.bbox,
                    graphEpochId = c.graphEpochId,
                    priorityRank = rank,
                    isClippedPoly = isClipped,
                )
                nativeEntries += NativeWorldPackEntry(
                    packId = c.packId,
                    basemapPmtilesPath = c.canonicalPmtiles.path,
                    minLon = c.bbox.minLon,
                    minLat = c.bbox.minLat,
                    maxLon = c.bbox.maxLon,
                    maxLat = c.bbox.maxLat,
                    priorityRank = rank,
                    isClippedPoly = isClipped,
                    isWorldBase = false,
                )
            }

            val nextGeneration: Long = if (router != null && !router.isClosed) {
                val res = router.setPacks(nativeEntries)
                if (res.status == TvWorldTileStatus.OK && res.generation > 0L) {
                    if (bindGlobalCallFactory) {
                        TraVerseWorldTileCallFactory.bindActiveRouter(this)
                    }
                    res.generation
                } else {
                    onDiagnostic?.invoke("world-tile-router: setPacks status=${res.status}")
                    return _state.value
                }
            } else {
                syntheticGeneration.incrementAndGet()
            }

            val snapshot = WorldMountedPacksSnapshot(
                generation = nextGeneration.coerceAtLeast(1L),
                mountedPacks = mounted,
            )
            _state.value = snapshot
            lastSignature = signature
            readsEnabled = mounted.isNotEmpty()
            return snapshot
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        lock.write {
            if (router != null) {
                if (bindGlobalCallFactory) {
                    TraVerseWorldTileCallFactory.unbindRouter(this)
                }
                router.close()
            }
        }
    }

    companion object {
        internal fun bboxesIntersect(a: RegionPackCatalogBBox, b: RegionPackCatalogBBox): Boolean =
            a.minLon < b.maxLon && a.maxLon > b.minLon &&
                a.minLat < b.maxLat && a.maxLat > b.minLat

        internal fun bboxContains(outer: RegionPackCatalogBBox, inner: RegionPackCatalogBBox): Boolean =
            inner.minLon >= outer.minLon && inner.maxLon <= outer.maxLon &&
                inner.minLat >= outer.minLat && inner.maxLat <= outer.maxLat
    }
}

class TraVerseWorldTileCallFactory(
    private val tileProvider: (z: Int, x: Int, y: Int) -> NativeWorldTileResult,
    private val executor: ExecutorService = SHARED_EXECUTOR,
) : Call.Factory {

    private val interceptedTileRequests = AtomicLong(0L)
    private val blockedExternalRequests = AtomicLong(0L)

    val interceptedTileRequestCount: Long
        get() = interceptedTileRequests.get()

    val blockedExternalRequestCount: Long
        get() = blockedExternalRequests.get()

    override fun newCall(request: Request): Call = LocalWorldTileCall(
        request = request,
        executor = executor,
        handler = ::serveRequest,
    )

    internal fun serveRequest(request: Request): Response {
        val method = request.method.uppercase()
        val url = request.url
        if ((method != "GET" && method != "HEAD") || !isAllowedVirtualHost(url)) {
            blockedExternalRequests.incrementAndGet()
            return buildEmptyResponse(request, code = 403, message = "Forbidden offline-only tile policy")
        }

        val coords = parseTileCoordinates(url)
        if (coords == null) {
            return buildEmptyResponse(request, code = 400, message = "Malformed virtual world tile path")
        }

        interceptedTileRequests.incrementAndGet()
        val result = try {
            tileProvider(coords.z, coords.x, coords.y)
        } catch (_: Throwable) {
            return buildEmptyResponse(request, code = 204, message = "No Content")
        }

        return when (result.status) {
            TvWorldTileStatus.OK -> {
                val rawBytes = result.bytes
                if (rawBytes == null || rawBytes.isEmpty()) {
                    buildEmptyResponse(request, code = 204, message = "No Content")
                } else {
                    // WHY: MapLibre Android 13.8.0 OkHttpCallback drops Content-Encoding across JNI (expecting OkHttp BridgeInterceptor gunzip); inflate gzip slices here.
                    val mvtBytes = if (result.isGzipped || hasGzipMagic(rawBytes)) {
                        gunzipBoundedOrNull(rawBytes, MAX_DECOMPRESSED_TILE_BYTES)
                            ?: return buildEmptyResponse(request, code = 204, message = "Corrupt gzip tile")
                    } else {
                        rawBytes
                    }
                    if (mvtBytes.isEmpty()) {
                        buildEmptyResponse(request, code = 204, message = "No Content")
                    } else {
                        val body: ResponseBody = if (method == "HEAD") {
                            EMPTY_BODY
                        } else {
                            mvtBytes.toResponseBody(PROTOBUF_MEDIA_TYPE)
                        }
                        Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Type", PROTOBUF_CONTENT_TYPE)
                            .header("Cache-Control", NO_STORE_CACHE_CONTROL)
                            .body(body)
                            .build()
                    }
                }
            }

            TvWorldTileStatus.NOT_FOUND ->
                buildEmptyResponse(request, code = 204, message = "No Content")

            TvWorldTileStatus.ERR_INVALID_ARG ->
                buildEmptyResponse(request, code = 400, message = "Invalid tile coordinates")

            else ->
                buildEmptyResponse(request, code = 204, message = "Tile unavailable")
        }
    }

    private data class TileCoords(val z: Int, val x: Int, val y: Int)

    private class LocalWorldTileCall(
        private val request: Request,
        private val executor: ExecutorService,
        private val handler: (Request) -> Response,
    ) : Call {
        private val executed = AtomicBoolean(false)
        private val canceled = AtomicBoolean(false)
        private val timeout = Timeout.NONE

        override fun request(): Request = request

        override fun execute(): Response {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            if (canceled.get()) throw IOException("Canceled")
            val response = handler(request)
            if (canceled.get()) {
                response.close()
                throw IOException("Canceled")
            }
            return response
        }

        override fun enqueue(responseCallback: Callback) {
            check(executed.compareAndSet(false, true)) { "Already Executed" }
            if (canceled.get()) {
                responseCallback.onFailure(this, IOException("Canceled"))
                return
            }
            try {
                executor.execute {
                    if (canceled.get()) {
                        responseCallback.onFailure(this, IOException("Canceled"))
                        return@execute
                    }
                    try {
                        val response = handler(request)
                        if (canceled.get()) {
                            response.close()
                            responseCallback.onFailure(this, IOException("Canceled"))
                        } else {
                            responseCallback.onResponse(this, response)
                        }
                    } catch (err: Throwable) {
                        responseCallback.onFailure(
                            this,
                            err as? IOException ?: IOException("Local world tile call failed", err),
                        )
                    }
                }
            } catch (rejected: Throwable) {
                responseCallback.onFailure(this, IOException("World tile executor rejected task", rejected))
            }
        }

        override fun cancel() {
            canceled.set(true)
        }

        override fun isExecuted(): Boolean = executed.get()

        override fun isCanceled(): Boolean = canceled.get()

        override fun timeout(): Timeout = timeout

        override fun clone(): Call = LocalWorldTileCall(request, executor, handler)
    }

    companion object {
        const val VIRTUAL_SCHEME: String = "https"
        const val VIRTUAL_HOST: String = "world.traverse.local"
        const val MAX_DECOMPRESSED_TILE_BYTES: Int = 16 * 1024 * 1024

        private const val PROTOBUF_CONTENT_TYPE: String = "application/x-protobuf"
        private const val NO_STORE_CACHE_CONTROL: String = "no-store, max-age=0"
        private val PROTOBUF_MEDIA_TYPE = PROTOBUF_CONTENT_TYPE.toMediaType()
        // INVARIANT: MapLibre HttpRequestImpl$OkHttpCallback drops responses when response.body() == null (even on 204/403).
        private val EMPTY_BODY: ResponseBody = ByteArray(0).toResponseBody(null)

        private val threadCounter = AtomicInteger(0)
        private val SHARED_EXECUTOR: ExecutorService = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "tv-world-tile-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }

        private val activeRouterRef = AtomicReference<WorldTileRouterCoordinator?>(null)

        val shared: TraVerseWorldTileCallFactory = TraVerseWorldTileCallFactory(
            tileProvider = { z, x, y ->
                activeRouterRef.get()?.getTile(z, x, y)
                    ?: NativeWorldTileResult(status = TvWorldTileStatus.NOT_FOUND)
            },
        )

        fun tileUrlTemplate(generation: Long): String {
            val safeGen = generation.coerceAtLeast(1L)
            return "$VIRTUAL_SCHEME://$VIRTUAL_HOST/v$safeGen/tiles/{z}/{x}/{y}.pbf"
        }

        internal fun bindActiveRouter(router: WorldTileRouterCoordinator) {
            activeRouterRef.set(router)
        }

        internal fun unbindRouter(router: WorldTileRouterCoordinator) {
            activeRouterRef.compareAndSet(router, null)
        }

        private fun isAllowedVirtualHost(url: HttpUrl): Boolean =
            url.scheme == VIRTUAL_SCHEME &&
                url.host.equals(VIRTUAL_HOST, ignoreCase = true) &&
                url.port == HttpUrl.defaultPort(VIRTUAL_SCHEME) &&
                url.username.isEmpty() &&
                url.password.isEmpty()

        private fun parseTileCoordinates(url: HttpUrl): TileCoords? {
            val segments = url.pathSegments.filter { it.isNotEmpty() }
            val tilesStartIdx = when {
                segments.size == 5 &&
                    segments[0].startsWith("v") &&
                    segments[0].drop(1).toLongOrNull()?.let { it >= 0L } == true &&
                    segments[1] == "tiles" -> 2

                segments.size == 4 && segments[0] == "tiles" -> 1
                else -> return null
            }
            val z = segments[tilesStartIdx].toIntOrNull() ?: return null
            val x = segments[tilesStartIdx + 1].toIntOrNull() ?: return null
            val yRaw = segments[tilesStartIdx + 2]
            if (!yRaw.endsWith(".pbf")) return null
            val y = yRaw.removeSuffix(".pbf").toIntOrNull() ?: return null
            if (z !in 0..NativeWorldTileRouterBridge.MAX_ZOOM || x < 0 || y < 0) return null
            val maxCoord = 1L shl z
            if (x.toLong() >= maxCoord || y.toLong() >= maxCoord) return null
            return TileCoords(z = z, x = x, y = y)
        }

        internal fun hasGzipMagic(bytes: ByteArray): Boolean =
            bytes.size >= 2 &&
                bytes[0] == 0x1F.toByte() &&
                bytes[1] == 0x8B.toByte()

        internal fun gunzipBoundedOrNull(bytes: ByteArray, maxBytes: Int): ByteArray? {
            if (bytes.size < 10 || maxBytes <= 0) return null
            return try {
                GZIPInputStream(ByteArrayInputStream(bytes)).use { gzip ->
                    val out = ByteArrayOutputStream(minOf(bytes.size * 3, 64 * 1024))
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = gzip.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) {
                            return null
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            } catch (_: Throwable) {
                null
            }
        }

        private fun buildEmptyResponse(
            request: Request,
            code: Int,
            message: String,
        ): Response = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .header("Cache-Control", NO_STORE_CACHE_CONTROL)
            .body(EMPTY_BODY)
            .build()
    }
}

object TraVerseWorldMapLibreBootstrap {
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        val appContext = context.applicationContext ?: context
        MapLibre.getInstance(appContext)
        HttpRequestUtil.setOkHttpClient(TraVerseWorldTileCallFactory.shared)
        // INVARIANT: pin MapLibre ConnectivityReceiver to connected=TRUE so Airplane Mode never blocks local world.traverse.local tiles while CallFactory fail-closes external hosts with HTTP 403.
        MapLibre.setConnected(true)
        if (installed.compareAndSet(false, true)) {
            runCatching {
                OfflineManager.getInstance(appContext).setMaximumAmbientCacheSize(0L, null)
            }
        }
    }
}
