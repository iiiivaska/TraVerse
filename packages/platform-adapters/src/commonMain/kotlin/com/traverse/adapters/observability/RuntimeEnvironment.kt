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

class DiagnosticModeController(
    private val clock: Clock,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val onExpired: (() -> Unit)? = null,
) {
    init {
        require(ttlMs > 0L) { "Diagnostic mode TTL must be positive" }
    }

    private val lock = createPlatformLock()
    private var expiresAtEpochMs: Long? = null

    fun enable() = lock.withLock {
        expiresAtEpochMs = clock.nowEpochMs() + ttlMs
    }

    fun disable() {
        val wasActive = lock.withLock {
            val active = expiresAtEpochMs != null
            expiresAtEpochMs = null
            active
        }
        if (wasActive) {
            onExpired?.invoke()
        }
    }

    fun isActive(): Boolean {
        val expiredNow = lock.withLock {
            val expiry = expiresAtEpochMs ?: return false
            if (clock.nowEpochMs() >= expiry) {
                expiresAtEpochMs = null
                true
            } else {
                false
            }
        }
        if (expiredNow) {
            onExpired?.invoke()
            return false
        }
        return true
    }

    fun remainingMs(): Long {
        var expiredNow = false
        val remaining = lock.withLock {
            val expiry = expiresAtEpochMs ?: return 0L
            val diff = expiry - clock.nowEpochMs()
            if (diff <= 0L) {
                expiresAtEpochMs = null
                expiredNow = true
                0L
            } else {
                diff
            }
        }
        if (expiredNow) {
            onExpired?.invoke()
        }
        return remaining
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 24L * 60L * 60L * 1000L
    }
}
