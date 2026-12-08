package com.traverse.app.di

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class ForegroundRoutingSession(
    private val open: suspend () -> Boolean,
    private val close: suspend () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private var users = 0

    suspend fun whileInUse(block: suspend () -> Unit) {
        var acquired = false
        try {
            withContext(io) {
                mutex.withLock {
                    if (users > 0 || open()) {
                        users++
                        acquired = true
                    }
                }
            }
            if (acquired) block()
        } finally {
            if (acquired) withContext(NonCancellable + io) {
                mutex.withLock {
                    users--
                    if (users == 0) close()
                }
            }
        }
    }
}
