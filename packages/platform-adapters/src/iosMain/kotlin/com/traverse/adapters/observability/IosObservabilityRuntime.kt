package com.traverse.adapters.observability

import platform.Foundation.NSRecursiveLock
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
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

// INVARIANT: ADR-006 §4.1–§4.3 — single serial background consumer queue (attr=null == DISPATCH_QUEUE_SERIAL); producer threads never block on disk/network I/O.
actual fun createDefaultDrainDispatcher(): DrainDispatcher {
    val queue = dispatch_queue_create("com.traverse.observability.drainer", null)
    return DrainDispatcher { task ->
        dispatch_async(queue) {
            task()
        }
    }
}

@OptIn(ExperimentalNativeApi::class)
actual fun extractRawStackFrames(throwable: Throwable, maxFrames: Int): List<RawStackFrame> {
    if (maxFrames <= 0) return emptyList()
    @Suppress("DEPRECATION")
    val lines = throwable.getStackTrace()
    val count = minOf(lines.size, maxFrames)
    val out = ArrayList<RawStackFrame>(count)
    for (i in 0 until count) {
        parseNativeStackLine(lines[i])?.let(out::add)
    }
    return out
}

private fun parseNativeStackLine(line: String): RawStackFrame? {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return null
    val kfunIdx = trimmed.indexOf("kfun:")
    if (kfunIdx >= 0) {
        val after = trimmed.substring(kfunIdx + 5)
        val sigEnd = after.indexOfFirst { it == '(' || it == ' ' || it == '{' }
        val symbol = if (sigEnd >= 0) after.substring(0, sigEnd) else after
        val hashIdx = symbol.indexOf('#')
        return if (hashIdx > 0 && hashIdx + 1 < symbol.length) {
            RawStackFrame(
                module = symbol.substring(0, hashIdx),
                function = symbol.substring(hashIdx + 1),
            )
        } else if (symbol.isNotEmpty()) {
            RawStackFrame(module = "kotlin.native", function = symbol)
        } else {
            null
        }
    }
    val tokens = trimmed.split(Regex("\\s+")).let { parts ->
        if (parts.firstOrNull() == "at") parts.drop(1) else parts
    }
    if (tokens.size < 4) return null
    return RawStackFrame(module = tokens[1], function = tokens[3])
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

    @OptIn(ExperimentalNativeApi::class)
    fun installWithSummaryCallback(onScrubbedSummary: (String) -> Unit) {
        val firewall = AllowlistPrivacyFirewall()
        kotlin.native.setUnhandledExceptionHook { throwable ->
            onScrubbedSummary(firewall.sanitizeThrowableSummary(throwable))
        }
    }

    // INVARIANT: ADR-006 §6.4 — forward both scrubbed exception type chain and allowlisted symbolic Kotlin/Native frames to iOS fatal sink.
    @OptIn(ExperimentalNativeApi::class)
    fun installWithStructuredCrashCallback(onScrubbedCrash: (String, List<String>) -> Unit) {
        val firewall = AllowlistPrivacyFirewall()
        kotlin.native.setUnhandledExceptionHook { throwable ->
            val summary = firewall.sanitizeThrowableSummary(throwable)
            val encodedFrames = encodeStructuredFramesForSwift(firewall.sanitizeThrowableStackFrames(throwable))
            onScrubbedCrash(summary, encodedFrames)
        }
    }

    internal fun encodeStructuredFramesForSwift(frames: List<StructuredStackFrame>): List<String> =
        frames.map { frame ->
            buildString(128) {
                append(frame.module).append('|')
                append(frame.function).append('|')
                append(frame.fileName.orEmpty()).append('|')
                append(frame.lineNumber?.toString().orEmpty()).append('|')
                append(if (frame.inApp) "1" else "0")
            }
        }
}
