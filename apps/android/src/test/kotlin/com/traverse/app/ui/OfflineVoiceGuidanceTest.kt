package com.traverse.app.ui

import com.traverse.app.di.AndroidLocalPreferences
import com.traverse.app.di.InMemoryLocalPreferencesStore
import com.traverse.app.ui.io.AndroidOfflineVoiceAnnouncer
import com.traverse.app.ui.io.OfflineSpeechListener
import com.traverse.app.ui.io.OfflineSpeechQueueMode
import com.traverse.app.ui.io.OfflineTtsEngine
import com.traverse.app.ui.io.RideVoiceGuidanceController
import com.traverse.app.ui.io.TransientAudioFocusController
import com.traverse.app.ui.model.HudBannerDirection
import com.traverse.app.ui.model.TraVerseUiProjector
import com.traverse.domain.model.GeoCoordinate
import com.traverse.domain.model.HexId
import com.traverse.domain.model.IntegrityFlag
import com.traverse.domain.model.Ride
import com.traverse.domain.model.RideProvenance
import com.traverse.domain.model.SourceProvider
import com.traverse.domain.model.Track
import com.traverse.domain.model.TrackPoint
import com.traverse.domain.model.TrackSegment
import com.traverse.domain.model.UuidV7
import com.traverse.domain.navigation.RideVoiceUtterance
import com.traverse.domain.navigation.RouteManeuverExtractor
import com.traverse.domain.navigation.VoiceLocale
import com.traverse.domain.ports.Clock
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.random.Random

class OfflineVoiceGuidanceTest {
    private val baseLat = 55.7558
    private val baseLon = 37.6173

    private fun offsetCoord(northMeters: Double, eastMeters: Double): GeoCoordinate {
        val dLat = northMeters / 111_320.0
        val dLon = eastMeters / (111_320.0 * cos(baseLat * PI / 180.0))
        return GeoCoordinate(latDeg = baseLat + dLat, lonDeg = baseLon + dLon)
    }

    private data class SpeakCall(
        val text: String,
        val queueMode: OfflineSpeechQueueMode,
        val utteranceId: String,
        val networkSynthesisDisabled: Boolean,
        val locale: VoiceLocale?,
    )

    private class FakeAudioFocusController(
        private val events: MutableList<String>,
        var grantFocus: Boolean = true,
    ) : TransientAudioFocusController {
        var requestCount: Int = 0
        var abandonCount: Int = 0
        var isHeld: Boolean = false

        override fun requestTransientDuckFocus(): Boolean {
            requestCount++
            events += "focus:request"
            if (!grantFocus) return false
            isHeld = true
            return true
        }

        override fun abandonTransientDuckFocus() {
            abandonCount++
            isHeld = false
            events += "focus:abandon"
        }
    }

    private class FakeOfflineTtsEngine(
        private val events: MutableList<String>,
        override var isReady: Boolean = true,
        var speakResult: Boolean = true,
    ) : OfflineTtsEngine {
        private var speechListener: OfflineSpeechListener? = null
        var lastLocale: VoiceLocale? = null
        val speakCalls = mutableListOf<SpeakCall>()
        val activeIds = mutableListOf<String>()
        var stopCount: Int = 0
        var shutdownCount: Int = 0

        override fun setListener(listener: OfflineSpeechListener) {
            this.speechListener = listener
        }

        override fun setLocale(locale: VoiceLocale): Boolean {
            lastLocale = locale
            return true
        }

        override fun speak(
            text: String,
            queueMode: OfflineSpeechQueueMode,
            utteranceId: String,
            networkSynthesisDisabled: Boolean,
        ): Boolean {
            if (queueMode == OfflineSpeechQueueMode.FLUSH) {
                val interrupted = activeIds.toList()
                activeIds.clear()
                for (oldId in interrupted) {
                    events += "tts:onStop:$oldId"
                    speechListener?.onStop(oldId, interrupted = true)
                }
            }
            events += "tts:speak:$utteranceId"
            speakCalls += SpeakCall(
                text = text,
                queueMode = queueMode,
                utteranceId = utteranceId,
                networkSynthesisDisabled = networkSynthesisDisabled,
                locale = lastLocale,
            )
            if (speakResult) {
                activeIds += utteranceId
            }
            return speakResult
        }

        fun completeUtterance(utteranceId: String) {
            activeIds.remove(utteranceId)
            events += "tts:onDone:$utteranceId"
            speechListener?.onDone(utteranceId)
        }

        fun failUtterance(utteranceId: String) {
            activeIds.remove(utteranceId)
            events += "tts:onError:$utteranceId"
            speechListener?.onError(utteranceId)
        }

        fun markReady() {
            isReady = true
            speechListener?.onEngineReady()
        }

        override fun stop() {
            stopCount++
            events += "tts:stop"
            val interrupted = activeIds.toList()
            activeIds.clear()
            for (oldId in interrupted) {
                speechListener?.onStop(oldId, interrupted = true)
            }
        }

        override fun shutdown() {
            shutdownCount++
            events += "tts:shutdown"
        }
    }

