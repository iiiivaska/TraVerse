package com.traverse.app.ui.io

import android.app.Notification
import com.traverse.adapters.nativebridge.JvmJniNativeBridge
import com.traverse.app.di.TraVerseAppGraph
import com.traverse.app.di.TraVerseNativeBridges
import com.traverse.app.di.TraVerseStorageHandle
import com.traverse.app.di.TraVerseStoragePaths
import com.traverse.app.ui.model.RideHudActiveTimer
import com.traverse.domain.model.HexId
import com.traverse.domain.model.UuidV7Generator
import com.traverse.domain.navigation.LiveManeuverSymbol
import com.traverse.domain.navigation.LiveRidePhaseBadge
import com.traverse.domain.navigation.RideLiveTelemetryFormatter
import com.traverse.domain.navigation.RouteManeuver
import com.traverse.domain.navigation.RouteManeuverType
import com.traverse.domain.navigation.RouteProgress
import com.traverse.domain.ports.Clock
import com.traverse.domain.quest.BikeValhallaProfile
import com.traverse.presentation.ride.ActiveRideHudIntent
import com.traverse.presentation.ride.ActiveRideHudUiState
import com.traverse.presentation.ride.RideRecordingPhase
import com.traverse.storage.JvmStorageFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidRideRichNotificationTest {

    @Test
    fun pausedPhaseKeepsFgsAliveWhenLocationGrantedAndStopsOnRevokedOrTerminalPhases() {
        var startCalls = 0
        var stopCalls = 0
        var interruptions = 0

        // RECORDING + permission granted -> start FGS
        TraVerseRideRecordingService.syncRecordingServiceForPhase(
            phase = RideRecordingPhase.RECORDING,
            hasLocationPermission = true,
            startService = { startCalls++; true },
            stopService = { stopCalls++ },
            onMarkSystemInterruption = { interruptions++ },
        )
        assertEquals(1, startCalls)
        assertEquals(0, stopCalls)
        assertEquals(0, interruptions)

        // PAUSED + permission granted -> MUST keep FGS alive for Android 14/15 lock-screen Resume
        TraVerseRideRecordingService.syncRecordingServiceForPhase(
            phase = RideRecordingPhase.PAUSED,
            hasLocationPermission = true,
            startService = { startCalls++; true },
            stopService = { stopCalls++ },
            onMarkSystemInterruption = { interruptions++ },
        )
        assertEquals(1, startCalls)
        assertEquals(0, stopCalls)
        assertEquals(0, interruptions)

        // PAUSED + permission revoked -> MUST stop FGS
        TraVerseRideRecordingService.syncRecordingServiceForPhase(
            phase = RideRecordingPhase.PAUSED,
            hasLocationPermission = false,
            startService = { startCalls++; true },
            stopService = { stopCalls++ },
            onMarkSystemInterruption = { interruptions++ },
        )
        assertEquals(1, startCalls)
        assertEquals(1, stopCalls)
        assertEquals(0, interruptions)

        // Terminal phases IDLE, FINALIZING, SUMMARY -> MUST stop FGS cleanly
        for (terminalPhase in listOf(
            RideRecordingPhase.IDLE,
            RideRecordingPhase.FINALIZING,
            RideRecordingPhase.SUMMARY,
        )) {
            val beforeStops = stopCalls
            TraVerseRideRecordingService.syncRecordingServiceForPhase(
                phase = terminalPhase,
                hasLocationPermission = true,
                startService = { startCalls++; true },
                stopService = { stopCalls++ },
                onMarkSystemInterruption = { interruptions++ },
            )
            assertEquals(beforeStops + 1, stopCalls, "Expected stopService for $terminalPhase")
        }
        assertEquals(1, startCalls)
        assertEquals(0, interruptions)
    }

    @Test
    fun lockScreenPauseAndResumeActionsEnforcePermissionRecheckAndGpsLifecycle() = runTest {
        val tempRoot = Files.createTempDirectory("traverse-android-lockscreen-actions").toFile()
        val jni = JvmJniNativeBridge.loadFromAbsolutePath(
            checkNotNull(System.getProperty("traverse.jni.lib.path")),
        )
        val clock = Clock { 1_770_000_000_000L }
        val idGen = UuidV7Generator(clock, Random(501))
        val riderId = idGen.next()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val paths = storagePaths(tempRoot)
        val bundle = JvmStorageFactory.create(
            mainUrl = "jdbc:sqlite:${paths.mainDbFile.absolutePath}",
            hkUrl = "jdbc:sqlite:${paths.healthKitDbFile.absolutePath}",
            cacheUrl = "jdbc:sqlite:${paths.cacheDbFile.absolutePath}",
        )
        val graph = TraVerseAppGraph.create(
            riderId = riderId,
            storageHandle = TraVerseStorageHandle(bundle.repository, paths) { bundle.close() },
            nativeBridges = TraVerseNativeBridges(jni.recording, jni.routing, jni.fogPrep),
            clock = clock,
            idGenerator = idGen,
            parentScope = CoroutineScope(dispatcher),
            ownsScope = false,
        )
        try {
            graph.activeRideHudViewModel.onIntent(
                ActiveRideHudIntent.StartRide(riderId = riderId, title = "Lock Screen Pause Resume"),
            )
            advanceUntilIdle()
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            var gpsListening = true
            var stopListeningCalls = 0
            var startListeningCalls = 0
            var immediatePushCalls = 0
            var permissionLostCalls = 0
            var stopSelfCalls = 0

            // 1. Lock-screen [Пауза] stops GPS, dispatches PauseRide, updates notification, keeps FGS alive
            val pauseOutcome = TraVerseRideRecordingService.handleLockScreenAction(
                action = TraVerseRideRecordingService.ACTION_PAUSE,
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = true,
                hasFgsLocationPermission = true,
                stopListening = { gpsListening = false; stopListeningCalls++ },
                startListening = { gpsListening = true; startListeningCalls++; true },
                dispatchPause = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.PauseRide) },
                dispatchResume = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide) },
                onPermissionLost = { permissionLostCalls++ },
                stopSelf = { stopSelfCalls++ },
                onNotificationImmediatePush = { immediatePushCalls++ },
            )
            advanceUntilIdle()
            assertEquals(LockScreenActionOutcome.PAUSED_KEEP_FGS_ALIVE, pauseOutcome)
            assertFalse(gpsListening)
            assertEquals(1, stopListeningCalls)
            assertEquals(0, stopSelfCalls)
            assertEquals(1, immediatePushCalls)
            assertEquals(RideRecordingPhase.PAUSED, graph.activeRideHudViewModel.uiState.value.phase)

            // 2. Lock-screen [Продолжить] with revoked permission MUST NOT restart GPS or dispatch ResumeRide
            val revokedOutcome = TraVerseRideRecordingService.handleLockScreenAction(
                action = TraVerseRideRecordingService.ACTION_RESUME,
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = false,
                hasFgsLocationPermission = true,
                stopListening = { gpsListening = false; stopListeningCalls++ },
                startListening = { gpsListening = true; startListeningCalls++; true },
                dispatchPause = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.PauseRide) },
                dispatchResume = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide) },
                onPermissionLost = { permissionLostCalls++ },
                stopSelf = { stopSelfCalls++ },
                onNotificationImmediatePush = { immediatePushCalls++ },
            )
            advanceUntilIdle()
            assertEquals(LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE, revokedOutcome)
            assertFalse(gpsListening)
            assertEquals(0, startListeningCalls)
            assertEquals(1, permissionLostCalls)
            assertEquals(RideRecordingPhase.PAUSED, graph.activeRideHudViewModel.uiState.value.phase)

            // 3. Lock-screen [Продолжить] when startListening fails MUST NOT dispatch ResumeRide
            val failedStartOutcome = TraVerseRideRecordingService.handleLockScreenAction(
                action = TraVerseRideRecordingService.ACTION_RESUME,
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = true,
                hasFgsLocationPermission = true,
                stopListening = { gpsListening = false; stopListeningCalls++ },
                startListening = { startListeningCalls++; false },
                dispatchPause = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.PauseRide) },
                dispatchResume = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide) },
                onPermissionLost = { permissionLostCalls++ },
                stopSelf = { stopSelfCalls++ },
                onNotificationImmediatePush = { immediatePushCalls++ },
            )
            advanceUntilIdle()
            assertEquals(LockScreenActionOutcome.PERMISSION_LOST_STOP_SERVICE, failedStartOutcome)
            assertEquals(1, startListeningCalls)
            assertEquals(2, permissionLostCalls)
            assertEquals(RideRecordingPhase.PAUSED, graph.activeRideHudViewModel.uiState.value.phase)

            // 4. Lock-screen [Продолжить] with permission granted restarts GPS and resumes ride cleanly
            val resumeOutcome = TraVerseRideRecordingService.handleLockScreenAction(
                action = TraVerseRideRecordingService.ACTION_RESUME,
                phase = graph.activeRideHudViewModel.uiState.value.phase,
                hasLocationPermission = true,
                hasFgsLocationPermission = true,
                stopListening = { gpsListening = false; stopListeningCalls++ },
                startListening = { gpsListening = true; startListeningCalls++; true },
                dispatchPause = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.PauseRide) },
                dispatchResume = { graph.activeRideHudViewModel.onIntent(ActiveRideHudIntent.ResumeRide) },
                onPermissionLost = { permissionLostCalls++ },
                stopSelf = { stopSelfCalls++ },
                onNotificationImmediatePush = { immediatePushCalls++ },
            )
            advanceUntilIdle()
            assertEquals(LockScreenActionOutcome.RESUMED_GPS_LISTENING, resumeOutcome)
            assertTrue(gpsListening)
            assertEquals(2, startListeningCalls)
            assertEquals(2, immediatePushCalls)
            assertEquals(RideRecordingPhase.RECORDING, graph.activeRideHudViewModel.uiState.value.phase)

            // 5. Stale action when IDLE stops service cleanly
            val staleOutcome = TraVerseRideRecordingService.handleLockScreenAction(
                action = TraVerseRideRecordingService.ACTION_RESUME,
                phase = RideRecordingPhase.IDLE,
                hasLocationPermission = true,
                hasFgsLocationPermission = true,
                stopListening = { stopListeningCalls++ },
                startListening = { startListeningCalls++; true },
                dispatchPause = {},
                dispatchResume = {},
                onPermissionLost = { permissionLostCalls++ },
                stopSelf = { stopSelfCalls++ },
                onNotificationImmediatePush = { immediatePushCalls++ },
            )
            assertEquals(LockScreenActionOutcome.STOP_SERVICE, staleOutcome)
            assertEquals(1, stopSelfCalls)
        } finally {
            graph.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun updateControllerEnforcesLiveTelemetryUpdatePolicyThrottlingAndInstantEvents() {
        val controller = AndroidRideNotificationUpdateController()
        val startEpochMs = 1_765_094_400_000L
        val baseState = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING,
            startedAtMs = startEpochMs,
            elapsedActiveMs = 10_000L,
            distanceMeters = 1_000.0,
            currentSpeedMps = 7.0,
            newHexCount = 5,
        )

        // Initial push always emits
        val first = assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState,
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 10_000L,
                nowMonoMs = 10_000L,
            ),
        )
        assertEquals("Запись заезда", first.title)

        // 1 Hz cruise tick (< 5s, < 50m, same phase/hex/maneuver) MUST be throttled (ZERO 1 Hz wakeups)
        assertNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 11_000L, distanceMeters = 1_008.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 11_000L,
                nowMonoMs = 11_000L,
            ),
        )

        // Distance >= 50m suppressed before 2s
        assertNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 11_900L, distanceMeters = 1_060.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 11_900L,
                nowMonoMs = 11_900L,
            ),
        )

        // Distance >= 50m fires at 2s
        val distancePush = assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 12_000L, distanceMeters = 1_060.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 12_000L,
                nowMonoMs = 12_000L,
            ),
        )
        assertEquals("1.1 км · 25.2 км/ч · +5 гексов", distancePush.collapsedText)

        // Suppressed at +4_999ms (< 5s cruise threshold, < 50m delta)
        assertNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 16_999L, distanceMeters = 1_090.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 16_999L,
                nowMonoMs = 16_999L,
            ),
        )

        // Fires at 5s cruise boundary
        assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 17_000L, distanceMeters = 1_090.0),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 17_000L,
                nowMonoMs = 17_000L,
            ),
        )

        // Instant push on new hex unlocked even 200ms later
        val hexPush = assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 17_200L, distanceMeters = 1_092.0, newHexCount = 6),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 17_200L,
                nowMonoMs = 17_200L,
            ),
        )
        assertEquals(6, hexPush.snapshot.newHexCount)

        // Instant push on maneuver change even 200ms later
        val rightTurn = RouteProgress(
            alongRouteMeters = 1_100.0,
            crossTrackMeters = 3.0,
            remainingRouteMeters = 5_000.0,
            totalRouteMeters = 6_100.0,
            nextManeuver = RouteManeuver(
                id = 1,
                type = RouteManeuverType.TURN_RIGHT,
                alongRouteMeters = 1_240.0,
                lat = 55.755812,
                lon = 37.617349,
                turnAngleDeg = 90.0,
            ),
            distanceToNextManeuverMeters = 142.0,
        )
        val maneuverPush = assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(elapsedActiveMs = 17_400L, distanceMeters = 1_095.0, newHexCount = 6),
                routeProgress = rightTurn,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 17_400L,
                nowMonoMs = 17_400L,
            ),
        )
        assertEquals("140 м · Поверните направо", maneuverPush.title)
        assertEquals(LiveManeuverSymbol.TURN_RIGHT, maneuverPush.snapshot.maneuverSymbol)

        // Instant push on phase change RECORDING -> PAUSED even 100ms later
        val pausedPush = assertNotNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(
                    phase = RideRecordingPhase.PAUSED,
                    elapsedActiveMs = 17_500L,
                    distanceMeters = 1_095.0,
                    currentSpeedMps = 0.0,
                    newHexCount = 6,
                ),
                routeProgress = rightTurn,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 17_500L,
                nowMonoMs = 17_500L,
            ),
        )
        assertFalse(pausedPush.usesChronometer)
        assertEquals("Продолжить", pausedPush.primaryActionLabel)
        assertEquals(TraVerseRideRecordingService.ACTION_RESUME, pausedPush.primaryActionIntentAction)

        // IDLE / SUMMARY emit null
        assertNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(phase = RideRecordingPhase.IDLE),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 20_000L,
                nowMonoMs = 20_000L,
                force = true,
            ),
        )
        assertNull(
            controller.evaluateUpdate(
                hudState = baseState.copy(phase = RideRecordingPhase.SUMMARY),
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = startEpochMs + 20_000L,
                nowMonoMs = 20_000L,
                force = true,
            ),
        )
    }

    @Test
    fun chronometerBaseWhileRecordingFreezesToStaticTimerWhenPausedAndShiftsAcrossPauseGap() {
        val controller = AndroidRideNotificationUpdateController()
        val startEpochMs = 1_765_094_400_000L
        val elapsedActiveMs = (42L * 60L + 18L) * 1_000L // 42:18

        val guidedProgress = RouteProgress(
            alongRouteMeters = 18_420.0,
            crossTrackMeters = 2.0,
            remainingRouteMeters = 1_580.0,
            totalRouteMeters = 20_000.0,
            nextManeuver = RouteManeuver(
                id = 7,
                type = RouteManeuverType.TURN_RIGHT,
                alongRouteMeters = 18_560.0,
                lat = 55.755812,
                lon = 37.617349,
                turnAngleDeg = 88.0,
            ),
            distanceToNextManeuverMeters = 142.0,
        )

        val recordingNowEpoch = startEpochMs + elapsedActiveMs
        val recordingModel = assertNotNull(
            controller.evaluateUpdate(
                hudState = ActiveRideHudUiState(
                    phase = RideRecordingPhase.RECORDING,
                    startedAtMs = startEpochMs,
                    elapsedActiveMs = elapsedActiveMs,
                    distanceMeters = 18_420.0,
                    currentSpeedMps = 7.361, // 26.5 km/h
                    newHexCount = 24,
                ),
                routeProgress = guidedProgress,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = recordingNowEpoch,
                nowMonoMs = 100_000L,
            ),
        )

        assertTrue(recordingModel.usesChronometer)
        assertTrue(recordingModel.showWhen)
        assertEquals(recordingNowEpoch - elapsedActiveMs, recordingModel.whenEpochMs)
        assertEquals("140 м · Поверните направо", recordingModel.title)
        assertEquals("18.4 км · 26.5 км/ч · +24 гекса", recordingModel.collapsedText)
        assertTrue(recordingModel.expandedText.contains("18.4 км · 26.5 км/ч · +24 гекса"))
        assertTrue(recordingModel.expandedText.contains("Лёгкий гревел"))
        assertEquals("Пауза", recordingModel.primaryActionLabel)
        assertEquals(TraVerseRideRecordingService.ACTION_PAUSE, recordingModel.primaryActionIntentAction)
        assertEquals("Открыть HUD", recordingModel.openHudActionLabel)
        assertEquals(Notification.VISIBILITY_PUBLIC, recordingModel.visibility)
        assertEquals(Notification.CATEGORY_NAVIGATION, recordingModel.category)
        assertTrue(recordingModel.ongoing)
        assertTrue(recordingModel.onlyAlertOnce)

        // Pause at same active time -> chronometer off, static timer in title, [Продолжить] action
        val pausedModel = assertNotNull(
            controller.evaluateUpdate(
                hudState = ActiveRideHudUiState(
                    phase = RideRecordingPhase.PAUSED,
                    startedAtMs = startEpochMs,
                    elapsedActiveMs = elapsedActiveMs,
                    distanceMeters = 18_420.0,
                    currentSpeedMps = 0.0,
                    newHexCount = 24,
                ),
                routeProgress = guidedProgress,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = recordingNowEpoch + 1_000L,
                nowMonoMs = 101_000L,
            ),
        )
        assertFalse(pausedModel.usesChronometer)
        assertFalse(pausedModel.showWhen)
        assertNull(pausedModel.whenEpochMs)
        assertEquals("Пауза · 42:18", pausedModel.title)
        assertEquals("18.4 км · 0.0 км/ч · +24 гекса", pausedModel.collapsedText)
        assertEquals("Продолжить", pausedModel.primaryActionLabel)
        assertEquals(TraVerseRideRecordingService.ACTION_RESUME, pausedModel.primaryActionIntentAction)

        // Resume after a 60-second wall-clock pause -> chronometer base shifts forward by 60s so active timer continues at 42:18
        val resumedNowEpoch = recordingNowEpoch + 61_000L
        val resumedModel = assertNotNull(
            controller.evaluateUpdate(
                hudState = ActiveRideHudUiState(
                    phase = RideRecordingPhase.RECORDING,
                    startedAtMs = startEpochMs,
                    elapsedActiveMs = elapsedActiveMs,
                    distanceMeters = 18_420.0,
                    currentSpeedMps = 5.0,
                    newHexCount = 24,
                ),
                routeProgress = guidedProgress,
                bikeProfile = BikeValhallaProfile.LIGHT_GRAVEL,
                nowEpochMs = resumedNowEpoch,
                nowMonoMs = 161_000L,
            ),
        )
        assertTrue(resumedModel.usesChronometer)
        assertTrue(resumedModel.showWhen)
        assertEquals(resumedNowEpoch - elapsedActiveMs, resumedModel.whenEpochMs)
        assertEquals("Пауза", resumedModel.primaryActionLabel)

        // Verify Russian pluralization across edge cases
        assertEquals("гексов", TraVerseRideRecordingService.pluralizeHexesRu(0))
        assertEquals("гекс", TraVerseRideRecordingService.pluralizeHexesRu(1))
        assertEquals("гекса", TraVerseRideRecordingService.pluralizeHexesRu(2))
        assertEquals("гекса", TraVerseRideRecordingService.pluralizeHexesRu(4))
        assertEquals("гексов", TraVerseRideRecordingService.pluralizeHexesRu(5))
        assertEquals("гексов", TraVerseRideRecordingService.pluralizeHexesRu(11))
        assertEquals("гексов", TraVerseRideRecordingService.pluralizeHexesRu(14))
        assertEquals("гекс", TraVerseRideRecordingService.pluralizeHexesRu(21))
        assertEquals("гекса", TraVerseRideRecordingService.pluralizeHexesRu(24))
        assertEquals("гексов", TraVerseRideRecordingService.pluralizeHexesRu(112))
    }

    @Test
    fun privacyCanaryGuaranteesZeroCoordinatesH3StreetNamesHealthKitOrBackendJargonInNotification() {
        val sensitiveHex = HexId(0x8a11aa635b57fffL)
        val maneuver = RouteManeuver(
            id = 9,
            type = RouteManeuverType.TURN_LEFT,
            alongRouteMeters = 800.0,
            lat = 55.755812,
            lon = 37.617349,
            turnAngleDeg = -92.0,
        )
        val snapshot = RideLiveTelemetryFormatter.format(
            phase = LiveRidePhaseBadge.RECORDING,
            elapsedActiveMs = 1_234_000L,
            nowEpochMs = 1_765_094_400_000L,
            distanceMeters = 12_340.0,
            speedMps = 6.94,
            newHexCount = 19,
            nextManeuver = maneuver,
            distanceToNextManeuverMeters = 210.0,
            bikeProfile = BikeValhallaProfile.ROAD,
        )
        val model = TraVerseRideRecordingService.buildNotificationModel(snapshot)
        val (fallbackTitle, fallbackText) = TraVerseRideRecordingService.buildPrivacySafeNotificationContent()

        assertEquals("AndroidRideNotificationModel(<redacted>)", model.toString())

        val allSurfaces = listOf(
            model.title,
            model.collapsedText,
            model.expandedText,
            model.primaryActionLabel,
            model.openHudActionLabel,
            fallbackTitle,
            fallbackText,
        ).joinToString(" | ")

        // Zero raw coordinates, zero H3 cell hex strings, zero street words, zero HealthKit terms, zero WAL/H3 jargon
        val forbiddenTokens = listOf(
            "55.75",
            "37.61",
            sensitiveHex.toHexString(),
            "8a11",
            "h3",
            "wal",
            "ул.",
            "улица",
            "проспект",
            "набережная",
            "healthkit",
            "health connect",
            "lat",
            "lon",
        )
        for (forbidden in forbiddenTokens) {
            assertFalse(
                allSurfaces.contains(forbidden, ignoreCase = true),
                "Privacy/copy canary violated by '$forbidden' in: $allSurfaces",
            )
        }
        assertFalse(
            Regex("""\d+\.\d{3,}""").containsMatchIn(allSurfaces),
            "Raw decimal coordinate leaked into notification text: $allSurfaces",
        )
    }

    @Test
    fun openActiveHudRoutingPolicyRoutesOnlyWhenRequestedAndRideActive() {
        assertTrue(
            TraVerseRideRecordingService.shouldRouteToActiveHud(
                openActiveHudRequested = true,
                isRideActive = true,
                isAlreadyOnHud = false,
            ),
        )
        assertFalse(
            TraVerseRideRecordingService.shouldRouteToActiveHud(
                openActiveHudRequested = true,
                isRideActive = false,
                isAlreadyOnHud = false,
            ),
        )
        assertFalse(
            TraVerseRideRecordingService.shouldRouteToActiveHud(
                openActiveHudRequested = true,
                isRideActive = true,
                isAlreadyOnHud = true,
            ),
        )
        assertFalse(
            TraVerseRideRecordingService.shouldRouteToActiveHud(
                openActiveHudRequested = false,
                isRideActive = true,
                isAlreadyOnHud = false,
            ),
        )
    }

    @Test
    fun sharedActiveTimerKeepsHudAndLockScreenNotificationSyncedAcross20MinPauseWhileUiStoppedAndRecreated() {
        val sharedTimer = RideHudActiveTimer()
        val notificationController = AndroidRideNotificationUpdateController(activeTimer = sharedTimer)
        val startEpochMs = 1_765_094_400_000L
        val twelveMinMs = 12L * 60L * 1_000L
        val twentyMinMs = 20L * 60L * 1_000L
        val threeMinMs = 3L * 60L * 1_000L

        // 00:00 — Ride starts while HUD is visible in foreground
        val startState = ActiveRideHudUiState(
            phase = RideRecordingPhase.RECORDING,
            startedAtMs = startEpochMs,
            elapsedActiveMs = 0L,
            distanceMeters = 0.0,
            currentSpeedMps = 6.0,
            newHexCount = 0,
        )
        assertEquals(0L, sharedTimer.onStateChanged(startState.phase, startState.startedAtMs, nowMonoMs = 0L))
        val initialNotif = assertNotNull(
            notificationController.evaluateUpdate(
                hudState = startState,
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.CITY,
                nowEpochMs = startEpochMs,
                nowMonoMs = 0L,
            ),
        )
        assertEquals(startEpochMs, initialNotif.whenEpochMs)

        // 12:00 — Screen is locked (MainActivity enters ON_STOP, HUD stops collecting Flow).
        // Rider taps [Пауза] on lock-screen notification; FGS updates sharedTimer & notification.
        val pausedAt12MinState = startState.copy(
            phase = RideRecordingPhase.PAUSED,
            elapsedActiveMs = twelveMinMs,
            distanceMeters = 5_200.0,
            currentSpeedMps = 0.0,
            newHexCount = 9,
        )
        val pausedNotif = assertNotNull(
            notificationController.evaluateUpdate(
                hudState = pausedAt12MinState,
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.CITY,
                nowEpochMs = startEpochMs + twelveMinMs,
                nowMonoMs = twelveMinMs,
            ),
        )
        assertFalse(pausedNotif.usesChronometer)
        assertEquals("Пауза · 12:00", pausedNotif.title)

        // 32:00 (after 20 minutes paused) — MainActivity wakes / recreates on [Открыть HUD] while still PAUSED.
        // Shared timer MUST still report exactly 12:00 (NOT 32:00!).
        val monoAt32Min = twelveMinMs + twentyMinMs
        val hudElapsedWhileStillPaused = sharedTimer.onStateChanged(
            phase = RideRecordingPhase.PAUSED,
            startedAtMs = startEpochMs,
            nowMonoMs = monoAt32Min,
        )
        assertEquals(twelveMinMs, hudElapsedWhileStillPaused)

        // 32:00 — Rider taps [Продолжить] on lock screen while UI is still stopped.
        val resumedAt32MinState = pausedAt12MinState.copy(
            phase = RideRecordingPhase.RECORDING,
            currentSpeedMps = 6.5,
        )
        val resumedEpoch = startEpochMs + monoAt32Min
        val resumedNotif = assertNotNull(
            notificationController.evaluateUpdate(
                hudState = resumedAt32MinState,
                routeProgress = null,
                bikeProfile = BikeValhallaProfile.CITY,
                nowEpochMs = resumedEpoch,
                nowMonoMs = monoAt32Min,
            ),
        )
        assertTrue(resumedNotif.usesChronometer)
        assertEquals(resumedEpoch - twelveMinMs, resumedNotif.whenEpochMs)

        // 35:00 (3 minutes after resuming) — Rider unlocks / taps [Открыть HUD] (even after Activity recreation).
        // Both recreated HUD and notification chronometer report exact 15:00 (zero 20-minute pause inflation!).
        val monoAt35Min = monoAt32Min + threeMinMs
        val epochAt35Min = startEpochMs + monoAt35Min
        val expectedActiveMs = twelveMinMs + threeMinMs // 15:00

        val recreatedHudInitialRead = sharedTimer.elapsedActiveMs(monoAt35Min)
        val recreatedHudOnStateChanged = sharedTimer.onStateChanged(
            phase = RideRecordingPhase.RECORDING,
            startedAtMs = startEpochMs,
            nowMonoMs = monoAt35Min,
        )
        val notificationChronometerElapsedAt35Min = epochAt35Min - assertNotNull(resumedNotif.whenEpochMs)

        assertEquals(expectedActiveMs, recreatedHudInitialRead)
        assertEquals(expectedActiveMs, recreatedHudOnStateChanged)
        assertEquals(expectedActiveMs, notificationChronometerElapsedAt35Min)

        // Non-terminal service reset while PAUSED preserves accumulated active time; terminal reset clears it.
        sharedTimer.onStateChanged(RideRecordingPhase.PAUSED, startEpochMs, nowMonoMs = monoAt35Min)
        notificationController.reset(resetActiveTimer = false)
        assertEquals(expectedActiveMs, sharedTimer.elapsedActiveMs(monoAt35Min + 60_000L))
        notificationController.reset(resetActiveTimer = true)
        assertEquals(0L, sharedTimer.elapsedActiveMs(monoAt35Min + 60_000L))
    }

    @Test
    fun lockScreenResumeAndPauseEnforceForegroundPromotionStrictlyBeforeGpsStart() {
        // Case 1: ACTION_RESUME on unpromoted Service when OS rejects background foreground promotion ->
        // MUST NOT start GPS listener or dispatch ResumeRide; MUST invoke permission-loss/stop handler.
        var promoteAttempts = 0
        var startGpsCalls = 0
        var resumeDispatches = 0
        var permissionLostCalls = 0
        var pushCalls = 0

        val deniedOutcome = TraVerseRideRecordingService.handleLockScreenAction(
            action = TraVerseRideRecordingService.ACTION_RESUME,
            phase = RideRecordingPhase.PAUSED,
            hasLocationPermission = true,
            hasFgsLocationPermission = true,
            isForegroundPromoted = false,
            ensureForegroundPromoted = { promoteAttempts++; false },
            stopListening = {},
            startListening = { startGpsCalls++; true },
            dispatchPause = {},
            dispatchResume = { resumeDispatches++ },
            onPermissionLost = { permissionLostCalls++ },
            stopSelf = {},
            onNotificationImmediatePush = { pushCalls++ },
        )
        assertEquals(LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE, deniedOutcome)
        assertEquals(1, promoteAttempts)
        assertEquals(0, startGpsCalls)
        assertEquals(0, resumeDispatches)
        assertEquals(1, permissionLostCalls)
        assertEquals(0, pushCalls)

        // Case 2: ACTION_RESUME on unpromoted Service when promotion succeeds ->
        // ensureForegroundPromoted MUST run strictly before startListening and dispatchResume.
        val callOrder = mutableListOf<String>()
        val promotedOutcome = TraVerseRideRecordingService.handleLockScreenAction(
            action = TraVerseRideRecordingService.ACTION_RESUME,
            phase = RideRecordingPhase.PAUSED,
            hasLocationPermission = true,
            hasFgsLocationPermission = true,
            isForegroundPromoted = false,
            ensureForegroundPromoted = { callOrder += "ensureForegroundPromoted"; true },
            stopListening = { callOrder += "stopListening" },
            startListening = { callOrder += "startListening"; true },
            dispatchPause = { callOrder += "dispatchPause" },
            dispatchResume = { callOrder += "dispatchResume" },
            onPermissionLost = { callOrder += "onPermissionLost" },
            stopSelf = { callOrder += "stopSelf" },
            onNotificationImmediatePush = { callOrder += "pushNotification" },
        )
        assertEquals(LockScreenActionOutcome.RESUMED_GPS_LISTENING, promotedOutcome)
        assertEquals(
            listOf("ensureForegroundPromoted", "startListening", "dispatchResume", "pushNotification"),
            callOrder,
        )

        // Case 3: ACTION_PAUSE on unpromoted Service when OS denies promotion ->
        // stops GPS, honors PauseRide, and stops Service cleanly without pushing an unpromoted notification.
        var pauseStopListeningCalls = 0
        var pauseDispatchCalls = 0
        var pauseStopSelfCalls = 0
        var pausePushCalls = 0
        val pauseDeniedOutcome = TraVerseRideRecordingService.handleLockScreenAction(
            action = TraVerseRideRecordingService.ACTION_PAUSE,
            phase = RideRecordingPhase.RECORDING,
            hasLocationPermission = true,
            hasFgsLocationPermission = true,
            isForegroundPromoted = false,
            ensureForegroundPromoted = { false },
            stopListening = { pauseStopListeningCalls++ },
            startListening = { true },
            dispatchPause = { pauseDispatchCalls++ },
            dispatchResume = {},
            onPermissionLost = {},
            stopSelf = { pauseStopSelfCalls++ },
            onNotificationImmediatePush = { pausePushCalls++ },
        )
        assertEquals(LockScreenActionOutcome.FOREGROUND_PROMOTION_DENIED_STOP_SERVICE, pauseDeniedOutcome)
        assertEquals(1, pauseStopListeningCalls)
        assertEquals(1, pauseDispatchCalls)
        assertEquals(1, pauseStopSelfCalls)
        assertEquals(0, pausePushCalls)
    }

    private fun storagePaths(root: File): TraVerseStoragePaths {
        val mainDir = File(root, "storage").apply { mkdirs() }
        val hkDir = File(root, "healthkit_isolated").apply { mkdirs() }
        val cacheDir = File(root, "cache").apply { mkdirs() }
        val walDir = File(root, "wal").apply { mkdirs() }
        return TraVerseStoragePaths(
            mainDbFile = File(mainDir, "main.sqlite"),
            healthKitDbFile = File(hkDir, "hk.sqlite"),
            cacheDbFile = File(cacheDir, "unlocked_hexes.sqlite"),
            walDirectory = walDir,
        )
    }
}
