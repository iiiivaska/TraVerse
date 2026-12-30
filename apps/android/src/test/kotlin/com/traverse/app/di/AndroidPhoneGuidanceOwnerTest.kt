package com.traverse.app.di

import com.traverse.adapters.nativebridge.BicycleArchive
import com.traverse.app.ui.io.RideVoiceAnnouncing
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.Route
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.UuidV7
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
import com.traverse.domain.ports.ComputedRouteCandidates
import com.traverse.domain.ports.RoutingEnginePort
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
                proof.selection.copy(admission = admission), proof.graph, proof.stillCurrent,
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
            assertTrue(source === archive)
            assertEquals("fixture-epoch", source.epoch)
            assertEquals(4L, actor)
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
                    override fun updateHud(state: PhoneGuidanceHud) = delegate.updateHud(state)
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
        ) { graphCurrent }

        fun indexedProof(files: SnapshotFiles): AndroidVerifiedGuidanceRoute {
            val bound = binding.copy(archive = files.archive.path, epoch = files.archive.epoch)
            val checkedPort = object : RoutingEnginePort {
                override suspend fun computeRoute(waypoints: List<GeoCoordinate>): Route? = error("No legacy solve")
            }
            val indexed = AtlasGuidanceGraph(bound, files.archive, files::mounted, files::indexedStillCurrent, checkedPort)
            return AndroidVerifiedGuidanceRoute(
                PhoneGuidanceRoute(route, 1, PhoneRouteAdmission.Verified(PhoneRouteLink(route.id, 1, bound))),
                indexed.graph, indexed::graphCurrent,
            )
        }

        suspend fun start(selection: AndroidVerifiedGuidanceRoute = proof()): Boolean = owner.startVerified(selection) {
            rides.value = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, activeRideId = rideId, activeRoute = route)
            true
        }.also { scope.runCurrent() }

        fun fix(elapsedMs: Long, id: UuidV7 = rideId, deliveredAt: Long = elapsedMs) {
            now = deliveredAt
            owner.acceptFix(id, TrackPoint(0.001, 0.0, 0, horizontalAccuracyMeters = 4.0, speedMps = 3.0), elapsedMs)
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
