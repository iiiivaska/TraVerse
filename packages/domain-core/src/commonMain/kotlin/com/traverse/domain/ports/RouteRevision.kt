package com.traverse.domain.ports

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The owner orders local generation changes with delivery, never the work invalidating a generation. */
class RouteRevision {
    private val revision = MutableStateFlow(0L)
    private val writers = MutableStateFlow(0)
    private val boundary = MutableStateFlow<((() -> Unit) -> Unit)?>(null)
    val changes = revision.asStateFlow()
    val value get() = revision.value

    fun bind(serialize: (() -> Unit) -> Unit) {
        check(boundary.compareAndSet(null, serialize))
    }

    val stableValue: Long?
        get() {
            val before = value
            return before.takeIf { writers.value == 0 && value == before }
        }

    fun advance() = transition(::increment)

    // Overlapping and nested writes must all finish before a new snapshot can be trusted.
    fun <T> duringWrite(write: () -> T): T {
        transition {
            writers.update { it + 1 }
            increment()
        }
        try {
            return write()
        } finally {
            transition {
                increment()
                writers.update { it - 1 }
            }
        }
    }

    private fun transition(change: () -> Unit) {
        val serialize = boundary.value
        if (serialize == null) change() else serialize(change)
    }

    private fun increment() = revision.update { it + 1 }
}
