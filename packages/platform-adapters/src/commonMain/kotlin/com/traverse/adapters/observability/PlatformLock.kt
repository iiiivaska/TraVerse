package com.traverse.adapters.observability

interface PlatformLock {
    fun lock()

    fun unlock()
}

expect fun createPlatformLock(): PlatformLock

inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
