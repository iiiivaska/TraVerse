package com.traverse.adapters.observability

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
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

actual fun extractRawStackFrames(throwable: Throwable, maxFrames: Int): List<RawStackFrame> {
    if (maxFrames <= 0) return emptyList()
    val elements = throwable.stackTrace
    val count = minOf(elements.size, maxFrames)
    val out = ArrayList<RawStackFrame>(count)
    for (i in 0 until count) {
        val el = elements[i]
        out.add(
            RawStackFrame(
                module = el.className.orEmpty(),
                function = el.methodName.orEmpty(),
                fileName = el.fileName,
                lineNumber = el.lineNumber.takeIf { it > 0 },
            ),
        )
    }
    return out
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
    fun postEnvelope(envelopeUrl: String, authHeader: String, contentType: String, payloadWire: String): Boolean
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
    private val spoolLock = createPlatformLock()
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
        val wireEnvelope = encodeSentryWireEnvelope(envelope)
        val endpoint = parsedEndpoint
        if (endpoint != null &&
            runCatching {
                httpPoster.postEnvelope(endpoint.first, endpoint.second, CONTENT_TYPE_SENTRY_ENVELOPE, wireEnvelope)
            }.getOrDefault(false)
        ) {
            return true
        }
        val seq = envelopeCounter.incrementAndGet()
        return storageGuard.writeSafely(
            name = "sentry-event-${envelope.monoNs}-$seq$SPOOL_SUFFIX",
            bytes = wireEnvelope.encodeToByteArray(),
        )
    }

    override fun persistFatalEnvelopeToDisk(envelope: TelemetryEnvelope): Boolean {
        val seq = envelopeCounter.incrementAndGet()
        val wireEnvelope = encodeSentryWireEnvelope(envelope)
        return storageGuard.writeSafely(
            name = "sentry-fatal-${envelope.monoNs}-$seq$SPOOL_SUFFIX",
            bytes = wireEnvelope.encodeToByteArray(),
        )
    }

    // INVARIANT: ADR-006 §7.1–§7.2 — recover persisted fatal & offline spool envelopes, deleting strictly after 2xx; fatals are prioritized and exempt from non-fatal launch cap.
    override fun flushPersistedEnvelopes(shouldContinue: () -> Boolean): Int =
        flushPersistedEnvelopesWithBudget(
            maxNonFatalDeliveries = Int.MAX_VALUE,
            shouldContinue = shouldContinue,
        ).totalDelivered

    override fun flushPersistedEnvelopesWithBudget(
        maxNonFatalDeliveries: Int,
        shouldContinue: () -> Boolean,
    ): PersistedSpoolFlushResult = spoolLock.withLock {
        val endpoint = parsedEndpoint ?: return@withLock PersistedSpoolFlushResult()
        if (!shouldContinue()) return@withLock PersistedSpoolFlushResult()
        val nonFatalCap = maxNonFatalDeliveries.coerceAtLeast(0)
        val pending = storageGuard.listDiagnosticFiles()
            .filter { isSpooledEnvelopeFile(it.name) }
            .sortedWith(
                compareBy<DiagnosticFileEntry> { if (it.name.startsWith("sentry-fatal-")) 0 else 1 }
                    .thenBy { it.modifiedAtEpochMs }
                    .thenBy { it.name },
            )
        var fatalDelivered = 0
        var nonFatalDelivered = 0
        for (entry in pending) {
            if (!shouldContinue()) break
            val isFatal = entry.name.startsWith("sentry-fatal-")
            if (!isFatal && nonFatalDelivered >= nonFatalCap) {
                break
            }
            val raw = storageGuard.readFile(entry.name) ?: continue
            val wireBody = raw.decodeToString()
            val ok = runCatching {
                httpPoster.postEnvelope(endpoint.first, endpoint.second, CONTENT_TYPE_SENTRY_ENVELOPE, wireBody)
            }.getOrDefault(false)
            if (ok) {
                storageGuard.deleteFile(entry.name)
                if (isFatal) {
                    fatalDelivered += 1
                } else {
                    nonFatalDelivered += 1
                }
            } else {
                break
            }
        }
        PersistedSpoolFlushResult(
            fatalDelivered = fatalDelivered,
            nonFatalDelivered = nonFatalDelivered,
        )
    }

    fun currentScopeTags(): Map<String, String> = lock.withLock { LinkedHashMap(scopeTags) }

    fun currentBreadcrumbs(): List<TelemetryBreadcrumb> = lock.withLock { breadcrumbs.toList() }

    // INVARIANT: Wire-compatible 3-line Sentry Envelope (header + item header with exact UTF-8 byte length + event JSON).
    internal fun encodeSentryWireEnvelope(envelope: TelemetryEnvelope): String {
        val eventId = UUID.randomUUID().toString().replace("-", "")
        val eventJson = encodeSentryEventPayloadJson(eventId, envelope)
        val payloadBytes = eventJson.encodeToByteArray().size
        val envHeader = buildString(160) {
            append("{\"event_id\":")
            JsonlV1Serializer.appendJsonString(this, eventId)
            append(",\"dsn\":")
            JsonlV1Serializer.appendJsonString(this, dsn.trim())
            append(",\"sdk\":{\"name\":\"traverse.kmp\",\"version\":\"1.0.0\"}}")
        }
        val itemHeader = "{\"type\":\"event\",\"content_type\":\"application/json\",\"length\":$payloadBytes}"
        return "$envHeader\n$itemHeader\n$eventJson\n"
    }

    private fun encodeSentryEventPayloadJson(eventId: String, envelope: TelemetryEnvelope): String {
        val sentryLevel = when (envelope.level) {
            LogLevel.FATAL -> "fatal"
            LogLevel.ERROR -> "error"
            LogLevel.WARN -> "warning"
            LogLevel.INFO -> "info"
            LogLevel.DEBUG, LogLevel.TRACE, LogLevel.OFF -> "debug"
        }
        val sb = StringBuilder(384)
        sb.append('{')
        sb.append("\"event_id\":"); JsonlV1Serializer.appendJsonString(sb, eventId); sb.append(',')
        sb.append("\"platform\":\"java\",")
        sb.append("\"level\":"); JsonlV1Serializer.appendJsonString(sb, sentryLevel); sb.append(',')
        sb.append("\"release\":"); JsonlV1Serializer.appendJsonString(sb, envelope.releaseBuild); sb.append(',')
        sb.append("\"environment\":"); JsonlV1Serializer.appendJsonString(sb, envelope.environment); sb.append(',')
        sb.append("\"message\":{\"formatted\":"); JsonlV1Serializer.appendJsonString(sb, envelope.eventName); sb.append("},")
        if (envelope.exceptionSummary != null || envelope.stackFrames.isNotEmpty()) {
            sb.append("\"exception\":{\"values\":[{\"type\":")
            JsonlV1Serializer.appendJsonString(sb, envelope.exceptionSummary ?: "UnhandledException")
            sb.append(",\"mechanism\":{\"type\":\"generic\",\"handled\":")
            sb.append(!envelope.isFatal)
            sb.append('}')
            if (envelope.stackFrames.isNotEmpty()) {
                // INVARIANT: Sentry Stack Trace Interface requires oldest-caller-first ordering; strictly symbolic fields only.
                sb.append(",\"stacktrace\":{\"frames\":[")
                envelope.stackFrames.asReversed().forEachIndexed { idx, frame ->
                    if (idx > 0) sb.append(',')
                    sb.append("{\"module\":"); JsonlV1Serializer.appendJsonString(sb, frame.module)
                    sb.append(",\"function\":"); JsonlV1Serializer.appendJsonString(sb, frame.function)
                    if (frame.fileName != null) {
                        sb.append(",\"filename\":"); JsonlV1Serializer.appendJsonString(sb, frame.fileName)
                    }
                    if (frame.lineNumber != null) {
                        sb.append(",\"lineno\":").append(frame.lineNumber)
                    }
                    sb.append(",\"in_app\":").append(frame.inApp).append('}')
                }
                sb.append("]}")
            }
            sb.append("}]},")
        }
        sb.append("\"tags\":{")
        sb.append("\"channel\":"); JsonlV1Serializer.appendJsonString(sb, envelope.channel); sb.append(',')
        sb.append("\"event\":"); JsonlV1Serializer.appendJsonString(sb, envelope.eventName)
        for ((k, v) in envelope.scopeTagsSnapshot) {
            if (k == "channel" || k == "event") continue
            sb.append(',')
            JsonlV1Serializer.appendJsonString(sb, k); sb.append(':'); JsonlV1Serializer.appendJsonString(sb, v)
        }
        sb.append("},\"extra\":{")
        sb.append("\"mono_ns\":").append(envelope.monoNs).append(",\"fatal\":").append(envelope.isFatal)
        for ((k, v) in envelope.kv) {
            sb.append(',')
            JsonlV1Serializer.appendJsonString(sb, k); sb.append(':')
            when (v) {
                is KvValue.I64 -> sb.append(v.value)
                is KvValue.U64 -> sb.append(v.value)
                is KvValue.F64 -> sb.append(if (v.value.isFinite()) v.value.toString() else "0.0")
                is KvValue.Bool -> sb.append(v.value)
                is KvValue.EnumCode -> JsonlV1Serializer.appendJsonString(sb, v.name)
            }
        }
        sb.append("}")
        if (envelope.breadcrumbsSnapshot.isNotEmpty()) {
            sb.append(",\"breadcrumbs\":{\"values\":[")
            envelope.breadcrumbsSnapshot.forEachIndexed { idx, bc ->
                if (idx > 0) sb.append(',')
                sb.append("{\"category\":"); JsonlV1Serializer.appendJsonString(sb, bc.channel)
                sb.append(",\"message\":"); JsonlV1Serializer.appendJsonString(sb, bc.eventName)
                sb.append(",\"level\":"); JsonlV1Serializer.appendJsonString(sb, bc.level.name.lowercase())
                sb.append(",\"data\":{\"mono_ns\":").append(bc.monoNs).append("}}")
            }
            sb.append("]}")
        }
        sb.append('}')
        return sb.toString()
    }

    companion object {
        const val CONTENT_TYPE_SENTRY_ENVELOPE: String = "application/x-sentry-envelope"
        const val SPOOL_SUFFIX: String = ".envelope"
        private const val MAX_BREADCRUMBS: Int = 100
        private const val CONNECT_TIMEOUT_MS: Int = 5_000
        private const val READ_TIMEOUT_MS: Int = 5_000

        internal fun isSpooledEnvelopeFile(name: String): Boolean =
            (name.startsWith("sentry-fatal-") || name.startsWith("sentry-event-")) &&
                name.endsWith(SPOOL_SUFFIX)

        internal fun parseEuEnvelopeEndpoint(dsn: String): Pair<String, String>? {
            if (dsn.trim() == SentryEuOptions.UNCONFIGURED_LOCAL_SPOOL_DSN) return null
            val uri = runCatching { URI(dsn.trim()) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (!host.endsWith(".ingest.de.sentry.io")) return null
            val publicKey = uri.userInfo?.substringBefore(':')?.takeIf { it.isNotBlank() } ?: return null
            val projectId = uri.path.trim('/').takeIf { it.all(Char::isDigit) && it.isNotEmpty() } ?: return null
            val url = "https://$host/api/$projectId/envelope/"
            val auth = "Sentry sentry_version=7, sentry_client=traverse.kmp/1.0.0, sentry_key=$publicKey"
            return url to auth
        }

        fun defaultHttpsEnvelopePoster(): SentryEuHttpPoster = SentryEuHttpPoster { url, authHeader, contentType, payloadWire ->
            val conn = (URI(url).toURL().openConnection() as? HttpURLConnection) ?: return@SentryEuHttpPoster false
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType)
                conn.setRequestProperty("X-Sentry-Auth", authHeader)
                conn.outputStream.use { it.write(payloadWire.encodeToByteArray()) }
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }
    }
}
