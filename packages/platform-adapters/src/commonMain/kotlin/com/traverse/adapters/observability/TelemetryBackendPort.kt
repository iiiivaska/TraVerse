package com.traverse.adapters.observability

import com.traverse.adapters.redactor.TraVerseRedactor

data class SentryEuOptions(
    val dsn: String,
    val environment: RuntimeEnvironment,
    val releaseBuild: String,
    val sendDefaultPii: Boolean = false,
    val autoUserId: Boolean = false,
    val storeClientIp: Boolean = false,
    val attachScreenshot: Boolean = false,
    val attachViewHierarchy: Boolean = false,
    val sessionReplayEnabled: Boolean = false,
    val userInteractionBreadcrumbsEnabled: Boolean = false,
    val httpBreadcrumbsEnabled: Boolean = false,
    val logcatAutoInstrumentationEnabled: Boolean = false,
    val consoleBreadcrumbsEnabled: Boolean = false,
    val tracesSampleRate: Double = 0.0,
    val profilesSampleRate: Double = 0.0,
    val crashpadMinidumpEnabled: Boolean = false,
    val ndkInprocEnabled: Boolean = true,
    val anrEnabled: Boolean = true,
    val appHangEnabled: Boolean = true,
    val watchdogTerminationEnabled: Boolean = true,
    val maxNonFatalPerLaunch: Int = DEFAULT_MAX_NON_FATAL_PER_LAUNCH,
) {
    init {
        // INVARIANT: ADR-006 §7.1 (D-63 A) — enforce EU Sentry residency and hard-disable all PII/minidump/tracing features.
        require(isValidEuDsn(dsn)) { "Sentry DSN must target EU ingestion host (*.ingest.de.sentry.io)" }
        require(!sendDefaultPii) { "sendDefaultPii must be false" }
        require(!autoUserId) { "autoUserId must be false" }
        require(!storeClientIp) { "storeClientIp must be false" }
        require(!attachScreenshot) { "attachScreenshot must be false" }
        require(!attachViewHierarchy) { "attachViewHierarchy must be false" }
        require(!sessionReplayEnabled) { "sessionReplayEnabled must be false" }
        require(!userInteractionBreadcrumbsEnabled) { "userInteractionBreadcrumbsEnabled must be false" }
        require(!httpBreadcrumbsEnabled) { "httpBreadcrumbsEnabled must be false" }
        require(!logcatAutoInstrumentationEnabled) { "logcatAutoInstrumentationEnabled must be false" }
        require(!consoleBreadcrumbsEnabled) { "consoleBreadcrumbsEnabled must be false" }
        require(tracesSampleRate == 0.0) { "tracesSampleRate must be 0.0" }
        require(profilesSampleRate == 0.0) { "profilesSampleRate must be 0.0" }
        require(!crashpadMinidumpEnabled) { "crashpad/minidump is hard-banned (ADR-006 §5.1)" }
        require(maxNonFatalPerLaunch in 1..DEFAULT_MAX_NON_FATAL_PER_LAUNCH) {
            "maxNonFatalPerLaunch must be in 1..$DEFAULT_MAX_NON_FATAL_PER_LAUNCH"
        }
    }

    override fun toString(): String =
        "SentryEuOptions(env=${environment.buildSuffix}, release=$releaseBuild, dsn=${TraVerseRedactor.REDACTED_SECRET})"

    companion object {
        const val DEFAULT_MAX_NON_FATAL_PER_LAUNCH: Int = 10
        const val UNCONFIGURED_LOCAL_SPOOL_DSN: String = "https://unconfigured@local.ingest.de.sentry.io/0"
        private val EU_DSN_RE = Regex("""^https://[^@\s]+@[A-Za-z0-9.-]+\.ingest\.de\.sentry\.io/\d+$""")

        fun isValidEuDsn(dsn: String): Boolean = EU_DSN_RE.matches(dsn.trim())
    }
}

data class TelemetryBreadcrumb(
    val channel: String,
    val eventName: String,
    val level: LogLevel,
    val monoNs: Long,
    val kv: Map<String, KvValue>,
)

data class StructuredStackFrame(
    val module: String,
    val function: String,
    val fileName: String? = null,
    val lineNumber: Int? = null,
    val inApp: Boolean = false,
)

data class TelemetryEnvelope(
    val channel: String,
    val eventName: String,
    val level: LogLevel,
    val isFatal: Boolean,
    val releaseBuild: String,
    val environment: String,
    val monoNs: Long,
    val kv: Map<String, KvValue>,
    val exceptionSummary: String? = null,
    val stackFrames: List<StructuredStackFrame> = emptyList(),
    val scopeTagsSnapshot: Map<String, String> = emptyMap(),
    val breadcrumbsSnapshot: List<TelemetryBreadcrumb> = emptyList(),
)

