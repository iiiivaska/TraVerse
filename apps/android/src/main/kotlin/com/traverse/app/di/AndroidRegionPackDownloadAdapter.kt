package com.traverse.app.di

import com.traverse.domain.model.RegionPack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

data class InstalledRegionPackMetadata(
    val packId: String,
    val displayName: String,
    val packVersion: String,
    val graphEpochId: String,
    val hexDenominatorVersion: Int,
    val valhallaTileIds: List<String>,
    val totalRideableHexCount: Long,
    val sizeBytes: Long,
    val bbox: RegionPackCatalogBBox?,
    val packDirectory: File,
    val isClippedPoly: Boolean = false,
    val regionGroup: String? = null,
) {
    fun toRegionPack(
        downloadedAtMs: Long,
        isHomePack: Boolean = true,
        fallbackHexCount: Long? = null,
    ): RegionPack = RegionPack(
        packId = packId,
        name = displayName,
        packVersion = packVersion,
        graphEpochId = graphEpochId,
        hexDenominatorVersion = hexDenominatorVersion.coerceAtLeast(1),
        valhallaTileIds = valhallaTileIds,
        totalRideableHexCount = if (totalRideableHexCount > 0L) {
            totalRideableHexCount
        } else {
            (fallbackHexCount ?: 0L).coerceAtLeast(0L)
        },
        sizeBytes = sizeBytes.coerceAtLeast(0L),
        isDownloaded = true,
        isHomePack = isHomePack,
        downloadedAtMs = downloadedAtMs,
    )

    override fun toString(): String = "InstalledRegionPackMetadata(<redacted>)"
}

object RegionPackManifestParser {
    private val KNOWN_DISPLAY_NAMES = mapOf(
        "ru-mow-moscow" to "Москва",
        "ru-mow-moscow-center" to "Москва · Центр",
        "ru-spe-saint-petersburg" to "Санкт-Петербург",
        "by-hm-minsk" to "Минск",
    )

    fun defaultDisplayNameFor(packId: String): String =
        KNOWN_DISPLAY_NAMES[packId]
            ?: com.traverse.presentation.packs.RegionPackDisplayNames.localizedName(packId)

    fun fallbackBBoxFor(packId: String): RegionPackCatalogBBox? {
        com.traverse.presentation.packs.RegionPackDisplayNames.knownBBoxOrNull(packId)?.let { known ->
            return RegionPackCatalogBBox(
                minLon = known.minLon,
                minLat = known.minLat,
                maxLon = known.maxLon,
                maxLat = known.maxLat,
            )
        }
        val desc = com.traverse.presentation.packs.RegionPackDisplayNames.DEFAULT_FALLBACK_CATALOG
            .firstOrNull { it.packId == packId }
            ?: return null
        val minLat = desc.minLatDeg ?: return null
        val maxLat = desc.maxLatDeg ?: return null
        val minLon = desc.minLonDeg ?: return null
        val maxLon = desc.maxLonDeg ?: return null
        return RegionPackCatalogBBox(
            minLon = minLon,
            minLat = minLat,
            maxLon = maxLon,
            maxLat = maxLat,
        )
    }

