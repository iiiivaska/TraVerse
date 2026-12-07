package com.traverse.adapters.observability

import platform.Foundation.NSRecursiveLock
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np
import kotlin.experimental.ExperimentalNativeApi

actual fun createPlatformLock(): PlatformLock = object : PlatformLock {
    private val delegate = NSRecursiveLock()

    override fun lock() {
        delegate.lock()
    }

    override fun unlock() {
        delegate.unlock()
    }
}

object IosMonotonicClock : MonotonicClock {
    // INVARIANT: ADR-006 §4.2 — Darwin CLOCK_MONOTONIC_RAW is mach_continuous_time() in nanoseconds (advances during sleep).
    override fun nowNanos(): Long =
        clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()).toLong().coerceAtLeast(0L)
}

object IosKmpUnhandledExceptionBridge {
    @OptIn(ExperimentalNativeApi::class)
    fun install(hub: ObservabilityHub) {
        // INVARIANT: ADR-006 §6.4 — scrub uncaught KMP exceptions via AllowlistPrivacyFirewall before OS termination.
        kotlin.native.setUnhandledExceptionHook { throwable ->
            hub.captureUnhandledException(
                throwable = throwable,
                channel = LogChannel.APP_IOS_LIFECYCLE,
                isFatal = true,
            )
            hub.drainNow()
        }
    }
}
