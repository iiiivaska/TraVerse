package com.traverse.adapters.observability

interface PlatformLock {
    fun lock()

    fun unlock()
}

fun interface DrainDispatcher {
    fun dispatch(task: () -> Unit)
}

expect fun createPlatformLock(): PlatformLock

expect fun createDefaultDrainDispatcher(): DrainDispatcher

inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