    fun parseFromManifestObject(
        manifestObj: JsonObject,
        packDirectory: File,
        manifestByteSize: Long,
        catalogEntry: RegionPackCatalogEntry? = null,
        fallbackHexCount: Long? = null,
    ): InstalledRegionPackMetadata {
        val packId = manifestObj.requireString("pack_id")
        val displayName = catalogEntry?.displayName?.takeIf { it.isNotBlank() }
            ?: manifestObj.optionalString("display_name")
            ?: defaultDisplayNameFor(packId)
        val packVersion = manifestObj.optionalString("pack_version") ?: "v1"
        val graphEpochId = manifestObj.optionalString("graph_epoch_id")
            ?: catalogEntry?.epoch?.takeIf { it.isNotBlank() }
            ?: "epoch-default"
        val hexDenominatorVersion = manifestObj.optionalInt("hex_denominator_version")?.coerceAtLeast(1) ?: 1
        val valhallaTileIds = (manifestObj["owned_l2_tile_ids"] as? JsonArray)
            ?.mapNotNull { element ->
                val primitive = element as? JsonPrimitive ?: return@mapNotNull null
                if (primitive is JsonNull || primitive.booleanOrNull != null) return@mapNotNull null
                when {
                    primitive.isString -> primitive.content.trim().takeIf(String::isNotEmpty)
                    primitive.longOrNull != null -> primitive.content
                    else -> null
                }
            }
            .orEmpty()

        val artifactsObj = manifestObj["artifacts"] as? JsonObject
        val hexArtifactObj = artifactsObj?.get("hex_index_bin_zst") as? JsonObject
        val manifestHexCount = hexArtifactObj?.optionalLong("hex_count")
            ?: manifestObj.optionalLong("hex_count")
        val resolvedHexCount = listOfNotNull(
            manifestHexCount?.takeIf { it > 0L },
            catalogEntry?.hexCount?.toLong()?.takeIf { it > 0L },
            fallbackHexCount?.takeIf { it > 0L },
        ).firstOrNull() ?: 0L

        // WHY: sum only the downloaded artifacts (exclude optional routing_tar_zst that Android does not fetch).
        val artifactBytesSum = AndroidRegionPackDownloadAdapter.REQUIRED_ARTIFACT_KEYS.sumOf { key ->
            (artifactsObj?.get(key) as? JsonObject)?.optionalLong("bytes")?.coerceAtLeast(0L) ?: 0L
        }
        val tvbaBytes = (artifactsObj?.get("routing_tvba") as? JsonObject)?.optionalLong("bytes")
            ?.takeIf { it in 160L..(64L shl 20) && File(packDirectory, "routing.tar.tvba").length() == it } ?: 0L
        val computedTotalBytes = (artifactBytesSum + tvbaBytes + manifestByteSize.coerceAtLeast(0L)).coerceAtLeast(0L)
        val resolvedTotalBytes = if (computedTotalBytes > 0L) {
            computedTotalBytes
        } else {
            catalogEntry?.totalBytes?.coerceAtLeast(0L) ?: 0L
        }

        val parsedBBox = parseOptionalBBox(manifestObj["bbox"] as? JsonObject)
            ?: catalogEntry?.bbox
            ?: fallbackBBoxFor(packId)
        val isClippedPoly = (manifestObj["is_clipped_poly"] as? JsonPrimitive)?.booleanOrNull ?: false
        val regionGroup = manifestObj.optionalString("region_group") ?: catalogEntry?.regionGroup

        return InstalledRegionPackMetadata(
            packId = packId,
            displayName = displayName,
            packVersion = packVersion,
            graphEpochId = graphEpochId,
            hexDenominatorVersion = hexDenominatorVersion,
            valhallaTileIds = valhallaTileIds,
            totalRideableHexCount = resolvedHexCount,
            sizeBytes = resolvedTotalBytes,
            bbox = parsedBBox,
            packDirectory = packDirectory,
            isClippedPoly = isClippedPoly,
            regionGroup = regionGroup,
        )
    }

    fun parseInstalledDirectory(
        packDirectory: File,
        catalogEntry: RegionPackCatalogEntry? = null,
        fallbackHexCount: Long? = null,
    ): InstalledRegionPackMetadata? {
        val manifestFile = File(packDirectory, "manifest.json")
        if (!manifestFile.isFile) return null
        val bytes = runCatching { manifestFile.readBytes() }.getOrNull() ?: return null
        val root = runCatching {
            Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
        }.getOrNull() ?: return null
        return runCatching {
            parseFromManifestObject(
                manifestObj = root,
                packDirectory = packDirectory,
                manifestByteSize = bytes.size.toLong(),
                catalogEntry = catalogEntry,
                fallbackHexCount = fallbackHexCount,
            )
        }.getOrNull()
    }

