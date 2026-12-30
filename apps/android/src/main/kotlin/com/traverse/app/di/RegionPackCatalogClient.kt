package com.traverse.app.di

import com.traverse.domain.model.GeoCoordinate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class RegionPackCatalogException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

data class RegionPackHttpResponse(
    val statusCode: Int,
    val finalUrl: String,
    val headers: Map<String, String>,
    val bodyStream: InputStream,
) : Closeable {
    fun headerIgnoreCase(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    override fun close() {
        bodyStream.close()
    }
}

fun interface RegionPackHttpTransport {
    @Throws(IOException::class)
    fun openGet(url: String, headers: Map<String, String>): RegionPackHttpResponse
}

class HttpUrlConnectionRegionPackTransport(
    private val allowInsecureLoopbackForTesting: Boolean = false,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
) : RegionPackHttpTransport {

    override fun openGet(url: String, headers: Map<String, String>): RegionPackHttpResponse {
        var currentUrl = url
        var redirects = 0
        while (true) {
            if (!RegionPackPathValidator.isAllowedRemoteUrl(currentUrl, allowInsecureLoopbackForTesting)) {
                throw RegionPackCatalogException("Rejected non-HTTPS region pack URL scheme")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                for ((k, v) in headers) {
                    setRequestProperty(k, v)
                }
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || redirects >= MAX_REDIRECTS) {
                    throw IOException("Invalid or excessive redirect ($code)")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
                redirects += 1
                continue
            }

            val responseHeaders = buildMap {
                for ((k, values) in conn.headerFields) {
                    if (k != null && !values.isNullOrEmpty()) {
                        put(k, values.first())
                    }
                }
            }
            val rawStream = if (code in 200..299) {
                conn.inputStream
            } else {
                // INVARIANT: minSdk 28 has no InputStream.nullInputStream() (API 33+); use ByteArrayInputStream.
                conn.errorStream ?: ByteArrayInputStream(ByteArray(0))
            }
            val wrapped = object : InputStream() {
                override fun read(): Int = rawStream.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = rawStream.read(b, off, len)
                override fun close() {
                    try {
                        rawStream.close()
                    } finally {
                        conn.disconnect()
                    }
                }
            }
            return RegionPackHttpResponse(
                statusCode = code,
                finalUrl = currentUrl,
                headers = responseHeaders,
                bodyStream = wrapped,
            )
        }
    }

    private companion object {
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val MAX_REDIRECTS = 3
    }
}

object RegionPackPathValidator {
    private val STRICT_PACK_ID_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,95}$")
    private val SAFE_SEGMENT_REGEX = Regex("^[a-zA-Z0-9._-]{1,128}$")
    private val HEX64_REGEX = Regex("^[0-9a-f]{64}$")

    fun isValidPackId(raw: String): Boolean = STRICT_PACK_ID_REGEX.matches(raw)

    fun isValidHex64(raw: String): Boolean = HEX64_REGEX.matches(raw)

    fun isValidRelativePath(raw: String, requiredBasename: String? = null): Boolean {
        if (raw.isEmpty() || raw.startsWith("/") || raw.endsWith("/") || raw.contains("\\") || raw.contains("..")) {
            return false
        }
        if (raw.any { it == ':' || it == '?' || it == '#' || it == '\u0000' || it.isWhitespace() }) {
            return false
        }
        val segments = raw.split('/')
        if (segments.isEmpty()) return false
        for (segment in segments) {
            if (segment.isEmpty() || segment == "." || segment == ".." || !SAFE_SEGMENT_REGEX.matches(segment)) {
                return false
            }
        }
        if (requiredBasename != null && segments.last() != requiredBasename) {
            return false
        }
        return true
    }

    fun isAllowedRemoteUrl(rawUrl: String, allowInsecureLoopbackForTesting: Boolean): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host.isEmpty()) return false
        if (scheme == "https") return true
        if (allowInsecureLoopbackForTesting && scheme == "http") {
            return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        }
        return false
    }
}

