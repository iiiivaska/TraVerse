package com.traverse.app.di

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundRoutingSessionTest {
    @Test
    fun leavingDuringNativeOpenStillClosesTheNewHandle() = runTest {
        val events = mutableListOf<String>()
        lateinit var visible: Job
        val session = ForegroundRoutingSession(
            open = {
                events += "open"
                visible.cancel()
                true
            },
            close = { events += "close" },
            io = StandardTestDispatcher(testScheduler),
        )
        visible = launch { session.whileInUse { events += "ready" } }
        visible.join()
        assertEquals(listOf("open", "close"), events)
    }

    @Test
    fun lastVisibleMapReleasesActorAndReturningMapReopensIt() = runTest {
        val events = mutableListOf<String>()
        val session = ForegroundRoutingSession(
            open = { events += "open"; true },
            close = { events += "close" },
            io = StandardTestDispatcher(testScheduler),
        )
        fun visibleMap() = launch {
            session.whileInUse { events += "ready"; awaitCancellation() }
        }
        val first = visibleMap()
        val second = visibleMap()
        runCurrent()
        assertEquals(listOf("open", "ready", "ready"), events)
        first.cancelAndJoin()
        assertEquals("ready", events.last())
        second.cancelAndJoin()
        assertEquals("close", events.last())
        val returning = visibleMap()
        runCurrent()
        returning.cancelAndJoin()
        assertEquals(listOf("open", "ready", "ready", "close", "open", "ready", "close"), events)
    }
}