    private fun parseOptionalBBox(obj: JsonObject?): RegionPackCatalogBBox? {
        if (obj == null) return null
        val minLon = obj.optionalDouble("min_lon") ?: return null
        val minLat = obj.optionalDouble("min_lat") ?: return null
        val maxLon = obj.optionalDouble("max_lon") ?: return null
        val maxLat = obj.optionalDouble("max_lat") ?: return null
        val bbox = RegionPackCatalogBBox(minLon = minLon, minLat = minLat, maxLon = maxLon, maxLat = maxLat)
        return runCatching { bbox.validate(); bbox }.getOrNull()
    }

    private fun JsonObject.optionalString(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.optionalInt(key: String): Int? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString || primitive.booleanOrNull != null) return null
        return primitive.intOrNull
    }

    private fun JsonObject.optionalLong(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString || primitive.booleanOrNull != null) return null
        return primitive.longOrNull
    }

    private fun JsonObject.optionalDouble(key: String): Double? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        if (primitive.isString || primitive.booleanOrNull != null) return null
        return primitive.doubleOrNull
    }
}

data class RegionPackDownloadResult(
    val progressFraction: Double,
    val isComplete: Boolean,
    val installedMetadata: InstalledRegionPackMetadata? = null,
)

class InsufficientDiskSpaceException(message: String) : IOException(message)

class CorruptRegionPackException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