    @Test
    fun transientAudioDuckingAcquiresBeforeSpeakAbandonsOnDoneAndErrorAndSurvivesInterrupt() {
        val events = mutableListOf<String>()
        val focus = FakeAudioFocusController(events)
        val tts = FakeOfflineTtsEngine(events)
        val announcer = AndroidOfflineVoiceAnnouncer(ttsEngine = tts, audioFocus = focus)

        // 1. Acquire focus strictly BEFORE tts.speak and enforce offline synthesis parameter.
        announcer.speak(RideVoiceUtterance("Через 150 метров поверните направо", interruptCurrent = false), VoiceLocale.RU)
        assertEquals(1, tts.speakCalls.size)
        val firstCall = tts.speakCalls[0]
        assertTrue(firstCall.networkSynthesisDisabled)
        assertEquals(OfflineSpeechQueueMode.ADD, firstCall.queueMode)
        assertEquals(VoiceLocale.RU, firstCall.locale)
        assertEquals(listOf("focus:request", "tts:speak:${firstCall.utteranceId}"), events)
        assertTrue(focus.isHeld)

        // 2. Interrupting turn-now utterance fires onStop for oldId — focus MUST NOT drop mid-replacement!
        announcer.speak(RideVoiceUtterance("Поверните направо", interruptCurrent = true), VoiceLocale.RU)
        assertEquals(2, tts.speakCalls.size)
        val secondCall = tts.speakCalls[1]
        assertEquals(OfflineSpeechQueueMode.FLUSH, secondCall.queueMode)
        assertTrue(secondCall.networkSynthesisDisabled)
        assertTrue("Focus must remain held while replacement phrase is speaking", focus.isHeld)
        assertEquals(0, focus.abandonCount)

        // 3. Completing the replacement phrase immediately abandons audio focus.
        tts.completeUtterance(secondCall.utteranceId)
        assertFalse("Audio focus must be abandoned once speech finishes", focus.isHeld)
        assertEquals(1, focus.abandonCount)

        // 4. Error callback also abandons focus so music never stays ducked.
        announcer.speak(RideVoiceUtterance("Ride paused.", interruptCurrent = false), VoiceLocale.EN)
        val thirdCall = tts.speakCalls[2]
        assertEquals(VoiceLocale.EN, thirdCall.locale)
        assertTrue(focus.isHeld)
        tts.failUtterance(thirdCall.utteranceId)
        assertFalse(focus.isHeld)
        assertEquals(2, focus.abandonCount)

        // 5. Denied audio focus (e.g. active phone call) never calls tts.speak.
        focus.grantFocus = false
        announcer.speak(RideVoiceUtterance("Turn left now", interruptCurrent = true), VoiceLocale.EN)
        assertEquals(3, tts.speakCalls.size)
        assertFalse(focus.isHeld)

        // 6. Pending utterance before TTS init does not hold focus until engine becomes ready.
        val lateEvents = mutableListOf<String>()
        val lateFocus = FakeAudioFocusController(lateEvents)
        val lateTts = FakeOfflineTtsEngine(lateEvents, isReady = false)
        val lateAnnouncer = AndroidOfflineVoiceAnnouncer(ttsEngine = lateTts, audioFocus = lateFocus)
        lateAnnouncer.speak(RideVoiceUtterance("Поездка начата. Хорошей дороги.", interruptCurrent = false), VoiceLocale.RU)
        assertEquals(0, lateFocus.requestCount)
        assertEquals(0, lateTts.speakCalls.size)
        lateTts.markReady()
        assertEquals(1, lateFocus.requestCount)
        assertEquals(1, lateTts.speakCalls.size)
        lateAnnouncer.shutdown()
        assertFalse(lateFocus.isHeld)
        assertEquals(1, lateTts.shutdownCount)
    }