data class RegionPackCatalogBBox(
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double,
) {
    fun validate() {
        if (!minLon.isFinite() || !minLat.isFinite() || !maxLon.isFinite() || !maxLat.isFinite()) {
            throw RegionPackCatalogException("Non-finite bbox coordinate")
        }
        if (minLon < -180.0 || maxLon > 180.0 || minLat < -90.0 || maxLat > 90.0) {
            throw RegionPackCatalogException("Out-of-range bbox coordinates")
        }
        if (minLon >= maxLon || minLat >= maxLat) {
            throw RegionPackCatalogException("Empty or inverted bbox")
        }
    }

    fun contains(coord: GeoCoordinate): Boolean =
        coord.lonDeg in minLon..maxLon && coord.latDeg in minLat..maxLat

    val areaDegreesSq: Double
        get() = (maxLon - minLon).coerceAtLeast(0.0) * (maxLat - minLat).coerceAtLeast(0.0)

    override fun toString(): String = "RegionPackCatalogBBox(<redacted>)"
}

data class RegionPackCatalogEntry(
    val packId: String,
    val displayName: String,
    val bbox: RegionPackCatalogBBox,
    val totalBytes: Long,
    val hexCount: Int,
    val manifestPath: String,
    val manifestSha256: String,
    val epoch: String,
    val regionGroup: String? = null,
) {
    // INVARIANT: ADR-006 §5.2 — prevent catalog pack IDs or region names in logs/crash breadcrumbs.
    override fun toString(): String = "RegionPackCatalogEntry(<redacted>)"

    fun validate() {
        if (!RegionPackPathValidator.isValidPackId(packId)) {
            throw RegionPackCatalogException("Unsafe pack_id: $packId")
        }
        if (displayName.isBlank()) {
            throw RegionPackCatalogException("Empty display_name for $packId")
        }
        bbox.validate()
        if (totalBytes <= 0L) {
            throw RegionPackCatalogException("total_bytes must be > 0 for $packId")
        }
        if (hexCount < 0) {
            throw RegionPackCatalogException("hex_count must be >= 0 for $packId")
        }
        if (!RegionPackPathValidator.isValidRelativePath(manifestPath, requiredBasename = "manifest.json")) {
            throw RegionPackCatalogException("Unsafe manifest_path for $packId")
        }
        if (!RegionPackPathValidator.isValidHex64(manifestSha256)) {
            throw RegionPackCatalogException("Invalid manifest_sha256 for $packId")
        }
        if (epoch.isBlank()) {
            throw RegionPackCatalogException("Empty epoch for $packId")
        }
    }
}

data class RegionPackCatalog(
    val schemaVersion: Int,
    val generatedAt: String,
    val packs: List<RegionPackCatalogEntry>,
) {
    fun validate() {
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw RegionPackCatalogException("Unsupported catalog schema_version: $schemaVersion")
        }
        if (generatedAt.isBlank()) {
            throw RegionPackCatalogException("Empty generated_at")
        }
        val seen = HashSet<String>(packs.size)
        for (entry in packs) {
            entry.validate()
            if (!seen.add(entry.packId)) {
                throw RegionPackCatalogException("Duplicate pack_id: ${entry.packId}")
            }
        }
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1

        fun parseAndValidate(bytes: ByteArray): RegionPackCatalog {
            val root = try {
                Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
            } catch (err: Throwable) {
                throw RegionPackCatalogException("Corrupt catalog.json", err)
            } ?: throw RegionPackCatalogException("catalog.json root must be a JSON object")

            val schemaVersion = root.requireInt("schema_version")
            val generatedAt = root.requireString("generated_at")
            val packsArr = root["packs"] as? JsonArray
                ?: throw RegionPackCatalogException("catalog.json missing 'packs' array")

            val entries = packsArr.mapIndexed { idx, el ->
                val obj = el as? JsonObject
                    ?: throw RegionPackCatalogException("packs[$idx] must be a JSON object")
                val bboxObj = obj["bbox"] as? JsonObject
                    ?: throw RegionPackCatalogException("packs[$idx] missing 'bbox' object")
                RegionPackCatalogEntry(
                    packId = obj.requireString("pack_id"),
                    displayName = obj.requireString("display_name"),
                    bbox = RegionPackCatalogBBox(
                        minLon = bboxObj.requireDouble("min_lon"),
                        minLat = bboxObj.requireDouble("min_lat"),
                        maxLon = bboxObj.requireDouble("max_lon"),
                        maxLat = bboxObj.requireDouble("max_lat"),
                    ),
                    totalBytes = obj.requireLong("total_bytes"),
                    hexCount = obj.requireInt("hex_count"),
                    manifestPath = obj.requireString("manifest_path"),
                    manifestSha256 = obj.requireString("manifest_sha256"),
                    epoch = obj.requireString("epoch"),
                    regionGroup = (obj["region_group"] as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.content
                        ?.trim()
                        ?.takeIf(String::isNotEmpty),
                )
            }
            return RegionPackCatalog(
                schemaVersion = schemaVersion,
                generatedAt = generatedAt,
                packs = entries,
            ).also { it.validate() }
        }
    }
}

