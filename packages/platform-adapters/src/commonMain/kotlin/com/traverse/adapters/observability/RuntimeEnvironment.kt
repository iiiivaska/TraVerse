package com.traverse.adapters.observability

import com.traverse.domain.ports.Clock

enum class RuntimeEnvironment(val buildSuffix: String) {
    DEBUG("debug"),
    TESTFLIGHT_BETA("testflight"),
    PRODUCTION("release"),
}

fun interface InstallEnvironmentDetector {
    fun detect(): RuntimeEnvironment?
}

data class ObservabilityProfile(
    val environment: RuntimeEnvironment,
    val defaultLocalLevel: LogLevel,
    val ramRingCapacityRecords: Int,
    val lazyRamRing: Boolean,
    val localDiskJsonlEnabled: Boolean,
    val localDiskMaxBytes: Long,
    val thirdPartyNativeClamp: LogLevel,
    val remoteSentryEnabled: Boolean,
    val diagnosticModeActive: Boolean,
)

class RuntimeEnvironmentResolver(
    private val isDebugBuild: Boolean,
    private val detector: InstallEnvironmentDetector = InstallEnvironmentDetector { RuntimeEnvironment.PRODUCTION },
) {
    fun resolve(): RuntimeEnvironment {
        if (isDebugBuild) return RuntimeEnvironment.DEBUG
        // INVARIANT: ADR-006 §6.3 — single-binary release/TestFlight detection fails safely to PRODUCTION.
        val detected = try {
            detector.detect()
        } catch (_: Throwable) {
            null
        }
        return when (detected) {
            RuntimeEnvironment.TESTFLIGHT_BETA -> RuntimeEnvironment.TESTFLIGHT_BETA
            RuntimeEnvironment.PRODUCTION,
            RuntimeEnvironment.DEBUG,
            null,
            -> RuntimeEnvironment.PRODUCTION
        }
    }

    fun resolveProfile(diagnosticModeActive: Boolean): ObservabilityProfile {
        val env = resolve()
        return when (env) {
            RuntimeEnvironment.DEBUG -> ObservabilityProfile(
                environment = env,
                defaultLocalLevel = LogLevel.DEBUG,
                ramRingCapacityRecords = 65_536,
                lazyRamRing = false,
                localDiskJsonlEnabled = true,
                localDiskMaxBytes = DiagnosticStorageGuard.MAX_DIAGNOSTIC_DISK_BYTES,
                thirdPartyNativeClamp = LogLevel.DEBUG,
                remoteSentryEnabled = false,
                diagnosticModeActive = diagnosticModeActive,
            )

            RuntimeEnvironment.TESTFLIGHT_BETA -> ObservabilityProfile(
                environment = env,
                defaultLocalLevel = if (diagnosticModeActive) LogLevel.DEBUG else LogLevel.INFO,
                ramRingCapacityRecords = if (diagnosticModeActive) 21_845 else 16_384,
                lazyRamRing = true,
                localDiskJsonlEnabled = diagnosticModeActive,
                localDiskMaxBytes = if (diagnosticModeActive) DIAGNOSTIC_MODE_DISK_BYTES else 0L,
                thirdPartyNativeClamp = LogLevel.WARN,
                remoteSentryEnabled = true,
                diagnosticModeActive = diagnosticModeActive,
            )

            RuntimeEnvironment.PRODUCTION -> ObservabilityProfile(
                environment = env,
                defaultLocalLevel = if (diagnosticModeActive) LogLevel.DEBUG else LogLevel.WARN,
                ramRingCapacityRecords = if (diagnosticModeActive) 21_845 else 16_384,
                lazyRamRing = true,
                localDiskJsonlEnabled = diagnosticModeActive,
                localDiskMaxBytes = if (diagnosticModeActive) DIAGNOSTIC_MODE_DISK_BYTES else 0L,
                thirdPartyNativeClamp = if (diagnosticModeActive) LogLevel.WARN else LogLevel.ERROR,
                remoteSentryEnabled = true,
                diagnosticModeActive = diagnosticModeActive,
            )
        }
    }

    companion object {
        const val DIAGNOSTIC_MODE_DISK_BYTES: Long = 10L * 1024L * 1024L
    }
}

interface DiagnosticModeDeadlineStore {
    fun readDeadlineEpochMs(): Long?

    fun writeDeadlineEpochMs(expiresAtEpochMs: Long)

    fun clearDeadline()
}