    @Test
    fun rideVoiceControllerDrivesLifecyclePreTurnTurnNowHexMilestonesAndClosedLoopSafety() {
        val events = mutableListOf<String>()
        val focus = FakeAudioFocusController(events)
        val tts = FakeOfflineTtsEngine(events)
        val announcer = AndroidOfflineVoiceAnnouncer(ttsEngine = tts, audioFocus = focus)
        val prefs = AndroidLocalPreferences.inMemory()
        var nowMs = 1_000L
        val clock = Clock { nowMs }
        val controller = RideVoiceGuidanceController(
            announcer = announcer,
            localPreferences = prefs,
            clock = clock,
            localeProvider = { VoiceLocale.RU },
        )

        // Closed square loop: 500 m North -> 500 m East -> 500 m South -> 500 m West (back to start).
        val loopRoute = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(500.0, 0.0),
            offsetCoord(500.0, 500.0),
            offsetCoord(0.0, 500.0),
            offsetCoord(0.0, 0.0),
        )
        controller.updatePlannedRoute(loopRoute)

        val rideId = UuidV7.generate(1_770_000_000_000L, Random(11))
        val riderId = UuidV7.generate(1_770_000_000_000L, Random(12))

        // Start ride -> lifecycle cue fires.
        controller.onHudStateChanged(
            ActiveRideHudUiState(
                phase = RideRecordingPhase.RECORDING,
                activeRideId = rideId,
                riderId = riderId,
                startedAtMs = nowMs,
            ),
        )
        assertEquals("Поездка начата. Хорошей дороги.", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)
        assertFalse(focus.isHeld)

        // Start jitter on closed loop (-1 m N, +2 m E) must NOT announce ARRIVE_GOAL!
        nowMs += 2_000L
        val startProgress = controller.onLiveFix(offsetCoord(-1.0, 2.0), newHexCount = 0, nowMs = nowMs)
        assertNotNull(startProgress)
        assertTrue("Expected closed-loop start near 0 m, got ${startProgress!!.alongRouteMeters}", startProgress.alongRouteMeters < 10.0)
        assertEquals(1, tts.speakCalls.size)

        // 150 m before first right turn (at 350 m N) -> pre-turn cue fires once.
        nowMs += 5_000L
        controller.onLiveFix(offsetCoord(350.0, 0.0), newHexCount = 3, nowMs = nowMs)
        assertEquals("Через 150 метров поверните направо", tts.speakCalls.last().text)
        assertEquals(OfflineSpeechQueueMode.ADD, tts.speakCalls.last().queueMode)

