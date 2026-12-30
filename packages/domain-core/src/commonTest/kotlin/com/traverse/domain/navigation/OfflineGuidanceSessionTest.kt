package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.OdinManeuverType
import com.traverse.domain.model.Route
import com.traverse.domain.model.RouteManeuver
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineGuidanceSessionTest {
    @Test
    fun orderedAccurateFixesAdvanceManeuversAndEmitDistinctOneShotCues() {
        val session = startedSession()
        val advance = assertNotNull(session.fix(0.001, 1_000))
        assertEquals(RouteManeuverType.TURN_RIGHT, session.nextManeuver?.type)
        assertTrue(assertNotNull(session.nextManeuver).distanceMeters in 110.0..112.0)
        assertNull(session.fix(0.0018, 1_000))
        assertNull(session.fix(0.0018, 900))
        assertNull(session.fix(0.001, 2_000))
        val turn = assertNotNull(session.fix(0.0018, 3_000))
        assertNotEquals(advance.id, turn.id)
        assertNull(session.fix(0.0018, 4_000))
        assertTrue(assertNotNull(session.summary(privacyReady = true)).maneuverLabel.orEmpty().contains("Направо"))
        assertFalse(assertNotNull(session.summary(privacyReady = true)).maneuverLabel.orEmpty().contains("PRIVATE"))
        assertNull(session.summary(privacyReady = false))
        session.expireFix(15_000)
        assertEquals(GuidanceStatus.STALE_FIX, session.status)
        assertNull(session.nextManeuver)
        assertFalse(session.isCurrent(turn))
    }

    @Test
    fun inaccurateFixesDoNotStartALocalReroute() = runTest {
        val port = DeferredRouting()
        val session = startedSession(port)
        for (index in 1..5) {
            assertNull(session.fix(index * 0.0002, index * 1_000L, longitude = 0.01, accuracy = 75.0))
        }
        assertEquals(GuidanceStatus.STALE_FIX, session.status)
        assertNull(session.fix(0.0018, 5_000))
        assertNull(session.fix(0.0018, 6_000, now = 17_000))
        assertNull(session.rerouteIfNeeded { 17_000 })
        assertEquals(0, port.calls.size)
    }

    @Test
    fun rerouteUsesSingleLocalCallAndLatestFixForNewRoute() = runTest {
        val port = DeferredRouting()
        val session = startedSession(port)
        session.leaveRoute()
        var now = 3_000L
        val reroute = async { session.rerouteIfNeeded { now } }
        runCurrent()
        assertEquals(GuidanceStatus.REROUTING, session.status)
        session.fix(0.0014, 4_000, longitude = 0.001)
        session.fix(0.0018, 5_000, longitude = 0.001)
        assertNull(session.rerouteIfNeeded { 5_000 })
        assertEquals(1, port.calls.size)
        assertEquals(GeoCoordinate(0.0006, 0.001), port.calls.single().first())
        val replacement = route(longitude = 0.001)
        now = 5_000
        port.result.complete(replacement)
        assertNotNull(reroute.await())
        assertSame(replacement, session.activeRoute)
        assertTrue(assertNotNull(session.nextManeuver).distanceMeters in 21.0..23.0)
        assertNull(session.rerouteIfNeeded { 5_000 })
        assertEquals(1, port.calls.size)
    }

    @Test
    fun completionFromR1CannotChangeR2OrReviveStoppedSession() = runTest {
        val port = DeferredRouting()
        val session = startedSession(port)
        val r1Version = assertNotNull(session.version)
        session.leaveRoute()
        val reroute = async { session.rerouteIfNeeded { 3_000 } }
        runCurrent()
        val r2 = route(longitude = 0.001)
        session.replaceRoute(offer(r2, revision = 2))
        assertSame(r2, session.activeRoute)
        assertNull(session.onFix(r1Version, GuidanceFix(GeoCoordinate(0.001, 0.0), 4_000, 4.0, 3.0), 4_000))
        session.stop()
        port.result.complete(route())
        assertNull(reroute.await())
        assertEquals(GuidanceStatus.STOPPED, session.status)
        assertNull(session.activeRoute)
        assertNull(session.summary(privacyReady = true))
    }

    @Test
    fun replacementRouteCoalescesDemandWhileOldGraphCallDrains() = runTest {
        val port = DeferredRouting()
        val session = startedSession(port)
        session.leaveRoute()
        val old = async { session.rerouteIfNeeded { 3_000 } }
        runCurrent()
        val r2 = route(longitude = 0.002)
        session.replaceRoute(offer(r2, revision = 2))
        session.fix(0.0002, 4_000, longitude = 0.003)
        session.fix(0.0004, 5_000, longitude = 0.003)
        session.fix(0.0006, 6_000, longitude = 0.003)
        session.fix(0.0008, 7_000, longitude = 0.003)
        assertNull(session.rerouteIfNeeded { 7_000 })
        assertEquals(1, port.calls.size)
        port.result.complete(null)
        assertNull(old.await())
        assertSame(r2, session.activeRoute)
        assertNull(session.rerouteIfNeeded { 7_000 })
        assertEquals(2, port.calls.size)
        assertEquals(GeoCoordinate(0.0008, 0.003), port.calls.last().first())
    }

    @Test
    fun verifiesRouteAndGraphBeforeGuidanceAndRechecksGraphAfterRouting() = runTest {
        val port = DeferredRouting()
        val session = OfflineGuidanceSession(port)
        session.updateGraph(1, available = true)
        session.start(offer().copy(verified = false))
        assertEquals(GuidanceStatus.ROUTE_UNVERIFIED, session.status)
        assertNull(session.fix(0.001, 1_000))
        session.replaceRoute(offer(revision = 2))
        session.leaveRoute()
        val reroute = async { session.rerouteIfNeeded { 3_000 } }
        runCurrent()
        session.updateGraph(2, available = false)
        port.result.complete(route())
        assertNull(reroute.await())
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, session.status)
        assertNull(session.activeRoute)
        session.updateGraph(3, available = true)
        session.replaceRoute(offer(revision = 3))
        assertEquals(GuidanceStatus.ROUTE_STALE, session.status)
        assertNull(session.activeRoute)
    }

    @Test
    fun routeFailureAndMissingCapabilityAreExplicit() = runTest {
        val missing = startedSession(port = null)
        missing.leaveRoute()
        assertEquals(GuidanceStatus.ROUTING_UNAVAILABLE, missing.status)
        assertNull(missing.rerouteIfNeeded { 3_000 })
        val port = DeferredRouting()
        val session = startedSession(port)
        session.leaveRoute()
        val reroute = async { session.rerouteIfNeeded { 3_000 } }
        runCurrent()
        port.result.complete(null)
        assertNull(reroute.await())
        assertEquals(GuidanceStatus.REROUTE_FAILED, session.status)
        assertNull(session.nextManeuver)
        assertNull(assertNotNull(session.summary(privacyReady = true)).maneuverLabel)
    }

    @Test
    fun unavailableOfflineVoiceKeepsVisualAndHapticCuesWithoutDucking() = runTest {
        val session = startedSession()
        val cue = assertNotNull(session.fix(0.001, 1_000))
        val playback = VoicePlayback(available = false)
        assertFalse(cue.playOffline(playback))
        assertTrue(cue.visualText.contains("направо"))
        assertTrue(cue.haptic)
        assertEquals(listOf("ru-RU"), playback.calls)
    }

    @Test
    fun interruptedOfflineSpeechRestoresDucking() = runTest {
        val cue = assertNotNull(startedSession().fix(0.0018, 1_000))
        val playback = VoicePlayback(available = true)
        val audio = async { cue.playOffline(playback) }
        runCurrent()
        assertTrue(assertNotNull(playback.utterance).interruptCurrent)
        assertEquals(listOf("ru-RU", "duck", "speak"), playback.calls)
        audio.cancelAndJoin()
        assertEquals(listOf("ru-RU", "duck", "speak", "restore"), playback.calls)
    }

    private class VoicePlayback(private val available: Boolean) : GuidanceOfflineSpeech {
        val calls = mutableListOf<String>()
        var utterance: RideVoiceUtterance? = null

        override fun hasInstalledVoice(localeTag: String): Boolean {
            calls.add(localeTag)
            return available
        }

        override fun duck(id: GuidanceCueId): () -> Unit {
            calls.add("duck")
            return { calls.add("restore") }
        }

        override suspend fun speakWithInstalledVoice(id: GuidanceCueId, localeTag: String, utterance: RideVoiceUtterance): Boolean {
            assertEquals("ru-RU", localeTag)
            this.utterance = utterance
            calls.add("speak")
            awaitCancellation()
        }
    }

    private fun startedSession(port: RoutingEnginePort? = null) =
        OfflineGuidanceSession(port).apply {
            updateGraph(1, available = true)
            start(offer())
        }

    private fun OfflineGuidanceSession.leaveRoute() {
        fix(0.0002, 1_000, longitude = 0.001)
        fix(0.0004, 2_000, longitude = 0.001)
        fix(0.0006, 3_000, longitude = 0.001)
    }

    private fun OfflineGuidanceSession.fix(
        latitude: Double,
        time: Long,
        longitude: Double = 0.0,
        accuracy: Double = 4.0,
        now: Long = time,
    ): GuidanceCue? = version?.let {
        onFix(it, GuidanceFix(GeoCoordinate(latitude, longitude), time, accuracy, 3.0), now)
    }

    private fun offer(route: Route = route(), revision: Long = 1) = GuidanceRouteOffer(
        route = route,
        revision = revision,
        graphRevision = 1,
        verified = true,
    )

    private fun route(longitude: Double = 0.0): Route {
        val points = listOf(
            GeoCoordinate(0.0, longitude),
            GeoCoordinate(0.002, longitude),
            GeoCoordinate(0.002, longitude + 0.003),
        )
        return Route(
            id = UuidV7.generate(1_765_000_000_000L, Random(42)),
            name = "Synthetic turn",
            encodedPolyline = QuestRouteMetricsCalculator.encodePolyline(points),
            distanceMeters = 556.0,
            createdAtMs = 0,
            maneuvers = listOf(RouteManeuver(OdinManeuverType.RIGHT, 1, 2, streetName = "PRIVATE")),
        )
    }

    private class DeferredRouting : RoutingEnginePort {
        val calls = mutableListOf<List<GeoCoordinate>>()
        val result = CompletableDeferred<Route?>()

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? {
            calls.add(waypoints)
            return result.await()
        }
    }
}