class StorageBackedDiagnosticModeDeadlineStore(
    private val storageGuard: DiagnosticStorageGuard,
) : DiagnosticModeDeadlineStore {
    override fun readDeadlineEpochMs(): Long? {
        val raw = storageGuard.readFile(DiagnosticStorageGuard.DIAGNOSTIC_DEADLINE_META_FILE) ?: return null
        return raw.decodeToString().trim().toLongOrNull()
    }

    override fun writeDeadlineEpochMs(expiresAtEpochMs: Long) {
        storageGuard.writeMetadata(
            DiagnosticStorageGuard.DIAGNOSTIC_DEADLINE_META_FILE,
            expiresAtEpochMs.toString().encodeToByteArray(),
        )
    }

    override fun clearDeadline() {
        storageGuard.deleteFile(DiagnosticStorageGuard.DIAGNOSTIC_DEADLINE_META_FILE)
    }
}

class DiagnosticModeController(
    private val clock: Clock,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val deadlineStore: DiagnosticModeDeadlineStore? = null,
    private val onExpired: (() -> Unit)? = null,
) {
    init {
        require(ttlMs > 0L) { "Diagnostic mode TTL must be positive" }
    }

    private val lock = createPlatformLock()
    private val cleanupLock = createPlatformLock()
    // INVARIANT: ADR-006 §6.3 — persist 24h Diagnostic Mode deadline across restarts so expired temp JSONL is purged.
    private var expiresAtEpochMs: Long? = deadlineStore?.readDeadlineEpochMs()
    private var purgePending: Boolean = false
    private var modeGeneration: Long = 0L

    fun currentGeneration(): Long = lock.withLock { modeGeneration }

    fun <T> withCleanupLock(block: () -> T): T = cleanupLock.withLock(block)

    // INVARIANT: ADR-006 §6.3 — serialize enable/disable/cleanup on cleanupLock (lock order: cleanupLock -> lock) so background expiration purge can never erase a concurrent re-enable.
    fun enable() = cleanupLock.withLock {
        val deadline = clock.nowEpochMs() + ttlMs
        lock.withLock {
            expiresAtEpochMs = deadline
            purgePending = false
            modeGeneration += 1L
        }
        deadlineStore?.writeDeadlineEpochMs(deadline)
    }

    fun disable() = cleanupLock.withLock {
        val hadActive = lock.withLock {
            val active = expiresAtEpochMs != null
            expiresAtEpochMs = null
            purgePending = false
            modeGeneration += 1L
            active
        }
        val hadPersisted = deadlineStore?.readDeadlineEpochMs() != null
        deadlineStore?.clearDeadline()
        if (hadActive || hadPersisted) {
            onExpired?.invoke()
        }
    }

    // INVARIANT: ADR-006 §4.1–§4.3 — pure state check (0 disk I/O) safe for producer threads; consumer performs actual purge.
    fun checkActiveStateOnly(): Boolean = lock.withLock {
        val expiry = expiresAtEpochMs ?: return@withLock false
        if (clock.nowEpochMs() >= expiry) {
            expiresAtEpochMs = null
            purgePending = true
            modeGeneration += 1L
            false
        } else {
            true
        }
    }

    fun isPurgePending(): Boolean = lock.withLock { purgePending }

    fun flushPendingExpirationCleanup(): Boolean = cleanupLock.withLock {
        val shouldClean = lock.withLock {
            val expiry = expiresAtEpochMs
            if (expiry != null && clock.nowEpochMs() >= expiry) {
                expiresAtEpochMs = null
                purgePending = true
                modeGeneration += 1L
            }
            val pending = purgePending
            purgePending = false
            pending
        }
        if (shouldClean) {
            deadlineStore?.clearDeadline()
            onExpired?.invoke()
        }
        shouldClean
    }

    fun isActive(): Boolean {
        val active = checkActiveStateOnly()
        if (!active) {
            flushPendingExpirationCleanup()
        }
        return active
    }

    fun remainingMs(): Long {
        var expiredNow = false
        val remaining = lock.withLock {
            val expiry = expiresAtEpochMs ?: return 0L
            val diff = expiry - clock.nowEpochMs()
            if (diff <= 0L) {
                expiresAtEpochMs = null
                purgePending = true
                modeGeneration += 1L
                expiredNow = true
                0L
            } else {
                diff
            }
        }
        if (expiredNow) {
            flushPendingExpirationCleanup()
        }
        return remaining
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 24L * 60L * 60L * 1000L
    }
}
