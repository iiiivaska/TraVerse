package com.traverse.adapters.observability

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

actual fun createPlatformLock(): PlatformLock = object : PlatformLock {
    private val delegate = ReentrantLock()

    override fun lock() = delegate.lock()

    override fun unlock() = delegate.unlock()
}

// INVARIANT: ADR-006 §4.1–§4.3 — single dedicated daemon consumer thread; producer threads never block on disk/network I/O.
actual fun createDefaultDrainDispatcher(): DrainDispatcher {
    val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "traverse-obs-drainer").apply { isDaemon = true }
    }
    return DrainDispatcher { task ->
        executor.execute(task)
    }
}

object JvmMonotonicClock : MonotonicClock {
    override fun nowNanos(): Long = System.nanoTime().coerceAtLeast(0L)
}

object JvmDiagnosticZipCodec : DiagnosticZipCodec {
    override fun encode(entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zos ->
            for (name in entries.keys.sorted()) {
                val entry = ZipEntry(name).apply { time = 0L }
                zos.putNextEntry(entry)
                zos.write(entries.getValue(name))
                zos.closeEntry()
            }
        }
        return output.toByteArray()
    }
}

class JvmDiagnosticFileSystem(
    private val directory: File,
) : DiagnosticFileSystem {
    override fun freeSpaceBytes(): Long {
        directory.mkdirs()
        return directory.usableSpace
    }

    override fun listDiagnosticFiles(): List<DiagnosticFileEntry> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles()
            ?.filter { it.isFile }
            ?.map { DiagnosticFileEntry(it.name, it.length(), it.lastModified()) }
            ?: emptyList()
    }

    override fun writeFile(name: String, bytes: ByteArray): Boolean {
        val safeName = sanitizeName(name) ?: return false
        directory.mkdirs()
        val target = File(directory, safeName)
        target.writeBytes(bytes)
        return true
    }

    override fun readFile(name: String): ByteArray? {
        val safeName = sanitizeName(name) ?: return null
        val target = File(directory, safeName)
        return if (target.isFile) target.readBytes() else null
    }

    override fun deleteFile(name: String): Boolean {
        val safeName = sanitizeName(name) ?: return false
        val target = File(directory, safeName)
        return if (target.exists()) target.delete() else false
    }

    private fun sanitizeName(name: String): String? {
        if (name.isBlank() || '/' in name || '\\' in name || ".." in name || '\u0000' in name) return null
        return name
    }
}

fun interface SentryEuHttpPoster {
    fun postEnvelope(envelopeUrl: String, authHeader: String, payloadJson: String): Boolean
}