data class PersistedSpoolFlushResult(
    val fatalDelivered: Int = 0,
    val nonFatalDelivered: Int = 0,
) {
    val totalDelivered: Int
        get() = fatalDelivered + nonFatalDelivered
}

interface TelemetryTransport {
    val supportsNativeInprocCrashCapture: Boolean
        get() = false

    fun setNdkScopeTag(key: String, value: String)

    fun addBreadcrumb(breadcrumb: TelemetryBreadcrumb)

    fun sendEvent(envelope: TelemetryEnvelope): Boolean

    fun persistFatalEnvelopeToDisk(envelope: TelemetryEnvelope): Boolean

    fun flushPersistedEnvelopes(shouldContinue: () -> Boolean = { true }): Int = 0

    fun flushPersistedEnvelopesWithBudget(
        maxNonFatalDeliveries: Int,
        shouldContinue: () -> Boolean = { true },
    ): PersistedSpoolFlushResult {
        val budget = maxNonFatalDeliveries.coerceAtLeast(0)
        if (budget == 0) return PersistedSpoolFlushResult()
        val delivered = flushPersistedEnvelopes(shouldContinue).coerceAtLeast(0)
        return PersistedSpoolFlushResult(nonFatalDelivered = minOf(delivered, budget))
    }
}

interface TelemetryBackendPort {
    fun setRiderOptOut(optOut: Boolean)

    fun isRiderOptedOut(): Boolean

    fun setRideActive(active: Boolean)

    fun isRideActive(): Boolean

    fun setScopeTag(key: String, value: String): Boolean

    fun recordBreadcrumb(record: LogRecord): Boolean

    fun captureEvent(record: LogRecord): Boolean

    fun captureUnhandledException(
        throwable: Throwable,
        channel: LogChannel,
        monoNs: Long,
        isFatal: Boolean = true,
    ): Boolean

    fun flushDeferredNonFatals(): Int
}

object NoOpTelemetryBackend : TelemetryBackendPort {
    override fun setRiderOptOut(optOut: Boolean) = Unit

    override fun isRiderOptedOut(): Boolean = true

    override fun setRideActive(active: Boolean) = Unit

    override fun isRideActive(): Boolean = false

    override fun setScopeTag(key: String, value: String): Boolean = false

    override fun recordBreadcrumb(record: LogRecord): Boolean = false

    override fun captureEvent(record: LogRecord): Boolean = false

    override fun captureUnhandledException(
        throwable: Throwable,
        channel: LogChannel,
        monoNs: Long,
        isFatal: Boolean,
    ): Boolean = false

    override fun flushDeferredNonFatals(): Int = 0
}