class AndroidRegionPackDownloadAdapter(
    private val root: File,
    private val sources: Map<String, String> = emptyMap(),
    private val catalogClient: RegionPackCatalogClient? = null,
    private val allowInsecureLoopbackForTesting: Boolean = false,
    private val transport: RegionPackHttpTransport = HttpUrlConnectionRegionPackTransport(
        allowInsecureLoopbackForTesting = allowInsecureLoopbackForTesting,
    ),
    private val availableCapacity: (File) -> Long = { dir -> dir.usableSpace },
    private val onProgress: (Double) -> Unit = {},
    private val onByteProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    private val onPackInstalled: (suspend (InstalledRegionPackMetadata) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class ArtifactSpec(
        val key: String,
        val filename: String,
        val bytes: Long,
        val sha256: String,
    )

    private data class ResolvedSource(
        val baseUrl: String,
        val expectedPackId: String?,
        val expectedManifestSha256: String?,
        val catalogEntry: RegionPackCatalogEntry?,
    )

    private val jobsMutex = Mutex()
    private val inFlightJobs = HashMap<String, CompletableDeferred<RegionPackDownloadResult>>()
    // INVARIANT (ADR-002 §2.3): serialize pack installs so concurrent downloads never double-budget the 150 MiB GPS WAL reserve.
    private val installMutex = Mutex()
    private var routingOwner: RegionPackRouting? = null

    internal fun bindRouting(owner: RegionPackRouting) {
        check(routingOwner == null)
        routingOwner = owner
    }

    private suspend fun <T> changeInstalledFiles(change: () -> T): T {
        val owner = routingOwner ?: return change()
        return owner.changeInstalledFiles(change)
    }

    suspend fun resumeDownload(packName: String): RegionPackDownloadResult {
        if (!RegionPackPathValidator.isValidPackId(packName)) {
            throw CorruptRegionPackException("Unsafe pack_id rejected before filesystem access: $packName")
        }

        val (deferred, isOwner) = jobsMutex.withLock {
            val existing = inFlightJobs[packName]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<RegionPackDownloadResult>()
                inFlightJobs[packName] = created
                created to true
            }
        }
        if (!isOwner) {
            return deferred.await()
        }

        return try {
            val resolved = resolveSource(packName)
            val result = installMutex.withLock {
                withContext(ioDispatcher) {
                    val activeJob = coroutineContext[Job]
                    install(resolved, isCancelled = { activeJob?.isActive == false })
                }
            }
            val metadata = result.installedMetadata
            if (metadata != null) {
                onPackInstalled?.invoke(metadata)
            }
            deferred.complete(result)
            result
        } catch (err: Throwable) {
            deferred.completeExceptionally(err)
            throw err
        } finally {
            withContext(NonCancellable) {
                jobsMutex.withLock {
                    if (inFlightJobs[packName] === deferred) {
                        inFlightJobs.remove(packName)
                    }
                }
            }
        }
    }

    private suspend fun resolveSource(packName: String): ResolvedSource {
        val direct = sources[packName]
        if (direct != null) {
            return ResolvedSource(
                baseUrl = direct.trimEnd('/'),
                expectedPackId = null,
                expectedManifestSha256 = null,
                catalogEntry = null,
            )
        }
        val client = catalogClient
            ?: throw IOException("No source or catalog configured for Region Pack '$packName'")
        val entry = client.entryFor(packName)
        return ResolvedSource(
            baseUrl = client.packSourceBaseUrl(entry).trimEnd('/'),
            expectedPackId = entry.packId,
            expectedManifestSha256 = entry.manifestSha256,
            catalogEntry = entry,
        )
    }

    private suspend fun install(
        source: ResolvedSource,
        isCancelled: () -> Boolean = { false },
    ): RegionPackDownloadResult {
        if (!RegionPackPathValidator.isAllowedRemoteUrl(source.baseUrl, allowInsecureLoopbackForTesting)) {
            throw CorruptRegionPackException("Non-HTTPS Region Pack source URL rejected")
        }

        val manifestBytes = fetchManifestBytes("${source.baseUrl}/manifest.json")
        val manifestDigest = sha256Hex(manifestBytes)
        if (source.expectedManifestSha256 != null && manifestDigest != source.expectedManifestSha256) {
            throw CorruptRegionPackException("Manifest SHA-256 mismatch vs catalog.json")
        }

        val manifestObj = try {
            Json.parseToJsonElement(manifestBytes.decodeToString()) as? JsonObject
        } catch (err: Throwable) {
            throw CorruptRegionPackException("Corrupt manifest.json", err)
        } ?: throw CorruptRegionPackException("manifest.json root must be a JSON object")

        val schemaVersion = try {
            manifestObj.requireInt("schema_version")
        } catch (err: RegionPackCatalogException) {
            throw CorruptRegionPackException(err.message ?: "Invalid schema_version", err)
        }
        val packId = try {
            manifestObj.requireString("pack_id")
        } catch (err: RegionPackCatalogException) {
            throw CorruptRegionPackException(err.message ?: "Invalid pack_id", err)
        }
        if (schemaVersion != 1 || !RegionPackPathValidator.isValidPackId(packId)) {
            throw CorruptRegionPackException("Invalid manifest schema_version or unsafe pack_id: $packId")
        }
        if (source.expectedPackId != null && packId != source.expectedPackId) {
            throw CorruptRegionPackException("Manifest pack_id '$packId' does not match expected '${source.expectedPackId}'")
        }

        val artifactsObj = manifestObj["artifacts"] as? JsonObject
            ?: throw CorruptRegionPackException("manifest.json missing 'artifacts' object")

        val includeTvba = source.expectedManifestSha256 != null && "routing_tvba" in artifactsObj
        val required = if (includeTvba) REQUIRED_ARTIFACTS + ("routing_tvba" to TVBA_FILE) else REQUIRED_ARTIFACTS
        val artifacts = required.map { (key, expectedFilename) ->
            val entryObj = artifactsObj[key] as? JsonObject
                ?: throw CorruptRegionPackException("manifest.json missing required artifact '$key'")
            val filename = try {
                entryObj.requireString("filename")
            } catch (err: RegionPackCatalogException) {
                throw CorruptRegionPackException(err.message ?: "Invalid filename", err)
            }
            val bytes = try {
                entryObj.requireLong("bytes")
            } catch (err: RegionPackCatalogException) {
                throw CorruptRegionPackException(err.message ?: "Invalid bytes", err)
            }
            val sha256 = try {
                entryObj.requireString("sha256")
            } catch (err: RegionPackCatalogException) {
                throw CorruptRegionPackException(err.message ?: "Invalid sha256", err)
            }
            if (key == "routing_tvba") {
                val fingerprint = manifestObj.requireString("epoch_fingerprint_sha256")
                val snapshot = entryObj.requireString("osm_snapshot_sha256")
                if (bytes !in 160L..(64L shl 20) ||
                    manifestObj.requireString("graph_epoch_id") != source.catalogEntry?.epoch ||
                    !RegionPackPathValidator.isValidHex64(fingerprint) ||
                    entryObj.requireString("epoch_fingerprint_sha256") != fingerprint ||
                    !RegionPackPathValidator.isValidHex64(snapshot) || snapshot.all { it == '0' }
                ) throw CorruptRegionPackException("Invalid bicycle index binding")
            }
            if (filename != expectedFilename ||
                filename.contains('/') ||
                filename.contains('\\') ||
                !RegionPackPathValidator.isValidRelativePath(filename, requiredBasename = expectedFilename) ||
                bytes <= 0L ||
                !RegionPackPathValidator.isValidHex64(sha256)
            ) {
                throw CorruptRegionPackException("Unsafe or invalid artifact descriptor for '$key': $filename")
            }
            ArtifactSpec(key = key, filename = filename, bytes = bytes, sha256 = sha256)
        }

        val canonicalRoot = root.canonicalFile
        val destination = File(canonicalRoot, packId).canonicalFile
        val staging = File(canonicalRoot, ".partial-$manifestDigest")
        if (Files.isSymbolicLink(staging.toPath())) throw CorruptRegionPackException("Invalid staging directory")
        if (destination.parentFile != canonicalRoot || staging.parentFile != canonicalRoot) {
            throw CorruptRegionPackException("Resolved Region Pack directory escapes root")
        }

        if (!canonicalRoot.isDirectory && !canonicalRoot.mkdirs()) {
            throw IOException("Failed to create Region Pack root directory")
        }

        // A direct install may reuse a catalog download's staging directory for identical manifest bytes.
        for (name in listOf(TVBA_FILE, "$TVBA_FILE.part")) {
            val path = File(staging, name).toPath()
            if (!includeTvba || Files.isSymbolicLink(path)) Files.deleteIfExists(path)
        }
        val missing = artifacts.filterNot { matches(File(staging, it.filename), it) }.toMutableList()
        val routingSpec = artifacts.first { it.key == "routing_tar" }
        // The assembled tar adds a 512-byte header and a padded 16-byte index entry per member (ADR-002 §2.3).
        val indexBlocks = (routingSpec.bytes / 512L + 31L) / 32L
        val stagingCosts = listOf(
            WAL_RESERVE_BYTES,
            manifestBytes.size.toLong(),
            routingSpec.bytes,
            (1L + indexBlocks) * 512L,
        )

        fun checkSpace() {
            var capacity = availableCapacity(canonicalRoot)
            val pendingBytes = missing.map { spec ->
                val partFile = File(staging, "${spec.filename}.part")
                val existing = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
                (spec.bytes - existing).coerceAtLeast(0L)
            }
            for (cost in stagingCosts + pendingBytes) {
                if (capacity < cost) {
                    throw InsufficientDiskSpaceException(
                        "Insufficient free storage for Region Pack '$packId' (150 MiB GPS WAL reserve protected)",
                    )
                }
                capacity -= cost
            }
        }

        checkSpace()
        if (!staging.isDirectory && !staging.mkdirs()) {
            throw IOException("Failed to create staging directory")
        }

        val totalPackBytes = artifacts.sumOf { it.bytes }
        val missingFilenames = missing.mapTo(HashSet()) { it.filename }
        var completedBytes = artifacts.sumOf { spec ->
            if (spec.filename in missingFilenames) 0L else spec.bytes
        }
        val initialPartialBytes = artifacts.sumOf { spec ->
            if (spec.filename !in missingFilenames) {
                0L
            } else {
                val partFile = File(staging, "${spec.filename}.part")
                if (partFile.isFile) partFile.length().coerceIn(0L, spec.bytes) else 0L
            }
        }

        fun reportBytes(downloadedBytes: Long, final: Boolean = false) {
            val clampedBytes = downloadedBytes.coerceIn(0L, totalPackBytes)
            val fraction = if (final) {
                1.0
            } else {
                (clampedBytes.toDouble() / totalPackBytes.coerceAtLeast(1L).toDouble()).coerceIn(0.0, 0.99)
            }
            onByteProgress(if (final) totalPackBytes else clampedBytes, totalPackBytes)
            onProgress(fraction)
        }

        reportBytes(completedBytes + initialPartialBytes)

        for (spec in artifacts) {
            if (isCancelled()) {
                throw CancellationException("Region Pack download cancelled")
            }
            if (missing.firstOrNull()?.filename == spec.filename) {
                checkSpace()
                val target = File(staging, spec.filename)
                val artifactUrl = "${source.baseUrl}/${spec.filename}"
                val baseBytes = completedBytes
                downloadArtifactWithRangeResume(
                    url = artifactUrl,
                    spec = spec,
                    staging = staging,
                    target = target,
                    onArtifactBytesWritten = { artifactBytes ->
                        reportBytes(baseBytes + artifactBytes)
                    },
                    isCancelled = isCancelled,
                )
                missing.removeAt(0)
                completedBytes += spec.bytes
            }
            reportBytes(completedBytes)
        }

        checkSpace()
        val stagedManifest = File(staging, "manifest.json")
        val tmpManifest = File(staging, ".manifest.json.tmp")
        FileOutputStream(tmpManifest).use { out ->
            out.write(manifestBytes)
            out.flush()
            out.fd.sync()
        }
        atomicMove(tmpManifest, stagedManifest)

        if (includeTvba) {
            val index = File(staging, TVBA_FILE)
            val snapshot = (artifactsObj.getValue("routing_tvba") as JsonObject).requireString("osm_snapshot_sha256")
            val indexSpec = artifacts.first { it.key == "routing_tvba" }
            if (Files.isSymbolicLink(index.toPath()) || !matches(index, indexSpec)) {
                throw CorruptRegionPackException("Invalid staged bicycle index")
            }
            val header = ByteArray(128)
            DataInputStream(FileInputStream(index)).use { it.readFully(header) }
            fun field(offset: Int) = header.copyOfRange(offset, offset + 32).joinToString("") { "%02x".format(it) }
            if (!header.copyOfRange(0, 8).contentEquals("TVBA0001".toByteArray()) ||
                field(64) != snapshot || field(96) != routingSpec.sha256 ||
                !matches(File(staging, routingSpec.filename), routingSpec) ||
                sha256Hex(stagedManifest.readBytes()) != source.expectedManifestSha256
            ) throw CorruptRegionPackException("Staged bicycle index does not match the catalog pack")
        }
        if (isCancelled()) throw CancellationException("Region Pack download cancelled")
        changeInstalledFiles {
            swapStagingIntoDestination(canonicalRoot, staging, destination, packId)
        }
        reportBytes(totalPackBytes, final = true)
        val installedMetadata = RegionPackManifestParser.parseFromManifestObject(
            manifestObj = manifestObj,
            packDirectory = destination,
            manifestByteSize = manifestBytes.size.toLong(),
            catalogEntry = source.catalogEntry,
        )
        return RegionPackDownloadResult(
            progressFraction = 1.0,
            isComplete = true,
            installedMetadata = installedMetadata,
        )
    }

    private fun fetchManifestBytes(manifestUrl: String): ByteArray {
        val response = transport.openGet(manifestUrl, emptyMap())
        return response.use { resp ->
            if (!RegionPackPathValidator.isAllowedRemoteUrl(resp.finalUrl, allowInsecureLoopbackForTesting)) {
                throw CorruptRegionPackException("Insecure redirect target rejected while fetching manifest.json")
            }
            if (resp.statusCode != 200) {
                throw IOException("Failed to fetch manifest.json (HTTP ${resp.statusCode})")
            }
            readBounded(resp.bodyStream, MAX_MANIFEST_BYTES)
        }
    }

    private fun downloadArtifactWithRangeResume(
        url: String,
        spec: ArtifactSpec,
        staging: File,
        target: File,
        onArtifactBytesWritten: (Long) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        val partFile = File(staging, "${spec.filename}.part")

        var attempt = 0
        while (attempt < 2) {
            attempt += 1
            var existingOffset = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
            if (existingOffset >= spec.bytes) {
                if (matches(partFile, spec)) {
                    atomicMove(partFile, target)
                    onArtifactBytesWritten(spec.bytes)
                    return
                }
                partFile.delete()
                existingOffset = 0L
            }

            val reqHeaders = if (existingOffset > 0L) {
                mapOf("Range" to "bytes=$existingOffset-")
            } else {
                emptyMap()
            }

            val response = transport.openGet(url, reqHeaders)
            var shouldRetryWithoutRange = false
            response.use { resp ->
                if (!RegionPackPathValidator.isAllowedRemoteUrl(resp.finalUrl, allowInsecureLoopbackForTesting)) {
                    throw CorruptRegionPackException("Insecure redirect target rejected during artifact download")
                }
                if (resp.statusCode == 416 && existingOffset > 0L && attempt == 1) {
                    partFile.delete()
                    shouldRetryWithoutRange = true
                    return@use
                }

                val appendMode = when {
                    resp.statusCode == 206 && existingOffset > 0L -> {
                        val contentRange = resp.headerIgnoreCase("Content-Range")
                        if (contentRange != null && !contentRange.lowercase().startsWith("bytes $existingOffset-")) {
                            throw IOException("Unexpected Content-Range header: $contentRange")
                        }
                        true
                    }
                    resp.statusCode == 200 -> {
                        existingOffset = 0L
                        false
                    }
                    else -> throw IOException("Unexpected HTTP status ${resp.statusCode} for ${spec.filename}")
                }

                var totalWritten = existingOffset
                var lastReportedBytes = existingOffset
                var lastReportedAtNanos = System.nanoTime()
                var exceededLimit = false
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                FileOutputStream(partFile, appendMode).use { out ->
                    try {
                        while (true) {
                            if (isCancelled()) {
                                throw CancellationException("Region Pack download cancelled")
                            }
                            val read = resp.bodyStream.read(buffer)
                            if (read == -1) break
                            totalWritten += read.toLong()
                            if (totalWritten > spec.bytes) {
                                exceededLimit = true
                                break
                            }
                            out.write(buffer, 0, read)
                            val nowNanos = System.nanoTime()
                            if (totalWritten - lastReportedBytes >= PROGRESS_THROTTLE_BYTES ||
                                nowNanos - lastReportedAtNanos >= PROGRESS_THROTTLE_NANOS
                            ) {
                                lastReportedBytes = totalWritten
                                lastReportedAtNanos = nowNanos
                                onArtifactBytesWritten(totalWritten)
                            }
                        }
                    } finally {
                        runCatching {
                            out.flush()
                            out.fd.sync()
                        }
                    }
                }
                if (totalWritten > lastReportedBytes && !exceededLimit) {
                    onArtifactBytesWritten(totalWritten)
                }
                if (exceededLimit) {
                    partFile.delete()
                    throw CorruptRegionPackException("Artifact '${spec.filename}' exceeded declared byte length")
                }
                if (totalWritten < spec.bytes) {
                    throw IOException("Interrupted download for '${spec.filename}': received $totalWritten of ${spec.bytes} bytes")
                }
            }
            if (shouldRetryWithoutRange) {
                continue
            }

            if (!matches(partFile, spec)) {
                partFile.delete()
                throw CorruptRegionPackException("SHA-256 verification failed for '${spec.filename}'")
            }
            atomicMove(partFile, target)
            return
        }
        throw IOException("Failed to download '${spec.filename}' after retry")
    }

    suspend fun deletePackFiles(packId: String): Boolean = withContext(ioDispatcher) {
        if (!RegionPackPathValidator.isValidPackId(packId)) {
            return@withContext false
        }
        installMutex.withLock {
            val canonicalRoot = root.canonicalFile
            val target = File(canonicalRoot, packId).canonicalFile
            if (target.parentFile != canonicalRoot) {
                return@withLock false
            }
            val removed = changeInstalledFiles { !target.exists() || target.deleteRecursively() }
            val hasActiveDownloads = jobsMutex.withLock { inFlightJobs.isNotEmpty() }
            canonicalRoot.listFiles()
                ?.forEach { entry ->
                    when {
                        entry.name.startsWith(".staging-$packId-") || entry.name.startsWith(".old-$packId-") -> {
                            entry.deleteRecursively()
                        }
                        entry.name.startsWith(".partial-") && entry.isDirectory -> {
                            val partialPackId = readPartialPackId(entry)
                            if (partialPackId == packId || (partialPackId == null && !hasActiveDownloads)) {
                                entry.deleteRecursively()
                            }
                        }
                    }
                }
            removed
        }
    }

    private fun readPartialPackId(partialDir: File): String? {
        val manifestFile = File(partialDir, "manifest.json")
        if (!manifestFile.isFile) return null
        val rootObj = runCatching {
            Json.parseToJsonElement(manifestFile.readText(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val primitive = rootObj["pack_id"] as? JsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.content.trim().takeIf { it.isNotEmpty() }
    }

    private fun swapStagingIntoDestination(
        canonicalRoot: File,
        staging: File,
        destination: File,
        packId: String,
    ) {
        if (!destination.exists()) {
            atomicMove(staging, destination)
            return
        }
        val backup = File(canonicalRoot, ".old-$packId-${UUID.randomUUID()}")
        atomicMove(destination, backup)
        try {
            atomicMove(staging, destination)
        } catch (err: Throwable) {
            if (err is CancellationException) {
                runCatching { atomicMove(backup, destination) }
                throw err
            }
            runCatching { atomicMove(backup, destination) }
            throw err
        }
        backup.deleteRecursively()
    }

    private fun matches(file: File, spec: ArtifactSpec): Boolean {
        if (!file.isFile || file.length() != spec.bytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return hex == spec.sha256
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val WAL_RESERVE_BYTES: Long = 150L * 1024L * 1024L
        private const val TVBA_FILE = "routing.tar.tvba"
        private const val MAX_MANIFEST_BYTES: Int = 4 * 1024 * 1024
        private const val STREAM_BUFFER_BYTES: Int = 64 * 1024
        private const val PROGRESS_THROTTLE_BYTES: Long = 64L * 1024L
        private const val PROGRESS_THROTTLE_NANOS: Long = 50_000_000L

        internal val REQUIRED_ARTIFACT_KEYS: List<String> = listOf(
            "basemap_pmtiles",
            "routing_tar",
            "hex_index_bin_zst",
        )

        private val REQUIRED_ARTIFACTS = listOf(
            "basemap_pmtiles" to "basemap.pmtiles",
            "routing_tar" to "routing.tar",
            "hex_index_bin_zst" to "hex_index.bin.zst",
        )

        val FALLBACK_CATALOG_DESCRIPTORS: List<com.traverse.presentation.packs.RegionPackCatalogDescriptor> =
            com.traverse.presentation.packs.RegionPackDisplayNames.DEFAULT_FALLBACK_CATALOG
    }
}