class RegionPackCatalogClient(
    private val baseUrl: String? = resolveConfiguredBaseUrl(),
    private val cacheFile: File,
    private val allowInsecureLoopbackForTesting: Boolean = false,
    private val transport: RegionPackHttpTransport = HttpUrlConnectionRegionPackTransport(
        allowInsecureLoopbackForTesting = allowInsecureLoopbackForTesting,
    ),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val hasConfiguredRemoteUrl: Boolean
        get() = !baseUrl.isNullOrBlank()

    suspend fun fetchCatalog(): RegionPackCatalog = withContext(ioDispatcher) {
        val normalizedBase = baseUrl?.trim()?.trimEnd('/')
        if (normalizedBase.isNullOrEmpty()) {
            return@withContext loadCachedCatalog()
                ?: throw RegionPackCatalogException("TRAVERSE_REGION_PACK_CDN_URL is not configured")
        }
        if (!RegionPackPathValidator.isAllowedRemoteUrl(normalizedBase, allowInsecureLoopbackForTesting)) {
            throw RegionPackCatalogException("Insecure catalog CDN URL scheme rejected")
        }

        val catalogUrl = "$normalizedBase/catalog.json"
        val rawBytes = try {
            transport.openGet(catalogUrl, emptyMap()).use { resp ->
                if (!RegionPackPathValidator.isAllowedRemoteUrl(resp.finalUrl, allowInsecureLoopbackForTesting)) {
                    throw RegionPackCatalogException("Insecure redirect target rejected")
                }
                if (resp.statusCode >= 500) {
                    return@withContext loadCachedCatalog()
                        ?: throw RegionPackCatalogException("Catalog server error HTTP ${resp.statusCode}")
                }
                if (resp.statusCode != 200) {
                    throw RegionPackCatalogException("Unexpected catalog HTTP status ${resp.statusCode}")
                }
                readBounded(resp.bodyStream, MAX_CATALOG_BYTES)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: RegionPackCatalogException) {
            throw err
        } catch (err: IOException) {
            return@withContext loadCachedCatalog() ?: throw err
        }

        val catalog = RegionPackCatalog.parseAndValidate(rawBytes)
        persistCacheAtomically(rawBytes)
        catalog
    }

    fun loadCachedCatalog(): RegionPackCatalog? {
        if (!cacheFile.isFile) return null
        if (cacheFile.length() > MAX_CATALOG_BYTES) {
            throw RegionPackCatalogException("Cached catalog exceeds size cap")
        }
        return RegionPackCatalog.parseAndValidate(cacheFile.readBytes())
    }

    suspend fun entryFor(packId: String): RegionPackCatalogEntry {
        if (!RegionPackPathValidator.isValidPackId(packId)) {
            throw RegionPackCatalogException("Unsafe pack_id: $packId")
        }
        val catalog = fetchCatalog()
        return catalog.packs.firstOrNull { it.packId == packId }
            ?: throw RegionPackCatalogException("Region Pack not found in catalog: $packId")
    }

    fun manifestUrl(entry: RegionPackCatalogEntry): String {
        entry.validate()
        val normalizedBase = baseUrl?.trim()?.trimEnd('/')
            ?: throw RegionPackCatalogException("TRAVERSE_REGION_PACK_CDN_URL is not configured")
        if (!RegionPackPathValidator.isAllowedRemoteUrl(normalizedBase, allowInsecureLoopbackForTesting)) {
            throw RegionPackCatalogException("Insecure catalog CDN URL scheme rejected")
        }
        return "$normalizedBase/${entry.manifestPath}"
    }

    fun packSourceBaseUrl(entry: RegionPackCatalogEntry): String {
        val manifest = manifestUrl(entry)
        return manifest.substringBeforeLast('/')
    }

    private fun persistCacheAtomically(bytes: ByteArray) {
        val parent = cacheFile.parentFile ?: throw IOException("Cache file requires a parent directory")
        if (!parent.isDirectory && !parent.mkdirs()) {
            throw IOException("Failed to create catalog cache directory")
        }
        val tmp = File(parent, ".${cacheFile.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            atomicMove(tmp, cacheFile)
        } finally {
            if (tmp.exists()) {
                tmp.delete()
            }
        }
    }

    companion object {
        const val CDN_URL_ENV_KEY = "TRAVERSE_REGION_PACK_CDN_URL"
        const val CDN_URL_SYSPROP_KEY = "traverse.regionPackCdnUrl"
        const val MAX_CATALOG_BYTES = 4 * 1024 * 1024

        fun resolveConfiguredBaseUrl(
            explicitUrl: String? = null,
            systemProperty: String? = System.getProperty(CDN_URL_SYSPROP_KEY) ?: System.getProperty(CDN_URL_ENV_KEY),
            env: Map<String, String> = System.getenv(),
            metadataUrl: String? = null,
            buildConfigUrl: String? = null,
            allowInsecureLoopbackForTesting: Boolean = false,
        ): String? {
            val candidate = listOf(explicitUrl, systemProperty, env[CDN_URL_ENV_KEY], metadataUrl, buildConfigUrl)
                .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
                ?: return null
            return candidate.takeIf {
                RegionPackPathValidator.isAllowedRemoteUrl(it, allowInsecureLoopbackForTesting)
            }
        }
    }
}

internal fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read == -1) break
        total += read
        if (total > maxBytes) {
            throw RegionPackCatalogException("Response exceeds maximum size ($maxBytes bytes)")
        }
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