class SentryEuAllowlistAdapter(
    val options: SentryEuOptions,
    private val firewall: AllowlistPrivacyFirewall,
    private val transport: TelemetryTransport,
    private val maxBreadcrumbs: Int = DEFAULT_MAX_BREADCRUMBS,
) : TelemetryBackendPort {
    private val lock = createPlatformLock()
    private val flushLock = createPlatformLock()
    private var riderOptedOut: Boolean = false
    private var rideActive: Boolean = false
    private var nonFatalSentCount: Int = 0
    private var reservedNonFatalSlots: Int = 0
    private val scopeTags = LinkedHashMap<String, String>()
    private val breadcrumbs = ArrayDeque<TelemetryBreadcrumb>(maxBreadcrumbs)
    private val deferredNonFatals = ArrayDeque<TelemetryEnvelope>()

    init {
        setScopeTag("env", options.environment.buildSuffix)
        setScopeTag("build", options.releaseBuild)
    }

    override fun setRiderOptOut(optOut: Boolean) = lock.withLock {
        riderOptedOut = optOut
        if (optOut) {
            deferredNonFatals.clear()
        }
    }

    override fun isRiderOptedOut(): Boolean = lock.withLock { riderOptedOut }

    // INVARIANT: ADR-006 §4.3 — pure state flip (0 sync network I/O on Ride lifecycle path); consumer flushes asynchronously.
    override fun setRideActive(active: Boolean) = lock.withLock {
        rideActive = active
    }

    override fun isRideActive(): Boolean = lock.withLock { rideActive }

    override fun setScopeTag(key: String, value: String): Boolean = lock.withLock {
        if (riderOptedOut) return@withLock false
        // INVARIANT: ADR-006 §5.1 Echelon 1 — drop forbidden keys/values BEFORE NDK scope mutation.
        val safePair = firewall.sanitizeScopeTag(key, value) ?: return@withLock false
        scopeTags[safePair.first] = safePair.second
        transport.setNdkScopeTag(safePair.first, safePair.second)
        true
    }

    override fun recordBreadcrumb(record: LogRecord): Boolean = lock.withLock {
        if (riderOptedOut) return@withLock false
        val sanitized = firewall.filterForRemote(record) ?: return@withLock false
        val breadcrumb = TelemetryBreadcrumb(
            channel = sanitized.channel.wireName,
            eventName = sanitized.eventName,
            level = sanitized.level,
            monoNs = sanitized.monoNs,
            kv = sanitized.kv,
        )
        if (breadcrumbs.size >= maxBreadcrumbs) {
            breadcrumbs.removeFirst()
        }
        breadcrumbs.addLast(breadcrumb)
        transport.addBreadcrumb(breadcrumb)
        true
    }

    override fun captureEvent(record: LogRecord): Boolean {
        val action = lock.withLock {
            if (riderOptedOut) return false
            val sanitized = firewall.filterForRemote(record) ?: return false
            val isFatal = sanitized.level == LogLevel.FATAL
            if (!isFatal && nonFatalSentCount + reservedNonFatalSlots + deferredNonFatals.size >= options.maxNonFatalPerLaunch) {
                return false
            }
            val envelope = TelemetryEnvelope(
                channel = sanitized.channel.wireName,
                eventName = sanitized.eventName,
                level = sanitized.level,
                isFatal = isFatal,
                releaseBuild = options.releaseBuild,
                environment = options.environment.buildSuffix,
                monoNs = sanitized.monoNs,
                kv = sanitized.kv,
                scopeTagsSnapshot = LinkedHashMap(scopeTags),
                breadcrumbsSnapshot = breadcrumbs.toList(),
            )
            prepareDispatchLocked(envelope)
        }
        return executeDispatchOutsideStateLock(action)
    }

    override fun captureUnhandledException(
        throwable: Throwable,
        channel: LogChannel,
        monoNs: Long,
        isFatal: Boolean,
    ): Boolean {
        val action = lock.withLock {
            if (riderOptedOut) return false
            if (!isFatal && nonFatalSentCount + reservedNonFatalSlots + deferredNonFatals.size >= options.maxNonFatalPerLaunch) {
                return false
            }
            val scrubbedSummary = firewall.sanitizeThrowableSummary(throwable)
            val scrubbedFrames = if (channel.isHealthKit) {
                emptyList()
            } else {
                firewall.sanitizeThrowableStackFrames(throwable)
            }
            val kv = if (channel.isHealthKit) {
                mapOf("status_code" to KvValue.I64(1L))
            } else {
                mapOf("fatal" to KvValue.Bool(isFatal), "status_code" to KvValue.I64(1L))
            }
            val envelope = TelemetryEnvelope(
                channel = channel.wireName,
                eventName = "KMP_UNHANDLED_EXCEPTION",
                level = if (isFatal) LogLevel.FATAL else LogLevel.ERROR,
                isFatal = isFatal,
                releaseBuild = options.releaseBuild,
                environment = options.environment.buildSuffix,
                monoNs = monoNs,
                kv = kv,
                exceptionSummary = if (channel.isHealthKit) null else scrubbedSummary,
                stackFrames = scrubbedFrames,
                scopeTagsSnapshot = LinkedHashMap(scopeTags),
                breadcrumbsSnapshot = breadcrumbs.toList(),
            )
            prepareDispatchLocked(envelope)
        }
        return executeDispatchOutsideStateLock(action)
    }

    // INVARIANT: ADR-006 §4.3 & §7.1 — NEVER hold state `lock` across network I/O; reserve spool & in-flight slots atomically under `lock` so concurrent captureEvent() never breaches <= maxNonFatalPerLaunch (fatals exempt).
    override fun flushDeferredNonFatals(): Int = flushLock.withLock {
        val canUpload = { lock.withLock { !riderOptedOut && !rideActive } }
        if (!canUpload()) return@withLock 0

        val spoolResult = flushSpoolUnderFlushLock(canUpload)
        var sent = spoolResult.totalDelivered
        while (true) {
            val next = lock.withLock {
                if (riderOptedOut || rideActive) return@withLock null
                if (deferredNonFatals.isEmpty() || nonFatalSentCount + reservedNonFatalSlots >= options.maxNonFatalPerLaunch) {
                    return@withLock null
                }
                reservedNonFatalSlots += 1
                deferredNonFatals.removeFirst()
            } ?: break

            var ok = false
            try {
                ok = transport.sendEvent(next)
            } finally {
                lock.withLock {
                    reservedNonFatalSlots = (reservedNonFatalSlots - 1).coerceAtLeast(0)
                    if (ok) {
                        nonFatalSentCount += 1
                    } else if (!riderOptedOut) {
                        deferredNonFatals.addFirst(next)
                    }
                }
            }
            if (ok) {
                sent += 1
            } else {
                break
            }
        }
        sent
    }

    private fun flushSpoolUnderFlushLock(canUpload: () -> Boolean): PersistedSpoolFlushResult {
        val reservedForSpool = lock.withLock {
            val avail = (options.maxNonFatalPerLaunch - nonFatalSentCount - reservedNonFatalSlots).coerceAtLeast(0)
            reservedNonFatalSlots += avail
            avail
        }
        var deliveredNonFatal = 0
        return try {
            val res = transport.flushPersistedEnvelopesWithBudget(
                maxNonFatalDeliveries = reservedForSpool,
                shouldContinue = canUpload,
            )
            deliveredNonFatal = res.nonFatalDelivered
            res
        } finally {
            lock.withLock {
                reservedNonFatalSlots = (reservedNonFatalSlots - reservedForSpool).coerceAtLeast(0)
                nonFatalSentCount += deliveredNonFatal
            }
        }
    }

    private sealed interface DispatchAction {
        data object Deferred : DispatchAction
        data object Rejected : DispatchAction
        data class PersistFatal(val envelope: TelemetryEnvelope) : DispatchAction
        data class SendNonFatal(val envelope: TelemetryEnvelope) : DispatchAction
    }

    private fun prepareDispatchLocked(envelope: TelemetryEnvelope): DispatchAction {
        if (envelope.isFatal) {
            return DispatchAction.PersistFatal(envelope)
        }
        // INVARIANT: ADR-006 §4.3 — zero non-fatal network uploads during active Ride (radio tail-energy budget).
        if (rideActive) {
            deferredNonFatals.addLast(envelope)
            return DispatchAction.Deferred
        }
        if (nonFatalSentCount + reservedNonFatalSlots >= options.maxNonFatalPerLaunch) {
            return DispatchAction.Rejected
        }
        reservedNonFatalSlots += 1
        return DispatchAction.SendNonFatal(envelope)
    }

    private fun executeDispatchOutsideStateLock(action: DispatchAction): Boolean =
        when (action) {
            DispatchAction.Deferred -> true
            DispatchAction.Rejected -> false
            is DispatchAction.PersistFatal -> transport.persistFatalEnvelopeToDisk(action.envelope)
            is DispatchAction.SendNonFatal -> {
                val canUpload = { lock.withLock { !riderOptedOut && !rideActive } }
                var slotReleased = false
                try {
                    flushLock.withLock {
                        if (canUpload()) {
                            flushSpoolUnderFlushLock(canUpload)
                        }
                        // INVARIANT: ADR-006 §4.3 & §7.1 — re-verify opt-out and Ride state after spool flush before sending new envelope.
                        val postFlushDecision = lock.withLock {
                            when {
                                riderOptedOut -> {
                                    reservedNonFatalSlots = (reservedNonFatalSlots - 1).coerceAtLeast(0)
                                    slotReleased = true
                                    0
                                }
                                rideActive -> {
                                    reservedNonFatalSlots = (reservedNonFatalSlots - 1).coerceAtLeast(0)
                                    slotReleased = true
                                    deferredNonFatals.addLast(action.envelope)
                                    1
                                }
                                else -> 2
                            }
                        }
                        if (postFlushDecision == 0) return@withLock false
                        if (postFlushDecision == 1) return@withLock true

                        var ok = false
                        try {
                            ok = transport.sendEvent(action.envelope)
                        } finally {
                            lock.withLock {
                                reservedNonFatalSlots = (reservedNonFatalSlots - 1).coerceAtLeast(0)
                                slotReleased = true
                                if (ok) {
                                    nonFatalSentCount += 1
                                }
                            }
                        }
                        ok
                    }
                } catch (t: Throwable) {
                    if (!slotReleased) {
                        lock.withLock {
                            reservedNonFatalSlots = (reservedNonFatalSlots - 1).coerceAtLeast(0)
                        }
                    }
                    throw t
                }
            }
        }

    companion object {
        const val DEFAULT_MAX_BREADCRUMBS: Int = 50
    }
}