        // 25 m before first right turn (at 475 m N) -> turn-now cue interrupts current phrase.
        nowMs += 5_000L
        val nearTurnProgress = controller.onLiveFix(offsetCoord(475.0, 0.0), newHexCount = 9, nowMs = nowMs)
        assertEquals("Поверните направо", tts.speakCalls.last().text)
        assertEquals(OfflineSpeechQueueMode.FLUSH, tts.speakCalls.last().queueMode)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)
        assertFalse(focus.isHeld)

        // Verify HUD projection uses live RouteProgress banner.
        val hudProjection = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, activeRideId = rideId, startedAtMs = 1_000L),
            plannedRoutePoints = loopRoute,
            lastLiveCoordinate = offsetCoord(475.0, 0.0),
            questTitle = "Петля парка · Москва",
            isVoiceEnabled = controller.isVoiceEnabled.value,
            routeProgress = nearTurnProgress,
        )
        assertEquals(HudBannerDirection.TURN_RIGHT, hudProjection.bannerDirection)
        assertTrue(hudProjection.bannerInstructionText.contains("НАПРАВО"))
        assertTrue(hudProjection.isVoiceEnabled)

        // +10 hex milestone reached 2s after turn cue (at 500 m N, 50 m E) -> deferred during 6s cooldown!
        nowMs += 2_000L
        val countBeforeDeferred = tts.speakCalls.size
        controller.onLiveFix(offsetCoord(500.0, 50.0), newHexCount = 10, nowMs = nowMs)
        assertEquals(countBeforeDeferred, tts.speakCalls.size)

        // Once 6s cooldown expires (at 500 m N, 100 m E — 400 m before next turn) -> +10 milestone fires cleanly!
        nowMs += 5_000L
        controller.onLiveFix(offsetCoord(500.0, 100.0), newHexCount = 10, nowMs = nowMs)
        assertEquals("Открыто 10 новых гексов", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        // +25, +50, +100 hex milestones on subsequent mid-loop points well outside pre-turn windows.
        nowMs += 10_000L
        controller.onLiveFix(offsetCoord(500.0, 250.0), newHexCount = 25, nowMs = nowMs)
        assertEquals("Открыто 25 новых гексов", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        nowMs += 10_000L
        controller.onLiveFix(offsetCoord(300.0, 500.0), newHexCount = 50, nowMs = nowMs)
        assertEquals("Открыто 50 новых гексов", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        nowMs += 10_000L
        controller.onLiveFix(offsetCoord(0.0, 200.0), newHexCount = 100, nowMs = nowMs)
        assertEquals("Открыто 100 новых гексов", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        // Approaching finish on closing leg (~20 m before start/finish, 180 m forward within local search window) -> ARRIVE_GOAL fires!
        nowMs += 10_000L
        controller.onLiveFix(offsetCoord(0.0, 20.0), newHexCount = 100, nowMs = nowMs)
        assertEquals("Вы прибыли к финишу маршрута", tts.speakCalls.last().text)
        assertEquals(OfflineSpeechQueueMode.FLUSH, tts.speakCalls.last().queueMode)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        // Pause -> Resume -> Finish lifecycle cues.
        controller.onHudStateChanged(
            ActiveRideHudUiState(phase = RideRecordingPhase.PAUSED, activeRideId = rideId, riderId = riderId, startedAtMs = 1_000L),
        )
        assertEquals("Запись на паузе.", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        controller.onHudStateChanged(
            ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, activeRideId = rideId, riderId = riderId, startedAtMs = 1_000L),
        )
        assertEquals("Запись продолжена.", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)

        val completedRide = Ride(
            id = rideId,
            riderId = riderId,
            startedAtMs = 1_000L,
            endedAtMs = nowMs,
            distanceMeters = 12_400.0,
            startH3Res8 = HexId(0x881f1d4817fffffL),
            unlockedHexIds = setOf(HexId(0x8a1f1d4817fffffL), HexId(0x8a1f1d4817affffL)),
            track = Track(
                id = UuidV7.generate(1_770_000_000_100L, Random(13)),
                rideId = rideId,
                segments = listOf(
                    TrackSegment(
                        index = 0,
                        points = listOf(
                            TrackPoint(baseLat, baseLon, timestampMs = 1_000L),
                            TrackPoint(baseLat + 0.001, baseLon, timestampMs = nowMs),
                        ),
                    ),
                ),
            ),
            provenance = RideProvenance(
                sourceProvider = SourceProvider.NATIVE_GPS,
                integrityFlag = IntegrityFlag.CLEAN,
            ),
        )
        controller.onHudStateChanged(
            ActiveRideHudUiState(
                phase = RideRecordingPhase.SUMMARY,
                activeRideId = rideId,
                riderId = riderId,
                startedAtMs = 1_000L,
                newHexCount = 2,
                completedRide = completedRide,
            ),
        )
        assertEquals("Поездка завершена. Дистанция 12,4 км. Открыто 2 новых гекса.", tts.speakCalls.last().text)
        tts.completeUtterance(tts.speakCalls.last().utteranceId)
        assertFalse(focus.isHeld)

        // Zero GPS coordinates in any spoken text or redacted model string.
        val maneuvers = RouteManeuverExtractor.extractFromPoints(loopRoute)
        assertEquals("RouteManeuver(<redacted>)", maneuvers.first().toString())
        assertEquals("AndroidLocalPreferences(<redacted>)", prefs.toString())
        for (call in tts.speakCalls) {
            assertFalse("GPS latitude leaked into TTS utterance", call.text.contains("55.75"))
            assertFalse("GPS longitude leaked into TTS utterance", call.text.contains("37.61"))
        }
    }

    @Test
    fun muteTogglePersistsCancelsActiveSpeechAbandonsFocusAndKeepsVisualHudBannerLive() {
        val backingStore = InMemoryLocalPreferencesStore()
        val prefs = AndroidLocalPreferences(backingStore)
        assertTrue("Voice guidance must default to enabled", prefs.isHudVoiceEnabled)

        val events = mutableListOf<String>()
        val focus = FakeAudioFocusController(events)
        val tts = FakeOfflineTtsEngine(events)
        val announcer = AndroidOfflineVoiceAnnouncer(ttsEngine = tts, audioFocus = focus)
        var nowMs = 10_000L
        val controller = RideVoiceGuidanceController(
            announcer = announcer,
            localPreferences = prefs,
            clock = Clock { nowMs },
            localeProvider = { VoiceLocale.RU },
        )

        val route = listOf(
            offsetCoord(0.0, 0.0),
            offsetCoord(200.0, 0.0),
            offsetCoord(200.0, 200.0),
        )
        controller.updatePlannedRoute(route)

        // Start speech and leave it in flight.
        controller.onLiveFix(offsetCoord(50.0, 0.0), newHexCount = 0, nowMs = nowMs)
        assertEquals(1, tts.speakCalls.size)
        assertTrue(focus.isHeld)

        // Mute immediately stops TTS, abandons audio focus, and persists false.
        val afterMute = controller.toggleVoiceEnabled()
        assertFalse(afterMute)
        assertFalse(controller.isVoiceEnabled.value)
        assertFalse(prefs.isHudVoiceEnabled)
        assertFalse(backingStore.getBoolean(AndroidLocalPreferences.KEY_HUD_VOICE_ENABLED, true))
        assertEquals(1, tts.stopCount)
        assertFalse("Audio focus must be released immediately on mute", focus.isHeld)

        // While muted, subsequent turn-now & hex milestone suppress TTS, yet visual HUD banner keeps updating!
        nowMs += 10_000L
        val progressWhileMuted = controller.onLiveFix(offsetCoord(175.0, 0.0), newHexCount = 10, nowMs = nowMs)
        assertNotNull(progressWhileMuted)
        assertEquals("No TTS should speak while muted", 1, tts.speakCalls.size)
        assertFalse(focus.isHeld)

        val mutedHud = TraVerseUiProjector.projectRideHud(
            state = ActiveRideHudUiState(phase = RideRecordingPhase.RECORDING, startedAtMs = 10_000L),
            plannedRoutePoints = route,
            lastLiveCoordinate = offsetCoord(175.0, 0.0),
            questTitle = "Парк · Москва",
            isVoiceEnabled = controller.isVoiceEnabled.value,
            routeProgress = progressWhileMuted,
        )
        assertFalse(mutedHud.isVoiceEnabled)
        assertEquals(HudBannerDirection.TURN_RIGHT, mutedHud.bannerDirection)
        assertTrue(mutedHud.bannerInstructionText.contains("НАПРАВО"))

        // Fresh preferences + controller instance restores persisted mute state = false.
        val restoredPrefs = AndroidLocalPreferences(backingStore)
        assertFalse(restoredPrefs.isHudVoiceEnabled)
        val restoredController = RideVoiceGuidanceController(
            announcer = announcer,
            localPreferences = restoredPrefs,
            clock = Clock { nowMs },
        )
        assertFalse(restoredController.isVoiceEnabled.value)
    }
}