internal fun atomicMove(source: File, destination: File) {
    try {
        Files.move(
            source.toPath(),
            destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
            source.toPath(),
            destination.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }
}

internal fun JsonObject.requireString(key: String): String {
    val primitive = this[key] as? JsonPrimitive
    if (primitive == null || !primitive.isString) {
        throw RegionPackCatalogException("Missing or non-string field '$key'")
    }
    return primitive.content
}

internal fun JsonObject.requireInt(key: String): Int {
    val primitive = this[key] as? JsonPrimitive
    if (primitive == null || primitive.isString || primitive.booleanOrNull != null) {
        throw RegionPackCatalogException("Missing or invalid integer field '$key'")
    }
    return primitive.intOrNull
        ?: throw RegionPackCatalogException("Missing or invalid integer field '$key'")
}

internal fun JsonObject.requireLong(key: String): Long {
    val primitive = this[key] as? JsonPrimitive
    if (primitive == null || primitive.isString || primitive.booleanOrNull != null) {
        throw RegionPackCatalogException("Missing or invalid long field '$key'")
    }
    return primitive.longOrNull
        ?: throw RegionPackCatalogException("Missing or invalid long field '$key'")
}

internal fun JsonObject.requireDouble(key: String): Double {
    val primitive = this[key] as? JsonPrimitive
    if (primitive == null || primitive.isString || primitive.booleanOrNull != null) {
        throw RegionPackCatalogException("Missing or invalid number field '$key'")
    }
    return primitive.doubleOrNull
        ?: throw RegionPackCatalogException("Missing or invalid number field '$key'")
}
