package com.traverse.domain.navigation

import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoadPreference
import com.traverse.domain.quest.RoutingPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneGuidanceAdapterTest {
    @Test
    fun unknownDeniedAndMismatchedRevisionNeverGuide() = runTest {
        val f = fixture()
        val offer = f.offer()
        for (admission in listOf(
            PhoneRouteAdmission.Unknown,
            PhoneRouteAdmission.Denied,
            PhoneRouteAdmission.Verified(offer.verification().copy(routeRevision = 0)),
            PhoneRouteAdmission.Verified(offer.verification().copy(routeId = route(2).id)),
        )) {
            f.send(PhoneGuidanceInput.Start(f.ride, offer.copy(admission = admission)))
            assertEquals(GuidanceStatus.ROUTE_UNVERIFIED, f.hud.status)
            assertNull(f.hud.route)
            f.send(PhoneGuidanceInput.Stop(f.ride))
        }
        f.graph = null
        f.send(PhoneGuidanceInput.Start(f.ride, offer))
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.hud.status)
        f.close()
    }

    @Test
    fun graphAndFixExpiryClearSafeSummaryAndLateGpsCannotRestoreIt() = runTest {
        val f = fixture()
        f.send(PhoneGuidanceInput.Privacy(true, 1))
        val r1 = f.offer()
        f.send(PhoneGuidanceInput.Start(f.ride, r1))
        val r1Version = f.version()
        f.fix(1_000, 0.001)
        assertTrue(assertNotNull(f.summary).maneuverLabel.orEmpty().contains("Направо"))
        assertTrue("PRIVATE" !in assertNotNull(f.summary).toString())
        f.now = 12_000
        f.send(PhoneGuidanceInput.Refresh)
        f.fix(1_000, 0.0018, now = 12_000)
        assertEquals(GuidanceStatus.STALE_FIX, f.hud.status)
        assertNull(f.summary)
        f.fix(13_000, 0.0018)
        f.send(PhoneGuidanceInput.Privacy(false, 2))
        assertNull(f.summary)
        assertNotNull(f.hud.nextManeuver)
        f.send(PhoneGuidanceInput.Privacy(true, 3))
        assertNotNull(f.summary)
        f.graph = f.graph!!.copy(binding = f.binding.copy(epoch = "epoch-2"))
        f.send(PhoneGuidanceInput.Refresh)
        assertEquals(GuidanceStatus.ROUTE_STALE, f.hud.status)
        f.fix(14_000, 0.001, version = r1Version)
        assertNull(f.summary)
        assertNull(f.hud.route)
        f.close()
    }

    @Test
    fun actorBindingAndPreferenceAreCheckedDuringUseAndAfterReturn() = runTest {
        val f = fixture()
        val admitted = f.offer()
        f.send(PhoneGuidanceInput.Start(f.ride, admitted))
        f.offRoute(1_000)
        assertEquals(1, f.router.calls)
        assertEquals(BikeValhallaProfile.ROAD, f.router.profile)
        assertEquals(RoadPreference.ROADS_FAST, f.router.preferences?.roadPreference)
        val newBinding = f.binding.copy(
            archive = "archive-2",
            epoch = "epoch-2",
            actorGeneration = 2,
            preferences = RoutingPreferences(),
        )
        f.graph = f.graph!!.copy(binding = newBinding)
        f.router.result.complete(route(2))
        runCurrent()
        assertEquals(GuidanceStatus.ROUTE_STALE, f.hud.status)
        assertNull(f.hud.route)
        f.send(PhoneGuidanceInput.Replace(f.ride, f.offer(revision = 2).copy(admission = admitted.admission)))
        assertEquals(GuidanceStatus.ROUTE_UNVERIFIED, f.hud.status)
        f.close()
    }

    @Test
    fun unknownOrWrongActorProofQuarantinesTheObservedGraph() = runTest {
        val f = fixture()
        f.actorUse = PhoneGraphUse.Completed(f.binding.copy(actorGeneration = 0), ComputedRouteCandidates(route(2)))
        f.send(PhoneGuidanceInput.Start(f.ride, f.offer()))
        f.offRoute(1_000)
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.hud.status)
        assertNull(f.hud.route)
        f.send(PhoneGuidanceInput.Refresh)
        f.send(PhoneGuidanceInput.Replace(f.ride, f.offer(revision = 2)))
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.hud.status)
        assertEquals(0, f.router.calls)
        f.send(PhoneGuidanceInput.Stop(f.ride))
        f.graph = f.graph!!.copy(binding = f.binding.copy(actorGeneration = 2))
        f.actorUse = PhoneGraphUse.Unknown
        val route = route(3)
        val admission = PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, 3, f.graph!!.binding))
        f.send(PhoneGuidanceInput.Start(PhoneGuidanceRide(), PhoneGuidanceRoute(route, 3, admission)))
        f.offRoute(4_000)
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.hud.status)
        assertNull(f.hud.route)
        f.close()
    }

    @Test
    fun laterVerificationForTheSameSelectionCanStartGuidance() = runTest {
        val f = fixture()
        val offer = f.offer()
        f.send(PhoneGuidanceInput.Start(f.ride, offer.copy(admission = PhoneRouteAdmission.Unknown)))
        assertNull(f.hud.version)
        f.send(PhoneGuidanceInput.Start(f.ride, offer))
        assertEquals(GuidanceStatus.WAITING_FOR_FIX, f.hud.status)
        f.fix(1_000, 0.001)
        assertEquals(GuidanceStatus.GUIDING, f.hud.status)
        f.close()
    }

    @Test
    fun stoppedRideCannotPublishAResultFromAnOlderRouteOrRestartFromLateGps() = runTest {
        val f = fixture()
        val r1 = f.offer()
        f.send(PhoneGuidanceInput.Start(f.ride, r1))
        val oldVersion = f.version()
        f.offRoute(1_000)
        val r2 = f.offer(revision = 2)
        f.send(PhoneGuidanceInput.Replace(f.ride, r2))
        assertSame(r2.route, f.hud.route)
        assertNotSame(oldVersion, f.version())
        f.send(PhoneGuidanceInput.Stop(f.ride))
        f.fix(4_000, 0.001, version = oldVersion)
        f.router.result.complete(route(3))
        runCurrent()
        assertEquals(GuidanceStatus.STOPPED, f.hud.status)
        assertNull(f.hud.route)
        assertNull(f.summary)
        assertTrue(f.output.visual.isEmpty())
        f.close()
    }

    @Test
    fun singleRerouteDrainsAndCoalescesLatestReplacementDemand() = runTest {
        val f = fixture()
        f.send(PhoneGuidanceInput.Start(f.ride, f.offer()))
        f.offRoute(1_000)
        f.send(PhoneGuidanceInput.Replace(f.ride, f.offer(revision = 2)))
        f.offRoute(4_000)
        f.fix(7_000, 0.0008, longitude = 0.001)
        assertEquals(1, f.router.calls)
        f.router.result.complete(null)
        runCurrent()
        assertEquals(2, f.router.calls)
        assertEquals(GeoCoordinate(0.0008, 0.001), f.router.origin)
        f.close()
    }

    @Test
    fun missingVoiceKeepsVisualAndHapticAndStoppingCancelsActiveDucking() = runTest {
        val f = fixture()
        f.send(PhoneGuidanceInput.Start(f.ride, f.offer()))
        f.fix(1_000, 0.001)
        assertEquals(listOf("ru-RU"), f.speech.calls)
        assertEquals(1, f.output.visual.size)
        assertEquals(f.output.visual, f.output.haptic)
        f.fix(1_000, 0.0018)
        assertEquals(1, f.output.visual.size)
        f.speech.available = true
        f.fix(2_000, 0.0018)
        assertEquals(listOf("ru-RU", "ru-RU", "duck", "speak"), f.speech.calls)
        f.send(PhoneGuidanceInput.Stop(f.ride))
        assertEquals("restore", f.speech.calls.last())
        f.close()
    }

    private fun TestScope.fixture() = Fixture(this)

    private class Fixture(private val scope: TestScope) {
        val router = DeferredRouter()
        val binding = PhoneRoutingBinding(
            archive = "archive-1",
            epoch = "epoch-1",
            actorGeneration = 1,
            profile = BikeValhallaProfile.ROAD,
            preferences = RoutingPreferences(roadPreference = RoadPreference.ROADS_FAST),
        )
        var actorUse: PhoneGraphUse? = null
        var graph: PhoneRoutingGraph? = PhoneRoutingGraph(binding, PhoneGuidanceGraphActor { expected, compute ->
            actorUse ?: PhoneGraphUse.Completed(expected, compute(router))
        })
        val ride = PhoneGuidanceRide()
        var now = 0L
        val output = Output()
        val speech = Speech()
        val inputs = Channel<PhoneGuidanceInput>(Channel.UNLIMITED)
        private val driver = scope.launch {
            PhoneGuidanceAdapter(
                clock = { now }, currentGraph = { graph }, output = output, speech = speech,
            ).run(inputs)
        }

        val hud get() = assertNotNull(output.hud)
        val summary get() = output.summary

        fun version(): GuidanceRouteVersion = assertNotNull(hud.version)

        fun offer(revision: Long = 1): PhoneGuidanceRoute {
            val route = route(revision.toInt())
            return PhoneGuidanceRoute(
                route, revision, PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, revision, binding)),
            )
        }

        fun send(input: PhoneGuidanceInput) {
            assertTrue(inputs.trySend(input).isSuccess)
            scope.runCurrent()
        }

        fun fix(
            elapsedMs: Long,
            latitude: Double,
            longitude: Double = 0.0,
            now: Long = elapsedMs,
            version: GuidanceRouteVersion = version(),
        ) {
            this.now = now
            send(PhoneGuidanceInput.Fix(version, TrackPoint(
                latitude, longitude, timestampMs = 0, horizontalAccuracyMeters = 3.0, speedMps = 3.0,
            ), elapsedMs))
        }

        fun offRoute(beginMs: Long) {
            fix(beginMs, 0.0002, longitude = 0.001)
            fix(beginMs + 1_000, 0.0004, longitude = 0.001)
            fix(beginMs + 2_000, 0.0006, longitude = 0.001)
        }

        fun close() {
            inputs.close()
            scope.runCurrent()
            assertTrue(driver.isCompleted)
        }
    }

    private class Output : PhoneGuidanceOutput {
        var hud: PhoneGuidanceHud? = null
        var summary: GuidanceSummary? = null
        val visual = mutableListOf<GuidanceCueId>()
        val haptic = mutableListOf<GuidanceCueId>()

        override fun updateHud(state: PhoneGuidanceHud) { hud = state }
        override fun updateSystemSummary(state: GuidanceSummary?) { summary = state }
        override fun showCue(id: GuidanceCueId, text: String) { visual.add(id) }
        override fun pulse(id: GuidanceCueId) { haptic.add(id) }
    }

    private class Speech : GuidanceOfflineSpeech {
        var available = false
        val calls = mutableListOf<String>()

        override fun hasInstalledVoice(localeTag: String): Boolean {
            calls.add(localeTag)
            return available
        }

        override fun duck(id: GuidanceCueId): () -> Unit {
            calls.add("duck")
            return { calls.add("restore") }
        }

        override suspend fun speakWithInstalledVoice(id: GuidanceCueId, localeTag: String, utterance: RideVoiceUtterance): Boolean {
            calls.add("speak")
            awaitCancellation()
        }
    }

    private class DeferredRouter : RoutingEnginePort {
        var calls = 0
        var profile: BikeValhallaProfile? = null
        var preferences: RoutingPreferences? = null
        var origin: GeoCoordinate? = null
        val result = CompletableDeferred<Route?>()

        override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = error("Expected explicit profile")

        override suspend fun computeRouteWithPreferences(
            waypoints: List<GeoCoordinate>,
            profile: BikeValhallaProfile,
            preferences: RoutingPreferences,
            maxAlternates: Int,
        ): ComputedRouteCandidates? {
            calls++
            this.profile = profile
            this.preferences = preferences
            origin = waypoints.first()
            return withContext(NonCancellable) { result.await()?.let { ComputedRouteCandidates(it) } }
        }
    }

    private companion object {
        fun PhoneGuidanceRoute.verification(): PhoneRouteLink =
            (admission as PhoneRouteAdmission.Verified).link

        fun route(seed: Int): Route {
            val points = listOf(GeoCoordinate(0.0, 0.0), GeoCoordinate(0.002, 0.0), GeoCoordinate(0.002, 0.003))
            return Route(
                UuidV7.generate(1_765_000_000_000L, Random(seed)),
                "Synthetic PRIVATE",
                QuestRouteMetricsCalculator.encodePolyline(points),
                distanceMeters = 556.0,
                createdAtMs = 0,
            )
        }
    }
}
