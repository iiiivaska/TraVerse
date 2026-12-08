package com.traverse.app.di

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class RegionPackDownloadResult(
    val progressFraction: Double,
    val isComplete: Boolean,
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
    )

    private val jobsMutex = Mutex()
    private val inFlightJobs = HashMap<String, CompletableDeferred<RegionPackDownloadResult>>()
    // INVARIANT (ADR-002 §2.3): serialize pack installs so concurrent downloads never double-budget the 150 MiB GPS WAL reserve.
    private val installMutex = Mutex()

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
                    install(resolved)
                }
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
            return ResolvedSource(baseUrl = direct.trimEnd('/'), expectedPackId = null, expectedManifestSha256 = null)
        }
        val client = catalogClient
            ?: throw IOException("No source or catalog configured for Region Pack '$packName'")
        val entry = client.entryFor(packName)
        return ResolvedSource(
            baseUrl = client.packSourceBaseUrl(entry).trimEnd('/'),
            expectedPackId = entry.packId,
            expectedManifestSha256 = entry.manifestSha256,
        )
    }

    private fun install(source: ResolvedSource): RegionPackDownloadResult {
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

        val artifacts = REQUIRED_ARTIFACTS.map { (key, expectedFilename) ->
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
        val staging = File(canonicalRoot, ".partial-$manifestDigest").canonicalFile
        if (destination.parentFile != canonicalRoot || staging.parentFile != canonicalRoot) {
            throw CorruptRegionPackException("Resolved Region Pack directory escapes root")
        }

        if (!canonicalRoot.isDirectory && !canonicalRoot.mkdirs()) {
            throw IOException("Failed to create Region Pack root directory")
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

        for ((index, spec) in artifacts.withIndex()) {
            if (missing.firstOrNull()?.filename == spec.filename) {
                checkSpace()
                val target = File(staging, spec.filename)
                val artifactUrl = "${source.baseUrl}/${spec.filename}"
                downloadArtifactWithRangeResume(artifactUrl, spec, staging, target)
                missing.removeAt(0)
            }
            onProgress((index + 1).toDouble() / artifacts.size.toDouble())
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

        swapStagingIntoDestination(canonicalRoot, staging, destination, packId)
        return RegionPackDownloadResult(progressFraction = 1.0, isComplete = true)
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
    ) {
        val partFile = File(staging, "${spec.filename}.part")

        var attempt = 0
        while (attempt < 2) {
            attempt += 1
            var existingOffset = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
            if (existingOffset >= spec.bytes) {
                if (matches(partFile, spec)) {
                    atomicMove(partFile, target)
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
                var exceededLimit = false
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                FileOutputStream(partFile, appendMode).use { out ->
                    try {
                        while (true) {
                            val read = resp.bodyStream.read(buffer)
                            if (read == -1) break
                            totalWritten += read.toLong()
                            if (totalWritten > spec.bytes) {
                                exceededLimit = true
                                break
                            }
                            out.write(buffer, 0, read)
                        }
                    } finally {
                        runCatching {
                            out.flush()
                            out.fd.sync()
                        }
                    }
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
        private const val MAX_MANIFEST_BYTES: Int = 4 * 1024 * 1024
        private const val STREAM_BUFFER_BYTES: Int = 64 * 1024

        private val REQUIRED_ARTIFACTS = listOf(
            "basemap_pmtiles" to "basemap.pmtiles",
            "routing_tar" to "routing.tar",
            "hex_index_bin_zst" to "hex_index.bin.zst",
        )
    }
}