class JvmDiskBackedSentryEuTransport(
    private val dsn: String,
    private val storageGuard: DiagnosticStorageGuard,
    private val httpPoster: SentryEuHttpPoster = defaultHttpsEnvelopePoster(),
) : TelemetryTransport {
    init {
        require(SentryEuOptions.isValidEuDsn(dsn)) {
            "JvmDiskBackedSentryEuTransport requires an EU Sentry DSN (*.ingest.de.sentry.io)"
        }
    }

    private val lock = createPlatformLock()
    private val envelopeCounter = AtomicLong(0L)
    private val scopeTags = LinkedHashMap<String, String>()
    private val breadcrumbs = ArrayDeque<TelemetryBreadcrumb>(MAX_BREADCRUMBS)
    private val parsedEndpoint: Pair<String, String>? = parseEuEnvelopeEndpoint(dsn)

    override fun setNdkScopeTag(key: String, value: String) = lock.withLock {
        scopeTags[key] = value
    }

    override fun addBreadcrumb(breadcrumb: TelemetryBreadcrumb) = lock.withLock {
        if (breadcrumbs.size >= MAX_BREADCRUMBS) {
            breadcrumbs.removeFirst()
        }
        breadcrumbs.addLast(breadcrumb)
    }

    override fun sendEvent(envelope: TelemetryEnvelope): Boolean {
        val payload = encodeEnvelopeJson(envelope)
        val endpoint = parsedEndpoint
        if (endpoint != null && runCatching { httpPoster.postEnvelope(endpoint.first, endpoint.second, payload) }.getOrDefault(false)) {
            return true
        }
        val seq = envelopeCounter.incrementAndGet()
        return storageGuard.writeSafely(
            name = "sentry-event-${envelope.monoNs}-$seq.json",
            bytes = payload.encodeToByteArray(),
        )
    }

    override fun persistFatalEnvelopeToDisk(envelope: TelemetryEnvelope): Boolean {
        val seq = envelopeCounter.incrementAndGet()
        val payload = encodeEnvelopeJson(envelope)
        return storageGuard.writeSafely(
            name = "sentry-fatal-${envelope.monoNs}-$seq.json",
            bytes = payload.encodeToByteArray(),
        )
    }

    fun currentScopeTags(): Map<String, String> = lock.withLock { LinkedHashMap(scopeTags) }

    fun currentBreadcrumbs(): List<TelemetryBreadcrumb> = lock.withLock { breadcrumbs.toList() }

    private fun encodeEnvelopeJson(envelope: TelemetryEnvelope): String {
        val sb = StringBuilder(256)
        sb.append('{')
        sb.append("\"channel\":"); JsonlV1Serializer.appendJsonString(sb, envelope.channel); sb.append(',')
        sb.append("\"event\":"); JsonlV1Serializer.appendJsonString(sb, envelope.eventName); sb.append(',')
        sb.append("\"level\":"); JsonlV1Serializer.appendJsonString(sb, envelope.level.name); sb.append(',')
        sb.append("\"fatal\":").append(envelope.isFatal).append(',')
        sb.append("\"release\":"); JsonlV1Serializer.appendJsonString(sb, envelope.releaseBuild); sb.append(',')
        sb.append("\"environment\":"); JsonlV1Serializer.appendJsonString(sb, envelope.environment); sb.append(',')
        sb.append("\"mono_ns\":").append(envelope.monoNs).append(',')
        if (envelope.exceptionSummary != null) {
            sb.append("\"exception_type\":"); JsonlV1Serializer.appendJsonString(sb, envelope.exceptionSummary); sb.append(',')
        }
        sb.append("\"tags\":{")
        var firstTag = true
        for ((k, v) in envelope.scopeTagsSnapshot) {
            if (!firstTag) sb.append(',')
            firstTag = false
            JsonlV1Serializer.appendJsonString(sb, k); sb.append(':'); JsonlV1Serializer.appendJsonString(sb, v)
        }
        sb.append("},\"kv\":{")
        var firstKv = true
        for ((k, v) in envelope.kv) {
            if (!firstKv) sb.append(',')
            firstKv = false
            JsonlV1Serializer.appendJsonString(sb, k); sb.append(':')
            when (v) {
                is KvValue.I64 -> sb.append(v.value)
                is KvValue.U64 -> sb.append(v.value)
                is KvValue.F64 -> sb.append(if (v.value.isFinite()) v.value.toString() else "0.0")
                is KvValue.Bool -> sb.append(v.value)
                is KvValue.EnumCode -> JsonlV1Serializer.appendJsonString(sb, v.name)
            }
        }
        sb.append("}}")
        return sb.toString()
    }

    companion object {
        private const val MAX_BREADCRUMBS: Int = 100
        private const val CONNECT_TIMEOUT_MS: Int = 5_000
        private const val READ_TIMEOUT_MS: Int = 5_000

        internal fun parseEuEnvelopeEndpoint(dsn: String): Pair<String, String>? {
            if (dsn.trim() == SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN) return null
            val uri = runCatching { URI(dsn.trim()) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (!host.endsWith(".ingest.de.sentry.io")) return null
            val publicKey = uri.userInfo?.substringBefore(':')?.takeIf { it.isNotBlank() } ?: return null
            val projectId = uri.path.trim('/').takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return null
            val url = "https://$host/api/$projectId/envelope/"
            val auth = "Sentry sentry_version=7, sentry_client=traverse-kmp/1.0, sentry_key=$publicKey"
            return url to auth
        }

        fun defaultHttpsEnvelopePoster(): SentryEuHttpPoster = SentryEuHttpPoster { url, authHeader, payloadJson ->
            val conn = (URI(url).toURL().openConnection() as? HttpURLConnection) ?: return@SentryEuHttpPoster false
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("X-Sentry-Auth", authHeader)
                conn.outputStream.use { it.write(payloadJson.encodeToByteArray()) }
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }
    }
}
