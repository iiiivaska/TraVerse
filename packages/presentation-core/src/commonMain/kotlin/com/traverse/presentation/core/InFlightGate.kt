package com.traverse.presentation.core

import kotlinx.coroutines.flow.MutableStateFlow

internal class InFlightGate {
    private val active = MutableStateFlow(false)

    // INVARIANT: CAS acquisition happens synchronously before launch to reject rapid double-taps.
    fun tryAcquire(): Boolean = active.compareAndSet(expect = false, update = true)

    fun release() {
        active.value = false
    }
}
