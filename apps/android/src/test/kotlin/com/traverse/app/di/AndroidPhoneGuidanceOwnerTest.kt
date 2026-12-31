package com.traverse.app.di

import com.traverse.adapters.nativebridge.BicycleArchive
import com.traverse.adapters.nativebridge.CheckedRouteResponse
import com.traverse.adapters.nativebridge.IndexedGraphState
import com.traverse.adapters.nativebridge.NativeLoaderConfig
import com.traverse.adapters.nativebridge.NativeRouteOptionsV3
import com.traverse.adapters.nativebridge.NativeRouteResponse
import com.traverse.adapters.nativebridge.NativeRoutingAdapter
import com.traverse.adapters.nativebridge.NativeRoutingBridge
import com.traverse.adapters.nativebridge.TvRouteStatus
import com.traverse.adapters.nativebridge.indexedGraphState
import com.traverse.adapters.redactor.TraVerseRedactor
import com.traverse.app.ui.io.RideVoiceAnnouncing
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.navigation.GuidanceCueId
import com.traverse.domain.navigation.GuidanceStatus
import com.traverse.domain.navigation.GuidanceSummary
import com.traverse.domain.navigation.PhoneGraphUse
import com.traverse.domain.navigation.PhoneGuidanceHud
import com.traverse.domain.navigation.PhoneGuidanceOutput
import com.traverse.domain.navigation.PhoneGuidanceRoute
import com.traverse.domain.navigation.PhoneRouteAdmission
import com.traverse.domain.navigation.PhoneRouteLink
import com.traverse.domain.navigation.PhoneRoutingBinding
import com.traverse.domain.navigation.PhoneRoutingGraph
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.ports.Clock
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
import com.traverse.domain.quest.BicycleEvidence
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.domain.quest.QuestRouteMetricsCalculator
import com.traverse.domain.quest.RoutingPreferences
import com.traverse.presentation.privacy.PrivacyZoneUiState
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidPhoneGuidanceOwnerTest {
    @Test
    fun freeRideAndDeniedOrStaleSelectionsKeepTheExistingOwner() = runTest {
        val f = Fixture(this)
        f.rides.value = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, activeRideId = rideId)
        runCurrent()
        assertNull(f.owner.hud.value)
        assertFalse(f.voice.phoneOwnsVoice)

        var recordingCalls = 0
        val proof = f.proof()
        for (admission in listOf(PhoneRouteAdmission.Unknown, PhoneRouteAdmission.Denied)) {
            assertFalse(f.owner.startVerified(AndroidVerifiedGuidanceRoute(
                proof.selection.copy(admission = admission), proof.graph, proof.state, proof.awaitCurrent,
            )) { recordingCalls++; true })
        }
        f.graphCurrent = false
        assertFalse(f.owner.startVerified(proof) { recordingCalls++; true })
        assertEquals(0, recordingCalls)
        assertFalse(f.voice.phoneOwnsVoice)
        f.close()
    }

    @Test
    fun confirmedRideConsumesOnlyItsOwnFixesAndClearsOnStop() = runTest {
        val f = Fixture(this)
        assertTrue(f.start())
        assertEquals(GuidanceStatus.WAITING_FOR_FIX, f.status())
        assertTrue(f.voice.phoneOwnsVoice)
        f.fix(1_000, wrongRide)
        assertEquals(GuidanceStatus.WAITING_FOR_FIX, f.status())
        f.fix(2_000)
        assertEquals(GuidanceStatus.GUIDING, f.status())
        assertTrue(assertNotNull(f.owner.hud.value?.guidance?.nextManeuver).distanceMeters > 0)

        f.rides.value = f.rides.value.copy(phase = RideRecordingPhase.SUMMARY, activeRideId = null)
        runCurrent()
        f.fix(3_000)
        assertNull(f.owner.hud.value)
        assertFalse(f.voice.phoneOwnsVoice)
        f.close()
    }

    @Test
    fun pauseReleasesEffectsAndResumeRejectsEarlierMonotonicFixes() = runTest {
        val f = Fixture(this)
        assertTrue(f.start())
        f.fix(1_000)
        assertEquals(GuidanceStatus.GUIDING, f.status())
        f.rides.value = f.rides.value.copy(phase = RideRecordingPhase.PAUSED)
        runCurrent()
        assertNull(f.owner.hud.value?.guidance?.nextManeuver)
        assertTrue(f.voice.phoneOwnsVoice)
        f.now = 4_000
        f.rides.value = f.rides.value.copy(phase = RideRecordingPhase.RECORDING)
        runCurrent()
        f.fix(3_000, deliveredAt = 4_000)
        assertEquals(GuidanceStatus.WAITING_FOR_FIX, f.status())
        f.fix(5_000)
        assertEquals(GuidanceStatus.GUIDING, f.status())
        f.close()
    }

    @Test
    fun graphAndMaskChangesRevokeTheLineAndCues() = runTest {
        val f = Fixture(this)
        assertTrue(f.start())
        f.fix(1_000)
        val effectsBefore = f.invalidations
        f.graphCurrent = false
        f.fix(2_000)
        assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.status())
        assertNull(f.owner.hud.value?.guidance?.route)
        assertTrue(f.invalidations > effectsBefore)
        f.privacy.value = f.privacy.value.copy(isSaving = true)
        runCurrent()
        f.privacy.value = f.privacy.value.copy(isSaving = false)
        f.graphCurrent = true
        f.fix(3_000)
        assertNull(f.owner.hud.value?.guidance?.route)
        assertTrue(f.voice.phoneOwnsVoice)
        f.close()
    }

    @Test
    fun notificationSummaryIsRevokedBeforeStaleGraphAndPrivacyCallbacksCanPublish() = runTest {
        val f = Fixture(this)
        assertTrue(f.start())
        f.fix(1_000)
        val current = assertNotNull(f.owner.currentSystemSummary())
        assertTrue(current.guidance.maneuverLabel.orEmpty().contains("Направо"))
        f.graphCurrent = false
        assertNull(f.owner.currentSystemSummary())
        f.fix(2_000)
        assertNull(f.owner.systemSummary.value)
        f.output.updateSystemSummaryFor(current.key.version, current.key.policyEpoch, current.guidance)
        assertNull(f.owner.systemSummary.value)

        f.graphCurrent = true
        f.privacy.value = f.privacy.value.copy(isSaving = true)
        runCurrent()
        f.output.updateSystemSummaryFor(current.key.version, current.key.policyEpoch, current.guidance)
        assertNull(f.owner.systemSummary.value)
        f.close()
    }

    @Test
    fun replacementAndStopRejectPreviouslyPublishedNotificationGeneration() = runTest {
        val f = Fixture(this)
        assertTrue(f.start())
        f.fix(1_000)
        val old = assertNotNull(f.owner.currentSystemSummary())
        assertTrue(f.owner.replaceVerified(rideId, f.proof(revision = 2)))
        assertNull(f.owner.systemSummary.value)
        f.output.updateSystemSummaryFor(old.key.version, old.key.policyEpoch, old.guidance)
        runCurrent()
        assertNull(f.owner.systemSummary.value)
        f.fix(2_000)
        val replacement = assertNotNull(f.owner.currentSystemSummary())
        assertFalse(old.key.version === replacement.key.version)
        f.output.updateSystemSummaryFor(old.key.version, old.key.policyEpoch, null)
        assertEquals(replacement, f.owner.currentSystemSummary())

        f.rides.value = f.rides.value.copy(phase = RideRecordingPhase.SUMMARY, activeRideId = null)
        runCurrent()
        f.output.updateSystemSummaryFor(replacement.key.version, replacement.key.policyEpoch, replacement.guidance)
        assertNull(f.owner.systemSummary.value)
        f.close()
    }

    @Test
    fun indexedRideRejectsEqualMetadataArchiveAndIndexSwapsWithoutReturningToLegacy() = runTest {
        for (file in listOf("routing.tar", "routing.tar.tvba")) {
            val f = Fixture(this)
            val snapshot = SnapshotFiles()
            try {
                val proof = f.indexedProof(snapshot)
                assertTrue(f.start(proof))
                f.fix(1_000)
                val previous = assertNotNull(f.owner.hud.value?.guidance)
                assertEquals(GuidanceStatus.GUIDING, previous.status)
                assertNotNull(f.owner.currentSystemSummary())
                f.fix(2_000)
                assertEquals(previous.version, f.owner.hud.value?.guidance?.version)
                val before = f.invalidations
                snapshot.swap(file)
                assertFalse(proof.stillCurrent())
                assertNull(f.owner.currentSystemSummary())
                f.output.updateHud(previous)
                assertNull(f.owner.hud.value?.guidance?.route)
                assertNull(f.owner.systemSummary.value)
                f.fix(3_000)
                assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.status())
                assertNull(f.owner.hud.value?.guidance?.nextManeuver)
                assertTrue(f.invalidations > before)
                assertTrue(f.voice.phoneOwnsVoice)
                assertEquals(rideId, f.owner.hud.value?.rideId)
                assertEquals(rideId, f.rides.value.activeRideId)
                assertEquals(RideRecordingPhase.RECORDING, f.rides.value.phase)
            } finally {
                f.close()
                snapshot.close()
            }
        }
    }

    @Test
    fun indexedSolveChecksTheSameBindingAfterComputationBeforePublishing() = runTest {
        val f = Fixture(this)
        val snapshot = SnapshotFiles()
        try {
            val proof = f.indexedProof(snapshot)
            val graph = proof.graph
            assertTrue(f.start(proof))
            f.fix(1_000)
            val result = ComputedRouteCandidates(proof.selection.route)
            val control = graph.actor.use(graph.binding) { result }
            assertTrue(control is PhoneGraphUse.Completed && control.result === result)
            assertEquals(PhoneGraphUse.Unknown, graph.actor.use(graph.binding.copy(epoch = "other")) {
                error("Wrong epoch must not compute")
            })
            val raced = graph.actor.use(graph.binding) {
                snapshot.swap("routing.tar.tvba")
                result
            }
            assertEquals(PhoneGraphUse.Unknown, raced)
            f.fix(2_000)
            assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.status())
            assertNull(f.owner.hud.value?.guidance?.route)
            assertEquals(rideId, f.rides.value.activeRideId)
            assertTrue(f.voice.phoneOwnsVoice)
        } finally {
            f.close()
            snapshot.close()
        }
    }

    @Test
    fun refreshDuringCheckedSolveKeepsTheSameRideAndPublishesOnlyAfterUnlock() = runTest {
        verifyContention(null, "routing.tar")
        verifyContention(null, "routing.tar.tvba")
    }

    @Test
    fun replacementDuringCheckedSolveRejectsTheComputedLineBeforePublication() = runTest {
        verifyContention("routing.tar.tvba")
        verifyContention("routing.tar")
    }

    private suspend fun TestScope.verifyContention(replace: String?, afterGuiding: String? = null) {
        val f = Fixture(this)
        val snapshot = SnapshotFiles()
        val bridge = BlockingBridge(snapshot)
        val clock = Clock { 1_770_600_000_000L }
        val adapter = NativeRoutingAdapter(bridge, clock, UuidV7Generator(clock, Random(11)), TraVerseRedactor())
        try {
            assertTrue(adapter.open(snapshot.archive.path))
            val proof = f.indexedProof(snapshot, adapter)
            assertTrue(f.start(proof))
            f.fix(1_000)
            val original = assertNotNull(f.owner.hud.value?.guidance)
            assertEquals(GuidanceStatus.GUIDING, original.status)
            for (i in 1..3) f.fix(1_000L + i * 1_000L, lat = i * 0.0002, lon = 0.001)
            bridge.entered.await()
            assertEquals(IndexedGraphState.BUSY, proof.state())
            assertFalse(proof.stillCurrent())
            assertFalse(adapter.indexedStillCurrent(snapshot.archive, proof.graph.binding.actorGeneration))
            assertEquals(IndexedGraphState.CHANGED, adapter.indexedGraphState(snapshot.archive, -1))
            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(GuidanceStatus.REROUTING, f.status())
            assertEquals(original.version, f.owner.hud.value?.guidance?.version)
            assertEquals(original.route?.id, f.owner.hud.value?.guidance?.route?.id)
            assertNull(f.owner.currentSystemSummary())
            assertTrue(f.voice.phoneOwnsVoice)
            if (replace != null) snapshot.swap(replace)
            bridge.release.countDown()
            val observed = f.owner.hud.first { hud ->
                val state = hud?.guidance
                state != null && state.status != GuidanceStatus.REROUTING &&
                    (state.route?.id != original.route?.id || state.status == GuidanceStatus.REROUTE_FAILED)
            }
            assertEquals(rideId, observed?.rideId)
            if (replace == null) {
                assertEquals(IndexedGraphState.CURRENT, proof.state())
                assertFalse(original.version === observed?.guidance?.version)
                f.fix(5_000, lat = 0.0008, lon = 0.001)
                assertEquals(GuidanceStatus.GUIDING, f.status())
                assertEquals(bridge.line, f.owner.hud.value?.guidance?.route?.encodedPolyline)
                assertNotNull(f.owner.currentSystemSummary())
                snapshot.swap(requireNotNull(afterGuiding))
                f.fix(6_000, lat = 0.001, lon = 0.001)
            } else {
                assertEquals(IndexedGraphState.CHANGED, proof.state())
                assertFalse(bridge.line in f.published)
            }
            assertEquals(GuidanceStatus.GRAPH_UNAVAILABLE, f.status())
            assertNull(f.owner.hud.value?.guidance?.route)
            assertNull(f.owner.currentSystemSummary())
            assertEquals(rideId, f.rides.value.activeRideId)
            assertEquals(RideRecordingPhase.RECORDING, f.rides.value.phase)
            assertTrue(f.voice.phoneOwnsVoice)
            assertEquals(1, bridge.calls)
        } finally {
            bridge.release.countDown()
            f.close()
            adapter.close()
            snapshot.close()
        }
    }

    private class BlockingBridge(private val files: SnapshotFiles) : NativeRoutingBridge {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var calls = 0
        val line = QuestRouteMetricsCalculator.encodePolyline(
            listOf(GeoCoordinate(0.0006, 0.001), GeoCoordinate(0.002, 0.001), GeoCoordinate(0.002, 0.003)),
            precision = 6,
        )

        override fun abiVersion() = NativeLoaderConfig.EXPECTED_ROUTE_ABI_VERSION
        override fun openActor(tilesTarPath: String) = 101L
        override fun closeActor(actorHandle: Long) = Unit
        override fun workerStackSize(actorHandle: Long) = NativeLoaderConfig.MIN_ROUTER_STACK_BYTES
        override fun route(
            actorHandle: Long, waypoints: List<GeoCoordinate>, searchCutoffMeters: Double, stepsFactor: Double,
        ): NativeRouteResponse = error("No legacy solve")

        override fun validateIndexed(actorHandle: Long, archive: BicycleArchive, verifyContents: Boolean): Boolean {
            assertEquals(101L, actorHandle)
            assertFalse(verifyContents)
            return files.identityMatches(archive)
        }

        override fun routeIndexed(
            actorHandle: Long, waypoints: List<GeoCoordinate>, options: NativeRouteOptionsV3, archive: BicycleArchive,
        ): CheckedRouteResponse {
            check(archive === files.archive && actorHandle == 101L)
            calls++
            entered.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
            return CheckedRouteResponse(
                NativeRouteResponse(TvRouteStatus.OK, distanceMeters = 378.0, polyline6 = line),
                BicycleEvidence.fromNative(1, 2, 9, 2),
            )
        }
    }

    // Model the native quick identity check independently of the coarse Android file metadata.
    private class SnapshotFiles {
        private val dir = Files.createTempDirectory("indexed-guidance")
        private val files = listOf("routing.tar", "routing.tar.tvba").map {
            val path = Files.write(dir.resolve(it), byteArrayOf(1, 2, 3, 4))
            Files.setLastModifiedTime(path, FileTime.fromMillis(1_700_000_000_000L))
        }
        val archive = BicycleArchive(files.first().toString(), "fixture-epoch")
        private fun keys() = files.map { requireNotNull(Files.readAttributes(it, BasicFileAttributes::class.java).fileKey()) }
        private fun stamps() = files.map { Files.size(it) to Files.getLastModifiedTime(it) }
        private val pinned = keys()
        private val installed = stamps()
        fun mounted() = stamps() == installed
        fun indexedStillCurrent(source: BicycleArchive, actor: Long): Boolean {
            assertEquals(4L, actor)
            return identityMatches(source)
        }
        fun identityMatches(source: BicycleArchive): Boolean {
            assertTrue(source === archive)
            assertEquals("fixture-epoch", source.epoch)
            return keys() == pinned
        }
        fun swap(name: String) {
            val original = dir.resolve(name)
            val next = Files.write(dir.resolve("next"), byteArrayOf(4, 3, 2, 1))
            Files.setLastModifiedTime(next, Files.getLastModifiedTime(original))
            Files.move(next, original, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            assertTrue(mounted())
            assertFalse(keys() == pinned)
        }
        fun close() { dir.toFile().deleteRecursively() }
    }

    private class Fixture(private val scope: TestScope) {
        val rides = MutableStateFlow(ActiveRideHudUiState())
        val privacy = MutableStateFlow(PrivacyZoneUiState(hasLoaded = true))
        val voice = AndroidRideVoiceOwnership(object : RideVoiceAnnouncing {
            override fun speak(utterance: RideVoiceUtterance, locale: VoiceLocale) = Unit
            override fun stopAndAbandonFocus() = Unit
            override fun shutdown() = Unit
        })
        var now = 0L
        var graphCurrent = true
        val published = mutableListOf<String>()
        var invalidations = 0
        lateinit var output: PhoneGuidanceOutput
            private set
        val owner = AndroidPhoneGuidanceOwner(rides, privacy, { now }, voice)
        private val binding = PhoneRoutingBinding("fixture", "epoch", 4, BikeValhallaProfile.CITY, RoutingPreferences())
        private val graph = PhoneRoutingGraph(binding) { _, _ -> PhoneGraphUse.Unknown }
        private val route = Route(
            rideId, "Synthetic", QuestRouteMetricsCalculator.encodePolyline(listOf(
                GeoCoordinate(0.0, 0.0), GeoCoordinate(0.002, 0.0), GeoCoordinate(0.002, 0.003),
            )), distanceMeters = 550.0, createdAtMs = 0,
        )

        init {
            owner.start(scope.backgroundScope) { delegate ->
                output = object : PhoneGuidanceOutput by delegate {
                    override fun invalidateCues() { invalidations++ }
                    override fun updateHud(state: PhoneGuidanceHud) {
                        delegate.updateHud(state)
                        owner.hud.value?.guidance?.route?.let { published.add(it.encodedPolyline) }
                    }
                    override fun updateSystemSummary(state: GuidanceSummary?) = Unit
                    override fun showCue(id: GuidanceCueId, text: String) = Unit
                    override fun pulse(id: GuidanceCueId) = Unit
                }
                AndroidPhoneGuidanceEffectsBinding(output, null) {}
            }
            scope.runCurrent()
        }

        fun proof(revision: Long = 1) = AndroidVerifiedGuidanceRoute(
            PhoneGuidanceRoute(route, revision, PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, revision, binding))),
            graph,
            { if (graphCurrent) IndexedGraphState.CURRENT else IndexedGraphState.CHANGED },
            { graphCurrent },
        )

        fun indexedProof(files: SnapshotFiles, adapter: NativeRoutingAdapter? = null): AndroidVerifiedGuidanceRoute {
            val bound = binding.copy(
                archive = files.archive.path, epoch = files.archive.epoch,
                actorGeneration = adapter?.graphRevision ?: binding.actorGeneration,
            )
            val router = adapter?.indexedRoutes(files.archive)
            val checkedPort = object : RoutingEnginePort {
                override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = error("No legacy solve")
                override suspend fun computeRouteWithPreferences(
                    waypoints: List<GeoCoordinate>, profile: BikeValhallaProfile,
                    preferences: RoutingPreferences, maxAlternates: Int,
                ) = router?.computeCheckedRoute(waypoints, profile, preferences)?.let { ComputedRouteCandidates(it.route) }
            }
            val indexed = AtlasGuidanceGraph(
                bound, files.archive, files::mounted,
                { source, revision ->
                    adapter?.indexedGraphState(source, revision)
                        ?: if (files.indexedStillCurrent(source, revision)) IndexedGraphState.CURRENT else IndexedGraphState.CHANGED
                },
                { adapter?.isOpen() ?: false }, checkedPort,
            )
            return AndroidVerifiedGuidanceRoute(
                PhoneGuidanceRoute(route, 1, PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, 1, bound))),
                indexed.graph, indexed::state, indexed::awaitCurrent,
            )
        }

        suspend fun start(selection: AndroidVerifiedGuidanceRoute = proof()): Boolean = owner.startVerified(selection) {
            rides.value = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, activeRideId = rideId, activeRoute = route)
            true
        }.also { scope.runCurrent() }

        fun fix(
            elapsedMs: Long, id: UuidV7 = rideId, deliveredAt: Long = elapsedMs,
            lat: Double = 0.001, lon: Double = 0.0,
        ) {
            now = deliveredAt
            owner.acceptFix(id, TrackPoint(lat, lon, 0, horizontalAccuracyMeters = 4.0, speedMps = 3.0), elapsedMs)
            scope.runCurrent()
        }

        fun status() = owner.hud.value?.guidance?.status

        fun close() {
            owner.close()
            scope.runCurrent()
        }
    }

    private companion object {
        val rideId = UuidV7.generate(1_765_000_000_000L, Random(1))
        val wrongRide = UuidV7.generate(1_765_000_000_000L, Random(2))
    }
}
