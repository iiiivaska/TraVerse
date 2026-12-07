package com.traverse.adapters.observability

interface PlatformLock {
    fun lock()

    fun unlock()
}

fun interface DrainDispatcher {
    fun dispatch(task: () -> Unit)
}

data class RawStackFrame(
    val module: String,
    val function: String,
    val fileName: String? = null,
    val lineNumber: Int? = null,
)

expect fun createPlatformLock(): PlatformLock

expect fun createDefaultDrainDispatcher(): DrainDispatcher

expect fun extractRawStackFrames(throwable: Throwable, maxFrames: Int = 64): List<RawStackFrame>

inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
